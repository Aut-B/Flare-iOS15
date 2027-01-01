import FlareAppleCore
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import SwiftUI

struct ProfileScreen: View {
    let accountType: AccountType
    let onFollowingClick: (MicroBlogKey) -> Void
    let onFansClick: (MicroBlogKey) -> Void
    let onProfileInsight: (MicroBlogKey) -> Void
    let onProfileShareScreenshot: (MicroBlogKey) -> Void
    let onProfileCrossPost: (MicroBlogKey) -> Void
    let onEditAccount: (MicroBlogKey) -> Void
    let goBack: () -> Void
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.timelineAppearance.aiConfig.agent) private var agentEnabled

    @State private var presenter: KotlinPresenter<ProfileState>
    @State private var tabSelection = ProfileTabSelection()
    @State private var isTabBarPinned = false

    init(
        accountType: AccountType,
        userKey: MicroBlogKey?,
        onFollowingClick: @escaping (MicroBlogKey) -> Void,
        onFansClick: @escaping (MicroBlogKey) -> Void,
        onProfileInsight: @escaping (MicroBlogKey) -> Void = { _ in },
        onProfileShareScreenshot: @escaping (MicroBlogKey) -> Void = { _ in },
        onProfileCrossPost: @escaping (MicroBlogKey) -> Void = { _ in },
        onEditAccount: @escaping (MicroBlogKey) -> Void = { _ in },
        goBack: @escaping () -> Void = {}
    ) {
        self.accountType = accountType
        self.onFollowingClick = onFollowingClick
        self.onFansClick = onFansClick
        self.onProfileInsight = onProfileInsight
        self.onProfileShareScreenshot = onProfileShareScreenshot
        self.onProfileCrossPost = onProfileCrossPost
        self.onEditAccount = onEditAccount
        self.goBack = goBack
        _presenter = .init(
            wrappedValue: .init(
                presenter: ProfilePresenter(accountType: accountType, userKey: userKey)
            )
        )
    }

    var body: some View {
        GeometryReader { proxy in
            profileContent(usesPlainProfileStyle: proxy.size.width < 840)
        }
    }

    private func profileContent(usesPlainProfileStyle: Bool) -> some View {
        let tabsState = presenter.state.tabs
        let tabCount: Int? = switch onEnum(of: tabsState) {
        case .loading: nil
        case .success(let state): state.data.cast(ProfileState.Tab.self).count
        case .error: 0
        }
        let showsTabBar = tabCount.map { $0 > 1 } ?? true
        let tabStyle = FlareTabBarStyle(timelineDisplayMode: timelineDisplayMode)
        let usesCardHeader = tabStyle == .pill
        let usesPlainSheet = usesPlainProfileStyle && !usesCardHeader
        let headerSpacing: CGFloat = usesPlainSheet && showsTabBar ? 0 : 12

        return ScrollView {
            VStack(spacing: headerSpacing) {
                VStack(spacing: 0) {
                    ProfileHeader(
                        user: presenter.state.userState,
                        relation: presenter.state.relationState,
                        followButtonState: presenter.state.followButtonState,
                        isMe: presenter.state.isMe,
                        accountSettingsAvailability: presenter.state.accountSettingsAvailability,
                        onEditAccountClick: editAccountAction,
                        onFollowClick: { user, followButtonState in
                            handleFollowAction(user: user, followButtonState: followButtonState)
                        },
                        onFollowingClick: onFollowingClick,
                        onFansClick: onFansClick
                    )
                    if usesPlainSheet && tabCount == 1 {
                        Divider()
                            .padding(.top, 8)
                    }
                }
                .environment(\.profileUsesPlainStyle, usesPlainProfileStyle || usesCardHeader)
                .modifier(MacProfileHeaderCard(enabled: usesCardHeader))
                .background(usesPlainSheet ? Color.flareSystemBackground : .clear)
                .onGeometryChange(for: Bool.self) { proxy in
                    let frame = proxy.frame(in: .scrollView(axis: .vertical))
                    return usesCardHeader && frame.height > 0 && frame.maxY + headerSpacing <= 0
                } action: { pinned in
                    isTabBarPinned = pinned
                }

                LazyVStack(spacing: 12, pinnedViews: [.sectionHeaders]) {
                    Section {
                        StateView(state: tabsState) { tabsArray in
                            let tabs = tabsArray.cast(ProfileState.Tab.self)
                            profileTabsContent(tabs: tabs)
                        } errorContent: { error in
                            ListErrorView(error: error) {
                                presenter.state.retryTabs()
                            }
                        } loadingContent: {
                            ProfileTimelineLoadingPlaceholder()
                        }
                    } header: {
                        profileTabPinnedHeader(style: tabStyle, usesPlainProfileStyle: usesPlainProfileStyle)
                    }
                }
            }
            .padding(.bottom, 16)
        }
        .navigationTitle(title)
        .background(usesCardHeader ? Color(.secondarySystemFill) : Color(.windowBackgroundColor))
        .detectScrolling()
        .onSuccessOf(of: tabsState) { tabs in
            tabSelection.update(availableIDs: tabs.cast(ProfileState.Tab.self).map(\.id))
        }
        .toolbar {
//            ToolbarItem(placement: .automatic) {
//                switch onEnum(of: presenter.state.userState) {
//                case .success(let user):
//                    RichText(text: user.data.name)
//                case .loading, .error:
//                    Text(String(localized: "profile_title", defaultValue: "Profile", bundle: .main))
//                }
//            }
            if loadedProfile != nil || agentEnabled || !presenter.state.actions.isEmpty {
                ToolbarItemGroup(placement: .primaryAction) {
                    if let user = loadedProfile {
                        if agentEnabled {
                            let profileInsightTitle = String(
                                localized: "profile_insight_title",
                                defaultValue: "Profile insight",
                                bundle: .main
                            )
                            Button {
                                onProfileInsight(user.key)
                            } label: {
                                Image(fontAwesome: .robot)
                            }
                            .accessibilityLabel(Text(profileInsightTitle))
                            .help(profileInsightTitle)
                        }
                        MacProfileShareMenu(
                            data: MacProfileShareData(
                                userKey: user.key,
                                accountType: accountType,
                                shareUrl: user.url
                            ),
                            onShareScreenshot: {
                                onProfileShareScreenshot(user.key)
                            },
                            onCrossPost: {
                                onProfileCrossPost(user.key)
                            }
                        ) {
                            Image(fontAwesome: .shareNodes)
                        }
                        .accessibilityLabel(Text("fx_share"))
                        .help(String(localized: "fx_share", defaultValue: "Share", bundle: .main))
                    }
                    if let group = presenter.state.actions.first as? ActionMenu.Group {
                        ProfileToolbarMenu(group: group)
                    }
                }
            }
        }
    }
    
    private var editAccountAction: (() -> Void)? {
        guard case .success(let myAccountKeyState) = onEnum(of: presenter.state.myAccountKey) else {
            return nil
        }
        let myAccountKey = myAccountKeyState.data
        return {
            onEditAccount(myAccountKey)
        }
    }

    private var loadedProfile: UiProfile? {
        if case .success(let userState) = onEnum(of: presenter.state.userState) {
            return userState.data
        }
        return nil
    }

    private var title: Text {
        if case .success(let data) = onEnum(of: presenter.state.userState) {
            Text(data.data.name.raw)
        } else {
            Text(String("Profile"))
        }
    }

    @ViewBuilder
    private func profileTabsContent(tabs: [ProfileState.Tab]) -> some View {
        if tabs.isEmpty {
            ListEmptyView()
                .padding()
        } else {
            profileTabContent(tab: tabs[tabSelection[indexIn: tabs.map(\.id)]])
        }
    }

    @ViewBuilder
    private func profileTabPinnedHeader(style: FlareTabBarStyle, usesPlainProfileStyle: Bool) -> some View {
        Group {
            switch onEnum(of: presenter.state.tabs) {
            case .loading:
                ProfileTabsLoadingPlaceholder()
                    .frame(maxWidth: .infinity)
                    .environment(\.profileUsesPlainStyle, usesPlainProfileStyle)
                    .overlay(alignment: .bottom) {
                        if !usesPlainProfileStyle && style.showsDivider {
                            Divider()
                        }
                    }
            case .success(let tabState):
                let tabs = tabState.data.cast(ProfileState.Tab.self)
                if tabs.count > 1 {
                    ProfileTabBar(tabs: tabs, selectedTab: $tabSelection[indexIn: tabs.map(\.id)])
                        .frame(maxWidth: .infinity)
                        .environment(\.profileUsesPlainStyle, usesPlainProfileStyle)
                }
            case .error:
                EmptyView()
            }
        }
        .background {
            if style.showsDivider && usesPlainProfileStyle {
                Color.flareSystemBackground
            } else if style.showsDivider || isTabBarPinned {
                Rectangle().fill(.bar)
            }
        }
    }

    @ViewBuilder
    private func profileTabContent(tab: ProfileState.Tab) -> some View {
        switch onEnum(of: tab) {
        case .timeline(let timeline):
            ProfileTimelineTabContent(presenter: timeline.presenter)
                .id(ObjectIdentifier(timeline.presenter))
        case .media(let media):
            ProfileGalleryTabContent(
                presenter: media.presenter,
                accountType: accountType
            )
            .id(ObjectIdentifier(media.presenter))
        }
    }

    private func handleFollowAction(user: UiProfile, followButtonState: FollowButtonState) {
        switch onEnum(of: followButtonState) {
        case .blocked:
            presenter.state.unblock(userKey: user.key)
        case .following, .requested:
            presenter.state.unfollow(userKey: user.key)
        case .follow, .requestFollow:
            presenter.state.follow(userKey: user.key)
        }
    }
}

