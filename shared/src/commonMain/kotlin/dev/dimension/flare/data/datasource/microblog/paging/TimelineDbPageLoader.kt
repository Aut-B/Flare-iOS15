package dev.dimension.flare.data.datasource.microblog.paging

import androidx.room3.withReadTransaction
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.dao.DbTimelinePageIdentity
import dev.dimension.flare.data.database.cache.dao.DbTimelineRootRow
import dev.dimension.flare.data.database.cache.dao.PagingTimelineDao
import dev.dimension.flare.data.database.cache.dao.getTimelineItemsInCurrentTransaction
import dev.dimension.flare.data.database.cache.dao.getTimelinePageInCurrentTransaction
import dev.dimension.flare.data.database.cache.dao.hydrateTimelineRows
import dev.dimension.flare.data.database.cache.model.DbPagingTimeline
import dev.dimension.flare.data.database.observeReaderFirstInvalidations
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.TimelineReadingPosition
import dev.dimension.flare.ui.model.UiProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 把同一次写库产生的一批失效合并成一个判断，避免重复整窗重建。 */
private const val invalidationCoalesceMillis: Long = 120L

internal const val MAX_INITIAL_RESTORE_LOAD_SIZE = 500

internal class TimelineDbPageCache {
    private val mutex = Mutex()
    private var snapshot = Snapshot()
    private val canonicalProfiles = HashMap<MicroBlogKey, UiProfile>()

    suspend fun hasCurrentWindowChanged(
        dao: PagingTimelineDao,
        pagingKey: String,
    ): Boolean =
        mutex.withLock {
            if (!snapshot.loaded) {
                return@withLock true
            }
            val currentRevision = dao.getTimelineRevision(pagingKey)
            if (currentRevision == snapshot.timelineRevision && (currentRevision != null || snapshot.size == 0)) {
                return@withLock false
            }
            val identities =
                dao.getTimelinePageIdentities(
                    pagingKey = pagingKey,
                    offset = 0,
                    limit = snapshot.size + 1,
                )
            val changed = !snapshot.matches(identities)
            if (!changed) {
                snapshot.updateTimelineRevision(currentRevision)
            }
            changed
        }

    suspend fun load(
        database: CacheDatabase,
        pagingKey: String,
        offset: Int,
        limit: Int,
        refreshKey: OffsetFromStartPagingKey.Refresh? = null,
    ): List<TimelinePageItem> =
        mutex.withLock {
            database.withReadTransaction {
                val dao = database.pagingTimelineDao()
                val timelineRevision = if (offset == 0) dao.getTimelineRevision(pagingKey) else null
                // Relocate only refreshes, in the same snapshot as the page read; cold starts keep their normal limit.
                val refreshLimit =
                    if (refreshKey?.anchorId != null) {
                        maxOf(
                            limit,
                            dao.getTimelineSizeThrough(pagingKey, refreshKey.anchorId) + limit - refreshKey.anchorPosition - 1,
                        )
                    } else {
                        limit
                    }
                loadPage(
                    dao = dao,
                    pagingKey = pagingKey,
                    offset = offset,
                    limit = refreshLimit,
                    timelineRevision = timelineRevision,
                ).items
            }
        }

    suspend fun loadInitialWithRestoreHint(
        database: CacheDatabase,
        pagingKey: String,
        defaultLimit: Int,
        restoreTarget: TimelineReadingPosition?,
    ): InitialPageLoad<TimelinePageItem> =
        mutex.withLock {
            database.withReadTransaction {
                val dao = database.pagingTimelineDao()
                val timelineRevision = dao.getTimelineRevision(pagingKey)
                val effectiveLimit =
                    resolveInitialLimit(
                        dao = dao,
                        pagingKey = pagingKey,
                        defaultLimit = defaultLimit,
                        restoreTarget = restoreTarget,
                    )
                loadPage(
                    dao = dao,
                    pagingKey = pagingKey,
                    offset = 0,
                    limit = effectiveLimit,
                    timelineRevision = timelineRevision,
                )
            }
        }

