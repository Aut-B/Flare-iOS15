package dev.dimension.flare.feature.plugin.management

import dev.dimension.flare.common.PagingState
import dev.dimension.flare.data.io.AppFileStore
import dev.dimension.flare.feature.plugin.PluginSubsystemV1
import dev.dimension.flare.feature.plugin.github.GitHubPluginClient
import dev.dimension.flare.feature.plugin.github.testGitHubTrees
import dev.dimension.flare.feature.plugin.installer.TestFppFactory
import dev.dimension.flare.feature.plugin.login.PluginOAuthPendingStoreV1
import dev.dimension.flare.feature.plugin.login.PluginOAuthPendingV1
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplace
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplaceEntryV1
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PluginMarketplacePresenterTest {
    private lateinit var root: Path

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("plugin-marketplace-presenter").toOkioPath()
    }

    @AfterTest
    fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(root, mustExist = false)
    }

    @Test
    fun emptyCacheInitialLoadTransitionsFromLoadingToSuccess() =
        runPresenterTest { fixture ->
            val release = CompletableDeferred<Unit>()
            fixture.handler = {
                release.await()
                respond(catalogJson(PLUGIN_A))
            }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                assertTrue(states.isNotEmpty())
                val loadingState = states.last()
                assertIs<PagingState.Loading<PluginMarketplaceEntryV1>>(loadingState.items)
                assertFalse(loadingState.isRefreshing)

                release.complete(Unit)
                runCurrent()

                val success = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items)
                assertFalse(states.last().isRefreshing)
                assertEquals(listOf(PLUGIN_A_ID), success.ids())
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun emptyCacheInitialFailureShowsErrorAndRetryRecovers() =
        runPresenterTest { fixture ->
            var shouldFail = true
            fixture.handler = {
                if (shouldFail) {
                    respond("server error", HttpStatusCode.InternalServerError)
                } else {
                    respond(catalogJson(PLUGIN_A))
                }
            }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                val error = assertIs<PagingState.Error<PluginMarketplaceEntryV1>>(states.last().items)
                assertFalse(states.last().isRefreshing)

                shouldFail = false
                error.onRetry()
                runCurrent()

                val success = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items)
                assertFalse(states.last().isRefreshing)
                assertEquals(listOf(PLUGIN_A_ID), success.ids())
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun emptyCacheInitialTimeoutTransitionsToError() =
        runPresenterTest { fixture ->
            fixture.handler = { awaitCancellation() }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                val loading = states.last()
                assertIs<PagingState.Loading<PluginMarketplaceEntryV1>>(loading.items)
                assertFalse(loading.isRefreshing)

                advanceTimeBy(19_999)
                runCurrent()
                assertIs<PagingState.Loading<PluginMarketplaceEntryV1>>(states.last().items)

                advanceTimeBy(1)
                runCurrent()
                val error = assertIs<PagingState.Error<PluginMarketplaceEntryV1>>(states.last().items)
                assertFalse(states.last().isRefreshing)
                assertNotNull(error.error)
                assertTrue(error.error.message?.contains("timed out", ignoreCase = true) == true)
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun cachedCatalogTimeoutSilentlyPreservesList() =
        runPresenterTest { fixture ->
            fixture.seedCache(catalogJson(PLUGIN_A))
            fixture.handler = { awaitCancellation() }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                val cachedState = states.last()
                val cachedItems = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(cachedState.items)
                assertEquals(listOf(PLUGIN_A_ID), cachedItems.ids())
                assertTrue(cachedState.isRefreshing)

                advanceTimeBy(19_999)
                runCurrent()
                assertTrue(states.last().isRefreshing)

                advanceTimeBy(1)
                runCurrent()
                val preserved = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items)
                assertEquals(listOf(PLUGIN_A_ID), preserved.ids())
                assertFalse(states.last().isRefreshing)
                assertEquals(1, fixture.requests.size)
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun cachedCatalogShowsImmediatelyWhileAutoRefreshUpdatesList() =
        runPresenterTest { fixture ->
            fixture.seedCache(catalogJson(PLUGIN_A))
            val release = CompletableDeferred<Unit>()
            fixture.handler = {
                release.await()
                respond(catalogJson(PLUGIN_A, PLUGIN_B))
            }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                val cachedState = states.last()
                val cachedItems = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(cachedState.items)
                assertEquals(listOf(PLUGIN_A_ID), cachedItems.ids())
                assertTrue(cachedState.isRefreshing)

                release.complete(Unit)
                runCurrent()

                val updatedState = states.last()
                val updatedItems = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(updatedState.items)
                assertEquals(listOf(PLUGIN_A_ID, PLUGIN_B_ID), updatedItems.ids())
                assertFalse(updatedState.isRefreshing)
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun cachedCatalogFailureSilentlyPreservesListAndOfflineSearchReturnsEmpty() =
        runPresenterTest { fixture ->
            fixture.seedCache(catalogJson(PLUGIN_A))
            fixture.handler = { respond("server error", HttpStatusCode.InternalServerError) }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                val preserved = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items)
                assertEquals(listOf(PLUGIN_A_ID), preserved.ids())
                assertFalse(states.last().isRefreshing)

                states.last().setQuery("unmatched")
                runCurrent()
                assertEquals("unmatched", states.last().query)
                assertIs<PagingState.Empty<PluginMarketplaceEntryV1>>(states.last().items)

                states.last().setQuery("")
                runCurrent()
                val restored = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items)
                assertEquals(listOf(PLUGIN_A_ID), restored.ids())
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun refreshSuspendCompletesCleanlyOn304WithoutFlicker() =
        runPresenterTest { fixture ->
            fixture.seedCache(catalogJson(PLUGIN_A), etag = "\"v1\"")
            fixture.handler = { request ->
                assertEquals("\"v1\"", request.headers[HttpHeaders.IfNoneMatch])
                respond("", HttpStatusCode.NotModified, headersOf(HttpHeaders.ETag, "\"v1\""))
            }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                val current = states.last()
                val initial = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(current.items)
                assertEquals(listOf(PLUGIN_A_ID), initial.ids())
                states.clear()

                val refreshJob = backgroundScope.launch { current.refreshSuspend() }
                runCurrent()
                assertTrue(refreshJob.isCompleted)
                assertTrue(
                    states.none {
                        it.items is PagingState.Loading ||
                            it.items is PagingState.Error ||
                            it.items is PagingState.Empty
                    },
                )
                val after = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items)
                assertEquals(listOf(PLUGIN_A_ID), after.ids())
                assertFalse(states.last().isRefreshing)
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun searchFiltersLocallyWithoutTriggeringNetworkAndRetainsQueryAcrossRefresh() =
        runPresenterTest { fixture ->
            var description = "推荐的中文插件"
            fixture.handler = {
                respond(catalogJson(pluginJson(PLUGIN_A_ID, "知识插件", description, REPOSITORY_URL), PLUGIN_B))
            }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                assertEquals(1, fixture.requests.size)
                assertEquals(
                    listOf(PLUGIN_A_ID, PLUGIN_B_ID),
                    assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items).ids(),
                )

                states.last().setQuery("知")
                runCurrent()
                assertEquals(1, fixture.requests.size)
                assertEquals(listOf(PLUGIN_A_ID), assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items).ids())

                states.last().setQuery("missing")
                runCurrent()
                assertEquals(1, fixture.requests.size)
                assertIs<PagingState.Empty<PluginMarketplaceEntryV1>>(states.last().items)

                states.last().setQuery("")
                runCurrent()
                assertEquals(1, fixture.requests.size)
                assertEquals(
                    listOf(PLUGIN_A_ID, PLUGIN_B_ID),
                    assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items).ids(),
                )

                states.last().setQuery("推荐")
                runCurrent()
                assertEquals(1, fixture.requests.size)
                assertEquals(listOf(PLUGIN_A_ID), assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items).ids())

                description = "已更新说明"
                states.last().refreshSuspend()
                runCurrent()
                assertEquals(2, fixture.requests.size)
                assertEquals("推荐", states.last().query)
                assertIs<PagingState.Empty<PluginMarketplaceEntryV1>>(states.last().items)

                states.last().setQuery("")
                runCurrent()
                assertEquals(2, fixture.requests.size)
                assertEquals(
                    listOf(PLUGIN_A_ID, PLUGIN_B_ID),
                    assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items).ids(),
                )
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun refreshIfStaleSkipsWithinCooldownAndRefreshesAfter30Seconds() =
        runPresenterTest { fixture ->
            var fakeNow = 1_000_000L
            fixture.now = { fakeNow }
            fixture.seedCache(catalogJson(PLUGIN_A), etag = "\"v1\"")
            fixture.handler = {
                respond("", HttpStatusCode.NotModified, headersOf(HttpHeaders.ETag, "\"v1\""))
            }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                assertEquals(1, fixture.requests.size)

                fakeNow += 29_000L
                states.last().refreshIfStale()
                runCurrent()
                assertEquals(1, fixture.requests.size)

                fakeNow += 1_000L
                states.last().refreshIfStale()
                runCurrent()
                assertEquals(2, fixture.requests.size)
                assertEquals("\"v1\"", fixture.requests.last().headers[HttpHeaders.IfNoneMatch])
            } finally {
                collection.cancelAndJoin()
            }
        }

    @Test
    fun unusedPresenterStartsNoObserversAndClosingDisposesManagementAndPreview() =
        runPresenterTest { fixture ->
            fixture.handler = { respond(catalogJson(PLUGIN_A)) }
            val unused = fixture.presenter
            runCurrent()
            assertEquals(
                0,
                fixture.appScope.coroutineContext.job.children
                    .count(),
            )

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { unused.moleculeFlow.collect { states += it } }
            runCurrent()
            assertEquals(
                1,
                fixture.appScope.coroutineContext.job.children
                    .count(),
            )

            val items = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items)
            val entry = assertNotNull(items.peek(0))
            states.last().inspectMarketplace(entry)
            runCurrent()
            assertNotNull(states.last().pendingInstall)
            assertTrue(FileSystem.SYSTEM.exists(fixture.subsystem.stateStore.paths.incoming))

            collection.cancelAndJoin()
            runCurrent()
            assertEquals(
                0,
                fixture.appScope.coroutineContext.job.children
                    .count(),
            )
            assertFalse(FileSystem.SYSTEM.exists(fixture.subsystem.stateStore.paths.incoming))
        }

    @Test
    fun installFromMarketplaceUpdatesIsInstalledAndIsManaged() =
        runPresenterTest { fixture ->
            fixture.handler = { respond(catalogJson(PLUGIN_A)) }

            val states = mutableListOf<PluginMarketplacePresenter.State>()
            val collection = backgroundScope.launch { fixture.presenter.moleculeFlow.collect { states += it } }
            try {
                runCurrent()
                val items = assertIs<PagingState.Success<PluginMarketplaceEntryV1>>(states.last().items)
                val entry = assertNotNull(items.peek(0))
                assertFalse(states.last().isInstalled(PLUGIN_A_ID))
                assertFalse(states.last().isManaged(PLUGIN_A_ID))
                assertTrue(states.last().canInstall)

                states.last().inspectMarketplace(entry)
                runCurrent()
                assertNotNull(states.last().pendingInstall)
                assertFalse(states.last().canInstall)

                states.last().confirmInstall()
                runCurrent()
                assertNull(states.last().pendingInstall)
                assertTrue(states.last().canInstall)
                assertTrue(states.last().isInstalled(PLUGIN_A_ID))
                assertTrue(states.last().isManaged(PLUGIN_A_ID))
            } finally {
                collection.cancelAndJoin()
            }
        }

    private fun runPresenterTest(block: suspend TestScope.(PresenterFixture) -> Unit) =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            Dispatchers.setMain(dispatcher)
            val fixture = PresenterFixture(root, dispatcher)
            try {
                block(fixture)
            } finally {
                fixture.close()
                runCurrent()
                Dispatchers.resetMain()
            }
        }
}

