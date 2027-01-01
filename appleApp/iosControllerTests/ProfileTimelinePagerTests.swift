import FlareAppleCore
import SwiftUI
import UIKit
import XCTest
@testable import Flare

@MainActor
final class ProfileTimelinePagerTests: XCTestCase {
    func testRefreshingTabsKeepsMediaVisibleAndSwipingSelectsItsNewNeighbor() throws {
        let pager = ProfileTimelinePagerViewController()
        let posts = page("posts")
        let media = page("media")
        let highlights = page("highlights")
        var selection = ProfileTabSelection()
        selection[indexIn: [posts.id, media.id]] = 1
        var pagePosition: CGFloat?
        pager.onPagePositionChanged = { pagePosition = $0 }

        func update(_ pages: [ProfileTimelinePageConfiguration]) {
            let ids = pages.map(\.id)
            pager.onSelectedIndexChanged = { selection[indexIn: ids] = $0 }
            pager.setPages(pages, selectedIndex: selection[indexIn: ids])
            selection.update(availableIDs: ids)
        }

        update([posts, media])
        let nativePager = try XCTUnwrap(pager.children.first as? UIPageViewController)
        let mediaPage = try XCTUnwrap(nativePager.viewControllers?.first)
        let postsPage = try XCTUnwrap(pager.pageViewController(nativePager, viewControllerBefore: mediaPage))
        pager.pageViewController(nativePager, willTransitionTo: [postsPage])

        update([posts, highlights, media])
        XCTAssertIdentical(nativePager.viewControllers?.first, mediaPage)
        XCTAssertEqual(pagePosition, 2)
        let highlightsPage = try XCTUnwrap(pager.pageViewController(nativePager, viewControllerBefore: mediaPage))
        XCTAssertFalse(highlightsPage === postsPage)
        pager.pageViewController(nativePager, willTransitionTo: [highlightsPage])
        nativePager.setViewControllers([highlightsPage], direction: .reverse, animated: false)
        pager.pageViewController(nativePager, didFinishAnimating: true, previousViewControllers: [mediaPage], transitionCompleted: true)
        XCTAssertEqual(selection[indexIn: [media.id, posts.id, highlights.id]], 2)

        update([posts, media])
        XCTAssertIdentical(nativePager.viewControllers?.first, postsPage)
        XCTAssertIdentical(pager.pageViewController(nativePager, viewControllerAfter: postsPage), mediaPage)
        update([])
        XCTAssertTrue(nativePager.viewControllers?.first?.children.isEmpty ?? true)
        update([highlights, posts, media])
        let firstPage = try XCTUnwrap(nativePager.viewControllers?.first)
        XCTAssertNil(pager.pageViewController(nativePager, viewControllerBefore: firstPage))
    }

    func testToolbarBackgroundVisibilityMatchesStickyTabBarPresence() {
        XCTAssertEqual(
            ProfileNavigationBarChrome.toolbarBackgroundVisibility(isSplit: false, hasStickyTabBar: false),
            .automatic
        )
        XCTAssertEqual(
            ProfileNavigationBarChrome.toolbarBackgroundVisibility(isSplit: false, hasStickyTabBar: true),
            .hidden
        )
        XCTAssertEqual(
            ProfileNavigationBarChrome.toolbarBackgroundVisibility(isSplit: true, hasStickyTabBar: true),
            .automatic
        )
    }

    func testSingleTabProfileDoesNotShowCollapsedGlassAndExposesActiveScrollView() async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        // Single-tab compact profile (no sticky tab bar): must not paint custom collapsed glass
        // and must expose the active timeline scroll view to the hosting controller so iOS 26
        // drives the native navigation bar chrome identically to Post detail.
        let pager = ProfileTimelinePagerViewController()
        let timeline = makePopulatedTimelineController()
        timeline.extendsContentUnderTopBars = true
        let header = FixedHeightView(height: 360)
        pager.setAccessories(header: header, picker: nil)
        pager.setPages([ProfileTimelinePageConfiguration(id: "posts") { timeline }], selectedIndex: 0)

        let profileHost = UIHostingController(rootView: NavigationStack {
            HostedPagerController(controller: pager)
                .ignoresSafeArea(edges: .vertical)
                .toolbarBackground(
                    ProfileNavigationBarChrome.toolbarBackgroundVisibility(isSplit: false, hasStickyTabBar: false),
                    for: .navigationBar
                )
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .principal) { Text("Alice") }
                }
        })
        window.rootViewController = profileHost
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(300))

        let profileNav = try XCTUnwrap(findNavigationController(in: profileHost))
        let profileCollectionView = try XCTUnwrap(timeline.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        let glassView = try XCTUnwrap(findVisualEffectView(in: pager.view))

        // Scroll past header collapse distance.
        timeline.restoreEffectiveContentOffset(400, animated: false)
        try await Task.sleep(for: .milliseconds(150))

        XCTAssertTrue(glassView.isHidden, "Single-tab profile without sticky tab bar must not draw custom collapsed glass slab")
        XCTAssertIdentical(pager.contentScrollView(for: .top), profileCollectionView)
        XCTAssertIdentical(profileNav.topViewController?.contentScrollView(for: .top), profileCollectionView)

        // When a sticky tab bar picker IS present, collapsedGlassView should unify nav bar + tab bar.
        let picker = FixedHeightView(height: 48)
        pager.setAccessories(header: header, picker: picker)
        pager.view.layoutIfNeeded()
        timeline.restoreEffectiveContentOffset(400, animated: false)
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertFalse(glassView.isHidden, "Multi-tab profile with sticky tab bar should keep unified collapsed glass")

        // Transitioning to split view (no accessories) clears both collapsed glass and host scroll view binding.
        pager.setAccessories(header: nil, picker: nil)
        pager.view.layoutIfNeeded()
        XCTAssertTrue(glassView.isHidden, "Split profile without accessories must not draw collapsed glass")
        XCTAssertNil(profileNav.topViewController?.contentScrollView(for: .top))
    }

    private func page(_ id: String) -> ProfileTimelinePageConfiguration {
        let timeline = UITimelineCollectionViewController(detailStatusKey: nil)
        return ProfileTimelinePageConfiguration(id: id) { timeline }
    }

    private func makePopulatedTimelineController() -> UITimelineCollectionViewController {
        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        var input = TimelineContent()
        input.state = .loaded
        input.items = (0..<30).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        controller.submit(input, columns: 1)
        return controller
    }

    private func findNavigationController(in controller: UIViewController) -> UINavigationController? {
        if let nav = controller as? UINavigationController { return nav }
        for child in controller.children {
            if let found = findNavigationController(in: child) { return found }
        }
        return nil
    }

    private func findVisualEffectView(in view: UIView) -> UIVisualEffectView? {
        if let effectView = view as? UIVisualEffectView { return effectView }
        for subview in view.subviews {
            if let found = findVisualEffectView(in: subview) { return found }
        }
        return nil
    }
}

private final class FixedHeightView: UIView {
    private let fixedHeight: CGFloat

    init(height: CGFloat) {
        self.fixedHeight = height
        super.init(frame: .zero)
        backgroundColor = .clear
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        CGSize(width: targetSize.width, height: fixedHeight)
    }
}

private struct HostedPagerController: UIViewControllerRepresentable {
    let controller: ProfileTimelinePagerViewController
    func makeUIViewController(context: Context) -> ProfileTimelinePagerViewController { controller }
    func updateUIViewController(_ uiViewController: ProfileTimelinePagerViewController, context: Context) {}
}
