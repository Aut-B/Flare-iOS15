import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import UIKit
import XCTest
@testable import Flare

@MainActor
final class TranslationBarUIViewTests: XCTestCase {
    private final class StubTouch: UITouch {
        private let stubbedView: UIView?

        init(view: UIView?) {
            self.stubbedView = view
            super.init()
        }

        override var view: UIView? { stubbedView }
    }

    func testTimelineHeightMatchesLayoutAndScalesWithDynamicTypeForAllStates() throws {
        let states: [TranslationBarState] = [
            makeBarState(status: .idle),
            makeBarState(status: .translating),
            makeBarState(status: .translated, sourceCode: "ja", sourceName: "Japanese"),
            makeBarState(status: .failed),
        ]

        for state in states {
            let bar = TranslationBarUIView()
            bar.configure(state: state, preferredContentSizeCategory: .medium, onTap: {})
            let height1 = try XCTUnwrap(bar.timelineHeight(for: 320))
            let height2 = try XCTUnwrap(bar.timelineHeight(for: 320))
            XCTAssertGreaterThan(height1, 0, "\(state.status)")
            XCTAssertEqual(height1, height2, "\(state.status) must be deterministic")

            bar.frame = CGRect(x: 0, y: 0, width: 320, height: height1)
            bar.layoutIfNeeded()
            let label = try XCTUnwrap(bar.subviews.compactMap { $0 as? UILabel }.first)
            XCTAssertEqual(label.text, TranslationBarFormatting.accessibilityLabel(for: state))
            XCTAssertLessThanOrEqual(label.frame.maxY, bar.bounds.height + 0.5, "\(state.status)")
            XCTAssertGreaterThan(label.frame.midY, 0, "\(state.status)")
            XCTAssertEqual(label.frame.midY, bar.bounds.midY, accuracy: 1.0, "\(state.status)")

            switch state.status {
            case .idle:
                let expectedAction = UIColor.tintColor.withAlphaComponent(0.85).resolvedColor(with: bar.traitCollection)
                XCTAssertEqual(label.textColor.resolvedColor(with: bar.traitCollection), expectedAction)
                let icon = try XCTUnwrap(bar.subviews.compactMap { $0 as? UIImageView }.first { !$0.isHidden })
                XCTAssertNotNil(icon.image)
                XCTAssertEqual(
                    icon.tintColor.resolvedColor(with: bar.traitCollection),
                    expectedAction
                )
                XCTAssertLessThan(icon.frame.maxX, label.frame.minX)
            case .translated:
                let icon = try XCTUnwrap(bar.subviews.compactMap { $0 as? UIImageView }.first { !$0.isHidden })
                XCTAssertNotNil(icon.image)
                XCTAssertEqual(
                    icon.tintColor.resolvedColor(with: bar.traitCollection),
                    UIColor.flarePostSecondaryLabel.resolvedColor(with: bar.traitCollection)
                )
                let attributed = try XCTUnwrap(label.attributedText)
                XCTAssertTrue(attributed.string.contains(TranslationBarFormatting.label(for: state)))
                XCTAssertTrue(attributed.string.contains(TranslationBarFormatting.showOriginalLabel))
                let actionRange = (attributed.string as NSString).range(of: TranslationBarFormatting.showOriginalLabel)
                let actionColor = try XCTUnwrap(attributed.attribute(.foregroundColor, at: actionRange.location, effectiveRange: nil) as? UIColor)
                XCTAssertEqual(
                    actionColor.resolvedColor(with: bar.traitCollection),
                    UIColor.tintColor.withAlphaComponent(0.85).resolvedColor(with: bar.traitCollection)
                )
                XCTAssertNotEqual(
                    bar.tintColor.resolvedColor(with: bar.traitCollection),
                    UIColor.flarePostSecondaryLabel.resolvedColor(with: bar.traitCollection)
                )
                XCTAssertLessThan(icon.frame.maxX, label.frame.minX)
            case .translating:
                XCTAssertEqual(label.textColor, .flarePostSecondaryLabel)
                let spinner = try XCTUnwrap(bar.subviews.compactMap { $0 as? UIActivityIndicatorView }.first { !$0.isHidden })
                XCTAssertTrue(spinner.isAnimating)
                XCTAssertEqual(spinner.color, .flarePostSecondaryLabel)
                XCTAssertLessThan(spinner.frame.maxX, label.frame.minX)
            case .failed:
                let expectedError = UIColor.systemRed.withAlphaComponent(0.90).resolvedColor(with: bar.traitCollection)
                XCTAssertEqual(label.textColor.resolvedColor(with: bar.traitCollection), expectedError)
                let icon = try XCTUnwrap(bar.subviews.compactMap { $0 as? UIImageView }.first { !$0.isHidden })
                XCTAssertNotNil(icon.image)
                XCTAssertEqual(icon.tintColor.resolvedColor(with: bar.traitCollection), expectedError)
                XCTAssertLessThan(icon.frame.maxX, label.frame.minX)
            }

            let largeBar = TranslationBarUIView()
            largeBar.configure(state: state, preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge, onTap: {})
            let largeHeight = try XCTUnwrap(largeBar.timelineHeight(for: 320))
            XCTAssertGreaterThan(largeHeight, height1, "\(state.status) must scale with preferredContentSizeCategory")
        }

        let bar = TranslationBarUIView()
        bar.configure(state: makeBarState(status: .translating), preferredContentSizeCategory: .large, onTap: {})
        let container = UIView(frame: CGRect(x: 0, y: 0, width: 320, height: 60))
        container.addSubview(bar)
        bar.prepareForPoolRemoval()
        XCTAssertNil(bar.superview)
        XCTAssertNil(bar.timelineHeight(for: 320))
        let spinner = try XCTUnwrap(bar.subviews.compactMap { $0 as? UIActivityIndicatorView }.first)
        XCTAssertFalse(spinner.isAnimating)
    }

