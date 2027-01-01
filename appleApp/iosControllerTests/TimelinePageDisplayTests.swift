import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import SwiftUI
import UIKit
import XCTest
@testable import Flare

@MainActor
final class TimelinePageDisplayTests: XCTestCase {
    func testAllowsGalleryModeAndAppearanceMatchPageDisplay() {
        let listPage = makePage(display: .list)
        let gridPage = makePage(display: .grid)

        XCTAssertFalse(TimelinePagePresenter.companion.allowsGalleryMode(page: listPage))
        XCTAssertTrue(TimelinePagePresenter.companion.allowsGalleryMode(page: gridPage))

        let plainBase = makeAppearance(mode: .plain, galleryContent: .show, showMedia: false)
        let gridResolved = TimelinePagePresenter.companion.appearance(base: plainBase, page: gridPage)
        XCTAssertEqual(gridResolved.timelineDisplayMode, .gallery)
        XCTAssertEqual(gridResolved.lineLimit, Int32.max)
        XCTAssertEqual(gridResolved.galleryContentDisplay, .show)
        XCTAssertFalse(gridResolved.showMedia)

        let galleryBase = makeAppearance(mode: .gallery, galleryContent: .hide, showMedia: true)
        let listResolved = TimelinePagePresenter.companion.appearance(base: galleryBase, page: listPage)
        XCTAssertEqual(listResolved.timelineDisplayMode, .gallery)
        XCTAssertEqual(listResolved.lineLimit, Int32.max)
        XCTAssertEqual(listResolved.galleryContentDisplay, .hide)
    }

    func testTimelinePageScreenMountsGalleryForGridAndSingleColumnListForList() async throws {
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 800))
        window.makeKeyAndVisible()
        defer {
            window.rootViewController = nil
            window.isHidden = true
        }

        let gridPage = makePage(display: .grid)
        let gridHost = UIHostingController(
            rootView: TimelinePageScreen(page: gridPage)
                .environment(\.timelineAppearance, makeAppearance(mode: .plain, galleryContent: .show, showMedia: true))
        )
        window.rootViewController = gridHost
        try await settle(window: window) {
            self.findViewController(ofType: UIGalleryTimelineController.self, in: gridHost) != nil
        }
        XCTAssertNotNil(findViewController(ofType: UIGalleryTimelineController.self, in: gridHost))
        XCTAssertNil(findViewController(ofType: UITimelineCollectionViewController.self, in: gridHost))

        let listPage = makePage(display: .list)
        let listHost = UIHostingController(
            rootView: TimelinePageScreen(page: listPage)
                .environment(\.timelineAppearance, makeAppearance(mode: .gallery, galleryContent: .show, showMedia: true))
        )
        window.rootViewController = listHost
        try await settle(window: window) {
            self.findViewController(ofType: UITimelineCollectionViewController.self, in: listHost) != nil
        }
        XCTAssertNil(findViewController(ofType: UIGalleryTimelineController.self, in: listHost))
        let listController = try XCTUnwrap(findViewController(ofType: UITimelineCollectionViewController.self, in: listHost))
        XCTAssertEqual(
            TimelineUIKitAppearance.backgroundColor(displayMode: .gallery, isMultipleColumn: false),
            .systemGroupedBackground
        )
        XCTAssertEqual(listController.view.backgroundColor, .systemGroupedBackground)
    }

    private func makePage(display: TimelinePageDisplay) -> DeeplinkRoute.TimelinePage {
        DeeplinkRoute.TimelinePage(
            accountType: AccountType.Guest.shared,
            pluginId: "dev.example.manga",
            platformId: "MangaExample",
            packageHash: "hash",
            pageId: "tag-manga",
            title: UiTextRaw(string: "Sci-Fi"),
            parameters: ["tag": "sci-fi"],
            detailStatusKey: nil,
            display: display
        )
    }

    private func makeAppearance(
        mode: TimelineDisplayMode,
        galleryContent: GalleryContentDisplay,
        showMedia: Bool
    ) -> TimelineAppearance {
        let helper = TimelinePresentationAppearancePatchHelper.shared
        var patch = helper.setTimelineDisplayMode(patch: helper.empty, value: mode)
        patch = helper.setGalleryContentDisplay(patch: patch, value: galleryContent)
        patch = helper.setShowMedia(patch: patch, value: showMedia)
        return helper.resolve(base: TimelineAppearance.companion.Default, patch: patch)
    }

    private func findViewController<T: UIViewController>(ofType type: T.Type, in root: UIViewController) -> T? {
        if let matched = root as? T {
            return matched
        }
        for child in root.children {
            if let found = findViewController(ofType: type, in: child) {
                return found
            }
        }
        return nil
    }

    private func settle(
        window: UIWindow,
        timeout: TimeInterval = 3.0,
        condition: @escaping () -> Bool
    ) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            window.layoutIfNeeded()
            if condition() {
                return
            }
            try await Task.sleep(nanoseconds: 25_000_000)
        }
        window.layoutIfNeeded()
        XCTAssertTrue(condition(), "Timed out waiting for TimelinePageScreen child view controller")
    }
}
