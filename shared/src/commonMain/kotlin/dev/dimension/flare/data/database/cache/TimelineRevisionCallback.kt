@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package dev.dimension.flare.data.database.cache

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.async.executeSQL
import androidx.sqlite.async.prepare
import androidx.sqlite.async.step
import kotlin.concurrent.atomics.AtomicReference

internal object TimelineRevisionCallback : RoomDatabase.Callback() {
    private val fts5Available = AtomicReference<Boolean?>(null)

    fun isFts5Available(): Boolean = fts5Available.load() == true

    override suspend fun onOpen(connection: SQLiteConnection) {
        val fts5Enabled = resolveFts5Availability(connection)
        val state = readInstallState(connection)
        if (!state.timelineTriggersUpToDate) {
            LEGACY_TRIGGER_NAMES.forEach { legacyName ->
                connection.executeSQL("DROP TRIGGER IF EXISTS $legacyName")
            }
            TRIGGERS.forEach { (_, sql) ->
                connection.executeSQL(sql)
            }
        }
        if (fts5Enabled) {
            ensureFts5Search(connection, state)
        }
    }

    private suspend fun resolveFts5Availability(connection: SQLiteConnection): Boolean {
        fts5Available.load()?.let { return it }
        val available =
            connection.prepare("SELECT sqlite_compileoption_used('ENABLE_FTS5')").use { statement ->
                statement.step() && statement.getLong(0) == 1L
            }
        fts5Available.store(available)
        return available
    }

    private suspend fun readInstallState(connection: SQLiteConnection): InstallState =
        connection.prepare(CHECK_INSTALL_STATE_SQL).use { statement ->
            if (!statement.step()) {
                InstallState(
                    timelineTriggersUpToDate = false,
                    statusFtsTableExists = false,
                    userFtsTableExists = false,
                    statusFtsTriggersUpToDate = false,
                    userFtsTriggersUpToDate = false,
                )
            } else {
                InstallState(
                    timelineTriggersUpToDate = statement.getLong(0) == 1L,
                    statusFtsTableExists = statement.getLong(1) == 1L,
                    userFtsTableExists = statement.getLong(2) == 1L,
                    statusFtsTriggersUpToDate = statement.getLong(3) == 1L,
                    userFtsTriggersUpToDate = statement.getLong(4) == 1L,
                )
            }
        }

    private suspend fun ensureFts5Search(
        connection: SQLiteConnection,
        state: InstallState,
    ) {
        if (!state.statusFtsTableExists || !state.statusFtsTriggersUpToDate) {
            connection.executeSQL(CREATE_STATUS_SEARCH_FTS_SQL)
            connection.executeSQL(REBUILD_STATUS_SEARCH_FTS_SQL)
            STATUS_SEARCH_FTS_TRIGGERS.forEach { (_, sql) ->
                connection.executeSQL(sql)
            }
        }
        if (!state.userFtsTableExists || !state.userFtsTriggersUpToDate) {
            connection.executeSQL(CREATE_USER_SEARCH_FTS_SQL)
            connection.executeSQL(REBUILD_USER_SEARCH_FTS_SQL)
            USER_SEARCH_FTS_TRIGGERS.forEach { (_, sql) ->
                connection.executeSQL(sql)
            }
        }
    }

    private data class InstallState(
        val timelineTriggersUpToDate: Boolean,
        val statusFtsTableExists: Boolean,
        val userFtsTableExists: Boolean,
        val statusFtsTriggersUpToDate: Boolean,
        val userFtsTriggersUpToDate: Boolean,
    )

    private const val STATUS_SEARCH_FTS_TABLE = "DbStatusSearchFts"
    private const val USER_SEARCH_FTS_TABLE = "DbUserSearchFts"

    private val CREATE_STATUS_SEARCH_FTS_SQL =
        """
        CREATE VIRTUAL TABLE IF NOT EXISTS $STATUS_SEARCH_FTS_TABLE USING fts5(
            text,
            content='DbStatusSearch',
            content_rowid='rowid',
            tokenize='trigram'
        )
        """.trimIndent()

    private const val REBUILD_STATUS_SEARCH_FTS_SQL =
        "INSERT INTO $STATUS_SEARCH_FTS_TABLE($STATUS_SEARCH_FTS_TABLE) VALUES('rebuild')"

