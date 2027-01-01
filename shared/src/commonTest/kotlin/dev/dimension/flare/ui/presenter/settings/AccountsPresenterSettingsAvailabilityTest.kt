package dev.dimension.flare.ui.presenter.settings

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
import dev.dimension.flare.data.datasource.microblog.UnavailableMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsCapability
import dev.dimension.flare.data.datasource.microblog.datasource.UserDataSource
import dev.dimension.flare.data.datasource.microblog.handler.UserHandler
import dev.dimension.flare.data.datasource.microblog.loader.UserLoader
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.DraftMediaStore
import dev.dimension.flare.data.repository.DraftRepository
import dev.dimension.flare.data.repository.ProxyRepository
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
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
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.model.takeSuccess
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
import kotlinx.coroutines.flow.flowOf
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AccountsPresenterSettingsAvailabilityTest : RobolectricTest() {
    private lateinit var root: Path
    private lateinit var appDb: AppDatabase
    private lateinit var cacheDb: CacheDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repository: AccountRepository
    private val sourcesByKey = mutableMapOf<MicroBlogKey, MicroblogDataSource>()

    private val platformId = "TestAccountsAvailability"
    private val brokenRelayKey = MicroBlogKey(id = "npub-broken", host = "nostr.example")
    private val unsupportedKey = MicroBlogKey(id = "plain", host = "plain.example")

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
                override val platformId: String = this@AccountsPresenterSettingsAvailabilityTest.platformId
                override val metadata: PlatformMetadata =
                    PlatformMetadata(
                        displayName = "Test Platform",
                        icon = UiIcon.World.asType(),
                    )
                override val isDefaultGuest: Boolean = true
                override val timelineSpecs: ImmutableList<TimelineSpec<out TimelineSpec.Data>> = persistentListOf()

                override fun deepLinks(accountKey: MicroBlogKey): ImmutableList<PlatformDeepLink<*>> = persistentListOf()

                override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource =
                    sourcesByKey[context.accountKey] ?: UnavailableMicroblogDataSource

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
    fun keepsAccountSettingsAvailabilityWhenProfileEmitsError() =
        runTest {
            withContext(Dispatchers.Default) {
                sourcesByKey[brokenRelayKey] =
                    object : MicroblogDataSource by UnavailableMicroblogDataSource, DataSourceCapabilityProvider {
                        override val authenticatedAccountKey: MicroBlogKey = brokenRelayKey
                        override val capabilitySet: DataSourceCapabilitySet =
                            DataSourceCapabilitySet(
                                profile =
                                    ProfileCapability(
                                        this,
                                        object : UserDataSource {
                                            override val userHandler =
                                                UserHandler(
                                                    brokenRelayKey.host,
                                                    object : UserLoader {
                                                        override suspend fun userByHandleAndHost(uiHandle: UiHandle): UiProfile =
                                                            throw IllegalStateException("All relays failed")

                                                        override suspend fun userById(id: String): UiProfile =
                                                            throw IllegalStateException("All relays failed")
                                                    },
                                                )
                                        },
                                    ),
                                accountSettings =
                                    object : AccountSettingsCapability {
                                        override val availability: Flow<AccountSettingsAvailability> =
                                            flowOf(
                                                AccountSettingsAvailability(
                                                    canEditProfile = false,
                                                    hasAccountSettings = true,
                                                ),
                                            )
                                    },
                            )
                    }
                repository.addAccount(UiAccount(brokenRelayKey, platformId), "cred")

                val presenter = AccountsPresenter()
                val states = MutableStateFlow<AccountsState?>(null)
                val job =
                    scope.launch {
                        moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { states.value = it }
                    }
                try {
                    val settled =
                        withTimeout(5_000) {
                            states.filterNotNull().first { state ->
                                val item = state.accounts.takeSuccess()?.firstOrNull { it.account.accountKey == brokenRelayKey }
                                item != null && item.profile is UiState.Error
                            }
                        }
                    val item = settled.accounts.takeSuccess()!!.single { it.account.accountKey == brokenRelayKey }
                    assertIs<UiState.Error<UiProfile>>(item.profile)
                    assertTrue(item.accountSettingsAvailability.hasAccountSettings)
                    assertFalse(item.accountSettingsAvailability.canEditProfile)
                    assertTrue(item.accountSettingsAvailability.isAvailable)
                } finally {
                    job.cancelAndJoin()
                }
            }
        }

    @Test
    fun reportsUnavailableWhenAccountHasNoAccountSettingsCapability() =
        runTest {
            withContext(Dispatchers.Default) {
                sourcesByKey[unsupportedKey] =
                    object : MicroblogDataSource by UnavailableMicroblogDataSource, DataSourceCapabilityProvider {
                        override val authenticatedAccountKey: MicroBlogKey = unsupportedKey
                        override val capabilitySet: DataSourceCapabilitySet = DataSourceCapabilitySet()
                    }
                repository.addAccount(UiAccount(unsupportedKey, platformId), "cred")

                val presenter = AccountsPresenter()
                val states = MutableStateFlow<AccountsState?>(null)
                val job =
                    scope.launch {
                        moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { states.value = it }
                    }
                try {
                    val settled =
                        withTimeout(5_000) {
                            states.filterNotNull().first { state ->
                                val item = state.accounts.takeSuccess()?.firstOrNull { it.account.accountKey == unsupportedKey }
                                item != null && item.profile is UiState.Error
                            }
                        }
                    val item = settled.accounts.takeSuccess()!!.single { it.account.accountKey == unsupportedKey }
                    assertEquals(AccountSettingsAvailability(false, false), item.accountSettingsAvailability)
                    assertFalse(item.accountSettingsAvailability.isAvailable)
                } finally {
                    job.cancelAndJoin()
                }
            }
        }
}