    func testTapBehaviorAndTightHitAreaAcrossAllStates() throws {
        let host = UIView(frame: CGRect(x: 0, y: 0, width: 320, height: 60))
        let bar = TranslationBarUIView()
        host.addSubview(bar)

        for status in [TranslationBarState.Status.idle, .translated, .failed] {
            var tapCount = 0
            bar.configure(
                state: makeBarState(status: status, sourceCode: "ja", sourceName: "Japanese"),
                preferredContentSizeCategory: .large
            ) {
                tapCount += 1
            }
            let height = try XCTUnwrap(bar.timelineHeight(for: 320))
            bar.frame = CGRect(x: 0, y: 0, width: 320, height: height)
            bar.layoutIfNeeded()

            let label = try XCTUnwrap(bar.subviews.compactMap { $0 as? UILabel }.first)
            let tap = try XCTUnwrap(bar.gestureRecognizers?.compactMap { $0 as? UITapGestureRecognizer }.first)
            XCTAssertTrue(tap.isEnabled, "\(status) must enable tap gesture")

            let labelPoint = CGPoint(x: label.frame.midX, y: bar.bounds.midY)
            XCTAssertTrue(host.hitTest(labelPoint, with: nil) === bar, "\(status) label point must hit bar")

            let trailingPoint = CGPoint(x: 310, y: bar.bounds.midY)
            XCTAssertTrue(host.hitTest(trailingPoint, with: nil) === host, "\(status) trailing whitespace must fall through")

            XCTAssertTrue(bar.accessibilityActivate(), "\(status) must activate via accessibility")
            XCTAssertEqual(tapCount, 1, "\(status) must invoke onTap")
        }

        var translatingTaps = 0
        bar.configure(state: makeBarState(status: .translating), preferredContentSizeCategory: .large) {
            translatingTaps += 1
        }
        let translatingHeight = try XCTUnwrap(bar.timelineHeight(for: 320))
        bar.frame = CGRect(x: 0, y: 0, width: 320, height: translatingHeight)
        bar.layoutIfNeeded()

        let label = try XCTUnwrap(bar.subviews.compactMap { $0 as? UILabel }.first)
        let tap = try XCTUnwrap(bar.gestureRecognizers?.compactMap { $0 as? UITapGestureRecognizer }.first)
        XCTAssertFalse(tap.isEnabled, ".translating must disable tap gesture")
        XCTAssertTrue(host.hitTest(CGPoint(x: label.frame.midX, y: bar.bounds.midY), with: nil) === bar,
                      ".translating must still capture hits on bar content to swallow parent taps")
        XCTAssertTrue(host.hitTest(CGPoint(x: 310, y: bar.bounds.midY), with: nil) === host,
                      ".translating trailing whitespace must fall through")
        XCTAssertFalse(bar.accessibilityActivate(), ".translating must not activate via accessibility")
        XCTAssertEqual(translatingTaps, 0, ".translating must not invoke onTap")
    }

