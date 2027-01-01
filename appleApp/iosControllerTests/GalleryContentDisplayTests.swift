import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import UIKit
import XCTest
@testable import Flare

@MainActor
final class GalleryContentDisplayTests: XCTestCase {
    func testAutoShowHideUpdatesVisibleTextAndInvalidatesHeightCache() async throws {
        let controller = UIGalleryTimelineController()
        controller.loadViewIfNeeded()
        controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 800)

        let post = makeMediaPost(
            id: "media-1",
            body: "Video Title",
            preferredShowGalleryContent: false
        )
        var content = TimelineContent()
        content.state = .loaded
        content.items = [.post(post)]
        controller.appearance = makeAppearance(display: .auto)
        controller.submit(content)
        await settle(controller)

        let hHidden = try cellHeight(in: controller, itemID: "g:media-1")
        let textsUnderAuto = try visibleTexts(in: controller, itemID: "g:media-1")
        XCTAssertFalse(textsUnderAuto.contains(where: { $0.contains("Video Title") }))

        controller.appearance = makeAppearance(display: .show)
        await settle(controller)

        let hShown = try cellHeight(in: controller, itemID: "g:media-1")
        let textsUnderShow = try visibleTexts(in: controller, itemID: "g:media-1")
        XCTAssertGreaterThan(hShown, hHidden, "Showing gallery caption must increase cell height")
        XCTAssertTrue(textsUnderShow.contains(where: { $0.contains("Video Title") }))

        let preferredPost = makeMediaPost(
            id: "media-1",
            body: "Video Title",
            preferredShowGalleryContent: true
        )
        content.items = [.post(preferredPost)]
        controller.appearance = makeAppearance(display: .auto)
        controller.submit(content)
        await settle(controller)

        let textsPreferredAuto = try visibleTexts(in: controller, itemID: "g:media-1")
        XCTAssertTrue(textsPreferredAuto.contains(where: { $0.contains("Video Title") }))

        controller.appearance = makeAppearance(display: .hide)
        await settle(controller)

