package dev.dimension.flare.data.model

import dev.dimension.flare.data.model.appearance.AppearanceKeys
import kotlinx.serialization.Serializable

/**
 * Legacy v1 appearance settings model kept only for migrating old persisted data.
 * New code should use the appearance bag / patch based settings model instead.
 */
@Serializable
internal data class AppearanceSettings(
    val theme: Theme = Theme.SYSTEM,
    val dynamicTheme: Boolean = true,
    val colorSeed: ULong = 0x02EBD2u,
    val avatarShape: AvatarShape = AvatarShape.CIRCLE,
    @Deprecated(
        "Use postActionStyle instead",
        ReplaceWith("postActionStyle"),
        DeprecationLevel.ERROR,
    )
    val showActions: Boolean = true,
    val pureColorMode: Boolean = true,
    val showNumbers: Boolean = true,
    val showLinkPreview: Boolean = true,
    val showMedia: Boolean = true,
    val showSensitiveContent: Boolean = false,
    val videoAutoplay: VideoAutoplay = VideoAutoplay.WIFI,
    val expandMediaSize: Boolean = true,
    val compatLinkPreview: Boolean = false,
    val fontSizeDiff: Float = 0f,
    val lineHeightDiff: Float = 0f,
    val showComposeInHomeTimeline: Boolean = true,
    val bottomBarStyle: BottomBarStyle = BottomBarStyle.Classic,
    val bottomBarBehavior: BottomBarBehavior = BottomBarBehavior.MinimizeOnScroll,
    val inAppBrowser: Boolean = true,
    val fullWidthPost: Boolean = false,
    val postActionStyle: PostActionStyle = AppearanceKeys.PostActionStyle.default,
    val absoluteTimestamp: Boolean = false,
    val showPlatformLogo: Boolean = true,
    val timelineDisplayMode: TimelineDisplayMode = TimelineDisplayMode.Plain,
) {
    companion object {
        // for iOS
        val Default: AppearanceSettings = AppearanceSettings()
    }
}

@Serializable
public enum class PostActionStyle {
    Hidden,
    LeftAligned,
    RightAligned,
    Stretch,
}

@Serializable
public enum class BottomBarStyle {
    Floating,
    Classic,
}

@Serializable
public enum class BottomBarBehavior {
    AlwaysShow,
    HideOnScroll,
    MinimizeOnScroll,
}

@Serializable
public enum class Theme {
    LIGHT,
    DARK,
    SYSTEM,
}

@Serializable
public enum class AvatarShape {
    CIRCLE,
    SQUARE,
}

@Serializable
public enum class VideoAutoplay {
    ALWAYS,
    WIFI,
    NEVER,
}

@Serializable
public enum class TimelineDisplayMode {
    Card,
    Plain,
    Gallery,
}

@Serializable
public enum class PostMediaLayout {
    Grid,
    Carousel,
}

@Serializable
public enum class TimelineMediaLayout {
    Grid,
    Carousel,
    Auto,
    ;

    public val allowsGrid: Boolean
        get() = this != Carousel

    public fun resolve(preferred: PostMediaLayout): PostMediaLayout =
        when (this) {
            Grid -> PostMediaLayout.Grid
            Carousel -> PostMediaLayout.Carousel
            Auto -> preferred
        }
}

@Serializable
public enum class GalleryContentDisplay {
    Auto,
    Show,
    Hide,
    ;

    public fun resolve(preferred: Boolean): Boolean =
        when (this) {
            Auto -> preferred
            Show -> true
            Hide -> false
        }
}
