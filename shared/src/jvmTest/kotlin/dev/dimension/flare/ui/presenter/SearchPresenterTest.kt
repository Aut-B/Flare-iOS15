package dev.dimension.flare.ui.presenter

import androidx.room3.Room
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.common.PagingState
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
import dev.dimension.flare.data.datasource.microblog.SearchTab
import dev.dimension.flare.data.datasource.microblog.SearchTabFilter
import dev.dimension.flare.data.datasource.microblog.SearchTabFilterOption
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.notSupported
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.InMemoryFileStorage
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.tab.TimelineResolver
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.DraftMediaStore
import dev.dimension.flare.data.repository.DraftRepository
import dev.dimension.flare.data.repository.LocalFilterRepository
import dev.dimension.flare.data.repository.MxgaRepository
import dev.dimension.flare.data.repository.ProxyRepository
import dev.dimension.flare.data.repository.SearchProfileHistoryRepository
import dev.dimension.flare.data.repository.SettingsRepository
import dev.dimension.flare.data.translation.NoopPreTranslationService
import dev.dimension.flare.data.translation.PreTranslationService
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
import dev.dimension.flare.ui.model.createSamplePost
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.home.SearchPresenter
import dev.dimension.flare.ui.presenter.home.SearchState
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.unavailableAccountService
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SearchPresenterTest {
    private val accountA = MicroBlogKey("alice", "example.social")
    private val accountB = MicroBlogKey("bob", "example.social")
    private val accountC = MicroBlogKey("carol", "example.social")

    @Test
    fun lazilyLoadsOnlyActiveTabAndCachesVisitedTabs() =
        withFixture {
            val loads = mutableListOf<String>()
            tabsByAccount[accountA] = { _ ->
                persistentListOf(
                    SearchTab.timeline(id = "top", title = UiText.Raw("Top")) {
                        countingTimelineLoader("top", loads)
                    },
                    SearchTab.timeline(id = "latest", title = UiText.Raw("Latest")) {
                        countingTimelineLoader("latest", loads)
                    },
                    SearchTab.users(id = "users", title = UiText.Raw("Users")) {
                        countingUserLoader("users", loads)
                    },
                    SearchTab.gallery(id = "media", title = UiText.Raw("Media")) {
                        countingTimelineLoader("media", loads)
                    },
                )
            }
            insertAccounts(accountA)

            val states = MutableStateFlow<SearchState?>(null)
            val job = launchSearch(states, AccountType.Specific(accountA), "kotlin")
            try {
                val loaded =
                    states.filterNotNull().first {
                        it.selectedTabId == "top" && (it.selectedTimeline as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals(listOf("top"), loads)
                assertEquals(listOf("top", "latest", "users", "media"), loaded.tabs.map { it.id })
                assertIs<PagingState.Empty<*>>(loaded.selectedUsers)
                assertIs<PagingState.Empty<*>>(loaded.selectedHashtags)

                loaded.selectTab("users")
                val usersLoaded =
                    states.filterNotNull().first {
                        it.selectedTabId == "users" && (it.selectedUsers as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals(listOf("top", "users"), loads)

                usersLoaded.selectTab("top")
                val backToTop =
                    states.filterNotNull().first {
                        it.selectedTabId == "top" && (it.selectedTimeline as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals(listOf("top", "users"), loads)

                backToTop.refreshSuspend()
                states.filterNotNull().first {
                    it.selectedTabId == "top" && loads.count { name -> name == "top" } == 2
                }
                assertEquals(listOf("top", "users", "top"), loads)
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun filterSwitchCreatesNewLoaderAndPreservesPerTabFilter() =
        withFixture {
            val loads = mutableListOf<String>()
            val filter =
                SearchTabFilter(
                    options =
                        persistentListOf(
                            SearchTabFilterOption(id = "date_desc", title = UiText.Raw("Newest")),
                            SearchTabFilterOption(id = "popular", title = UiText.Raw("Popular")),
                            SearchTabFilterOption(id = "date_asc", title = UiText.Raw("Oldest")),
                        ),
                    defaultOptionId = "date_desc",
                )
            tabsByAccount[accountA] = { _ ->
                persistentListOf(
                    SearchTab.gallery(id = "illusts", title = UiText.Raw("Illusts"), filter = filter) { filterId ->
                        countingTimelineLoader("illusts:$filterId", loads)
                    },
                    SearchTab.users(id = "users", title = UiText.Raw("Users")) {
                        countingUserLoader("users", loads)
                    },
                )
            }
            insertAccounts(accountA)

            val states = MutableStateFlow<SearchState?>(null)
            val job = launchSearch(states, AccountType.Specific(accountA), "miku")
            try {
                val initial =
                    states.filterNotNull().first {
                        it.selectedTabId == "illusts" &&
                            it.selectedFilterId == "date_desc" &&
                            (it.selectedTimeline as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals(listOf("illusts:date_desc"), loads)
                assertEquals(listOf("date_desc", "popular", "date_asc"), initial.selectedTabFilters.map { it.id })

                initial.selectFilter("popular")
                val popular =
                    states.filterNotNull().first {
                        it.selectedTabId == "illusts" &&
                            it.selectedFilterId == "popular" &&
                            loads.contains("illusts:popular") &&
                            (it.selectedTimeline as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals(listOf("illusts:date_desc", "illusts:popular"), loads)

                popular.selectTab("users")
                val users =
                    states.filterNotNull().first {
                        it.selectedTabId == "users" && (it.selectedUsers as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals(listOf("illusts:date_desc", "illusts:popular", "users"), loads)

                users.selectTab("illusts")
                val backToIllusts =
                    states.filterNotNull().first {
                        it.selectedTabId == "illusts" &&
                            it.selectedFilterId == "popular" &&
                            (it.selectedTimeline as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals("popular", backToIllusts.tabs.first { it.id == "illusts" }.selectedFilterId)
                assertEquals(listOf("illusts:date_desc", "illusts:popular", "users"), loads)
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun initialFilterAppliesToDefaultTabWhenInitialTabOmitted() =
        withFixture {
            val loads = mutableListOf<String>()
            val filter =
                SearchTabFilter(
                    options =
                        persistentListOf(
                            SearchTabFilterOption(id = "date_desc", title = UiText.Raw("Newest")),
                            SearchTabFilterOption(id = "popular", title = UiText.Raw("Popular")),
                        ),
                    defaultOptionId = "date_desc",
                )
            tabsByAccount[accountA] = { _ ->
                persistentListOf(
                    SearchTab.gallery(id = "illusts", title = UiText.Raw("Illusts"), filter = filter) { filterId ->
                        countingTimelineLoader("illusts:$filterId", loads)
                    },
                    SearchTab.users(id = "users", title = UiText.Raw("Users")) {
                        countingUserLoader("users", loads)
                    },
                )
            }
            insertAccounts(accountA)

            val states = MutableStateFlow<SearchState?>(null)
            val job =
                launchSearch(
                    states = states,
                    accountType = AccountType.Specific(accountA),
                    initialQuery = "art",
                    initialTabId = null,
                    initialFilterId = "popular",
                )
            try {
                val initial =
                    states.filterNotNull().first {
                        it.selectedTabId == "illusts" &&
                            it.selectedFilterId == "popular" &&
                            (it.selectedTimeline as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals(listOf("illusts:popular"), loads)
                assertEquals("popular", initial.tabs.first { it.id == "illusts" }.selectedFilterId)

                initial.selectTab("users")
                val users =
                    states.filterNotNull().first {
                        it.selectedTabId == "users" && (it.selectedUsers as? PagingState.Success)?.itemCount == 1
                    }
                users.selectTab("illusts")
                val backToIllusts =
                    states.filterNotNull().first {
                        it.selectedTabId == "illusts" &&
                            it.selectedFilterId == "popular" &&
                            (it.selectedTimeline as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals("popular", backToIllusts.selectedFilterId)
                assertEquals(listOf("illusts:popular", "users"), loads)
            } finally {
                job.cancelAndJoin()
            }

            val invalidLoads = mutableListOf<String>()
            tabsByAccount[accountA] = { _ ->
                persistentListOf(
                    SearchTab.gallery(id = "illusts", title = UiText.Raw("Illusts"), filter = filter) { filterId ->
                        countingTimelineLoader("illusts:$filterId", invalidLoads)
                    },
                )
            }
            val invalidStates = MutableStateFlow<SearchState?>(null)
            val invalidJob =
                launchSearch(
                    states = invalidStates,
                    accountType = AccountType.Specific(accountA),
                    initialQuery = "art",
                    initialTabId = null,
                    initialFilterId = "missing",
                )
            try {
                val fallback =
                    invalidStates.filterNotNull().first {
                        it.selectedTabId == "illusts" &&
                            it.selectedFilterId == "date_desc" &&
                            (it.selectedTimeline as? PagingState.Success)?.itemCount == 1
                    }
                assertEquals("date_desc", fallback.selectedFilterId)
                assertEquals(listOf("illusts:date_desc"), invalidLoads)
            } finally {
                invalidJob.cancelAndJoin()
            }
        }

    @Test
    fun accountSwitchPreservesMatchingTabIdOrResetsToFirst() =
        withFixture {
            tabsByAccount[accountA] = { _ ->
                persistentListOf(
                    SearchTab.timeline(id = "top", title = UiText.Raw("Top")) { simpleTimelineLoader("a-top") },
                    SearchTab.timeline(id = "latest", title = UiText.Raw("Latest")) { simpleTimelineLoader("a-latest") },
                    SearchTab.users(id = "users", title = UiText.Raw("Users")) { simpleUserLoader("u-a") },
                )
            }
            tabsByAccount[accountB] = { _ ->
                persistentListOf(
                    SearchTab.timeline(id = "posts", title = UiText.Raw("Posts")) { simpleTimelineLoader("b-posts") },
                    SearchTab.users(id = "users", title = UiText.Raw("Users")) { simpleUserLoader("u-b") },
                )
            }
            tabsByAccount[accountC] = { _ ->
                persistentListOf(
                    SearchTab.timeline(id = "posts", title = UiText.Raw("Posts")) { simpleTimelineLoader("c-posts") },
                    SearchTab.users(id = "creators", title = UiText.Raw("Creators")) { simpleUserLoader("u-c") },
                )
            }
            insertAccounts(accountA, accountB, accountC)

            val states = MutableStateFlow<SearchState?>(null)
            val job = launchSearch(states, AccountType.Specific(accountA), "flare")
            try {
                val initial = states.filterNotNull().first { it.accounts.takeSuccess()?.size == 3 && it.selectedTabId == "top" }
                initial.selectTab("users")
                val onUsers = states.filterNotNull().first { it.selectedTabId == "users" && it.selectedAccount?.key == accountA }

                onUsers.setAccountKey(accountB)
                val switchedB =
                    states.filterNotNull().first {
                        it.selectedAccount?.key == accountB &&
                            it.tabs.map { tab -> tab.id } == listOf("posts", "users")
                    }
                assertEquals("users", switchedB.selectedTabId)

                switchedB.setAccountKey(accountC)
                val switchedC =
                    states.filterNotNull().first {
                        it.selectedAccount?.key == accountC &&
                            it.tabs.map { tab -> tab.id } == listOf("posts", "creators")
                    }
                assertEquals("posts", switchedC.selectedTabId)
                assertFalse(switchedC.isSearchUnavailable)
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun recordSelectedUserByKeyPersistsFromActiveUsersPaging() =
        withFixture {
            val targetUser =
                createSampleUser().copy(
                    key = MicroBlogKey("target-1", "example.social"),
                    nameInternal = "Target User".toUiPlainText(),
                )
            tabsByAccount[accountA] = { _ ->
                persistentListOf(
                    SearchTab.timeline(id = "posts", title = UiText.Raw("Posts")) { simpleTimelineLoader("p-1") },
                    SearchTab.users(id = "users", title = UiText.Raw("Users")) {
                        object : RemoteLoader<UiProfile> {
                            override suspend fun load(
                                pageSize: Int,
                                request: PagingRequest,
                            ): PagingResult<UiProfile> = PagingResult(data = listOf(targetUser), endOfPaginationReached = true)
                        }
                    },
                )
            }
            insertAccounts(accountA, accountB)

            val states = MutableStateFlow<SearchState?>(null)
            val job = launchSearch(states, AccountType.Specific(accountA), "target")
            try {
                val initial = states.filterNotNull().first { it.selectedTabId == "posts" }
                initial.selectTab("users")
                val usersState =
                    states.filterNotNull().first {
                        it.selectedTabId == "users" && (it.selectedUsers as? PagingState.Success)?.itemCount == 1
                    }
                usersState.recordSelectedUserByKey(targetUser.key)

                val savedA =
                    profileHistoryRepository.observeRecentProfiles(AccountType.Specific(accountA)).first { list ->
                        list.any { it.key == targetUser.key }
                    }
                assertEquals(listOf(targetUser.key), savedA.map { it.key })

                val savedB = profileHistoryRepository.observeRecentProfiles(AccountType.Specific(accountB)).first()
                assertTrue(savedB.isEmpty())
            } finally {
                job.cancelAndJoin()
            }
        }

    @Test
    fun serviceErrorWhileSearchingExposesTimelineErrorAndRecoversOnRetryAndRefresh() =
        withFixture {
            val guestKey = MicroBlogKey("guest", "example.social")
            tabsByAccount[guestKey] = { _ ->
                persistentListOf(
                    SearchTab.timeline(id = "posts", title = UiText.Raw("Posts")) { simpleTimelineLoader("recovered") },
                )
            }
            var guestDataSourceCalls = 0
            guestDataSourceProvider = { host ->
                guestDataSourceCalls += 1
                if (guestDataSourceCalls <= 2) {
                    throw IllegalStateException("service failure #$guestDataSourceCalls")
                }
                createFakeSource(MicroBlogKey("guest", host))
            }
            val guestHost = AccountType.GuestHost("example.social")
            val states = MutableStateFlow<SearchState?>(null)
            val job = launchSearch(states, guestHost, "flare")
            try {
                val firstErrorState =
                    states.filterNotNull().first {
                        it.selectedTabKind == SearchTabKind.Timeline && it.selectedTimeline is PagingState.Error
                    }
                val firstError = assertIs<PagingState.Error<*>>(firstErrorState.selectedTimeline)
                assertEquals("service failure #1", firstError.error.message)
                assertEquals(1, guestDataSourceCalls)

                firstError.onRetry()
                val secondErrorState =
                    states.filterNotNull().first {
                        guestDataSourceCalls == 2 &&
                            it.selectedTabKind == SearchTabKind.Timeline &&
                            (it.selectedTimeline as? PagingState.Error)?.error?.message == "service failure #2"
                    }
                assertIs<PagingState.Error<*>>(secondErrorState.selectedTimeline)

                secondErrorState.refreshSuspend()
                val recovered =
                    states.filterNotNull().first {
                        guestDataSourceCalls == 3 &&
                            it.selectedTabKind == SearchTabKind.Timeline &&
                            it.selectedTimeline is PagingState.Success
                    }
                assertEquals(3, guestDataSourceCalls)
                assertTrue(recovered.tabs.isNotEmpty())
            } finally {
                job.cancelAndJoin()
            }
        }

    private fun countingTimelineLoader(
        id: String,
        loads: MutableList<String>,
    ): RemoteLoader<UiTimelineV2> =
        object : RemoteLoader<UiTimelineV2> {
            override suspend fun load(
                pageSize: Int,
                request: PagingRequest,
            ): PagingResult<UiTimelineV2> {
                loads += id
                return PagingResult(data = listOf(createSamplePost(id = "$id-${loads.size}")), endOfPaginationReached = true)
            }
        }

    private fun countingUserLoader(
        id: String,
        loads: MutableList<String>,
    ): RemoteLoader<UiProfile> =
        object : RemoteLoader<UiProfile> {
            override suspend fun load(
                pageSize: Int,
                request: PagingRequest,
            ): PagingResult<UiProfile> {
                loads += id
                val user = createSampleUser().copy(key = MicroBlogKey("$id-${loads.size}", "example.social"))
                return PagingResult(data = listOf(user), endOfPaginationReached = true)
            }
        }

    private fun simpleTimelineLoader(id: String): RemoteLoader<UiTimelineV2> =
        object : RemoteLoader<UiTimelineV2> {
            override suspend fun load(
                pageSize: Int,
                request: PagingRequest,
            ): PagingResult<UiTimelineV2> = PagingResult(data = listOf(createSamplePost(id = id)), endOfPaginationReached = true)
        }

    private fun simpleUserLoader(id: String): RemoteLoader<UiProfile> =
        object : RemoteLoader<UiProfile> {
            override suspend fun load(
                pageSize: Int,
                request: PagingRequest,
            ): PagingResult<UiProfile> =
                PagingResult(
                    data = listOf(createSampleUser().copy(key = MicroBlogKey(id, "example.social"))),
                    endOfPaginationReached = true,
                )
        }

    private fun withFixture(block: suspend Fixture.() -> Unit) =
        runBlocking {
            val main = Executors.newSingleThreadExecutor { Thread(it, "search-presenter-test") }.asCoroutineDispatcher()
            Dispatchers.setMain(main)
            val fixture = Fixture(CoroutineScope(main + SupervisorJob()))
            try {
                withContext(main) { withTimeout(15_000) { fixture.block() } }
            } finally {
                fixture.close()
                Dispatchers.resetMain()
                main.close()
            }
        }

    private inner class Fixture(
        val scope: CoroutineScope,
    ) {
        val root = createTestRootPath()
        val storage = OkioFileStorage(createTestFileSystem(), root)
        val app = Room.memoryDatabaseBuilder<AppDatabase>().setDriver(createDatabaseDriver()).build()
        val cache = Room.memoryDatabaseBuilder<CacheDatabase>().setDriver(createDatabaseDriver()).build()
        val appData = AppDataStore(storage)
        val profileHistoryRepository = SearchProfileHistoryRepository(cache, scope)
        val tabsByAccount = mutableMapOf<MicroBlogKey, (String) -> ImmutableList<SearchTab>>()
        var guestDataSourceProvider: ((String) -> MicroblogDataSource)? = null
        private val delegateGuest = testPlatformRegistry().defaultGuest
        val registry =
            PlatformRegistry(
                PlatformRuntimeData(
                    platformSpecs =
                        listOf(
                            object : PlatformSpec by delegateGuest {
                                override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource =
                                    FakeSource(context.accountKey)

                                override fun guestDataSource(
                                    host: String,
                                    locale: String,
                                ): MicroblogDataSource =
                                    guestDataSourceProvider?.invoke(host)
                                        ?: delegateGuest.guestDataSource(host, locale)
                            },
                        ),
                    extraTimelineSpecs = emptyList(),
                ),
            )

        fun createFakeSource(accountKey: MicroBlogKey): MicroblogDataSource = FakeSource(accountKey)

        val repository =
            AccountRepository(
                app,
                scope,
                appData,
                cache,
                ProxyRepository(storage),
                registry,
                DraftRepository(app, DraftMediaStore(InMemoryFileStorage())),
            )

        init {
            val resolver = TimelineResolver(PlatformRuntimeData(emptyList(), emptyList()), unavailableAccountService())
            val settings = SettingsRepository(storage, appData, resolver, cache)
            startKoin {
                modules(
                    module {
                        testSingle { app }
                        testSingle { cache }
                        testSingle { appData }
                        testSingle { repository }
                        testSingle { settings }
                        testSingle { registry }
                        testSingle { profileHistoryRepository }
                        testSingle<CoroutineScope> { scope }
                        testSingle<PreTranslationService> { NoopPreTranslationService }
                        testSingle { LocalFilterRepository(app, scope) }
                        testSingle { MxgaRepository(storage, settings, scope) }
                    },
                )
            }
        }

        suspend fun insertAccounts(vararg keys: MicroBlogKey) {
            keys.forEachIndexed { index, key ->
                app.accountDao().insert(
                    DbAccount(key, "{}", registry.defaultGuest.platformId, last_active = index.toLong(), sort_id = index.toLong()),
                )
            }
        }

        fun launchSearch(
            states: MutableStateFlow<SearchState?>,
            accountType: AccountType,
            initialQuery: String,
            initialTabId: String? = null,
            initialFilterId: String? = null,
        ) = scope.launch {
            val presenter = SearchPresenter(accountType, initialQuery, initialTabId, initialFilterId)
            moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { states.value = it }
        }

        suspend fun close() {
            scope.coroutineContext.job.cancelAndJoin()
            app.close()
            cache.close()
            stopKoin()
            deleteTestRootPath(root)
        }

        private inner class FakeSource(
            override val authenticatedAccountKey: MicroBlogKey,
        ) : MicroblogDataSource,
            DataSourceCapabilityProvider {
            override val authenticatedProfile: UiProfile =
                createSampleUser().copy(
                    key = authenticatedAccountKey,
                    nameInternal = authenticatedAccountKey.id.toUiPlainText(),
                )
            override val searchOperations: Set<SearchOperation> = setOf(SearchOperation.Posts, SearchOperation.Profiles)
            override val capabilitySet = DataSourceCapabilitySet(search = SearchCapability(this))

            override fun searchTabs(query: String): ImmutableList<SearchTab> =
                tabsByAccount[authenticatedAccountKey]?.invoke(query) ?: super.searchTabs(query)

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
