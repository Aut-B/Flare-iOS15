package dev.dimension.flare.data.datasource.fanbox

import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.fanbox.FanboxCommentItem
import dev.dimension.flare.data.network.fanbox.FanboxCommentListResponse
import dev.dimension.flare.data.network.fanbox.FanboxCursor
import dev.dimension.flare.data.network.fanbox.FanboxPostPage
import dev.dimension.flare.data.network.fanbox.FanboxService
import dev.dimension.flare.data.network.fanbox.toFanboxCursor
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.bindMediaProxy
import io.ktor.http.Url
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

internal abstract class FanboxTimelineLoader(
    protected val service: FanboxService,
    protected val accountKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        if (request is PagingRequest.Prepend) {
            return PagingResult(endOfPaginationReached = true)
        }

        val response =
            when (request) {
                PagingRequest.Refresh -> loadPage(pageSize, null)
                is PagingRequest.Append -> loadPage(pageSize, request.nextKey)
                is PagingRequest.Prepend -> error("Handled above")
            }

        val mediaAuth = service.fanboxMediaAuth()
        return PagingResult(
            data =
                response
                    .items
                    .map {
                        it.toUiTimeline(
                            accountKey = accountKey,
                            mediaAuth = mediaAuth,
                        )
                    },
            nextKey = response.nextKey,
            endOfPaginationReached = response.nextKey == null,
        )
    }

    protected abstract suspend fun loadPage(
        pageSize: Int,
        nextKey: String?,
    ): FanboxPostPage
}

internal class FanboxHomeTimelineLoader(
    service: FanboxService,
    accountKey: MicroBlogKey,
) : FanboxTimelineLoader(service, accountKey) {
    override val pagingKey: String = "fanbox_home_$accountKey"
    override val canJoinTimeline: Boolean = true

    override suspend fun loadPage(
        pageSize: Int,
        nextKey: String?,
    ): FanboxPostPage {
        val cursor = nextKey?.toFanboxCursor()
        val response =
            service.listHomePosts(
                limit = (cursor?.limit ?: pageSize).coerceAtLeast(1),
                firstPublishedDatetime = cursor?.firstPublishedDatetime,
                maxPublishedDatetime = cursor?.maxPublishedDatetime,
                firstId = cursor?.firstId,
                maxId = cursor?.maxId,
            )
        return FanboxPostPage(
            items = response.body.items,
            nextKey = response.body.nextUrl,
        )
    }
}

internal class FanboxSupportedTimelineLoader(
    service: FanboxService,
    accountKey: MicroBlogKey,
) : FanboxTimelineLoader(service, accountKey) {
    override val pagingKey: String = "fanbox_supported_$accountKey"
    override val canJoinTimeline: Boolean = true

    override suspend fun loadPage(
        pageSize: Int,
        nextKey: String?,
    ): FanboxPostPage {
        val cursor = nextKey?.toFanboxCursor()
        val response =
            service.listSupportingPosts(
                limit = (cursor?.limit ?: pageSize).coerceAtLeast(1),
                firstPublishedDatetime = cursor?.firstPublishedDatetime,
                maxPublishedDatetime = cursor?.maxPublishedDatetime,
                firstId = cursor?.firstId,
                maxId = cursor?.maxId,
            )
        return FanboxPostPage(
            items = response.body.items,
            nextKey = response.body.nextUrl,
        )
    }
}

