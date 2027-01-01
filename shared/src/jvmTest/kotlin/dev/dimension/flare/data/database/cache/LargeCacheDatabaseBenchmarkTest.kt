package dev.dimension.flare.data.database.cache

import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.async.step
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.common.PlatformDispatchers
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.buildCacheDatabase
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingTimeline
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbStatusContent
import dev.dimension.flare.data.database.cache.model.DbStatusReference
import dev.dimension.flare.data.database.cache.model.DbStatusSearch
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationReference
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationType
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.database.cache.model.DbUserHistory
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.database.cache.model.TranslationStatus
import dev.dimension.flare.data.database.cache.model.sourceHash
import dev.dimension.flare.data.database.createCacheDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.loader.RelationActionType
import dev.dimension.flare.data.datasource.microblog.loader.RelationLoader
import dev.dimension.flare.data.datasource.microblog.paging.MAX_INITIAL_RESTORE_LOAD_SIZE
import dev.dimension.flare.data.datasource.microblog.paging.TimelineDbPageCache
import dev.dimension.flare.data.datasource.microblog.paging.TimelineDbPageLoader
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.data.repository.DatabaseLocalCacheRepository
import dev.dimension.flare.data.translation.OnlinePreTranslationService
import dev.dimension.flare.data.translation.PreTranslationBatchDocument
import dev.dimension.flare.data.translation.PreTranslationBatchPayload
import dev.dimension.flare.data.translation.aiPreTranslateConfig
import dev.dimension.flare.data.translation.cacheKey
import dev.dimension.flare.data.translation.canonicalTranslationLanguage
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TimelineReadingPosition
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiRelation
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.render.TranslationDocument
import dev.dimension.flare.ui.render.TranslationTokenKind
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.measureTime

/**
 * On-disk large-scale benchmark suite covering all 8 CacheDatabase performance scenarios.
 *
 * Run explicitly with:
 * ./gradlew :shared:jvmTest -PrunDatabaseBenchmark=true --tests '*LargeCacheDatabaseBenchmarkTest*'
 */
