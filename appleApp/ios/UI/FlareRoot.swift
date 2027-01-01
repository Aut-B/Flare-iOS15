import SwiftUI
import Combine
import FlareAppleUI
import KotlinSharedUI
import FlareAppleCore
import SwiftUIIntrospect
import UIKit
import NavigationBackport

extension Notification.Name {
    static let tabTapped = Notification.Name("tabTapped")
    static let tabDoubleTapped = Notification.Name("tabDoubleTapped")
}

extension EnvironmentValues {
    @Entry var tabBarNotificationCenter: NotificationCenter? = nil
}

@MainActor
final class TabBarScrollToTopObserver {
    private weak var center: NotificationCenter?
    private var subscription: AnyCancellable?

    func observe(_ center: NotificationCenter?, scrollToTop: @escaping () -> Void) {
        guard self.center !== center else { return }
        self.center = center
        subscription = center?.publisher(for: .tabTapped).sink { _ in scrollToTop() }
    }
}

@available(iOS 18.0, *)
struct FlareRoot: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.globalAppearance) private var globalAppearance
    @Environment(\.timelineAppearance) private var timelineAppearance
    @Environment(\.appSettings) private var appSettings
    @Environment(\.aiConfig) private var aiConfig
    @Environment(\.translateConfig) private var translateConfig
    @StateObject private var homeTabsPresenter = KotlinPresenter(presenter: HomeTabsPresenter())
    @StateObject private var notificationBadgePresenter = KotlinPresenter(presenter: AllNotificationBadgePresenter())
    @StateObject private var secondaryTabsPresenter = KotlinPresenter(presenter: SecondaryTabsPresenter())
    @StateObject private var aiAgentEnabledPresenter = KotlinPresenter(presenter: AiAgentEnabledPresenter())
    @ObservedObject private var instagramStore = InstagramStore.shared
    @State private var inAppNotification = SwiftInAppNotification.shared
    @State var selectedTab: String?
    @State private var loginRoute: Route?

    // iPhone Duo also has a regular width when unfolded; these shortcuts are iPad-only.
    private var showsSidebarShortcuts: Bool {
        UIDevice.current.userInterfaceIdiom == .pad && horizontalSizeClass == .regular
    }
    
    var body: some View {
        StateView(state: homeTabsPresenter.state.tabs) { tabs in
            let items = tabs.cast(HomeTabsPresenterStateHomeTabs.self)
            FlareRootSessionChallengeScope { launchSessionChallenge in
                TabView(selection: $selectedTab) {
                    ForEach(items, id: \.name) { tab in
                        Tab(value: homeTabKey(tab), role: homeTabRoute(tab) == .discover ? .some(.search) : .none) {
                            propagateThemeEnvironment(
                                Router { onNavigate in
                                    homeTabRoute(tab).view(onNavigate: onNavigate, goBack: {})
                                },
                                launchSessionChallenge: launchSessionChallenge
                            )
                        } label: {
                            Label {
                                Text(homeTabTitle(tab))
                            } icon: {
                                Image(fontAwesome: homeTabIcon(tab))
                            }
                            .adaptiveLabelStyle(globalAppearance.showBottomBarLabels || horizontalSizeClass == .regular)
                        }
                        .badge(homeTabRoute(tab) == .notification ? Int(notificationBadgePresenter.state.count) : 0)
                    }
                    if showsInstagramMainTab {
                        Tab(value: "route:instagram") {
                            propagateThemeEnvironment(
                                Router { onNavigate in
                                    Route.instagram.view(onNavigate: onNavigate, goBack: {})
                                },
                                launchSessionChallenge: launchSessionChallenge
                            )
                        } label: {
                            Label {
                                Text("Instagram")
                            } icon: {
                                Image(fontAwesome: .photoFilm)
                            }
                            .adaptiveLabelStyle(globalAppearance.showBottomBarLabels || horizontalSizeClass == .regular)
                        }
                    }
                    if showsWereadMainTab {
                        Tab(value: "route:weread") {
                            propagateThemeEnvironment(
                                Router { onNavigate in
                                    Route.weread.view(onNavigate: onNavigate, goBack: {})
                                },
                                launchSessionChallenge: launchSessionChallenge
                            )
                        } label: {
                            Label {
                                Text("微信读书")
                            } icon: {
                                Image(fontAwesome: .bookmark)
                            }
                            .adaptiveLabelStyle(globalAppearance.showBottomBarLabels || horizontalSizeClass == .regular)
                        }
                    }
                    if showsSidebarShortcuts {
                        if case .success(let data) = onEnum(of: secondaryTabsPresenter.state.items) {
                            let items = data.data.cast(SecondaryTabsPresenter.Item.self)
                            ForEach(items, id: \.accountKey) { item in
                                let tabs = item.tabs.compactMap { tab in
                                    route(for: tab, accountKey: item.accountKey).map { (tab: tab, route: $0) }
                                }
                                TabSection {
                                    ForEach(tabs, id: \.tab) { destination in
                                        secondarySidebarShortcut(
                                            destination.tab,
                                            route: destination.route,
                                            launchSessionChallenge: launchSessionChallenge
                                        )
                                    }
                                } header: {
                                    StateView(state: item.user) { user in
                                        UserOnelineView(data: user)
                                    } errorContent: { _ in
                                        Text("account_management_title")
                                    } loadingContent: {
                                        Text("account_management_title")
                                    }
                                }
                                .tabPlacement(.sidebarOnly)
                            }
                        }
                        ForEach(SecondarySidebarStaticRoute.allCases.filter { route in
                            !route.isPhoneLiteHidden
                            && (route != .agentHistory || aiAgentEnabledPresenter.state.enabled)
                        }, id: \.self) { route in
                            secondarySidebarStaticRoute(
                                route,
                                launchSessionChallenge: launchSessionChallenge
                            )
                        }
                    }
                }
                .modifier(IPadCompactTabBarModifier(primaryTabIDs: items.map(\.name)))
                .modifier(TabBarTapModifier(onDoubleTap: {
                    NotificationCenter.default.post(name: .tabDoubleTapped, object: selectedTab)
                }))
                .tabViewStyle(.sidebarAdaptable)
                .tabViewSidebarBottomBar {
                    if showsSidebarShortcuts {
                        VStack(spacing: 6) {
                            Divider()
                                .padding(.horizontal, 36)
                            Button {
                                loginRoute = .serviceSelect
                            } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: "plus")
                                        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                                        .frame(width: 24)
                                        .accessibilityHidden(true)
                                    Text("add_account")
                                }
                                .padding(.horizontal, 36)
                                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                                .contentShape(Rectangle())
                            }
                        }
                    }
                }
                .modifier(
                    TabBarMinimizeModifier(
                        minimizesOnScroll: globalAppearance.bottomBarBehavior.minimizesBarsOnScroll
                    )
                )
                .background(Color(.systemGroupedBackground))
            }
            .flareSessionChallengeHost(collectGlobalPrompts: true) { relogin in
                loginRoute = .relogin(relogin.accountKey, relogin.platformId)
            }
            .sheet(item: $loginRoute) { route in
                NBNavigationStack {
                    route.view(
                        onNavigate: { loginRoute = $0 },
                        goBack: { loginRoute = nil }
                    )
                    .toolbar {
                        if case .serviceSelect = route {
                            ToolbarItem(placement: .cancellationAction) {
                                Button("Cancel", role: .cancel) {
                                    loginRoute = nil
                                }
                            }
                        }
                    }
                }
            }
            .onAppear {
                inAppNotification.onRelogin = { toast in
                    loginRoute = .relogin(toast.accountKey, toast.platformId)
                }
            }
        } loadingContent: {
            SplashScreen()
        }
    }

    // iOS 18's TabView { Tab(...) } does not reliably propagate updates to custom
    // @Environment values injected above TabView into already-mounted Tab contents.
    private func propagateThemeEnvironment<Content: View>(
        _ content: Content,
        launchSessionChallenge: ((SessionChallengeException, @escaping () -> Void) -> Void)?
    ) -> some View {
        content
            .environment(\.aiConfig, aiConfig)
            .environment(\.translateConfig, translateConfig)
            .environment(\.appSettings, appSettings)
            .environment(\.globalAppearance, globalAppearance)
            .environment(\.timelineAppearance, timelineAppearance)
            .environment(\.launchSessionChallenge, launchSessionChallenge)
    }

    @TabContentBuilder<String?>
    private func secondarySidebarShortcut(
        _ tab: SecondaryTabsPresenter.Tab,
        route: Route,
        launchSessionChallenge: ((SessionChallengeException, @escaping () -> Void) -> Void)?
    ) -> some TabContent<String?> {
        Tab(value: "secondary:\(tab.hashValue)") {
            propagateThemeEnvironment(
                SidebarRouteScreen(route: route),
                launchSessionChallenge: launchSessionChallenge
            )
        } label: {
            Label {
                Text(tab.title.text)
            } icon: {
                Image(fontAwesome: tab.icon.fontAwesomeIcon)
            }
        }
        .tabPlacement(.sidebarOnly)
    }

    @TabContentBuilder<String?>
    private func secondarySidebarStaticRoute(
        _ route: SecondarySidebarStaticRoute,
        launchSessionChallenge: ((SessionChallengeException, @escaping () -> Void) -> Void)?
    ) -> some TabContent<String?> {
        Tab(value: route.selectionValue) {
            propagateThemeEnvironment(
                SidebarRouteScreen(route: route.route),
                launchSessionChallenge: launchSessionChallenge
            )
        } label: {
            Label {
                Text(route.title)
            } icon: {
                Image(fontAwesome: route.icon)
            }
        }
        .tabPlacement(.sidebarOnly)
    }
    private var hasInstagramAccount: Bool {
        if instagramStore.isLoggedIn { return true }
        guard case .success(let data) = onEnum(of: secondaryTabsPresenter.state.items) else { return false }
        let items = data.data.cast(SecondaryTabsPresenter.Item.self)
        return items.contains { $0.accountKey.host == "instagram.com" }
    }

    private var showsInstagramMainTab: Bool {
        guard hasInstagramAccount else { return false }
        return UIDevice.current.userInterfaceIdiom == .pad && horizontalSizeClass == .compact
    }

    private var showsWereadMainTab: Bool {
        guard !FlareBuildVariant.isPhoneLite else { return false }
        guard UIDevice.current.userInterfaceIdiom == .pad else { return true }
        return horizontalSizeClass == .compact
    }
}

