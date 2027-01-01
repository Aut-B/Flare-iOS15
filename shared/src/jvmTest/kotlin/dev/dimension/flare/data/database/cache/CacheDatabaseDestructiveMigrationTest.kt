package dev.dimension.flare.data.database.cache

import androidx.room3.Room
import androidx.room3.useWriterConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.dimension.flare.data.database.buildCacheDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingTimeline
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CacheDatabaseDestructiveMigrationTest {
    @Test
    fun masterV56CacheWithoutMangaTablesIsSilentlyRebuiltAtCurrentVersion() =
        runTest {
            val databasePath = Files.createTempFile("flare-cache-master-v56", ".db")
            val path = databasePath.toAbsolutePath().toString()
            val profileKey = MicroBlogKey("me", "example.social")
            val owner = AccountType.Specific(profileKey)
            try {
                // Seed current schema then downgrade to a master-like v56 schema without manga tables or matching identity hash.
                withCache(path) { database ->
                    database.userDao().getProfileTabsSync(owner, profileKey)
                }
                BundledSQLiteDriver().open(path).use { connection ->
                    connection.execSQL("DROP TABLE DbMangaChapterProgress")
                    connection.execSQL("DROP TABLE DbMangaState")
                    connection.execSQL("UPDATE room_master_table SET identity_hash = '301b52290882c35fd112a882504b2475' WHERE id = 42")
                    connection.execSQL("PRAGMA user_version = 56")
                }

                withCache(path) { rebuilt ->
                    assertEquals(0L, rebuilt.statusDao().count().first())
                    assertEquals(null, rebuilt.mangaProgressDao().getState(owner, MicroBlogKey("m-1", "example.social")))
                }

                BundledSQLiteDriver().open(path).use { connection ->
                    connection.prepare("PRAGMA user_version").use { statement ->
                        assertEquals(true, statement.step())
                        assertEquals(CACHE_DATABASE_VERSION.toLong(), statement.getLong(0))
                    }
                }
            } finally {
                Files.deleteIfExists(databasePath)
            }
        }

    @Test
    fun version57IsSilentlyRebuiltAtCurrentVersion() =
        runTest {
            val file = Files.createTempFile("flare-cache-v57", ".db")
            val path = file.toAbsolutePath().toString()
            val row = DbPagingTimeline(pagingKey = "home", statusId = "cached-post", sortId = 42L)
            try {
                withCache(path) { it.pagingTimelineDao().insertNew(listOf(row)) }
                BundledSQLiteDriver().open(path).use { connection ->
                    val triggerNames =
                        connection
                            .prepare("SELECT name FROM sqlite_master WHERE type = 'trigger' AND tbl_name = 'DbPagingTimeline'")
                            .use { statement ->
                                buildList {
                                    while (statement.step()) {
                                        add(statement.getText(0))
                                    }
                                }
                            }
                    triggerNames.forEach { triggerName ->
                        val escaped = triggerName.replace("\"", "\"\"")
                        connection.execSQL("DROP TRIGGER IF EXISTS \"$escaped\"")
                    }
                    connection.execSQL("ALTER TABLE DbPagingTimeline DROP COLUMN replyPreview")
                    connection.execSQL("PRAGMA user_version = 57")
                }
                withCache(path) { rebuilt ->
                    assertEquals(0L, rebuilt.statusDao().count().first())
                    assertNull(rebuilt.pagingTimelineDao().getRow(row.pagingKey, row._id))
                }
                BundledSQLiteDriver().open(path).use { connection ->
                    connection.prepare("PRAGMA user_version").use { statement ->
                        assertEquals(true, statement.step())
                        assertEquals(CACHE_DATABASE_VERSION.toLong(), statement.getLong(0))
                    }
                }
            } finally {
                Files.deleteIfExists(file)
            }
        }

    @Test
    fun olderAndNewerCacheVersionsAreRebuiltWithoutMigration() =
        runTest {
            listOf(44, 45, 47, 48, 49, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, CACHE_DATABASE_VERSION + 1).forEach { version ->
                assertCacheIsRebuilt(fromVersion = version)
            }
        }

    private suspend fun assertCacheIsRebuilt(fromVersion: Int) {
        val databasePath = Files.createTempFile("flare-cache-v$fromVersion", ".db")
        val path = databasePath.toAbsolutePath().toString()
        try {
            BundledSQLiteDriver().open(path).use { connection ->
                connection.execSQL("CREATE TABLE old_cache_fixture(id INTEGER PRIMARY KEY, value TEXT NOT NULL)")
                connection.execSQL("INSERT INTO old_cache_fixture(value) VALUES ('discard me')")
                connection.execSQL("PRAGMA user_version = $fromVersion")
            }

            withCache(path) { rebuilt ->
                rebuilt.useWriterConnection { }
                assertEquals(0L, rebuilt.statusDao().count().first())
            }

            BundledSQLiteDriver().open(path).use { connection ->
                connection.prepare("PRAGMA user_version").use { statement ->
                    assertEquals(true, statement.step())
                    assertEquals(CACHE_DATABASE_VERSION.toLong(), statement.getLong(0))
                }
                connection
                    .prepare(
                        "SELECT COUNT(*) FROM sqlite_master " +
                            "WHERE type = 'table' AND name = 'old_cache_fixture'",
                    ).use { statement ->
                        assertEquals(true, statement.step())
                        assertEquals(0L, statement.getLong(0))
                    }
            }
        } finally {
            Files.deleteIfExists(databasePath)
        }
    }

    private suspend fun withCache(
        path: String,
        block: suspend (CacheDatabase) -> Unit,
    ) {
        val database = buildCacheDatabase(Room.databaseBuilder<CacheDatabase>(name = path))
        try {
            block(database)
        } finally {
            database.close()
        }
    }
}
