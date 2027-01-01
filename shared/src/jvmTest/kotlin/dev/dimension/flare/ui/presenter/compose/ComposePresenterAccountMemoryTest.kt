package dev.dimension.flare.ui.presenter.compose

import androidx.room3.Room
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.common.InAppNotification
import dev.dimension.flare.common.Message
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.data.datasource.microblog.ComposeData
import dev.dimension.flare.data.datasource.microblog.ComposeDataSource
import dev.dimension.flare.data.datasource.microblog.ComposeType
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilityProvider
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilitySet
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.UnavailableMicroblogDataSource
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.AccountService
import dev.dimension.flare.data.repository.DraftMediaStore
import dev.dimension.flare.data.repository.DraftRepository
import dev.dimension.flare.data.repository.ProxyRepository
import dev.dimension.flare.data.repository.RepositoryAccountService
import dev.dimension.flare.data.repository.SaveDraftInput
import dev.dimension.flare.data.repository.SaveDraftTarget
import dev.dimension.flare.data.translation.NoopPreTranslationService
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.model.PlatformSpec
import dev.dimension.flare.testPlatformRegistry
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.PresenterBase
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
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
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ComposePresenterAccountMemoryTest {
    private val firstAccountKey = MicroBlogKey("alice", "primary.example")
    private val secondAccountKey = MicroBlogKey("bob", "primary.example")
    private val pluginAccountKey = MicroBlogKey("carol", "plugin.example")

    @Test
    fun selectAccountPersistsImmediatelyBeforePresenterDisposes() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(secondAccountKey, PRIMARY_PLATFORM), "credential")

            val firstSession = observe(ComposePresenter(accountType = null))
            val initial = firstSession.state.await { it.selectedAccountKeys() == listOf(firstAccountKey) }

            initial.selectAccount(secondAccountKey)
            firstSession.state.await { it.selectedAccountKeys() == listOf(firstAccountKey, secondAccountKey) }
            assertEquals(
                listOf(firstAccountKey, secondAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )

            firstSession.state.value!!.selectAccount(firstAccountKey)
            firstSession.state.await { it.selectedAccountKeys() == listOf(secondAccountKey) }
            assertEquals(
                listOf(secondAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )

            // Even before firstSession disposes, a newly opened ComposePresenter restores the latest selection.
            val secondSession = observe(ComposePresenter(accountType = null))
            secondSession.state.await { it.selectedAccountKeys() == listOf(secondAccountKey) }

            firstSession.close()
            secondSession.close()
        }

    @Test
    fun lateArrivingPluginAccountRestoresRememberedSelectionWithoutClobberingPreference() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(pluginAccountKey, PLUGIN_PLATFORM), "credential")
            appData.composeConfigData.updateData { it.copy(lastAccounts = listOf(pluginAccountKey)) }

            val session = observe(ComposePresenter(accountType = null))
            // Plugin platform is not attached yet, so compose temporarily falls back to primary account.
            session.state.await { it.selectedAccountKeys() == listOf(firstAccountKey) }
            assertEquals(
                listOf(pluginAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )

            // Once the plugin finishes loading, the remembered plugin account is restored automatically.
            attachPluginPlatform()
            session.state.await { it.selectedAccountKeys() == listOf(pluginAccountKey) }

            session.close()
            assertEquals(
                listOf(pluginAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )
        }

    @Test
    fun closingBeforeLatePluginLoadsDoesNotOverwriteRememberedPluginAccount() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(pluginAccountKey, PLUGIN_PLATFORM), "credential")
            appData.composeConfigData.updateData { it.copy(lastAccounts = listOf(pluginAccountKey)) }

            val session = observe(ComposePresenter(accountType = null))
            session.state.await { it.selectedAccountKeys() == listOf(firstAccountKey) }
            session.close()

            assertEquals(
                listOf(pluginAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )

            // Reopening after the plugin loads must still restore the remembered plugin account.
            attachPluginPlatform()
            val reopened = observe(ComposePresenter(accountType = null))
            reopened.state.await { it.selectedAccountKeys() == listOf(pluginAccountKey) }
            reopened.close()
        }

    @Test
    fun loadingDraftIntoNewComposeDoesNotOverwriteRememberedAccounts() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(secondAccountKey, PRIMARY_PLATFORM), "credential")
            appData.composeConfigData.updateData { it.copy(lastAccounts = listOf(secondAccountKey)) }

            val draftGroupId =
                drafts.saveDraft(
                    SaveDraftInput(
                        groupId = "draft-1",
                        content = ComposeData("saved draft").toDraftContent(),
                        targets = listOf(SaveDraftTarget(firstAccountKey)),
                    ),
                )

            val session = observe(ComposePresenter(accountType = null))
            val initial = session.state.await { it.selectedAccountKeys() == listOf(secondAccountKey) }
            initial.loadDraft(draftGroupId)
            session.state.await {
                it.loadedDraftState is UiState.Success && it.selectedAccountKeys() == listOf(firstAccountKey)
            }
            session.close()

            assertEquals(
                listOf(secondAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )

            val reopened = observe(ComposePresenter(accountType = null))
            reopened.state.await { it.selectedAccountKeys() == listOf(secondAccountKey) }
            reopened.close()
        }

    @Test
    fun replyComposeDoesNotOverwriteRememberedAccounts() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(secondAccountKey, PRIMARY_PLATFORM), "credential")
            appData.composeConfigData.updateData { it.copy(lastAccounts = listOf(secondAccountKey)) }

            val replySession =
                observe(
                    ComposePresenter(
                        accountType = AccountType.Specific(firstAccountKey),
                        status = ComposeStatus.Reply(MicroBlogKey("status-1", firstAccountKey.host)),
                    ),
                )
            val initial = replySession.state.await { it.selectedAccountKeys() == listOf(firstAccountKey) }
            initial.selectAccount(secondAccountKey)
            replySession.state.await { it.selectedAccountKeys() == listOf(firstAccountKey, secondAccountKey) }
            replySession.close()

            assertEquals(
                listOf(secondAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )
        }

    @Test
    fun sendingLoadedDraftDoesNotOverwriteRememberedAccounts() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(secondAccountKey, PRIMARY_PLATFORM), "credential")
            appData.composeConfigData.updateData { it.copy(lastAccounts = listOf(secondAccountKey)) }

            val draftGroupId =
                drafts.saveDraft(
                    SaveDraftInput(
                        groupId = "draft-send",
                        content = ComposeData("saved draft").toDraftContent(),
                        targets = listOf(SaveDraftTarget(firstAccountKey)),
                    ),
                )

            val session = observe(ComposePresenter(accountType = null))
            val initial = session.state.await { it.selectedAccountKeys() == listOf(secondAccountKey) }
            initial.loadDraft(draftGroupId)
            val loaded =
                session.state.await {
                    it.loadedDraftState is UiState.Success && it.selectedAccountKeys() == listOf(firstAccountKey)
                }

            val dispatched = CompletableDeferred<Boolean>()
            loaded.send(ComposeData(content = "saved draft")) { dispatched.complete(it) }
            assertTrue(withTimeout(5_000) { dispatched.await() })
            withTimeout(5_000) { sendCompleted.await() }
            session.close()

            assertEquals(
                listOf(secondAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )
        }

    @Test
    fun draftGroupComposeDoesNotOverwriteRememberedAccounts() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(secondAccountKey, PRIMARY_PLATFORM), "credential")
            appData.composeConfigData.updateData { it.copy(lastAccounts = listOf(secondAccountKey)) }

            val draftGroupId =
                drafts.saveDraft(
                    SaveDraftInput(
                        groupId = "draft-direct-open",
                        content = ComposeData("editing draft").toDraftContent(),
                        targets = listOf(SaveDraftTarget(firstAccountKey)),
                    ),
                )

            val session = observe(ComposePresenter(accountType = null, draftGroupId = draftGroupId))
            val loaded =
                session.state.await {
                    it.loadedDraftState is UiState.Success && it.selectedAccountKeys() == listOf(firstAccountKey)
                }
            val dispatched = CompletableDeferred<Boolean>()
            loaded.send(ComposeData(content = "editing draft")) { dispatched.complete(it) }
            assertTrue(withTimeout(5_000) { dispatched.await() })
            withTimeout(5_000) { sendCompleted.await() }
            session.close()

            assertEquals(
                listOf(secondAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )
        }

    @Test
    fun specificAccountNoOpTapDoesNotBlockLatePluginPickupOrOverwriteRememberedAccounts() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(secondAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(pluginAccountKey, PLUGIN_PLATFORM), "credential")
            appData.composeConfigData.updateData { it.copy(lastAccounts = listOf(secondAccountKey)) }

            val session = observe(ComposePresenter(accountType = AccountType.Specific(pluginAccountKey)))
            val fallback = session.state.await { it.selectedAccountKeys() == listOf(firstAccountKey) }
            // Tapping the sole selected fallback account is a no-op and must not lock out late pickup.
            fallback.selectAccount(firstAccountKey)

            attachPluginPlatform()
            val pickedUp = session.state.await { it.selectedAccountKeys() == listOf(pluginAccountKey) }

            val dispatched = CompletableDeferred<Boolean>()
            pickedUp.send(ComposeData(content = "specific post")) { dispatched.complete(it) }
            assertTrue(withTimeout(5_000) { dispatched.await() })
            withTimeout(5_000) { sendCompleted.await() }
            session.close()

            assertEquals(
                listOf(secondAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )
        }

    @Test
    fun specificAccountManualTogglePreventsLatePluginOverride() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(secondAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(pluginAccountKey, PLUGIN_PLATFORM), "credential")

            val session = observe(ComposePresenter(accountType = AccountType.Specific(pluginAccountKey)))
            val fallback = session.state.await { it.selectedAccountKeys() == listOf(firstAccountKey) }
            fallback.selectAccount(secondAccountKey)
            session.state.await { it.selectedAccountKeys() == listOf(firstAccountKey, secondAccountKey) }

            attachPluginPlatform()
            // Wait until the plugin account becomes visible in accountUsers, then verify manual selection held.
            val afterAttach =
                session.state.await { state ->
                    state.accountUsers
                        .takeSuccess()
                        ?.any { it.takeSuccess()?.key == pluginAccountKey } == true
                }
            assertEquals(listOf(firstAccountKey, secondAccountKey), afterAttach.selectedAccountKeys())
            session.close()
        }

    @Test
    fun sendDirectRespectsRememberedAccountPersistencePolicy() =
        withFixture {
            attachPrimaryPlatform()
            repository.addAccount(UiAccount(firstAccountKey, PRIMARY_PLATFORM), "credential")
            repository.addAccount(UiAccount(secondAccountKey, PRIMARY_PLATFORM), "credential")
            appData.composeConfigData.updateData { it.copy(lastAccounts = listOf(secondAccountKey)) }

            val specificSession = observe(ComposePresenter(accountType = AccountType.Specific(firstAccountKey)))
            val specificState = specificSession.state.await { it.selectedAccountKeys() == listOf(firstAccountKey) }
            specificState.sendDirect(
                content = "specific direct",
                accountKeys = listOf(firstAccountKey),
                visibility = null,
                language = "en",
                sensitive = false,
                spoilerText = null,
                localOnly = false,
                pollOptionsText = "",
                pollExpiredAfter = 0L,
                pollMultiple = false,
                mediaItemsJson = "",
            )
            specificSession.state.await { it.directSendState.phase == ComposeDirectSendPhase.Success }
            specificSession.close()

            assertEquals(
                listOf(secondAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )

            val normalSession = observe(ComposePresenter(accountType = null))
            val normalState = normalSession.state.await { it.selectedAccountKeys() == listOf(secondAccountKey) }
            normalState.sendDirect(
                content = "normal direct",
                accountKeys = listOf(firstAccountKey),
                visibility = null,
                language = "en",
                sensitive = false,
                spoilerText = null,
                localOnly = false,
                pollOptionsText = "",
                pollExpiredAfter = 0L,
                pollMultiple = false,
                mediaItemsJson = "",
            )
            normalSession.state.await { it.directSendState.phase == ComposeDirectSendPhase.Success }
            normalSession.close()

            assertEquals(
                listOf(firstAccountKey),
                appData.composeConfigData.updateData { it }.lastAccounts,
            )
        }

    private fun withFixture(block: suspend Fixture.() -> Unit) =
        runBlocking {
            val main = Executors.newSingleThreadExecutor { Thread(it, "compose-account-memory") }.asCoroutineDispatcher()
            Dispatchers.setMain(main)
            val fixture = Fixture(CoroutineScope(main + SupervisorJob()))
            try {
                withContext(main) {
                    withTimeout(15_000) {
                        fixture.block()
                    }
                }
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
        val registry = testPlatformRegistry()
        val mediaStore = DraftMediaStore(storage)
        val drafts = DraftRepository(app, mediaStore)
        val sendCompleted = CompletableDeferred<Unit>()
        val repository =
            AccountRepository(
                app,
                scope,
                appData,
                cache,
                ProxyRepository(storage),
                registry,
                drafts,
            )
        val notification =
            object : InAppNotification {
                override fun onProgress(
                    message: Message,
                    progress: Int,
                    total: Int,
                ) = Unit

                override fun onSuccess(message: Message) {
                    sendCompleted.complete(Unit)
                }

                override fun onError(
                    message: Message,
                    throwable: Throwable,
                ) {
                    sendCompleted.completeExceptionally(throwable)
                }
            }
        val composeUseCase =
            ComposeUseCase(
                scope = scope,
                inAppNotification = notification,
                appDataStore = appData,
                saveDraftUseCase = SaveDraftUseCase(drafts, mediaStore),
                sendDraftUseCase = SendDraftUseCase(drafts, repository, mediaStore),
                accountMutationMutex = repository.accountMutationMutex,
                accountExists = { key -> repository.find(key) != null },
            )

        init {
            startKoin {
                modules(
                    module {
                        testSingle { scope }
                        testSingle { cache }
                        testSingle { appData }
                        testSingle { repository }
                        testSingle { drafts }
                        testSingle { composeUseCase }
                        testSingle { RestoreDraftUseCase(drafts, repository) }
                        testSingle<AccountService> { RepositoryAccountService(repository) }
                        testSingle<PreTranslationService> { NoopPreTranslationService }
                    },
                )
            }
        }

        fun attachPrimaryPlatform() = attachPlatform(PRIMARY_PLATFORM)

        fun attachPluginPlatform() = attachPlatform(PLUGIN_PLATFORM)

        private fun attachPlatform(platformId: String) {
            registry.replaceExternal(
                platformId,
                object : PlatformSpec by registry.defaultGuest {
                    override val platformId = platformId
                    override val isDefaultGuest = false

                    override fun createDataSource(context: PlatformDataSourceContext) = ComposeCapableSource(context.accountKey)
                },
            )
        }

        fun <T : Any> observe(presenter: PresenterBase<T>): ObservedPresenter<T> {
            val state = MutableStateFlow<T?>(null)
            val job =
                scope.launch {
                    moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { state.value = it }
                }
            return ObservedPresenter(state, job)
        }

        suspend fun close() {
            scope.coroutineContext.job.cancelAndJoin()
            app.close()
            cache.close()
            stopKoin()
            deleteTestRootPath(root)
        }
    }

    private class ObservedPresenter<T : Any>(
        val state: MutableStateFlow<T?>,
        private val job: Job,
    ) {
        suspend fun close() {
            job.cancelAndJoin()
        }
    }

    private class ComposeCapableSource(
        sourceAccountKey: MicroBlogKey,
    ) : MicroblogDataSource by UnavailableMicroblogDataSource,
        DataSourceCapabilityProvider {
        override val authenticatedAccountKey = sourceAccountKey
        override val authenticatedProfile =
            createSampleUser().copy(
                key = sourceAccountKey,
                nameInternal = sourceAccountKey.id.toUiPlainText(),
            )
        override val capabilitySet =
            DataSourceCapabilitySet(
                compose =
                    object : ComposeDataSource, MicroblogDataSource by this {
                        override val accountKey = sourceAccountKey

                        override fun composeConfig(type: ComposeType) = ComposeConfig()

                        override suspend fun publish(
                            data: ComposeData,
                            progress: () -> Unit,
                        ) = Unit
                    },
            )
    }

    private fun ComposeState.selectedAccountKeys(): List<MicroBlogKey> =
        selectedUsers
            .takeSuccess()
            ?.mapNotNull { it.takeSuccess()?.key }
            .orEmpty()

    private suspend fun <T : Any> MutableStateFlow<T?>.await(predicate: (T) -> Boolean): T =
        withTimeout(5_000) { filterNotNull().first(predicate) }

    private companion object {
        const val PRIMARY_PLATFORM = "ComposeMemoryPrimary"
        const val PLUGIN_PLATFORM = "ComposeMemoryPlugin"
    }
}
