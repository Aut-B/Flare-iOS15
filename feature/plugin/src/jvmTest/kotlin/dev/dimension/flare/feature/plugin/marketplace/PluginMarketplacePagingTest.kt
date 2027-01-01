package dev.dimension.flare.feature.plugin.marketplace

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import dev.dimension.flare.data.io.AppFileStore
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalPagingApi::class, ExperimentalCoroutinesApi::class)
class PluginMarketplacePagingTest {
    private val root = Files.createTempDirectory("plugin-marketplace-paging").toOkioPath()
    private val files =
        object : AppFileStore {
            override val fileSystem = FileSystem.SYSTEM

            override fun directory(name: String): Path = root / name
        }

    private fun store(subdir: String): AppFileStore =
        object : AppFileStore {
            override val fileSystem = FileSystem.SYSTEM

            override fun directory(name: String): Path = root / subdir / name
        }

    @AfterTest
    fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(root)
    }

    @Test
    fun remoteMediatorLaunchesInitialRefreshAndEndsPaginationOnAppendAndPrepend() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var requests = 0
            val marketplace =
                PluginMarketplace(
                    files,
                    MockEngine(
                        MockEngineConfig().apply {
                            this.dispatcher = dispatcher
                            addHandler {
                                requests++
                                error("APPEND/PREPEND must not hit network")
                            }
                        },
                    ),
                )
            try {
                val mediator = PluginMarketplaceRemoteMediator(marketplace, dispatcher)
                assertEquals(RemoteMediator.InitializeAction.LAUNCH_INITIAL_REFRESH, mediator.initialize())

                val emptyState = PagingState<Int, PluginMarketplaceEntryV1>(emptyList(), null, marketplacePagingConfig, 0)
                val append = assertIs<RemoteMediator.MediatorResult.Success>(mediator.load(LoadType.APPEND, emptyState))
                val prepend = assertIs<RemoteMediator.MediatorResult.Success>(mediator.load(LoadType.PREPEND, emptyState))

                assertTrue(append.endOfPaginationReached)
                assertTrue(prepend.endOfPaginationReached)
                assertEquals(0, requests)
            } finally {
                marketplace.close()
            }
        }

    @Test
    fun remoteMediatorAbsorbsRefreshFailureWhenNonEmptyCacheExistsButErrorsWhenCacheEmptyOrEmptyList() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val emptyState = PagingState<Int, PluginMarketplaceEntryV1>(emptyList(), null, marketplacePagingConfig, 0)

            val emptyMarketplace =
                PluginMarketplace(
                    store("empty"),
                    MockEngine(
                        MockEngineConfig().apply {
                            this.dispatcher = dispatcher
                            addHandler { respond("boom", HttpStatusCode.InternalServerError) }
                        },
                    ),
                )
            try {
                val mediator = PluginMarketplaceRemoteMediator(emptyMarketplace, dispatcher)
                val result = mediator.load(LoadType.REFRESH, emptyState)
                assertIs<RemoteMediator.MediatorResult.Error>(result)
            } finally {
                emptyMarketplace.close()
            }

            var returnFailure = false
            val emptyCatalogMarketplace =
                PluginMarketplace(
                    store("empty-catalog"),
                    MockEngine(
                        MockEngineConfig().apply {
                            this.dispatcher = dispatcher
                            addHandler {
                                if (returnFailure) {
                                    respond("boom", HttpStatusCode.InternalServerError)
                                } else {
                                    respond(EMPTY_CATALOG)
                                }
                            }
                        },
                    ),
                )
            try {
                emptyCatalogMarketplace.refresh()
                returnFailure = true
                val mediator = PluginMarketplaceRemoteMediator(emptyCatalogMarketplace, dispatcher)
                val result = mediator.load(LoadType.REFRESH, emptyState)
                assertIs<RemoteMediator.MediatorResult.Error>(result)
            } finally {
                emptyCatalogMarketplace.close()
            }

            returnFailure = false
            val cachedMarketplace =
                PluginMarketplace(
                    store("cached"),
                    MockEngine(
                        MockEngineConfig().apply {
                            this.dispatcher = dispatcher
                            addHandler {
                                if (returnFailure) {
                                    respond("boom", HttpStatusCode.InternalServerError)
                                } else {
                                    respond(CATALOG)
                                }
                            }
                        },
                    ),
                )
            try {
                cachedMarketplace.refresh()
                returnFailure = true
                val mediator = PluginMarketplaceRemoteMediator(cachedMarketplace, dispatcher)
                val result = assertIs<RemoteMediator.MediatorResult.Success>(mediator.load(LoadType.REFRESH, emptyState))
                assertTrue(result.endOfPaginationReached)
                assertEquals(
                    listOf("example.plugin"),
                    assertNotNull(cachedMarketplace.cachedCatalog()).plugins.map { it.id },
                )
            } finally {
                cachedMarketplace.close()
            }
        }

    @Test
    fun pagingSourceReadsCachedCatalogAndInvalidatesWithoutRaceWhenCatalogChanges() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val marketplace =
                PluginMarketplace(
                    files,
                    MockEngine(
                        MockEngineConfig().apply {
                            this.dispatcher = dispatcher
                            addHandler { respond(CATALOG) }
                        },
                    ),
                )
            val observerScope = CoroutineScope(SupervisorJob() + dispatcher)
            try {
                val source = PluginMarketplacePagingSource(marketplace, observerScope, dispatcher)
                val initial =
                    source.load(
                        PagingSource.LoadParams.Refresh(
                            key = null,
                            loadSize = marketplacePagingConfig.initialLoadSize,
                            placeholdersEnabled = false,
                        ),
                    )
                val page = assertIs<PagingSource.LoadResult.Page<Int, PluginMarketplaceEntryV1>>(initial)
                assertTrue(page.data.isEmpty())
                assertNull(page.prevKey)
                assertNull(page.nextKey)
                assertFalse(source.invalid)

                marketplace.refresh()
                runCurrent()
                assertTrue(source.invalid)

                val raceScheduler = TestCoroutineScheduler()
                val preInvalidatedScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(raceScheduler))
                try {
                    // Bump catalogRevision before the observer coroutine starts running.
                    val raceMarketplace =
                        PluginMarketplace(
                            store("race"),
                            MockEngine(
                                MockEngineConfig().apply {
                                    this.dispatcher = dispatcher
                                    addHandler { respond(CATALOG.replace("Example plugin", "Second update")) }
                                },
                            ),
                        )
                    try {
                        val raceSource = PluginMarketplacePagingSource(raceMarketplace, preInvalidatedScope, dispatcher)
                        raceMarketplace.refresh()
                        assertFalse(raceSource.invalid)
                        raceScheduler.runCurrent()
                        assertTrue(raceSource.invalid)
                    } finally {
                        raceMarketplace.close()
                    }
                } finally {
                    preInvalidatedScope.cancel()
                }

                val cancelScope = CoroutineScope(SupervisorJob() + dispatcher)
                try {
                    val cancelSource = PluginMarketplacePagingSource(marketplace, cancelScope, dispatcher)
                    runCurrent()
                    val parentJob = assertNotNull(cancelScope.coroutineContext[Job])
                    assertTrue(parentJob.children.any { it.isActive })
                    cancelSource.invalidate()
                    runCurrent()
                    assertTrue(cancelSource.invalid)
                    assertTrue(parentJob.children.none { it.isActive })
                } finally {
                    cancelScope.cancel()
                }
            } finally {
                observerScope.cancel()
                marketplace.close()
            }
        }
}

private val ENTRY =
    """
    {"id":"example.plugin","name":"Example","description":"Example plugin",
    "repository":"https://github.com/owner/repo",
    "icon":"https://raw.githubusercontent.com/owner/repo/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/icon.png"}
    """.trimIndent()
private val CATALOG = """{"schemaVersion":1,"plugins":[$ENTRY]}"""
private val EMPTY_CATALOG = """{"schemaVersion":1,"plugins":[]}"""
