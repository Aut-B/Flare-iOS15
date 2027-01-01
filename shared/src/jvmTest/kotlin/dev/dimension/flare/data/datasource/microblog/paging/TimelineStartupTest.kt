package dev.dimension.flare.data.datasource.microblog.paging

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.TimelineRevisionCallback
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingKey
import dev.dimension.flare.data.database.cache.model.TranslationDisplayOptions
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalPagingApi::class)
class TimelineStartupTest {
    @Test
    fun cachedHomeInitializeDoesNotReadContinuation() =
        runBlocking {
            for (remember in listOf(false, true)) {
                val path = Files.createTempFile("flare-startup-cursor", ".db")
                val driver = CountingDriver()
                val db =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path.toString())
                        .setDriver(driver)
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                try {
                    val initial = mediator(db, remember)
                    val dao = db.pagingTimelineDao()
                    dao.insertPagingKey(DbPagingKey(initial.pagingKey, nextKey = "x".repeat(1_000_000)))
                    db.connect { saveToDatabase(db, TimelinePagingMapper.toDb((0..39).map(::post), initial.pagingKey)) }
                    driver.reset()
                    mediator(db, remember).initialize()
                    TimelineDbPageLoader(db, initial.pagingKey, TimelineDbPageCache()).load(0, 20)
                    kotlin.test.assertEquals(
                        0L,
                        driver.largeTextReads.get(),
                        "Cached Home must not materialize a continuation before displaying posts",
                    )
                    kotlin.test.assertEquals(20L, driver.blobs.get(), "Cold starts must decode only the ordinary first page")
                    assertEquals(1L, driver.rootQueries.get(), "Cold starts must use one ordinary page read")
                    kotlin.test.assertEquals(0L, driver.anchorLookups.get(), "Cold starts must not locate a refresh anchor")
                } finally {
                    db.close()
                    deleteDatabaseFiles(path)
                }
            }
        }

    @Test
    fun cachedHomeDoesNotWaitForAnUnrelatedWriter() =
        runBlocking {
            val outcomes = mutableListOf<Boolean>()
            for (remember in listOf(false, true)) {
                val path = Files.createTempFile("flare-startup", ".db")
                val db =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path.toString())
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(BundledSQLiteDriver())
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                val release = CompletableDeferred<Unit>()
                try {
                    val initial = mediator(db, remember)
                    db.connect { saveToDatabase(db, TimelinePagingMapper.toDb((0..59).map(::post), initial.pagingKey)) }
                    // Open the reader before taking the writer, so schema initialization is not part of this contention test.
                    TimelineDbPageLoader(db, initial.pagingKey, TimelineDbPageCache()).load(0, 20)
                    val entered = CompletableDeferred<Unit>()
                    val writer =
                        launch(Dispatchers.IO) {
                            db.connect {
                                entered.complete(Unit)
                                release.await()
                            }
                        }
                    entered.await()
                    TimelineDbPageLoader(db, initial.pagingKey, TimelineDbPageCache()).load(0, 20)
                    val home =
                        async(Dispatchers.IO) {
                            mediator(db, remember).initialize()
                            TimelineDbPageLoader(db, initial.pagingKey, TimelineDbPageCache()).load(0, 20)
                        }
                    val ready = withTimeoutOrNull(1_000) { home.await() } != null
                    outcomes += ready
                    release.complete(Unit)
                    home.await()
                    writer.join()
                } finally {
                    release.complete(Unit)
                    db.close()
                    deleteDatabaseFiles(path)
                }
            }
            assertTrue(outcomes.all { it }, "Both settings must display an existing cache without waiting for unrelated writes")
        }

    @Test
    fun pagingSourceFirstLoadDoesNotWaitForHeldWriterAndReconcilesConcurrentWrites() =
        runBlocking {
            val path = Files.createTempFile("flare-paging-writer", ".db")
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = path.toString())
                    .addCallback(TimelineRevisionCallback)
                    .setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            try {
                db.connect {
                    val indices = 0..39
                    saveToDatabase(db, TimelinePagingMapper.toDb(indices.map(::post), "startup", indices.map { it.toLong() }))
                }
                // Warm initial open so schema setup is excluded from the writer-hold check.
                TimelineDbPageLoader(db, "startup", TimelineDbPageCache()).load(0, 20)

                // Case 1: Unrelated held writer must not block initial PagingSource load or cause spurious invalidation.
                val enteredUnrelated = CompletableDeferred<Unit>()
                val releaseUnrelated = CompletableDeferred<Unit>()
                val unrelatedWriter =
                    launch(Dispatchers.IO) {
                        db.connect {
                            enteredUnrelated.complete(Unit)
                            releaseUnrelated.await()
                        }
                    }
                enteredUnrelated.await()
                val quietSource = OffsetFromStartPagingSource(TimelineDbPageLoader(db, "startup", TimelineDbPageCache()))
                try {
                    val page =
                        withTimeoutOrNull(1_000) {
                            quietSource.load(PagingSource.LoadParams.Refresh(null, 20, false))
                        }
                    val loaded = assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, TimelinePageItem>>(page)
                    assertEquals(20, loaded.data.size)
                    releaseUnrelated.complete(Unit)
                    unrelatedWriter.join()
                    delay(150)
                    assertFalse(quietSource.invalid, "No-op writer must not spuriously invalidate PagingSource after triggers sync")
                } finally {
                    releaseUnrelated.complete(Unit)
                    unrelatedWriter.join()
                    quietSource.invalidate()
                }

                // Case 2: Concurrent timeline write committed before syncTriggers() completes must trigger post-sync reconciliation.
                val enteredMutating = CompletableDeferred<Unit>()
                val commitWrite = CompletableDeferred<Unit>()
                val mutatingWriter =
                    launch(Dispatchers.IO) {
                        db.connect {
                            enteredMutating.complete(Unit)
                            commitWrite.await()
                            saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(-1)), "startup", listOf(-1L)))
                        }
                    }
                enteredMutating.await()
                val invalidated = CompletableDeferred<Unit>()
                val racingSource = OffsetFromStartPagingSource(TimelineDbPageLoader(db, "startup", TimelineDbPageCache()))
                racingSource.registerInvalidatedCallback { invalidated.complete(Unit) }
                try {
                    val page =
                        withTimeoutOrNull(1_000) {
                            racingSource.load(PagingSource.LoadParams.Refresh(null, 20, false))
                        }
                    val loaded = assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, TimelinePageItem>>(page)
                    assertEquals(20, loaded.data.size)
                    assertEquals("0", (loaded.data.first().baseItem as UiTimelineV2.TimelinePostItem).post.statusKey.id)

                    commitWrite.complete(Unit)
                    mutatingWriter.join()
                    assertNotNull(
                        withTimeoutOrNull(2_000) { invalidated.await() },
                        "PagingSource must reconcile and invalidate after a write committed while triggers were not yet synced",
                    )
                } finally {
                    commitWrite.complete(Unit)
                    mutatingWriter.join()
                    racingSource.invalidate()
                }
            } finally {
                db.close()
                deleteDatabaseFiles(path)
            }
        }

    @Test
    fun cachedHomeRefreshDoesNotAcquireWriterBeforeNetworkFetch() =
        runBlocking {
            val path = Files.createTempFile("flare-refresh-writer", ".db")
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = path.toString())
                    .addCallback(TimelineRevisionCallback)
                    .setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val releaseWriter = CompletableDeferred<Unit>()
            val allowNetworkFinish = CompletableDeferred<Unit>()
            try {
                db.pagingTimelineDao().insertPagingKey(DbPagingKey("startup"))
                db.connect { saveToDatabase(db, TimelinePagingMapper.toDb((0..19).map(::post), "startup")) }
                TimelineDbPageLoader(db, "startup", TimelineDbPageCache()).load(0, 20)

                val writerEntered = CompletableDeferred<Unit>()
                val writer =
                    launch(Dispatchers.IO) {
                        db.connect {
                            writerEntered.complete(Unit)
                            releaseWriter.await()
                        }
                    }
                writerEntered.await()

                val networkReached = CompletableDeferred<Unit>()
                val remote =
                    mediator(db, remember = false) {
                        networkReached.complete(Unit)
                        allowNetworkFinish.await()
                        PagingResult(listOf(post(-1)))
                    }
                val refreshJob =
                    async(Dispatchers.IO) {
                        remote.load(
                            LoadType.REFRESH,
                            PagingState(emptyList(), null, PagingConfig(20), 0),
                        )
                    }

                assertNotNull(
                    withTimeoutOrNull(1_000) { networkReached.await() },
                    "Home refresh must read existing DbPagingKey on a reader without waiting for the writer",
                )
                releaseWriter.complete(Unit)
                allowNetworkFinish.complete(Unit)
                assertIs<RemoteMediator.MediatorResult.Success>(withTimeoutOrNull(2_000) { refreshJob.await() })
                writer.join()
            } finally {
                releaseWriter.complete(Unit)
                allowNetworkFinish.complete(Unit)
                db.close()
                deleteDatabaseFiles(path)
            }
        }

    @Test
    fun timelineRevisionCallbackSkipsDdlOnReopenAndRepairsMissingOrLegacyTriggers() =
        runBlocking {
            val path = Files.createTempFile("flare-trigger-reopen", ".db")
            try {
                val firstOpenDriver = CountingDriver()
                val firstDb =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path.toString())
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(firstOpenDriver)
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                try {
                    firstDb.pagingTimelineDao().anyPaging("startup")
                } finally {
                    firstDb.close()
                }
                assertTrue(firstOpenDriver.triggerDdls.get() > 0L, "First open should install revision triggers")

                val reopenDriver = CountingDriver()
                val reopenDb =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path.toString())
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(reopenDriver)
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                try {
                    reopenDb.pagingTimelineDao().anyPaging("startup")
                } finally {
                    reopenDb.close()
                }
                assertEquals(0L, reopenDriver.triggerDdls.get(), "Reopening an initialized DB must skip redundant trigger DDLs")

                // Simulate a missing v3 trigger, a stale v2 trigger, and a stale legacy unversioned trigger; next open must repair all three.
                BundledSQLiteDriver().open(path.toString()).use { conn ->
                    conn.prepare("DROP TRIGGER timeline_status_insert_revision_v3").use { it.step() }
                    conn
                        .prepare(
                            "CREATE TRIGGER timeline_status_update_revision_v2 AFTER UPDATE ON DbStatus BEGIN SELECT 1; END",
                        ).use { it.step() }
                    conn
                        .prepare(
                            "CREATE TRIGGER timeline_status_insert_revision AFTER INSERT ON DbStatus BEGIN SELECT 1; END",
                        ).use { it.step() }
                }
                val repairDriver = CountingDriver()
                val repairDb =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path.toString())
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(repairDriver)
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                try {
                    repairDb.pagingTimelineDao().anyPaging("startup")
                } finally {
                    repairDb.close()
                }
                assertTrue(repairDriver.triggerDdls.get() > 0L, "Missing, v2, or legacy triggers must trigger DDL repair")
                BundledSQLiteDriver().open(path.toString()).use { conn ->
                    conn
                        .prepare(
                            "SELECT name FROM sqlite_master WHERE type = 'trigger' AND name IN (" +
                                "'timeline_status_insert_revision_v3', " +
                                "'timeline_status_update_revision_v2', " +
                                "'timeline_status_insert_revision'" +
                                ")",
                        ).use { stmt ->
                            val names = buildSet { while (stmt.step()) add(stmt.getText(0)) }
                            assertEquals(setOf("timeline_status_insert_revision_v3"), names)
                        }
                }

                val verifyDriver = CountingDriver()
                val verifyDb =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path.toString())
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(verifyDriver)
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                try {
                    verifyDb.pagingTimelineDao().anyPaging("startup")
                } finally {
                    verifyDb.close()
                }
                assertEquals(0L, verifyDriver.triggerDdls.get(), "Repaired DB must skip trigger DDLs on subsequent open")
            } finally {
                deleteDatabaseFiles(path)
            }
        }

    @Test
    fun normalPagingReusesTheCachedPrefix() =
        runBlocking {
            val path = Files.createTempFile("flare-startup-prefix", ".db")
            val driver = CountingDriver()
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = path.toString())
                    .addCallback(TimelineRevisionCallback)
                    .setDriver(driver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            try {
                db.connect { saveToDatabase(db, TimelinePagingMapper.toDb((0..199).map(::post), "startup")) }
                driver.reset()
                val source = OffsetFromStartPagingSource(TimelineDbPageLoader(db, "startup", TimelineDbPageCache()))
                try {
                    source.load(PagingSource.LoadParams.Refresh(null, 20, false))
                    source.load(PagingSource.LoadParams.Refresh(OffsetFromStartPagingKey.Refresh(100), 20, false))
                    kotlin.test.assertEquals(100L, driver.blobs.get(), "Extending a normal prefix must not decode its existing posts again")
                    kotlin.test.assertEquals(0L, driver.anchorLookups.get(), "Index restoration must not locate a refresh anchor")
                } finally {
                    source.invalidate()
                }
            } finally {
                db.close()
                deleteDatabaseFiles(path)
            }
        }

    @Test
    fun scatteredUpdatesAndAnUncachedTailOnlyDecodeChangedPosts() =
        runBlocking { checkScatteredUpdates(cachedSize = 100, changed = setOf(5, 6, 42, 80, 99)) }

    @Test
    fun denseScatteredUpdatesStayBatchedAcrossTheSqlParameterLimit() =
        runBlocking { checkScatteredUpdates(cachedSize = 1000, changed = (0 until 1000 step 2).toSet()) }

    private suspend fun checkScatteredUpdates(
        cachedSize: Int,
        changed: Set<Int>,
    ) {
        val path = Files.createTempFile("flare-scattered-refresh", ".db")
        val driver = CountingDriver()
        val db =
            Room
                .databaseBuilder<CacheDatabase>(name = path.toString())
                .addCallback(TimelineRevisionCallback)
                .setDriver(driver)
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            db.connect {
                val indices = 0 until cachedSize + 100
                saveToDatabase(db, TimelinePagingMapper.toDb(indices.map(::post), "startup", indices.map { it.toLong() }))
            }
            val loader = TimelineDbPageLoader(db, "startup", TimelineDbPageCache())
            val options = TranslationDisplayOptions(false, false, "")
            val before = loader.load(0, cachedSize)
            val beforeUi = before.map { it.toUi(options) }
            db.connect {
                changed.forEach { index ->
                    val updated = post(index).copy(content = UiTranslatableText("Updated $index".toUiPlainText()))
                    db.statusDao().update(updated.statusKey, AccountType.Guest, updated, updated.renderHash, updated.searchText)
                }
            }

            driver.reset()
            val after = loader.load(0, cachedSize + 20)
            assertEquals(changed.size.toLong() + 20, driver.blobs.get(), "Only changed posts and the uncached tail need decoding")
            assertTrue(driver.rootQueries.get() <= 2, "Scattered posts must be batched; executed ${driver.rootQueries.get()} root queries")
            assertEquals(0L, driver.subsetRangeScans.get(), "Subset reads must seek primary keys without scanning the whole timeline")
            assertEquals(0L, driver.anchorLookups.get())
            before.indices.forEach { index ->
                if (index in changed) {
                    assertNotSame(before[index], after[index])
                    assertEquals(
                        "Updated $index",
                        (after[index].baseItem as UiTimelineV2.TimelinePostItem)
                            .post.content.original.raw,
                    )
                } else {
                    assertSame(before[index], after[index])
                    assertSame(beforeUi[index], after[index].toUi(options))
                }
            }
            val fresh = TimelineDbPageLoader(db, "startup", TimelineDbPageCache()).load(0, cachedSize + 20)
            assertEquals(fresh.map { it.toUi(options) }, after.map { it.toUi(options) })
            driver.reset()
            loader.load(0, cachedSize + 20).forEachIndexed { index, item -> assertSame(after[index], item) }
            assertEquals(0L, driver.blobs.get(), "An unchanged refresh must decode nothing")
            assertEquals(0L, driver.rootQueries.get())
            val tail = loader.load(cachedSize + 20, 20)
            assertEquals(20, tail.size)
            assertEquals(20L, driver.blobs.get())
            assertEquals((cachedSize + 20).toString(), (tail.first().baseItem as UiTimelineV2.TimelinePostItem).post.statusKey.id)
        } finally {
            db.close()
            deleteDatabaseFiles(path)
        }
    }

    @Test
    fun refreshingAndFillingAGapDoNotMaterializeTheStoredTailCursor() =
        runBlocking {
            val path = Files.createTempFile("flare-refresh-cursor", ".db")
            val driver = CountingDriver()
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = path.toString())
                    .setDriver(driver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            try {
                val dao = db.pagingTimelineDao()
                dao.insertPagingKey(DbPagingKey("startup", nextKey = "x".repeat(1_000_000)))
                db.connect { saveToDatabase(db, TimelinePagingMapper.toDb((0..39).map(::post), "startup")) }
                var response = PagingResult<UiTimelineV2>(listOf(post(-1)), nextKey = "gap")
                val remote = mediator(db, true) { response }
                driver.reset()
                remote.load(
                    androidx.paging.LoadType.REFRESH,
                    androidx.paging.PagingState(emptyList(), null, androidx.paging.PagingConfig(20), 0),
                )
                val gap =
                    TimelineDbPageLoader(db, "startup", TimelineDbPageCache())
                        .load(0, 20)
                        .map { it.baseItem }
                        .filterIsInstance<UiTimelineV2.Gap>()
                        .single()
                response = PagingResult(listOf(post(-2)))
                remote.loadGap(gap)
                kotlin.test.assertEquals(0L, driver.largeTextReads.get())
                kotlin.test.assertEquals(
                    1_000_000,
                    dao.getNextKey("startup")?.length,
                    "Refresh must preserve the old tail without decoding it",
                )
            } finally {
                db.close()
                deleteDatabaseFiles(path)
            }
        }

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

    private fun mediator(
        db: CacheDatabase,
        remember: Boolean,
        response: suspend () -> PagingResult<UiTimelineV2> = { error("Network must not be needed") },
    ) = TimelineRemoteMediator(
        object : CacheableRemoteLoader<UiTimelineV2> {
            override val pagingKey = "startup"
            override val refreshGapOncePerSession = true

            override suspend fun load(
                pageSize: Int,
                request: PagingRequest,
            ): PagingResult<UiTimelineV2> = response()
        },
        db,
        false,
        retainHistory = remember,
        refreshSession = HomeTimelineRefreshSessions().forTimeline("home", "startup"),
    )

    private fun post(id: Int) =
        UiTimelineV2.Post(
            platformId = "xQt",
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = null,
            content = UiTranslatableText(("Post $id " + "cached content ".repeat(200)).toUiPlainText()),
            actions = persistentListOf(),
            poll = null,
            statusKey = MicroBlogKey(id.toString(), "example.invalid"),
            card = null,
            createdAt = Instant.fromEpochMilliseconds(id.toLong()).toUi(),
            references = persistentListOf(),
            clickEvent = ClickEvent.Noop,
            accountType = AccountType.Guest,
        )

    private class CountingDriver(
        private val delegate: SQLiteDriver = BundledSQLiteDriver(),
    ) : SQLiteDriver by delegate {
        val blobs = AtomicLong()
        val largeTextReads = AtomicLong()
        val anchorLookups = AtomicLong()
        val rootQueries = AtomicLong()
        val subsetRangeScans = AtomicLong()
        val triggerDdls = AtomicLong()

        fun reset() {
            blobs.set(0)
            largeTextReads.set(0)
            anchorLookups.set(0)
            rootQueries.set(0)
            subsetRangeScans.set(0)
            triggerDdls.set(0)
        }

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val trimmed = sql.trimStart()
                    if (trimmed.startsWith("CREATE TRIGGER", ignoreCase = true) || trimmed.startsWith("DROP TRIGGER", ignoreCase = true)) {
                        triggerDdls.incrementAndGet()
                    }
                    if (sql.startsWith("SELECT COUNT(*) FROM DbPagingTimeline")) anchorLookups.incrementAndGet()
                    val isRootQuery = "DbStatus.content AS status_content" in sql
                    val statement = connection.prepare(sql)
                    return object : SQLiteStatement by statement {
                        private var firstStep = true

                        override fun step(): Boolean {
                            if (firstStep && isRootQuery) rootQueries.incrementAndGet()
                            if (firstStep && isRootQuery && "._id IN (" in sql) {
                                connection.prepare("EXPLAIN QUERY PLAN $sql").use { plan ->
                                    while (plan.step()) {
                                        if ("pagingKey=?" in plan.getText(3)) subsetRangeScans.incrementAndGet()
                                    }
                                }
                            }
                            firstStep = false
                            return statement.step()
                        }

                        override fun reset() {
                            statement.reset()
                            firstStep = true
                        }

                        override fun getText(index: Int): String =
                            statement.getText(index).also {
                                if (it.length >= 1_000_000) largeTextReads.incrementAndGet()
                            }

                        override fun getBlob(index: Int): ByteArray = statement.getBlob(index).also { blobs.incrementAndGet() }
                    }
                }
            }
        }
    }
}
