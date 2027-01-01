@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package dev.dimension.flare.data.datasource.microblog.paging

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingState
import androidx.paging.RemoteMediator.MediatorResult
import androidx.room3.withReadTransaction
import dev.dimension.flare.common.PlatformDispatchers
import dev.dimension.flare.common.SnowflakeIdGenerator
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingKey
import dev.dimension.flare.data.database.cache.model.DbPagingTimeline
import dev.dimension.flare.data.database.cache.model.DbPagingTimelineWithStatus
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.preTranslationStatuses
import dev.dimension.flare.data.datasource.microblog.MixedRemoteMediator
import dev.dimension.flare.data.translation.NoopPreTranslationService
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asTimelinePostItem
import dev.dimension.flare.ui.render.toUi
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlin.concurrent.atomics.AtomicReference
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal data class GapLoadResult(
    val insertedKeys: List<String> = emptyList(),
    val failure: Throwable? = null,
)

/** 后台刷新完成后的一小段时间内，由 invalidation 触发的刷新直接跳过，避免自我循环。 */
private const val deferredRefreshSettleMillis: Long = 2_500L

/** 提前返回时给下拉手势的最短反馈时间。 */
private const val deferredRefreshFeedbackMillis: Long = 320L

/** 后台刷新进行中时，翻页最多等这么久；超时就直接并行，交给提交令牌做冲突检测。 */
private const val deferredRefreshWaitMillis: Long = 10_000L

