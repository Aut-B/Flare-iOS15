package dev.dimension.flare.data.database.cache

import androidx.room3.Room
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.async.prepare
import androidx.sqlite.async.step
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingTimeline
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbStatusReference
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationReference
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationType
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.database.cache.model.TranslationStatus
import dev.dimension.flare.data.datasource.microblog.paging.TimelineDbPageCache
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class TimelineRevisionInvalidationTest {
    @Test
    fun unrelatedTimelineWritesUseSingleRevisionQueryAndSkipTimelineScans() =
        runBlocking {
            withTempDatabase { db, driver ->
                val dao = db.pagingTimelineDao()
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb((0..4).map(::post), "home-a", (0L..4L).toList()))
                    saveToDatabase(db, TimelinePagingMapper.toDb((10..12).map(::post), "home-b", (0L..2L).toList()))
                }
                val pageCache = TimelineDbPageCache()
                val loaded = pageCache.load(db, "home-a", offset = 0, limit = 5)
                assertEquals(5, loaded.size)
                val revisionABefore = assertNotNull(dao.getTimelineRevision("home-a"))
                val revisionBBefore = assertNotNull(dao.getTimelineRevision("home-b"))

                // Insert and update rows strictly in unrelated timeline B.
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(13)), "home-b", listOf(3L)))
                    val updatedB = post(10).copy(content = UiTranslatableText("Updated B".toUiPlainText()))
                    db.statusDao().update(updatedB.statusKey, AccountType.Guest, updatedB, updatedB.renderHash, updatedB.searchText)
                }
                assertTrue(assertNotNull(dao.getTimelineRevision("home-b")) > revisionBBefore)
                assertEquals(revisionABefore, dao.getTimelineRevision("home-a"))

                driver.reset()
                assertFalse(pageCache.hasCurrentWindowChanged(dao, "home-a"))
                val queries = driver.queries()
                // Room's useWriterConnection() schedules InvalidationTracker.refreshAsync() on Dispatchers.IO,
                // which can run BEGIN/SELECT room_table_modification_log/END concurrently after driver.reset().
                val appQueries = queries.filterNot { it.isRoomInternalSql() }
                assertEquals(
                    1,
                    appQueries.count { it.contains("DbTimelineRevision", ignoreCase = true) },
                    "Expected exactly 1 SELECT against DbTimelineRevision, executed: $appQueries (all: $queries)",
                )
                assertEquals(
                    0,
                    appQueries.count { it.contains("DbPagingTimeline", ignoreCase = true) },
                    "Unrelated timeline write must not query DbPagingTimeline, executed: $appQueries (all: $queries)",
                )
                assertEquals(
                    0,
                    appQueries.count { it.contains("DbStatus", ignoreCase = true) },
                    "Unrelated timeline write must not query DbStatus, executed: $appQueries (all: $queries)",
                )
                assertEquals(
                    1,
                    appQueries.size,
                    "Expected only 1 SQL query on unchanged revision fast-path, executed: $appQueries (all: $queries)",
                )
            }
        }

    @Test
    fun sharedStatusTranslationAndReferenceChangesChainToTimelineRevisionWithRecursiveTriggersOff() =
        runBlocking {
            withTempDatabase { db, _ ->
                val dao = db.pagingTimelineDao()
                val quote = post(100)
                val parentQuote = post(101)
                val parent =
                    UiTimelineV2.TimelinePostItem(
                        post =
                            post(102).copy(
                                references = persistentListOf(UiTimelineV2.Post.Reference(parentQuote.statusKey, ReferenceType.Quote)),
                            ),
                        presentation = UiTimelineV2.PostPresentation(quotes = persistentListOf(parentQuote)),
                    )
                val root =
                    post(1).copy(
                        references = persistentListOf(UiTimelineV2.Post.Reference(quote.statusKey, ReferenceType.Quote)),
                    )
                val rootItem =
                    UiTimelineV2.TimelinePostItem(
                        post = root,
                        presentation =
                            UiTimelineV2.PostPresentation(
                                quotes = persistentListOf(quote),
                                inlineParents = persistentListOf(parent),
                            ),
                    )
                val rootStatusId = DbStatus.createId(AccountType.Guest, root.statusKey)
                val parentStatusId = DbStatus.createId(AccountType.Guest, parent.post.statusKey)
                val rootTimelineId = DbPagingTimeline.createId("home-a", rootStatusId)
                val quoteStatusId = DbStatus.createId(AccountType.Guest, quote.statusKey)

                db.connect {
                    saveToDatabase(db, listOf(TimelinePagingMapper.toDb(rootItem, "home-a", sortId = 0L)))
                    saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(200)), "home-b", listOf(0L)))
                }
                // Room enables recursive_triggers = 1 by default; explicitly force 0 to prove chaining does not rely on it.
                db.useWriterConnection { connection ->
                    connection.usePrepared("PRAGMA recursive_triggers = 0") { it.step() }
                }
                val recursiveTriggers = db.queryLong("PRAGMA recursive_triggers")
                assertEquals(0L, recursiveTriggers, "Trigger chaining must work with recursive_triggers = 0")

                val pageCache = TimelineDbPageCache()
                val revisionBInitial = assertNotNull(dao.getTimelineRevision("home-b"))

                suspend fun reloadAndSnapshotRevision(): Long {
                    pageCache.load(db, "home-a", offset = 0, limit = 1)
                    assertFalse(pageCache.hasCurrentWindowChanged(dao, "home-a"))
                    return assertNotNull(dao.getTimelineRevision("home-a"))
                }

                // 1. Update shared quote DbStatus -> chains through status_reference / presentation_reference -> DbPagingTimeline -> DbTimelineRevision.
                var before = reloadAndSnapshotRevision()
                val updatedQuote = quote.copy(content = UiTranslatableText("Updated quote".toUiPlainText()))
                db.statusDao().update(updatedQuote.statusKey, AccountType.Guest, updatedQuote, updatedQuote.renderHash, updatedQuote.searchText)
                assertTrue(assertNotNull(dao.getTimelineRevision("home-a")) > before, "Updating shared DbStatus must bump home-a revision")
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))
                assertEquals(revisionBInitial, dao.getTimelineRevision("home-b"))

                // 2. Insert DbTranslation for root status.
                before = reloadAndSnapshotRevision()
                val translation =
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = rootStatusId,
                        targetLanguage = "ja",
                        sourceHash = "hash-1",
                        status = TranslationStatus.Completed,
                        updatedAt = 1L,
                        payload = TranslationPayload(content = "翻訳".toUiPlainText()),
                    )
                db.translationDao().insertAll(listOf(translation))
                assertTrue(assertNotNull(dao.getTimelineRevision("home-a")) > before, "Inserting DbTranslation must bump home-a revision")
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 3. Update DbTranslation.
                before = reloadAndSnapshotRevision()
                db.translationDao().insertAll(listOf(translation.copy(payload = TranslationPayload(content = "更新済み".toUiPlainText()), updatedAt = 2L)))
                assertTrue(assertNotNull(dao.getTimelineRevision("home-a")) > before, "Updating DbTranslation must bump home-a revision")
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 4. Insert status_reference for inline parent.
                before = reloadAndSnapshotRevision()
                val extraQuote = post(103)
                val extraQuoteId = DbStatus.createId(AccountType.Guest, extraQuote.statusKey)
                val extraRef = DbStatusReference(ReferenceType.Quote, parentStatusId, extraQuoteId, referenceOrder = 1)
                db.statusReferenceDao().insertNew(listOf(extraRef))
                assertTrue(assertNotNull(dao.getTimelineRevision("home-a")) > before, "Inserting status_reference must bump home-a revision")
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 5. Update status_reference.
                before = reloadAndSnapshotRevision()
                db.statusReferenceDao().updateExisting(listOf(extraRef.copy(referenceOrder = 2)))
                assertTrue(assertNotNull(dao.getTimelineRevision("home-a")) > before, "Updating status_reference must bump home-a revision")
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 6. Update timeline_item_presentation_reference.
                before = reloadAndSnapshotRevision()
                val quotePresentationRef =
                    DbTimelineItemPresentationReference(
                        pagingKey = "home-a",
                        timelineId = rootTimelineId,
                        referenceStatusId = quoteStatusId,
                        presentationType = DbTimelineItemPresentationType.Quote,
                        referenceOrder = 0,
                    )
                dao.updateExistingPresentationReferences(listOf(quotePresentationRef.copy(referenceOrder = 3)))
                assertTrue(
                    assertNotNull(dao.getTimelineRevision("home-a")) > before,
                    "Updating timeline_item_presentation_reference must bump home-a revision",
                )
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 7. Delete timeline_item_presentation_reference.
                before = reloadAndSnapshotRevision()
                dao.deletePresentationReferences(listOf(quotePresentationRef.copy(referenceOrder = 3)))
                assertTrue(
                    assertNotNull(dao.getTimelineRevision("home-a")) > before,
                    "Deleting timeline_item_presentation_reference must bump home-a revision",
                )
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 8a. Updating DbPagingTimeline.message alone bumps DbTimelineRevision (trigger guard includes message),
                // while hasCurrentWindowChanged still compares lightweight identity fields (messageRenderHash / contentRevision).
                before = reloadAndSnapshotRevision()
                val row = assertNotNull(dao.getRow("home-a", rootTimelineId))
                val updatedMessage =
                    UiTimelineV2.Message(
                        statusKey = MicroBlogKey("msg-1", "example.invalid"),
                        icon = UiIcon.Retweet,
                        type = UiTimelineV2.Message.Type.Raw("reposted"),
                        createdAt = Instant.fromEpochMilliseconds(10).toUi(),
                        clickEvent = ClickEvent.Noop,
                        accountType = AccountType.Guest,
                    )
                dao.updateExisting(listOf(row.copy(message = updatedMessage)))
                assertTrue(assertNotNull(dao.getTimelineRevision("home-a")) > before, "Updating DbPagingTimeline.message must bump home-a revision")
                assertFalse(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 8b. Updating messageRenderHash invalidates the cached window.
                before = reloadAndSnapshotRevision()
                val rowWithMessage = assertNotNull(dao.getRow("home-a", rootTimelineId))
                dao.updateExisting(listOf(rowWithMessage.copy(messageRenderHash = (rowWithMessage.messageRenderHash ?: 0) + 1)))
                assertTrue(assertNotNull(dao.getTimelineRevision("home-a")) > before, "Updating messageRenderHash must bump home-a revision")
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 9. Updating non-visible column notificationKey must NOT bump revision.
                before = reloadAndSnapshotRevision()
                val currentRow = assertNotNull(dao.getRow("home-a", rootTimelineId))
                dao.updateExisting(listOf(currentRow.copy(notificationKey = MicroBlogKey("notif-1", "example.invalid"))))
                assertEquals(before, dao.getTimelineRevision("home-a"), "Updating unguarded notificationKey must not bump revision")
                assertFalse(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                // 10. Changing DbPagingTimeline.pagingKey must bump BOTH old and new pagingKeys.
                val homeCBefore = dao.getTimelineRevision("home-c") ?: 0L
                val rowBeforeMove = assertNotNull(dao.getRow("home-a", rootTimelineId))
                dao.updateExisting(listOf(rowBeforeMove.copy(pagingKey = "home-c")))
                assertTrue(assertNotNull(dao.getTimelineRevision("home-a")) > before, "Moving row away must bump OLD.pagingKey revision")
                assertTrue(assertNotNull(dao.getTimelineRevision("home-c")) > homeCBefore, "Moving row in must bump NEW.pagingKey revision")
                assertEquals(revisionBInitial, dao.getTimelineRevision("home-b"))
            }
        }

    @Test
    fun appendBeyondLoadedWindowChecksOnceThenAdvancesRevisionToStayO1() =
        runBlocking {
            withTempDatabase { db, driver ->
                val dao = db.pagingTimelineDao()
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb((0..3).map(::post), "home-a", listOf(0L, 10L, 20L, 30L)))
                    saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(50)), "home-b", listOf(0L)))
                }
                val pageCache = TimelineDbPageCache()
                assertEquals(2, pageCache.load(db, "home-a", offset = 0, limit = 2).size)
                val revisionBefore = assertNotNull(dao.getTimelineRevision("home-a"))

                // Row at sortId=100 is strictly beyond snapshot.size + 1 (index 2 at sortId=20).
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(4)), "home-a", listOf(100L)))
                }
                val revisionAfterTailInsert = assertNotNull(dao.getTimelineRevision("home-a"))
                assertTrue(revisionAfterTailInsert > revisionBefore)

                driver.reset()
                assertFalse(pageCache.hasCurrentWindowChanged(dao, "home-a"))
                val checkQueries = driver.queries()
                assertEquals(1, checkQueries.count { it.contains("DbTimelineRevision", ignoreCase = true) })
                assertEquals(
                    1,
                    checkQueries.count { it.contains("DbPagingTimeline", ignoreCase = true) },
                    "Expected one identity verification after home-a revision changed, got: $checkQueries",
                )

                // Subsequent unrelated write must be O(1) again because cached timelineRevision advanced.
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(51)), "home-b", listOf(1L)))
                }
                driver.reset()
                assertFalse(pageCache.hasCurrentWindowChanged(dao, "home-a"))
                val fastQueries = driver.queries()
                assertEquals(1, fastQueries.count { it.contains("DbTimelineRevision", ignoreCase = true) })
                assertEquals(
                    0,
                    fastQueries.count { it.contains("DbPagingTimeline", ignoreCase = true) },
                    "Expected O(1) fast-path after revision advanced, got: $fastQueries",
                )
                assertEquals(0, fastQueries.count { it.contains("DbStatus", ignoreCase = true) })

                // Inserting right at index snapshot.size (sortId=15, before existing nextIdentity sortId=20) must invalidate.
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb(listOf(post(5)), "home-a", listOf(15L)))
                }
                assertTrue(pageCache.hasCurrentWindowChanged(dao, "home-a"))
            }
        }

    @Test
    fun appendPageDoesNotMaskEarlierPrefixChange() =
        runBlocking {
            withTempDatabase { db, _ ->
                val dao = db.pagingTimelineDao()
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb((0..3).map(::post), "home-a", listOf(0L, 1L, 2L, 3L)))
                }
                val pageCache = TimelineDbPageCache()
                assertEquals(2, pageCache.load(db, "home-a", offset = 0, limit = 2).size)

                // Mutate row 0 in the already-loaded prefix, bumping revision.
                val updated = post(0).copy(content = UiTranslatableText("Edited prefix row".toUiPlainText()))
                db.statusDao().update(updated.statusKey, AccountType.Guest, updated, updated.renderHash, updated.searchText)

                // Appending offset=2 must not overwrite snapshot.timelineRevision with the post-edit revision.
                assertEquals(2, pageCache.load(db, "home-a", offset = 2, limit = 2).size)
                assertTrue(
                    pageCache.hasCurrentWindowChanged(dao, "home-a"),
                    "Appending a later page must not hide an edit to an earlier cached row",
                )
            }
        }

    @Test
    fun clearAllTablesClearsTimelineRevisionAndInvalidatesNonEmptySnapshot() =
        runBlocking {
            withTempDatabase { db, _ ->
                val dao = db.pagingTimelineDao()
                db.connect {
                    saveToDatabase(db, TimelinePagingMapper.toDb((0..1).map(::post), "home-a", listOf(0L, 1L)))
                }
                val pageCache = TimelineDbPageCache()
                assertEquals(2, pageCache.load(db, "home-a", offset = 0, limit = 2).size)
                assertNotNull(dao.getTimelineRevision("home-a"))
                assertFalse(pageCache.hasCurrentWindowChanged(dao, "home-a"))

                db.clearAllTables()

                assertNull(dao.getTimelineRevision("home-a"), "clearAllTables must clear DbTimelineRevision")
                assertTrue(
                    pageCache.hasCurrentWindowChanged(dao, "home-a"),
                    "Clearing all tables must invalidate a non-empty cached snapshot",
                )
            }
        }

    @Test
    fun v3ContentRevisionUpdateTriggerUsesCoveringIndexesWithoutJoiningDbPagingTimelineInBranches3And4() =
        runBlocking {
            withTempDatabase { db, _ ->
                db.pagingTimelineDao().anyPaging("init")
                val triggerSql =
                    db.queryString(
                        "SELECT sql FROM sqlite_master WHERE type = 'trigger' AND name = 'timeline_status_update_revision_v3'",
                    )
                assertNotNull(triggerSql, "Expected timeline_status_update_revision_v3 trigger to be installed")

                assertEquals(
                    0,
                    Regex("""JOIN\s+DbPagingTimeline""", RegexOption.IGNORE_CASE).findAll(triggerSql).count(),
                    "Branches 3 and 4 must not JOIN DbPagingTimeline, sql:\n$triggerSql",
                )
                assertEquals(
                    2,
                    Regex("""FROM\s+DbPagingTimeline""", RegexOption.IGNORE_CASE).findAll(triggerSql).count(),
                    "Only branches 1 and 2 should read FROM DbPagingTimeline, sql:\n$triggerSql",
                )

                val updateStart = triggerSql.indexOf("UPDATE DbPagingTimeline", ignoreCase = true)
                assertTrue(updateStart >= 0, "Expected UPDATE DbPagingTimeline in trigger sql:\n$triggerSql")
                val updateEnd = triggerSql.indexOf(';', startIndex = updateStart)
                assertTrue(updateEnd > updateStart, "Expected terminating semicolon in trigger sql:\n$triggerSql")
                val probeUpdateSql = triggerSql.substring(updateStart, updateEnd).replace("NEW.id", "'probe-status-id'")

                val plan = db.explainQueryPlan(probeUpdateSql)
                val unionLines = plan.filter { it.contains("SEARCH ", ignoreCase = true) && !it.contains("sqlite_autoindex_DbPagingTimeline_1") }
                assertEquals(
                    6,
                    unionLines.size,
                    "Expected 6 covering index SEARCH steps across all 4 UNION branches, got:\n${plan.joinToString("\n")}",
                )
                val nonCovering = unionLines.filterNot { it.contains("COVERING INDEX", ignoreCase = true) }
                assertTrue(
                    nonCovering.isEmpty(),
                    "All 4 UNION branches must use COVERING INDEX; non-covering steps: $nonCovering\nFull plan:\n${plan.joinToString("\n")}",
                )

                val unionBranches =
                    Regex("""\bUNION\b""", RegexOption.IGNORE_CASE)
                        .findAll(triggerSql)
                        .count() + 1
                assertEquals(4, unionBranches)

                // Verify legacy unversioned and _v2 triggers are absent.
                val legacyCount =
                    db.queryLong(
                        "SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND " +
                            "(name LIKE 'timeline_%_v2' OR name IN ('timeline_status_insert_revision', 'timeline_status_update_revision', 'timeline_status_delete_revision'))",
                    )
                assertEquals(0L, legacyCount, "No legacy unversioned or _v2 triggers should remain")
                val v3Count =
                    db.queryLong("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'timeline_%_v3'")
                assertNotEquals(0L, v3Count)
                assertEquals(14L, v3Count, "Expected 11 streamlined triggers + 3 DbPagingTimeline revision triggers")
            }
        }

    private suspend fun withTempDatabase(block: suspend (CacheDatabase, RecordingDriver) -> Unit) {
        val path = Files.createTempFile("flare-revision-invalidation", ".db")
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

    private suspend fun CacheDatabase.queryLong(sql: String): Long =
        useWriterConnection { connection ->
            connection.usePrepared(sql) { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }

    private suspend fun CacheDatabase.queryString(sql: String): String? =
        useWriterConnection { connection ->
            connection.usePrepared(sql) { statement ->
                if (statement.step()) statement.getText(0) else null
            }
        }

    private suspend fun CacheDatabase.explainQueryPlan(sql: String): List<String> =
        useWriterConnection { connection ->
            connection.usePrepared("EXPLAIN QUERY PLAN $sql") { statement ->
                buildList {
                    while (statement.step()) {
                        add(statement.getText(3))
                    }
                }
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

    private fun post(id: Int) =
        UiTimelineV2.Post(
            platformId = "xQt",
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = null,
            content = UiTranslatableText("Post $id body".toUiPlainText()),
            actions = persistentListOf(),
            poll = null,
            statusKey = MicroBlogKey(id.toString(), "example.invalid"),
            card = null,
            createdAt = Instant.fromEpochMilliseconds(id.toLong()).toUi(),
            references = persistentListOf(),
            clickEvent = ClickEvent.Noop,
            accountType = AccountType.Guest,
        )

    private fun String.isRoomInternalSql(): Boolean =
        contains("room_table_modification_log", ignoreCase = true) ||
            startsWith("BEGIN", ignoreCase = true) ||
            startsWith("END", ignoreCase = true) ||
            startsWith("COMMIT", ignoreCase = true) ||
            startsWith("ROLLBACK", ignoreCase = true) ||
            startsWith("PRAGMA", ignoreCase = true)

    private class RecordingDriver(
        private val delegate: SQLiteDriver = BundledSQLiteDriver(),
    ) : SQLiteDriver by delegate {
        private val recordedQueries = Collections.synchronizedList(mutableListOf<String>())

        fun reset() {
            synchronized(recordedQueries) {
                recordedQueries.clear()
            }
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
                    val statement = connection.prepare(sql)
                    return object : SQLiteStatement by statement {
                        private var firstStep = true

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
                    }
                }
            }
        }
    }
}
