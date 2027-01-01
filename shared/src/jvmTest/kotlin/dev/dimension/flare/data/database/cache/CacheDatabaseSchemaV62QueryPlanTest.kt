package dev.dimension.flare.data.database.cache

import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.async.prepare
import androidx.sqlite.async.step
import dev.dimension.flare.common.encodeProtobuf
import dev.dimension.flare.data.database.buildCacheDatabase
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.mapper.toDbUser
import dev.dimension.flare.data.database.cache.mapper.upsertUser
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.bindMediaProxy
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class CacheDatabaseSchemaV62QueryPlanTest {
    @Test
    fun versionIs62() {
        assertEquals(62, CACHE_DATABASE_VERSION)
    }

    @Test
    fun criticalQueriesUseExpectedIndexesAndCoveringIndexes() =
        runTest {
            val file = Files.createTempFile("flare-cache-v62-plan", ".db")
            val path = file.toAbsolutePath().toString()
            try {
                withCacheDatabaseAt(path) { db ->
                    val translationPlan =
                        db.explainQueryPlan("SELECT * FROM DbTranslation WHERE entityKey IN ('a', 'b')")
                    assertTrue(
                        translationPlan.contains("SEARCH DbTranslation USING INDEX"),
                        "Expected DbTranslation lookup to use index, got: $translationPlan",
                    )
                    assertFalse(
                        translationPlan.contains("SCAN DbTranslation"),
                        "Expected DbTranslation lookup not to scan table, got: $translationPlan",
                    )

                    val statusAuthorPlan =
                        db.explainQueryPlan("SELECT id FROM DbStatus WHERE accountType = 'g' AND authorUserKey = 'u@h'")
                    assertTrue(
                        statusAuthorPlan.contains("SEARCH DbStatus USING"),
                        "Expected DbStatus author lookup to search index, got: $statusAuthorPlan",
                    )
                    assertFalse(
                        statusAuthorPlan.contains("SCAN DbStatus"),
                        "Expected DbStatus author lookup not to scan table, got: $statusAuthorPlan",
                    )

                    val timelineStatusPlan =
                        db.explainQueryPlan("SELECT _id FROM DbPagingTimeline WHERE statusId = 's1'")
                    assertTrue(
                        timelineStatusPlan.contains("COVERING INDEX"),
                        "Expected DbPagingTimeline statusId lookup to use covering index, got: $timelineStatusPlan",
                    )

                    // Seed rows and run Task 1's PRAGMA optimize so sqlite_stat1 exists; without sqlite_stat1,
                    // SQLite breaks the tie between the PK autoindex and the wider covering index in favor of the PK.
                    saveToDatabase(
                        db,
                        listOf(
                            TimelinePagingMapper.toDb(createPost(AccountType.Guest, "a", "post a"), pagingKey = "plan", sortId = 1L),
                            TimelinePagingMapper.toDb(createPost(AccountType.Guest, "b", "post b"), pagingKey = "plan", sortId = 2L),
                        ),
                    )
                    db.runOptimize()
                }
                // Reopen so fresh reader connections load the persisted sqlite_stat1 table written by PRAGMA optimize.
                withCacheDatabaseAt(path) { db ->
                    val statusVersionPlan =
                        db.explainQueryPlan("SELECT id, contentFingerprint, renderHash FROM DbStatus WHERE id IN ('a', 'b')")
                    assertTrue(
                        statusVersionPlan.contains("COVERING INDEX"),
                        "Expected DbStatus version lookup to use covering index after optimize, got: $statusVersionPlan",
                    )
                }
            } finally {
                Files.deleteIfExists(file)
                Files.deleteIfExists(file.resolveSibling("${file.fileName}-wal"))
                Files.deleteIfExists(file.resolveSibling("${file.fileName}-shm"))
            }
        }

    @Test
    fun tableLayoutsAndIndexesMatchV62Spec() =
        runTest {
            withTempCacheDatabase { db ->
                val statusColumns = db.tableColumns("DbStatus")
                assertEquals("content", statusColumns.last().name, "DbStatus.content must be the last column: $statusColumns")
                assertFalse(statusColumns.any { it.name == "text" }, "DbStatus.text must be removed: $statusColumns")
                assertTrue(statusColumns.any { it.name == "authorUserKey" }, "DbStatus.authorUserKey must exist: $statusColumns")
                assertTrue(statusColumns.any { it.name == "hasMultiUser" }, "DbStatus.hasMultiUser must exist: $statusColumns")

                val timelineColumns = db.tableColumns("DbPagingTimeline")
                assertEquals(
                    listOf("message", "replyPreview"),
                    timelineColumns.takeLast(2).map { it.name },
                    "DbPagingTimeline BLOB columns must be last: $timelineColumns",
                )
                assertEquals(
                    "INTEGER",
                    timelineColumns.single { it.name == "semanticReferenceSignature" }.type,
                )
                assertEquals(
                    "INTEGER",
                    timelineColumns.single { it.name == "presentationReferenceSignature" }.type,
                )
                assertTrue(timelineColumns.any { it.name == "messageUserKey" })

                val translationColumns = db.tableColumns("DbTranslation")
                assertEquals("payload", translationColumns.last().name, "DbTranslation.payload must be last: $translationColumns")

                val userColumns = db.tableColumns("DbUser")
                assertEquals("content", userColumns.last().name, "DbUser.content must be last: $userColumns")
                assertTrue(userColumns.any { it.name == "contentFingerprint" })

                assertTrue(db.tableExists("DbStatusSearch"), "DbStatusSearch table must exist")
                assertTrue(db.tableExists("DbTimelineRevision"), "DbTimelineRevision table must exist")

                assertEquals(emptyList(), db.userIndexNames("DbUserRelation"))
                assertEquals(emptyList(), db.userIndexNames("DbProfileTabs"))
                assertEquals(emptyList(), db.userIndexNames("DbMangaChapterProgress"))
            }
        }

    @Test
    fun statusSearchStaysSyncedAcrossSaveUpdateDeleteAndDeleteByAccountType() =
        runTest {
            withTempCacheDatabase { db ->
                val accountA = AccountType.Specific(MicroBlogKey("viewer-a", "example.social"))
                val accountB = AccountType.Specific(MicroBlogKey("viewer-b", "example.social"))
                val postA = createPost(accountType = accountA, id = "post-a", text = "initial searchable alpha")
                val postB = createPost(accountType = accountB, id = "post-b", text = "keep searchable beta")
                val idA = dev.dimension.flare.data.database.cache.model.DbStatus.createId(accountA, postA.statusKey)
                val idB = dev.dimension.flare.data.database.cache.model.DbStatus.createId(accountB, postB.statusKey)

                saveToDatabase(
                    db,
                    listOf(
                        TimelinePagingMapper.toDb(postA, pagingKey = "home-a", sortId = 1L),
                        TimelinePagingMapper.toDb(postB, pagingKey = "home-b", sortId = 2L),
                    ),
                )
                assertTrue(db.searchTextFor(idA)?.contains("initial searchable alpha") == true)
                assertTrue(db.searchTextFor(idB)?.contains("keep searchable beta") == true)

                val updatedPostA = postA.copy(content = UiTranslatableText("updated gamma text".toUiPlainText()))
                db.statusDao().update(
                    statusKey = updatedPostA.statusKey,
                    accountType = accountA,
                    content = updatedPostA,
                    renderHash = updatedPostA.renderHash,
                    text = updatedPostA.searchText,
                )
                assertTrue(db.searchTextFor(idA)?.contains("updated gamma text") == true)

                // Updating to blank removes the DbStatusSearch entry.
                db.statusDao().update(
                    statusKey = updatedPostA.statusKey,
                    accountType = accountA,
                    content = updatedPostA,
                    renderHash = updatedPostA.renderHash,
                    text = "   ",
                )
                assertNull(db.searchTextFor(idA))

                // Re-populate then delete by key.
                db.statusDao().update(
                    statusKey = updatedPostA.statusKey,
                    accountType = accountA,
                    content = updatedPostA,
                    renderHash = updatedPostA.renderHash,
                    text = updatedPostA.searchText,
                )
                assertTrue(db.searchTextFor(idA)?.contains("updated gamma text") == true)

                db.statusDao().delete(updatedPostA.statusKey, accountA)
                assertNull(db.searchTextFor(idA))
                assertTrue(db.searchTextFor(idB)?.contains("keep searchable beta") == true)

                // deleteByAccountType removes remaining search entries for that account.
                db.statusDao().deleteByAccountType(accountB)
                assertNull(db.searchTextFor(idB))
            }
        }

    @Test
    fun statusAndUserBlobsAreCompressedWhileFingerprintsUseUncompressedProtobufBytes() =
        runTest {
            withTempCacheDatabase { db ->
                val largeText = buildString {
                    repeat(160) { index ->
                        append("Flare cache database compression benchmark line ")
                        append(index % 5)
                        append(' ')
                    }
                }
                val post = createPost(accountType = AccountType.Guest, id = "large-post", text = largeText)
                val rawPostBytes = (post as UiTimelineV2).encodeProtobuf<UiTimelineV2>()
                assertTrue(rawPostBytes.size >= 4096, "Fixture post protobuf should be at least 4 KB, was ${rawPostBytes.size}")

                val mapped = TimelinePagingMapper.toDb(post, pagingKey = "compression", sortId = 1L)
                saveToDatabase(db, listOf(mapped))

                val statusId = mapped.status.status.data.id
                val (blobLength, storedFingerprint) = db.blobLengthAndFingerprint("DbStatus", "id", statusId)
                assertTrue(
                    blobLength < 2048L,
                    "Expected compressed DbStatus.content BLOB < 2048 bytes (raw=${rawPostBytes.size}), got $blobLength",
                )
                assertEquals(rawPostBytes.fnv1a64(), storedFingerprint)

                val loadedPost = db.statusDao().getSync(post.statusKey, AccountType.Guest)?.content
                assertEquals(post.bindMediaProxy(), loadedPost)

                val largeUser =
                    createUser(id = "large-user", name = "Large User").copy(
                        description = largeText.toUiPlainText(),
                    )
                val rawUserBytes = largeUser.encodeProtobuf<UiProfile>()
                assertTrue(rawUserBytes.size >= 4096, "Fixture user protobuf should be at least 4 KB, was ${rawUserBytes.size}")

                db.upsertUser(largeUser.toDbUser())
                val (userBlobLength, userFingerprint) = db.blobLengthAndFingerprint("DbUser", "userKey", largeUser.key.toString())
                assertTrue(
                    userBlobLength < 2048L,
                    "Expected compressed DbUser.content BLOB < 2048 bytes (raw=${rawUserBytes.size}), got $userBlobLength",
                )
                assertEquals(rawUserBytes.fnv1a64(), userFingerprint)
            }
        }

    @Test
    fun authorMetadataMatchesTimelineContentTypes() =
        runTest {
            withTempCacheDatabase { db ->
                val author = createUser(id = "author-1", name = "Author One")
                val post = createPost(accountType = AccountType.Guest, id = "meta-post", text = "hello")
                val userItem =
                    UiTimelineV2.User(
                        value = author,
                        statusKey = MicroBlogKey(id = "meta-user", host = "example.social"),
                        createdAt = Instant.fromEpochMilliseconds(1L).toUi(),
                        accountType = AccountType.Guest,
                    )
                val userListItem =
                    UiTimelineV2.UserList(
                        message = null,
                        users = persistentListOf(author),
                        statusKey = MicroBlogKey(id = "meta-list", host = "example.social"),
                        createdAt = Instant.fromEpochMilliseconds(1L).toUi(),
                        post = null,
                        accountType = AccountType.Guest,
                    )
                val gapItem =
                    UiTimelineV2.Gap(
                        statusKey = MicroBlogKey(id = "meta-gap", host = "example.social"),
                        createdAt = Instant.fromEpochMilliseconds(1L).toUi(),
                        nextKey = "next",
                    )
                val message =
                    UiTimelineV2.Message(
                        user = author,
                        statusKey = MicroBlogKey(id = "meta-msg", host = "example.social"),
                        icon = dev.dimension.flare.ui.model.UiIcon.Info,
                        type = UiTimelineV2.Message.Type.Raw("reposted"),
                        createdAt = Instant.fromEpochMilliseconds(1L).toUi(),
                        clickEvent = ClickEvent.Noop,
                        accountType = AccountType.Guest,
                    )
                val wrappedPost =
                    UiTimelineV2.TimelinePostItem(
                        post = post,
                        presentation = UiTimelineV2.PostPresentation(message = message),
                    )
                val items =
                    listOf(wrappedPost, userItem, userListItem, gapItem).mapIndexed { index, item ->
                        TimelinePagingMapper.toDb(item, pagingKey = "meta", sortId = index.toLong())
                    }
                saveToDatabase(db, items)

                val savedPost = db.statusDao().getSync(post.statusKey, AccountType.Guest)
                assertEquals(post.user?.key, savedPost?.authorUserKey)
                assertEquals(false, savedPost?.hasMultiUser)
                val savedTimeline = db.pagingTimelineDao().getRow("meta", items.first().timeline._id)
                assertEquals(author.key, savedTimeline?.messageUserKey)
                assertEquals(message.renderHash, savedTimeline?.messageRenderHash)

                val savedUserItem = db.statusDao().getSync(userItem.statusKey, AccountType.Guest)
                assertEquals(author.key, savedUserItem?.authorUserKey)
                assertEquals(false, savedUserItem?.hasMultiUser)

                val savedUserList = db.statusDao().getSync(userListItem.statusKey, AccountType.Guest)
                assertNull(savedUserList?.authorUserKey)
                assertEquals(true, savedUserList?.hasMultiUser)

                val savedGap = db.statusDao().getSync(gapItem.statusKey, AccountType.Guest)
                assertNull(savedGap?.authorUserKey)
                assertEquals(false, savedGap?.hasMultiUser)
            }
        }

    private suspend fun withTempCacheDatabase(block: suspend (CacheDatabase) -> Unit) {
        val file = Files.createTempFile("flare-cache-v62-test", ".db")
        val path = file.toAbsolutePath().toString()
        try {
            withCacheDatabaseAt(path, block)
        } finally {
            Files.deleteIfExists(file)
            Files.deleteIfExists(file.resolveSibling("${file.fileName}-wal"))
            Files.deleteIfExists(file.resolveSibling("${file.fileName}-shm"))
        }
    }

    private suspend fun withCacheDatabaseAt(
        path: String,
        block: suspend (CacheDatabase) -> Unit,
    ) {
        val db = buildCacheDatabase(Room.databaseBuilder<CacheDatabase>(name = path))
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    private suspend fun CacheDatabase.runOptimize() {
        useWriterConnection { transactor ->
            transactor.usePrepared("PRAGMA analysis_limit = 400") { statement ->
                while (statement.step()) {
                    // drain pragma rows
                }
            }
            transactor.usePrepared("PRAGMA optimize = 0x10002") { statement ->
                while (statement.step()) {
                    // drain pragma rows
                }
            }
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

    private data class ColumnInfo(
        val cid: Long,
        val name: String,
        val type: String,
    )

    private suspend fun CacheDatabase.tableColumns(table: String): List<ColumnInfo> =
        useReaderConnection { transactor ->
            transactor.usePrepared("PRAGMA table_info($table)") { statement ->
                buildList {
                    while (statement.step()) {
                        add(
                            ColumnInfo(
                                cid = statement.getLong(0),
                                name = statement.getText(1),
                                type = statement.getText(2),
                            ),
                        )
                    }
                }.sortedBy { it.cid }
            }
        }

    private suspend fun CacheDatabase.tableExists(table: String): Boolean =
        useReaderConnection { transactor ->
            transactor.usePrepared("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = '$table'") { statement ->
                statement.step() && statement.getLong(0) == 1L
            }
        }

    private suspend fun CacheDatabase.userIndexNames(table: String): List<String> =
        useReaderConnection { transactor ->
            transactor.usePrepared("PRAGMA index_list($table)") { statement ->
                buildList {
                    while (statement.step()) {
                        val name = statement.getText(1)
                        if (!name.startsWith("sqlite_autoindex_")) {
                            add(name)
                        }
                    }
                }
            }
        }

    private suspend fun CacheDatabase.searchTextFor(statusId: String): String? =
        useReaderConnection { transactor ->
            transactor.usePrepared("SELECT text FROM DbStatusSearch WHERE statusId = ?") { statement ->
                statement.bindText(1, statusId)
                if (statement.step()) statement.getText(0) else null
            }
        }

    private suspend fun CacheDatabase.blobLengthAndFingerprint(
        table: String,
        keyColumn: String,
        keyValue: String,
    ): Pair<Long, Long> =
        useReaderConnection { transactor ->
            transactor.usePrepared("SELECT length(content), contentFingerprint FROM $table WHERE $keyColumn = ?") { statement ->
                statement.bindText(1, keyValue)
                assertTrue(statement.step(), "Expected row in $table for $keyColumn=$keyValue")
                statement.getLong(0) to statement.getLong(1)
            }
        }

    private fun createPost(
        accountType: AccountType,
        id: String,
        text: String,
    ): UiTimelineV2.Post =
        UiTimelineV2.Post(
            platformId = "Mastodon",
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = createUser(id = "author-$id", name = "Author $id"),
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
            accountType = accountType,
        )

    private fun createUser(
        id: String,
        name: String,
    ): UiProfile =
        createSampleUser().copy(
            key = MicroBlogKey(id = id, host = "example.social"),
            nameInternal = name.toUiPlainText(),
            handle = UiHandle(raw = id, host = "example.social"),
            avatar = null,
            banner = null,
            description = null,
            platformId = "Mastodon",
        )
}
