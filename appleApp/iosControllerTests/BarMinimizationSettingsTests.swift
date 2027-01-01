import XCTest
import UIKit
import SwiftUI
import Combine
import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
@testable import Flare

@MainActor
final class BarMinimizationSettingsTests: XCTestCase {
    func testBottomBarBehaviorMapping() {
        XCTAssertTrue(BottomBarBehavior.minimizeOnScroll.minimizesBarsOnScroll)
        XCTAssertTrue(BottomBarBehavior.hideOnScroll.minimizesBarsOnScroll)
        XCTAssertFalse(BottomBarBehavior.alwaysShow.minimizesBarsOnScroll)
        XCTAssertEqual(BottomBarBehavior.forMinimizeOnScroll(true), .minimizeOnScroll)
        XCTAssertEqual(BottomBarBehavior.forMinimizeOnScroll(false), .alwaysShow)
    }

    func testToggleDescriptionMatchesOSMinimizationCapability() throws {
        let ios26Key = BottomBarMinimizationCopy.descriptionKey(supportsNavigationBarMinimization: false)
        let ios27Key = BottomBarMinimizationCopy.descriptionKey(supportsNavigationBarMinimization: true)
        XCTAssertNotEqual(ios26Key, ios27Key)

        let englishBundlePath = try XCTUnwrap(
            FlareAppleUILocalization.bundle.path(forResource: "en", ofType: "lproj")
        )
        let englishBundle = try XCTUnwrap(Bundle(path: englishBundlePath))
        let ios26Text = englishBundle.localizedString(forKey: ios26Key, value: nil, table: nil)
        let ios27Text = englishBundle.localizedString(forKey: ios27Key, value: nil, table: nil)

        XCTAssertNotEqual(ios26Text, ios26Key)
        XCTAssertNotEqual(ios27Text, ios27Key)
        XCTAssertTrue(ios26Text.localizedCaseInsensitiveContains("tab bar"))
        XCTAssertFalse(ios26Text.localizedCaseInsensitiveContains("navigation bar"))
        XCTAssertTrue(ios27Text.localizedCaseInsensitiveContains("tab bar"))
        XCTAssertTrue(ios27Text.localizedCaseInsensitiveContains("navigation bar"))
    }

    func testTabBarMinimizeModifierSyncsUIKitController() throws {
        guard #available(iOS 26.0, *) else { throw XCTSkip("Tab bar minimization requires iOS 26") }
        let controller = UITabBarController()
        TabBarMinimizeModifier.apply(minimizesOnScroll: true, to: controller)
        XCTAssertEqual(controller.tabBarMinimizeBehavior, .onScrollDown)

        TabBarMinimizeModifier.apply(minimizesOnScroll: false, to: controller)
        XCTAssertEqual(controller.tabBarMinimizeBehavior, .never)

        TabBarMinimizeModifier.apply(minimizesOnScroll: true, to: controller)
        XCTAssertEqual(controller.tabBarMinimizeBehavior, .onScrollDown)
    }