private class PresenterFixture(
    private val root: Path,
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher,
) {
    private val appFiles =
        object : AppFileStore {
            override val fileSystem: FileSystem = FileSystem.SYSTEM

            override fun directory(name: String): Path = root / name
        }

    val requests = mutableListOf<HttpRequestData>()
    var now: () -> Long = { 1_000_000L }
    var handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = {
        error("No marketplace mock handler configured")
    }

    val appScope = CoroutineScope(SupervisorJob() + dispatcher)
    val subsystem =
        PluginSubsystemV1(
            appFiles = appFiles,
            pendingStore =
                object : PluginOAuthPendingStoreV1 {
                    override suspend fun save(pending: PluginOAuthPendingV1) = Unit

                    override suspend fun load(flowId: String): PluginOAuthPendingV1? = null

                    override suspend fun consume(pending: PluginOAuthPendingV1): Boolean = false
                },
        )
    private val registry = testPluginRegistry(subsystem, appScope)
    private val accounts = PluginTestAccounts()
    private val archiveBytes = createArchive()
    private val github =
        GitHubPluginClient(
            MockEngine(
                MockEngineConfig().apply {
                    this.dispatcher = this@PresenterFixture.dispatcher
                    addHandler { request ->
                        when {
                            request.url.encodedPath.endsWith("/tags") -> {
                                respond("""[{"name":"v1.0.0","commit":{"sha":"$FIRST_SHA"}}]""")
                            }

                            "/git/trees/" in request.url.encodedPath -> {
                                val trees = testGitHubTrees(archiveBytes, FIRST_SHA)
                                val response = trees[request.url.encodedPath.substringAfterLast('/')]
                                if (response == null) respond("{}", HttpStatusCode.NotFound) else respond(response)
                            }

                            "/zipball/" in request.url.encodedPath -> {
                                respond(archiveBytes)
                            }

                            else -> {
                                respond("""{"id":42,"name":"repo","owner":{"login":"owner"},"private":false}""")
                            }
                        }
                    }
                },
            ),
        )
    val marketplace =
        PluginMarketplace(
            appFiles = appFiles,
            engine =
                MockEngine(
                    MockEngineConfig().apply {
                        this.dispatcher = this@PresenterFixture.dispatcher
                        addHandler { request ->
                            requests += request
                            handler(request)
                        }
                    },
                ),
            now = { now() },
        )

    val presenter: PluginMarketplacePresenter by lazy {
        PluginMarketplacePresenter.create(
            subsystem = subsystem,
            appScope = appScope,
            operationDispatcher = dispatcher,
            github = github,
            marketplace = marketplace,
            registry = { registry },
            accounts = { accounts },
            addGuestPluginDefaultTabs = {},
        )
    }

    suspend fun seedCache(
        json: String,
        etag: String? = null,
    ) {
        val seeder =
            PluginMarketplace(
                appFiles = appFiles,
                engine =
                    MockEngine(
                        MockEngineConfig().apply {
                            this.dispatcher = this@PresenterFixture.dispatcher
                            addHandler {
                                respond(
                                    json,
                                    headers = etag?.let { headersOf(HttpHeaders.ETag, it) } ?: headersOf(),
                                )
                            }
                        },
                    ),
                now = { now() },
            )
        try {
            seeder.refresh()
        } finally {
            seeder.close()
        }
    }

    suspend fun close() {
        appScope.cancel()
        marketplace.close()
        github.close()
        subsystem.runtimePool.close()
    }

    private fun createArchive(): ByteArray {
        val path = root / "source.zip"
        TestFppFactory.write(path, TestFppFactory.validEntries().map { (name, bytes) -> "repo-commit/$name" to bytes })
        return FileSystem.SYSTEM.read(path) { readByteArray() }
    }
}