    private val STATUS_SEARCH_FTS_TRIGGERS =
        listOf(
            "status_search_fts_insert_v1" to
                """
                CREATE TRIGGER IF NOT EXISTS status_search_fts_insert_v1
                AFTER INSERT ON DbStatusSearch
                BEGIN
                    INSERT INTO $STATUS_SEARCH_FTS_TABLE(rowid, text)
                    VALUES (NEW.rowid, NEW.text);
                END
                """.trimIndent(),
            "status_search_fts_delete_v1" to
                """
                CREATE TRIGGER IF NOT EXISTS status_search_fts_delete_v1
                AFTER DELETE ON DbStatusSearch
                BEGIN
                    INSERT INTO $STATUS_SEARCH_FTS_TABLE($STATUS_SEARCH_FTS_TABLE, rowid, text)
                    VALUES ('delete', OLD.rowid, OLD.text);
                END
                """.trimIndent(),
            "status_search_fts_update_v1" to
                """
                CREATE TRIGGER IF NOT EXISTS status_search_fts_update_v1
                AFTER UPDATE ON DbStatusSearch
                WHEN OLD.text IS NOT NEW.text
                BEGIN
                    INSERT INTO $STATUS_SEARCH_FTS_TABLE($STATUS_SEARCH_FTS_TABLE, rowid, text)
                    VALUES ('delete', OLD.rowid, OLD.text);
                    INSERT INTO $STATUS_SEARCH_FTS_TABLE(rowid, text)
                    VALUES (NEW.rowid, NEW.text);
                END
                """.trimIndent(),
        )

    private val CREATE_USER_SEARCH_FTS_SQL =
        """
        CREATE VIRTUAL TABLE IF NOT EXISTS $USER_SEARCH_FTS_TABLE USING fts5(
            name,
            canonicalHandle,
            content='DbUser',
            content_rowid='rowid',
            tokenize='trigram'
        )
        """.trimIndent()

    private const val REBUILD_USER_SEARCH_FTS_SQL =
        "INSERT INTO $USER_SEARCH_FTS_TABLE($USER_SEARCH_FTS_TABLE) VALUES('rebuild')"

    private val USER_SEARCH_FTS_TRIGGERS =
        listOf(
            "user_search_fts_insert_v1" to
                """
                CREATE TRIGGER IF NOT EXISTS user_search_fts_insert_v1
                AFTER INSERT ON DbUser
                BEGIN
                    INSERT INTO $USER_SEARCH_FTS_TABLE(rowid, name, canonicalHandle)
                    VALUES (NEW.rowid, NEW.name, NEW.canonicalHandle);
                END
                """.trimIndent(),
            "user_search_fts_delete_v1" to
                """
                CREATE TRIGGER IF NOT EXISTS user_search_fts_delete_v1
                AFTER DELETE ON DbUser
                BEGIN
                    INSERT INTO $USER_SEARCH_FTS_TABLE($USER_SEARCH_FTS_TABLE, rowid, name, canonicalHandle)
                    VALUES ('delete', OLD.rowid, OLD.name, OLD.canonicalHandle);
                END
                """.trimIndent(),
            "user_search_fts_update_v1" to
                """
                CREATE TRIGGER IF NOT EXISTS user_search_fts_update_v1
                AFTER UPDATE ON DbUser
                WHEN OLD.name IS NOT NEW.name OR OLD.canonicalHandle IS NOT NEW.canonicalHandle
                BEGIN
                    INSERT INTO $USER_SEARCH_FTS_TABLE($USER_SEARCH_FTS_TABLE, rowid, name, canonicalHandle)
                    VALUES ('delete', OLD.rowid, OLD.name, OLD.canonicalHandle);
                    INSERT INTO $USER_SEARCH_FTS_TABLE(rowid, name, canonicalHandle)
                    VALUES (NEW.rowid, NEW.name, NEW.canonicalHandle);
                END
                """.trimIndent(),
        )

