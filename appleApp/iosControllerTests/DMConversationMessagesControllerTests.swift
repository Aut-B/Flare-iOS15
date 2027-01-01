import KotlinSharedUI
import SwiftUI
import UIKit
import XCTest
@testable import Flare

@MainActor
final class DMConversationMessagesControllerTests: XCTestCase {
    func testInitialLoadScrollsToBottomWithoutTriggeringTopPagination() async throws {
        let items = (0..<30).map { index in
            makeDMItem(id: "m\(index)", text: "Message #\(index) with enough body text to wrap across lines.", isFromMe: index.isMultiple(of: 2))
        }
        var accessedIndices = Set<Int>()
        let window = try makeHostedWindow(width: 390, height: 844)
        defer { tearDownWindow(window) }

        let controller = DMConversationMessagesController()
        controller.update(input: DMConversationInput(loadState: .loading, items: []))
        window.rootViewController = controller
        window.makeKeyAndVisible()
        await settleLayout(window)

        let source = NSObject()
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: items.count),
                items: items.map { Optional($0) },
                onAccessItem: { accessedIndices.insert($0) },
                sourceObject: source
            )
        )
        await settleLayout(window)

        let collectionView = try XCTUnwrap(findCollectionView(in: controller.view))
        XCTAssertEqual(collectionView.numberOfItems(inSection: 0), 30)

        let lastIndexPath = IndexPath(item: 29, section: 0)
        XCTAssertTrue(collectionView.indexPathsForVisibleItems.contains(lastIndexPath))
        XCTAssertTrue(accessedIndices.contains(0))
        XCTAssertFalse(accessedIndices.contains(29), "Initial load must not touch the oldest top message index")
        XCTAssertFalse(accessedIndices.contains(28), "Initial load must not touch top items before scroll")
    }

    func testPrependingOlderMessagesPreservesAnchorAndDoesNotLoopPagination() async throws {
        let initialItems = (0..<30).map { index in
            makeDMItem(id: "m\(index)", text: "Initial message #\(index) line one\nline two", isFromMe: index.isMultiple(of: 3))
        }
        let window = try makeHostedWindow(width: 390, height: 844)
        defer { tearDownWindow(window) }

        let controller = DMConversationMessagesController()
        var accessedIndices: [Int] = []
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: initialItems.count),
                items: initialItems.map { Optional($0) },
                onAccessItem: { accessedIndices.append($0) },
                sourceObject: NSObject()
            )
        )
        window.rootViewController = controller
        window.makeKeyAndVisible()
        await settleLayout(window)

        let collectionView = try XCTUnwrap(findCollectionView(in: controller.view))
        // Scroll to the top (oldest item m29 at displayIndex 0)
        collectionView.scrollToItem(at: IndexPath(item: 0, section: 0), at: .top, animated: false)
        await settleLayout(window)

        let anchorPathBefore = IndexPath(item: 0, section: 0)
        let anchorCellBefore = try XCTUnwrap(collectionView.cellForItem(at: anchorPathBefore))
        let anchorMinYBefore = anchorCellBefore.convert(anchorCellBefore.bounds, to: window).minY

        accessedIndices.removeAll()
        let olderItems = (30..<50).map { index in
            makeDMItem(id: "m\(index)", text: "Older history message #\(index)", isFromMe: index.isMultiple(of: 2))
        }
        let combinedItems = initialItems + olderItems
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: combinedItems.count),
                items: combinedItems.map { Optional($0) },
                onAccessItem: { accessedIndices.append($0) },
                sourceObject: NSObject()
            )
        )
        await settleLayout(window)

        XCTAssertEqual(collectionView.numberOfItems(inSection: 0), 50)
        let anchorPathAfter = IndexPath(item: 20, section: 0)
        let anchorCellAfter = try XCTUnwrap(collectionView.cellForItem(at: anchorPathAfter))
        let anchorMinYAfter = anchorCellAfter.convert(anchorCellAfter.bounds, to: window).minY
        XCTAssertEqual(anchorMinYAfter, anchorMinYBefore, accuracy: 2.5)
        XCTAssertFalse(collectionView.indexPathsForVisibleItems.contains(IndexPath(item: 0, section: 0)))
        XCTAssertFalse(accessedIndices.contains(49), "Prepend must keep anchor instead of snapping back to top item")
    }

    func testRepeatedIdenticalUpdatesReuseExistingBubbleViews() async throws {
        let items = (0..<6).map { index in
            makeDMItem(id: "m\(index)", text: "Reusable bubble #\(index)", isFromMe: index.isMultiple(of: 2))
        }
        let window = try makeHostedWindow(width: 390, height: 844)
        defer { tearDownWindow(window) }

        let controller = DMConversationMessagesController()
        let firstSource = NSObject()
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: items.count),
                items: items.map { Optional($0) },
                sourceObject: firstSource
            )
        )
        window.rootViewController = controller
        window.makeKeyAndVisible()
        await settleLayout(window)

        let collectionView = try XCTUnwrap(findCollectionView(in: controller.view))
        let targetCell = try XCTUnwrap(collectionView.cellForItem(at: IndexPath(item: 5, section: 0)))
        let initialBubbleTextView = try XCTUnwrap(findBubbleRichTextView(in: targetCell))
        let initialIdentifier = ObjectIdentifier(initialBubbleTextView)

        // Same sourceObject short-circuit
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: items.count),
                items: items.map { Optional($0) },
                sourceObject: firstSource
            )
        )
        // Fresh sourceObject with equal payload hashes
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: items.count),
                items: items.map { Optional($0) },
                sourceObject: NSObject()
            )
        )
        await settleLayout(window)

        let updatedCell = try XCTUnwrap(collectionView.cellForItem(at: IndexPath(item: 5, section: 0)))
        let updatedBubbleTextView = try XCTUnwrap(findBubbleRichTextView(in: updatedCell))
        XCTAssertEqual(ObjectIdentifier(updatedBubbleTextView), initialIdentifier)
    }

    func testDuplicateItemIDsFromPageOverlapDoNotCrashAndKeepFreshestItem() async throws {
        let m0 = makeDMItem(id: "m0", text: "Newest", isFromMe: true)
        let m1Fresh = makeDMItem(id: "m1", text: "Freshest copy of m1", isFromMe: false)
        let m1Stale = makeDMItem(id: "m1", text: "Stale duplicate of m1", isFromMe: false)
        let m2 = makeDMItem(id: "m2", text: "Oldest", isFromMe: false)
        let window = try makeHostedWindow(width: 390, height: 844)
        defer { tearDownWindow(window) }

        let controller = DMConversationMessagesController()
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: 4),
                items: [m0, m1Fresh, m1Stale, m2],
                sourceObject: NSObject()
            )
        )
        window.rootViewController = controller
        window.makeKeyAndVisible()
        await settleLayout(window)

        let collectionView = try XCTUnwrap(findCollectionView(in: controller.view))
        XCTAssertEqual(collectionView.numberOfItems(inSection: 0), 3)

        let middleCell = try XCTUnwrap(collectionView.cellForItem(at: IndexPath(item: 1, section: 0)))
        let middleTextView = try XCTUnwrap(findBubbleRichTextView(in: middleCell))
        XCTAssertEqual(middleTextView.text?.raw, "Freshest copy of m1")
    }

    func testRepeatedLayoutPassesDoNotOscillateCellFrames() async throws {
        let items = (0..<10).map { index in
            makeDMItem(id: "m\(index)", text: "Stable height message #\(index) with multiple words.", isFromMe: index.isMultiple(of: 2))
        }
        let window = try makeHostedWindow(width: 390, height: 844)
        defer { tearDownWindow(window) }

        let controller = DMConversationMessagesController()
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: items.count),
                items: items.map { Optional($0) },
                sourceObject: NSObject()
            )
        )
        window.rootViewController = controller
        window.makeKeyAndVisible()
        await settleLayout(window)

        let collectionView = try XCTUnwrap(findCollectionView(in: controller.view))
        let cell = try XCTUnwrap(collectionView.cellForItem(at: IndexPath(item: 9, section: 0)))
        let firstFrame = cell.frame

        for _ in 0..<5 {
            cell.setNeedsLayout()
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(10))
        }

        XCTAssertEqual(cell.frame.height, firstFrame.height, accuracy: 0.5)
    }

    func testBackToBackInitialSnapshotsStillCompleteInitialScrollAndEnablePagination() async throws {
        let initialBatch = (0..<25).map { index in
            makeDMItem(id: "m\(index)", text: "Initial cached message #\(index)", isFromMe: index.isMultiple(of: 2))
        }
        let refreshedBatch = (0..<30).map { index in
            makeDMItem(id: "m\(index)", text: "Refreshed message #\(index)", isFromMe: index.isMultiple(of: 2))
        }
        var accessedIndices = Set<Int>()
        let window = try makeHostedWindow(width: 390, height: 844)
        defer { tearDownWindow(window) }

        let controller = DMConversationMessagesController()
        controller.update(input: DMConversationInput(loadState: .loading, items: []))
        window.rootViewController = controller
        window.makeKeyAndVisible()
        await settleLayout(window)

        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: initialBatch.count),
                items: initialBatch.map { Optional($0) },
                onAccessItem: { accessedIndices.insert($0) },
                sourceObject: NSObject()
            )
        )
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: refreshedBatch.count),
                items: refreshedBatch.map { Optional($0) },
                onAccessItem: { accessedIndices.insert($0) },
                sourceObject: NSObject()
            )
        )
        await settleLayout(window)

        let collectionView = try XCTUnwrap(findCollectionView(in: controller.view))
        XCTAssertEqual(collectionView.numberOfItems(inSection: 0), 30)
        XCTAssertTrue(collectionView.indexPathsForVisibleItems.contains(IndexPath(item: 29, section: 0)))
        XCTAssertTrue(accessedIndices.contains(0))
        XCTAssertFalse(accessedIndices.contains(29))

        collectionView.scrollToItem(at: IndexPath(item: 0, section: 0), at: .top, animated: false)
        await settleLayout(window)

        XCTAssertTrue(accessedIndices.contains(29))
    }

    func testPostInitialSnapshotReplaysAccessHintsForVisibleTopItem() async throws {
        // Case 1: Short list (wasNearBottom == true) where a post-initial prepend brings a new oldest item into view
        let shortInitial = (0..<3).map { index in
            makeDMItem(id: "s\(index)", text: "Short message #\(index)", isFromMe: index.isMultiple(of: 2))
        }
        let window = try makeHostedWindow(width: 390, height: 844)
        defer { tearDownWindow(window) }

        let shortController = DMConversationMessagesController()
        var shortPostPrependAccessed = Set<Int>()
        shortController.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: shortInitial.count),
                items: shortInitial.map { Optional($0) },
                onAccessItem: nil,
                sourceObject: NSObject()
            )
        )
        window.rootViewController = shortController
        window.makeKeyAndVisible()
        await settleLayout(window)

        let shortPrepended = shortInitial + [makeDMItem(id: "s3", text: "Older short message #3", isFromMe: false)]
        shortController.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: shortPrepended.count),
                items: shortPrepended.map { Optional($0) },
                onAccessItem: { shortPostPrependAccessed.insert($0) },
                sourceObject: NSObject()
            )
        )
        await settleLayout(window)

        XCTAssertTrue(shortPostPrependAccessed.contains(3), "Visible prepended oldest item must replay access hint after snapshot completes")

        // Case 2: Scrolled to top (!wasNearBottom) when a post-initial snapshot updates off-screen newest messages
        let tallInitial = (0..<30).map { index in
            makeDMItem(id: "m\(index)", text: "Message #\(index) line one\nline two", isFromMe: index.isMultiple(of: 2))
        }
        let tallController = DMConversationMessagesController()
        tallController.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: tallInitial.count),
                items: tallInitial.map { Optional($0) },
                sourceObject: NSObject()
            )
        )
        window.rootViewController = tallController
        window.makeKeyAndVisible()
        await settleLayout(window)

        let collectionView = try XCTUnwrap(findCollectionView(in: tallController.view))
        collectionView.scrollToItem(at: IndexPath(item: 0, section: 0), at: .top, animated: false)
        await settleLayout(window)

        var topSnapshotAccessed = Set<Int>()
        let tallWithNewest = [makeDMItem(id: "m-new", text: "Incoming newest message", isFromMe: false)] + tallInitial
        tallController.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: tallWithNewest.count),
                items: tallWithNewest.map { Optional($0) },
                onAccessItem: { topSnapshotAccessed.insert($0) },
                sourceObject: NSObject()
            )
        )
        await settleLayout(window)

        XCTAssertTrue(topSnapshotAccessed.contains(30), "Visible oldest item at top must receive replayed access hint after anchor restoration")
    }

    func testRichTextBlockImageAspectRatioUpdateInvalidatesCachedCellHeight() async throws {
        let imageURL = FileManager.default.temporaryDirectory
            .appendingPathComponent("dm-portrait-block-\(UUID().uuidString).png")
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 200, height: 400))
        let pngData = renderer.pngData { context in
            UIColor.systemBlue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 200, height: 400))
        }
        try pngData.write(to: imageURL)
        defer { try? FileManager.default.removeItem(at: imageURL) }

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
        let rich = UiRichText(
            renderRuns: [
                RenderContent.Text(
                    runs: [RenderRun.Text(text: "Image caption", style: style)],
                    block: RenderBlockStyle()
                ),
                RenderContent.BlockImage(
                    url: imageURL.absoluteString,
                    href: nil,
                    proxy: ProxyRef.Unbound.shared
                ),
            ],
            isRtl: false,
            raw: "Image caption",
            innerText: "Image caption",
            imageUrls: [imageURL.absoluteString]
        )
        let item = makeDMItem(id: "m-img", richText: rich, isFromMe: false)

        let window = try makeHostedWindow(width: 390, height: 844)
        defer { tearDownWindow(window) }

        let controller = DMConversationMessagesController()
        controller.update(
            input: DMConversationInput(
                loadState: .loaded(itemCount: 1),
                items: [item],
                sourceObject: NSObject()
            )
        )
        window.rootViewController = controller
        window.makeKeyAndVisible()

        let collectionView = try XCTUnwrap(findCollectionView(in: controller.view))
        for _ in 0..<80 {
            window.layoutIfNeeded()
            if let cell = collectionView.cellForItem(at: IndexPath(item: 0, section: 0)),
               cell.frame.height > 400 {
                break
            }
            try await Task.sleep(for: .milliseconds(25))
        }

        let updatedCell = try XCTUnwrap(collectionView.cellForItem(at: IndexPath(item: 0, section: 0)))
        XCTAssertGreaterThan(
            updatedCell.frame.height,
            400,
            "Portrait 2:1 block image must invalidate cached 9:16 height estimate once image aspect ratio loads"
        )

        let settledHeight = updatedCell.frame.height
        for _ in 0..<5 {
            updatedCell.setNeedsLayout()
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertEqual(updatedCell.frame.height, settledHeight, accuracy: 0.5)
    }

    // MARK: - Helpers

    private func makeHostedWindow(width: CGFloat, height: CGFloat) throws -> UIWindow {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: width, height: height)
        return window
    }

    private func tearDownWindow(_ window: UIWindow) {
        window.isHidden = true
        window.rootViewController = nil
    }

    private func settleLayout(_ window: UIWindow) async {
        for _ in 0..<8 {
            window.layoutIfNeeded()
            try? await Task.sleep(for: .milliseconds(25))
        }
        window.layoutIfNeeded()
    }

    private func findCollectionView(in root: UIView) -> UICollectionView? {
        if let collectionView = root as? UICollectionView {
            return collectionView
        }
        for subview in root.subviews {
            if let found = findCollectionView(in: subview) {
                return found
            }
        }
        return nil
    }

    private func findBubbleRichTextView(in cell: UICollectionViewCell) -> RichTextUIView? {
        descendants(of: cell.contentView)
            .compactMap { $0 as? RichTextUIView }
            .first { $0.baseTextStyle == .body }
    }

    private func descendants(of view: UIView) -> [UIView] {
        [view] + view.subviews.flatMap { descendants(of: $0) }
    }

    private func makeDMItem(id: String, text: String, isFromMe: Bool) -> UiDMItem {
        makeDMItem(id: id, richText: makeRichText(text), isFromMe: isFromMe)
    }

    private func makeDMItem(id: String, richText: UiRichText, isFromMe: Bool) -> UiDMItem {
        let user = UiProfile(
            key: MicroBlogKey(id: "user-\(isFromMe ? "me" : "peer")", host: "example.invalid"),
            handle: UiHandle(raw: isFromMe ? "me" : "peer", host: "example.invalid", displayOverride: nil),
            avatar: nil as UiMediaImage?,
            nameInternal: makeRichText(isFromMe ? "Me" : "Peer"),
            platformId: "mastodon",
            platformIcon: IconType.Material(icon: .world),
            clickEvent: ClickEventNoop.shared,
            banner: nil,
            description: nil,
            sourceLanguages: [],
            translationDisplayState: .hidden,
            matrices: UiProfile.Matrices(fansCount: 0, followsCount: 0, statusesCount: 0, platformFansCount: nil),
            mark: [],
            bottomContent: nil,
            pluginId: nil,
            clearedMarks: [],
            url: nil,
            descriptionTranslation: nil,
            translationBar: nil
        )
        return UiDMItem(
            key: MicroBlogKey(id: id, host: "example.invalid"),
            user: user,
            content: UiDMItemMessageText(text: richText),
            timestamp: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_700_000_000_000).toUi(),
            isFromMe: isFromMe,
            sendState: nil,
            showSender: false,
            remoteCursor: nil,
            pluginId: nil
        )
    }

    private func makeRichText(_ text: String) -> UiRichText {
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
        return UiRichText(
            renderRuns: [
                RenderContent.Text(
                    runs: [RenderRun.Text(text: text, style: style)],
                    block: RenderBlockStyle()
                ),
            ],
            isRtl: false,
            raw: text,
            innerText: text,
            imageUrls: []
        )
    }
}
