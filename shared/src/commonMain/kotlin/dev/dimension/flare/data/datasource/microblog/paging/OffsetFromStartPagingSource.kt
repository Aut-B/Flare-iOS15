package dev.dimension.flare.data.datasource.microblog.paging

import androidx.paging.PagingSource.LoadResult
import androidx.paging.PagingState
import dev.dimension.flare.common.BasePagingSource
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job

internal data class PageInvalidationSubscription(
    val job: Job,
    val ready: Deferred<Unit>? = null,
    val awaitReadyBeforeLoad: Boolean = true,
    val onUnprotectedLoadCompleted: (() -> Unit)? = null,
)

internal sealed interface OffsetFromStartPagingKey {
    data class Append(
        val offset: Int,
    ) : OffsetFromStartPagingKey

    data class Refresh(
        val limit: Int,
        val anchorId: String? = null,
        val anchorPosition: Int = 0,
    ) : OffsetFromStartPagingKey
}

internal data class InitialPageLoad<Item : Any>(
    val items: List<Item>,
    val hasMore: Boolean,
)

internal interface OffsetFromStartPageLoader<Item : Any> {
    suspend fun load(
        offset: Int,
        limit: Int,
    ): List<Item>

    suspend fun loadInitial(limit: Int): InitialPageLoad<Item> = load(0, limit).let { InitialPageLoad(items = it, hasMore = it.size >= limit) }

    fun refreshAnchorId(item: Item): String? = null

    suspend fun loadRefresh(key: OffsetFromStartPagingKey.Refresh): List<Item> = load(0, key.limit)

    fun observeInvalidations(invalidate: () -> Unit): PageInvalidationSubscription? = null
}

internal class OffsetFromStartPagingSource<Item : Any>(
    private val loader: OffsetFromStartPageLoader<Item>,
) : BasePagingSource<OffsetFromStartPagingKey, Item>() {
    private var invalidationSubscription: PageInvalidationSubscription? = null

    init {
        invalidationSubscription = loader.observeInvalidations(::invalidate)
        registerInvalidatedCallback {
            invalidationSubscription?.job?.cancel()
            invalidationSubscription = null
        }
    }

    override suspend fun doLoad(params: LoadParams<OffsetFromStartPagingKey>): LoadResult<OffsetFromStartPagingKey, Item> {
        val subscription = invalidationSubscription
        if (subscription?.awaitReadyBeforeLoad != false) {
            subscription?.ready?.await()
        }
        val triggersReadyBeforeLoad = subscription?.ready?.isCompleted == true
        val key = params.key
        if (key == null) {
            val initial = loader.loadInitial(params.loadSize)
            if (!triggersReadyBeforeLoad) {
                subscription?.onUnprotectedLoadCompleted?.invoke()
            }
            return LoadResult.Page(
                data = initial.items,
                prevKey = null,
                nextKey =
                    if (initial.hasMore) {
                        OffsetFromStartPagingKey.Append(initial.items.size)
                    } else {
                        null
                    },
            )
        }

        val offset: Int
        val limit: Int
        when (key) {
            is OffsetFromStartPagingKey.Append -> {
                offset = key.offset
                limit = params.loadSize
            }

            is OffsetFromStartPagingKey.Refresh -> {
                offset = 0
                limit = maxOf(params.loadSize, key.limit)
            }
        }

        val data =
            if (key is OffsetFromStartPagingKey.Refresh) {
                loader.loadRefresh(key.copy(limit = limit))
            } else {
                loader.load(offset = offset, limit = limit)
            }
        if (!triggersReadyBeforeLoad) {
            subscription?.onUnprotectedLoadCompleted?.invoke()
        }
        return LoadResult.Page(
            data = data,
            prevKey = null,
            nextKey =
                data
                    .takeIf { it.size >= limit }
                    ?.let { OffsetFromStartPagingKey.Append(offset + it.size) },
        )
    }

    override fun getRefreshKey(state: PagingState<OffsetFromStartPagingKey, Item>): OffsetFromStartPagingKey? {
        val anchorPosition = state.anchorPosition ?: return null
        val limit =
            maxOf(
                state.config.initialLoadSize,
                anchorPosition + 1 + state.config.pageSize + state.config.prefetchDistance,
            )
        val anchorId = state.closestItemToPosition(anchorPosition)?.let(loader::refreshAnchorId)
        return OffsetFromStartPagingKey.Refresh(limit, anchorId, if (anchorId != null) anchorPosition else 0)
    }
}
