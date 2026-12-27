import FlareAppleCore
@testable import FlareAppleUI
import Foundation
import Kingfisher
@preconcurrency import KotlinSharedUI
@preconcurrency import Network
import Observation
import PDFKit
import SwiftUI
import UIKit
import WebKit
import XCTest
@testable import Flare

@MainActor
final class MangaReaderAndDetailTests: XCTestCase {
    func testMangaDeepLinkRoutesMapSpecificAndGuestPluginAccounts() {
        let mangaKey = MicroBlogKey(id: "manga-99", host: "manga.example")
        let accounts: [AccountType] = [
            AccountType.Specific(accountKey: MicroBlogKey(id: "user-1", host: "manga.example")),
            AccountType.GuestPlugin(platformId: "manga-plat", host: "manga.example"),
        ]

        for accountType in accounts {
            let detailDeeplink = DeeplinkRoute.MangaDetail(
                mangaKey: mangaKey,
                accountType: accountType
            )
            XCTAssertEqual(
                Route.fromDeepLinkRoute(deeplinkRoute: detailDeeplink),
                Route.mangaDetail(accountType, mangaKey)
            )
            XCTAssertEqual(
                Route.fromDeepLink(url: detailDeeplink.toUri()),
                Route.mangaDetail(accountType, mangaKey)
            )

            let readerDeeplink = DeeplinkRoute.MangaReader(
                mangaKey: mangaKey,
                chapterId: "ch-12",
                initialPage: KotlinInt(int: 5),
                accountType: accountType
            )
            XCTAssertEqual(
                Route.fromDeepLinkRoute(deeplinkRoute: readerDeeplink),
                Route.mangaReader(accountType, mangaKey, "ch-12", 5)
            )
            XCTAssertEqual(
                Route.fromDeepLink(url: readerDeeplink.toUri()),
                Route.mangaReader(accountType, mangaKey, "ch-12", 5)
            )

            let defaultPageReader = DeeplinkRoute.MangaReader(
                mangaKey: mangaKey,
                chapterId: "ch-01",
                initialPage: nil,
                accountType: accountType
            )
            XCTAssertEqual(
                Route.fromDeepLinkRoute(deeplinkRoute: defaultPageReader),
                Route.mangaReader(accountType, mangaKey, "ch-01", nil)
            )
        }
    }

    func testReaderRtlDoublePageScrubberTapZonesAndKeyboard() async throws {
        let fakeState = FakeMangaReaderState(
            direction: .rtl,
            pages: makeSamplePages(count: 4),
            slots: [
                ReaderSlotDouble(leftPageIndex: 1, rightPageIndex: 0, primaryPageIndex: 0),
                ReaderSlotDouble(leftPageIndex: 3, rightPageIndex: 2, primaryPageIndex: 2),
            ]
        )
        let controller = MangaReaderInteractionController()
        let hostBox = ReaderTestHostModel(state: fakeState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 800, height: 600)
        window.rootViewController = UIHostingController(rootView: ReaderTestHostView(model: hostBox))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) {
            fakeState.lastWideViewport == true &&
                hostBox.pageFrames[0] != nil &&
                hostBox.pageFrames[1] != nil &&
                hostBox.scrubberLeadingLabelFrame != nil &&
                hostBox.scrubberTrailingLabelFrame != nil
        }

        // 1. RTL double-page slot places earlier page (0) on the physical right and later page (1) on the physical left
        let page0Frame = try XCTUnwrap(hostBox.pageFrames[0])
        let page1Frame = try XCTUnwrap(hostBox.pageFrames[1])
        XCTAssertLessThan(
            page1Frame.minX,
            page0Frame.minX,
            "Expected leftPageIndex (1) on physical left (\(page1Frame)) of rightPageIndex (0) (\(page0Frame))"
        )
        XCTAssertLessThanOrEqual(page1Frame.maxX, page0Frame.minX + 1.5)

        // 2. Scrubber mirrors layout direction in RTL (current page label on physical right, total page count on physical left)
        let rtlCurrentLabel = try XCTUnwrap(hostBox.scrubberLeadingLabelFrame)
        let rtlTotalLabel = try XCTUnwrap(hostBox.scrubberTrailingLabelFrame)
        XCTAssertGreaterThan(
            rtlCurrentLabel.minX,
            rtlTotalLabel.minX,
            "Expected RTL scrubber current-page label (\(rtlCurrentLabel)) to appear to the right of total-pages label (\(rtlTotalLabel))"
        )

        // 3. Tap zones (30% / 40% / 30%) in RTL: left advances, right steps back, center toggles HUD
        controller.handleTap(at: CGPoint(x: 120, y: 300), in: CGSize(width: 800, height: 600))
        XCTAssertEqual(fakeState.stepForwardCount, 1)
        XCTAssertEqual(fakeState.currentSlotIndex, 1)

        controller.handleTap(at: CGPoint(x: 680, y: 300), in: CGSize(width: 800, height: 600))
        XCTAssertEqual(fakeState.stepBackwardCount, 1)
        XCTAssertEqual(fakeState.currentSlotIndex, 0)

        XCTAssertTrue(hostBox.hudVisible)
        controller.handleTap(at: CGPoint(x: 400, y: 300), in: CGSize(width: 800, height: 600))
        try await eventually(window: window) { !hostBox.hudVisible }

        // Restore HUD so scrubber bar is mounted again
        controller.handleTap(at: CGPoint(x: 400, y: 300), in: CGSize(width: 800, height: 600))
        try await eventually(window: window) { hostBox.hudVisible }

        // 4. Hardware keyboard arrow events respect RTL vs LTR direction
        XCTAssertTrue(controller.handleKey(.leftArrow))
        XCTAssertEqual(fakeState.stepForwardCount, 2)
        XCTAssertEqual(fakeState.currentSlotIndex, 1)

        fakeState.setDirection(direction: .ltr)
        try await eventually(window: window) {
            guard let leading = hostBox.scrubberLeadingLabelFrame,
                  let trailing = hostBox.scrubberTrailingLabelFrame else { return false }
            return leading.minX < trailing.minX
        }
        XCTAssertTrue(controller.handleKey(.leftArrow))
        XCTAssertEqual(fakeState.stepBackwardCount, 2)
        XCTAssertEqual(fakeState.currentSlotIndex, 0)

        // 5. Narrow viewport (< 720) reports setWideViewport(false) and hides spread toggles in Reader Settings
        window.frame = CGRect(x: 0, y: 0, width: 500, height: 600)
        try await eventually(window: window) { fakeState.lastWideViewport == false }

        let wideSettingsHost = UIHostingController(
            rootView: MangaReaderSettingsView(state: fakeState, isWideViewport: true)
        )
        let narrowSettingsHost = UIHostingController(
            rootView: MangaReaderSettingsView(state: fakeState, isWideViewport: false)
        )
        let webtoonSettingsState = FakeMangaReaderState(
            direction: .webtoon,
            pages: fakeState.pages,
            slots: fakeState.slots
        )
        let webtoonSettingsHost = UIHostingController(
            rootView: MangaReaderSettingsView(state: webtoonSettingsState, isWideViewport: true)
        )

        let wideHeight = wideSettingsHost.sizeThatFits(in: CGSize(width: 360, height: 600)).height
        let narrowHeight = narrowSettingsHost.sizeThatFits(in: CGSize(width: 360, height: 600)).height
        XCTAssertLessThan(narrowHeight, wideHeight - 40)

        window.rootViewController = wideSettingsHost
        try await eventually(window: window) {
            self.countSubviews(ofType: UISwitch.self, in: wideSettingsHost.view) == 2
        }

        window.rootViewController = webtoonSettingsHost
        try await eventually(window: window) {
            self.countSubviews(ofType: UISwitch.self, in: webtoonSettingsHost.view) == 1
        }

