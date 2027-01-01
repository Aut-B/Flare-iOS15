package dev.dimension.flare.data.datasource.pleroma

import dev.dimension.flare.data.datasource.mastodon.MastodonDataSource
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.PostDetailTabs
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.ReactionDataSource
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.network.mastodon.api.LookupResources
import dev.dimension.flare.data.network.mastodon.api.TimelineResources
import dev.dimension.flare.data.platform.MastodonCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow

internal class PleromaDataSource(
    override val accountKey: MicroBlogKey,
    instance: String,
    credentialFlow: Flow<MastodonCredential>,
    timelineResources: TimelineResources? = null,
    lookupResources: LookupResources? = null,
) : MastodonDataSource(
        accountKey = accountKey,
        instance = instance,
        credentialFlow = credentialFlow,
        timelineResources = timelineResources,
        lookupResources = lookupResources,
    ),
    ReactionDataSource {
    override suspend fun profileTabs(userKey: MicroBlogKey): ImmutableList<ProfileTab> =
        coroutineScope {
            val includeFeaturedTagsDeferred = async { hasFeaturedTags(userKey) }
            val includeOtherUserFavouritesDeferred =
                async {
                    if (userKey == accountKey) {
                        false
                    } else {
                        profileLookupResources.lookupUser(userKey.id).pleroma?.hideFavorites == false
                    }
                }
            buildPleromaProfileTabs(
                userKey = userKey,
                includeFeaturedTags = includeFeaturedTagsDeferred.await(),
                includeOtherUserFavourites = includeOtherUserFavouritesDeferred.await(),
            )
        }

    override fun profileTabLoader(
        userKey: MicroBlogKey,
        tab: CachedProfileTab,
    ): RemoteLoader<UiTimelineV2>? =
        buildPleromaProfileTabs(
            userKey = userKey,
            includeFeaturedTags = true,
            includeOtherUserFavourites = userKey != accountKey,
        ).firstOrNull { it.toCached() == tab }?.loader

    override fun isValidCachedProfileTabs(
        userKey: MicroBlogKey,
        cached: List<CachedProfileTab>,
    ): Boolean {
        val cachedIds = cached.mapTo(mutableSetOf()) { it.id }
        return buildPleromaProfileTabs(
            userKey = userKey,
            includeFeaturedTags = false,
            includeOtherUserFavourites = false,
        ).all { it.id in cachedIds }
    }

    private fun buildPleromaProfileTabs(
        userKey: MicroBlogKey,
        includeFeaturedTags: Boolean,
        includeOtherUserFavourites: Boolean,
    ): ImmutableList<ProfileTab> =
        buildMastodonProfileTabs(
            userKey = userKey,
            includeFeaturedTags = includeFeaturedTags,
            extraTabBeforeSelfTabs =
                if (includeOtherUserFavourites) {
                    ProfileTab(
                        name = UiStrings.Favourite,
                        loader =
                            PleromaUserFavouriteTimelineRemoteMediator(
                                service = profileTimelineResources,
                                accountKey = accountKey,
                                userKey = userKey,
                            ),
                    )
                } else {
                    null
                },
        )

    override suspend fun postDetailTabs(statusKey: MicroBlogKey): PostDetailTabs? = null

    // ponytail: Keep the existing Unicode unit until the Pleroma server rule is verified; CW shares its limit.
    override fun countComposeText(
        content: String,
        spoilerText: String?,
        urlCharacters: Int,
    ): Long = content.length.toLong() + spoilerText.orEmpty().length
}
