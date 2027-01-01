package dev.dimension.flare.data.datasource.misskey

import androidx.paging.ExperimentalPagingApi
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.misskey.api.UsersApi
import dev.dimension.flare.data.network.misskey.api.model.UsersClipsRequest
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.mapper.render

internal const val MISSKEY_CLIP_PAGE_ID: String = "clip"
internal const val MISSKEY_CLIP_ID_PARAM: String = "clipId"

@OptIn(ExperimentalPagingApi::class)
internal class UserClipsTimelineRemoteMediator(
    private val accountKey: MicroBlogKey,
    private val usersApi: UsersApi,
    private val userKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = pagingKey(accountKey, userKey)

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        val response =
            when (request) {
                is PagingRequest.Prepend -> {
                    return PagingResult(
                        endOfPaginationReached = true,
                    )
                }

                PagingRequest.Refresh -> {
                    usersApi.usersClips(
                        UsersClipsRequest(
                            userId = userKey.id,
                            limit = pageSize,
                        ),
                    )
                }

                is PagingRequest.Append -> {
                    usersApi.usersClips(
                        UsersClipsRequest(
                            userId = userKey.id,
                            limit = pageSize,
                            untilId = request.nextKey,
                        ),
                    )
                }
            }

        val nextKey = response.lastOrNull()?.id
        val endOfPaginationReached =
            response.isEmpty() || (request is PagingRequest.Append && nextKey == request.nextKey)

        return PagingResult(
            endOfPaginationReached = endOfPaginationReached,
            data = response.map { it.render(accountKey) },
            nextKey = nextKey.takeUnless { endOfPaginationReached },
        )
    }

    companion object {
        fun pagingKey(
            accountKey: MicroBlogKey,
            userKey: MicroBlogKey,
        ): String = "user_clips_${accountKey}_$userKey"
    }
}
