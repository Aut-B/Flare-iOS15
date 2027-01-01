import FlareAppleCore
import KotlinSharedUI
import SwiftUI

private let faviconCornerRadius: CGFloat = 4

public struct TimelineTabTitle: View {
    private let title: UiText

    public init(title: UiText) {
        self.title = title
    }

    public var body: some View {
        Text(title.text)
    }
}

public struct TabIcon: View {
    private let icon: IconType
    private let size: CGFloat
    private let iconOnly: Bool
    private let preserveAspectWidth: Bool

    public init(
        icon: IconType,
        size: CGFloat = 20,
        iconOnly: Bool = false,
        preserveAspectWidth: Bool = false
    ) {
        self.icon = icon
        self.size = size
        self.iconOnly = iconOnly
        self.preserveAspectWidth = preserveAspectWidth
    }

    public var body: some View {
        switch onEnum(of: icon) {
        case .material(let material):
            sizedMaterialTabIcon(material.icon, size: size, preserveAspectWidth: preserveAspectWidth)
        case .avatar(let avatar):
            AvatarTabIcon(userKey: avatar.accountKey, accountType: AccountType.Specific(accountKey: avatar.accountKey))
                .frame(width: size, height: size)
                .id("\(avatar.accountKey.id)@\(avatar.accountKey.host)")
        case .url(let url):
            UrlTabIcon(icon: url, size: size, preserveAspectWidth: preserveAspectWidth)
                .id(url)
        case .mixed(let mixed):
            if iconOnly {
                sizedMaterialTabIcon(mixed.icon, size: size, preserveAspectWidth: preserveAspectWidth)
            } else {
                ZStack(
                    alignment: .bottomTrailing
                ) {
                    AvatarTabIcon(userKey: mixed.accountKey, accountType: AccountType.Specific(accountKey: mixed.accountKey))
                        .frame(width: size, height: size)
                        .id("\(mixed.accountKey.id)@\(mixed.accountKey.host)")
                    MaterialTabIcon(icon: mixed.icon)
                        .padding(2)
                        .background(Color.white)
                        .foregroundStyle(Color.black)
                        .clipShape(.circle)
                        .frame(width: size / 2, height: size / 2)
                }
                .frame(width: size, height: size)
            }
        case .favIcon(let favIcon):
            FavTabIcon(host: favIcon.host)
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: faviconCornerRadius, style: .continuous))
                .id(favIcon.host)
        }
    }
}

public extension TabIcon {
    init(
        tabItem: UiTimelineTabItem,
        size: CGFloat = 20,
        iconOnly: Bool = false,
        preserveAspectWidth: Bool = false
    ) {
        self.init(icon: tabItem.icon, size: size, iconOnly: iconOnly, preserveAspectWidth: preserveAspectWidth)
    }
}

private struct UrlTabIcon: View {
    let icon: IconType.Url
    let size: CGFloat
    let preserveAspectWidth: Bool
    @State private var pluginImage: UiMediaImage?
    @State private var failedRevision: UInt64?

    var body: some View {
        if icon.pluginId == nil {
            content(icon.image)
        } else {
            content(pluginImage)
                .task {
                    for await image in icon.observeImage() {
                        guard !Task.isCancelled else { return }
                        pluginImage = image
                        failedRevision = nil
                    }
                }
                .onDisappear { pluginImage = nil }
        }
    }

    @ViewBuilder
    private func content(_ image: UiMediaImage?) -> some View {
        let revision = ProxyMediaImages.shared.revision
        if let fallback = icon.fallback, image == nil || failedRevision == revision {
            sizedMaterialTabIcon(fallback, size: size, preserveAspectWidth: preserveAspectWidth)
        } else {
            NetworkImage(
                data: image,
                contentMode: icon.fallback == nil ? .fit : .fill,
                onImageFailure: icon.fallback == nil ? nil : { failedRevision = revision }
            )
            .frame(width: size, height: size)
            .clipShape(RoundedRectangle(cornerRadius: min(faviconCornerRadius, size * 0.2), style: .continuous))
        }
    }
}

public struct MaterialTabIcon: View {
    private let icon: UiIcon

    public init(icon: UiIcon) {
        self.icon = icon
    }

    public var body: some View {
        Image(fontAwesome: icon.fontAwesomeIcon)
            .resizable()
            .scaledToFit()
    }
}

@ViewBuilder
private func sizedMaterialTabIcon(
    _ icon: UiIcon,
    size: CGFloat,
    preserveAspectWidth: Bool
) -> some View {
    if preserveAspectWidth {
        MaterialTabIcon(icon: icon)
            .frame(height: size)
    } else {
        MaterialTabIcon(icon: icon)
            .frame(width: size, height: size)
    }
}

public struct AvatarTabIcon: View {

    @StateObject private var presenter: KotlinPresenter<UserState>

    public init(userKey: MicroBlogKey, accountType: AccountType) {
        self._presenter = .init(wrappedValue: .init(presenter: UserPresenter(accountType: accountType, userKey: userKey)))
    }

    public var body: some View {
        StateView(state: presenter.state.user) { user in
            AvatarView(data: user.avatar)
        } loadingContent: {
            Image(fontAwesome: .globe)
                .resizable()
                .scaledToFit()
                .redacted(reason: .placeholder)
        }
    }
}

public struct FavTabIcon: View {
    @StateObject private var presenter: KotlinPresenter<UiState<NSString>>

    public init(host: String) {
        self._presenter = .init(wrappedValue: .init(presenter: FavIconPresenter(host: host)))
    }

    public var body: some View {
        StateView(state: presenter.state) { url in
            NetworkImage(data: UiMediaImage(url: String(url), proxy: ProxyRef.Global.shared))
                .clipShape(RoundedRectangle(cornerRadius: faviconCornerRadius, style: .continuous))
        } loadingContent: {
            Image(fontAwesome: .globe)
                .resizable()
                .scaledToFit()
                .redacted(reason: .placeholder)
        }
    }
}
