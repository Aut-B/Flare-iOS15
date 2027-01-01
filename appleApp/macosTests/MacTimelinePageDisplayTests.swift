import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import XCTest

@MainActor
final class MacTimelinePageDisplayTests: XCTestCase {
    func testTimelinePageDisplayBridgingAndRouteIdentity() {
        let listPage = makePage(display: .list)
        let gridPage = makePage(display: .grid)

        XCTAssertFalse(TimelinePagePresenter.companion.allowsGalleryMode(page: listPage))
        XCTAssertTrue(TimelinePagePresenter.companion.allowsGalleryMode(page: gridPage))

        let helper = TimelinePresentationAppearancePatchHelper.shared
        var plainPatch = helper.setTimelineDisplayMode(patch: helper.empty, value: .plain)
        plainPatch = helper.setGalleryContentDisplay(patch: plainPatch, value: .show)
        plainPatch = helper.setShowMedia(patch: plainPatch, value: false)
        let plainBase = helper.resolve(base: TimelineAppearance.companion.Default, patch: plainPatch)

        let gridResolved = TimelinePagePresenter.companion.appearance(base: plainBase, page: gridPage)
        XCTAssertEqual(gridResolved.timelineDisplayMode, .gallery)
        XCTAssertEqual(gridResolved.lineLimit, Int32.max)
        XCTAssertEqual(gridResolved.galleryContentDisplay, .show)
        XCTAssertFalse(gridResolved.showMedia)

        let galleryPatch = helper.setTimelineDisplayMode(patch: helper.empty, value: .gallery)
        let galleryBase = helper.resolve(base: TimelineAppearance.companion.Default, patch: galleryPatch)
        let listResolved = TimelinePagePresenter.companion.appearance(base: galleryBase, page: listPage)
        XCTAssertEqual(listResolved.timelineDisplayMode, .gallery)
        XCTAssertEqual(listResolved.lineLimit, Int32.max)

        XCTAssertNotEqual(Route.timelinePage(listPage), Route.timelinePage(gridPage))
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
}
