import KotlinSharedUI
import UIKit
import FlareAppleUI

@MainActor
struct StatusUIKitAppearance: Equatable {
    let preferredContentSizeCategory: UIContentSizeCategory
    let preferredContentSizeCategoryID: String
    let postLineSpacing: PostLineSpacing
    let fullWidthPost: Bool
    let avatarShape: AvatarShape
    let avatarShapeID: String
    let showPlatformLogo: Bool
    let absoluteTimestamp: Bool
    let postActionStyle: PostActionStyle
    let postActionStyleID: String
    let postActionLayout: PostActionLayoutConfig
    let postActionLayoutID: String
    let postActionFixedWidth: Bool
    let showNumbers: Bool
    let showMedia: Bool
    let showSensitiveContent: Bool
    let expandContentWarning: Bool
    let showLinkPreview: Bool
    let compatLinkPreview: Bool
    let showEmojiReactions: Bool
    let expandMediaSize: Bool
    let limitSingleMediaHeight: Bool
    let limitMediaGridToNine: Bool
    let mediaLayout: TimelineMediaLayout
    let mediaLayoutID: String
    let aiAgentEnabled: Bool
    let showOriginalWithTranslation: Bool
    let usesSemanticMessageIconTint: Bool
    var singleMediaMaxHeight: CGFloat?

    init(
        timeline: TimelineAppearance,
        preferredContentSizeCategory: UIContentSizeCategory? = nil,
        baseContentSizeCategory: UIContentSizeCategory = .large,
        fontSizeDiff: Float = 0,
        postLineSpacing: PostLineSpacing = .standard,
        showOriginalWithTranslation: Bool = false,
        usesSemanticMessageIconTint: Bool = false
    ) {
        self.preferredContentSizeCategory = preferredContentSizeCategory
            .map(FlareDynamicType.normalized)
            ?? FlareDynamicType.adjusted(baseContentSizeCategory, fontSizeDiff: fontSizeDiff)
        preferredContentSizeCategoryID = self.preferredContentSizeCategory.rawValue
        self.postLineSpacing = postLineSpacing
        fullWidthPost = timeline.fullWidthPost
        avatarShape = timeline.avatarShape
        avatarShapeID = timeline.avatarShape.name
        showPlatformLogo = timeline.showPlatformLogo
        absoluteTimestamp = timeline.absoluteTimestamp
        postActionStyle = timeline.postActionStyle
        postActionStyleID = timeline.postActionStyle.name
        postActionLayout = timeline.postActionLayout
        postActionLayoutID = PostActionLayoutHelpers.shared.signature(config: timeline.postActionLayout)
        postActionFixedWidth = timeline.postActionFixedWidth
        showNumbers = timeline.showNumbers
        showMedia = timeline.showMedia
        showSensitiveContent = timeline.showSensitiveContent
        expandContentWarning = timeline.expandContentWarning
        showLinkPreview = timeline.showLinkPreview
        compatLinkPreview = timeline.compatLinkPreview
        showEmojiReactions = timeline.showEmojiReactions
        expandMediaSize = timeline.expandMediaSize
        limitSingleMediaHeight = timeline.limitSingleMediaHeight
        limitMediaGridToNine = timeline.limitMediaGridToNine
        mediaLayout = timeline.mediaLayout
        mediaLayoutID = timeline.mediaLayout.name
        aiAgentEnabled = timeline.aiConfig.agent
        self.showOriginalWithTranslation = showOriginalWithTranslation
        self.usesSemanticMessageIconTint = usesSemanticMessageIconTint
    }

    static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.preferredContentSizeCategoryID == rhs.preferredContentSizeCategoryID &&
            lhs.postLineSpacing == rhs.postLineSpacing &&
            lhs.fullWidthPost == rhs.fullWidthPost &&
            lhs.avatarShapeID == rhs.avatarShapeID &&
            lhs.showPlatformLogo == rhs.showPlatformLogo &&
            lhs.absoluteTimestamp == rhs.absoluteTimestamp &&
            lhs.postActionStyleID == rhs.postActionStyleID &&
            lhs.postActionLayoutID == rhs.postActionLayoutID &&
            lhs.postActionFixedWidth == rhs.postActionFixedWidth &&
            lhs.showNumbers == rhs.showNumbers &&
            lhs.showMedia == rhs.showMedia &&
            lhs.showSensitiveContent == rhs.showSensitiveContent &&
            lhs.expandContentWarning == rhs.expandContentWarning &&
            lhs.showLinkPreview == rhs.showLinkPreview &&
            lhs.compatLinkPreview == rhs.compatLinkPreview &&
            lhs.showEmojiReactions == rhs.showEmojiReactions &&
            lhs.expandMediaSize == rhs.expandMediaSize &&
            lhs.limitSingleMediaHeight == rhs.limitSingleMediaHeight &&
            lhs.singleMediaMaxHeight == rhs.singleMediaMaxHeight &&
            lhs.limitMediaGridToNine == rhs.limitMediaGridToNine &&
            lhs.mediaLayoutID == rhs.mediaLayoutID &&
            lhs.aiAgentEnabled == rhs.aiAgentEnabled &&
            lhs.showOriginalWithTranslation == rhs.showOriginalWithTranslation &&
            lhs.usesSemanticMessageIconTint == rhs.usesSemanticMessageIconTint
    }
}

