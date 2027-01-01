import Kingfisher
@preconcurrency import KotlinSharedUI
import SwiftUI
import UIKit
import XCTest
@testable import Flare
@testable import FlareAppleUI

@MainActor
final class EmojiPickerPresentationTests: XCTestCase {
    private func makeEmoji(
        _ shortcode: String,
        category: String = "",
        keywords: [String] = []
    ) -> UiEmoji {
        UiEmoji(
            shortcode: shortcode,
            url: "https://example.invalid/\(shortcode).png",
            category: category,
            searchKeywords: keywords,
            insertText: " \(shortcode) ",
            proxy: ProxyRef.Unbound.shared
        )
    }

    func testComposeViewModelAddEmojiKeepsPickerOpenOnIOS() {
        let viewModel = ComposeContentViewModel(showEmoji: true)
        viewModel.addEmoji(emoji: makeEmoji(":blobcat_happy:", category: "Cats"))
        XCTAssertTrue(viewModel.showEmoji)
    }

    func testReactionDismissPolicyMatchesIOSCompactAndRegularSizeClasses() {
        XCTAssertFalse(StatusReactionDismissPolicy.prefersExplicitClose(isCompactWidth: true, isMacOS: false))
        XCTAssertTrue(StatusReactionDismissPolicy.prefersExplicitClose(isCompactWidth: false, isMacOS: false))
    }

    func testEmojiPopupContentHostsAndLaysOutAcrossCompactAndRegularWidths() throws {
        let categories: [String: [UiEmoji]] = [
            "Cats": [
                makeEmoji(":cat_happy:", category: "Cats", keywords: ["smile"]),
                makeEmoji(":cat_love:", category: "Cats", keywords: ["heart"]),
            ],
            "Weibo": [
                makeEmoji("[doge]", category: "Weibo", keywords: ["doge"]),
            ],
            "": [
                makeEmoji(":plain:", category: "", keywords: ["plain"]),
            ],
        ]
        let recent = [makeEmoji(":cat_happy:", category: "Cats", keywords: ["smile"])]
        let modes: [(CGSize, EmojiPopupDismissAction)] = [
            (CGSize(width: 390, height: 420), .none),
            (CGSize(width: 390, height: 420), .done {}),
            (CGSize(width: 540, height: 500), .close {}),
        ]

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousWindow = scene.windows.first { $0.isKeyWindow }
        let window = UIWindow(windowScene: scene)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousWindow?.makeKeyAndVisible()
        }