        window.rootViewController = narrowSettingsHost
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(30))
        XCTAssertEqual(
            countSubviews(ofType: UISwitch.self, in: narrowSettingsHost.view),
            0,
            "Narrow viewport (< 720) must hide Double-page spread and Single cover page toggles"
        )
    }

    func testReaderBoundaryTransitionAndReadyPageRetry() async throws {
        let prevChapter = UiMangaChapter(id: "ch-0", title: "Chapter 0", subtitle: nil, uploadedAt: nil, locked: false, url: nil)
        let nextChapter = UiMangaChapter(id: "ch-2", title: "Chapter 2", subtitle: nil, uploadedAt: nil, locked: false, url: nil)
        let fakeState = FakeMangaReaderState(
            direction: .ltr,
            pages: makeSamplePages(count: 2),
            slots: [ReaderSlotSingle(pageIndex: 0), ReaderSlotSingle(pageIndex: 1)],
            previousBoundary: ChapterBoundaryUnlocked(chapter: prevChapter, startFromEnd: true),
            nextBoundary: ChapterBoundaryUnlocked(chapter: nextChapter, startFromEnd: false)
        )
        let controller = MangaReaderInteractionController()
        let hostBox = ReaderTestHostModel(state: fakeState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 600, height: 800)
        window.rootViewController = UIHostingController(rootView: ReaderTestHostView(model: hostBox))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) { controller.isBound && hostBox.pageFrames[0] != nil }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()

        // Manual horizontal swipe after initial mount with previousBoundary (initial == 1 > 0) must advance slot 0 -> slot 1 without yanking back
        let boundaryScrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        await simulateUserHorizontalScroll(boundaryScrollView, pageDelta: 1, controller: controller)
        try await eventually(window: window) {
            fakeState.currentSlotIndex == 1 && controller.activePagerPage == 2
        }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        XCTAssertEqual(fakeState.currentSlotIndex, 1)
        XCTAssertEqual(controller.activePagerPage, 2)

        // Redundant scrollToBoundary when activePagerPage already equals clamped must not leave programmaticScrollTarget armed
        controller.scrollToBoundary(isNext: true)
        try await eventually(window: window) {
            controller.isOnNextBoundaryPage && boundaryScrollView.contentOffset.x >= boundaryScrollView.bounds.width * 3 - 10
        }
        controller.scrollToBoundary(isNext: true)
        try await Task.sleep(for: .milliseconds(30))
        window.layoutIfNeeded()
        XCTAssertTrue(controller.isOnNextBoundaryPage)
        await simulateUserHorizontalScroll(boundaryScrollView, pageDelta: -1, controller: controller)
        try await eventually(window: window) {
            controller.activePagerPage == 2 && !controller.isOnNextBoundaryPage
        }

        // Move to last slot (slot 1), then settle on next boundary page:
        // stepping inward must return to slot 1 (NOT skip to slot 0), and stepping outward opens Chapter 2
        fakeState.goToSlot(slotIndex: 1)
        try await eventually(window: window) { controller.activePagerPage == 2 && !controller.isOnNextBoundaryPage }
        controller.scrollToBoundary(isNext: true)
        XCTAssertTrue(controller.isOnNextBoundaryPage)

        XCTAssertTrue(controller.handleKey(.leftArrow))
        XCTAssertFalse(controller.isOnNextBoundaryPage)
        XCTAssertEqual(fakeState.currentSlotIndex, 1)

        controller.scrollToBoundary(isNext: true)
        XCTAssertTrue(controller.handleKey(.rightArrow))
        XCTAssertEqual(fakeState.openedBoundaryChapterId, "ch-2")

        // Settle on previous boundary page: stepping inward returns to slot 0 without skipping to slot 1
        fakeState.goToSlot(slotIndex: 0)
        try await eventually(window: window) { controller.activePagerPage == 1 && !controller.isOnNextBoundaryPage }
        controller.scrollToBoundary(isNext: false)
        XCTAssertTrue(controller.isOnPreviousBoundaryPage)
        XCTAssertTrue(controller.handleKey(.rightArrow))
        XCTAssertFalse(controller.isOnPreviousBoundaryPage)
        XCTAssertEqual(fakeState.currentSlotIndex, 0)

        // Ready page load failure shows retry UI (not just Deferred failure)
        let missingURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("missing-ios-manga-\(UUID().uuidString).png")
            .absoluteString
        let brokenMedia = UiMediaImage(
            url: missingURL,
            previewUrl: missingURL,
            description: nil,
            height: 1400,
            width: 1000,
            sensitive: false,
            customHeaders: ["Referer": "https://manga.example/ch/1"],
            proxy: ProxyRef.Unbound.shared
        )
        let flakyState = FakeMangaReaderState(
            direction: .ltr,
            pages: [
                ReaderPageState(
                    id: "flaky-p0",
                    index: 0,
                    status: PageMediaStatusReady(original: brokenMedia, displayed: brokenMedia),
                    aspectRatio: KotlinFloat(value: 0.71)
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)]
        )
        hostBox.setState(flakyState)
        try await eventually(window: window) {
            hostBox.retryPageIds.contains("flaky-p0") && controller.pageRetryHandlers["flaky-p0"] != nil
        }
        XCTAssertTrue(controller.triggerPageRetryForTesting(pageId: "flaky-p0"))
        try await eventually(window: window) {
            flakyState.retriedPages.contains { $0.0 == "flaky-p0" && $0.1 == brokenMedia.url }
        }

        let failedResolveState = FakeMangaReaderState(
            direction: .ltr,
            pages: [
                ReaderPageState(
                    id: "failed-p0",
                    index: 0,
                    status: PageMediaStatusFailed(error: KotlinThrowable(message: "Resolve failed")),
                    aspectRatio: nil
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)]
        )
        hostBox.setState(failedResolveState)
        try await eventually(window: window) {
            hostBox.retryPageIds.contains("failed-p0") && controller.pageRetryHandlers["failed-p0"] != nil
        }
        XCTAssertTrue(controller.triggerPageRetryForTesting(pageId: "failed-p0"))
        try await eventually(window: window) {
            failedResolveState.retriedPages.contains { $0.0 == "failed-p0" && $0.1 == nil }
        }
        hostBox.setState(flakyState)
        try await eventually(window: window) {
            hostBox.retryPageIds.contains("flaky-p0")
        }

        let original = try XCTUnwrap((makeSamplePages(count: 1)[0].status as? PageMediaStatusReady)?.original)
        let translation = try XCTUnwrap(flakyState.imageTranslation as? NoopImageTranslationState)
        translation.onImageFailure = { [weak flakyState] _, url in
            XCTAssertEqual(url, brokenMedia.url)
            flakyState?.replacePagesAndSlots(pages: [
                ReaderPageState(id: "translated-p0", index: 0,
                                status: PageMediaStatusReady(original: original, displayed: original), aspectRatio: nil),
            ], slots: [ReaderSlotSingle(pageIndex: 0)], currentPageIndex: 0)
        }
        flakyState.replacePagesAndSlots(pages: [
            ReaderPageState(id: "translated-p0", index: 0,
                            status: PageMediaStatusReady(original: original, displayed: brokenMedia), aspectRatio: nil),
        ], slots: [ReaderSlotSingle(pageIndex: 0)], currentPageIndex: 0)
        try await eventually(window: window) {
            flakyState.loadedPageIds.contains("translated-p0") && hostBox.retryPageIds.isEmpty
        }

        // Webtoon mode: unscaled 1x strip width, full bottom reachability, and external scrubber jump without snapping back
        let webtoonPages = makeSamplePages(count: 6)
        let webtoonSlots = (0..<6).map { ReaderSlotSingle(pageIndex: Int32($0)) as any ReaderSlot }
        let webtoonState = FakeMangaReaderState(
            direction: .webtoon,
            pages: webtoonPages,
            slots: webtoonSlots
        )
        hostBox.pageFrames.removeAll()
        hostBox.setState(webtoonState)
        try await eventually(window: window) {
            hostBox.pageFrames[0] != nil
        }
        let page0WebtoonFrame = try XCTUnwrap(hostBox.pageFrames[0])
        XCTAssertEqual(page0WebtoonFrame.width, 600, accuracy: 1.5)
        XCTAssertNil(controller.zoomResetHandler)

        webtoonState.goToPage(pageIndex: 5)
        try await eventually(window: window) {
            guard let page5Frame = hostBox.pageFrames[5] else { return false }
            return page5Frame.minY < 800 && page5Frame.maxY > 0 && webtoonState.currentPageIndex == 5
        }
        let page5WebtoonFrame = try XCTUnwrap(hostBox.pageFrames[5])
        XCTAssertEqual(page5WebtoonFrame.width, 600, accuracy: 1.5)
    }

    func testMidChapterRtlLtrSwitchPreservesSlotOnFourSlotFixture() async throws {
        let pages = makeSamplePages(count: 4)
        let slots: [any ReaderSlot] = (0..<4).map { ReaderSlotSingle(pageIndex: Int32($0)) }
        let fakeState = FakeMangaReaderState(
            direction: .rtl,
            pages: pages,
            slots: slots
        )
        let controller = MangaReaderInteractionController()
        let hostBox = ReaderTestHostModel(state: fakeState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 800, height: 600)
        window.rootViewController = UIHostingController(rootView: ReaderTestHostView(model: hostBox))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) { controller.isBound && hostBox.pageFrames[0] != nil }
        // Let .task finish initial positioning so we exercise post-.task manual swipe behavior
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()

        // 1. Simulated manual horizontal user swipe after initial mount (slot 0 -> slot 1 in RTL) must NOT yank back
        let initialScrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        await simulateUserHorizontalScroll(initialScrollView, pageDelta: -1, controller: controller)
        try await eventually(window: window) {
            fakeState.currentSlotIndex == 1 && controller.activePagerPage == 1
        }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        XCTAssertEqual(fakeState.currentSlotIndex, 1, "Manual swipe after initial mount must update currentSlotIndex without yanking back")
        XCTAssertEqual(controller.activePagerPage, 1)

        // Advance one more slot to slot 2 (out of 0..3) in RTL
        XCTAssertTrue(controller.handleKey(.leftArrow))
        XCTAssertEqual(fakeState.currentSlotIndex, 2)
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[2] else { return false }
            return frame.minX >= -1.5 && frame.maxX <= 801.5
        }

        // 2. Switch RTL -> LTR mid-chapter on slot 2: must NOT clobber currentSlotIndex to mirrored page (3 - 2 = 1)
        fakeState.setDirection(direction: .ltr)
        try await Task.sleep(for: .milliseconds(80))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[2] else { return false }
            return controller.activePagerPage == 2 && frame.minX >= -1.5 && frame.maxX <= 801.5
        }
        XCTAssertEqual(fakeState.currentSlotIndex, 2, "Switching RTL -> LTR mid-chapter must preserve currentSlotIndex == 2")
        XCTAssertNil(controller.zoomResetHandler)
        XCTAssertNotNil(controller.doubleTapZoomHandler, "Switching RTL -> LTR must preserve doubleTapZoomHandler on active slot")

        // 3. Simulated manual horizontal user swipe after RTL -> LTR switch (slot 2 -> slot 3 in LTR) must NOT yank back
        let ltrScrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        await simulateUserHorizontalScroll(ltrScrollView, pageDelta: 1, controller: controller)
        try await eventually(window: window) {
            fakeState.currentSlotIndex == 3 && controller.activePagerPage == 3
        }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        XCTAssertEqual(fakeState.currentSlotIndex, 3, "Manual swipe after RTL -> LTR switch must not be yanked back")
        XCTAssertEqual(controller.activePagerPage, 3)

        // Step backward twice in LTR (slot 3 -> slot 1)
        XCTAssertTrue(controller.handleKey(.leftArrow))
        XCTAssertTrue(controller.handleKey(.leftArrow))
        XCTAssertEqual(fakeState.currentSlotIndex, 1)

        // 4. Switch LTR -> RTL mid-chapter on slot 1: must NOT clobber currentSlotIndex to mirrored page (3 - 1 = 2)
        fakeState.setDirection(direction: .rtl)
        try await Task.sleep(for: .milliseconds(80))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[1] else { return false }
            return controller.activePagerPage == 1 && frame.minX >= -1.5 && frame.maxX <= 801.5
        }
        XCTAssertEqual(fakeState.currentSlotIndex, 1, "Switching LTR -> RTL mid-chapter must preserve currentSlotIndex == 1")
        XCTAssertNil(controller.zoomResetHandler)
        XCTAssertNotNil(controller.doubleTapZoomHandler, "Switching LTR -> RTL must preserve doubleTapZoomHandler on active slot")

        // 5. Simulated manual horizontal user swipe after LTR -> RTL switch (slot 1 -> slot 2 in RTL) must NOT yank back
        let rtlScrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        await simulateUserHorizontalScroll(rtlScrollView, pageDelta: -1, controller: controller)
        try await eventually(window: window) {
            fakeState.currentSlotIndex == 2 && controller.activePagerPage == 2
        }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        XCTAssertEqual(fakeState.currentSlotIndex, 2, "Manual swipe after LTR -> RTL switch must not be yanked back")
        XCTAssertEqual(controller.activePagerPage, 2)

        // 6. RTL totalPagerPages growing (4 -> 5), shrinking (5 -> 4), and idle viewport resize must preserve currentSlotIndex
        let sixPages = makeSamplePages(count: 6)
        let fourSpreadSlots: [any ReaderSlot] = [
            ReaderSlotSingle(pageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 2, rightPageIndex: 1, primaryPageIndex: 1),
            ReaderSlotDouble(leftPageIndex: 4, rightPageIndex: 3, primaryPageIndex: 3),
            ReaderSlotSingle(pageIndex: 5),
        ]
        let fiveSplitSlots: [any ReaderSlot] = [
            ReaderSlotSingle(pageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 2, rightPageIndex: 1, primaryPageIndex: 1),
            ReaderSlotSingle(pageIndex: 3),
            ReaderSlotSingle(pageIndex: 4),
            ReaderSlotSingle(pageIndex: 5),
        ]
        fakeState.replacePagesAndSlots(pages: sixPages, slots: fourSpreadSlots, currentPageIndex: 1)
        try await eventually(window: window) {
            fakeState.currentSlotIndex == 1 && controller.activePagerPage == 1
        }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        let rtlScrollViewBeforeReflow = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        let rtlScrollViewID = ObjectIdentifier(rtlScrollViewBeforeReflow)

        // Grow totalPagerPages 4 -> 5 in RTL while on slot 1 (simulating runtime landscape page split)
        fakeState.updateSlots(fiveSplitSlots)
        try await Task.sleep(for: .milliseconds(80))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[1] else { return false }
            return controller.activePagerPage == 1 && frame.minX >= -1.5 && frame.maxX <= 801.5
        }
        XCTAssertEqual(fakeState.currentSlotIndex, 1, "Growing totalPagerPages in RTL must preserve currentSlotIndex == 1")
        XCTAssertEqual(
            ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))),
            rtlScrollViewID,
            "Growing totalPagerPages must not tear down UIScrollView"
        )

        // Shrink totalPagerPages 5 -> 4 in RTL while on slot 1 (simulating re-pairing / spread toggle)
        fakeState.updateSlots(fourSpreadSlots)
        try await Task.sleep(for: .milliseconds(80))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[1] else { return false }
            return controller.activePagerPage == 1 && frame.minX >= -1.5 && frame.maxX <= 801.5
        }
        XCTAssertEqual(fakeState.currentSlotIndex, 1, "Shrinking totalPagerPages in RTL must preserve currentSlotIndex == 1")
        XCTAssertEqual(
            ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))),
            rtlScrollViewID,
            "Shrinking totalPagerPages must not tear down UIScrollView"
        )

        // Resize viewport width while idle in RTL (800 -> 520 -> 800) must preserve currentSlotIndex == 1 and UIScrollView identity
        window.frame = CGRect(x: 0, y: 0, width: 520, height: 600)
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(80))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[1] else { return false }
            return controller.activePagerPage == 1 && frame.minX >= -1.5 && frame.maxX <= 521.5
        }
        XCTAssertEqual(fakeState.currentSlotIndex, 1, "Idle viewport narrowing in RTL must preserve currentSlotIndex == 1")
        XCTAssertEqual(
            ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))),
            rtlScrollViewID,
            "Narrowing viewport width must not tear down UIScrollView"
        )

        window.frame = CGRect(x: 0, y: 0, width: 800, height: 600)
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(80))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[1] else { return false }
            return controller.activePagerPage == 1 && frame.minX >= -1.5 && frame.maxX <= 801.5
        }
        XCTAssertEqual(fakeState.currentSlotIndex, 1, "Idle viewport widening in RTL must preserve currentSlotIndex == 1")
        XCTAssertEqual(
            ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))),
            rtlScrollViewID,
            "Widening viewport width must not tear down UIScrollView"
        )

        // Manual user swipe after RTL reflows must still advance cleanly without yanking back
        let postReflowScrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        XCTAssertEqual(ObjectIdentifier(postReflowScrollView), rtlScrollViewID)
        await simulateUserHorizontalScroll(postReflowScrollView, pageDelta: -1, controller: controller)
        try await eventually(window: window) {
            fakeState.currentSlotIndex == 2 && controller.activePagerPage == 2
        }
        XCTAssertEqual(fakeState.currentSlotIndex, 2)
    }

    func testSubtreeIdentityZoomPreservationMidDragSplitAndBoundaryReflow() async throws {
        let prevChapter = UiMangaChapter(id: "ch-0", title: "Chapter 0", subtitle: nil, uploadedAt: nil, locked: false, url: nil)
        let nextChapter = UiMangaChapter(id: "ch-2", title: "Chapter 2", subtitle: nil, uploadedAt: nil, locked: false, url: nil)
        let sixPages = makeSamplePages(count: 6)
        let fourSpreadSlots: [any ReaderSlot] = [
            ReaderSlotSingle(pageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 2, rightPageIndex: 1, primaryPageIndex: 1),
            ReaderSlotDouble(leftPageIndex: 4, rightPageIndex: 3, primaryPageIndex: 3),
            ReaderSlotSingle(pageIndex: 5),
        ]
        let fiveSplitSlots: [any ReaderSlot] = [
            ReaderSlotSingle(pageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 2, rightPageIndex: 1, primaryPageIndex: 1),
            ReaderSlotSingle(pageIndex: 3),
            ReaderSlotSingle(pageIndex: 4),
            ReaderSlotSingle(pageIndex: 5),
        ]

        let fakeState = FakeMangaReaderState(
            direction: .rtl,
            pages: sixPages,
            slots: fourSpreadSlots,
            previousBoundary: ChapterBoundaryUnlocked(chapter: prevChapter, startFromEnd: true),
            nextBoundary: ChapterBoundaryUnlocked(chapter: nextChapter, startFromEnd: false)
        )
        fakeState.goToSlot(slotIndex: 1) // pagerPage == 2 (startBoundaryOffset == 1)

        let controller = MangaReaderInteractionController()
        let hostBox = ReaderTestHostModel(state: fakeState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 800, height: 600)
        window.rootViewController = UIHostingController(rootView: ReaderTestHostView(model: hostBox))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) {
            controller.isBound && controller.activePagerPage == 2 && hostBox.pageFrames[1] != nil
        }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()

        let initialScrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        let initialScrollViewID = ObjectIdentifier(initialScrollView)
        XCTAssertNil(controller.zoomResetHandler)

        // 1. Zoom active slot (slot 1 / pagerPage 2) and verify 1pt live width resizes + non-active spread split do NOT tear down subtree or reset zoom
        controller.handleDoubleTap(at: CGPoint(x: 400, y: 300))
        try await eventually(window: window) { controller.zoomResetHandler != nil }

        for width in [CGFloat(799), 798, 760, 800] {
            window.frame = CGRect(x: 0, y: 0, width: width, height: 600)
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(25))
            XCTAssertEqual(
                ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))),
                initialScrollViewID,
                "1pt / live width resize (\(width)) must keep the same UIScrollView mounted"
            )
            XCTAssertNotNil(controller.zoomResetHandler, "Width resize (\(width)) must not wipe active zoom")
            XCTAssertEqual(fakeState.currentSlotIndex, 1)
            XCTAssertEqual(controller.activePagerPage, 2)
        }

        // Non-active spread split (totalPagerPages 6 -> 7 in RTL) while zoomed on slot 1 (pagerPage 2)
        fakeState.updateSlots(fiveSplitSlots)
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            // In 7-page RTL at width 800, pagerPage 2 sits at visual index (7 - 1 - 2) = 4 -> x == 3200
            abs(initialScrollView.contentOffset.x - 3200) <= 2.0
        }
        XCTAssertEqual(
            ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))),
            initialScrollViewID,
            "Runtime spread split while zoomed must not tear down UIScrollView"
        )
        XCTAssertNotNil(controller.zoomResetHandler, "Non-active spread split must not wipe active zoom")
        XCTAssertEqual(fakeState.currentSlotIndex, 1)
        XCTAssertEqual(controller.activePagerPage, 2)

        // Escape resets zoom cleanly without navigating back
        XCTAssertTrue(controller.handleKey(.escape))
        try await eventually(window: window) { controller.zoomResetHandler == nil }

        // 2. Boundary card position preserved across width resizes AND slot-count splits (both nextBoundaryPage and prevBoundaryPage)
        fakeState.updateSlots(fourSpreadSlots) // totalPagerPages == 6, nextBoundaryPage == 5
        try await Task.sleep(for: .milliseconds(40))
        window.layoutIfNeeded()

        controller.scrollToBoundary(isNext: true)
        try await eventually(window: window) {
            controller.isOnNextBoundaryPage && controller.activePagerPage == 5
        }
        try await Task.sleep(for: .milliseconds(40))
        window.layoutIfNeeded()

        // Resize width while standing on nextBoundaryPage
        for width in [CGFloat(799), 540, 800] {
            window.frame = CGRect(x: 0, y: 0, width: width, height: 600)
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(40))
            window.layoutIfNeeded()
            XCTAssertEqual(ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))), initialScrollViewID)
            XCTAssertTrue(controller.isOnNextBoundaryPage, "Width resize (\(width)) must not kick user off nextBoundaryPage")
            XCTAssertEqual(controller.activePagerPage, 5)
        }

        // Split spread while standing on nextBoundaryPage (slots 4 -> 5, shifting currentSlotIndex on last page AND moving nextBoundaryPage 5 -> 6)
        fakeState.goToSlot(slotIndex: 3) // page 5 -> slotIndex shifts 3 -> 4 when fiveSplitSlots applies, while on nextBoundaryPage!
        try await eventually(window: window) { controller.activePagerPage == 4 && !controller.isOnNextBoundaryPage }
        controller.scrollToBoundary(isNext: true)
        try await eventually(window: window) { controller.isOnNextBoundaryPage && controller.activePagerPage == 5 }
        fakeState.updateSlots(fiveSplitSlots)
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            controller.isOnNextBoundaryPage && controller.activePagerPage == 6 && abs(initialScrollView.contentOffset.x - 0) <= 2.0
        }
        XCTAssertEqual(ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))), initialScrollViewID)

        // Stand on prevBoundaryPage (0): preserved across width resize and slot-count shrink (5 -> 4)
        controller.scrollToBoundary(isNext: false)
        try await eventually(window: window) {
            controller.isOnPreviousBoundaryPage && controller.activePagerPage == 0
        }
        window.frame = CGRect(x: 0, y: 0, width: 540, height: 600)
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(50))
        window.layoutIfNeeded()
        XCTAssertTrue(controller.isOnPreviousBoundaryPage, "Width resize must not kick user off prevBoundaryPage")
        XCTAssertEqual(controller.activePagerPage, 0)

        window.frame = CGRect(x: 0, y: 0, width: 800, height: 600)
        window.layoutIfNeeded()
        fakeState.updateSlots(fourSpreadSlots) // totalPagerPages 7 -> 6, prevBoundaryPage == 0 at x == 4000
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            controller.isOnPreviousBoundaryPage && controller.activePagerPage == 0 && abs(initialScrollView.contentOffset.x - 4000) <= 2.0
        }
        XCTAssertEqual(ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))), initialScrollViewID)

        // 3. Mid-swipe spread split in .rtl freezes ForEach layout during active gesture and lands on exact next page (page 3, without skipping to page 4)
        fakeState.goToSlot(slotIndex: 1) // slot 1 (pages 1 & 2) -> pagerPage == 2 in 6-page RTL (x == 2400)
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            !controller.isOnPreviousBoundaryPage &&
                controller.activePagerPage == 2 &&
                abs(initialScrollView.contentOffset.x - 2400) <= 2.0
        }

        controller.processPanGestureStateForTesting(.began)
        initialScrollView.delegate?.scrollViewWillBeginDragging?(initialScrollView)
        controller.processPanGestureStateForTesting(.changed)
        let halfway = initialScrollView.contentOffset.x - initialScrollView.bounds.width / 2
        initialScrollView.setContentOffset(CGPoint(x: halfway, y: 0), animated: false)
        window.layoutIfNeeded()
        XCTAssertEqual(initialScrollView.contentOffset.x, halfway, accuracy: 2)
        XCTAssertTrue(controller.hasUnconsumedUserScroll)

        // Trigger spread split mid-drag in RTL (slot 2 Double(4,3) -> Single(3), Single(4))
        fakeState.updateSlots(fiveSplitSlots)
        window.layoutIfNeeded()
        XCTAssertEqual(ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))), initialScrollViewID)
        XCTAssertEqual(initialScrollView.contentSize.width, 4800, accuracy: 2.0, "Displayed slots must stay frozen during active RTL swipe")
        XCTAssertEqual(initialScrollView.contentOffset.x, halfway, accuracy: 2.0, "Mid-drag RTL spread split must not shift or yank active swipe")

        // Cross 50% midpoint onto slot 2 (x == 1600 in frozen 6-page RTL) and emit additional pan .changed events before finger lift
        initialScrollView.bounds.origin = CGPoint(x: 1600, y: 0)
        initialScrollView.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(25))
        controller.processPanGestureStateForTesting(.changed) // post-midpoint .changed sets hasUnconsumedUserScroll = true again
        XCTAssertTrue(controller.hasUnconsumedUserScroll)

        var rtlTargetOffset = CGPoint(x: 1600, y: 0)
        initialScrollView.delegate?.scrollViewWillEndDragging?(initialScrollView, withVelocity: .zero, targetContentOffset: &rtlTargetOffset)
        initialScrollView.delegate?.scrollViewDidEndDragging?(initialScrollView, willDecelerate: false)
        controller.processPanGestureStateForTesting(.ended)

        XCTAssertFalse(controller.hasUnconsumedUserScroll, "hasUnconsumedUserScroll must clear once pan interaction settles to idle")
        try await eventually(window: window) {
            guard let page3Frame = hostBox.pageFrames[3] else { return false }
            return fakeState.currentPageIndex == 3 &&
                fakeState.currentSlotIndex == 2 &&
                controller.activePagerPage == 3 &&
                abs(initialScrollView.contentOffset.x - 2400) <= 2.0 &&
                page3Frame.minX >= -1.5 &&
                page3Frame.maxX <= 801.5
        }
        XCTAssertEqual(ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))), initialScrollViewID)

        // 4. Cancelled < 50% drag in .rtl clears hasUnconsumedUserScroll so subsequent .rtl slot splits & idle width resizes re-anchor cleanly
        fakeState.updateSlots(fourSpreadSlots)
        fakeState.goToSlot(slotIndex: 1) // page 1, slot 1, pagerPage == 2 at x == 2400
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            controller.activePagerPage == 2 && abs(initialScrollView.contentOffset.x - 2400) <= 2.0
        }

        controller.processPanGestureStateForTesting(.began)
        initialScrollView.delegate?.scrollViewWillBeginDragging?(initialScrollView)
        controller.processPanGestureStateForTesting(.changed)
        initialScrollView.bounds.origin = CGPoint(x: 2250, y: 0) // < 50% drag in RTL (150pt of 800pt)
        initialScrollView.layoutIfNeeded()
        var cancelledTarget = CGPoint(x: 2400, y: 0)
        initialScrollView.delegate?.scrollViewWillEndDragging?(initialScrollView, withVelocity: .zero, targetContentOffset: &cancelledTarget)
        initialScrollView.bounds.origin = CGPoint(x: 2400, y: 0)
        initialScrollView.layoutIfNeeded()
        initialScrollView.delegate?.scrollViewDidEndDragging?(initialScrollView, willDecelerate: false)
        controller.processPanGestureStateForTesting(.ended)

        XCTAssertFalse(controller.hasUnconsumedUserScroll, "Cancelled < 50% drag must clear hasUnconsumedUserScroll on settle")
        XCTAssertEqual(fakeState.currentSlotIndex, 1)
        XCTAssertEqual(fakeState.currentPageIndex, 1)

        // Follow cancelled drag immediately with an .rtl slot split (6 -> 7 pages) and idle width resize (800 -> 540 -> 800)
        fakeState.updateSlots(fiveSplitSlots)
        window.layoutIfNeeded()
        try await eventually(window: window) {
            fakeState.currentSlotIndex == 1 &&
                controller.activePagerPage == 2 &&
                abs(initialScrollView.contentOffset.x - 3200) <= 2.0
        }

        window.frame = CGRect(x: 0, y: 0, width: 540, height: 600)
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[1] else { return false }
            return fakeState.currentSlotIndex == 1 &&
                controller.activePagerPage == 2 &&
                frame.minX >= -1.5 &&
                frame.maxX <= 541.5
        }
        XCTAssertFalse(controller.hasUnconsumedUserScroll)

        window.frame = CGRect(x: 0, y: 0, width: 800, height: 600)
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            fakeState.currentSlotIndex == 1 && controller.activePagerPage == 2
        }
        XCTAssertEqual(ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))), initialScrollViewID)

        // 5. Earlier-slot split mid-swipe in .ltr also freezes layout during drag and lands on exact destination page
        let ltrPreSplitSlots: [any ReaderSlot] = [
            ReaderSlotDouble(leftPageIndex: 0, rightPageIndex: 1, primaryPageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 2, rightPageIndex: 3, primaryPageIndex: 2),
            ReaderSlotDouble(leftPageIndex: 4, rightPageIndex: 5, primaryPageIndex: 4),
        ]
        let ltrEarlierSplitSlots: [any ReaderSlot] = [
            ReaderSlotSingle(pageIndex: 0),
            ReaderSlotSingle(pageIndex: 1),
            ReaderSlotDouble(leftPageIndex: 2, rightPageIndex: 3, primaryPageIndex: 2),
            ReaderSlotDouble(leftPageIndex: 4, rightPageIndex: 5, primaryPageIndex: 4),
        ]
        fakeState.setDirection(direction: .ltr)
        fakeState.updateSlots(ltrPreSplitSlots)
        fakeState.goToSlot(slotIndex: 1) // pages [2, 3], pagerPage == 2 in 5-page LTR (x == 1600)
        try await Task.sleep(for: .milliseconds(80))
        window.layoutIfNeeded()
        try await eventually(window: window) {
            controller.activePagerPage == 2 && abs((findHorizontalPagingScrollView(in: window)?.contentOffset.x ?? 0) - 1600) <= 2.0
        }
        let ltrScrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        let ltrScrollViewID = ObjectIdentifier(ltrScrollView)

        controller.processPanGestureStateForTesting(.began)
        ltrScrollView.delegate?.scrollViewWillBeginDragging?(ltrScrollView)
        controller.processPanGestureStateForTesting(.changed)
        ltrScrollView.bounds.origin = CGPoint(x: 2000, y: 0) // halfway between [2,3] (1600) and [4,5] (2400)
        window.layoutIfNeeded()
        // Split earlier slot 0 while swiping forward from slot 1 to slot 2 in LTR
        fakeState.updateSlots(ltrEarlierSplitSlots)
        window.layoutIfNeeded()
        XCTAssertEqual(ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))), ltrScrollViewID)
        XCTAssertEqual(ltrScrollView.contentSize.width, 4000, accuracy: 2.0)
        XCTAssertEqual(ltrScrollView.contentOffset.x, 2000, accuracy: 2.0)

        ltrScrollView.bounds.origin = CGPoint(x: 2400, y: 0)
        ltrScrollView.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(25))
        var ltrTargetOffset = CGPoint(x: 2400, y: 0)
        ltrScrollView.delegate?.scrollViewWillEndDragging?(ltrScrollView, withVelocity: .zero, targetContentOffset: &ltrTargetOffset)
        ltrScrollView.delegate?.scrollViewDidEndDragging?(ltrScrollView, willDecelerate: false)
        controller.processPanGestureStateForTesting(.ended)

        try await eventually(window: window) {
            fakeState.currentPageIndex == 4 &&
                fakeState.currentSlotIndex == 3 &&
                controller.activePagerPage == 4 &&
                abs(ltrScrollView.contentOffset.x - 3200) <= 2.0
        }
        XCTAssertFalse(controller.hasUnconsumedUserScroll)
        XCTAssertEqual(ObjectIdentifier(try XCTUnwrap(findHorizontalPagingScrollView(in: window))), ltrScrollViewID)
    }

    func testAsyncSnapshotDeliveryMidSwipeSplitStepNavigationAndLockedBoundary() async throws {
        let prevLockedChapter = UiMangaChapter(
            id: "ch-0-locked",
            title: "Chapter 0 VIP",
            subtitle: nil,
            uploadedAt: nil,
            locked: true,
            url: "https://manga.example/paywall/ch-0"
        )
        let nextLockedChapter = UiMangaChapter(
            id: "ch-2-locked",
            title: "Chapter 2 VIP",
            subtitle: nil,
            uploadedAt: nil,
            locked: true,
            url: "https://manga.example/paywall/ch-2"
        )
        let sixPages = makeSamplePages(count: 6)
        let fourSpreadSlots: [any ReaderSlot] = [
            ReaderSlotSingle(pageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 2, rightPageIndex: 1, primaryPageIndex: 1),
            ReaderSlotDouble(leftPageIndex: 4, rightPageIndex: 3, primaryPageIndex: 3),
            ReaderSlotSingle(pageIndex: 5),
        ]
        let fiveSplitSlots: [any ReaderSlot] = [
            ReaderSlotSingle(pageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 2, rightPageIndex: 1, primaryPageIndex: 1),
            ReaderSlotSingle(pageIndex: 3),
            ReaderSlotSingle(pageIndex: 4),
            ReaderSlotSingle(pageIndex: 5),
        ]

        let fakeState = FakeMangaReaderState(
            direction: .rtl,
            pages: sixPages,
            slots: fourSpreadSlots,
            previousBoundary: ChapterBoundaryLocked(chapter: prevLockedChapter, openUrl: "https://manga.example/paywall/ch-0"),
            nextBoundary: ChapterBoundaryLocked(chapter: nextLockedChapter, openUrl: "https://manga.example/paywall/ch-2")
        )
        fakeState.goToSlot(slotIndex: 1) // pagerPage == 2 (startBoundaryOffset == 1)

        let controller = MangaReaderInteractionController()
        let hostBox = ReaderTestHostModel(state: fakeState, controller: controller, deferSnapshotDelivery: true)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 800, height: 600)
        window.rootViewController = UIHostingController(rootView: ReaderTestHostView(model: hostBox))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) {
            controller.isBound && controller.activePagerPage == 2 && hostBox.pageFrames[1] != nil
        }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()

        let scrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))

        // (a) .rtl mid-swipe spread split with deferred async snapshot publication must NOT yank back to pre-swipe slot 1
        controller.processPanGestureStateForTesting(.began)
        scrollView.delegate?.scrollViewWillBeginDragging?(scrollView)
        controller.processPanGestureStateForTesting(.changed)
        scrollView.bounds.origin = CGPoint(x: 2000, y: 0)
        scrollView.layoutIfNeeded()

        fakeState.updateSlots(fiveSplitSlots)
        try await Task.sleep(for: .milliseconds(25))
        window.layoutIfNeeded()

        scrollView.bounds.origin = CGPoint(x: 1600, y: 0)
        scrollView.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(25))
        controller.processPanGestureStateForTesting(.changed)

        var rtlTargetOffset = CGPoint(x: 1600, y: 0)
        scrollView.delegate?.scrollViewWillEndDragging?(scrollView, withVelocity: .zero, targetContentOffset: &rtlTargetOffset)
        scrollView.delegate?.scrollViewDidEndDragging?(scrollView, willDecelerate: false)
        controller.processPanGestureStateForTesting(.ended)

        // Immediately on finger lift (before async snapshot settles) AND after async snapshot settles, must stay on pagerPage 3 (page 3, slot 2)
        XCTAssertEqual(controller.activePagerPage, 3, "Mid-swipe split must not yank back to pre-swipe pagerPage 2 while awaiting async snapshot")
        try await eventually(window: window) {
            guard let page3Frame = hostBox.pageFrames[3] else { return false }
            return hostBox.snapshot.currentPageIndex == 3 &&
                hostBox.snapshot.currentSlotIndex == 2 &&
                controller.activePagerPage == 3 &&
                abs(scrollView.contentOffset.x - 2400) <= 2.0 &&
                page3Frame.minX >= -1.5 &&
                page3Frame.maxX <= 801.5
        }

        // (b) pagedStepForward / pagedStepBackward advance & animate accurately under deferred async snapshot delivery
        XCTAssertTrue(controller.handleKey(.leftArrow)) // RTL forward: slot 2 -> slot 3 (page 4, pagerPage 4)
        XCTAssertEqual(controller.activePagerPage, 4)
        try await eventually(window: window) {
            hostBox.snapshot.currentSlotIndex == 3 &&
                hostBox.snapshot.currentPageIndex == 4 &&
                controller.activePagerPage == 4
        }

        XCTAssertTrue(controller.handleKey(.leftArrow)) // RTL forward: slot 3 -> slot 4 (last slot, page 5, pagerPage 5)
        XCTAssertEqual(controller.activePagerPage, 5)
        try await eventually(window: window) {
            hostBox.snapshot.currentSlotIndex == 4 &&
                hostBox.snapshot.currentPageIndex == 5 &&
                controller.activePagerPage == 5
        }

        // (c) Stepping forward on the last slot when nextBoundary is ChapterBoundaryLocked scrolls onto nextBoundaryPage (pagerPage 6)
        XCTAssertFalse(controller.isOnNextBoundaryPage)
        XCTAssertTrue(controller.handleKey(.leftArrow))
        try await eventually(window: window) {
            controller.isOnNextBoundaryPage && controller.activePagerPage == 6
        }
        // Stepping forward again on locked nextBoundaryPage remains on nextBoundaryPage
        XCTAssertTrue(controller.handleKey(.leftArrow))
        XCTAssertTrue(controller.isOnNextBoundaryPage)
        XCTAssertEqual(controller.activePagerPage, 6)

        // Stepping backward from nextBoundaryPage returns to last slot (slot 4 / pagerPage 5)
        XCTAssertTrue(controller.handleKey(.rightArrow))
        try await eventually(window: window) {
            !controller.isOnNextBoundaryPage &&
                controller.activePagerPage == 5 &&
                hostBox.snapshot.currentSlotIndex == 4
        }

        // Stepping backward on slot 0 when previousBoundary is ChapterBoundaryLocked scrolls onto prevBoundaryPage (0)
        fakeState.goToSlot(slotIndex: 0)
        try await eventually(window: window) {
            hostBox.snapshot.currentSlotIndex == 0 && controller.activePagerPage == 1
        }
        XCTAssertTrue(controller.handleKey(.rightArrow)) // RTL backward on slot 0 -> prevBoundaryPage (0)
        try await eventually(window: window) {
            controller.isOnPreviousBoundaryPage && controller.activePagerPage == 0
        }
    }

    func testReaderGifPageShowsShareButtonExportsGifAndSurfacesShareErrors() async throws {
        let gifURL = "https://manga.example/ch-1/page-\(UUID().uuidString)?format=gif&signature=fixture"
        let gifMedia = UiMediaGif(
            url: gifURL,
            previewUrl: gifURL,
            description: "Animated page",
            height: 1400,
            width: 1000,
            customHeaders: ["Referer": "https://manga.example/ch-1"],
            proxy: ProxyRef.Global.shared
        )
        let gifState = FakeMangaReaderState(
            direction: .rtl,
            pages: [
                ReaderPageState(
                    id: "gif-p0",
                    index: 0,
                    status: PageMediaStatusReady(original: gifMedia, displayed: gifMedia),
                    aspectRatio: KotlinFloat(value: 0.71)
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)]
        )

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        let minimalGifBytes = Data([
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00, 0x80, 0x00, 0x00,
            0x00, 0x00, 0x00, 0xFF, 0xFF, 0xFF, 0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00,
            0x01, 0x00, 0x00, 0x02, 0x02, 0x44, 0x01, 0x00,
            0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02, 0x02, 0x4C, 0x01, 0x00, 0x3B,
        ])
        try await KingfisherManager.shared.cache.storeToDisk(minimalGifBytes, forKey: gifMedia.cacheKey)
        defer {
            Task { try? await KingfisherManager.shared.cache.removeImage(forKey: gifMedia.cacheKey) }
        }

        // 1. HUD shows Share button on UiMediaGif pages (and hides it on UiMediaUgoira)
        var shareVisibleForGif = false
        window.rootViewController = UIHostingController(
            rootView: MangaReaderContentView(
                state: gifState,
                hudVisible: .constant(true),
                goBack: {},
                onSharePage: { _, _, _ in }
            )
            .onPreferenceChange(IOSMangaReaderShareButtonVisiblePreferenceKey.self) { shareVisibleForGif = $0 }
        )
        window.makeKeyAndVisible()
        try await eventually(window: window) {
            shareVisibleForGif && descendants(window).contains {
                ($0 as? AnimatedImageView)?.animator?.frame(at: 1) != nil
            }
        }

        let ugoiraAccount = MicroBlogKey(id: "u1", host: "pixiv.net")
        let ugoiraMedia = UiMediaUgoira(
            statusKey: MicroBlogKey(id: "s1", host: "pixiv.net"),
            accountKey: ugoiraAccount,
            previewUrl: gifURL,
            originalFrameUrl: nil,
            description: nil,
            height: 1400,
            width: 1000,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.companion.forAccount(accountKey: ugoiraAccount),
            sourceUrl: nil
        )
        let ugoiraState = FakeMangaReaderState(
            direction: .rtl,
            pages: [
                ReaderPageState(
                    id: "ugoira-p0",
                    index: 0,
                    status: PageMediaStatusReady(original: ugoiraMedia, displayed: ugoiraMedia),
                    aspectRatio: KotlinFloat(value: 0.71)
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)]
        )
        var shareVisibleForUgoira = true
        window.rootViewController = UIHostingController(
            rootView: MangaReaderContentView(
                state: ugoiraState,
                hudVisible: .constant(true),
                goBack: {},
                onSharePage: { _, _, _ in }
            )
            .onPreferenceChange(IOSMangaReaderShareButtonVisiblePreferenceKey.self) { shareVisibleForUgoira = $0 }
        )
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(40))
        XCTAssertFalse(shareVisibleForUgoira)

        // 2. Cached UiMediaGif exports a .gif share file with no error alert
        let coordinator = IOSMangaReaderShareCoordinator()
        var exportedShareURL: URL?
        await coordinator.sharePage(
            displayed: gifMedia,
            mangaId: "manga-99",
            chapterId: "ch-1",
            pageIndex: 0,
            chapterUrl: "https://manga.example/ch-1",
            onShareChapterURL: { _ in XCTFail("Should share GIF file, not fallback chapter URL") },
            onPreparingNeeded: {},
            presentFile: { url in exportedShareURL = url }
        )
        XCTAssertNil(coordinator.exportAlert)
        let sharedGifURL = try XCTUnwrap(exportedShareURL)
        defer { try? FileManager.default.removeItem(at: sharedGifURL) }
        XCTAssertEqual(sharedGifURL.pathExtension.lowercased(), "gif")
        XCTAssertEqual(try Data(contentsOf: sharedGifURL), minimalGifBytes)

        // 3. Unowned local file:// URL surfaces exportAlert instead of silently swallowing the failure
        let unownedLocalURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("unowned-translated-\(UUID().uuidString).png")
        let localDisplayed = UiMediaImage(
            url: unownedLocalURL.absoluteString,
            previewUrl: unownedLocalURL.absoluteString,
            description: nil,
            height: 100,
            width: 100,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Unbound.shared
        )
        await coordinator.sharePage(
            displayed: localDisplayed,
            mangaId: "manga-99",
            chapterId: "ch-1",
            pageIndex: 0,
            chapterUrl: nil,
            onShareChapterURL: { _ in },
            onPreparingNeeded: {},
            presentFile: { _ in XCTFail("Should not present unowned local file") }
        )
        XCTAssertNotNil(coordinator.exportAlert, "Local export failure must surface exportAlert")

        // 4. Unreachable remote UiMediaGif surfaces exportAlert after firing onPreparingNeeded
        coordinator.exportAlert = nil
        nonisolated(unsafe) var didNotifyPreparing = false
        let unreachableGif = UiMediaGif(
            url: "http://127.0.0.1:1/unreachable-\(UUID().uuidString).gif",
            previewUrl: "http://127.0.0.1:1/unreachable.png",
            description: nil,
            height: 100,
            width: 100,
            customHeaders: ["Referer": "https://manga.example"],
            proxy: ProxyRef.Unbound.shared
        )
        await coordinator.sharePage(
            displayed: unreachableGif,
            mangaId: "manga-99",
            chapterId: "ch-1",
            pageIndex: 0,
            chapterUrl: nil,
            onShareChapterURL: { _ in },
            onPreparingNeeded: { didNotifyPreparing = true },
            presentFile: { _ in XCTFail("Should not present failed download") }
        )
        XCTAssertTrue(didNotifyPreparing)
        XCTAssertNotNil(coordinator.exportAlert, "Remote download failure must surface exportAlert")
    }

    func testMangaDetailRendersGroupedTagsChapterPillsReadStateAndLockedFallback() async throws {
        let mangaKey = MicroBlogKey(id: "manga-99", host: "manga.example")
        let accountType = AccountType.GuestPlugin(platformId: "manga-plat", host: "manga.example")
        let ch0 = UiMangaChapter(id: "ch-0", title: "Chapter 0: Prologue", subtitle: "Vol. 1", uploadedAt: nil, locked: false, url: nil)
        let ch1 = UiMangaChapter(id: "ch-1", title: "Chapter 1: Dawn", subtitle: "Vol. 1", uploadedAt: nil, locked: false, url: nil)
        let ch2Locked = UiMangaChapter(id: "ch-2", title: "Chapter 2: VIP Epilogue", subtitle: "Subscriber", uploadedAt: nil, locked: true, url: nil)

        let detail = UiMangaDetail(
            pluginId: "dev.example.manga",
            platformId: "manga-plat",
            mangaKey: mangaKey,
            accountType: accountType,
            title: "Starlight Odyssey",
            altTitles: ["星光奥德赛"],
            cover: nil,
            author: nil,
            authors: ["Aria Lin"],
            artists: ["Kuro"],
            status: .ongoing,
            content: makeRichSynopsis(["A journey across star seas."]),
            url: "https://manga.example/series/99",
            updatedAt: nil,
            readingDirection: .rtl,
            tagGroups: [
                UiMangaTagGroup(
                    id: "genre",
                    title: UiTextRaw(string: "Genre"),
                    tags: [
                        UiMangaTag(name: "Sci-Fi", clickEvent: ClickEventNoop.shared),
                        UiMangaTag(name: "Adventure", clickEvent: ClickEventNoop.shared),
                    ]
                ),
                UiMangaTagGroup(
                    id: "theme",
                    title: UiTextRaw(string: "Theme"),
                    tags: [
                        UiMangaTag(name: "Space Opera", clickEvent: ClickEventNoop.shared),
                    ]
                ),
            ],
            chapterGroups: [
                UiMangaChapterGroup(id: "main", title: UiTextRaw(string: "Main Story"), chapters: [ch0, ch1, ch2Locked]),
                UiMangaChapterGroup(id: "extra", title: UiTextRaw(string: "Side Stories"), chapters: [ch0]),
            ],
            isBookmarked: false,
            bookmarkAction: ClickEventNoop.shared,
            actions: [],
            sourceLanguages: ["en"]
        )

        let chapterItems = [
            UiMangaChapterItem(chapter: ch0, isRead: true, isCurrent: false, lastPageIndex: 19, pageCount: 20),
            UiMangaChapterItem(chapter: ch1, isRead: false, isCurrent: true, lastPageIndex: 4, pageCount: 18),
            UiMangaChapterItem(chapter: ch2Locked, isRead: false, isCurrent: false, lastPageIndex: 0, pageCount: 0),
        ]

        // Read-state emphasis & locked-chapter browser fallback URL resolution
        XCTAssertEqual(MangaDetailFormatting.chapterTitleEmphasis(for: chapterItems[0]), .muted)
        XCTAssertEqual(MangaDetailFormatting.chapterTitleEmphasis(for: chapterItems[1]), .current)
        XCTAssertEqual(MangaDetailFormatting.chapterTitleEmphasis(for: chapterItems[2]), .muted)
        XCTAssertEqual(
            MangaDetailFormatting.chapterTitleEmphasis(
                for: UiMangaChapterItem(chapter: ch0, isRead: false, isCurrent: false, lastPageIndex: 0, pageCount: 0)
            ),
            .unread
        )
        XCTAssertEqual(
            MangaDetailFormatting.resolveLockedChapterURL(chapter: ch2Locked, detailURL: detail.url),
            "https://manga.example/series/99"
        )

        let primaryTarget = PrimaryReadTarget(
            chapterId: "ch-1",
            chapterTitle: "Chapter 1: Dawn",
            initialPage: 4,
            isContinue: true,
            isSingleChapterWork: false
        )

        // Verify compact vertical layout on iPhone vs split 2-pane layout on regular width (iPad)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        var compactFrames = MangaDetailPaneFrames()
        window.rootViewController = UIHostingController(
            rootView: MangaDetailContentView(
                detail: UiStateSuccess(data: detail),
                selectedGroupId: "main",
                chapterSortDescending: false,
                chapters: chapterItems,
                primaryReadTarget: primaryTarget,
                onNavigate: { _ in }
            )
            .environment(\.horizontalSizeClass, .compact)
            .onPreferenceChange(MangaDetailPaneFramesPreferenceKey.self) { compactFrames = $0 }
        )
        window.makeKeyAndVisible()

        try await eventually(window: window) {
            compactFrames.heroCard != nil && compactFrames.chaptersSection != nil
        }
        let compactHero = try XCTUnwrap(compactFrames.heroCard)
        let compactChapters = try XCTUnwrap(compactFrames.chaptersSection)
        XCTAssertLessThan(
            compactHero.maxY,
            compactChapters.minY,
            "Expected compact vertical layout with hero (\(compactHero)) above chapters (\(compactChapters))"
        )

        var regularFrames = MangaDetailPaneFrames()
        window.frame = CGRect(x: 0, y: 0, width: 1024, height: 768)
        window.rootViewController = UIHostingController(
            rootView: MangaDetailContentView(
                detail: UiStateSuccess(data: detail),
                selectedGroupId: "main",
                chapterSortDescending: false,
                chapters: chapterItems,
                primaryReadTarget: primaryTarget,
                onNavigate: { _ in }
            )
            .environment(\.horizontalSizeClass, .regular)
            .onPreferenceChange(MangaDetailPaneFramesPreferenceKey.self) { regularFrames = $0 }
        )

        try await eventually(window: window) {
            regularFrames.heroCard != nil && regularFrames.chaptersSection != nil
        }
        let regularHero = try XCTUnwrap(regularFrames.heroCard)
        let regularChapters = try XCTUnwrap(regularFrames.chaptersSection)
        XCTAssertLessThan(
            regularHero.maxX,
            regularChapters.minX,
            "Expected regular-width split layout with hero (\(regularHero)) to the left of chapters (\(regularChapters))"
        )

        // Verify vector text of rendered detail components
        let detailStack = VStack(alignment: .leading, spacing: 12) {
            MangaHeroCardView(
                detail: detail,
                primaryReadTarget: primaryTarget,
                onOpenCover: { _ in },
                onOpenProfile: { _, _ in },
                onOpenReader: { _, _ in }
            )
            MangaSynopsisAndTagsCardView(detail: detail)
            MangaChapterListSection(
                chapterGroups: detail.chapterGroups,
                selectedGroupId: "main",
                chapterSortDescending: false,
                chapters: chapterItems,
                onSelectGroup: { _ in },
                onToggleSort: {},
                onChapterTap: { _ in },
                onLockedChapterTap: { _ in },
                onSetChapterRead: { _, _ in }
            )
        }
        let renderedText = try renderPDFText(detailStack, width: 390, height: 900)
        let showMoreLabel = FlareAppleUILocalization.string("mastodon_item_show_more", fallback: "Show more")
        XCTAssertTrue(renderedText.contains("Starlight Odyssey"), renderedText)
        XCTAssertTrue(renderedText.contains("A journey across star seas."), renderedText)
        XCTAssertFalse(renderedText.contains(showMoreLabel), "Short <= 4 line synopsis must not show expand toggle")
        XCTAssertTrue(renderedText.contains("Genre"), renderedText)
        XCTAssertTrue(renderedText.contains("Sci-Fi"), renderedText)
        XCTAssertTrue(renderedText.contains("Adventure"), renderedText)
        XCTAssertTrue(renderedText.contains("Theme"), renderedText)
        XCTAssertTrue(renderedText.contains("Space Opera"), renderedText)
        XCTAssertTrue(renderedText.contains("Main Story"), renderedText)
        XCTAssertTrue(renderedText.contains("Side Stories"), renderedText)
        XCTAssertTrue(renderedText.contains("Chapter 0: Prologue"), renderedText)
        XCTAssertTrue(renderedText.contains("Chapter 1: Dawn"), renderedText)
        XCTAssertTrue(renderedText.contains("Chapter 2: VIP Epilogue"), renderedText)

        // Verify guest mode does not render a dead/duplicate standalone bookmark button, and long synopses show expand toggle
        let guestHeroHost = UIHostingController(
            rootView: MangaHeroCardView(
                detail: detail,
                primaryReadTarget: nil,
                onOpenCover: { _ in },
                onOpenProfile: { _, _ in },
                onOpenReader: { _, _ in }
            )
        )
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 400)
        window.rootViewController = guestHeroHost
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(30))
        let addBookmarkLabel = FlareAppleUILocalization.string("bookmark_add", fallback: "Add bookmark")
        let renderedEmptyGuestHero = try renderPDFText(
            MangaHeroCardView(
                detail: detail,
                primaryReadTarget: primaryTarget,
                onOpenCover: { _ in },
                onOpenProfile: { _, _ in },
                onOpenReader: { _, _ in }
            ),
            width: 390,
            height: 300
        )
        XCTAssertFalse(renderedEmptyGuestHero.contains(addBookmarkLabel))
        XCTAssertEqual(
            countSubviews(ofType: UIButton.self, in: guestHeroHost.view),
            0,
            "Guest detail with empty actions and ClickEventNoop bookmarkAction must render zero interactive buttons when primaryReadTarget is nil"
        )

        let guestDisabledBookmark = ActionMenu.Item(
            updateKey: "guest-bm",
            icon: .bookmark,
            text: nil,
            count: nil,
            color: .contentColor,
            clickEvent: ClickEventNoop.shared,
            actionFamily: .bookmark,
            enabled: false
        )
        let longSynopsisDetail = UiMangaDetail(
            pluginId: detail.pluginId,
            platformId: detail.platformId,
            mangaKey: detail.mangaKey,
            accountType: detail.accountType,
            title: detail.title,
            altTitles: detail.altTitles,
            cover: nil,
            author: nil,
            authors: detail.authors,
            artists: detail.artists,
            status: detail.status,
            content: makeRichSynopsis((1...7).map { "Paragraph \($0): Long star-sea chronicle across uncharted galaxies." }),
            url: detail.url,
            updatedAt: nil,
            readingDirection: .rtl,
            tagGroups: detail.tagGroups,
            chapterGroups: detail.chapterGroups,
            isBookmarked: false,
            bookmarkAction: ClickEventNoop.shared,
            actions: [guestDisabledBookmark],
            sourceLanguages: ["en"]
        )
        let longSynopsisRendered = try renderPDFText(
            MangaSynopsisAndTagsCardView(detail: longSynopsisDetail),
            width: 390,
            height: 500
        )
        XCTAssertTrue(longSynopsisRendered.contains(showMoreLabel), "Multi-paragraph > 4 line synopsis must render expand toggle")
    }

    func testWebtoonViewportSteppingZoomEdgesAndDoubleSlotBoundaryInwardGuard() async throws {
        let nextChapter = UiMangaChapter(id: "ch-2", title: "Chapter 2", subtitle: nil, uploadedAt: nil, locked: false, url: nil)
        let prevChapter = UiMangaChapter(id: "ch-0", title: "Chapter 0", subtitle: nil, uploadedAt: nil, locked: false, url: nil)
        let tallSample = makeSamplePages(count: 1)[0]
        let tallPages = [
            ReaderPageState(
                id: "tall-0",
                index: 0,
                status: tallSample.status,
                aspectRatio: KotlinFloat(value: 0.2)
            ),
        ]
        let webtoonState = FakeMangaReaderState(
            direction: .webtoon,
            pages: tallPages,
            slots: [ReaderSlotSingle(pageIndex: 0)],
            nextBoundary: ChapterBoundaryUnlocked(chapter: nextChapter, startFromEnd: false)
        )
        let controller = MangaReaderInteractionController()
        let hostBox = ReaderTestHostModel(state: webtoonState, controller: controller, deferSnapshotDelivery: true)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 600, height: 800)
        window.rootViewController = UIHostingController(rootView: ReaderTestHostView(model: hostBox))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) {
            controller.isBound && hostBox.pageFrames[0] != nil
        }

        let (webtoonScrollView, webtoonSingleTap, webtoonDoubleTap, _) = try XCTUnwrap(
            findZoneTapHost(in: window),
            "Expected IOSMangaZoneTapCoordinator recognizers attached to webtoon UIScrollView"
        )
        XCTAssertFalse(
            webtoonScrollView.delaysContentTouches,
            "Webtoon UIScrollView must disable delaysContentTouches for instant taps"
        )
        for recognizer in [webtoonSingleTap, webtoonDoubleTap] {
            XCTAssertFalse(recognizer.cancelsTouchesInView)
            XCTAssertFalse(recognizer.delaysTouchesBegan)
            XCTAssertFalse(recognizer.delaysTouchesEnded)
        }

        // 1. Tall strip (aspectRatio 0.2 -> 600x3000 in 600x800 viewport): right tap scrolls ~80% viewport (640pt) without advancing chapter
        controller.handleTap(at: CGPoint(x: 520, y: 400), in: CGSize(width: 600, height: 800))
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[0] else { return false }
            return abs(frame.minY + 640) <= 10
        }
        XCTAssertNil(webtoonState.openedBoundaryChapterId)

        // Left tap scrolls back up ~80% viewport to y == 0
        controller.handleTap(at: CGPoint(x: 80, y: 400), in: CGSize(width: 600, height: 800))
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[0] else { return false }
            return abs(frame.minY) <= 10
        }

        // 2. Webtoon double-tap zoom (1.0x -> 2.5x), top/bottom edge reachability, and Escape reset
        controller.handleDoubleTap(at: CGPoint(x: 300, y: 400))
        try await eventually(window: window) {
            controller.zoomResetHandler != nil && abs(controller.activeZoomScale - 2.5) <= 0.05
        }
        // Pan downward to reach very top edge (offsetY == +maxY == +600 -> page 0 minY == 0)
        controller.panWebtoonZoomForTesting(CGSize(width: 0, height: 900))
        try await eventually(window: window) {
            guard let frame = hostBox.pageFrames[0] else { return false }
            return abs(controller.activeZoomOffset.height - 600) <= 2.0 && abs(frame.minY) <= 4.0
        }

        // Pan upward all the way to the very bottom edge (offsetY == -maxY == -600)
        for _ in 0..<12 {
            controller.panWebtoonZoomForTesting(CGSize(width: 0, height: -900))
        }
        try await eventually(window: window) {
            abs(controller.activeZoomOffset.height + 600) <= 2.0
        }

        // Escape resets Webtoon zoom back to 1.0x
        XCTAssertTrue(controller.handleKey(.escape))
        try await eventually(window: window) {
            controller.zoomResetHandler == nil && abs(controller.activeZoomScale - 1.0) <= 0.01
        }

        // 3. Rewind to top via Shift+Space, then step forward via Space from top -> >= 4 ~80% steps before opening Chapter 2
        var rewindSteps = 0
        while (hostBox.pageFrames[0]?.minY ?? 0) < -5 && rewindSteps < 10 {
            XCTAssertTrue(controller.handleKey(.space(shift: true)))
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(15))
            rewindSteps += 1
        }
        XCTAssertNil(webtoonState.openedBoundaryChapterId)

        var forwardSteps = 0
        while webtoonState.openedBoundaryChapterId == nil && forwardSteps < 12 {
            XCTAssertTrue(controller.handleKey(.space(shift: false)))
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(15))
            forwardSteps += 1
        }
        XCTAssertGreaterThanOrEqual(forwardSteps, 4)
        XCTAssertEqual(webtoonState.openedBoundaryChapterId, "ch-2")

        // 4. Stepping inward from prevBoundary / nextBoundary onto a Double spread preserves secondary currentPageIndex
        let spreadPages = makeSamplePages(count: 4)
        let spreadSlots: [any ReaderSlot] = [
            ReaderSlotDouble(leftPageIndex: 1, rightPageIndex: 0, primaryPageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 3, rightPageIndex: 2, primaryPageIndex: 2),
        ]
        let spreadState = FakeMangaReaderState(
            direction: .ltr,
            pages: spreadPages,
            slots: spreadSlots,
            previousBoundary: ChapterBoundaryUnlocked(chapter: prevChapter, startFromEnd: true),
            nextBoundary: ChapterBoundaryUnlocked(chapter: nextChapter, startFromEnd: false)
        )
        spreadState.goToPage(pageIndex: 3) // Secondary page of last Double slot (2, 3)
        hostBox.setState(spreadState)
        try await eventually(window: window) {
            controller.activePagerPage == 2 && hostBox.snapshot.currentPageIndex == 3
        }
        controller.scrollToBoundary(isNext: true)
        XCTAssertTrue(controller.isOnNextBoundaryPage)
        XCTAssertTrue(controller.handleKey(.leftArrow))
        try await eventually(window: window) {
            !controller.isOnNextBoundaryPage && controller.activePagerPage == 2
        }
        XCTAssertEqual(spreadState.currentPageIndex, 3, "Stepping inward onto Double slot must preserve secondary page index 3")
    }

    func testWebtoonReportsThePageAtTheViewportCenterAndTheShortFinalPageAtTheEnd() async throws {
        let sample = makeSamplePages(count: 1)[0]
        let ratios: [Float] = [3, 0.02, 6]
        let pages = ratios.enumerated().map { index, ratio in
            ReaderPageState(id: "strip-\(index)", index: Int32(index), status: sample.status,
                            aspectRatio: KotlinFloat(value: ratio))
        }
        let state = FakeMangaReaderState(direction: .webtoon, pages: pages,
                                         slots: pages.map { ReaderSlotSingle(pageIndex: $0.index) })
        let model = ReaderTestHostModel(state: state, controller: MangaReaderInteractionController())
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 600, height: 800)
        window.rootViewController = UIHostingController(rootView: ReaderTestHostView(model: model))
        window.isHidden = false
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }

        try await eventually(window: window) { model.pageFrames[1] != nil }
        let tall = try XCTUnwrap(model.pageFrames[1])
        XCTAssertEqual(tall.height, tall.width / CGFloat(ratios[1]), accuracy: 2)
        XCTAssertEqual(state.currentPageIndex, 0)
        let scroll = try XCTUnwrap(descendants(window).compactMap { $0 as? UIScrollView }
            .first { $0.contentSize.height > $0.bounds.height + 1 })
        XCTAssertEqual(scroll.contentSize.height, ratios.reduce(0) { $0 + tall.width / CGFloat($1) }, accuracy: 2)
        XCTAssertNil(model.pageFrames[2], "The distant final page should remain lazy")
        scroll.setContentOffset(CGPoint(x: 0, y: 100), animated: false)
        try await eventually(window: window) {
            state.currentPageIndex == 1 && (model.pageFrames[0]?.maxY ?? 0) > 0
        }
        state.goToPage(pageIndex: 2)
        try await eventually(window: window) {
            guard let last = model.pageFrames[2] else { return false }
            return abs(last.maxY - scroll.bounds.height) < 2 && state.currentPageIndex == 2
        }
        let end = scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom
        scroll.setContentOffset(CGPoint(x: 0, y: end - 40), animated: false)
        try await eventually(window: window) {
            state.currentPageIndex == 1 && (model.pageFrames[2]?.minY ?? .infinity) < scroll.bounds.height
        }
        scroll.setContentOffset(CGPoint(x: 0, y: end), animated: false)
        try await eventually(window: window) { state.currentPageIndex == 2 }

        let next = UiMangaChapter(id: "next", title: "Next", subtitle: nil, uploadedAt: nil, locked: false, url: nil)
        state.nextBoundary = ChapterBoundaryUnlocked(chapter: next, startFromEnd: false)
        state.onStateMutated?()
        try await eventually(window: window) { scroll.contentSize.height - scroll.bounds.height > end + 40 }
        scroll.setContentOffset(CGPoint(x: 0, y: end + 10), animated: false)
        try await eventually(window: window) {
            guard let last = model.pageFrames[2] else { return false }
            return last.maxY < scroll.bounds.height && last.minY > scroll.bounds.height / 2 && state.currentPageIndex == 1
        }
        let chapterEnd = scroll.contentSize.height - scroll.bounds.height + scroll.adjustedContentInset.bottom
        scroll.setContentOffset(CGPoint(x: 0, y: chapterEnd), animated: false)
        try await eventually(window: window) { state.currentPageIndex == 2 }

        state.activeChapterId = "resumed"
        state.previousBoundary = ChapterBoundaryUnlocked(chapter: next, startFromEnd: true)
        state.goToPage(pageIndex: 1)
        try await eventually(window: window) {
            guard let tall = model.pageFrames[1] else { return false }
            return abs(tall.minY) < 2 && state.currentPageIndex == 1
        }
    }

    func testReaderReleasesChaptersAndUnbindsHandlersOnDisappear() async throws {
        let controller = MangaReaderInteractionController()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let host = UIHostingController(rootView: AnyView(EmptyView()))
        window.rootViewController = host
        window.isHidden = false
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }
        func show(_ chapter: String, direction: MangaReadingDirection) -> FakeMangaReaderState {
            let state = FakeMangaReaderState(direction: direction, pages: makeSamplePages(count: 2),
                                             slots: [ReaderSlotSingle(pageIndex: 0), ReaderSlotSingle(pageIndex: 1)])
            state.activeChapterId = chapter
            host.rootView = AnyView(MangaReaderCanvas(state: state, hudVisible: false, onToggleHud: {}, controller: controller))
            return state
        }

        weak let first = show("first", direction: .rtl)
        try await eventually(window: window) { controller.isBound && controller.activePagerPage == 0 }
        weak let second = show("second", direction: .ltr)
        try await eventually(window: window) { first == nil && controller.activePagerPage == 0 }
        XCTAssertTrue(controller.handleKey(.rightArrow))
        XCTAssertEqual(second?.currentPageIndex, 1)
        weak let strip = show("strip", direction: .webtoon)
        try await eventually(window: window) { second == nil && controller.webtoonStepForward != nil }
        weak let nextStrip = show("next-strip", direction: .webtoon)
        try await eventually(window: window) { strip == nil && controller.doubleTapZoomHandler != nil }
        controller.handleDoubleTap(at: CGPoint(x: 100, y: 100))
        try await eventually(window: window) { controller.zoomResetHandler != nil }
        host.rootView = AnyView(EmptyView())
        try await eventually(window: window) { nextStrip == nil && !controller.isBound }
        XCTAssertFalse(controller.handleKey(.space(shift: false)))
        XCTAssertNil(controller.zoomResetHandler)
        XCTAssertNil(controller.doubleTapZoomHandler)
    }

    func testIOSCompactTabsEmptyChaptersAndIsolatedHeroButtons() async throws {
        let mangaKey = MicroBlogKey(id: "manga-compact-1", host: "manga.example")
        let guestAccount = AccountType.GuestPlugin(platformId: "manga-plat", host: "manga.example")
        let detail = UiMangaDetail(
            pluginId: "dev.example.manga",
            platformId: "manga-plat",
            mangaKey: mangaKey,
            accountType: guestAccount,
            title: "Compact Starlight",
            altTitles: ["紧凑星光"],
            cover: nil,
            author: nil,
            authors: ["Aria Lin"],
            artists: ["Kuro"],
            status: .ongoing,
            content: makeRichSynopsis(["   "]),
            url: "https://manga.example/series/compact-1",
            updatedAt: nil,
            readingDirection: .rtl,
            tagGroups: [],
            chapterGroups: [],
            isBookmarked: false,
            bookmarkAction: ClickEventNoop.shared,
            actions: [],
            sourceLanguages: ["en"]
        )

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        // 1. Compact mode (390x844) with chapters: [], supportsComments: true, supportsRecommendations: true
        //    must report both heroCard and chaptersSection (heroCard.maxY < chaptersSection.maxY) AND mount UISegmentedControl
        var compactFrames = MangaDetailPaneFrames()
        var refreshCount = 0
        func makeCompactRoot(
            detailValue: UiMangaDetail = detail,
            primaryTarget: PrimaryReadTarget? = nil,
            supportsComments: Bool,
            supportsRecommendations: Bool,
            onNavigate: @escaping (Route) -> Void = { _ in }
        ) -> some View {
            MangaDetailContentView(
                detail: UiStateSuccess(data: detailValue),
                chapters: [],
                primaryReadTarget: primaryTarget,
                supportsComments: supportsComments,
                supportsRecommendations: supportsRecommendations,
                onRefresh: { refreshCount += 1 },
                onNavigate: onNavigate
            )
            .environment(\.horizontalSizeClass, .compact)
            .onPreferenceChange(MangaDetailPaneFramesPreferenceKey.self) { compactFrames = $0 }
        }

        let compactWithTabsHost = UIHostingController(
            rootView: makeCompactRoot(supportsComments: true, supportsRecommendations: true)
        )
        window.rootViewController = compactWithTabsHost
        window.makeKeyAndVisible()

        try await eventually(window: window) {
            compactFrames.heroCard != nil &&
                compactFrames.chaptersSection != nil &&
                self.countSubviews(ofType: UISegmentedControl.self, in: compactWithTabsHost.view) == 1
        }
        let heroFrame = try XCTUnwrap(compactFrames.heroCard)
        let chaptersFrame = try XCTUnwrap(compactFrames.chaptersSection)
        XCTAssertLessThan(
            heroFrame.maxY,
            chaptersFrame.maxY,
            "Expected heroCard (\(heroFrame)) above chaptersSection (\(chaptersFrame)) even when chapters is empty"
        )
        let segmented = try XCTUnwrap(descendants(compactWithTabsHost.view).compactMap { $0 as? UISegmentedControl }.first)
        XCTAssertEqual(segmented.numberOfSegments, 3)

        func assertNoOuterSegmentedBackground(for control: UISegmentedControl, contextLabel: String) throws {
            let headerContainer = try XCTUnwrap(
                sequence(first: control.superview, next: \.?.superview)
                    .compactMap({ $0 })
                    .first(where: { $0 is UICollectionReusableView })
            )
            func allLayers(in layer: CALayer) -> [CALayer] {
                [layer] + (layer.sublayers ?? []).flatMap(allLayers)
            }
            let segmentedLayers = Set(allLayers(in: control.layer).map(ObjectIdentifier.init))
            let ancestorLayers = Set(
                sequence(first: control.layer.superlayer, next: \.?.superlayer)
                    .compactMap { $0 }
                    .map(ObjectIdentifier.init)
            )
            let externalBackingLayers = allLayers(in: headerContainer.layer).filter { layer in
                let id = ObjectIdentifier(layer)
                guard !segmentedLayers.contains(id), !ancestorLayers.contains(id), !layer.isHidden, layer.opacity > 0.01 else {
                    return false
                }
                let typeName = String(describing: type(of: layer))
                let hasFill = (layer.backgroundColor?.alpha ?? 0) > 0.01
                let isBackdrop = typeName.localizedCaseInsensitiveContains("backdrop") || typeName.localizedCaseInsensitiveContains("material")
                return hasFill || isBackdrop
            }
            let externalVisualEffects = descendants(headerContainer)
                .compactMap { $0 as? UIVisualEffectView }
                .filter { !$0.isDescendant(of: control) && !$0.isHidden && $0.alpha > 0.01 && $0.effect != nil }
            if let headerCell = headerContainer as? UICollectionViewCell {
                XCTAssertNil(
                    headerCell.backgroundConfiguration?.visualEffect,
                    "Tab switcher (\(contextLabel)) header cell must not carry a visualEffect backgroundConfiguration"
                )
                let configAlpha = headerCell.backgroundConfiguration?.backgroundColor?.cgColor.alpha ?? 0
                XCTAssertLessThanOrEqual(
                    configAlpha,
                    0.01,
                    "Tab switcher (\(contextLabel)) header cell must not carry an opaque backgroundColor configuration"
                )
            }
            XCTAssertTrue(
                externalBackingLayers.isEmpty && externalVisualEffects.isEmpty,
                "Tab switcher (\(contextLabel)) must not render an outer background around UISegmentedControl; layers=\(externalBackingLayers) effects=\(externalVisualEffects)"
            )
        }
        try assertNoOuterSegmentedBackground(for: segmented, contextLabel: "at rest")

        // Blank UiRichText synopsis with empty tagGroups must render zero height in MangaSynopsisAndTagsCardView
        let blankSynopsisHost = UIHostingController(rootView: MangaSynopsisAndTagsCardView(detail: detail))
        let blankSynopsisSize = blankSynopsisHost.sizeThatFits(in: CGSize(width: 390, height: 600))
        XCTAssertEqual(blankSynopsisSize.height, 0, accuracy: 1.0, "Blank UiRichText with empty tagGroups must not render an empty card")

        // Dynamic availableTabs shrinking: 3 -> 2 resets removed Recommendations tab (index 2) to Chapters (index 0),
        // while preserving Comments (index 1) when still present
        segmented.selectedSegmentIndex = 2
        segmented.sendActions(for: .valueChanged)
        try await eventually(window: window) { segmented.selectedSegmentIndex == 2 }

        compactWithTabsHost.rootView = makeCompactRoot(supportsComments: true, supportsRecommendations: false)
        try await eventually(window: window) {
            guard let control = self.descendants(compactWithTabsHost.view).compactMap({ $0 as? UISegmentedControl }).first else {
                return false
            }
            return control.numberOfSegments == 2 && control.selectedSegmentIndex == 0
        }

        compactWithTabsHost.rootView = makeCompactRoot(supportsComments: true, supportsRecommendations: true)
        try await eventually(window: window) {
            self.descendants(compactWithTabsHost.view).compactMap({ $0 as? UISegmentedControl }).first?.numberOfSegments == 3
        }
        let threeTabControl = try XCTUnwrap(descendants(compactWithTabsHost.view).compactMap { $0 as? UISegmentedControl }.first)
        threeTabControl.selectedSegmentIndex = 1
        threeTabControl.sendActions(for: .valueChanged)
        try await eventually(window: window) { threeTabControl.selectedSegmentIndex == 1 }

        compactWithTabsHost.rootView = makeCompactRoot(supportsComments: true, supportsRecommendations: false)
        try await eventually(window: window) {
            guard let control = self.descendants(compactWithTabsHost.view).compactMap({ $0 as? UISegmentedControl }).first else {
                return false
            }
            return control.numberOfSegments == 2 && control.selectedSegmentIndex == 1
        }

        // 2. Compact mode when both supportsComments and supportsRecommendations are false must omit UISegmentedControl
        compactWithTabsHost.rootView = makeCompactRoot(supportsComments: false, supportsRecommendations: false)
        try await eventually(window: window) {
            self.visibleSubviews(ofType: UISegmentedControl.self, in: compactWithTabsHost.view).isEmpty
        }
        let freshSingleTabHost = UIHostingController(
            rootView: makeCompactRoot(supportsComments: false, supportsRecommendations: false)
        )
        window.rootViewController = freshSingleTabHost
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(50))
        window.layoutIfNeeded()
        XCTAssertEqual(
            countSubviews(ofType: UISegmentedControl.self, in: freshSingleTabHost.view),
            0,
            "UISegmentedControl must not be mounted when only the Chapters tab is available"
        )
        XCTAssertEqual(refreshCount, 0)

        // 3. Hero controls inside List row use explicit button styles so List cell selection never merges cover + Read CTA taps
        let sampleCover = try XCTUnwrap((makeSamplePages(count: 1)[0].status as? PageMediaStatusReady)?.original as? UiMediaImage)
        let detailWithCover = UiMangaDetail(
            pluginId: detail.pluginId,
            platformId: detail.platformId,
            mangaKey: detail.mangaKey,
            accountType: detail.accountType,
            title: detail.title,
            altTitles: detail.altTitles,
            cover: sampleCover,
            author: nil,
            authors: detail.authors,
            artists: detail.artists,
            status: detail.status,
            content: detail.content,
            url: detail.url,
            updatedAt: nil,
            readingDirection: .rtl,
            tagGroups: [],
            chapterGroups: [],
            isBookmarked: false,
            bookmarkAction: ClickEventNoop.shared,
            actions: [],
            sourceLanguages: ["en"]
        )
        let readTarget = PrimaryReadTarget(
            chapterId: "ch-1",
            chapterTitle: "Chapter 1",
            initialPage: 0,
            isContinue: false,
            isSingleChapterWork: false
        )
        var navigatedRoutes: [Route] = []
        let isolatedHeroHost = UIHostingController(
            rootView: makeCompactRoot(
                detailValue: detailWithCover,
                primaryTarget: readTarget,
                supportsComments: false,
                supportsRecommendations: false,
                onNavigate: { navigatedRoutes.append($0) }
            )
        )
        window.rootViewController = isolatedHeroHost
        try await eventually(window: window) {
            self.descendants(isolatedHeroHost.view).contains { $0 is UICollectionView }
        }
        let listCollectionView = try XCTUnwrap(
            descendants(isolatedHeroHost.view).compactMap { $0 as? UICollectionView }.first
        )
        XCTAssertNotNil(listCollectionView.refreshControl, "Compact List must wire pull-to-refresh via .refreshable")
        XCTAssertGreaterThan(listCollectionView.numberOfSections, 0)
        XCTAssertGreaterThan(listCollectionView.numberOfItems(inSection: 0), 0)
        let heroIndexPath = IndexPath(item: 0, section: 0)
        listCollectionView.delegate?.collectionView?(listCollectionView, didSelectItemAt: heroIndexPath)
        XCTAssertTrue(
            navigatedRoutes.isEmpty,
            "Selecting the hero List row must not trigger merged cover or Read CTA actions (\(navigatedRoutes))"
        )

        // 4. Compact NavigationStack backdrop extends behind transparent nav bar and scroll-up prefetch does not flicker title
        let manyChapterItems: [UiMangaChapterItem] = (1...24).map { idx in
            UiMangaChapterItem(
                chapter: UiMangaChapter(
                    id: "ch-\(idx)",
                    title: "Chapter \(idx): Starlight Voyage",
                    subtitle: "24p",
                    uploadedAt: nil,
                    locked: false,
                    url: nil
                ),
                isRead: false,
                isCurrent: idx == 1,
                lastPageIndex: 0,
                pageCount: 24
            )
        }
        let navModel = CompactNavPathModel()
        var navHeroFrames = MangaDetailPaneFrames()
        var navBackdropFrame: CGRect?
        var navHeroVisible: Bool?
        var isDummyDestinationMounted = false
        let navHost = UIHostingController(
            rootView: CompactNavTestHost(
                model: navModel,
                detail: detailWithCover,
                chapters: manyChapterItems,
                readTarget: readTarget,
                onHeroFrames: { navHeroFrames = $0 },
                onBackdropFrame: { navBackdropFrame = $0 },
                onHeroVisible: { navHeroVisible = $0 },
                onDummyDestinationLifecycle: { isDummyDestinationMounted = $0 }
            )
        )
        window.rootViewController = navHost
        window.layoutIfNeeded()

        try await eventually(window: window) {
            guard let hero = navHeroFrames.heroCard,
                  let backdrop = navBackdropFrame else {
                return false
            }
            return hero.minY >= 8 && backdrop.height > hero.height && navHeroVisible == true
        }
        let initialHero = try XCTUnwrap(navHeroFrames.heroCard)
        let initialBackdrop = try XCTUnwrap(navBackdropFrame)
        XCTAssertLessThanOrEqual(
            initialBackdrop.minY,
            1.0,
            "Expected compact blurred backdrop (\(initialBackdrop)) to extend behind top navigation bar"
        )
        XCTAssertGreaterThan(
            initialHero.minY,
            initialBackdrop.minY + 5.0,
            "Expected hero row (\(initialHero)) to sit below top safe area while backdrop starts at top"
        )
        XCTAssertEqual(
            initialBackdrop.maxY,
            initialHero.maxY,
            accuracy: 2.0,
            "Expected compact blurred backdrop bottom (\(initialBackdrop.maxY)) to match hero row bottom (\(initialHero.maxY))"
        )
        XCTAssertEqual(navHeroVisible, true)

        // Push dummy destination onto NavigationStack at scroll offset 0, then pop back:
        // blurred cover backdrop and isHeroVisible == true must be preserved (no lost backdrop or duplicate inline title)
        navModel.path = [1, 2]
        try await eventually(window: window) {
            isDummyDestinationMounted
        }
        try await Task.sleep(for: .milliseconds(40))
        window.layoutIfNeeded()

        navModel.path = [1]
        try await eventually(window: window) {
            !isDummyDestinationMounted
        }
        try await Task.sleep(for: .milliseconds(60))
        window.layoutIfNeeded()

        XCTAssertEqual(
            navHeroVisible,
            true,
            "Popping back to MangaDetailContentView at scroll offset 0 must keep isHeroVisible == true"
        )
        let poppedBackdrop = try XCTUnwrap(
            navBackdropFrame,
            "Popping back to MangaDetailContentView at scroll offset 0 must preserve manga_compact_hero_backdrop"
        )
        XCTAssertGreaterThan(poppedBackdrop.height, initialHero.height)
        XCTAssertEqual(poppedBackdrop.maxY, initialHero.maxY, accuracy: 2.0)

        let navListCollection = try XCTUnwrap(
            descendants(navHost.view).compactMap { $0 as? UICollectionView }.first
        )
        // Step-scroll down so UICollectionView materializes chapter rows and hero row leaves viewport -> isHeroVisible becomes false
        for offsetY in stride(from: CGFloat(180), through: 720, by: 180) {
            navListCollection.setContentOffset(CGPoint(x: 0, y: offsetY), animated: false)
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(20))
        }
        try await eventually(window: window) {
            navHeroVisible == false
        }
        let pinnedControl = try XCTUnwrap(
            descendants(navHost.view).compactMap { $0 as? UISegmentedControl }.first
        )
        try assertNoOuterSegmentedBackground(for: pinnedControl, contextLabel: "pinned while scrolled")

        // Scroll back up so cell 0 is remounted with remainingHero == 16 (< 40 expand hysteresis) -> must NOT flicker isHeroVisible back to true
        let scrolledPastForPartial = initialHero.height - 16
        let partialOffset = scrolledPastForPartial - navListCollection.adjustedContentInset.top
        navListCollection.setContentOffset(CGPoint(x: 0, y: partialOffset), animated: false)
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(50))
        window.layoutIfNeeded()
        XCTAssertEqual(
            navHeroVisible,
            false,
            "Remounting hero cell while remainingHero (16pt) < 40pt expand threshold must not flicker isHeroVisible back to true"
        )
        if let midHero = navHeroFrames.heroCard, let midBackdrop = navBackdropFrame, midHero.maxY > 5 {
            XCTAssertEqual(midBackdrop.maxY, midHero.maxY, accuracy: 2.5)
        }

        // Scroll back to top -> transparent hero state restored
        navListCollection.setContentOffset(
            CGPoint(x: 0, y: -navListCollection.adjustedContentInset.top),
            animated: false
        )
        try await eventually(window: window) {
            navHeroVisible == true
        }
    }

    func testMangaDetailFormattingAndStatusActionsCenteredPillLayout() async throws {
        let continueTarget = PrimaryReadTarget(
            chapterId: "ch-2",
            chapterTitle: "Chapter 2",
            initialPage: 3,
            isContinue: true,
            isSingleChapterWork: false
        )
        let startTarget = PrimaryReadTarget(
            chapterId: "ch-1",
            chapterTitle: "Chapter 1",
            initialPage: 0,
            isContinue: false,
            isSingleChapterWork: false
        )

        XCTAssertEqual(
            MangaDetailFormatting.compactPrimaryReadButtonTitle(for: continueTarget),
            FlareAppleUILocalization.string("manga_detail_continue", fallback: "Continue")
        )
        XCTAssertEqual(
            MangaDetailFormatting.compactPrimaryReadButtonTitle(for: startTarget),
            FlareAppleUILocalization.string("manga_detail_read", fallback: "Read")
        )
        XCTAssertNil(MangaDetailFormatting.readProgressSummary(readCount: 0, totalCount: 10))
        XCTAssertNil(MangaDetailFormatting.readProgressSummary(readCount: 1, totalCount: 1))
        XCTAssertEqual(
            MangaDetailFormatting.readProgressSummary(readCount: 4, totalCount: 12),
            FlareAppleUILocalization.string(
                "manga_detail_read_progress",
                fallback: "%1$lld / %2$lld read",
                arguments: [Int64(4), Int64(12)]
            )
        )

        let dividerOnly: [ActionMenu] = [ActionMenu.Divider.shared]
        XCTAssertTrue(StatusActionsView.visibleNonDividerActions(from: dividerOnly).isEmpty)

        let singleAction = ActionMenu.Item(
            updateKey: "bm-1",
            icon: .bookmark,
            text: nil,
            count: UiNumber(value: 12),
            color: .contentColor,
            clickEvent: ClickEventNoop.shared,
            actionFamily: .bookmark,
            enabled: true
        )
        XCTAssertEqual(
            StatusActionsView.visibleNonDividerActions(from: [ActionMenu.Divider.shared, singleAction]).count,
            1
        )

        let restrictiveLayout = PostActionLayoutConfig(
            enabled: true,
            primary: [],
            overflow: [],
            hidden: [.bookmark]
        )
        let defaults = TimelineAppearance.companion.Default
        let restrictiveAppearance = defaults.doCopy(
            avatarShape: defaults.avatarShape,
            showMedia: defaults.showMedia,
            showSensitiveContent: defaults.showSensitiveContent,
            expandContentWarning: defaults.expandContentWarning,
            expandMediaSize: defaults.expandMediaSize,
            limitSingleMediaHeight: defaults.limitSingleMediaHeight,
            mediaLayout: defaults.mediaLayout,
            limitMediaGridToNine: defaults.limitMediaGridToNine,
            videoAutoplay: defaults.videoAutoplay,
            showLinkPreview: defaults.showLinkPreview,
            compatLinkPreview: defaults.compatLinkPreview,
            showEmojiReactions: defaults.showEmojiReactions,
            showNumbers: true,
            postActionStyle: .leftAligned,
            postActionLayout: restrictiveLayout,
            postActionFixedWidth: true,
            fullWidthPost: defaults.fullWidthPost,
            absoluteTimestamp: defaults.absoluteTimestamp,
            showPlatformLogo: defaults.showPlatformLogo,
            timelineDisplayMode: .card,
            galleryContentDisplay: defaults.galleryContentDisplay,
            aiConfig: defaults.aiConfig,
            lineLimit: defaults.lineLimit,
            showTranslateButton: defaults.showTranslateButton
        )
        let pillHost = UIHostingController(
            rootView: StatusActionsView(
                data: [singleAction],
                useText: false,
                applyPostActionLayout: false,
                isDetail: true,
                postKey: "manga-pill-test",
                rowStyle: .centeredPill(spacing: 20)
            )
            .environment(\.timelineAppearance, restrictiveAppearance)
        )
        let pillSize = pillHost.sizeThatFits(in: CGSize(width: 360, height: 100))
        XCTAssertGreaterThan(pillSize.width, 20)
        XCTAssertLessThan(
            pillSize.width,
            160,
            "Single-action centered pill must hug content instead of expanding to full width"
        )
    }

    func testIOSEditorialHeroMetadataCoverlessActionsAndExpandedInlineTags() async throws {
        let mangaKey = MicroBlogKey(id: "manga-hero-1", host: "manga.example")
        let accountType = AccountType.GuestPlugin(platformId: "manga-plat", host: "manga.example")

        let sparseDetail = UiMangaDetail(
            pluginId: "dev.example.manga",
            platformId: "manga-plat",
            mangaKey: mangaKey,
            accountType: accountType,
            title: "Coverless Chronicle",
            altTitles: [],
            cover: nil,
            author: nil,
            authors: [],
            artists: [],
            status: .ongoing,
            content: makeRichSynopsis(["   "]),
            url: "https://manga.example/series/1",
            updatedAt: nil,
            readingDirection: .rtl,
            tagGroups: [],
            chapterGroups: [],
            isBookmarked: false,
            bookmarkAction: ClickEventNoop.shared,
            actions: [ActionMenu.Divider.shared],
            sourceLanguages: ["en"]
        )

        let sparseHero = IOSMangaHeroHeaderView(
            detail: sparseDetail,
            primaryReadTarget: nil,
            readChapterCount: 0,
            totalChapterCount: 10,
            onOpenCover: { _ in },
            onOpenProfile: { _, _ in },
            onOpenReader: { _, _ in }
        )
        let sparseText = try renderPDFText(sparseHero, width: 390, height: 300)
        XCTAssertTrue(sparseText.contains("Coverless Chronicle"), sparseText)
        XCTAssertTrue(
            sparseText.contains(UiMangaStatus.ongoing.localizedLabel),
            "Expected status label in sparse hero metadata: \(sparseText)"
        )
        XCTAssertFalse(
            sparseText.contains("·"),
            "Single metadata segment must not emit dangling separator: \(sparseText)"
        )

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        var sparseFrame: CGRect?
        let sparseHost = UIHostingController(
            rootView: sparseHero.onPreferenceChange(MangaDetailPaneFramesPreferenceKey.self) {
                sparseFrame = $0.heroCard
            }
        )
        let sparseFittingSize = sparseHost.sizeThatFits(in: CGSize(width: 390, height: 600))
        XCTAssertLessThan(
            sparseFittingSize.height,
            160,
            "Coverless hero without actions must omit the 228pt cover container (got \(sparseFittingSize.height))"
        )
        window.rootViewController = sparseHost
        window.makeKeyAndVisible()
        try await eventually(window: window) { sparseFrame != nil }
        let sparseMeasuredHeight = try XCTUnwrap(sparseFrame?.height)
        XCTAssertEqual(
            countSubviews(ofType: UIButton.self, in: sparseHost.view),
            0,
            "Coverless sparse hero with divider-only actions and ClickEventNoop bookmark must mount zero interactive buttons"
        )

        let progressTarget = PrimaryReadTarget(
            chapterId: "ch-5",
            chapterTitle: "Chapter 5",
            initialPage: 2,
            isContinue: true,
            isSingleChapterWork: false
        )
        let richDetail = UiMangaDetail(
            pluginId: sparseDetail.pluginId,
            platformId: sparseDetail.platformId,
            mangaKey: mangaKey,
            accountType: accountType,
            title: "Starlight Atlas",
            altTitles: ["星光图集"],
            cover: nil,
            author: nil,
            authors: ["Haruka Aoki"],
            artists: [],
            status: .ongoing,
            content: makeRichSynopsis(["A lyrical voyage across flooded constellations."]),
            url: "https://manga.example/series/2",
            updatedAt: nil,
            readingDirection: .rtl,
            tagGroups: [
                UiMangaTagGroup(
                    id: "genre",
                    title: UiTextRaw(string: "Genre"),
                    tags: [
                        UiMangaTag(name: "Fantasy", clickEvent: ClickEventNoop.shared),
                        UiMangaTag(name: "Adventure", clickEvent: ClickEventNoop.shared),
                    ]
                ),
                UiMangaTagGroup(
                    id: "theme",
                    title: UiTextRaw(string: "Theme"),
                    tags: [
                        UiMangaTag(name: "Steampunk", clickEvent: ClickEventNoop.shared),
                        UiMangaTag(name: "Slice of Life", clickEvent: ClickEventNoop.shared),
                    ]
                ),
            ],
            chapterGroups: [],
            isBookmarked: true,
            bookmarkAction: ClickEventNoop.shared,
            actions: [],
            sourceLanguages: ["en"]
        )

        let progressHeroWithoutGlass = IOSMangaHeroHeaderView(
            detail: UiMangaDetail(
                pluginId: richDetail.pluginId,
                platformId: richDetail.platformId,
                mangaKey: mangaKey,
                accountType: accountType,
                title: richDetail.title,
                altTitles: richDetail.altTitles,
                cover: nil,
                author: nil,
                authors: richDetail.authors,
                artists: [],
                status: .ongoing,
                content: richDetail.content,
                url: richDetail.url,
                updatedAt: nil,
                readingDirection: .rtl,
                tagGroups: richDetail.tagGroups,
                chapterGroups: [],
                isBookmarked: false,
                bookmarkAction: ClickEventNoop.shared,
                actions: [],
                sourceLanguages: ["en"]
            ),
            primaryReadTarget: progressTarget,
            readChapterCount: 4,
            totalChapterCount: 12,
            onOpenCover: { _ in },
            onOpenProfile: { _, _ in },
            onOpenReader: { _, _ in }
        )
        let progressText = try renderPDFText(progressHeroWithoutGlass, width: 390, height: 340)
        let expectedProgress = try XCTUnwrap(
            MangaDetailFormatting.readProgressSummary(readCount: 4, totalCount: 12)
        )
        XCTAssertTrue(progressText.contains("·"), "Expected middot separator in metadata: \(progressText)")
        XCTAssertTrue(progressText.contains(expectedProgress), "Expected '\(expectedProgress)' in: \(progressText)")

        // Host the bookmark-enabled hero (with Liquid Glass circular bookmark button) in a real UIWindow
        var bookmarkHeroFrame: CGRect?
        let bookmarkHost = UIHostingController(
            rootView: IOSMangaHeroHeaderView(
                detail: richDetail,
                primaryReadTarget: progressTarget,
                readChapterCount: 4,
                totalChapterCount: 12,
                onOpenCover: { _ in },
                onOpenProfile: { _, _ in },
                onOpenReader: { _, _ in }
            )
            .onPreferenceChange(MangaDetailPaneFramesPreferenceKey.self) {
                bookmarkHeroFrame = $0.heroCard
            }
        )
        window.rootViewController = bookmarkHost
        try await eventually(window: window) { bookmarkHeroFrame != nil }
        let bookmarkMeasuredHeight = try XCTUnwrap(bookmarkHeroFrame?.height)
        XCTAssertGreaterThan(
            bookmarkMeasuredHeight,
            sparseMeasuredHeight + 40,
            "Hero with Read CTA and circular bookmark row (\(bookmarkMeasuredHeight)) must be taller than sparse hero (\(sparseMeasuredHeight))"
        )

        // Hero with a real plugin action mounts Row 2 centered glass pill (increasing height);
        // divider-only actions must NOT mount an empty pill
        let pluginAction = ActionMenu.Item(
            updateKey: "bm-hero",
            icon: .bookmark,
            text: nil,
            count: UiNumber(value: 8),
            color: .contentColor,
            clickEvent: ClickEventNoop.shared,
            actionFamily: .bookmark,
            enabled: true
        )
        let pluginActionsDetail = UiMangaDetail(
            pluginId: richDetail.pluginId,
            platformId: richDetail.platformId,
            mangaKey: mangaKey,
            accountType: accountType,
            title: richDetail.title,
            altTitles: richDetail.altTitles,
            cover: nil,
            author: nil,
            authors: richDetail.authors,
            artists: [],
            status: .ongoing,
            content: richDetail.content,
            url: richDetail.url,
            updatedAt: nil,
            readingDirection: .rtl,
            tagGroups: [],
            chapterGroups: [],
            isBookmarked: false,
            bookmarkAction: ClickEventNoop.shared,
            actions: [ActionMenu.Divider.shared, pluginAction],
            sourceLanguages: ["en"]
        )
        var pluginHeroFrame: CGRect?
        let pluginHost = UIHostingController(
            rootView: IOSMangaHeroHeaderView(
                detail: pluginActionsDetail,
                primaryReadTarget: progressTarget,
                readChapterCount: 4,
                totalChapterCount: 12,
                onOpenCover: { _ in },
                onOpenProfile: { _, _ in },
                onOpenReader: { _, _ in }
            )
            .onPreferenceChange(MangaDetailPaneFramesPreferenceKey.self) {
                pluginHeroFrame = $0.heroCard
            }
        )
        window.rootViewController = pluginHost
        try await eventually(window: window) { pluginHeroFrame != nil }
        let pluginMeasuredHeight = try XCTUnwrap(pluginHeroFrame?.height)
        XCTAssertGreaterThan(
            pluginMeasuredHeight,
            bookmarkMeasuredHeight + 24,
            "Hero with visible plugin action must mount Row 2 centered glass pill (\(pluginMeasuredHeight) vs \(bookmarkMeasuredHeight))"
        )

        // Blank synopsis + empty tagGroups must render zero height
        let blankSynopsisHost = UIHostingController(
            rootView: IOSMangaEditorialSynopsisAndTagsView(detail: sparseDetail)
        )
        let blankSize = blankSynopsisHost.sizeThatFits(in: CGSize(width: 390, height: 600))
        XCTAssertLessThanOrEqual(blankSize.height, 1.0)

        // Expanded inline tags render directly without any tap
        let expandedView = IOSMangaEditorialSynopsisAndTagsView(detail: richDetail)
        let expandedText = try renderPDFText(expandedView, width: 390, height: 500)
        for expected in ["Genre", "Fantasy", "Adventure", "Theme", "Steampunk", "Slice of Life"] {
            XCTAssertTrue(
                expandedText.contains(expected),
                "Expected expanded inline tag text '\(expected)' without requiring a tap: \(expandedText)"
            )
        }

        // Accessibility Dynamic Type stacks cleanly with all tags visible
        let a11yExpanded = expandedView.environment(\.dynamicTypeSize, .accessibility3)
        let a11yHost = UIHostingController(rootView: a11yExpanded)
        let a11ySize = a11yHost.sizeThatFits(in: CGSize(width: 390, height: 1200))
        XCTAssertGreaterThan(a11ySize.height, 40)
        XCTAssertLessThan(a11ySize.height, 1100)
        let a11yText = try renderPDFText(a11yExpanded, width: 390, height: max(a11ySize.height + 40, 600))
        for expected in ["Genre", "Fantasy", "Theme", "Slice of Life"] {
            XCTAssertTrue(a11yText.contains(expected), "Missing '\(expected)' at accessibility3: \(a11yText)")
        }
    }

    func testIOSMangaChapterGridLayoutHeaderAndRows() async throws {
        // Exact iPad multi-column grid breakpoint math (minColumnWidth = 240, spacing = 10, padding = 16*2)
        XCTAssertEqual(IOSMangaChapterGridLayout.minColumnWidth, 240)
        XCTAssertEqual(IOSMangaChapterGridLayout.columnSpacing, 10)
        XCTAssertEqual(IOSMangaChapterGridLayout.innerWidth(forPaneWidth: 520), 488)
        XCTAssertFalse(IOSMangaChapterGridLayout.usesMultiColumnGrid(forPaneWidth: 520))
        XCTAssertFalse(IOSMangaChapterGridLayout.usesMultiColumnGrid(forPaneWidth: 521))
        XCTAssertTrue(IOSMangaChapterGridLayout.usesMultiColumnGrid(forPaneWidth: 522))
        XCTAssertTrue(IOSMangaChapterGridLayout.usesMultiColumnGrid(forPaneWidth: 700))

        let ch0 = UiMangaChapter(id: "ch-0", title: "Chapter 0: Prologue", subtitle: "Vol. 1", uploadedAt: nil, locked: false, url: nil)
        let ch1 = UiMangaChapter(id: "ch-1", title: "Chapter 1: Fog Harbor", subtitle: "Vol. 1", uploadedAt: nil, locked: false, url: nil)
        let ch2 = UiMangaChapter(id: "ch-2", title: "Chapter 2: VIP Bonus", subtitle: "Preview", uploadedAt: nil, locked: true, url: nil)
        let ch3 = UiMangaChapter(id: "ch-3", title: "Chapter 3: Open Sea", subtitle: nil, uploadedAt: nil, locked: false, url: nil)
        let groups = [
            UiMangaChapterGroup(id: "main", title: UiTextRaw(string: "Main Story"), chapters: [ch0, ch1, ch2, ch3]),
            UiMangaChapterGroup(id: "extra", title: UiTextRaw(string: "Side Stories"), chapters: [ch0]),
        ]

        // Header shows selected group inside native Menu pill (not all groups as a wrapping pill wall)
        var selectedGroupIds: [String] = []
        let headerView = IOSMangaChaptersHeaderView(
            chapterGroups: groups,
            selectedGroupId: "main",
            chapterSortDescending: true,
            chapterCount: 42,
            onSelectGroup: { selectedGroupIds.append($0) },
            onToggleSort: {}
        )
        let headerText = try renderPDFText(headerView, width: 390, height: 80)
        let chaptersLabel = FlareAppleUILocalization.string("manga_detail_chapters_title", fallback: "Chapters")
        let descLabel = FlareAppleUILocalization.string("manga_detail_sort_descending", fallback: "Descending")
        XCTAssertTrue(headerText.contains(chaptersLabel), headerText)
        XCTAssertTrue(headerText.contains("42"), headerText)
        XCTAssertTrue(headerText.contains(descLabel), headerText)
        XCTAssertFalse(
            headerText.contains("Side Stories"),
            "Unselected chapter group must live inside native Menu instead of wrapping inline: \(headerText)"
        )

        // Inset Grouped chapter rows render metadata with middot separator and emit chapter frames
        let items = [
            UiMangaChapterItem(chapter: ch0, isRead: true, isCurrent: false, lastPageIndex: 19, pageCount: 20),
            UiMangaChapterItem(chapter: ch1, isRead: false, isCurrent: true, lastPageIndex: 4, pageCount: 20),
            UiMangaChapterItem(chapter: ch2, isRead: false, isCurrent: false, lastPageIndex: 0, pageCount: 0),
            UiMangaChapterItem(chapter: ch3, isRead: false, isCurrent: false, lastPageIndex: 0, pageCount: 0),
        ]
        let rowsStack = VStack(spacing: 0) {
            ForEach(Array(items.enumerated()), id: \.element.chapter.id) { index, item in
                IOSMangaChapterRowView(
                    item: item,
                    index: index,
                    totalCount: items.count,
                    onClick: {}
                )
            }
        }
        let rowsText = try renderPDFText(rowsStack, width: 390, height: 340)
        XCTAssertTrue(rowsText.contains("Chapter 1: Fog Harbor"), rowsText)
        XCTAssertTrue(rowsText.contains("Vol. 1"), rowsText)
        XCTAssertTrue(rowsText.contains("5 / 20"), rowsText)
        XCTAssertTrue(rowsText.contains("·"), rowsText)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        // Multi-group header mounts a native Menu UIButton and its menu options invoke onSelectGroup
        let headerHost = UIHostingController(rootView: headerView)
        window.rootViewController = headerHost
        window.makeKeyAndVisible()
        try await eventually(window: window) {
            self.descendants(headerHost.view)
                .compactMap { $0 as? UIButton }
                .contains { $0.showsMenuAsPrimaryAction || $0.menu != nil }
        }
        let groupMenuButton = try XCTUnwrap(
            descendants(headerHost.view)
                .compactMap { $0 as? UIButton }
                .first { $0.showsMenuAsPrimaryAction || $0.menu != nil }
        )
        XCTAssertTrue(groupMenuButton.showsMenuAsPrimaryAction)
        XCTAssertNotNil(groupMenuButton.menu)
        XCTAssertEqual(
            headerView.groupMenuOptions,
            [
                IOSMangaChaptersHeaderView.GroupMenuOption(id: "main", label: "Main Story", isSelected: true),
                IOSMangaChaptersHeaderView.GroupMenuOption(id: "extra", label: "Side Stories", isSelected: false),
            ]
        )
        headerView.selectGroup("extra")
        XCTAssertEqual(selectedGroupIds, ["extra"])
        // Single-group header renders its label inline without mounting a dropdown menu button
        let singleGroupHeader = IOSMangaChaptersHeaderView(
            chapterGroups: [groups[0]],
            selectedGroupId: "main",
            chapterSortDescending: false,
            chapterCount: 4,
            onSelectGroup: { _ in },
            onToggleSort: {}
        )
        let singleGroupText = try renderPDFText(singleGroupHeader, width: 390, height: 80)
        XCTAssertTrue(singleGroupText.contains("Main Story"), singleGroupText)
        let singleHeaderHost = UIHostingController(rootView: singleGroupHeader)
        window.rootViewController = singleHeaderHost
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(30))
        XCTAssertFalse(
            descendants(singleHeaderHost.view)
                .compactMap { $0 as? UIButton }
                .contains { $0.showsMenuAsPrimaryAction || $0.menu != nil },
            "Single-group chapter header must not mount a multi-group Menu dropdown"
        )

        var reportedFrames: [String: CGRect] = [:]
        window.rootViewController = UIHostingController(
            rootView: rowsStack.onPreferenceChange(MangaChapterFramesPreferenceKey.self) {
                reportedFrames = $0
            }
        )
        try await eventually(window: window) {
            reportedFrames.count == items.count
        }
        XCTAssertNotNil(reportedFrames["ch-0"])
        XCTAssertNotNil(reportedFrames["ch-1"])
        XCTAssertNotNil(reportedFrames["ch-2"])
        XCTAssertNotNil(reportedFrames["ch-3"])

        // Loading skeleton renders non-zero fitting geometry in both compact and regular widths
        let compactSkeletonSize = UIHostingController(
            rootView: IOSMangaDetailLoadingView(isRegularWidth: false)
        ).sizeThatFits(in: CGSize(width: 390, height: 844))
        XCTAssertGreaterThan(compactSkeletonSize.height, 300)

        let regularSkeletonSize = UIHostingController(
            rootView: IOSMangaDetailLoadingView(isRegularWidth: true)
        ).sizeThatFits(in: CGSize(width: 1024, height: 768))
        XCTAssertGreaterThan(regularSkeletonSize.width, 600)
        XCTAssertGreaterThan(regularSkeletonSize.height, 300)
    }

    func testIOSMangaDetailRedesignScrollToolbarExpandedTagsAndIPadGrid() async throws {
        let mangaKey = MicroBlogKey(id: "manga-redesign-1", host: "manga.example")
        let accountType = AccountType.GuestPlugin(platformId: "manga-plat", host: "manga.example")
        let sampleCover = try XCTUnwrap(
            (makeSamplePages(count: 1)[0].status as? PageMediaStatusReady)?.original as? UiMediaImage
        )
        let manyChapterItems: [UiMangaChapterItem] = (1...24).map { idx in
            UiMangaChapterItem(
                chapter: UiMangaChapter(
                    id: "ch-\(idx)",
                    title: "Chapter \(idx): Starlight Voyage",
                    subtitle: "24p",
                    uploadedAt: nil,
                    locked: false,
                    url: nil
                ),
                isRead: idx == 1,
                isCurrent: idx == 2,
                lastPageIndex: idx == 2 ? 5 : 0,
                pageCount: 24
            )
        }
        let detail = UiMangaDetail(
            pluginId: "dev.example.manga",
            platformId: "manga-plat",
            mangaKey: mangaKey,
            accountType: accountType,
            title: "Starlight Horizon",
            altTitles: ["星海地平线"],
            cover: sampleCover,
            author: nil,
            authors: ["Haruka Aoki"],
            artists: [],
            status: .ongoing,
            content: makeRichSynopsis(["A voyage beyond the submerged constellations."]),
            url: "https://manga.example/series/redesign-1",
            updatedAt: nil,
            readingDirection: .rtl,
            tagGroups: [
                UiMangaTagGroup(
                    id: "genre",
                    title: UiTextRaw(string: "Genre"),
                    tags: [
                        UiMangaTag(name: "Fantasy", clickEvent: ClickEventNoop.shared),
                        UiMangaTag(name: "Adventure", clickEvent: ClickEventNoop.shared),
                    ]
                ),
                UiMangaTagGroup(
                    id: "mood",
                    title: UiTextRaw(string: "Mood"),
                    tags: [
                        UiMangaTag(name: "Lyrical", clickEvent: ClickEventNoop.shared),
                    ]
                ),
            ],
            chapterGroups: [
                UiMangaChapterGroup(
                    id: "main",
                    title: UiTextRaw(string: "Main Story"),
                    chapters: manyChapterItems.map(\.chapter)
                ),
                UiMangaChapterGroup(
                    id: "extra",
                    title: UiTextRaw(string: "Side Stories"),
                    chapters: [manyChapterItems[0].chapter]
                ),
            ],
            isBookmarked: false,
            bookmarkAction: ClickEventNoop.shared,
            actions: [],
            sourceLanguages: ["en"]
        )
        let readTarget = PrimaryReadTarget(
            chapterId: "ch-2",
            chapterTitle: "Chapter 2: Starlight Voyage",
            initialPage: 5,
            isContinue: true,
            isSingleChapterWork: false
        )
        let compactReadTitle = MangaDetailFormatting.compactPrimaryReadButtonTitle(for: readTarget)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        func findRightBarButtonItems(in rootVC: UIViewController) -> [UIBarButtonItem]? {
            func findNavController(_ vc: UIViewController) -> UINavigationController? {
                if let nav = vc as? UINavigationController { return nav }
                for child in vc.children {
                    if let found = findNavController(child) { return found }
                }
                return nil
            }
            guard let navItem = findNavController(rootVC)?.topViewController?.navigationItem else {
                return nil
            }
            let grouped = navItem.trailingItemGroups.flatMap(\.barButtonItems)
            if !grouped.isEmpty {
                return grouped
            }
            return navItem.rightBarButtonItems
        }

        let shareA11yLabel = FlareAppleUILocalization.string("fx_share", fallback: "Share")
        func findStandaloneShareBarButtonItem(in rootVC: UIViewController) -> UIBarButtonItem? {
            guard let items = findRightBarButtonItems(in: rootVC) else { return nil }
            return items.first { item in
                if item.accessibilityLabel == shareA11yLabel || item.title == shareA11yLabel {
                    return true
                }
                if let customView = item.customView {
                    return customView.accessibilityLabel == shareA11yLabel ||
                        descendants(customView).contains { $0.accessibilityLabel == shareA11yLabel }
                }
                return false
            }
        }

        func findNavReadCTABarButtonItem(in rootVC: UIViewController) -> UIBarButtonItem? {
            guard let items = findRightBarButtonItems(in: rootVC) else {
                return nil
            }
            return items.first { item in
                if item.accessibilityIdentifier == "manga_nav_read_cta" || item.title == compactReadTitle {
                    return true
                }
                if let customView = item.customView {
                    if customView.accessibilityIdentifier == "manga_nav_read_cta" {
                        return true
                    }
                    return descendants(customView).contains { view in
                        view.accessibilityIdentifier == "manga_nav_read_cta" ||
                            (view as? UIButton)?.currentTitle == compactReadTitle ||
                            (view as? UILabel)?.text == compactReadTitle
                    }
                }
                return false
            }
        }

        // 1. Compact NavigationStack: scroll past hero activates scrolled Read CTA state & mounts distinct bar item
        let navModel = CompactNavPathModel()
        var navHeroVisible: Bool?
        var navReadCTAVisible: Bool?
        var expandedTagFrames: [String: CGRect] = [:]
        var navigatedRoutes: [Route] = []
        let navHost = UIHostingController(
            rootView: CompactNavTestHost(
                model: navModel,
                detail: detail,
                chapters: manyChapterItems,
                readTarget: readTarget,
                onHeroFrames: { _ in },
                onBackdropFrame: { _ in },
                onHeroVisible: { navHeroVisible = $0 },
                onNavReadCTAVisible: { navReadCTAVisible = $0 },
                onExpandedTagFrames: { expandedTagFrames = $0 },
                onDummyDestinationLifecycle: { _ in },
                onNavigate: { navigatedRoutes.append($0) }
            )
        )
        window.rootViewController = navHost
        window.makeKeyAndVisible()
        try await eventually(window: window) {
            navHeroVisible == true &&
                navReadCTAVisible == false &&
                self.descendants(navHost.view).contains { $0 is UICollectionView }
        }
        XCTAssertEqual(navReadCTAVisible, false)
        XCTAssertNil(findNavReadCTABarButtonItem(in: navHost))

        // Verify MangaDetailContentView mounts all expanded inline tags directly in its compact List (no tap required)
        try await eventually(window: window) {
            expandedTagFrames["genre:Fantasy"] != nil &&
                expandedTagFrames["genre:Adventure"] != nil &&
                expandedTagFrames["mood:Lyrical"] != nil
        }
        for key in ["genre:Fantasy", "genre:Adventure", "mood:Lyrical"] {
            let tagFrame = try XCTUnwrap(expandedTagFrames[key], "Missing laid-out expanded tag \(key) in MangaDetailContentView")
            XCTAssertGreaterThan(tagFrame.width, 20, "Expanded tag \(key) must have non-zero width: \(tagFrame)")
            XCTAssertGreaterThan(tagFrame.height, 12, "Expanded tag \(key) must have non-zero height: \(tagFrame)")
        }

        let navList = try XCTUnwrap(descendants(navHost.view).compactMap { $0 as? UICollectionView }.first)
        for offsetY in stride(from: CGFloat(220), through: 900, by: 220) {
            navList.setContentOffset(CGPoint(x: 0, y: offsetY), animated: false)
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(25))
        }
        try await eventually(window: window) {
            navHeroVisible == false && navReadCTAVisible == true
        }
        XCTAssertEqual(navReadCTAVisible, true)
        let scrolledRightItems = try XCTUnwrap(findRightBarButtonItems(in: navHost))
        XCTAssertEqual(
            scrolledRightItems.count,
            2,
            "Scrolled compact nav bar must mount two trailing items (Read CTA + More menu), got \(scrolledRightItems.count)"
        )
        XCTAssertNil(
            findStandaloneShareBarButtonItem(in: navHost),
            "Standalone Share button must relocate into More menu when scrolled Read CTA is active"
        )
        let readBarItem = try XCTUnwrap(
            findNavReadCTABarButtonItem(in: navHost),
            "Scrolled compact nav bar must expose manga_nav_read_cta bar button item; items=\(scrolledRightItems.map { ($0.title, $0.accessibilityIdentifier, $0.customView.map { String(describing: type(of: $0)) }) })"
        )
        if let target = readBarItem.target, let action = readBarItem.action {
            _ = target.perform(action, with: readBarItem)
            try await eventually(window: window) {
                navigatedRoutes.contains(.mangaReader(accountType, mangaKey, "ch-2", 5))
            }
        } else if let customButton = readBarItem.customView.flatMap({
            self.descendants($0).compactMap { $0 as? UIControl }.first
        }) {
            customButton.sendActions(for: .touchUpInside)
            try await eventually(window: window) {
                navigatedRoutes.contains(.mangaReader(accountType, mangaKey, "ch-2", 5))
            }
        } else {
            XCTFail("Expected scrolled manga_nav_read_cta item to expose either UIBarButtonItem target/action or UIControl")
        }

        // Verify scrolled More menu includes Share only when shareURL != nil (and omits it when shareURL == nil or unscrolled)
        let scrolledMoreItem = try XCTUnwrap(scrolledRightItems.first { $0 !== readBarItem })
        XCTAssertNotNil(
            menuForBarButtonItem(scrolledMoreItem),
            "Scrolled trailing More toolbar item must mount a UIMenu"
        )
        XCTAssertEqual(
            MangaDetailContentView.moreMenuItems(
                includesShare: true,
                hasLoadedDetail: true,
                shareURL: detail.url
            ),
            [.share, .openInBrowser, .refresh]
        )
        XCTAssertEqual(
            MangaDetailContentView.moreMenuItems(
                includesShare: true,
                hasLoadedDetail: true,
                shareURL: nil
            ),
            [.openInBrowser, .refresh],
            "Scrolled More menu must omit Share when shareURL is nil"
        )
        XCTAssertEqual(
            MangaDetailContentView.moreMenuItems(
                includesShare: false,
                hasLoadedDetail: true,
                shareURL: detail.url
            ),
            [.openInBrowser, .refresh],
            "Unscrolled More menu must not duplicate standalone toolbar Share button"
        )
        let scrolledMoreActionsWithURL = flattenMenuActions(from: menuForBarButtonItem(scrolledMoreItem))
        if !scrolledMoreActionsWithURL.isEmpty {
            XCTAssertTrue(
                scrolledMoreActionsWithURL.contains { $0.title == shareA11yLabel },
                "Scrolled More menu must include Share when shareURL != nil; actions=\(scrolledMoreActionsWithURL.map(\.title))"
            )
        }

        // 2. Compact NavigationStack with primaryReadTarget == nil must NOT activate scrolled Read CTA
        let noTargetModel = CompactNavPathModel()
        var noTargetHeroVisible: Bool?
        var noTargetNavReadCTAVisible: Bool?
        let noTargetHost = UIHostingController(
            rootView: CompactNavTestHost(
                model: noTargetModel,
                detail: detail,
                chapters: manyChapterItems,
                readTarget: nil,
                onHeroFrames: { _ in },
                onBackdropFrame: { _ in },
                onHeroVisible: { noTargetHeroVisible = $0 },
                onNavReadCTAVisible: { noTargetNavReadCTAVisible = $0 },
                onDummyDestinationLifecycle: { _ in }
            )
        )
        window.rootViewController = noTargetHost
        try await eventually(window: window) {
            noTargetHeroVisible == true &&
                noTargetNavReadCTAVisible == false &&
                self.descendants(noTargetHost.view).contains { $0 is UICollectionView }
        }
        let noTargetList = try XCTUnwrap(descendants(noTargetHost.view).compactMap { $0 as? UICollectionView }.first)
        for offsetY in stride(from: CGFloat(220), through: 900, by: 220) {
            noTargetList.setContentOffset(CGPoint(x: 0, y: offsetY), animated: false)
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(25))
        }
        try await eventually(window: window) { noTargetHeroVisible == false }
        XCTAssertEqual(
            noTargetNavReadCTAVisible,
            false,
            "Scrolled nav bar must not activate manga_nav_read_cta when primaryReadTarget is nil"
        )
        XCTAssertNil(findNavReadCTABarButtonItem(in: noTargetHost))

        // 3. iPad regular width (1024x768 -> right pane ~655pt >= 522pt) renders side-by-side multi-column chapter grid
        let fourChapters = Array(manyChapterItems.prefix(4))
        var widePaneFrames = MangaDetailPaneFrames()
        var wideChapterFrames: [String: CGRect] = [:]
        window.frame = CGRect(x: 0, y: 0, width: 1024, height: 768)
        let wideHost = UIHostingController(
            rootView: MangaDetailContentView(
                detail: UiStateSuccess(data: detail),
                selectedGroupId: "main",
                chapters: fourChapters,
                primaryReadTarget: readTarget,
                onNavigate: { _ in }
            )
            .environment(\.horizontalSizeClass, .regular)
            .onPreferenceChange(MangaDetailPaneFramesPreferenceKey.self) { widePaneFrames = $0 }
            .onPreferenceChange(MangaChapterFramesPreferenceKey.self) { wideChapterFrames = $0 }
        )
        window.rootViewController = wideHost
        try await eventually(window: window) {
            widePaneFrames.heroCard != nil &&
                widePaneFrames.chaptersSection != nil &&
                wideChapterFrames["ch-1"] != nil &&
                wideChapterFrames["ch-2"] != nil
        }
        let wideHero = try XCTUnwrap(widePaneFrames.heroCard)
        let wideChaptersHeader = try XCTUnwrap(widePaneFrames.chaptersSection)
        XCTAssertLessThan(wideHero.maxX, wideChaptersHeader.minX)
        let gridCh1 = try XCTUnwrap(wideChapterFrames["ch-1"])
        let gridCh2 = try XCTUnwrap(wideChapterFrames["ch-2"])
        XCTAssertEqual(
            gridCh1.minY,
            gridCh2.minY,
            accuracy: 4.0,
            "Wide iPad right pane (~655pt >= 522pt) must place chapter cards side-by-side (\(gridCh1) vs \(gridCh2))"
        )
        XCTAssertLessThan(gridCh1.maxX, gridCh2.minX)

        // 4. Narrow regular Split View (820x768 -> inspector 320pt, right pane ~499pt < 522pt) stays on single-column List
        var narrowChapterFrames: [String: CGRect] = [:]
        window.frame = CGRect(x: 0, y: 0, width: 820, height: 768)
        let narrowHost = UIHostingController(
            rootView: MangaDetailContentView(
                detail: UiStateSuccess(data: detail),
                selectedGroupId: "main",
                chapters: fourChapters,
                primaryReadTarget: readTarget,
                onNavigate: { _ in }
            )
            .environment(\.horizontalSizeClass, .regular)
            .onPreferenceChange(MangaChapterFramesPreferenceKey.self) { narrowChapterFrames = $0 }
        )
        window.rootViewController = narrowHost
        try await eventually(window: window) {
            narrowChapterFrames["ch-1"] != nil &&
                narrowChapterFrames["ch-2"] != nil &&
                self.descendants(narrowHost.view).contains { $0 is UICollectionView }
        }
        let listCh1 = try XCTUnwrap(narrowChapterFrames["ch-1"])
        let listCh2 = try XCTUnwrap(narrowChapterFrames["ch-2"])
        XCTAssertLessThanOrEqual(
            listCh1.maxY,
            listCh2.minY + 2.0,
            "Narrow regular right pane (~499pt < 522pt) must stack chapters vertically in List (\(listCh1) vs \(listCh2))"
        )
        XCTAssertEqual(listCh1.minX, listCh2.minX, accuracy: 4.0)
    }

    func testIOSMangaDetailInvalidDatesCenteredPillLayoutAndAccessibilityHeader() async throws {
        // 1. Out-of-range UiDateTime (displayDate == nil) must NOT emit a dangling middot in hero or chapter rows
        let invalidDate = KotlinInstant.companion.fromEpochMilliseconds(
            epochMilliseconds: -100_000_000_000_000
        ).toUi()
        XCTAssertNil(invalidDate.displayDate, "Fixture UiDateTime must have displayDate == nil")

        let mangaKey = MicroBlogKey(id: "manga-invalid-date", host: "manga.example")
        let accountType = AccountType.GuestPlugin(platformId: "manga-plat", host: "manga.example")
        let invalidDateDetail = UiMangaDetail(
            pluginId: "dev.example.manga",
            platformId: "manga-plat",
            mangaKey: mangaKey,
            accountType: accountType,
            title: "Out of Range Date",
            altTitles: [],
            cover: nil,
            author: nil,
            authors: [],
            artists: [],
            status: .ongoing,
            content: nil,
            url: nil,
            updatedAt: invalidDate,
            readingDirection: .rtl,
            tagGroups: [],
            chapterGroups: [],
            isBookmarked: false,
            bookmarkAction: ClickEventNoop.shared,
            actions: [],
            sourceLanguages: ["en"]
        )
        let heroText = try renderPDFText(
            IOSMangaHeroHeaderView(
                detail: invalidDateDetail,
                primaryReadTarget: nil,
                readChapterCount: 0,
                totalChapterCount: 1,
                onOpenCover: { _ in },
                onOpenProfile: { _, _ in },
                onOpenReader: { _, _ in }
            ),
            width: 390,
            height: 220
        )
        XCTAssertFalse(
            heroText.contains("·"),
            "Hero must not emit a dangling middot when updatedAt.displayDate == nil: \(heroText)"
        )

        let invalidDateChapter = UiMangaChapterItem(
            chapter: UiMangaChapter(
                id: "ch-invalid-date",
                title: "Chapter 1",
                subtitle: "Vol. 1",
                uploadedAt: invalidDate,
                locked: false,
                url: nil
            ),
            isRead: false,
            isCurrent: false,
            lastPageIndex: 0,
            pageCount: 0
        )
        let chapterText = try renderPDFText(
            IOSMangaChapterRowView(item: invalidDateChapter, index: 0, totalCount: 1, onClick: {}),
            width: 390,
            height: 120
        )
        XCTAssertFalse(
            chapterText.contains("·"),
            "Chapter row must not emit a dangling middot when uploadedAt.displayDate == nil: \(chapterText)"
        )

        // 2. StatusActionsView centered pill renders centered (not pinned to leading edge) for 1 and 4 actions,
        //    and narrow widths (248pt & 60pt) preserve minimum icon slot width (28pt) without overflowing bounds.maxX
        let fourActions: [ActionMenu] = [
            ActionMenu.Item(updateKey: "a1", icon: .like, text: nil, count: UiNumber(value: 1200), color: .contentColor, clickEvent: ClickEventNoop.shared, actionFamily: .like, enabled: true),
            ActionMenu.Item(updateKey: "a2", icon: .bookmark, text: nil, count: UiNumber(value: 842), color: .contentColor, clickEvent: ClickEventNoop.shared, actionFamily: .bookmark, enabled: true),
            ActionMenu.Item(updateKey: "a3", icon: .comment, text: nil, count: UiNumber(value: 96), color: .contentColor, clickEvent: ClickEventNoop.shared, actionFamily: .comment, enabled: true),
            ActionMenu.Item(updateKey: "a4", icon: .share, text: nil, count: UiNumber(value: 38), color: .contentColor, clickEvent: ClickEventNoop.shared, actionFamily: .share, enabled: true),
        ]

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let pillWindow = UIWindow(windowScene: scene)
        pillWindow.frame = CGRect(x: 0, y: 0, width: 390, height: 200)
        defer {
            pillWindow.isHidden = true
            pillWindow.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        struct PillBoundsKey: PreferenceKey {
            static let defaultValue: CGRect = .zero
            static func reduce(value: inout CGRect, nextValue: () -> CGRect) {
                let next = nextValue()
                if next != .zero { value = next }
            }
        }

        func measureHostedCenteredPill(actions: [ActionMenu]) async throws -> CGRect {
            var measured: CGRect = .zero
            let host = UIHostingController(
                rootView: VStack(alignment: .center) {
                    StatusActionsView(
                        data: actions,
                        useText: false,
                        applyPostActionLayout: false,
                        isDetail: true,
                        postKey: "centered-pill-\(actions.count)",
                        rowStyle: .centeredPill(spacing: 20)
                    )
                    .padding(.horizontal, 20)
                    .padding(.vertical, 8)
                    .background {
                        GeometryReader { proxy in
                            Color.clear.preference(key: PillBoundsKey.self, value: proxy.frame(in: .global))
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .onPreferenceChange(PillBoundsKey.self) { measured = $0 }
            )
            pillWindow.rootViewController = host
            pillWindow.makeKeyAndVisible()
            try await eventually(window: pillWindow) { measured.width > 10 }
            return measured
        }

        let singlePillFrame = try await measureHostedCenteredPill(actions: [fourActions[0]])
        XCTAssertLessThan(singlePillFrame.width, 180, "1-action centered pill must hug content: \(singlePillFrame)")
        XCTAssertEqual(
            singlePillFrame.midX,
            195,
            accuracy: 2.0,
            "1-action centered pill must be horizontally centered in 390pt container: \(singlePillFrame)"
        )
        XCTAssertGreaterThan(
            singlePillFrame.minX,
            100,
            "1-action centered pill must not pin to leading edge: \(singlePillFrame)"
        )

        let multiPillFrame = try await measureHostedCenteredPill(actions: fourActions)
        XCTAssertGreaterThan(
            multiPillFrame.width,
            singlePillFrame.width + 60,
            "4-action centered pill must expand beyond 1-action width: \(multiPillFrame) vs \(singlePillFrame)"
        )
        XCTAssertLessThanOrEqual(multiPillFrame.width, 390.5)
        XCTAssertEqual(
            multiPillFrame.midX,
            195,
            accuracy: 2.0,
            "4-action centered pill must be horizontally centered in 390pt container: \(multiPillFrame)"
        )
        XCTAssertGreaterThan(
            multiPillFrame.minX,
            10,
            "4-action centered pill must not pin to leading edge: \(multiPillFrame)"
        )

        let sizes248 = StatusActionCenteredPillLayout.resolvedFrames(
            in: CGRect(x: 0, y: 0, width: 248, height: 32),
            naturalSizes: Array(repeating: CGSize(width: 68, height: 28), count: 4),
            spacing: 20
        )
        XCTAssertEqual(sizes248.count, 4)
        let minIconSlot = StatusActionLayoutMetrics.iconWidth + StatusActionLayoutMetrics.padding * 2
        for frame in sizes248 {
            XCTAssertGreaterThanOrEqual(frame.width, minIconSlot, "Icon slot must not shrink below minimum (\(frame))")
            XCTAssertGreaterThanOrEqual(frame.minX, -0.5)
            XCTAssertLessThanOrEqual(frame.maxX, 248.5, "Pill item must not overflow narrow container (\(frame))")
        }
        let sizesExtreme = StatusActionCenteredPillLayout.resolvedFrames(
            in: CGRect(x: 0, y: 0, width: 60, height: 32),
            naturalSizes: Array(repeating: CGSize(width: 68, height: 28), count: 4),
            spacing: 20
        )
        for frame in sizesExtreme {
            XCTAssertGreaterThanOrEqual(frame.minX, -0.5)
            XCTAssertLessThanOrEqual(frame.maxX, 60.5, "Extreme narrow pill must not overflow bounds.maxX (\(frame))")
        }

        // 3. IOSMangaChaptersHeaderView stacks vertically at accessibility3 instead of crushing single-line HStack
        let ch = invalidDateChapter.chapter
        let headerGroups = [
            UiMangaChapterGroup(id: "g1", title: UiTextRaw(string: "Main Story Volume Collection"), chapters: [ch]),
            UiMangaChapterGroup(id: "g2", title: UiTextRaw(string: "Extras"), chapters: [ch]),
        ]
        let standardHeaderSize = UIHostingController(
            rootView: IOSMangaChaptersHeaderView(
                chapterGroups: headerGroups,
                selectedGroupId: "g1",
                chapterSortDescending: true,
                chapterCount: 128,
                onSelectGroup: { _ in },
                onToggleSort: {}
            )
            .environment(\.dynamicTypeSize, .large)
        ).sizeThatFits(in: CGSize(width: 375, height: 300))

        let a11yHeaderSize = UIHostingController(
            rootView: IOSMangaChaptersHeaderView(
                chapterGroups: headerGroups,
                selectedGroupId: "g1",
                chapterSortDescending: true,
                chapterCount: 128,
                onSelectGroup: { _ in },
                onToggleSort: {}
            )
            .environment(\.dynamicTypeSize, .accessibility3)
        ).sizeThatFits(in: CGSize(width: 375, height: 400))
        XCTAssertGreaterThan(
            a11yHeaderSize.height,
            standardHeaderSize.height + 24,
            "Accessibility Dynamic Type chapters header (\(a11yHeaderSize.height)) must stack vertically rather than squeezing into one HStack (\(standardHeaderSize.height))"
        )
    }

    func testIOSReaderChapterSheetMoreMenuAndSpreadPageActions() async throws {
        let ch1 = UiMangaChapter(id: "ch-1", title: "Chapter 1: Dawn", subtitle: "Vol. 1", uploadedAt: nil, locked: false, url: "https://manga.example/ch/1")
        let ch2 = UiMangaChapter(id: "ch-2", title: "Chapter 2: Horizon", subtitle: "Vol. 1", uploadedAt: nil, locked: false, url: "https://manga.example/ch/2")
        let ch3Locked = UiMangaChapter(id: "ch-3", title: "Chapter 3: VIP", subtitle: nil, uploadedAt: nil, locked: true, url: "https://manga.example/ch/3")

        let pages = makeSamplePages(count: 4)
        let spreadSlots: [any ReaderSlot] = [
            ReaderSlotDouble(leftPageIndex: 1, rightPageIndex: 0, primaryPageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 3, rightPageIndex: 2, primaryPageIndex: 2),
        ]
        let fakeState = FakeMangaReaderState(
            direction: .rtl,
            pages: pages,
            slots: spreadSlots
        )
        fakeState.chapterGroups = [
            UiMangaChapterGroup(id: "main", title: UiTextRaw(string: "Main Story"), chapters: [ch1, ch2, ch3Locked]),
            UiMangaChapterGroup(id: "extra", title: UiTextRaw(string: "Extras"), chapters: [ch1]),
        ]
        fakeState.selectedChapterGroupId = "main"
        fakeState.chapterSortDescending = true
        fakeState.chapterItems = [
            ReaderChapterItem(chapter: ch3Locked, isCurrent: false, isRead: false, lastPageIndex: 0),
            ReaderChapterItem(chapter: ch2, isCurrent: false, isRead: false, lastPageIndex: 0),
            ReaderChapterItem(chapter: ch1, isCurrent: true, isRead: true, lastPageIndex: 3),
        ]

        let controller = MangaReaderInteractionController()
        let hostModel = ReaderTestHostModel(state: fakeState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 800, height: 600)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        // 1. Streamlined topHudBar: chapters switcher + settings + overflow Menu (no loose download/safari buttons),
        //    while IOSMangaReaderShareButtonVisiblePreferenceKey reports true for Image/Gif and false for Ugoira.
        var shareVisibleForImage = false
        var savedPageIndices: [Int] = []
        var sharedPageIndices: [Int] = []
        let readerHost = UIHostingController(
            rootView: MangaReaderContentView(
                state: hostModel.snapshot,
                hudVisible: .constant(true),
                goBack: {},
                controller: controller,
                onSavePage: { _, _, pageIdx in savedPageIndices.append(pageIdx) },
                onSharePage: { _, _, pageIdx in sharedPageIndices.append(pageIdx) }
            )
            .onPreferenceChange(IOSMangaReaderShareButtonVisiblePreferenceKey.self) { shareVisibleForImage = $0 }
        )
        window.rootViewController = readerHost
        window.makeKeyAndVisible()

        try await eventually(window: window) {
            controller.isBound &&
                shareVisibleForImage &&
                self.visibleSubviews(ofType: UIButton.self, in: readerHost.view).contains(where: \.showsMenuAsPrimaryAction)
        }

        let topBarButtons = visibleSubviews(ofType: UIButton.self, in: readerHost.view).filter { button in
            button.convert(button.bounds, to: nil).minY <= 120
        }
        let looseNonMenuButtons = topBarButtons.filter { !$0.showsMenuAsPrimaryAction }
        XCTAssertTrue(
            looseNonMenuButtons.isEmpty,
            "Top HUD must not mount loose non-Menu UIButtons for safari/download: \(looseNonMenuButtons)"
        )
        let moreMenuButton = try XCTUnwrap(topBarButtons.first(where: \.showsMenuAsPrimaryAction))
        XCTAssertTrue(moreMenuButton.showsMenuAsPrimaryAction)
        if let menu = moreMenuButton.menu {
            let actionTitles = menu.children.compactMap { ($0 as? UIAction)?.title }
            if !actionTitles.isEmpty {
                XCTAssertTrue(actionTitles.contains { $0.contains("(P2)") }, "Expected left spread page action in Menu: \(actionTitles)")
                XCTAssertTrue(actionTitles.contains { $0.contains("(P1)") }, "Expected right spread page action in Menu: \(actionTitles)")
            }
        }
        let spreadTargets = MangaReaderContentView.resolveVisibleReadyPageTargets(state: hostModel.snapshot)
        XCTAssertEqual(spreadTargets.map(\.pageIndex), [1, 0])

        // Verify Home, End, PageDown, and PageUp keyboard shortcuts
        XCTAssertTrue(controller.handleKey(.end))
        XCTAssertEqual(fakeState.currentPageIndex, 3)
        XCTAssertTrue(controller.handleKey(.home))
        XCTAssertEqual(fakeState.currentPageIndex, 0)
        XCTAssertTrue(controller.handleKey(.pageDown))
        XCTAssertEqual(fakeState.currentSlotIndex, 1)
        XCTAssertTrue(controller.handleKey(.pageUp))
        XCTAssertEqual(fakeState.currentSlotIndex, 0)

        // Verify iOS overlay Escape/key priority without triggering UIKit modal sheet transition race
        var iosBackCount = 0
        let overlayController = MangaReaderInteractionController()
        @MainActor
        struct IOSOverlayCanvasHost: View {
            @Bindable var model: ReaderTestHostModel
            let controller: MangaReaderInteractionController
            let onBack: () -> Void
            var body: some View {
                MangaReaderCanvas(
                    state: model.snapshot,
                    hudVisible: true,
                    onToggleHud: {},
                    onBack: onBack,
                    isOverlayPresented: model.isOverlayPresented,
                    onDismissOverlay: {
                        guard model.isOverlayPresented else { return false }
                        model.isOverlayPresented = false
                        return true
                    },
                    controller: controller
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        window.rootViewController = UIHostingController(
            rootView: IOSOverlayCanvasHost(
                model: hostModel,
                controller: overlayController,
                onBack: { iosBackCount += 1 }
            )
        )
        try await eventually(window: window) { overlayController.isBound && overlayController.doubleTapZoomHandler != nil }
        overlayController.handleDoubleTap(at: CGPoint(x: 400, y: 300))
        try await eventually(window: window) { overlayController.zoomResetHandler != nil }
        hostModel.isOverlayPresented = true
        try await eventually(window: window) { overlayController.isOverlayPresented }
        XCTAssertFalse(overlayController.handleKey(.leftArrow))
        XCTAssertFalse(overlayController.handleKey(.end))
        XCTAssertEqual(fakeState.currentPageIndex, 0)
        XCTAssertTrue(overlayController.handleKey(.escape))
        try await eventually(window: window) { !hostModel.isOverlayPresented && !overlayController.isOverlayPresented }
        XCTAssertNotNil(overlayController.zoomResetHandler)
        XCTAssertEqual(iosBackCount, 0)
        XCTAssertTrue(overlayController.handleKey(.escape))
        try await eventually(window: window) { overlayController.zoomResetHandler == nil }
        XCTAssertEqual(iosBackCount, 0)
        XCTAssertTrue(overlayController.handleKey(.escape))
        XCTAssertEqual(iosBackCount, 1)

        // Verify real UIKit modal presentation & animated programmatic dismissal restores IOSReaderKeyCommandViewController.isFirstResponder,
        // and stacked modal/alert over open overlay (plus external modal when !isOverlayPresented) yields keyCommands == nil
        func findKeyCommandVC(in root: UIViewController?) -> IOSReaderKeyCommandViewController? {
            guard let root else { return nil }
            if let match = root as? IOSReaderKeyCommandViewController {
                return match
            }
            for child in root.children {
                if let match = findKeyCommandVC(in: child) {
                    return match
                }
            }
            return nil
        }

        final class ModalFocusTargetView: UIView {
            override var canBecomeFirstResponder: Bool { true }
        }

        final class FocusStealingModalViewController: UIViewController {
            let focusView = ModalFocusTargetView(frame: CGRect(x: 0, y: 0, width: 100, height: 44))
            override func viewDidLoad() {
                super.viewDidLoad()
                view.backgroundColor = .systemBackground
                view.addSubview(focusView)
            }
            override func viewDidAppear(_ animated: Bool) {
                super.viewDidAppear(animated)
                _ = focusView.becomeFirstResponder()
            }
        }

        let overlayRootVC = try XCTUnwrap(window.rootViewController)
        let keyCommandVC = try XCTUnwrap(findKeyCommandVC(in: overlayRootVC))
        try await eventually(window: window) {
            keyCommandVC.isFirstResponder && keyCommandVC.keyCommands?.count == 11
        }

        // Present modal sheet representing showChapters / showSettings while isOverlayPresented == true
        let modalSheetVC = FocusStealingModalViewController()
        modalSheetVC.modalPresentationStyle = .pageSheet
        hostModel.isOverlayPresented = true
        overlayRootVC.present(modalSheetVC, animated: false)
        try await eventually(window: window) {
            overlayController.isOverlayPresented &&
                keyCommandVC.presentedViewController === modalSheetVC &&
                modalSheetVC.focusView.isFirstResponder &&
                !keyCommandVC.isFirstResponder
        }
        XCTAssertEqual(keyCommandVC.keyCommands?.map(\.input), [UIKeyCommand.inputEscape])

        // Stacked modal/alert presented on top of open overlay must yield keyCommands == nil so system dismisses top alert first
        let stackedAlertVC = UIAlertController(title: "Locked Chapter", message: nil, preferredStyle: .alert)
        modalSheetVC.present(stackedAlertVC, animated: false)
        try await eventually(window: window) {
            modalSheetVC.presentedViewController === stackedAlertVC
        }
        XCTAssertNil(
            keyCommandVC.keyCommands,
            "Stacked modal/alert over open overlay must yield keyCommands == nil"
        )
        await withCheckedContinuation { continuation in
            stackedAlertVC.dismiss(animated: false) {
                continuation.resume()
            }
        }
        XCTAssertEqual(keyCommandVC.keyCommands?.map(\.input), [UIKeyCommand.inputEscape])

        // Programmatic overlay dismissal: flip isOverlayPresented = false synchronously BEFORE UIKit finishes animated dismissal
        hostModel.isOverlayPresented = false
        window.layoutIfNeeded()
        XCTAssertNotNil(
            keyCommandVC.presentedViewController,
            "UIKit modal is still presented when SwiftUI synchronously updates IOSReaderKeyCommandRepresentable"
        )
        XCTAssertFalse(
            keyCommandVC.isFirstResponder,
            "IOSReaderKeyCommandViewController must defer becomeFirstResponder until presentedViewController finishes dismissing"
        )
        modalSheetVC.dismiss(animated: true)
        try await eventually(window: window) {
            keyCommandVC.presentedViewController == nil &&
                keyCommandVC.isFirstResponder &&
                keyCommandVC.keyCommands?.count == 11
        }

        // Also verify fullScreen modal dismissal where UIKit detaches the underlying view until animated dismissal completes
        let fullScreenOverlayVC = FocusStealingModalViewController()
        fullScreenOverlayVC.modalPresentationStyle = .fullScreen
        hostModel.isOverlayPresented = true
        try await eventually(window: window) { overlayController.isOverlayPresented }
        overlayRootVC.present(fullScreenOverlayVC, animated: false)
        try await eventually(window: window) {
            keyCommandVC.presentedViewController === fullScreenOverlayVC &&
                !keyCommandVC.isFirstResponder
        }
        hostModel.isOverlayPresented = false
        fullScreenOverlayVC.dismiss(animated: true)
        try await eventually(window: window) {
            keyCommandVC.presentedViewController == nil &&
                !overlayController.isOverlayPresented &&
                keyCommandVC.isFirstResponder &&
                keyCommandVC.keyCommands?.count == 11
        }

        // External modal presented while !isOverlayPresented (e.g. UIActivityViewController, including on intermediate definesPresentationContext) yields keyCommands == nil
        let externalShareModalVC = FocusStealingModalViewController()
        externalShareModalVC.modalPresentationStyle = .pageSheet
        overlayRootVC.present(externalShareModalVC, animated: false)
        try await eventually(window: window) {
            keyCommandVC.presentedViewController === externalShareModalVC
        }
        XCTAssertNil(
            keyCommandVC.keyCommands,
            "External presented modal while !isOverlayPresented must yield keyCommands == nil"
        )
        await withCheckedContinuation { continuation in
            externalShareModalVC.dismiss(animated: false) {
                continuation.resume()
            }
        }
        try await eventually(window: window) { keyCommandVC.presentedViewController == nil }

        // Verify IOSMangaReaderShareButtonVisiblePreferenceKey still reports true for Gif and false for Ugoira
        let gifMedia = UiMediaGif(
            url: "https://manga.example/ch-1/p0.gif",
            previewUrl: "https://manga.example/ch-1/p0.gif",
            description: nil,
            height: 140,
            width: 100,
            customHeaders: nil,
            proxy: ProxyRef.Unbound.shared
        )
        let gifState = FakeMangaReaderState(
            direction: .rtl,
            pages: [
                ReaderPageState(
                    id: "gif-0",
                    index: 0,
                    status: PageMediaStatusReady(original: gifMedia, displayed: gifMedia),
                    aspectRatio: KotlinFloat(value: 0.71)
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)]
        )
        var shareVisibleForGif = false
        window.rootViewController = UIHostingController(
            rootView: MangaReaderContentView(
                state: gifState,
                hudVisible: .constant(true),
                goBack: {},
                onSharePage: { _, _, _ in }
            )
            .onPreferenceChange(IOSMangaReaderShareButtonVisiblePreferenceKey.self) { shareVisibleForGif = $0 }
        )
        try await eventually(window: window) { shareVisibleForGif }

        let ugoiraAccount = MicroBlogKey(id: "u1", host: "pixiv.net")
        let ugoiraMedia = UiMediaUgoira(
            statusKey: MicroBlogKey(id: "s1", host: "pixiv.net"),
            accountKey: ugoiraAccount,
            previewUrl: "https://manga.example/ch-1/p0.png",
            originalFrameUrl: nil,
            description: nil,
            height: 140,
            width: 100,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.companion.forAccount(accountKey: ugoiraAccount),
            sourceUrl: nil
        )
        let ugoiraState = FakeMangaReaderState(
            direction: .rtl,
            pages: [
                ReaderPageState(
                    id: "ugoira-0",
                    index: 0,
                    status: PageMediaStatusReady(original: ugoiraMedia, displayed: ugoiraMedia),
                    aspectRatio: KotlinFloat(value: 0.71)
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)]
        )
        var shareVisibleForUgoira = true
        window.rootViewController = UIHostingController(
            rootView: MangaReaderContentView(
                state: ugoiraState,
                hudVisible: .constant(true),
                goBack: {},
                onSharePage: { _, _, _ in }
            )
            .onPreferenceChange(IOSMangaReaderShareButtonVisiblePreferenceKey.self) { shareVisibleForUgoira = $0 }
        )
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(40))
        XCTAssertFalse(shareVisibleForUgoira)

        // 2. MangaReaderChapterListView renders chapters, toggles sort order, and selects unlocked chapter
        let descendingLabel = FlareAppleUILocalization.string("manga_detail_sort_descending", fallback: "Descending")
        let ascendingLabel = FlareAppleUILocalization.string("manga_detail_sort_ascending", fallback: "Ascending")
        let initialChapterPDF = try renderPDFText(
            MangaReaderChapterListView(state: hostModel.snapshot),
            width: 390,
            height: 520
        )
        XCTAssertTrue(initialChapterPDF.contains(descendingLabel), initialChapterPDF)
        XCTAssertTrue(initialChapterPDF.contains("Main Story"), initialChapterPDF)
        XCTAssertTrue(initialChapterPDF.contains("Extras"), initialChapterPDF)

        var chapterRowFrames: [String: CGRect] = [:]
        @MainActor
        struct ChapterListTestHost: View {
            @Bindable var model: ReaderTestHostModel
            let onFrames: ([String: CGRect]) -> Void

            var body: some View {
                MangaReaderChapterListView(state: model.snapshot)
                    .onPreferenceChange(MangaChapterFramesPreferenceKey.self, perform: onFrames)
            }
        }
        window.rootViewController = UIHostingController(
            rootView: ChapterListTestHost(model: hostModel) { chapterRowFrames = $0 }
        )
        try await eventually(window: window) {
            chapterRowFrames["ch-1"] != nil &&
                chapterRowFrames["ch-2"] != nil &&
                chapterRowFrames["ch-3"] != nil
        }
        XCTAssertLessThan(
            try XCTUnwrap(chapterRowFrames["ch-3"]).minY,
            try XCTUnwrap(chapterRowFrames["ch-1"]).minY,
            "Descending chapter list should place ch-3 above ch-1"
        )

        XCTAssertTrue(fakeState.chapterSortDescending)
        MangaReaderChapterListView.handleToggleSort(state: hostModel.snapshot)
        XCTAssertFalse(fakeState.chapterSortDescending)
        XCTAssertEqual(fakeState.toggleChapterSortCount, 1)

        try await eventually(window: window) {
            guard let ch1Rect = chapterRowFrames["ch-1"],
                  let ch3Rect = chapterRowFrames["ch-3"] else { return false }
            return ch1Rect.minY < ch3Rect.minY
        }

        let ascendingChapterPDF = try renderPDFText(
            MangaReaderChapterListView(state: hostModel.snapshot),
            width: 390,
            height: 520
        )
        XCTAssertTrue(ascendingChapterPDF.contains(ascendingLabel), ascendingChapterPDF)

        var dismissedChapterSheet = false
        let lockedPrompt = MangaReaderChapterListView.handleChapterTap(
            ReaderChapterItem(chapter: ch3Locked, isCurrent: false, isRead: false, lastPageIndex: 0),
            state: hostModel.snapshot,
            onDismiss: { dismissedChapterSheet = true }
        )
        XCTAssertEqual(lockedPrompt?.id, "ch-3")
        XCTAssertNil(fakeState.selectedChapterId)
        XCTAssertFalse(dismissedChapterSheet)

        let unlockedPrompt = MangaReaderChapterListView.handleChapterTap(
            ReaderChapterItem(chapter: ch2, isCurrent: false, isRead: false, lastPageIndex: 0),
            state: hostModel.snapshot,
            onDismiss: { dismissedChapterSheet = true }
        )
        XCTAssertNil(unlockedPrompt)
        XCTAssertEqual(fakeState.selectedChapterId, "ch-2")
        XCTAssertTrue(dismissedChapterSheet)
        _ = (savedPageIndices, sharedPageIndices)
    }

    func testIOSReaderChapterProgressAndNonPrimaryTranslationErrorResolution() throws {
        let ch1 = UiMangaChapter(id: "ch-1", title: "Chapter 1: Start", subtitle: "20p", uploadedAt: nil, locked: false, url: nil)
        let ch2 = UiMangaChapter(id: "ch-2", title: "Chapter 2: Resume", subtitle: "24p", uploadedAt: nil, locked: false, url: nil)
        let ch3 = UiMangaChapter(id: "ch-3", title: "Chapter 3: Finished", subtitle: "28p", uploadedAt: nil, locked: false, url: nil)

        let pages = makeSamplePages(count: 4)
        let spreadSlots: [any ReaderSlot] = [
            ReaderSlotDouble(leftPageIndex: 1, rightPageIndex: 0, primaryPageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 3, rightPageIndex: 2, primaryPageIndex: 2),
        ]
        let fakeTranslation = StatefulIOSImageTranslationState()
        let fakeState = FakeMangaReaderState(
            direction: .rtl,
            pages: pages,
            slots: spreadSlots,
            imageTranslation: fakeTranslation
        )
        fakeState.chapterItems = [
            ReaderChapterItem(chapter: ch1, isCurrent: true, isRead: false, lastPageIndex: 0),
            ReaderChapterItem(chapter: ch2, isCurrent: false, isRead: false, lastPageIndex: 5),
            ReaderChapterItem(chapter: ch3, isCurrent: false, isRead: true, lastPageIndex: 11),
        ]

        let chapterListPDF = try renderPDFText(
            VStack(alignment: .leading, spacing: 4) {
                MangaReaderChapterListView(state: fakeState).chapterRows
            },
            width: 390,
            height: 480
        )
        let expectedResumeLabel = FlareAppleUILocalization.string(
            "manga_reader_page_number",
            fallback: "Page %lld",
            arguments: [Int64(6)]
        )
        let unexpectedZeroPageLabel = FlareAppleUILocalization.string(
            "manga_reader_page_number",
            fallback: "Page %lld",
            arguments: [Int64(1)]
        )
        let unexpectedReadPageLabel = FlareAppleUILocalization.string(
            "manga_reader_page_number",
            fallback: "Page %lld",
            arguments: [Int64(12)]
        )
        let normalizedChapterPDF = chapterListPDF
            .replacingOccurrences(of: "\u{2EDA}", with: "\u{9875}")
            .replacingOccurrences(of: "\u{2FB4}", with: "\u{9801}")
            .precomposedStringWithCompatibilityMapping
        XCTAssertTrue(
            normalizedChapterPDF.contains(expectedResumeLabel.precomposedStringWithCompatibilityMapping),
            chapterListPDF
        )
        XCTAssertFalse(
            normalizedChapterPDF.contains(unexpectedZeroPageLabel.precomposedStringWithCompatibilityMapping),
            chapterListPDF
        )
        XCTAssertFalse(
            normalizedChapterPDF.contains(unexpectedReadPageLabel.precomposedStringWithCompatibilityMapping),
            chapterListPDF
        )

        let page0Original = try XCTUnwrap((pages[0].status as? PageMediaStatusReady)?.original)
        let page1Original = try XCTUnwrap((pages[1].status as? PageMediaStatusReady)?.original)
        let page3Original = try XCTUnwrap((pages[3].status as? PageMediaStatusReady)?.original)

        // Default fallback returns currentReadyPage (page 0)
        XCTAssertEqual(
            MangaReaderContentView.resolveActiveTranslationErrorMedia(state: fakeState)?.url,
            page0Original.url
        )

        // Secondary spread page (page 1) translation error resolves to page 1 while currentPageIndex == 0
        fakeTranslation.itemsByURL[page1Original.url] = ImageTranslationItem(
            loading: false,
            translated: nil,
            showingTranslated: false,
            error: .authentication,
            previous: nil,
            previousWasShown: false,
            errorDetails: "ios-spread-secondary-error",
            errorDetailsVisible: false
        )
        XCTAssertEqual(
            MangaReaderContentView.resolveActiveTranslationErrorMedia(state: fakeState)?.url,
            page1Original.url
        )

        // Viewing error details (error == nil, errorDetailsVisible == true) keeps page 1 bound
        fakeTranslation.setErrorDetailsVisible(media: page1Original, visible: true)
        XCTAssertEqual(
            MangaReaderContentView.resolveActiveTranslationErrorMedia(state: fakeState)?.url,
            page1Original.url
        )
        fakeTranslation.setErrorDetailsVisible(media: page1Original, visible: false)

        // Scrolled Webtoon off-primary page (page 3 while currentPageIndex == 0) also resolves to page 3
        fakeState.setDirection(direction: .webtoon)
        fakeTranslation.itemsByURL[page3Original.url] = ImageTranslationItem(
            loading: false,
            translated: nil,
            showingTranslated: false,
            error: .network,
            previous: nil,
            previousWasShown: false,
            errorDetails: nil,
            errorDetailsVisible: false
        )
        XCTAssertEqual(
            MangaReaderContentView.resolveActiveTranslationErrorMedia(state: fakeState)?.url,
            page3Original.url
        )
        fakeTranslation.clearError(media: page3Original)
        XCTAssertEqual(
            MangaReaderContentView.resolveActiveTranslationErrorMedia(state: fakeState)?.url,
            page0Original.url
        )
    }

    func testIOSMangaReaderSettingsSheetVisualDirectionsAdaptiveHeightAndWideToggles() async throws {
        let pages = makeSamplePages(count: 4)
        let spreadSlots: [any ReaderSlot] = [
            ReaderSlotDouble(leftPageIndex: 1, rightPageIndex: 0, primaryPageIndex: 0),
            ReaderSlotDouble(leftPageIndex: 3, rightPageIndex: 2, primaryPageIndex: 2),
        ]
        let narrowState = FakeMangaReaderState(direction: .rtl, pages: pages, slots: spreadSlots)
        let widePagedState = FakeMangaReaderState(direction: .rtl, pages: pages, slots: spreadSlots)
        widePagedState.setDoublePageSpread(enabled: true)
        let wideWebtoonState = FakeMangaReaderState(direction: .webtoon, pages: pages, slots: spreadSlots)

        XCTAssertEqual(IOSMangaReaderSettingsSheet.clampedDetentHeight(measured: 0, isWideViewport: false), 230)
        XCTAssertEqual(IOSMangaReaderSettingsSheet.clampedDetentHeight(measured: 0, isWideViewport: true), 340)
        XCTAssertEqual(IOSMangaReaderSettingsSheet.clampedDetentHeight(measured: 50, isWideViewport: false), 200)
        XCTAssertEqual(IOSMangaReaderSettingsSheet.clampedDetentHeight(measured: 900, isWideViewport: true), 480)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        // 1. Narrow viewport: 0 UISwitches and compact detent height (< 280)
        var narrowMeasuredHeight: CGFloat = 0
        let narrowHost = UIHostingController(
            rootView: IOSMangaReaderSettingsSheet(
                state: narrowState,
                isWideViewport: false,
                showsCloseButton: true,
                onDismiss: {},
                onMeasuredHeightChange: { narrowMeasuredHeight = $0 }
            )
        )
        window.rootViewController = narrowHost
        window.makeKeyAndVisible()
        try await eventually(window: window) { narrowMeasuredHeight > 0 }
        try await Task.sleep(for: .milliseconds(30))
        XCTAssertEqual(
            countSubviews(ofType: UISwitch.self, in: narrowHost.view),
            0,
            "Narrow viewport must hide wide-screen spread/webtoon toggles"
        )
        let narrowDetentHeight = IOSMangaReaderSettingsSheet.clampedDetentHeight(
            measured: narrowMeasuredHeight,
            isWideViewport: false
        )
        XCTAssertLessThan(
            narrowDetentHeight,
            280,
            "Expected compact detent height (< 280) on narrow viewport, got \(narrowDetentHeight)"
        )

        // 2. Wide paged viewport with doublePageSpread == true: 2 UISwitches and taller than narrow
        var widePagedMeasuredHeight: CGFloat = 0
        let widePagedHost = UIHostingController(
            rootView: IOSMangaReaderSettingsSheet(
                state: widePagedState,
                isWideViewport: true,
                showsCloseButton: true,
                onDismiss: {},
                onMeasuredHeightChange: { widePagedMeasuredHeight = $0 }
            )
        )
        window.rootViewController = widePagedHost
        try await eventually(window: window) {
            widePagedMeasuredHeight > 0 &&
                self.countSubviews(ofType: UISwitch.self, in: widePagedHost.view) == 2
        }
        let widePagedDetentHeight = IOSMangaReaderSettingsSheet.clampedDetentHeight(
            measured: widePagedMeasuredHeight,
            isWideViewport: true
        )
        XCTAssertGreaterThan(
            widePagedDetentHeight,
            narrowDetentHeight,
            "Wide paged settings (\(widePagedDetentHeight)) must be taller than narrow settings (\(narrowDetentHeight))"
        )

        // 3. Wide webtoon viewport: 1 UISwitch
        let wideWebtoonHost = UIHostingController(
            rootView: IOSMangaReaderSettingsSheet(
                state: wideWebtoonState,
                isWideViewport: true,
                showsCloseButton: false,
                onDismiss: {}
            )
        )
        window.rootViewController = wideWebtoonHost
        try await eventually(window: window) {
            self.countSubviews(ofType: UISwitch.self, in: wideWebtoonHost.view) == 1
        }

        // 4. Localized labels for rtl, ltr, and webtoon appear in rendered PDF text
        let renderedPDF = try renderPDFText(
            IOSMangaReaderSettingsSheet(
                state: widePagedState,
                isWideViewport: true,
                showsCloseButton: true,
                onDismiss: {}
            ).settingsContent,
            width: 390,
            height: 400
        )
        XCTAssertTrue(renderedPDF.contains(MangaReadingDirection.rtl.localizedLabel), renderedPDF)
        XCTAssertTrue(renderedPDF.contains(MangaReadingDirection.ltr.localizedLabel), renderedPDF)
        XCTAssertTrue(renderedPDF.contains(MangaReadingDirection.webtoon.localizedLabel), renderedPDF)

        // 5. Accessibility Dynamic Type stacks the 3 direction cards vertically instead of cramming 3 columns
        var accessibilityMeasuredHeight: CGFloat = 0
        let accessibilityHost = UIHostingController(
            rootView: IOSMangaReaderSettingsSheet(
                state: narrowState,
                isWideViewport: false,
                showsCloseButton: true,
                onDismiss: {},
                onMeasuredHeightChange: { accessibilityMeasuredHeight = $0 }
            )
            .environment(\.dynamicTypeSize, .accessibility3)
        )
        window.rootViewController = accessibilityHost
        try await eventually(window: window) { accessibilityMeasuredHeight > narrowMeasuredHeight + 60 }

        // 6. Verify backward-compatible compactSpacing & onScrubbingChanged parameters on MangaReaderScrubberView
        let scrubberHost = UIHostingController(
            rootView: MangaReaderScrubberView(
                pageCount: 10,
                currentPageIndex: 2,
                isRtl: false,
                compactSpacing: true,
                onScrubbingChanged: { _, _ in },
                onPageSelected: { _ in }
            )
        )
        window.rootViewController = scrubberHost
        window.layoutIfNeeded()
    }

    func testIOSMangaReaderChapterListSheetInsetGroupedRowsGroupMenuSortAndLockedAlert() async throws {
        let ch0Read = UiMangaChapter(id: "ch-0", title: "Chapter 0: Prologue", subtitle: "12p", uploadedAt: nil, locked: false, url: nil)
        let ch1Current = UiMangaChapter(id: "ch-1", title: "Chapter 1: Start", subtitle: "20p", uploadedAt: nil, locked: false, url: nil)
        let ch2Resume = UiMangaChapter(id: "ch-2", title: "Chapter 2: Resume", subtitle: "24p", uploadedAt: nil, locked: false, url: nil)
        let ch3Locked = UiMangaChapter(id: "ch-3", title: "Chapter 3: VIP", subtitle: "28p", uploadedAt: nil, locked: true, url: "https://manga.example/ch/3")

        let pages = makeSamplePages(count: 4)
        let slots: [any ReaderSlot] = (0..<4).map { ReaderSlotSingle(pageIndex: Int32($0)) }
        let fakeState = FakeMangaReaderState(direction: .rtl, pages: pages, slots: slots)
        fakeState.activeChapterId = "ch-1"
        fakeState.chapterGroups = [
            UiMangaChapterGroup(id: "main", title: UiTextRaw(string: "Main Story"), chapters: [ch0Read, ch1Current, ch2Resume, ch3Locked]),
            UiMangaChapterGroup(id: "extras", title: UiTextRaw(string: "Extras"), chapters: [ch0Read]),
        ]
        fakeState.selectedChapterGroupId = "main"
        fakeState.chapterSortDescending = true
        fakeState.chapterItems = [
            ReaderChapterItem(chapter: ch3Locked, isCurrent: false, isRead: false, lastPageIndex: 0),
            ReaderChapterItem(chapter: ch2Resume, isCurrent: false, isRead: false, lastPageIndex: 5),
            ReaderChapterItem(chapter: ch1Current, isCurrent: true, isRead: false, lastPageIndex: 0),
            ReaderChapterItem(chapter: ch0Read, isCurrent: false, isRead: true, lastPageIndex: 11),
        ]

        let controller = MangaReaderInteractionController()
        let hostModel = ReaderTestHostModel(state: fakeState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        var chapterRowFrames: [String: CGRect] = [:]
        @MainActor
        struct IOSChapterListTestHost: View {
            @Bindable var model: ReaderTestHostModel
            let onFrames: ([String: CGRect]) -> Void

            var body: some View {
                IOSMangaReaderChapterListSheet(
                    state: model.snapshot,
                    showsCloseButton: true,
                    onDismiss: {}
                )
                .onPreferenceChange(MangaChapterFramesPreferenceKey.self, perform: onFrames)
            }
        }

        let hostController = UIHostingController(
            rootView: IOSChapterListTestHost(model: hostModel) { chapterRowFrames = $0 }
        )
        window.rootViewController = hostController
        window.makeKeyAndVisible()

        try await eventually(window: window) {
            chapterRowFrames["ch-1"] != nil &&
                chapterRowFrames["ch-2"] != nil &&
                chapterRowFrames["ch-3"] != nil &&
                chapterRowFrames["ch-0"] != nil
        }

        // 1. Descending order places ch-3 above ch-1
        XCTAssertLessThan(
            try XCTUnwrap(chapterRowFrames["ch-3"]).minY,
            try XCTUnwrap(chapterRowFrames["ch-1"]).minY,
            "Descending chapter list should place ch-3 above ch-1"
        )

        // 2. Group switcher uses a Menu-backed UIButton (showsMenuAsPrimaryAction == true) when chapterGroups.count > 1
        let menuButtons = visibleSubviews(ofType: UIButton.self, in: hostController.view).filter {
            $0.showsMenuAsPrimaryAction
        }
        XCTAssertFalse(
            menuButtons.isEmpty,
            "Expected a Menu-backed UIButton (showsMenuAsPrimaryAction == true) for chapter groups switcher"
        )

        // 3. Sort toggle flips order so ch-1 sits above ch-3
        XCTAssertTrue(fakeState.chapterSortDescending)
        IOSMangaReaderChapterListSheet.handleToggleSort(state: hostModel.snapshot)
        XCTAssertFalse(fakeState.chapterSortDescending)
        XCTAssertEqual(fakeState.toggleChapterSortCount, 1)

        try await eventually(window: window) {
            guard let ch1Rect = chapterRowFrames["ch-1"],
                  let ch3Rect = chapterRowFrames["ch-3"] else { return false }
            return ch1Rect.minY < ch3Rect.minY
        }

        // 4. Resume page label renders "Page 6" for unread partially-read chapter, omits "Page 1" and "Page 12"
        let chapterListPDF = try renderPDFText(
            VStack(spacing: 0) {
                IOSMangaReaderChapterListSheet(
                    state: hostModel.snapshot,
                    showsCloseButton: true,
                    onDismiss: {}
                ).chapterRows
            },
            width: 390,
            height: 520
        )
        let expectedResumeLabel = FlareAppleUILocalization.string(
            "manga_reader_page_number",
            fallback: "Page %lld",
            arguments: [Int64(6)]
        )
        let unexpectedZeroPageLabel = FlareAppleUILocalization.string(
            "manga_reader_page_number",
            fallback: "Page %lld",
            arguments: [Int64(1)]
        )
        let unexpectedReadPageLabel = FlareAppleUILocalization.string(
            "manga_reader_page_number",
            fallback: "Page %lld",
            arguments: [Int64(12)]
        )
        let normalizedChapterPDF = chapterListPDF
            .replacingOccurrences(of: "\u{2EDA}", with: "\u{9875}")
            .replacingOccurrences(of: "\u{2FB4}", with: "\u{9801}")
            .precomposedStringWithCompatibilityMapping
        XCTAssertTrue(
            normalizedChapterPDF.contains(expectedResumeLabel.precomposedStringWithCompatibilityMapping),
            chapterListPDF
        )
        XCTAssertFalse(
            normalizedChapterPDF.contains(unexpectedZeroPageLabel.precomposedStringWithCompatibilityMapping),
            chapterListPDF
        )
        XCTAssertFalse(
            normalizedChapterPDF.contains(unexpectedReadPageLabel.precomposedStringWithCompatibilityMapping),
            chapterListPDF
        )

        // 5. handleChapterTap returns locked chapter without dismissing; unlocked selects + dismisses
        var dismissed = false
        let lockedPrompt = IOSMangaReaderChapterListSheet.handleChapterTap(
            ReaderChapterItem(chapter: ch3Locked, isCurrent: false, isRead: false, lastPageIndex: 0),
            state: hostModel.snapshot,
            onDismiss: { dismissed = true }
        )
        XCTAssertEqual(lockedPrompt?.id, "ch-3")
        XCTAssertNil(fakeState.selectedChapterId)
        XCTAssertFalse(dismissed)

        let unlockedPrompt = IOSMangaReaderChapterListSheet.handleChapterTap(
            ReaderChapterItem(chapter: ch2Resume, isCurrent: false, isRead: false, lastPageIndex: 5),
            state: hostModel.snapshot,
            onDismiss: { dismissed = true }
        )
        XCTAssertNil(unlockedPrompt)
        XCTAssertEqual(fakeState.selectedChapterId, "ch-2")
        XCTAssertTrue(dismissed)

        // 6. VoiceOver status distinguishes current, read, locked, and unread chapters cleanly
        let currentStatus = IOSMangaReaderChapterListSheet.chapterRowAccessibilityStatus(
            item: ReaderChapterItem(chapter: ch1Current, isCurrent: true, isRead: false, lastPageIndex: 0),
            isCurrent: true
        )
        let readStatus = IOSMangaReaderChapterListSheet.chapterRowAccessibilityStatus(
            item: ReaderChapterItem(chapter: ch0Read, isCurrent: false, isRead: true, lastPageIndex: 11),
            isCurrent: false
        )
        let lockedStatus = IOSMangaReaderChapterListSheet.chapterRowAccessibilityStatus(
            item: ReaderChapterItem(chapter: ch3Locked, isCurrent: false, isRead: false, lastPageIndex: 0),
            isCurrent: false
        )
        let unreadStatus = IOSMangaReaderChapterListSheet.chapterRowAccessibilityStatus(
            item: ReaderChapterItem(chapter: ch2Resume, isCurrent: false, isRead: false, lastPageIndex: 5),
            isCurrent: false
        )
        XCTAssertNotNil(currentStatus)
        XCTAssertNotNil(readStatus)
        XCTAssertNotNil(lockedStatus)
        XCTAssertNil(unreadStatus)
        XCTAssertEqual(Set([currentStatus, readStatus, lockedStatus].compactMap { $0 }).count, 3)

        // 7. Compact 375 pt width with a long group name keeps groupMenu constrained without overlapping trailing toolbar buttons
        fakeState.chapterGroups = [
            UiMangaChapterGroup(id: "main", title: UiTextRaw(string: "Very Long Chapter Group Name That Must Not Crowd Toolbar"), chapters: [ch0Read, ch1Current]),
            UiMangaChapterGroup(id: "extras", title: UiTextRaw(string: "Extras"), chapters: [ch0Read]),
        ]
        window.frame = CGRect(x: 0, y: 0, width: 375, height: 600)
        let compactToolbarHost = UIHostingController(
            rootView: IOSMangaReaderChapterListSheet(
                state: fakeState,
                showsCloseButton: true,
                onDismiss: {}
            )
        )
        window.rootViewController = compactToolbarHost
        window.layoutIfNeeded()
        try await eventually(window: window) {
            self.visibleSubviews(ofType: UIButton.self, in: compactToolbarHost.view).contains {
                $0.showsMenuAsPrimaryAction && $0.bounds.width > 0
            }
        }
        let compactButtons = visibleSubviews(ofType: UIButton.self, in: compactToolbarHost.view).filter {
            $0.convert($0.bounds, to: window).minY < 100
        }
        let compactMenuButton = try XCTUnwrap(compactButtons.first(where: \.showsMenuAsPrimaryAction))
        let compactMenuFrame = compactMenuButton.convert(compactMenuButton.bounds, to: window)
        XCTAssertLessThanOrEqual(
            compactMenuFrame.width,
            148,
            "Long group name must truncate instead of crowding compact toolbar: \(compactMenuFrame)"
        )
        let trailingButtons = compactButtons.filter { !$0.showsMenuAsPrimaryAction }
        if let trailingMinX = trailingButtons.map({ $0.convert($0.bounds, to: window).minX }).min() {
            XCTAssertLessThan(
                compactMenuFrame.maxX,
                trailingMinX,
                "Constrained groupMenu (\(compactMenuFrame)) must not overlap trailing toolbar buttons (\(trailingMinX))"
            )
        }

        // 8. At Accessibility Dynamic Type (.accessibility3), chapter rows stack metadata segments and expand cleanly
        let validUploadedAt = KotlinInstant.companion.fromEpochMilliseconds(
            epochMilliseconds: 1_700_000_000_000
        ).toUi()
        XCTAssertNotNil(validUploadedAt.displayDate)
        let richChapter = UiMangaChapter(
            id: "ch-rich",
            title: "Chapter 42: Extended Accessibility Title",
            subtitle: "Volume 5 Special Edition Subtitle",
            uploadedAt: validUploadedAt,
            locked: false,
            url: nil
        )
        let richState = FakeMangaReaderState(direction: .rtl, pages: pages, slots: slots)
        richState.chapterItems = [
            ReaderChapterItem(chapter: richChapter, isCurrent: false, isRead: false, lastPageIndex: 5)
        ]

        @MainActor
        struct ChapterRowSizingHost: View {
            let state: any MangaReaderPresenterState
            let dynamicTypeSize: DynamicTypeSize
            let onFrames: ([String: CGRect]) -> Void

            var body: some View {
                VStack(spacing: 0) {
                    IOSMangaReaderChapterListSheet(
                        state: state,
                        showsCloseButton: false,
                        onDismiss: {}
                    ).chapterRows
                }
                .environment(\.dynamicTypeSize, dynamicTypeSize)
                .onPreferenceChange(MangaChapterFramesPreferenceKey.self, perform: onFrames)
            }
        }

        var largeRowFrames: [String: CGRect] = [:]
        window.frame = CGRect(x: 0, y: 0, width: 375, height: 800)
        window.rootViewController = UIHostingController(
            rootView: ChapterRowSizingHost(state: richState, dynamicTypeSize: .large) {
                largeRowFrames = $0
            }
        )
        window.layoutIfNeeded()
        try await eventually(window: window) { largeRowFrames["ch-rich"] != nil }
        let largeRowHeight = try XCTUnwrap(largeRowFrames["ch-rich"]).height

        var ax3RowFrames: [String: CGRect] = [:]
        window.rootViewController = UIHostingController(
            rootView: ChapterRowSizingHost(state: richState, dynamicTypeSize: .accessibility3) {
                ax3RowFrames = $0
            }
        )
        window.layoutIfNeeded()
        try await eventually(window: window) { ax3RowFrames["ch-rich"] != nil }
        let ax3RowHeight = try XCTUnwrap(ax3RowFrames["ch-rich"]).height

        XCTAssertGreaterThan(
            ax3RowHeight,
            largeRowHeight + 60,
            "Chapter row should expand vertically at .accessibility3 to stack metadata (large=\(largeRowHeight), ax3=\(ax3RowHeight))"
        )
    }

    func testIOSReaderBottomScrubberCapsuleAndWideViewportBounds() async throws {
        // Inline chapter jump buttons require non-AX Dynamic Type and capsule width >= 244pt (preserves standard 393pt iPhone 253pt capsule).
        XCTAssertFalse(IOSMangaReaderBottomDock.showsInlineChapterJumpButtons(capsuleWidth: 0, isAccessibilitySize: false))
        XCTAssertFalse(IOSMangaReaderBottomDock.showsInlineChapterJumpButtons(capsuleWidth: 235, isAccessibilitySize: false))
        XCTAssertTrue(IOSMangaReaderBottomDock.showsInlineChapterJumpButtons(capsuleWidth: 244, isAccessibilitySize: false))
        XCTAssertTrue(IOSMangaReaderBottomDock.showsInlineChapterJumpButtons(capsuleWidth: 253, isAccessibilitySize: false))
        XCTAssertFalse(IOSMangaReaderBottomDock.showsInlineChapterJumpButtons(capsuleWidth: 532, isAccessibilitySize: true))

        let pages = makeSamplePages(count: 20)
        let doubleSpreadState = FakeMangaReaderState(
            direction: .rtl,
            pages: pages,
            slots: [ReaderSlotDouble(leftPageIndex: 1, rightPageIndex: 0, primaryPageIndex: 0)]
        )
        XCTAssertEqual(
            IOSMangaReaderBottomDock.pageCalloutPercent(state: doubleSpreadState, isScrubbing: false, scrubbingPageIndex: 0),
            10
        )
        XCTAssertEqual(
            IOSMangaReaderBottomDock.pageCalloutPercent(state: doubleSpreadState, isScrubbing: true, scrubbingPageIndex: 0),
            5
        )
        let slots: [any ReaderSlot] = pages.indices.map { ReaderSlotSingle(pageIndex: Int32($0)) }
        let fakeState = FakeMangaReaderState(
            direction: .rtl,
            pages: pages,
            slots: slots,
            previousBoundary: ChapterBoundaryUnlocked(
                chapter: UiMangaChapter(id: "ch-prev", title: "Prev", subtitle: nil, uploadedAt: nil, locked: false, url: nil),
                startFromEnd: true
            ),
            nextBoundary: ChapterBoundaryUnlocked(
                chapter: UiMangaChapter(id: "ch-next", title: "Next", subtitle: nil, uploadedAt: nil, locked: false, url: nil),
                startFromEnd: false
            )
        )
        fakeState.mangaTitle = "Wide Viewport Manga Title"
        fakeState.chapterTitle = "Chapter 12"
        fakeState.goToPage(pageIndex: 5)
        let controller = MangaReaderInteractionController()
        let hostModel = ReaderTestHostModel(state: fakeState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: ReaderTestHostView(model: hostModel))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        func assertScrubberLayout(size: CGSize) async throws {
            hostModel.scrubberLeadingLabelFrame = nil
            hostModel.scrubberTrailingLabelFrame = nil
            hostModel.chromeFrames = IOSMangaReaderChromeFrames()
            window.frame = CGRect(origin: .zero, size: size)
            window.layoutIfNeeded()

            let safeRect = window.bounds.inset(by: window.safeAreaInsets)
            let expectedDockWidth = min(safeRect.width - 32, 640)
            let expectedDockMinX = safeRect.minX + (safeRect.width - expectedDockWidth) / 2
            let expectedDockMaxX = expectedDockMinX + expectedDockWidth

            try await eventually(window: window) {
                guard let dock = hostModel.chromeFrames.dock,
                      let chapters = hostModel.chromeFrames.chaptersButton,
                      let settings = hostModel.chromeFrames.settingsButton,
                      hostModel.chromeFrames.edgeScrims != nil,
                      hostModel.chromeFrames.scrubberCapsule != nil,
                      hostModel.scrubberLeadingLabelFrame != nil,
                      hostModel.scrubberTrailingLabelFrame != nil,
                      !self.visibleSubviews(ofType: UISlider.self, in: window).isEmpty
                else {
                    return false
                }
                return abs(dock.width - expectedDockWidth) <= 2.0 &&
                    abs(chapters.minX - expectedDockMinX) <= 2.0 &&
                    abs(settings.maxX - expectedDockMaxX) <= 2.0
            }
            window.layoutIfNeeded()

            let scrimsFrame = try XCTUnwrap(hostModel.chromeFrames.edgeScrims)
            XCTAssertEqual(scrimsFrame.width, window.bounds.width, accuracy: 1.0)
            XCTAssertEqual(scrimsFrame.height, window.bounds.height, accuracy: 1.0)

            let slider: UISlider = try XCTUnwrap(visibleSubviews(ofType: UISlider.self, in: window).first)
            let sliderFrame = slider.convert(slider.bounds, to: window)
            let leadingFrame: CGRect = try XCTUnwrap(hostModel.scrubberLeadingLabelFrame)
            let trailingFrame: CGRect = try XCTUnwrap(hostModel.scrubberTrailingLabelFrame)
            let dockFrame = try XCTUnwrap(hostModel.chromeFrames.dock)
            let chaptersFrame = try XCTUnwrap(hostModel.chromeFrames.chaptersButton)
            let settingsFrame = try XCTUnwrap(hostModel.chromeFrames.settingsButton)
            let scrubberCapsuleFrame = try XCTUnwrap(hostModel.chromeFrames.scrubberCapsule)

            XCTAssertGreaterThan(
                sliderFrame.width,
                100,
                "size=\(size) safe=\(safeRect) dock=\(dockFrame) capsule=\(scrubberCapsuleFrame) chapters=\(chaptersFrame) settings=\(settingsFrame) leading=\(leadingFrame) trailing=\(trailingFrame) slider=\(sliderFrame) sliderSub=\(slider.subviews.map { $0.frame })"
            )
            XCTAssertLessThan(abs(leadingFrame.midY - sliderFrame.midY), 10)
            XCTAssertLessThan(abs(trailingFrame.midY - sliderFrame.midY), 10)

            // Dock container is centered with width min(safeRect.width - 32, 640) within 16pt safe-area horizontal insets.
            XCTAssertEqual(dockFrame.width, expectedDockWidth, accuracy: 2.0)
            XCTAssertEqual(dockFrame.midX, safeRect.midX, accuracy: 2.0)
            XCTAssertGreaterThanOrEqual(dockFrame.minX, safeRect.minX + 16 - 1.0)
            XCTAssertLessThanOrEqual(dockFrame.maxX, safeRect.maxX - 16 + 1.0)

            // Chapters and Settings circular dock buttons sit at the leading/trailing edges of the centered <=640pt dock.
            XCTAssertGreaterThanOrEqual(chaptersFrame.width, 44 - 1)
            XCTAssertGreaterThanOrEqual(chaptersFrame.height, 44 - 1)
            XCTAssertGreaterThanOrEqual(settingsFrame.width, 44 - 1)
            XCTAssertGreaterThanOrEqual(settingsFrame.height, 44 - 1)
            XCTAssertEqual(chaptersFrame.minX, expectedDockMinX, accuracy: 2.0)
            XCTAssertEqual(settingsFrame.maxX, expectedDockMaxX, accuracy: 2.0)
            XCTAssertEqual(chaptersFrame.midY, sliderFrame.midY, accuracy: 4.0)
            XCTAssertEqual(settingsFrame.midY, sliderFrame.midY, accuracy: 4.0)

            // Scrubber and its RTL/LTR labels remain strictly inside the center scrubber capsule between the circular buttons.
            XCTAssertGreaterThanOrEqual(scrubberCapsuleFrame.minX, chaptersFrame.maxX + 8)
            XCTAssertLessThanOrEqual(scrubberCapsuleFrame.maxX, settingsFrame.minX - 8)
            XCTAssertGreaterThanOrEqual(sliderFrame.minX, scrubberCapsuleFrame.minX)
            XCTAssertLessThanOrEqual(sliderFrame.maxX, scrubberCapsuleFrame.maxX)
            XCTAssertGreaterThanOrEqual(min(trailingFrame.minX, leadingFrame.minX), scrubberCapsuleFrame.minX)
            XCTAssertLessThanOrEqual(max(trailingFrame.maxX, leadingFrame.maxX), scrubberCapsuleFrame.maxX)
        }

        try await assertScrubberLayout(size: CGSize(width: 393, height: 852))
        try await assertScrubberLayout(size: CGSize(width: 1024, height: 1366))
        try await assertScrubberLayout(size: CGSize(width: 1366, height: 1024))
    }

    func testReaderControlsStayDarkOverWhitePagesInLightAppearance() async throws {
        let state = FakeMangaReaderState(
            direction: .ltr,
            pages: makeSamplePages(count: 2, whiteBackground: true),
            slots: [ReaderSlotSingle(pageIndex: 0), ReaderSlotSingle(pageIndex: 1)],
            imageTranslation: StatefulIOSImageTranslationState()
        )
        let model = ReaderTestHostModel(state: state, controller: MangaReaderInteractionController())
        // Match the sample page's aspect ratio so both bars have white content behind them.
        let window = try makeReaderWindow(size: CGSize(width: 400, height: 560))
        window.overrideUserInterfaceStyle = .light
        window.rootViewController = UIHostingController(
            rootView: ReaderTestHostView(model: model).environment(\.colorScheme, .light)
        )
        window.makeKeyAndVisible()

        let pageCenter = CGRect(x: window.bounds.midX, y: window.bounds.midY, width: 2, height: 2)
        try await eventually(window: window) {
            state.loadedPageIds.contains("p-0") &&
                model.chromeFrames.translateButton != nil &&
                model.chromeFrames.settingsButton != nil &&
                model.chromeFrames.scrubberCapsule != nil &&
                (self.capturePixels(in: pageCenter, from: window).min() ?? 0) > 240
        }
        let slider = try XCTUnwrap(visibleSubviews(ofType: UISlider.self, in: window).first)
        let menu = try XCTUnwrap(visibleSubviews(ofType: UIButton.self, in: window).first(where: \.showsMenuAsPrimaryAction))
        XCTAssertEqual(menu.traitCollection.userInterfaceStyle, .dark)
        XCTAssertEqual(slider.traitCollection.userInterfaceStyle, .dark)
        XCTAssertEqual(window.traitCollection.userInterfaceStyle, .light)

        // Most of each control must be dark enough for its white symbols and labels.
        for (name, frame) in [
            ("Translate", model.chromeFrames.translateButton),
            ("Settings", model.chromeFrames.settingsButton),
            ("Scrubber", model.chromeFrames.scrubberCapsule),
        ] {
            let rect = try XCTUnwrap(frame).insetBy(dx: 6, dy: 6)
            let rgba = capturePixels(in: rect, from: window)
            let pixelCount = rgba.count / 4
            let darkPixels = stride(from: 0, to: rgba.count, by: 4).filter {
                max(rgba[$0], rgba[$0 + 1], rgba[$0 + 2]) < 150
            }.count
            XCTAssertGreaterThan(darkPixels, pixelCount / 2, "\(name) background is too bright on a white page")
        }
    }

    private func makeReaderWindow(size: CGSize) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        addTeardownBlock { @MainActor in
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }
        return window
    }

    private func capturePixels(in rect: CGRect, from targetWindow: UIWindow) -> [UInt8] {
        let renderer = UIGraphicsImageRenderer(bounds: targetWindow.bounds)
        let snapshot = renderer.image { _ in
            targetWindow.drawHierarchy(in: targetWindow.bounds, afterScreenUpdates: true)
        }
        guard let cgImage = snapshot.cgImage else { return [] }
        let scale = snapshot.scale
        let crop = CGRect(
            x: max(0, (rect.minX * scale).rounded(.down)),
            y: max(0, (rect.minY * scale).rounded(.down)),
            width: max(1, (rect.width * scale).rounded(.up)),
            height: max(1, (rect.height * scale).rounded(.up))
        ).intersection(CGRect(x: 0, y: 0, width: cgImage.width, height: cgImage.height))
        guard let cropped = cgImage.cropping(to: crop) else { return [] }
        let width = cropped.width
        let height = cropped.height
        var bytes = [UInt8](repeating: 0, count: width * height * 4)
        guard let context = CGContext(
            data: &bytes,
            width: width,
            height: height,
            bitsPerComponent: 8,
            bytesPerRow: width * 4,
            space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            return []
        }
        context.draw(cropped, in: CGRect(x: 0, y: 0, width: width, height: height))
        return bytes
    }

    func testIOSReaderApproachATopBarTranslationStatesAndEmptyPagesDockPopovers() async throws {
        let window = try makeReaderWindow(size: CGSize(width: 800, height: 600))

        // 1. Top bar: no loose non-Menu UIButtons, loading shows UIActivityIndicatorView in translate slot,
        //    and showingTranslated == true reflects active translated state.
        let pages = makeSamplePages(count: 2)
        let page0Original = try XCTUnwrap((pages[0].status as? PageMediaStatusReady)?.original)
        let page0Image = try XCTUnwrap(page0Original as? UiMediaImage)
        let loadingTranslation = StatefulIOSImageTranslationState()
        let loadingItem = ImageTranslationItem(
            loading: true,
            translated: nil,
            showingTranslated: false,
            error: nil,
            previous: nil,
            previousWasShown: false,
            errorDetails: nil,
            errorDetailsVisible: false
        )
        loadingTranslation.itemsByURL[page0Original.url] = loadingItem
        XCTAssertEqual(
            IOSMangaReaderTopHudBar<EmptyView>.translationAccessibilityLabel(for: loadingItem),
            FlareAppleUILocalization.string("Translate image", fallback: "Translate image")
        )
        XCTAssertEqual(
            IOSMangaReaderTopHudBar<EmptyView>.translationAccessibilityValue(for: loadingItem),
            FlareAppleUILocalization.string("Translating image", fallback: "Translating image")
        )
        XCTAssertNotEqual(
            IOSMangaReaderTopHudBar<EmptyView>.translationAccessibilityLabel(for: loadingItem),
            IOSMangaReaderTopHudBar<EmptyView>.translationAccessibilityValue(for: loadingItem)
        )
        let loadingState = FakeMangaReaderState(
            direction: .rtl,
            pages: pages,
            slots: [ReaderSlotSingle(pageIndex: 0), ReaderSlotSingle(pageIndex: 1)],
            imageTranslation: loadingTranslation
        )
        loadingState.mangaTitle = "Approach A Manga"
        loadingState.chapterTitle = "Chapter 1"
        let ch1 = UiMangaChapter(id: "ch-1", title: "Chapter 1", subtitle: nil, uploadedAt: nil, locked: false, url: "https://manga.example/ch/1")
        loadingState.chapterGroups = [UiMangaChapterGroup(id: "main", title: UiTextRaw(string: "Main"), chapters: [ch1])]
        loadingState.selectedChapterGroupId = "main"
        loadingState.chapterItems = [ReaderChapterItem(chapter: ch1, isCurrent: true, isRead: false, lastPageIndex: 0)]

        let loadingHost = UIHostingController(
            rootView: MangaReaderContentView(
                state: loadingState,
                hudVisible: .constant(true),
                goBack: {},
                onSavePage: { _, _, _ in },
                onSharePage: { _, _, _ in }
            )
            .environment(\.horizontalSizeClass, .regular)
        )
        loadingHost.traitOverrides.horizontalSizeClass = .regular
        window.rootViewController = loadingHost
        window.makeKeyAndVisible()

        try await eventually(window: window) {
            self.visibleSubviews(ofType: UIActivityIndicatorView.self, in: loadingHost.view).contains { spinner in
                let frame = spinner.convert(spinner.bounds, to: window)
                return frame.minY <= 120 && frame.midX > window.bounds.midX
            }
        }

        let topBarButtons = visibleSubviews(ofType: UIButton.self, in: loadingHost.view).filter { button in
            button.convert(button.bounds, to: window).minY <= 120
        }
        let looseNonMenuButtons = topBarButtons.filter { !$0.showsMenuAsPrimaryAction }
        XCTAssertTrue(
            looseNonMenuButtons.isEmpty,
            "Top HUD must not mount loose non-Menu UIButtons: \(looseNonMenuButtons)"
        )
        XCTAssertTrue(topBarButtons.contains(where: \.showsMenuAsPrimaryAction))

        // Compare idle vs showingTranslated == true rendered pixels in the translate button slot
        // and verify active accessibility label/state helper.
        let idleTranslation = StatefulIOSImageTranslationState()
        let idleItem = ImageTranslationItem(
            loading: false,
            translated: page0Image,
            showingTranslated: false,
            error: nil,
            previous: nil,
            previousWasShown: false,
            errorDetails: nil,
            errorDetailsVisible: false
        )
        idleTranslation.itemsByURL[page0Original.url] = idleItem
        let idleState = FakeMangaReaderState(
            direction: .rtl,
            pages: pages,
            slots: [ReaderSlotSingle(pageIndex: 0), ReaderSlotSingle(pageIndex: 1)],
            imageTranslation: idleTranslation
        )
        idleState.mangaTitle = "Approach A Manga"
        idleState.chapterTitle = "Chapter 1"
        idleState.chapterGroups = loadingState.chapterGroups
        idleState.selectedChapterGroupId = "main"
        idleState.chapterItems = loadingState.chapterItems

        var idleFrames = IOSMangaReaderChromeFrames()
        let idleHost = UIHostingController(
            rootView: MangaReaderContentView(
                state: idleState,
                hudVisible: .constant(true),
                goBack: {},
                onSavePage: { _, _, _ in },
                onSharePage: { _, _, _ in }
            )
            .environment(\.horizontalSizeClass, .regular)
            .onPreferenceChange(IOSMangaReaderChromeFramesPreferenceKey.self) { idleFrames = $0 }
        )
        idleHost.traitOverrides.horizontalSizeClass = .regular
        window.rootViewController = idleHost
        try await eventually(window: window) { idleFrames.translateButton != nil }
        window.layoutIfNeeded()
        let idleTranslateRect = try XCTUnwrap(idleFrames.translateButton)
        let idlePixels = capturePixels(in: idleTranslateRect, from: window)

        let activeTranslation = StatefulIOSImageTranslationState()
        let activeItem = ImageTranslationItem(
            loading: false,
            translated: page0Image,
            showingTranslated: true,
            error: nil,
            previous: nil,
            previousWasShown: false,
            errorDetails: nil,
            errorDetailsVisible: false
        )
        activeTranslation.itemsByURL[page0Original.url] = activeItem
        let translatedState = FakeMangaReaderState(
            direction: .rtl,
            pages: pages,
            slots: [ReaderSlotSingle(pageIndex: 0), ReaderSlotSingle(pageIndex: 1)],
            imageTranslation: activeTranslation
        )
        translatedState.mangaTitle = "Approach A Manga"
        translatedState.chapterTitle = "Chapter 1"
        translatedState.chapterGroups = loadingState.chapterGroups
        translatedState.selectedChapterGroupId = "main"
        translatedState.chapterItems = loadingState.chapterItems

        var activeFrames = IOSMangaReaderChromeFrames()
        let translatedHost = UIHostingController(
            rootView: MangaReaderContentView(
                state: translatedState,
                hudVisible: .constant(true),
                goBack: {},
                onSavePage: { _, _, _ in },
                onSharePage: { _, _, _ in }
            )
            .environment(\.horizontalSizeClass, .regular)
            .onPreferenceChange(IOSMangaReaderChromeFramesPreferenceKey.self) { activeFrames = $0 }
        )
        translatedHost.traitOverrides.horizontalSizeClass = .regular
        window.rootViewController = translatedHost
        try await eventually(window: window) { activeFrames.translateButton != nil }
        window.layoutIfNeeded()
        let activeTranslateRect = try XCTUnwrap(activeFrames.translateButton)
        let activePixels = capturePixels(in: activeTranslateRect, from: window)

        XCTAssertEqual(idlePixels.count, activePixels.count)
        let changedChannelCount = zip(idlePixels, activePixels).reduce(0) { count, pair in
            abs(Int(pair.0) - Int(pair.1)) > 12 ? count + 1 : count
        }
        XCTAssertGreaterThan(
            changedChannelCount,
            20,
            "Active showingTranslated state must visually highlight the translate button"
        )
        XCTAssertEqual(
            IOSMangaReaderTopHudBar<EmptyView>.translationAccessibilityLabel(for: idleItem),
            FlareAppleUILocalization.string("Show translation", fallback: "Show translation")
        )
        XCTAssertEqual(IOSMangaReaderTopHudBar<EmptyView>.translationAccessibilityValue(for: idleItem), "")
        XCTAssertFalse(IOSMangaReaderTopHudBar<EmptyView>.isTranslationActive(for: idleItem))
        XCTAssertEqual(
            IOSMangaReaderTopHudBar<EmptyView>.translationAccessibilityLabel(for: activeItem),
            FlareAppleUILocalization.string("Show original", fallback: "Show original")
        )
        XCTAssertEqual(IOSMangaReaderTopHudBar<EmptyView>.translationAccessibilityValue(for: activeItem), "")
        XCTAssertTrue(IOSMangaReaderTopHudBar<EmptyView>.isTranslationActive(for: activeItem))

        // 2. Empty pages (locked/loading/error chapter) on iPad 800x600 regular size class:
        //    exercise MangaReaderContentView's actual wiring (edge scrims bleed edge-to-edge,
        //    bottom dock Chapters & Settings stay mounted >= 44pt while UISlider is absent,
        //    title/Chapters/Settings actions open real popovers, and Escape dismisses them cleanly).
        let emptyState = FakeMangaReaderState(
            direction: .rtl,
            pages: [],
            slots: []
        )
        emptyState.mangaTitle = "Approach A Manga"
        emptyState.chapterTitle = "Chapter 2 (Locked)"
        emptyState.chapterGroups = [UiMangaChapterGroup(id: "main", title: UiTextRaw(string: "Main"), chapters: [ch1])]
        emptyState.selectedChapterGroupId = "main"
        emptyState.chapterItems = [ReaderChapterItem(chapter: ch1, isCurrent: true, isRead: false, lastPageIndex: 0)]

        let emptyController = MangaReaderInteractionController()
        let actionBridge = IOSMangaReaderChromeActionBridge()
        var emptyFrames = IOSMangaReaderChromeFrames()
        let emptyHost = UIHostingController(
            rootView: MangaReaderContentView(
                state: emptyState,
                hudVisible: .constant(true),
                goBack: {},
                controller: emptyController,
                chromeActionBridge: actionBridge
            )
            .environment(\.horizontalSizeClass, .regular)
            .onPreferenceChange(IOSMangaReaderChromeFramesPreferenceKey.self) { emptyFrames = $0 }
        )
        emptyHost.traitOverrides.horizontalSizeClass = .regular
        window.rootViewController = emptyHost

        try await eventually(window: window) {
            emptyController.isBound &&
                emptyFrames.edgeScrims != nil &&
                emptyFrames.chaptersButton != nil &&
                emptyFrames.settingsButton != nil &&
                emptyFrames.titleButton != nil &&
                actionBridge.openTitleChapters != nil &&
                actionBridge.openDockChapters != nil &&
                actionBridge.openSettings != nil
        }
        window.layoutIfNeeded()

        // Verify edge scrims bleed edge-to-edge across the full window (including horizontal safe-area insets).
        let scrimsFrame = try XCTUnwrap(emptyFrames.edgeScrims)
        XCTAssertEqual(scrimsFrame.width, window.bounds.width, accuracy: 1.0)
        XCTAssertEqual(scrimsFrame.height, window.bounds.height, accuracy: 1.0)
        XCTAssertEqual(scrimsFrame.minX, window.bounds.minX, accuracy: 1.0)
        XCTAssertEqual(scrimsFrame.minY, window.bounds.minY, accuracy: 1.0)

        XCTAssertTrue(
            visibleSubviews(ofType: UISlider.self, in: emptyHost.view).isEmpty,
            "UISlider must be absent when pages is empty"
        )
        let emptyChaptersFrame = try XCTUnwrap(emptyFrames.chaptersButton)
        let emptySettingsFrame = try XCTUnwrap(emptyFrames.settingsButton)
        XCTAssertGreaterThanOrEqual(emptyChaptersFrame.width, 44 - 1)
        XCTAssertGreaterThanOrEqual(emptyChaptersFrame.height, 44 - 1)
        XCTAssertGreaterThanOrEqual(emptySettingsFrame.width, 44 - 1)
        XCTAssertGreaterThanOrEqual(emptySettingsFrame.height, 44 - 1)
        XCTAssertGreaterThan(
            emptyChaptersFrame.midY,
            window.bounds.midY,
            "Chapters button must stay mounted in the bottom dock even when pages is empty"
        )
        XCTAssertGreaterThan(
            emptySettingsFrame.midY,
            window.bounds.midY,
            "Settings button must stay mounted in the bottom dock even when pages is empty"
        )

        // Top title action -> showChapters -> .popover -> Escape dismisses cleanly.
        actionBridge.openTitleChapters?()
        try await eventually(window: window) {
            actionBridge.showChapters &&
                emptyController.isOverlayPresented &&
                emptyHost.presentedViewController != nil
        }
        XCTAssertEqual(emptyHost.presentedViewController?.modalPresentationStyle, .popover)
        XCTAssertTrue(emptyController.handleKey(.escape))
        try await eventually(window: window) {
            !actionBridge.showChapters &&
                !actionBridge.showSettings &&
                !emptyController.isOverlayPresented &&
                emptyHost.presentedViewController == nil
        }

        // Bottom dock Chapters button action -> showChapters -> .popover -> Escape dismisses cleanly.
        actionBridge.openDockChapters?()
        try await eventually(window: window) {
            actionBridge.showChapters &&
                emptyController.isOverlayPresented &&
                emptyHost.presentedViewController != nil
        }
        XCTAssertEqual(emptyHost.presentedViewController?.modalPresentationStyle, .popover)
        XCTAssertTrue(emptyController.handleKey(.escape))
        try await eventually(window: window) {
            !actionBridge.showChapters &&
                !actionBridge.showSettings &&
                !emptyController.isOverlayPresented &&
                emptyHost.presentedViewController == nil
        }

        // Bottom dock Settings button action -> showSettings -> .popover -> Escape dismisses cleanly.
        actionBridge.openSettings?()
        try await eventually(window: window) {
            actionBridge.showSettings &&
                emptyController.isOverlayPresented &&
                emptyHost.presentedViewController != nil
        }
        XCTAssertEqual(emptyHost.presentedViewController?.modalPresentationStyle, .popover)
        XCTAssertTrue(emptyController.handleKey(.escape))
        try await eventually(window: window) {
            !actionBridge.showChapters &&
                !actionBridge.showSettings &&
                !emptyController.isOverlayPresented &&
                emptyHost.presentedViewController == nil
        }
    }

    func testIOSSessionChallengeSeedCookiesAndSnapshotFiltering() throws {
        let challengeURL = try XCTUnwrap(URL(string: "https://sub.challenge.example/verify?step=1"))
        let seeds = [
            SessionChallengeSeedCookie(name: "ipb_member_id", value: "42"),
            SessionChallengeSeedCookie(name: "ipb_pass_hash", value: "secret"),
        ]
        let cookies = sessionChallengeSeedCookies(seeds, challengeURL: challengeURL)
        XCTAssertEqual(cookies.map(\.name), ["ipb_member_id", "ipb_pass_hash"])
        for cookie in cookies {
            XCTAssertEqual(cookie.domain, "sub.challenge.example")
            XCTAssertFalse(cookie.domain.hasPrefix("."), "Seed cookies must be strict host-only without leading dot")
            XCTAssertEqual(cookie.path, "/")
            XCTAssertTrue(cookie.isSecure)
            XCTAssertTrue(cookie.isSessionOnly)
            XCTAssertNil(cookie.expiresDate)
        }

        let storage = HTTPCookieStorage.shared
        storage.removeCookies(since: .distantPast)
        defer { storage.removeCookies(since: .distantPast) }
        cookies.forEach { storage.setCookie($0) }

        XCTAssertEqual(Set((storage.cookies(for: URL(string: "https://sub.challenge.example/gallery/1")!) ?? []).map(\.name)), ["ipb_member_id", "ipb_pass_hash"])
        XCTAssertTrue((storage.cookies(for: URL(string: "http://sub.challenge.example/gallery/1")!) ?? []).isEmpty)
        XCTAssertTrue((storage.cookies(for: URL(string: "https://a.sub.challenge.example/gallery/1")!) ?? []).isEmpty)
        XCTAssertTrue((storage.cookies(for: URL(string: "https://other.challenge.example/gallery/1")!) ?? []).isEmpty)
        XCTAssertTrue((storage.cookies(for: URL(string: "https://challenge.example/gallery/1")!) ?? []).isEmpty)

        let clearance = try XCTUnwrap(HTTPCookie(properties: [
            .originURL: challengeURL,
            .path: "/",
            .name: "cf_clearance",
            .value: "clearance-1",
            .secure: "TRUE",
        ]))
        let undeclared = try XCTUnwrap(HTTPCookie(properties: [
            .originURL: challengeURL,
            .path: "/",
            .name: "undeclared",
            .value: "leak",
            .secure: "TRUE",
        ]))
        let probes = [
            SessionChallengeCookieProbe(
                url: "https://sub.challenge.example/verify",
                cookies: [SessionChallengeCookieRequirement(name: "cf_clearance", required: true)]
            ),
        ]
        let snapshot = sessionChallengeCookieSnapshot(
            cookies: cookies + [clearance, undeclared],
            probes: probes,
            userAgent: "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15"
        )
        XCTAssertEqual(snapshot.cookies.map(\.name), ["cf_clearance"])
        XCTAssertEqual(snapshot.cookies.first?.value, "clearance-1")
        XCTAssertEqual(snapshot.userAgent, "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15")
    }

    func testIOSWebViewProxyUsesTargetAccountProxyRefAndTracksAccountChanges() async throws {
        let presenter = KotlinPresenter(presenter: ProxySettingsPresenter())
        let editor = KotlinPresenter(presenter: ProxyEditorPresenter())
        try await eventuallyCondition { presenter.state.settings is UiStateSuccess<ProxySettings> }
        let originalGlobal = (presenter.state.settings as! UiStateSuccess<ProxySettings>).data.global
        let account = MicroBlogKey(id: "ios-proxy-\(UUID().uuidString)", host: "challenge.example")
        let accountRef = ProxyRef.companion.forAccount(accountKey: account)

        let firstSocks = try await IOSTestSocksProxyServer()
        let secondSocks = try await IOSTestSocksProxyServer()
        var createdProfileIds: [String] = []
        let accountProxy = WebViewProxy(proxyRef: accountRef)
        let globalProxy = WebViewProxy()

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIViewController()
        window.makeKeyAndVisible()

        defer {
            accountProxy.stop()
            globalProxy.stop()
            firstSocks.stop()
            secondSocks.stop()
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
            presenter.state.select(accountKey: account, policy: ProxyPolicy(mode: .inherit, proxyId: nil))
            presenter.state.select(accountKey: nil, policy: originalGlobal)
            for id in createdProfileIds {
                presenter.state.remove(id: id)
            }
        }

        func createProfile(port: UInt16) async throws -> String {
            let id = UUID().uuidString
            let profile = ProxyProfile(id: id, name: "iOS Test \(id)", protocol: .socks5, host: "127.0.0.1", port: Int32(port))
            createdProfileIds.append(id)
            editor.state.save(profile: profile)
            try await eventuallyCondition {
                (presenter.state.settings as? UiStateSuccess<ProxySettings>)?.data.profiles.contains(where: { $0.id == id }) == true
            }
            return id
        }

        let firstProfileId = try await createProfile(port: firstSocks.port)
        let secondProfileId = try await createProfile(port: secondSocks.port)

        presenter.state.select(accountKey: nil, policy: ProxyPolicy(mode: .direct, proxyId: nil))
        try await eventuallyCondition {
            (presenter.state.settings as? UiStateSuccess<ProxySettings>)?.data.global.mode == .direct
        }
        presenter.state.select(accountKey: account, policy: ProxyPolicy(mode: .proxy, proxyId: firstProfileId))
        try await eventuallyCondition {
            (presenter.state.settings as? UiStateSuccess<ProxySettings>)?.data.policy(accountKey: account).proxyId == firstProfileId
        }

        globalProxy.start()
        accountProxy.start()
        try await eventuallyCondition {
            globalProxy.route?.isValid == true && accountProxy.route?.isValid == true
        }
        let initialAccountRoute = try XCTUnwrap(accountProxy.route)
        let initialGlobalRoute = try XCTUnwrap(globalProxy.route)

        let webConfig = WKWebViewConfiguration()
        webConfig.websiteDataStore = initialAccountRoute.dataStore
        let webView = WKWebView(frame: window.bounds, configuration: webConfig)
        initialAccountRoute.bind(webView)
        window.rootViewController?.view.addSubview(webView)
        webView.load(URLRequest(url: URL(string: "http://ios-account-proxy.local/ping")!))
        try await eventuallyCondition { firstSocks.requestedHosts.contains("ios-account-proxy.local") }

        presenter.state.select(accountKey: nil, policy: ProxyPolicy(mode: .system, proxyId: nil))
        try await eventuallyCondition {
            globalProxy.route != nil && globalProxy.route !== initialGlobalRoute
        }
        XCTAssertTrue(accountProxy.route === initialAccountRoute)
        XCTAssertTrue(initialAccountRoute.isValid)

        presenter.state.select(accountKey: account, policy: ProxyPolicy(mode: .proxy, proxyId: secondProfileId))
        try await eventuallyCondition {
            accountProxy.route != nil && accountProxy.route !== initialAccountRoute
        }
        let updatedAccountRoute = try XCTUnwrap(accountProxy.route)
        let updatedConfig = WKWebViewConfiguration()
        updatedConfig.websiteDataStore = updatedAccountRoute.dataStore
        let updatedWebView = WKWebView(frame: window.bounds, configuration: updatedConfig)
        updatedAccountRoute.bind(updatedWebView)
        window.rootViewController?.view.addSubview(updatedWebView)
        updatedWebView.load(URLRequest(url: URL(string: "http://ios-account-proxy-2.local/ping")!))
        try await eventuallyCondition { secondSocks.requestedHosts.contains("ios-account-proxy-2.local") }
    }

    func testIOSListErrorViewAndUIKitBridgesTriggerSessionChallenge() async throws {
        let accountKey = MicroBlogKey(id: "user-1", host: "manga.example")
        let challenge = SessionChallengeException(
            challengeId: "ios-ui-ticket-1",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: "https://manga.example/challenge",
            displayMessage: "Verify in browser"
        )

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 420, height: 760)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        // 1. Direct ListErrorUIView .sessionChallenge mode + onSessionChallenge callback
        let errorUIView = ListErrorUIView(frame: CGRect(x: 0, y: 0, width: 360, height: 240))
        var uiKitLaunched: [(SessionChallengeException, () -> Void)] = []
        var uiKitRetryCount = 0
        errorUIView.onSessionChallenge = { err, onComplete in
            uiKitLaunched.append((err, onComplete))
        }
        errorUIView.configure(error: challenge) {
            uiKitRetryCount += 1
        }
        XCTAssertEqual(errorUIView.currentModeForTesting, .sessionChallenge)
        let uiKitButtons = descendants(errorUIView).compactMap { $0 as? UIButton }
        let uiKitButton = try XCTUnwrap(uiKitButtons.first)
        let uiKitRetryButton = try XCTUnwrap(uiKitButtons.first { $0.accessibilityIdentifier == "list_error_challenge_retry" })
        XCTAssertFalse(uiKitRetryButton.isHidden)
        uiKitButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(uiKitLaunched.count, 1)
        XCTAssertEqual(uiKitLaunched[0].0.challengeId, "ios-ui-ticket-1")
        XCTAssertEqual(uiKitRetryCount, 0)
        uiKitLaunched[0].1()
        XCTAssertEqual(uiKitRetryCount, 1)
        uiKitRetryButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(uiKitRetryCount, 2)

        // 2. SwiftUI ListErrorView
        var swiftUILaunched: [(SessionChallengeException, () -> Void)] = []
        var swiftUIRetryCount = 0
        var challengeButtonFrame: CGRect?
        var challengeAction: (@MainActor () -> Void)?
        let listErrorHost = UIHostingController(
            rootView: ListErrorView(error: challenge) {
                swiftUIRetryCount += 1
            }
            .onPreferenceChange(ListErrorChallengeButtonFramePreferenceKey.self) { frame in
                challengeButtonFrame = frame
            }
            .environment(
                \.listErrorChallengeActionBox,
                ListErrorChallengeActionBox { action in
                    challengeAction = action
                }
            )
            .environment(\.launchSessionChallenge) { err, onComplete in
                swiftUILaunched.append((err, onComplete))
            }
        )
        window.rootViewController = listErrorHost
        window.makeKeyAndVisible()
        try await eventually(window: window) {
            challengeButtonFrame != nil && challengeAction != nil
        }
        let triggerListErrorChallenge = try XCTUnwrap(challengeAction)
        triggerListErrorChallenge()
        XCTAssertEqual(swiftUILaunched.count, 1)
        XCTAssertEqual(swiftUILaunched[0].0.challengeId, "ios-ui-ticket-1")
        swiftUILaunched[0].1()
        XCTAssertEqual(swiftUIRetryCount, 1)

        // 3. UITimelineCollectionView bridges @Environment(\.launchSessionChallenge) -> ListErrorUIView
        var timelineRetryCount = 0
        var timelineLaunched: [(SessionChallengeException, () -> Void)] = []
        let timelineHost = UIHostingController(
            rootView: UITimelineCollectionView(data: nil, detailStatusKey: nil)
                .environment(\.launchSessionChallenge) { err, onComplete in
                    timelineLaunched.append((err, onComplete))
                }
        )
        window.rootViewController = timelineHost
        try await eventually(window: window) {
            self.findViewController(ofType: UITimelineCollectionViewController.self, in: timelineHost)?.onSessionChallenge != nil
        }
        let timelineController = try XCTUnwrap(
            findViewController(ofType: UITimelineCollectionViewController.self, in: timelineHost)
        )
        timelineController.submit(
            TimelineContent(
                kind: .timeline,
                state: .error,
                failure: TimelineContent.Failure(error: challenge) {
                    timelineRetryCount += 1
                }
            ),
            columns: 1
        )
        try await eventually(window: window) {
            self.descendants(timelineHost.view).contains { ($0 as? ListErrorUIView)?.currentModeForTesting == .sessionChallenge }
        }
        let timelineErrorView = try XCTUnwrap(
            descendants(timelineHost.view).compactMap { $0 as? ListErrorUIView }.first
        )
        let timelineButton = try XCTUnwrap(descendants(timelineErrorView).compactMap { $0 as? UIButton }.first)
        timelineButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(timelineLaunched.count, 1)
        timelineLaunched[0].1()
        XCTAssertEqual(timelineRetryCount, 1)

        // 4. UIGalleryTimelinePagingView bridges @Environment(\.launchSessionChallenge) -> ListErrorUIView
        var galleryRetryCount = 0
        var galleryLaunched: [(SessionChallengeException, () -> Void)] = []
        let galleryHost = UIHostingController(
            rootView: UIGalleryTimelinePagingView(data: nil)
                .environment(\.launchSessionChallenge) { err, onComplete in
                    galleryLaunched.append((err, onComplete))
                }
        )
        window.rootViewController = galleryHost
        try await eventually(window: window) {
            self.findViewController(ofType: UIGalleryTimelineController.self, in: galleryHost)?.onSessionChallenge != nil
        }
        let galleryController = try XCTUnwrap(
            findViewController(ofType: UIGalleryTimelineController.self, in: galleryHost)
        )
        galleryController.submit(
            TimelineContent(
                kind: .timeline,
                state: .error,
                failure: TimelineContent.Failure(error: challenge) {
                    galleryRetryCount += 1
                }
            )
        )
        try await eventually(window: window) {
            self.descendants(galleryHost.view).contains { ($0 as? ListErrorUIView)?.currentModeForTesting == .sessionChallenge }
        }
        let galleryErrorView = try XCTUnwrap(
            descendants(galleryHost.view).compactMap { $0 as? ListErrorUIView }.first
        )
        let galleryButton = try XCTUnwrap(descendants(galleryErrorView).compactMap { $0 as? UIButton }.first)
        galleryButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(galleryLaunched.count, 1)
        galleryLaunched[0].1()
        XCTAssertEqual(galleryRetryCount, 1)
    }

    func testMangaReaderPresenterViewControllerTargetsPreferredWindowAcrossTwoWindows() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)

        let rootA = UIViewController()
        let navA = UINavigationController(rootViewController: rootA)
        let windowA = UIWindow(windowScene: scene)
        windowA.frame = CGRect(x: 0, y: 0, width: 400, height: 600)
        windowA.rootViewController = navA
        windowA.makeKeyAndVisible()

        let rootB = UIViewController()
        let leafB = UIViewController()
        let navB = UINavigationController(rootViewController: rootB)
        let windowB = UIWindow(windowScene: scene)
        windowB.frame = CGRect(x: 420, y: 0, width: 400, height: 600)
        windowB.rootViewController = navB
        windowB.isHidden = false
        rootB.present(leafB, animated: false)

        defer {
            windowA.isHidden = true
            windowA.rootViewController = nil
            windowB.isHidden = true
            windowB.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        let resolvedB = MangaReaderScreen.presenterViewController(in: windowB)
        XCTAssertTrue(resolvedB === leafB, "Expected presenterViewController(in: windowB) to resolve window B's top VC")
        let resolvedA = MangaReaderScreen.presenterViewController(in: windowA)
        XCTAssertTrue(resolvedA === rootA, "Expected presenterViewController(in: windowA) to resolve window A's top VC")
    }

    private func findViewController<T: UIViewController>(ofType type: T.Type, in root: UIViewController) -> T? {
        if let match = root as? T {
            return match
        }
        for child in root.children {
            if let found = findViewController(ofType: type, in: child) {
                return found
            }
        }
        if let presented = root.presentedViewController,
           let found = findViewController(ofType: type, in: presented) {
            return found
        }
        return nil
    }

    func testIOSMangaReaderCanvasSessionChallengeBatchRetry() async throws {
        let accountKey = MicroBlogKey(id: "user-1", host: "manga.example")
        let chapterChallenge = SessionChallengeException(
            challengeId: "ios-ch-ticket",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: "https://manga.example/challenge",
            displayMessage: "Chapter challenge"
        )
        let pageChallenge = SessionChallengeException(
            challengeId: "ios-pg-ticket",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: "https://manga.example/challenge",
            displayMessage: "Page challenge"
        )

        var launched: [(SessionChallengeException, () -> Void)] = []
        let launcher: (SessionChallengeException, @escaping () -> Void) -> Void = { err, onComplete in
            launched.append((err, onComplete))
        }

        let fakeState = FakeMangaReaderState(direction: .ltr, pages: [], slots: [])
        fakeState.loadState = UiStateError(throwable: chapterChallenge)
        let controller = MangaReaderInteractionController()
        let hostModel = ReaderTestHostModel(state: fakeState, controller: controller)
        hostModel.hudVisible = false

        var chapterChallengeButtonFrame: CGRect?
        var chapterChallengeAction: (@MainActor () -> Void)?

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 600, height: 800)
        window.rootViewController = UIHostingController(
            rootView: ReaderTestHostView(model: hostModel)
                .onPreferenceChange(ListErrorChallengeButtonFramePreferenceKey.self) { frame in
                    chapterChallengeButtonFrame = frame
                }
                .environment(
                    \.listErrorChallengeActionBox,
                    ListErrorChallengeActionBox { action in
                        chapterChallengeAction = action
                    }
                )
                .environment(\.launchSessionChallenge, launcher)
        )
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) {
            chapterChallengeButtonFrame != nil && chapterChallengeAction != nil
        }
        let triggerChapterChallenge = try XCTUnwrap(chapterChallengeAction)
        triggerChapterChallenge()
        XCTAssertEqual(launched.count, 1)
        let firstLaunch = try XCTUnwrap(launched.first)
        XCTAssertEqual(firstLaunch.0.challengeId, "ios-ch-ticket")
        firstLaunch.1()
        XCTAssertEqual(fakeState.retryChallengeFailuresCount, 1)
        XCTAssertEqual(fakeState.retryChapterCount, 0)

        // Chunk placeholder / page-level challenge triggers retryChallengeFailures()
        launched.removeAll()
        let pageErrorState = FakeMangaReaderState(
            direction: .ltr,
            pages: [
                ReaderPageState(
                    id: "__chunk_placeholder_0",
                    index: 0,
                    status: PageMediaStatusFailed(error: pageChallenge),
                    aspectRatio: nil
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)]
        )
        hostModel.setState(pageErrorState)
        try await eventually(window: window) {
            hostModel.retryPageIds.contains("__chunk_placeholder_0") &&
                controller.pageRetryHandlers["__chunk_placeholder_0"] != nil
        }
        XCTAssertTrue(controller.triggerPageRetryForTesting(pageId: "__chunk_placeholder_0"))
        XCTAssertEqual(launched.count, 1)
        XCTAssertEqual(launched[0].0.challengeId, "ios-pg-ticket")
        launched[0].1()
        XCTAssertEqual(pageErrorState.retryChallengeFailuresCount, 1)
        XCTAssertTrue(pageErrorState.retriedPages.isEmpty)
    }

    func testIOSSessionChallengeHostLifecycleOriginPolicyBusyReloginAndCancel() async throws {
        let accountKey = MicroBlogKey(id: "user-1", host: "challenge.example")
        let challengeURL = "https://challenge.example/gate"
        let handle = FakeIOSSessionChallengeHandle(
            challengeId: "ios-ticket-1",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: challengeURL,
            seedCookies: [SessionChallengeSeedCookie(name: "seed_a", value: "val_a")],
            probes: [
                SessionChallengeCookieProbe(
                    url: challengeURL,
                    cookies: [SessionChallengeCookieRequirement(name: "cf_clearance", required: true)]
                ),
            ]
        )
        handle.nextResults = [
            SessionChallengeCheckResultBusy.shared,
            SessionChallengeCheckResultPending.shared,
            SessionChallengeCheckResultCompleted.shared,
        ]
        var completedCount = 0
        var reloginTargets: [RequireReLoginException] = []
        var dismissedCount = 0

        let controller = SessionChallengeSessionController(
            exception: SessionChallengeException(
                challengeId: "ios-ticket-1",
                accountKey: accountKey,
                platformId: "manga-plat",
                challengeUrl: challengeURL,
                displayMessage: "Verify"
            ),
            service: SessionChallengeService(
                beginSession: { _ in handle },
                check: { target, snapshot in
                    try await (target as! FakeIOSSessionChallengeHandle).performCheck(snapshot)
                },
                cancel: { $0.cancel() },
                close: { $0.close() }
            ),
            onCompleted: { completedCount += 1 },
            onRequireRelogin: { reloginTargets.append($0) },
            onDismiss: { dismissedCount += 1 }
        )

        await controller.start()
        try await eventuallyCondition { controller.proxy?.route?.isValid == true }
        let route = try XCTUnwrap(controller.proxy?.route)
        await controller.prepareRouteIfNeeded(route)

        let clearance = try XCTUnwrap(HTTPCookie(properties: [
            .originURL: URL(string: challengeURL)!,
            .path: "/",
            .name: "cf_clearance",
            .value: "cleared-ios",
            .secure: "TRUE",
        ]))
        await route.dataStore.httpCookieStore.setCookie(clearance)

        let webConfig = WKWebViewConfiguration()
        webConfig.websiteDataStore = route.dataStore
        let webView = WKWebView(frame: CGRect(x: 0, y: 0, width: 320, height: 320), configuration: webConfig)
        let navDelegate = SessionChallengeNavigationDelegate(route: route) { origin in
            controller.updateCurrentOrigin(origin)
        } onNavigationFinished: { finishedURL in
            controller.handleNavigationFinished(url: finishedURL, route: route)
        }
        webView.navigationDelegate = navDelegate
        route.bind(webView)
        controller.attachWebView(webView, route: route)
        webView.loadHTMLString("<html><body>ok</body></html>", baseURL: URL(string: challengeURL)!)

        let httpDecision = navDelegate.allowsMainFrameURLForTesting(URL(string: "http://challenge.example/gate")!)
        XCTAssertFalse(httpDecision)
        let deviatedDecision = navDelegate.allowsMainFrameURLForTesting(URL(string: "https://other.example/login")!)
        XCTAssertTrue(deviatedDecision)
        XCTAssertTrue(controller.isOriginDeviated)

        try await eventuallyCondition { handle.recordedSnapshots.count >= 1 }
        controller.requestCheck(route: route)
        try await eventuallyCondition { handle.recordedSnapshots.count >= 2 }
        controller.requestCheck(route: route)
        try await eventuallyCondition { completedCount == 1 }
        XCTAssertEqual(handle.closeCount, 1)
        XCTAssertFalse(route.isValid)
        XCTAssertTrue(handle.recordedSnapshots.contains { snapshot in
            snapshot.cookies.contains { $0.name == "cf_clearance" && $0.value == "cleared-ios" } &&
                (snapshot.userAgent?.contains("AppleWebKit") == true)
        })

        // RequireReLoginException & Cancel
        let reloginHandle = FakeIOSSessionChallengeHandle(
            challengeId: "ios-relogin",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: challengeURL,
            seedCookies: [],
            probes: []
        )
        reloginHandle.errorToThrow = NSError(
            domain: "KotlinException",
            code: 0,
            userInfo: [
                "KotlinException": RequireReLoginException(accountKey: accountKey, platformId: "manga-plat"),
            ]
        )
        let reloginController = SessionChallengeSessionController(
            exception: SessionChallengeException(
                challengeId: "ios-relogin",
                accountKey: accountKey,
                platformId: "manga-plat",
                challengeUrl: challengeURL,
                displayMessage: "Verify"
            ),
            service: SessionChallengeService(
                beginSession: { _ in reloginHandle },
                check: { target, snapshot in
                    try await (target as! FakeIOSSessionChallengeHandle).performCheck(snapshot)
                },
                cancel: { $0.cancel() },
                close: { $0.close() }
            ),
            onCompleted: {},
            onRequireRelogin: { reloginTargets.append($0) },
            onDismiss: {}
        )
        await reloginController.start()
        try await eventuallyCondition { reloginController.proxy?.route?.isValid == true }
        let reloginRoute = try XCTUnwrap(reloginController.proxy?.route)
        await reloginController.prepareRouteIfNeeded(reloginRoute)
        reloginController.requestCheck(route: reloginRoute)
        try await eventuallyCondition { reloginTargets.count == 1 }
        XCTAssertEqual(reloginHandle.closeCount, 1)
        XCTAssertFalse(reloginRoute.isValid)

        let cancelHandle = FakeIOSSessionChallengeHandle(
            challengeId: "ios-cancel",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: challengeURL,
            seedCookies: [],
            probes: []
        )
        let cancelController = SessionChallengeSessionController(
            exception: SessionChallengeException(
                challengeId: "ios-cancel",
                accountKey: accountKey,
                platformId: "manga-plat",
                challengeUrl: challengeURL,
                displayMessage: "Verify"
            ),
            service: SessionChallengeService(
                beginSession: { _ in cancelHandle },
                check: { target, snapshot in
                    try await (target as! FakeIOSSessionChallengeHandle).performCheck(snapshot)
                },
                cancel: { $0.cancel() },
                close: { $0.close() }
            ),
            onCompleted: {},
            onRequireRelogin: { _ in },
            onDismiss: { dismissedCount += 1 }
        )
        await cancelController.start()
        try await eventuallyCondition { cancelController.proxy?.route?.isValid == true }
        let cancelRoute = try XCTUnwrap(cancelController.proxy?.route)
        cancelController.cancelAndDismiss()
        XCTAssertEqual(cancelHandle.cancelCount, 1)
        XCTAssertEqual(cancelHandle.closeCount, 1)
        XCTAssertFalse(cancelRoute.isValid)
        XCTAssertEqual(dismissedCount, 1)
    }

    func testIOSConsecutiveSessionChallengePresentationsDoNotReuseClosedController() async throws {
        let accountKey = MicroBlogKey(id: "user-1", host: "challenge.example")
        var begunChallengeIds: [String] = []
        let service = SessionChallengeService(
            beginSession: { challengeId in
                begunChallengeIds.append(challengeId)
                return nil
            },
            check: { _, _ in SessionChallengeCheckResultPending.shared },
            cancel: { _ in },
            close: { _ in }
        )

        var capturedLauncher: ((SessionChallengeException, @escaping () -> Void) -> Void)?
        @MainActor
        struct IOSChallengeHostProbeView: View {
            @Environment(\.launchSessionChallenge) private var launchSessionChallenge
            let onCapture: (@escaping (SessionChallengeException, @escaping () -> Void) -> Void) -> Void

            var body: some View {
                Color.clear
                    .onAppear {
                        if let launchSessionChallenge {
                            onCapture(launchSessionChallenge)
                        }
                    }
            }
        }

        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 390, height: 844))
        let rootView = IOSChallengeHostProbeView { launcher in
            capturedLauncher = launcher
        }
        .flareSessionChallengeHost(service: service)
        window.rootViewController = UIHostingController(rootView: rootView)
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }

        try await eventually(window: window) {
            capturedLauncher != nil
        }

        let launch = try XCTUnwrap(capturedLauncher)
        let first = SessionChallengeException(
            challengeId: "ios-seq-1",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: "https://challenge.example/gate-1",
            displayMessage: "Verify 1"
        )
        let second = SessionChallengeException(
            challengeId: "ios-seq-2",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: "https://challenge.example/gate-2",
            displayMessage: "Verify 2"
        )

        launch(first) {}
        try await eventuallyCondition { begunChallengeIds == ["ios-seq-1"] }

        launch(second) {}
        try await eventuallyCondition { begunChallengeIds == ["ios-seq-1", "ios-seq-2"] }
    }

    func testIOSSessionChallengeRefreshUserAgentCoalescesAndPopupTargetFrameNilDoesNotMutateOrigin() async throws {
        let accountKey = MicroBlogKey(id: "user-1", host: "challenge.example")
        let challengeURL = "https://challenge.example/gate"
        let handle = FakeIOSSessionChallengeHandle(
            challengeId: "ios-ua-popup",
            accountKey: accountKey,
            platformId: "manga-plat",
            challengeUrl: challengeURL,
            seedCookies: [],
            probes: []
        )
        handle.nextResults = [SessionChallengeCheckResultCompleted.shared]
        var completedCount = 0
        let controller = SessionChallengeSessionController(
            exception: SessionChallengeException(
                challengeId: "ios-ua-popup",
                accountKey: accountKey,
                platformId: "manga-plat",
                challengeUrl: challengeURL,
                displayMessage: "Verify"
            ),
            service: SessionChallengeService(
                beginSession: { _ in handle },
                check: { target, snapshot in
                    try await (target as! FakeIOSSessionChallengeHandle).performCheck(snapshot)
                },
                cancel: { $0.cancel() },
                close: { $0.close() }
            ),
            onCompleted: { completedCount += 1 },
            onRequireRelogin: { _ in },
            onDismiss: {}
        )

        await controller.start()
        try await eventuallyCondition { controller.proxy?.route?.isValid == true }
        let route = try XCTUnwrap(controller.proxy?.route)
        await controller.prepareRouteIfNeeded(route)

        let webConfig = WKWebViewConfiguration()
        webConfig.websiteDataStore = route.dataStore
        let slowWebView = DelayedIOSUAWKWebView(frame: CGRect(x: 0, y: 0, width: 320, height: 320), configuration: webConfig)
        slowWebView.resolvedUA = "FlareSlowIOSUA/2.0"

        // Finding 3: targetFrame == nil popup must never mutate currentOrigin / isOriginDeviated.
        let navDelegate = controller.makeNavigationDelegate(for: route)
        let popupAction = FakeIOSPopupNavigationAction(url: URL(string: "https://popup.other.example/help")!)
        _ = await navDelegate.webView(slowWebView, decidePolicyFor: popupAction)
        XCTAssertEqual(controller.currentOrigin, "https://challenge.example")
        XCTAssertFalse(controller.isOriginDeviated)

        // Finding 2: attachWebView starts UA evaluation; concurrent refreshUserAgent & initial check must await it rather than sending nil.
        route.bind(slowWebView)
        controller.attachWebView(slowWebView, route: route)
        try await eventuallyCondition { slowWebView.evaluateCount == 1 }

        let concurrentRefresh = Task { await controller.refreshUserAgent() }
        controller.requestCheck(route: route)
        try await Task.sleep(for: .milliseconds(60))
        XCTAssertTrue(handle.recordedSnapshots.isEmpty, "Initial check must wait for in-flight UA evaluation rather than sending nil")

        slowWebView.completePendingUserAgentEvaluations()
        await concurrentRefresh.value
        try await eventuallyCondition { completedCount == 1 }

        XCTAssertEqual(slowWebView.evaluateCount, 1)
        XCTAssertEqual(handle.recordedSnapshots.first?.userAgent, "FlareSlowIOSUA/2.0")
    }

    func testMangaReaderPrefetcherPreservesInFlightAcrossTurnsSkipsMemoryCacheAndCancelsOnRevision() async throws {
        func makeMedia(_ id: String) -> UiMediaImage {
            UiMediaImage(
                url: "https://manga.example/prefetch/\(id).jpg",
                previewUrl: "https://manga.example/prefetch/\(id).jpg",
                description: id,
                height: 1400,
                width: 1000,
                sensitive: false,
                customHeaders: nil,
                proxy: ProxyRef.Global.shared
            )
        }

        // Verify priority ordering [+1, +2, +3, +4, +5, +6, -1, -2] deduplicated by cacheKey
        let media = (0..<12).map { makeMedia("p\($0)") }
        let pages = media.enumerated().map { index, item in
            ReaderPageState(
                id: "page-\(index)",
                index: Int32(index),
                status: PageMediaStatusReady(original: item, displayed: item),
                aspectRatio: nil
            )
        }
        let state = FakeMangaReaderState(
            direction: .ltr,
            pages: pages,
            slots: pages.map { ReaderSlotSingle(pageIndex: $0.index) }
        )
        state.currentPageIndex = 3
        state.prefetchMedia = [media[4], media[11]] // media[4] duplicates +1; media[11] is unique tail
        let ordered = MangaReaderPrefetcher.targetMedia(state: state)
        let expectedKeys = [
            media[4].cacheKey,
            media[5].cacheKey,
            media[6].cacheKey,
            media[7].cacheKey,
            media[8].cacheKey,
            media[9].cacheKey,
            media[2].cacheKey,
            media[1].cacheKey,
            media[11].cacheKey,
        ]
        XCTAssertEqual(ordered.map(\.cacheKey), expectedKeys)

        @MainActor
        final class Recorder {
            var startedKeys: [String] = []
            var cancelledKeys: [String] = []
            var optionsByKey: [String: KingfisherOptionsInfo] = [:]
            var activeCount = 0
            var peakConcurrency = 0
            var continuations: [String: CheckedContinuation<Void, Never>] = [:]
            let cachedKeys: Set<String>

            init(cachedKeys: Set<String>) {
                self.cachedKeys = cachedKeys
            }

            func recordStart(key: String, options: KingfisherOptionsInfo) -> String {
                startedKeys.append(key)
                optionsByKey[key] = options
                activeCount += 1
                peakConcurrency = max(peakConcurrency, activeCount)
                return "\(key)#\(startedKeys.filter { $0 == key }.count)"
            }

            func recordFinish() {
                activeCount -= 1
            }

            func recordCancel(key: String, token: String) {
                cancelledKeys.append(key)
                continuations.removeValue(forKey: token)?.resume()
            }
        }

        let recorder = Recorder(cachedKeys: [media[1].cacheKey])
        let prefetcher = MangaReaderPrefetcher(
            isMemoryCached: { recorder.cachedKeys.contains($0) },
            retrieveMedia: { item, options in
                let key = item.cacheKey
                let token = recorder.recordStart(key: key, options: options)
                await withTaskCancellationHandler {
                    await withCheckedContinuation { continuation in
                        if Task.isCancelled {
                            continuation.resume()
                        } else {
                            recorder.continuations[token] = continuation
                        }
                    }
                } onCancel: {
                    Task { @MainActor in
                        recorder.recordCancel(key: key, token: token)
                    }
                }
                recorder.recordFinish()
            }
        )

        // p1 is memory-cached -> skipped; p2, p3, p4, p5 start (max concurrency 4)
        prefetcher.update(targets: [media[1], media[2], media[3], media[4], media[5]], displayScale: 3, revision: 1)
        await Task.yield()
        try await Task.sleep(for: .milliseconds(20))
        XCTAssertLessThanOrEqual(recorder.peakConcurrency, 4)
        XCTAssertFalse(recorder.startedKeys.contains(media[1].cacheKey), "Memory-cached item must be skipped")
        XCTAssertEqual(recorder.startedKeys.count, 4)

        // Advance page: p2 and p3 remain in targets while suspended -> must NOT cancel or restart
        prefetcher.update(targets: [media[2], media[3], media[4], media[5], media[6]], displayScale: 3, revision: 1)
        try await Task.sleep(for: .milliseconds(20))
        XCTAssertTrue(recorder.cancelledKeys.isEmpty, "In-flight items still in target window must not be cancelled")
        XCTAssertEqual(recorder.startedKeys.filter { $0 == media[2].cacheKey }.count, 1)
        XCTAssertEqual(recorder.startedKeys.filter { $0 == media[3].cacheKey }.count, 1)

        // Evict p2 and p3 from target window -> p2 and p3 ARE cancelled (p6 starts)
        prefetcher.update(targets: [media[4], media[5], media[6]], displayScale: 3, revision: 1)
        try await Task.sleep(for: .milliseconds(30))
        XCTAssertTrue(recorder.cancelledKeys.contains(media[2].cacheKey), "Evicted item p2 must be cancelled")
        XCTAssertTrue(recorder.cancelledKeys.contains(media[3].cacheKey), "Evicted item p3 must be cancelled")
        XCTAssertEqual(recorder.startedKeys.filter { $0 == media[6].cacheKey }.count, 1)

        // Increment revision to 2 with same targets -> active rev 1 tasks cancelled and restarted
        let rev1Starts = recorder.startedKeys.count
        prefetcher.update(targets: [media[4], media[5], media[6]], displayScale: 3, revision: 2)
        try await Task.sleep(for: .milliseconds(30))
        XCTAssertTrue(recorder.cancelledKeys.contains(media[4].cacheKey))
        XCTAssertTrue(recorder.cancelledKeys.contains(media[5].cacheKey))
        XCTAssertTrue(recorder.cancelledKeys.contains(media[6].cacheKey))
        XCTAssertEqual(recorder.startedKeys.count, rev1Starts + 3)

        // Owned session-scoped translated export files must be prefetched with .cacheMemoryOnly; remote URLs must not.
        prefetcher.cancelAll()
        try await Task.sleep(for: .milliseconds(20))
        let ownedURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("translated-exports", isDirectory: true)
            .appendingPathComponent(UUID().uuidString, isDirectory: true)
            .appendingPathComponent("owned.png")
        XCTAssertTrue(ImageTranslationExportFile.isOwned(ownedURL))
        let ownedMedia = UiMediaImage(
            url: ownedURL.absoluteString,
            previewUrl: ownedURL.absoluteString,
            description: "owned",
            height: 1400,
            width: 1000,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Global.shared
        )
        prefetcher.update(targets: [ownedMedia, media[2]], displayScale: 3, revision: 3)
        try await Task.sleep(for: .milliseconds(30))
        let ownedOptions = try XCTUnwrap(recorder.optionsByKey[ownedMedia.cacheKey])
        let remoteOptions = try XCTUnwrap(recorder.optionsByKey[media[2].cacheKey])
        XCTAssertTrue(
            KingfisherParsedOptionsInfo(ownedOptions).cacheMemoryOnly,
            "Session-scoped translated export URLs must prefetch with .cacheMemoryOnly"
        )
        XCTAssertFalse(
            KingfisherParsedOptionsInfo(remoteOptions).cacheMemoryOnly,
            "Ordinary remote URLs must not prefetch with .cacheMemoryOnly"
        )

        prefetcher.cancelAll()
        try await Task.sleep(for: .milliseconds(20))
    }

    func testReaderPageCellRendersMemoryCachedStaticImageWithoutSpinnerAndPreservesTranslatingAndGifPaths() async throws {
        let suffix = UUID().uuidString
        let page0Media = UiMediaImage(
            url: "https://manga.example/ch-frame0/page0-\(suffix).png",
            previewUrl: "https://manga.example/ch-frame0/page0-\(suffix).png",
            description: "Page 0",
            height: 140,
            width: 100,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Global.shared
        )
        let page1Media = UiMediaImage(
            url: "https://manga.example/ch-frame0/page1-\(suffix).png",
            previewUrl: "https://manga.example/ch-frame0/page1-\(suffix).png",
            description: "Page 1",
            height: 140,
            width: 100,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Global.shared
        )
        let page2Gif = UiMediaGif(
            url: "https://manga.example/ch-frame0/page2-\(suffix).gif",
            previewUrl: "https://manga.example/ch-frame0/page2-\(suffix).gif",
            description: "Page 2 GIF",
            height: 140,
            width: 100,
            customHeaders: nil,
            proxy: ProxyRef.Global.shared
        )

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let cachedImage = UIGraphicsImageRenderer(size: CGSize(width: 100, height: 140), format: format).image { ctx in
            UIColor.systemBlue.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 100, height: 140))
        }
        let minimalGifBytes = Data([
            0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00, 0x80, 0x00, 0x00,
            0x00, 0x00, 0x00, 0xFF, 0xFF, 0xFF, 0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00,
            0x01, 0x00, 0x00, 0x02, 0x02, 0x44, 0x01, 0x00,
            0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x02, 0x02, 0x4C, 0x01, 0x00, 0x3B,
        ])

        try await KingfisherManager.shared.cache.store(cachedImage, forKey: page0Media.cacheKey, toDisk: false)
        try await KingfisherManager.shared.cache.store(cachedImage, forKey: page1Media.cacheKey, toDisk: false)
        try await KingfisherManager.shared.cache.store(cachedImage, forKey: page2Gif.cacheKey, toDisk: false)
        try await KingfisherManager.shared.cache.storeToDisk(minimalGifBytes, forKey: page2Gif.cacheKey)
        defer {
            KingfisherManager.shared.cache.removeImage(forKey: page0Media.cacheKey, fromDisk: false)
            KingfisherManager.shared.cache.removeImage(forKey: page1Media.cacheKey, fromDisk: false)
            Task { try? await KingfisherManager.shared.cache.removeImage(forKey: page2Gif.cacheKey) }
        }

        let translationState = StatefulIOSImageTranslationState()
        translationState.itemsByURL[page1Media.url] = ImageTranslationItem(
            loading: true,
            translated: nil,
            showingTranslated: false,
            error: nil,
            previous: nil,
            previousWasShown: false,
            errorDetails: nil,
            errorDetailsVisible: false
        )

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        // page0: cached static image -> zero UIActivityIndicatorView on frame 0 and reports (100, 140)
        let page0State = FakeMangaReaderState(
            direction: .ltr,
            pages: [
                ReaderPageState(
                    id: "p0",
                    index: 0,
                    status: PageMediaStatusReady(original: page0Media, displayed: page0Media),
                    aspectRatio: KotlinFloat(value: 100.0 / 140.0)
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)],
            imageTranslation: translationState
        )
        window.rootViewController = UIHostingController(
            rootView: MangaReaderCanvas(state: page0State, hudVisible: false, onToggleHud: {})
        )
        window.makeKeyAndVisible()
        window.layoutIfNeeded()
        XCTAssertEqual(
            countSubviews(ofType: UIActivityIndicatorView.self, in: window),
            0,
            "Cached static page0 must render without any spinner on frame 0"
        )
        try await eventually(window: window) {
            guard let dims = page0State.loadedPageDimensions["p0"] else { return false }
            return dims.width == 100 && dims.height == 140
        }

        // page1: cached static image while translating -> UIActivityIndicatorView IS visible
        let page1State = FakeMangaReaderState(
            direction: .ltr,
            pages: [
                ReaderPageState(
                    id: "p1",
                    index: 0,
                    status: PageMediaStatusReady(original: page1Media, displayed: page1Media),
                    aspectRatio: KotlinFloat(value: 100.0 / 140.0)
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)],
            imageTranslation: translationState
        )
        window.rootViewController = UIHostingController(
            rootView: MangaReaderCanvas(state: page1State, hudVisible: false, onToggleHud: {})
        )
        window.layoutIfNeeded()
        try await eventually(window: window) {
            !self.visibleSubviews(ofType: UIActivityIndicatorView.self, in: window).isEmpty
        }

        // page2: cached UiMediaGif -> renders through KFAnimatedImage (AnimatedImageView), NOT static Image(uiImage:)
        let page2State = FakeMangaReaderState(
            direction: .ltr,
            pages: [
                ReaderPageState(
                    id: "p2",
                    index: 0,
                    status: PageMediaStatusReady(original: page2Gif, displayed: page2Gif),
                    aspectRatio: KotlinFloat(value: 100.0 / 140.0)
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)],
            imageTranslation: translationState
        )
        window.rootViewController = UIHostingController(
            rootView: MangaReaderCanvas(state: page2State, hudVisible: false, onToggleHud: {})
        )
        window.layoutIfNeeded()
        try await eventually(window: window) {
            self.descendants(window).contains { $0 is AnimatedImageView }
        }
    }

    func testMediaCacheMaintenanceMemoryCostLimitPolicy() {
        XCTAssertEqual(
            MediaCacheMaintenance.memoryCostLimit(forPhysicalMemory: 4 * 1024 * 1024 * 1024),
            192 * 1024 * 1024
        )
        XCTAssertEqual(
            MediaCacheMaintenance.memoryCostLimit(forPhysicalMemory: 512 * 1024 * 1024),
            512 * 1024 * 1024 / 5
        )
    }

    func testProxyMediaImagesSeparatesHeaderCacheByFullURLAndGuardsInvalidationGeneration() async throws {
        let baseSnapshot = try await ProxyNetwork.shared.snapshot(ref: ProxyRef.Global.shared)
        var routeFetchCount = 0
        var headerFetchURLs: [String] = []
        var suspendNextHeaderFetch = false
        var suspendedHeaderContinuation: CheckedContinuation<[String: String], Never>?
        var currentTime = Date(timeIntervalSince1970: 1_000)

        let proxyImages = ProxyMediaImages(
            observeChanges: false,
            fetchRoute: { _ in
                routeFetchCount += 1
                return baseSnapshot
            },
            fetchAccountHeaders: { url, _ in
                headerFetchURLs.append(url)
                if suspendNextHeaderFetch {
                    suspendNextHeaderFetch = false
                    return await withCheckedContinuation { continuation in
                        suspendedHeaderContinuation = continuation
                    }
                }
                if url.contains("/2/mss/msget") {
                    return ["Authorization": "Bearer dm-secret"]
                }
                return [:]
            },
            now: { currentTime }
        )

        let dmMedia = UiMediaImage(
            url: "https://attachment.api.weibo.com/2/mss/msget?fid=1",
            proxy: ProxyRef.Global.shared
        )
        let otherSameHostMedia = UiMediaImage(
            url: "https://attachment.api.weibo.com/public/banner.jpg",
            proxy: ProxyRef.Global.shared
        )
        let dmURL = try XCTUnwrap(URL(string: dmMedia.url))
        let otherURL = try XCTUnwrap(URL(string: otherSameHostMedia.url))

        // Distinct paths on the same host share the cached route but never share account headers.
        let preparedDM = try await proxyImages.prepare(dmMedia)
        let preparedOther = try await proxyImages.prepare(otherSameHostMedia)
        XCTAssertEqual(routeFetchCount, 1)
        XCTAssertEqual(headerFetchURLs, [dmMedia.url, otherSameHostMedia.url])
        XCTAssertEqual(
            preparedDM.requestModifier.modified(for: URLRequest(url: dmURL))?.value(forHTTPHeaderField: "Authorization"),
            "Bearer dm-secret"
        )
        XCTAssertNil(
            preparedOther.requestModifier.modified(for: URLRequest(url: otherURL))?.value(forHTTPHeaderField: "Authorization")
        )

        // Repeating the exact same URL within TTL hits both route and account header caches.
        _ = try await proxyImages.prepare(dmMedia)
        XCTAssertEqual(routeFetchCount, 1)
        XCTAssertEqual(headerFetchURLs.count, 2)

        // Advancing past accountHeadersTTL refreshes account headers even without a proxy revision change.
        currentTime.addTimeInterval(ProxyMediaImages.accountHeadersTTL + 1)
        _ = try await proxyImages.prepare(dmMedia)
        XCTAssertEqual(routeFetchCount, 1)
        XCTAssertEqual(headerFetchURLs.count, 3)

        // Explicit invalidation increments generation and forces fresh route + header fetches.
        proxyImages.invalidatePreparationCache()
        XCTAssertEqual(proxyImages.routeCacheCount, 0)
        XCTAssertEqual(proxyImages.accountHeadersCacheCount, 0)
        _ = try await proxyImages.prepare(dmMedia)
        XCTAssertEqual(routeFetchCount, 2)
        XCTAssertEqual(headerFetchURLs.count, 4)

        // In-flight prepare crossing invalidatePreparationCache() must not repopulate the new generation.
        let staleTarget = UiMediaImage(
            url: "https://attachment.api.weibo.com/2/mss/msget?fid=stale",
            proxy: ProxyRef.Global.shared
        )
        suspendNextHeaderFetch = true
        let staleTask = Task { try await proxyImages.prepare(staleTarget) }
        try await eventuallyCondition { suspendedHeaderContinuation != nil }
        proxyImages.invalidatePreparationCache()
        suspendedHeaderContinuation?.resume(returning: ["Authorization": "Bearer stale"])
        _ = try await staleTask.value
        XCTAssertEqual(proxyImages.accountHeadersCacheCount, 0)

        // Account headers cache stays bounded at <= 256 entries.
        for index in 0..<270 {
            let item = UiMediaImage(
                url: "https://attachment.api.weibo.com/public/\(index).jpg",
                proxy: ProxyRef.Global.shared
            )
            _ = try await proxyImages.prepare(item)
        }
        XCTAssertLessThanOrEqual(proxyImages.accountHeadersCacheCount, 256)
    }

    func testIOSMangaZoneTapPolicyZeroDelayEdgesZoomedResetAndInteractiveCardYield() {
        XCTAssertFalse(
            IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 80, containerWidth: 400, isZoomed: false),
            "Left 30% edge while unzoomed must bypass double-tap wait for 0 ms single tap"
        )
        XCTAssertFalse(
            IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 350, containerWidth: 400, isZoomed: false),
            "Right 30% edge while unzoomed must bypass double-tap wait for 0 ms single tap"
        )
        XCTAssertTrue(
            IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 200, containerWidth: 400, isZoomed: false),
            "Center 40% zone while unzoomed must allow double-tap zoom"
        )
        XCTAssertTrue(
            IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 40, containerWidth: 400, isZoomed: true),
            "Left edge while zoomed must allow double-tap reset"
        )
        XCTAssertTrue(
            IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 360, containerWidth: 400, isZoomed: true),
            "Right edge while zoomed must allow double-tap reset"
        )

        let cardFrames: [String: CGRect] = ["err": CGRect(x: 100, y: 240, width: 200, height: 120)]
        XCTAssertTrue(
            IOSMangaZoneTapPolicy.shouldTapRecognizerYield(
                pointInCanvas: CGPoint(x: 200, y: 300),
                interactiveFrames: cardFrames,
                hitsUIControl: false
            ),
            "Touch inside interactive error card must yield zone-tap recognizer"
        )
        XCTAssertTrue(
            IOSMangaZoneTapPolicy.shouldTapRecognizerYield(
                pointInCanvas: CGPoint(x: 96, y: 300),
                interactiveFrames: cardFrames,
                hitsUIControl: false
            ),
            "Touch within 6pt margin around interactive card must yield zone-tap recognizer"
        )
        XCTAssertFalse(
            IOSMangaZoneTapPolicy.shouldTapRecognizerYield(
                pointInCanvas: CGPoint(x: 40, y: 300),
                interactiveFrames: cardFrames,
                hitsUIControl: false
            ),
            "Touch outside interactive card on left 30% must still trigger page turn"
        )
        XCTAssertTrue(
            IOSMangaZoneTapPolicy.shouldTapRecognizerYield(
                pointInCanvas: CGPoint(x: 40, y: 300),
                interactiveFrames: [:],
                hitsUIControl: true
            ),
            "Touch hitting a UIControl ancestor must always yield zone-tap recognizer"
        )
    }

    func testReaderTapTurnIsImmediateWithoutAnimationAndRapidEdgeTapsNeverZoom() async throws {
        let fakeState = FakeMangaReaderState(
            direction: .ltr,
            pages: makeSamplePages(count: 5),
            slots: (0..<5).map { ReaderSlotSingle(pageIndex: Int32($0)) }
        )
        let controller = MangaReaderInteractionController()
        let hostModel = ReaderTestHostModel(state: fakeState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 400, height: 700)
        window.rootViewController = UIHostingController(rootView: ReaderCanvasTestHostView(model: hostModel))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) {
            controller.isBound && hostModel.pageFrames[0] != nil
        }
        let scrollView = try XCTUnwrap(findHorizontalPagingScrollView(in: window))
        try await eventually(window: window) {
            abs(scrollView.bounds.width - 400) <= 1.5 &&
                abs(scrollView.contentSize.width - 2000) <= 2.5
        }
        XCTAssertFalse(
            scrollView.delaysContentTouches,
            "Paged UIScrollView must disable delaysContentTouches for instant taps"
        )

        let (tapScrollView, singleTap, doubleTap, coordinator) = try XCTUnwrap(
            findZoneTapHost(in: window),
            "Expected IOSMangaZoneTapCoordinator recognizers attached to paged UIScrollView"
        )
        XCTAssertTrue(tapScrollView === scrollView)
        XCTAssertEqual(singleTap.numberOfTapsRequired, 1)
        XCTAssertEqual(doubleTap.numberOfTapsRequired, 2)
        for recognizer in [singleTap, doubleTap] {
            XCTAssertFalse(recognizer.cancelsTouchesInView)
            XCTAssertFalse(recognizer.delaysTouchesBegan)
            XCTAssertFalse(recognizer.delaysTouchesEnded)
        }
        XCTAssertTrue(coordinator.gestureRecognizer(singleTap, shouldRequireFailureOf: doubleTap))
        XCTAssertFalse(coordinator.gestureRecognizer(singleTap, shouldRecognizeSimultaneouslyWith: scrollView.panGestureRecognizer))

        let coordView = try XCTUnwrap(controller.canvasCoordinateView)
        XCTAssertEqual(coordView.bounds.size, CGSize(width: 400, height: 700))

        // Nil canvasCoordinateView must reject touches instead of falling back to scrolled UIScrollView coordinates.
        controller.canvasCoordinateView = nil
        XCTAssertFalse(coordinator.gestureRecognizer(singleTap, shouldReceive: UITouch()))
        controller.canvasCoordinateView = coordView

        // Unzoomed edge point (x = 40 / 400): doubleTap rejects for 0 ms singleTap.
        XCTAssertFalse(
            coordinator.shouldReceive(
                doubleTap,
                pointInCanvas: CGPoint(x: 40, y: 350),
                canvasBounds: coordView.bounds,
                touchView: nil
            )
        )
        XCTAssertTrue(
            coordinator.shouldReceive(
                singleTap,
                pointInCanvas: CGPoint(x: 40, y: 350),
                canvasBounds: coordView.bounds,
                touchView: nil
            )
        )

        // Zoomed edge point (x = 40 / 400): doubleTap accepts so zoomed reset works from edge zones.
        controller.handleDoubleTap(at: CGPoint(x: 200, y: 350))
        try await eventually(window: window) { controller.isZoomed }
        XCTAssertTrue(
            coordinator.shouldReceive(
                doubleTap,
                pointInCanvas: CGPoint(x: 40, y: 350),
                canvasBounds: coordView.bounds,
                touchView: nil
            )
        )
        XCTAssertTrue(controller.handleKey(.escape))
        try await eventually(window: window) { !controller.isZoomed }

        for expectedSlot in 1...3 {
            controller.handleTap(at: CGPoint(x: 360, y: 350), in: CGSize(width: 400, height: 700))
            XCTAssertEqual(fakeState.currentSlotIndex, Int32(expectedSlot))
            XCTAssertEqual(controller.activeZoomScale, 1.0, accuracy: 0.001)
            XCTAssertEqual(
                scrollView.contentOffset.x,
                CGFloat(expectedSlot) * 400,
                accuracy: 1.5,
                "Expected synchronous contentOffset.x jump to \(expectedSlot * 400) immediately after tap \(expectedSlot)"
            )
        }
    }

    func testReaderErrorAndBoundaryCardsReportInteractiveFramesAndDeduplicateBoundaryTitle() async throws {
        let nextChapter = UiMangaChapter(
            id: "ch-13",
            title: "Chapter 13: Dawn",
            subtitle: nil,
            uploadedAt: nil,
            locked: false,
            url: nil
        )
        let boundaryCard = MangaBoundaryCardView(
            boundary: ChapterBoundaryUnlocked(chapter: nextChapter, startFromEnd: false),
            isPrevious: false,
            isStandaloneLocked: false,
            onOpenUnlocked: { _ in },
            onOpenLockedUrl: { _ in },
            actionIdentifier: "manga_boundary_next_action"
        )
        // ImageRenderer omits PDF text under SwiftUI Material backgrounds, so inspect cardContent directly.
        let boundaryText = try renderPDFText(
            boundaryCard.cardContent,
            width: 400,
            height: 400
        )
        let titleOccurrences = boundaryText.components(separatedBy: "Chapter 13: Dawn").count - 1
        XCTAssertEqual(
            titleOccurrences,
            1,
            "Expected unlocked boundary title to appear exactly once, got \(titleOccurrences) in:\n\(boundaryText)"
        )
        let expectedEyebrow = FlareAppleUILocalization.string("manga_reader_next_chapter", fallback: "Next chapter")
        XCTAssertTrue(
            boundaryText.precomposedStringWithCompatibilityMapping.contains(
                expectedEyebrow.precomposedStringWithCompatibilityMapping
            ),
            "Expected boundary eyebrow '\(expectedEyebrow)' in:\n\(boundaryText)"
        )

        let failedState = FakeMangaReaderState(
            direction: .ltr,
            pages: [
                ReaderPageState(
                    id: "failed-p0",
                    index: 0,
                    status: PageMediaStatusFailed(error: KotlinThrowable(message: "Network timeout")),
                    aspectRatio: nil
                ),
            ],
            slots: [ReaderSlotSingle(pageIndex: 0)]
        )
        let controller = MangaReaderInteractionController()
        let hostModel = ReaderTestHostModel(state: failedState, controller: controller)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 400, height: 700)
        window.rootViewController = UIHostingController(rootView: ReaderCanvasTestHostView(model: hostModel))
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) {
            controller.isBound &&
                controller.pageRetryHandlers["failed-p0"] != nil &&
                !(hostModel.interactiveFrames["error_failed-p0"]?.isEmpty ?? true)
        }
        let errorFrame = try XCTUnwrap(hostModel.interactiveFrames["error_failed-p0"])
        XCTAssertFalse(errorFrame.isEmpty)
        XCTAssertGreaterThan(errorFrame.width, 100)
        XCTAssertLessThan(errorFrame.width, 400)
        XCTAssertTrue(
            IOSMangaZoneTapPolicy.shouldTapRecognizerYield(
                pointInCanvas: CGPoint(x: errorFrame.midX, y: errorFrame.midY),
                interactiveFrames: hostModel.interactiveFrames,
                hitsUIControl: false
            )
        )
        XCTAssertEqual(controller.interactiveFrames["error_failed-p0"], errorFrame)

        let (_, errorSingleTap, errorDoubleTap, errorCoordinator) = try XCTUnwrap(
            findZoneTapHost(in: window),
            "Expected IOSMangaZoneTapCoordinator recognizers on error page UIScrollView"
        )
        let errorCoordView = try XCTUnwrap(controller.canvasCoordinateView)
        XCTAssertFalse(
            errorCoordinator.shouldReceive(
                errorSingleTap,
                pointInCanvas: CGPoint(x: errorFrame.midX, y: errorFrame.midY),
                canvasBounds: errorCoordView.bounds,
                touchView: nil
            )
        )
        XCTAssertFalse(
            errorCoordinator.shouldReceive(
                errorDoubleTap,
                pointInCanvas: CGPoint(x: errorFrame.midX, y: errorFrame.midY),
                canvasBounds: errorCoordView.bounds,
                touchView: nil
            )
        )
        XCTAssertTrue(
            errorCoordinator.shouldReceive(
                errorSingleTap,
                pointInCanvas: CGPoint(x: 10, y: errorFrame.midY),
                canvasBounds: errorCoordView.bounds,
                touchView: nil
            )
        )
        XCTAssertFalse(
            errorCoordinator.shouldReceive(
                errorDoubleTap,
                pointInCanvas: CGPoint(x: 10, y: errorFrame.midY),
                canvasBounds: errorCoordView.bounds,
                touchView: nil
            )
        )

        XCTAssertTrue(controller.triggerPageRetryForTesting(pageId: "failed-p0"))
        try await eventually(window: window) {
            failedState.retriedPages.contains { $0.0 == "failed-p0" && $0.1 == nil }
        }

        let boundaryState = FakeMangaReaderState(
            direction: .ltr,
            pages: makeSamplePages(count: 1),
            slots: [ReaderSlotSingle(pageIndex: 0)],
            nextBoundary: ChapterBoundaryUnlocked(chapter: nextChapter, startFromEnd: false)
        )
        boundaryState.activeChapterId = "ch-12"
        hostModel.setState(boundaryState)
        try await eventually(window: window) {
            controller.isBound &&
                controller.pageRetryHandlers["failed-p0"] == nil &&
                hostModel.interactiveFrames["error_failed-p0"] == nil &&
                hostModel.pageFrames[0] != nil
        }
        controller.scrollToBoundary(isNext: true)
        try await eventually(window: window) {
            controller.isOnNextBoundaryPage &&
                !(hostModel.interactiveFrames["boundary_manga_boundary_next_action"]?.isEmpty ?? true)
        }
        let boundaryFrame = try XCTUnwrap(hostModel.interactiveFrames["boundary_manga_boundary_next_action"])
        XCTAssertGreaterThan(boundaryFrame.width, 100)
        XCTAssertLessThan(boundaryFrame.width, 400)
        XCTAssertEqual(controller.interactiveFrames["boundary_manga_boundary_next_action"], boundaryFrame)
    }

    private func eventuallyCondition(
        timeout: TimeInterval = 15,
        _ condition: @MainActor () -> Bool,
        file: StaticString = #filePath,
        line: UInt = #line
    ) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition(), Date() < deadline {
            try await Task.sleep(for: .milliseconds(15))
        }
        XCTAssertTrue(condition(), file: file, line: line)
    }

    private func makeRichSynopsis(_ paragraphs: [String]) -> UiRichText {
        let style = RenderTextStyle(
            link: nil,
            bold: false,
            italic: false,
            strikethrough: false,
            monospace: false,
            code: false,
            underline: false,
            small: false,
            time: false,
            imageLink: nil
        )
        let blocks: [RenderContent] = paragraphs.map {
            RenderContent.Text(runs: [RenderRun.Text(text: $0, style: style)], block: RenderBlockStyle())
        }
        let raw = paragraphs.joined(separator: "\n")
        return UiRichText(renderRuns: blocks, isRtl: false, raw: raw, innerText: raw, imageUrls: [])
    }

    private func renderPDFText<V: View>(_ view: V, width: CGFloat, height: CGFloat) throws -> String {
        let content = view.frame(width: width, height: height)
        let data = NSMutableData()
        let consumer = try XCTUnwrap(CGDataConsumer(data: data))
        var bounds = CGRect(x: 0, y: 0, width: width, height: height)
        let context = try XCTUnwrap(CGContext(consumer: consumer, mediaBox: &bounds, nil))
        context.beginPDFPage(nil)
        ImageRenderer(content: content).render { _, draw in draw(context) }
        context.endPDFPage()
        context.closePDF()
        return try XCTUnwrap(PDFDocument(data: data as Data)?.string)
    }

    private func countSubviews<T: UIView>(ofType type: T.Type, in root: UIView) -> Int {
        let own = root is T ? 1 : 0
        return own + root.subviews.reduce(0) { $0 + countSubviews(ofType: type, in: $1) }
    }

    private func visibleSubviews<T: UIView>(ofType type: T.Type, in root: UIView) -> [T] {
        descendants(root).compactMap { $0 as? T }.filter { view in
            guard view.window != nil, view.bounds.width > 0, view.bounds.height > 0 else { return false }
            var current: UIView? = view
            while let node = current {
                if node.isHidden || node.alpha <= 0.01 {
                    return false
                }
                current = node.superview
            }
            return true
        }
    }

    private func descendants(_ view: UIView) -> [UIView] { [view] + view.subviews.flatMap(descendants) }

    private func menuForBarButtonItem(_ item: UIBarButtonItem) -> UIMenu? {
        if let menu = item.menu { return menu }
        if let customView = item.customView {
            return descendants(customView).compactMap { ($0 as? UIButton)?.menu }.first
        }
        return nil
    }

    private func flattenMenuActions(from menu: UIMenu?) -> [UIAction] {
        guard let menu else { return [] }
        var actions: [UIAction] = []
        for child in menu.children {
            if let action = child as? UIAction {
                actions.append(action)
            } else if let submenu = child as? UIMenu {
                actions.append(contentsOf: flattenMenuActions(from: submenu))
            }
        }
        return actions
    }

    private func findHorizontalPagingScrollView(in root: UIView) -> UIScrollView? {
        if let scrollView = root as? UIScrollView,
           scrollView.bounds.width >= 300,
           scrollView.contentSize.width > scrollView.bounds.width + 10 {
            return scrollView
        }
        for subview in root.subviews {
            if let found = findHorizontalPagingScrollView(in: subview) {
                return found
            }
        }
        return nil
    }

    private func findZoneTapHost(
        in root: UIView
    ) -> (UIScrollView, UITapGestureRecognizer, UITapGestureRecognizer, IOSMangaZoneTapCoordinator)? {
        if let scrollView = root as? UIScrollView,
           let recognizers = scrollView.gestureRecognizers {
            var singleTap: UITapGestureRecognizer?
            var doubleTap: UITapGestureRecognizer?
            var coordinator: IOSMangaZoneTapCoordinator?
            for recognizer in recognizers {
                guard let tap = recognizer as? UITapGestureRecognizer,
                      let delegate = tap.delegate as? IOSMangaZoneTapCoordinator else { continue }
                coordinator = delegate
                if tap.numberOfTapsRequired == 1 {
                    singleTap = tap
                } else if tap.numberOfTapsRequired == 2 {
                    doubleTap = tap
                }
            }
            if let singleTap, let doubleTap, let coordinator {
                return (scrollView, singleTap, doubleTap, coordinator)
            }
        }
        for subview in root.subviews {
            if let found = findZoneTapHost(in: subview) {
                return found
            }
        }
        return nil
    }

    private func simulateUserHorizontalScroll(_ scrollView: UIScrollView, pageDelta: Int, controller: MangaReaderInteractionController) async {
        let pageWidth = max(scrollView.bounds.width, 1)
        let maxX = max(scrollView.contentSize.width - pageWidth, 0)
        let nextX = min(max(scrollView.contentOffset.x + CGFloat(pageDelta) * pageWidth, 0), maxX)
        controller.processPanGestureStateForTesting(.began)
        scrollView.delegate?.scrollViewWillBeginDragging?(scrollView)
        controller.processPanGestureStateForTesting(.changed)
        scrollView.setContentOffset(CGPoint(x: nextX, y: 0), animated: false)
        scrollView.window?.layoutIfNeeded()
        try? await Task.sleep(for: .milliseconds(25))
        var target = CGPoint(x: nextX, y: 0)
        scrollView.delegate?.scrollViewWillEndDragging?(scrollView, withVelocity: .zero, targetContentOffset: &target)
        scrollView.delegate?.scrollViewDidEndDragging?(scrollView, willDecelerate: false)
        controller.processPanGestureStateForTesting(.ended)
    }

    private func eventually(
        window: UIWindow,
        _ condition: () -> Bool,
        file: StaticString = #filePath,
        line: UInt = #line
    ) async throws {
        let deadline = Date().addingTimeInterval(5)
        while !condition(), Date() < deadline {
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(15))
        }
        XCTAssertTrue(condition(), file: file, line: line)
    }
}