class LargeCacheDatabaseBenchmarkTest {
    @Test
    fun benchmarkLargeOnDiskCacheDatabase(): Unit =
        runBlocking {
            val tempDir = Files.createTempDirectory("flare-large-cache-db-bench")
            val seedDbPath = tempDir.resolve("cache.db")
            try {
                val seedSummary = seedOnDiskDatabase(seedDbPath)
                println("LARGE_CACHE_DB_BENCHMARK version=$BENCHMARK_VERSION platform=jvm")
                println(
                    "config statuses=$STATUS_COUNT status_searches=$STATUS_COUNT " +
                        "timeline_rows=$TOTAL_TIMELINE_ROWS home_rows=$HOME_TIMELINE_ROWS " +
                        "translations=$TRANSLATION_COUNT users=$USER_COUNT page_size=$PAGE_SIZE " +
                        "restore_index=$RESTORE_INDEX avg_raw_status_protobuf_bytes=${seedSummary.avgRawStatusBytes} " +
                        "seed_elapsed_ms=${seedSummary.seedElapsed.inWholeMilliseconds}",
                )

                // Scenario 1: On-disk cache.db size (MB)
                val dbFileBytes = Files.size(seedDbPath)
                val walPath = tempDir.resolve("cache.db-wal")
                val walBytes = if (Files.exists(walPath)) Files.size(walPath) else 0L
                val dbSizeMb = dbFileBytes.toDouble() / (1024.0 * 1024.0)
                println(
                    "metric name=db_file_size_bytes bytes=$dbFileBytes wal_bytes=$walBytes " +
                        "size_mb=${dbSizeMb.rounded()}",
                )
                println("metric name=db_file_size_mb value=${dbSizeMb.rounded()}")
                println("metric name=avg_status_raw_protobuf_bytes value=${seedSummary.avgRawStatusBytes}")
                assertTrue(dbFileBytes > 0L)
                assertTrue(
                    seedSummary.avgRawStatusBytes in 1_800..4_500,
                    "Expected realistic ~2-4 KB raw Protobuf status payloads, got ${seedSummary.avgRawStatusBytes} bytes",
                )

                // Scenario 2: Cold first-page load (20 items)
                val coldFirstPage =
                    withFreshDatabase(seedDbPath) { db ->
                        val pageCache = TimelineDbPageCache()
                        val loader = TimelineDbPageLoader(db, HOME_PAGING_KEY, pageCache)
                        var loadedCount = 0
                        var hasMore = false
                        val elapsed =
                            measureTime {
                                val result = loader.loadInitial(limit = PAGE_SIZE)
                                loadedCount = result.items.size
                                hasMore = result.hasMore
                            }
                        assertEquals(PAGE_SIZE, loadedCount)
                        assertTrue(hasMore)
                        val appendElapsed =
                            measureTime {
                                val appended = loader.load(offset = PAGE_SIZE, limit = PAGE_SIZE)
                                assertEquals(PAGE_SIZE, appended.size)
                            }
                        elapsed to appendElapsed
                    }
                printSingleMetric("cold_first_page_load", coldFirstPage.first, "limit=$PAGE_SIZE")
                printSingleMetric("sequential_append_page", coldFirstPage.second, "offset=$PAGE_SIZE limit=$PAGE_SIZE")
                assertTrue(
                    coldFirstPage.first.toMillis() < COLD_FIRST_PAGE_MAX_MS,
                    "Cold first-page load exceeded ${COLD_FIRST_PAGE_MAX_MS}ms: ${coldFirstPage.first.toMillis().rounded()}ms",
                )

                // Scenario 3: Cold deep-position restore (saved index 400, plus clamped index 2000)
                val restoreIndex400 =
                    withFreshDatabase(seedDbPath) { db ->
                        val pageCache = TimelineDbPageCache()
                        val loader =
                            TimelineDbPageLoader(
                                database = db,
                                pagingKey = HOME_PAGING_KEY,
                                pageCache = pageCache,
                                initialRestoreTarget = {
                                    TimelineReadingPosition(
                                        index = RESTORE_INDEX,
                                        offset = 0.0,
                                        itemKey = seedSummary.homeTimelineIdAt400,
                                    )
                                },
                            )
                        var loadedCount = 0
                        var hasMore = false
                        val elapsed =
                            measureTime {
                                val result = loader.loadInitial(limit = PAGE_SIZE)
                                loadedCount = result.items.size
                                hasMore = result.hasMore
                            }
                        val expectedCount = minOf(RESTORE_INDEX + 1 + PAGE_SIZE, MAX_INITIAL_RESTORE_LOAD_SIZE)
                        assertEquals(expectedCount, loadedCount)
                        assertTrue(hasMore)
                        elapsed to loadedCount
                    }
                printSingleMetric(
                    "cold_deep_restore_400",
                    restoreIndex400.first,
                    "restore_index=$RESTORE_INDEX loaded=${restoreIndex400.second}",
                )
                assertTrue(
                    restoreIndex400.first.toMillis() < COLD_DEEP_RESTORE_MAX_MS,
                    "Cold deep restore (400) exceeded ${COLD_DEEP_RESTORE_MAX_MS}ms: ${restoreIndex400.first.toMillis().rounded()}ms",
                )

                val restoreIndex2000 =
                    withFreshDatabase(seedDbPath) { db ->
                        val pageCache = TimelineDbPageCache()
                        val loader =
                            TimelineDbPageLoader(
                                database = db,
                                pagingKey = HOME_PAGING_KEY,
                                pageCache = pageCache,
                                initialRestoreTarget = {
                                    TimelineReadingPosition(
                                        index = DEEP_CLAMPED_RESTORE_INDEX,
                                        offset = 0.0,
                                        itemKey = seedSummary.homeTimelineIdAt2000,
                                    )
                                },
                            )
                        var loadedCount = 0
                        var hasMore = false
                        val elapsed =
                            measureTime {
                                val result = loader.loadInitial(limit = PAGE_SIZE)
                                loadedCount = result.items.size
                                hasMore = result.hasMore
                            }
                        assertEquals(MAX_INITIAL_RESTORE_LOAD_SIZE, loadedCount)
                        assertTrue(hasMore)
                        elapsed to loadedCount
                    }
                printSingleMetric(
                    "cold_deep_restore_clamped_2000",
                    restoreIndex2000.first,
                    "restore_index=$DEEP_CLAMPED_RESTORE_INDEX loaded=${restoreIndex2000.second}",
                )

                // Scenario 4: Cold post-detail load (StatusDao.getWithReferencesSync + PagingTimelineDao.getSync)
                val detailKey = statusKeyFor(DETAIL_STATUS_INDEX)
                val coldDetailElapsed =
                    withFreshDatabase(seedDbPath) { db ->
                        var refCount = 0
                        var timelineFound = false
                        val elapsed =
                            measureTime {
                                val detail = db.statusDao().getWithReferencesSync(detailKey, ACCOUNT_TYPE)
                                val timeline = db.pagingTimelineDao().getSync(HOME_PAGING_KEY, ACCOUNT_TYPE)
                                refCount = detail?.references?.size ?: -1
                                timelineFound = timeline != null
                            }
                        assertEquals(3, refCount)
                        assertTrue(timelineFound)
                        elapsed
                    }
                printSingleMetric("cold_post_detail_load", coldDetailElapsed, "references=3")
                assertTrue(
                    coldDetailElapsed.toMillis() < COLD_POST_DETAIL_MAX_MS,
                    "Cold post-detail load exceeded ${COLD_POST_DETAIL_MAX_MS}ms: ${coldDetailElapsed.toMillis().rounded()}ms",
                )

                // Scenario 5: Cross-tab unrelated-write invalidation check (400-row retained window)
                val crossTabResult =
                    withCopiedDatabase(tempDir, seedDbPath, "cross-tab") { db ->
                        val pageCache = TimelineDbPageCache()
                        val loader = TimelineDbPageLoader(db, HOME_PAGING_KEY, pageCache)
                        val initial = loader.loadInitial(limit = CROSS_TAB_WINDOW_SIZE)
                        assertEquals(CROSS_TAB_WINDOW_SIZE, initial.items.size)

                        val samples = LongArray(CROSS_TAB_ITERATIONS)
                        repeat(CROSS_TAB_ITERATIONS) { iteration ->
                            val otherPost =
                                createBenchmarkPost(
                                    index = 50_000 + iteration,
                                    role = "other-tab",
                                    user = seedSummary.users[2 + iteration],
                                    revision = 0,
                                )
                            val mapped = TimelinePagingMapper.toDb(otherPost, OTHER_PAGING_KEY, sortId = iteration.toLong())
                            saveToDatabase(db, listOf(mapped))
                            val elapsed =
                                measureTime {
                                    val changed = pageCache.hasCurrentWindowChanged(db.pagingTimelineDao(), HOME_PAGING_KEY)
                                    assertFalse(changed, "Unrelated write to $OTHER_PAGING_KEY must not invalidate $HOME_PAGING_KEY")
                                }
                            samples[iteration] = elapsed.inWholeNanoseconds
                        }

                        // Verify a write to HOME_PAGING_KEY actually flips hasCurrentWindowChanged to true.
                        val homePost =
                            createBenchmarkPost(
                                index = 51_000,
                                role = "home-new",
                                user = seedSummary.users[50],
                                revision = 0,
                            )
                        saveToDatabase(db, listOf(TimelinePagingMapper.toDb(homePost, HOME_PAGING_KEY, sortId = -1L)))
                        val changedAfterHomeWrite = pageCache.hasCurrentWindowChanged(db.pagingTimelineDao(), HOME_PAGING_KEY)
                        assertTrue(changedAfterHomeWrite, "Write to $HOME_PAGING_KEY must invalidate retained window")
                        samples
                    }
                printSamplesMetric("cross_tab_invalidation_check", crossTabResult, "retained_rows=$CROSS_TAB_WINDOW_SIZE")
                assertTrue(
                    crossTabResult.medianMillis() < CROSS_TAB_INVALIDATION_MAX_MS,
                    "O(1) cross-tab invalidation median exceeded ${CROSS_TAB_INVALIDATION_MAX_MS}ms: " +
                        "${crossTabResult.medianMillis().rounded()}ms",
                )

                // Scenario 6: Local cache search (3+ char ASCII/CJK FTS5 & 2-char fallback)
                val ftsAsciiPost =
                    withFreshDatabase(seedDbPath) { db ->
                        val repo = DatabaseLocalCacheRepository(db)
                        val elapsed =
                            measureTime {
                                val hits = repo.searchPosts(SEARCH_TOKEN_ASCII, limit = SEARCH_LIMIT)
                                assertTrue(hits.isNotEmpty(), "Expected FTS5 ASCII post search hits")
                            }
                        assertTrue(TimelineRevisionCallback.isFts5Available(), "FTS5 must be available on BundledSQLiteDriver")
                        elapsed
                    }
                val ftsCjkPost =
                    withFreshDatabase(seedDbPath) { db ->
                        val repo = DatabaseLocalCacheRepository(db)
                        val elapsed =
                            measureTime {
                                val hits = repo.searchPosts(SEARCH_TOKEN_CJK, limit = SEARCH_LIMIT)
                                assertTrue(hits.isNotEmpty(), "Expected FTS5 CJK post search hits")
                            }
                        elapsed
                    }
                val ftsAsciiUser =
                    withFreshDatabase(seedDbPath) { db ->
                        val repo = DatabaseLocalCacheRepository(db)
                        val elapsed =
                            measureTime {
                                val hits = repo.searchUsers(SEARCH_TOKEN_ASCII, limit = SEARCH_LIMIT)
                                assertTrue(hits.isNotEmpty(), "Expected FTS5 ASCII user search hits")
                            }
                        elapsed
                    }
                val ftsCjkUser =
                    withFreshDatabase(seedDbPath) { db ->
                        val repo = DatabaseLocalCacheRepository(db)
                        val elapsed =
                            measureTime {
                                val hits = repo.searchUsers(SEARCH_TOKEN_CJK, limit = SEARCH_LIMIT)
                                assertTrue(hits.isNotEmpty(), "Expected FTS5 CJK user search hits")
                            }
                        elapsed
                    }
                val fallbackAsciiPost =
                    withFreshDatabase(seedDbPath) { db ->
                        val repo = DatabaseLocalCacheRepository(db)
                        val elapsed =
                            measureTime {
                                val hits = repo.searchPosts(SEARCH_TOKEN_2CHAR_ASCII, limit = SEARCH_LIMIT)
                                assertTrue(hits.isNotEmpty(), "Expected 2-char ASCII fallback post search hits")
                            }
                        elapsed
                    }
                val fallbackCjkPost =
                    withFreshDatabase(seedDbPath) { db ->
                        val repo = DatabaseLocalCacheRepository(db)
                        val elapsed =
                            measureTime {
                                val hits = repo.searchPosts(SEARCH_TOKEN_2CHAR_CJK, limit = SEARCH_LIMIT)
                                assertTrue(hits.isNotEmpty(), "Expected 2-char CJK fallback post search hits")
                            }
                        elapsed
                    }
                val fallbackCjkUser =
                    withFreshDatabase(seedDbPath) { db ->
                        val repo = DatabaseLocalCacheRepository(db)
                        val elapsed =
                            measureTime {
                                val hits = repo.searchUsers(SEARCH_TOKEN_2CHAR_CJK, limit = SEARCH_LIMIT)
                                assertTrue(hits.isNotEmpty(), "Expected 2-char CJK fallback user search hits")
                            }
                        elapsed
                    }

                printSingleMetric("search_posts_fts5_ascii", ftsAsciiPost, "query=$SEARCH_TOKEN_ASCII limit=$SEARCH_LIMIT")
                printSingleMetric("search_posts_fts5_cjk", ftsCjkPost, "query=$SEARCH_TOKEN_CJK limit=$SEARCH_LIMIT")
                printSingleMetric("search_users_fts5_ascii", ftsAsciiUser, "query=$SEARCH_TOKEN_ASCII limit=$SEARCH_LIMIT")
                printSingleMetric("search_users_fts5_cjk", ftsCjkUser, "query=$SEARCH_TOKEN_CJK limit=$SEARCH_LIMIT")
                printSingleMetric("search_posts_like_2char_ascii", fallbackAsciiPost, "query=$SEARCH_TOKEN_2CHAR_ASCII limit=$SEARCH_LIMIT")
                printSingleMetric("search_posts_like_2char_cjk", fallbackCjkPost, "query=$SEARCH_TOKEN_2CHAR_CJK limit=$SEARCH_LIMIT")
                printSingleMetric("search_users_like_2char_cjk", fallbackCjkUser, "query=$SEARCH_TOKEN_2CHAR_CJK limit=$SEARCH_LIMIT")
                assertTrue(
                    ftsAsciiPost.toMillis() < FTS5_SEARCH_MAX_MS,
                    "FTS5 ASCII post search exceeded ${FTS5_SEARCH_MAX_MS}ms: ${ftsAsciiPost.toMillis().rounded()}ms",
                )
                assertTrue(
                    ftsCjkPost.toMillis() < FTS5_SEARCH_MAX_MS,
                    "FTS5 CJK post search exceeded ${FTS5_SEARCH_MAX_MS}ms: ${ftsCjkPost.toMillis().rounded()}ms",
                )
                assertTrue(
                    ftsAsciiUser.toMillis() < FTS5_SEARCH_MAX_MS,
                    "FTS5 ASCII user search exceeded ${FTS5_SEARCH_MAX_MS}ms: ${ftsAsciiUser.toMillis().rounded()}ms",
                )
                assertTrue(
                    ftsCjkUser.toMillis() < FTS5_SEARCH_MAX_MS,
                    "FTS5 CJK user search exceeded ${FTS5_SEARCH_MAX_MS}ms: ${ftsCjkUser.toMillis().rounded()}ms",
                )
                assertTrue(
                    fallbackAsciiPost.toMillis() < FALLBACK_SEARCH_MAX_MS,
                    "2-char ASCII fallback search exceeded ${FALLBACK_SEARCH_MAX_MS}ms: ${fallbackAsciiPost.toMillis().rounded()}ms",
                )
                assertTrue(
                    fallbackCjkPost.toMillis() < FALLBACK_SEARCH_MAX_MS,
                    "2-char CJK fallback search exceeded ${FALLBACK_SEARCH_MAX_MS}ms: ${fallbackCjkPost.toMillis().rounded()}ms",
                )

                // Scenario 7a: saveToDatabase (20-item new page insert + 20-item updated page)
                val saveTimings =
                    withCopiedDatabase(tempDir, seedDbPath, "write-save") { db ->
                        val newPosts =
                            List(PAGE_SIZE) { offset ->
                                createBenchmarkPost(
                                    index = 60_000 + offset,
                                    role = "write-new",
                                    user = seedSummary.users[200 + offset],
                                    revision = 0,
                                )
                            }
                        val newMapped =
                            TimelinePagingMapper.toDb(
                                data = newPosts,
                                pagingKey = HOME_PAGING_KEY,
                                sortIds = List(PAGE_SIZE) { offset -> -100L + offset },
                            )
                        val insertElapsed =
                            measureTime {
                                saveToDatabase(db, newMapped)
                            }

                        val updatedPosts =
                            List(PAGE_SIZE) { offset ->
                                createBenchmarkPost(
                                    index = 60_000 + offset,
                                    role = "write-new",
                                    user = seedSummary.users[200 + offset],
                                    revision = 1,
                                )
                            }
                        val updatedMapped =
                            TimelinePagingMapper.toDb(
                                data = updatedPosts,
                                pagingKey = HOME_PAGING_KEY,
                                sortIds = List(PAGE_SIZE) { offset -> -100L + offset },
                            )
                        val updateElapsed =
                            measureTime {
                                saveToDatabase(db, updatedMapped)
                            }
                        insertElapsed to updateElapsed
                    }
                printSingleMetric("save_to_database_insert_20", saveTimings.first, "items=$PAGE_SIZE")
                printSingleMetric("save_to_database_update_20", saveTimings.second, "items=$PAGE_SIZE")
                assertTrue(
                    saveTimings.first.toMillis() < SAVE_TO_DATABASE_MAX_MS,
                    "saveToDatabase 20-item insert exceeded ${SAVE_TO_DATABASE_MAX_MS}ms: ${saveTimings.first.toMillis().rounded()}ms",
                )
                assertTrue(
                    saveTimings.second.toMillis() < SAVE_TO_DATABASE_MAX_MS,
                    "saveToDatabase 20-item update exceeded ${SAVE_TO_DATABASE_MAX_MS}ms: ${saveTimings.second.toMillis().rounded()}ms",
                )

                // Scenario 7b: PreTranslationService writer-lock hold duration
                val preTranslationMetrics = measurePreTranslationLockHold(tempDir, seedDbPath)
                println(
                    "metric name=pre_translation_prepare_lock_hold " +
                        "tx_count=${preTranslationMetrics.prepareDurations.size} " +
                        "max_ms=${preTranslationMetrics.prepareDurations.maxMillis().rounded()} " +
                        "total_ms=${preTranslationMetrics.prepareDurations.totalMillis().rounded()}",
                )
                println(
                    "metric name=pre_translation_commit_lock_hold " +
                        "tx_count=${preTranslationMetrics.commitDurations.size} " +
                        "max_ms=${preTranslationMetrics.commitDurations.maxMillis().rounded()} " +
                        "total_ms=${preTranslationMetrics.commitDurations.totalMillis().rounded()}",
                )
                printSingleMetric("pre_translation_end_to_end", preTranslationMetrics.totalElapsed, "items=$PAGE_SIZE")
                assertTrue(
                    preTranslationMetrics.prepareDurations.isNotEmpty(),
                    "Expected at least one write transaction during PreTranslation prepare/pending commit",
                )
                assertTrue(
                    preTranslationMetrics.commitDurations.isNotEmpty(),
                    "Expected at least one write transaction during PreTranslation completed commit",
                )
                assertTrue(
                    preTranslationMetrics.prepareDurations.maxMillis() < PRE_TRANSLATION_LOCK_MAX_MS,
                    "PreTranslation prepare writer-lock hold exceeded ${PRE_TRANSLATION_LOCK_MAX_MS}ms: " +
                        "${preTranslationMetrics.prepareDurations.maxMillis().rounded()}ms",
                )
                assertTrue(
                    preTranslationMetrics.commitDurations.maxMillis() < PRE_TRANSLATION_LOCK_MAX_MS,
                    "PreTranslation commit writer-lock hold exceeded ${PRE_TRANSLATION_LOCK_MAX_MS}ms: " +
                        "${preTranslationMetrics.commitDurations.maxMillis().rounded()}ms",
                )

                // Scenario 8: RelationHandler mute/block cache cleanup
                val relationMetrics = measureRelationCleanup(tempDir, seedDbPath, seedSummary)
                printSingleMetric(
                    "relation_block_cleanup",
                    relationMetrics.blockElapsed,
                    "deleted_timeline_rows=${relationMetrics.blockDeletedRows}",
                )
                printSingleMetric(
                    "relation_mute_cleanup",
                    relationMetrics.muteElapsed,
                    "deleted_timeline_rows=${relationMetrics.muteDeletedRows}",
                )
                assertTrue(
                    relationMetrics.blockElapsed.toMillis() < RELATION_CLEANUP_MAX_MS,
                    "RelationHandler block cleanup exceeded ${RELATION_CLEANUP_MAX_MS}ms: " +
                        "${relationMetrics.blockElapsed.toMillis().rounded()}ms",
                )
                assertTrue(
                    relationMetrics.muteElapsed.toMillis() < RELATION_CLEANUP_MAX_MS,
                    "RelationHandler mute cleanup exceeded ${RELATION_CLEANUP_MAX_MS}ms: " +
                        "${relationMetrics.muteElapsed.toMillis().rounded()}ms",
                )
            } finally {
                deleteDirectoryRecursively(tempDir)
            }
        }