private struct FlareRootSessionChallengeScope<Content: View>: View {
    @Environment(\.launchSessionChallenge) private var launchSessionChallenge
    @ViewBuilder let content: (((SessionChallengeException, @escaping () -> Void) -> Void)?) -> Content

    var body: some View {
        content(launchSessionChallenge)
    }
}
private extension View {
    @ViewBuilder
    func adaptiveLabelStyle(_ showLabel: Bool) -> some View {
        if showLabel {
            self.labelStyle(.automatic)
        } else {
            self.labelStyle(.iconOnly)
        }
    }

    @ViewBuilder
    func flareTabBarBackgroundVisible() -> some View {
        if #available(iOS 16.0, *) {
            self.toolbarBackground(.visible, for: .tabBar)
        } else {
            self
        }
    }
}
struct BackportFlareRoot: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.globalAppearance) private var globalAppearance
    @StateObject private var homeTabsPresenter = KotlinPresenter(presenter: HomeTabsPresenter())
    @StateObject private var notificationBadgePresenter = KotlinPresenter(presenter: AllNotificationBadgePresenter())
    @StateObject private var secondaryTabsPresenter = KotlinPresenter(presenter: SecondaryTabsPresenter())
    @ObservedObject private var instagramStore = InstagramStore.shared
    @State private var inAppNotification = SwiftInAppNotification.shared
    @State private var tabBarNotifications = NotificationCenter()
    @State var selectedTab: String?
    @State private var reloginRoute: Route?
    
    var body: some View {
        StateView(state: homeTabsPresenter.state.tabs) { tabs in
            let items = tabs.cast(HomeTabsPresenterStateHomeTabs.self)
            let activeTab = items.first { homeTabKey($0) == selectedTab }.map(homeTabKey) ?? items.first.map(homeTabKey)
            TabView(selection: $selectedTab) {
                ForEach(items, id: \.name) { tab in
                    Router { onNavigate in
                        homeTabRoute(tab).view(onNavigate: onNavigate, goBack: {})
                    }
                    .environment(\.tabBarNotificationCenter, homeTabKey(tab) == activeTab ? tabBarNotifications : nil)
                    .flareTabBarBackgroundVisible()
                    .tabItem {
                        Label {
                            Text(homeTabTitle(tab))
                        } icon: {
                            Image(systemName: homeTabSystemIcon(tab))
                        }
                        .adaptiveLabelStyle(globalAppearance.showBottomBarLabels)
                    }
                    .badge(homeTabRoute(tab) == .notification ? Int(notificationBadgePresenter.state.count) : 0)
                    .tag(homeTabKey(tab))
                }
                if showsInstagramMainTab {
                    Router { onNavigate in
                        Route.instagram.view(onNavigate: onNavigate, goBack: {})
                    }
                    .tabItem {
                        Label {
                            Text("Instagram")
                        } icon: {
                            Image(systemName: "camera")
                        }
                        .adaptiveLabelStyle(globalAppearance.showBottomBarLabels)
                    }
                    .tag("route:instagram")
                }
                if showsWereadMainTab {
                    Router { onNavigate in
                        Route.weread.view(onNavigate: onNavigate, goBack: {})
                    }
                    .tabItem {
                        Label {
                            Text("微信读书")
                        } icon: {
                            Image(systemName: "book.fill")
                        }
                        .adaptiveLabelStyle(globalAppearance.showBottomBarLabels)
                    }
                    .tag("route:weread")
                }
            }
            .modifier(BackportTabBarTapModifier(
                onTap: { tabBarNotifications.post(name: .tabTapped, object: nil) },
                onDoubleTap: { tabBarNotifications.post(name: .tabDoubleTapped, object: activeTab) }
            ))
            .background(Color(.systemGroupedBackground))
            .flareSessionChallengeHost(collectGlobalPrompts: true) { relogin in
                reloginRoute = .relogin(relogin.accountKey, relogin.platformId)
            }
            .sheet(item: $reloginRoute) { route in
                NBNavigationStack {
                    route.view(
                        onNavigate: { reloginRoute = $0 },
                        goBack: { reloginRoute = nil }
                    )
                }
            }
            .onAppear {
                inAppNotification.onRelogin = { toast in
                    reloginRoute = .relogin(toast.accountKey, toast.platformId)
                }
            }
        } loadingContent: {
            SplashScreen()
        }
    }
    private var hasInstagramAccount: Bool {
        if instagramStore.isLoggedIn { return true }
        guard case .success(let data) = onEnum(of: secondaryTabsPresenter.state.items) else { return false }
        let items = data.data.cast(SecondaryTabsPresenter.Item.self)
        return items.contains { $0.accountKey.host == "instagram.com" }
    }

    private var showsInstagramMainTab: Bool {
        guard hasInstagramAccount else { return false }
        return UIDevice.current.userInterfaceIdiom == .pad && horizontalSizeClass == .compact
    }

    private var showsWereadMainTab: Bool {
        guard !FlareBuildVariant.isPhoneLite else { return false }
        guard UIDevice.current.userInterfaceIdiom == .pad else { return true }
        return horizontalSizeClass == .compact
    }
}

