package dev.dimension.flare.feature.plugin.management

import dev.dimension.flare.data.io.AppFileStore
import dev.dimension.flare.data.repository.AuthoredPlugin
import dev.dimension.flare.feature.plugin.PluginSubsystemV1
import dev.dimension.flare.feature.plugin.development.PluginDevelopmentStateV1
import dev.dimension.flare.feature.plugin.installer.TestFppFactory
import dev.dimension.flare.feature.plugin.login.PluginOAuthPendingStoreV1
import dev.dimension.flare.feature.plugin.login.PluginOAuthPendingV1
import dev.dimension.flare.ui.model.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PluginManagementPresenterV1Test {
    private lateinit var root: Path
    private lateinit var packagePath: Path

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("plugin-management-test").toOkioPath()
        packagePath = root / "plugin.fpp"
        TestFppFactory.write(packagePath)
    }

    @AfterTest
    fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(root, mustExist = false)
    }

    @Test
    fun marketplaceOwnershipComesFromInstalledEditableAndDevelopmentState() {
        val pluginId = "example.plugin"
        val empty = PluginManagementStateV1()
        assertFalse(empty.isInstalled(pluginId))
        assertFalse(empty.isManaged(pluginId))
        val installed =
            empty.copy(
                plugins =
                    listOf(
                        PluginManagementItemV1(
                            pluginId,
                            "Example",
                            UiText.Raw("Example"),
                            "1.0.0",
                            "",
                            sourceUrl = null,
                            availableUpdate = null,
                        ),
                    ),
            )
        assertTrue(installed.isInstalled(pluginId))
        assertTrue(installed.isManaged(pluginId))
        val editable = empty.copy(authoredPlugins = listOf(AuthoredPlugin(pluginId, "Example")))
        assertFalse(editable.isInstalled(pluginId))
        assertTrue(editable.isManaged(pluginId))
        val development = empty.copy(development = PluginDevelopmentStateV1(pluginId = pluginId))
        assertFalse(development.isInstalled(pluginId))
        assertTrue(development.isManaged(pluginId))
        assertFalse(development.isManaged("other.plugin"))
    }

    @Test
    fun unusedAppleFacadesStartNoObserversAndTheRetainedFacadeDisposesItsObserver() =
        runTest {
            val subsystem = subsystem()
            val appScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            startKoin {
                modules(
                    module {
                        single { subsystem }
                        single<CoroutineScope> { appScope }
                    },
                )
            }
            try {
                val retained = PluginAppleFacadeV1()
                repeat(5) { PluginAppleFacadeV1() }
                runCurrent()
                assertEquals(
                    0,
                    appScope.coroutineContext.job.children
                        .count(),
                )

                val collection = backgroundScope.launch { retained.moleculeFlow.collect() }
                runCurrent()
                assertEquals(
                    1,
                    appScope.coroutineContext.job.children
                        .count(),
                )
                collection.cancelAndJoin()
                runCurrent()
                assertEquals(
                    0,
                    appScope.coroutineContext.job.children
                        .count(),
                )
            } finally {
                appScope.cancel()
                stopKoin()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun appleUpdateChecksPreserveErrorsWhileSuccessfulActionsClearThem() =
        runTest {
            val subsystem = subsystem()
            val appScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
            startKoin {
                modules(
                    module {
                        single { subsystem }
                        single<CoroutineScope> { appScope }
                    },
                )
            }
            val facade = PluginAppleFacadeV1()
            val states = mutableListOf<PluginManagementStateV1>()
            val collection = backgroundScope.launch { facade.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                facade.reportOperationFailure()
                runCurrent()
                val error = assertNotNull(states.last().error)

                facade.checkUpdates(forceRefresh = false)
                runCurrent()
                assertEquals(error, states.last().error)
                assertFalse(states.last().busy)

                facade.openGitHubInstall()
                assertFails { facade.inspectGitHub("invalid repository") }
                runCurrent()
                assertEquals(error, states.last().error)
                assertNotNull(states.last().gitHubInstall?.error)
                assertFalse(states.last().busy)
                facade.cancelInstall()
                runCurrent()
                assertNull(states.last().gitHubInstall)
                assertEquals(error, states.last().error)

                assertFails { facade.inspect((root / "missing.fpp").toString()) }
                runCurrent()
                assertNotNull(states.last().error)

                val plugin = subsystem.authoring.create(UUID.randomUUID().toString())
                facade.cancelPluginUpdate(plugin.id)
                runCurrent()
                assertNull(states.last().error)
                assertEquals(1, states.last().authoredPlugins.size)

                facade.reportOperationFailure()
                facade.inspect(packagePath.toString())
                runCurrent()
                assertNull(states.last().error)
                assertNotNull(states.last().pendingInstall)
            } finally {
                collection.cancelAndJoin()
                appScope.cancel()
                stopKoin()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun allPluginSourcesShareItemsWithoutLosingInstalledMetadata() =
        runTest {
            val subsystem = subsystem()
            val presenter = testPluginManagementPresenter(subsystem, backgroundScope)
            try {
                presenter.inspect(packagePath.toString())
                presenter.confirmInstall()
                val installed =
                    presenter.state.value.plugins
                        .single()
                val imported = installed.copy(pluginId = "other.plugin")
                val authoring = AuthoredPlugin(installed.pluginId, "Edited name")
                val creating = AuthoredPlugin("local.ai.new", "New plugin")
                val state =
                    presenter.state.value.copy(
                        plugins = listOf(installed, imported),
                        authoredPlugins = listOf(authoring, creating),
                    )
                assertEquals(listOf(installed.pluginId, creating.id, imported.pluginId), state.items.map { it.pluginId })
                assertEquals(installed.copy(authoring = authoring), state.items.first())
                assertEquals(creating, state.items[1].authoring)
                assertEquals(UiText.Raw(creating.name), state.items[1].nameText)
                assertEquals(imported, state.items.last())
                assertEquals(installed.nameText, state.plugins.first().nameText)
                assertEquals(listOf(installed, imported), state.copy(authoredPlugins = emptyList()).items)
            } finally {
                presenter.close()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun installCancelAndUninstallExposeAccurateDesiredAndRunningState() =
        runTest {
            val firstSubsystem = subsystem()
            var firstPresenter: PluginManagementPresenterV1? = null
            try {
                val presenter = testPluginManagementPresenter(firstSubsystem, backgroundScope)
                firstPresenter = presenter
                presenter.inspect(packagePath.toString())
                assertNotNull(presenter.state.value.pendingInstall)
                assertFalse(presenter.state.value.busy)

                presenter.cancelInstall()
                assertNull(presenter.state.value.pendingInstall)

                presenter.inspect(packagePath.toString())
                presenter.confirmInstall()

                val desired =
                    presenter.state.value.plugins
                        .single()
                assertTrue(FileSystem.SYSTEM.exists(desired.iconPath.toPath()))
                assertTrue(desired.pluginId in firstSubsystem.running.value.plugins)
            } finally {
                firstPresenter?.close()
                firstSubsystem.runtimePool.close()
            }

            val restartedSubsystem = subsystem()
            var restartedPresenter: PluginManagementPresenterV1? = null
            try {
                val presenter = testPluginManagementPresenter(restartedSubsystem, backgroundScope)
                restartedPresenter = presenter
                val running =
                    presenter.state.value.plugins
                        .single()
                assertTrue(running.pluginId in restartedSubsystem.running.value.plugins)

                presenter.uninstall(running.pluginId)
                assertTrue(
                    presenter.state.value.plugins
                        .isEmpty(),
                )
            } finally {
                restartedPresenter?.close()
                restartedSubsystem.runtimePool.close()
            }
        }

    @Test
    fun unrelatedUpdatesPreserveTheInstallReviewUntilCancellation() =
        runTest {
            val subsystem = subsystem()
            val presenter = testPluginManagementPresenter(subsystem, backgroundScope)
            try {
                presenter.inspect(packagePath.toString())
                val review = assertNotNull(presenter.state.value.pendingInstall)

                presenter.checkUpdates()
                runCurrent()
                assertEquals(review, presenter.state.value.pendingInstall)

                val plugin = subsystem.authoring.create(UUID.randomUUID().toString())
                presenter.cancelPluginUpdate(plugin.id)
                runCurrent()
                assertEquals(review, presenter.state.value.pendingInstall)

                presenter.cancelInstall()
                runCurrent()
                assertNull(presenter.state.value.pendingInstall)
                assertFails { presenter.confirmInstall() }
            } finally {
                presenter.close()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun failedInspectionCannotLeaveAStalePreviewConfirmable() =
        runTest {
            val subsystem = subsystem()
            var presenter: PluginManagementPresenterV1? = null
            try {
                val activePresenter = testPluginManagementPresenter(subsystem, backgroundScope)
                presenter = activePresenter
                activePresenter.inspect(packagePath.toString())
                assertNotNull(activePresenter.state.value.pendingInstall)

                assertFails { activePresenter.inspect((root / "missing.fpp").toString()) }
                assertNull(activePresenter.state.value.pendingInstall)
                assertNotNull(activePresenter.state.value.error)
                assertFails { activePresenter.confirmInstall() }
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
            } finally {
                presenter?.close()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun closeDiscardsAnUnconfirmedInstallAndRejectsNewInspections() =
        runTest {
            val subsystem = subsystem()
            val presenter =
                testPluginManagementPresenter(subsystem, backgroundScope, operationDispatcher = StandardTestDispatcher(testScheduler))
            try {
                presenter.inspect(packagePath.toString())
                assertTrue(FileSystem.SYSTEM.exists(subsystem.stateStore.paths.incoming))

                presenter.close()
                runCurrent()

                assertNull(presenter.state.value.pendingInstall)
                assertFalse(FileSystem.SYSTEM.exists(subsystem.stateStore.paths.incoming))
                assertFails { presenter.inspect(packagePath.toString()) }
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
            } finally {
                presenter.close()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun closingDuringInspectionDiscardsTheLatePreview() =
        runTest {
            val subsystem = subsystem()
            val presenter =
                testPluginManagementPresenter(subsystem, backgroundScope, operationDispatcher = StandardTestDispatcher(testScheduler))
            try {
                val inspection = async(start = CoroutineStart.UNDISPATCHED) { presenter.inspect(packagePath.toString()) }
                presenter.close()
                inspection.await()
                runCurrent()

                assertNull(presenter.state.value.pendingInstall)
                assertFalse(FileSystem.SYSTEM.exists(subsystem.stateStore.paths.incoming))
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
            } finally {
                presenter.close()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun closingThePresenterHoldingAPreviewLetsAnotherPresenterInstall() =
        runTest {
            val subsystem = subsystem()
            val dispatcher = StandardTestDispatcher(testScheduler)
            val older = testPluginManagementPresenter(subsystem, backgroundScope, operationDispatcher = dispatcher)
            val newer = testPluginManagementPresenter(subsystem, backgroundScope, operationDispatcher = dispatcher)
            try {
                val review = older.inspect(packagePath.toString())
                assertFails { newer.inspect(packagePath.toString()) }
                assertEquals(review, older.state.value.pendingInstall)
                assertNull(newer.state.value.pendingInstall)
                older.close()
                runCurrent()

                assertNull(older.state.value.pendingInstall)
                newer.inspect(packagePath.toString())
                assertNotNull(newer.state.value.pendingInstall)
                assertTrue(FileSystem.SYSTEM.exists(subsystem.stateStore.paths.incoming))
                newer.confirmInstall()
                assertEquals(1, subsystem.running.value.plugins.size)
            } finally {
                older.close()
                newer.close()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun closeStopsThePresenterFromObservingGlobalPluginState() =
        runTest {
            val subsystem = subsystem()
            val presenter = testPluginManagementPresenter(subsystem, backgroundScope)
            try {
                presenter.inspect(packagePath.toString())
                presenter.confirmInstall()
                val installed =
                    presenter.state.value.plugins
                        .single()
                assertTrue(installed.pluginId in subsystem.running.value.plugins)

                presenter.close()
                subsystem.stateStore.uninstall(installed.pluginId)
                runCurrent()

                assertEquals(
                    installed,
                    presenter.state.value.plugins
                        .single(),
                )
                assertTrue(installed.pluginId in subsystem.running.value.plugins)
            } finally {
                presenter.close()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun newGuestPluginInstallAddsDefaultTabsWhenCheckedAndSkipsWhenUnchecked() =
        runTest {
            val guestPackage = root / "guest-plugin-v1.fpp"
            writeGuestPluginPackage(guestPackage, version = "1.0.0")
            val subsystem = subsystem()
            val registry = testPluginRegistry(subsystem, backgroundScope)
            val homeSlots = mutableListOf<Pair<String, String>>()
            val observer =
                backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    registry.platforms.collect { platforms ->
                        val activeGuestPlatformIds =
                            platforms.mapNotNull { spec -> spec.platformId.takeIf { spec.standaloneGuestHost != null } }.toSet()
                        homeSlots.removeAll { (ownerPlatformId, _) -> ownerPlatformId !in activeGuestPlatformIds }
                    }
                }
            val presenter =
                PluginManagementPresenterV1(
                    subsystem = subsystem,
                    scope = backgroundScope,
                    registry = { registry },
                    accounts = { PluginTestAccounts() },
                    addGuestPluginDefaultTabs = { platformId ->
                        val defaults =
                            registry.platforms.value
                                .firstOrNull { it.platformId == platformId && it.standaloneGuestHost != null }
                                ?.guestDefaultTabs
                                .orEmpty()
                        defaults.forEach { candidate ->
                            val item = platformId to candidate.id
                            if (item !in homeSlots) homeSlots += item
                        }
                    },
                )
            try {
                // Non-guest plugin does not offer default guest tabs.
                val regularReview = presenter.inspect(packagePath.toString())
                assertEquals(emptyList(), regularReview.defaultGuestTabTitles)
                assertFalse(regularReview.canAutoAddDefaultTabs)
                presenter.cancelInstall()

                // 1. Inspect fresh guest plugin -> defaultGuestTabTitles == listOf("Popular")
                val review = presenter.inspect(guestPackage.toString())
                assertEquals(listOf("Popular"), review.defaultGuestTabTitles)
                assertTrue(review.canAutoAddDefaultTabs)

                // 2. confirmInstall(addDefaultTabs = false) -> homeSlots unchanged
                presenter.confirmInstall(addDefaultTabs = false)
                runCurrent()
                assertTrue(homeSlots.isEmpty())
                val firstSource = registry.require("MangaGuest").guestDataSource("api.manga.example", "en")

                // 3. Uninstall, re-inspect, confirmInstall(addDefaultTabs = true) -> homeSlots contains GuestPlugin slot
                presenter.uninstall(review.pluginId)
                runCurrent()
                val secondReview = presenter.inspect(guestPackage.toString())
                assertEquals(listOf("Popular"), secondReview.defaultGuestTabTitles)
                presenter.confirmInstall(addDefaultTabs = true)
                runCurrent()
                assertNotSame(firstSource, registry.require("MangaGuest").guestDataSource("api.manga.example", "en"))
                assertEquals(1, homeSlots.size)
                assertEquals("MangaGuest", homeSlots.single().first)
                assertTrue(homeSlots.single().second.endsWith(":MangaGuest:api.manga.example:popular"))

                // 4. Uninstall -> GuestPlugin slot automatically removed from homeSlots
                presenter.uninstall(review.pluginId)
                runCurrent()
                assertTrue(homeSlots.isEmpty())
            } finally {
                observer.cancel()
                presenter.close()
                subsystem.runtimePool.close()
            }
        }

    @Test
    fun upgradeDoesNotOfferOrReAddGuestDefaultTabs() =
        runTest {
            val v1Package = root / "guest-plugin-1.0.0.fpp"
            val v2Package = root / "guest-plugin-1.1.0.fpp"
            writeGuestPluginPackage(v1Package, version = "1.0.0")
            writeGuestPluginPackage(v2Package, version = "1.1.0")
            val subsystem = subsystem()
            val registry = testPluginRegistry(subsystem, backgroundScope)
            val addedPlatforms = mutableListOf<String>()
            val presenter =
                PluginManagementPresenterV1(
                    subsystem = subsystem,
                    scope = backgroundScope,
                    registry = { registry },
                    accounts = { PluginTestAccounts() },
                    addGuestPluginDefaultTabs = { platformId -> addedPlatforms += platformId },
                )
            try {
                val initialReview = presenter.inspect(v1Package.toString())
                assertEquals(listOf("Popular"), initialReview.defaultGuestTabTitles)
                presenter.confirmInstall(addDefaultTabs = false)
                assertTrue(addedPlatforms.isEmpty())
                val firstSource = registry.require("MangaGuest").guestDataSource("api.manga.example", "en")

                val upgradeReview = presenter.inspect(v2Package.toString())
                assertEquals(emptyList(), upgradeReview.defaultGuestTabTitles)
                assertFalse(upgradeReview.canAutoAddDefaultTabs)
                presenter.confirmInstall(addDefaultTabs = true)
                assertTrue(addedPlatforms.isEmpty())
                assertNotSame(firstSource, registry.require("MangaGuest").guestDataSource("api.manga.example", "en"))
            } finally {
                presenter.close()
                subsystem.runtimePool.close()
            }
        }

    private fun writeGuestPluginPackage(
        path: Path,
        version: String,
    ) {
        val manifest =
            """
            {
              "schemaVersion": 1,
              "apiVersion": 2,
              "id": "dev.dimension.flare.test.guest.plugin",
              "version": "$version",
              "defaultLocale": "en",
              "name": "Guest manga plugin",
              "permissions": {
                "httpOrigins": ["https://api.manga.example"]
              },
              "platform": {
                "id": "MangaGuest",
                "name": "Manga Guest",
                "loginMethods": [],
                "guest": {
                  "enabled": true,
                  "origin": "https://api.manga.example"
                },
                "capabilities": {
                  "flare.datasource.timeline/v1": {
                    "operations": { "page": { "directions": ["refresh", "older"] } }
                  }
                },
                "timelines": [
                  { "id": "popular", "title": "Popular", "defaultForNewAccount": true },
                  { "id": "latest", "title": "Latest", "defaultForNewAccount": false }
                ]
              }
            }
            """.trimIndent()
        val script =
            """
            defineFlareSocialPlugin({
              capabilities: {
                timeline: { async page(request) { return { items: [] }; } },
              },
            });
            """.trimIndent()
        TestFppFactory.write(path, TestFppFactory.validEntries(manifest = manifest, script = script))
    }

    private fun subsystem(): PluginSubsystemV1 =
        PluginSubsystemV1(
            appFiles =
                object : AppFileStore {
                    override val fileSystem: FileSystem = FileSystem.SYSTEM

                    override fun directory(name: String): Path = root / name
                },
            pendingStore = MemoryPendingStore(),
        )
}

private class MemoryPendingStore : PluginOAuthPendingStoreV1 {
    override suspend fun save(pending: PluginOAuthPendingV1) = Unit

    override suspend fun load(flowId: String): PluginOAuthPendingV1? = null

    override suspend fun consume(pending: PluginOAuthPendingV1): Boolean = false
}
