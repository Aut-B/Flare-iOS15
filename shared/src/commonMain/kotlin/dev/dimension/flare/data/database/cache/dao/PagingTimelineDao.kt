package dev.dimension.flare.data.database.cache.dao

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Delete
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RewriteQueriesToDropUnusedColumns
import androidx.room3.RoomRawQuery
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.room3.Upsert
import dev.dimension.flare.data.database.ReaderFirstPagingSourceDaoReturnTypeConverter
import dev.dimension.flare.data.database.cache.model.DbPagingKey
import dev.dimension.flare.data.database.cache.model.DbPagingTimeline
import dev.dimension.flare.data.database.cache.model.DbPagingTimelineWithStatus
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbStatusReference
import dev.dimension.flare.data.database.cache.model.DbStatusReferenceWithStatus
import dev.dimension.flare.data.database.cache.model.DbStatusSearch
import dev.dimension.flare.data.database.cache.model.DbStatusWithReference
import dev.dimension.flare.data.database.cache.model.DbStatusWithUser
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationReference
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationReferenceWithStatus
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationType
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.coroutines.flow.Flow

internal data class DbTimelinePageIdentity(
    val statusId: String,
    val sortId: Long,
    val messageRenderHash: Int?,
    val contentRevision: Long,
    val timelineId: String = statusId,
)

internal data class DbPagingTimelineVersion(
    val pagingKey: String,
    val statusId: String,
    val sortId: Long,
    val messageRenderHash: Int?,
    val semanticReferenceSignature: Long,
    val presentationReferenceSignature: Long,
    val contentRevision: Long,
    val _id: String,
)

internal data class DbTimelineRootRow(
    @Embedded
    val timeline: DbPagingTimeline,
    @Embedded(prefix = "status_")
    val status: DbStatus,
)

private const val QUERY_BATCH_SIZE = 500
private const val TIMELINE_WITH_STATUS_QUERY =
    "SELECT " +
        "DbPagingTimeline.pagingKey AS pagingKey, " +
        "DbPagingTimeline.statusId AS statusId, " +
        "DbPagingTimeline.sortId AS sortId, " +
        "DbPagingTimeline.isGap AS isGap, " +
        "DbPagingTimeline.messageRenderHash AS messageRenderHash, " +
        "DbPagingTimeline.semanticReferenceSignature AS semanticReferenceSignature, " +
        "DbPagingTimeline.presentationReferenceSignature AS presentationReferenceSignature, " +
        "DbPagingTimeline.contentRevision AS contentRevision, " +
        "DbPagingTimeline.notificationKey AS notificationKey, " +
        "DbPagingTimeline.messageUserKey AS messageUserKey, " +
        "DbPagingTimeline._id AS _id, " +
        "DbPagingTimeline.message AS message, " +
        "DbPagingTimeline.replyPreview AS replyPreview, " +
        "DbStatus.id AS status_id, " +
        "DbStatus.statusKey AS status_statusKey, " +
        "DbStatus.accountType AS status_accountType, " +
        "DbStatus.contentFingerprint AS status_contentFingerprint, " +
        "DbStatus.renderHash AS status_renderHash, " +
        "DbStatus.authorUserKey AS status_authorUserKey, " +
        "DbStatus.hasMultiUser AS status_hasMultiUser, " +
        "DbStatus.content AS status_content " +
        "FROM DbPagingTimeline " +
        "INNER JOIN DbStatus ON DbStatus.id = DbPagingTimeline.statusId "

private fun DbStatus.withTranslations(translationsByStatusId: Map<String, List<DbTranslation>>) =
    DbStatusWithUser(
        data = this,
        translations = translationsByStatusId[id].orEmpty(),
    )

internal suspend fun PagingTimelineDao.getTimelinePageInCurrentTransaction(
    pagingKey: String,
    offset: Int,
    limit: Int,
): List<DbPagingTimelineWithStatus> = hydrateTimelineRows(pagingKey, getTimelineRootRows(pagingKey, offset, limit))

internal suspend fun PagingTimelineDao.getTimelineItemsInCurrentTransaction(
    pagingKey: String,
    timelineIds: List<String>,
): List<DbPagingTimelineWithStatus> {
    val roots =
        timelineIds
            .chunked(QUERY_BATCH_SIZE)
            .flatMap { getTimelineRootRowsByIds(it) }
            .associateBy { it.timeline._id }
    val orderedRoots =
        timelineIds.map { id ->
            roots.getValue(id).also { check(it.timeline.pagingKey == pagingKey) }
        }
    return hydrateTimelineRows(pagingKey, orderedRoots)
}