    private suspend fun seedOnDiskDatabase(dbPath: Path): SeedSummary {
        val users = createBenchmarkUsers()
        val foreignLanguage = if (canonicalTranslationLanguage(Locale.language) == "ja") "ko" else "ja"
        val db = openCacheDatabase(dbPath)
        var rawStatusBytesSum = 0L
        val elapsed =
            try {
                measureTime {
                    // Trigger onOpen before bulk seeding so FTS5 and revision triggers populate as rows land.
                    db.useReaderConnection { reader ->
                        reader.usePrepared("SELECT 1") { it.step() }
                    }

                    // 2,000 DbUser rows
                    users.map { it.toSeedDbUser() }.chunked(SEED_BATCH_SIZE).forEach { chunk ->
                        db.connect { db.userDao().insertNew(chunk) }
                    }

                    // 25,000 DbStatus + 25,000 DbStatusSearch rows
                    val blockDirectIndices = setOf(200, 201, 7_600, 7_601)
                    val blockParentIndices = setOf(6_300)
                    val blockQuoteIndices = setOf(12_301, 12_303)
                    val blockRepostIndices = setOf(18_302)
                    val muteDirectIndices = setOf(210, 211, 7_610, 7_611)
                    val muteParentIndices = setOf(6_310)
                    val muteQuoteIndices = setOf(12_311)
                    val muteRepostIndices = setOf(18_312)
                    val userListStatusIndex = 7_700

                    val blockUser = users[BLOCK_USER_INDEX]
                    val muteUser = users[MUTE_USER_INDEX]
                    val statusBuffer = ArrayList<DbStatus>(SEED_BATCH_SIZE)
                    val searchBuffer = ArrayList<DbStatusSearch>(SEED_BATCH_SIZE)

                    for (index in 0 until STATUS_COUNT) {
                        val content: UiTimelineV2 =
                            if (index == userListStatusIndex) {
                                UiTimelineV2.UserList(
                                    message = null,
                                    users = persistentListOf(blockUser, users[10], users[11]),
                                    createdAt = Instant.fromEpochMilliseconds(FIXED_EPOCH_MILLIS + index).toUi(),
                                    statusKey = statusKeyFor(index),
                                    post = null,
                                    accountType = ACCOUNT_TYPE,
                                )
                            } else {
                                val author =
                                    when (index) {
                                        in blockDirectIndices,
                                        in blockParentIndices,
                                        in blockQuoteIndices,
                                        in blockRepostIndices,
                                        -> blockUser

                                        in muteDirectIndices,
                                        in muteParentIndices,
                                        in muteQuoteIndices,
                                        in muteRepostIndices,
                                        -> muteUser

                                        else -> users[2 + (index * 7).mod(USER_COUNT - 2)]
                                    }
                                val references =
                                    if (index in 0 until HOME_TIMELINE_ROWS) {
                                        persistentListOf(
                                            UiTimelineV2.Post.Reference(statusKeyFor(PARENT_BASE_INDEX + index), ReferenceType.Reply),
                                            UiTimelineV2.Post.Reference(statusKeyFor(QUOTE_BASE_INDEX + index), ReferenceType.Quote),
                                            UiTimelineV2.Post.Reference(statusKeyFor(REPOST_BASE_INDEX + index), ReferenceType.Retweet),
                                        )
                                    } else {
                                        persistentListOf()
                                    }
                                val isTranslationTarget =
                                    index in PRE_TRANSLATION_START_INDEX until (PRE_TRANSLATION_START_INDEX + PAGE_SIZE)
                                val extraToken =
                                    when {
                                        index in ASCII_NEEDLE_INDICES -> " $SEARCH_TOKEN_ASCII"
                                        index in CJK_NEEDLE_INDICES -> " $SEARCH_TOKEN_CJK"
                                        index in ASCII_2CHAR_INDICES -> " $SEARCH_TOKEN_2CHAR_ASCII"
                                        index in CJK_2CHAR_INDICES -> " $SEARCH_TOKEN_2CHAR_CJK"
                                        else -> ""
                                    }
                                createBenchmarkPost(
                                    index = index,
                                    role = "status",
                                    user = author,
                                    revision = 0,
                                    references = references,
                                    sourceLanguage = if (isTranslationTarget) foreignLanguage else "en",
                                    extraText = extraToken,
                                )
                            }
                        val dbStatus =
                            DbStatus(
                                statusKey = content.statusKey,
                                accountType = ACCOUNT_TYPE,
                                content = content,
                                renderHash = content.renderHash,
                            )
                        rawStatusBytesSum += DbStatusContent.bytes(dbStatus.storedContent).size
                        statusBuffer += dbStatus
                        val searchText = content.searchText
                        if (!searchText.isNullOrBlank()) {
                            searchBuffer += DbStatusSearch(statusId = dbStatus.id, text = searchText)
                        } else {
                            // Keep DbStatusSearch strictly aligned to 25,000 rows for the UserList slot as well.
                            searchBuffer += DbStatusSearch(statusId = dbStatus.id, text = "userlist-${blockUser.key.id}")
                        }

                        if (statusBuffer.size == SEED_BATCH_SIZE) {
                            db.connect {
                                db.statusDao().insertNew(statusBuffer)
                                db.statusDao().upsertSearchAll(searchBuffer)
                            }
                            statusBuffer.clear()
                            searchBuffer.clear()
                        }
                    }
                    if (statusBuffer.isNotEmpty()) {
                        db.connect {
                            db.statusDao().insertNew(statusBuffer)
                            db.statusDao().upsertSearchAll(searchBuffer)
                        }
                        statusBuffer.clear()
                        searchBuffer.clear()
                    }

                    // 10,000 DbPagingTimeline rows across 4 pagingKeys (6,000 in home)
                    val pagingSlices =
                        listOf(
                            Triple(HOME_PAGING_KEY, 0, HOME_TIMELINE_ROWS),
                            Triple(NOTIFICATIONS_PAGING_KEY, 6_000, 1_500),
                            Triple(LOCAL_PAGING_KEY, 7_500, 1_500),
                            Triple(PROFILE_PAGING_KEY, 9_000, 1_000),
                        )
                    pagingSlices.forEach { (pagingKey, startIndex, count) ->
                        val timelineRows = ArrayList<DbPagingTimeline>(count)
                        val statusRefs = ArrayList<DbStatusReference>(if (pagingKey == HOME_PAGING_KEY) count * 3 else 0)
                        val presentationRefs =
                            ArrayList<DbTimelineItemPresentationReference>(if (pagingKey == HOME_PAGING_KEY) count * 3 else 0)

                        for (offset in 0 until count) {
                            val statusIndex = startIndex + offset
                            val statusId = statusIdFor(statusIndex)
                            val timelineRow =
                                DbPagingTimeline(
                                    pagingKey = pagingKey,
                                    statusId = statusId,
                                    sortId = offset.toLong(),
                                )
                            timelineRows += timelineRow
                            if (pagingKey == HOME_PAGING_KEY) {
                                val parentId = statusIdFor(PARENT_BASE_INDEX + statusIndex)
                                val quoteId = statusIdFor(QUOTE_BASE_INDEX + statusIndex)
                                val repostId = statusIdFor(REPOST_BASE_INDEX + statusIndex)
                                statusRefs += DbStatusReference(ReferenceType.Reply, statusId, parentId, 0)
                                statusRefs += DbStatusReference(ReferenceType.Quote, statusId, quoteId, 1)
                                statusRefs += DbStatusReference(ReferenceType.Retweet, statusId, repostId, 2)
                                presentationRefs +=
                                    DbTimelineItemPresentationReference(
                                        pagingKey = pagingKey,
                                        timelineId = timelineRow._id,
                                        referenceStatusId = parentId,
                                        presentationType = DbTimelineItemPresentationType.InlineParent,
                                        referenceOrder = 0,
                                    )
                                presentationRefs +=
                                    DbTimelineItemPresentationReference(
                                        pagingKey = pagingKey,
                                        timelineId = timelineRow._id,
                                        referenceStatusId = quoteId,
                                        presentationType = DbTimelineItemPresentationType.Quote,
                                        referenceOrder = 0,
                                    )
                                presentationRefs +=
                                    DbTimelineItemPresentationReference(
                                        pagingKey = pagingKey,
                                        timelineId = timelineRow._id,
                                        referenceStatusId = repostId,
                                        presentationType = DbTimelineItemPresentationType.Repost,
                                        referenceOrder = 0,
                                    )
                            }
                        }

                        timelineRows.chunked(SEED_BATCH_SIZE).forEach { chunk ->
                            db.connect { db.pagingTimelineDao().insertNew(chunk) }
                        }
                        statusRefs.chunked(SEED_BATCH_SIZE).forEach { chunk ->
                            db.connect { db.statusReferenceDao().insertNew(chunk) }
                        }
                        presentationRefs.chunked(SEED_BATCH_SIZE).forEach { chunk ->
                            db.connect { db.pagingTimelineDao().insertNewPresentationReferences(chunk) }
                        }
                    }

                    // 15,000 DbTranslation rows (indices 0 until 15_000)
                    val translationBuffer = ArrayList<DbTranslation>(SEED_BATCH_SIZE)
                    val providerKey = aiPreTranslateConfig().provider.cacheKey()
                    for (index in 0 until TRANSLATION_COUNT) {
                        val payload = TranslationPayload(content = "Translated summary for status $index".toUiPlainText())
                        translationBuffer +=
                            DbTranslation(
                                entityType = TranslationEntityType.Status,
                                entityKey = statusIdFor(index),
                                targetLanguage = Locale.language,
                                sourceHash = payload.sourceHash(providerKey),
                                status = TranslationStatus.Completed,
                                payload = payload,
                                updatedAt = FIXED_EPOCH_MILLIS + index,
                            )
                        if (translationBuffer.size == SEED_BATCH_SIZE) {
                            db.connect { db.translationDao().insertAll(translationBuffer) }
                            translationBuffer.clear()
                        }
                    }
                    if (translationBuffer.isNotEmpty()) {
                        db.connect { db.translationDao().insertAll(translationBuffer) }
                        translationBuffer.clear()
                    }

                    // UserHistory rows for RelationHandler block vs mute verification
                    db.connect {
                        db.userDao().insertHistory(
                            DbUserHistory(
                                userKey = blockUser.key,
                                accountType = ACCOUNT_TYPE,
                                lastVisit = FIXED_EPOCH_MILLIS + 1,
                            ),
                        )
                        db.userDao().insertHistory(
                            DbUserHistory(
                                userKey = muteUser.key,
                                accountType = ACCOUNT_TYPE,
                                lastVisit = FIXED_EPOCH_MILLIS + 2,
                            ),
                        )
                    }

                    // Verify exact fixture counts before closing.
                    assertEquals(STATUS_COUNT.toLong(), db.queryScalarLong("SELECT COUNT(*) FROM DbStatus"))
                    assertEquals(STATUS_COUNT.toLong(), db.queryScalarLong("SELECT COUNT(*) FROM DbStatusSearch"))
                    assertEquals(TOTAL_TIMELINE_ROWS.toLong(), db.queryScalarLong("SELECT COUNT(*) FROM DbPagingTimeline"))
                    assertEquals(
                        HOME_TIMELINE_ROWS.toLong(),
                        db.queryScalarLong("SELECT COUNT(*) FROM DbPagingTimeline WHERE pagingKey = '$HOME_PAGING_KEY'"),
                    )
                    assertEquals(TRANSLATION_COUNT.toLong(), db.queryScalarLong("SELECT COUNT(*) FROM DbTranslation"))
                    assertEquals(USER_COUNT.toLong(), db.queryScalarLong("SELECT COUNT(*) FROM DbUser"))

                    // Offline fixture finalization only (never done on hot path in production).
                    db.useWriterConnection { writer ->
                        writer.usePrepared("PRAGMA analysis_limit = 400") { it.step() }
                        writer.usePrepared("PRAGMA optimize = 0x10002") { it.step() }
                        writer.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { it.step() }
                    }
                }
            } finally {
                db.close()
            }

        return SeedSummary(
            users = users,
            blockUserKey = users[BLOCK_USER_INDEX].key,
            muteUserKey = users[MUTE_USER_INDEX].key,
            homeTimelineIdAt400 = DbPagingTimeline.createId(HOME_PAGING_KEY, statusIdFor(RESTORE_INDEX)),
            homeTimelineIdAt2000 = DbPagingTimeline.createId(HOME_PAGING_KEY, statusIdFor(DEEP_CLAMPED_RESTORE_INDEX)),
            avgRawStatusBytes = (rawStatusBytesSum / STATUS_COUNT).toInt(),
            seedElapsed = elapsed,
        )
    }