@OptIn(ExperimentalPagingApi::class)
internal open class TimelineRemoteMediator(
    private val loader: CacheableRemoteLoader<UiTimelineV2>,
    private val database: CacheDatabase,
    private val allowLongText: Boolean,
    private val notifyError: (Throwable) -> Unit = {},
    private val preTranslationService: PreTranslationService = NoopPreTranslationService,
    private val refreshOnInitialize: suspend () -> Boolean = { true },
    private val retainHistory: Boolean? = null,
    private val accountKeys: Set<MicroBlogKey> = emptySet(),
    private val refreshSession: HomeTimelineRefreshSessions.Session? = null,
    private val retainedHome: suspend () -> TimelineRemoteMediator? = { null },
    private val forceInitialRefresh: Boolean = false,
    private val beforeCommitInTransaction: () -> Unit = {},
    /**
     * 首页下拉刷新不在加载协程里等网络：
     * 立即返回成功让刷新指示器结束，真正的取数放到后台协程，写库后由
     * Room 的 invalidation 自动把新内容刷进列表。混合首页里最慢的那个平台
     * （例如微博）不会再拖住整次刷新。
     *
     * 但**用户手动下拉**时必须返回 false：否则指示器一闪就消失，用户只能
     * 干等着内容自己冒出来，体感就是「刷新坏了」。后台/自动刷新才走延迟路径。
     */
    private val deferRefresh: () -> Boolean = { false },
) : BasePagingRemoteMediator<
        OffsetFromStartPagingKey,
        TimelinePageItem,
        DbPagingTimelineWithStatus,
    >(
        database = database,
    ),
    RemoteLoader<DbPagingTimelineWithStatus> {
    private var suppressInitialPrepend = false
    private var refreshSharedHomeOnPrepend = false
    private val mixedPageLoader = (loader as? MixedRemoteMediator)?.pageLoader()
    private val ordersByTime = mixedPageLoader?.ordersByTime == true
    private val cachedNextKey = AtomicReference<CachedNextKey?>(null)

    private data class CachedNextKey(
        val metadata: DbPagingKey,
        val nextKey: String?,
    )

    private val deferredRefreshScope = CoroutineScope(SupervisorJob() + PlatformDispatchers.IO)
    private val refreshGate = Mutex()
    private val deferredRefreshLock = Mutex()
    private var deferredRefreshInFlight = false
    private var lastRefreshFinishedAt = 0L
    private var blockNextRefresh = false

    override val pagingKey: String
        get() = loader.pagingKey

    init {
        if (loader is ReportableRemoteLoader) {
            loader.reportError = notifyError
        }
    }

    override fun onError(e: Throwable) {
        notifyError(e)
    }

    override suspend fun initialize(): InitializeAction {
        if (forceInitialRefresh || !database.pagingTimelineDao().anyPaging(pagingKey)) {
            return InitializeAction.LAUNCH_INITIAL_REFRESH
        }

        val shouldRefresh = refreshOnInitialize()
        suppressInitialPrepend = loader.supportPrepend && !shouldRefresh
        refreshSharedHomeOnPrepend = retainHistory == null && loader.supportPrepend && shouldRefresh
        return if (!shouldRefresh || (loader.supportPrepend && retainHistory != true)) {
            InitializeAction.SKIP_INITIAL_REFRESH
        } else {
            InitializeAction.LAUNCH_INITIAL_REFRESH
        }
    }

    override suspend fun doLoad(
        loadType: LoadType,
        state: PagingState<OffsetFromStartPagingKey, TimelinePageItem>,
    ): MediatorResult {
        if (loadType == LoadType.PREPEND && suppressInitialPrepend) {
            suppressInitialPrepend = false
            return MediatorResult.Success(endOfPaginationReached = true)
        }
        if (loadType == LoadType.REFRESH) {
            suppressInitialPrepend = false
            refreshSharedHomeOnPrepend = false
            // 只有「保留历史」的首页时间线才走 loadHomePage，后台刷新复用同一条路径。
            if (deferRefresh() && retainHistory != null) {
                when (decideDeferredRefresh()) {
                    DeferredRefresh.Defer -> {
                        deferredRefreshScope.launch { runDeferredRefresh(state.config.pageSize) }
                        // 给下拉手势一点反馈，避免指示器一闪而过像没刷新。
                        delay(deferredRefreshFeedbackMillis)
                        return MediatorResult.Success(endOfPaginationReached = false)
                    }

                    DeferredRefresh.Skip -> return MediatorResult.Success(endOfPaginationReached = false)

                    DeferredRefresh.Block -> Unit
                }
            }
        }
        if (deferRefresh() && retainHistory != null && loadType != LoadType.REFRESH) {
            // 后台刷新还在跑的时候，翻页先等它落地，避免两边同时改同一份续页游标。
            withTimeoutOrNull(deferredRefreshWaitMillis) {
                deferredRefreshLock.withLock {}
            }
        }
        val result =
            when {
                retainHistory == null -> {
                    val home = retainedHome()
                    if (home != null && loadType == LoadType.PREPEND && refreshSharedHomeOnPrepend) {
                        // Ordinary prepend sources use this boundary for their initial head refresh.
                        when (val result = home.load(LoadType.REFRESH, state)) {
                            is MediatorResult.Error -> {
                                result
                            }

                            is MediatorResult.Success -> {
                                refreshSharedHomeOnPrepend = false
                                MediatorResult.Success(true)
                            }
                        }
                    } else {
                        (home?.load(loadType, state) ?: super.doLoad(loadType, state)).also {
                            if (loadType == LoadType.PREPEND && it is MediatorResult.Success) refreshSharedHomeOnPrepend = false
                        }
                    }
                }

                loadType == LoadType.REFRESH && refreshSession != null -> {
                    refreshSession.mutex.withLock { loadHomePage(loadType, state.config.pageSize) }
                }

                else -> {
                    loadHomePage(loadType, state.config.pageSize)
                }
            }
        if (loadType == LoadType.REFRESH) {
            // 同步刷新也要记时间戳：否则紧随其后的 invalidation 刷新会被判定成
            // 「可以 defer」，白白再跑一次后台取数（也就是「刷新 -> 写库 -> 再刷新」）。
            lastRefreshFinishedAt = Clock.System.now().toEpochMilliseconds()
        }
        return result
    }

    private enum class DeferredRefresh {
        /** 立即结束刷新指示器，真正的取数交给后台。 */
        Defer,

        /** 已经有刷新在跑（或刚刚跑完），这次什么都不用做。 */
        Skip,

        /** 必须同步等网络：没有缓存、或者上一次后台刷新失败了。 */
        Block,
    }

    private suspend fun decideDeferredRefresh(): DeferredRefresh =
        refreshGate.withLock {
            val now = Clock.System.now().toEpochMilliseconds()
            when {
                // 首次进入没有缓存时不能提前返回，否则会先闪一个空列表。
                !database.pagingTimelineDao().anyPaging(pagingKey) -> DeferredRefresh.Block

                deferredRefreshInFlight -> DeferredRefresh.Skip

                // 上一次后台刷新失败，这次同步做一次，让错误能直接反馈给用户。
                blockNextRefresh -> {
                    blockNextRefresh = false
                    DeferredRefresh.Block
                }

                // 后台刷新刚写完库时会触发一次由 invalidation 引起的 REFRESH，
                // 这里直接跳过，避免「刷新 -> 写库 -> 再刷新」的循环。
                now - lastRefreshFinishedAt < deferredRefreshSettleMillis -> DeferredRefresh.Skip

                else -> {
                    deferredRefreshInFlight = true
                    DeferredRefresh.Defer
                }
            }
        }

    private suspend fun runDeferredRefresh(pageSize: Int) {
        try {
            val session = refreshSession
            deferredRefreshLock.withLock {
                if (session != null) {
                    session.mutex.withLock { loadHomePage(LoadType.REFRESH, pageSize) }
                } else {
                    loadHomePage(LoadType.REFRESH, pageSize)
                }
            }.let { result ->
                if (result is MediatorResult.Error) {
                    refreshGate.withLock { blockNextRefresh = true }
                    notifyError(result.throwable)
                } else {
                    refreshGate.withLock {
                        lastRefreshFinishedAt = Clock.System.now().toEpochMilliseconds()
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: IllegalStateException) {
            // 后台刷新期间用户翻页会让提交令牌失效（"Timeline changed while loading"），
            // 这不是错误：那批数据下一轮刷新会重新取。
        } catch (error: Throwable) {
            refreshGate.withLock { blockNextRefresh = true }
            notifyError(error)
        } finally {
            refreshGate.withLock { deferredRefreshInFlight = false }
        }
    }

    private suspend fun loadHomePage(
        loadType: LoadType,
        pageSize: Int,
    ): MediatorResult {
        val dao = database.pagingTimelineDao()
        currentCoroutineContext().ensureActive()
        val before =
            dao.getPagingKeyMetadata(pagingKey)
                ?: database.connect {
                    currentCoroutineContext().ensureActive()
                    dao.getPagingKeyMetadata(pagingKey) ?: DbPagingKey(pagingKey, accountKeys = Json.encodeToString(accountKeys))
                        .also { dao.insertPagingKey(it) }
                }
        if (loadType == LoadType.PREPEND && retainHistory == true) return MediatorResult.Success(true)
        val request =
            when (loadType) {
                LoadType.REFRESH -> PagingRequest.Refresh
                LoadType.APPEND -> PagingRequest.Append(nextKey(before) ?: return MediatorResult.Success(true))
                LoadType.PREPEND -> PagingRequest.Prepend(before.prevKey ?: return MediatorResult.Success(true))
            }
        val sourceHeads = Json.decodeFromString<Map<String, List<String>>>(before.sourceHeads)
        val boundary =
            if (loadType == LoadType.REFRESH && retainHistory == true) {
                sourceHeads
            } else {
                emptyMap()
            }
        val refreshWithoutGap =
            refreshSession
                ?.refreshedSources
                .orEmpty()
                .takeIf {
                    retainHistory == true && loadType == LoadType.REFRESH && it.isNotEmpty() && dao.getFirstRow(pagingKey) != null
                }.orEmpty()
        val result =
            fetchPage(
                pageSize,
                request,
                boundary,
                checkCachedItems = retainHistory == true && loadType == LoadType.REFRESH,
                refreshWithoutGap = refreshWithoutGap,
            )
        val mapped =
            TimelinePagingMapper.toDb(
                result.data,
                pagingKey,
                sortIds = result.data.map { item -> homeSortId(item) },
            )
        val requestContext = currentCoroutineContext()
        // Finish the commit and session update together if cancellation arrives during commit.
        withContext(NonCancellable) {
            var nextKeyCache: CachedNextKey? = null
            val committed =
                database.connect {
                    requestContext.ensureActive()
                    if (dao.getPagingKeyMetadata(pagingKey) != before) return@connect false
                    val first = dao.getFirstRow(pagingKey)
                    val (gapNext, tailUpdates) =
                        if (retainHistory == true && loadType == LoadType.REFRESH && first != null && loader is MixedRemoteMediator) {
                            checkNotNull(mixedPageLoader).splitContinuation(result.nextKey, boundary.keys)
                        } else {
                            result.nextKey to null
                        }
                    val refreshedRecommendations =
                        result.refreshedRecommendations
                            .takeIf { retainHistory == true && loadType == LoadType.REFRESH && first != null }
                            .orEmpty()
                    val updateTail = tailUpdates != null || refreshedRecommendations.isNotEmpty()
                    val updatedTail = if (updateTail) mergeTailContinuation(tailUpdates, refreshedRecommendations) else null
                    if (retainHistory == true && loadType == LoadType.APPEND && result.nextKey != null) {
                        val existing = existingRows(mapped)
                        check(
                            continuationIdentity(result.nextKey) != continuationIdentity((request as PagingRequest.Append).nextKey) ||
                                mapped.any { it.timeline._id !in existing },
                        ) {
                            "Timeline continuation did not advance"
                        }
                    }
                    if (retainHistory == true) {
                        val existing = existingRows(mapped)
                        val hasNewHead =
                            mapped.any {
                                it.timeline._id !in existing && (!ordersByTime || first == null || it.timeline.sortId < first.sortId)
                            }
                        val gap =
                            if (loadType == LoadType.REFRESH && first != null && hasNewHead && gapNext != null) {
                                UiTimelineV2.Gap(
                                    statusKey = MicroBlogKey(Uuid.random().toString(), "timeline-gap"),
                                    createdAt = Clock.System.now().toUi(),
                                    nextKey = gapNext,
                                    lowerBound = boundary,
                                )
                            } else {
                                null
                            }
                        val gapRows = if (gap != null) TimelinePagingMapper.toDb(listOf(gap), pagingKey) else emptyList()
                        if (ordersByTime) {
                            // Post ranks are even; a Gap occupies the slot just before its old lower neighbour.
                            saveToDatabase(
                                database,
                                mapped +
                                    gapRows.map {
                                        it.copy(timeline = it.timeline.copy(sortId = checkNotNull(first).sortId - 1))
                                    },
                            )
                        } else {
                            val overlap = if (gapRows.isNotEmpty()) existing.values.maxByOrNull { it.sortId } else null
                            savePreservingOrder(
                                mapped + if (overlap == null) gapRows else emptyList(),
                                beforeId = first?.takeIf { loadType == LoadType.REFRESH }?._id,
                            )
                            if (overlap != null) {
                                // The continuation follows every cached item in this page, even on ranked overlap.
                                savePreservingOrder(gapRows, dao.getRowAfter(pagingKey, overlap._id)?._id)
                            }
                        }
                    } else {
                        onSaveCache(request, mapped)
                    }
                    val nextKey = if (updateTail) updatedTail else result.nextKey
                    val keepNextKey =
                        loadType == LoadType.PREPEND ||
                            (loadType == LoadType.REFRESH && retainHistory == true && first != null && !updateTail)
                    dao.updatePage(
                        pagingKey = pagingKey,
                        nextKey = nextKey,
                        keepNextKey = keepNextKey,
                        prevKey = if (loadType == LoadType.APPEND) before.prevKey else result.previousKey,
                        sourceHeads =
                            Json.encodeToString(
                                if (loadType == LoadType.REFRESH) boundary + result.sourceHeads else result.sourceHeads + sourceHeads,
                            ),
                        accountKeys = Json.encodeToString(accountKeys),
                    )
                    beforeCommitInTransaction()
                    requestContext.ensureActive()
                    if (mixedPageLoader != null && !keepNextKey) {
                        nextKeyCache = dao.getPagingKeyMetadata(pagingKey)?.let { CachedNextKey(it, nextKey) }
                    }
                    true
                }
            if (committed) {
                cachedNextKey.store(nextKeyCache)
                if (loadType == LoadType.REFRESH) refreshSession?.refreshedSources?.addAll(result.refreshedSources)
                enqueuePreTranslation(mapped)
            }
            check(committed) { "Timeline changed while loading; retry" }
        }
        result.sourceFailures.forEach(notifyError)
        return MediatorResult.Success(if (loadType == LoadType.REFRESH) false else result.nextKey == null)
    }

    /** Loads exactly one logical page; the gap itself is the compare-and-set token. */
    internal suspend fun loadGap(
        gap: UiTimelineV2.Gap,
        pageSize: Int = 20,
    ): GapLoadResult {
        check(retainHistory == true)
        val dao = database.pagingTimelineDao()
        val key = dao.getPagingKeyMetadata(pagingKey) ?: return GapLoadResult()
        val gapRow = TimelinePagingMapper.toDb(listOf(gap), pagingKey).single().timeline
        if (dao.getRow(pagingKey, gapRow._id) == null) return GapLoadResult()
        var migratedTail: String? = null
        val result =
            try {
                if (ordersByTime && loader is MixedRemoteMediator) {
                    val pages = checkNotNull(mixedPageLoader)
                    val pending = pages.drainPending(gap.nextKey)
                    val (continuation, tail) = pages.splitContinuation(pending.nextKey, gap.lowerBound.keys)
                    migratedTail = tail
                    val loaded =
                        continuation?.let {
                            fetchPage(pageSize, PagingRequest.Append(it), gap.lowerBound, checkCachedItems = true)
                        } ?: PagingResult()
                    loaded.copy(
                        data = (pending.data + loaded.data).distinctBy { it.stableItemKey },
                        sourceHeads = loaded.sourceHeads + pending.sourceHeads,
                    )
                } else if (hasJoinedSingleSourceGap(gap, gapRow._id)) {
                    PagingResult()
                } else {
                    fetchPage(pageSize, PagingRequest.Append(gap.nextKey), gap.lowerBound, checkCachedItems = true)
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                notifyError(error)
                throw error
            }
        val mapped = TimelinePagingMapper.toDb(result.data, pagingKey, sortIds = result.data.map { homeSortId(it) })
        var insertedKeys = emptyList<String>()
        val committed =
            database.connect {
                currentCoroutineContext().ensureActive()
                val currentKey = dao.getPagingKeyMetadata(pagingKey) ?: return@connect false
                if (currentKey.generation != key.generation) return@connect false
                val row = dao.getRow(pagingKey, gapRow._id) ?: return@connect false
                val current =
                    database
                        .statusDao()
                        .getWithReferencesSync(gap.statusKey, AccountType.Guest)
                        ?.status
                        ?.data
                        ?.content as? UiTimelineV2.Gap ?: return@connect false
                if (current.revision != gap.revision || current.nextKey != gap.nextKey) return@connect false
                val (gapNext, tailUpdates) =
                    if (loader is MixedRemoteMediator) {
                        checkNotNull(mixedPageLoader).splitContinuation(result.nextKey, gap.lowerBound.keys)
                    } else {
                        result.nextKey to null
                    }
                val combinedTail =
                    if (migratedTail != null && loader is MixedRemoteMediator) {
                        checkNotNull(mixedPageLoader).mergeTailContinuation(migratedTail, tailUpdates)
                    } else {
                        tailUpdates
                    }
                val updateTail = combinedTail != null
                val updatedTail = if (updateTail) mergeTailContinuation(combinedTail) else null
                val existing = existingRows(mapped)
                val overlap = existing.values.maxByOrNull { it.sortId }?.takeIf { it.sortId > row.sortId }
                check(
                    continuationIdentity(gapNext) != continuationIdentity(gap.nextKey) || mapped.any { it.timeline._id !in existing },
                ) {
                    "Timeline continuation did not advance"
                }
                if (ordersByTime) saveToDatabase(database, mapped) else savePreservingOrder(mapped, row._id)
                insertedKeys = mapped.filter { it.timeline._id !in existing }.map { "${pagingKey}_${it.timeline.statusId}" }.distinct()
                if (gapNext == null) {
                    dao.delete(listOf(row))
                    database.statusDao().delete(gap.statusKey, AccountType.Guest)
                } else {
                    val next = gap.copy(nextKey = gapNext, revision = gap.revision + 1)
                    val nextRow = TimelinePagingMapper.toDb(listOf(next), pagingKey).single()
                    if (!ordersByTime && overlap != null) {
                        dao.delete(listOf(row))
                        savePreservingOrder(listOf(nextRow), dao.getRowAfter(pagingKey, overlap._id)?._id)
                    } else {
                        saveToDatabase(
                            database,
                            listOf(
                                nextRow.copy(timeline = nextRow.timeline.copy(sortId = checkNotNull(dao.getRow(pagingKey, row._id)).sortId)),
                            ),
                        )
                    }
                }
                val sourceHeads = Json.decodeFromString<Map<String, List<String>>>(currentKey.sourceHeads)
                val updatedHeads = result.sourceHeads + sourceHeads
                if (updatedHeads != sourceHeads || updateTail) {
                    dao.updatePage(
                        pagingKey = pagingKey,
                        nextKey = updatedTail,
                        keepNextKey = !updateTail,
                        prevKey = currentKey.prevKey,
                        sourceHeads = Json.encodeToString(updatedHeads),
                        accountKeys = currentKey.accountKeys,
                    )
                }
                true
            }
        if (committed) {
            enqueuePreTranslation(mapped)
        }
        result.sourceFailures.forEach(notifyError)
        return GapLoadResult(insertedKeys, result.continuationFailure)
    }

    private suspend fun hasJoinedSingleSourceGap(
        gap: UiTimelineV2.Gap,
        gapId: String,
    ): Boolean {
        if (loader is MixedRemoteMediator || !loader.canJoinTimeline) return false
        val statusIds = gap.lowerBound[loader.pagingKey].orEmpty().mapNotNull(::boundaryStatusId)
        if (statusIds.isEmpty()) return false
        return database.withReadTransaction {
            val dao = database.pagingTimelineDao()
            val row = dao.getRow(pagingKey, gapId) ?: return@withReadTransaction false
            // Legacy ordered sources could advance their Gap beyond an already cached lower boundary.
            statusIds.chunked(500).any { ids ->
                dao.getByPagingKeyAndStatusIds(pagingKey, ids).any {
                    !it.isGap && it.notificationKey == null &&
                        it.sortId < row.sortId
                }
            }
        }
    }

    private fun boundaryStatusId(key: String): String? {
        // Post and Feed boundaries use length-prefixed stable identities; unknown formats keep loading.
        val parts = mutableListOf<String>()
        var offset = 0
        while (offset < key.length && parts.size < 6) {
            val separator = key.indexOf(':', offset)
            if (separator < 0) return null
            val length = key.substring(offset, separator).toIntOrNull() ?: return null
            offset = separator + 1
            if (length < 0 || length > key.length - offset) return null
            parts += key.substring(offset, offset + length)
            offset += length
        }
        if (offset != key.length || parts.size < 4) return null
        val kind = parts[parts.size - 3]
        if (kind != "post" && kind != "feed") return null
        val account: DbAccountType =
            when {
                parts.size == 4 && parts[0] == "guest" -> AccountType.Guest
                parts.size == 5 && parts[0] == "guest_host" -> AccountType.GuestHost(parts[1])
                parts.size == 6 && parts[0] == "guest_plugin" -> AccountType.GuestPlugin(parts[1], parts[2])
                parts.size == 6 && parts[0] == "specific" -> AccountType.Specific(MicroBlogKey(parts[1], parts[2]))
                else -> return null
            }
        return DbStatus.createId(account, MicroBlogKey(parts[parts.size - 2], parts.last()))
    }

    private suspend fun fetchPage(
        pageSize: Int,
        request: PagingRequest,
        boundary: Map<String, List<String>>,
        checkCachedItems: Boolean,
        refreshWithoutGap: Set<String> = emptySet(),
    ): PagingResult<UiTimelineV2> {
        val tailSortId =
            if (ordersByTime && checkCachedItems && request is PagingRequest.Refresh) {
                database.pagingTimelineDao().getPreviousSortId(pagingKey, null)
            } else {
                null
            }
        val result =
            if (loader is MixedRemoteMediator) {
                checkNotNull(mixedPageLoader).loadPage(
                    pageSize,
                    request,
                    cachedItemKeys = { if (checkCachedItems) cachedItemKeys(it) else emptySet() },
                    refreshWithoutGap = refreshWithoutGap,
                    publishAll =
                        checkCachedItems &&
                            (request is PagingRequest.Append || boundary.isNotEmpty() || database.pagingTimelineDao().anyPaging(pagingKey)),
                    boundary = boundary,
                    // Keep older refresh posts buffered until ordinary pagination reaches them.
                    canPublish = { tailSortId == null || checkNotNull(homeSortId(it)) <= tailSortId },
                )
            } else {
                loader.load(pageSize, request).let { response ->
                    val join =
                        if (loader.canJoinTimeline) {
                            response.data.indexOfFirst { it.stableItemKey in boundary[loader.pagingKey].orEmpty() }
                        } else {
                            -1
                        }
                    val pageIsCached =
                        checkCachedItems && request is PagingRequest.Append && join < 0 && loader.pagingKey !in refreshWithoutGap &&
                            response.nextKey != null && response.data.isNotEmpty() &&
                            response.continuationFailure == null && response.sourceFailures.isEmpty() &&
                            cachedItemKeys(response.data).containsAll(response.data.map { it.stableItemKey })
                    val data = if (join >= 0 && request is PagingRequest.Append) response.data.take(join + 1) else response.data
                    response.copy(
                        data = data,
                        nextKey = if (join >= 0 || pageIsCached || loader.pagingKey in refreshWithoutGap) null else response.nextKey,
                        sourceHeads = mapOf(loader.pagingKey to data.map { it.stableItemKey }),
                        refreshedSources =
                            if (request is PagingRequest.Refresh && loader.refreshGapOncePerSession &&
                                response.continuationFailure == null && response.sourceFailures.isEmpty()
                            ) {
                                setOf(loader.pagingKey)
                            } else {
                                emptySet()
                            },
                    )
                }
            }
        return if (loader.collapseReplyChains) result.copy(data = result.data.collapseReplyChains()) else result
    }

    private fun continuationIdentity(cursor: String?): String? =
        cursor?.let { if (loader is MixedRemoteMediator) checkNotNull(mixedPageLoader).continuationIdentity(it) else it }

    private suspend fun nextKey(metadata: DbPagingKey): String? {
        // Metadata is read from Room for every load; another writer invalidates this single frontier.
        cachedNextKey.load()?.takeIf { it.metadata == metadata }?.let { return it.nextKey }
        return database.pagingTimelineDao().getNextKey(pagingKey)
    }

    private suspend fun mergeTailContinuation(
        updates: String?,
        refreshedRecommendations: Set<String> = emptySet(),
    ): String? {
        if (loader !is MixedRemoteMediator) return null
        val previous = database.pagingTimelineDao().getNextKey(pagingKey)
        return checkNotNull(mixedPageLoader).mergeTailContinuation(
            previous,
            updates,
            refreshedRecommendations,
            preserveRecommendations = ordersByTime,
        )
    }

    private suspend fun homeSortId(item: UiTimelineV2): Long? =
        if (retainHistory == true && !ordersByTime) {
            null
        } else {
            (loader as? SortIdProvider)?.sortId(item)?.let { if (ordersByTime) it * 2 else it }
        }

    private suspend fun existingRows(data: List<DbPagingTimelineWithStatus>): Map<String, DbPagingTimeline> =
        data
            .map { it.timeline.statusId }
            .distinct()
            .chunked(500)
            .flatMap {
                database.pagingTimelineDao().getByPagingKeyAndStatusIds(pagingKey, it)
            }.associateBy { it._id }

    private suspend fun cachedItemKeys(items: List<UiTimelineV2>): Set<String> {
        if (items.isEmpty()) return emptySet()
        val mapped = TimelinePagingMapper.toDb(items, pagingKey)
        val existing = existingRows(mapped)
        return items.filterIndexed { index, _ -> mapped[index].timeline._id in existing }.mapTo(hashSetOf()) { it.stableItemKey }
    }

    private suspend fun savePreservingOrder(
        data: List<DbPagingTimelineWithStatus>,
        beforeId: String?,
    ) {
        val dao = database.pagingTimelineDao()
        var existing = existingRows(data)
        val count = data.distinctBy { it.timeline._id }.count { it.timeline._id !in existing }
        var upper = beforeId?.let { dao.getRow(pagingKey, it)?.sortId }
        var lower = dao.getPreviousSortId(pagingKey, upper)
        val step = 1_000_000L
        if ((upper != null && lower != null && upper - lower <= count) ||
            (upper != null && upper < Long.MIN_VALUE + (count + 1L) * step) ||
            (lower != null && lower > Long.MAX_VALUE - (count + 1L) * step)
        ) {
            // Only rebalance ranks when an insertion interval is exhausted; row IDs never change.
            dao.insertAll(dao.getByPagingKey(pagingKey).mapIndexed { index, row -> row.copy(sortId = index.toLong() * step) })
            existing = existingRows(data)
            upper = beforeId?.let { dao.getRow(pagingKey, it)?.sortId }
            lower = dao.getPreviousSortId(pagingKey, upper)
        }
        val stride = if (upper != null && lower != null) (upper - lower) / (count + 1L) else step
        var rank = lower ?: ((upper ?: 0L) - (count + 1L) * stride)
        saveToDatabase(
            database,
            data.distinctBy { it.timeline._id }.map { item ->
                val sortId = existing[item.timeline._id]?.sortId ?: (rank + stride).also { rank = it }
                item.copy(timeline = item.timeline.copy(sortId = sortId))
            },
        )
    }

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<DbPagingTimelineWithStatus> {
        val result =
            timeline(
                pageSize = pageSize,
                request = request,
            )
        val data =
            TimelinePagingMapper.toDb(
                data = result.data,
                pagingKey = pagingKey,
                sortIds = result.data.map { homeSortId(it) },
            )
        return PagingResult(
            data = data,
            nextKey = result.nextKey,
            previousKey = result.previousKey,
        )
    }

    suspend fun timeline(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> =
        loader
            .load(
                pageSize = pageSize,
                request = request,
            ).let { result ->
                result.sourceFailures.forEach(notifyError)
                result.copy(
                    data =
                        if (loader.collapseReplyChains) {
                            result.data.collapseReplyChains()
                        } else {
                            result.data
                        },
                )
            }

    override suspend fun onSaveCache(
        request: PagingRequest,
        data: List<DbPagingTimelineWithStatus>,
    ) {
        val dataToSave =
            if (request is PagingRequest.Prepend && loader.supportPrepend && data.isNotEmpty()) {
                val minimumSortId = database.pagingTimelineDao().getMinSortId(pagingKey)
                if (minimumSortId != null && minimumSortId >= Long.MIN_VALUE + data.size) {
                    val firstSortId = minimumSortId - data.size
                    data
                        .sortedBy { it.timeline.sortId }
                        .mapIndexed { index, item ->
                            item.copy(timeline = item.timeline.copy(sortId = firstSortId + index))
                        }
                } else {
                    if (minimumSortId != null) {
                        val rebasedRows =
                            database.pagingTimelineDao().getByPagingKey(pagingKey).map { row ->
                                row.copy(sortId = SnowflakeIdGenerator.nextId())
                            }
                        database.pagingTimelineDao().insertAll(rebasedRows)
                    }
                    data
                }
            } else if (request is PagingRequest.Append && data.isNotEmpty()) {
                // Repeated posts may have fresh content, but moving them to the end
                // shifts the items being read while the next page is loading.
                val existing =
                    data
                        .map { it.timeline.statusId }
                        .distinct()
                        .chunked(500)
                        .flatMap { statusIds ->
                            database.pagingTimelineDao().getByPagingKeyAndStatusIds(pagingKey, statusIds)
                        }.associateBy { it._id }
                data.map { item ->
                    existing[item.timeline._id]?.let { previous ->
                        item.copy(timeline = item.timeline.copy(sortId = previous.sortId))
                    } ?: item
                }
            } else {
                data
            }
        val staleTimelineIdsByPagingKey =
            if (request is PagingRequest.Refresh) {
                val retainedTimelineIds =
                    dataToSave
                        .groupBy { it.timeline.pagingKey }
                        .mapValues { (_, rows) -> rows.mapTo(mutableSetOf()) { it.timeline._id } }
                (retainedTimelineIds.keys + pagingKey)
                    .associateWith { key ->
                        database
                            .pagingTimelineDao()
                            .getIdsByPagingKey(key)
                            .filter { it !in retainedTimelineIds[key].orEmpty() }
                    }.filterValues { it.isNotEmpty() }
            } else {
                emptyMap()
            }
        saveToDatabase(database, dataToSave)
        staleTimelineIdsByPagingKey.forEach { (stalePagingKey, ids) ->
            ids.chunked(500).forEach { chunk ->
                database
                    .pagingTimelineDao()
                    .deletePresentationReferences(
                        pagingKey = stalePagingKey,
                        timelineIds = chunk,
                    )
                database.pagingTimelineDao().deleteByIds(chunk)
            }
        }
    }

    override fun onCacheSaved(data: List<DbPagingTimelineWithStatus>) = enqueuePreTranslation(data)

    protected fun enqueuePreTranslation(dataToSave: List<DbPagingTimelineWithStatus>) {
        preTranslationService.enqueueStatuses(
            dataToSave
                .flatMap(DbPagingTimelineWithStatus::preTranslationStatuses)
                .distinctBy { it.id },
            allowLongText = allowLongText,
        )
    }
}

internal fun List<UiTimelineV2>.collapseReplyChains(): List<UiTimelineV2> {
    fun UiTimelineV2.TimelinePostItem.key(): Pair<AccountType, MicroBlogKey> = accountType to statusKey

    fun UiTimelineV2.collapsiblePost(): UiTimelineV2.TimelinePostItem? =
        asTimelinePostItem()?.takeIf { it.presentation.notificationKey == null }

    val rootPosts =
        asSequence()
            .mapNotNull { it.collapsiblePost() }
            .associateBy { it.key() }
    if (rootPosts.isEmpty()) {
        return this
    }

    val visitedPosts = mutableMapOf<Pair<AccountType, MicroBlogKey>, UiTimelineV2.TimelinePostItem>()
    val parentKeys = mutableMapOf<Pair<AccountType, MicroBlogKey>, Pair<AccountType, MicroBlogKey>>()
    val ancestorKeys = mutableSetOf<Pair<AccountType, MicroBlogKey>>()

    fun UiTimelineV2.TimelinePostItem.directParentKey(): Pair<AccountType, MicroBlogKey>? =
        presentation
            .inlineParents
            .lastOrNull()
            ?.let { it.key() }
            ?.takeIf { it in rootPosts }
            ?: post
                .references
                .firstOrNull { it.type == ReferenceType.Reply }
                ?.let { post.accountType to it.statusKey }
                ?.takeIf { it in rootPosts }

    // Resolve links and break cycles before expanding only the posts that remain visible.
    forEach { item ->
        var current = item.collapsiblePost() ?: return@forEach
        val activeKeys = mutableSetOf<Pair<AccountType, MicroBlogKey>>()
        while (current.key() !in visitedPosts) {
            val currentKey = current.key()
            visitedPosts[currentKey] = current
            activeKeys += currentKey
            val directParentKey = current.directParentKey()
            val directParent =
                directParentKey
                    ?.takeUnless { it in activeKeys }
                    ?.let { rootPosts.getValue(it) }
            if (directParent == null || directParent.accountType != current.accountType) {
                if (directParentKey in activeKeys) {
                    visitedPosts[currentKey] =
                        current.copy(
                            presentation =
                                current.presentation.copy(
                                    inlineParents =
                                        current.presentation.inlineParents
                                            .dropLast(1)
                                            .toImmutableList(),
                                ),
                        )
                }
                break
            }
            parentKeys[currentKey] = directParent.key()
            ancestorKeys += directParent.key()
            current = directParent
        }
    }

    return mapNotNull { item ->
        val key = item.collapsiblePost()?.key() ?: return@mapNotNull item
        if (key in ancestorKeys) {
            return@mapNotNull null
        }
        val post = visitedPosts.getValue(key)
        if (key !in parentKeys) {
            return@mapNotNull post
        }
        val chain =
            generateSequence(key) { parentKeys[it] }
                .map { visitedPosts.getValue(it) }
                .toList()
        val inlineParents =
            buildList {
                chain.forEachIndexed { index, ancestor ->
                    addAll(
                        if (index == chain.lastIndex) {
                            ancestor.presentation.inlineParents
                        } else {
                            ancestor.presentation.inlineParents.dropLast(1)
                        },
                    )
                }
                for (index in chain.lastIndex downTo 1) {
                    val ancestor = chain[index]
                    add(ancestor.copy(presentation = ancestor.presentation.copy(inlineParents = persistentListOf())))
                }
            }.distinctBy { it.statusKey }
                .toImmutableList()
        post.copy(presentation = post.presentation.copy(inlineParents = inlineParents))
    }
}
