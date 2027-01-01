import SwiftUI
import KotlinSharedUI
import FlareAppleCore

#if os(macOS)
import AppKit
#else
import UIKit
#endif

public typealias TimelineMediaOpenAction = (UiTimelineV2.Post, any UiMedia, Int) -> Void
public enum TimelineMediaMenuAction {
    case download
    case downloadAll
    case shareImage
    case copyLink
}
public typealias TimelineMediaActionHandler = (UiTimelineV2.Post, any UiMedia, TimelineMediaMenuAction) -> Void

private struct TimelineMediaOpenActionKey: EnvironmentKey {
    static let defaultValue: TimelineMediaOpenAction? = nil
}

private struct TimelineMediaActionHandlerKey: EnvironmentKey {
    static let defaultValue: TimelineMediaActionHandler? = nil
}

private struct TimelineQuoteAttachmentShapeKey: EnvironmentKey {
    static let defaultValue: RoundedRectangle? = nil
}

public extension EnvironmentValues {
    var timelineMediaOpenAction: TimelineMediaOpenAction? {
        get { self[TimelineMediaOpenActionKey.self] }
        set { self[TimelineMediaOpenActionKey.self] = newValue }
    }

    var timelineMediaActionHandler: TimelineMediaActionHandler? {
        get { self[TimelineMediaActionHandlerKey.self] }
        set { self[TimelineMediaActionHandlerKey.self] = newValue }
    }
}

extension EnvironmentValues {
    var timelineQuoteAttachmentShape: RoundedRectangle? {
        get { self[TimelineQuoteAttachmentShapeKey.self] }
        set { self[TimelineQuoteAttachmentShapeKey.self] = newValue }
    }
}

public enum StatusQuoteLayout {
    public static let padding: CGFloat = 12
    public static let attachmentCornerRadius: CGFloat = 8
    public static let cornerRadius = padding + attachmentCornerRadius

    static var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: cornerRadius, style: .circular)
    }

    static var attachmentShape: RoundedRectangle {
        RoundedRectangle(cornerRadius: attachmentCornerRadius, style: .circular)
    }
}

public struct StatusReadingContent: Equatable {
    private let account: AccountType
    private let statusKey: MicroBlogKey
    private let body: UiRichText
    private let warning: UiRichText?

    public init(_ post: UiTimelineV2.Post) {
        account = post.accountType
        statusKey = post.statusKey
        body = post.content.original
        warning = post.contentWarning?.original
    }
}

public struct StatusView: View {
    @Environment(\.timelineAppearance.fullWidthPost) private var fullWidthPost
    @Environment(\.timelineAppearance.showLinkPreview) private var showLinkPreview
    @Environment(\.timelineAppearance.compatLinkPreview) private var compatLinkPreview
    @Environment(\.timelineAppearance.showEmojiReactions) private var showEmojiReactions
    @Environment(\.timelineAppearance.postActionStyle) private var postActionStyle
    @Environment(\.timelineAppearance.postActionLayout) private var postActionLayout
    @Environment(\.timelineAppearance.showPlatformLogo) private var showPlatformLogo
    @Environment(\.timelineAppearance.expandContentWarning) private var expandContentWarning
    @Environment(\.timelineAppearance.lineLimit) private var appearanceLineLimit
    @Environment(\.timelineAppearance.mediaLayout) private var mediaLayout
    @Environment(\.timelineAppearance.showMedia) private var appearanceShowsMedia
    @Environment(\.timelineAppearance.showSensitiveContent) private var showSensitiveContent
    @Environment(\.timelineAppearance.aiConfig.agent) private var agentEnabled
    @Environment(\.aiConfig) private var aiConfig
    @Environment(\.timelineGalleryFallback) private var isGalleryFallback
    @Environment(\.timelineQuoteAttachmentShape) private var quoteAttachmentShape
    @Environment(\.translateConfig) private var translateConfig
    @Environment(\.openURL) private var openURL
    @Environment(\.timelineMediaOpenAction) private var timelineMediaOpenAction
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    #if os(macOS)
    @ScaledMetric(relativeTo: .body) private var bodyFontSize = NSFont.preferredFont(forTextStyle: .body).pointSize
    @ScaledMetric(relativeTo: .body) private var postCapHeight = NSFont.preferredFont(forTextStyle: .body).capHeight
    #else
    @ScaledMetric(relativeTo: .body) private var bodyFontSize: CGFloat = 17
    @ScaledMetric(relativeTo: .body) private var postCapHeight = UIFont.systemFont(ofSize: 17).capHeight
    #endif
    @ScaledMetric(relativeTo: .body) private var sideAvatarTopInset: CGFloat = 4
    private let data: UiTimelineV2.Post
    private let isDetail: Bool
    private let isQuote: Bool
    private let isClickable: Bool
    private let withLeadingPadding: Bool
    private let showMedia: Bool
    private let showAttachments: Bool
    private let maxLine: Int?
    private let showExpandTextButton: Bool
    private let forceHideActions: Bool
    private let showTranslate: Bool
    private let showParents: Bool
    private let inlineParents: [UiTimelineV2.TimelinePostItem]
    private let quotes: [UiTimelineV2.Post]
    private let replyPreview: UiTimelineV2.ReplyPreview?
    private let allowsMediaCarousel: Bool
    private let carouselOuterHorizontalPadding: CGFloat
    @State private var revealedWarning: StatusReadingContent?
    @State private var textExpanded = false
    @State private var overflowingTextIndexes: Set<Int> = []
    @State private var showManageMenu = false
    @State private var showDeleteConfirm = false
    @State private var showEditSheet = false

