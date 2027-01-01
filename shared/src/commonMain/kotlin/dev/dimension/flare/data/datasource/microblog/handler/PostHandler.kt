package dev.dimension.flare.data.datasource.microblog.handler

import androidx.room3.withReadTransaction
import dev.dimension.flare.common.Cacheable
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.dao.DbStatusVersion
import dev.dimension.flare.data.database.cache.dao.DbTimelineRootMeta
import dev.dimension.flare.data.database.cache.dao.DbTranslationVersion
import dev.dimension.flare.data.database.cache.dao.getHydratedItemInCurrentTransaction
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingTimelineWithStatus
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbStatusReference
import dev.dimension.flare.data.database.cache.model.DbStatusReferenceWithStatus
import dev.dimension.flare.data.database.cache.model.DbStatusWithReference
import dev.dimension.flare.data.database.cache.model.DbStatusWithUser
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationReference
import dev.dimension.flare.data.database.cache.model.DbTimelineItemPresentationType
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.TranslationDisplayOptions
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.data.database.cache.model.preTranslationStatuses
import dev.dimension.flare.data.datasource.microblog.loader.PostLoader
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.repository.tryRun
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.data.translation.TranslationSettingsSupport
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public class PostHandler(
    public val accountType: AccountType,
    public val loader: PostLoader,
) {
    private val database: CacheDatabase by koinInject()
    private val coroutineScope: CoroutineScope by koinInject()
    private val appDataStore: AppDataStore by koinInject()
    private val preTranslationService: PreTranslationService by koinInject()

    private val translationDisplayFlow by lazy {
        TranslationSettingsSupport.displayOptionsFlow(appDataStore)
    }

    public fun post(
        postKey: MicroBlogKey,
        translationDisplay: PostTranslationDisplay = PostTranslationDisplay.UserSettings,
    ): Cacheable<UiTimelineV2> {
        val pagingKey = "post_only_$postKey"
        return Cacheable(
            fetchSource = {
                val result = loader.status(postKey)
                val item =
                    TimelinePagingMapper.toDb(
                        result,
                        pagingKey,
                    )
                database.connect {
                    saveToDatabase(database, listOf(item))
                }
                preTranslationService.enqueueStatuses(
                    item.preTranslationStatuses().distinctBy { it.id },
                    allowLongText = true,
                )
            },
            cacheSource = {
                val dbAccountType = accountType as DbAccountType
                combine(
                    observePostSnapshot(
                        pagingKey = pagingKey,
                        postKey = postKey,
                        dbAccountType = dbAccountType,
                    ),
                    translationDisplay.optionsFlow(translationDisplayFlow),
                ) { snapshot, translationDisplayOptions ->
                    when (snapshot) {
                        is PostSnapshot.Timeline -> {
                            TimelinePagingMapper.toUi(
                                item = snapshot.item,
                                pagingKey = pagingKey,
                                translationDisplayOptions = translationDisplayOptions,
                            )
                        }

                        is PostSnapshot.Status -> {
                            TimelinePagingMapper.toUi(
                                item = snapshot.item,
                                pagingKey = pagingKey,
                                translationDisplayOptions = translationDisplayOptions,
                            )
                        }

                        null -> {
                            null
                        }
                    }
                }.filterNotNull()
                    .distinctUntilChanged()
            },
        )
    }

    private fun observePostSnapshot(
        pagingKey: String,
        postKey: MicroBlogKey,
        dbAccountType: DbAccountType,
    ): Flow<PostSnapshot?> =
        flow {
            var cachedFingerprint: PostCacheFingerprint? = null
            var cachedSnapshot: PostSnapshot? = null
            var initialized = false

            suspend fun loadInitialSnapshot(): PostSnapshot? =
                database.withReadTransaction {
                    val timelineItem =
                        database.pagingTimelineDao().getHydratedItemInCurrentTransaction(pagingKey, dbAccountType)
                    val snapshot =
                        timelineItem?.let(PostSnapshot::Timeline)
                            ?: hydrateStatusWithReferencesInCurrentTransaction(postKey, dbAccountType)?.let(PostSnapshot::Status)
                    cachedFingerprint =
                        when (snapshot) {
                            is PostSnapshot.Timeline -> snapshot.item.toFingerprint()
                            is PostSnapshot.Status -> snapshot.item.toFingerprint()
                            null -> PostCacheFingerprint.Empty
                        }
                    cachedSnapshot = snapshot
                    initialized = true
                    snapshot
                }

            suspend fun loadIfChanged(): PostSnapshot? =
                database.withReadTransaction {
                    if (!initialized) {
                        return@withReadTransaction loadInitialSnapshot()
                    }
                    val fingerprint = readPostFingerprint(pagingKey, postKey, dbAccountType)
                    if (fingerprint == cachedFingerprint) {
                        return@withReadTransaction cachedSnapshot
                    }
                    val snapshot =
                        when {
                            fingerprint.timelineMeta != null -> {
                                database
                                    .pagingTimelineDao()
                                    .getHydratedItemInCurrentTransaction(pagingKey, dbAccountType)
                                    ?.let(PostSnapshot::Timeline)
                            }

                            fingerprint.statusVersions.isNotEmpty() -> {
                                hydrateStatusWithReferencesInCurrentTransaction(postKey, dbAccountType)?.let(PostSnapshot::Status)
                            }

                            else -> {
                                null
                            }
                        }
                    cachedFingerprint =
                        when (snapshot) {
                            is PostSnapshot.Timeline -> snapshot.item.toFingerprint()
                            is PostSnapshot.Status -> snapshot.item.toFingerprint()
                            null -> PostCacheFingerprint.Empty
                        }
                    cachedSnapshot = snapshot
                    snapshot
                }

            emit(loadInitialSnapshot())
            emitAll(
                database.invalidationTracker
                    .createFlow(
                        "DbPagingTimeline",
                        "DbStatus",
                        "status_reference",
                        "timeline_item_presentation_reference",
                        "DbTranslation",
                        emitInitialState = true,
                    ).conflate()
                    .map { loadIfChanged() },
            )
        }.distinctUntilChanged()

    private suspend fun hydrateStatusWithReferencesInCurrentTransaction(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    ): DbStatusWithReference? {
        val root = database.statusDao().getSync(statusKey, accountType) ?: return null
        val pagingDao = database.pagingTimelineDao()
        val references = pagingDao.getPageStatusReferences(listOf(root.id))
        val statusById = HashMap<String, DbStatus>(references.size + 1)
        statusById[root.id] = root
        val referencedIds = references.map { it.referenceStatusId }.distinct().filterNot { it in statusById }
        referencedIds.chunked(POST_QUERY_BATCH_SIZE).forEach { batch ->
            pagingDao.getPageStatuses(batch).forEach { status ->
                statusById[status.id] = status
            }
        }
        val translationsByStatusId = HashMap<String, MutableList<DbTranslation>>()
        statusById.keys.toList().chunked(POST_QUERY_BATCH_SIZE).forEach { batch ->
            pagingDao.getPageTranslations(batch).forEach { translation ->
                translationsByStatusId.getOrPut(translation.entityKey, ::ArrayList) += translation
            }
        }
        return DbStatusWithReference(
            status = DbStatusWithUser(data = root, translations = translationsByStatusId[root.id].orEmpty()),
            references =
                references.map { reference ->
                    DbStatusReferenceWithStatus(
                        reference = reference,
                        status =
                            statusById[reference.referenceStatusId]?.let { status ->
                                DbStatusWithUser(data = status, translations = translationsByStatusId[status.id].orEmpty())
                            },
                    )
                },
        )
    }

    private suspend fun readPostFingerprint(
        pagingKey: String,
        postKey: MicroBlogKey,
        accountType: DbAccountType,
    ): PostCacheFingerprint {
        val pagingDao = database.pagingTimelineDao()
        val statusDao = database.statusDao()
        val translationDao = database.translationDao()
        val timelineMeta = pagingDao.getTimelineRootMeta(pagingKey, accountType)
        if (timelineMeta != null) {
            val rootStatusId = timelineMeta.statusId
            val rawSemanticRefs = ArrayList(pagingDao.getPageStatusReferences(listOf(rootStatusId)))
            val presentationRefs =
                pagingDao
                    .getPagePresentationReferences(pagingKey, listOf(timelineMeta.timelineId))
                    .sortedWith(PRESENTATION_REFERENCE_ORDER)
            val initialStatusIds =
                buildSet {
                    add(rootStatusId)
                    rawSemanticRefs.forEach { add(it.referenceStatusId) }
                    presentationRefs.forEach { add(it.referenceStatusId) }
                }
            val statusVersionById = LinkedHashMap<String, DbStatusVersion>(initialStatusIds.size)
            initialStatusIds
                .toList()
                .chunked(POST_QUERY_BATCH_SIZE)
                .flatMap { statusDao.getVersions(it) }
                .forEach { version -> statusVersionById[version.id] = version }
            val parentIds =
                presentationRefs
                    .filter { it.presentationType == DbTimelineItemPresentationType.InlineParent }
                    .map { it.referenceStatusId }
                    .distinct()
                    .filter { it != rootStatusId && it in statusVersionById }
            val nestedStatusIds = LinkedHashSet<String>()
            val queriedStatusIds = initialStatusIds.toMutableSet()
            parentIds.chunked(POST_QUERY_BATCH_SIZE).forEach { batch ->
                pagingDao.getPageStatusReferences(batch).forEach { reference ->
                    rawSemanticRefs += reference
                    if (queriedStatusIds.add(reference.referenceStatusId)) {
                        nestedStatusIds += reference.referenceStatusId
                    }
                }
            }
            if (nestedStatusIds.isNotEmpty()) {
                nestedStatusIds
                    .toList()
                    .chunked(POST_QUERY_BATCH_SIZE)
                    .flatMap { statusDao.getVersions(it) }
                    .forEach { version -> statusVersionById[version.id] = version }
            }
            val statusVersions = statusVersionById.values.sortedBy { it.id }
            val existingStatusIds = statusVersions.map { it.id }
            val translations =
                existingStatusIds
                    .chunked(POST_QUERY_BATCH_SIZE)
                    .flatMap { translationDao.getVersionsByEntityKeys(TranslationEntityType.Status, it) }
                    .sortedBy { it.id }
            return PostCacheFingerprint(
                timelineMeta = timelineMeta,
                statusVersions = statusVersions,
                statusReferences = rawSemanticRefs.normalizeStatusReferences(),
                presentationReferences = presentationRefs,
                translations = translations,
            )
        }

        val rootVersion = statusDao.getVersionByKey(postKey, accountType) ?: return PostCacheFingerprint.Empty
        val semanticRefs = pagingDao.getPageStatusReferences(listOf(rootVersion.id)).normalizeStatusReferences()
        val allStatusIds =
            buildSet {
                add(rootVersion.id)
                semanticRefs.forEach { add(it.referenceStatusId) }
            }.toList()
        val statusVersions =
            allStatusIds
                .chunked(POST_QUERY_BATCH_SIZE)
                .flatMap { statusDao.getVersions(it) }
                .sortedBy { it.id }
        val existingStatusIds = statusVersions.map { it.id }
        val translations =
            existingStatusIds
                .chunked(POST_QUERY_BATCH_SIZE)
                .flatMap { translationDao.getVersionsByEntityKeys(TranslationEntityType.Status, it) }
                .sortedBy { it.id }
        return PostCacheFingerprint(
            timelineMeta = null,
            statusVersions = statusVersions,
            statusReferences = semanticRefs,
            presentationReferences = emptyList(),
            translations = translations,
        )
    }

    public fun delete(postKey: MicroBlogKey): Job =
        coroutineScope.launch {
            tryRun {
                loader.deleteStatus(postKey)
            }.onSuccess {
                database.connect {
                    val dbAccountType = accountType as DbAccountType
                    database.pagingTimelineDao().deleteStatus(
                        accountType = dbAccountType,
                        statusId = DbStatus.createId(dbAccountType, postKey),
                    )
                    database.statusDao().delete(
                        statusKey = postKey,
                        accountType = dbAccountType,
                    )
                    database.statusReferenceDao().delete(DbStatus.createId(dbAccountType, postKey))
                }
            }
        }

    /** 置顶 / 取消置顶自己的帖子（微博）。 */
    public fun pin(
        postKey: MicroBlogKey,
        pinned: Boolean,
    ): Job =
        coroutineScope.launch {
            tryRun {
                loader.pinStatus(postKey, pinned)
            }
        }

    /** 修改已发帖子的可见范围（微博）。 */
    public fun updateVisibility(
        postKey: MicroBlogKey,
        visibility: UiTimelineV2.Post.Visibility,
    ): Job =
        coroutineScope.launch {
            tryRun {
                loader.updateStatusVisibility(postKey, visibility)
            }
        }

    /**
     * 与 [pin] 相同，但把异常抛给调用方。
     *
     * 右上角菜单需要「成功/失败」的即时反馈：`tryRun` 会把微博返回的
     * 「操作频繁」「没有权限」之类的原因吞掉，用户点完只能干瞪眼。
     */
    public suspend fun pinStatus(
        postKey: MicroBlogKey,
        pinned: Boolean,
    ) {
        loader.pinStatus(postKey, pinned)
    }

    /** 与 [updateVisibility] 相同，但把异常抛给调用方。 */
    public suspend fun updateStatusVisibility(
        postKey: MicroBlogKey,
        visibility: UiTimelineV2.Post.Visibility,
    ) {
        loader.updateStatusVisibility(postKey, visibility)
    }

    /** 取可编辑的纯文本正文，用来预填编辑框。异常抛给调用方。 */
    public suspend fun editableContent(postKey: MicroBlogKey): String = loader.editableContent(postKey)

    /**
     * 编辑已发布的帖子正文，成功后就地刷新本地缓存。
     *
     * 不刷新的话，改完切回列表看到的还是旧正文 —— 正文存在 `status` 表里，
     * 所有时间线都是 join 这张表，所以重新存一遍这条就能让各处同时变新。
     */
    public suspend fun editStatus(
        postKey: MicroBlogKey,
        content: String,
    ) {
        loader.editStatus(postKey, content)
        runCatching {
            val result = loader.status(postKey)
            database.connect {
                val item = TimelinePagingMapper.toDb(result, "post_only_$postKey")
                saveToDatabase(database, listOf(item))
            }
        }
    }
}

