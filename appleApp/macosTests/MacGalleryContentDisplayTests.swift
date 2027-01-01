import AppKit
import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import SwiftUI
import XCTest

@MainActor
final class MacGalleryContentDisplayTests: XCTestCase {
    func testResolveGalleryPostTextContentHandlesCWAndBilingual() {
        let post = makePost(
            body: "Original Body",
            bodyTranslation: "Translated Body",
            contentWarning: "Original CW",
            contentWarningTranslation: "Translated CW",
            translationDisplayState: .translated
        )

        let cwSingle = resolveGalleryPostTextContent(
            post: post,
            showOriginalWithTranslation: false,
            expandContentWarning: false
        )
        XCTAssertEqual(cwSingle.map(\.raw), ["Translated CW"])

        let cwBilingual = resolveGalleryPostTextContent(
            post: post,
            showOriginalWithTranslation: true,
            expandContentWarning: false
        )
        XCTAssertEqual(cwBilingual.map(\.raw), ["Original CW", "Translated CW"])

        let bodyBilingual = resolveGalleryPostTextContent(
            post: post,
            showOriginalWithTranslation: true,
            expandContentWarning: true
        )
        XCTAssertEqual(bodyBilingual.map(\.raw), ["Original Body", "Translated Body"])

        let captionlessCW = makePost(
            body: "",
            contentWarning: "Captionless CW"
        )
        let fallbackCW = resolveGalleryPostTextContent(
            post: captionlessCW,
            showOriginalWithTranslation: false,
            expandContentWarning: true
        )
        XCTAssertEqual(fallbackCW.map(\.raw), ["Captionless CW"])
    }

    func testResolveGalleryFeedMediaTextPrefersTitleAndFallsBackToDescription() {
        let titled = makeFeed(
            title: "Original Title",
            translatedTitle: "Translated Title",
            description: "Original Description",
            translatedDescription: "Translated Description",
            translationDisplayState: .translated
        )
        let single = resolveGalleryFeedMediaText(feed: titled, showOriginalWithTranslation: false)
        XCTAssertEqual(single?.text, "Translated Title")
        XCTAssertEqual(single?.isTitle, true)

        let bilingual = resolveGalleryFeedMediaText(feed: titled, showOriginalWithTranslation: true)
        XCTAssertEqual(bilingual?.text, "Original Title\nTranslated Title")
        XCTAssertEqual(bilingual?.isTitle, true)

        let blankTitle = makeFeed(
            title: "   ",
            description: "Fallback Description"
        )
        let fallback = resolveGalleryFeedMediaText(feed: blankTitle, showOriginalWithTranslation: false)
        XCTAssertEqual(fallback?.text, "Fallback Description")
        XCTAssertEqual(fallback?.isTitle, false)

        let empty = makeFeed(title: "", description: "   ")
        XCTAssertNil(resolveGalleryFeedMediaText(feed: empty, showOriginalWithTranslation: false))
    }

    func testGalleryEstimatedMediaTextHeightReflectsDisplayMode() {
        let hiddenPreferredPost = makePost(body: "Caption", preferredShowGalleryContent: false)
        let shownPreferredPost = makePost(body: "Caption", preferredShowGalleryContent: true)
        let emptyPost = makePost(body: "", preferredShowGalleryContent: true)

        XCTAssertEqual(
            galleryEstimatedMediaTextHeight(
                post: hiddenPreferredPost,
                galleryContentDisplay: .auto,
                showOriginalWithTranslation: false,
                expandContentWarning: false
            ),
            0
        )
        XCTAssertGreaterThan(
            galleryEstimatedMediaTextHeight(
                post: hiddenPreferredPost,
                galleryContentDisplay: .show,
                showOriginalWithTranslation: false,
                expandContentWarning: false
            ),
            0
        )
        XCTAssertGreaterThan(
            galleryEstimatedMediaTextHeight(
                post: shownPreferredPost,
                galleryContentDisplay: .auto,
                showOriginalWithTranslation: false,
                expandContentWarning: false
            ),
            0
        )
        XCTAssertEqual(
            galleryEstimatedMediaTextHeight(
                post: shownPreferredPost,
                galleryContentDisplay: .hide,
                showOriginalWithTranslation: false,
                expandContentWarning: false
            ),
            0
        )
        XCTAssertEqual(
            galleryEstimatedMediaTextHeight(
                post: emptyPost,
                galleryContentDisplay: .show,
                showOriginalWithTranslation: false,
                expandContentWarning: false
            ),
            0
        )
    }

    func testTimelineGalleryItemViewHeightGrowsWhenCaptionShown() {
        _ = MacStatusActionAnimationTests.servicesReady
        let post = makePost(body: "Visible Gallery Caption", preferredShowGalleryContent: false)
        let hiddenHeight = hostedHeight(for: post, display: .auto)
        let shownHeight = hostedHeight(for: post, display: .show)
        XCTAssertGreaterThan(shownHeight, hiddenHeight)
    }

