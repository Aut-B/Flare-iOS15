import SwiftUI
import KotlinSharedUI
import FlareAppleCore

public struct TimelineView: View {
    private let data: UiTimelineV2
    private let detailStatusKey: MicroBlogKey?
    private let showTranslate: Bool
    @Environment(\.timelineAppearance.fullWidthPost) private var fullWidthPost
    @Environment(\.timelineGalleryFallback) private var isGalleryFallback
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    public init(data: UiTimelineV2, detailStatusKey: MicroBlogKey?, showTranslate: Bool = true) {
        self.data = data
        self.detailStatusKey = detailStatusKey
        self.showTranslate = showTranslate
    }

    public var body: some View {
        switch onEnum(of: data) {
        case .gap(let gap):
            TimelineGapView(gap: gap)
        case .feed(let feed):
            FeedView(data: feed, showTranslate: showTranslate)
        case .post(let post):
            VStack(spacing: 8) {
                StatusView(
                    data: post,
                    isDetail: detailStatusKey == post.statusKey,
                    showTranslate: showTranslate,
                    allowsMediaCarousel: true,
                    carouselOuterHorizontalPadding: TimelineHorizontalInsets.content
                )
            }
        case .timelinePostItem(let item):
            let bodyPost = item.presentation.repost ?? item.post
            VStack(spacing: 2) {
                messageView(item.presentation.message, topMessageOnly: false)
                StatusView(
                    data: bodyPost,
                    isDetail: detailStatusKey == bodyPost.statusKey,
                    showTranslate: showTranslate,
                    inlineParents: Array(item.presentation.inlineParents),
                    quotes: Array(item.presentation.quotes),
                    replyPreview: item.presentation.replyPreview,
                    allowsMediaCarousel: true,
                    carouselOuterHorizontalPadding: TimelineHorizontalInsets.content
                )
            }
        case .user(let user):
            VStack(spacing: 8) {
                messageView(user.message, topMessageOnly: false)
                TimelineUserView(data: user)
            }
        case .userList(let userList):
            VStack(spacing: 8) {
                messageView(userList.message, topMessageOnly: false)
                UserListView(data: userList)
            }
        case .message(let message):
            messageView(message, topMessageOnly: true)
        }
    }

    @ViewBuilder
    private func messageView(_ message: UiTimelineV2.Message?, topMessageOnly: Bool) -> some View {
        if let message {
            let isPost = data.timelineContentPost != nil
            let usesPostStyle = isPost || !isGalleryFallback
            let avatarWidth = (isPost ? AvatarScaleRole.post : AvatarScaleRole.standard).scaledSize(for: dynamicTypeSize)
            StatusTopMessageView(topMessage: message, alignWithAvatar: !fullWidthPost && !topMessageOnly,
                                 avatarWidth: avatarWidth, topMessageOnly: topMessageOnly,
                                 isAbovePost: isPost && !isGalleryFallback)
                .if(!topMessageOnly, transform: { view in
                    view.lineLimit(1)
                })
                .if(!usesPostStyle && !topMessageOnly, transform: { view in
                    view.font(.caption).flareSecondaryText()
                })
                .environment(\.isPostContent, usesPostStyle)
        }
    }
}

public extension TimelineView {
    init(data: UiTimelineV2) {
        self.init(data: data, detailStatusKey: nil)
    }
}

public struct TimelinePlaceholderView: View {
    public init() {}

    public var body: some View {
        VStack(
            alignment: .leading,
            spacing: 2
        ) {
            UserLoadingView()
            Text(
                verbatim: "Lorem ipsum dolor sit amet, consectetur adipiscing elit. " +
                    "Pellentesque eget eros justo. Duis feugiat tortor sed lectus euismod iaculis. " +
                    "Donec aliquam sem dui, id facilisis velit luctus eget. Nam ac mattis sapien. " +
                    "Morbi ultrices diam at accumsan hendrerit. Donec vitae venenatis nulla. Nullam condimentum pharetra venenatis."
            )
            .flarePrimaryText()
        }
        .font(.body)
        .lineSpacing(1)
        .environment(\.isPostContent, true)
        .redacted(reason: .placeholder)
    }
}

public struct TimelineGapView: View {
    public let gap: UiTimelineV2.Gap
    @Environment(\.timelineGapWillLoad) private var willLoad
    @Environment(\.timelineGapDidLoad) private var didLoad
    @State private var activating = false

    public init(gap: UiTimelineV2.Gap) { self.gap = gap }

    public var body: some View {
        Button {
            guard let activate = gap.onActivate, !activating, !gap.loading else { return }
            activating = true
            willLoad?(gap)
            activate { keys in
                activating = false
                didLoad?(gap, keys)
                return KotlinUnit.shared
            }
        } label: {
            HStack {
                if gap.loading { ProgressView().controlSize(.small) }
                Text(LocalizedStringKey(gap.loading ? "timeline_loading_missing_posts" :
                    gap.failed ? "timeline_retry_missing_posts" : "timeline_load_missing_posts"))
            }
            .frame(maxWidth: .infinity, minHeight: 44)
        }
        .disabled(gap.loading || activating)
        .backportOnChange(of: gap.renderHash) { _ in activating = false } // iOS 15 回退：上游 iOS17 目标的 onChange 闭包会解析到 iOS17 重载
        .buttonStyle(.plain)
        .accessibilityIdentifier("timeline-gap")
    }
}