    private val TRIGGERS =
        listOf(
            contentTrigger("timeline_status_insert_revision", "INSERT", "DbStatus", "NEW.id"),
            contentTrigger("timeline_status_delete_revision", "DELETE", "DbStatus", "OLD.id"),
            contentTrigger(
                name = "timeline_status_update_revision",
                event = "UPDATE OF contentFingerprint, renderHash",
                table = "DbStatus",
                contentId = "NEW.id",
                condition =
                    "WHEN OLD.contentFingerprint IS NOT NEW.contentFingerprint " +
                        "OR OLD.renderHash IS NOT NEW.renderHash",
            ),
            contentTrigger(
                "timeline_translation_insert_revision",
                "INSERT",
                "DbTranslation",
                "NEW.entityKey",
                "WHEN NEW.entityType = 'Status'",
            ),
            contentTrigger(
                "timeline_translation_delete_revision",
                "DELETE",
                "DbTranslation",
                "OLD.entityKey",
                "WHEN OLD.entityType = 'Status'",
            ),
            contentTrigger(
                name = "timeline_translation_update_revision",
                event = "UPDATE",
                table = "DbTranslation",
                contentId = "NEW.entityKey",
                condition =
                    "WHEN NEW.entityType = 'Status' AND (OLD.status IS NOT NEW.status " +
                        "OR OLD.displayMode IS NOT NEW.displayMode " +
                        "OR OLD.payload IS NOT NEW.payload " +
                        "OR OLD.statusReason IS NOT NEW.statusReason " +
                        "OR OLD.sourceHash IS NOT NEW.sourceHash " +
                        "OR OLD.targetLanguage IS NOT NEW.targetLanguage)",
            ),
            referenceTrigger(
                "timeline_semantic_reference_insert_revision",
                "INSERT",
                "status_reference",
                statusAndParentTimelines("NEW.statusId"),
            ),
            referenceTrigger(
                "timeline_semantic_reference_delete_revision",
                "DELETE",
                "status_reference",
                statusAndParentTimelines("OLD.statusId"),
            ),
            referenceTrigger(
                "timeline_semantic_reference_update_revision",
                "UPDATE",
                "status_reference",
                "(${statusAndParentTimelines("OLD.statusId")}) OR (${statusAndParentTimelines("NEW.statusId")})",
            ),
            referenceTrigger(
                "timeline_presentation_reference_delete_revision",
                "DELETE",
                "timeline_item_presentation_reference",
                "pagingKey = OLD.pagingKey AND _id = OLD.timelineId",
            ),
            referenceTrigger(
                "timeline_presentation_reference_update_revision",
                "UPDATE",
                "timeline_item_presentation_reference",
                "(pagingKey = OLD.pagingKey AND _id = OLD.timelineId) " +
                    "OR (pagingKey = NEW.pagingKey AND _id = NEW.timelineId)",
            ),
            pagingRevisionTrigger(
                "timeline_paging_insert_revision",
                "INSERT",
                "NEW.pagingKey",
            ),
            pagingRevisionUpdateTrigger("timeline_paging_update_revision"),
            pagingRevisionTrigger(
                "timeline_paging_delete_revision",
                "DELETE",
                "OLD.pagingKey",
            ),
        )

    private const val TRIGGER_VERSION_SUFFIX = "_v3"

    private val PREVIOUS_TRIGGER_BASE_NAMES =
        listOf(
            "timeline_status_insert_revision",
            "timeline_status_delete_revision",
            "timeline_status_update_revision",
            "timeline_translation_insert_revision",
            "timeline_translation_delete_revision",
            "timeline_translation_update_revision",
            "timeline_semantic_reference_insert_revision",
            "timeline_semantic_reference_delete_revision",
            "timeline_semantic_reference_update_revision",
            "timeline_presentation_reference_delete_revision",
            "timeline_presentation_reference_update_revision",
        )

    private val LEGACY_TRIGGER_NAMES =
        PREVIOUS_TRIGGER_BASE_NAMES.flatMap { name -> listOf(name, "${name}_v2") }

    // Trigger existence is checked by versioned name (*_v3) to avoid running DDL statements on every open.
    // When modifying any trigger definition in TRIGGERS, bump TRIGGER_VERSION_SUFFIX (e.g. _v4) and include the
    // previous versioned names in LEGACY_TRIGGER_NAMES.
    private val CHECK_INSTALL_STATE_SQL =
        buildString {
            val currentNames = TRIGGERS.joinToString(", ") { (name, _) -> "'$name$TRIGGER_VERSION_SUFFIX'" }
            val legacyNames = LEGACY_TRIGGER_NAMES.joinToString(", ") { name -> "'$name'" }
            val statusFtsTriggerNames = STATUS_SEARCH_FTS_TRIGGERS.joinToString(", ") { (name, _) -> "'$name'" }
            val userFtsTriggerNames = USER_SEARCH_FTS_TRIGGERS.joinToString(", ") { (name, _) -> "'$name'" }
            append("SELECT ")
            append("(SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name IN (")
            append(currentNames)
            append(")) = ")
            append(TRIGGERS.size)
            append(" AND NOT EXISTS (SELECT 1 FROM sqlite_master WHERE type = 'trigger' AND name IN (")
            append(legacyNames)
            append(")), ")
            append("EXISTS (SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = '")
            append(STATUS_SEARCH_FTS_TABLE)
            append("'), ")
            append("EXISTS (SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = '")
            append(USER_SEARCH_FTS_TABLE)
            append("'), ")
            append("(SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name IN (")
            append(statusFtsTriggerNames)
            append(")) = ")
            append(STATUS_SEARCH_FTS_TRIGGERS.size)
            append(", ")
            append("(SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name IN (")
            append(userFtsTriggerNames)
            append(")) = ")
            append(USER_SEARCH_FTS_TRIGGERS.size)
        }