    private suspend fun loadPage(
        dao: PagingTimelineDao,
        pagingKey: String,
        offset: Int,
        limit: Int,
        timelineRevision: Long?,
    ): InitialPageLoad<TimelinePageItem> {
        if (offset == 0 && !snapshot.loaded) {
            return loadColdFirstPage(dao, pagingKey, limit, timelineRevision)
        }
        val cursor = snapshot.lastIdentity
        if (offset > 0 && snapshot.size == offset && cursor != null) {
            return loadSequentialAppend(dao, pagingKey, cursor, limit)
        }

        val identityRows =
            dao.getTimelinePageIdentities(
                pagingKey = pagingKey,
                offset = offset,
                limit = limit + 1,
            )
        val pageSize = minOf(limit, identityRows.size)
        val pageIdentities = ArrayList<DbTimelinePageIdentity>(pageSize)
        repeat(pageSize) { pageIdentities += identityRows[it] }
        if (pageIdentities.isEmpty()) {
            if (offset == 0) {
                snapshot.replace(emptyList(), emptyList(), identityRows.firstOrNull(), timelineRevision)
                canonicalProfiles.clear()
            }
            return InitialPageLoad(emptyList(), hasMore = false)
        }

        if (offset == 0) {
            val missing = pageIdentities.filter { snapshot[it] == null }
            val data =
                if (missing.size == pageIdentities.size) {
                    loadProjectedPage(dao, pagingKey, offset, limit, pageIdentities)
                } else {
                    // Batch scattered changes together so query count and shared references do not grow per range.
                    val fetched =
                        TimelinePagingMapper.toPageItems(
                            items = dao.getTimelineItemsInCurrentTransaction(pagingKey, missing.map { it.timelineId }),
                            identities = missing,
                            pagingKey = pagingKey,
                            canonicalProfiles = canonicalProfiles,
                        )
                    val newItems = fetched.iterator()
                    pageIdentities.mapTo(ArrayList(pageIdentities.size)) { identity ->
                        snapshot[identity] ?: newItems.next()
                    }
                }
            val retainedIdentities =
                if (data.size == pageIdentities.size) pageIdentities else pageIdentities.take(data.size)
            val nextIdentity = identityRows.getOrNull(data.size)
            snapshot.replace(
                identities = retainedIdentities,
                data = data,
                nextIdentity = nextIdentity,
                timelineRevision = timelineRevision,
            )
            TimelinePagingMapper.rebuildCanonicalProfiles(data, canonicalProfiles)
            return InitialPageLoad(data, hasMore = nextIdentity != null)
        }

        val data =
            loadProjectedPage(
                dao = dao,
                pagingKey = pagingKey,
                offset = offset,
                limit = limit,
                identities = pageIdentities,
            )
        val nextIdentity = identityRows.getOrNull(pageIdentities.size)
        if (snapshot.size == offset && data.size == pageIdentities.size) {
            snapshot.append(
                identities = pageIdentities,
                data = data,
                nextIdentity = nextIdentity,
            )
        }
        return InitialPageLoad(data, hasMore = nextIdentity != null)
    }

    private suspend fun loadColdFirstPage(
        dao: PagingTimelineDao,
        pagingKey: String,
        limit: Int,
        timelineRevision: Long?,
    ): InitialPageLoad<TimelinePageItem> {
        val roots = dao.getTimelineRootRows(pagingKey = pagingKey, offset = 0, limit = limit)
        if (roots.isEmpty()) {
            snapshot.replace(emptyList(), emptyList(), null, timelineRevision)
            canonicalProfiles.clear()
            return InitialPageLoad(emptyList(), hasMore = false)
        }
        val pageIdentities = roots.map { it.toPageIdentity() }
        val data =
            TimelinePagingMapper.toPageItems(
                items = dao.hydrateTimelineRows(pagingKey, roots),
                identities = pageIdentities,
                pagingKey = pagingKey,
                canonicalProfiles = canonicalProfiles,
            )
        val retainedIdentities =
            if (data.size == pageIdentities.size) pageIdentities else pageIdentities.take(data.size)
        val nextIdentity =
            if (roots.size < limit || retainedIdentities.isEmpty()) {
                null
            } else {
                val last = retainedIdentities.last()
                dao.getTimelinePageIdentitiesAfter(pagingKey, last.sortId, last.timelineId, 1).firstOrNull()
            }
        snapshot.replace(
            identities = retainedIdentities,
            data = data,
            nextIdentity = nextIdentity,
            timelineRevision = timelineRevision,
        )
        TimelinePagingMapper.rebuildCanonicalProfiles(data, canonicalProfiles)
        return InitialPageLoad(data, hasMore = nextIdentity != null)
    }

