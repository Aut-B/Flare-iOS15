import SwiftUI
import KotlinSharedUI
import FlareAppleCore

#if os(macOS)
import AppKit
#endif

public struct UserCompatView<TrailingContent: View>: View {
    @Environment(\.isPostContent) private var isPostContent
    @Environment(\.timelineGalleryFallback) private var isGalleryFallback
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    #if os(macOS)
    @ScaledMetric(relativeTo: .body) private var bodyFontSize = NSFont.preferredFont(forTextStyle: .body).pointSize
    #else
    @ScaledMetric(relativeTo: .body) private var bodyFontSize: CGFloat = 17
    #endif
    private let data: UiProfile
    private let subtitle: String
    private let trailing: () -> TrailingContent
    private let onClicked: (() -> Void)?
    private var showsAvatarInitial = false

    public init(
        data: UiProfile,
        subtitle: String? = nil,
        @ViewBuilder trailing: @escaping () -> TrailingContent,
        onClicked: (() -> Void)? = nil
    ) {
        self.data = data
        self.subtitle = subtitle ?? data.handle.display
        self.trailing = trailing
        self.onClicked = onClicked
    }

    public var body: some View {
        let avatarSize = (isPostContent ? AvatarScaleRole.post : AvatarScaleRole.standard).scaledSize(for: dynamicTypeSize)
        HStack(spacing: 8) {
            AvatarView(profile: data, showsInitial: showsAvatarInitial)
                .frame(width: avatarSize, height: avatarSize)
                .if(onClicked != nil) { view in
                    view
                        .accessibilityLabel(
                            Text(verbatim: openProfileAccessibilityLabel(handle: data.handle.display))
                        )
                        .onTapGesture {
                            onClicked?()
                        }
                }
            VStack(
                alignment: .leading,
                spacing: 0
            ) {
                RichText(text: data.name, usesDisplayNameFont: !isGalleryFallback)
                    .fontWeight(isGalleryFallback ? (isPostContent ? .heavy : nil) : .bold)
                Text(subtitle)
                    .font(isPostContent ? .system(size: bodyFontSize - 2) : .caption)
                    .flareSecondaryText()
            }
            .if(onClicked != nil) { view in
                view
                    .accessibilityLabel(
                        Text(verbatim: openProfileAccessibilityLabel(handle: data.handle.display))
                    )
                    .onTapGesture {
                        onClicked?()
                    }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            trailing()
        }
        .lineLimit(1)
    }
}

public extension UserCompatView {
    init(data: UiProfile, showsAvatarInitial: Bool = false) where TrailingContent == EmptyView {
        self.init(data: data) {
            EmptyView()
        }
        self.showsAvatarInitial = showsAvatarInitial
    }
}

public struct UserLoadingView: View {
    @Environment(\.isPostContent) private var isPostContent
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    #if os(macOS)
    @ScaledMetric(relativeTo: .body) private var bodyFontSize = NSFont.preferredFont(forTextStyle: .body).pointSize
    #else
    @ScaledMetric(relativeTo: .body) private var bodyFontSize: CGFloat = 17
    #endif
    public init() {}

    public var body: some View {
        let avatarSize = (isPostContent ? AvatarScaleRole.post : AvatarScaleRole.standard).scaledSize(for: dynamicTypeSize)
        HStack(spacing: 8) {
            Rectangle()
                .fill(.flarePlaceholder)
                .frame(width: avatarSize, height: avatarSize)
                .clipShape(Circle())
            VStack(
                alignment: .leading,
                spacing: 0
            ) {
                Text("#loading", bundle: FlareAppleUILocalization.bundle)
                    .flarePrimaryText()
                    .fontWeight(isPostContent ? .bold : nil)
                Text("#loading", bundle: FlareAppleUILocalization.bundle)
                    .font(isPostContent ? .system(size: bodyFontSize - 2) : .caption)
                    .flareSecondaryText()
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .redacted(reason: .placeholder)
    }
}

public struct UserErrorView: View {
    private let error: KotlinThrowable

    public init(error: KotlinThrowable) {
        self.error = error
    }

    public var body: some View {
        if let expiredError = error as? LoginExpiredException {
            HStack(spacing: 8) {
                Image(systemName: "person.badge.shield.exclamationmark")
                    .scaledToFit()
                    .frame(width: 44, height: 44)
                VStack(
                    alignment: .leading,
                    spacing: 0
                ) {
                    Text("notification_login_expired", bundle: FlareAppleUILocalization.bundle)
                    Text("error_login_expired \(expiredError.accountKey)", bundle: FlareAppleUILocalization.bundle)
                        .font(.caption)
                        .flareSecondaryText()
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        } else if let reloginError = error as? RequireReLoginException {
            HStack {
                Image(systemName: "person.badge.shield.exclamationmark")
                    .scaledToFit()
                    .frame(width: 44, height: 44)
                VStack(alignment: .leading) {
                    Text("notification_login_expired", bundle: FlareAppleUILocalization.bundle)
                    Text("error_login_expired \(reloginError.accountKey)", bundle: FlareAppleUILocalization.bundle)
                        .font(.caption)
                        .flareSecondaryText()
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        } else {
            HStack(spacing: 8) {
                Image(systemName: "exclamationmark.triangle")
                    .scaledToFit()
                    .frame(width: 44, height: 44)
                VStack(
                    alignment: .leading,
                    spacing: 0
                ) {
                    Text("error", bundle: FlareAppleUILocalization.bundle)
                    Text(error.message ?? "Unknown error")
                        .font(.caption)
                        .flareSecondaryText()
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }
}