@MainActor
@Observable
private final class ReaderTestHostModel {
    var snapshot: any MangaReaderPresenterState
    let controller: MangaReaderInteractionController
    let deferSnapshotDelivery: Bool
    var hudVisible = true
    var isOverlayPresented = false
    var pageFrames: [Int: CGRect] = [:]
    var interactiveFrames: [String: CGRect] = [:]
    var retryPageIds: Set<String> = []
    var scrubberLeadingLabelFrame: CGRect?
    var scrubberTrailingLabelFrame: CGRect?
    var chromeFrames = IOSMangaReaderChromeFrames()
    private var stateGeneration = 0

    init(
        state: FakeMangaReaderState,
        controller: MangaReaderInteractionController,
        deferSnapshotDelivery: Bool = false
    ) {
        self.snapshot = IOSMangaStateSnapshot(backing: state)
        self.controller = controller
        self.deferSnapshotDelivery = deferSnapshotDelivery
        bindMutationCallback(to: state)
    }

    func setState(_ next: FakeMangaReaderState) {
        stateGeneration += 1
        retryPageIds.removeAll()
        snapshot = IOSMangaStateSnapshot(backing: next)
        bindMutationCallback(to: next)
    }

    private func bindMutationCallback(to state: FakeMangaReaderState) {
        let boundGeneration = stateGeneration
        state.onStateMutated = { [weak self, weak state] in
            guard let self, let state else { return }
            if self.deferSnapshotDelivery {
                let captured = IOSMangaStateSnapshot(backing: state)
                Task { @MainActor [weak self] in
                    guard let self, self.stateGeneration == boundGeneration else { return }
                    self.snapshot = captured
                }
            } else {
                self.snapshot = IOSMangaStateSnapshot(backing: state)
            }
        }
    }
}

