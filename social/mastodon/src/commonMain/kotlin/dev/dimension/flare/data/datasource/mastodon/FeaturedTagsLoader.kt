package dev.dimension.flare.data.datasource.mastodon

import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.mastodon.MastodonException
import dev.dimension.flare.data.network.mastodon.api.LookupResources
import dev.dimension.flare.data.network.mastodon.api.model.FeaturedTag
import dev.dimension.flare.data.platform.MASTODON_PLATFORM_ID
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.bindMediaProxy
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.client.plugins.ResponseException
import io.ktor.http.encodeURLPathPart
import kotlin.time.Instant

private val UNSUPPORTED_FEATURED_TAGS_HTTP_STATUSES = setOf(404, 405, 501)

internal fun Throwable.isUnsupportedFeaturedTagsError(): Boolean =
    when (this) {
        is MastodonException -> statusCode in UNSUPPORTED_FEATURED_TAGS_HTTP_STATUSES
        is ResponseException -> response.status.value in UNSUPPORTED_FEATURED_TAGS_HTTP_STATUSES
        else -> false
    }

internal const val MASTODON_USER_TAG_PAGE_ID: String = "user_featured_tag"
internal const val MASTODON_USER_ID_PARAM: String = "userId"
internal const val MASTODON_USER_HOST_PARAM: String = "userHost"
internal const val MASTODON_TAG_PARAM: String = "tag"

internal class FeaturedTagsLoader(
    private val lookupResources: LookupResources,
    private val accountType: AccountType,
    private val host: String,
    private val userKey: MicroBlogKey,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String = pagingKey(accountType = accountType, host = host, userKey = userKey)

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        if (request != PagingRequest.Refresh) {
            return PagingResult(endOfPaginationReached = true)
        }
        val items =
            lookupResources
                .featuredTags(userKey.id)
                .mapNotNull { it.renderAsProfileCard(accountType = accountType, host = host, userKey = userKey) }
        return PagingResult(
            data = items,
            endOfPaginationReached = true,
        )
    }

    companion object {
        fun pagingKey(
            accountType: AccountType,
            host: String,
            userKey: MicroBlogKey,
        ): String {
            val scope =
                when (accountType) {
                    is AccountType.Specific -> accountType.accountKey.toString()
                    else -> "guest_$host"
                }
            return "user_featured_tags_${scope}_$userKey"
        }
    }
}

internal fun FeaturedTag.renderAsProfileCard(
    accountType: AccountType,
    host: String,
    userKey: MicroBlogKey,
): UiTimelineV2.Feed? {
    val tagName = name.trim().trimStart('#')
    if (tagName.isEmpty()) {
        return null
    }
    val displayTitle = "#$tagName"
    val canonicalUrl =
        url?.takeIf { it.isNotBlank() }
            ?: "https://$host/tags/${tagName.encodeURLPathPart()}?user=${userKey.id.encodeURLPathPart()}"
    return UiTimelineV2
        .Feed(
            title = displayTitle,
            description = null,
            url = canonicalUrl,
            createdAt = parseFeaturedTagInstant(lastStatusAt).toUi(),
            source =
                UiTimelineV2.Feed.Source(
                    name = host,
                    icon = null,
                ),
            clickEvent =
                ClickEvent.Deeplink(
                    DeeplinkRoute.Timeline.Page(
                        accountType = accountType,
                        pluginId = MASTODON_PLATFORM_ID,
                        platformId = MASTODON_PLATFORM_ID,
                        packageHash = "",
                        pageId = MASTODON_USER_TAG_PAGE_ID,
                        title = UiText.Raw(displayTitle),
                        parameters =
                            mapOf(
                                MASTODON_USER_ID_PARAM to userKey.id,
                                MASTODON_USER_HOST_PARAM to userKey.host,
                                MASTODON_TAG_PARAM to tagName,
                            ),
                    ),
                ),
            accountType = accountType,
        ).bindMediaProxy()
}

private fun parseFeaturedTagInstant(raw: String?): Instant {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) {
        return Instant.fromEpochMilliseconds(0L)
    }
    Instant.parseOrNull(trimmed)?.let { return it }
    if (trimmed.length == 10 && trimmed[4] == '-' && trimmed[7] == '-') {
        Instant.parseOrNull("${trimmed}T00:00:00Z")?.let { return it }
    }
    return Instant.fromEpochMilliseconds(0L)
}