internal class FanboxCreatorTimelineLoader(
    service: FanboxService,
    accountKey: MicroBlogKey,
    private val creatorKey: MicroBlogKey,
) : FanboxTimelineLoader(service, accountKey) {
    override val pagingKey: String = "fanbox_creator_${creatorKey.id}_$accountKey"

    override suspend fun loadPage(
        pageSize: Int,
        nextKey: String?,
    ): FanboxPostPage {
        val creatorId = creatorKey.resolveCreatorId() ?: return FanboxPostPage(emptyList(), null)
        val currentPage: String
        val nextPageKey: String?
        if (nextKey == null) {
            val pages = service.paginateCreatorPosts(creatorId = creatorId).body.pageUrls
            currentPage = pages.firstOrNull() ?: return FanboxPostPage(emptyList(), null)
            nextPageKey = encodeCreatorRemainingPages(pages.drop(1))
        } else if (nextKey.startsWith("[")) {
            val remaining = decodeCreatorRemainingPages(nextKey)
            currentPage = remaining.firstOrNull() ?: return FanboxPostPage(emptyList(), null)
            nextPageKey = encodeCreatorRemainingPages(remaining.drop(1))
        } else if (nextKey.startsWith("http://", ignoreCase = true) || nextKey.startsWith("https://", ignoreCase = true)) {
            currentPage = nextKey
            val pages = service.paginateCreatorPosts(creatorId = creatorId).body.pageUrls
            nextPageKey = encodeCreatorRemainingPages(remainingPagesAfterLegacyUrl(pages, nextKey))
        } else {
            return FanboxPostPage(emptyList(), null)
        }

        val cursor = currentPage.toFanboxCursor()
        val response =
            service.listCreatorPosts(
                creatorId = creatorId,
                limit = (cursor.limit ?: pageSize).coerceAtLeast(1),
                firstPublishedDatetime = cursor.firstPublishedDatetime,
                maxPublishedDatetime = cursor.maxPublishedDatetime,
                firstId = cursor.firstId,
                maxId = cursor.maxId,
            )
        return FanboxPostPage(
            items = response.body.posts,
            nextKey = nextPageKey,
        )
    }

    private suspend fun MicroBlogKey.resolveCreatorId(): String? =
        if (this == accountKey) {
            service
                .credentialWithCsrf()
                .creatorId
                ?.takeIf { it.isNotBlank() }
        } else {
            id
        }
}

internal suspend fun FanboxService.resolveCreatorIdForProfile(
    accountKey: MicroBlogKey,
    creatorKey: MicroBlogKey,
): String? =
    if (creatorKey == accountKey) {
        val current = currentCredential()
        current.creatorId?.takeIf { it.isNotBlank() }
            ?: if (current.isCreator) {
                credentialWithCsrf().creatorId?.takeIf { it.isNotBlank() }
            } else {
                null
            }
    } else {
        creatorKey.id.takeIf { it.isNotBlank() }
    }

internal class FanboxCreatorPlansLoader(
    private val service: FanboxService,
    private val accountKey: MicroBlogKey,
    private val creatorKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = pagingKey(creatorKey = creatorKey, accountKey = accountKey)

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        if (request != PagingRequest.Refresh) {
            return PagingResult(endOfPaginationReached = true)
        }
        val creatorId =
            service.resolveCreatorIdForProfile(
                accountKey = accountKey,
                creatorKey = creatorKey,
            ) ?: return PagingResult(endOfPaginationReached = true)

        val plans = service.listCreatorPlans(creatorId = creatorId).body.plans
        val mediaAuth = service.fanboxMediaAuth()
        return PagingResult(
            data =
                plans.map {
                    it.toUiTimeline(
                        accountKey = accountKey,
                        fallbackCreatorId = creatorId,
                        mediaAuth = mediaAuth,
                    )
                },
            endOfPaginationReached = true,
        )
    }

    companion object {
        fun pagingKey(
            creatorKey: MicroBlogKey,
            accountKey: MicroBlogKey,
        ): String = "fanbox_creator_plans_${creatorKey.id}_$accountKey"
    }
}

private fun encodeCreatorRemainingPages(pages: List<String>): String? =
    pages
        .takeIf { it.isNotEmpty() }
        ?.let { JSON.encodeToString(ListSerializer(String.serializer()), it) }

private fun decodeCreatorRemainingPages(nextKey: String): List<String> =
    try {
        JSON.decodeFromString(ListSerializer(String.serializer()), nextKey)
    } catch (_: SerializationException) {
        emptyList()
    }

private fun remainingPagesAfterLegacyUrl(
    pages: List<String>,
    currentPageUrl: String,
): List<String> {
    val exactIndex = pages.indexOf(currentPageUrl)
    if (exactIndex >= 0) {
        return pages.drop(exactIndex + 1)
    }
    val currentCursor = currentPageUrl.toFanboxCursor()
    if (currentCursor.maxPublishedDatetime == null) {
        return emptyList()
    }
    val fallbackIndex = pages.indexOfFirst { it.toFanboxCursor().isStrictlyOlderThan(currentCursor) }
    return if (fallbackIndex >= 0) pages.drop(fallbackIndex) else emptyList()
}

private fun FanboxCursor.isStrictlyOlderThan(other: FanboxCursor): Boolean {
    val maxDate = maxPublishedDatetime ?: return false
    val otherDate = other.maxPublishedDatetime ?: return false
    if (maxDate != otherDate) return maxDate < otherDate
    val id = maxId?.toLongOrNull() ?: return false
    val otherId = other.maxId?.toLongOrNull() ?: return false
    return id < otherId
}