@MainActor
private final class IOSMangaStateSnapshot: NSObject, MangaReaderPresenterState {
    private let backing: FakeMangaReaderState
    let mangaTitle: String
    let chapterTitle: String
    let chapterUrl: String?
    let activeChapterId: String
    let loadState: UiState<KotlinUnit>
    let pages: [ReaderPageState]
    let slots: [any ReaderSlot]
    let currentPageIndex: Int32
    let currentSlotIndex: Int32
    let direction: MangaReadingDirection
    let doublePageSpread: Bool
    let spreadCoverSinglePage: Bool
    let previousBoundary: any ChapterBoundary
    let nextBoundary: any ChapterBoundary
    let prefetchMedia: [UiMediaImage]
    let imageTranslation: any ImageTranslationPresenterState
    let chapterGroups: [UiMangaChapterGroup]
    let selectedChapterGroupId: String?
    let chapterSortDescending: Bool
    let chapterItems: [ReaderChapterItem]
    let webtoonConstrainWidthOnWideScreen: Bool
    let volumeKeysNavigation: Bool
    let lockedChapter: ChapterBoundaryLocked?

    init(backing: FakeMangaReaderState) {
        self.backing = backing
        self.mangaTitle = backing.mangaTitle
        self.chapterTitle = backing.chapterTitle
        self.chapterUrl = backing.chapterUrl
        self.activeChapterId = backing.activeChapterId
        self.loadState = backing.loadState
        self.pages = backing.pages
        self.slots = backing.slots
        self.currentPageIndex = backing.currentPageIndex
        self.currentSlotIndex = backing.currentSlotIndex
        self.direction = backing.direction
        self.doublePageSpread = backing.doublePageSpread
        self.spreadCoverSinglePage = backing.spreadCoverSinglePage
        self.previousBoundary = backing.previousBoundary
        self.nextBoundary = backing.nextBoundary
        self.prefetchMedia = backing.prefetchMedia
        self.imageTranslation = backing.imageTranslation
        self.chapterGroups = backing.chapterGroups
        self.selectedChapterGroupId = backing.selectedChapterGroupId
        self.chapterSortDescending = backing.chapterSortDescending
        self.chapterItems = backing.chapterItems
        self.webtoonConstrainWidthOnWideScreen = backing.webtoonConstrainWidthOnWideScreen
        self.volumeKeysNavigation = backing.volumeKeysNavigation
        self.lockedChapter = backing.lockedChapter
    }