    /// 服务端支持改正文的平台：毛象（含 Pleroma）和 Misskey。
    private var supportsEditing: Bool {
        switch data.platformId.lowercased() {
        case "mastodon", "misskey":
            return true
        default:
            return false
        }
    }

    /// 置顶是微博的接口，别的平台点了一定报错，按平台分菜单。
    private var isWeibo: Bool {
        data.platformId.lowercased() == "vvo"
    }

    public init(
        data: UiTimelineV2.Post,
        isDetail: Bool = false,
        isQuote: Bool = false,
        isClickable: Bool = true,
        withLeadingPadding: Bool = false,
        showMedia: Bool = true,
        showAttachments: Bool = true,
        maxLine: Int? = nil,
        showExpandTextButton: Bool = true,
        forceHideActions: Bool = false,
        showTranslate: Bool = true,
        showParents: Bool = true,
        inlineParents: [UiTimelineV2.TimelinePostItem] = [],
        quotes: [UiTimelineV2.Post] = [],
        replyPreview: UiTimelineV2.ReplyPreview? = nil,
        allowsMediaCarousel: Bool = false,
        carouselOuterHorizontalPadding: CGFloat = 0
    ) {
        self.data = data
        self.isDetail = isDetail
        self.isQuote = isQuote
        self.isClickable = isClickable
        self.withLeadingPadding = withLeadingPadding
        self.showMedia = showMedia
        self.showAttachments = showAttachments
        self.maxLine = maxLine
        self.showExpandTextButton = showExpandTextButton
        self.forceHideActions = forceHideActions
        self.showTranslate = showTranslate
        self.showParents = showParents
        self.inlineParents = inlineParents
        self.quotes = quotes
        self.replyPreview = replyPreview
        self.allowsMediaCarousel = allowsMediaCarousel
        self.carouselOuterHorizontalPadding = carouselOuterHorizontalPadding
    }

