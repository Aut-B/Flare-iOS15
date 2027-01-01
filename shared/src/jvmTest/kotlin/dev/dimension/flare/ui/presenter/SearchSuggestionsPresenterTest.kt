package dev.dimension.flare.ui.presenter

import androidx.room3.Room
import androidx.room3.withReadTransaction
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.common.PlatformDispatchers
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.app.model.DbAccount
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilityProvider
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilitySet
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.SearchCapability
import dev.dimension.flare.data.datasource.microblog.SearchOperation
import dev.dimension.flare.data.datasource.microblog.SearchSuggestions
import dev.dimension.flare.data.datasource.microblog.SearchTab
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.InMemoryFileStorage
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.DraftMediaStore
import dev.dimension.flare.data.repository.DraftRepository
import dev.dimension.flare.data.repository.ProxyRepository
import dev.dimension.flare.data.repository.SearchHistoryRepository
import dev.dimension.flare.data.repository.SearchProfileHistoryRepository
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.model.PlatformRuntimeData
import dev.dimension.flare.model.PlatformSpec
import dev.dimension.flare.testPlatformRegistry
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsPresenter
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsState
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SearchSuggestionsPresenterTest {
    private val accountA = MicroBlogKey("alice", "example.social")
    private val accountB = MicroBlogKey("bob", "example.social")
    private val accountTypeA = AccountType.Specific(accountA)
    private val accountTypeB = AccountType.Specific(accountB)

    @Test
    fun emptyDraftShowsPerAccountRecentProfilesAndGlobalKeywords() =
        withFixture {
            val profileA = sampleProfile(id = "mika", name = "Mika")
            val profileB = sampleProfile(id = "rin", name = "Rin")
            profileHistoryRepository.recordSearchedProfile(accountTypeA, profileA).join()
            profileHistoryRepository.recordSearchedProfile(accountTypeB, profileB).join()
            searchHistoryRepository.addSearchHistory("kotlin").join()
            searchHistoryRepository.addSearchHistory("compose").join()

            val states = MutableStateFlow<SearchSuggestionsState?>(null)
            val job = launchSuggestions(states, accountTypeA)
            try {
                testScope.runCurrent()
                val initial = awaitState(states) { it.recentProfiles.size == 1 && it.recentKeywords.size == 2 }
                assertEquals(listOf(profileA.key), initial.recentProfiles.map { it.key })
                assertEquals(setOf("kotlin", "compose"), initial.recentKeywords.map { it.keyword }.toSet())
                assertTrue(initial.suggestedUsers.isEmpty())
                assertTrue(initial.suggestedHashtags.isEmpty())
                assertFalse(initial.isLoadingSuggestions)

                initial.updateAccountType(accountTypeB)
                testScope.runCurrent()
                val switched = awaitState(states) { it.recentProfiles.map { p -> p.key } == listOf(profileB.key) }
                assertEquals(setOf("kotlin", "compose"), switched.recentKeywords.map { it.keyword }.toSet())

                switched.deleteKeyword("kotlin")
                awaitState(states) { it.recentKeywords.map { k -> k.keyword } == listOf("compose") }

                switched.clearKeywords()
                awaitState(states) { it.recentKeywords.isEmpty() }

                switched.updateAccountType(accountTypeA)
                testScope.runCurrent()
                val backA = awaitState(states) { it.recentProfiles.map { p -> p.key } == listOf(profileA.key) }
                backA.clearSearchedProfiles()
                awaitState(states) { it.recentProfiles.isEmpty() }

                assertEquals(
                    listOf(profileB.key),
                    profileHistoryRepository.observeRecentProfiles(accountTypeB).first().map { it.key },
                )
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun localFilteringRespondsImmediatelyBeforeDebounceWindow() =
        withFixture {
            var remoteCalls = 0
            behaviorByAccount[accountA] =
                SourceBehavior(
                    suggest = {
                        remoteCalls++
                        SearchSuggestions()
                    },
                )
            val mika = sampleProfile(id = "mika", name = "Mika")
            val hanako = sampleProfile(id = "hanako", name = "Hanako", handle = "mi_handle")
            val taro = sampleProfile(id = "taro", name = "Taro")
            profileHistoryRepository.recordSearchedProfile(accountTypeA, mika).join()
            profileHistoryRepository.recordSearchedProfile(accountTypeA, hanako).join()
            profileHistoryRepository.recordSearchedProfile(accountTypeA, taro).join()
            searchHistoryRepository.addSearchHistory("Miku").join()
            searchHistoryRepository.addSearchHistory("kotlin").join()

            val states = MutableStateFlow<SearchSuggestionsState?>(null)
            val job = launchSuggestions(states, accountTypeA)
            try {
                testScope.runCurrent()
                val initial =
                    awaitState(states) {
                        accountA in resolvedAccounts &&
                            accountA in supportsRemoteChecked &&
                            it.canSuggest &&
                            it.recentProfiles.size == 3 &&
                            it.recentKeywords.size == 2
                    }

                initial.updateDraftQuery("mi")
                testScope.runCurrent()
                val filtered =
                    awaitState(states) {
                        it.draftQuery == "mi" &&
                            it.recentKeywords.map { k -> k.keyword } == listOf("Miku") &&
                            it.recentProfiles.map { p -> p.key }.toSet() == setOf(mika.key, hanako.key)
                    }
                assertEquals(0, remoteCalls)
                assertFalse(filtered.isLoadingSuggestions)

                testScope.advanceTimeBy(299)
                testScope.runCurrent()
                assertEquals(0, remoteCalls)

                testScope.advanceTimeBy(1)
                testScope.runCurrent()
                assertEquals(1, remoteCalls)
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun rapidTypingAndAccountSwitchCancelStaleRemoteSuggestions() =
        withFixture {
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            var firstCancelled = false
            val secondResult =
                SearchSuggestions(
                    users = persistentListOf(sampleProfile(id = "mika-fresh", name = "Mika Fresh")),
                    hashtags = persistentListOf(sampleHashtag("mika")),
                )
            behaviorByAccount[accountA] =
                SourceBehavior(
                    suggest = { query ->
                        if (query == "mi") {
                            firstStarted.complete(Unit)
                            try {
                                releaseFirst.await()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                firstCancelled = true
                            }
                            SearchSuggestions(
                                users = persistentListOf(sampleProfile(id = "stale-mi", name = "Stale Mi")),
                                hashtags = persistentListOf(sampleHashtag("stale")),
                            )
                        } else {
                            secondResult
                        }
                    },
                )
            val accountBStarted = CompletableDeferred<Unit>()
            behaviorByAccount[accountB] =
                SourceBehavior(
                    suggest = {
                        accountBStarted.complete(Unit)
                        SearchSuggestions(
                            users = persistentListOf(sampleProfile(id = "bob-user", name = "Bob User")),
                            hashtags = persistentListOf(sampleHashtag("bobtag")),
                        )
                    },
                )

            val states = MutableStateFlow<SearchSuggestionsState?>(null)
            val job = launchSuggestions(states, accountTypeA)
            try {
                testScope.runCurrent()
                val initial =
                    awaitState(states) {
                        accountA in resolvedAccounts &&
                            accountA in supportsRemoteChecked &&
                            it.canSuggest
                    }

                initial.updateDraftQuery("mi")
                testScope.advanceTimeBy(300)
                testScope.runCurrent()
                firstStarted.await()

                initial.updateDraftQuery("mika")
                testScope.runCurrent()
                assertTrue(firstCancelled)
                testScope.advanceTimeBy(300)
                testScope.runCurrent()

                releaseFirst.complete(Unit)
                testScope.runCurrent()
                val afterSecond =
                    awaitState(states) {
                        it.suggestedUsers.map { u -> u.key.id } == listOf("mika-fresh") &&
                            it.suggestedHashtags.map { h -> h.hashtag } == listOf("mika")
                    }
                assertFalse(afterSecond.suggestedUsers.any { it.key.id == "stale-mi" })
                assertFalse(afterSecond.suggestedHashtags.any { it.hashtag == "stale" })

                // Also verify account switch cancels stale request from previous account.
                val staleSwitchStarted = CompletableDeferred<Unit>()
                val staleSwitchRelease = CompletableDeferred<Unit>()
                var staleSwitchCancelled = false
                behaviorByAccount[accountA] =
                    SourceBehavior(
                        suggest = {
                            staleSwitchStarted.complete(Unit)
                            try {
                                staleSwitchRelease.await()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                staleSwitchCancelled = true
                            }
                            SearchSuggestions(
                                users = persistentListOf(sampleProfile(id = "stale-account-a", name = "Stale A")),
                                hashtags = persistentListOf(sampleHashtag("stale-a")),
                            )
                        },
                    )
                afterSecond.updateDraftQuery("xy")
                testScope.advanceTimeBy(300)
                testScope.runCurrent()
                staleSwitchStarted.await()

                afterSecond.updateAccountType(accountTypeB)
                testScope.runCurrent()
                assertTrue(staleSwitchCancelled)
                awaitState(states) {
                    accountB in resolvedAccounts &&
                        accountB in supportsRemoteChecked &&
                        it.canSuggest
                }
                testScope.advanceTimeBy(300)
                testScope.runCurrent()
                accountBStarted.await()
                staleSwitchRelease.complete(Unit)
                testScope.runCurrent()

                val afterSwitch =
                    awaitState(states) {
                        it.suggestedUsers.map { u -> u.key.id } == listOf("bob-user") &&
                            it.suggestedHashtags.map { h -> h.hashtag } == listOf("bobtag")
                    }
                assertFalse(afterSwitch.suggestedUsers.any { it.key.id == "stale-account-a" })
            } finally {
                releaseFirst.complete(Unit)
                job.cancelAndJoin()
            }
        }

    @Test
    fun nullFallsBackToFirstUsersAndHashtagsTabsWhileEmptySuppressesFallback() =
        withFixture {
            var userTabCalls = 0
            var secondUserTabCalls = 0
            var hashtagTabCalls = 0
            var timelineTabCalls = 0
            var observedUserPageSize = -1
            var observedHashtagPageSize = -1
            val duplicateUser = sampleProfile(id = "u-1", name = "User 1")
            val userList =
                listOf(
                    duplicateUser,
                    duplicateUser,
                    sampleProfile(id = "u-2", name = "User 2"),
                    sampleProfile(id = "u-3", name = "User 3"),
                    sampleProfile(id = "u-4", name = "User 4"),
                    sampleProfile(id = "u-5", name = "User 5"),
                    sampleProfile(id = "u-6", name = "User 6"),
                )
            val hashtagList =
                listOf(
                    sampleHashtag("tag1"),
                    sampleHashtag("tag1"),
                    sampleHashtag("tag2"),
                    sampleHashtag("tag3"),
                    sampleHashtag("tag4"),
                    sampleHashtag("tag5"),
                    sampleHashtag("tag6"),
                )
            val fallbackTabs: (String) -> ImmutableList<SearchTab> = { _ ->
                persistentListOf(
                    SearchTab.timeline(id = "posts", title = UiText.Raw("Posts")) {
                        object : RemoteLoader<UiTimelineV2> {
                            override suspend fun load(
                                pageSize: Int,
                                request: PagingRequest,
                            ): PagingResult<UiTimelineV2> {
                                timelineTabCalls++
                                return PagingResult(endOfPaginationReached = true)
                            }
                        }
                    },
                    SearchTab.users(id = "users-1", title = UiText.Raw("Users")) {
                        object : RemoteLoader<UiProfile> {
                            override suspend fun load(
                                pageSize: Int,
                                request: PagingRequest,
                            ): PagingResult<UiProfile> {
                                userTabCalls++
                                observedUserPageSize = pageSize
                                assertEquals(PagingRequest.Refresh, request)
                                return PagingResult(data = userList, endOfPaginationReached = true)
                            }
                        }
                    },
                    SearchTab.users(id = "users-2", title = UiText.Raw("Users 2")) {
                        object : RemoteLoader<UiProfile> {
                            override suspend fun load(
                                pageSize: Int,
                                request: PagingRequest,
                            ): PagingResult<UiProfile> {
                                secondUserTabCalls++
                                return PagingResult(endOfPaginationReached = true)
                            }
                        }
                    },
                    SearchTab.hashtags(id = "tags-1", title = UiText.Raw("Tags")) {
                        object : RemoteLoader<UiHashtag> {
                            override suspend fun load(
                                pageSize: Int,
                                request: PagingRequest,
                            ): PagingResult<UiHashtag> {
                                hashtagTabCalls++
                                observedHashtagPageSize = pageSize
                                assertEquals(PagingRequest.Refresh, request)
                                return PagingResult(data = hashtagList, endOfPaginationReached = true)
                            }
                        }
                    },
                )
            }
            behaviorByAccount[accountA] =
                SourceBehavior(
                    supportsRemote = true,
                    suggest = { null },
                    tabs = fallbackTabs,
                )

            val states = MutableStateFlow<SearchSuggestionsState?>(null)
            val job = launchSuggestions(states, accountTypeA)
            try {
                testScope.runCurrent()
                val initial =
                    awaitState(states) {
                        accountA in resolvedAccounts &&
                            accountA in supportsRemoteChecked &&
                            it.canSuggest
                    }

                // 1) null falls back to first Users & first Hashtags tab (pageSize = 5), deduplicated and capped to 5.
                initial.updateDraftQuery("kotlin")
                testScope.advanceTimeBy(300)
                testScope.runCurrent()
                val fallbackState =
                    awaitState(states) {
                        it.suggestedUsers.size == 5 && it.suggestedHashtags.size == 5 && !it.isLoadingSuggestions
                    }
                assertEquals(1, userTabCalls)
                assertEquals(0, secondUserTabCalls)
                assertEquals(1, hashtagTabCalls)
                assertEquals(0, timelineTabCalls)
                assertEquals(5, observedUserPageSize)
                assertEquals(5, observedHashtagPageSize)
                assertEquals(listOf("u-1", "u-2", "u-3", "u-4", "u-5"), fallbackState.suggestedUsers.map { it.key.id })
                assertEquals(listOf("tag1", "tag2", "tag3", "tag4", "tag5"), fallbackState.suggestedHashtags.map { it.hashtag })

                // recordSearchedProfileByKey resolves from suggestedUsers.
                fallbackState.recordSearchedProfileByKey(duplicateUser.key)
                val persisted =
                    profileHistoryRepository.observeRecentProfiles(accountTypeA).first { list ->
                        list.any { it.key == duplicateUser.key }
                    }
                assertEquals(listOf(duplicateUser.key), persisted.map { it.key })

                // 2) empty SearchSuggestions() suppresses fallback completely.
                userTabCalls = 0
                hashtagTabCalls = 0
                var emptySuggestCalls = 0
                behaviorByAccount[accountB] =
                    SourceBehavior(
                        supportsRemote = true,
                        suggest = {
                            emptySuggestCalls++
                            SearchSuggestions()
                        },
                        tabs = fallbackTabs,
                    )
                fallbackState.updateAccountType(accountTypeB)
                awaitState(states) {
                    accountB in resolvedAccounts &&
                        accountB in supportsRemoteChecked &&
                        it.canSuggest
                }
                testScope.advanceTimeBy(300)
                testScope.runCurrent()
                val emptySuggest =
                    awaitState(states) {
                        emptySuggestCalls == 1 &&
                            it.canSuggest &&
                            it.suggestedUsers.isEmpty() &&
                            it.suggestedHashtags.isEmpty() &&
                            !it.isLoadingSuggestions
                    }
                assertEquals(1, emptySuggestCalls)
                assertEquals(0, userTabCalls)
                assertEquals(0, hashtagTabCalls)
                assertEquals(0, timelineTabCalls)

                // 3) supportsRemoteSearchSuggestions == false sets canSuggest == false and makes 0 remote calls.
                var disabledSuggestCalls = 0
                var disabledTabCalls = 0
                val accountC = MicroBlogKey("carol", "example.social")
                val accountTypeC = AccountType.Specific(accountC)
                insertAccount(accountC, sortId = 2)
                behaviorByAccount[accountC] =
                    SourceBehavior(
                        supportsRemote = false,
                        suggest = {
                            disabledSuggestCalls++
                            SearchSuggestions()
                        },
                        tabs = {
                            disabledTabCalls++
                            persistentListOf()
                        },
                    )
                emptySuggest.updateAccountType(accountTypeC)
                val disabled =
                    awaitState(states) {
                        accountC in resolvedAccounts &&
                            accountC in supportsRemoteChecked &&
                            !it.canSuggest
                    }
                disabled.updateDraftQuery("weibo")
                testScope.advanceTimeBy(500)
                testScope.runCurrent()
                val settledDisabled = states.value!!
                assertFalse(settledDisabled.canSuggest)
                assertFalse(settledDisabled.isLoadingSuggestions)
                assertEquals(0, disabledSuggestCalls)
                assertEquals(0, disabledTabCalls)
            } finally {
                job.cancelAndJoin()
            }
        }

    private fun sampleProfile(
        id: String,
        name: String,
        handle: String = id,
    ): UiProfile {
        val base = createSampleUser()
        return base.copy(
            key = MicroBlogKey(id, "example.social"),
            handle = base.handle.copy(raw = handle, host = "example.social"),
            nameInternal = name.toUiPlainText(),
        )
    }

    private fun sampleHashtag(name: String): UiHashtag =
        UiHashtag(
            hashtag = name,
            description = null,
            searchContent = "#$name",
        )

    private data class SourceBehavior(
        val supportsRemote: Boolean = true,
        val suggest: suspend (String) -> SearchSuggestions? = { null },
        val tabs: (String) -> ImmutableList<SearchTab> = { persistentListOf() },
    )

    private fun withFixture(block: suspend Fixture.() -> Unit) =
        runTest {
            val testDispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(testDispatcher)
            val fixture = Fixture(this, backgroundScope)
            try {
                fixture.insertAccount(accountA, sortId = 0)
                fixture.insertAccount(accountB, sortId = 1)
                // Warm up the in-memory CacheDatabase before cancellable presenter flows collect from it;
                // cancelling the first open mid-initialization can leave Room's pool with an empty :memory: DB.
                fixture.cache.withReadTransaction {}
                fixture.block()
            } finally {
                fixture.close()
                Dispatchers.resetMain()
            }
        }

    private inner class Fixture(
        val testScope: TestScope,
        val repoScope: CoroutineScope,
    ) {
        val root = createTestRootPath()
        val storage = OkioFileStorage(createTestFileSystem(), root)
        val app =
            Room
                .memoryDatabaseBuilder<AppDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(PlatformDispatchers.IO)
                .build()
        val cache =
            Room
                .memoryDatabaseBuilder<CacheDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(PlatformDispatchers.IO)
                .build()
        val appData = AppDataStore(storage)
        val searchHistoryRepository = SearchHistoryRepository(app, repoScope)
        val profileHistoryRepository = SearchProfileHistoryRepository(cache, repoScope)
        val behaviorByAccount = mutableMapOf<MicroBlogKey, SourceBehavior>()
        val resolvedAccounts: MutableSet<MicroBlogKey> = Collections.synchronizedSet(mutableSetOf())
        val supportsRemoteChecked: MutableSet<MicroBlogKey> = Collections.synchronizedSet(mutableSetOf())
        val registry =
            PlatformRegistry(
                PlatformRuntimeData(
                    platformSpecs =
                        listOf(
                            object : PlatformSpec by testPlatformRegistry().defaultGuest {
                                override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource =
                                    FakeSource(context.accountKey).also { resolvedAccounts += context.accountKey }
                            },
                        ),
                    extraTimelineSpecs = emptyList(),
                ),
            )
        val repository =
            AccountRepository(
                app,
                repoScope,
                appData,
                cache,
                ProxyRepository(storage),
                registry,
                DraftRepository(app, DraftMediaStore(InMemoryFileStorage())),
            )

        init {
            startKoin {
                modules(
                    module {
                        testSingle { app }
                        testSingle { cache }
                        testSingle { appData }
                        testSingle { repository }
                        testSingle { registry }
                        testSingle { searchHistoryRepository }
                        testSingle { profileHistoryRepository }
                        testSingle<CoroutineScope> { repoScope }
                    },
                )
            }
        }

        suspend fun insertAccount(
            key: MicroBlogKey,
            sortId: Long,
        ) {
            app.accountDao().insert(
                DbAccount(key, "{}", registry.defaultGuest.platformId, last_active = sortId, sort_id = sortId),
            )
        }

        fun launchSuggestions(
            states: MutableStateFlow<SearchSuggestionsState?>,
            initialAccountType: AccountType,
        ) = repoScope.launch {
            val presenter = SearchSuggestionsPresenter(initialAccountType)
            moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { states.value = it }
        }

        suspend fun awaitState(
            states: MutableStateFlow<SearchSuggestionsState?>,
            predicate: (SearchSuggestionsState) -> Boolean,
        ): SearchSuggestionsState {
            repeat(300) {
                testScope.runCurrent()
                val value = states.value
                if (value != null && predicate(value)) return value
                withContext(Dispatchers.Default) {
                    kotlinx.coroutines.delay(10)
                }
            }
            error("Timed out waiting for SearchSuggestionsState; last=${states.value}")
        }

        fun close() {
            app.close()
            cache.close()
            stopKoin()
            deleteTestRootPath(root)
        }

        private inner class FakeSource(
            override val authenticatedAccountKey: MicroBlogKey,
        ) : MicroblogDataSource,
            DataSourceCapabilityProvider {
            override val searchOperations: Set<SearchOperation> = setOf(SearchOperation.Posts, SearchOperation.Profiles)
            override val capabilitySet = DataSourceCapabilitySet(search = SearchCapability(this))

            override val supportsRemoteSearchSuggestions: Boolean
                get() {
                    supportsRemoteChecked += authenticatedAccountKey
                    return behaviorByAccount[authenticatedAccountKey]?.supportsRemote ?: true
                }

            override suspend fun searchSuggestions(query: String): SearchSuggestions? =
                behaviorByAccount[authenticatedAccountKey]?.suggest?.invoke(query)

            override fun searchTabs(query: String): ImmutableList<SearchTab> =
                behaviorByAccount[authenticatedAccountKey]?.tabs?.invoke(query) ?: super.searchTabs(query)

            override fun homeTimeline() = notSupported<UiTimelineV2>()

            override fun userTimeline(
                userKey: MicroBlogKey,
                mediaOnly: Boolean,
            ) = notSupported<UiTimelineV2>()

            override fun context(statusKey: MicroBlogKey) = notSupported<UiTimelineV2>()

            override fun searchStatus(query: String) = notSupported<UiTimelineV2>()

            override fun searchUser(query: String) = notSupported<UiProfile>()

            override fun following(userKey: MicroBlogKey) = notSupported<UiProfile>()

            override fun fans(userKey: MicroBlogKey) = notSupported<UiProfile>()

            override suspend fun profileTabs(userKey: MicroBlogKey) = persistentListOf<ProfileTab>()

            override fun discoverUsers() = notSupported<UiProfile>()

            override fun discoverStatuses() = notSupported<UiTimelineV2>()

            override fun discoverHashtags() = notSupported<UiHashtag>()
        }
    }
}