    func setWideViewport(isWide: Bool) { backing.setWideViewport(isWide: isWide) }
    func onPageDimensionsLoaded(pageId: String, width: Float, height: Float) {
        backing.onPageDimensionsLoaded(pageId: pageId, width: width, height: height)
    }
    func goToPage(pageIndex: Int32) { backing.goToPage(pageIndex: pageIndex) }
    func goToSlot(slotIndex: Int32) { backing.goToSlot(slotIndex: slotIndex) }
    func stepForward() { backing.stepForward() }
    func stepBackward() { backing.stepBackward() }
    func openAdjacentChapter(boundary: ChapterBoundaryUnlocked) { backing.openAdjacentChapter(boundary: boundary) }
    func retryChapter() { backing.retryChapter() }
    func retryPage(pageId: String) { backing.retryPage(pageId: pageId) }
    func retryPage(pageId: String, failedUrl: String?) { backing.retryPage(pageId: pageId, failedUrl: failedUrl) }
    func retryChallengeFailures() { backing.retryChallengeFailures() }
    func setDirection(direction: MangaReadingDirection) { backing.setDirection(direction: direction) }
    func setDoublePageSpread(enabled: Bool) { backing.setDoublePageSpread(enabled: enabled) }
    func setSpreadCoverSinglePage(enabled: Bool) { backing.setSpreadCoverSinglePage(enabled: enabled) }
    func selectChapterGroup(groupId: String) { backing.selectChapterGroup(groupId: groupId) }
    func toggleChapterSort() { backing.toggleChapterSort() }
    func selectChapter(chapterId: String) { backing.selectChapter(chapterId: chapterId) }
    func openChapter(chapterId: String, initialPage: KotlinInt?) {
        backing.openChapter(chapterId: chapterId, initialPage: initialPage)
    }
    func resolveChapterOpenUrl(chapter: UiMangaChapter) -> String? {
        backing.resolveChapterOpenUrl(chapter: chapter)
    }
    func setWebtoonConstrainWidthOnWideScreen(enabled: Bool) {
        backing.setWebtoonConstrainWidthOnWideScreen(enabled: enabled)
    }
    func setVolumeKeysNavigation(enabled: Bool) {
        backing.setVolumeKeysNavigation(enabled: enabled)
    }
}