private fun PagingState.Success<PluginMarketplaceEntryV1>.ids(): List<String> = (0 until itemCount).mapNotNull { peek(it)?.id }

private fun pluginJson(
    id: String,
    name: String,
    description: String,
    repository: String,
): String =
    """{"id":"$id","name":"$name","description":"$description","repository":"$repository","version":"1.0.0","updatedAt":"2026-11-09","commitSha":"$FIRST_SHA","icon":"https://raw.githubusercontent.com/owner/repo/$FIRST_SHA/icon.png"}"""

private fun catalogJson(vararg entries: String): String = """{"schemaVersion":1,"plugins":[${entries.joinToString(",")}]}"""

private const val PLUGIN_A_ID = "dev.dimension.flare.test.plugin"
private const val PLUGIN_B_ID = "dev.dimension.flare.test.second"
private const val REPOSITORY_URL = "https://github.com/owner/repo"
private const val SECOND_REPOSITORY_URL = "https://github.com/owner/second"
private const val FIRST_SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
private val PLUGIN_A = pluginJson(PLUGIN_A_ID, "Plugin A", "First plugin", REPOSITORY_URL)
private val PLUGIN_B = pluginJson(PLUGIN_B_ID, "Plugin B", "Second plugin", SECOND_REPOSITORY_URL)