    func testPlaceholderTileUsesStaggeredHeightsAndAdaptsToContentDisplay() {
        _ = MacStatusActionAnimationTests.servicesReady
        XCTAssertEqual(GalleryPlaceholderMetrics.loadingCount, 12)
        XCTAssertNotEqual(
            GalleryPlaceholderMetrics.aspectRatio(for: 0),
            GalleryPlaceholderMetrics.aspectRatio(for: 1)
        )

        let h0Auto = hostedPlaceholderHeight(variant: 0, display: .auto, showMedia: true)
        let h1Auto = hostedPlaceholderHeight(variant: 1, display: .auto, showMedia: true)
        XCTAssertGreaterThan(h0Auto, h1Auto + 20)

        let h0Show = hostedPlaceholderHeight(variant: 0, display: .show, showMedia: true)
        XCTAssertGreaterThan(h0Show, h0Auto + 10)

        let h0TextOnly = hostedPlaceholderHeight(variant: 0, display: .auto, showMedia: false)
        XCTAssertLessThan(h0TextOnly, h0Auto - 50)
    }

    private func hostedPlaceholderHeight(
        variant: Int,
        display: GalleryContentDisplay,
        showMedia: Bool
    ) -> CGFloat {
        let helper = TimelinePresentationAppearancePatchHelper.shared
        var patch = helper.setGalleryContentDisplay(patch: helper.empty, value: display)
        patch = helper.setShowMedia(patch: patch, value: showMedia)
        let appearance = helper.resolve(base: TimelineAppearance.companion.Default, patch: patch)
        let host = NSHostingView(
            rootView: TimelineGalleryItemView(item: nil, placeholderVariant: variant)
                .frame(width: 220)
                .environment(\.timelineAppearance, appearance)
        )
        host.layoutSubtreeIfNeeded()
        return host.fittingSize.height
    }

    private func hostedHeight(for post: UiTimelineV2.Post, display: GalleryContentDisplay) -> CGFloat {
        let helper = TimelinePresentationAppearancePatchHelper.shared
        let appearance = helper.resolve(
            base: TimelineAppearance.companion.Default,
            patch: helper.setGalleryContentDisplay(patch: helper.empty, value: display)
        )
        let host = NSHostingView(
            rootView: TimelineGalleryItemView(item: post)
                .frame(width: 220)
                .environment(\.timelineAppearance, appearance)
        )
        host.layoutSubtreeIfNeeded()
        return host.fittingSize.height
    }

    private func makePost(
        body: String,
        bodyTranslation: String? = nil,
        contentWarning: String? = nil,
        contentWarningTranslation: String? = nil,
        translationDisplayState: TranslationDisplayState = .hidden,
        preferredShowGalleryContent: Bool = false
    ) -> UiTimelineV2.Post {
        let media = UiMediaImage(
            url: "https://example.invalid/item.png",
            previewUrl: "https://example.invalid/item.png",
            description: nil,
            height: 600,
            width: 800,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Unbound.shared
        )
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
        let cw = contentWarning.map {
            UiTranslatableText(
                original: makeRichText($0),
                translation: contentWarningTranslation.map(makeRichText)
            )
        }
        return UiTimelineV2.Post(
            platformId: "mastodon",
            images: [media],
            sensitive: false,
            contentWarning: cw,
            user: profile,
            platformIcon: IconType.Material(icon: .world),
            sourceLanguages: [],
            translationDisplayState: translationDisplayState,
            content: UiTranslatableText(
                original: makeRichText(body),
                translation: bodyTranslation.map(makeRichText)
            ),
            actions: [],
            poll: nil,
            statusKey: MicroBlogKey(id: "mac-gallery", host: "example.invalid"),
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
            itemKey: "mac-gallery",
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
        title: String?,
        translatedTitle: String? = nil,
        description: String?,
        translatedDescription: String? = nil,
        translationDisplayState: TranslationDisplayState = .hidden,
        preferredShowGalleryContent: Bool = true
    ) -> UiTimelineV2.Feed {
        let cover = UiMediaImage(
            url: "https://example.invalid/cover.png",
            previewUrl: "https://example.invalid/cover.png",
            description: nil,
            height: 600,
            width: 800,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Unbound.shared
        )
        return UiTimelineV2.Feed(
            title: title,
            description: description,
            descriptionHtml: nil,
            url: "https://example.invalid/feed",
            sourceLanguages: [],
            translationDisplayState: translationDisplayState,
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0).toUi(),
            source: UiTimelineV2.FeedSource(name: "FeedSource", icon: nil, proxy: ProxyRef.Unbound.shared),
            media: cover,
            clickEvent: ClickEventNoop.shared,
            accountType: AccountType.Guest.shared,
            itemKey: "mac-feed",
            pluginId: nil,
            preferredShowGalleryContent: preferredShowGalleryContent,
            translationBar: nil,
            translatedTitle: translatedTitle,
            translatedDescription: translatedDescription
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
}