    private var usesSideAvatar: Bool {
        (!fullWidthPost || withLeadingPadding) && !isQuote && !isDetail
    }
    public var body: some View {
        let parents = inlineParents
        let user = data.user
        let hasFullWidthHeader = !usesSideAvatar && !isQuote && user != nil
        let sideAvatarSize = AvatarScaleRole.post.scaledSize(for: dynamicTypeSize)
        let carouselEdgePadding = isQuote ? StatusQuoteLayout.padding : carouselOuterHorizontalPadding
        let attachmentShape = quoteAttachmentShape ?? RoundedRectangle(cornerRadius: isQuote ? 12 : 16)
        let carouselLeadingPadding = carouselEdgePadding + (usesSideAvatar && user != nil ? sideAvatarSize + 8 : 0)
        let replyToHandle = withLeadingPadding || (showParents && !parents.isEmpty) ? nil : data.replyToHandle
        let translationDisplayed = data.translationDisplayState == .translated
        let showOriginal = translateConfig.showOriginalWithTranslation
        let contentWarnings = data.contentWarning?.visiblePostText(translated: translationDisplayed, showOriginal: showOriginal) ?? []
        let contentWarningIsEmpty = contentWarnings.allSatisfy(\.isEmpty)
        let readingContent = StatusReadingContent(data)
        let contentWarningExpanded = revealedWarning == readingContent
        let showsBody = contentWarningExpanded || expandContentWarning || contentWarningIsEmpty
        let contents = data.content.visiblePostText(translated: translationDisplayed, showOriginal: showOriginal)
        let poll = data.poll
        let images = Array(data.images)
        let hasImages = !images.isEmpty
        let showsImages = hasImages && showMedia && showAttachments
        let usesSideAvatarCarousel =
            usesSideAvatar &&
            user != nil &&
            showMedia &&
            showAttachments &&
            allowsMediaCarousel &&
            mediaLayout.resolve(preferred: data.preferredMediaLayout) == .carousel &&
            images.count > 1
        let sensitive = data.sensitive
        let card = data.card
        let quoteItems = self.quotes
        let hasQuotes = !quoteItems.isEmpty
        let showsQuotes = hasQuotes && !isQuote
        let visibleReplyPreview = showsBody && showAttachments && !isQuote && !isGalleryFallback ? replyPreview : nil
        let showsCard = card != nil && showMedia && !hasImages && !hasQuotes && showLinkPreview
        let communityNote = showAttachments ? data.communityNote : nil
        let pluginWidgets = showsBody && showAttachments && !isQuote && !isGalleryFallback ? Array(data.pluginWidgets) : []
        let showsAttachments = showsImages || showsCard || showsQuotes || visibleReplyPreview != nil || communityNote != nil || !pluginWidgets.isEmpty
        let sourceChannelName = data.sourceChannel?.name
        let emojiReactions = Array(data.emojiReactions)
        let hasEmojiReactions = showEmojiReactions && !emojiReactions.isEmpty
        let showsReactions = showMedia && !isQuote && (sourceChannelName != nil || hasEmojiReactions)
        let visibility = data.visibility
        let translationBar = showTranslate && !isGalleryFallback ? data.translationBar : nil
        let createdAt = data.createdAt
        let actions = Array(data.actions)
        let accountType = data.accountType
        let statusKey = data.statusKey
        let effectiveLineLimit = max(maxLine ?? Int(appearanceLineLimit), 1)
        let contentLineLimit: Int? = isDetail || textExpanded || effectiveLineLimit == Int(Int32.max) ? nil : effectiveLineLimit
        let collapseThreshold = maxLine == nil ? max(15, effectiveLineLimit) : effectiveLineLimit
        let canExpandLineLimitedContent = contentLineLimit != nil && !isDetail && !textExpanded && showExpandTextButton
        let showsDetailTldr = isDetail && showTranslate && aiConfig.tldr && data.content.original.isLongText
        let hasBodyText = contents.contains { !$0.isEmpty }
        let showsPoll = poll != nil && showMedia
        let hasPreMediaText = translationBar != nil || !contentWarningIsEmpty || hasBodyText ||
            (showsDetailTldr && !showsPoll)
        let hasBodyAfterReply = translationBar != nil || !contentWarningIsEmpty || hasBodyText || showsDetailTldr || showsPoll
        let hasPreMediaBody = replyToHandle != nil || hasBodyAfterReply
        let replyBeforeAttachments = replyToHandle != nil && !isGalleryFallback && !hasBodyAfterReply
        let replyBeforeFooter = replyBeforeAttachments && !showsAttachments
        let replyBeforeTimestampOrActions = replyBeforeFooter && !showsReactions
        let firstAttachmentSpacing: CGFloat = if replyBeforeAttachments {
            0
        } else {
            hasFullWidthHeader && !hasPreMediaBody ? 8 : 10
        }
        let replyTopSpacing: CGFloat = if !isGalleryFallback {
            4
        } else if user == nil {
            0
        } else {
            !hasBodyAfterReply && showsAttachments ? firstAttachmentSpacing : 8
        }
        let replyBottomSpacing: CGFloat = isGalleryFallback ? (hasBodyAfterReply ? 8 : 0) : 4
        let showsActions = StatusPostLayoutMetrics.hasVisiblePostActions(
            actions: actions,
            postActionStyle: postActionStyle,
            postActionLayout: postActionLayout,
            isDetail: isDetail,
            forceHideActions: forceHideActions
        )
        let actionSpacing: CGFloat = if replyBeforeTimestampOrActions && !isDetail {
            max(0, StatusPostLayoutMetrics.actionsSpacing - 4)
        } else {
            StatusPostLayoutMetrics.actionsSpacing
        }
        let bodyTopSpacing: CGFloat = if user == nil || replyToHandle != nil {
            0
        } else if hasFullWidthHeader {
            8
        } else if isGalleryFallback {
            hasPreMediaText ? 2 : 8
        } else {
            4
        }

        VStack(
            alignment: .leading,
            spacing: 0
        ) {
            if !parents.isEmpty, showParents {
                ForEach(parents, id: \.itemKey) { parent in
                    let parentShowsActions = StatusPostLayoutMetrics.hasVisiblePostActions(
                        actions: Array(parent.displayPost.actions),
                        postActionStyle: postActionStyle,
                        postActionLayout: postActionLayout,
                        isDetail: false
                    )
                    VStack(
                        spacing: 0
                    ) {
                        StatusView(
                            data: parent.displayPost,
                            withLeadingPadding: true,
                            showTranslate: showTranslate,
                            quotes: Array(parent.presentation.quotes),
                            allowsMediaCarousel: allowsMediaCarousel,
                            carouselOuterHorizontalPadding: carouselOuterHorizontalPadding
                        )
                        Spacer()
                            .frame(height: StatusPostLayoutMetrics.bottomPadding(showsActions: parentShowsActions) + 14)
                    }
                    .overlay(alignment: .leading) {
                        Rectangle()
                            .fill(Color.flareSeparator)
                            .frame(minWidth: 1, maxWidth: 1, alignment: .leading)
                            .padding(.leading, sideAvatarSize / 2)
                            .padding(.top, sideAvatarSize + sideAvatarTopInset)
                    }
                }
            }
            HStack(
                alignment: .top,
                spacing: 8,
            ) {
                if usesSideAvatar, let user {
                    AvatarView(data: user.avatar)
                        .frame(width: sideAvatarSize, height: sideAvatarSize)
                        .accessibilityLabel(
                            Text(
                                verbatim: openProfileAccessibilityLabel(handle: user.handle.display)
                            )
                        )
                        .onTapGesture {
                            user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                        }
                        .padding(.top, sideAvatarTopInset)
                }
                VStack(
                    alignment: .leading,
                    spacing: 0,
                ) {
                    if user != nil || hasPreMediaBody {
                        VStack(
                            alignment: .leading,
                            spacing: 0,
                        ) {
                            if let user {
                                if usesSideAvatar {
                                    UserOnelineView(data: user, showAvatar: false, subtitle: data.authorSubtitle) {
                                        topEndContent(
                                            visibility: visibility,
                                            platformIcon: data.platformIcon,
                                            platformId: data.platformId,
                                            createdAt: createdAt,
                                            accountType: accountType,
                                            statusKey: statusKey
                                        )
                                    } onClicked: {
                                        user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                                    }
                                } else if isQuote {
                                    UserOnelineView(data: user, showAvatar: true, subtitle: data.authorSubtitle) {
                                        topEndContent(
                                            visibility: visibility,
                                            platformIcon: data.platformIcon,
                                            platformId: data.platformId,
                                            createdAt: createdAt,
                                            accountType: accountType,
                                            statusKey: statusKey
                                        )
                                    } onClicked: {
                                        user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                                    }
                                } else {
                                    UserCompatView(data: user, subtitle: data.authorSubtitle) {
                                        topEndContent(
                                            visibility: visibility,
                                            platformIcon: data.platformIcon,
                                            platformId: data.platformId,
                                            createdAt: createdAt,
                                            accountType: accountType,
                                            statusKey: statusKey
                                        )
                                    } onClicked: {
                                        user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                                    }
                                }
                            }
                            if let replyToHandle {
                                HStack(spacing: 4) {
                                    Image(fontAwesome: .reply)
                                    Text("Reply to \(replyToHandle)", bundle: FlareAppleUILocalization.bundle)
                                }
                                .flareSecondaryText()
                                .padding(.top, replyTopSpacing)
                                .padding(.bottom, replyBottomSpacing)
                            }
                            if hasBodyAfterReply {
                                let nonEmptyWarnings = contentWarnings.filter { !$0.isEmpty }
                                let isBilingualWarning = nonEmptyWarnings.count > 1
                                let nonEmptyContents = contents.filter { !$0.isEmpty }
                                let isBilingualContent = nonEmptyContents.count > 1
                                VStack(
                                    alignment: .leading,
                                    spacing: 4,
                                ) {
                                    if let translationBar {
                                        TranslationBarView(state: translationBar)
                                            .padding(.top, hasFullWidthHeader ? 0 : 2)
                                    }
                                    VStack(
                                        alignment: .leading,
                                        spacing: 8,
                                    ) {
                                        if !nonEmptyWarnings.isEmpty {
                                        VStack(alignment: .leading, spacing: isBilingualWarning ? BilingualStyleMetrics.spacing : 8) {
                                            ForEach(Array(nonEmptyWarnings.enumerated()), id: \.offset) { index, contentWarning in
                                                let isOriginalInBilingual = isBilingualWarning && index == 0
                                                RichText(text: contentWarning)
                                                    .fixedSize(horizontal: false, vertical: true)
                                                    .if(isOriginalInBilingual) { view in
                                                        view.bilingualOriginalStyle()
                                                    }
                                                    .if(isDetail) { view in
                                                        view.textSelection(.enabled)
                                                    }
                                                if isOriginalInBilingual {
                                                    BilingualDividerView()
                                                }
                                            }

                                            if !expandContentWarning {
                                                Button {
                                                    withAnimation {
                                                        if contentWarningExpanded {
                                                            revealedWarning = nil
                                                            textExpanded = false
                                                            overflowingTextIndexes.removeAll()
                                                        } else {
                                                            revealedWarning = readingContent
                                                        }
                                                    }
                                                } label: {
                                                    if contentWarningExpanded {
                                                        Text("mastodon_item_show_less", bundle: FlareAppleUILocalization.bundle)
                                                    } else {
                                                        Text("mastodon_item_show_more", bundle: FlareAppleUILocalization.bundle)
                                                    }
                                                }
                                                .buttonStyle(.borderedProminent)
                                            }
                                        }
                                    }

                                    if (hasBodyText || showsPoll) && showsBody {
                                        VStack(alignment: .leading, spacing: isBilingualContent ? BilingualStyleMetrics.spacing : 8) {
                                            ForEach(Array(nonEmptyContents.enumerated()), id: \.offset) { index, content in
                                                let isOriginalInBilingual = isBilingualContent && index == 0
                                                CollapsibleRichText(
                                                    text: content,
                                                    lineLimit: contentLineLimit,
                                                    collapseThreshold: collapseThreshold,
                                                    isExpanded: textExpanded,
                                                    isTextSelectionEnabled: isDetail
                                                ) { overflows in
                                                    if overflows {
                                                        overflowingTextIndexes.insert(index)
                                                    } else {
                                                        overflowingTextIndexes.remove(index)
                                                    }
                                                }
                                                .if(isOriginalInBilingual) { view in
                                                    view.bilingualOriginalStyle()
                                                }
                                                .postRichTextLineSpacing()
                                                if isOriginalInBilingual {
                                                    BilingualDividerView()
                                                }
                                            }
                                            if !overflowingTextIndexes.isEmpty, canExpandLineLimitedContent {
                                                Button {
                                                    withAnimation {
                                                        textExpanded = true
                                                    }
                                                } label: {
                                                    Text("mastodon_item_show_more", bundle: FlareAppleUILocalization.bundle)
                                                }
                                                .buttonStyle(.borderless)
                                            }

                                            if let poll, showMedia {
                                                StatusPollView(data: poll)
                                            }
                                        }
                                    }

                                        if showsDetailTldr {
                                            StatusTldrView(
                                                content: data.content.original,
                                                contentWarning: data.contentWarning?.original
                                            )
                                        }
                                    }
                                }
                                .padding(.top, bodyTopSpacing)
                            }
                        }
                        .frame(
                            minHeight: usesSideAvatarCarousel ? max(0, sideAvatarSize + sideAvatarTopInset - firstAttachmentSpacing) : nil,
                            alignment: .topLeading
                        )
                    }
                    VStack(
                        alignment: .leading,
                        spacing: 0,
                    ) {
                        if showsImages {
                            StatusMediaContent(
                                post: data,
                                data: images,
                                sensitive: sensitive,
                                shape: attachmentShape,
                                allowsCarousel: allowsMediaCarousel,
                                carouselLeadingPadding: carouselLeadingPadding,
                                carouselTrailingPadding: carouselEdgePadding
                            ) { media, index in
                                if data.pluginId != nil, data.mediaClickPolicy == .openPostClickEvent {
                                    data.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                                } else if let timelineMediaOpenAction {
                                    timelineMediaOpenAction(data, media, index)
                                } else {
                                    let preview: String? = switch onEnum(of: media) {
                                    case .image(let image):
                                        image.previewUrl
                                    case .video(let video):
                                        video.thumbnailUrl
                                    case .ugoira(let animation):
                                        animation.previewUrl
                                    case .gif(let gif):
                                        gif.previewUrl
                                    case .audio:
                                        nil
                                    }
                                    let previewIsImage: Bool
                                    if case .image = onEnum(of: media) {
                                        previewIsImage = true
                                    } else {
                                        previewIsImage = false
                                    }
                                    let route = DeeplinkRoute.MediaStatusMedia(
                                        statusKey: statusKey,
                                        accountType: accountType,
                                        index: Int32(index),
                                        preview: preview,
                                        aspectRatio: Float(media.aspectRatio ?? 0),
                                        previewIsImage: previewIsImage
                                    )
                                    if let url = URL(string: route.toUri()) {
                                        openURL(url)
                                    }
                                }
                            }
                            .padding(.top, firstAttachmentSpacing)
                        }

                        if let card, showsCard {
                            if compatLinkPreview {
                                StatusCompatCardView(data: card, shape: attachmentShape)
                                    .padding(.top, firstAttachmentSpacing)
                            } else {
                                StatusCardView(data: card, shape: attachmentShape)
                                    .padding(.top, firstAttachmentSpacing)
                            }
                        }

                        if showsQuotes {
                            VStack(alignment: .leading, spacing: 8) {
                                ForEach(Array(quoteItems.enumerated()), id: \.offset) { index, quote in
                                    StatusView(
                                        data: quote,
                                        isQuote: true,
                                        forceHideActions: true,
                                        showTranslate: showTranslate,
                                        allowsMediaCarousel: allowsMediaCarousel
                                    )
                                    if index < quoteItems.count - 1 {
                                        Divider()
                                    }
                                }
                            }
                            .environment(\.timelineQuoteAttachmentShape, StatusQuoteLayout.attachmentShape)
                            .padding(StatusQuoteLayout.padding)
                            .clipShape(StatusQuoteLayout.shape)
                            .overlay(
                                StatusQuoteLayout.shape
                                    .stroke(Color.flareSeparator, lineWidth: 1)
                            )
                            .padding(.top, showsImages ? 8 : firstAttachmentSpacing)
                        }

                        if let visibleReplyPreview {
                            ReplyPreviewView(
                                preview: visibleReplyPreview,
                                showMedia: showMedia && appearanceShowsMedia,
                                showSensitiveContent: showSensitiveContent,
                                expandContentWarning: expandContentWarning,
                                showOriginalWithTranslation: showOriginal,
                                showTranslate: showTranslate
                            )
                            .id(data.stableItemKey)
                            .padding(.top, showsImages || showsCard || showsQuotes ? 8 : firstAttachmentSpacing)
                        }

                        if let note = communityNote {
                            communityNoteCard(note)
                                .padding(.top, firstAttachmentSpacing)
                        }

                        if !pluginWidgets.isEmpty {
                            let hasPrecedingAttachment = showsImages || showsCard || showsQuotes || visibleReplyPreview != nil || communityNote != nil
                            PluginWidgetStackView(
                                cards: pluginWidgets,
                                postIdentity: "\(accountType):\(statusKey)"
                            )
                            .padding(.top, hasPrecedingAttachment ? 8 : firstAttachmentSpacing)
                        }

                        if showMedia, !isQuote {
                            if sourceChannelName != nil || hasEmojiReactions {
                                VStack(alignment: .leading, spacing: 8) {
                                    if let sourceChannelName {
                                        HStack(spacing: 4) {
                                            Image(fontAwesome: .tv)
                                            Text(sourceChannelName)
                                        }
                                        .flareSecondaryText()
                                    }
                                    if hasEmojiReactions {
                                        StatusReactionView(data: emojiReactions, isDetail: isDetail)
                                    }
                                }
                                .padding(.top, replyBeforeFooter ? 0 : 8)
                            }
                        }

                        if isDetail {
                            DateTimeText(data: createdAt, fullTime: true)
                                .flareSecondaryText()
                                .padding(.top, replyBeforeTimestampOrActions ? 0 : 8)
                        }

                        if showsActions {
                            StatusActionsView(data: actions, useText: false, topPadding: actionSpacing,
                                              isDetail: isDetail, postKey: String(describing: data.statusKey))
                                .padding(.horizontal, -4)
                        }
                    }
                }
                #if os(macOS)
                .contextMenu {
                    StatusActionsView(data: data.actions, useText: true, allowSpacer: false)
                }
                #endif
//                .if(!isDetail) { view in
//                    view
//                        .contextMenu {
//                            StatusActionsView(data: data.actions, useText: true, allowSpacer: false)
//                        }
//                }
            }
        }
        .font(.body)
        .lineSpacing(1)
        .environment(\.isPostContent, true)
        .background { Color.clear.contentShape(Rectangle()) }
        .if(isClickable) { view in
            view.onTapGesture {
                data.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
            }
        }
        .backportOnChange(of: readingContent) { _, _ in
            revealedWarning = nil
            textExpanded = false
            overflowingTextIndexes.removeAll()
        }
        .backportOnChange(of: effectiveLineLimit) { _, _ in
            textExpanded = false
            overflowingTextIndexes.removeAll()
        }
        .backportOnChange(of: contents) { _, _ in
            textExpanded = false
            overflowingTextIndexes.removeAll()
        }
        .confirmationDialog(
            Text("status_manage_title", bundle: FlareAppleUILocalization.bundle),
            isPresented: $showManageMenu,
            titleVisibility: .visible
        ) {
            if supportsEditing {
                Button {
                    showEditSheet = true
                } label: {
                    Text("status_manage_edit", bundle: FlareAppleUILocalization.bundle)
                }
            }
            if isWeibo {
                Button {
                    StatusManageActions.shared.pin(
                        accountType: data.accountType,
                        statusKey: data.statusKey,
                        pinned: true,
                        onResult: { _ in }
                    )
                } label: {
                    Text("status_manage_pin", bundle: FlareAppleUILocalization.bundle)
                }
                Button {
                    StatusManageActions.shared.pin(
                        accountType: data.accountType,
                        statusKey: data.statusKey,
                        pinned: false,
                        onResult: { _ in }
                    )
                } label: {
                    Text("status_manage_unpin", bundle: FlareAppleUILocalization.bundle)
                }
            }
            Button(role: .destructive) {
                showDeleteConfirm = true
            } label: {
                Text("delete", bundle: FlareAppleUILocalization.bundle)
            }
            Button(role: .cancel) {} label: {
                Text("Cancel")
            }
        }
        .sheet(isPresented: $showEditSheet) {
            StatusEditSheet(
                accountType: data.accountType,
                statusKey: data.statusKey,
                onClose: { showEditSheet = false },
                onSaved: { showEditSheet = false },
                onFailed: { _ in }
            )
        }
        .alert(
            Text("status_manage_delete_confirm", bundle: FlareAppleUILocalization.bundle),
            isPresented: $showDeleteConfirm
        ) {
            Button(role: .destructive) {
                DeleteStatusPresenter(accountType: data.accountType, statusKey: data.statusKey)
                    .models.value.delete()
            } label: {
                Text("delete", bundle: FlareAppleUILocalization.bundle)
            }
            Button(role: .cancel) {} label: {
                Text("Cancel")
            }
        }
    }