    func testTogglingOffWhileMinimizedRestoresExpandedBarsWithoutScrollingUp() async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Navigation bar minimization requires iOS 27") }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        let controller = makePopulatedTimelineController()
        let state = AppearanceState(bottomBarBehavior: .minimizeOnScroll)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        let host = UIHostingController(
            rootView: ConfigurableCombinedBarHost(controller: controller, state: state)
        )
        window.rootViewController = host
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(800))

        let list = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        let tabBarController = try XCTUnwrap(findTabBarController(in: host))
        let expandedTopInset = list.safeAreaInsets.top
        let expandedBottomInset = list.safeAreaInsets.bottom

        try await scrollDownAndWait(list: list, expandedTopInset: expandedTopInset, expectMinimization: true)
        XCTAssertGreaterThan(expandedTopInset - list.safeAreaInsets.top, 20)
        XCTAssertEqual(tabBarController.tabBarMinimizeBehavior, .onScrollDown)

        // Flip OFF while still scrolled down and minimized — do NOT scroll back to top.
        state.bottomBarBehavior = .alwaysShow
        let deadline = ContinuousClock.now.advanced(by: .seconds(2))
        while ContinuousClock.now < deadline {
            if tabBarController.tabBarMinimizeBehavior == .never &&
                abs(list.safeAreaInsets.top - expandedTopInset) <= 1 &&
                abs(list.safeAreaInsets.bottom - expandedBottomInset) <= 1 {
                break
            }
            try await Task.sleep(for: .milliseconds(50))
        }

        XCTAssertEqual(tabBarController.tabBarMinimizeBehavior, .never)
        XCTAssertEqual(list.safeAreaInsets.top, expandedTopInset, accuracy: 1)
        XCTAssertEqual(list.safeAreaInsets.bottom, expandedBottomInset, accuracy: 1)
    }

    func testScrollMinimizingNavigationBarDefaultsToMinimizing() async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Navigation bar minimization requires iOS 27") }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        let controller = makePopulatedTimelineController()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        window.rootViewController = UIHostingController(rootView: DefaultMinimizingNavHost(controller: controller))
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(800))

        let list = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        let expandedTopInset = list.safeAreaInsets.top

        try await scrollDownAndWait(list: list, expandedTopInset: expandedTopInset, expectMinimization: true)
        XCTAssertGreaterThan(expandedTopInset - list.safeAreaInsets.top, 20)
    }

    func testScrollMinimizingNavigationBarRespondsToGlobalAppearanceToggle() async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Navigation bar minimization requires iOS 27") }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        let controller = makePopulatedTimelineController()
        let state = AppearanceState(bottomBarBehavior: .alwaysShow)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        window.rootViewController = UIHostingController(
            rootView: ConfigurableMinimizingNavHost(controller: controller, state: state)
        )
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(800))

        let list = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        let expandedTopInset = list.safeAreaInsets.top

        // Start disabled (.alwaysShow): scrolling down must NOT minimize the navigation bar.
        try await scrollDownAndWait(list: list, expandedTopInset: expandedTopInset, expectMinimization: false)
        XCTAssertEqual(list.safeAreaInsets.top, expandedTopInset, accuracy: 1)

        // Toggle ON (.minimizeOnScroll): scrolling back to top then down must minimize the navigation bar.
        state.bottomBarBehavior = .minimizeOnScroll
        list.setContentOffset(CGPoint(x: 0, y: -list.adjustedContentInset.top), animated: false)
        try await Task.sleep(for: .milliseconds(400))
        try await scrollDownAndWait(list: list, expandedTopInset: expandedTopInset, expectMinimization: true)
        XCTAssertGreaterThan(expandedTopInset - list.safeAreaInsets.top, 20)

        // Toggle OFF (.alwaysShow): scrolling back to top then down must keep the navigation bar expanded.
        state.bottomBarBehavior = .alwaysShow
        list.setContentOffset(CGPoint(x: 0, y: -list.adjustedContentInset.top), animated: false)
        try await Task.sleep(for: .milliseconds(600))
        try await scrollDownAndWait(list: list, expandedTopInset: expandedTopInset, expectMinimization: false)
        XCTAssertEqual(list.safeAreaInsets.top, expandedTopInset, accuracy: 1)
    }

    func testLiveToggleUpdatesMountedTabBarController() async throws {
        guard #available(iOS 26.0, *) else { throw XCTSkip("Tab bar minimization requires iOS 26") }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        let state = TabBarMinimizeTestState(minimizesOnScroll: true)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        let host = UIHostingController(rootView: ConfigurableTabBarHost(state: state))
        window.rootViewController = host
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(500))

        let tabBarController = try XCTUnwrap(findTabBarController(in: host))
        XCTAssertEqual(tabBarController.tabBarMinimizeBehavior, .onScrollDown)

        state.minimizesOnScroll = false
        try await Task.sleep(for: .milliseconds(300))
        XCTAssertEqual(tabBarController.tabBarMinimizeBehavior, .never)

        state.minimizesOnScroll = true
        try await Task.sleep(for: .milliseconds(300))
        XCTAssertEqual(tabBarController.tabBarMinimizeBehavior, .onScrollDown)
    }

    private func findTabBarController(in controller: UIViewController) -> UITabBarController? {
        if let tabBarController = controller as? UITabBarController {
            return tabBarController
        }
        for child in controller.children {
            if let found = findTabBarController(in: child) {
                return found
            }
        }
        return nil
    }

    private func makePopulatedTimelineController() -> UITimelineCollectionViewController {
        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        var input = TimelineContent()
        input.state = .loaded
        input.items = (0..<40).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        controller.submit(input, columns: 1)
        return controller
    }

    private func scrollDownAndWait(
        list: TimelineCollectionView,
        expandedTopInset: CGFloat,
        expectMinimization: Bool
    ) async throws {
        var targetY: CGFloat = 1_500
        list.setContentOffset(CGPoint(x: 0, y: targetY), animated: true)
        if !expectMinimization {
            try await Task.sleep(for: .milliseconds(900))
            return
        }
        let deadline = ContinuousClock.now.advanced(by: .seconds(4))
        var nextNudge = ContinuousClock.now.advanced(by: .milliseconds(700))
        while ContinuousClock.now < deadline {
            if expandedTopInset - list.safeAreaInsets.top > 20 && !list.isProgrammaticScrolling {
                return
            }
            if ContinuousClock.now >= nextNudge {
                let maxOffsetY = max(targetY, list.contentSize.height - list.bounds.height)
                targetY = min(targetY + 400, maxOffsetY)
                list.setContentOffset(CGPoint(x: 0, y: targetY), animated: true)
                nextNudge = ContinuousClock.now.advanced(by: .milliseconds(700))
            }
            try await Task.sleep(for: .milliseconds(25))
        }
    }

    private final class AppearanceState: ObservableObject {
        @Published var bottomBarBehavior: BottomBarBehavior

        init(bottomBarBehavior: BottomBarBehavior) {
            self.bottomBarBehavior = bottomBarBehavior
        }

        var globalAppearance: GlobalAppearance {
            let defaults = GlobalAppearance.companion.Default
            return defaults.doCopy(
                theme: defaults.theme,
                dynamicTheme: defaults.dynamicTheme,
                colorSeed: defaults.colorSeed,
                pureColorMode: defaults.pureColorMode,
                fontSizeDiff: defaults.fontSizeDiff,
                lineHeightDiff: defaults.lineHeightDiff,
                bottomBarStyle: defaults.bottomBarStyle,
                bottomBarBehavior: bottomBarBehavior,
                inAppBrowser: defaults.inAppBrowser,
                showComposeInHomeTimeline: defaults.showComposeInHomeTimeline,
                showBottomBarLabels: defaults.showBottomBarLabels,
                deckMode: defaults.deckMode,
                showPostInMediaViewer: defaults.showPostInMediaViewer,
                postLineSpacing: defaults.postLineSpacing
            )
        }
    }

    @available(iOS 27.0, *)
    private struct DefaultMinimizingNavHost: View {
        let controller: UITimelineCollectionViewController

        var body: some View {
            NavigationStack {
                HostedTimeline(controller: controller)
                    .ignoresSafeArea(edges: .vertical)
                    .navigationTitle("Timeline")
                    .navigationBarTitleDisplayMode(.inline)
                    .modifier(ScrollMinimizingNavigationBar())
            }
        }
    }

    @available(iOS 27.0, *)
    private struct ConfigurableMinimizingNavHost: View {
        let controller: UITimelineCollectionViewController
        @ObservedObject var state: AppearanceState

        var body: some View {
            NavigationStack {
                HostedTimeline(controller: controller)
                    .ignoresSafeArea(edges: .vertical)
                    .navigationTitle("Timeline")
                    .navigationBarTitleDisplayMode(.inline)
                    .modifier(ScrollMinimizingNavigationBar())
            }
            .environment(\.globalAppearance, state.globalAppearance)
        }
    }

    private struct HostedTimeline: UIViewControllerRepresentable {
        let controller: UITimelineCollectionViewController
        func makeUIViewController(context: Context) -> UITimelineCollectionViewController { controller }
        func updateUIViewController(_ uiViewController: UITimelineCollectionViewController, context: Context) {}
    }

    private final class TabBarMinimizeTestState: ObservableObject {
        @Published var minimizesOnScroll: Bool

        init(minimizesOnScroll: Bool) {
            self.minimizesOnScroll = minimizesOnScroll
        }
    }

    @available(iOS 26.0, *)
    private struct ConfigurableTabBarHost: View {
        @ObservedObject var state: TabBarMinimizeTestState

        var body: some View {
            TabView {
                Tab("Home", systemImage: "house") {
                    Text("Home")
                }
                Tab("Discover", systemImage: "magnifyingglass") {
                    Text("Discover")
                }
            }
            .tabViewStyle(.sidebarAdaptable)
            .modifier(TabBarMinimizeModifier(minimizesOnScroll: state.minimizesOnScroll))
        }
    }

    @available(iOS 27.0, *)
    private struct ConfigurableCombinedBarHost: View {
        let controller: UITimelineCollectionViewController
        @ObservedObject var state: AppearanceState

        var body: some View {
            TabView {
                Tab("Home", systemImage: "house") {
                    NavigationStack {
                        HostedTimeline(controller: controller)
                            .ignoresSafeArea(edges: .vertical)
                            .navigationTitle("Timeline")
                            .navigationBarTitleDisplayMode(.inline)
                            .modifier(ScrollMinimizingNavigationBar())
                    }
                    .environment(\.globalAppearance, state.globalAppearance)
                }
                Tab("Discover", systemImage: "magnifyingglass") {
                    Text("Discover")
                }
            }
            .tabViewStyle(.sidebarAdaptable)
            .modifier(TabBarMinimizeModifier(minimizesOnScroll: state.bottomBarBehavior.minimizesBarsOnScroll))
        }
    }
}
