package dev.dimension.flare.data.datasource.misskey

import androidx.paging.ExperimentalPagingApi
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.misskey.api.AccountApi
import dev.dimension.flare.data.network.misskey.api.model.ClipsNotesRequest
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.mapper.render

@OptIn(ExperimentalPagingApi::class)
internal class ClipNotesTimelineRemoteMediator(
    private val accountKey: MicroBlogKey,
    private val accountApi: AccountApi,
    private val clipId: String,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = pagingKey(accountKey, clipId)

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
                    accountApi.clipsNotes(
                        ClipsNotesRequest(
                            clipId = clipId,
                            limit = pageSize,
                        ),
                    )
                }

                is PagingRequest.Append -> {
                    accountApi.clipsNotes(
                        ClipsNotesRequest(
                            clipId = clipId,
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
            data = response.render(accountKey),
            nextKey = nextKey.takeUnless { endOfPaginationReached },
        )
    }

    companion object {
        fun pagingKey(
            accountKey: MicroBlogKey,
            clipId: String,
        ): String = "clip_notes_${accountKey}_$clipId"
    }
}