@MainActor
struct TimelineUIKitAppearance: Equatable {
    var status: StatusUIKitAppearance
    let timelineDisplayMode: TimelineDisplayMode
    let timelineDisplayModeID: String
    let videoAutoplay: VideoAutoplay
    let videoAutoplayID: String

    var isPlainTimelineDisplayMode: Bool {
        timelineDisplayMode == .plain
    }

    var usesCardBackground: Bool {
        timelineDisplayMode == .card
    }

    static func backgroundColor(
        displayMode: TimelineDisplayMode,
        isMultipleColumn: Bool,
        usesGroupedBackgroundOverride: Bool? = nil
    ) -> UIColor {
        let usesGroupedBackground = usesGroupedBackgroundOverride ?? (displayMode != .plain || isMultipleColumn)
        return usesGroupedBackground ? .systemGroupedBackground : .systemBackground
    }

    init(
        timeline: TimelineAppearance,
        preferredContentSizeCategory: UIContentSizeCategory? = nil,
        baseContentSizeCategory: UIContentSizeCategory = .large,
        fontSizeDiff: Float = 0,
        postLineSpacing: PostLineSpacing = .standard,
        showOriginalWithTranslation: Bool = false,
        usesSemanticMessageIconTint: Bool = false
    ) {
        status = StatusUIKitAppearance(
            timeline: timeline,
            preferredContentSizeCategory: preferredContentSizeCategory,
            baseContentSizeCategory: baseContentSizeCategory,
            fontSizeDiff: fontSizeDiff,
            postLineSpacing: postLineSpacing,
            showOriginalWithTranslation: showOriginalWithTranslation,
            usesSemanticMessageIconTint: usesSemanticMessageIconTint
        )
        timelineDisplayMode = timeline.timelineDisplayMode
        timelineDisplayModeID = timeline.timelineDisplayMode.name
        videoAutoplay = timeline.videoAutoplay
        videoAutoplayID = timeline.videoAutoplay.name
    }

    static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.status == rhs.status &&
            lhs.timelineDisplayModeID == rhs.timelineDisplayModeID &&
            lhs.videoAutoplayID == rhs.videoAutoplayID
    }
}

@MainActor
struct GalleryUIKitAppearance: Equatable {
    let preferredContentSizeCategory: UIContentSizeCategory
    let preferredContentSizeCategoryID: String
    let showMedia: Bool
    let galleryContentDisplay: GalleryContentDisplay
    let galleryContentDisplayID: String
    let expandContentWarning: Bool
    let showNumbers: Bool
    let postLineSpacing: PostLineSpacing
    let avatarShape: AvatarShape
    let avatarShapeID: String
    let postActionLayout: PostActionLayoutConfig
    let postActionLayoutID: String
    let showOriginalWithTranslation: Bool

    init(
        timeline: TimelineAppearance,
        preferredContentSizeCategory: UIContentSizeCategory? = nil,
        baseContentSizeCategory: UIContentSizeCategory = .large,
        fontSizeDiff: Float = 0,
        postLineSpacing: PostLineSpacing = .standard,
        showOriginalWithTranslation: Bool = false
    ) {
        self.preferredContentSizeCategory = preferredContentSizeCategory
            .map(FlareDynamicType.normalized)
            ?? FlareDynamicType.adjusted(baseContentSizeCategory, fontSizeDiff: fontSizeDiff)
        preferredContentSizeCategoryID = self.preferredContentSizeCategory.rawValue
        showMedia = timeline.showMedia
        galleryContentDisplay = timeline.galleryContentDisplay
        galleryContentDisplayID = timeline.galleryContentDisplay.name
        expandContentWarning = timeline.expandContentWarning
        showNumbers = timeline.showNumbers
        self.postLineSpacing = postLineSpacing
        avatarShape = timeline.avatarShape
        avatarShapeID = timeline.avatarShape.name
        postActionLayout = timeline.postActionLayout
        postActionLayoutID = PostActionLayoutHelpers.shared.signature(config: timeline.postActionLayout)
        self.showOriginalWithTranslation = showOriginalWithTranslation
    }

    static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.preferredContentSizeCategoryID == rhs.preferredContentSizeCategoryID &&
            lhs.showMedia == rhs.showMedia &&
            lhs.galleryContentDisplayID == rhs.galleryContentDisplayID &&
            lhs.expandContentWarning == rhs.expandContentWarning &&
            lhs.showNumbers == rhs.showNumbers &&
            lhs.postLineSpacing == rhs.postLineSpacing &&
            lhs.avatarShapeID == rhs.avatarShapeID &&
            lhs.postActionLayoutID == rhs.postActionLayoutID &&
            lhs.showOriginalWithTranslation == rhs.showOriginalWithTranslation
    }
}