struct ProfileWithUserNameAndHostScreen: View {
    @State private var presenter: KotlinPresenter<UserState>
    let accountType: AccountType
    let onFollowingClick: (MicroBlogKey) -> Void
    let onFansClick: (MicroBlogKey) -> Void
    let onProfileInsight: (MicroBlogKey) -> Void
    let onProfileShareScreenshot: (MicroBlogKey) -> Void
    let onProfileCrossPost: (MicroBlogKey) -> Void
    let onEditAccount: (MicroBlogKey) -> Void
    let goBack: () -> Void

    init(
        userName: String,
        host: String,
        accountType: AccountType,
        onFollowingClick: @escaping (MicroBlogKey) -> Void,
        onFansClick: @escaping (MicroBlogKey) -> Void,
        onProfileInsight: @escaping (MicroBlogKey) -> Void = { _ in },
        onProfileShareScreenshot: @escaping (MicroBlogKey) -> Void = { _ in },
        onProfileCrossPost: @escaping (MicroBlogKey) -> Void = { _ in },
        onEditAccount: @escaping (MicroBlogKey) -> Void = { _ in },
        goBack: @escaping () -> Void = {}
    ) {
        self.accountType = accountType
        self.onFollowingClick = onFollowingClick
        self.onFansClick = onFansClick
        self.onProfileInsight = onProfileInsight
        self.onProfileShareScreenshot = onProfileShareScreenshot
        self.onProfileCrossPost = onProfileCrossPost
        self.onEditAccount = onEditAccount
        self.goBack = goBack
        _presenter = .init(
            wrappedValue: .init(
                presenter: ProfileWithUserNameAndHostPresenter(
                    userName: userName,
                    host: host,
                    accountType: accountType
                )
            )
        )
    }

