package dev.dimension.flare.data.database.cache

import androidx.paging.PagingSource
import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.async.prepare
import androidx.sqlite.async.step
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.mapper.toDbUser
import dev.dimension.flare.data.database.cache.mapper.upsertUser
import dev.dimension.flare.data.database.cache.model.DbStatusWithReference
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.datasource.microblog.paging.OffsetFromStartPagingKey
import dev.dimension.flare.data.datasource.microblog.paging.OffsetFromStartPagingSource
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.data.repository.DatabaseLocalCacheRepository
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.presenter.settings.LocalCacheStatusSearchDbPageLoader
import dev.dimension.flare.ui.presenter.settings.LocalCacheUserSearchDbPageLoader
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class LocalCacheFtsSearchTest {
    @Test
    fun fts5QueriesUseVirtualTableIndexM1() =
        runTest {
            withTempDatabase { db, _ ->
                // Trigger onOpen so FTS5 tables and compile-option cache are initialized.
                db.pagingTimelineDao().anyPaging("init")
                assertTrue(
                    TimelineRevisionCallback.isFts5Available(),
                    "BundledSQLiteDriver must enable FTS5",
                )

                val statusPlan =
                    db.explainQueryPlan(
                        "SELECT DbStatus.* " +
                            "FROM DbStatusSearchFts " +
                            "INNER JOIN DbStatusSearch ON DbStatusSearch.rowid = DbStatusSearchFts.rowid " +
                            "INNER JOIN DbStatus ON DbStatus.id = DbStatusSearch.statusId " +
                            "WHERE DbStatusSearchFts MATCH '\"benchmark\"' " +
                            "AND DbStatusSearch.text LIKE '%benchmark%' ESCAPE '\\' " +
                            "LIMIT 20",
                    )
                assertTrue(
                    statusPlan.contains("VIRTUAL TABLE INDEX 0:M1"),
                    "Expected status FTS query to use VIRTUAL TABLE INDEX 0:M1, got: $statusPlan",
                )

                val statusPagePlan =
                    db.explainQueryPlan(
                        "SELECT DbStatus.* " +
                            "FROM DbStatusSearchFts " +
                            "INNER JOIN DbStatusSearch ON DbStatusSearch.rowid = DbStatusSearchFts.rowid " +
                            "INNER JOIN DbStatus ON DbStatus.id = DbStatusSearch.statusId " +
                            "WHERE DbStatusSearchFts MATCH '\"benchmark\"' " +
                            "AND DbStatusSearch.text LIKE '%benchmark%' ESCAPE '\\' " +
                            "ORDER BY DbStatusSearchFts.rowid " +
                            "LIMIT 20 OFFSET 0",
                    )
                // FTS5 sets idxNum bit 0x40 (64) when ORDER BY rowid is consumed natively without sorting.
                assertTrue(
                    statusPagePlan.contains("VIRTUAL TABLE INDEX 64:M1"),
                    "Expected paged status FTS query to use VIRTUAL TABLE INDEX 64:M1, got: $statusPagePlan",
                )
                assertTrue(
                    !statusPagePlan.contains("USE TEMP B-TREE FOR ORDER BY"),
                    "Expected paged status FTS query ordered by rowid to avoid temp B-tree sort, got: $statusPagePlan",
                )

                // FTS5 encodes the MATCH hidden column index in idxStr: col 1 (M1) for 1-col DbStatusSearchFts,
                // col 2 (M2) for 2-col DbUserSearchFts (name, canonicalHandle).
                val userPlan =
                    db.explainQueryPlan(
                        "SELECT DbUser.* " +
                            "FROM DbUserSearchFts " +
                            "INNER JOIN DbUser ON DbUser.rowid = DbUserSearchFts.rowid " +
                            "WHERE DbUserSearchFts MATCH '\"benchmark\"' " +
                            "AND (DbUser.name LIKE '%benchmark%' ESCAPE '\\' OR DbUser.canonicalHandle LIKE '%benchmark%' ESCAPE '\\') " +
                            "ORDER BY DbUser.name COLLATE NOCASE " +
                            "LIMIT 20",
                    )
                assertTrue(
                    userPlan.contains("VIRTUAL TABLE INDEX 0:M2"),
                    "Expected user FTS query to use FTS5 MATCH virtual table index 0:M2, got: $userPlan",
                )
            }
        }

    @Test
    fun searchPostsAndUsersMatchAsciiAndCjkViaFts5AndShortQueryFallback() =
        runTest {
            withTempDatabase { db, _ ->
                val repository = DatabaseLocalCacheRepository(db)
                val alice = createUser(id = "alice", name = "Benchmark Alice", handle = "benchmark_alice")
                val cjkUser = createUser(id = "cjk", name = "缓存数据库作者", handle = "cache_db_author")
                val aiUser = createUser(id = "ai", name = "AI Assistant", handle = "ai_bot")
                val catUser = createUser(id = "cat", name = "黑猫", handle = "black_cat")
                val testUser = createUser(id = "test", name = "测试账号", handle = "tester")

                saveToDatabase(
                    db,
                    listOf(
                        createPost(id = "p-bench", text = "SQLite benchmark numbers", user = alice),
                        createPost(id = "p-cjk", text = "这是缓存数据库优化笔记", user = cjkUser),
                        createPost(id = "p-ai", text = "AI agents help refactor code", user = aiUser),
                        createPost(id = "p-cat", text = "今天看到一只小猫", user = catUser),
                        createPost(id = "p-test", text = "短词测试内容", user = testUser),
                        createPost(id = "p-miss", text = "completely unrelated entry", user = createUser("other", "Other", "other")),
                    ).mapIndexed { index, post ->
                        TimelinePagingMapper.toDb(post, pagingKey = "home", sortId = index.toLong())
                    },
                )

                // 3+ char ASCII and CJK (FTS5 trigram path)
                assertEquals(listOf("p-bench"), repository.searchPosts("benchmark", 10).map { it.statusKey.id })
                assertEquals(listOf("p-cjk"), repository.searchPosts("缓存数据库", 10).map { it.statusKey.id })
                assertEquals(listOf("alice"), repository.searchUsers("benchmark", 10).map { it.key.id })
                assertEquals(listOf("alice"), repository.searchUsers("benchmark_alice", 10).map { it.key.id })
                assertEquals(listOf("cjk"), repository.searchUsers("缓存数据库", 10).map { it.key.id })

                // 1-2 char ASCII and CJK (LIKE fallback path)
                assertEquals(listOf("p-ai"), repository.searchPosts("AI", 10).map { it.statusKey.id })
                assertEquals(listOf("p-cat"), repository.searchPosts("猫", 10).map { it.statusKey.id })
                assertEquals(listOf("p-test"), repository.searchPosts("测试", 10).map { it.statusKey.id })
                assertEquals(listOf("ai"), repository.searchUsers("AI", 10).map { it.key.id })
                assertEquals(listOf("cat"), repository.searchUsers("猫", 10).map { it.key.id })
                assertEquals(listOf("test"), repository.searchUsers("测试", 10).map { it.key.id })
            }
        }

    @Test
    fun supplementaryPlaneQueriesRouteByUnicodeCodePointCount() =
        runTest {
            assertFalse(CacheSearchQuerySupport.supportsFts5TrigramQuery("a😀"))
            assertFalse(CacheSearchQuerySupport.supportsFts5TrigramQuery("😀😀"))
            assertFalse(CacheSearchQuerySupport.supportsFts5TrigramQuery("𠀀𠀁"))
            assertTrue(CacheSearchQuerySupport.supportsFts5TrigramQuery("a😀b"))
            assertTrue(CacheSearchQuerySupport.supportsFts5TrigramQuery("𠀀𠀁𠀂"))

            withTempDatabase { db, _ ->
                val repository = DatabaseLocalCacheRepository(db)
                val emoji2User = createUser(id = "u-emoji-2", name = "Tag a😀 user", handle = "emoji_two")
                val cjkExt2User = createUser(id = "u-ext-2", name = "词𠀀𠀁作者", handle = "ext_two")
                val emoji3User = createUser(id = "u-emoji-3", name = "Tag a😀b user", handle = "emoji_three")
                val cjkExt3User = createUser(id = "u-ext-3", name = "词𠀀𠀁𠀂作者", handle = "ext_three")

                saveToDatabase(
                    db,
                    listOf(
                        createPost(id = "p-emoji-2", text = "hello a😀 world", user = emoji2User),
                        createPost(id = "p-ext-2", text = "prefix 𠀀𠀁 suffix", user = cjkExt2User),
                        createPost(id = "p-emoji-3", text = "hello a😀b world", user = emoji3User),
                        createPost(id = "p-ext-3", text = "prefix 𠀀𠀁𠀂 suffix", user = cjkExt3User),
                    ).mapIndexed { index, post ->
                        TimelinePagingMapper.toDb(post, pagingKey = "supp", sortId = index.toLong())
                    },
                )

                // 2-codepoint supplementary-plane queries fall back to LIKE and match both posts and users.
                // (Note: "a😀b" also contains "a😀" as a substring, so both posts/users match "a😀".)
                assertEquals(
                    setOf("p-emoji-2", "p-emoji-3"),
                    repository.searchPosts("a😀", 10).map { it.statusKey.id }.toSet(),
                )
                assertEquals(
                    setOf("u-emoji-2", "u-emoji-3"),
                    repository.searchUsers("a😀", 10).map { it.key.id }.toSet(),
                )
                assertEquals(
                    setOf("p-ext-2", "p-ext-3"),
                    repository.searchPosts("𠀀𠀁", 10).map { it.statusKey.id }.toSet(),
                )
                assertEquals(
                    setOf("u-ext-2", "u-ext-3"),
                    repository.searchUsers("𠀀𠀁", 10).map { it.key.id }.toSet(),
                )

                // 3-codepoint supplementary-plane queries route to FTS5 trigram and match via both repository and FTS DAO.
                assertEquals(listOf("p-emoji-3"), repository.searchPosts("a😀b", 10).map { it.statusKey.id })
                assertEquals(listOf("u-emoji-3"), repository.searchUsers("a😀b", 10).map { it.key.id })
                assertEquals(listOf("p-ext-3"), repository.searchPosts("𠀀𠀁𠀂", 10).map { it.statusKey.id })
                assertEquals(listOf("u-ext-3"), repository.searchUsers("𠀀𠀁𠀂", 10).map { it.key.id })

                assertEquals(
                    listOf("p-emoji-3"),
                    db.pagingTimelineDao().searchCachedStatusesFts(
                        ftsPhrase = CacheSearchQuerySupport.toFts5Phrase("a😀b"),
                        likePattern = CacheSearchQuerySupport.toLikePattern("a😀b"),
                        limit = 10,
                    ).map { it.status.data.statusKey.id },
                )
                assertEquals(
                    listOf("u-ext-3"),
                    db.userDao().searchUserFts(
                        ftsPhrase = CacheSearchQuerySupport.toFts5Phrase("𠀀𠀁𠀂"),
                        likePattern = CacheSearchQuerySupport.toLikePattern("𠀀𠀁𠀂"),
                        limit = 10,
                    ).map { it.userKey.id },
                )
            }
        }

    @Test
    fun specialFts5AndSqlCharactersMatchLiterallyWithoutThrowing() =
        runTest {
            withTempDatabase { db, _ ->
                val repository = DatabaseLocalCacheRepository(db)
                val specialUser =
                    createUser(
                        id = "special",
                        name = "100% foo_bar a\"b c\\d",
                        handle = "special_user",
                    )
                val decoys = createUser(id = "decoy", name = "1000 fooxbar axb cxd", handle = "decoy")

                db.upsertUser(specialUser.toDbUser())
                saveToDatabase(
                    db,
                    listOf(
                        createPost(id = "p-pct", text = "progress is 100% done", user = decoys),
                        createPost(id = "p-pct-decoy", text = "count is 1000 items", user = decoys),
                        createPost(id = "p-underscore", text = "symbol foo_bar declared", user = decoys),
                        createPost(id = "p-underscore-decoy", text = "symbol fooxbar declared", user = decoys),
                        createPost(id = "p-quote", text = "literal a\"b token", user = decoys),
                        createPost(id = "p-backslash", text = "path c\\d segment", user = decoys),
                    ).mapIndexed { index, post ->
                        TimelinePagingMapper.toDb(post, pagingKey = "special", sortId = index.toLong())
                    },
                )

                assertEquals(listOf("p-pct"), repository.searchPosts("100%", 10).map { it.statusKey.id })
                assertEquals(listOf("p-underscore"), repository.searchPosts("foo_bar", 10).map { it.statusKey.id })
                assertEquals(listOf("p-quote"), repository.searchPosts("a\"b", 10).map { it.statusKey.id })
                assertEquals(listOf("p-backslash"), repository.searchPosts("c\\d", 10).map { it.statusKey.id })

                assertEquals(listOf("special"), repository.searchUsers("100%", 10).map { it.key.id })
                assertEquals(listOf("special"), repository.searchUsers("foo_bar", 10).map { it.key.id })
                assertEquals(listOf("special"), repository.searchUsers("a\"b", 10).map { it.key.id })
                assertEquals(listOf("special"), repository.searchUsers("c\\d", 10).map { it.key.id })
            }
        }

    @Test
    fun statusAndUserMutationsAndClearAllTablesKeepFtsInSync() =
        runTest {
            withTempDatabase { db, _ ->
                val repository = DatabaseLocalCacheRepository(db)
                val initialUser = createUser(id = "u-sync", name = "OldNameToken", handle = "old_handle")
                val initialPost = createPost(id = "p-sync", text = "original phrase alpha", user = initialUser)
                saveToDatabase(db, listOf(TimelinePagingMapper.toDb(initialPost, pagingKey = "sync", sortId = 0L)))

                assertEquals(listOf("p-sync"), repository.searchPosts("original phrase", 10).map { it.statusKey.id })
                assertEquals(listOf("u-sync"), repository.searchUsers("OldNameToken", 10).map { it.key.id })

                // Update status text via statusDao().update(...)
                val updatedPost = initialPost.copy(content = UiTranslatableText("replacement phrase omega".toUiPlainText()))
                db.statusDao().update(
                    statusKey = updatedPost.statusKey,
                    accountType = AccountType.Guest,
                    content = updatedPost,
                    renderHash = updatedPost.renderHash,
                    text = updatedPost.searchText,
                )
                assertEquals(emptyList(), repository.searchPosts("original phrase", 10))
                assertEquals(listOf("p-sync"), repository.searchPosts("replacement phrase", 10).map { it.statusKey.id })
                db.assertFtsIntegrity()

                // Metadata-only update (same text) keeps FTS healthy.
                val metadataUpdatedPost = updatedPost.copy(pluginId = "meta.plugin")
                db.statusDao().update(
                    statusKey = metadataUpdatedPost.statusKey,
                    accountType = AccountType.Guest,
                    content = metadataUpdatedPost,
                    renderHash = metadataUpdatedPost.renderHash,
                    text = metadataUpdatedPost.searchText,
                )
                assertEquals(listOf("p-sync"), repository.searchPosts("replacement phrase", 10).map { it.statusKey.id })
                db.assertFtsIntegrity()

                // Update user name via insert (@Transaction delete-conflicts + @Upsert)
                val renamedUser = createUser(id = "u-sync", name = "NewNameToken", handle = "new_handle")
                db.userDao().insert(renamedUser.toDbUser())
                assertEquals(emptyList(), repository.searchUsers("OldNameToken", 10))
                assertEquals(listOf("u-sync"), repository.searchUsers("NewNameToken", 10).map { it.key.id })
                db.assertFtsIntegrity()

                // Insert another user colliding on (canonicalHandle, host) with a new userKey
                val collidingUser = createUser(id = "u-sync-2", name = "CollidedNameToken", handle = "new_handle")
                db.userDao().insert(collidingUser.toDbUser())
                assertEquals(emptyList(), repository.searchUsers("NewNameToken", 10))
                assertEquals(listOf("u-sync-2"), repository.searchUsers("CollidedNameToken", 10).map { it.key.id })
                db.assertFtsIntegrity()

                // Delete status removes it from FTS.
                db.statusDao().delete(updatedPost.statusKey, AccountType.Guest)
                assertEquals(emptyList(), repository.searchPosts("replacement phrase", 10))
                db.assertFtsIntegrity()

                // Re-populate then clearAllTables() removes both statuses and users from FTS.
                saveToDatabase(db, listOf(TimelinePagingMapper.toDb(initialPost, pagingKey = "sync", sortId = 1L)))
                db.upsertUser(createUser(id = "u-clear", name = "ClearableUser", handle = "clearable").toDbUser())
                assertEquals(listOf("p-sync"), repository.searchPosts("original phrase", 10).map { it.statusKey.id })
                assertEquals(listOf("u-clear"), repository.searchUsers("ClearableUser", 10).map { it.key.id })

                db.clearAllTables()
                assertEquals(emptyList(), repository.searchPosts("original phrase", 10))
                assertEquals(emptyList(), repository.searchUsers("ClearableUser", 10))
                db.assertFtsIntegrity()
            }
        }

    @Test
    fun userDaoInsertAndInsertAllKeepFtsIntegrityAcrossUpdateRollbackAndHandleCollision() =
        runTest {
            withTempDatabase { db, _ ->
                val repository = DatabaseLocalCacheRepository(db)
                db.useWriterConnection { writer ->
                    writer.usePrepared("PRAGMA recursive_triggers = 0") { it.step() }
                    writer.usePrepared("PRAGMA recursive_triggers") { statement ->
                        assertEquals(true, statement.step())
                        assertEquals(0L, statement.getLong(0))
                    }
                }

                // Single-row insert update and rollback (same userKey, name + handle change).
                val initial = createUser(id = "u-edit", name = "AlphaInitialName", handle = "alpha_initial").toDbUser()
                val edited = createUser(id = "u-edit", name = "BetaEditedName", handle = "beta_edited").toDbUser()
                db.userDao().insert(initial)
                assertEquals(listOf("u-edit"), repository.searchUsers("AlphaInitialName", 10).map { it.key.id })
                db.assertFtsIntegrity()

                db.userDao().insert(edited)
                assertEquals(emptyList(), repository.searchUsers("AlphaInitialName", 10))
                assertEquals(listOf("u-edit"), repository.searchUsers("BetaEditedName", 10).map { it.key.id })
                db.assertFtsIntegrity()

                db.userDao().insert(initial)
                assertEquals(emptyList(), repository.searchUsers("BetaEditedName", 10))
                assertEquals(listOf("u-edit"), repository.searchUsers("AlphaInitialName", 10).map { it.key.id })
                db.assertFtsIntegrity()

                // Batch insertAll: update existing + within-batch handle collision (last entry wins) + rollback.
                val batchUpdated = createUser(id = "u-edit", name = "GammaBatchName", handle = "gamma_batch").toDbUser()
                val collidingLoser = createUser(id = "u-lose", name = "DeltaLoserName", handle = "shared_batch").toDbUser()
                val collidingWinner = createUser(id = "u-win", name = "DeltaWinnerName", handle = "shared_batch").toDbUser()
                db.userDao().insertAll(listOf(batchUpdated, collidingLoser, collidingWinner))
                assertEquals(emptyList(), repository.searchUsers("AlphaInitialName", 10))
                assertEquals(emptyList(), repository.searchUsers("DeltaLoserName", 10))
                assertEquals(listOf("u-edit"), repository.searchUsers("GammaBatchName", 10).map { it.key.id })
                assertEquals(listOf("u-win"), repository.searchUsers("DeltaWinnerName", 10).map { it.key.id })
                db.assertFtsIntegrity()

                // Handle swap between two existing rows via insertAll.
                val swappedEdit = createUser(id = "u-edit", name = "GammaSwapped", handle = "shared_batch").toDbUser()
                val swappedWinner = createUser(id = "u-win", name = "DeltaSwapped", handle = "gamma_batch").toDbUser()
                db.userDao().insertAll(listOf(swappedEdit, swappedWinner))
                assertEquals(emptyList(), repository.searchUsers("GammaBatchName", 10))
                assertEquals(emptyList(), repository.searchUsers("DeltaWinnerName", 10))
                assertEquals(listOf("u-edit"), repository.searchUsers("GammaSwapped", 10).map { it.key.id })
                assertEquals(listOf("u-win"), repository.searchUsers("DeltaSwapped", 10).map { it.key.id })
                db.assertFtsIntegrity()

                // Roll back u-edit via insertAll while clearing the conflicting handle owner cleanly.
                db.userDao().insertAll(listOf(initial))
                assertEquals(emptyList(), repository.searchUsers("GammaSwapped", 10))
                assertEquals(listOf("u-edit"), repository.searchUsers("AlphaInitialName", 10).map { it.key.id })
                db.assertFtsIntegrity()
            }
        }

    @Test
    fun presenterSearchPagingAvoidsCountQueriesAndNormalizesUserQuery() =
        runTest {
            withTempDatabase { db, driver ->
                val posts =
                    (0 until 35).map { index ->
                        val user =
                            createUser(
                                id = "user-${index.toString().padStart(2, '0')}",
                                name = "NeedleUser ${index.toString().padStart(2, '0')}",
                                handle = "needle_handle_$index",
                            )
                        createPost(
                            id = "post-${index.toString().padStart(2, '0')}",
                            text = "needle searchable body $index",
                            user = user,
                        )
                    }
                saveToDatabase(
                    db,
                    posts.mapIndexed { index, post ->
                        TimelinePagingMapper.toDb(post, pagingKey = "paging", sortId = index.toLong())
                    },
                )

                driver.reset()
                val statusSource =
                    OffsetFromStartPagingSource(
                        LocalCacheStatusSearchDbPageLoader(database = db, query = "needle"),
                    )
                val userSource =
                    OffsetFromStartPagingSource(
                        LocalCacheUserSearchDbPageLoader(database = db, query = "needle"),
                    )
                try {
                    val statusPage1 =
                        assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, DbStatusWithReference>>(
                            statusSource.load(PagingSource.LoadParams.Refresh(null, 20, false)),
                        )
                    assertEquals(20, statusPage1.data.size)
                    val statusPage2 =
                        assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, DbStatusWithReference>>(
                            statusSource.load(PagingSource.LoadParams.Append(statusPage1.nextKey!!, 20, false)),
                        )
                    assertEquals(15, statusPage2.data.size)
                    val allStatusIds = (statusPage1.data + statusPage2.data).map { it.status.data.statusKey.id }.toSet()
                    assertEquals(35, allStatusIds.size)

                    val userPage1 =
                        assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, DbUser>>(
                            userSource.load(PagingSource.LoadParams.Refresh(null, 20, false)),
                        )
                    assertEquals(20, userPage1.data.size)
                    val userPage2 =
                        assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, DbUser>>(
                            userSource.load(PagingSource.LoadParams.Append(userPage1.nextKey!!, 20, false)),
                        )
                    assertEquals(15, userPage2.data.size)
                    val allUserIds = (userPage1.data + userPage2.data).map { it.userKey.id }.toSet()
                    assertEquals(35, allUserIds.size)

                    assertEquals(
                        0L,
                        driver.countQueries.get(),
                        "LocalCacheSearchPresenter pagination must not execute SELECT COUNT(*) scans",
                    )
                } finally {
                    statusSource.invalidate()
                    userSource.invalidate()
                }
            }
        }

    @Test
    fun repairRebuildsFtsForExistingRowsAndReopenSkipsDdl() =
        runTest {
            val file = Files.createTempFile("flare-fts-repair", ".db")
            val path = file.toAbsolutePath().toString()
            try {
                val firstDriver = CountingDriver()
                val firstDb =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path)
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(firstDriver)
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                try {
                    val user = createUser(id = "u-repair", name = "Repairable User", handle = "repairable")
                    val post = createPost(id = "p-repair", text = "repairable status body", user = user)
                    saveToDatabase(firstDb, listOf(TimelinePagingMapper.toDb(post, pagingKey = "repair", sortId = 0L)))
                } finally {
                    firstDb.close()
                }

                // Drop FTS tables and triggers to simulate pre-FTS rows needing repair.
                BundledSQLiteDriver().open(path).use { conn ->
                    listOf(
                        "DROP TABLE IF EXISTS DbStatusSearchFts",
                        "DROP TABLE IF EXISTS DbUserSearchFts",
                        "DROP TRIGGER IF EXISTS status_search_fts_insert_v1",
                        "DROP TRIGGER IF EXISTS status_search_fts_delete_v1",
                        "DROP TRIGGER IF EXISTS status_search_fts_update_v1",
                        "DROP TRIGGER IF EXISTS user_search_fts_insert_v1",
                        "DROP TRIGGER IF EXISTS user_search_fts_delete_v1",
                        "DROP TRIGGER IF EXISTS user_search_fts_update_v1",
                    ).forEach { sql ->
                        conn.prepare(sql).use { it.step() }
                    }
                }

                val repairDriver = CountingDriver()
                val repairDb =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path)
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(repairDriver)
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                try {
                    val repository = DatabaseLocalCacheRepository(repairDb)
                    assertEquals(listOf("p-repair"), repository.searchPosts("repairable", 10).map { it.statusKey.id })
                    assertEquals(listOf("u-repair"), repository.searchUsers("repairable", 10).map { it.key.id })
                    assertTrue(repairDriver.ftsDdls.get() > 0L, "Repair open must reinstall FTS virtual tables and triggers")
                    repairDb.assertFtsIntegrity()
                } finally {
                    repairDb.close()
                }

                val reopenDriver = CountingDriver()
                val reopenDb =
                    Room
                        .databaseBuilder<CacheDatabase>(name = path)
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(reopenDriver)
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                try {
                    reopenDb.pagingTimelineDao().anyPaging("repair")
                } finally {
                    reopenDb.close()
                }
                assertEquals(0L, reopenDriver.ftsDdls.get(), "Reopening an initialized DB must execute zero FTS DDLs")
            } finally {
                Files.deleteIfExists(file)
                Files.deleteIfExists(file.resolveSibling("${file.fileName}-wal"))
                Files.deleteIfExists(file.resolveSibling("${file.fileName}-shm"))
            }
        }

    private suspend fun withTempDatabase(block: suspend (CacheDatabase, CountingDriver) -> Unit) {
        val file = Files.createTempFile("flare-fts-test", ".db")
        val path = file.toAbsolutePath().toString()
        val driver = CountingDriver()
        val db =
            Room
                .databaseBuilder<CacheDatabase>(name = path)
                .addCallback(TimelineRevisionCallback)
                .setDriver(driver)
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            block(db, driver)
        } finally {
            db.close()
            Files.deleteIfExists(file)
            Files.deleteIfExists(file.resolveSibling("${file.fileName}-wal"))
            Files.deleteIfExists(file.resolveSibling("${file.fileName}-shm"))
        }
    }

    private suspend fun CacheDatabase.explainQueryPlan(sql: String): String =
        useReaderConnection { transactor ->
            transactor.usePrepared("EXPLAIN QUERY PLAN $sql") { statement ->
                buildList {
                    while (statement.step()) {
                        add(statement.getText(3))
                    }
                }.joinToString(" | ")
            }
        }

    private suspend fun CacheDatabase.assertFtsIntegrity() {
        useWriterConnection { transactor ->
            transactor.usePrepared("INSERT INTO DbStatusSearchFts(DbStatusSearchFts) VALUES('integrity-check')") { it.step() }
            transactor.usePrepared("INSERT INTO DbUserSearchFts(DbUserSearchFts) VALUES('integrity-check')") { it.step() }
        }
    }

    private fun createPost(
        id: String,
        text: String,
        user: UiProfile,
    ): UiTimelineV2.Post =
        UiTimelineV2.Post(
            platformId = "Mastodon",
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = user,
            content = UiTranslatableText(text.toUiPlainText()),
            actions = persistentListOf(),
            poll = null,
            statusKey = MicroBlogKey(id = id, host = "example.social"),
            card = null,
            createdAt = Instant.fromEpochMilliseconds(1L).toUi(),
            emojiReactions = persistentListOf(),
            sourceChannel = null,
            visibility = null,
            replyToHandle = null,
            clickEvent = ClickEvent.Noop,
            accountType = AccountType.Guest,
        )

    private fun createUser(
        id: String,
        name: String,
        handle: String,
    ): UiProfile =
        createSampleUser().copy(
            key = MicroBlogKey(id = id, host = "example.social"),
            nameInternal = name.toUiPlainText(),
            handle = UiHandle(raw = handle, host = "example.social"),
            avatar = null,
            banner = null,
            description = null,
            platformId = "Mastodon",
        )

    private class CountingDriver(
        private val delegate: SQLiteDriver = BundledSQLiteDriver(),
    ) : SQLiteDriver by delegate {
        val countQueries = AtomicLong()
        val ftsDdls = AtomicLong()

        fun reset() {
            countQueries.set(0)
            ftsDdls.set(0)
        }

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val trimmed = sql.trimStart()
                    if (trimmed.startsWith("SELECT COUNT(*)", ignoreCase = true) &&
                        !trimmed.contains("sqlite_master", ignoreCase = true)
                    ) {
                        countQueries.incrementAndGet()
                    }
                    if (
                        (trimmed.startsWith("CREATE VIRTUAL TABLE", ignoreCase = true) ||
                            trimmed.startsWith("CREATE TRIGGER", ignoreCase = true) ||
                            trimmed.startsWith("DROP TRIGGER", ignoreCase = true)) &&
                        sql.contains("fts", ignoreCase = true)
                    ) {
                        ftsDdls.incrementAndGet()
                    }
                    return connection.prepare(sql)
                }
            }
        }
    }
}
