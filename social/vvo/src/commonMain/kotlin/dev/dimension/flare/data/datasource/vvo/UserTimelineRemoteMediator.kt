package dev.dimension.flare.data.datasource.vvo

import androidx.paging.ExperimentalPagingApi
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.network.vvo.VVOService
import dev.dimension.flare.data.network.vvo.model.FilterGroup
import dev.dimension.flare.data.network.vvo.model.TabsInfo
import dev.dimension.flare.data.platform.VVO_PLATFORM_ID
import dev.dimension.flare.data.repository.LoginExpiredException
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.vvo
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.contentPostOrNull
import dev.dimension.flare.ui.model.mapper.render

internal data class VvoProfileContainers(
    val postsContainerId: String? = null,
    val originalContainerId: String? = null,
    val mediaContainerId: String? = null,
    val videosContainerId: String? = null,
    val articlesContainerId: String? = null,
)

internal enum class VvoProfileContainerKind(
    val key: String,
) {
    Original("original"),
    Media("media"),
    Videos("videos"),
    Articles("articles"),
    ;

    fun pagingKey(
        accountKey: MicroBlogKey,
        userKey: MicroBlogKey,
        containerId: String,
    ): String = "vvo_profile_${key}_${accountKey}_${userKey}_$containerId"
}

internal fun parseVvoProfileContainers(tabsInfo: TabsInfo?): VvoProfileContainers {
    val tabs = tabsInfo?.tabs.orEmpty()
    val weiboTab = tabs.firstOrNull { it.tabType == vvo }
    val filterGroups = weiboTab?.filterGroup.orEmpty()

    fun findFilterContainer(
        suffix: String,
        fallbackNames: Set<String>,
    ): String? {
        val bySuffix =
            filterGroups.firstOrNull { group ->
                val id = group.containerid?.trim().orEmpty()
                id.isNotEmpty() && id.endsWith(suffix, ignoreCase = true)
            }
        val match =
            bySuffix
                ?: filterGroups.firstOrNull { group ->
                    val id = group.containerid?.trim().orEmpty()
                    id.isNotEmpty() && group.matchesName(fallbackNames)
                }
        return match?.containerid?.trim()?.takeIf { it.isNotEmpty() }
    }

    val videoTabFallback =
        tabs
            .firstOrNull { tab ->
                tab.hidden != 1L &&
                    (
                        tab.tabType.equals("video", ignoreCase = true) ||
                            tab.tabKey.equals("video", ignoreCase = true)
                    ) &&
                    !tab.containerid.isNullOrBlank()
            }?.containerid
            ?.trim()

    return VvoProfileContainers(
        postsContainerId = weiboTab?.containerid?.trim()?.takeIf { it.isNotEmpty() },
        originalContainerId = findFilterContainer("WEIBO_SECOND_PROFILE_WEIBO_ORI", setOf("原创", "原創")),
        mediaContainerId = findFilterContainer("WEIBO_SECOND_PROFILE_WEIBO_PIC", setOf("图片", "圖片")),
        videosContainerId =
            findFilterContainer("WEIBO_SECOND_PROFILE_WEIBO_VIDEO", setOf("视频", "影片"))
                ?: videoTabFallback,
        articlesContainerId = findFilterContainer("WEIBO_SECOND_PROFILE_WEIBO_ARTICLE", setOf("文章")),
    )
}

private fun FilterGroup.matchesName(names: Set<String>): Boolean =
    name?.trim() in names || title?.trim() in names

@OptIn(ExperimentalPagingApi::class)
internal class UserTimelineRemoteMediator(
    private val userKey: MicroBlogKey,
    private val service: VVOService,
    private val accountKey: MicroBlogKey,
    private val mediaOnly: Boolean,
    initialContainerId: String? = null,
    customPagingKey: String? = null,
) : CacheableRemoteLoader<UiTimelineV2> {
    override val pagingKey: String =
        customPagingKey ?: buildString {
            append("user_timeline")
            if (mediaOnly) {
                append("_mediaOnly")
            }
            append(accountKey.toString())
            append(userKey.toString())
        }

    private var containerid: String? = initialContainerId?.trim()?.takeIf { it.isNotEmpty() }
    private var filterMediaClientSide: Boolean = false

    override suspend fun load(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiTimelineV2> {
        if (request is PagingRequest.Prepend) {
            return PagingResult(
                endOfPaginationReached = true,
            )
        }

        val config = service.config()
        if (config.data?.login != true) {
            throw LoginExpiredException(
                accountKey = accountKey,
                platformId = VVO_PLATFORM_ID,
            )
        }

        if (containerid == null) {
            val containers =
                parseVvoProfileContainers(
                    service
                        .getContainerIndex(type = "uid", value = userKey.id)
                        .data
                        ?.tabsInfo,
                )
            if (mediaOnly) {
                if (containers.mediaContainerId != null) {
                    containerid = containers.mediaContainerId
                    filterMediaClientSide = false
                } else {
                    containerid = containers.postsContainerId
                    filterMediaClientSide = true
                }
            } else {
                containerid = containers.postsContainerId
            }
        }

        val resolvedContainerId =
            containerid
                ?: return PagingResult(
                    endOfPaginationReached = true,
                )

        val response =
            when (request) {
                PagingRequest.Refresh -> {
                    service.getContainerIndex(
                        type = "uid",
                        value = userKey.id,
                        containerId = resolvedContainerId,
                    )
                }

                is PagingRequest.Prepend -> {
                    return PagingResult(
                        endOfPaginationReached = true,
                    )
                }

                is PagingRequest.Append -> {
                    when {
                        request.nextKey.startsWith(PAGE_CURSOR_PREFIX) -> {
                            val page = request.nextKey.removePrefix(PAGE_CURSOR_PREFIX).toIntOrNull()
                            service.getContainerIndex(
                                type = "uid",
                                value = userKey.id,
                                containerId = resolvedContainerId,
                                page = page,
                                openApp = 0,
                            )
                        }

                        else -> {
                            service.getContainerIndex(
                                type = "uid",
                                value = userKey.id,
                                containerId = resolvedContainerId,
                                sinceId = request.nextKey.removePrefix(SINCE_ID_CURSOR_PREFIX),
                            )
                        }
                    }
                }
            }

        val statuses =
            response.data
                ?.cards
                ?.flatMap { card ->
                    listOfNotNull(card.mblog) +
                        card.cardGroup?.mapNotNull { it.mblog }.orEmpty()
                }.orEmpty()

        val rendered = statuses.map { it.render(accountKey) }
        val data =
            if (mediaOnly && filterMediaClientSide) {
                rendered.filter { it.contentPostOrNull()?.images?.isNotEmpty() == true }
            } else {
                rendered
            }

        val cardlistInfo = response.data?.cardlistInfo
        val nextKey =
            when {
                cardlistInfo?.sinceID != null -> "$SINCE_ID_CURSOR_PREFIX${cardlistInfo.sinceID}"
                cardlistInfo?.page != null -> "$PAGE_CURSOR_PREFIX${cardlistInfo.page}"
                else -> null
            }
        val endOfPaginationReached =
            statuses.isEmpty() ||
                nextKey == null ||
                (request is PagingRequest.Append && nextKey == request.nextKey)

        return PagingResult(
            endOfPaginationReached = endOfPaginationReached,
            data = data,
            nextKey = nextKey.takeUnless { endOfPaginationReached },
        )
    }

    private companion object {
        const val SINCE_ID_CURSOR_PREFIX = "since_id:"
        const val PAGE_CURSOR_PREFIX = "page:"
    }
}