    func testStatusUIKitViewHeightPlacementHeaderCleanupAndTapInterception() throws {
        let appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default)
        let longText = String(repeating: "This is a long post body for testing TLDR visibility. ", count: 20)

        for status in [TranslationBarState.Status.idle, .translating] {
            var openedURLs: [URL] = []
            let barState = makeBarState(
                status: status,
                clickEvent: ClickEventDeeplink(url: "flare://translate-post")
            )
            let postWithBar = makePost(
                id: "post-\(status)",
                text: "Hello world",
                replyToHandle: "@alice",
                translationBar: barState,
                postClickEvent: ClickEventDeeplink(url: "flare://open-post")
            )
            let view = StatusUIKitView()
            view.openURL = { openedURLs.append($0) }
            view.configure(data: postWithBar, appearance: appearance, showTranslate: true)
            let width: CGFloat = 360
            let heightWithBar = try XCTUnwrap(view.timelineHeight(for: width))
            view.frame = CGRect(x: 0, y: 0, width: width, height: heightWithBar)
            view.layoutIfNeeded()

            let barView = try XCTUnwrap(descendants(view).compactMap { $0 as? TranslationBarUIView }.first)
            let label = try XCTUnwrap(barView.subviews.compactMap { $0 as? UILabel }.first)
            let barPoint = label.convert(CGPoint(x: label.bounds.midX, y: label.bounds.midY), to: view)
            let hitBar = view.hitTest(barPoint, with: nil)
            XCTAssertTrue(hitBar === barView, "\(status) hit must land on TranslationBarUIView")

            let rootTap = try XCTUnwrap(view.gestureRecognizers?.compactMap { $0 as? UITapGestureRecognizer }.first)
            XCTAssertEqual(
                rootTap.delegate?.gestureRecognizer?(rootTap, shouldReceive: StubTouch(view: hitBar)),
                false,
                "\(status) touch inside TranslationBarUIView must not trigger post navigation"
            )

            let trailingPoint = barView.convert(CGPoint(x: barView.bounds.maxX - 4, y: barView.bounds.midY), to: view)
            let hitTrailing = view.hitTest(trailingPoint, with: nil)
            XCTAssertFalse(hitTrailing === barView)
            XCTAssertEqual(
                rootTap.delegate?.gestureRecognizer?(rootTap, shouldReceive: StubTouch(view: hitTrailing)),
                true,
                "Trailing whitespace beside bar should remain tappable for post navigation"
            )

            // Verify bar sits below replyTo row and above body text.
            let bodyView = try XCTUnwrap(view.subviews.compactMap { $0 as? RichTextUIView }.first)
            let replyRow = try XCTUnwrap(view.subviews.first { $0.frame.maxY <= barView.frame.minY + 1 && $0.frame.minY > 0 })
            XCTAssertLessThanOrEqual(replyRow.frame.maxY, barView.frame.minY + 0.5)
            XCTAssertLessThanOrEqual(barView.frame.maxY, bodyView.frame.minY + 0.5)

            // Verify header top-end contains no translation badge.
            let topEnd = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusTopEndView }.first)
            XCTAssertTrue(topEnd.subviews.allSatisfy { String(describing: type(of: $0)) != "TranslateStatusStateView" })

            // Verify excluding translation bar when showTranslate == false shrinks height.
            view.configure(data: postWithBar, appearance: appearance, showTranslate: false)
            let heightWithoutBar = try XCTUnwrap(view.timelineHeight(for: width))
            XCTAssertLessThan(heightWithoutBar, heightWithBar)
            XCTAssertTrue(descendants(view).compactMap { $0 as? TranslationBarUIView }.isEmpty)
            XCTAssertTrue(openedURLs.isEmpty)
        }

        // Verify detail TLDR-only attachment rules.
        let shortPost = makePost(id: "short", text: "Short text")
        let longPost = makePost(id: "long", text: longText)
        let detailView = StatusUIKitView()
        detailView.configure(data: shortPost, appearance: appearance, isDetail: true, showTranslate: true, aiTldrEnabled: true)
        XCTAssertTrue(descendants(detailView).compactMap { $0 as? StatusTranslateUIView }.isEmpty)

        detailView.configure(data: longPost, appearance: appearance, isDetail: true, showTranslate: true, aiTldrEnabled: false)
        XCTAssertTrue(descendants(detailView).compactMap { $0 as? StatusTranslateUIView }.isEmpty)

        detailView.configure(data: longPost, appearance: appearance, isDetail: true, showTranslate: true, aiTldrEnabled: true)
        let tldrView = try XCTUnwrap(descendants(detailView).compactMap { $0 as? StatusTranslateUIView }.first)
        let buttons = tldrView.subviews.flatMap { [$0] + $0.subviews }.compactMap { $0 as? UIButton }
        XCTAssertEqual(buttons.filter { !$0.isHidden }.count, 1, "Detail StatusTranslateUIView must only show TLDR button")
    }

    func testReplyPreviewUIViewShowsBarBelowHeaderAndSwallowsTaps() throws {
        let reply = makePost(
            id: "reply-1",
            text: "Reply content",
            translationBar: makeBarState(status: .idle),
            postClickEvent: ClickEventDeeplink(url: "flare://open-reply")
        )
        let preview = UiTimelineV2.ReplyPreview(items: [reply], target: nil, totalCount: nil)
        let view = ReplyPreviewUIView()
        let baseConfig = ReplyPreviewUIView.Configuration(
            showMedia: true,
            showSensitiveContent: false,
            expandContentWarning: false,
            showOriginalWithTranslation: false,
            showTranslate: true,
            absoluteTimestamp: false,
            postLineSpacing: .standard,
            avatarShape: TimelineAppearance.companion.Default.avatarShape,
            preferredContentSizeCategory: .large
        )
        view.configure(preview: preview, ownerKey: "owner", configuration: baseConfig)
        let heightWithBar = try XCTUnwrap(view.timelineHeight(for: 320))
        view.frame = CGRect(x: 0, y: 0, width: 320, height: heightWithBar)
        view.layoutIfNeeded()

        let barView = try XCTUnwrap(descendants(view).compactMap { $0 as? TranslationBarUIView }.first)
        let rowView = try XCTUnwrap(barView.superview)
        let rowTap = try XCTUnwrap(rowView.gestureRecognizers?.compactMap { $0 as? UITapGestureRecognizer }.first)
        let avatar = try XCTUnwrap(rowView.subviews.compactMap { $0 as? AvatarUIView }.first)
        let body = try XCTUnwrap(rowView.subviews.compactMap { $0 as? RichTextUIView }.first { $0.frame.minY >= barView.frame.maxY - 0.5 })
        XCTAssertLessThanOrEqual(avatar.frame.maxY, barView.frame.minY + 0.5)
        XCTAssertLessThanOrEqual(barView.frame.maxY, body.frame.minY + 0.5)

        let label = try XCTUnwrap(barView.subviews.compactMap { $0 as? UILabel }.first)
        let barPoint = label.convert(CGPoint(x: label.bounds.midX, y: label.bounds.midY), to: view)
        let hitBar = view.hitTest(barPoint, with: nil)
        XCTAssertTrue(hitBar === barView)
        XCTAssertEqual(rowTap.delegate?.gestureRecognizer?(rowTap, shouldReceive: StubTouch(view: hitBar)), false)

        var hiddenConfig = baseConfig
        hiddenConfig.showTranslate = false
        view.configure(preview: preview, ownerKey: "owner", configuration: hiddenConfig)
        let heightWithoutBar = try XCTUnwrap(view.timelineHeight(for: 320))
        XCTAssertLessThan(heightWithoutBar, heightWithBar)
    }

    func testFeedUIViewPlacesBarAboveTitleRendersVisibleTextAndInterceptsTaps() throws {
        let now = KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_700_000_000_000).toUi()
        let media = UiMediaImage(
            url: "https://example.invalid/thumb.png",
            previewUrl: "https://example.invalid/thumb.png",
            description: "Harbor sunset photo",
            height: 200,
            width: 300,
            sensitive: false,
            customHeaders: nil,
            proxy: ProxyRef.Unbound.shared
        )
        let feed = UiTimelineV2.Feed(
            title: "Original title",
            description: "Original description",
            descriptionHtml: nil,
            url: "https://example.invalid/article",
            sourceLanguages: ["ja"],
            translationDisplayState: .translated,
            createdAt: now,
            source: UiTimelineV2.FeedSource(name: "Blog", icon: nil, proxy: ProxyRef.Unbound.shared),
            media: media,
            clickEvent: ClickEventDeeplink(url: "https://example.invalid/article"),
            accountType: AccountType.Guest.shared,
            itemKey: "feed-1",
            pluginId: nil,
            preferredShowGalleryContent: false,
            translationBar: makeBarState(
                status: .translated,
                sourceCode: "ja",
                sourceName: "Japanese",
                clickEvent: ClickEventDeeplink(url: "flare://show-original")
            ),
            translatedTitle: "Translated title",
            translatedDescription: "Translated description"
        )

        var openedURLs: [URL] = []
        let view = FeedUIView()
        view.onOpenURL = { openedURLs.append($0) }
        view.configure(data: feed, showTranslate: true, showOriginalWithTranslation: false)
        let heightWithBar = try XCTUnwrap(view.timelineHeight(for: 340))
        view.frame = CGRect(x: 0, y: 0, width: 340, height: heightWithBar)
        view.layoutIfNeeded()

        let barView = try XCTUnwrap(view.subviews.compactMap { $0 as? TranslationBarUIView }.first { !$0.isHidden })
        let titleLabel = try XCTUnwrap(view.subviews.compactMap { $0 as? UILabel }.first { $0.text == "Translated title" })
        let descLabel = try XCTUnwrap(view.subviews.compactMap { $0 as? UILabel }.first { $0.text == "Translated description" })
        XCTAssertLessThanOrEqual(barView.frame.maxY, titleLabel.frame.minY + 0.5)
        XCTAssertLessThanOrEqual(titleLabel.frame.maxY, descLabel.frame.minY + 0.5)
        XCTAssertFalse(view.isAccessibilityElement, "Interactive TranslationBar must remain accessible")

        let barLabel = try XCTUnwrap(barView.subviews.compactMap { $0 as? UILabel }.first)
        let barPoint = barLabel.convert(CGPoint(x: barLabel.bounds.midX, y: barLabel.bounds.midY), to: view)
        let hitBar = view.hitTest(barPoint, with: nil)
        XCTAssertTrue(hitBar === barView)

        let feedTap = try XCTUnwrap(view.gestureRecognizers?.compactMap { $0 as? UITapGestureRecognizer }.first)
        XCTAssertEqual(
            feedTap.delegate?.gestureRecognizer?(feedTap, shouldReceive: StubTouch(view: hitBar)),
            false,
            "Feed tap must not fire when tapping TranslationBarUIView"
        )
        let trailingPoint = barView.convert(CGPoint(x: barView.bounds.maxX - 4, y: barView.bounds.midY), to: view)
        let hitTrailing = view.hitTest(trailingPoint, with: nil)
        XCTAssertFalse(hitTrailing === barView)
        XCTAssertEqual(feedTap.delegate?.gestureRecognizer?(feedTap, shouldReceive: StubTouch(view: hitTrailing)), true)

        XCTAssertTrue(barView.accessibilityActivate())
        XCTAssertEqual(openedURLs, [URL(string: "flare://show-original")!])

        // Verify VoiceOver exposes the interactive TranslationBarUIView and the feed article
        // with disjoint frames so Explore-by-Touch over the bar hits the bar directly.
        let elements = try XCTUnwrap(view.accessibilityElements as? [AnyObject])
        XCTAssertEqual(elements.count, 2)
        XCTAssertTrue(elements.first === barView)
        let articleElement = try XCTUnwrap(elements.last as? UIAccessibilityElement)
        XCTAssertFalse(articleElement.accessibilityFrameInContainerSpace.intersects(barView.frame))
        XCTAssertGreaterThan(articleElement.accessibilityFrameInContainerSpace.height, 0)
        XCTAssertGreaterThanOrEqual(articleElement.accessibilityFrameInContainerSpace.minY, barView.frame.maxY)
        XCTAssertTrue(articleElement.accessibilityTraits.contains(.button))
        let articleLabel = try XCTUnwrap(articleElement.accessibilityLabel)
        XCTAssertTrue(articleLabel.contains("Blog"))
        XCTAssertTrue(articleLabel.contains("Translated title"))
        XCTAssertTrue(articleLabel.contains("Translated description"))
        XCTAssertTrue(articleLabel.contains("Harbor sunset photo"))
        openedURLs.removeAll()
        XCTAssertTrue(articleElement.accessibilityActivate())
        XCTAssertEqual(openedURLs, [URL(string: "https://example.invalid/article")!])

        // Bilingual mode shows original + translation without truncating translation behind original.
        view.configure(data: feed, showTranslate: true, showOriginalWithTranslation: true)
        view.layoutIfNeeded()
        XCTAssertNotNil(view.subviews.compactMap { $0 as? UILabel }.first { $0.text == "Original title\nTranslated title" })
        let origDescLabel = try XCTUnwrap(view.subviews.compactMap { $0 as? UILabel }.first { !$0.isHidden && $0.text == "Original description" })
        let translatedDescLabel = try XCTUnwrap(view.subviews.compactMap { $0 as? UILabel }.first { !$0.isHidden && $0.text == "Translated description" })
        XCTAssertLessThan(origDescLabel.frame.maxY, translatedDescLabel.frame.minY)
        XCTAssertNotNil(view.subviews.compactMap { $0 as? BilingualDividerUIView }.first { !$0.isHidden })

        // showTranslate == false hides the bar and shrinks height.
        view.configure(data: feed, showTranslate: false, showOriginalWithTranslation: false)
        let heightWithoutBar = try XCTUnwrap(view.timelineHeight(for: 340))
        XCTAssertLessThan(heightWithoutBar, heightWithBar)
        XCTAssertTrue(barView.isHidden)
        XCTAssertTrue(view.isAccessibilityElement)
        XCTAssertNil(view.accessibilityElements)
        XCTAssertTrue(view.accessibilityLabel?.contains("Harbor sunset photo") == true)
    }

    func testSpinnerRestartsWhenReattachedToWindowOnlyInTranslatingState() throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let root = UIViewController()
        window.rootViewController = root
        window.isHidden = false
        defer { window.isHidden = true }

        let translatingBar = TranslationBarUIView()
        translatingBar.configure(state: makeBarState(status: .translating), preferredContentSizeCategory: .large, onTap: {})
        root.view.addSubview(translatingBar)
        let translatingSpinner = try XCTUnwrap(translatingBar.subviews.compactMap { $0 as? UIActivityIndicatorView }.first)
        XCTAssertTrue(translatingSpinner.isAnimating)

        translatingBar.removeFromSuperview()
        root.view.addSubview(translatingBar)
        XCTAssertTrue(translatingSpinner.isAnimating, "Spinner must restart animating when reattached to a window in .translating state")
        translatingBar.removeFromSuperview()

        for status in [TranslationBarState.Status.idle, .translated, .failed] {
            let bar = TranslationBarUIView()
            bar.configure(state: makeBarState(status: status, sourceCode: "ja", sourceName: "Japanese"), preferredContentSizeCategory: .large, onTap: {})
            root.view.addSubview(bar)
            let spinner = try XCTUnwrap(bar.subviews.compactMap { $0 as? UIActivityIndicatorView }.first)
            XCTAssertFalse(spinner.isAnimating, "\(status) must not animate")
            bar.removeFromSuperview()
            root.view.addSubview(bar)
            XCTAssertFalse(spinner.isAnimating, "\(status) must remain stopped on reattach")
            bar.removeFromSuperview()
        }
    }

    private func makeBarState(
        status: TranslationBarState.Status,
        sourceCode: String? = nil,
        sourceName: String? = nil,
        clickEvent: ClickEvent = ClickEventNoop.shared
    ) -> TranslationBarState {
        TranslationBarState(
            status: status,
            sourceLanguageCode: sourceCode,
            sourceLanguageDisplayName: sourceName,
            clickEvent: clickEvent
        )
    }

    private func makePost(
        id: String,
        text: String,
        replyToHandle: String? = nil,
        translationBar: TranslationBarState? = nil,
        postClickEvent: ClickEvent = ClickEventNoop.shared
    ) -> UiTimelineV2.Post {
        let style = RenderTextStyle(
            link: nil, bold: false, italic: false, strikethrough: false,
            monospace: false, code: false, underline: false, small: false, time: false, imageLink: nil
        )
        let rich = UiRichText(
            renderRuns: [RenderContent.Text(runs: [RenderRun.Text(text: text, style: style)], block: RenderBlockStyle())],
            isRtl: false, raw: text, innerText: text, imageUrls: []
        )
        let profile = UiProfile(
            key: MicroBlogKey(id: "user-\(id)", host: "example.invalid"),
            handle: UiHandle(raw: "alice", host: "example.invalid", displayOverride: "@alice"),
            avatar: nil as UiMediaImage?,
            nameInternal: rich,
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
            images: [],
            sensitive: false,
            contentWarning: nil,
            user: profile,
            platformIcon: IconType.Material(icon: .world),
            sourceLanguages: [],
            translationDisplayState: .hidden,
            content: UiTranslatableText(original: rich, translation: nil),
            actions: [],
            poll: nil,
            statusKey: MicroBlogKey(id: id, host: "example.invalid"),
            card: nil,
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0).toUi(),
            emojiReactions: [],
            sourceChannel: nil,
            visibility: nil,
            replyToHandle: replyToHandle,
            references: [],
            clickEvent: postClickEvent,
            mediaClickPolicy: .openStatusMedia,
            accountType: AccountType.Guest.shared,
            itemKey: id,
            pluginId: nil,
            authorSubtitleInternal: nil,
            communityNote: nil,
            preferredMediaLayout: .grid,
            preferredShowGalleryContent: false,
            pluginWidgets: [],
            translationBar: translationBar,
            detectedSourceLanguage: nil,
            translationSuppressed: false,
            canTriggerTranslation: true
        )
    }

    private func descendants(_ view: UIView) -> [UIView] {
        [view] + view.subviews.flatMap(descendants)
    }
}