    private suspend fun measurePreTranslationLockHold(
        tempDir: Path,
        seedDbPath: Path,
    ): PreTranslationMetrics {
        val dbCopyPath = copyDatabaseFile(tempDir, seedDbPath, "pre-translation")
        val dataStoreRoot = createTestRootPath()
        val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), dataStoreRoot))
        val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val timingDriver = WriteLockTimingDriver(createCacheDatabaseDriver())
        val db =
            Room
                .databaseBuilder<CacheDatabase>(name = dbCopyPath.toAbsolutePath().toString())
                .fallbackToDestructiveMigration(dropAllTables = true)
                .addCallback(TimelineRevisionCallback)
                .setDriver(timingDriver)
                .setQueryCoroutineContext(PlatformDispatchers.IO)
                .build()
        try {
            appDataStore.appSettingsStore.updateData {
                it.copy(
                    language = Locale.language,
                    translateConfig = aiPreTranslateConfig().copy(preTranslate = true),
                )
            }
            val statuses =
                (PRE_TRANSLATION_START_INDEX until (PRE_TRANSLATION_START_INDEX + PAGE_SIZE)).mapNotNull { index ->
                    db.statusDao().getSync(statusKeyFor(index), ACCOUNT_TYPE)
                }
            assertEquals(PAGE_SIZE, statuses.size)

            val prepareDone = CompletableDeferred<Unit>()
            val releaseTranslator = CompletableDeferred<Unit>()
            val service =
                OnlinePreTranslationService(
                    database = db,
                    appDataStore = appDataStore,
                    aiCompletionService = AiCompletionService(OpenAIService(), unusedAI()),
                    coroutineScope = serviceScope,
                    batchTranslator = { _, _, _, document, _, _ ->
                        prepareDone.complete(Unit)
                        releaseTranslator.await()
                        translatedBatchJson(document)
                    },
                )
            // Let init cleanup & execution session observer settle before recording lock holds.
            delay(150)
            timingDriver.reset()

            val totalElapsed =
                measureTime {
                    service.enqueueStatuses(statuses)
                    withTimeout(10_000) { prepareDone.await() }
                }
            val prepareDurations = timingDriver.drainDurationsNanos()
            releaseTranslator.complete(Unit)

            withTimeout(10_000) {
                while (true) {
                    val completedCount =
                        statuses.count { status ->
                            db
                                .translationDao()
                                .get(TranslationEntityType.Status, status.id, Locale.language)
                                ?.status == TranslationStatus.Completed
                        }
                    if (completedCount == statuses.size) {
                        break
                    }
                    delay(10)
                }
            }
            val commitDurations = timingDriver.drainDurationsNanos()
            return PreTranslationMetrics(
                prepareDurations = prepareDurations,
                commitDurations = commitDurations,
                totalElapsed = totalElapsed,
            )
        } finally {
            serviceScope.coroutineContext.job.cancelAndJoin()
            db.close()
            deleteDatabaseFiles(dbCopyPath)
            deleteTestRootPath(dataStoreRoot)
        }
    }

    private suspend fun measureRelationCleanup(
        tempDir: Path,
        seedDbPath: Path,
        seedSummary: SeedSummary,
    ): RelationCleanupMetrics =
        withCopiedDatabase(tempDir, seedDbPath, "relation-cleanup") { db ->
            val handlerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                startKoin {
                    modules(
                        module {
                            testSingle { db }
                            testSingle<CoroutineScope> { handlerScope }
                        },
                    )
                }
                val handler = RelationHandler(accountType = ACCOUNT_TYPE, dataSource = NoopRelationLoader())
                val beforeCount = db.queryScalarLong("SELECT COUNT(*) FROM DbPagingTimeline")
                assertEquals(TOTAL_TIMELINE_ROWS.toLong(), beforeCount)

                val blockElapsed =
                    measureTime {
                        handler.block(seedSummary.blockUserKey).join()
                    }
                val afterBlockCount = db.queryScalarLong("SELECT COUNT(*) FROM DbPagingTimeline")
                val blockDeletedRows = beforeCount - afterBlockCount
                assertTrue(blockDeletedRows >= 8L, "Expected block cleanup to delete >= 8 timeline rows, deleted $blockDeletedRows")
                assertNull(
                    db.userDao().getUserHistory(100).firstOrNull {
                        it.data.userKey == seedSummary.blockUserKey && it.data.accountType == ACCOUNT_TYPE
                    },
                    "block() must remove DbUserHistory for blocked user",
                )

                val muteElapsed =
                    measureTime {
                        handler.mute(seedSummary.muteUserKey).join()
                    }
                val afterMuteCount = db.queryScalarLong("SELECT COUNT(*) FROM DbPagingTimeline")
                val muteDeletedRows = afterBlockCount - afterMuteCount
                assertTrue(muteDeletedRows >= 7L, "Expected mute cleanup to delete >= 7 timeline rows, deleted $muteDeletedRows")
                assertNotNull(
                    db.userDao().getUserHistory(100).firstOrNull {
                        it.data.userKey == seedSummary.muteUserKey && it.data.accountType == ACCOUNT_TYPE
                    },
                    "mute() must keep DbUserHistory for muted user",
                )
                assertTrue(afterMuteCount > TOTAL_TIMELINE_ROWS - 100L, "Unrelated timeline rows must remain intact")

                RelationCleanupMetrics(
                    blockElapsed = blockElapsed,
                    blockDeletedRows = blockDeletedRows,
                    muteElapsed = muteElapsed,
                    muteDeletedRows = muteDeletedRows,
                )
            } finally {
                handlerScope.coroutineContext.job.cancelAndJoin()
                stopKoin()
            }
        }

    private suspend fun <T> withFreshDatabase(
        dbPath: Path,
        block: suspend (CacheDatabase) -> T,
    ): T {
        val db = openCacheDatabase(dbPath)
        return try {
            block(db)
        } finally {
            db.close()
        }
    }

    private suspend fun <T> withCopiedDatabase(
        tempDir: Path,
        seedDbPath: Path,
        label: String,
        block: suspend (CacheDatabase) -> T,
    ): T {
        val copyPath = copyDatabaseFile(tempDir, seedDbPath, label)
        val db = openCacheDatabase(copyPath)
        return try {
            block(db)
        } finally {
            db.close()
            deleteDatabaseFiles(copyPath)
        }
    }

    private fun openCacheDatabase(dbPath: Path): CacheDatabase =
        buildCacheDatabase(Room.databaseBuilder<CacheDatabase>(name = dbPath.toAbsolutePath().toString()))

    private fun copyDatabaseFile(
        tempDir: Path,
        seedDbPath: Path,
        label: String,
    ): Path {
        val copyPath = tempDir.resolve("cache-$label.db")
        Files.copy(seedDbPath, copyPath, StandardCopyOption.REPLACE_EXISTING)
        return copyPath
    }

    private fun deleteDatabaseFiles(dbPath: Path) {
        Files.deleteIfExists(dbPath)
        Files.deleteIfExists(dbPath.resolveSibling("${dbPath.fileName}-wal"))
        Files.deleteIfExists(dbPath.resolveSibling("${dbPath.fileName}-shm"))
    }

    private fun deleteDirectoryRecursively(dir: Path) {
        if (!Files.exists(dir)) return
        Files.walk(dir).use { stream ->
            stream
                .sorted(Comparator.reverseOrder())
                .forEach { path -> Files.deleteIfExists(path) }
        }
    }

    private suspend fun CacheDatabase.queryScalarLong(sql: String): Long =
        useReaderConnection { reader ->
            reader.usePrepared(sql) { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }

    private fun createBenchmarkUsers(): List<UiProfile> =
        List(USER_COUNT) { index ->
            val key = MicroBlogKey(id = "user-$index", host = BENCHMARK_HOST)
            val name =
                when (index) {
                    BLOCK_USER_INDEX -> "Blocked Target User"
                    MUTE_USER_INDEX -> "Muted Target User"
                    177 -> "$SEARCH_TOKEN_ASCII Author"
                    311 -> "${SEARCH_TOKEN_CJK}作者"
                    509 -> "AI Researcher"
                    733 -> "${SEARCH_TOKEN_2CHAR_CJK}用户"
                    else -> "Flare Member $index"
                }
            val handle =
                when (index) {
                    177 -> "${SEARCH_TOKEN_ASCII.lowercase()}_author"
                    else -> "member_$index"
                }
            UiProfile(
                key = key,
                handle = UiHandle(raw = handle, host = key.host),
                avatar = "https://${key.host}/avatars/$index.png",
                nameInternal = name.toUiPlainText(),
                platformId = "Mastodon",
                clickEvent = ClickEvent.Noop,
                banner = null,
                description = "Profile bio for member $index covering mobile systems, caching, and SQLite tuning.".toUiPlainText(),
                matrices =
                    UiProfile.Matrices(
                        fansCount = index.toLong() * 37,
                        followsCount = index.toLong() * 11,
                        statusesCount = index.toLong() * 19,
                        platformFansCount = (index * 37).toString(),
                    ),
                mark = persistentListOf(),
                bottomContent = null,
            )
        }

    private fun UiProfile.toSeedDbUser(): DbUser =
        DbUser(
            userKey = key,
            name = name.raw,
            canonicalHandle = handle.raw.trimStart('@').lowercase(),
            host = handle.host.orEmpty().lowercase(),
            content = this,
        )

    private fun createBenchmarkPost(
        index: Int,
        role: String,
        user: UiProfile,
        revision: Int,
        references: List<UiTimelineV2.Post.Reference> = emptyList(),
        sourceLanguage: String = "en",
        extraText: String = "",
    ): UiTimelineV2.Post {
        val body =
            if (sourceLanguage == "ja") {
                buildForeignJapaneseBody(index, revision)
            } else if (sourceLanguage == "ko") {
                buildForeignKoreanBody(index, revision)
            } else {
                buildRealisticPostBody(index, role, revision, extraText)
            }
        val warning =
            if (index.mod(25) == 0) {
                UiTranslatableText("Summary note #$index for longer reading session".toUiPlainText(listOf(sourceLanguage)))
            } else {
                null
            }
        return UiTimelineV2.Post(
            platformId = "Mastodon",
            images = persistentListOf(),
            sensitive = index.mod(25) == 0,
            contentWarning = warning,
            user = user,
            content = UiTranslatableText(body.toUiPlainText(listOf(sourceLanguage))),
            actions = persistentListOf(),
            poll = null,
            statusKey = statusKeyFor(index, role),
            card = null,
            createdAt = Instant.fromEpochMilliseconds(FIXED_EPOCH_MILLIS + index).toUi(),
            sourceLanguages = persistentListOf(sourceLanguage),
            references = references.toImmutableList(),
            clickEvent = ClickEvent.Noop,
            accountType = ACCOUNT_TYPE,
        )
    }

    private fun buildRealisticPostBody(
        index: Int,
        role: String,
        revision: Int,
        extraText: String,
    ): String {
        val sb = StringBuilder(900)
        sb.append("$role-$index rev=$revision$extraText ")
        for (line in 0 until 6) {
            val phrase = PROSE_FRAGMENTS[(index * 3 + line * 5).mod(PROSE_FRAGMENTS.size)]
            sb.append(phrase)
            sb.append(" [#topic").append((index + line * 17).mod(900))
            sb.append(" ref=").append(index * 13 + line).append("] ")
        }
        sb
            .append("https://example.invalid/notes/")
            .append(index)
            .append("/rev/")
            .append(revision)
        return sb.toString()
    }

    private fun buildForeignJapaneseBody(
        index: Int,
        revision: Int,
    ): String =
        buildString(600) {
            append("これは翻訳テスト用の投稿 #$index (改訂 $revision) です。")
            repeat(6) { line ->
                append("ローカルデータベースの性能改善と検索速度の最適化について記録しています。")
                append("段落番号=").append(index + line).append("。")
            }
        }

    private fun buildForeignKoreanBody(
        index: Int,
        revision: Int,
    ): String =
        buildString(600) {
            append("이것은 번역 테스트용 게시물 #$index (수정 $revision) 입니다. ")
            repeat(6) { line ->
                append("로컬 데이터베이스 성능 개선과 검색 속도 최적화에 대해 기록하고 있습니다. ")
                append("문단번호=").append(index + line).append(". ")
            }
        }

    private fun statusKeyFor(
        index: Int,
        role: String = "status",
    ): MicroBlogKey = MicroBlogKey(id = "$role-$index", host = BENCHMARK_HOST)

    private fun statusIdFor(index: Int): String = DbStatus.createId(ACCOUNT_TYPE, statusKeyFor(index))

    private fun translatedBatchJson(document: PreTranslationBatchDocument): String =
        document
            .copy(
                items =
                    document.items.map { item ->
                        item.copy(
                            detectedSourceLanguage = "ja",
                            payload =
                                requireNotNull(item.payload).let { payload ->
                                    PreTranslationBatchPayload(
                                        content = payload.content?.translated(),
                                        contentWarning = payload.contentWarning?.translated(),
                                        title = payload.title?.translated(),
                                        description = payload.description?.translated(),
                                    )
                                },
                        )
                    },
            ).encodeJson(PreTranslationBatchDocument.serializer())

    private fun TranslationDocument.translated(): TranslationDocument =
        copy(
            blocks =
                blocks.map { block ->
                    block.copy(
                        tokens =
                            block.tokens.map { token ->
                                if (token.kind == TranslationTokenKind.Translatable) {
                                    token.copy(text = "${token.text} (translated)")
                                } else {
                                    token
                                }
                            },
                    )
                },
        )

    private fun unusedAI(): OnDeviceAI =
        object : OnDeviceAI {
            override suspend fun isAvailable(): Boolean = false

            override suspend fun translate(
                source: String,
                targetLanguage: String,
                prompt: String,
            ): String? = error("unused")

            override suspend fun tldr(
                source: String,
                targetLanguage: String,
                prompt: String,
            ): String? = error("unused")
        }

    private fun printSingleMetric(
        name: String,
        duration: Duration,
        dimensions: String = "",
    ) {
        val prefix = if (dimensions.isEmpty()) "" else "$dimensions "
        println("metric name=$name ${prefix}ms=${duration.toMillis().rounded()}")
    }

    private fun printSamplesMetric(
        name: String,
        samplesNanos: LongArray,
        dimensions: String = "",
    ) {
        val sorted = samplesNanos.sortedArray()
        val median = sorted[sorted.size / 2].toDouble() / 1_000_000.0
        val p95 = sorted[((sorted.size * 95 + 99) / 100 - 1).coerceIn(0, sorted.lastIndex)].toDouble() / 1_000_000.0
        val min = sorted.first().toDouble() / 1_000_000.0
        val prefix = if (dimensions.isEmpty()) "" else "$dimensions "
        println(
            "metric name=$name ${prefix}samples=${samplesNanos.size} " +
                "median_ms=${median.rounded()} p95_ms=${p95.rounded()} min_ms=${min.rounded()}",
        )
    }

    private fun Duration.toMillis(): Double = inWholeNanoseconds.toDouble() / 1_000_000.0

    private fun LongArray.medianMillis(): Double {
        if (isEmpty()) return 0.0
        val sorted = sortedArray()
        return sorted[sorted.size / 2].toDouble() / 1_000_000.0
    }

    private fun LongArray.maxMillis(): Double = (maxOrNull() ?: 0L).toDouble() / 1_000_000.0

    private fun LongArray.totalMillis(): Double = sum().toDouble() / 1_000_000.0

    private fun Double.rounded(): Double = (this * 1_000.0).roundToLong() / 1_000.0

    private data class SeedSummary(
        val users: List<UiProfile>,
        val blockUserKey: MicroBlogKey,
        val muteUserKey: MicroBlogKey,
        val homeTimelineIdAt400: String,
        val homeTimelineIdAt2000: String,
        val avgRawStatusBytes: Int,
        val seedElapsed: Duration,
    )

    private data class PreTranslationMetrics(
        val prepareDurations: LongArray,
        val commitDurations: LongArray,
        val totalElapsed: Duration,
    )

    private data class RelationCleanupMetrics(
        val blockElapsed: Duration,
        val blockDeletedRows: Long,
        val muteElapsed: Duration,
        val muteDeletedRows: Long,
    )

    private class NoopRelationLoader : RelationLoader {
        override val supportedTypes: Set<RelationActionType> = RelationActionType.entries.toSet()

        override suspend fun relation(userKey: MicroBlogKey): UiRelation = UiRelation()

        override suspend fun follow(userKey: MicroBlogKey) = Unit

        override suspend fun unfollow(userKey: MicroBlogKey) = Unit

        override suspend fun block(userKey: MicroBlogKey) = Unit

        override suspend fun unblock(userKey: MicroBlogKey) = Unit

        override suspend fun mute(userKey: MicroBlogKey) = Unit

        override suspend fun unmute(userKey: MicroBlogKey) = Unit
    }

    /**
     * Wraps the production cache driver to time actual SQLite writer-transaction hold durations
     * (`BEGIN` through `COMMIT`/`END`/`ROLLBACK`) without changing pragmas or pooling.
     */
    private class WriteLockTimingDriver(
        private val delegate: SQLiteDriver,
    ) : SQLiteDriver by delegate {
        private val durationsNanos = Collections.synchronizedList(mutableListOf<Long>())

        fun reset() {
            synchronized(durationsNanos) { durationsNanos.clear() }
        }

        fun drainDurationsNanos(): LongArray =
            synchronized(durationsNanos) {
                durationsNanos.toLongArray().also { durationsNanos.clear() }
            }

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            val txDepth = AtomicLong(0L)
            val txStartNanos = AtomicLong(0L)
            val isWriteTx = AtomicBoolean(false)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val upper = sql.trim().uppercase()
                    val statement = connection.prepare(sql)
                    val startsTx = upper.startsWith("BEGIN")
                    val startsWriteTx =
                        upper.startsWith("BEGIN IMMEDIATE") ||
                            upper.startsWith("BEGIN EXCLUSIVE")
                    val endsTx =
                        upper.startsWith("COMMIT") ||
                            upper.startsWith("END") ||
                            (upper.startsWith("ROLLBACK") && !upper.contains(" TO "))
                    return object : SQLiteStatement by statement {
                        override fun step(): Boolean {
                            val nowBefore = if (startsTx) System.nanoTime() else 0L
                            val hasRow = statement.step()
                            if (startsTx) {
                                val depth = txDepth.incrementAndGet()
                                if (depth == 1L) {
                                    txStartNanos.set(nowBefore)
                                    isWriteTx.set(startsWriteTx)
                                }
                            } else if (endsTx) {
                                val depth = txDepth.decrementAndGet().coerceAtLeast(0L)
                                if (depth == 0L) {
                                    val startedAt = txStartNanos.getAndSet(0L)
                                    val write = isWriteTx.getAndSet(false)
                                    if (startedAt > 0L && write) {
                                        durationsNanos.add(System.nanoTime() - startedAt)
                                    }
                                }
                            }
                            return hasRow
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val BENCHMARK_VERSION = 1
        const val BENCHMARK_HOST = "large-bench.invalid"
        val ACCOUNT_KEY = MicroBlogKey(id = "bench-account", host = BENCHMARK_HOST)
        val ACCOUNT_TYPE: AccountType.Specific = AccountType.Specific(ACCOUNT_KEY)

        const val STATUS_COUNT = 25_000
        const val USER_COUNT = 2_000
        const val TRANSLATION_COUNT = 15_000
        const val HOME_TIMELINE_ROWS = 6_000
        const val TOTAL_TIMELINE_ROWS = 10_000
        const val PAGE_SIZE = 20
        const val SEED_BATCH_SIZE = 500

        const val PARENT_BASE_INDEX = 6_000
        const val QUOTE_BASE_INDEX = 12_000
        const val REPOST_BASE_INDEX = 18_000
        const val PRE_TRANSLATION_START_INDEX = 15_000

        const val BLOCK_USER_INDEX = 0
        const val MUTE_USER_INDEX = 1

        const val HOME_PAGING_KEY = "home"
        const val NOTIFICATIONS_PAGING_KEY = "notifications"
        const val LOCAL_PAGING_KEY = "local"
        const val PROFILE_PAGING_KEY = "profile-feed"
        const val OTHER_PAGING_KEY = "other-tab"

        const val RESTORE_INDEX = 400
        const val DEEP_CLAMPED_RESTORE_INDEX = 2_000
        const val DETAIL_STATUS_INDEX = 400
        const val CROSS_TAB_WINDOW_SIZE = 400
        const val CROSS_TAB_ITERATIONS = 5
        const val SEARCH_LIMIT = 20

        const val SEARCH_TOKEN_ASCII = "benchmarkneedle"
        const val SEARCH_TOKEN_CJK = "缓存数据库优化"
        const val SEARCH_TOKEN_2CHAR_ASCII = "AI"
        const val SEARCH_TOKEN_2CHAR_CJK = "测试"

        val ASCII_NEEDLE_INDICES = setOf(1_200, 4_500, 9_800, 14_200, 19_600, 23_400)
        val CJK_NEEDLE_INDICES = setOf(1_500, 5_300, 11_100, 16_700, 20_800, 24_100)
        val ASCII_2CHAR_INDICES = setOf(1_900, 6_200, 12_900, 18_400, 22_500)
        val CJK_2CHAR_INDICES = setOf(2_300, 7_100, 13_400, 17_800, 21_900)

        const val FIXED_EPOCH_MILLIS = 1_700_000_000_000L

        // Sanity bounds to catch O(N) regressions while tolerating modest CI variance.
        const val COLD_FIRST_PAGE_MAX_MS = 250.0
        const val COLD_DEEP_RESTORE_MAX_MS = 1_000.0
        const val COLD_POST_DETAIL_MAX_MS = 50.0
        const val CROSS_TAB_INVALIDATION_MAX_MS = 10.0
        const val FTS5_SEARCH_MAX_MS = 50.0
        const val FALLBACK_SEARCH_MAX_MS = 5_000.0
        const val SAVE_TO_DATABASE_MAX_MS = 1_000.0
        const val PRE_TRANSLATION_LOCK_MAX_MS = 250.0
        const val RELATION_CLEANUP_MAX_MS = 1_000.0

        val PROSE_FRAGMENTS =
            listOf(
                "Reviewing storage throughput across local timeline caches during scroll restores.",
                "Compact binary envelopes reduce page faults while keeping decoding predictable.",
                "Covered index lookups avoid pulling oversized rows during cold startup checks.",
                "Incremental snapshot tracking skips redundant scans on unrelated list updates.",
                "Foreground reads stay responsive when background workers commit tiny batches.",
                "Trigram indexing speeds up substring queries for Latin and CJK phrases.",
                "记录本地缓存分页加载耗时以及冷启动恢复索引的表现。",
                "观察压缩后的二进制字段对磁盘占用与读取延迟的影响。",
                "验证跨标签页写入不会触发无关时间线的全量身份重算。",
                "Pinned notes highlight edge cases around duplicate sort keys and edits.",
            )
    }
}
