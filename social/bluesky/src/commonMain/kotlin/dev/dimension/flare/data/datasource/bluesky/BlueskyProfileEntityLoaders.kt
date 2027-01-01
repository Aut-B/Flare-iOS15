package dev.dimension.flare.data.datasource.bluesky

import app.bsky.feed.GeneratorView
import app.bsky.feed.GetActorFeedsQueryParams
import app.bsky.graph.GetActorStarterPacksQueryParams
import app.bsky.graph.GetListsQueryParams
import app.bsky.graph.ListView
import app.bsky.graph.StarterPackViewBasic
import app.bsky.graph.Token
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.platform.BLUESKY_PLATFORM_ID
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.bindMediaProxy
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.route.DeeplinkRoute
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import sh.christian.ozone.BlueskyApi
import sh.christian.ozone.api.Did

internal const val BLUESKY_FEED_PAGE_ID: String = "feed"
internal const val BLUESKY_LIST_PAGE_ID: String = "list"
internal const val BLUESKY_URI_PARAM: String = "uri"

internal class BlueskyUserFeedsLoader(
    private val getService: suspend () -> BlueskyApi,
    private val accountKey: MicroBlogKey,
    private val userKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = "user_feeds_${accountKey}_$userKey"

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        val cursor =
            when (request) {
                PagingRequest.Refresh -> null
                is PagingRequest.Prepend -> return PagingResult(endOfPaginationReached = true)
                is PagingRequest.Append -> request.nextKey
            }
        val response =
            getService()
                .getActorFeeds(
                    GetActorFeedsQueryParams(
                        actor = Did(did = userKey.id),
                        limit = pageSize.toLong().coerceIn(1L, 100L),
                        cursor = cursor,
                    ),
                ).requireResponse()

        return PagingResult(
            endOfPaginationReached = response.cursor == null,
            data = response.feeds.map { it.renderAsProfileCard(accountKey) },
            nextKey = response.cursor,
        )
    }
}

internal class BlueskyUserListsLoader(
    private val getService: suspend () -> BlueskyApi,
    private val accountKey: MicroBlogKey,
    private val userKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = "user_lists_${accountKey}_$userKey"

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        val cursor =
            when (request) {
                PagingRequest.Refresh -> null
                is PagingRequest.Prepend -> return PagingResult(endOfPaginationReached = true)
                is PagingRequest.Append -> request.nextKey
            }
        val response =
            getService()
                .getLists(
                    GetListsQueryParams(
                        actor = Did(did = userKey.id),
                        limit = pageSize.toLong().coerceIn(1L, 100L),
                        cursor = cursor,
                    ),
                ).requireResponse()

        return PagingResult(
            endOfPaginationReached = response.cursor == null,
            data = response.lists.map { it.renderAsProfileCard(accountKey) },
            nextKey = response.cursor,
        )
    }
}

internal class BlueskyUserStarterPacksLoader(
    private val getService: suspend () -> BlueskyApi,
    private val accountKey: MicroBlogKey,
    private val userKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = "user_starter_packs_${accountKey}_$userKey"

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        val cursor =
            when (request) {
                PagingRequest.Refresh -> null
                is PagingRequest.Prepend -> return PagingResult(endOfPaginationReached = true)
                is PagingRequest.Append -> request.nextKey
            }
        val response =
            getService()
                .getActorStarterPacks(
                    GetActorStarterPacksQueryParams(
                        actor = Did(did = userKey.id),
                        limit = pageSize.toLong().coerceIn(1L, 100L),
                        cursor = cursor,
                    ),
                ).requireResponse()

        return PagingResult(
            endOfPaginationReached = response.cursor == null,
            data = response.starterPacks.map { it.renderAsProfileCard(accountKey) },
            nextKey = response.cursor,
        )
    }
}