private struct ReaderTestHostView: View {
    @Bindable var model: ReaderTestHostModel

    var body: some View {
        MangaReaderContentView(
            state: model.snapshot,
            hudVisible: $model.hudVisible,
            goBack: {},
            controller: model.controller
        )
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onPreferenceChange(MangaReaderPageFramesPreferenceKey.self) { model.pageFrames = $0 }
        .onPreferenceChange(MangaReaderRetryPageIdsPreferenceKey.self) { model.retryPageIds = $0 }
        .onPreferenceChange(MangaReaderScrubberFramesPreferenceKey.self) { frames in
            model.scrubberLeadingLabelFrame = frames.currentLabel
            model.scrubberTrailingLabelFrame = frames.totalLabel
        }
        .onPreferenceChange(IOSMangaReaderChromeFramesPreferenceKey.self) { frames in
            model.chromeFrames = frames
        }
    }
}

private struct ReaderCanvasTestHostView: View {
    @Bindable var model: ReaderTestHostModel

    var body: some View {
        MangaReaderCanvas(
            state: model.snapshot,
            hudVisible: model.hudVisible,
            onToggleHud: { model.hudVisible.toggle() },
            controller: model.controller
        )
        .ignoresSafeArea()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onPreferenceChange(MangaReaderPageFramesPreferenceKey.self) { model.pageFrames = $0 }
        .onPreferenceChange(MangaReaderInteractiveFramesPreferenceKey.self) { model.interactiveFrames = $0 }
        .onPreferenceChange(MangaReaderRetryPageIdsPreferenceKey.self) { model.retryPageIds = $0 }
    }
}

