package dev.dimension.flare.data.database.cache

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.async.step
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.data.database.RoomCacheDatabaseMaintenance
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.buildCacheDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingKey
import dev.dimension.flare.data.database.createCacheDatabaseDriver
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.ui.presenter.settings.StoragePresenter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okio.Path.Companion.toPath
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

class CacheDatabaseTuningAndMaintenanceTest {
    @Test
    fun maintenanceSkipsUnopenedBuildCacheDatabaseAndWorksAfterOpen() =
        runBlocking {
            val tempDir = Files.createTempDirectory("flare-unopened-cache")
            val dbPath = tempDir.resolve("cache.db")
            val secondDbPath = tempDir.resolve("cache-2.db")
            val cache = buildCacheDatabase(Room.databaseBuilder<CacheDatabase>(name = dbPath.toAbsolutePath().toString()))
            val secondCache = buildCacheDatabase(Room.databaseBuilder<CacheDatabase>(name = secondDbPath.toAbsolutePath().toString()))
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val maintenance =
                    RoomCacheDatabaseMaintenance(
                        cacheDatabase = cache,
                        coroutineScope = scope,
                        optimizeDelay = Duration.ZERO,
                    )
                assertFalse(maintenance.checkpointPassive())
                maintenance.shrinkMemory()
                maintenance.optimizeIfNeeded()
                assertFalse(Files.exists(dbPath), "Unopened cache.db must not be created by maintenance calls")
                assertFalse(Files.exists(tempDir.resolve("cache.db-wal")))
                assertFalse(Files.exists(tempDir.resolve("cache.db-shm")))

                // Once opened by real app access, maintenance methods operate normally (including optimizeIfNeeded).
                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("opened-row", sourceHeads = "a".repeat(256)))
                assertTrue(Files.exists(dbPath))
                assertTrue(maintenance.checkpointPassive())
                maintenance.shrinkMemory()
                maintenance.optimizeIfNeeded()
                val statCount =
                    cache.useReaderConnection { reader ->
                        reader.usePrepared("SELECT COUNT(*) FROM sqlite_stat1") { statement ->
                            assertTrue(statement.step())
                            statement.getLong(0)
                        }
                    }
                assertTrue(statCount > 0L, "Expected optimizeIfNeeded() to run after DB opens")