    private fun contentTrigger(
        name: String,
        event: String,
        table: String,
        contentId: String,
        condition: String = "",
    ): Pair<String, String> =
        name to
            """
            CREATE TRIGGER IF NOT EXISTS $name$TRIGGER_VERSION_SUFFIX
            AFTER $event ON $table
            $condition
            BEGIN
                ${contentRevisionUpdate(contentId)}
            END
            """.trimIndent()

    private fun contentRevisionUpdate(contentId: String): String =
        """
        UPDATE DbPagingTimeline
        SET contentRevision = contentRevision + 1
        WHERE _id IN (
            SELECT timeline._id
            FROM DbPagingTimeline AS timeline
            WHERE timeline.statusId = $contentId
            UNION
            SELECT timeline._id
            FROM DbPagingTimeline AS timeline
            INNER JOIN status_reference AS semantic
                ON semantic.statusId = timeline.statusId
            WHERE semantic.referenceStatusId = $contentId
            UNION
            SELECT presentation.timelineId
            FROM timeline_item_presentation_reference AS presentation
            WHERE presentation.referenceStatusId = $contentId
            UNION
            SELECT parent.timelineId
            FROM timeline_item_presentation_reference AS parent
            INNER JOIN status_reference AS nested
                ON nested.statusId = parent.referenceStatusId
            WHERE nested.referenceStatusId = $contentId
                AND parent.presentationType = 'InlineParent'
        );
        """.trimIndent()

    private fun referenceTrigger(
        name: String,
        event: String,
        table: String,
        condition: String,
    ): Pair<String, String> =
        name to
            """
            CREATE TRIGGER IF NOT EXISTS $name$TRIGGER_VERSION_SUFFIX
            AFTER $event ON $table
            BEGIN
                UPDATE DbPagingTimeline
                SET contentRevision = contentRevision + 1
                WHERE $condition;
            END
            """.trimIndent()

    private fun pagingRevisionTrigger(
        name: String,
        event: String,
        pagingKeyExpr: String,
    ): Pair<String, String> =
        name to
            """
            CREATE TRIGGER IF NOT EXISTS $name$TRIGGER_VERSION_SUFFIX
            AFTER $event ON DbPagingTimeline
            BEGIN
                INSERT INTO DbTimelineRevision(pagingKey, revision) VALUES ($pagingKeyExpr, 1)
                ON CONFLICT(pagingKey) DO UPDATE SET revision = revision + 1;
            END
            """.trimIndent()

    private fun pagingRevisionUpdateTrigger(name: String): Pair<String, String> =
        name to
            """
            CREATE TRIGGER IF NOT EXISTS $name$TRIGGER_VERSION_SUFFIX
            AFTER UPDATE ON DbPagingTimeline
            WHEN OLD.pagingKey IS NOT NEW.pagingKey
                OR OLD.sortId IS NOT NEW.sortId
                OR OLD.statusId IS NOT NEW.statusId
                OR OLD.messageRenderHash IS NOT NEW.messageRenderHash
                OR OLD.contentRevision IS NOT NEW.contentRevision
                OR OLD.isGap IS NOT NEW.isGap
                OR OLD.message IS NOT NEW.message
                OR OLD.replyPreview IS NOT NEW.replyPreview
            BEGIN
                INSERT INTO DbTimelineRevision(pagingKey, revision) VALUES (NEW.pagingKey, 1)
                ON CONFLICT(pagingKey) DO UPDATE SET revision = revision + 1;
                INSERT INTO DbTimelineRevision(pagingKey, revision)
                SELECT OLD.pagingKey, 1
                WHERE OLD.pagingKey IS NOT NEW.pagingKey
                ON CONFLICT(pagingKey) DO UPDATE SET revision = revision + 1;
            END
            """.trimIndent()

    private fun statusAndParentTimelines(statusId: String): String =
        """
        statusId = $statusId OR _id IN (
            SELECT parent.timelineId
            FROM timeline_item_presentation_reference AS parent
            WHERE parent.referenceStatusId = $statusId
                AND parent.presentationType = 'InlineParent'
        )
        """.trimIndent()
}
