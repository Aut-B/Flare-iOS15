package dev.dimension.flare.data.datasource.xqt

import androidx.paging.ExperimentalPagingApi
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.database.cache.mapper.cursor
import dev.dimension.flare.data.database.cache.mapper.tweets
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.ItemAccessObserver
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.xqt.XQTService
import dev.dimension.flare.data.network.xqt.XQTTimelineQueryIds
import dev.dimension.flare.data.network.xqt.api.HomeTimelineApi
import dev.dimension.flare.data.network.xqt.model.HomeTimelineGraphqlRequest
import dev.dimension.flare.data.network.xqt.model.HomeTimelineRequest
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.mapper.render

@OptIn(ExperimentalPagingApi::class)
internal class HomeTimelineRemoteMediator(
    private val service: HomeTimelineApi,
    private val accountKey: MicroBlogKey,
    private val enableRanking: Boolean = false,
    seenTweetTracker: XQTSeenTweetTracker = XQTSeenTweetTracker(accountKey),
) : CacheableRemoteLoader<UiTimelineV2>,
    ItemAccessObserver {
    override val canJoinTimeline: Boolean get() = !enableRanking
    override val pagingKey: String = if (enableRanking) "popular_$accountKey" else "home_$accountKey"
    private val session =
        SeenTrackedTimelineSession(
            accountKey = accountKey,
            seenTweetTracker = seenTweetTracker,
            useTopCursor = enableRanking,
        )

    override fun onItemAccessed(item: UiTimelineV2) {
        session.onItemAccessed(item)
    }

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> =
        session.load(request) { cursor, requestContext, seenTweetIds ->
            service.postHomeLatestTimeline(
                request =
                    HomeTimelineGraphqlRequest(
                        variables =
                            HomeTimelineRequest(
                                count = pageSize.toLong(),
                                enableRanking = enableRanking,
                                cursor = cursor,
                                requestContext = requestContext,
                                seenTweetIds = seenTweetIds,
                            ),
                        queryId = XQTTimelineQueryIds.HOME_LATEST_TIMELINE,
                    ),
            )
        }
}

@OptIn(ExperimentalPagingApi::class)
internal class FeaturedTimelineRemoteMediator(
    private val service: HomeTimelineApi,
    private val accountKey: MicroBlogKey,
    seenTweetTracker: XQTSeenTweetTracker = XQTSeenTweetTracker(accountKey),
) : CacheableRemoteLoader<UiTimelineV2>,
    ItemAccessObserver {
    override val pagingKey: String = "featured_$accountKey"
    override val refreshGapOncePerSession = true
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
            service.postHomeTimeline(
                request =
                    HomeTimelineGraphqlRequest(
                        variables =
                            HomeTimelineRequest(
                                count = pageSize.toLong(),
                                cursor = cursor,
                                requestContext = requestContext,
                                seenTweetIds = seenTweetIds,
                            ),
                        queryId = XQTTimelineQueryIds.HOME_TIMELINE,
                    ),
            )
        }
}

@OptIn(ExperimentalPagingApi::class)
internal class BookmarkTimelineRemoteMediator(
    private val service: XQTService,
    private val accountKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = "bookmark_$accountKey"

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        val response =
            when (request) {
                PagingRequest.Refresh -> {
                    service.getBookmarks(
                        variables =
                            HomeTimelineRequest(
                                count = pageSize.toLong(),
                                requestContext = "launch",
                            ).encodeJson(),
                    )
                }

                is PagingRequest.Prepend -> {
                    return PagingResult(
                        endOfPaginationReached = true,
                    )
                }

                is PagingRequest.Append -> {
                    service.getBookmarks(
                        variables =
                            HomeTimelineRequest(
                                count = pageSize.toLong(),
                                cursor = request.nextKey,
                                requestContext = "launch",
                            ).encodeJson(),
                    )
                }
            }.body()
        val timeline =
            response
                ?.data
                ?.bookmarkTimelineV2
                ?.timeline
        val tweet = timeline?.tweets().orEmpty()

        return PagingResult(
            endOfPaginationReached = tweet.isEmpty(),
            data = tweet.mapNotNull { it.render(accountKey) },
            nextKey = timeline?.instructions.orEmpty().cursor(),
        )
    }
}