internal fun GeneratorView.renderAsProfileCard(accountKey: MicroBlogKey): UiTimelineV2.Feed {
    val actorSegment = bskyActorSegment(creator.handle.handle, creator.did.did)
    val rkey = uri.atUri.substringAfterLast('/')
    val webUrl = "https://bsky.app/profile/$actorSegment/feed/$rkey"
    return UiTimelineV2
        .Feed(
            title = displayName,
            description = description?.takeIf { it.isNotBlank() },
            url = webUrl,
            createdAt = indexedAt.toUi(),
            source = bskyCreatorSource(creator.displayName, actorSegment, creator.avatar?.uri),
            media = avatar?.uri?.toUiImage(),
            clickEvent =
                ClickEvent.Deeplink(
                    bskyTimelinePageRoute(
                        accountKey = accountKey,
                        pageId = BLUESKY_FEED_PAGE_ID,
                        title = displayName,
                        uri = uri.atUri,
                    ),
                ),
            accountType = AccountType.Specific(accountKey),
        ).bindMediaProxy()
}

internal fun ListView.renderAsProfileCard(accountKey: MicroBlogKey): UiTimelineV2.Feed {
    val actorSegment = bskyActorSegment(creator.handle.handle, creator.did.did)
    val rkey = uri.atUri.substringAfterLast('/')
    val webUrl = "https://bsky.app/profile/$actorSegment/lists/$rkey"
    val clickEvent =
        if (purpose == Token.Curatelist || purpose == Token.Referencelist) {
            ClickEvent.Deeplink(
                bskyTimelinePageRoute(
                    accountKey = accountKey,
                    pageId = BLUESKY_LIST_PAGE_ID,
                    title = name,
                    uri = uri.atUri,
                ),
            )
        } else {
            ClickEvent.Deeplink(DeeplinkRoute.OpenLinkDirectly(webUrl))
        }
    return UiTimelineV2
        .Feed(
            title = name,
            description = description?.takeIf { it.isNotBlank() },
            url = webUrl,
            createdAt = indexedAt.toUi(),
            source = bskyCreatorSource(creator.displayName, actorSegment, creator.avatar?.uri),
            media = avatar?.uri?.toUiImage(),
            clickEvent = clickEvent,
            accountType = AccountType.Specific(accountKey),
        ).bindMediaProxy()
}

internal fun StarterPackViewBasic.renderAsProfileCard(accountKey: MicroBlogKey): UiTimelineV2.Feed {
    val actorSegment = bskyActorSegment(creator.handle.handle, creator.did.did)
    val rkey = uri.atUri.substringAfterLast('/')
    val webUrl = "https://bsky.app/starter-pack/$actorSegment/$rkey"
    val recordObject = runCatching { record.decodeAs<JsonObject>() }.getOrNull()
    val title = recordObject?.get("name")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: rkey
    val description = recordObject?.get("description")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    val listUri = recordObject?.get("list")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    val clickEvent =
        if (listUri != null) {
            ClickEvent.Deeplink(
                bskyTimelinePageRoute(
                    accountKey = accountKey,
                    pageId = BLUESKY_LIST_PAGE_ID,
                    title = title,
                    uri = listUri,
                ),
            )
        } else {
            ClickEvent.Deeplink(DeeplinkRoute.OpenLinkDirectly(webUrl))
        }
    return UiTimelineV2
        .Feed(
            title = title,
            description = description,
            url = webUrl,
            createdAt = indexedAt.toUi(),
            source = bskyCreatorSource(creator.displayName, actorSegment, creator.avatar?.uri),
            clickEvent = clickEvent,
            accountType = AccountType.Specific(accountKey),
        ).bindMediaProxy()
}

private fun bskyActorSegment(
    handle: String,
    did: String,
): String = handle.ifBlank { did }

private fun bskyCreatorSource(
    displayName: String?,
    actorSegment: String,
    avatarUrl: String?,
): UiTimelineV2.Feed.Source =
    UiTimelineV2.Feed.Source(
        name = displayName?.takeIf { it.isNotBlank() } ?: "@$actorSegment",
        icon = avatarUrl,
    )

private fun bskyTimelinePageRoute(
    accountKey: MicroBlogKey,
    pageId: String,
    title: String,
    uri: String,
): DeeplinkRoute.Timeline.Page =
    DeeplinkRoute.Timeline.Page(
        accountType = AccountType.Specific(accountKey),
        pluginId = BLUESKY_PLATFORM_ID,
        platformId = BLUESKY_PLATFORM_ID,
        packageHash = "",
        pageId = pageId,
        title = UiText.Raw(title),
        parameters = mapOf(BLUESKY_URI_PARAM to uri),
    )