    /// 只在自己发的帖子右上角显示「更多」入口。
    private func isOwnPost(_ accountType: AccountType) -> Bool {
        guard case .specific(let specific) = onEnum(of: accountType) else { return false }
        guard let userKey = data.user?.key else { return false }
        return specific.accountKey.id == userKey.id && specific.accountKey.host == userKey.host
    }

    private func communityNoteCard(_ note: UiCommunityNote) -> some View {
        let outline = Color.flareSeparator
        let borderWidth: CGFloat = 1
        let shape = quoteAttachmentShape ?? RoundedRectangle(cornerRadius: 12)
        let padding: CGFloat = 12
        let titleVerticalPadding: CGFloat = 8
        let title = Text(verbatim: note.title)
            .bold()
            .flarePrimaryText()
            .multilineTextAlignment(.leading)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, padding - borderWidth)
            .padding(.top, titleVerticalPadding - borderWidth)
            .padding(.bottom, titleVerticalPadding)
            .contentShape(Rectangle())

        return VStack(alignment: .leading, spacing: 0) {
            Group {
                if let url = note.url.flatMap(URL.init(string:)) {
                    Link(destination: url) { title }
                        .buttonStyle(.plain)
                } else {
                    title
                }
            }
            .accessibilityAddTraits(.isHeader)
            .background(outline)

            RichText(text: note.body)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, padding - borderWidth)
                .padding(.top, padding)
                .padding(.bottom, padding - borderWidth)
        }
        .clipShape(RoundedRectangle(cornerRadius: max(0, shape.cornerSize.width - borderWidth), style: shape.style))
        .padding(borderWidth)
        .overlay {
            shape
                .strokeBorder(outline, lineWidth: borderWidth)
                .allowsHitTesting(false)
        }
    }

    private var topEndFontSize: CGFloat {
        bodyFontSize - 2
    }

    private var topEndIconHeight: CGFloat {
        postCapHeight * topEndFontSize / bodyFontSize
    }

    private func topEndContent(
        visibility: UiTimelineV2.PostVisibility?,
        platformIcon: IconType,
        platformId: String,
        createdAt: UiDateTime,
        accountType: AccountType,
        statusKey: MicroBlogKey
    ) -> some View {
        HStack(spacing: 4) {
            if let visibility {
                StatusVisibilityView(data: visibility, iconSize: topEndIconHeight)
                    .flareSecondaryText()
            }
            if showPlatformLogo {
                TabIcon(icon: platformIcon, size: topEndIconHeight, preserveAspectWidth: true)
                    .flareSecondaryText()
                    .accessibilityLabel(
                        Text(
                            verbatim: String(
                                format: FlareAppleUILocalization.string(
                                    "status_platform",
                                    fallback: "Platform: %@"
                                ),
                                platformId
                            )
                        )
                    )
            }
            if !isDetail {
                DateTimeText(data: createdAt)
                    .font(.system(size: topEndFontSize))
                    .flareSecondaryText()
            }
            if isOwnPost(accountType), !isQuote, !isDetail {
                Button {
                    showManageMenu = true
                } label: {
                    Image(fontAwesome: .ellipsis)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .padding(.leading, 2)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("status_manage_title", bundle: FlareAppleUILocalization.bundle))
            }
            if agentEnabled, !isQuote {
                let insightHitSize = max(24, topEndIconHeight + 4)
                Image(fontAwesome: .robot)
                    .resizable()
                    .scaledToFit()
                    .frame(height: topEndIconHeight)
                    .hidden()
                    .accessibilityHidden(true)
                    .overlay {
                        Button {
                            let route = DeeplinkRoute.StatusInsight(
                                accountType: accountType,
                                statusKey: statusKey
                            )
                            if let url = URL(string: route.toUri()) {
                                openURL(url)
                            }
                        } label: {
                            Image(fontAwesome: .robot)
                                .resizable()
                                .scaledToFit()
                                .frame(height: topEndIconHeight)
                                .fixedSize()
                                .padding(.horizontal, 2)
                                .frame(minWidth: insightHitSize, minHeight: insightHitSize)
                                .contentShape(Rectangle())
                                .flareSecondaryText()
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(Text("status_insight_title", bundle: FlareAppleUILocalization.bundle))
                    }
            }
        }
    }
}