private func homeTabKey(_ tab: HomeTabsPresenterStateHomeTabs) -> String {
    tab.name.lowercased()
}

private func homeTabRoute(_ tab: HomeTabsPresenterStateHomeTabs) -> Route {
    switch tab {
    case .notifications:
        return .notification
    case .discover:
        return .discover
    case .home:
        return .home
    }
}

private func homeTabTitle(_ tab: HomeTabsPresenterStateHomeTabs) -> LocalizedStringKey {
    switch tab {
    case .notifications:
        return "home_tab_notifications_title"
    case .discover:
        return "discover_title"
    case .home:
        return "home_tab_home_title"
    }
}

private func homeTabIcon(_ tab: HomeTabsPresenterStateHomeTabs) -> FontAwesomeIcon {
    switch tab {
    case .notifications:
        return .bell
    case .discover:
        return .magnifyingGlass
    case .home:
        return .house
    }
}
private func homeTabSystemIcon(_ tab: HomeTabsPresenterStateHomeTabs) -> String {
    switch tab {
    case .notifications:
        return "bell.fill"
    case .discover:
        return "magnifyingglass"
    case .home:
        return "house.fill"
    }
}

private struct SidebarRouteScreen: View {
    let route: Route

    var body: some View {
        Router { onNavigate in
            route.view(
                onNavigate: onNavigate,
                goBack: {}
            )
        }
    }
}

