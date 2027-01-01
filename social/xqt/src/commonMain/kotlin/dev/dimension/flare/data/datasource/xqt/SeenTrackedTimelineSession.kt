@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package dev.dimension.flare.data.datasource.xqt

import de.jensklingenberg.ktorfit.Response
import dev.dimension.flare.data.database.cache.mapper.cursor
import dev.dimension.flare.data.database.cache.mapper.nextPageCursor
import dev.dimension.flare.data.database.cache.mapper.tweets
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.xqt.model.CursorType
import dev.dimension.flare.data.network.xqt.model.GetHomeLatestTimeline200Response
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.mapper.render
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicReference

internal class SeenTrackedTimelineSession(
    private val accountKey: MicroBlogKey,
    private val seenTweetTracker: XQTSeenTweetTracker,
    private val useTopCursor: Boolean,
) {
    private val hasCompletedRefresh = AtomicBoolean(false)
    private val topCursor = AtomicReference<String?>(null)

    fun onItemAccessed(item: UiTimelineV2) {
        seenTweetTracker.recordAccessed(item)
    }

    suspend fun load(
        request: PagingRequest,
        fetch: suspend (
            cursor: String?,
            requestContext: String?,
            seenTweetIds: List<String>,
        ) -> Response<GetHomeLatestTimeline200Response>,
    ): PagingResult<UiTimelineV2> {
        val isRefresh: Boolean
        val initialCursor: String?
        when (request) {
            PagingRequest.Refresh -> {
                isRefresh = true
                initialCursor = if (useTopCursor) topCursor.load() else null
            }

            is PagingRequest.Append -> {
                isRefresh = false
                initialCursor = request.nextKey
            }

            is PagingRequest.Prepend -> {
                return PagingResult(endOfPaginationReached = true)
            }
        }

        val seenTweetIds = seenTweetTracker.snapshotForRequest()
        val requestContext =
            if (isRefresh) {
                if (hasCompletedRefresh.load()) "ptr" else "launch"
            } else {
                null
            }

        var response = fetch(initialCursor, requestContext, seenTweetIds)
        var timeline = response.homeTimelineUrt()
        var tweets = timeline?.tweets().orEmpty()
        var rendered = tweets.mapNotNull { it.render(accountKey) }

        if (isRefresh && initialCursor != null && timeline != null && rendered.isEmpty()) {
            topCursor.compareAndSet(initialCursor, null)
            response = fetch(null, requestContext, seenTweetIds)
            timeline = response.homeTimelineUrt()
            tweets = timeline?.tweets().orEmpty()
            rendered = tweets.mapNotNull { it.render(accountKey) }
        }

        if (response.isSuccessful && timeline != null) {
            seenTweetTracker.acknowledgeSent(seenTweetIds)
            if (isRefresh) {
                hasCompletedRefresh.store(true)
                if (useTopCursor) {
                    timeline.instructions.cursor(CursorType.top)?.let { topCursor.store(it) }
                }
            }
        }

        val nextKey = timeline?.instructions.orEmpty().nextPageCursor(if (isRefresh) null else initialCursor)
        return PagingResult(
            endOfPaginationReached = tweets.isEmpty() || nextKey == null,
            data = rendered,
            nextKey = nextKey,
        )
    }

    private fun Response<GetHomeLatestTimeline200Response>.homeTimelineUrt() =
        if (isSuccessful) {
            body()
                ?.data
                ?.home
                ?.homeTimelineUrt
        } else {
            null
        }
}