internal class FanboxSearchTimelineLoader(
    service: FanboxService,
    accountKey: MicroBlogKey,
    private val query: String,
) : FanboxTimelineLoader(service, accountKey) {
    override val pagingKey: String = "fanbox_search_${query}_$accountKey"

    override suspend fun loadPage(
        pageSize: Int,
        nextKey: String?,
    ): FanboxPostPage {
        val page = nextKey?.toIntOrNull() ?: 0
        val response =
            service.listTaggedPosts(
                tag = query.trimStart('#'),
                page = page,
            )
        return FanboxPostPage(
            items = response.body.items,
            nextKey =
                response.body.nextUrl?.let { url ->
                    Url(url).parameters["page"]
                },
        )
    }
}

internal class FanboxStatusDetailLoader(
    private val service: FanboxService,
    private val accountKey: MicroBlogKey,
    private val statusKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = "fanbox_status_${statusKey}_$accountKey"

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        if (request != PagingRequest.Refresh) {
            return PagingResult(endOfPaginationReached = true)
        }
        val post = service.postInfo(postId = statusKey.id).body
        val mediaAuth = service.fanboxMediaAuth()
        return PagingResult(
            data =
                listOf(
                    post.toUiTimeline(
                        accountKey = accountKey,
                        mediaAuth = mediaAuth,
                    ),
                ),
            endOfPaginationReached = true,
        )
    }
}

internal class FanboxCommentsLoader(
    private val service: FanboxService,
    private val accountKey: MicroBlogKey,
    private val statusKey: MicroBlogKey,
    private val fetchComments: suspend (postId: String, offset: Int, limit: Int) -> FanboxCommentListResponse =
        service::getComments,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = "fanbox_comments_${statusKey}_$accountKey"

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        if (request is PagingRequest.Prepend) {
            return PagingResult(endOfPaginationReached = true)
        }

        val (comments, nextKey) =
            when (request) {
                PagingRequest.Refresh -> loadCommentPage(pageSize = pageSize, nextKey = null)
                is PagingRequest.Append -> loadCommentPage(pageSize = pageSize, nextKey = request.nextKey)
                is PagingRequest.Prepend -> error("Handled above")
            }

        val mediaAuth = service.fanboxMediaAuth()
        return PagingResult(
            data =
                comments.map { comment ->
                    val post =
                        comment.toUiTimeline(
                            accountKey = accountKey,
                            postKey = statusKey,
                            mediaAuth = mediaAuth,
                        )
                    val replies =
                        comment.replies
                            .map { reply ->
                                reply.toUiTimeline(
                                    accountKey = accountKey,
                                    postKey = statusKey,
                                    mediaAuth = mediaAuth,
                                )
                            }.distinctBy { it.statusKey }
                            .toImmutableList()
                    if (replies.isNotEmpty()) {
                        UiTimelineV2
                            .TimelinePostItem(
                                post = post,
                                presentation =
                                    UiTimelineV2.PostPresentation(
                                        replyPreview = UiTimelineV2.ReplyPreview(items = replies, totalCount = replies.size.toLong()),
                                    ),
                            ).bindMediaProxy()
                    } else {
                        post
                    }
                },
            nextKey = nextKey,
            endOfPaginationReached = nextKey == null,
        )
    }

    private suspend fun loadCommentPage(
        pageSize: Int,
        nextKey: String?,
    ): Pair<List<FanboxCommentItem>, String?> {
        val offset = nextKey?.toIntOrNull() ?: 0
        val response =
            fetchComments(
                statusKey.id,
                offset,
                pageSize.coerceAtLeast(1),
            )
        val commentList = response.body.commentList ?: return emptyList<FanboxCommentItem>() to null
        val nextOffset =
            commentList.nextUrl?.let { url ->
                Url(url).parameters["offset"]
            }
        val comments = commentList.items
        return comments to nextOffset
    }
}

internal class FanboxRecommendedCreatorsTimelineLoader(
    private val service: FanboxService,
    private val accountKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = "fanbox_recommended_creators_$accountKey"

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        if (request != PagingRequest.Refresh) {
            return PagingResult(endOfPaginationReached = true)
        }
        val creators = service.listRecommendedCreators(limit = pageSize.coerceAtLeast(1)).body.creators
        val mediaAuth = service.fanboxMediaAuth()
        return PagingResult(
            data =
                creators.map {
                    it.toUiTimeline(
                        accountKey = accountKey,
                        mediaAuth = mediaAuth,
                    )
                },
            endOfPaginationReached = true,
        )
    }
}