private enum SecondarySidebarStaticRoute: CaseIterable {
    case drafts
    case rssManagement
    case weread
    case instagram
    case xiaohongshu
    case localHistory
    case agentHistory
    case settings

    var isPhoneLiteHidden: Bool {
        guard FlareBuildVariant.isPhoneLite else { return false }
        switch self {
        case .weread, .xiaohongshu:
            return true
        default:
            return false
        }
    }

    var selectionValue: String {
        switch self {
        case .drafts:
            return "route:drafts"
        case .rssManagement:
            return "route:rssManagement"
        case .weread:
            return "route:weread"
        case .instagram:
            return "route:instagram"
        case .xiaohongshu:
            return "route:xiaohongshu"
        case .localHistory:
            return "route:localHistory"
        case .agentHistory:
            return "route:agentHistory"
        case .settings:
            return "route:settings"
        }
    }

    var route: Route {
        switch self {
        case .drafts:
            return .draftBox
        case .rssManagement:
            return .rssManagement
        case .weread:
            return .weread
        case .instagram:
            return .instagram
        case .xiaohongshu:
            return .xiaohongshu
        case .localHistory:
            return .localHostory
        case .agentHistory:
            return .agentHistory
        case .settings:
            return .settings
        }
    }

    var title: LocalizedStringKey {
        switch self {
        case .drafts:
            return "Drafts"
        case .rssManagement:
            return "settings_rss_management_title"
        case .weread:
            return "微信读书"
        case .instagram:
            return "Instagram"
        case .xiaohongshu:
            return "小红书"
        case .localHistory:
            return "local_history_title"
        case .agentHistory:
            return "agent_history_title"
        case .settings:
            return "settings_title"
        }
    }

    var icon: FontAwesomeIcon {
        switch self {
        case .drafts:
            return .penToSquare
        case .rssManagement:
            return .squareRss
        case .weread:
            return .bookmark
        case .instagram:
            return .photoFilm
        case .xiaohongshu:
            return .image
        case .localHistory:
            return .clockRotateLeft
        case .agentHistory:
            return .robot
        case .settings:
            return .gear
        }
    }
}

// iOS 15 回退：共享 TabBarTapModifier 的 introspect 只覆盖 iOS 17+，
// 6S(iOS15.8.8) 上单击回顶/双击刷新手势不会安装，这里放宽到 iOS 15~27。
private struct BackportTabBarTapModifier: ViewModifier {
    @State private var target = TabBarTapTarget()
    var onTap: (() -> Void)? = nil
    let onDoubleTap: () -> Void

    func body(content: Content) -> some View {
        content.introspect(.tabView, on: .iOS(.v15, .v16, .v17, .v18, .v26, .v27)) { tabBarController in
            target.install(on: tabBarController.tabBar, onTap: onTap, onDoubleTap: onDoubleTap)
        }
    }
}