                // Open tracking must remain per-instance so an unopened sibling DB is still skipped.
                val secondMaintenance =
                    RoomCacheDatabaseMaintenance(
                        cacheDatabase = secondCache,
                        coroutineScope = scope,
                        optimizeDelay = Duration.ZERO,
                    )
                assertFalse(secondMaintenance.checkpointPassive())
                secondMaintenance.shrinkMemory()
                secondMaintenance.optimizeIfNeeded()
                assertFalse(Files.exists(secondDbPath), "Sibling unopened cache-2.db must remain uncreated")
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                secondCache.close()
                cache.close()
                tempDir.toFile().deleteRecursively()
            }
        }

    @Test
    fun cacheDatabaseDriverAppliesExpectedPragmasWithoutTouchingJournalLimitOrPageSize() =
        runBlocking {
            val dbPath = Files.createTempFile("flare-cache-tuning", ".db")
            val cache = buildCacheDatabase(Room.databaseBuilder<CacheDatabase>(name = dbPath.toAbsolutePath().toString()))
            try {
                // Force writer and reader pool initialization.
                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("warmup"))
                assertEquals(-16384L, cache.queryWriterPragma("cache_size"))
                assertEquals(2L, cache.queryWriterPragma("temp_store"))
                assertEquals(5000L, cache.queryWriterPragma("busy_timeout"))
                assertEquals(-1L, cache.queryWriterPragma("journal_size_limit"))
                assertEquals(4096L, cache.queryWriterPragma("page_size"))

                assertEquals(-16384L, cache.queryReaderPragma("cache_size"))
                assertEquals(2L, cache.queryReaderPragma("temp_store"))
                assertEquals(5000L, cache.queryReaderPragma("busy_timeout"))
                assertEquals(-1L, cache.queryReaderPragma("journal_size_limit"))
                assertEquals(4096L, cache.queryReaderPragma("page_size"))
            } finally {
                cache.close()
                deleteDatabaseFiles(dbPath)
            }
        }

    @Test
    fun appDatabaseRetainsDefaultSqlitePageCacheSize() =
        runBlocking {
            val dbPath = Files.createTempFile("flare-app-default-cache", ".db")
            val app =
                Room
                    .databaseBuilder<AppDatabase>(name = dbPath.toAbsolutePath().toString())
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            try {
                assertEquals(-2000L, app.queryWriterPragma("cache_size"))
                assertEquals(-2000L, app.queryReaderPragma("cache_size"))
            } finally {
                app.close()
                deleteDatabaseFiles(dbPath)
            }
        }

    @Test
    fun optimizeIfNeededSetsAnalysisLimitPopulatesStat1AndRunsOnlyOnce() =
        runBlocking {
            val dbPath = Files.createTempFile("flare-cache-optimize", ".db")
            val analysisLimitCalls = AtomicInteger(0)
            val optimizeCalls = AtomicInteger(0)
            val baseDriver = createCacheDatabaseDriver()
            val trackingDriver =
                object : SQLiteDriver by baseDriver {
                    override fun open(fileName: String): SQLiteConnection {
                        val connection = baseDriver.open(fileName)
                        return object : SQLiteConnection by connection {
                            override fun prepare(sql: String): SQLiteStatement {
                                val normalized = sql.trim()
                                val statement = connection.prepare(sql)
                                return when {
                                    normalized.equals("PRAGMA analysis_limit = 400", ignoreCase = true) -> {
                                        object : SQLiteStatement by statement {
                                            override fun step(): Boolean {
                                                analysisLimitCalls.incrementAndGet()
                                                return statement.step()
                                            }
                                        }
                                    }
                                    normalized.equals("PRAGMA optimize = 0x10002", ignoreCase = true) -> {
                                        object : SQLiteStatement by statement {
                                            override fun step(): Boolean {
                                                optimizeCalls.incrementAndGet()
                                                return statement.step()
                                            }
                                        }
                                    }
                                    else -> statement
                                }
                            }
                        }
                    }
                }
            val cache =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toAbsolutePath().toString())
                    .setDriver(trackingDriver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                // Seed rows without running a writer-side SELECT so optimize = 0x10002 must populate sqlite_stat1.
                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("seed-1", sourceHeads = "a".repeat(256)))
                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("seed-2", sourceHeads = "b".repeat(256)))

                val maintenance =
                    RoomCacheDatabaseMaintenance(
                        cacheDatabase = cache,
                        coroutineScope = scope,
                        optimizeDelay = Duration.ZERO,
                    )
                maintenance.optimizeIfNeeded()

                assertEquals(1, analysisLimitCalls.get())
                assertEquals(1, optimizeCalls.get())
                val statCount =
                    cache.useReaderConnection { reader ->
                        reader.usePrepared("SELECT COUNT(*) FROM sqlite_stat1") { statement ->
                            assertTrue(statement.step())
                            statement.getLong(0)
                        }
                    }
                assertTrue(statCount > 0L, "Expected sqlite_stat1 to be populated after optimizeIfNeeded()")

                // Subsequent call in the same session must be a no-op.
                maintenance.optimizeIfNeeded()
                assertEquals(1, analysisLimitCalls.get())
                assertEquals(1, optimizeCalls.get())
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                cache.close()
                deleteDatabaseFiles(dbPath)
            }
        }

    @Test
    fun checkpointPassiveDoesNotBlockOnActiveReaderAndHandlesClosedDatabase() =
        runBlocking {
            val dbPath = Files.createTempFile("flare-cache-checkpoint", ".db")
            val path = dbPath.toAbsolutePath().toString()
            val cache = buildCacheDatabase(Room.databaseBuilder<CacheDatabase>(name = path))
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("before-reader"))
                val maintenance =
                    RoomCacheDatabaseMaintenance(
                        cacheDatabase = cache,
                        coroutineScope = scope,
                        optimizeDelay = Duration.ZERO,
                    )
                BundledSQLiteDriver().open(path).use { reader ->
                    reader.execSQL("BEGIN")
                    reader.prepare("SELECT COUNT(*) FROM DbPagingKey").use { statement ->
                        assertTrue(statement.step())
                    }
                    cache.pagingTimelineDao().insertPagingKey(DbPagingKey("during-reader"))
                    assertTrue(maintenance.checkpointPassive())
                }

                cache.close()
                assertFalse(maintenance.checkpointPassive())
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                cache.close()
                deleteDatabaseFiles(dbPath)
            }
        }

    @Test
    fun shrinkMemoryExecutesOnBothWriterAndReaderConnections() =
        runBlocking {
            val dbPath = Files.createTempFile("flare-cache-shrink", ".db")
            val shrinkCalls = AtomicInteger(0)
            val baseDriver = createCacheDatabaseDriver()
            val trackingDriver =
                object : SQLiteDriver by baseDriver {
                    override fun open(fileName: String): SQLiteConnection {
                        val connection = baseDriver.open(fileName)
                        return object : SQLiteConnection by connection {
                            override fun prepare(sql: String): SQLiteStatement {
                                val statement = connection.prepare(sql)
                                return if (sql.trim().equals("PRAGMA shrink_memory", ignoreCase = true)) {
                                    object : SQLiteStatement by statement {
                                        override fun step(): Boolean {
                                            shrinkCalls.incrementAndGet()
                                            return statement.step()
                                        }
                                    }
                                } else {
                                    statement
                                }
                            }
                        }
                    }
                }
            val cache =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toAbsolutePath().toString())
                    .setDriver(trackingDriver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("row-1"))
                val maintenance =
                    RoomCacheDatabaseMaintenance(
                        cacheDatabase = cache,
                        coroutineScope = scope,
                        optimizeDelay = Duration.ZERO,
                    )
                maintenance.shrinkMemory()
                assertEquals(2, shrinkCalls.get())
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                cache.close()
                deleteDatabaseFiles(dbPath)
            }
        }

    @Test
    fun manualClearVacuumsAndShrinksCacheDatabaseBelowQuarterOfPeakSize() =
        runBlocking {
            val tempDir = Files.createTempDirectory("flare-cache-vacuum")
            val appDbPath = tempDir.resolve("app.db")
            val cacheDbPath = tempDir.resolve("cache.db")
            val app =
                Room
                    .databaseBuilder<AppDatabase>(name = appDbPath.toAbsolutePath().toString())
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val cache = buildCacheDatabase(Room.databaseBuilder<CacheDatabase>(name = cacheDbPath.toAbsolutePath().toString()))
            val fs = createTestFileSystem()
            try {
                startKoin {
                    modules(
                        module {
                            testSingle { app }
                            testSingle { cache }
                            testSingle { AppDataStore(OkioFileStorage(fs, tempDir.toAbsolutePath().toString().toPath())) }
                        },
                    )
                }

                val payload = "x".repeat(16 * 1024)
                cache.useWriterConnection { writer ->
                    repeat(250) { index ->
                        writer.usePrepared(
                            "INSERT INTO DbPagingKey (pagingKey, nextKey, prevKey, generation, revision, sourceHeads, accountKeys) " +
                                "VALUES (?, NULL, NULL, ?, 0, ?, '[]')",
                        ) { statement ->
                            statement.bindText(1, "bulk-$index")
                            statement.bindText(2, "gen-$index")
                            statement.bindText(3, payload)
                            statement.step()
                        }
                    }
                    writer.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { statement ->
                        assertTrue(statement.step())
                    }
                }

                val peakSize = Files.size(cacheDbPath)
                assertTrue(peakSize > 1_000_000L, "Expected seeded cache.db to be >1MB, was $peakSize bytes")

                val presenter = StoragePresenter()
                assertTrue(presenter.clearCacheSuspend())
                assertNull(cache.pagingTimelineDao().getPagingKey("bulk-0"))

                val clearedSize = Files.size(cacheDbPath)
                assertTrue(
                    clearedSize < peakSize / 4,
                    "Expected cleared cache.db ($clearedSize bytes) to be < 25% of peak ($peakSize bytes)",
                )
            } finally {
                stopKoin()
                cache.close()
                app.close()
                tempDir.toFile().deleteRecursively()
            }
        }

    @Test
    fun clearCacheSuspendSkipsVacuumWhenCacheReaderHoldsLock() =
        runBlocking {
            val tempDir = Files.createTempDirectory("flare-cache-clear-locked")
            val appDbPath = tempDir.resolve("app.db")
            val cacheDbPath = tempDir.resolve("cache.db")
            val vacuumCallsAfterTruncate = AtomicInteger(0)
            val truncateCalls = AtomicInteger(0)
            val baseDriver = createCacheDatabaseDriver()
            val trackingDriver =
                object : SQLiteDriver by baseDriver {
                    override fun open(fileName: String): SQLiteConnection {
                        val connection = baseDriver.open(fileName)
                        return object : SQLiteConnection by connection {
                            override fun prepare(sql: String): SQLiteStatement {
                                val normalized = sql.trim()
                                val statement = connection.prepare(sql)
                                // Intercept step() rather than prepare() because Room 3 caches prepared statements.
                                // Room 3 clearAllTables() runs its own VACUUM before StoragePresenter calls truncateWal();
                                // only count VACUUM steps issued after StoragePresenter's initial wal_checkpoint(TRUNCATE).
                                return when {
                                    normalized.equals("VACUUM", ignoreCase = true) -> {
                                        object : SQLiteStatement by statement {
                                            override fun step(): Boolean {
                                                if (truncateCalls.get() > 0) {
                                                    vacuumCallsAfterTruncate.incrementAndGet()
                                                }
                                                return statement.step()
                                            }
                                        }
                                    }
                                    normalized.equals("PRAGMA wal_checkpoint(TRUNCATE)", ignoreCase = true) -> {
                                        object : SQLiteStatement by statement {
                                            override fun step(): Boolean {
                                                truncateCalls.incrementAndGet()
                                                return statement.step()
                                            }
                                        }
                                    }
                                    else -> statement
                                }
                            }
                        }
                    }
                }
            val app =
                Room
                    .databaseBuilder<AppDatabase>(name = appDbPath.toAbsolutePath().toString())
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val cache =
                Room
                    .databaseBuilder<CacheDatabase>(name = cacheDbPath.toAbsolutePath().toString())
                    .setDriver(trackingDriver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val fs = createTestFileSystem()
            try {
                startKoin {
                    modules(
                        module {
                            testSingle { app }
                            testSingle { cache }
                            testSingle { AppDataStore(OkioFileStorage(fs, tempDir.toAbsolutePath().toString().toPath())) }
                        },
                    )
                }

                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("locked-row"))
                val presenter = StoragePresenter()
                BundledSQLiteDriver().open(cacheDbPath.toAbsolutePath().toString()).use { reader ->
                    reader.execSQL("BEGIN")
                    reader.prepare("SELECT COUNT(*) FROM DbPagingKey").use { statement ->
                        assertTrue(statement.step())
                    }
                    assertFalse(presenter.clearCacheSuspend())
                }
                assertNull(cache.pagingTimelineDao().getPagingKey("locked-row"))
                assertEquals(1, truncateCalls.get())
                assertEquals(0, vacuumCallsAfterTruncate.get())
            } finally {
                stopKoin()
                cache.close()
                app.close()
                tempDir.toFile().deleteRecursively()
            }
        }

    @Test
    fun clearCacheSuspendIgnoresVacuumSqliteFullAndSkipsFollowUpTruncate() =
        runBlocking {
            val tempDir = Files.createTempDirectory("flare-cache-clear-full")
            val appDbPath = tempDir.resolve("app.db")
            val cacheDbPath = tempDir.resolve("cache.db")
            val vacuumCallsAfterTruncate = AtomicInteger(0)
            val truncateCalls = AtomicInteger(0)
            val baseDriver = createCacheDatabaseDriver()
            val failingVacuumDriver =
                object : SQLiteDriver by baseDriver {
                    override fun open(fileName: String): SQLiteConnection {
                        val connection = baseDriver.open(fileName)
                        return object : SQLiteConnection by connection {
                            override fun prepare(sql: String): SQLiteStatement {
                                val normalized = sql.trim()
                                val statement = connection.prepare(sql)
                                // Intercept step() rather than prepare() because Room 3 caches prepared statements.
                                // Room 3 clearAllTables() runs its own VACUUM before StoragePresenter calls truncateWal();
                                // fail only StoragePresenter's follow-up vacuumQuietly() execution.
                                return when {
                                    normalized.equals("VACUUM", ignoreCase = true) -> {
                                        object : SQLiteStatement by statement {
                                            override fun step(): Boolean {
                                                if (truncateCalls.get() > 0) {
                                                    vacuumCallsAfterTruncate.incrementAndGet()
                                                    throw SQLiteException("database or disk is full")
                                                }
                                                return statement.step()
                                            }
                                        }
                                    }
                                    normalized.equals("PRAGMA wal_checkpoint(TRUNCATE)", ignoreCase = true) -> {
                                        object : SQLiteStatement by statement {
                                            override fun step(): Boolean {
                                                truncateCalls.incrementAndGet()
                                                return statement.step()
                                            }
                                        }
                                    }
                                    else -> statement
                                }
                            }
                        }
                    }
                }
            val app =
                Room
                    .databaseBuilder<AppDatabase>(name = appDbPath.toAbsolutePath().toString())
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val cache =
                Room
                    .databaseBuilder<CacheDatabase>(name = cacheDbPath.toAbsolutePath().toString())
                    .setDriver(failingVacuumDriver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val fs = createTestFileSystem()
            try {
                startKoin {
                    modules(
                        module {
                            testSingle { app }
                            testSingle { cache }
                            testSingle { AppDataStore(OkioFileStorage(fs, tempDir.toAbsolutePath().toString().toPath())) }
                        },
                    )
                }

                cache.pagingTimelineDao().insertPagingKey(DbPagingKey("row-before-full"))
                val presenter = StoragePresenter()
                assertTrue(presenter.clearCacheSuspend())
                assertNull(cache.pagingTimelineDao().getPagingKey("row-before-full"))
                assertEquals(1, vacuumCallsAfterTruncate.get())
                assertEquals(1, truncateCalls.get())
            } finally {
                stopKoin()
                cache.close()
                app.close()
                tempDir.toFile().deleteRecursively()
            }
        }

    private suspend fun RoomDatabase.queryWriterPragma(name: String): Long =
        useWriterConnection { writer ->
            writer.usePrepared("PRAGMA $name") { statement ->
                assertTrue(statement.step())
                statement.getLong(0)
            }
        }

    private suspend fun RoomDatabase.queryReaderPragma(name: String): Long =
        useReaderConnection { reader ->
            reader.usePrepared("PRAGMA $name") { statement ->
                assertTrue(statement.step())
                statement.getLong(0)
            }
        }

    private fun deleteDatabaseFiles(dbPath: Path) {
        Files.deleteIfExists(dbPath)
        Files.deleteIfExists(Path.of("$dbPath-wal"))
        Files.deleteIfExists(Path.of("$dbPath-shm"))
    }
}
