package dev.dimension.flare.data.datasource.xqt

import androidx.paging.ExperimentalPagingApi
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.ItemAccessObserver
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.xqt.api.PinnableTimelineApi
import dev.dimension.flare.data.network.xqt.model.TagTimelineRequest
import dev.dimension.flare.data.network.xqt.model.TagTimelineVariables
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2

@OptIn(ExperimentalPagingApi::class)
internal class TagTimelineRemoteMediator(
    private val tag: String,
    private val service: PinnableTimelineApi,
    private val accountKey: MicroBlogKey,
    seenTweetTracker: XQTSeenTweetTracker = XQTSeenTweetTracker(accountKey),
) : CacheableRemoteLoader<UiTimelineV2>,
    ItemAccessObserver {
    override val pagingKey: String = "tag_${tag}_$accountKey"
    private val session =
        SeenTrackedTimelineSession(
            accountKey = accountKey,
            seenTweetTracker = seenTweetTracker,
            useTopCursor = true,
        )

    override fun onItemAccessed(item: UiTimelineV2) {
        session.onItemAccessed(item)
    }

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> =
        session.load(request) { cursor, requestContext, seenTweetIds ->
            service.postTagTimeline(
                request =
                    TagTimelineRequest(
                        variables =
                            TagTimelineVariables(
                                count = pageSize.toLong(),
                                cursor = cursor,
                                requestContext = requestContext,
                                tag = tag,
                                seenTweetIds = seenTweetIds,
                            ),
                    ),
            )
        }
}