@HiddenFromObjC
public enum class PostTranslationDisplay {
    UserSettings,
    Original,
}

private sealed interface PostSnapshot {
    data class Timeline(
        val item: DbPagingTimelineWithStatus,
    ) : PostSnapshot

    data class Status(
        val item: DbStatusWithReference,
    ) : PostSnapshot
}

private data class PostCacheFingerprint(
    val timelineMeta: DbTimelineRootMeta?,
    val statusVersions: List<DbStatusVersion>,
    val statusReferences: List<DbStatusReference>,
    val presentationReferences: List<DbTimelineItemPresentationReference>,
    val translations: List<DbTranslationVersion>,
) {
    companion object {
        val Empty = PostCacheFingerprint(null, emptyList(), emptyList(), emptyList(), emptyList())
    }
}

private fun DbPagingTimelineWithStatus.toFingerprint(): PostCacheFingerprint {
    val statusMap = LinkedHashMap<String, DbStatusWithUser>()
    fun record(status: DbStatusWithUser?) {
        if (status != null) statusMap[status.data.id] = status
    }
    record(DbStatusWithUser(statusData, statusTranslations))
    references.forEach { record(it.status) }
    presentationReferences.forEach { presentation ->
        presentation.status?.let { nested ->
            record(nested.status)
            nested.references.forEach { record(it.status) }
        }
    }
    val semanticRefs =
        buildList {
            references.forEach { add(it.reference) }
            presentationReferences.forEach { presentation ->
                if (presentation.reference.presentationType == DbTimelineItemPresentationType.InlineParent) {
                    presentation.status?.references?.forEach { add(it.reference) }
                }
            }
        }.normalizeStatusReferences()
    return PostCacheFingerprint(
        timelineMeta =
            DbTimelineRootMeta(
                timelineId = timeline._id,
                statusId = timeline.statusId,
                sortId = timeline.sortId,
                isGap = timeline.isGap,
                messageRenderHash = timeline.messageRenderHash,
                semanticReferenceSignature = timeline.semanticReferenceSignature,
                presentationReferenceSignature = timeline.presentationReferenceSignature,
                contentRevision = timeline.contentRevision,
            ),
        statusVersions = statusMap.values.toStatusVersions(),
        statusReferences = semanticRefs,
        presentationReferences = presentationReferences.map { it.reference }.sortedWith(PRESENTATION_REFERENCE_ORDER),
        translations = statusMap.values.toTranslationVersions(),
    )
}

