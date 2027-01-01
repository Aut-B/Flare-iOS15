import SwiftUI
@preconcurrency import KotlinSharedUI
import LazyPager
import Combine
import FlareAppleCore
import FlareAppleUI
import NavigationBackport

struct Router<Root: View>: View {
    @Environment(\.openURL) private var openURL
    @ViewBuilder let root: (@escaping (Route) -> Void) -> Root
    // iOS 15 回退：navigation 是 ObservableObject，需用 @StateObject 订阅其刷新
    // （@State 持有类对象不会订阅 objectWillChange）。
    @StateObject private var navigation = RouterNavigationState()
    @State private var alertRoute: Route? = nil
    @StateObject private var deepLinkPresenter: KotlinPresenter<DeepLinkPresenterState>
    @State private var deepLinkHandler: DeepLinkHandler
    private let pluginOAuthCallbacks = PluginOAuthCallbackFacadeV1()
    
    init(@ViewBuilder root: @escaping (@escaping (Route) -> Void) -> Root) {
        self.root = root
        let handler = DeepLinkHandler()
        self._deepLinkPresenter = .init(wrappedValue: .init(presenter: DeepLinkPresenter(onRoute: { [weak handler] deeplinkRoute in
            if let route = Route.fromDeepLinkRoute(deeplinkRoute: deeplinkRoute){
                handler?.onRoute?(route)
            }
        }, onLink: { [weak handler] link in
            handler?.onLink?(link)
        })))
        self.deepLinkHandler = handler
    }
    
    var body: some View {
        // iOS 15 回退：NavigationStack 是 iOS 16+，用 NavigationBackport 的
        // NBNavigationStack 承载上游新的 RouterNavigationState 路径绑定。
        NBNavigationStack(path: $navigation.backStack) {
            root({ route in
                navigate(route: route)
            })
            .nbNavigationDestination(for: Route.self) { route in
                route.view(
                    onNavigate: { route in navigate(route: route) },
                    goBack: navigation.goBack
                )
            }
        }
        .environment(\.timelineMediaActionHandler, IOSTimelineMediaActions.handler)
        .sheet(item: $navigation.sheet, onDismiss: { navigation.flushPendingRoute() }) { route in
            if #available(iOS 18.0, *) {
                NBNavigationStack {
                    route.view(
                        onNavigate: { route in navigate(route: route) },
                        goBack: navigation.dismissSheet
                    )
                }
            } else {
                LegacySheetNavigationHost(
                    route: route,
                    isSheetRoute: isSheetRoute,
                    onParentNavigate: { destination in navigate(route: destination) },
                    onDismiss: navigation.dismissSheet
                )
            }
        }
        .fullScreenCover(item: $navigation.cover) { route in
            NBNavigationStack {
                route.view(
                    onNavigate: { route in navigate(route: route) },
                    goBack: navigation.dismissCover
                )
            }
            .background(ClearFullScreenBackground())
            .colorScheme(.dark)
        }
        .alert(alertRoute?.alertTitle ?? "", isPresented: Binding(get: { alertRoute != nil }, set: { if !$0 { alertRoute = nil } })) {
            alertRoute?.alertActions()
        } message: {
            alertRoute?.alertMessage()
        }
        .transformEnvironment(\.tabBarNotificationCenter) { center in
            if !navigation.backStack.isEmpty || navigation.sheet != nil || navigation.cover != nil || alertRoute != nil {
                center = nil
            }
        }
        .environment(\.openURL, OpenURLAction { url in
            deepLinkPresenter.state.handle(url: url.absoluteString)
            return .handled
        })
        .onOpenURL { url in
            let targetURL = url.openInFlareTargetURL ?? url
            if pluginOAuthCallbacks.canHandle(url: targetURL.absoluteString) {
                Task { try? await pluginOAuthCallbacks.handle(url: targetURL.absoluteString) }
            } else {
                deepLinkPresenter.state.handle(url: targetURL.absoluteString)
            }
        }
        .onAppear {
            deepLinkHandler.onRoute = { route in
                navigate(route: route)
            }
            deepLinkHandler.onLink = { link in
                if let url = URL(string: link) {
                    openURL(url)
                }
            }
        }
    }

    func navigate(route: Route) {
        if route.alertTitle != nil {
            alertRoute = route
        } else if isSheetRoute(route: route) {
            navigation.pendingRoute = nil
            navigation.sheet = route
        } else if isFullScreenCover(route: route) {
            navigation.cover = route
        } else if navigation.backStack.last != route {
            if navigation.sheet != nil {
                // 直接从更多菜单里点「设置」时，sheet 还盖在导航栈上。
                // 先记下目标并收起 sheet，等 onDismiss 后再 push。
                navigation.pendingRoute = route
                navigation.sheet = nil
            } else {
                navigation.backStack.append(route)
                navigation.cover = nil
            }
        }
    }
    
    func isSheetRoute(route: Route) -> Bool {
        switch route {
        case .deepLinkAccountPicker,
                .composeNew,
                .composeCrossPost,
                .composeDraft,
                .composeQuote,
                .composeReply,
                .composeVVOReplyComment,
                .relogin,
                .tabSettings,
                .statusBlueskyReport,
                .statusMisskeyReport,
                .editUserList,
                .statusShareSheet,
                .secondaryMenu,
                .statusInsight,
                .profileInsight,
                .profileShareSheet,
                .accountEdit,
                .statusAddReaction:
            return true
        default:
            return false
        }
    }
    
    func isFullScreenCover(route: Route) -> Bool {
        switch route {
        case .mediaStatusMedia, .mediaImage, .mediaRaw:
            return true
        default:
            return false
        }
    }
}

final class DeepLinkHandler {
    var onRoute: ((Route) -> Void)?
    var onLink: ((String) -> Void)?
}

private struct LegacySheetNavigationHost: View {
    let route: Route
    let isSheetRoute: (Route) -> Bool
    let onParentNavigate: (Route) -> Void
    let onDismiss: () -> Void

    @State private var nestedSheet: Route?

    var body: some View {
        NBNavigationStack {
            route.view(
                onNavigate: handleNavigate,
                goBack: onDismiss
            )
            .nbNavigationDestination(for: Route.self) { destination in
                destination.view(
                    onNavigate: handleNavigate,
                    goBack: {}
                )
            }
        }
        .sheet(item: $nestedSheet) { childRoute in
            NBNavigationStack {
                childRoute.view(
                    onNavigate: onParentNavigate,
                    goBack: { nestedSheet = nil }
                )
            }
        }
    }

    private func handleNavigate(_ destination: Route) {
        if isSheetRoute(destination) {
            nestedSheet = destination
        } else {
            onParentNavigate(destination)
        }
    }
}

private extension URL {
    var openInFlareTargetURL: URL? {
        guard scheme?.lowercased() == "flare",
              host?.lowercased() == "open",
              let targetValue = URLComponents(
                  url: self,
                  resolvingAgainstBaseURL: false
              )?.queryItems?.first(where: { $0.name == "url" })?.value,
              let targetURL = URL(string: targetValue),
              let targetScheme = targetURL.scheme?.lowercased(),
              targetScheme == "https" || targetScheme == "http"
        else {
            return nil
        }
        return targetURL
    }
}