    var body: some View {
        StateView(state: presenter.state.user) { user in
            ProfileScreen(
                accountType: accountType,
                userKey: user.key,
                onFollowingClick: onFollowingClick,
                onFansClick: onFansClick,
                onProfileInsight: onProfileInsight,
                onProfileShareScreenshot: onProfileShareScreenshot,
                onProfileCrossPost: onProfileCrossPost,
                onEditAccount: onEditAccount,
                goBack: goBack
            )
        } loadingContent: {
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .navigationTitle(String(localized: "profile_title", defaultValue: "Profile", bundle: .main))
    }
}

/// Card timelines keep the banner full-bleed and show the rest of the profile header as a
/// post-style card, inset like the timeline cards.
private struct MacProfileHeaderCard: ViewModifier {
    let enabled: Bool

    func body(content: Content) -> some View {
        if enabled {
            content
                .environment(\.profileHeaderCardBelowBanner, true)
        } else {
            content
        }
    }
}

private struct ProfileTimelineTabContent: View {
    @Environment(\.openWindow) private var openWindow
    @State private var presenter: KotlinPresenter<TimelineState>

    init(presenter: TimelinePresenter) {
        _presenter = .init(wrappedValue: .init(presenter: presenter))
    }

    var body: some View {
        TimelinePagingContent(data: presenter.state.listState)
            .environment(\.timelineMediaOpenAction, { post, media, index in
                MacMediaWindowCoordinator.shared.open(
                    post: post,
                    media: media,
                    index: index,
                    openWindow: openWindow
                )
            })
    }
}

private struct ProfileGalleryTabContent: View {
    private let accountType: AccountType
    private let columns = [
        GridItem(.adaptive(minimum: 140, maximum: 240), spacing: 8)
    ]

