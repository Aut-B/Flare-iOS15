import SwiftUI
import Combine
import FlareAppleUI
import KotlinSharedUI
import FlareAppleCore
import UIKit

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
    @State private var homeTabsPresenter = KotlinPresenter(presenter: HomeTabsPresenter())
    @State private var notificationBadgePresenter = KotlinPresenter(presenter: AllNotificationBadgePresenter())
    @State private var secondaryTabsPresenter = KotlinPresenter(presenter: SecondaryTabsPresenter())
    @State private var aiAgentEnabledPresenter = KotlinPresenter(presenter: AiAgentEnabledPresenter())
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
                    if showsSidebarShortcuts {
                        if case .success(let data) = onEnum(of: secondaryTabsPresenter.state.items) {
                            let items = data.data.cast(SecondaryTabsPresenter.Item.self)
                            ForEach(items, id: \.accountKey) { item in
                                let tabs = item.tabs.compactMap { tab in
                                    route(for: tab).map { (tab: tab, route: $0) }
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
                            route != .agentHistory || aiAgentEnabledPresenter.state.enabled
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
                NavigationStack {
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
}
struct BackportFlareRoot: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.globalAppearance) private var globalAppearance
    @State private var homeTabsPresenter = KotlinPresenter(presenter: HomeTabsPresenter())
    @State private var notificationBadgePresenter = KotlinPresenter(presenter: AllNotificationBadgePresenter())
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
                    .toolbarBackground(.visible, for: .tabBar)
                    .tabItem {
                        Label {
                            Text(homeTabTitle(tab))
                        } icon: {
                            Image(fontAwesome: homeTabIcon(tab))
                        }
                        .adaptiveLabelStyle(globalAppearance.showBottomBarLabels)
                    }
                    .badge(homeTabRoute(tab) == .notification ? Int(notificationBadgePresenter.state.count) : 0)
                    .tag(homeTabKey(tab))
                }
            }
            .modifier(TabBarTapModifier(
                onTap: { tabBarNotifications.post(name: .tabTapped, object: nil) },
                onDoubleTap: { tabBarNotifications.post(name: .tabDoubleTapped, object: activeTab) }
            ))
            .background(Color(.systemGroupedBackground))
            .flareSessionChallengeHost(collectGlobalPrompts: true) { relogin in
                reloginRoute = .relogin(relogin.accountKey, relogin.platformId)
            }
            .sheet(item: $reloginRoute) { route in
                NavigationStack {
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
    case localHistory
    case agentHistory
    case settings

    var selectionValue: String {
        switch self {
        case .drafts:
            return "route:drafts"
        case .rssManagement:
            return "route:rssManagement"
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
        case .localHistory:
            return .clockRotateLeft
        case .agentHistory:
            return .robot
        case .settings:
            return .gear
        }
    }
}