struct StatusMediaContent: View {
    @Environment(\.timelineAppearance.showMedia) private var showMedia
    @Environment(\.timelineAppearance.showSensitiveContent) private var showSensitiveContent
    @State private var expandMedia = false
    let post: UiTimelineV2.Post
    let data: [any UiMedia]
    let sensitive: Bool
    let shape: RoundedRectangle
    let allowsCarousel: Bool
    let carouselLeadingPadding: CGFloat
    let carouselTrailingPadding: CGFloat
    let onMediaClicked: (any UiMedia, Int) -> Void
    var body: some View {
        if showMedia || expandMedia {
            StatusMediaView(
                post: post,
                data: data,
                sensitive: !(showSensitiveContent) && sensitive,
                cornerRadius: shape.cornerSize.width,
                cornerStyle: shape.style,
                allowsCarousel: allowsCarousel,
                carouselLeadingPadding: carouselLeadingPadding,
                carouselTrailingPadding: carouselTrailingPadding,
                onMediaClicked: onMediaClicked
            )
        } else {
            Button {
                withAnimation {
                    expandMedia = true
                }
            } label: {
                Label {
                    Text(
                        "appearance_show_media",
                        bundle: FlareAppleUILocalization.bundle,
                        comment: "Button to show media attachments"
                    )
                } icon: {
                    Image(fontAwesome: .image)
                }
            }
            .buttonStyle(.bordered)
        }
    }
}

//extension StatusView {
//    init(
//        data: UiTimeline.ItemContentStatus, 
//        isDetail: Bool = false, 
//        isQuote: Bool = false,
//        withLeadingPadding: Bool = false,
//        showMedia: Bool = true,
//        maxLine: Int = 5, 
//        showExpandTextButton: Bool = true, 
//        forceHideActions: Bool = false
//    ) {
//        self.data = data
//        self.isDetail = isDetail
//        self.isQuote = isQuote
//        self.withLeadingPadding = withLeadingPadding
//        self.showMedia = showMedia
//        self.maxLine = maxLine
//        self.showExpandTextButton = showExpandTextButton
//        self.forceHideActions = forceHideActions
//    }
//}