    @State private var presenter: KotlinPresenter<ProfileMediaState>

    init(
        presenter: ProfileMediaPresenter,
        accountType: AccountType
    ) {
        self.accountType = accountType
        _presenter = .init(wrappedValue: .init(presenter: presenter))
    }

    var body: some View {
        content(data: presenter.state.mediaState)
    }

    @ViewBuilder
    private func content(data: PagingState<ProfileMedia>) -> some View {
        switch onEnum(of: data) {
        case .empty:
            ListEmptyView()
                .padding()
        case .error(let error):
            ListErrorView(error: error.error) {
                _ = error.onRetry()
            }
            .padding()
        case .loading:
            galleryGrid {
                ForEach(0..<12, id: \.self) { _ in
                    ProfileGalleryPlaceholder()
                }
            }
        case .success(let success):
            successContent(success)
        }
    }

    @ViewBuilder
    private func successContent(_ success: PagingStateSuccess<ProfileMedia>) -> some View {
        let count = Int(success.itemCount)
        if count == 0 {
            ListEmptyView()
                .padding()
        } else {
            galleryGrid {
                ForEach(0..<count, id: \.self) { index in
                    let kotlinIndex = Int32(index)
                    Group {
                        if let item = success.peek(index: kotlinIndex) {
                            ProfileGalleryTile(item: item, accountType: accountType)
                        } else {
                            ProfileGalleryPlaceholder()
                        }
                    }
                    .onAppear {
                        _ = success.get(index: kotlinIndex)
                    }
                }
            }
        }

        switch onEnum(of: success.appendState) {
        case .error(let error):
            ListErrorView(error: error.error) {
                success.retry()
            }
            .padding()
        case .loading:
            ProgressView()
                .padding()
                .frame(maxWidth: .infinity)
        case .notLoading:
            EmptyView()
        }
    }

    private func galleryGrid<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        LazyVGrid(columns: columns, spacing: 8) {
            content()
        }
        .padding(.horizontal)
    }
}

private struct ProfileGalleryTile: View {
    @Environment(\.openWindow) private var openWindow
    @Environment(\.openURL) private var openURL

    let item: ProfileMedia
    let accountType: AccountType