@MainActor
private func makeSamplePages(count: Int, whiteBackground: Bool = false) -> [ReaderPageState] {
    let (prefix, fillColor) = whiteBackground
        ? ("manga-test-white-page", UIColor.white)
        : ("manga-test-page", UIColor.darkGray)
    return (0..<count).map { index in
        let fileURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(prefix)-\(index).png")
        if !FileManager.default.fileExists(atPath: fileURL.path) {
            let renderer = UIGraphicsImageRenderer(size: CGSize(width: 100, height: 140))
            let png = renderer.pngData { ctx in
                fillColor.setFill()
                ctx.fill(CGRect(x: 0, y: 0, width: 100, height: 140))
            }
            try? png.write(to: fileURL)
        }
        let media = UiMediaImage(
            url: fileURL.absoluteString,
            previewUrl: fileURL.absoluteString,
            description: "Page \(index + 1)",
            height: 140,
            width: 100,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Unbound.shared
        )
        return ReaderPageState(
            id: "p-\(index)",
            index: Int32(index),
            status: PageMediaStatusReady(original: media, displayed: media),
            aspectRatio: KotlinFloat(value: 100.0 / 140.0)
        )
    }
}

@MainActor
private final class FakeMangaReaderState: NSObject, MangaReaderPresenterState {
    var onStateMutated: (() -> Void)?

