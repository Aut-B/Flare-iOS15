package dev.dimension.flare.data.datasource.microblog

import androidx.compose.runtime.Immutable
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlin.native.HiddenFromObjC

public enum class SearchTabKind {
    Timeline,
    Gallery,
    Users,
    Hashtags,
}

@Immutable
public data class SearchTabFilterOption(
    public val id: String,
    public val title: UiText,
)

@HiddenFromObjC
@Immutable
public data class SearchTabFilter(
    public val options: ImmutableList<SearchTabFilterOption>,
    public val defaultOptionId: String,
)

@HiddenFromObjC
@Immutable
public data class SearchTab(
    public val id: String,
    public val title: UiText,
    public val kind: SearchTabKind,
    public val filter: SearchTabFilter? = null,
    public val timelineLoader: ((String?) -> RemoteLoader<UiTimelineV2>)? = null,
    public val userLoader: ((String?) -> RemoteLoader<UiProfile>)? = null,
    public val hashtagLoader: ((String?) -> RemoteLoader<UiHashtag>)? = null,
) {
    public companion object {
        public fun timeline(
            id: String,
            title: UiText,
            filter: SearchTabFilter? = null,
            loader: (String?) -> RemoteLoader<UiTimelineV2>,
        ): SearchTab =
            SearchTab(
                id = id,
                title = title,
                kind = SearchTabKind.Timeline,
                filter = filter,
                timelineLoader = loader,
            )

        public fun gallery(
            id: String,
            title: UiText,
            filter: SearchTabFilter? = null,
            loader: (String?) -> RemoteLoader<UiTimelineV2>,
        ): SearchTab =
            SearchTab(
                id = id,
                title = title,
                kind = SearchTabKind.Gallery,
                filter = filter,
                timelineLoader = loader,
            )

        public fun users(
            id: String,
            title: UiText,
            filter: SearchTabFilter? = null,
            loader: (String?) -> RemoteLoader<UiProfile>,
        ): SearchTab =
            SearchTab(
                id = id,
                title = title,
                kind = SearchTabKind.Users,
                filter = filter,
                userLoader = loader,
            )

        public fun hashtags(
            id: String,
            title: UiText,
            filter: SearchTabFilter? = null,
            loader: (String?) -> RemoteLoader<UiHashtag>,
        ): SearchTab =
            SearchTab(
                id = id,
                title = title,
                kind = SearchTabKind.Hashtags,
                filter = filter,
                hashtagLoader = loader,
            )
    }
}

@HiddenFromObjC
@Immutable
public data class SearchSuggestions(
    public val users: ImmutableList<UiProfile> = persistentListOf(),
    public val hashtags: ImmutableList<UiHashtag> = persistentListOf(),
)
