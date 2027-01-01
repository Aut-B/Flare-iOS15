package dev.dimension.flare.feature.plugin.management

import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.io.AppFileStore
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.feature.plugin.PluginSubsystemV1
import dev.dimension.flare.feature.plugin.github.GitHubPluginClient
import dev.dimension.flare.feature.plugin.github.testGitHubTrees
import dev.dimension.flare.feature.plugin.installer.PluginInstallWarningTypeV1
import dev.dimension.flare.feature.plugin.installer.TestFppFactory
import dev.dimension.flare.feature.plugin.lifecycle.PluginInstallSourceV1
import dev.dimension.flare.feature.plugin.login.PluginOAuthPendingStoreV1
import dev.dimension.flare.feature.plugin.login.PluginOAuthPendingV1
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplace
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplaceEntryV1
import dev.dimension.flare.ui.model.PluginMediaPermissions
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.model.withProxy
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginGitHubManagementTest {
    private val fileSystem = FileSystem.SYSTEM
    private lateinit var root: Path
    private lateinit var client: GitHubPluginClient
    private var repositoryId = 42L
    private var tags = listOf("v1.0.0" to FIRST_SHA)
    private val archives = mutableMapOf<String, ByteArray>()
    private var downloads = 0
    private var treeRequests = 0
    private var historyDate: String? = null
    private var historyRequests = 0
    private var marketplaceRelease = """"version":"1.0.0","updatedAt":"2026-11-09","commitSha":"$FIRST_SHA","""
    private var reportedArchiveSize: Long? = null
    private var blocked = false
    private val downloadStarted = CompletableDeferred<Unit>()
    private var downloadRelease: CompletableDeferred<Unit>? = null
    private var catalogStarted: CompletableDeferred<Unit>? = null
    private var catalogRelease: CompletableDeferred<Unit>? = null
    private var catalogStatus: HttpStatusCode? = null

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("plugin-github-management").toOkioPath()
        archives[FIRST_SHA] = archive("1.0.0")
        client = createClient()
    }

    private fun createClient() =
        GitHubPluginClient(
            MockEngine { request ->
                when {
                    request.url.encodedPath.endsWith("/tags") -> {
                        respond(tags.joinToString(",", "[", "]") { (tag, sha) -> """{"name":"$tag","commit":{"sha":"$sha"}}""" })
                    }

                    "/git/trees/" in request.url.encodedPath -> {
                        treeRequests++
                        val trees = archives.flatMap { (sha, bytes) -> testGitHubTrees(bytes, sha).entries }.associate { it.toPair() }
                        val response = trees[request.url.encodedPath.substringAfterLast('/')]
                        if (response == null) respond("{}", HttpStatusCode.NotFound) else respond(response)
                    }

                    "/zipball/" in request.url.encodedPath -> {
                        downloads++
                        if (blocked) {
                            downloadStarted.complete(Unit)
                            downloadRelease?.await() ?: awaitCancellation()
                        }
                        val bytes = archives[request.url.encodedPath.substringAfterLast('/')]
                        if (bytes == null) {
                            respond("", HttpStatusCode.NotFound)
                        } else {
                            respond(
                                bytes,
                                headers =
                                    reportedArchiveSize?.let { headersOf(HttpHeaders.ContentLength, it.toString()) } ?: headersOf(),
                            )
                        }
                    }

                    "/commits/" in request.url.encodedPath -> {
                        historyRequests++
                        val date = historyDate ?: return@MockEngine respond("{}", HttpStatusCode.NotFound)
                        val sha = request.url.encodedPath.substringAfterLast('/')
                        respond(
                            """{"sha":"$sha","parents":[],"commit":{"committer":{"date":"${date}T12:00:00Z"}},"files":[{"filename":"plugin.js","status":"added","changes":1}]}""",
                        )
                    }

                    else -> {
                        catalogStarted?.complete(Unit)
                        catalogRelease?.await()
                        catalogStatus?.let { return@MockEngine respond("{}", it) }
                        respond("""{"id":$repositoryId,"name":"repo","owner":{"login":"owner"},"private":false}""")
                    }
                }
            },
        )

    @AfterTest
    fun tearDown() {
        client.close()
        fileSystem.deleteRecursively(root, mustExist = false)
    }

    @Test
    fun githubInstallFailureDoesNotPublishAnErrorOnTheManagementPage() =
        runBlocking {
            for (status in listOf(
                HttpStatusCode.TooManyRequests,
                HttpStatusCode.Forbidden,
                HttpStatusCode.NotFound,
                HttpStatusCode.ServiceUnavailable,
            )) {
                client.close()
                client = createClient()
                withPresenter { subsystem, presenter ->
                    catalogStatus = status
                    presenter.openGitHubInstall()
                    assertFails { presenter.inspectGitHub(REPOSITORY_URL) }
                    val error =
                        assertNotNull(
                            presenter.state.value.gitHubInstall
                                ?.error,
                        )
                    assertNull(presenter.state.value.error)
                    assertFalse(presenter.state.value.busy)
                    assertFalse(assertNotNull(presenter.state.value.gitHubInstall).busy)
                    assertNull(presenter.state.value.pendingInstall)
                    subsystem.authoring.create(UUID.randomUUID().toString())
                    presenter.checkUpdates()
                    assertEquals(
                        error,
                        presenter.state.value.gitHubInstall
                            ?.error,
                    )
                    presenter.cancelInstall()
                    assertNull(presenter.state.value.gitHubInstall)
                    assertNull(presenter.state.value.error)
                    presenter.openGitHubInstall()
                    assertNull(
                        presenter.state.value.gitHubInstall
                            ?.error,
                    )
                }
            }
            withPresenter { _, presenter ->
                catalogStatus = null
                presenter.inspectGitHub(REPOSITORY_URL)
                assertNull(
                    presenter.state.value.gitHubInstall
                        ?.error,
                )
                presenter.confirmInstall()
                assertNull(presenter.state.value.gitHubInstall)
                assertNull(presenter.state.value.pendingInstall)
            }
        }

    @Test
    fun queuedConfirmationDoesNotReopenTheCompletedDialog() =
        runBlocking {
            withPresenter { subsystem, presenter ->
                presenter.inspectGitHub(REPOSITORY_URL)
                subsystem.mutationMutex.lock()
                val first = launch(start = CoroutineStart.UNDISPATCHED) { presenter.confirmInstall() }
                val second = launch(start = CoroutineStart.UNDISPATCHED) { assertFails { presenter.confirmInstall() } }
                subsystem.mutationMutex.unlock()
                first.join()
                second.join()
                assertNull(presenter.state.value.gitHubInstall)
                assertNull(presenter.state.value.pendingInstall)
                assertNull(presenter.state.value.error)
                assertEquals(1, subsystem.stateStore.desired.value.plugins.size)
            }
        }

    @Test
    fun githubCommitRechecksOwnershipAfterInspection() =
        runBlocking {
            withPresenter { subsystem, presenter ->
                val key = UUID.randomUUID().toString()
                val plugin = subsystem.authoring.create(key)
                subsystem.authoring.delete(plugin.id)
                archives[FIRST_SHA] = archive("1.0.0", id = plugin.id)
                presenter.inspectGitHub(REPOSITORY_URL)
                val review = assertNotNull(presenter.state.value.pendingInstall)
                val recreated = subsystem.authoring.create(key)

                assertFailsWith<IllegalStateException> { presenter.confirmInstall() }
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
                assertEquals(recreated, subsystem.authoring.read(plugin.id).plugin)
                assertEquals(review, presenter.state.value.pendingInstall)
                assertNotNull(
                    presenter.state.value.gitHubInstall
                        ?.error,
                )
                assertNull(presenter.state.value.error)
                assertFalse(presenter.state.value.busy)
                presenter.cancelInstall()
                assertNull(presenter.state.value.pendingInstall)

                archives[FIRST_SHA] = archive("1.0.0")
                install(presenter)
                assertEquals(
                    PLUGIN_ID,
                    presenter.state.value.items
                        .filter { it.authoring == null }
                        .single()
                        .pluginId,
                )
                assertNull(presenter.state.value.error)
            }
        }

    @Test
    fun confirmedUpdateRevokesCachedMediaImmediately() =
        runBlocking {
            archives[FIRST_SHA] = archive("1.0.0", mediaNetwork = true)
            val cache = createSampleUser().copy(pluginId = PLUGIN_ID).encodeJson()
            withPresenter { _, presenter -> install(presenter) }
            archives[SECOND_SHA] = archive("1.1.0")
            tags = listOf("v1.0.0" to FIRST_SHA, "v1.1.0" to SECOND_SHA)
            withPresenter { _, presenter ->
                assertTrue(PluginMediaPermissions.isAllowed(PLUGIN_ID))
                assertNotNull(cache.decodeJson<UiProfile>().withProxy(ProxyRef.Global).avatar)
                presenter.checkUpdates()
                presenter.inspectGitHubUpdate(PLUGIN_ID)
                presenter.confirmInstall()
                assertFalse(PluginMediaPermissions.isAllowed(PLUGIN_ID))
                assertNull(cache.decodeJson<UiProfile>().withProxy(ProxyRef.Global).avatar)
            }
            withPresenter { _, _ ->
                assertFalse(PluginMediaPermissions.isAllowed(PLUGIN_ID))
                assertNull(cache.decodeJson<UiProfile>().withProxy(ProxyRef.Global).avatar)
            }
        }

    @Test
    fun uninstallRevokesCachedMediaImmediately() =
        runBlocking {
            archives[FIRST_SHA] = archive("1.0.0", mediaNetwork = true)
            withPresenter { subsystem, presenter ->
                install(presenter)
                assertTrue(PluginMediaPermissions.isAllowed(PLUGIN_ID))
                presenter.uninstall(PLUGIN_ID)
                assertFalse(PluginMediaPermissions.isAllowed(PLUGIN_ID))
                assertTrue(
                    subsystem.running.value.plugins
                        .isEmpty(),
                )
            }
            withPresenter { _, _ -> assertFalse(PluginMediaPermissions.isAllowed(PLUGIN_ID)) }
        }

    @Test
    fun githubInstallOnlyRunsAfterConfirmation() =
        runBlocking {
            withPresenter { subsystem, presenter ->
                presenter.inspectGitHub("$REPOSITORY_URL.git")
                assertEquals(
                    REPOSITORY_URL,
                    presenter.state.value.pendingInstall
                        ?.sourceUrl,
                )
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
                presenter.cancelInstall()
                assertNull(presenter.state.value.pendingInstall)
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )

                presenter.inspectGitHub(REPOSITORY_URL)
                presenter.confirmInstall()
                assertFalse(
                    subsystem.running.value.plugins
                        .isEmpty(),
                )

                val source =
                    assertIs<PluginInstallSourceV1.GitHub>(
                        subsystem.stateStore.desired.value.plugins.values
                            .single()
                            .source,
                    )
                assertEquals(42L, source.repository.id)
                assertEquals("v1.0.0", source.tag)
                assertEquals(FIRST_SHA, source.commitSha)
            }
            withPresenter { subsystem, presenter ->
                assertEquals(
                    "1.0.0",
                    subsystem.running.value.plugins.values
                        .single()
                        .installed.version,
                )
            }
        }

    @Test
    fun installResolvesTheLatestStableVersionAfreshBeforePermissionReview() =
        runBlocking {
            withPresenter { subsystem, presenter ->
                presenter.inspectGitHub(REPOSITORY_URL)
                assertEquals("1.0.0", assertNotNull(presenter.state.value.pendingInstall).version)
                presenter.cancelInstall()

                tags = listOf("v1.2.0" to FIRST_SHA, "v2.0.0-beta.1" to FIRST_SHA, "v1.10.0" to SECOND_SHA)
                archives[FIRST_SHA] = archive("1.2.0")
                archives[SECOND_SHA] = archive("1.10.0", addedPermission = true)
                presenter.inspectGitHub(REPOSITORY_URL)
                val review = assertNotNull(presenter.state.value.pendingInstall)
                assertEquals("1.10.0", review.version)
                assertEquals(REPOSITORY_URL, review.sourceUrl)
                assertTrue(review.permissions.any { it.origin == "https://auth.example" })
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
                assertFalse(presenter.state.value.busy)
                assertEquals(2, downloads)

                presenter.confirmInstall()
                val installed =
                    subsystem.stateStore.desired.value.plugins.values
                        .single()
                val source = assertIs<PluginInstallSourceV1.GitHub>(installed.source)
                assertEquals("1.10.0", installed.version)
                assertEquals("v1.10.0", source.tag)
                assertEquals(SECOND_SHA, source.commitSha)
                assertNull(presenter.state.value.pendingInstall)
            }
        }

    @Test
    fun catalogFailuresDiscardPreviousReviewsForBothInstallsAndUpdatesAndAllowRetry() =
        runBlocking {
            withPresenter { subsystem, presenter ->
                install(presenter)
                val installed = subsystem.stateStore.desired.value.plugins
                tags = listOf("v1.1.0" to SECOND_SHA)
                archives[SECOND_SHA] = archive("1.1.0")
                for (update in listOf(false, true)) {
                    catalogStatus = null
                    presenter.inspectGitHub(REPOSITORY_URL)
                    assertNotNull(presenter.state.value.pendingInstall)
                    catalogStatus = HttpStatusCode.ServiceUnavailable
                    assertFails {
                        if (update) presenter.inspectGitHubUpdate(PLUGIN_ID) else presenter.inspectGitHub(REPOSITORY_URL)
                    }
                    assertNull(presenter.state.value.pendingInstall)
                    if (update) {
                        assertNotNull(presenter.state.value.error)
                    } else {
                        assertNotNull(
                            presenter.state.value.gitHubInstall
                                ?.error,
                        )
                        assertNull(presenter.state.value.error)
                    }
                    assertFalse(presenter.state.value.busy)
                    assertFalse(fileSystem.exists(subsystem.stateStore.paths.incoming))
                    assertFails { presenter.confirmInstall() }
                    assertEquals(installed, subsystem.stateStore.desired.value.plugins)
                    presenter.cancelInstall()
                }
                catalogStatus = null
                val previousError = presenter.state.value.error
                presenter.inspectGitHub(REPOSITORY_URL)
                assertEquals(previousError, presenter.state.value.error)
                assertNull(
                    presenter.state.value.gitHubInstall
                        ?.error,
                )
                presenter.confirmInstall()
                assertEquals(
                    "1.1.0",
                    subsystem.stateStore.desired.value.plugins.values
                        .single()
                        .version,
                )
            }
        }

    @Test
    fun invalidLatestVersionFailsWithoutFallingBackOrInstallingAndCanBeRetried() =
        runBlocking {
            tags = listOf("v1.0.0" to FIRST_SHA, "v1.1.0" to SECOND_SHA)
            withPresenter { subsystem, presenter ->
                assertFails { presenter.inspectGitHub(REPOSITORY_URL) }
                assertNull(presenter.state.value.pendingInstall)
                assertEquals(1, downloads)

                archives[SECOND_SHA] = "invalid ZIP".encodeToByteArray()
                assertFails { presenter.inspectGitHub(REPOSITORY_URL) }
                assertNull(presenter.state.value.pendingInstall)
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )

                archives[SECOND_SHA] = archive("1.1.0")
                presenter.inspectGitHub(REPOSITORY_URL)
                assertEquals("1.1.0", assertNotNull(presenter.state.value.pendingInstall).version)
                assertNull(presenter.state.value.error)
                presenter.cancelInstall()
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
                assertFalse(fileSystem.exists(subsystem.stateStore.paths.incoming))
            }
        }

    @Test
    fun updateChecksDoNotDownloadAndConfirmedUpdatesReplaceTheRunningVersion() =
        runBlocking {
            withPresenter { _, presenter -> install(presenter) }
            archives[SECOND_SHA] = archive("1.1.0", addedPermission = true)
            tags = listOf("v1.0.0" to FIRST_SHA, "v1.1.0" to SECOND_SHA)
            withPresenter { subsystem, presenter ->
                val before = downloads
                presenter.checkUpdates(forceRefresh = false)
                assertNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )
                presenter.checkUpdates()
                assertEquals(before, downloads)
                assertEquals(
                    "1.1.0",
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate
                        ?.version,
                )
                assertEquals(
                    "1.0.0",
                    subsystem.stateStore.desired.value.plugins.values
                        .single()
                        .version,
                )

                presenter.inspectGitHubUpdate(PLUGIN_ID)
                val review = assertNotNull(presenter.state.value.pendingInstall)
                assertTrue(review.warnings.any { it.type == PluginInstallWarningTypeV1.AddedPermission })
                assertEquals(
                    "1.0.0",
                    subsystem.stateStore.desired.value.plugins.values
                        .single()
                        .version,
                )
                presenter.cancelInstall()
                presenter.inspectGitHubUpdate(PLUGIN_ID)
                presenter.confirmInstall()

                assertEquals(
                    "1.1.0",
                    subsystem.stateStore.desired.value.plugins.values
                        .single()
                        .version,
                )
                assertEquals(
                    "1.1.0",
                    subsystem.running.value.plugins.values
                        .single()
                        .installed.version,
                )
                assertNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )
            }
            withPresenter { subsystem, _ ->
                assertEquals(
                    "1.1.0",
                    subsystem.running.value.plugins.values
                        .single()
                        .installed.version,
                )
            }
        }

    @Test
    fun rewrittenTagsAreOfferedAsExplicitReinstalls() =
        runBlocking {
            withPresenter { _, presenter -> install(presenter) }
            archives[SECOND_SHA] = archive("1.0.0", addedPermission = true)
            tags = listOf("v1.0.0" to SECOND_SHA)
            withPresenter { subsystem, presenter ->
                presenter.checkUpdates()
                assertEquals(
                    "v1.0.0",
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate
                        ?.tag,
                )
                presenter.inspectGitHubUpdate(PLUGIN_ID)
                assertTrue(
                    assertNotNull(presenter.state.value.pendingInstall).warnings.any { it.type == PluginInstallWarningTypeV1.TagMoved },
                )
                presenter.cancelInstall()
                assertEquals(
                    FIRST_SHA,
                    (
                        subsystem.stateStore.desired.value.plugins.values
                            .single()
                            .source as PluginInstallSourceV1.GitHub
                    ).commitSha,
                )
            }
        }

    @Test
    fun failedUpdatesCannotLeaveAConfirmablePreviewOrReplaceTheWorkingPackage() =
        runBlocking {
            withPresenter { _, presenter -> install(presenter) }
            tags = listOf("v1.1.0" to SECOND_SHA)
            archives[SECOND_SHA] = archive("1.1.0", id = "different.plugin")
            withPresenter { subsystem, presenter ->
                val installed =
                    subsystem.stateStore.desired.value.plugins.values
                        .single()
                presenter.checkUpdates()
                assertFails { presenter.inspectGitHubUpdate(PLUGIN_ID) }
                assertNull(presenter.state.value.pendingInstall)
                assertNotNull(presenter.state.value.error)
                assertFails { presenter.confirmInstall() }
                assertEquals(
                    installed,
                    subsystem.stateStore.desired.value.plugins.values
                        .single(),
                )
                assertEquals(
                    installed,
                    subsystem.running.value.plugins.values
                        .single()
                        .installed,
                )
            }
        }

    @Test
    fun repositoryReplacementAndDeletedVersionsClearCandidatesAndReportIssues() =
        runBlocking {
            archives[SECOND_SHA] = archive("1.1.0")
            withPresenter { _, presenter -> install(presenter) }
            tags = listOf("v1.1.0" to SECOND_SHA)
            withPresenter { _, presenter ->
                presenter.checkUpdates()
                assertNotNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )
                repositoryId = 999
                presenter.checkUpdates()
                assertTrue(
                    presenter.state.value.issues
                        .any { it.code == "update.failed" && it.pluginId == PLUGIN_ID },
                )
                assertNull(presenter.state.value.error)
                assertFalse(presenter.state.value.busy)
                assertNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )
                repositoryId = 42
                presenter.checkUpdates()
                assertTrue(
                    presenter.state.value.issues
                        .none { it.code == "update.failed" },
                )
                assertNotNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )
            }
            repositoryId = 42
            tags = emptyList()
            withPresenter { _, presenter ->
                presenter.checkUpdates()
                assertTrue(
                    presenter.state.value.issues
                        .any { it.code == "update.failed" && it.pluginId == PLUGIN_ID },
                )
                assertNull(presenter.state.value.error)
                assertNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )
            }
            tags = listOf("v0.9.0" to FIRST_SHA)
            withPresenter { _, presenter ->
                presenter.checkUpdates()
                assertNull(presenter.state.value.error)
                assertNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )
            }
        }

    @Test
    fun updateChecksReportIssuesWithoutBlockingTheManagementPage() =
        runBlocking {
            archives[SECOND_SHA] = archive("1.1.0")
            withPresenter { _, presenter ->
                install(presenter)
                tags = listOf("v1.1.0" to SECOND_SHA)
                catalogStarted = CompletableDeferred()
                catalogRelease = CompletableDeferred()
                val check = launch { presenter.checkUpdates() }
                try {
                    withTimeout(10_000) { catalogStarted!!.await() }
                    assertFalse(presenter.state.value.busy)
                    assertNull(presenter.state.value.error)
                    catalogRelease!!.complete(Unit)
                    check.join()
                    assertEquals(
                        "v1.1.0",
                        presenter.state.value.plugins
                            .single()
                            .availableUpdate
                            ?.tag,
                    )
                    assertFalse(presenter.state.value.busy)
                    assertNull(presenter.state.value.error)
                } finally {
                    check.cancelAndJoin()
                }

                catalogStatus = HttpStatusCode.TooManyRequests
                presenter.checkUpdates()
                assertFalse(presenter.state.value.busy)
                assertTrue(
                    presenter.state.value.issues
                        .any { it.code == "update.failed" && it.pluginId == PLUGIN_ID },
                )
                assertNull(presenter.state.value.error)
                assertNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )

                presenter.reportOperationFailure()
                val error = presenter.state.value.error
                presenter.checkUpdates()
                assertEquals(error, presenter.state.value.error)
            }
        }

    @Test
    fun slowUpdateChecksDoNotBlockFileInstallsOrRestoreStaleCandidates() =
        runBlocking {
            withPresenter { _, presenter ->
                install(presenter)
                val replacement = root / "replacement.fpp"
                TestFppFactory.write(
                    replacement,
                    TestFppFactory.validEntries(
                        manifest = TestFppFactory.validManifest.replace("\"version\": \"1.0.0\"", "\"version\": \"1.1.0\""),
                    ),
                )
                tags = listOf("v1.1.0" to SECOND_SHA)
                catalogStarted = CompletableDeferred()
                catalogRelease = CompletableDeferred()
                val check = launch { presenter.checkUpdates() }
                try {
                    withTimeout(10_000) { catalogStarted!!.await() }
                    withTimeout(10_000) {
                        presenter.inspect(replacement.toString())
                        presenter.confirmInstall()
                    }
                    catalogRelease!!.complete(Unit)
                    check.join()
                    val installed =
                        presenter.state.value.plugins
                            .single()
                    assertEquals("1.1.0", installed.version)
                    assertNull(installed.sourceUrl)
                    assertNull(installed.availableUpdate)
                    assertNull(presenter.state.value.error)
                } finally {
                    check.cancelAndJoin()
                }
            }
        }

    @Test
    fun cancellingAnUpdateCheckPreservesStateAndAllowsTheNextAction() =
        runBlocking {
            withPresenter { _, presenter ->
                install(presenter)
                presenter.reportOperationFailure()
                val previous = presenter.state.value
                catalogStarted = CompletableDeferred()
                catalogRelease = CompletableDeferred()
                val check = launch { presenter.checkUpdates() }
                try {
                    withTimeout(10_000) { catalogStarted!!.await() }
                    assertEquals(previous, presenter.state.value)
                } finally {
                    check.cancelAndJoin()
                }
                assertTrue(check.isCancelled)
                assertEquals(previous, presenter.state.value)

                catalogRelease = null
                presenter.inspectGitHub(REPOSITORY_URL)
                assertNotNull(presenter.state.value.pendingInstall)
                assertEquals(previous.error, presenter.state.value.error)
                assertNull(
                    presenter.state.value.gitHubInstall
                        ?.error,
                )
            }
        }

    @Test
    fun cancelledDownloadClearsTheOldPreviewAndKeepsTheInstalledPackage() =
        runBlocking {
            withPresenter { _, presenter -> install(presenter) }
            withPresenter { subsystem, presenter ->
                presenter.inspectGitHub(REPOSITORY_URL)
                assertNotNull(presenter.state.value.pendingInstall)
                blocked = true
                val job = launch { presenter.inspectGitHub(REPOSITORY_URL) }
                downloadStarted.await()
                assertTrue(assertNotNull(presenter.state.value.gitHubInstall).busy)
                presenter.openGitHubInstall()
                assertTrue(assertNotNull(presenter.state.value.gitHubInstall).busy)
                assertFalse(presenter.state.value.busy)
                assertNull(presenter.state.value.error)
                job.cancelAndJoin()
                assertFalse(assertNotNull(presenter.state.value.gitHubInstall).busy)
                assertNull(
                    presenter.state.value.gitHubInstall
                        ?.error,
                )
                assertNull(presenter.state.value.pendingInstall)
                assertFalse(presenter.state.value.busy)
                assertFalse(fileSystem.exists(subsystem.stateStore.paths.incoming))
                assertFails { presenter.confirmInstall() }
                assertEquals(
                    "1.0.0",
                    subsystem.stateStore.desired.value.plugins.values
                        .single()
                        .version,
                )
            }
        }

    private suspend fun install(presenter: PluginManagementPresenterV1) {
        presenter.inspectGitHub(REPOSITORY_URL)
        presenter.confirmInstall()
    }

    @Test
    fun pluginsInOneRepositoryHaveIndependentVersionsUpdatesAndUninstalls() =
        runBlocking {
            tags = listOf("v9.0.0" to FIRST_SHA)
            archives[FIRST_SHA] = multiPluginArchive("1.0.0", "3.2.0")
            withPresenter { subsystem, presenter ->
                presenter.inspectGitHub("$REPOSITORY_URL?path=/plugins/first")
                presenter.confirmInstall()
                presenter.inspectGitHub("$REPOSITORY_URL?path=/plugins/second")
                presenter.confirmInstall()
                val second =
                    subsystem.stateStore.desired.value.plugins
                        .getValue("$PLUGIN_ID.second")
                assertEquals("3.2.0", second.version)
                assertEquals("plugins/second", (second.source as PluginInstallSourceV1.GitHub).path)
                assertEquals(
                    "$REPOSITORY_URL/tree/$FIRST_SHA/plugins/second",
                    presenter.state.value.plugins
                        .single { it.pluginId == second.pluginId }
                        .repositoryWebUrl,
                )
                assertEquals(
                    "/plugins/second",
                    Url(
                        presenter.state.value.plugins
                            .single { it.pluginId == second.pluginId }
                            .sourceUrl!!,
                    ).parameters["path"],
                )

                tags = listOf("v9.1.0" to SECOND_SHA)
                archives[SECOND_SHA] = multiPluginArchive("1.1.0", "3.2.0")
                val before = downloads
                presenter.checkUpdates()
                assertEquals(before, downloads)
                assertNotNull(
                    presenter.state.value.plugins
                        .single { it.pluginId == "$PLUGIN_ID.first" }
                        .availableUpdate,
                )
                assertNull(
                    presenter.state.value.plugins
                        .single { it.pluginId == second.pluginId }
                        .availableUpdate,
                )
                val requests = treeRequests
                presenter.checkUpdates()
                assertEquals(requests, treeRequests)
                assertEquals(
                    second,
                    subsystem.stateStore.desired.value.plugins
                        .getValue(second.pluginId),
                )
                presenter.inspectGitHubUpdate("$PLUGIN_ID.first")
                assertEquals("1.1.0", assertNotNull(presenter.state.value.pendingInstall).version)
                presenter.confirmInstall()
                assertEquals(
                    second,
                    subsystem.stateStore.desired.value.plugins
                        .getValue(second.pluginId),
                )
                presenter.uninstall("$PLUGIN_ID.first")
                assertEquals(setOf(second.pluginId), subsystem.running.value.plugins.keys)
            }
        }

    @Test
    fun samePackageAtANewerSnapshotDoesNotOfferUpdatesOrRewriteInstalledProvenance() =
        runBlocking {
            withPresenter { subsystem, presenter ->
                install(presenter)
                val installed =
                    subsystem.stateStore.desired.value.plugins
                        .getValue(PLUGIN_ID)
                archives[SECOND_SHA] = archive("1.0.0")
                tags = listOf("v8.0.0" to SECOND_SHA)
                presenter.checkUpdates()
                assertNull(
                    presenter.state.value.plugins
                        .single()
                        .availableUpdate,
                )
                assertEquals(1, downloads)
                assertEquals(
                    installed,
                    subsystem.stateStore.desired.value.plugins
                        .getValue(PLUGIN_ID),
                )
                assertTrue(
                    presenter.state.value.issues
                        .isEmpty(),
                )
            }
        }

    @Test
    fun largeRepositoryConfirmationIsScopedToThePinnedInstallAndCanBeCancelled() =
        runBlocking {
            reportedArchiveSize = 21L * 1024 * 1024
            withPresenter { subsystem, presenter ->
                presenter.inspectGitHub(REPOSITORY_URL)
                assertTrue(presenter.state.value.needsRepositoryDownloadConfirmation)
                assertNull(presenter.state.value.pendingInstall)
                assertTrue(fileSystem.list(subsystem.stateStore.paths.staging).isEmpty())
                presenter.cancelRepositoryDownload()
                assertFalse(presenter.state.value.needsRepositoryDownloadConfirmation)
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
                assertFails { presenter.confirmRepositoryDownload() }
                presenter.inspectGitHub(REPOSITORY_URL)
                tags = listOf("v9.0.0" to SECOND_SHA)
                archives[SECOND_SHA] = archive("3.0.0")
                presenter.confirmRepositoryDownload()
                assertFalse(presenter.state.value.needsRepositoryDownloadConfirmation)
                assertEquals("1.0.0", assertNotNull(presenter.state.value.pendingInstall).version)
                presenter.confirmInstall()
                assertEquals(
                    FIRST_SHA,
                    (
                        subsystem.stateStore.desired.value.plugins
                            .getValue(PLUGIN_ID)
                            .source as PluginInstallSourceV1.GitHub
                    ).commitSha,
                )
                presenter.inspectGitHubUpdate(PLUGIN_ID)
                assertTrue(presenter.state.value.needsRepositoryDownloadConfirmation)
                presenter.cancelInstall()
                assertFalse(presenter.state.value.needsRepositoryDownloadConfirmation)
                assertEquals(
                    "1.0.0",
                    subsystem.running.value.plugins
                        .getValue(PLUGIN_ID)
                        .installed.version,
                )
                assertTrue(fileSystem.list(subsystem.stateStore.paths.staging).isEmpty())
            }
        }

    @Test
    fun marketplaceInstallsTheAdvertisedSnapshotEvenAfterANewerTagIsPublished() =
        runBlocking {
            archives[SECOND_SHA] = archive("2.0.0")
            tags = listOf("v2.0.0" to SECOND_SHA, "v1.0.0" to FIRST_SHA)
            withMarketplacePresenter { subsystem, marketplace, presenter ->
                val entry = refreshCatalog(marketplace)
                presenter.inspectMarketplace(entry)
                assertEquals(
                    "1.0.0",
                    presenter.state.value.pendingInstall
                        ?.version,
                )
                presenter.confirmInstall()
                val installed =
                    subsystem.stateStore.desired.value.plugins
                        .getValue(PLUGIN_ID)
                assertEquals(FIRST_SHA, assertIs<PluginInstallSourceV1.GitHub>(installed.source).commitSha)
                assertEquals("2026-11-09", installed.updatedAt)
            }
        }

    @Test
    fun listingWithoutReleaseMetadataCanStillInstallTheLatestStableVersion() =
        runBlocking {
            marketplaceRelease = ""
            archives[SECOND_SHA] = archive("2.0.0")
            tags = listOf("v1.0.0" to FIRST_SHA, "v2.0.0" to SECOND_SHA)
            withMarketplacePresenter { _, marketplace, presenter ->
                val entry = refreshCatalog(marketplace)
                presenter.inspectMarketplace(entry)
                assertEquals("2.0.0", assertNotNull(presenter.state.value.pendingInstall).version)
            }
        }

    @Test
    fun movedSnapshotAndMismatchedManifestCannotBeInstalledFromTheListing() =
        runBlocking {
            withMarketplacePresenter { _, marketplace, presenter ->
                val entry = refreshCatalog(marketplace)
                tags = listOf("v1.0.0" to SECOND_SHA)
                assertFails { presenter.inspectMarketplace(entry) }
                assertEquals(0, downloads)
                tags = listOf("v1.0.0" to FIRST_SHA)
                archives[FIRST_SHA] = archive("2.0.0")
                assertFails { presenter.inspectMarketplace(entry) }
                assertNull(presenter.state.value.pendingInstall)
            }
        }

    @Test
    fun marketplaceInstallationUsesTheExistingReviewAndUpdatesInstalledState() =
        runBlocking {
            withMarketplacePresenter { subsystem, marketplace, presenter ->
                val entry = refreshCatalog(marketplace)
                assertFalse(presenter.state.value.busy)
                presenter.inspectMarketplace(entry)
                val review = assertNotNull(presenter.state.value.pendingInstall)
                assertEquals(PLUGIN_ID, review.pluginId)
                assertEquals(REPOSITORY_URL, review.sourceUrl)
                assertNull(presenter.state.value.gitHubInstall)
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
                assertFails { presenter.inspectMarketplace(entry) }
                assertEquals(review, presenter.state.value.pendingInstall)
                presenter.confirmInstall()
                assertTrue(
                    presenter.state.value.plugins
                        .any { it.pluginId == PLUGIN_ID },
                )
                assertEquals(
                    "2026-11-09",
                    presenter.state.value.plugins
                        .single()
                        .updatedAt,
                )
                assertEquals(0, historyRequests)
                assertEquals(
                    PLUGIN_ID,
                    assertNotNull(marketplace.cachedCatalog())
                        .plugins
                        .single()
                        .id,
                )
                assertFails { presenter.inspectMarketplace(entry) }
                presenter.checkUpdates(forceRefresh = false)
                assertEquals(
                    PLUGIN_ID,
                    assertNotNull(marketplace.cachedCatalog())
                        .plugins
                        .single()
                        .id,
                )
            }
        }

    @Test
    fun backfillsAnOldInstallationAndKeepsItsDateUntilAnotherSnapshotIsInstalled() =
        runBlocking {
            withMarketplacePresenter { _, marketplace, presenter ->
                presenter.inspectGitHub(REPOSITORY_URL)
                presenter.confirmInstall()
                assertNull(
                    presenter.state.value.plugins
                        .single()
                        .updatedAt,
                )
                refreshCatalog(marketplace)
                catalogStatus = HttpStatusCode.ServiceUnavailable
                presenter.checkUpdates()
                assertEquals(
                    "2026-11-09",
                    presenter.state.value.plugins
                        .single()
                        .updatedAt,
                )

                archives[SECOND_SHA] = archive("1.1.0")
                catalogStatus = null
                tags = listOf("v3.0.0" to SECOND_SHA)
                historyDate = "2026-11-11"
                presenter.checkUpdates()
                assertEquals(
                    "2026-11-09",
                    presenter.state.value.plugins
                        .single()
                        .updatedAt,
                )
                presenter.inspectGitHubUpdate(PLUGIN_ID)
                presenter.confirmInstall()
            }
            withPresenter { _, presenter ->
                val installed =
                    presenter.state.value.plugins
                        .single()
                assertEquals("1.1.0", installed.version)
                assertEquals("2026-11-11", installed.updatedAt)
            }
        }

    @Test
    fun concurrentDateBackfillKeepsAnUpdateCheckForTheSameSnapshot() =
        runBlocking {
            withPresenter { subsystem, presenter ->
                install(presenter)
                val installed =
                    subsystem.stateStore.desired.value.plugins
                        .getValue(PLUGIN_ID)
                archives[SECOND_SHA] = archive("1.1.0")
                tags = listOf("v3.0.0" to SECOND_SHA)
                catalogStarted = CompletableDeferred()
                catalogRelease = CompletableDeferred()
                val check = launch { presenter.checkUpdates() }
                try {
                    withTimeout(10_000) { catalogStarted!!.await() }
                    subsystem.stateStore.recordUpdateDate(installed, "2026-11-09")
                    catalogRelease!!.complete(Unit)
                    check.join()
                    val item =
                        presenter.state.value.plugins
                            .single()
                    assertEquals("2026-11-09", item.updatedAt)
                    assertEquals("v3.0.0", item.availableUpdate?.tag)
                } finally {
                    check.cancelAndJoin()
                }
            }
        }

    @Test
    fun marketplaceDownloadPreservesTheOtherWindowReview() =
        runBlocking { assertMarketplaceKeepsTheLocalInstall(confirmLocalWhileDownloading = false) }

    @Test
    fun marketplaceDownloadCannotReplaceAPluginInstalledDuringTheDownload() =
        runBlocking { assertMarketplaceKeepsTheLocalInstall(confirmLocalWhileDownloading = true) }

    private suspend fun assertMarketplaceKeepsTheLocalInstall(confirmLocalWhileDownloading: Boolean) =
        coroutineScope {
            withMarketplacePresenters { subsystem, marketplaceClient, createPresenter ->
                val marketplace = createPresenter()
                val settings = createPresenter()
                val input = root / "local.fpp"
                TestFppFactory.write(input)
                val entry = refreshCatalog(marketplaceClient)

                val release = CompletableDeferred<Unit>()
                blocked = true
                downloadRelease = release
                val download =
                    launch {
                        val error = assertFailsWith<IllegalStateException> { marketplace.inspectMarketplace(entry) }
                        val expected =
                            if (confirmLocalWhileDownloading) {
                                "Plugin is already installed"
                            } else {
                                "Finish the pending plugin installation first"
                            }
                        assertEquals(expected, error.message)
                    }
                try {
                    withTimeout(10_000) { downloadStarted.await() }
                    val review = settings.inspect(input.toString())
                    if (confirmLocalWhileDownloading) settings.confirmInstall()
                    release.complete(Unit)
                    withTimeout(10_000) { download.join() }
                    assertNull(marketplace.state.value.pendingInstall)
                    if (!confirmLocalWhileDownloading) {
                        assertEquals(review, settings.state.value.pendingInstall)
                        settings.confirmInstall()
                    }
                    assertEquals(
                        PluginInstallSourceV1.Local,
                        subsystem.stateStore.desired.value.plugins
                            .getValue(PLUGIN_ID)
                            .source,
                    )
                    assertTrue(fileSystem.list(subsystem.stateStore.paths.staging).isEmpty())
                } finally {
                    download.cancelAndJoin()
                }
            }
        }

    @Test
    fun marketplaceConfirmationRejectsAnInstallThatAppearedAfterPreview() =
        runBlocking {
            withMarketplacePresenter { subsystem, marketplace, presenter ->
                val input = root / "recoverable.fpp"
                TestFppFactory.write(input)
                val local = subsystem.installer.commit(subsystem.installer.inspect(input), confirmed = true, activate = {})
                val entry = refreshCatalog(marketplace)
                presenter.inspectMarketplace(entry)
                assertNotNull(presenter.state.value.pendingInstall)

                subsystem.mutationMutex.withLock { subsystem.stateStore.install(local) }
                val error = assertFailsWith<IllegalStateException> { presenter.confirmInstall() }
                assertEquals("Plugin is already installed", error.message)
                assertEquals(local, subsystem.stateStore.desired.value.plugins[PLUGIN_ID])
                assertNull(presenter.state.value.pendingInstall)
                assertTrue(fileSystem.list(subsystem.stateStore.paths.staging).isEmpty())
            }
        }

    @Test
    fun marketplaceMismatchDiscardsThePreviewAndAllowsRetryingTheSameEntry() =
        runBlocking {
            archives[FIRST_SHA] = archive("1.0.0", id = "other.plugin")
            withMarketplacePresenter { subsystem, marketplace, presenter ->
                val entry = refreshCatalog(marketplace)
                assertFails { presenter.inspectMarketplace(entry) }
                assertNull(presenter.state.value.pendingInstall)
                assertNotNull(presenter.state.value.error)
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
                archives[FIRST_SHA] = archive("1.0.0")
                presenter.inspectMarketplace(entry)
                assertNull(presenter.state.value.error)
                assertNotNull(presenter.state.value.pendingInstall)
                presenter.cancelInstall()
                assertNull(presenter.state.value.pendingInstall)
            }
        }

    @Test
    fun marketplaceIdentityCheckSurvivesLargeRepositoryConfirmation() =
        runBlocking {
            reportedArchiveSize = 21L * 1024 * 1024
            archives[FIRST_SHA] = archive("1.0.0", id = "other.plugin")
            withMarketplacePresenter { subsystem, marketplace, presenter ->
                val entry = refreshCatalog(marketplace)
                presenter.inspectMarketplace(entry)
                assertTrue(presenter.state.value.needsRepositoryDownloadConfirmation)
                assertFails { presenter.confirmRepositoryDownload() }
                assertFalse(presenter.state.value.needsRepositoryDownloadConfirmation)
                assertNull(presenter.state.value.pendingInstall)
                assertTrue(
                    subsystem.stateStore.desired.value.plugins
                        .isEmpty(),
                )
            }
        }

    private suspend fun refreshCatalog(marketplace: PluginMarketplace): PluginMarketplaceEntryV1 =
        withTimeout(5_000) { marketplace.refresh() }.plugins.single()

    private fun multiPluginArchive(
        firstVersion: String,
        secondVersion: String,
    ): ByteArray {
        val files =
            listOf("first" to firstVersion, "second" to secondVersion).flatMap { (name, version) ->
                val manifest =
                    TestFppFactory.validManifest
                        .replace(PLUGIN_ID, "$PLUGIN_ID.$name")
                        .replace("TestPlugin", "TestPlugin_$name")
                        .replace("\"version\": \"1.0.0\"", "\"version\": \"$version\"")
                TestFppFactory.validEntries(manifest = manifest).map { (path, bytes) -> "root/plugins/$name/$path" to bytes }
            }
        val path = root / "multi.zip"
        TestFppFactory.write(path, files)
        return fileSystem.read(path) { readByteArray() }
    }

    private fun archive(
        version: String,
        id: String = PLUGIN_ID,
        addedPermission: Boolean = false,
        mediaNetwork: Boolean = false,
    ): ByteArray {
        var manifest = TestFppFactory.validManifest.replace("\"version\": \"1.0.0\"", "\"version\": \"$version\"").replace(PLUGIN_ID, id)
        if (mediaNetwork) {
            manifest = manifest.replace("\"defaultLocale\":", "\"permissions\": {\"mediaNetwork\":true}, \"defaultLocale\":")
        }
        if (addedPermission) {
            manifest =
                manifest.replace("\"defaultLocale\":", "\"permissions\": {\"authOrigins\":[\"https://auth.example\"]}, \"defaultLocale\":")
        }
        val path = root / "source.zip"
        TestFppFactory.write(path, TestFppFactory.validEntries(manifest = manifest).map { (name, bytes) -> "repo-commit/$name" to bytes })
        return fileSystem.read(path) { readByteArray() }
    }

    private suspend fun withPresenter(block: suspend (PluginSubsystemV1, PluginManagementPresenterV1) -> Unit) =
        withMarketplacePresenters { subsystem, _, createPresenter -> block(subsystem, createPresenter()) }

    private suspend fun withMarketplacePresenter(
        block: suspend (PluginSubsystemV1, PluginMarketplace, PluginManagementPresenterV1) -> Unit,
    ) = withMarketplacePresenters { subsystem, marketplace, createPresenter -> block(subsystem, marketplace, createPresenter()) }

    private suspend fun withMarketplacePresenters(
        block: suspend (PluginSubsystemV1, PluginMarketplace, () -> PluginManagementPresenterV1) -> Unit,
    ) {
        val subsystem =
            PluginSubsystemV1(
                appFiles =
                    object : AppFileStore {
                        override val fileSystem = FileSystem.SYSTEM

                        override fun directory(name: String): Path = root / name
                    },
                pendingStore =
                    object : PluginOAuthPendingStoreV1 {
                        override suspend fun save(pending: PluginOAuthPendingV1) = Unit

                        override suspend fun load(flowId: String): PluginOAuthPendingV1? = null

                        override suspend fun consume(pending: PluginOAuthPendingV1): Boolean = false
                    },
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val registry = testPluginRegistry(subsystem, scope)
        val accounts = PluginTestAccounts()
        org.koin.core.context.startKoin {
            modules(
                org.koin.dsl.module {
                    single { registry }
                    single<dev.dimension.flare.data.repository.AccountService> { accounts }
                    single<CoroutineScope> { scope }
                },
            )
        }
        val marketplace =
            PluginMarketplace(
                subsystem.appFiles,
                MockEngine {
                    respond(
                        """{"schemaVersion":1,"plugins":[{"id":"$PLUGIN_ID","name":"Test","description":"Test plugin","repository":"$REPOSITORY_URL",$marketplaceRelease"icon":"https://raw.githubusercontent.com/owner/repo/$FIRST_SHA/icon.png"}]}""",
                    )
                },
            )
        val presenters = mutableListOf<PluginManagementPresenterV1>()
        try {
            block(subsystem, marketplace) {
                PluginManagementPresenterV1(
                    subsystem,
                    scope,
                    github = client,
                    registry = { registry },
                    accounts = { accounts },
                    marketplace = marketplace,
                ).also { presenters += it }
            }
        } finally {
            presenters.forEach { it.close() }
            scope.cancel()
            subsystem.runtimePool.close()
            marketplace.close()
            org.koin.core.context
                .stopKoin()
        }
    }
}

private const val REPOSITORY_URL = "https://github.com/owner/repo"
private const val PLUGIN_ID = "dev.dimension.flare.test.plugin"
private const val FIRST_SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private const val SECOND_SHA = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
