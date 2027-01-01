@testable import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
import SwiftUI
import UIKit
import XCTest

@MainActor
final class ArticleScrollStabilityTests: XCTestCase {
    private let fanboxAccountType = AccountType.GuestHost(host: "fanbox.cc")

    func testFanboxImageHeavyArticleWithCommentsScrollsStablyAndLazily() async throws {
        let article = makeFanboxImageHeavyArticle(imageCount: 15)
        let comments = (0..<20).map { makeCommentPost(index: $0) }
        var appearedComments = Set<Int>()

        try await withHostedArticle(
            article: article,
            commentsSection: {
                ArticleCommentsTitleView()
                ForEach(Array(comments.enumerated()), id: \.element.statusKey) { index, post in
                    AdaptiveTimelineCard(index: index, totalCount: comments.count) {
                        TimelineView(data: post, detailStatusKey: nil)
                            .padding(.horizontal, TimelineHorizontalInsets.content)
                            .padding(.top, StatusPostLayoutMetrics.topPadding)
                            .padding(.bottom, StatusPostLayoutMetrics.bottomPaddingWithoutActions)
                    }
                    .frame(maxWidth: 712, alignment: .leading)
                    .onAppear {
                        appearedComments.insert(index)
                    }
                }
            }
        ) { window, scrollView in
            XCTAssertTrue(
                appearedComments.isEmpty,
                "Offscreen comments below a long article must remain lazy on initial load (appeared=\(appearedComments))"
            )
            XCTAssertLessThan(
                scrollView.contentSize.height,
                25_000,
                "Initial contentSize (\(scrollView.contentSize.height)) must not explode from giant-sibling height contamination"
            )

            let metrics = try await performScrollbarSweep(window: window, scrollView: scrollView)
            assertStableSweep(metrics, maxPeakHeight: 25_000)
            XCTAssertTrue(
                appearedComments.contains(comments.count - 1),
                "Final comment must materialize after scrolling to the bottom (appeared=\(appearedComments)).\n\(metrics.traceSummary)"
            )
        }
    }

    func testFanboxMixedArticleWithLoadingCommentsScrollsMonotonically() async throws {
        let article = makeFanboxMixedArticle()
        let loadingCount = 3
        var appearedPlaceholders = Set<Int>()

        try await withHostedArticle(
            article: article,
            commentsSection: {
                ArticleCommentsTitleView()
                ForEach(0..<loadingCount, id: \.self) { index in
                    AdaptiveTimelineCard(index: index, totalCount: loadingCount) {
                        TimelinePlaceholderView()
                            .padding(.horizontal, TimelineHorizontalInsets.content)
                            .padding(.top, StatusPostLayoutMetrics.topPadding)
                            .padding(.bottom, StatusPostLayoutMetrics.bottomPaddingWithoutActions)
                    }
                    .frame(maxWidth: 712, alignment: .leading)
                    .onAppear {
                        appearedPlaceholders.insert(index)
                    }
                }
            }
        ) { window, scrollView in
            XCTAssertTrue(
                appearedPlaceholders.isEmpty,
                "Offscreen comment placeholders must remain lazy on initial load"
            )

            let metrics = try await performScrollbarSweep(window: window, scrollView: scrollView)
            assertStableSweep(metrics, maxPeakHeight: 12_000)
            XCTAssertTrue(
                appearedPlaceholders.contains(loadingCount - 1),
                "Bottom comment placeholder must materialize at the bottom.\n\(metrics.traceSummary)"
            )
        }
    }

    private struct SweepMetrics {
        let peakContentHeight: CGFloat
        let finalContentHeight: CGFloat
        let backwardsOffsetJumps: Int
        let bottomDragAttempts: Int
        let remainingAtEnd: CGFloat
        let traceSummary: String
    }

