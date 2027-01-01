package dev.dimension.flare.data.datasource.pleroma

import androidx.paging.ExperimentalPagingApi
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.mastodon.api.TimelineResources
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.mapper.render

@OptIn(ExperimentalPagingApi::class)
internal class PleromaUserFavouriteTimelineRemoteMediator(
    private val service: TimelineResources,
    private val accountKey: MicroBlogKey,
    private val userKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = pagingKey(userKey = userKey, accountKey = accountKey)

    override val supportPrepend: Boolean
        get() = true

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        val response =
            when (request) {
                PagingRequest.Refresh -> {
                    service.pleromaUserFavourites(
                        user_id = userKey.id,
                        limit = pageSize,
                    )
                }

                is PagingRequest.Prepend -> {
                    service.pleromaUserFavourites(
                        user_id = userKey.id,
                        limit = pageSize,
                        min_id = request.previousKey,
                    )
                }

                is PagingRequest.Append -> {
                    service.pleromaUserFavourites(
                        user_id = userKey.id,
                        limit = pageSize,
                        max_id = request.nextKey,
                    )
                }
            }

        return PagingResult(
            endOfPaginationReached = response.isEmpty() || response.next == null,
            data = response.render(accountKey),
            nextKey = response.next,
            previousKey = response.prev,
        )
    }

    companion object {
        fun pagingKey(
            userKey: MicroBlogKey,
            accountKey: MicroBlogKey,
        ): String = "pleroma_user_favourite_${userKey}_$accountKey"
    }
}