    private suspend fun loadSequentialAppend(
        dao: PagingTimelineDao,
        pagingKey: String,
        cursor: DbTimelinePageIdentity,
        limit: Int,
    ): InitialPageLoad<TimelinePageItem> {
        val roots =
            dao.getTimelineRootRowsAfter(
                pagingKey = pagingKey,
                afterSortId = cursor.sortId,
                afterTimelineId = cursor.timelineId,
                limit = limit,
            )
        if (roots.isEmpty()) {
            return InitialPageLoad(emptyList(), hasMore = false)
        }
        val pageIdentities = roots.map { it.toPageIdentity() }
        val data =
            TimelinePagingMapper.toPageItems(
                items = dao.hydrateTimelineRows(pagingKey, roots),
                identities = pageIdentities,
                pagingKey = pagingKey,
                canonicalProfiles = canonicalProfiles,
            )
        val nextIdentity =
            if (roots.size < limit || pageIdentities.isEmpty()) {
                null
            } else {
                val last = pageIdentities.last()
                dao.getTimelinePageIdentitiesAfter(pagingKey, last.sortId, last.timelineId, 1).firstOrNull()
            }
        if (data.size == pageIdentities.size) {
            snapshot.append(
                identities = pageIdentities,
                data = data,
                nextIdentity = nextIdentity,
            )
        }
        return InitialPageLoad(data, hasMore = nextIdentity != null)
    }

    private suspend fun resolveInitialLimit(
        dao: PagingTimelineDao,
        pagingKey: String,
        defaultLimit: Int,
        restoreTarget: TimelineReadingPosition?,
    ): Int {
        if (restoreTarget == null || (restoreTarget.index <= 0 && restoreTarget.itemKey == null)) {
            return defaultLimit
        }
        if (defaultLimit >= MAX_INITIAL_RESTORE_LOAD_SIZE) {
            return defaultLimit
        }
        val requiredPrefix =
            restoreTarget.itemKey
                ?.let { itemKey ->
                    val timelineId = resolveTimelineId(pagingKey, itemKey)
                    dao.getTimelineSizeThrough(pagingKey, timelineId).takeIf { it > 0 }?.toLong()
                } ?: (restoreTarget.index.coerceAtLeast(0).toLong() + 1L)
        return (requiredPrefix + defaultLimit.toLong())
            .coerceIn(defaultLimit.toLong(), MAX_INITIAL_RESTORE_LOAD_SIZE.toLong())
            .toInt()
    }

    private fun resolveTimelineId(
        pagingKey: String,
        itemKey: String,
    ): String =
        if (itemKey.startsWith("${pagingKey}_")) {
            DbPagingTimeline.createId(pagingKey, itemKey.removePrefix("${pagingKey}_"))
        } else {
            itemKey
        }

    private fun DbTimelineRootRow.toPageIdentity(): DbTimelinePageIdentity =
        DbTimelinePageIdentity(
            statusId = timeline.statusId,
            sortId = timeline.sortId,
            messageRenderHash = timeline.messageRenderHash,
            contentRevision = timeline.contentRevision,
            timelineId = timeline._id,
        )

    private suspend fun loadProjectedPage(
        dao: PagingTimelineDao,
        pagingKey: String,
        offset: Int,
        limit: Int,
        identities: List<DbTimelinePageIdentity>,
    ): List<TimelinePageItem> =
        TimelinePagingMapper.toPageItems(
            items = dao.getTimelinePageInCurrentTransaction(pagingKey, offset, limit),
            identities = identities,
            pagingKey = pagingKey,
            canonicalProfiles = canonicalProfiles,
        )

    private class Snapshot {
        var loaded: Boolean = false
            private set
        var size: Int = 0
            private set
        var timelineRevision: Long? = null
            private set
        var lastIdentity: DbTimelinePageIdentity? = null
            private set
        private var nextIdentity: DbTimelinePageIdentity? = null
        private var segments = ArrayList<Segment>()
        private var itemByIdentity = HashMap<DbTimelinePageIdentity, TimelinePageItem>()

        operator fun get(identity: DbTimelinePageIdentity): TimelinePageItem? = itemByIdentity[identity]

        fun updateTimelineRevision(timelineRevision: Long?) {
            this.timelineRevision = timelineRevision
        }