    var mangaTitle: String = "Starlight Odyssey"
    var chapterTitle: String = "Chapter 1"
    var chapterUrl: String? = "https://manga.example/ch/1"
    var activeChapterId: String = "ch-1"
    var loadState: UiState<KotlinUnit> = UiStateSuccess(data: KotlinUnit())
    var pages: [ReaderPageState]
    var slots: [any ReaderSlot]
    var currentPageIndex: Int32 = 0
    var direction: MangaReadingDirection
    var doublePageSpread: Bool
    var spreadCoverSinglePage: Bool = false
    var previousBoundary: any ChapterBoundary
    var nextBoundary: any ChapterBoundary
    var prefetchMedia: [UiMediaImage] = []
    let imageTranslation: any ImageTranslationPresenterState
    var chapterGroups: [UiMangaChapterGroup] = []
    var selectedChapterGroupId: String?
    var chapterSortDescending: Bool = true
    var chapterItems: [ReaderChapterItem] = []
    var webtoonConstrainWidthOnWideScreen: Bool = true
    var volumeKeysNavigation: Bool = false
    var lockedChapter: ChapterBoundaryLocked? { nil }

    var lastWideViewport: Bool?
    var stepForwardCount = 0
    var stepBackwardCount = 0
    var openedBoundaryChapterId: String?
    var selectedChapterId: String?
    var toggleChapterSortCount = 0
    var openedChapterRequests: [(String, Int32?)] = []
    var retriedPageIds: [String] = []
    var retriedPages: [(String, String?)] = []
    var retryChapterCount = 0
    var retryChallengeFailuresCount = 0
    var loadedPageIds: Set<String> = []
    var loadedPageDimensions: [String: (width: Float, height: Float)] = [:]

    init(
        direction: MangaReadingDirection,
        pages: [ReaderPageState],
        slots: [any ReaderSlot],
        previousBoundary: any ChapterBoundary = ChapterBoundaryNone.shared,
        nextBoundary: any ChapterBoundary = ChapterBoundaryNone.shared,
        imageTranslation: any ImageTranslationPresenterState = NoopImageTranslationState()
    ) {
        self.direction = direction
        self.pages = pages
        self.slots = slots
        self.doublePageSpread = slots.contains { $0 is ReaderSlotDouble }
        self.previousBoundary = previousBoundary
        self.nextBoundary = nextBoundary
        self.imageTranslation = imageTranslation
    }

    var currentSlotIndex: Int32 {
        Int32(MangaSpreadLayoutSolver.shared.slotIndexForPage(slots: slots, pageIndex: currentPageIndex))
    }

    func setWideViewport(isWide: Bool) {
        lastWideViewport = isWide
    }

    func onPageDimensionsLoaded(pageId: String, width: Float, height: Float) {
        loadedPageIds.insert(pageId)
        loadedPageDimensions[pageId] = (width, height)
    }

    func goToPage(pageIndex: Int32) {
        guard !pages.isEmpty else { return }
        currentPageIndex = min(max(pageIndex, 0), Int32(pages.count - 1))
        onStateMutated?()
    }

    func goToSlot(slotIndex: Int32) {
        guard !slots.isEmpty else { return }
        let clamped = min(max(Int(slotIndex), 0), slots.count - 1)
        let slot = slots[clamped]
        let containsCurrent: Bool
        if let single = slot as? ReaderSlotSingle {
            containsCurrent = single.pageIndex == currentPageIndex
        } else if let doubleSlot = slot as? ReaderSlotDouble {
            containsCurrent = doubleSlot.leftPageIndex == currentPageIndex || doubleSlot.rightPageIndex == currentPageIndex
        } else {
            containsCurrent = slot.primaryPageIndex == currentPageIndex
        }
        if !containsCurrent {
            currentPageIndex = slot.primaryPageIndex
        }
        onStateMutated?()
    }

    func stepForward() {
        stepForwardCount += 1
        let next = Int(currentSlotIndex) + 1
        if next < slots.count {
            currentPageIndex = slots[next].primaryPageIndex
        } else if let unlocked = nextBoundary as? ChapterBoundaryUnlocked {
            openedBoundaryChapterId = unlocked.chapter.id
        }
        onStateMutated?()
    }

    func stepBackward() {
        stepBackwardCount += 1
        let prev = Int(currentSlotIndex) - 1
        if prev >= 0 {
            currentPageIndex = slots[prev].primaryPageIndex
        } else if let unlocked = previousBoundary as? ChapterBoundaryUnlocked {
            openedBoundaryChapterId = unlocked.chapter.id
        }
        onStateMutated?()
    }

    func openAdjacentChapter(boundary: ChapterBoundaryUnlocked) {
        openedBoundaryChapterId = boundary.chapter.id
        onStateMutated?()
    }

    func retryChapter() {
        retryChapterCount += 1
        onStateMutated?()
    }

    func retryPage(pageId: String) {
        retryPage(pageId: pageId, failedUrl: nil)
    }

    func retryPage(pageId: String, failedUrl: String?) {
        retriedPageIds.append(pageId)
        retriedPages.append((pageId, failedUrl))
        onStateMutated?()
    }

    func retryChallengeFailures() {
        retryChallengeFailuresCount += 1
        onStateMutated?()
    }

    func setDirection(direction: MangaReadingDirection) {
        self.direction = direction
        onStateMutated?()
    }

    func setDoublePageSpread(enabled: Bool) {
        doublePageSpread = enabled
        onStateMutated?()
    }

    func setSpreadCoverSinglePage(enabled: Bool) {
        spreadCoverSinglePage = enabled
        onStateMutated?()
    }

    func selectChapterGroup(groupId: String) {
        selectedChapterGroupId = groupId
        onStateMutated?()
    }

    func toggleChapterSort() {
        toggleChapterSortCount += 1
        chapterSortDescending.toggle()
        chapterItems.reverse()
        onStateMutated?()
    }

    func selectChapter(chapterId: String) {
        selectedChapterId = chapterId
        activeChapterId = chapterId
        onStateMutated?()
    }

    func openChapter(chapterId: String, initialPage: KotlinInt?) {
        openedChapterRequests.append((chapterId, initialPage?.int32Value))
        activeChapterId = chapterId
        if let page = initialPage?.int32Value {
            currentPageIndex = page
        }
        onStateMutated?()
    }

    func resolveChapterOpenUrl(chapter: UiMangaChapter) -> String? {
        chapter.openUrl(mangaUrl: chapterUrl)
    }

    func setWebtoonConstrainWidthOnWideScreen(enabled: Bool) {
        webtoonConstrainWidthOnWideScreen = enabled
        onStateMutated?()
    }

    func setVolumeKeysNavigation(enabled: Bool) {
        volumeKeysNavigation = enabled
        onStateMutated?()
    }

    func updateSlots(_ newSlots: [any ReaderSlot]) {
        slots = newSlots
        doublePageSpread = newSlots.contains { $0 is ReaderSlotDouble }
        onStateMutated?()
    }

    func replacePagesAndSlots(pages: [ReaderPageState], slots: [any ReaderSlot], currentPageIndex: Int32) {
        self.pages = pages
        self.slots = slots
        self.currentPageIndex = currentPageIndex
        self.doublePageSpread = slots.contains { $0 is ReaderSlotDouble }
        onStateMutated?()
    }
}

@MainActor
private final class NoopImageTranslationState: NSObject, ImageTranslationPresenterState {
    let configured = false
    var onImageFailure: ((any UiMedia, String) -> Void)?

    func canRegenerate(media: any UiMedia) -> Bool { false }
    func canToggle(media: any UiMedia) -> Bool { false }
    func clearError(media: any UiMedia) {}
    func displayed(media: any UiMedia) -> any UiMedia { media }
    func imageFailed(media: any UiMedia, url: String) { onImageFailure?(media, url) }
    func item(media: any UiMedia) -> ImageTranslationItem {
        ImageTranslationItem(
            loading: false,
            translated: nil,
            showingTranslated: false,
            error: nil,
            previous: nil,
            previousWasShown: false,
            errorDetails: nil,
            errorDetailsVisible: false
        )
    }
    func regenerate(media: any UiMedia) {}
    func setErrorDetailsVisible(media: any UiMedia, visible: Bool) {}
    func toggle(media: any UiMedia) {}
}

@MainActor
private final class StatefulIOSImageTranslationState: NSObject, ImageTranslationPresenterState {
    let configured = true
    var itemsByURL: [String: ImageTranslationItem] = [:]

    func canRegenerate(media: any UiMedia) -> Bool { itemsByURL[media.url]?.translated != nil }
    func canToggle(media: any UiMedia) -> Bool { media is UiMediaImage }
    func clearError(media: any UiMedia) {
        guard let existing = itemsByURL[media.url] else { return }
        itemsByURL[media.url] = ImageTranslationItem(
            loading: existing.loading,
            translated: existing.translated,
            showingTranslated: existing.showingTranslated,
            error: nil,
            previous: existing.previous,
            previousWasShown: existing.previousWasShown,
            errorDetails: existing.errorDetails,
            errorDetailsVisible: existing.errorDetailsVisible
        )
    }
    func displayed(media: any UiMedia) -> any UiMedia { media }
    func imageFailed(media: any UiMedia, url: String) {}
    func item(media: any UiMedia) -> ImageTranslationItem {
        itemsByURL[media.url] ?? ImageTranslationItem(
            loading: false,
            translated: nil,
            showingTranslated: false,
            error: nil,
            previous: nil,
            previousWasShown: false,
            errorDetails: nil,
            errorDetailsVisible: false
        )
    }
    func regenerate(media: any UiMedia) {}
    func setErrorDetailsVisible(media: any UiMedia, visible: Bool) {
        let existing = item(media: media)
        itemsByURL[media.url] = ImageTranslationItem(
            loading: existing.loading,
            translated: existing.translated,
            showingTranslated: existing.showingTranslated,
            error: nil,
            previous: existing.previous,
            previousWasShown: existing.previousWasShown,
            errorDetails: existing.errorDetails,
            errorDetailsVisible: visible
        )
    }
    func toggle(media: any UiMedia) {}
}

@MainActor
@Observable
private final class CompactNavPathModel {
    var path: [Int] = [1]
}

private struct CompactNavTestHost: View {
    @Bindable var model: CompactNavPathModel
    let detail: UiMangaDetail
    let chapters: [UiMangaChapterItem]
    let readTarget: PrimaryReadTarget?
    let onHeroFrames: (MangaDetailPaneFrames) -> Void
    let onBackdropFrame: (CGRect?) -> Void
    let onHeroVisible: (Bool?) -> Void
    var onNavReadCTAVisible: (Bool?) -> Void = { _ in }
    var onExpandedTagFrames: ([String: CGRect]) -> Void = { _ in }
    let onDummyDestinationLifecycle: (Bool) -> Void
    var onNavigate: (Route) -> Void = { _ in }

    var body: some View {
        NavigationStack(path: $model.path) {
            Color.clear
                .navigationDestination(for: Int.self) { step in
                    if step == 1 {
                        MangaDetailContentView(
                            detail: UiStateSuccess(data: detail),
                            chapters: chapters,
                            primaryReadTarget: readTarget,
                            supportsComments: true,
                            onNavigate: onNavigate
                        )
                        .onPreferenceChange(MangaDetailPaneFramesPreferenceKey.self, perform: onHeroFrames)
                        .onPreferenceChange(IOSMangaCompactBackdropFramePreferenceKey.self, perform: onBackdropFrame)
                        .onPreferenceChange(IOSMangaCompactHeroVisiblePreferenceKey.self, perform: onHeroVisible)
                        .onPreferenceChange(IOSMangaCompactNavReadCTAVisiblePreferenceKey.self, perform: onNavReadCTAVisible)
                        .onPreferenceChange(IOSMangaExpandedTagFramesPreferenceKey.self, perform: onExpandedTagFrames)
                    } else {
                        Text("Dummy Reader Destination")
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .onAppear { onDummyDestinationLifecycle(true) }
                            .onDisappear { onDummyDestinationLifecycle(false) }
                    }
                }
        }
        .environment(\.horizontalSizeClass, .compact)
    }
}

private final class FakeIOSSessionChallengeHandle: NSObject, SessionChallengeHandle, @unchecked Sendable {
    let challengeId: String
    let accountKey: MicroBlogKey
    let platformId: String
    let proxyRef: ProxyRef
    let challengeUrl: String
    let seedCookies: [SessionChallengeSeedCookie]
    let probes: [SessionChallengeCookieProbe]

    private let lock = NSLock()
    var nextResults: [any SessionChallengeCheckResult] = [SessionChallengeCheckResultCompleted.shared]
    var errorToThrow: Error?
    var recordedSnapshots: [SessionChallengeCookieSnapshot] = []
    var cancelCount = 0
    var closeCount = 0

    init(
        challengeId: String,
        accountKey: MicroBlogKey,
        platformId: String,
        challengeUrl: String,
        seedCookies: [SessionChallengeSeedCookie],
        probes: [SessionChallengeCookieProbe]
    ) {
        self.challengeId = challengeId
        self.accountKey = accountKey
        self.platformId = platformId
        self.proxyRef = ProxyRef.companion.forAccount(accountKey: accountKey)
        self.challengeUrl = challengeUrl
        self.seedCookies = seedCookies
        self.probes = probes
    }

    func performCheck(_ snapshot: SessionChallengeCookieSnapshot) async throws -> any SessionChallengeCheckResult {
        enum Outcome {
            case result(any SessionChallengeCheckResult)
            case failure(Error)
        }
        let outcome: Outcome = lock.withLock {
            recordedSnapshots.append(snapshot)
            if let errorToThrow {
                return .failure(errorToThrow)
            }
            if nextResults.isEmpty {
                return .result(SessionChallengeCheckResultPending.shared)
            }
            return .result(nextResults.removeFirst())
        }
        switch outcome {
        case .result(let result):
            return result
        case .failure(let error):
            throw error
        }
    }

    @objc(checkSnapshot:completionHandler:)
    func __check(
        snapshot: SessionChallengeCookieSnapshot,
        completionHandler: @escaping @Sendable ((any SessionChallengeCheckResult)?, (any Error)?) -> Void
    ) {
        enum Outcome {
            case result(any SessionChallengeCheckResult)
            case failure(Error)
        }
        let outcome: Outcome = lock.withLock {
            recordedSnapshots.append(snapshot)
            if let errorToThrow {
                return .failure(errorToThrow)
            }
            if nextResults.isEmpty {
                return .result(SessionChallengeCheckResultPending.shared)
            }
            return .result(nextResults.removeFirst())
        }
        switch outcome {
        case .result(let result):
            completionHandler(result, nil)
        case .failure(let error):
            completionHandler(nil, error)
        }
    }

    func cancel() {
        lock.withLock { cancelCount += 1 }
    }

    func close() {
        lock.withLock { closeCount += 1 }
    }
}

@MainActor
private final class IOSTestSocksProxyServer {
    let listener: NWListener
    var port: UInt16 { listener.port?.rawValue ?? 0 }
    var requestedHosts: [String] = []
    private var connections: [NWConnection] = []

    init() async throws {
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        listener = try NWListener(using: parameters)
        listener.newConnectionHandler = { [weak self] connection in
            Task { @MainActor in
                guard let self else { connection.cancel(); return }
                self.connections.append(connection)
                connection.start(queue: .main)
                self.negotiate(connection)
            }
        }
        listener.start(queue: .main)
        let deadline = Date().addingTimeInterval(5)
        while port == 0 && Date() < deadline {
            try await Task.sleep(for: .milliseconds(10))
        }
    }

    private func negotiate(_ connection: NWConnection) {
        read(2, from: connection) { prefix in
            self.read(Int(prefix[1]), from: connection) { _ in
                connection.send(content: Data([5, 0]), completion: .contentProcessed { _ in })
                self.read(4, from: connection) { request in
                    if request[3] == 3 {
                        self.read(1, from: connection) { length in
                            self.readAddress(connection, length: Int(length[0]), domain: true)
                        }
                    } else {
                        self.readAddress(connection, length: request[3] == 1 ? 4 : 16, domain: false)
                    }
                }
            }
        }
    }

    private func readAddress(_ connection: NWConnection, length: Int, domain: Bool) {
        read(length, from: connection) { address in
            if domain {
                self.requestedHosts.append(String(decoding: address, as: UTF8.self))
            }
            self.read(2, from: connection) { _ in
                connection.send(content: Data([5, 0, 0, 1, 0, 0, 0, 0, 0, 0]), completion: .contentProcessed { _ in })
                self.readHTTPAndRespond(connection)
            }
        }
    }

    private func readHTTPAndRespond(_ connection: NWConnection, buffered: Data = Data()) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65536) { bytes, _, _, error in
            Task { @MainActor in
                guard error == nil, let bytes else { connection.cancel(); return }
                let data = buffered + bytes
                let text = String(decoding: data, as: UTF8.self)
                guard text.contains("\r\n\r\n") else {
                    self.readHTTPAndRespond(connection, buffered: data)
                    return
                }
                let body = "<html><body>ok</body></html>"
                let response = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: \(body.utf8.count)\r\nConnection: close\r\n\r\n\(body)"
                connection.send(content: Data(response.utf8), isComplete: true, completion: .contentProcessed { _ in })
            }
        }
    }

    private func read(_ count: Int, from connection: NWConnection, then: @escaping @MainActor @Sendable (Data) -> Void) {
        connection.receive(minimumIncompleteLength: count, maximumLength: count) { data, _, _, _ in
            Task { @MainActor in
                guard let data, data.count == count else { connection.cancel(); return }
                then(data)
            }
        }
    }

    func stop() {
        listener.cancel()
        connections.forEach { $0.cancel() }
    }
}

@MainActor
private final class DelayedIOSUAWKWebView: WKWebView {
    var evaluateCount = 0
    var resolvedUA = "FlareSlowIOSUA/2.0"
    private var pendingCompletions: [(Any?, Error?) -> Void] = []

    override func evaluateJavaScript(
        _ javaScriptString: String,
        completionHandler: (@MainActor @Sendable (Any?, (any Error)?) -> Void)? = nil
    ) {
        if javaScriptString == "navigator.userAgent" {
            evaluateCount += 1
            if let completionHandler {
                pendingCompletions.append(completionHandler)
            }
            return
        }
        super.evaluateJavaScript(javaScriptString, completionHandler: completionHandler)
    }

    func completePendingUserAgentEvaluations() {
        let completions = pendingCompletions
        pendingCompletions.removeAll()
        for completion in completions {
            completion(resolvedUA, nil)
        }
    }
}

private final class FakeIOSPopupNavigationAction: WKNavigationAction {
    private let mockRequest: URLRequest

    init(url: URL) {
        mockRequest = URLRequest(url: url)
        super.init()
    }

    override var request: URLRequest { mockRequest }
    override var targetFrame: WKFrameInfo? { nil }
}