        let hHiddenAgain = try cellHeight(in: controller, itemID: "g:media-1")
        let textsUnderHide = try visibleTexts(in: controller, itemID: "g:media-1")
        XCTAssertFalse(textsUnderHide.contains(where: { $0.contains("Video Title") }))
        XCTAssertEqual(hHiddenAgain, hHidden, accuracy: 0.5)
    }

    func testTextOnlyPostAndCoverlessFeedKeepTextUnderHide() async throws {
        let controller = UIGalleryTimelineController()
        controller.loadViewIfNeeded()
        controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 800)

        let textPost = makeMediaPost(
            id: "text-only",
            body: "Text only body",
            hasMedia: false,
            preferredShowGalleryContent: false
        )
        let coverlessFeed = makeFeed(
            id: "feed-no-cover",
            title: "Coverless Title",
            description: "Coverless Description",
            hasCover: false,
            preferredShowGalleryContent: false
        )
        var content = TimelineContent()
        content.state = .loaded
        content.items = [.post(textPost), .post(coverlessFeed)]
        controller.appearance = makeAppearance(display: .hide)
        controller.submit(content)
        await settle(controller)

        let postTexts = try visibleTexts(in: controller, itemID: "g:text-only")
        XCTAssertTrue(postTexts.contains(where: { $0.contains("Text only body") }))

        let feedTexts = try visibleTexts(in: controller, itemID: "g:feed-no-cover")
        XCTAssertTrue(feedTexts.contains(where: { $0.contains("Coverless Title") }))
        XCTAssertTrue(feedTexts.contains(where: { $0.contains("Coverless Description") }))
    }

    func testContentWarningGuardsBodyAndFallsBackWhenBodyEmpty() async throws {
        let controller = UIGalleryTimelineController()
        controller.loadViewIfNeeded()
        controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 800)

        let cwWithBody = makeMediaPost(
            id: "cw-body",
            body: "Sensitive Spoiler Body",
            contentWarning: "Spoiler Warning",
            preferredShowGalleryContent: true
        )
        let cwEmptyBody = makeMediaPost(
            id: "cw-empty",
            body: "",
            contentWarning: "Captionless Warning",
            preferredShowGalleryContent: true
        )
        var content = TimelineContent()
        content.state = .loaded
        content.items = [.post(cwWithBody), .post(cwEmptyBody)]
        controller.appearance = makeAppearance(display: .show, expandContentWarning: false)
        controller.submit(content)
        await settle(controller)

        let collapsedTexts = try visibleTexts(in: controller, itemID: "g:cw-body")
        XCTAssertTrue(collapsedTexts.contains(where: { $0.contains("Spoiler Warning") }))
        XCTAssertFalse(collapsedTexts.contains(where: { $0.contains("Sensitive Spoiler Body") }))

        controller.appearance = makeAppearance(display: .show, expandContentWarning: true)
        await settle(controller)

        let expandedTexts = try visibleTexts(in: controller, itemID: "g:cw-body")
        XCTAssertTrue(expandedTexts.contains(where: { $0.contains("Sensitive Spoiler Body") }))
        XCTAssertFalse(expandedTexts.contains(where: { $0.contains("Spoiler Warning") }))

        let emptyBodyTexts = try visibleTexts(in: controller, itemID: "g:cw-empty")
        XCTAssertTrue(emptyBodyTexts.contains(where: { $0.contains("Captionless Warning") }))
    }

    func testFeedWithCoverShowsTitleAndFallsBackToDescription() async throws {
        let controller = UIGalleryTimelineController()
        controller.loadViewIfNeeded()
        controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 800)

        let titledFeed = makeFeed(
            id: "feed-titled",
            title: "Article Headline",
            description: "Article Summary",
            hasCover: true,
            preferredShowGalleryContent: true
        )
        let blankTitleFeed = makeFeed(
            id: "feed-desc",
            title: "   ",
            description: "Fallback Description",
            hasCover: true,
            preferredShowGalleryContent: true
        )
        var content = TimelineContent()
        content.state = .loaded
        content.items = [.post(titledFeed), .post(blankTitleFeed)]
        controller.appearance = makeAppearance(display: .auto)
        controller.submit(content)
        await settle(controller)

        let titledTexts = try visibleTexts(in: controller, itemID: "g:feed-titled")
        XCTAssertTrue(titledTexts.contains(where: { $0.contains("Article Headline") }))
        XCTAssertFalse(titledTexts.contains(where: { $0.contains("Article Summary") }))

        let descTexts = try visibleTexts(in: controller, itemID: "g:feed-desc")
        XCTAssertTrue(descTexts.contains(where: { $0.contains("Fallback Description") }))

        controller.appearance = makeAppearance(display: .hide)
        await settle(controller)

        let hiddenTitledTexts = try visibleTexts(in: controller, itemID: "g:feed-titled")
        XCTAssertFalse(hiddenTitledTexts.contains(where: { $0.contains("Article Headline") }))
        let hiddenDescTexts = try visibleTexts(in: controller, itemID: "g:feed-desc")
        XCTAssertFalse(hiddenDescTexts.contains(where: { $0.contains("Fallback Description") }))
    }

    func testGalleryTypographyMatchesNormalBodyAndTitleWithMinusTwoAuthorAndInlineAvatar() async throws {
        let controller = UIGalleryTimelineController()
        controller.loadViewIfNeeded()
        controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 800)

        let post = makeMediaPost(
            id: "typo-post",
            body: "Normal Body Caption",
            preferredShowGalleryContent: true
        )
        let feed = makeFeed(
            id: "typo-feed",
            title: "Normal Feed Headline",
            description: "Feed Summary",
            hasCover: true,
            preferredShowGalleryContent: true
        )
        var content = TimelineContent()
        content.state = .loaded
        content.items = [.post(post), .post(feed)]
        let appearance = makeAppearance(display: .show)
        controller.appearance = appearance
        controller.submit(content)
        await settle(controller)

        let traits = UITraitCollection(preferredContentSizeCategory: appearance.preferredContentSizeCategory)
        let expectedBodyFont = UIFont.preferredFont(forTextStyle: .body, compatibleWith: traits)
        let expectedAuthorPointSize = max(expectedBodyFont.pointSize - 2, 1)
        let expectedInlineAvatar = AvatarScaleRole.inline.scaledSize(for: appearance.preferredContentSizeCategory)

        let postCell = try cell(in: controller, itemID: "g:typo-post")
        let richTexts = descendants(of: postCell).compactMap { $0 as? RichTextUIView }.filter { !$0.isHidden }
        let bodyRichText = try XCTUnwrap(richTexts.first { $0.text?.raw == "Normal Body Caption" })
        let authorRichText = try XCTUnwrap(richTexts.first { $0.text?.raw == "Author" })
        XCTAssertEqual(bodyRichText.baseTextStyle, .body)
        XCTAssertEqual(bodyRichText.baseTextColor, .flarePostLabel)
        XCTAssertEqual(authorRichText.baseTextStyle, .body)
        XCTAssertNil(authorRichText.baseTextWeight)
        XCTAssertEqual(authorRichText.baseTextColor, .flarePostSecondaryLabel)
        let authorLabel = try XCTUnwrap(descendants(of: authorRichText).compactMap { $0 as? UILabel }.first)
        let authorRenderedFont = try XCTUnwrap(authorLabel.attributedText?.attribute(.font, at: 0, effectiveRange: nil) as? UIFont)
        XCTAssertEqual(authorRenderedFont.pointSize, expectedAuthorPointSize, accuracy: 0.1)
        XCTAssertFalse(authorRenderedFont.fontDescriptor.symbolicTraits.contains(.traitBold))

        let postAvatar = try XCTUnwrap(descendants(of: postCell).compactMap { $0 as? AvatarUIView }.first)
        XCTAssertEqual(postAvatar.frame.size, CGSize(width: expectedInlineAvatar, height: expectedInlineAvatar))

        let feedCell = try cell(in: controller, itemID: "g:typo-feed")
        let feedLabels = descendants(of: feedCell).compactMap { $0 as? UILabel }.filter { !$0.isHidden }
        let titleLabel = try XCTUnwrap(feedLabels.first { $0.text == "Normal Feed Headline" })
        let sourceLabel = try XCTUnwrap(feedLabels.first { $0.text == "FeedSource" })
        XCTAssertEqual(titleLabel.font.pointSize, expectedBodyFont.pointSize, accuracy: 0.1)
        XCTAssertFalse(titleLabel.font.fontDescriptor.symbolicTraits.contains(.traitBold))
        XCTAssertEqual(sourceLabel.font.pointSize, expectedAuthorPointSize, accuracy: 0.1)
        XCTAssertFalse(sourceLabel.font.fontDescriptor.symbolicTraits.contains(.traitBold))
        XCTAssertEqual(
            sourceLabel.textColor.resolvedColor(with: traits),
            UIColor.flarePostSecondaryLabel.resolvedColor(with: traits)
        )
    }

    func testGalleryLoadingPlaceholdersUseStaggeredHeightsAndAdaptToContentDisplay() async throws {
        let controller = UIGalleryTimelineController()
        controller.loadViewIfNeeded()
        controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 800)

        var content = TimelineContent()
        content.state = .loading
        controller.appearance = makeAppearance(display: .auto)
        controller.submit(content)
        await settle(controller)

        let source = try dataSource(in: controller)
        XCTAssertEqual(source.snapshot().itemIdentifiers(inSection: 0).count, GalleryPlaceholderMetrics.loadingCount)

        let h0Auto = try cellHeight(in: controller, itemID: "gp:0")
        let h1Auto = try cellHeight(in: controller, itemID: "gp:1")
        XCTAssertGreaterThan(h0Auto, h1Auto + 20, "Variant 0 (0.78) should be taller than variant 1 (1.15)")

        controller.appearance = makeAppearance(display: .show)
        await settle(controller)
        let h0Show = try cellHeight(in: controller, itemID: "gp:0")
        XCTAssertGreaterThan(h0Show, h0Auto + 10, "Show mode should add caption skeleton lines to gallery placeholders")

        controller.appearance = makeAppearance(display: .auto, showMedia: false)
        await settle(controller)
        let h0TextOnly = try cellHeight(in: controller, itemID: "gp:0")
        XCTAssertLessThan(h0TextOnly, h0Auto - 50, "Disabling media should remove the media skeleton block")
    }

    private func makeAppearance(
        display: GalleryContentDisplay,
        expandContentWarning: Bool = false,
        showMedia: Bool = true
    ) -> GalleryUIKitAppearance {
        let helper = TimelinePresentationAppearancePatchHelper.shared
        var patch = helper.setGalleryContentDisplay(patch: helper.empty, value: display)
        patch = helper.setExpandContentWarning(patch: patch, value: expandContentWarning)
        patch = helper.setShowMedia(patch: patch, value: showMedia)
        return GalleryUIKitAppearance(
            timeline: helper.resolve(base: TimelineAppearance.companion.Default, patch: patch)
        )
    }

    private func makeMediaPost(
        id: String,
        body: String,
        contentWarning: String? = nil,
        hasMedia: Bool = true,
        preferredShowGalleryContent: Bool
    ) -> UiTimelineV2.Post {
        let media: [UiMedia] = hasMedia ? [
            UiMediaImage(
                url: "https://example.invalid/\(id).png",
                previewUrl: "https://example.invalid/\(id).png",
                description: nil,
                height: 600,
                width: 800,
                sensitive: false,
                customHeaders: nil,
                proxy: ProxyRef.Unbound.shared
            ),
        ] : []
        let profile = UiProfile(
            key: MicroBlogKey(id: "author", host: "example.invalid"),
            handle: UiHandle(raw: "author", host: "example.invalid", displayOverride: nil),
            avatar: nil as UiMediaImage?,
            nameInternal: makeRichText("Author"),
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
        return UiTimelineV2.Post(
            platformId: "mastodon",
            images: media,
            sensitive: false,
            contentWarning: contentWarning.map { UiTranslatableText(original: makeRichText($0), translation: nil) },
            user: profile,
            platformIcon: IconType.Material(icon: .world),
            sourceLanguages: [],
            translationDisplayState: .hidden,
            content: UiTranslatableText(original: makeRichText(body), translation: nil),
            actions: [],
            poll: nil,
            statusKey: MicroBlogKey(id: id, host: "example.invalid"),
            card: nil,
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0).toUi(),
            emojiReactions: [],
            sourceChannel: nil,
            visibility: nil,
            replyToHandle: nil,
            references: [],
            clickEvent: ClickEventNoop.shared,
            mediaClickPolicy: .openStatusMedia,
            accountType: AccountType.Guest.shared,
            itemKey: id,
            pluginId: nil,
            authorSubtitleInternal: nil,
            communityNote: nil,
            preferredMediaLayout: .grid,
            preferredShowGalleryContent: preferredShowGalleryContent,
            pluginWidgets: [],
            translationBar: nil,
            detectedSourceLanguage: nil,
            translationSuppressed: false,
            canTriggerTranslation: true
        )
    }

    private func makeFeed(
        id: String,
        title: String?,
        description: String?,
        hasCover: Bool,
        preferredShowGalleryContent: Bool
    ) -> UiTimelineV2.Feed {
        let cover: UiMediaImage? = hasCover ? UiMediaImage(
            url: "https://example.invalid/\(id)-cover.png",
            previewUrl: "https://example.invalid/\(id)-cover.png",
            description: nil,
            height: 600,
            width: 800,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Unbound.shared
        ) : nil
        return UiTimelineV2.Feed(
            title: title,
            description: description,
            descriptionHtml: nil,
            url: "https://example.invalid/\(id)",
            sourceLanguages: [],
            translationDisplayState: .hidden,
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0).toUi(),
            source: UiTimelineV2.FeedSource(name: "FeedSource", icon: nil, proxy: ProxyRef.Unbound.shared),
            media: cover,
            clickEvent: ClickEventNoop.shared,
            accountType: AccountType.Guest.shared,
            itemKey: id,
            pluginId: nil,
            preferredShowGalleryContent: preferredShowGalleryContent,
            translationBar: nil,
            translatedTitle: nil,
            translatedDescription: nil
        )
    }

    private func makeRichText(_ text: String) -> UiRichText {
        guard !text.isEmpty else {
            return UiRichText(renderRuns: [], isRtl: false, raw: "", innerText: "", imageUrls: [])
        }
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
            renderRuns: [RenderContent.Text(runs: [RenderRun.Text(text: text, style: style)], block: RenderBlockStyle())],
            isRtl: false,
            raw: text,
            innerText: text,
            imageUrls: []
        )
    }

    private func collectionView(in controller: UIGalleryTimelineController) throws -> UICollectionView {
        try XCTUnwrap(controller.view.subviews.compactMap { $0 as? UICollectionView }.first)
    }

    private func dataSource(in controller: UIGalleryTimelineController) throws -> UICollectionViewDiffableDataSource<Int, String> {
        let collection = try collectionView(in: controller)
        return try XCTUnwrap(collection.dataSource as? UICollectionViewDiffableDataSource<Int, String>)
    }

    private func settle(_ controller: UIGalleryTimelineController) async {
        let collection = controller.view.subviews.compactMap { $0 as? UICollectionView }.first
        for _ in 0..<15 {
            controller.view.setNeedsLayout()
            controller.view.layoutIfNeeded()
            collection?.layoutIfNeeded()
            try? await Task.sleep(for: .milliseconds(10))
        }
    }

    private func cellHeight(in controller: UIGalleryTimelineController, itemID: String) throws -> CGFloat {
        let collection = try collectionView(in: controller)
        let source = try dataSource(in: controller)
        let path = try XCTUnwrap(source.indexPath(for: itemID))
        let attributes = try XCTUnwrap(collection.layoutAttributesForItem(at: path))
        return attributes.frame.height
    }

    private func cell(in controller: UIGalleryTimelineController, itemID: String) throws -> UICollectionViewCell {
        let collection = try collectionView(in: controller)
        let source = try dataSource(in: controller)
        let path = try XCTUnwrap(source.indexPath(for: itemID))
        return try XCTUnwrap(collection.cellForItem(at: path))
    }

    private func descendants(of root: UIView) -> [UIView] {
        [root] + root.subviews.flatMap(descendants(of:))
    }

    private func visibleTexts(in controller: UIGalleryTimelineController, itemID: String) throws -> [String] {
        let cell = try cell(in: controller, itemID: itemID)
        return collectVisibleTexts(in: cell)
    }

    private func collectVisibleTexts(in root: UIView) -> [String] {
        guard !root.isHidden, root.alpha > 0.01 else { return [] }
        var texts: [String] = []
        if let label = root as? UILabel, let text = label.text, !text.isEmpty {
            texts.append(text)
        }
        if let textView = root as? UITextView, let text = textView.text, !text.isEmpty {
            texts.append(text)
        }
        for subview in root.subviews {
            texts.append(contentsOf: collectVisibleTexts(in: subview))
        }
        return texts
    }
}
