package dev.dimension.flare.data.datasource.microblog.paging

import androidx.paging.PagingSource
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.common.CacheState
import dev.dimension.flare.common.InAppNotification
import dev.dimension.flare.common.Message
import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.TimelineRevisionCallback
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingKey
import dev.dimension.flare.data.database.cache.model.DbPagingTimeline
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbStatusReference
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.handler.PostHandler
import dev.dimension.flare.data.datasource.microblog.loader.PostLoader
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.HomeTimelinePosition
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.tab.TimelineResolver
import dev.dimension.flare.data.repository.LocalFilterRepository
import dev.dimension.flare.data.repository.MxgaRepository
import dev.dimension.flare.data.repository.SettingsRepository
import dev.dimension.flare.data.translation.NoopPreTranslationService
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.testPlatformRegistry
import dev.dimension.flare.testPlatformRuntimeData
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TimelineReadingPosition
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.presenter.home.TimelinePresenter
import dev.dimension.flare.ui.presenter.home.TimelineState
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.unavailableAccountService
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class TimelineColdLoadAndKeysetTest {
    @Test
    fun singlePassColdLoadRunsRootQueryOnceWithoutIdentityPrefetch() =
        runBlocking {
            withTempCacheDb { db, driver ->
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb((0 until 40).map(::post), "home", (0L until 40L).toList()))
                }
                val cache = TimelineDbPageCache()
                driver.reset()

                val page = cache.load(db, "home", offset = 0, limit = 20)
                assertEquals(20, page.size)
                assertEquals((0 until 20).map(Int::toString), page.map { it.postId() })

                val queries = driver.queries()
                val rootQueries = queries.filter { it.isTimelineRootQuery() }
                val identityOffsetZeroQueries = queries.filter { it.isTimelineIdentityQuery() && it.contains("OFFSET", ignoreCase = true) }
                assertEquals(1, rootQueries.size, "Cold page 0 load must execute getTimelineRootRows once, got: $queries")
                assertEquals(
                    0,
                    identityOffsetZeroQueries.size,
                    "Cold page 0 load must not prefetch identities with OFFSET 0, got: $queries",
                )
                assertEquals(20L, driver.blobs.get(), "Cold page 0 load must decode only the 20 requested rows")

                // Empty timeline cold load also stays single-pass and marks snapshot loaded.
                val emptyCache = TimelineDbPageCache()
                assertTrue(emptyCache.load(db, "empty-key", offset = 0, limit = 20).isEmpty())
                assertEquals(false, emptyCache.hasCurrentWindowChanged(db.pagingTimelineDao(), "empty-key"))
            }
        }

    @Test
    fun loadInitialWithRestoreHintReportsExactHasMoreAndSupportsShiftedItemKeyAndInvalidation() =
        runBlocking {
            withTempCacheDb { db, driver ->
                val dao = db.pagingTimelineDao()
                val posts = (0 until 130).map(::post)
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb(posts, "restore-key", (0L until 130L).toList()))
                    saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(900)), "other-key", listOf(0L)))
                }

                // Saved index 120 -> effectiveLimit = 141, but DB only has 130 rows -> hasMore must be false.
                val cache = TimelineDbPageCache()
                val shortResult =
                    cache.loadInitialWithRestoreHint(
                        database = db,
                        pagingKey = "restore-key",
                        defaultLimit = 20,
                        restoreTarget = TimelineReadingPosition(index = 120, offset = -10.0),
                    )
                assertEquals(130, shortResult.items.size)
                assertEquals(false, shortResult.hasMore, "hasMore must be false when DB has fewer rows than effectiveLimit")

                // OffsetFromStartPagingSource must turn hasMore=false into nextKey=null even though 130 >= defaultLimit(20).
                val pagingSource =
                    OffsetFromStartPagingSource(
                        TimelineDbPageLoader(db, "restore-key", TimelineDbPageCache()) {
                            TimelineReadingPosition(index = 120, offset = -10.0)
                        },
                    )
                try {
                    val page =
                        assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, TimelinePageItem>>(
                            pagingSource.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false)),
                        )
                    assertEquals(130, page.data.size)
                    assertNull(page.nextKey)
                } finally {
                    pagingSource.invalidate()
                }

                // Unrelated timeline write keeps O(1) revision fast-path after a multi-page deep restore.
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(901)), "other-key", listOf(1L)))
                }
                driver.reset()
                assertEquals(false, cache.hasCurrentWindowChanged(dao, "restore-key"))
                assertEquals(0, driver.queries().count { it.contains("DbPagingTimeline", ignoreCase = true) })

                // Mutation inside the restored 130-row window must invalidate.
                val edited = post(100).copy(content = UiTranslatableText("Edited restored item".toUiPlainText()))
                db.statusDao().update(edited.statusKey, AccountType.Guest, edited, edited.renderHash, edited.searchText)
                assertEquals(true, cache.hasCurrentWindowChanged(dao, "restore-key"))

                // Shifted itemKey resolves via getTimelineSizeThrough (item 95 sits at index 95 -> requiredPrefix = 96 -> limit = 116).
                val shiftedKey = "restore-key_${DbStatus.createId(AccountType.Guest, post(95).statusKey)}"
                val shiftedCache = TimelineDbPageCache()
                driver.reset()
                val shiftedResult =
                    shiftedCache.loadInitialWithRestoreHint(
                        database = db,
                        pagingKey = "restore-key",
                        defaultLimit = 20,
                        restoreTarget = TimelineReadingPosition(index = 10, offset = 0.0, itemKey = shiftedKey),
                    )
                assertEquals(116, shiftedResult.items.size)
                assertEquals(true, shiftedResult.hasMore)
                assertEquals(1, driver.queries().count { it.isTimelineRootQuery() })
                assertEquals(116L, driver.maxRootLimit.get())

                // Verify exact boundary (130 rows, index 109 -> limit = 130) returns hasMore=false.
                val boundaryResult =
                    TimelineDbPageCache().loadInitialWithRestoreHint(
                        database = db,
                        pagingKey = "restore-key",
                        defaultLimit = 20,
                        restoreTarget = TimelineReadingPosition(index = 109, offset = 0.0),
                    )
                assertEquals(130, boundaryResult.items.size)
                assertEquals(false, boundaryResult.hasMore)

                // Verify Int.MAX_VALUE index does not overflow before .toLong(), and oversized defaultLimit does not throw.
                driver.reset()
                val maxIndexResult =
                    TimelineDbPageCache().loadInitialWithRestoreHint(
                        database = db,
                        pagingKey = "restore-key",
                        defaultLimit = 20,
                        restoreTarget = TimelineReadingPosition(index = Int.MAX_VALUE, offset = 0.0),
                    )
                assertEquals(130, maxIndexResult.items.size)
                assertEquals(false, maxIndexResult.hasMore)
                assertEquals(MAX_INITIAL_RESTORE_LOAD_SIZE.toLong(), driver.maxRootLimit.get())

                val oversizedDefaultResult =
                    TimelineDbPageCache().loadInitialWithRestoreHint(
                        database = db,
                        pagingKey = "restore-key",
                        defaultLimit = MAX_INITIAL_RESTORE_LOAD_SIZE + 50,
                        restoreTarget = TimelineReadingPosition(index = 10, offset = 0.0),
                    )
                assertEquals(130, oversizedDefaultResult.items.size)
                assertEquals(false, oversizedDefaultResult.hasMore)
            }
        }

    @Test
    fun keysetAppendWithDuplicateSortIdsPreservesOrderWithoutOffsetScans() =
        runBlocking {
            withTempCacheDb { db, driver ->
                val posts = (0 until 50).map { index -> post(index) }
                val sortIds =
                    (0 until 50).map { index ->
                        when {
                            index < 15 -> index.toLong()
                            index <= 25 -> 1_000L
                            else -> 2_000L + index
                        }
                    }
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb(posts, "dup-sort", sortIds))
                }
                val expectedOrder =
                    posts
                        .mapIndexed { index, post ->
                            val statusId = DbStatus.createId(AccountType.Guest, post.statusKey)
                            Triple(sortIds[index], DbPagingTimeline.createId("dup-sort", statusId), post.statusKey.id)
                        }.sortedWith(compareBy({ it.first }, { it.second }))
                val expectedIds = expectedOrder.map { it.third }

                val pageCache = TimelineDbPageCache()
                val source = OffsetFromStartPagingSource(TimelineDbPageLoader(db, "dup-sort", pageCache))
                try {
                    val page1 =
                        assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, TimelinePageItem>>(
                            source.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false)),
                        )
                    assertEquals(20, page1.data.size)
                    val key2 = assertIs<OffsetFromStartPagingKey.Append>(page1.nextKey)

                    driver.reset()
                    val page2 =
                        assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, TimelinePageItem>>(
                            source.load(PagingSource.LoadParams.Append(key = key2, loadSize = 20, placeholdersEnabled = false)),
                        )
                    val page2Queries = driver.queries()
                    val page2TxQueries = page2Queries.transactionQueries()
                    assertEquals(20, page2.data.size)
                    assertTrue(
                        page2TxQueries.none { it.isOffsetQuery() },
                        "Sequential append page 2 must use keyset pagination without OFFSET, got: $page2TxQueries",
                    )
                    assertEquals(
                        0,
                        page2TxQueries.count { it.contains("DbTimelineRevision", ignoreCase = true) },
                        "Sequential append page 2 must not redundantly query DbTimelineRevision, got: $page2TxQueries",
                    )
                    val key3 = assertIs<OffsetFromStartPagingKey.Append>(page2.nextKey)

                    driver.reset()
                    val page3 =
                        assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, TimelinePageItem>>(
                            source.load(PagingSource.LoadParams.Append(key = key3, loadSize = 20, placeholdersEnabled = false)),
                        )
                    val page3Queries = driver.queries()
                    val page3TxQueries = page3Queries.transactionQueries()
                    assertEquals(10, page3.data.size)
                    assertNull(page3.nextKey)
                    assertTrue(
                        page3TxQueries.none { it.isOffsetQuery() },
                        "Sequential append page 3 must use keyset pagination without OFFSET, got: $page3TxQueries",
                    )
                    assertEquals(
                        0,
                        page3TxQueries.count { it.contains("DbTimelineRevision", ignoreCase = true) },
                        "Sequential append page 3 must not redundantly query DbTimelineRevision, got: $page3TxQueries",
                    )

                    val actualIds = (page1.data + page2.data + page3.data).map { it.postId() }
                    assertEquals(50, actualIds.toSet().size, "Expected 50 unique items with zero duplicates or skips")
                    assertEquals(expectedIds, actualIds, "Expected exact (sortId, _id) order across duplicate sortId boundary")

                    // Verify getTimelineSizeThrough tie-breaks duplicate sortIds using (sortId, _id).
                    val midTieTimelineId = expectedOrder[17].second
                    assertEquals(
                        18,
                        db.pagingTimelineDao().getTimelineSizeThrough("dup-sort", midTieTimelineId),
                        "getTimelineSizeThrough must return exact 1-based rank within duplicate sortId cluster",
                    )
                } finally {
                    source.invalidate()
                }
            }
        }

    @Test
    fun coldDeepPositionRestoresInOneInitialDbLoadWithZeroNetworkCalls() =
        runDeepRestoreScenario(
            count = 200,
            savedPosition = TimelineReadingPosition(index = 120, offset = -12.0),
            expectedIndex = 120,
            expectedOffset = -12.0,
        ) { queries, requests, maxLimit ->
            assertEquals(0, requests, "Deep restore must not call network")
            val rootQueries = queries.filter { it.isTimelineRootQuery() }
            assertEquals(1, rootQueries.size, "Saved index 120 must restore in 1 initial DB load, got rootQueries=${rootQueries.size}: $rootQueries")
            assertEquals(141L, maxLimit, "Expected effectiveLimit = (120 + 1 + 20) = 141")
        }

    @Test
    fun coldRestoreWithDeletedItemKeyFallsBackToSavedIndexWithZeroNetworkCalls() =
        runDeepRestoreScenario(
            count = 200,
            savedPosition = TimelineReadingPosition(index = 80, offset = -8.5, itemKey = "startup_deleted-status-id"),
            expectedIndex = 80,
            expectedOffset = -8.5,
        ) { queries, requests, maxLimit ->
            assertEquals(0, requests, "Stale itemKey fallback must not call network")
            val rootQueries = queries.filter { it.isTimelineRootQuery() }
            assertEquals(1, rootQueries.size, "Stale itemKey fallback to index 80 must still load in 1 DB load, got: $rootQueries")
            assertEquals(101L, maxLimit)
        }

    @Test
    fun coldRestoreWithDeletedItemKeyAndOutOfRangeIndexFallsBackToTopWithZeroNetworkCalls() =
        runDeepRestoreScenario(
            count = 80,
            savedPosition = TimelineReadingPosition(index = 999, offset = -5.0, itemKey = "startup_deleted-status-id"),
            expectedIndex = 0,
            expectedOffset = 0.0,
        ) { queries, requests, maxLimit ->
            assertEquals(0, requests, "Out-of-range fallback must not call network")
            val rootQueries = queries.filter { it.isTimelineRootQuery() }
            assertEquals(1, rootQueries.size, "Out-of-range fallback must load in 1 DB load, got: $rootQueries")
            assertEquals(500L, maxLimit, "Initial load must be capped at MAX_INITIAL_RESTORE_LOAD_SIZE (500)")
        }

    @Test
    fun coldRestoreWithExtremeSavedIndexCapsInitialLoadAt500AndFinishesRestoring() =
        runDeepRestoreScenario(
            count = 1500,
            savedPosition = TimelineReadingPosition(index = 1200, offset = -20.0),
            expectedIndex = 1200,
            expectedOffset = -20.0,
        ) { queries, requests, maxLimit ->
            assertEquals(0, requests, "Extreme depth restore from cache must not call network")
            assertEquals(500L, maxLimit, "Initial load must cap at MAX_INITIAL_RESTORE_LOAD_SIZE (500)")
            val rootQueries = queries.filter { it.isTimelineRootQuery() }
            assertTrue(rootQueries.size > 1, "Index 1200 must continue loading via subsequent bounded chunks after initial 500-row load")
        }

    @Test
    fun coldPostHandlerDedupesInitialHydrationAndStillEmitsConcurrentWrites(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val dbPath = Files.createTempFile("flare-post-handler-dedup", ".db")
            val driver = RecordingDriver()
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                    .addCallback(TimelineRevisionCallback)
                    .setDriver(driver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val statusKey = MicroBlogKey("post-dedup-1", "test.social")
                val cachedPost = post(1).copy(statusKey = statusKey, content = UiTranslatableText("Cached dedup post".toUiPlainText()))
                db.connect {
                    saveToDatabase(db, listOf(TimelinePagingMapper.toDb(cachedPost, "post_only_$statusKey")))
                }
                assertNotNull(db.statusDao().getWithReferencesSync(statusKey, AccountType.Guest))

                startKoin {
                    modules(
                        module {
                            testSingle { db }
                            testSingle { appDataStore }
                            testSingle<CoroutineScope> { scope }
                            testSingle<PreTranslationService> { NoopPreTranslationService }
                            testSingle<PlatformFormatter> { TestFormatter() }
                        },
                    )
                }

                val handler =
                    PostHandler(
                        accountType = AccountType.Guest,
                        loader =
                            object : PostLoader {
                                override suspend fun status(statusKey: MicroBlogKey): UiTimelineV2 = error("unused")

                                override suspend fun deleteStatus(statusKey: MicroBlogKey) = error("unused")
                            },
                    )

                // Case 1: No concurrent write -> exactly 1 hydration pass even after syncTriggers() completes.
                driver.reset()
                val updates = Channel<UiTimelineV2>(Channel.UNLIMITED)
                val collector =
                    launch(Dispatchers.IO) {
                        handler
                            .post(statusKey)
                            .data
                            .filterIsInstance<CacheState.Success<UiTimelineV2>>()
                            .collect { updates.send(it.data) }
                    }
                try {
                    val first = withTimeout(2_000) { updates.receive() }
                    assertEquals("Cached dedup post", assertIs<UiTimelineV2.TimelinePostItem>(first).post.content.original.raw)
                    // Wait for syncTriggers() initial reconciliation emission.
                    delay(250)
                    val queries = driver.queries()
                    val hydrationQueries = queries.filter { it.isPostHydrationQuery() }
                    assertEquals(
                        1,
                        hydrationQueries.size,
                        "Opening a cached post without concurrent writes must execute only 1 hydration pass, got: $hydrationQueries (all: $queries)",
                    )
                    assertEquals(1L, driver.blobs.get(), "Expected exactly 1 BLOB read for the cached post, got queries: $queries")
                    assertNull(updates.tryReceive().getOrNull(), "No duplicate emission expected when post did not change")
                } finally {
                    collector.cancelAndJoin()
                }

                // Case 2: Concurrent write committed while writer is held before syncTriggers() completes must still emit.
                val releaseWriter = CompletableDeferred<Unit>()
                val writerEntered = CompletableDeferred<Unit>()
                val writerJob =
                    launch(Dispatchers.IO) {
                        db.connect {
                            writerEntered.complete(Unit)
                            releaseWriter.await()
                            val updatedPost = cachedPost.copy(content = UiTranslatableText("Concurrent update".toUiPlainText()))
                            db.statusDao().update(statusKey, AccountType.Guest, updatedPost, updatedPost.renderHash, updatedPost.searchText)
                        }
                    }
                val concurrentUpdates = Channel<UiTimelineV2>(Channel.UNLIMITED)
                val concurrentCollector =
                    launch(Dispatchers.IO) {
                        writerEntered.await()
                        handler
                            .post(statusKey)
                            .data
                            .filterIsInstance<CacheState.Success<UiTimelineV2>>()
                            .collect { concurrentUpdates.send(it.data) }
                    }
                try {
                    writerEntered.await()
                    val initial = withTimeout(2_000) { concurrentUpdates.receive() }
                    assertEquals("Cached dedup post", assertIs<UiTimelineV2.TimelinePostItem>(initial).post.content.original.raw)

                    releaseWriter.complete(Unit)
                    writerJob.join()

                    val refreshed =
                        withTimeoutOrNull(2_000) {
                            concurrentUpdates.receiveAsFlow().first {
                                (it as UiTimelineV2.TimelinePostItem).post.content.original.raw == "Concurrent update"
                            }
                        }
                    assertNotNull(refreshed, "PostHandler must emit updates committed concurrently before syncTriggers() finishes")
                } finally {
                    releaseWriter.complete(Unit)
                    concurrentCollector.cancelAndJoin()
                }

                // Case 3: Status-only cached post (no post_only_ row) also hydrates once.
                val statusOnlyKey = MicroBlogKey("post-dedup-status-only", "test.social")
                val statusOnlyPost =
                    post(2).copy(
                        statusKey = statusOnlyKey,
                        content = UiTranslatableText("Status-only cached".toUiPlainText()),
                    )
                db.statusDao().insert(
                    DbStatus(
                        statusKey = statusOnlyKey,
                        accountType = AccountType.Guest,
                        content = statusOnlyPost,
                        renderHash = statusOnlyPost.renderHash,
                    ),
                )
                driver.reset()
                val statusOnlyUpdates = Channel<UiTimelineV2>(Channel.UNLIMITED)
                val statusOnlyCollector =
                    launch(Dispatchers.IO) {
                        handler
                            .post(statusOnlyKey)
                            .data
                            .filterIsInstance<CacheState.Success<UiTimelineV2>>()
                            .collect { statusOnlyUpdates.send(it.data) }
                    }
                try {
                    val first = withTimeout(2_000) { statusOnlyUpdates.receive() }
                    assertEquals("Status-only cached", assertIs<UiTimelineV2.Post>(first).content.original.raw)
                    delay(250)
                    val queries = driver.queries()
                    assertEquals(
                        1,
                        queries.count { it.contains("DbStatus.content AS status_content", ignoreCase = true) },
                        "Status-only post must probe post_only_ timeline row once, got: $queries",
                    )
                    assertEquals(
                        1,
                        queries.count { it.contains("SELECT * FROM DbStatus WHERE statusKey =", ignoreCase = true) },
                        "Status-only post must hydrate DbStatus once, got: $queries",
                    )
                    assertEquals(1L, driver.blobs.get(), "Status-only post must read 1 BLOB, got: $queries")
                    assertNull(statusOnlyUpdates.tryReceive().getOrNull())
                } finally {
                    statusOnlyCollector.cancelAndJoin()
                }
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                stopKoin()
                db.close()
                deleteDatabaseFiles(dbPath)
                deleteTestRootPath(root)
            }
        }

    @Test
    fun postHandlerIgnoresDanglingInlineParentStatusReferencesWithoutRehydrating(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val dbPath = Files.createTempFile("flare-post-handler-dangling", ".db")
            val driver = RecordingDriver()
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                    .addCallback(TimelineRevisionCallback)
                    .setDriver(driver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val rootKey = MicroBlogKey("dangling-root", "test.social")
                val parentKey = MicroBlogKey("dangling-parent", "test.social")
                val grandparentKey = MicroBlogKey("dangling-grandparent", "test.social")
                val grandparentPost =
                    post(100).copy(
                        statusKey = grandparentKey,
                        content = UiTranslatableText("Grandparent".toUiPlainText()),
                    )
                val parentPost =
                    post(101).copy(
                        statusKey = parentKey,
                        content = UiTranslatableText("Parent".toUiPlainText()),
                        references = persistentListOf(UiTimelineV2.Post.Reference(grandparentKey, ReferenceType.Reply)),
                    )
                val rootItem =
                    UiTimelineV2.TimelinePostItem(
                        post =
                            post(102).copy(
                                statusKey = rootKey,
                                content = UiTranslatableText("Root with dangling parent".toUiPlainText()),
                            ),
                        presentation =
                            UiTimelineV2.PostPresentation(
                                inlineParents = persistentListOf(UiTimelineV2.TimelinePostItem(parentPost)),
                            ),
                    )
                val pagingKey = "post_only_$rootKey"
                db.connect {
                    saveToDatabase(db, listOf(TimelinePagingMapper.toDb(rootItem, pagingKey)))
                    val parentStatusId = DbStatus.createId(AccountType.Guest, parentKey)
                    val grandparentStatusId = DbStatus.createId(AccountType.Guest, grandparentKey)
                    db.statusReferenceDao().insertAll(
                        listOf(
                            DbStatusReference(
                                statusId = parentStatusId,
                                referenceStatusId = grandparentStatusId,
                                referenceType = ReferenceType.Reply,
                                referenceOrder = 0,
                            ),
                        ),
                    )
                    // Remove only the InlineParent DbStatus row while keeping presentation + orphaned status_reference rows.
                    db.statusDao().deleteStatusRow(parentKey, AccountType.Guest)
                    db.statusDao().insert(
                        DbStatus(
                            statusKey = grandparentKey,
                            accountType = AccountType.Guest,
                            content = grandparentPost,
                            renderHash = grandparentPost.renderHash,
                        ),
                    )
                }

                startKoin {
                    modules(
                        module {
                            testSingle { db }
                            testSingle { appDataStore }
                            testSingle<CoroutineScope> { scope }
                            testSingle<PreTranslationService> { NoopPreTranslationService }
                            testSingle<PlatformFormatter> { TestFormatter() }
                        },
                    )
                }

                val handler =
                    PostHandler(
                        accountType = AccountType.Guest,
                        loader =
                            object : PostLoader {
                                override suspend fun status(statusKey: MicroBlogKey): UiTimelineV2 = error("unused")

                                override suspend fun deleteStatus(statusKey: MicroBlogKey) = error("unused")
                            },
                    )

                val updates = Channel<UiTimelineV2>(Channel.UNLIMITED)
                val collector =
                    launch(Dispatchers.IO) {
                        handler
                            .post(rootKey)
                            .data
                            .filterIsInstance<CacheState.Success<UiTimelineV2>>()
                            .collect { updates.send(it.data) }
                    }
                try {
                    val initial = withTimeout(2_000) { updates.receive() }
                    assertEquals("Root with dangling parent", assertIs<UiTimelineV2.TimelinePostItem>(initial).post.content.original.raw)
                    delay(250)

                    driver.reset()
                    // Write an unrelated status to invalidate the global tables watched by PostHandler.
                    val unrelated = post(200).copy(statusKey = MicroBlogKey("unrelated-post", "test.social"))
                    db.connect {
                        saveToDatabase(db, listOf(TimelinePagingMapper.toDb(unrelated, "unrelated-timeline")))
                    }
                    delay(300)

                    val queries = driver.queries()
                    assertTrue(
                        queries.any {
                            it.contains("contentRevision", ignoreCase = true) &&
                                it.contains("DbPagingTimeline", ignoreCase = true)
                        },
                        "Expected PostHandler fingerprint check to run after unrelated write, got: $queries",
                    )
                    val hydrationQueries = queries.filter { it.isPostHydrationQuery() }
                    assertEquals(
                        0,
                        hydrationQueries.size,
                        "Dangling InlineParent status_reference rows must not cause repeated full re-hydration, " +
                            "got: $hydrationQueries (all: $queries)",
                    )
                    assertEquals(0L, driver.blobs.get(), "Expected 0 BLOB reads on unrelated invalidation, got queries: $queries")
                    assertNull(updates.tryReceive().getOrNull(), "Expected no duplicate PostHandler emission on unrelated invalidation")
                } finally {
                    collector.cancelAndJoin()
                }
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                stopKoin()
                db.close()
                deleteDatabaseFiles(dbPath)
                deleteTestRootPath(root)
            }
        }

    private fun runDeepRestoreScenario(
        count: Int,
        savedPosition: TimelineReadingPosition,
        expectedIndex: Int,
        expectedOffset: Double,
        verify: (queries: List<String>, networkRequests: Int, maxRootLimit: Long) -> Unit,
    ) = runBlocking {
        val main = Executors.newSingleThreadExecutor { Thread(it, "timeline-deep-restore") }.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        val root = createTestRootPath()
        val storage = OkioFileStorage(createTestFileSystem(), root)
        val dbPath = Files.createTempFile("flare-deep-restore", ".db")
        val driver = RecordingDriver()
        val cache =
            Room
                .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                .addCallback(TimelineRevisionCallback)
                .setDriver(driver)
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        val app =
            Room
                .memoryDatabaseBuilder<AppDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            val appData = AppDataStore(storage)
            appData.appSettingsStore.updateData {
                it.copy(rememberHomeTimelinePosition = true, refreshHomeTimelineOnLaunch = false, mxgaEnabled = false)
            }
            val settings =
                SettingsRepository(storage, appData, TimelineResolver(testPlatformRuntimeData(), unavailableAccountService()), cache)
            val notifications =
                object : InAppNotification {
                    override fun onProgress(
                        message: Message,
                        progress: Int,
                        total: Int,
                    ) = Unit

                    override fun onSuccess(message: Message) = Unit

                    override fun onError(
                        message: Message,
                        throwable: Throwable,
                    ) = Unit
                }
            startKoin {
                modules(
                    module {
                        testSingle { cache }
                        testSingle { appData }
                        testSingle { settings }
                        testSingle<CoroutineScope> { scope }
                        testSingle<PreTranslationService> { NoopPreTranslationService }
                        testSingle { LocalFilterRepository(app, scope) }
                        testSingle { MxgaRepository(storage, settings, scope) }
                        testSingle<PlatformRegistry> { testPlatformRegistry() }
                        testSingle<InAppNotification> { notifications }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }
            appData.homeTimelinePreferences.updateData {
                it.copy(positions = mapOf("home" to HomeTimelinePosition("startup", savedPosition, 1)))
            }
            cache.connect {
                saveToDatabase(cache, TimelinePagingMapper.toDb((0 until count).map(::post), "startup", (0L until count.toLong()).toList()))
                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("startup", nextKey = "remote"))
            }
            driver.reset()
            val requests = AtomicInteger()
            val loader =
                object : CacheableRemoteLoader<UiTimelineV2> {
                    override val pagingKey = "startup"

                    override suspend fun load(
                        pageSize: Int,
                        request: PagingRequest,
                    ): PagingResult<UiTimelineV2> {
                        requests.incrementAndGet()
                        return PagingResult(listOf(post(99_999)))
                    }
                }
            val presenter = TimelinePresenter(tabId = "home", loader = flowOf(loader), isHomeTimeline = true)
            val models = MutableStateFlow<TimelineState?>(null)
            scope.launch(Dispatchers.Main) {
                moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { models.value = it }
            }
            val ready =
                withTimeout(15_000) {
                    models.filterNotNull().first { model ->
                        val items = model.listState as? dev.dimension.flare.common.PagingState.Success
                        val target = model.reading?.restorePosition
                        target != null &&
                            target.index == expectedIndex &&
                            items != null &&
                            target.index < items.itemCount
                    }
                }
            val target = checkNotNull(ready.reading?.restorePosition)
            assertEquals(expectedIndex, target.index)
            assertEquals(expectedOffset, target.offset)
            verify(driver.queries(), requests.get(), driver.maxRootLimit.get())
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            stopKoin()
            cache.close()
            app.close()
            Dispatchers.resetMain()
            main.close()
            deleteDatabaseFiles(dbPath)
            deleteTestRootPath(root)
        }
    }

    private suspend fun withTempCacheDb(block: suspend (CacheDatabase, RecordingDriver) -> Unit) {
        val path = Files.createTempFile("flare-cold-keyset", ".db")
        val driver = RecordingDriver()
        val db =
            Room
                .databaseBuilder<CacheDatabase>(name = path.toString())
                .addCallback(TimelineRevisionCallback)
                .setDriver(driver)
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            block(db, driver)
        } finally {
            db.close()
            deleteDatabaseFiles(path)
        }
    }

    private fun TimelinePageItem.postId(): String = (baseItem as UiTimelineV2.TimelinePostItem).post.statusKey.id

    private fun String.isTimelineRootQuery(): Boolean =
        contains("DbStatus.content AS status_content", ignoreCase = true) &&
            contains("ORDER BY DbPagingTimeline.sortId", ignoreCase = true)

    private fun String.isTimelineIdentityQuery(): Boolean =
        contains("DbPagingTimeline._id AS timelineId", ignoreCase = true) &&
            contains("DbPagingTimeline.contentRevision AS contentRevision", ignoreCase = true)

    private fun String.isOffsetQuery(): Boolean = contains("OFFSET", ignoreCase = true)

    private fun List<String>.transactionQueries(): List<String> {
        val start = indexOfFirst { it.equals("BEGIN DEFERRED TRANSACTION", ignoreCase = true) }
        if (start < 0) return this
        val end = drop(start + 1).indexOfFirst { it.equals("END TRANSACTION", ignoreCase = true) }
        return if (end < 0) drop(start + 1) else subList(start + 1, start + 1 + end)
    }

    private fun String.isPostHydrationQuery(): Boolean =
        contains("DbStatus.content AS status_content", ignoreCase = true) ||
            contains("SELECT * FROM DbStatus WHERE statusKey =", ignoreCase = true)

    private suspend fun deleteDatabaseFiles(path: Path) {
        val files = listOf("", "-wal", "-shm").map { path.resolveSibling(path.fileName.toString() + it) }
        repeat(10) { attempt ->
            var locked = false
            for (file in files) {
                try {
                    Files.deleteIfExists(file)
                } catch (_: FileSystemException) {
                    locked = true
                }
            }
            if (!locked) return
            delay((attempt + 1) * 20L)
        }
        files.forEach { file ->
            runCatching { Files.deleteIfExists(file) }
                .onFailure { file.toFile().deleteOnExit() }
        }
    }

    private fun post(id: Int) =
        UiTimelineV2.Post(
            platformId = "xQt",
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = null,
            content = UiTranslatableText("Post $id".toUiPlainText()),
            actions = persistentListOf(),
            poll = null,
            statusKey = MicroBlogKey(id.toString(), "example.invalid"),
            card = null,
            createdAt = Instant.fromEpochMilliseconds(id.toLong()).toUi(),
            references = persistentListOf(),
            clickEvent = ClickEvent.Noop,
            accountType = AccountType.Guest,
        )

    private class RecordingDriver(
        private val delegate: SQLiteDriver = BundledSQLiteDriver(),
    ) : SQLiteDriver by delegate {
        private val recordedQueries = Collections.synchronizedList(mutableListOf<String>())
        val blobs = AtomicLong()
        val maxRootLimit = AtomicLong()

        fun reset() {
            synchronized(recordedQueries) {
                recordedQueries.clear()
            }
            blobs.set(0)
            maxRootLimit.set(0)
        }

        fun queries(): List<String> =
            synchronized(recordedQueries) {
                recordedQueries.toList()
            }

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val trimmed = sql.trim()
                    val isRootQuery = trimmed.isTimelineRootQuery()
                    val limitBindIndex =
                        if (isRootQuery) {
                            val limitPos = trimmed.indexOf("LIMIT ?", ignoreCase = true)
                            if (limitPos >= 0) trimmed.substring(0, limitPos).count { it == '?' } + 1 else -1
                        } else {
                            -1
                        }
                    val statement = connection.prepare(sql)
                    return object : SQLiteStatement by statement {
                        private var firstStep = true

                        override fun bindLong(
                            index: Int,
                            value: Long,
                        ) {
                            if (index == limitBindIndex) {
                                maxRootLimit.accumulateAndGet(value, ::maxOf)
                            }
                            statement.bindLong(index, value)
                        }

                        override fun step(): Boolean {
                            if (firstStep) {
                                recordedQueries += trimmed
                            }
                            firstStep = false
                            return statement.step()
                        }

                        override fun reset() {
                            statement.reset()
                            firstStep = true
                        }

                        override fun getBlob(index: Int): ByteArray = statement.getBlob(index).also { blobs.incrementAndGet() }
                    }
                }

                private fun String.isTimelineRootQuery(): Boolean =
                    contains("DbStatus.content AS status_content", ignoreCase = true) &&
                        contains("ORDER BY DbPagingTimeline.sortId", ignoreCase = true)
            }
        }
    }
}