        fun replace(
            identities: List<DbTimelinePageIdentity>,
            data: List<TimelinePageItem>,
            nextIdentity: DbTimelinePageIdentity?,
            timelineRevision: Long?,
        ) {
            loaded = true
            this.timelineRevision = timelineRevision
            segments = ArrayList(1)
            itemByIdentity = HashMap(data.size * 4 / 3 + 1)
            size = 0
            lastIdentity = null
            if (data.isNotEmpty()) {
                append(identities, data, nextIdentity)
            } else {
                this.nextIdentity = nextIdentity
            }
        }

        fun append(
            identities: List<DbTimelinePageIdentity>,
            data: List<TimelinePageItem>,
            nextIdentity: DbTimelinePageIdentity?,
        ) {
            require(identities.size == data.size)
            if (data.isNotEmpty()) {
                segments += Segment(identities)
                identities.forEachIndexed { index, identity -> itemByIdentity[identity] = data[index] }
                size += data.size
                lastIdentity = identities.last()
            }
            this.nextIdentity = nextIdentity
        }

        fun matches(identityRows: List<DbTimelinePageIdentity>): Boolean {
            if (identityRows.getOrNull(size) != nextIdentity) {
                return false
            }
            if (identityRows.size < size) {
                return false
            }
            var index = 0
            segments.forEach { segment ->
                segment.identities.forEach { identity ->
                    if (identityRows[index++] != identity) {
                        return false
                    }
                }
            }
            return true
        }

        private data class Segment(
            val identities: List<DbTimelinePageIdentity>,
        )
    }
}

internal class TimelineDbPageLoader(
    private val database: CacheDatabase,
    private val pagingKey: String,
    private val pageCache: TimelineDbPageCache,
    private val initialRestoreTarget: (suspend () -> TimelineReadingPosition?)? = null,
) : OffsetFromStartPageLoader<TimelinePageItem> {
    override fun refreshAnchorId(item: TimelinePageItem): String = item.identity.timelineId

    override suspend fun loadInitial(limit: Int): InitialPageLoad<TimelinePageItem> {
        // Read DataStore before entering SQLite withReadTransaction so I/O never holds a DB reader connection open.
        val restoreTarget = initialRestoreTarget?.invoke()
        return pageCache.loadInitialWithRestoreHint(
            database = database,
            pagingKey = pagingKey,
            defaultLimit = limit,
            restoreTarget = restoreTarget,
        )
    }

    override suspend fun loadRefresh(key: OffsetFromStartPagingKey.Refresh): List<TimelinePageItem> =
        pageCache.load(database, pagingKey, offset = 0, limit = key.limit, refreshKey = key)

    override suspend fun load(
        offset: Int,
        limit: Int,
    ): List<TimelinePageItem> =
        pageCache.load(
            database = database,
            pagingKey = pagingKey,
            offset = offset,
            limit = limit,
        )

    override fun observeInvalidations(invalidate: () -> Unit): PageInvalidationSubscription {
        val dao = database.pagingTimelineDao()
        val hasChanged: suspend () -> Boolean = {
            try {
                pageCache.hasCurrentWindowChanged(dao = dao, pagingKey = pagingKey)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
        }
        val signals = Channel<Unit>(Channel.CONFLATED)
        val handle =
            database.observeReaderFirstInvalidations(
                "DbPagingTimeline",
                "DbStatus",
                "status_reference",
                "timeline_item_presentation_reference",
                "DbTranslation",
                hasChangedOnReconcile = hasChanged,
                hasChangedOnInvalidation = {
                    signals.trySend(Unit)
                    false
                },
                invalidate = invalidate,
            )
        CoroutineScope(Dispatchers.Unconfined + handle.job).launch {
            for (signal in signals) {
                // 一次刷新写库会同时改动 DbStatus / DbPagingTimeline / 引用表，
                // 逐条处理会让整窗重建 3~5 次；等这一批写入安静下来再统一判断一次。
                delay(invalidationCoalesceMillis)
                while (signals.tryReceive().isSuccess) {
                    // 把同一批里剩下的信号一起吃掉。
                }
                if (hasChanged()) {
                    invalidate()
                }
            }
        }
        return PageInvalidationSubscription(
            job = handle.job,
            ready = handle.ready,
            awaitReadyBeforeLoad = false,
            onUnprotectedLoadCompleted = handle::notifyUnprotectedLoadCompleted,
        )
    }
}