        for (size, dismissAction) in modes {
            let content = EmojiPopupContent(
                categories: categories,
                recent: recent,
                historyLoaded: true,
                dismissAction: dismissAction
            ) { _ in }
            let controller = UIHostingController(rootView: content)
            window.frame = CGRect(origin: .zero, size: size)
            window.rootViewController = controller
            window.makeKeyAndVisible()
            controller.view.frame = CGRect(origin: .zero, size: size)
            controller.view.setNeedsLayout()
            controller.view.layoutIfNeeded()

            XCTAssertEqual(controller.view.bounds.size, size)
            XCTAssertGreaterThan(controller.view.subviews.count, 0)
        }
    }

    func testEmojiCategoryDockHugsContentForSmallCategoryCounts() {
        let sections = [
            EmojiPickerSection(
                id: .recent,
                rawCategory: nil,
                displayTitle: "Recently used",
                items: [makeEmoji(":cat:", category: "Cats")],
                showsHeader: true
            ),
            EmojiPickerSection(
                id: .category("Cats"),
                rawCategory: "Cats",
                displayTitle: "Cats",
                items: [makeEmoji(":cat:", category: "Cats")],
                showsHeader: true
            ),
        ]
        let dock = EmojiCategoryDock(
            sections: sections,
            activeSectionID: .recent,
            showsDirectoryMenu: false
        ) { _ in }
        let controller = UIHostingController(rootView: dock)
        let fitted = controller.sizeThatFits(in: CGSize(width: 390, height: 100))
        XCTAssertLessThan(
            fitted.width,
            220,
            "Small 2-section dock should hug its icons centered instead of stretching across the sheet width"
        )
        XCTAssertLessThan(
            fitted.height,
            80,
            "Small dock should remain a single-row capsule height"
        )
    }

    func testEmojiCategoryDockStaysCompactVerticallyWhenCategoriesOverflowHorizontally() {
        let sections = (0..<20).map { index in
            EmojiPickerSection(
                id: .category("Pack \(index)"),
                rawCategory: "Pack \(index)",
                displayTitle: "Pack \(index)",
                items: [makeEmoji(":e\(index):", category: "Pack \(index)")],
                showsHeader: true
            )
        }
        let dock = EmojiCategoryDock(
            sections: sections,
            activeSectionID: .category("Pack 0"),
            showsDirectoryMenu: true
        ) { _ in }
        let controller = UIHostingController(rootView: dock)
        let fitted = controller.sizeThatFits(in: CGSize(width: 390, height: 400))
        XCTAssertLessThan(
            fitted.height,
            80,
            "Overflowing horizontal ScrollView inside EmojiCategoryDock must stay capsule-height instead of expanding into a circle (got \(fitted))"
        )
    }

    func testStatusReactionSheetErrorStatePinsCloseButtonToTopTrailing() async throws {
        let errorState = UiStateError<EmojiData>(throwable: KotlinThrowable(message: "offline"))
        let layout = StatusAddReactionSheetLayout(
            state: errorState,
            prefersExplicitClose: true,
            onSelect: { _ in },
            onClose: {}
        )
        .frame(width: 400, height: 380)
        .background(Color.white)
        .environment(\.colorScheme, .light)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousWindow = scene.windows.first { $0.isKeyWindow }
        let window = UIWindow(windowScene: scene)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousWindow?.makeKeyAndVisible()
        }

        let size = CGSize(width: 400, height: 380)
        let controller = UIHostingController(rootView: layout)
        controller.view.backgroundColor = .white
        window.frame = CGRect(origin: .zero, size: size)
        window.rootViewController = controller
        window.makeKeyAndVisible()
        controller.view.frame = CGRect(origin: .zero, size: size)
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(50))

        let rendererFormat = UIGraphicsImageRendererFormat()
        rendererFormat.scale = 1
        let image = UIGraphicsImageRenderer(size: size, format: rendererFormat).image { _ in
            controller.view.drawHierarchy(in: CGRect(origin: .zero, size: size), afterScreenUpdates: true)
        }
        let cgImage = try XCTUnwrap(image.cgImage)
        let width = cgImage.width
        let height = cgImage.height
        var pixels = [UInt8](repeating: 255, count: width * height * 4)
        let context = try XCTUnwrap(
            CGContext(
                data: &pixels,
                width: width,
                height: height,
                bitsPerComponent: 8,
                bytesPerRow: width * 4,
                space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            )
        )
        context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))

        var topTrailingNonWhite = 0
        var centerNonWhite = 0
        for y in 0..<height {
            for x in 0..<width {
                let offset = (y * width + x) * 4
                let r = pixels[offset]
                let g = pixels[offset + 1]
                let b = pixels[offset + 2]
                if r < 245 || g < 245 || b < 245 {
                    if x >= 320 && y < 80 {
                        topTrailingNonWhite += 1
                    } else if x >= 140 && x <= 260 && y >= 130 && y <= 250 {
                        centerNonWhite += 1
                    }
                }
            }
        }

        XCTAssertGreaterThan(
            topTrailingNonWhite,
            100,
            "Close button pixels must render in the top-trailing corner during error state"
        )
        XCTAssertEqual(
            centerNonWhite,
            0,
            "Close button must not float in the center of the sheet during error state"
        )
    }

    func testStaticThumbnailProcessorBoundsImagePixelsAndUsesStaticFrame() throws {
        let rendererFormat = UIGraphicsImageRendererFormat()
        rendererFormat.scale = 1
        let largeImage = UIGraphicsImageRenderer(size: CGSize(width: 256, height: 256), format: rendererFormat).image { ctx in
            UIColor.systemOrange.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 256, height: 256))
        }
        let pngData = try XCTUnwrap(largeImage.pngData())
        let processor = EmojiStaticThumbnailProcessor(maxPixelSize: 96)
        let options = KingfisherParsedOptionsInfo([.scaleFactor(3.0)])
        let processed = try XCTUnwrap(processor.process(item: .data(pngData), options: options))
        let cgImage = try XCTUnwrap(processed.cgImage)

        XCTAssertLessThanOrEqual(max(cgImage.width, cgImage.height), 96)
        XCTAssertNil(processed.kf.frameSource)
    }

    func testEmojiImageLoaderServesMemoryCachedThumbnailSynchronously() async throws {
        let emoji = makeEmoji(":cached_emoji:", category: "Cats")
        let maxPixelSize = EmojiImageLoader.canonicalPixelSize(for: 3.0)
        let processor = EmojiStaticThumbnailProcessor(maxPixelSize: maxPixelSize)
        let rendererFormat = UIGraphicsImageRendererFormat()
        rendererFormat.scale = 1
        let stub = UIGraphicsImageRenderer(size: CGSize(width: 32, height: 32), format: rendererFormat).image { ctx in
            UIColor.systemBlue.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: 32, height: 32))
        }
        try await KingfisherManager.shared.cache.store(
            stub,
            forKey: emoji.media.cacheKey,
            processorIdentifier: processor.identifier,
            toDisk: false
        )
        defer {
            Task {
                try? await KingfisherManager.shared.cache.removeImage(
                    forKey: emoji.media.cacheKey,
                    processorIdentifier: processor.identifier
                )
            }
        }

        let immediate = EmojiImageLoader.shared.cachedThumbnail(for: emoji.media, maxPixelSize: maxPixelSize)
        XCTAssertNotNil(immediate, "Memory-cached emoji thumbnail must be returned synchronously")
    }

    func testEmojiCollectionGridRecyclesCellsAcrossLargeMisskeyDataset() throws {
        var categories: [String: [UiEmoji]] = [:]
        for c in 0..<40 {
            let name = String(format: "%03d Pack %d", c, c)
            categories[name] = (0..<50).map { i in
                makeEmoji(":pack\(c)_emoji\(i):", category: name, keywords: ["pack\(c)", "emoji\(i)"])
            }
        }
        let content = EmojiPopupContent(
            categories: categories,
            recent: [],
            historyLoaded: true,
            dismissAction: .none
        ) { _ in }

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousWindow = scene.windows.first { $0.isKeyWindow }
        let window = UIWindow(windowScene: scene)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousWindow?.makeKeyAndVisible()
        }

        let size = CGSize(width: 390, height: 420)
        let controller = UIHostingController(rootView: content)
        window.frame = CGRect(origin: .zero, size: size)
        window.rootViewController = controller
        window.makeKeyAndVisible()
        controller.view.frame = CGRect(origin: .zero, size: size)
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()

        let collectionView = try XCTUnwrap(findCollectionView(in: controller.view), "Expected UIKit UICollectionView in iOS emoji picker")
        collectionView.layoutIfNeeded()
        XCTAssertEqual(collectionView.numberOfSections, 40)
        XCTAssertGreaterThan(collectionView.visibleCells.count, 0)
        XCTAssertLessThan(
            collectionView.visibleCells.count,
            80,
            "UICollectionView must recycle cells instead of instantiating all 2,000 items"
        )
    }

    func testEmojiCollectionGridIsEdgeToEdgeWithTransparentHeadersAndSheetScrollTracking() throws {
        let categories: [String: [UiEmoji]] = [
            "Alpha": [makeEmoji(":a1:", category: "Alpha"), makeEmoji(":a2:", category: "Alpha")],
            "Beta": [makeEmoji(":b1:", category: "Beta"), makeEmoji(":b2:", category: "Beta")],
        ]
        let content = EmojiPopupContent(
            categories: categories,
            recent: [],
            historyLoaded: true,
            dismissAction: .none
        ) { _ in }

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousWindow = scene.windows.first { $0.isKeyWindow }
        let window = UIWindow(windowScene: scene)
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousWindow?.makeKeyAndVisible()
        }

        let size = CGSize(width: 390, height: 420)
        let controller = UIHostingController(rootView: content)
        window.frame = CGRect(origin: .zero, size: size)
        window.rootViewController = controller
        window.makeKeyAndVisible()
        controller.view.frame = CGRect(origin: .zero, size: size)
        controller.view.setNeedsLayout()
        controller.view.layoutIfNeeded()

        let gridController = try XCTUnwrap(findGridController(in: controller))
        let collectionView = gridController.collectionView
        collectionView.layoutIfNeeded()

        // 1. Registered as contentScrollView on both grid VC and hosting VC for responsive sheet detents.
        XCTAssertTrue(gridController.contentScrollView(for: .top) === collectionView)
        XCTAssertTrue(controller.contentScrollView(for: .top) === collectionView)

        // 2. Collection view spans edge-to-edge across the entire container with top/bottom insets.
        let frameInRoot = collectionView.convert(collectionView.bounds, to: controller.view)
        XCTAssertEqual(frameInRoot.width, size.width, accuracy: 1.0)
        XCTAssertEqual(frameInRoot.height, size.height, accuracy: 1.0)
        XCTAssertGreaterThan(collectionView.contentInset.top, 40)
        XCTAssertGreaterThan(collectionView.contentInset.bottom, 40)

        // 3. Group title headers use transparent background (no opaque solid color / blur bar).
        let header = try XCTUnwrap(
            collectionView
                .visibleSupplementaryViews(ofKind: UICollectionView.elementKindSectionHeader)
                .compactMap { $0 as? EmojiCollectionSectionHeaderView }
                .first
        )
        XCTAssertTrue(header.backgroundColor == nil || header.backgroundColor == .clear)
        XCTAssertFalse(header.subviews.contains { $0 is UIVisualEffectView })
    }

    private func findGridController(in root: UIViewController) -> EmojiCollectionViewController? {
        if let grid = root as? EmojiCollectionViewController { return grid }
        for child in root.children {
            if let found = findGridController(in: child) {
                return found
            }
        }
        return nil
    }

    private func findCollectionView(in root: UIView) -> UICollectionView? {
        if let cv = root as? UICollectionView { return cv }
        for subview in root.subviews {
            if let found = findCollectionView(in: subview) {
                return found
            }
        }
        return nil
    }
}
