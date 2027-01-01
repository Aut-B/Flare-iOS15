import SwiftUI
import KotlinSharedUI
import FlareAppleCore

#if os(macOS)
import AppKit
#endif

public struct UserOnelineView<TrailingContent: View>: View {
    @Environment(\.isPostContent) private var isPostContent
    @Environment(\.timelineGalleryFallback) private var isGalleryFallback
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    #if os(macOS)
    @ScaledMetric(relativeTo: .body) private var bodyFontSize = NSFont.preferredFont(forTextStyle: .body).pointSize
    #else
    @ScaledMetric(relativeTo: .body) private var bodyFontSize: CGFloat = 17
    #endif
    private let data: UiProfile
    private let showAvatar: Bool
    private let subtitle: String
    private let trailing: () -> TrailingContent
    private let onClicked: (() -> Void)?

    public init(
        data: UiProfile,
        showAvatar: Bool,
        subtitle: String? = nil,
        @ViewBuilder trailing: @escaping () -> TrailingContent,
        onClicked: (() -> Void)? = nil
    ) {
        self.data = data
        self.showAvatar = showAvatar
        self.subtitle = subtitle ?? data.handle.display
        self.trailing = trailing
        self.onClicked = onClicked
    }

    public var body: some View {
        let avatarSize = AvatarScaleRole.inline.scaledSize(for: dynamicTypeSize)
        HStack(spacing: 4) {
            if showAvatar {
                AvatarView(data: data.avatar)
                    .frame(width: avatarSize, height: avatarSize)
                    .accessibilityLabel(
                        Text(verbatim: openProfileAccessibilityLabel(handle: data.handle.display))
                    )
                    .onTapGesture {
                        onClicked?()
                    }
            }
            HStack(alignment: .firstTextBaseline, spacing: 4) {
                RichText(text: data.name, usesDisplayNameFont: !isGalleryFallback)
                    .fontWeight(isGalleryFallback ? (isPostContent ? .heavy : nil) : .bold)
                Text(subtitle)
                    .font(isPostContent ? .system(size: bodyFontSize - 2) : .caption)
                    .flareSecondaryText()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            trailing()
        }
        .lineLimit(1)
    }
}

public extension UserOnelineView {
    init(data: UiProfile) where TrailingContent == EmptyView {
        self.init(data: data, showAvatar: true) {
            EmptyView()
        }
    }
}
