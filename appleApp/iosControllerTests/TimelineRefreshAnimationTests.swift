import XCTest
import UIKit
import SwiftUI
import Kingfisher
import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
@testable import Flare

@MainActor
final class TimelineRefreshAnimationTests: XCTestCase {
    func testPrependingDuringPullRefreshStaysSmoothWhileTheNavigationBarMinimizes() async throws {
        try await assertPullRefreshStaysSmoothWhileNavigationBarMinimizes {
            (100..<105).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        }
    }

    func testLargePrependWithGapDuringPullRefreshStaysSmoothWhileTheNavigationBarMinimizes() async throws {
        try await assertPullRefreshStaysSmoothWhileNavigationBarMinimizes {
            let gap = UiTimelineV2.Gap(
                statusKey: MicroBlogKey(id: "gap", host: "example.invalid"),
                createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0).toUi(),
                nextKey: "cursor",
                lowerBound: [:],
                revision: 0,
                itemKey: "timeline-gap:large-refresh",
                loading: false,
                failed: false,
                onActivate: nil
            )
            return (100..<140).map {
                TimelineContent.Item.post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2))
            } + [.post(gap)]
        }
    }

    private func assertPullRefreshStaysSmoothWhileNavigationBarMinimizes(
        prependItems: @escaping @MainActor () -> [TimelineContent.Item]
    ) async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Navigation bar minimization requires iOS 27") }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        defer {
            controller.refreshCallback = nil
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        var input = TimelineContent()
        input.state = .loaded
        input.items = (0..<40).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        controller.submit(input, columns: 1)
        window.rootViewController = UIHostingController(rootView: RefreshHome(controller: controller))
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(800))
        let list = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        let expandedTopInset = list.safeAreaInsets.top
        controller.refreshCallback = {
            input.isRefreshing = true
            controller.submit(input, columns: 1)
            try? await Task.sleep(for: .milliseconds(500))
            input.items.insert(contentsOf: prependItems(), at: 0)
            input.isRefreshing = false
            controller.submit(input, columns: 1)
        }

        let frames = ReadingItemFrames(list: list, itemID: "t:case-0")
        frames.start()
        defer { frames.stop() }
        // UIKit reveals the control before sending valueChanged for a released pull.
        list.setContentOffset(CGPoint(x: 0, y: -list.adjustedContentInset.top - 100), animated: false)
        let refreshControl = try XCTUnwrap(list.refreshControl)
        refreshControl.beginRefreshing()
        refreshControl.sendActions(for: .valueChanged)
        list.setContentOffset(CGPoint(x: 0, y: -list.adjustedContentInset.top), animated: false)
        try await Task.sleep(for: .milliseconds(1800))
        frames.stop()

        XCTAssertGreaterThan(frames.samples.count, 10)
        XCTAssertEqual(frames.missingItemFrames, 0, "The reading item must remain visible throughout refresh")
        let readingSteps = zip(frames.samples, frames.samples.dropFirst()).map { previous, current in
            // Cap the allowance so a 54-point jump still fails after missed callbacks.
            let frameAllowance = min(4, max(1, (current.timestamp - previous.timestamp) * 60))
            let readingStep = (current.y - current.topInset) - (previous.y - previous.topInset)
            let navigationStep = current.topInset - previous.topInset
            // The changing inset can also shift the scroll offset during minimization.
            let barTravel = readingStep * navigationStep > 0 ? abs(navigationStep) : 0
            return max(0, abs(readingStep) - barTravel) / frameAllowance
        }
        let collapsedTopInset = list.safeAreaInsets.top
        XCTAssertLessThan(readingSteps.max() ?? 0, 12, "The reading item must not jump relative to the navigation bar")
        XCTAssertGreaterThan(expandedTopInset - collapsedTopInset, 20, "Keep navigation bar minimization enabled")
        let sampledIntermediateInset = frames.samples.contains {
            $0.topInset < expandedTopInset - 1 && $0.topInset > collapsedTopInset + 1
        }
        // A stalled simulator can miss the entire transition between two display callbacks.
        let transitionGap = zip(frames.samples, frames.samples.dropFirst()).compactMap { previous, current -> TimeInterval? in
            guard previous.topInset >= expandedTopInset - 1 && current.topInset <= collapsedTopInset + 1 else { return nil }
            return current.timestamp - previous.timestamp
        }.max()
        let missedTransition = (transitionGap ?? 0) > 0.08
        XCTAssertTrue(sampledIntermediateInset || missedTransition,
                      "Navigation bar minimization must pass through intermediate insets (expanded=\(expandedTopInset), collapsed=\(collapsedTopInset), gap=\(transitionGap ?? 0))")
        XCTAssertFalse(list.isPresentingRefresh)
        XCTAssertFalse(list.hasReadingPosition)
        let path = try XCTUnwrap(list.readingIndexPath?("t:case-0"))
        let cell = try XCTUnwrap(list.cellForItem(at: path))
        XCTAssertEqual(cell.convert(cell.bounds, to: window).minY, list.adjustedContentInset.top, accuracy: 1)
    }

    func testPrependingDuringPullRefreshKeepsLoadedAvatarAndMediaVisible() async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Navigation bar minimization requires iOS 27") }
        let cache = ImageCache(name: "timeline-refresh-\(UUID())")
        // Disk retrieval must not hide cell recycling behind an immediate memory hit.
        cache.memoryStorage.config.totalCostLimit = 1
        let oldOptions = KingfisherManager.shared.defaultOptions
        KingfisherManager.shared.defaultOptions = [.targetCache(cache)]
        defer {
            KingfisherManager.shared.defaultOptions = oldOptions
            cache.clearMemoryCache()
            cache.clearDiskCache()
        }
        let image = UIGraphicsImageRenderer(size: CGSize(width: 320, height: 480)).image { context in
            UIColor.systemBlue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 320, height: 480))
        }
        RefreshImageProtocol.payload = try XCTUnwrap(image.pngData())
        let prepared = try await ProxyMediaImages.shared.prepare(refreshMedia(0))
        let oldConfiguration = prepared.downloader.sessionConfiguration
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [RefreshImageProtocol.self]
        prepared.downloader.sessionConfiguration = configuration
        defer { prepared.downloader.sessionConfiguration = oldConfiguration }

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        defer {
            controller.refreshCallback = nil
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }
        window.rootViewController = UIHostingController(rootView: RefreshHome(controller: controller))
        window.makeKeyAndVisible()
        var input = TimelineContent()
        input.state = .loaded
        input.items = (0..<20).map { .post(makeMediaRow($0)) }
        controller.submit(input, columns: 1)
        try await Task.sleep(for: .milliseconds(800))
        let list = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        let frames = ReadingItemFrames(list: list, itemID: "t:case-0")
        for _ in 0..<300 {
            frames.sample()
            if frames.samples.last?.loadedImages == 2 { break }
            try await Task.sleep(for: .milliseconds(10))
        }
        let initial = try XCTUnwrap(frames.samples.last)
        XCTAssertEqual(initial.loadedImages, 2, "Load the avatar and media before testing refresh")
        guard initial.loadedImages == 2 else { return }

        controller.refreshCallback = {
            input.isRefreshing = true
            controller.submit(input, columns: 1)
            try? await Task.sleep(for: .milliseconds(500))
            input.items.insert(contentsOf: (100..<105).map { .post(self.makeMediaRow($0)) }, at: 0)
            input.isRefreshing = false
            controller.submit(input, columns: 1)
        }
        frames.start()
        defer { frames.stop() }
        list.setContentOffset(CGPoint(x: 0, y: -list.adjustedContentInset.top - 100), animated: false)
        let refreshControl = try XCTUnwrap(list.refreshControl)
        refreshControl.beginRefreshing()
        refreshControl.sendActions(for: .valueChanged)
        list.setContentOffset(CGPoint(x: 0, y: -list.adjustedContentInset.top), animated: false)
        try await Task.sleep(for: .milliseconds(2300))
        frames.stop()

        XCTAssertGreaterThan(frames.samples.count, 10)
        XCTAssertEqual(frames.missingItemFrames, 0, "The retained post must remain present in every frame")
        XCTAssertEqual(frames.samples.map(\.loadedImages).min(), 2, "Loaded images must not revert to placeholders")
        XCTAssertNotNil(list.readingIndexPath?("t:case-100"), "The refresh must apply its prepended posts")
        XCTAssertFalse(list.isPresentingRefresh)
    }

    func testTabReselectionScrollsToExpandedTopWhenNavigationBarIsMinimized() async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Navigation bar minimization requires iOS 27") }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        var isAtTop = true
        controller.onIsAtTopChanged = { isAtTop = $0 }
        var input = TimelineContent()
        input.state = .loaded
        input.items = (0..<40).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        controller.submit(input, columns: 1)

        let host = UIHostingController(rootView: RefreshHome(controller: controller))
        window.rootViewController = host
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(800))

        let list = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        let expandedTopInset = list.safeAreaInsets.top
        let tabBarController = try XCTUnwrap(findTabBarController(in: host))
        XCTAssertGreaterThanOrEqual(tabBarController.tabs.count, 2)
        let homeTab = try XCTUnwrap(tabBarController.selectedTab)

        func assertScrolledToExpandedTop() throws {
            XCTAssertEqual(list.safeAreaInsets.top, expandedTopInset, accuracy: 1)
            XCTAssertEqual(list.contentOffset.y, -list.adjustedContentInset.top, accuracy: 1)
            XCTAssertEqual(controller.effectiveContentOffsetY, 0, accuracy: 1)
            XCTAssertTrue(isAtTop)
            XCTAssertFalse(list.isPresentingRefresh)
            XCTAssertFalse(list.refreshControl?.isRefreshing == true)
            let path = try XCTUnwrap(list.readingIndexPath?("t:case-0"))
            let cell = try XCTUnwrap(list.cellForItem(at: path))
            XCTAssertEqual(cell.convert(cell.bounds, to: window).minY, list.adjustedContentInset.top, accuracy: 1)
        }

        func scrollDownUntilNavigationBarMinimizes() async throws {
            var targetY: CGFloat = 1_500
            list.setContentOffset(CGPoint(x: 0, y: targetY), animated: true)
            let deadline = ContinuousClock.now.advanced(by: .seconds(4))
            var nextNudge = ContinuousClock.now.advanced(by: .milliseconds(700))
            var stableTopInset: CGFloat?
            var stableTicks = 0
            while ContinuousClock.now < deadline {
                let topInset = list.safeAreaInsets.top
                if expandedTopInset - topInset > 20 && !isAtTop && !list.isProgrammaticScrolling {
                    if let previous = stableTopInset, abs(previous - topInset) <= 0.5 {
                        stableTicks += 1
                        if stableTicks >= 4 { return }
                    } else {
                        stableTopInset = topInset
                        stableTicks = 1
                    }
                } else {
                    stableTopInset = nil
                    stableTicks = 0
                    if ContinuousClock.now >= nextNudge {
                        let maxOffsetY = max(targetY, list.contentSize.height - list.bounds.height)
                        targetY = min(targetY + 400, maxOffsetY)
                        list.setContentOffset(CGPoint(x: 0, y: targetY), animated: true)
                        nextNudge = ContinuousClock.now.advanced(by: .milliseconds(700))
                    }
                }
                try await Task.sleep(for: .milliseconds(25))
            }
        }

        func waitForExpandedTop() async throws {
            let deadline = ContinuousClock.now.advanced(by: .seconds(3))
            while ContinuousClock.now < deadline {
                if abs(list.safeAreaInsets.top - expandedTopInset) <= 1 &&
                    abs(list.contentOffset.y + list.adjustedContentInset.top) <= 1 &&
                    abs(controller.effectiveContentOffsetY) <= 1 &&
                    isAtTop && !list.isProgrammaticScrolling {
                    return
                }
                try await Task.sleep(for: .milliseconds(25))
            }
        }

        // Scenario A: Scroll down directly until the navigation bar minimizes, then tap Home once.
        try await scrollDownUntilNavigationBarMinimizes()
        XCTAssertGreaterThan(expandedTopInset - list.safeAreaInsets.top, 20, "Keep navigation bar minimization enabled")
        XCTAssertFalse(isAtTop)

        tabBarController.delegate?.tabBarController?(tabBarController, didSelectTab: homeTab, previousTab: homeTab)
        try await waitForExpandedTop()
        try assertScrolledToExpandedTop()

        // Scenario B: Scroll down, switch to another tab and back, then tap Home once.
        try await scrollDownUntilNavigationBarMinimizes()
        XCTAssertGreaterThan(expandedTopInset - list.safeAreaInsets.top, 20)

        tabBarController.selectedTab = tabBarController.tabs[1]
        try await Task.sleep(for: .milliseconds(350))
        tabBarController.selectedTab = tabBarController.tabs[0]
        try await Task.sleep(for: .milliseconds(350))

        tabBarController.delegate?.tabBarController?(tabBarController, didSelectTab: homeTab, previousTab: homeTab)
        try await waitForExpandedTop()
        try assertScrolledToExpandedTop()
    }

    func testGalleryProgrammaticRefreshAtTopDoesNotShiftOrMinimizeNavigationBar() async throws {
        guard #available(iOS 27.0, *) else { throw XCTSkip("Navigation bar minimization requires iOS 27") }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        let controller = UIGalleryTimelineController()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        var content = TimelineContent()
        content.state = .loaded
        content.items = (0..<40).map { .post(makeTimelineTestRow($0)) }
        controller.submit(content)
        window.rootViewController = UIHostingController(rootView: RefreshHome(controller: controller, title: "Gallery"))
        window.makeKeyAndVisible()
        try await Task.sleep(for: .milliseconds(700))

        let list = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        let expandedTopInset = list.safeAreaInsets.top
        XCTAssertGreaterThan(expandedTopInset, 50)
        let firstPathBefore = try XCTUnwrap(list.readingIndexPath?("g:case-0"))
        let firstCellBefore = try XCTUnwrap(list.cellForItem(at: firstPathBefore))
        let initialMinY = firstCellBefore.convert(firstCellBefore.bounds, to: window).minY

        content.isRefreshing = true
        controller.submit(content)
        try await Task.sleep(for: .milliseconds(450))
        XCTAssertEqual(list.refreshControl?.isRefreshing, true)
        XCTAssertLessThan(list.contentOffset.y, -expandedTopInset - 30)
        content.isRefreshing = false
        controller.submit(content)
        try await Task.sleep(for: .milliseconds(900))

        XCTAssertEqual(list.safeAreaInsets.top, expandedTopInset, accuracy: 1,
                       "Finishing a programmatic refresh at the top must not trigger navigation bar minimization")
        XCTAssertEqual(list.contentOffset.y, -expandedTopInset, accuracy: 1)
        let firstPathAfter = try XCTUnwrap(list.readingIndexPath?("g:case-0"))
        let firstCellAfter = try XCTUnwrap(list.cellForItem(at: firstPathAfter))
        XCTAssertEqual(firstCellAfter.convert(firstCellAfter.bounds, to: window).minY, initialMinY, accuracy: 1)
        XCTAssertFalse(list.isPresentingRefresh)
        XCTAssertFalse(list.hasReadingPosition)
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

    private func refreshMedia(_ index: Int) -> UiMediaImage {
        let url = "https://timeline-refresh.invalid/\(index).png"
        return UiMediaImage(url: url, previewUrl: url, description: nil, height: 480, width: 320,
                            sensitive: false, customHeaders: nil, proxy: ProxyRef.Global.shared)
    }

    private func makeMediaRow(_ index: Int) -> UiTimelineV2 {
        let media = refreshMedia(index)
        let original = (makeTimelineTestRow(index, mediaCount: 0, textRepeatCount: 0) as! UiTimelineV2.TimelinePostItem).post
        let user = original.user!
        let profile = UiProfile(key: user.key, handle: user.handle, avatar: media, nameInternal: user.name,
            platformId: user.platformId, platformIcon: user.platformIcon, clickEvent: ClickEventNoop.shared,
            banner: nil, description: nil, sourceLanguages: [], translationDisplayState: .hidden,
            matrices: user.matrices, mark: [], bottomContent: nil, pluginId: nil, clearedMarks: [], url: nil,
            descriptionTranslation: nil, translationBar: nil)
        let post = UiTimelineV2.Post(platformId: original.platformId, images: [media], sensitive: false,
            contentWarning: nil, user: profile, platformIcon: original.platformIcon, sourceLanguages: [],
            translationDisplayState: .hidden, content: original.content, actions: original.actions,
            poll: nil, statusKey: original.statusKey, card: nil, createdAt: original.createdAt,
            emojiReactions: [], sourceChannel: nil, visibility: nil, replyToHandle: nil, references: [],
            clickEvent: ClickEventNoop.shared, mediaClickPolicy: .openStatusMedia, accountType: AccountType.Guest.shared,
            itemKey: original.itemKey, pluginId: nil, authorSubtitleInternal: nil, communityNote: original.communityNote, preferredMediaLayout: .grid,
            preferredShowGalleryContent: false,
            pluginWidgets: [], translationBar: nil, detectedSourceLanguage: nil, translationSuppressed: false, canTriggerTranslation: true, ipLocation: nil)
        return UiTimelineV2.TimelinePostItem(post: post,
            presentation: UiTimelineV2.PostPresentation(message: nil, inlineParents: [], quotes: [], repost: nil, notificationKey: nil),
            itemKey: post.itemKey)
    }

    @available(iOS 27.0, *)
    private struct RefreshHome: View {
        let controller: UIViewController
        var title: String = "Timeline"

        var body: some View {
            TabView {
                Tab("Home", systemImage: "house") {
                    NavigationStack {
                        Timeline(controller: controller)
                            .ignoresSafeArea(edges: .vertical)
                            .navigationTitle(title)
                            .navigationBarTitleDisplayMode(.inline)
                            .modifier(ScrollMinimizingNavigationBar())
                    }
                }
                Tab("Other", systemImage: "person") { Text("Other") }
            }
            .tabBarMinimizeBehavior(.onScrollDown)
        }
    }

    private struct Timeline: UIViewControllerRepresentable {
        let controller: UIViewController
        func makeUIViewController(context: Context) -> UIViewController { controller }
        func updateUIViewController(_ controller: UIViewController, context: Context) {}
    }

    @MainActor
    private final class ReadingItemFrames: NSObject {
        struct Sample {
            let timestamp: TimeInterval
            let y: CGFloat
            let topInset: CGFloat
            let loadedImages: Int
        }

        let list: TimelineCollectionView
        let itemID: String
        private var displayLink: CADisplayLink?
        private(set) var samples: [Sample] = []
        private(set) var missingItemFrames = 0

        init(list: TimelineCollectionView, itemID: String) {
            self.list = list
            self.itemID = itemID
        }

        func start() {
            samples = []
            missingItemFrames = 0
            displayLink = CADisplayLink(target: self, selector: #selector(sample))
            displayLink?.add(to: .main, forMode: .common)
        }

        func stop() {
            displayLink?.invalidate()
            displayLink = nil
        }

        @objc func sample() {
            guard let path = list.readingIndexPath?(itemID),
                  let cell = list.cellForItem(at: path), let window = list.window else {
                missingItemFrames += 1
                return
            }
            samples.append(Sample(timestamp: displayLink?.timestamp ?? CACurrentMediaTime(),
                y: cell.convert(cell.bounds, to: window).minY, topInset: list.safeAreaInsets.top,
                loadedImages: loadedImages(in: cell)))
        }

        private func loadedImages(in view: UIView) -> Int {
            guard !view.isHidden, !view.bounds.isEmpty else { return 0 }
            if let image = view as? NetworkImageView { return image.image == nil ? 0 : 1 }
            return view.subviews.reduce(0) { $0 + loadedImages(in: $1) }
        }
    }
}

private final class RefreshImageProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var payload = Data()
    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "timeline-refresh.invalid" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let response = HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil,
                                       headerFields: ["Content-Type": "image/png"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Self.payload)
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}