internal suspend fun PagingTimelineDao.hydrateTimelineRows(
    pagingKey: String,
    roots: List<DbTimelineRootRow>,
): List<DbPagingTimelineWithStatus> {
    if (roots.isEmpty()) {
        return emptyList()
    }
    val rootIds = roots.map { it.status.id }.distinct()
    val statusById = LinkedHashMap<String, DbStatus>(roots.size * 4)
    roots.forEach { root ->
        statusById[root.status.id] = root.status
    }

    val semanticReferences = ArrayList<DbStatusReference>()
    val presentationReferences = ArrayList<DbTimelineItemPresentationReference>()
    var batchStart = 0
    while (batchStart < rootIds.size) {
        val batchEnd = minOf(batchStart + QUERY_BATCH_SIZE, rootIds.size)
        val batch = rootIds.subList(batchStart, batchEnd)
        semanticReferences += getPageStatusReferences(batch)
        batchStart = batchEnd
    }
    roots.map { it.timeline._id }.chunked(QUERY_BATCH_SIZE).forEach { batch ->
        presentationReferences += getPagePresentationReferences(pagingKey, batch)
    }

    val parentIds =
        presentationReferences
            .filter { it.presentationType == DbTimelineItemPresentationType.InlineParent }
            .map { it.referenceStatusId }
            .distinct()
            .filterNot { it in statusById }
    parentIds.chunked(QUERY_BATCH_SIZE).forEach { batch ->
        semanticReferences += getPageStatusReferences(batch)
    }

    val referencedStatusIds = LinkedHashSet<String>(semanticReferences.size + presentationReferences.size)
    semanticReferences.forEach { reference ->
        if (reference.referenceStatusId !in statusById) {
            referencedStatusIds += reference.referenceStatusId
        }
    }
    presentationReferences.forEach { reference ->
        if (reference.referenceStatusId !in statusById) {
            referencedStatusIds += reference.referenceStatusId
        }
    }
    val referencedIds = referencedStatusIds.toList()
    batchStart = 0
    while (batchStart < referencedIds.size) {
        val batchEnd = minOf(batchStart + QUERY_BATCH_SIZE, referencedIds.size)
        getPageStatuses(referencedIds.subList(batchStart, batchEnd)).forEach { status ->
            statusById[status.id] = status
        }
        batchStart = batchEnd
    }

    val translationsByStatusId = HashMap<String, MutableList<DbTranslation>>()
    val allStatusIds = statusById.keys.toList()
    batchStart = 0
    while (batchStart < allStatusIds.size) {
        val batchEnd = minOf(batchStart + QUERY_BATCH_SIZE, allStatusIds.size)
        getPageTranslations(allStatusIds.subList(batchStart, batchEnd)).forEach { translation ->
            translationsByStatusId.getOrPut(translation.entityKey, ::ArrayList) += translation
        }
        batchStart = batchEnd
    }

    val hydratedStatusById = HashMap<String, DbStatusWithUser>(statusById.size)
    statusById.forEach { (statusId, status) ->
        hydratedStatusById[statusId] = status.withTranslations(translationsByStatusId)
    }
    val semanticByRoot = HashMap<String, MutableList<DbStatusReference>>()
    semanticReferences.forEach { reference ->
        semanticByRoot.getOrPut(reference.statusId, ::ArrayList) += reference
    }
    val presentationByRoot = HashMap<String, MutableList<DbTimelineItemPresentationReference>>()
    presentationReferences.forEach { reference ->
        presentationByRoot.getOrPut(reference.timelineId, ::ArrayList) += reference
    }

    return ArrayList<DbPagingTimelineWithStatus>(roots.size).also { result ->
        roots.forEach { root ->
            val rootStatusId = root.status.id
            val semantic = semanticByRoot[rootStatusId].orEmpty()
            val hydratedSemantic = ArrayList<DbStatusReferenceWithStatus>(semantic.size)
            semantic.forEach { reference ->
                hydratedSemantic +=
                    DbStatusReferenceWithStatus(
                        reference = reference,
                        status = hydratedStatusById[reference.referenceStatusId],
                    )
            }
            val presentation = presentationByRoot[root.timeline._id].orEmpty()
            val hydratedPresentation = ArrayList<DbTimelineItemPresentationReferenceWithStatus>(presentation.size)
            presentation.forEach { reference ->
                hydratedPresentation +=
                    DbTimelineItemPresentationReferenceWithStatus(
                        reference = reference,
                        status =
                            hydratedStatusById[reference.referenceStatusId]?.let { status ->
                                DbStatusWithReference(
                                    status = status,
                                    references =
                                        semanticByRoot[reference.referenceStatusId].orEmpty().map { nested ->
                                            DbStatusReferenceWithStatus(nested, hydratedStatusById[nested.referenceStatusId])
                                        },
                                )
                            },
                    )
            }
            result +=
                DbPagingTimelineWithStatus(
                    timeline = root.timeline,
                    status =
                        DbStatusWithReference(
                            status = hydratedStatusById.getValue(rootStatusId),
                            references = hydratedSemantic,
                        ),
                    presentationReferences = hydratedPresentation,
                )
        }
    }
}

internal suspend fun PagingTimelineDao.getHydratedItemInCurrentTransaction(
    pagingKey: String,
    accountType: DbAccountType,
): DbPagingTimelineWithStatus? {
    val root = getTimelineRootRow(pagingKey, accountType) ?: return null
    return hydrateTimelineRows(pagingKey, listOf(root)).firstOrNull()
}