private fun DbStatusWithReference.toFingerprint(): PostCacheFingerprint {
    val statusMap = LinkedHashMap<String, DbStatusWithUser>()
    statusMap[status.data.id] = status
    references.forEach { ref -> ref.status?.let { statusMap[it.data.id] = it } }
    return PostCacheFingerprint(
        timelineMeta = null,
        statusVersions = statusMap.values.toStatusVersions(),
        statusReferences = references.map { it.reference }.normalizeStatusReferences(),
        presentationReferences = emptyList(),
        translations = statusMap.values.toTranslationVersions(),
    )
}

private fun Collection<DbStatusWithUser>.toStatusVersions(): List<DbStatusVersion> =
    map { DbStatusVersion(it.data.id, it.data.contentFingerprint, it.data.renderHash) }
        .sortedBy { it.id }

private fun Collection<DbStatusWithUser>.toTranslationVersions(): List<DbTranslationVersion> =
    flatMap { it.translations }
        .filter { it.entityType == TranslationEntityType.Status }
        .distinctBy { it.id }
        .map { DbTranslationVersion(it.id, it.status, it.displayMode, it.sourceHash, it.statusReason, it.updatedAt) }
        .sortedBy { it.id }

private fun List<DbStatusReference>.normalizeStatusReferences(): List<DbStatusReference> =
    distinctBy { Triple(it.statusId, it.referenceType, it.referenceStatusId) }
        .sortedWith(STATUS_REFERENCE_ORDER)

private val STATUS_REFERENCE_ORDER =
    compareBy<DbStatusReference>(
        { it.statusId },
        { it.referenceOrder },
        { it.referenceType },
        { it.referenceStatusId },
    )

private val PRESENTATION_REFERENCE_ORDER =
    compareBy<DbTimelineItemPresentationReference>(
        { it.timelineId },
        { it.referenceOrder },
        { it.presentationType },
        { it.referenceStatusId },
    )

private const val POST_QUERY_BATCH_SIZE = 500

private fun PostTranslationDisplay.optionsFlow(userSettingsFlow: Flow<TranslationDisplayOptions>): Flow<TranslationDisplayOptions> =
    when (this) {
        PostTranslationDisplay.UserSettings -> {
            userSettingsFlow
        }

        PostTranslationDisplay.Original -> {
            flowOf(
                TranslationDisplayOptions(
                    translationEnabled = false,
                    autoDisplayEnabled = false,
                    providerCacheKey = "",
                ),
            )
        }
    }