    var body: some View {
        Color.clear
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                GeometryReader { proxy in
                    ZStack(alignment: .topTrailing) {
                        imageContent
                            .frame(width: proxy.size.width, height: proxy.size.height)
                            .clipped()

                        mediaBadge
                    }
                    .frame(width: proxy.size.width, height: proxy.size.height)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .stroke(Color.flareSeparator.opacity(0.6), lineWidth: 1)
            }
            .contentShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            .onTapGesture {
                openMedia()
            }
    }

    @ViewBuilder
    private var imageContent: some View {
        if let media = item.media.preview {
            NetworkImage(
                data: media
            )
        } else {
            ProfileGalleryPlaceholder()
        }
    }

    @ViewBuilder
    private var mediaBadge: some View {
        switch item.media.profileGalleryMediaKind {
        case .image:
            EmptyView()
        case .video:
            Image(systemName: "play.fill")
                .profileGalleryBadgeStyle()
        case .gif:
            Text("GIF")
                .font(.caption2.bold())
                .profileGalleryBadgeStyle()
        case .audio:
            Image(systemName: "waveform")
                .profileGalleryBadgeStyle()
        }
    }

    private func openMedia() {
        if let post = item.status.timelineContentPost {
            if post.mediaClickPolicy == .openPostClickEvent {
                post.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                return
            }
            MacMediaWindowCoordinator.shared.open(
                post: post,
                media: item.media,
                index: Int(item.index),
                openWindow: openWindow
            )
        } else {
            MacMediaWindowCoordinator.shared.open(
                medias: [item.media],
                initialIndex: 0,
                preview: item.media.profileGalleryRoutePreviewURL,
                openWindow: openWindow
            )
        }
    }
}

private struct ProfileGalleryPlaceholder: View {
    var body: some View {
        Rectangle()
            .fill(Color.flareSecondarySystemBackground)
            .overlay {
                Image(systemName: "photo")
                    .foregroundStyle(.secondary)
            }
            .aspectRatio(1, contentMode: .fit)
            .redacted(reason: .placeholder)
    }
}

private enum ProfileGalleryMediaKind {
    case image
    case video
    case gif
    case audio
}

private extension View {
    func profileGalleryBadgeStyle() -> some View {
        self
            .foregroundStyle(.white)
            .padding(6)
            .background(.black.opacity(0.62), in: Capsule())
            .padding(6)
    }
}

private extension UiMedia {
    var profileGalleryMediaKind: ProfileGalleryMediaKind {
        switch onEnum(of: self) {
        case .image:
            .image
        case .video:
            .video
        case .gif:
            .gif
        case .ugoira:
            .video
        case .audio:
            .audio
        }
    }

    var profileGalleryPreviewURL: String? {
        switch onEnum(of: self) {
        case .image(let image):
            image.previewUrl.isEmpty ? image.url : image.previewUrl
        case .video(let video):
            video.thumbnailUrl.isEmpty ? video.url : video.thumbnailUrl
        case .gif(let gif):
            gif.previewUrl.isEmpty ? gif.url : gif.previewUrl
        case .ugoira(let animation):
            animation.previewUrl
        case .audio(let audio):
            audio.previewUrl
        }
    }

    var profileGalleryRoutePreviewURL: String? {
        switch onEnum(of: self) {
        case .image(let image):
            image.previewUrl
        case .video(let video):
            video.thumbnailUrl
        case .gif(let gif):
            gif.previewUrl
        case .ugoira(let animation):
            animation.previewUrl
        case .audio:
            nil
        }
    }

    var profileGalleryCustomHeaders: [String: String]? {
        switch onEnum(of: self) {
        case .image(let image):
            image.customHeaders
        case .video(let video):
            video.customHeaders
        case .gif(let gif):
            gif.customHeaders
        case .ugoira(let animation):
            animation.customHeaders
        case .audio(let audio):
            audio.customHeaders
        }
    }
}