internal data class DbTimelineRootMeta(
    val timelineId: String,
    val statusId: String,
    val sortId: Long,
    val isGap: Boolean,
    val messageRenderHash: Int?,
    val semanticReferenceSignature: Long,
    val presentationReferenceSignature: Long,
    val contentRevision: Long,
)

@Dao
@DaoReturnTypeConverters(ReaderFirstPagingSourceDaoReturnTypeConverter::class)
internal interface PagingTimelineDao {
    @Transaction
    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey AND DbStatus.accountType = :accountType " +
            "ORDER BY DbPagingTimeline.sortId",
    )
    fun getPagingSource(
        pagingKey: String,
        accountType: DbAccountType,
    ): PagingSource<Int, DbPagingTimelineWithStatus>

    @Transaction
    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "ORDER BY DbPagingTimeline.sortId",
    )
    fun getPagingSource(pagingKey: String): PagingSource<Int, DbPagingTimelineWithStatus>

    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "ORDER BY DbPagingTimeline.sortId, DbPagingTimeline._id " +
            "LIMIT :limit OFFSET :offset",
    )
    suspend fun getTimelineRootRows(
        pagingKey: String,
        offset: Int,
        limit: Int,
    ): List<DbTimelineRootRow>

    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "AND DbPagingTimeline.sortId >= :afterSortId " +
            "AND (DbPagingTimeline.sortId > :afterSortId OR DbPagingTimeline._id > :afterTimelineId) " +
            "ORDER BY DbPagingTimeline.sortId, DbPagingTimeline._id " +
            "LIMIT :limit",
    )
    suspend fun getTimelineRootRowsAfter(
        pagingKey: String,
        afterSortId: Long,
        afterTimelineId: String,
        limit: Int,
    ): List<DbTimelineRootRow>

    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "AND DbStatus.accountType = :accountType " +
            "LIMIT 1",
    )
    suspend fun getTimelineRootRow(
        pagingKey: String,
        accountType: DbAccountType,
    ): DbTimelineRootRow?

    @Query(
        "SELECT " +
            "DbPagingTimeline._id AS timelineId, " +
            "DbPagingTimeline.statusId AS statusId, " +
            "DbPagingTimeline.sortId AS sortId, " +
            "DbPagingTimeline.isGap AS isGap, " +
            "DbPagingTimeline.messageRenderHash AS messageRenderHash, " +
            "DbPagingTimeline.semanticReferenceSignature AS semanticReferenceSignature, " +
            "DbPagingTimeline.presentationReferenceSignature AS presentationReferenceSignature, " +
            "DbPagingTimeline.contentRevision AS contentRevision " +
            "FROM DbPagingTimeline " +
            "INNER JOIN DbStatus ON DbStatus.id = DbPagingTimeline.statusId " +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "AND DbStatus.accountType = :accountType " +
            "LIMIT 1",
    )
    suspend fun getTimelineRootMeta(
        pagingKey: String,
        accountType: DbAccountType,
    ): DbTimelineRootMeta?

    // An additional pagingKey predicate can make SQLite scan the whole timeline instead of seeking its primary keys.
    @Query(TIMELINE_WITH_STATUS_QUERY + "WHERE DbPagingTimeline._id IN (:timelineIds)")
    suspend fun getTimelineRootRowsByIds(timelineIds: List<String>): List<DbTimelineRootRow>

    @Query(
        "SELECT * FROM status_reference " +
            "WHERE statusId IN (:statusIds) " +
            "ORDER BY statusId, referenceOrder, referenceType, referenceStatusId",
    )
    suspend fun getPageStatusReferences(statusIds: List<String>): List<DbStatusReference>

    @Query(
        "SELECT * FROM timeline_item_presentation_reference " +
            "WHERE pagingKey = :pagingKey AND timelineId IN (:timelineIds) " +
            "ORDER BY timelineId, referenceOrder, presentationType, referenceStatusId",
    )
    suspend fun getPagePresentationReferences(
        pagingKey: String,
        timelineIds: List<String>,
    ): List<DbTimelineItemPresentationReference>

    @Query("SELECT * FROM DbStatus WHERE id IN (:ids)")
    suspend fun getPageStatuses(ids: List<String>): List<DbStatus>

    @Query(
        "SELECT * FROM DbTranslation " +
            "WHERE entityType = :entityType AND entityKey IN (:entityKeys)",
    )
    suspend fun getPageTranslations(
        entityKeys: List<String>,
        entityType: TranslationEntityType = TranslationEntityType.Status,
    ): List<DbTranslation>

    @Transaction
    suspend fun getTimelinePage(
        pagingKey: String,
        offset: Int,
        limit: Int,
    ): List<DbPagingTimelineWithStatus> = getTimelinePageInCurrentTransaction(pagingKey, offset, limit)

    @Query(
        "SELECT " +
            "DbPagingTimeline.statusId AS statusId, " +
            "DbPagingTimeline._id AS timelineId, " +
            "DbPagingTimeline.sortId AS sortId, " +
            "DbPagingTimeline.messageRenderHash AS messageRenderHash, " +
            "DbPagingTimeline.contentRevision AS contentRevision " +
            "FROM DbPagingTimeline " +
            "INNER JOIN DbStatus ON DbStatus.id = DbPagingTimeline.statusId " +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "ORDER BY DbPagingTimeline.sortId, DbPagingTimeline._id " +
            "LIMIT :limit OFFSET :offset",
    )
    suspend fun getTimelinePageIdentities(
        pagingKey: String,
        offset: Int,
        limit: Int,
    ): List<DbTimelinePageIdentity>

    @Query(
        "SELECT " +
            "DbPagingTimeline.statusId AS statusId, " +
            "DbPagingTimeline._id AS timelineId, " +
            "DbPagingTimeline.sortId AS sortId, " +
            "DbPagingTimeline.messageRenderHash AS messageRenderHash, " +
            "DbPagingTimeline.contentRevision AS contentRevision " +
            "FROM DbPagingTimeline " +
            "INNER JOIN DbStatus ON DbStatus.id = DbPagingTimeline.statusId " +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "AND DbPagingTimeline.sortId >= :afterSortId " +
            "AND (DbPagingTimeline.sortId > :afterSortId OR DbPagingTimeline._id > :afterTimelineId) " +
            "ORDER BY DbPagingTimeline.sortId, DbPagingTimeline._id " +
            "LIMIT :limit",
    )
    suspend fun getTimelinePageIdentitiesAfter(
        pagingKey: String,
        afterSortId: Long,
        afterTimelineId: String,
        limit: Int,
    ): List<DbTimelinePageIdentity>

    @Query("SELECT revision FROM DbTimelineRevision WHERE pagingKey = :pagingKey")
    suspend fun getTimelineRevision(pagingKey: String): Long?

    @Query(
        "SELECT COUNT(*) FROM DbPagingTimeline " +
            "INNER JOIN DbStatus ON DbStatus.id = DbPagingTimeline.statusId " +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "AND DbPagingTimeline.sortId <= (" +
            "SELECT anchor.sortId FROM DbPagingTimeline AS anchor " +
            "INNER JOIN DbStatus AS status ON status.id = anchor.statusId " +
            "WHERE anchor.pagingKey = :pagingKey AND anchor._id = :timelineId) " +
            "AND (" +
            "DbPagingTimeline.sortId < (" +
            "SELECT anchor.sortId FROM DbPagingTimeline AS anchor " +
            "INNER JOIN DbStatus AS status ON status.id = anchor.statusId " +
            "WHERE anchor.pagingKey = :pagingKey AND anchor._id = :timelineId) " +
            "OR DbPagingTimeline._id <= :timelineId)",
    )
    suspend fun getTimelineSizeThrough(
        pagingKey: String,
        timelineId: String,
    ): Int

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        "SELECT DbStatus.* FROM DbStatus " +
            "INNER JOIN DbStatusSearch ON DbStatusSearch.statusId = DbStatus.id " +
            "WHERE DbStatusSearch.text LIKE :query",
    )
    fun searchHistoryPagingSource(query: String): PagingSource<Int, DbStatusWithReference>

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        "SELECT DbStatus.* FROM DbStatus " +
            "INNER JOIN DbStatusSearch ON DbStatusSearch.statusId = DbStatus.id " +
            "WHERE DbStatusSearch.text LIKE :query ESCAPE '\\' " +
            "LIMIT :limit",
    )
    suspend fun searchCachedStatuses(
        query: String,
        limit: Int,
    ): List<DbStatusWithReference>

    suspend fun searchCachedStatusesLike(
        likePattern: String,
        limit: Int,
    ): List<DbStatusWithReference> = searchCachedStatuses(query = likePattern, limit = limit)

    @Transaction
    @RewriteQueriesToDropUnusedColumns
    @Query(
        "SELECT DbStatus.* FROM DbStatus " +
            "INNER JOIN DbStatusSearch ON DbStatusSearch.statusId = DbStatus.id " +
            "WHERE DbStatusSearch.text LIKE :likePattern ESCAPE '\\' " +
            "ORDER BY DbStatusSearch.rowid " +
            "LIMIT :limit OFFSET :offset",
    )
    suspend fun searchCachedStatusesLikePage(
        likePattern: String,
        offset: Int,
        limit: Int,
    ): List<DbStatusWithReference>

    @Transaction
    @RawQuery(observedEntities = [DbStatus::class, DbStatusSearch::class])
    suspend fun searchCachedStatusesRaw(query: RoomRawQuery): List<DbStatusWithReference>

    suspend fun searchCachedStatusesFts(
        ftsPhrase: String,
        likePattern: String,
        limit: Int,
    ): List<DbStatusWithReference> =
        searchCachedStatusesRaw(
            RoomRawQuery(
                sql =
                    "SELECT DbStatus.* " +
                        "FROM DbStatusSearchFts " +
                        "INNER JOIN DbStatusSearch ON DbStatusSearch.rowid = DbStatusSearchFts.rowid " +
                        "INNER JOIN DbStatus ON DbStatus.id = DbStatusSearch.statusId " +
                        "WHERE DbStatusSearchFts MATCH ? " +
                        "AND DbStatusSearch.text LIKE ? ESCAPE '\\' " +
                        "ORDER BY DbStatusSearchFts.rowid " +
                        "LIMIT ?",
                onBindStatement = { statement ->
                    statement.bindText(1, ftsPhrase)
                    statement.bindText(2, likePattern)
                    statement.bindLong(3, limit.toLong())
                },
            ),
        )

    suspend fun searchCachedStatusesFtsPage(
        ftsPhrase: String,
        likePattern: String,
        offset: Int,
        limit: Int,
    ): List<DbStatusWithReference> =
        searchCachedStatusesRaw(
            RoomRawQuery(
                sql =
                    "SELECT DbStatus.* " +
                        "FROM DbStatusSearchFts " +
                        "INNER JOIN DbStatusSearch ON DbStatusSearch.rowid = DbStatusSearchFts.rowid " +
                        "INNER JOIN DbStatus ON DbStatus.id = DbStatusSearch.statusId " +
                        "WHERE DbStatusSearchFts MATCH ? " +
                        "AND DbStatusSearch.text LIKE ? ESCAPE '\\' " +
                        "ORDER BY DbStatusSearchFts.rowid " +
                        "LIMIT ? OFFSET ?",
                onBindStatement = { statement ->
                    statement.bindText(1, ftsPhrase)
                    statement.bindText(2, likePattern)
                    statement.bindLong(3, limit.toLong())
                    statement.bindLong(4, offset.toLong())
                },
            ),
        )

    @Transaction
    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "AND DbStatus.accountType = :accountType " +
            "LIMIT 1",
    )
    fun get(
        pagingKey: String,
        accountType: DbAccountType,
    ): Flow<DbPagingTimelineWithStatus?>

    @Transaction
    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "AND DbStatus.accountType = :accountType " +
            "LIMIT 1",
    )
    suspend fun getSync(
        pagingKey: String,
        accountType: DbAccountType,
    ): DbPagingTimelineWithStatus?

    @Transaction
    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "ORDER BY DbPagingTimeline.sortId DESC",
    )
    fun getStatusHistoryPagingSource(pagingKey: String): PagingSource<Int, DbPagingTimelineWithStatus>

    @Transaction
    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbPagingTimeline.pagingKey = :pagingKey " +
            "ORDER BY DbPagingTimeline.sortId DESC " +
            "LIMIT :limit",
    )
    suspend fun getStatusHistoryPage(
        pagingKey: String,
        limit: Int,
    ): List<DbPagingTimelineWithStatus>

    @Upsert
    suspend fun insertAll(timeline: List<DbPagingTimeline>)

    @Insert
    suspend fun insertNew(timeline: List<DbPagingTimeline>)

    @Update
    suspend fun updateExisting(timeline: List<DbPagingTimeline>)

    @Upsert
    suspend fun insertPresentationReferences(items: List<DbTimelineItemPresentationReference>)

    @Insert
    suspend fun insertNewPresentationReferences(items: List<DbTimelineItemPresentationReference>)

    @Update
    suspend fun updateExistingPresentationReferences(items: List<DbTimelineItemPresentationReference>)

    @Delete
    suspend fun deletePresentationReferences(items: List<DbTimelineItemPresentationReference>)

    @Query(
        "DELETE FROM timeline_item_presentation_reference " +
            "WHERE pagingKey = :pagingKey AND timelineId IN (:timelineIds)",
    )
    suspend fun deletePresentationReferences(
        pagingKey: String,
        timelineIds: List<String>,
    )

    @Query(
        "SELECT * FROM timeline_item_presentation_reference " +
            "WHERE pagingKey = :pagingKey AND timelineId IN (:timelineIds)",
    )
    suspend fun getPresentationReferences(
        pagingKey: String,
        timelineIds: List<String>,
    ): List<DbTimelineItemPresentationReference>

    @Query("DELETE FROM timeline_item_presentation_reference WHERE pagingKey = :pagingKey")
    suspend fun deletePresentationReferences(pagingKey: String)

    @Query(
        "DELETE FROM timeline_item_presentation_reference " +
            "WHERE referenceStatusId IN (SELECT id FROM DbStatus WHERE accountType = :accountType) " +
            "OR EXISTS (SELECT 1 FROM DbPagingTimeline INNER JOIN DbStatus ON DbStatus.id = DbPagingTimeline.statusId " +
            "WHERE DbStatus.accountType = :accountType " +
            "AND DbPagingTimeline._id = timeline_item_presentation_reference.timelineId " +
            "AND DbPagingTimeline.pagingKey = timeline_item_presentation_reference.pagingKey)",
    )
    suspend fun deletePresentationReferencesByAccountType(accountType: DbAccountType)

    @Query(
        "SELECT * FROM DbPagingTimeline " +
            "WHERE pagingKey = :pagingKey AND statusId IN (:statusIds)",
    )
    suspend fun getByPagingKeyAndStatusIds(
        pagingKey: String,
        statusIds: List<String>,
    ): List<DbPagingTimeline>

    @Query(
        "SELECT pagingKey, statusId, sortId, messageRenderHash, semanticReferenceSignature, " +
            "presentationReferenceSignature, contentRevision, _id FROM DbPagingTimeline " +
            "WHERE pagingKey = :pagingKey AND statusId IN (:statusIds)",
    )
    suspend fun getVersionsByPagingKeyAndStatusIds(
        pagingKey: String,
        statusIds: List<String>,
    ): List<DbPagingTimelineVersion>

    @Query(
        "SELECT * FROM DbPagingTimeline " +
            "WHERE pagingKey = :pagingKey ORDER BY sortId",
    )
    suspend fun getByPagingKey(pagingKey: String): List<DbPagingTimeline>

    @Query("SELECT _id FROM DbPagingTimeline WHERE pagingKey = :pagingKey")
    suspend fun getIdsByPagingKey(pagingKey: String): List<String>

    @Query("DELETE FROM DbPagingTimeline WHERE _id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query(
        "SELECT statusId FROM DbPagingTimeline " +
            "WHERE pagingKey = :pagingKey AND statusId IN (:statusIds) " +
            "UNION " +
            "SELECT presentation.referenceStatusId FROM timeline_item_presentation_reference AS presentation " +
            "INNER JOIN DbPagingTimeline AS timeline " +
            "ON timeline.pagingKey = presentation.pagingKey AND timeline._id = presentation.timelineId " +
            "WHERE timeline.pagingKey = :pagingKey " +
            "AND presentation.presentationType = 'InlineParent' " +
            "AND presentation.referenceStatusId IN (:statusIds)",
    )
    suspend fun getExistingStatusOrInlineParentIdsChunk(
        pagingKey: String,
        statusIds: List<String>,
    ): List<String>

    // :statusIds appears twice in the UNION query, so cap each chunk at 400 (802 bind params < 999 limit).
    suspend fun getExistingStatusOrInlineParentIds(
        pagingKey: String,
        statusIds: List<String>,
    ): List<String> =
        when {
            statusIds.isEmpty() -> emptyList()
            statusIds.size <= DUAL_IN_CHUNK_SIZE -> getExistingStatusOrInlineParentIdsChunk(pagingKey, statusIds)
            else ->
                statusIds
                    .chunked(DUAL_IN_CHUNK_SIZE)
                    .flatMap { chunk -> getExistingStatusOrInlineParentIdsChunk(pagingKey, chunk) }
                    .distinct()
        }

    @Query(
        "SELECT t.pagingKey, t._id FROM DbPagingTimeline AS t " +
            "INNER JOIN DbStatus AS s ON s.id = t.statusId " +
            "WHERE s.accountType = :accountType AND s.authorUserKey = :userKey " +
            "UNION " +
            "SELECT t.pagingKey, t._id FROM DbPagingTimeline AS t " +
            "INNER JOIN DbStatus AS s ON s.id = t.statusId " +
            "WHERE s.accountType = :accountType AND t.messageUserKey = :userKey " +
            "UNION " +
            "SELECT t.pagingKey, t._id FROM DbStatus AS ref " +
            "INNER JOIN status_reference AS sr ON sr.referenceStatusId = ref.id " +
            "INNER JOIN DbPagingTimeline AS t ON t.statusId = sr.statusId " +
            "INNER JOIN DbStatus AS root ON root.id = t.statusId " +
            "WHERE ref.accountType = :accountType AND ref.authorUserKey = :userKey " +
            "AND root.accountType = :accountType " +
            "UNION " +
            "SELECT t.pagingKey, t._id FROM DbStatus AS ref " +
            "INNER JOIN timeline_item_presentation_reference AS p ON p.referenceStatusId = ref.id " +
            "INNER JOIN DbPagingTimeline AS t ON t.pagingKey = p.pagingKey AND t._id = p.timelineId " +
            "INNER JOIN DbStatus AS root ON root.id = t.statusId " +
            "WHERE ref.accountType = :accountType AND ref.authorUserKey = :userKey " +
            "AND root.accountType = :accountType " +
            "UNION " +
            "SELECT t.pagingKey, t._id FROM DbStatus AS ref " +
            "INNER JOIN status_reference AS nested ON nested.referenceStatusId = ref.id " +
            "INNER JOIN timeline_item_presentation_reference AS p " +
            "ON p.referenceStatusId = nested.statusId AND p.presentationType = 'InlineParent' " +
            "INNER JOIN DbPagingTimeline AS t ON t.pagingKey = p.pagingKey AND t._id = p.timelineId " +
            "INNER JOIN DbStatus AS root ON root.id = t.statusId " +
            "WHERE ref.accountType = :accountType AND ref.authorUserKey = :userKey " +
            "AND root.accountType = :accountType",
    )
    suspend fun findTimelineIdsByUserCandidate(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    ): List<DbTimelineRowKey>

    @Transaction
    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbStatus.accountType = :accountType " +
            "AND DbStatus.hasMultiUser = 1 " +
            "AND (:afterId IS NULL OR DbPagingTimeline._id > :afterId) " +
            "ORDER BY DbPagingTimeline._id " +
            "LIMIT :limit",
    )
    suspend fun getMultiUserByAccountTypeWithStatus(
        accountType: DbAccountType,
        afterId: String?,
        limit: Int,
    ): List<DbPagingTimelineWithStatus>

    @Query(
        "SELECT statusId FROM DbPagingTimeline WHERE pagingKey = :pagingKey " +
            "UNION " +
            "SELECT presentation.referenceStatusId FROM timeline_item_presentation_reference AS presentation " +
            "INNER JOIN DbPagingTimeline AS timeline " +
            "ON timeline.pagingKey = presentation.pagingKey AND timeline._id = presentation.timelineId " +
            "WHERE timeline.pagingKey = :pagingKey AND presentation.presentationType = 'InlineParent'",
    )
    suspend fun getStatusIdsWithInlineParents(pagingKey: String): List<String>

    @Query("SELECT MIN(sortId) FROM DbPagingTimeline WHERE pagingKey = :pagingKey")
    suspend fun getMinSortId(pagingKey: String): Long?

    @Query("SELECT MAX(sortId) FROM DbPagingTimeline WHERE pagingKey = :pagingKey AND (:before IS NULL OR sortId < :before)")
    suspend fun getPreviousSortId(
        pagingKey: String,
        before: Long?,
    ): Long?

    @Query("SELECT * FROM DbPagingTimeline WHERE pagingKey = :pagingKey AND _id = :id LIMIT 1")
    suspend fun getRow(
        pagingKey: String,
        id: String,
    ): DbPagingTimeline?

    @Query(
        "SELECT * FROM DbPagingTimeline WHERE pagingKey = :pagingKey AND sortId > " +
            "(SELECT sortId FROM DbPagingTimeline WHERE pagingKey = :pagingKey AND _id = :id) ORDER BY sortId LIMIT 1",
    )
    suspend fun getRowAfter(
        pagingKey: String,
        id: String,
    ): DbPagingTimeline?

    @Query("SELECT * FROM DbPagingTimeline WHERE pagingKey = :pagingKey AND isGap = 0 ORDER BY sortId LIMIT 1")
    suspend fun getFirstRow(pagingKey: String): DbPagingTimeline?

    @Query("SELECT pagingKey FROM DbPagingKey WHERE accountKeys != '[]'")
    suspend fun getAccountTimelineKeys(): List<String>

    @Query("SELECT accountKeys FROM DbPagingKey WHERE pagingKey = :pagingKey")
    suspend fun getAccountKeys(pagingKey: String): String?

    @Query("DELETE FROM DbStatusSearch WHERE statusId IN (SELECT statusId FROM DbPagingTimeline WHERE pagingKey = :pagingKey AND isGap = 1)")
    suspend fun deleteGapSearch(pagingKey: String)

    @Query("DELETE FROM DbStatus WHERE id IN (SELECT statusId FROM DbPagingTimeline WHERE pagingKey = :pagingKey AND isGap = 1)")
    suspend fun deleteGapStatuses(pagingKey: String)

    @Transaction
    suspend fun deleteGaps(pagingKey: String) {
        deleteGapSearch(pagingKey)
        deleteGapStatuses(pagingKey)
    }

    @Transaction
    suspend fun clearHomeTimeline(pagingKey: String) {
        deleteGaps(pagingKey)
        deletePresentationReferences(pagingKey)
        delete(pagingKey)
        deletePagingKey(pagingKey)
    }

    @Transaction
    @Query(
        TIMELINE_WITH_STATUS_QUERY +
            "WHERE DbStatus.accountType = :accountType " +
            "AND (:afterId IS NULL OR DbPagingTimeline._id > :afterId) " +
            "ORDER BY DbPagingTimeline._id " +
            "LIMIT :limit",
    )
    suspend fun getByAccountTypeWithStatus(
        accountType: DbAccountType,
        afterId: String?,
        limit: Int,
    ): List<DbPagingTimelineWithStatus>

    @Delete
    suspend fun delete(timeline: List<DbPagingTimeline>)

    @Query(
        "DELETE FROM DbPagingTimeline WHERE pagingKey = :pagingKey " +
            "AND EXISTS(" +
            "SELECT 1 FROM DbStatus " +
            "WHERE DbStatus.id = DbPagingTimeline.statusId " +
            "AND DbStatus.accountType = :accountType" +
            ")",
    )
    suspend fun delete(
        pagingKey: String,
        accountType: DbAccountType,
    )

    suspend fun delete(
        pagingKey: String,
        accountKey: MicroBlogKey,
    ) {
        delete(pagingKey, AccountType.Specific(accountKey))
    }

    /**
     * Should be used to delete a specific paging timeline by its key.
     */
    @Query("DELETE FROM DbPagingTimeline WHERE pagingKey = :pagingKey")
    suspend fun delete(pagingKey: String)

    @Query(
        "DELETE FROM DbPagingTimeline " +
            "WHERE EXISTS(" +
            "SELECT 1 FROM DbStatus " +
            "WHERE DbStatus.id = DbPagingTimeline.statusId " +
            "AND DbStatus.accountType = :accountType" +
            ")",
    )
    suspend fun deleteByAccountType(accountType: DbAccountType)

    @Query(
        "DELETE FROM DbPagingTimeline " +
            "WHERE statusId = :statusId " +
            "AND EXISTS(" +
            "SELECT 1 FROM DbStatus " +
            "WHERE DbStatus.id = DbPagingTimeline.statusId " +
            "AND DbStatus.accountType = :accountType" +
            ")",
    )
    suspend fun deleteStatus(
        accountType: DbAccountType,
        statusId: String,
    )

    @Query(
        "SELECT EXISTS(" +
            "SELECT 1 FROM DbPagingTimeline " +
            "WHERE pagingKey = :paging_key " +
            "AND EXISTS(" +
            "SELECT 1 FROM DbStatus " +
            "WHERE DbStatus.id = DbPagingTimeline.statusId " +
            "AND DbStatus.accountType = :accountType" +
            ")" +
            ")",
    )
    suspend fun existsPaging(
        accountType: DbAccountType,
        paging_key: String,
    ): Boolean

    suspend fun existsPaging(
        account_key: MicroBlogKey,
        paging_key: String,
    ): Boolean =
        existsPaging(
            accountType = AccountType.Specific(account_key),
            paging_key = paging_key,
        )

    @Query(
        "SELECT DISTINCT DbPagingTimeline.pagingKey FROM DbPagingTimeline " +
            "INNER JOIN DbStatus ON DbStatus.id = DbPagingTimeline.statusId " +
            "WHERE DbStatus.accountType = :accountType",
    )
    suspend fun getPagingKeysByAccountType(accountType: DbAccountType): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM DbPagingTimeline WHERE pagingKey = :pagingKey AND isGap = 0)")
    suspend fun anyNonGapPaging(pagingKey: String): Boolean

    @Query("DELETE FROM DbPagingTimeline")
    suspend fun clear()

    @Query("SELECT EXISTS(SELECT 1 FROM DbPagingTimeline WHERE pagingKey = :pagingKey)")
    suspend fun anyPaging(pagingKey: String): Boolean

    @Query("SELECT * FROM DbPagingKey WHERE pagingKey = :pagingKey LIMIT 1")
    suspend fun getPagingKey(pagingKey: String): DbPagingKey?

    // Continuations can contain buffered mixed-source posts; only append needs to materialize them.
    @Query(
        "SELECT pagingKey, NULL AS nextKey, prevKey, generation, revision, sourceHeads, accountKeys FROM DbPagingKey WHERE pagingKey = :pagingKey",
    )
    suspend fun getPagingKeyMetadata(pagingKey: String): DbPagingKey?

    @Query("SELECT nextKey FROM DbPagingKey WHERE pagingKey = :pagingKey")
    suspend fun getNextKey(pagingKey: String): String?

    @Query(
        "UPDATE DbPagingKey SET nextKey = CASE WHEN :keepNextKey THEN nextKey ELSE :nextKey END, " +
            "prevKey = :prevKey, revision = revision + 1, sourceHeads = :sourceHeads, accountKeys = :accountKeys WHERE pagingKey = :pagingKey",
    )
    suspend fun updatePage(
        pagingKey: String,
        nextKey: String?,
        keepNextKey: Boolean,
        prevKey: String?,
        sourceHeads: String,
        accountKeys: String,
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPagingKey(pagingKey: DbPagingKey)

    @Query("DELETE FROM DbPagingKey WHERE pagingKey = :pagingKey")
    suspend fun deletePagingKey(pagingKey: String)

    @Query("UPDATE DbPagingKey SET nextKey = :nextKey, revision = revision + 1 WHERE pagingKey = :pagingKey")
    suspend fun updatePagingKeyNextKey(
        pagingKey: String,
        nextKey: String?,
    )

    @Query("UPDATE DbPagingKey SET prevKey = :prevKey, revision = revision + 1 WHERE pagingKey = :pagingKey")
    suspend fun updatePagingKeyPrevKey(
        pagingKey: String,
        prevKey: String,
    )
}

internal data class DbTimelineRowKey(
    val pagingKey: String,
    val _id: String,
)

private const val DUAL_IN_CHUNK_SIZE = 400