    private func withHostedArticle<CommentsContent: View>(
        article: UiArticle,
        @ViewBuilder commentsSection: @escaping () -> CommentsContent,
        body: (UIWindow, UIScrollView) async throws -> Void
    ) async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        let host = UIHostingController(
            rootView: NavigationStack {
                ArticleContentView(
                    article: article,
                    translation: nil,
                    accountType: fanboxAccountType,
                    onOpenProfile: { _, _ in },
                    onOpenMedia: { _, _, _ in },
                    onOpenURL: { _ in },
                    onDownloadFile: nil,
                    commentsSection: commentsSection
                )
                .navigationBarTitleDisplayMode(.inline)
            }
        )
        window.rootViewController = host
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        try await eventually(window: window) {
            guard let scrollView = self.findVerticalScrollView(in: window) else { return false }
            return scrollView.contentSize.height > scrollView.bounds.height
        }
        try await settleLayout(window: window)
        let scrollView = try XCTUnwrap(findVerticalScrollView(in: window))
        try await body(window, scrollView)
    }

    private func performScrollbarSweep(
        window: UIWindow,
        scrollView: UIScrollView
    ) async throws -> SweepMetrics {
        func minY() -> CGFloat { -scrollView.adjustedContentInset.top }
        func maxY() -> CGFloat {
            max(minY(), scrollView.contentSize.height - scrollView.bounds.height + scrollView.adjustedContentInset.bottom)
        }

        var peakHeight = scrollView.contentSize.height
        var lastActualY = scrollView.contentOffset.y
        var backwardsJumps = 0
        var trace: [String] = [
            String(format: "init: H=%.1f offsetY=%.1f maxY=%.1f", peakHeight, lastActualY, maxY())
        ]

        for step in 1...10 {
            let fraction = CGFloat(step) / 10.0
            let targetY = minY() + fraction * (maxY() - minY())
            scrollView.setContentOffset(CGPoint(x: scrollView.contentOffset.x, y: targetY), animated: false)
            try await settleLayout(window: window)

            let height = scrollView.contentSize.height
            let actualY = scrollView.contentOffset.y
            let currentMaxY = maxY()
            peakHeight = max(peakHeight, height)
            if targetY >= lastActualY - 1 && actualY < lastActualY - 10 {
                backwardsJumps += 1
            }
            trace.append(String(
                format: "sweep %2d/10: req=%.1f act=%.1f H=%.1f max=%.1f rem=%.1f",
                step, targetY, actualY, height, currentMaxY, currentMaxY - actualY
            ))
            lastActualY = actualY
        }

        var bottomAttempts = 1
        var stableCount = (maxY() - scrollView.contentOffset.y) <= 2 ? 1 : 0
        while stableCount < 2 && bottomAttempts < 12 {
            bottomAttempts += 1
            let targetY = maxY()
            scrollView.setContentOffset(CGPoint(x: scrollView.contentOffset.x, y: targetY), animated: false)
            try await settleLayout(window: window)

            let height = scrollView.contentSize.height
            let actualY = scrollView.contentOffset.y
            let currentMaxY = maxY()
            let remaining = currentMaxY - actualY
            peakHeight = max(peakHeight, height)
            if targetY >= lastActualY - 1 && actualY < lastActualY - 10 && remaining > 10 {
                backwardsJumps += 1
            }
            trace.append(String(
                format: "bot #%2d: req=%.1f act=%.1f H=%.1f max=%.1f rem=%.1f",
                bottomAttempts, targetY, actualY, height, currentMaxY, remaining
            ))
            lastActualY = actualY
            stableCount = remaining <= 2 ? stableCount + 1 : 0
        }

        return SweepMetrics(
            peakContentHeight: peakHeight,
            finalContentHeight: scrollView.contentSize.height,
            backwardsOffsetJumps: backwardsJumps,
            bottomDragAttempts: bottomAttempts,
            remainingAtEnd: maxY() - scrollView.contentOffset.y,
            traceSummary: trace.joined(separator: "\n")
        )
    }

    private func assertStableSweep(
        _ metrics: SweepMetrics,
        maxPeakHeight: CGFloat,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        XCTAssertEqual(
            metrics.backwardsOffsetJumps,
            0,
            "Monotonic downward scrollbar sweep must not snap contentOffset backwards.\n\(metrics.traceSummary)",
            file: file,
            line: line
        )
        XCTAssertLessThan(
            metrics.peakContentHeight,
            maxPeakHeight,
            "Content height must stay bounded while scrolling (peak=\(metrics.peakContentHeight), final=\(metrics.finalContentHeight), limit=\(maxPeakHeight)).\n\(metrics.traceSummary)",
            file: file,
            line: line
        )
        XCTAssertLessThanOrEqual(
            metrics.bottomDragAttempts,
            2,
            "Reaching the bottom after a scrollbar sweep should settle cleanly.\n\(metrics.traceSummary)",
            file: file,
            line: line
        )
        XCTAssertLessThanOrEqual(
            metrics.remainingAtEnd,
            2.0,
            "Scroll view must settle at the bottom.\n\(metrics.traceSummary)",
            file: file,
            line: line
        )
    }

    private func eventually(
        window: UIWindow,
        timeout: TimeInterval = 3.0,
        condition: () -> Bool
    ) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while !condition() {
            if Date() >= deadline {
                XCTFail("Timed out waiting for layout condition")
                return
            }
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(20))
        }
    }

    private func settleLayout(window: UIWindow) async throws {
        var lastHeight: CGFloat?
        var stableFrames = 0
        for _ in 0..<8 {
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(20))
            window.layoutIfNeeded()
            let currentHeight = findVerticalScrollView(in: window)?.contentSize.height ?? 0
            if let lastHeight, abs(currentHeight - lastHeight) < 0.5 {
                stableFrames += 1
                if stableFrames >= 2 { break }
            } else {
                stableFrames = 0
            }
            lastHeight = currentHeight
        }
    }

    private func findVerticalScrollView(in root: UIView) -> UIScrollView? {
        var queue: [UIView] = [root]
        var candidates: [UIScrollView] = []
        while !queue.isEmpty {
            let view = queue.removeFirst()
            if let scrollView = view as? UIScrollView, scrollView.bounds.height > 200 {
                candidates.append(scrollView)
            }
            queue.append(contentsOf: view.subviews)
        }
        return candidates.max(by: { $0.contentSize.height < $1.contentSize.height })
    }

    private func makeFanboxImageHeavyArticle(imageCount: Int) -> UiArticle {
        var blocks: [any UiArticleBlock] = [
            makeTextBlock(key: "intro", text: "Monthly Fanbox illustration pack.")
        ]
        for index in 0..<imageCount {
            let media = makeImage(
                url: "https://example.invalid/fanbox/img-\(index).png",
                previewUrl: "https://example.invalid/fanbox/thumb-\(index).png",
                description: "Illustration \(index + 1)",
                width: 1000,
                height: 1800
            )
            blocks.append(UiArticleBlockImage(key: "img-\(index)", media: media))
        }
        blocks.append(
            UiArticleBlockFile(
                key: "file-archive",
                name: "high_res_archive.zip",
                url: "https://example.invalid/fanbox/archive.zip",
                sizeBytes: KotlinLong(value: 48_000_000),
                extension: "zip",
                customHeaders: nil,
                proxy: ProxyRef.Unbound.shared
            )
        )
        return makeArticle(key: "fanbox:img-heavy", title: "Fanbox Illustration Pack", blocks: blocks)
    }

    private func makeFanboxMixedArticle() -> UiArticle {
        var blocks: [any UiArticleBlock] = (0..<4).map { index in
            makeTextBlock(
                key: "pre-\(index)",
                text: "Fanbox update paragraph #\(index + 1) describing the illustrations, sketches, and downloads included in this post."
            )
        }
        let specs: [(Float, Float)] = [
            (1200, 1800), (1200, 1700), (1600, 900), (1000, 2200),
            (1200, 1600), (1000, 1800), (1200, 1200), (1000, 2000),
            (1200, 1700), (1200, 1700), (1000, 2400), (1200, 1600),
        ]
        for (index, spec) in specs.enumerated() {
            let media = makeImage(
                url: "https://example.invalid/fanbox/mixed-\(index).png",
                previewUrl: "https://example.invalid/fanbox/mixed-thumb-\(index).png",
                description: "Mixed \(index + 1)",
                width: spec.0,
                height: spec.1
            )
            blocks.append(UiArticleBlockImage(key: "mixed-img-\(index)", media: media))
            if index.isMultiple(of: 2) {
                blocks.append(
                    makeTextBlock(
                        key: "caption-\(index)",
                        text: "Commentary for illustration \(index + 1)."
                    )
                )
            }
        }
        return makeArticle(key: "fanbox:mixed", title: "Fanbox Mixed Post", blocks: blocks)
    }

    private func makeArticle(key: String, title: String, blocks: [any UiArticleBlock]) -> UiArticle {
        let cover = makeImage(
            url: "https://example.invalid/fanbox/cover.png",
            previewUrl: "https://example.invalid/fanbox/cover.png",
            description: "Cover",
            width: 1200,
            height: 630
        )
        return UiArticle(
            key: key,
            title: title,
            content: UiArticleContent(blocks: blocks, rawText: title),
            cover: cover,
            publishDate: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_760_000_000_000).toUi(),
            author: nil,
            sourceUrl: "https://www.fanbox.cc/@creator/posts/\(key)",
            pluginId: nil,
            sourceLanguages: ["ja"]
        )
    }

    private func makeCommentPost(index: Int) -> UiTimelineV2.Post {
        let text = "Fanbox supporter comment #\(index + 1): love the lighting and color palette in this set!"
        let key = MicroBlogKey(id: "post:comment:\(index)", host: "fanbox.cc")
        let authorName = UiRichText(
            renderRuns: [RenderContent.Text(runs: [RenderRun.Text(text: "Supporter \(index + 1)", style: defaultRenderTextStyle())], block: RenderBlockStyle())],
            isRtl: false,
            raw: "Supporter \(index + 1)",
            innerText: "Supporter \(index + 1)",
            imageUrls: []
        )
        let user = UiProfile(
            key: MicroBlogKey(id: "supporter-\(index)", host: "fanbox.cc"),
            handle: UiHandle(raw: "supporter\(index)", host: "fanbox.cc", displayOverride: nil),
            avatar: nil as UiMediaImage?,
            nameInternal: authorName,
            platformId: "Fanbox",
            platformIcon: IconType.Material(icon: .fanbox),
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
        let rich = UiRichText(
            renderRuns: [RenderContent.Text(runs: [RenderRun.Text(text: text, style: defaultRenderTextStyle())], block: RenderBlockStyle())],
            isRtl: false,
            raw: text,
            innerText: text,
            imageUrls: []
        )
        return UiTimelineV2.Post(
            platformId: "Fanbox",
            images: [],
            sensitive: false,
            contentWarning: nil,
            user: user,
            platformIcon: IconType.Material(icon: .fanbox),
            sourceLanguages: [],
            translationDisplayState: .hidden,
            content: UiTranslatableText(original: rich, translation: nil),
            actions: [],
            poll: nil,
            statusKey: key,
            card: nil,
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_760_000_000_000).toUi(),
            emojiReactions: [],
            sourceChannel: nil,
            visibility: nil,
            replyToHandle: nil,
            references: [],
            clickEvent: ClickEventNoop.shared,
            mediaClickPolicy: .openPostClickEvent,
            accountType: fanboxAccountType,
            itemKey: key.description(),
            pluginId: nil,
            authorSubtitleInternal: nil,
            communityNote: nil,
            preferredMediaLayout: .grid,
            preferredShowGalleryContent: false,
            pluginWidgets: [],
            translationBar: nil,
            detectedSourceLanguage: nil,
            translationSuppressed: false,
            canTriggerTranslation: false
        )
    }

    private func makeTextBlock(key: String, text: String) -> UiArticleBlockText {
        UiArticleBlockText(
            key: key,
            content: RenderContent.Text(
                runs: [RenderRun.Text(text: text, style: defaultRenderTextStyle())],
                block: RenderBlockStyle()
            )
        )
    }

    private func makeImage(
        url: String,
        previewUrl: String,
        description: String,
        width: Float,
        height: Float
    ) -> UiMediaImage {
        UiMediaImage(
            url: url,
            previewUrl: previewUrl,
            description: description,
            height: height,
            width: width,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Unbound.shared
        )
    }

    private func defaultRenderTextStyle() -> RenderTextStyle {
        RenderTextStyle(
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
    }
}
