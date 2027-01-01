package dev.dimension.flare.data.datasource.microblog.datasource

import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlin.native.HiddenFromObjC

/**
 * Implemented by data sources whose profile tabs depend on remote user metadata
 * and therefore use cache-first loading with background refresh via [ProfileTabsHandler].
 */
@HiddenFromObjC
public interface DynamicProfileTabsDataSource {
    public fun profileTabLoader(
        userKey: MicroBlogKey,
        tab: CachedProfileTab,
    ): RemoteLoader<UiTimelineV2>?

    public fun isValidCachedProfileTabs(
        userKey: MicroBlogKey,
        cached: List<CachedProfileTab>,
    ): Boolean = cached.isNotEmpty()
}

@HiddenFromObjC
public fun DynamicProfileTabsDataSource.restoreProfileTabs(
    userKey: MicroBlogKey,
    cached: List<CachedProfileTab>,
): ImmutableList<ProfileTab>? {
    if (cached.isEmpty() || !isValidCachedProfileTabs(userKey, cached)) {
        return null
    }
    val seenIds = HashSet<String>(cached.size)
    return cached
        .map { tab ->
            val name = tab.name ?: return null
            if (!seenIds.add(tab.id)) {
                return null
            }
            val loader = profileTabLoader(userKey, tab) ?: return null
            ProfileTab(
                name = name,
                displayType = tab.displayType,
                showAllImagesInGallery = tab.showAllImagesInGallery,
                loader = loader,
                id = tab.id,
                parameters = tab.parameters,
            )
        }.toImmutableList()
}
