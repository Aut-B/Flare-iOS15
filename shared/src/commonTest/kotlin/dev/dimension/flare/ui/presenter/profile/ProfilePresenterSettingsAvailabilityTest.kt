package dev.dimension.flare.ui.presenter.profile

import androidx.room3.Room
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilityProvider
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilitySet
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.ProfileCapability
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.UnavailableMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsCapability
import dev.dimension.flare.data.datasource.microblog.datasource.RelationDataSource
import dev.dimension.flare.data.datasource.microblog.datasource.UserDataSource
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.handler.UserHandler
import dev.dimension.flare.data.datasource.microblog.loader.RelationActionType
import dev.dimension.flare.data.datasource.microblog.loader.RelationLoader
import dev.dimension.flare.data.datasource.microblog.loader.UserLoader
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.DraftMediaStore
import dev.dimension.flare.data.repository.DraftRepository
import dev.dimension.flare.data.repository.ProxyRepository
import dev.dimension.flare.data.translation.NoopPreTranslationService
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.model.PlatformDeepLink
import dev.dimension.flare.model.PlatformMetadata
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.model.PlatformRuntimeData
import dev.dimension.flare.model.PlatformSpec
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiRelation
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.model.createSampleUser
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.Path
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class ProfilePresenterSettingsAvailabilityTest : RobolectricTest() {
    private lateinit var root: Path
    private lateinit var appDb: AppDatabase
    private lateinit var cacheDb: CacheDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repository: AccountRepository
    private var activeSource: MicroblogDataSource = UnavailableMicroblogDataSource

    private val accountKey = MicroBlogKey(id = "alice", host = "profile-settings.example")
    private val otherKey = MicroBlogKey(id = "bob", host = "profile-settings.example")
    private val accountType = AccountType.Specific(accountKey)
    private val platformId = "TestProfileSettings"

    @BeforeTest
    fun setup() {
        root = createTestRootPath()
        val storage = OkioFileStorage(createTestFileSystem(), root)
        appDb =
            Room
                .memoryDatabaseBuilder<AppDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.Unconfined)
                .build()
        cacheDb =
            Room
                .memoryDatabaseBuilder<CacheDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.Unconfined)
                .build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val appDataStore = AppDataStore(storage)
        val fakePlatformSpec =
            object : PlatformSpec {
                override val platformId: String = this@ProfilePresenterSettingsAvailabilityTest.platformId
                override val metadata: PlatformMetadata =
                    PlatformMetadata(
                        displayName = "Test Profile",
                        icon = UiIcon.World.asType(),
                    )
                override val isDefaultGuest: Boolean = true
                override val timelineSpecs: ImmutableList<TimelineSpec<out TimelineSpec.Data>> = persistentListOf()

                override fun deepLinks(accountKey: MicroBlogKey): ImmutableList<PlatformDeepLink<*>> = persistentListOf()

                override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource = activeSource

                override fun guestDataSource(
                    host: String,
                    locale: String,
                ): MicroblogDataSource = UnavailableMicroblogDataSource
            }
        repository =
            AccountRepository(
                appDatabase = appDb,
                coroutineScope = scope,
                appDataStore = appDataStore,
                cacheDatabase = cacheDb,
                proxyRepository = ProxyRepository(storage),
                platformRegistry =
                    PlatformRegistry(
                        PlatformRuntimeData(
                            platformSpecs = listOf(fakePlatformSpec),
                            extraTimelineSpecs = emptyList(),
                        ),
                    ),
                draftRepository = DraftRepository(appDb, DraftMediaStore(storage)),
            )
        startKoin {
            modules(
                module {
                    testSingle { cacheDb }
                    testSingle { appDataStore }
                    testSingle { repository }
                    testSingle<CoroutineScope> { scope }
                    testSingle<PreTranslationService> { NoopPreTranslationService }
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        cacheDb.close()
        appDb.close()
        stopKoin()
        deleteTestRootPath(root)
    }

    @Test
    fun exposesCapabilityAvailabilityOnlyForOwnProfile() =
        runTest {
            withContext(Dispatchers.Default) {
                val expected = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true)
                val availabilityFlow = MutableStateFlow(expected)
                activeSource = createSource(availabilityFlow)
                repository.addAccount(UiAccount(accountKey, platformId), "cred")
                val account = requireNotNull(repository.find(accountKey))
                repository.getOrCreateDataSource(account)

                // Own profile with null userKey
                val ownNullState = observe(ProfilePresenter(accountType, userKey = null))
                try {
                    val resolved =
                        withTimeout(5_000) {
                            ownNullState.filterNotNull().first {
                                it.userState is UiState.Success && it.isMe is UiState.Success
                            }
                        }
                    assertEquals(expected, resolved.accountSettingsAvailability)
                } finally {
                    ownNullState.cancel()
                }

                // Own profile with explicit accountKey
                val ownExplicitState = observe(ProfilePresenter(accountType, userKey = accountKey))
                try {
                    val resolved =
                        withTimeout(5_000) {
                            ownExplicitState.filterNotNull().first {
                                it.userState is UiState.Success && it.isMe is UiState.Success
                            }
                        }
                    assertEquals(expected, resolved.accountSettingsAvailability)
                } finally {
                    ownExplicitState.cancel()
                }

                // Other user's profile always reports unavailable
                val otherState = observe(ProfilePresenter(accountType, userKey = otherKey))
                try {
                    val resolved =
                        withTimeout(5_000) {
                            otherState.filterNotNull().first {
                                it.userState is UiState.Success && it.isMe is UiState.Success
                            }
                        }
                    assertEquals(AccountSettingsAvailability(false, false), resolved.accountSettingsAvailability)
                } finally {
                    otherState.cancel()
                }
            }
        }

    private fun observe(presenter: ProfilePresenter): ObservedProfileState {
        val state = MutableStateFlow<ProfileState?>(null)
        val job =
            scope.launch {
                moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { state.value = it }
            }
        return ObservedProfileState(state, job)
    }

    private class ObservedProfileState(
        private val flow: MutableStateFlow<ProfileState?>,
        private val job: kotlinx.coroutines.Job,
    ) {
        fun filterNotNull() = flow.filterNotNull()

        suspend fun cancel() {
            job.cancelAndJoin()
        }
    }

    private fun createSource(availabilityFlow: Flow<AccountSettingsAvailability>): MicroblogDataSource =
        object : MicroblogDataSource by UnavailableMicroblogDataSource, DataSourceCapabilityProvider {
            override val authenticatedAccountKey: MicroBlogKey = accountKey
            override val authenticatedProfile: UiProfile = createSampleUser().copy(key = accountKey)
            override val capabilitySet: DataSourceCapabilitySet =
                DataSourceCapabilitySet(
                    profile =
                        ProfileCapability(
                            this,
                            object : UserDataSource {
                                override val userHandler =
                                    UserHandler(
                                        accountKey.host,
                                        object : UserLoader {
                                            override suspend fun userByHandleAndHost(uiHandle: UiHandle): UiProfile =
                                                createSampleUser().copy(key = MicroBlogKey(uiHandle.raw, uiHandle.host))

                                            override suspend fun userById(id: String): UiProfile =
                                                createSampleUser().copy(key = MicroBlogKey(id, accountKey.host))
                                        },
                                    )
                            },
                        ),
                    relation =
                        object : RelationDataSource {
                            override val supportedRelationTypes: Set<RelationActionType> = setOf(RelationActionType.Follow)
                            override val relationHandler: RelationHandler =
                                RelationHandler(
                                    accountType = accountType,
                                    dataSource =
                                        object : RelationLoader {
                                            override val supportedTypes: Set<RelationActionType> = supportedRelationTypes

                                            override suspend fun relation(userKey: MicroBlogKey): UiRelation = UiRelation()

                                            override suspend fun follow(userKey: MicroBlogKey) = Unit

                                            override suspend fun unfollow(userKey: MicroBlogKey) = Unit

                                            override suspend fun block(userKey: MicroBlogKey) = Unit

                                            override suspend fun unblock(userKey: MicroBlogKey) = Unit

                                            override suspend fun mute(userKey: MicroBlogKey) = Unit

                                            override suspend fun unmute(userKey: MicroBlogKey) = Unit
                                        },
                                )
                        },
                    accountSettings =
                        object : AccountSettingsCapability {
                            override val availability: Flow<AccountSettingsAvailability> = availabilityFlow
                        },
                )

            override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> = persistentListOf()
        }
}
