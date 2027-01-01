package dev.dimension.flare.data.datasource.mastodon

import dev.dimension.flare.data.datasource.microblog.SearchSuggestions
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.network.mastodon.api.SearchResources
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.mapper.render
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException

private const val MAX_SEARCH_SUGGESTIONS = 5

internal class SearchHashtagPagingSource(
    private val service: SearchResources,
    private val query: String,
) : RemoteLoader<UiHashtag> {
    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiHashtag> {
        if (request is PagingRequest.Prepend) {
            return PagingResult(endOfPaginationReached = true)
        }

        val offset =
            when (request) {
                PagingRequest.Refresh -> 0
                is PagingRequest.Append -> request.nextKey.toIntOrNull() ?: 0
                is PagingRequest.Prepend -> error("Handled above")
            }
        val hashtags =
            service
                .searchV2(
                    query = query,
                    type = "hashtags",
                    limit = pageSize,
                    offset = offset,
                ).hashtags
                .orEmpty()
        val data =
            hashtags.mapNotNull { hashtag ->
                val name = hashtag.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                UiHashtag(
                    hashtag = name,
                    description = null,
                    searchContent = "#$name",
                )
            }
        val nextOffset = offset + hashtags.size
        return PagingResult(
            data = data,
            nextKey = if (hashtags.size < pageSize) null else nextOffset.toString(),
            endOfPaginationReached = hashtags.size < pageSize,
        )
    }
}

internal suspend fun loadMastodonSearchSuggestions(
    service: SearchResources,
    query: String,
    host: String,
    accountKey: MicroBlogKey?,
    limit: Int = MAX_SEARCH_SUGGESTIONS,
): SearchSuggestions {
    if (query.isBlank()) return SearchSuggestions()
    return try {
        val result =
            service.searchV2(
                query = query,
                type = null,
                limit = limit,
            )
        val users =
            result.accounts
                .orEmpty()
                .asSequence()
                .take(limit)
                .map { it.render(accountKey = accountKey, host = host) }
                .toImmutableList()
        val hashtags =
            result.hashtags
                .orEmpty()
                .asSequence()
                .mapNotNull { tag ->
                    val name = tag.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    UiHashtag(
                        hashtag = name,
                        description = null,
                        searchContent = "#$name",
                    )
                }.take(limit)
                .toImmutableList()
        SearchSuggestions(
            users = users,
            hashtags = hashtags,
        )
    } catch (cause: CancellationException) {
        throw cause
    } catch (_: Exception) {
        SearchSuggestions()
    }
}
