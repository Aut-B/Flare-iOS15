import XCTest
import UIKit
import SwiftUI
import KotlinSharedUI
import FlareAppleCore
import FlareAppleUI
@testable import Flare

@MainActor
final class StatusPostPresentationTests: XCTestCase {
    func testReplyPreviewFitsNativeTimelineAndClearsOnReuse() async throws {
        let host = "weibo.com"
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        func post(_ id: String, name: String, text: String, minutesAgo: Int64 = 5) -> UiTimelineV2.Post {
            let date = KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: now - minutesAgo * 60_000).toUi()
            let displayName = replyPost(id + "-name", text: name).content.original
            let user = UiProfile(
                key: MicroBlogKey(id: id, host: host),
                handle: UiHandle(raw: id, host: host, displayOverride: "@\(id)"),
                avatar: nil as UiMediaImage?, nameInternal: displayName, platformId: "VVo",
                platformIcon: IconType.Material(icon: .world), clickEvent: ClickEventNoop.shared,
                banner: nil, description: nil, sourceLanguages: [], translationDisplayState: .hidden,
                matrices: UiProfile.Matrices(fansCount: 0, followsCount: 0, statusesCount: 0, platformFansCount: nil),
                mark: [], bottomContent: nil, pluginId: nil, clearedMarks: [], url: nil,
                descriptionTranslation: nil, translationBar: nil
            )
            return replyPost(id, text: text, user: user, replyToHandle: nil, createdAt: date)
        }

        let root = post("linzhou", name: "林舟", text: "傍晚的海边很安静，想找一条能看日落的散步路线。")
        let preview = UiTimelineV2.ReplyPreview(
            items: [
                post("xiaoman", name: "小满", text: "从旧灯塔往西走，快到栈道时就能看到整片海。", minutesAgo: 4),
                post("haifeng", name: "海风记事", text: "可以提前半小时到，太阳下山之后海面还会亮一会儿。", minutesAgo: 2),
                post("shanyu", name: "山屿", text: "记得带外套。", minutesAgo: 1)
            ],
            target: ClickEventDeeplink(url: "https://weibo.example/replies"),
            totalCount: KotlinLong(value: 8)
        )
        let row = UiTimelineV2.TimelinePostItem(
            post: root,
            presentation: UiTimelineV2.PostPresentation(
                message: nil, inlineParents: [], quotes: [], repost: nil, notificationKey: nil, replyPreview: preview
            ),
            itemKey: root.itemKey
        )
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.overrideUserInterfaceStyle = .light
        let controller = UIViewController()
        controller.view.backgroundColor = .systemBackground
        window.rootViewController = controller
        window.isHidden = false
        defer { window.isHidden = true }

        let view = TimelineUIView(frame: .zero)
        view.backgroundColor = .systemBackground
        controller.view.addSubview(view)
        let width: CGFloat = 386
        func configure(_ item: UiTimelineV2) throws -> CGFloat {
            view.configure(data: item)
            view.prepareForFitting(width: width)
            let height = try XCTUnwrap(view.timelineHeight(for: width))
            view.frame = CGRect(x: 8, y: 84, width: width, height: height)
            view.layoutIfNeeded()
            return height
        }
        let withoutPreview = try configure(root)
        let withPreview = try configure(row)
        let previewView = try XCTUnwrap(descendants(view).compactMap { $0 as? ReplyPreviewUIView }.first)
        XCTAssertGreaterThan(withPreview, withoutPreview + 70)
        XCTAssertGreaterThanOrEqual(previewView.bounds.height, try XCTUnwrap(previewView.timelineHeight(for: previewView.bounds.width)))
        // Every visible row must fit inside the preview so no text is clipped by the cell.
        for row in previewView.subviews where !row.isHidden {
            XCTAssertLessThanOrEqual(row.frame.maxY, previewView.bounds.height + 0.5)
        }

        await Task.yield()
        view.layoutIfNeeded()
        let capture = UIGraphicsImageRenderer(bounds: view.bounds).image { _ in
            view.drawHierarchy(in: view.bounds, afterScreenUpdates: true)
        }
        let attachment = XCTAttachment(image: capture)
        attachment.name = "weibo-reply-preview-ios"
        attachment.lifetime = .keepAlways
        add(attachment)

        XCTAssertEqual(try configure(root), withoutPreview, accuracy: 1)
        XCTAssertNil(previewView.superview)
    }

    func testReplyPreviewRemeasuresWhenPostLineSpacingChanges() throws {
        let view = StatusUIKitView()
        let root = replyPost("root", replyToHandle: nil)
        let reply = replyPost("reply", text: "First line\nSecond line\nThird line", replyToHandle: nil)
        let preview = UiTimelineV2.ReplyPreview(items: [reply], target: nil, totalCount: nil)
        let width: CGFloat = 260

        func height(for spacing: PostLineSpacing) throws -> CGFloat {
            let appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default, postLineSpacing: spacing)
            view.configure(data: root, appearance: appearance, showTranslate: false, replyPreview: preview)
            view.prepareForFitting(width: width)
            let preview = try XCTUnwrap(descendants(view).compactMap { $0 as? ReplyPreviewUIView }.first)
            return try XCTUnwrap(preview.timelineHeight(for: width))
        }

        let standardHeight = try height(for: .standard)
        XCTAssertGreaterThan(try height(for: .extraWide), standardHeight)
        XCTAssertEqual(try height(for: .standard), standardHeight, accuracy: 0.5)
    }

    func testReplyPreviewInlineExpansionGrowsSynchronously() throws {
        let view = StatusUIKitView()
        let root = replyPost("root", replyToHandle: nil)
        let preview = UiTimelineV2.ReplyPreview(
            items: [replyPost("a", replyToHandle: nil), replyPost("b", replyToHandle: nil), replyPost("c", replyToHandle: nil)],
            target: nil,
            totalCount: nil
        )
        let width: CGFloat = 320
        var invalidations = 0
        view.onLocalHeightInvalidated = { invalidations += 1 }
        view.configure(data: root, appearance: StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default),
                       showTranslate: false, replyPreview: preview)
        view.prepareForFitting(width: width)
        let collapsed = try XCTUnwrap(view.timelineHeight(for: width))
        view.frame = CGRect(x: 0, y: 0, width: width, height: collapsed)
        view.layoutIfNeeded()

        let previewView = try XCTUnwrap(descendants(view).compactMap { $0 as? ReplyPreviewUIView }.first)
        let button = try XCTUnwrap(previewView.subviews.compactMap { $0 as? UIButton }.first { !$0.isHidden })
        button.sendActions(for: .primaryActionTriggered)

        XCTAssertEqual(invalidations, 1)
        let expanded = try XCTUnwrap(view.timelineHeight(for: width))
        XCTAssertGreaterThan(expanded, collapsed)
    }

    func testReplyPreviewFontsMatchMainPostBodyAndSecondarySizing() throws {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let replyDate = KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: now - 120_000).toUi()
        let root = replyPost("root-font", text: "Main post body text", replyToHandle: nil)
        let replyUser = UiProfile(
            key: MicroBlogKey(id: "reply-author", host: "weibo.com"),
            handle: UiHandle(raw: "reply-author", host: "weibo.com", displayOverride: "@reply-author"),
            avatar: nil as UiMediaImage?,
            nameInternal: replyPost("reply-name", text: "Reply Author").content.original,
            platformId: "VVo",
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
        let reply = replyPost("reply-1", text: "Reply body text", user: replyUser, replyToHandle: nil,
                              createdAt: replyDate, authorSubtitle: "Reply Subtitle")
        let cwReply = replyPost("reply-2", text: "Hidden body", user: replyUser, replyToHandle: nil,
                                createdAt: replyDate, contentWarning: "Reply CW")
        let preview = UiTimelineV2.ReplyPreview(
            items: [reply, cwReply],
            target: ClickEventDeeplink(url: "https://weibo.example/replies"),
            totalCount: KotlinLong(value: 8)
        )

        func renderedFont(in richText: RichTextUIView) -> UIFont? {
            if let attributed = descendants(richText).compactMap({ ($0 as? UILabel)?.attributedText }).first(where: { $0.length > 0 }),
               let font = attributed.attribute(.font, at: 0, effectiveRange: nil) as? UIFont {
                return font
            }
            if let attributed = descendants(richText).compactMap({ ($0 as? UITextView)?.attributedText }).first(where: { $0.length > 0 }),
               let font = attributed.attribute(.font, at: 0, effectiveRange: nil) as? UIFont {
                return font
            }
            return nil
        }

        for category in [UIContentSizeCategory.medium, .large, .extraExtraExtraLarge] {
            let expectedBody = UIFont.preferredFont(
                forTextStyle: .body,
                compatibleWith: UITraitCollection(preferredContentSizeCategory: category)
            ).pointSize
            let expectedSecondary = max(expectedBody - 2, 1)

            let appearance = StatusUIKitAppearance(
                timeline: TimelineAppearance.companion.Default,
                preferredContentSizeCategory: category
            )
            let statusView = StatusUIKitView()
            statusView.configure(data: root, appearance: appearance, showTranslate: false, replyPreview: preview)
            statusView.prepareForFitting(width: 360)
            statusView.frame = CGRect(x: 0, y: 0, width: 360, height: try XCTUnwrap(statusView.timelineHeight(for: 360)))
            statusView.layoutIfNeeded()

            let previewView = try XCTUnwrap(descendants(statusView).compactMap { $0 as? ReplyPreviewUIView }.first)
            let mainPostBodyRichText = try XCTUnwrap(
                statusView.subviews.compactMap { $0 as? RichTextUIView }.first { !$0.isHidden },
                "\(category)"
            )
            let mainPostBodyFont = try XCTUnwrap(renderedFont(in: mainPostBodyRichText), "\(category)")
            XCTAssertEqual(mainPostBodyFont.pointSize, expectedBody, accuracy: 0.01, "\(category)")

            let richTexts = descendants(previewView).compactMap { $0 as? RichTextUIView }.filter { !$0.isHidden }
            XCTAssertEqual(richTexts.count, 4, "\(category)")
            for richText in richTexts {
                let font = try XCTUnwrap(renderedFont(in: richText), "\(category)")
                XCTAssertEqual(font.pointSize, mainPostBodyFont.pointSize, accuracy: 0.01, "\(category)")
            }
            let authorRichTexts = richTexts.filter { $0.lineLimit == 1 }
            XCTAssertEqual(authorRichTexts.count, 2, "\(category)")
            for author in authorRichTexts {
                let font = try XCTUnwrap(renderedFont(in: author), "\(category)")
                let traits = font.fontDescriptor.object(forKey: .traits) as? [UIFontDescriptor.TraitKey: Any]
                let weight = (traits?[.weight] as? CGFloat) ?? 0
                XCTAssertGreaterThanOrEqual(weight, UIFont.Weight.semibold.rawValue - 0.05, "\(category)")
            }

            let dateLabels = descendants(previewView).compactMap { $0 as? DateTimeUILabel }.filter { !$0.isHidden }
            XCTAssertEqual(dateLabels.count, 2, "\(category)")
            for label in dateLabels {
                XCTAssertEqual(label.font.pointSize, expectedSecondary, accuracy: 0.01, "\(category)")
            }

            let subtitleLabel = try XCTUnwrap(
                descendants(previewView)
                    .compactMap { $0 as? UILabel }
                    .first { !$0.isHidden && $0.text == "Reply Subtitle" },
                "\(category)"
            )
            XCTAssertEqual(subtitleLabel.font.pointSize, expectedSecondary, accuracy: 0.01, "\(category)")

            let actionButton = try XCTUnwrap(previewView.subviews.compactMap { $0 as? UIButton }.first { !$0.isHidden })
            let actionAttr = try XCTUnwrap(actionButton.attributedTitle(for: .normal))
            let actionFont = try XCTUnwrap(actionAttr.attribute(.font, at: 0, effectiveRange: nil) as? UIFont)
            XCTAssertEqual(actionFont.pointSize, expectedSecondary, accuracy: 0.01, "\(category)")

            let cwButton = try XCTUnwrap(
                descendants(previewView)
                    .compactMap { $0 as? UIButton }
                    .first { !$0.isHidden && $0 !== actionButton },
                "\(category)"
            )
            let cwAttr = try XCTUnwrap(cwButton.attributedTitle(for: .normal))
            let cwFont = try XCTUnwrap(cwAttr.attribute(.font, at: 0, effectiveRange: nil) as? UIFont)
            XCTAssertEqual(cwFont.pointSize, expectedBody, accuracy: 0.01, "\(category)")
        }
    }

    func testLongRepostNameLeavesRoomForTheLocalizedLabel() throws {
        let name = "サムライ忍者GREENTEA / 原田くくま🥷🇯🇵"
        let style = RenderTextStyle(link: nil, bold: false, italic: false, strikethrough: false,
                                    monospace: false, code: false, underline: false, small: false, time: false, imageLink: nil)
        let rich = UiRichText(renderRuns: [RenderContent.Text(runs: [RenderRun.Text(text: name, style: style)], block: RenderBlockStyle())],
                              isRtl: false, raw: name, innerText: name, imageUrls: [])
        let user = UiProfile(key: MicroBlogKey(id: "retweeter", host: "x.com"),
                             handle: UiHandle(raw: "retweeter", host: "x.com", displayOverride: "@retweeter"),
                             avatar: nil as UiMediaImage?, nameInternal: rich, platformId: "xqt",
                             platformIcon: IconType.Material(icon: .x), clickEvent: ClickEventNoop.shared,
                             banner: nil, description: nil, sourceLanguages: [], translationDisplayState: .hidden,
                             matrices: UiProfile.Matrices(fansCount: 0, followsCount: 0, statusesCount: 0, platformFansCount: nil),
                             mark: [], bottomContent: nil, pluginId: nil, clearedMarks: [], url: nil,
                             descriptionTranslation: nil, translationBar: nil)
        let message = UiTimelineV2.Message(user: user, statusKey: MicroBlogKey(id: "repost", host: "x.com"), icon: .retweet,
                                          type: UiTimelineV2.MessageTypeLocalized(data: .repost, args: []),
                                          createdAt: replyPost("repost").createdAt, clickEvent: ClickEventNoop.shared,
                                          accountType: AccountType.Guest.shared, itemKey: nil)
        for width: CGFloat in [280, 348] {
            let view = StatusTopMessageUIView()
            view.configure(message: message, topMessageOnly: false, postTextContentSizeCategory: .medium,
                           isAbovePost: true)
            view.frame = CGRect(x: 0, y: 0, width: width, height: try XCTUnwrap(view.timelineHeight(for: width)))
            view.layoutIfNeeded()
            let label = try XCTUnwrap(view.subviews.compactMap { $0 as? UILabel }.first)
            let nameView = try XCTUnwrap(view.subviews.compactMap { $0 as? RichTextUIView }.first)
            let naturalWidth = label.sizeThatFits(CGSize(width: CGFloat.greatestFiniteMagnitude,
                                                       height: CGFloat.greatestFiniteMagnitude)).width
            XCTAssertGreaterThanOrEqual(label.bounds.width, naturalWidth)
            XCTAssertLessThanOrEqual(label.frame.maxX, width + 1)
            XCTAssertGreaterThan(nameView.bounds.width, 1)
            XCTAssertLessThan(nameView.frame.maxX, label.frame.minX)
            let icon = try XCTUnwrap(view.subviews.compactMap { $0 as? UIImageView }.first)
            XCTAssertEqual(icon.frame.midY, label.frame.minY + label.font.ascender - label.font.capHeight / 2, accuracy: 1)
        }
    }

    func testReplyContextIsHiddenForTheWholeInlineChainAndRestoredOnReuse() throws {
        let post = replyPost("reply")
        let parent = UiTimelineV2.TimelinePostItem(
            post: replyPost("parent"),
            presentation: UiTimelineV2.PostPresentation(message: nil, inlineParents: [], quotes: [], repost: nil, notificationKey: nil),
            itemKey: "parent"
        )
        let view = StatusUIKitView()
        let appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default)
        let replyText = String(localized: "Reply to \("@context")")
        func replyCount() -> Int {
            descendants(view).compactMap { $0 as? UILabel }.filter { $0.text == replyText }.count
        }

        view.configure(data: post, appearance: appearance)
        XCTAssertEqual(replyCount(), 1, "A standalone reply needs its context")
        view.configure(data: post, appearance: appearance, withLeadingPadding: true)
        XCTAssertEqual(replyCount(), 0, "A parent inside the conversation already has a connection line")
        view.configure(data: post, appearance: appearance, inlineParents: [parent])
        XCTAssertEqual(replyCount(), 0, "Both the main post and its inline parents must hide the redundant row")
        view.configure(data: post, appearance: appearance, showParents: false, inlineParents: [parent])
        XCTAssertEqual(replyCount(), 1, "Hiding the parent chain restores standalone context")
        view.configure(data: post, appearance: appearance)
        XCTAssertEqual(replyCount(), 1, "Reused cells must restore the reply row")
    }

    func testIconOnlyPostMessageStaysInsideItsHeader() throws {
        let post = replyPost("icon-only")
        let message = UiTimelineV2.Message(user: nil, statusKey: post.statusKey, icon: .retweet,
                                          type: UiTimelineV2.MessageTypeUnknown(rawType: ""),
                                          createdAt: post.createdAt, clickEvent: ClickEventNoop.shared,
                                          accountType: post.accountType, itemKey: nil)
        let view = StatusTopMessageUIView()
        view.configure(message: message, topMessageOnly: false, postTextContentSizeCategory: .medium)
        view.frame = CGRect(x: 0, y: 0, width: 280, height: try XCTUnwrap(view.timelineHeight(for: 280)))
        view.layoutIfNeeded()
        let icon = try XCTUnwrap(view.subviews.compactMap { $0 as? UIImageView }.first)
        XCTAssertTrue(view.bounds.contains(icon.frame))
        XCTAssertEqual(icon.frame.midY, view.bounds.midY, accuracy: 0.5)
    }

    func testOnlyStandaloneMessagesUseBodyColorAndKeepTheirSpacingOnReuse() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 0) as? UiTimelineV2.TimelinePostItem)
        let profile = try XCTUnwrap(row.post.user)
        let message = UiTimelineV2.Message(user: profile, statusKey: row.post.statusKey, icon: .retweet,
                                          type: UiTimelineV2.MessageTypeLocalized(data: .repost, args: []),
                                          createdAt: row.post.createdAt, clickEvent: ClickEventNoop.shared,
                                          accountType: row.post.accountType, itemKey: nil)
        let post = UiTimelineV2.TimelinePostItem(post: row.post,
            presentation: UiTimelineV2.PostPresentation(message: message, inlineParents: [], quotes: [], repost: nil, notificationKey: nil),
            itemKey: "repost")
        let user = UiTimelineV2.User(message: message, value: profile, createdAt: row.post.createdAt,
                                     statusKey: row.post.statusKey, button: [], accountType: row.post.accountType, itemKey: "user")
        let view = TimelineUIView()
        let cases: [(UiTimelineV2, CGFloat?)] = [(post, 2), (message, nil), (user, 8), (post, 2)]
        for (data, spacing) in cases {
            view.configure(data: data)
            view.prepareForFitting(width: 370)
            view.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(view.timelineHeight(for: 370)))
            view.layoutIfNeeded()
            let messageView = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusTopMessageUIView }.first)
            if let spacing {
                let container = try XCTUnwrap(messageView.superview)
                let content = try XCTUnwrap(view.subviews.first { $0 is StatusUIKitView || $0 is TimelineUserUIView })
                XCTAssertEqual(content.frame.minY - container.frame.maxY, spacing)
            }
            let suffix = try XCTUnwrap(messageView.subviews.compactMap { $0 as? UILabel }.first)
            let name = try XCTUnwrap(messageView.subviews.compactMap { $0 as? RichTextUIView }.first)
            let icon = try XCTUnwrap(messageView.subviews.compactMap { $0 as? UIImageView }.first)
            let bodyFont = UIFont.preferredFont(forTextStyle: .body, compatibleWith: UITraitCollection(preferredContentSizeCategory: view.appearance.preferredContentSizeCategory))
            XCTAssertEqual(suffix.font.pointSize, bodyFont.pointSize - (data is UiTimelineV2.TimelinePostItem ? 2 : 0))
            let nameText = try XCTUnwrap(descendants(name).compactMap { ($0 as? UILabel)?.attributedText }.first)
            let nameFont = try XCTUnwrap(nameText.attribute(.font, at: 0, effectiveRange: nil) as? UIFont)
            XCTAssertEqual(nameFont.pointSize, suffix.font.pointSize)
            XCTAssertTrue(nameFont.fontDescriptor.symbolicTraits.contains(.traitBold))
            let expectedColor: UIColor = data is UiTimelineV2.Message ? .flarePostLabel : .flarePostSecondaryLabel
            XCTAssertEqual(suffix.textColor, expectedColor)
            XCTAssertEqual(name.baseTextColor, expectedColor)
            XCTAssertEqual(icon.tintColor, .flarePostSecondaryLabel)
            if data is UiTimelineV2.TimelinePostItem {
                let topEnd = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusTopEndView }.first)
                let timestamp = try XCTUnwrap(topEnd.subviews.compactMap { $0 as? DateTimeUILabel }.first)
                XCTAssertEqual(timestamp.font.pointSize, suffix.font.pointSize)
            }
        }
    }

    func testReplyContextHasEqualSpacingAndQuoteUsesAttachmentSpacing() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 0) as? UiTimelineV2.TimelinePostItem)
        let appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default)
        let cases: [(String, Bool, Bool, CGFloat, CGFloat)] = [
            ("Reply body", true, false, 4, 4),
            ("", true, true, 4, 4),
            ("", true, false, 4, StatusPostLayoutMetrics.actionsSpacing),
            ("", false, true, 10, 10),
        ]
        for (text, includeReply, includeQuote, topSpacing, bottomSpacing) in cases {
            let post = replyPost("spacing", text: text, user: row.post.user,
                                 replyToHandle: includeReply ? "@context" : nil, actions: row.post.actions)
            let view = StatusUIKitView()
            view.configure(data: post, appearance: appearance, showTranslate: false, quotes: includeQuote ? [row.post] : [])
            view.prepareForFitting(width: 370)
            view.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(view.timelineHeight(for: 370)))
            view.layoutIfNeeded()
            let header = try XCTUnwrap(view.subviews.first { $0 is UserOnelineUIView || $0 is UserCompatUIView })
            let next: UIView
            if !text.isEmpty {
                next = try XCTUnwrap(view.subviews.first { $0 is RichTextUIView })
            } else if includeQuote {
                let quote = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusUIKitView }.first { $0 !== view })
                next = try XCTUnwrap(quote.superview)
            } else {
                next = try XCTUnwrap(descendants(view).first { $0 is StatusActionsUIView })
            }
            if includeReply {
                let reply = try XCTUnwrap(descendants(view).compactMap { $0 as? UILabel }
                    .first { $0.text == String(localized: "Reply to \("@context")") })
                let replyFrame = reply.convert(reply.bounds, to: view)
                XCTAssertEqual(replyFrame.minY - header.frame.maxY, topSpacing)
                XCTAssertEqual(next.convert(next.bounds, to: view).minY - replyFrame.maxY, bottomSpacing)
            } else {
                XCTAssertEqual(next.convert(next.bounds, to: view).minY - header.frame.maxY, topSpacing)
            }
        }
    }

    func testSwiftUIQuoteOnlyReplyReplacesAttachmentGapWithPaddedReplyRow() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 0) as? UiTimelineV2.TimelinePostItem)
        let profile = try XCTUnwrap(row.post.user)
        let quote = replyPost("quote", text: "Quoted text", user: profile, replyToHandle: nil)
        let helper = TimelinePresentationAppearancePatchHelper.shared
        let appearance = helper.resolve(base: TimelineAppearance.companion.Default,
            patch: helper.setFullWidthPost(patch: helper.empty, value: false))
        func height(replyTo: String?) throws -> CGFloat {
            let post = replyPost("reply", text: "", user: profile, replyToHandle: replyTo)
            let renderer = ImageRenderer(content:
                StatusView(data: post, forceHideActions: true, quotes: [quote])
                    .environment(\.timelineAppearance, appearance)
                    .frame(width: 370)
            )
            return CGFloat(try XCTUnwrap(renderer.cgImage).height)
        }

        let prompt = ImageRenderer(content: HStack(spacing: 4) {
            Image(fontAwesome: .reply)
            Text("Reply to @context")
        }.font(.body))
        let promptHeight = CGFloat(try XCTUnwrap(prompt.cgImage).height)
        XCTAssertEqual(try height(replyTo: "@context") - height(replyTo: nil), promptHeight + 8 - 10, accuracy: 1)
    }

    func testSwiftUIQuoteSeparatesUserRowAndBodyByFourPoints() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 0) as? UiTimelineV2.TimelinePostItem)
        let profile = try XCTUnwrap(row.post.user)
        func height(text: String, user: UiProfile?) throws -> CGFloat {
            let quote = replyPost("quote", text: text, user: user, replyToHandle: nil)
            let renderer = ImageRenderer(content:
                StatusView(data: quote, isQuote: true, forceHideActions: true).frame(width: 346)
            )
            renderer.scale = 3
            return CGFloat(try XCTUnwrap(renderer.cgImage).height) / renderer.scale
        }
        let header = try height(text: "", user: profile)
        let body = try height(text: "Quoted text", user: nil)
        XCTAssertEqual(try height(text: "Quoted text", user: profile) - header - body, 4, accuracy: 0.5)
    }

    func testPostGeometryUsesTheSameInsetsForLayoutAndMeasurement() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default)
        for detail in [false, true] {
            let view = StatusUIKitView()
            view.configure(data: row.post, appearance: appearance, isDetail: detail,
                           withLeadingPadding: !detail, showTranslate: false, quotes: [row.post])
            view.prepareForFitting(width: 370)
            view.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(view.timelineHeight(for: 370)))
            view.layoutIfNeeded()
            let avatar = try XCTUnwrap(view.subviews.compactMap { $0 as? AvatarUIView }.first
                ?? descendants(view).compactMap { $0 as? UserCompatUIView }.first?.avatar)
            XCTAssertEqual(avatar.bounds.size, CGSize(width: 48, height: 48))
            let quote = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusUIKitView }.first { $0 !== view })
            let quoteContainer = try XCTUnwrap(quote.superview)
            let header = try XCTUnwrap(view.subviews.first { $0 is UserOnelineUIView || $0 is UserCompatUIView })
            let body = try XCTUnwrap(view.subviews.compactMap { $0 as? RichTextUIView }.first)
            XCTAssertEqual(body.frame.minY - header.frame.maxY, detail ? 8 : 4)
            if let fullWidthHeader = header as? UserCompatUIView {
                let author = try XCTUnwrap(fullWidthHeader.name.superview)
                XCTAssertEqual(author.center.y, avatar.center.y, accuracy: 1)
                let font = UIFont.preferredFont(forTextStyle: .body,
                    compatibleWith: UITraitCollection(preferredContentSizeCategory: appearance.preferredContentSizeCategory))
                XCTAssertEqual(fullWidthHeader.handleLabel.font.pointSize, font.pointSize - 2)
            } else if let onelineHeader = header as? UserOnelineUIView {
                let font = UIFont.preferredFont(forTextStyle: .body,
                    compatibleWith: UITraitCollection(preferredContentSizeCategory: appearance.preferredContentSizeCategory))
                XCTAssertEqual(avatar.frame.minY - header.frame.minY, font.ascender - font.capHeight, accuracy: 1)
                XCTAssertEqual(onelineHeader.handleLabel.font.pointSize, font.pointSize - 2)
            } else {
                XCTFail("Expected UserOnelineUIView or UserCompatUIView header")
            }
            XCTAssertEqual(quoteContainer.frame.minY - body.frame.maxY, 10)
            XCTAssertEqual(quote.frame.minX, 12)
            XCTAssertEqual(quoteContainer.bounds.maxX - quote.frame.maxX, 12)
            XCTAssertEqual(quote.frame.minY, 12)
        }

        let cell = TimelineUIKitCollectionViewCell(frame: CGRect(x: 0, y: 0, width: 390, height: 500))
        cell.configureTimeline(data: row, index: 0, totalCount: 1,
                               appearance: TimelineUIKitAppearance(timeline: TimelineAppearance.companion.Default),
                               detailStatusKey: nil, aiTldrEnabled: false, isMultipleColumn: false, openURL: nil)
        cell.layoutIfNeeded()
        let timeline = try XCTUnwrap(descendants(cell).compactMap { $0 as? TimelineUIView }.first)
        let frame = timeline.convert(timeline.bounds, to: cell)
        XCTAssertEqual(frame.minY, 12)
        XCTAssertEqual(frame.minX, 10)
        XCTAssertEqual(frame.maxX, 380)

        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        let layout = UICollectionViewFlowLayout()
        let collection = UICollectionView(frame: .zero, collectionViewLayout: layout)
        XCTAssertEqual(controller.collectionView(collection, layout: layout, minimumInteritemSpacingForSectionAt: 0), 0)
    }

    func testListAndDetailActionsUseCompactCountsAndSixteenPointIcons() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 0) as? UiTimelineV2.TimelinePostItem)
        for category in [UIContentSizeCategory.medium, .extraExtraExtraLarge] {
            let actions = StatusActionsUIView()
            let expectedFont = UIFont.preferredFont(forTextStyle: .body, compatibleWith: UITraitCollection(preferredContentSizeCategory: category))
            var listHeight: CGFloat?
            for detail in [false, true] {
                actions.configure(data: Array(row.post.actions), useText: false, postActionStyle: .stretch,
                                  showNumbers: true, isDetail: detail, isPostContent: true,
                                  preferredContentSizeCategory: category)
                let count = try XCTUnwrap(descendants(actions).compactMap { $0 as? UILabel }.first { $0.text == "1" })
                XCTAssertEqual(count.font.pointSize, expectedFont.pointSize - 2)
                XCTAssertEqual(count.textColor, .flarePostSecondaryLabel)
                actions.frame.size = actions.sizeThatFits(CGSize(width: 370, height: CGFloat.greatestFiniteMagnitude))
                actions.layoutIfNeeded()
                let icons = descendants(actions).compactMap { $0 as? UIImageView }.filter { !$0.isHidden }
                XCTAssertFalse(icons.isEmpty)
                XCTAssertTrue(icons.allSatisfy { $0.bounds.height == 16 })
                let height = try XCTUnwrap(actions.timelineHeight(for: 370))
                if let listHeight { XCTAssertEqual(height, listHeight) } else { listHeight = height }
            }
        }
    }

    func testTimelineRowsSharePostInsetsAndMessageStyle() async throws {
        let fixture = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0) as? UiTimelineV2.TimelinePostItem)
        let fixtureUser = try XCTUnwrap(fixture.post.user)
        let avatarURL = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).png")
        defer { try? FileManager.default.removeItem(at: avatarURL) }
        let avatarImage = UIGraphicsImageRenderer(size: CGSize(width: 48, height: 48)).image { context in
            UIColor(red: 91 / 255, green: 128 / 255, blue: 165 / 255, alpha: 1).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 48, height: 48))
        }
        try XCTUnwrap(avatarImage.pngData()).write(to: avatarURL)
        let avatar = UiMediaImage(url: avatarURL.absoluteString, previewUrl: avatarURL.absoluteString, description: nil,
                                  height: 48, width: 48, sensitive: false, customHeaders: nil, proxy: ProxyRef.Unbound.shared)
        func profile(_ handle: String, _ name: String) -> UiProfile {
            UiProfile(key: MicroBlogKey(id: handle, host: "example.org"),
                handle: UiHandle(raw: handle, host: "example.org", displayOverride: "@\(handle)"),
                avatar: avatar, nameInternal: replyPost(handle, text: name).content.original,
                platformId: fixtureUser.platformId, platformIcon: fixtureUser.platformIcon, clickEvent: ClickEventNoop.shared,
                banner: nil, description: nil, sourceLanguages: [], translationDisplayState: .hidden,
                matrices: fixtureUser.matrices, mark: [], bottomContent: nil, pluginId: nil, clearedMarks: [], url: nil,
                descriptionTranslation: nil, translationBar: nil)
        }
        let createdAt = KotlinInstant.companion.fromEpochMilliseconds(
            epochMilliseconds: Int64((Date().timeIntervalSince1970 - 300) * 1_000)).toUi()
        let post = replyPost("alex", text: "A quiet afternoon at the coast.", user: profile("alex", "Alex Rivera"),
                            replyToHandle: nil, actions: Array(fixture.post.actions), createdAt: createdAt)
        func message(_ id: String, _ name: String, _ icon: UiIcon, _ text: String) -> UiTimelineV2.Message {
            UiTimelineV2.Message(user: profile(id, name), statusKey: post.statusKey, icon: icon,
                type: UiTimelineV2.MessageTypeRaw(content: text), createdAt: fixture.post.createdAt,
                clickEvent: ClickEventNoop.shared, accountType: post.accountType, itemKey: id)
        }
        let repost = UiTimelineV2.TimelinePostItem(post: post, presentation: UiTimelineV2.PostPresentation(
            message: message("sam", "Sam Lee", .retweet, "reposted"), inlineParents: [], quotes: [], repost: nil, notificationKey: nil),
            itemKey: "repost")
        let user = UiTimelineV2.User(message: message("jordan", "Jordan Kim", .follow, "followed you"), value: profile("mei", "Mei Chen"),
            createdAt: post.createdAt, statusKey: post.statusKey, button: [], accountType: post.accountType, itemKey: "user")
        var input = TimelineContent()
        input.state = .loaded
        input.items = [.post(repost), .post(user), .post(message("flare", "Flare Team", .pin, "pinned a post"))]

        let helper = TimelinePresentationAppearancePatchHelper.shared
        let layouts: [(TimelineDisplayMode, CGFloat, String)] = [(.plain, 0, "plain"), (.card, 8, "card")]
        for (mode, outerInset, name) in layouts {
            let controller = UITimelineCollectionViewController(detailStatusKey: nil)
            let appearance = helper.resolve(base: TimelineAppearance.companion.Default,
                patch: helper.setTimelineDisplayMode(patch: helper.empty, value: mode))
            controller.appearance = TimelineUIKitAppearance(timeline: appearance)
            controller.loadViewIfNeeded()
            controller.view.frame = CGRect(x: 0, y: 0, width: 402, height: 310)
            controller.view.overrideUserInterfaceStyle = .dark
            let collection = try XCTUnwrap(descendants(controller.view).compactMap { $0 as? TimelineCollectionView }.first)
            collection.contentInsetAdjustmentBehavior = .never
            controller.submit(input, columns: 1)
            for _ in 0..<50 {
                controller.view.layoutIfNeeded()
                collection.layoutIfNeeded()
                if collection.visibleCells.count == 3 { break }
                try await Task.sleep(for: .milliseconds(10))
            }
            let cells = collection.visibleCells
            XCTAssertEqual(cells.count, 3)
            for cell in cells {
                XCTAssertEqual(cell.frame.minX, outerInset, accuracy: 0.5)
                XCTAssertEqual(cell.frame.maxX, 402 - outerInset, accuracy: 0.5)
                let item = try XCTUnwrap(descendants(cell).compactMap { $0 as? TimelineUIView }.first)
                XCTAssertEqual(item.convert(item.bounds, to: cell).minX, 10, accuracy: 0.5)
            }
            let people = try XCTUnwrap(descendants(collection).compactMap { $0 as? UserCompatUIView }.first)
            XCTAssertEqual(people.name.superview?.center.y ?? 0, people.avatar.center.y, accuracy: 0.5)
            XCTAssertEqual(people.name.baseTextWeight, .bold)
            let headers = descendants(collection).compactMap { $0 as? StatusTopMessageUIView }
            XCTAssertEqual(headers.count, 3)
            for header in headers {
                let name = try XCTUnwrap(header.subviews.compactMap { $0 as? RichTextUIView }.first)
                let text = try XCTUnwrap(header.subviews.compactMap { $0 as? UILabel }.first)
                let expectedColor: UIColor = text.text == "pinned a post" ? .flarePostLabel : .flarePostSecondaryLabel
                XCTAssertEqual(name.baseTextWeight, .bold)
                XCTAssertEqual(name.baseTextColor, expectedColor)
                XCTAssertEqual(text.textColor, expectedColor)
                XCTAssertGreaterThan(name.bounds.width, 40)
            }

            try await Task.sleep(for: .milliseconds(150))
            let image = UIGraphicsImageRenderer(size: controller.view.bounds.size).image { context in
                controller.view.layer.render(in: context.cgContext)
            }
            let attachment = XCTAttachment(image: image)
            attachment.name = "ios-\(name)"
            attachment.lifetime = .keepAlways
            add(attachment)
        }

        let longMessage = StatusTopMessageUIView()
        longMessage.configure(message: message("long", "Flare Team", .pin, "pinned a post about the next community meetup"),
                              topMessageOnly: true, postTextContentSizeCategory: .medium)
        longMessage.frame = CGRect(x: 0, y: 0, width: 240, height: try XCTUnwrap(longMessage.timelineHeight(for: 240)))
        longMessage.layoutIfNeeded()
        let label = try XCTUnwrap(longMessage.subviews.compactMap { $0 as? UILabel }.first)
        XCTAssertEqual(label.textColor, .flarePostLabel)
        XCTAssertGreaterThan(label.bounds.height, label.font.lineHeight)
        XCTAssertLessThanOrEqual(label.frame.maxX, longMessage.bounds.maxX + 1)
    }

    func testActionOutsetsRemainTappableThroughTheEntireTimelineCell() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let parent = try XCTUnwrap(makeTimelineTestRow(2, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        for detail in [false, true] {
            for withParent in [false, true] {
                let item = UiTimelineV2.TimelinePostItem(post: row.post,
                    presentation: UiTimelineV2.PostPresentation(message: nil, inlineParents: withParent ? [parent] : [],
                                                               quotes: [], repost: nil, notificationKey: nil),
                    itemKey: row.itemKey)
                let cell = TimelineUIKitCollectionViewCell(frame: CGRect(x: 0, y: 0, width: 402, height: 900))
                cell.configureTimeline(data: item, index: 0, totalCount: 1,
                    appearance: TimelineUIKitAppearance(timeline: TimelineAppearance.companion.Default),
                    detailStatusKey: detail ? row.post.statusKey : nil, aiTldrEnabled: false, isMultipleColumn: false, openURL: nil)
                cell.layoutIfNeeded()
                let rows = descendants(cell).compactMap { $0 as? StatusActionsUIView }
                XCTAssertEqual(rows.count, withParent ? 2 : 1)
                for actions in rows {
                    let controls = actions.subviews.compactMap { $0 as? UIControl }.sorted { $0.frame.minX < $1.frame.minX }
                    let first = try XCTUnwrap(controls.first)
                    let last = try XCTUnwrap(controls.last)
                    for (control, x) in [(first, CGFloat(1)), (last, last.bounds.width - 1)] {
                        let point = control.convert(CGPoint(x: x, y: control.bounds.midY), to: cell)
                        XCTAssertTrue(cell.hitTest(point, with: nil) === control,
                                      "The entire action slot must be tappable, including its horizontal outset")
                        actions.isHidden = true
                        XCTAssertFalse(cell.hitTest(point, with: nil) === control)
                        actions.isHidden = false
                    }
                }
            }
        }
    }

    func testHeaderIconsFollowBodySize() throws {
        let view = StatusTopEndView()
        for category in [UIContentSizeCategory.medium, .extraExtraExtraLarge] {
            let font = UIFont.preferredFont(forTextStyle: .body,
                compatibleWith: UITraitCollection(preferredContentSizeCategory: category))
            let topEndFont = font.withSize(font.pointSize - 2)
            let topEndSize = topEndFont.pointSize
            let expectedIconHeight = topEndFont.capHeight
            for state in [TranslationDisplayState.translated, .translating, .failed] {
                let post = replyPost("icons", translationDisplayState: state, visibility: .public)
                view.configure(post: post, showPlatformLogo: true, absoluteTimestamp: false, isDetail: false,
                               showAgentInsight: true, onInsightTapped: nil, preferredContentSizeCategory: category)
                view.frame = CGRect(origin: .zero, size: view.intrinsicContentSize)
                view.layoutIfNeeded()
                for icon in view.subviews.compactMap({ $0 as? UIImageView }).filter({ !$0.isHidden }) {
                    XCTAssertEqual(icon.bounds.height, expectedIconHeight, accuracy: 0.05)
                }
                XCTAssertTrue(
                    view.subviews.allSatisfy { String(describing: type(of: $0)) != "TranslateStatusStateView" },
                    "StatusTopEndView must no longer render TranslateStatusStateView"
                )
                let insight = try XCTUnwrap(view.subviews.compactMap { $0 as? UIButton }.first)
                insight.layoutIfNeeded()
                XCTAssertEqual(insight.bounds.height, expectedIconHeight, accuracy: 0.05)
                XCTAssertGreaterThan(insight.bounds.width, expectedIconHeight * 1.15,
                                     "Robot insight icon should preserve its natural wider aspect ratio")
                XCTAssertEqual(try XCTUnwrap(insight.imageView).frame.height, expectedIconHeight, accuracy: 0.5)
                let expandedHitPoint = CGPoint(x: insight.frame.maxX + 1.5, y: insight.frame.maxY + 1.5)
                XCTAssertTrue(view.hitTest(expandedHitPoint, with: nil) === insight)
                let hitSize = max(24, max(insight.bounds.width, expectedIconHeight) + 4)
                XCTAssertEqual(insight.accessibilityFrame.size.width, hitSize, accuracy: 0.5)
                XCTAssertEqual(insight.accessibilityFrame.size.height, hitSize, accuracy: 0.5)
                let timestamp = try XCTUnwrap(view.subviews.compactMap { $0 as? DateTimeUILabel }.first)
                XCTAssertEqual(timestamp.font.pointSize, topEndSize)
                let textHeight = timestamp.sizeThatFits(CGSize(width: 1_000, height: 1_000)).height
                XCTAssertLessThanOrEqual(view.bounds.height, ceil(textHeight))
            }
        }
    }

    func testInsightButtonOutsetRemainsTappableThroughTimelineCell() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let helper = TimelinePresentationAppearancePatchHelper.shared
        let base = TimelineAppearance.companion.Default
        for fullWidthPost in [false, true] {
            let patched = helper.resolve(
                base: base,
                patch: helper.setFullWidthPost(patch: helper.empty, value: fullWidthPost)
            )
            let timeline = patched.doCopy(
                avatarShape: patched.avatarShape,
                showMedia: patched.showMedia,
                showSensitiveContent: patched.showSensitiveContent,
                expandContentWarning: patched.expandContentWarning,
                expandMediaSize: patched.expandMediaSize,
                limitSingleMediaHeight: patched.limitSingleMediaHeight,
                mediaLayout: patched.mediaLayout,
                limitMediaGridToNine: patched.limitMediaGridToNine,
                videoAutoplay: patched.videoAutoplay,
                showLinkPreview: patched.showLinkPreview,
                compatLinkPreview: patched.compatLinkPreview,
                showEmojiReactions: patched.showEmojiReactions,
                showNumbers: patched.showNumbers,
                postActionStyle: patched.postActionStyle,
                postActionLayout: patched.postActionLayout,
                postActionFixedWidth: patched.postActionFixedWidth,
                fullWidthPost: fullWidthPost,
                absoluteTimestamp: patched.absoluteTimestamp,
                showPlatformLogo: true,
                timelineDisplayMode: patched.timelineDisplayMode,
                galleryContentDisplay: patched.galleryContentDisplay,
                aiConfig: TimelineAppearance.AiConfig(translation: true, tldr: false, agent: true, showOriginalWithTranslation: false),
                lineLimit: patched.lineLimit,
                showTranslateButton: true
            )
            let cell = TimelineUIKitCollectionViewCell(frame: CGRect(x: 0, y: 0, width: 402, height: 400))
            cell.configureTimeline(
                data: row, index: 0, totalCount: 1,
                appearance: TimelineUIKitAppearance(timeline: timeline),
                detailStatusKey: nil, aiTldrEnabled: false, isMultipleColumn: false, openURL: nil
            )
            cell.layoutIfNeeded()
            let topEnd = try XCTUnwrap(descendants(cell).compactMap { $0 as? StatusTopEndView }.first)
            let insight = try XCTUnwrap(topEnd.subviews.compactMap { $0 as? UIButton }.first { !$0.isHidden })
            let rectInCell = insight.convert(insight.bounds, to: cell)
            let outsetPoints = [
                CGPoint(x: rectInCell.midX, y: rectInCell.minY - 2.5),
                CGPoint(x: rectInCell.midX, y: rectInCell.maxY + 2.5),
                CGPoint(x: rectInCell.minX - 2.5, y: rectInCell.midY),
                CGPoint(x: rectInCell.maxX + 2.5, y: rectInCell.midY),
            ]
            for point in outsetPoints {
                XCTAssertTrue(
                    cell.hitTest(point, with: nil) === insight,
                    "Insight outset at \(point) must hit insightButton (fullWidthPost=\(fullWidthPost))"
                )
            }
            insight.isHidden = true
            XCTAssertFalse(cell.hitTest(outsetPoints[1], with: nil) === insight)
            insight.isHidden = false
        }
    }

    func testFeedTranslationBarPlacesAboveTitleAndFollowsCaption1Size() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 0) as? UiTimelineV2.TimelinePostItem)
        let view = FeedUIView(frame: CGRect(x: 0, y: 0, width: 360, height: 160))
        for category in [UIContentSizeCategory.medium, .extraExtraExtraLarge] {
            view.traitOverrides.preferredContentSizeCategory = category
            view.updateTraitsIfNeeded()
            for (displayState, barStatus) in [
                (TranslationDisplayState.translating, TranslationBarState.Status.translating),
                (.failed, .failed),
            ] {
                let feed = UiTimelineV2.Feed(
                    title: "Feed title",
                    description: "Feed description",
                    descriptionHtml: nil,
                    url: "https://example.invalid/feed",
                    sourceLanguages: [],
                    translationDisplayState: displayState,
                    createdAt: row.post.createdAt,
                    source: UiTimelineV2.FeedSource(name: "Blog", icon: nil, proxy: ProxyRef.Unbound.shared),
                    media: nil,
                    clickEvent: ClickEventNoop.shared,
                    accountType: row.post.accountType,
                    itemKey: "feed-1",
                    pluginId: nil,
                    preferredShowGalleryContent: false,
                    translationBar: TranslationBarState(
                        status: barStatus,
                        sourceLanguageCode: nil,
                        sourceLanguageDisplayName: nil,
                        clickEvent: ClickEventNoop.shared
                    ),
                    translatedTitle: nil,
                    translatedDescription: nil
                )
                view.configure(data: feed)
                view.layoutIfNeeded()
                let bar = try XCTUnwrap(view.subviews.compactMap { $0 as? TranslationBarUIView }.first { !$0.isHidden })
                let date = try XCTUnwrap(view.subviews.compactMap { $0 as? DateTimeUILabel }.first)
                let title = try XCTUnwrap(view.subviews.compactMap { $0 as? UILabel }.first { $0.text == "Feed title" })
                let barLabel = try XCTUnwrap(bar.subviews.compactMap { $0 as? UILabel }.first)
                let expectedCaption = UIFont.preferredFont(
                    forTextStyle: .caption1,
                    compatibleWith: UITraitCollection(preferredContentSizeCategory: category)
                ).pointSize
                let expectedFootnote = UIFont.preferredFont(
                    forTextStyle: .footnote,
                    compatibleWith: UITraitCollection(preferredContentSizeCategory: category)
                ).pointSize
                XCTAssertEqual(date.font.pointSize, expectedFootnote, accuracy: 0.01)
                XCTAssertEqual(barLabel.font.pointSize, expectedCaption, accuracy: 0.01)
                XCTAssertLessThanOrEqual(date.frame.maxY, bar.frame.minY + 0.5)
                XCTAssertLessThanOrEqual(bar.frame.maxY, title.frame.minY + 0.5)
                if barStatus == .translating {
                    let spinner = try XCTUnwrap(bar.subviews.compactMap { $0 as? UIActivityIndicatorView }.first { !$0.isHidden })
                    XCTAssertTrue(spinner.isAnimating)
                    XCTAssertEqual(barLabel.textColor, .flarePostSecondaryLabel)
                } else {
                    let icon = try XCTUnwrap(bar.subviews.compactMap { $0 as? UIImageView }.first { !$0.isHidden })
                    XCTAssertNotNil(icon.image)
                    XCTAssertEqual(
                        barLabel.textColor.resolvedColor(with: bar.traitCollection),
                        UIColor.systemRed.withAlphaComponent(0.90).resolvedColor(with: bar.traitCollection)
                    )
                }
            }
        }
    }

    func testPostLineSpacingRemeasuresTheSamePostAndItsQuote() throws {
        let view = StatusUIKitView()
        let post = replyPost("body", text: "雨后散步 🌤️\n街道又安静下来。\n云层间透出一点光。", replyToHandle: nil)
        let quote = replyPost("quote", text: "路边的树叶还湿着。\n今天想绕远路回家。", replyToHandle: nil)
        var lastBodyHeight: CGFloat = 0
        var lastQuoteHeight: CGFloat = 0

        for spacing in PostLineSpacing.allCases {
            let appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default,
                                                   fontSizeDiff: 4, postLineSpacing: spacing)
            view.configure(data: post, appearance: appearance, showTranslate: false, quotes: [quote])
            view.prepareForFitting(width: 360)
            view.frame = CGRect(x: 0, y: 0, width: 360, height: try XCTUnwrap(view.timelineHeight(for: 360)))
            view.layoutIfNeeded()

            let bodies = descendants(view).compactMap { $0 as? RichTextUIView }
            let body = try XCTUnwrap(bodies.first { $0.text?.raw == post.content.original.raw })
            let quotedBody = try XCTUnwrap(bodies.first { $0.text?.raw == quote.content.original.raw })
            XCTAssertGreaterThan(body.frame.height, lastBodyHeight, "\(spacing) body")
            XCTAssertGreaterThan(quotedBody.frame.height, lastQuoteHeight, "\(spacing) quote")
            lastBodyHeight = body.frame.height
            lastQuoteHeight = quotedBody.frame.height
        }
    }

    func testMediaQuoteAndActionsUseTheSameSpacingGrid() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 1, textRepeatCount: 0) as? UiTimelineV2.TimelinePostItem)
        let post = replyPost("attachments", text: "Two lines of text.\nThe image follows below.", user: row.post.user,
                             replyToHandle: nil, images: row.post.images, actions: row.post.actions)
        let quote = replyPost("quote", text: "The quoted text.", user: row.post.user, replyToHandle: nil)
        let view = StatusUIKitView()
        view.configure(data: post, appearance: StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default),
                       showTranslate: false, quotes: [quote])
        view.prepareForFitting(width: 382)
        view.frame = CGRect(x: 0, y: 0, width: 382, height: try XCTUnwrap(view.timelineHeight(for: 382)))
        view.layoutIfNeeded()
        let body = try XCTUnwrap(view.subviews.compactMap { $0 as? RichTextUIView }.first)
        let media = try XCTUnwrap(view.subviews.compactMap { $0 as? StatusMediaContentUIView }.first)
        let mediaTile = try XCTUnwrap(descendants(media).first { $0.layer.borderWidth > 0 })
        XCTAssertEqual(mediaTile.layer.borderColor, UIColor.separator.resolvedColor(with: mediaTile.traitCollection).cgColor)
        XCTAssertEqual(mediaTile.layer.borderWidth * max(mediaTile.traitCollection.displayScale, 1), 1, accuracy: 0.01)
        let quoted = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusUIKitView }.first { $0 !== view })
        let quoteContainer = try XCTUnwrap(quoted.superview)
        let quoteHeader = try XCTUnwrap(quoted.subviews.first { $0 is UserOnelineUIView })
        let quoteBody = try XCTUnwrap(quoted.subviews.first { $0 is RichTextUIView })
        let actions = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusActionsUIView }.first)
        let actionFrame = actions.convert(actions.bounds, to: view)
        XCTAssertEqual(media.frame.minY - body.frame.maxY, 10)
        XCTAssertEqual(quoteContainer.frame.minY - media.frame.maxY, 8)
        XCTAssertEqual(quoted.frame.minX, 12)
        XCTAssertEqual(quoted.frame.minY, 12)
        XCTAssertEqual(quoteBody.frame.minY - quoteHeader.frame.maxY, 4)
        XCTAssertEqual(actionFrame.minY - quoteContainer.frame.maxY, StatusPostLayoutMetrics.actionsSpacing)
        XCTAssertEqual(actionFrame.minX, body.frame.minX - 4)
        XCTAssertEqual(actionFrame.width, body.frame.width + 8)

        let borderedViews = [mediaTile, quoteContainer, StatusCardUIView(cornerRadius: 16), StatusCompatCardUIView(cornerRadius: 16)]
        for style in [UIUserInterfaceStyle.light, .dark] {
            for borderedView in borderedViews {
                borderedView.traitOverrides.userInterfaceStyle = style
                borderedView.updateTraitsIfNeeded()
                XCTAssertEqual(borderedView.traitCollection.userInterfaceStyle, style)
                XCTAssertEqual(borderedView.layer.borderColor,
                               UIColor.separator.resolvedColor(with: borderedView.traitCollection).cgColor)
            }
        }
    }

    func testMediaOverflowIsInsideTheBorderAndClearsOnReuse() throws {
        let view = StatusMediaUIView()
        let image = UiMediaImage(url: URL(fileURLWithPath: "/dev/null").absoluteString, proxy: ProxyRef.Unbound.shared)

        func configure(count: Int) throws {
            view.configure(data: Array(repeating: image, count: count), sensitive: false, cornerRadius: 16,
                           singleFollowsImageAspect: true, limitMediaGridToNine: true, mediaLayout: .grid,
                           carouselLeadingPadding: 0, carouselTrailingPadding: 0)
            view.frame = CGRect(x: 0, y: 0, width: 340, height: try XCTUnwrap(view.timelineHeight(for: 340)))
            view.layoutIfNeeded()
        }

        try configure(count: 10)
        let label = try XCTUnwrap(descendants(view).compactMap { $0 as? UILabel }.first { $0.text == "+1" })
        let overlay = try XCTUnwrap(label.superview)
        let tile = try XCTUnwrap(overlay.superview)
        XCTAssertEqual(tile.layer.borderColor, UIColor.separator.resolvedColor(with: tile.traitCollection).cgColor)
        XCTAssertEqual(overlay.frame.origin, tile.bounds.origin)
        XCTAssertEqual(overlay.frame.width, tile.bounds.width, accuracy: 0.001)
        XCTAssertEqual(overlay.frame.height, tile.bounds.height, accuracy: 0.001)
        try configure(count: 2)
        XCTAssertNil(overlay.superview)
    }

    func testQuotedAttachmentsShareTheContainerCornerCenter() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 1) as? UiTimelineV2.TimelinePostItem)
        let parent = replyPost("parent", replyToHandle: nil)
        let media = replyPost("media", replyToHandle: nil, images: row.post.images)
        let card = replyPost("card", replyToHandle: nil,
                             card: UiCard(title: "Link preview", description: nil, media: nil, url: "https://example.invalid"))
        let note = replyPost("note", replyToHandle: nil,
                             communityNote: UiCommunityNote(title: "Community Note", url: nil, body: row.post.content.original))
        let helper = TimelinePresentationAppearancePatchHelper.shared

        for (quotes, compat) in [([media], false), ([card], false), ([card], true), ([note], false), ([card, media], false)] {
            var patch = helper.setExpandMediaSize(patch: helper.empty, value: false)
            patch = helper.setCompatLinkPreview(patch: patch, value: compat)
            let appearance = helper.resolve(base: TimelineAppearance.companion.Default, patch: patch)
            let view = StatusUIKitView()
            view.configure(data: parent, appearance: StatusUIKitAppearance(timeline: appearance),
                           showTranslate: false, quotes: quotes)
            view.prepareForFitting(width: 382)
            view.frame = CGRect(x: 0, y: 0, width: 382, height: try XCTUnwrap(view.timelineHeight(for: 382)))
            view.layoutIfNeeded()

            let quoted = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusUIKitView }.last { $0 !== view })
            let container = try XCTUnwrap(quoted.superview)
            let attachment = try XCTUnwrap(descendants(quoted).first { $0.layer.borderWidth > 0 })
            let frame = attachment.convert(attachment.bounds, to: container)
            let radius = attachment.layer.cornerRadius
            XCTAssertGreaterThanOrEqual(radius, 8)
            XCTAssertEqual(frame.minX + radius, container.layer.cornerRadius, accuracy: 0.001)
            XCTAssertEqual(container.bounds.maxX - frame.maxX + radius, container.layer.cornerRadius, accuracy: 0.001)
            XCTAssertEqual(container.bounds.maxY - frame.maxY + radius, container.layer.cornerRadius, accuracy: 0.001,
                           "Bottom corner of \(quotes.count) quoted post(s)")
        }
    }

    func testPollOptionHitTestsSelfAndSubmittingVoteWorksWithoutCrashing() throws {
        let poll = UiPoll(
            id: "",
            options: [
                UiPoll.Option(title: "Option A", votesCount: 0, percentage: 0),
                UiPoll.Option(title: "Option B", votesCount: 0, percentage: 0)
            ],
            multiple: false,
            ownVotes: [],
            voteEvent: nil,
            expiresAt: nil,
            enabled: true,
            votersCount: nil
        )
        let post = replyPost("poll-post", text: "Pick one", replyToHandle: nil, poll: poll)

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        defer { window.isHidden = true }

        let view = StatusUIKitView()
        controller.view.addSubview(view)
        view.configure(data: post, appearance: StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default), showTranslate: false)
        let width: CGFloat = 360
        view.prepareForFitting(width: width)
        view.frame = CGRect(x: 0, y: 0, width: width, height: try XCTUnwrap(view.timelineHeight(for: width)))
        view.layoutIfNeeded()

        let pollView = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusPollUIView }.first)
        let voteButton = try XCTUnwrap(descendants(pollView).compactMap { $0 as? UIButton }.first)
        let optionControls = descendants(pollView).compactMap { $0 as? UIControl }.filter { $0 !== voteButton }
        XCTAssertEqual(optionControls.count, 2)
        XCTAssertFalse(voteButton.isEnabled, "Vote button should be disabled until an option is selected")

        let firstOption = optionControls[0]
        let centerInPollView = firstOption.convert(CGPoint(x: firstOption.bounds.midX, y: firstOption.bounds.midY), to: pollView)
        let hitView = pollView.hitTest(centerInPollView, with: nil)
        XCTAssertTrue(hitView === firstOption, "Tapping a poll option must hit the UIControl itself, got \(String(describing: hitView))")

        let originalOnVote = pollView.onVote
        var recordedIndices: [[Int]] = []
        pollView.onVote = { indices in
            recordedIndices.append(indices)
            originalOnVote?(indices)
        }

        // Submitting before selecting an option must be ignored.
        voteButton.sendActions(for: .touchUpInside)
        XCTAssertTrue(recordedIndices.isEmpty)

        firstOption.sendActions(for: .touchUpInside)
        XCTAssertTrue(voteButton.isEnabled, "Vote button should enable once an option is selected")

        // Invoking vote must bridge [KotlinInt] to UiPoll.onVote without ClassCastException.
        voteButton.sendActions(for: .touchUpInside)
        XCTAssertEqual(recordedIndices, [[0]])
    }

    func testPollSwitchesToResultsAfterExpirationWithoutReplacingPostInstance() async throws {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let expiresAt = KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: nowMs + 500)
        let poll = UiPoll(
            id: "",
            options: [
                UiPoll.Option(title: "Option A", votesCount: 3, percentage: 0.75),
                UiPoll.Option(title: "Option B", votesCount: 1, percentage: 0.25)
            ],
            multiple: false,
            ownVotes: [],
            voteEvent: nil,
            expiresAt: expiresAt,
            enabled: true,
            votersCount: nil
        )
        let post = replyPost("expiring-poll", text: "Expiring soon", replyToHandle: nil, poll: poll)
        let wrapperPost = replyPost("wrapper-post", text: "Quoting a poll", replyToHandle: nil)
        let timelineItem = UiTimelineV2.TimelinePostItem(
            post: wrapperPost,
            presentation: UiTimelineV2.PostPresentation(
                message: nil,
                inlineParents: [],
                quotes: [post],
                repost: nil,
                notificationKey: nil
            ),
            itemKey: "wrapper-post"
        )
        let appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default)

        let view = StatusUIKitView()
        view.configure(data: post, appearance: appearance, showTranslate: false)
        view.prepareForFitting(width: 360)
        view.frame = CGRect(x: 0, y: 0, width: 360, height: try XCTUnwrap(view.timelineHeight(for: 360)))
        view.layoutIfNeeded()

        let timelineView = TimelineUIView()
        timelineView.configure(data: timelineItem, appearance: appearance, detailStatusKey: nil, showTranslate: false, onOpenURL: nil)
        timelineView.prepareForFitting(width: 360)
        timelineView.frame = CGRect(x: 0, y: 0, width: 360, height: try XCTUnwrap(timelineView.timelineHeight(for: 360)))
        timelineView.layoutIfNeeded()

        let pollView = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusPollUIView }.first)
        let quotedPollView = try XCTUnwrap(descendants(timelineView).compactMap { $0 as? StatusPollUIView }.first)
        XCTAssertEqual(descendants(pollView).compactMap { $0 as? UIProgressView }.count, 0)
        XCTAssertEqual(descendants(quotedPollView).compactMap { $0 as? UIProgressView }.count, 0)

        let initialLiveHash = timelineItem.liveRenderHash
        let deadline = Date().addingTimeInterval(2.0)
        while !poll.expired && Date() < deadline {
            try await Task.sleep(nanoseconds: 50_000_000)
        }
        XCTAssertTrue(poll.expired, "Poll should have expired before deadline")
        XCTAssertNotEqual(timelineItem.liveRenderHash, initialLiveHash)

        view.configure(data: post, appearance: appearance, showTranslate: false)
        view.layoutIfNeeded()
        XCTAssertEqual(descendants(pollView).compactMap { $0 as? UIProgressView }.count, 2)
        XCTAssertEqual(descendants(pollView).compactMap { $0 as? UIButton }.count, 0)

        timelineView.configure(data: timelineItem, appearance: appearance, detailStatusKey: nil, showTranslate: false, onOpenURL: nil)
        timelineView.layoutIfNeeded()
        XCTAssertEqual(descendants(quotedPollView).compactMap { $0 as? UIProgressView }.count, 2)
        XCTAssertEqual(descendants(quotedPollView).compactMap { $0 as? UIButton }.count, 0)
    }

    func testPollExpiresAtEnglishLocalizationUsesFutureTense() {
        let resource = LocalizedStringResource(
            "poll_expires_at",
            locale: Locale(identifier: "en"),
            bundle: .atURL(Bundle(for: StatusUIKitView.self).bundleURL)
        )
        XCTAssertEqual(String(localized: resource), "Expires at")
    }

    func testTimelineCellBalancesActionSpacingAndExpandsBottomPaddingWhenHidden() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let helper = TimelinePresentationAppearancePatchHelper.shared
        let shownTimeline = helper.resolve(
            base: TimelineAppearance.companion.Default,
            patch: helper.setTimelineDisplayMode(patch: helper.empty, value: .card)
        )
        let hiddenTimeline = shownTimeline.doCopy(
            avatarShape: shownTimeline.avatarShape,
            showMedia: shownTimeline.showMedia,
            showSensitiveContent: shownTimeline.showSensitiveContent,
            expandContentWarning: shownTimeline.expandContentWarning,
            expandMediaSize: shownTimeline.expandMediaSize,
            limitSingleMediaHeight: shownTimeline.limitSingleMediaHeight,
            mediaLayout: shownTimeline.mediaLayout,
            limitMediaGridToNine: shownTimeline.limitMediaGridToNine,
            videoAutoplay: shownTimeline.videoAutoplay,
            showLinkPreview: shownTimeline.showLinkPreview,
            compatLinkPreview: shownTimeline.compatLinkPreview,
            showEmojiReactions: shownTimeline.showEmojiReactions,
            showNumbers: shownTimeline.showNumbers,
            postActionStyle: .hidden,
            postActionLayout: shownTimeline.postActionLayout,
            postActionFixedWidth: shownTimeline.postActionFixedWidth,
            fullWidthPost: true,
            absoluteTimestamp: shownTimeline.absoluteTimestamp,
            showPlatformLogo: shownTimeline.showPlatformLogo,
            timelineDisplayMode: .card,
            galleryContentDisplay: shownTimeline.galleryContentDisplay,
            aiConfig: shownTimeline.aiConfig,
            lineLimit: shownTimeline.lineLimit,
            showTranslateButton: false
        )

        func configureCell(appearance: TimelineAppearance, detailStatusKey: MicroBlogKey? = nil) throws -> (MutablePaddingContainerView, TimelineUIView) {
            let cell = TimelineUIKitCollectionViewCell(frame: CGRect(x: 0, y: 0, width: 390, height: 500))
            cell.configureTimeline(
                data: row, index: 0, totalCount: 1,
                appearance: TimelineUIKitAppearance(timeline: appearance),
                detailStatusKey: detailStatusKey, aiTldrEnabled: false, isMultipleColumn: false, openURL: nil
            )
            cell.layoutIfNeeded()
            let timeline = try XCTUnwrap(descendants(cell).compactMap { $0 as? TimelineUIView }.first)
            let padding = try XCTUnwrap(timeline.superview as? MutablePaddingContainerView)
            return (padding, timeline)
        }

        let (shownPadding, shownTimelineView) = try configureCell(appearance: shownTimeline)
        XCTAssertEqual(shownPadding.insets.top, 12)
        XCTAssertEqual(shownPadding.insets.bottom, StatusPostLayoutMetrics.actionsSpacing)
        let statusView = try XCTUnwrap(descendants(shownTimelineView).compactMap { $0 as? StatusUIKitView }.first)
        let body = try XCTUnwrap(statusView.subviews.compactMap { $0 as? RichTextUIView }.first)
        let actions = try XCTUnwrap(descendants(statusView).compactMap { $0 as? StatusActionsUIView }.first)
        XCTAssertEqual(actions.convert(actions.bounds, to: statusView).minY - body.frame.maxY, shownPadding.insets.bottom)

        let (hiddenPadding, _) = try configureCell(appearance: hiddenTimeline)
        XCTAssertEqual(hiddenPadding.insets.top, 12)
        XCTAssertEqual(hiddenPadding.insets.bottom, 12)

        let (detailPadding, _) = try configureCell(appearance: hiddenTimeline, detailStatusKey: row.post.statusKey)
        XCTAssertEqual(detailPadding.insets.bottom, StatusPostLayoutMetrics.actionsSpacing)
    }

    func testCompactHeaderUsesFourPointsAboveContentWarningAndPollOnly() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 0) as? UiTimelineV2.TimelinePostItem)
        let profile = try XCTUnwrap(row.post.user)
        let poll = UiPoll(
            id: "poll-spacing",
            options: [
                UiPoll.Option(title: "Option A", votesCount: 3, percentage: 0.6),
                UiPoll.Option(title: "Option B", votesCount: 2, percentage: 0.4),
            ],
            multiple: false,
            ownVotes: [KotlinInt(value: 0)],
            voteEvent: nil,
            expiresAt: nil,
            enabled: true,
            votersCount: nil
        )
        let helper = TimelinePresentationAppearancePatchHelper.shared
        let compactTimeline = helper.resolve(
            base: TimelineAppearance.companion.Default,
            patch: helper.setFullWidthPost(patch: helper.empty, value: false)
        )
        let fullWidthTimeline = helper.resolve(
            base: TimelineAppearance.companion.Default,
            patch: helper.setFullWidthPost(patch: helper.empty, value: true)
        )

        let cwPost = replyPost("cw-spacing", text: "Hidden body", user: profile, replyToHandle: nil, contentWarning: "Spoiler")
        let pollOnlyPost = replyPost("poll-spacing", text: "", user: profile, replyToHandle: nil, poll: poll)

        let uiView = StatusUIKitView()
        uiView.configure(data: cwPost, appearance: StatusUIKitAppearance(timeline: compactTimeline), showTranslate: false)
        uiView.prepareForFitting(width: 370)
        uiView.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(uiView.timelineHeight(for: 370)))
        uiView.layoutIfNeeded()
        let cwHeader = try XCTUnwrap(uiView.subviews.first { $0 is UserOnelineUIView })
        let cwText = try XCTUnwrap(uiView.subviews.compactMap { $0 as? RichTextUIView }.first)
        XCTAssertEqual(cwText.frame.minY - cwHeader.frame.maxY, 4)

        for (timeline, expectedGap) in [(compactTimeline, CGFloat(4)), (fullWidthTimeline, CGFloat(8))] {
            uiView.configure(data: pollOnlyPost, appearance: StatusUIKitAppearance(timeline: timeline), showTranslate: false)
            uiView.prepareForFitting(width: 370)
            uiView.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(uiView.timelineHeight(for: 370)))
            uiView.layoutIfNeeded()
            let header = try XCTUnwrap(uiView.subviews.first { $0 is UserOnelineUIView || $0 is UserCompatUIView })
            let pollView = try XCTUnwrap(uiView.subviews.first { $0 is StatusPollUIView })
            XCTAssertEqual(pollView.frame.minY - header.frame.maxY, expectedGap)
        }

        // SwiftUI StatusView: non-full-width body, CW, and poll-only all use 4pt below the header.
        func measureSwiftUI(_ post: UiTimelineV2.Post) throws -> CGFloat {
            let renderer = ImageRenderer(content:
                StatusView(data: post, forceHideActions: true)
                    .environment(\.timelineAppearance, compactTimeline)
                    .frame(width: 370)
            )
            renderer.scale = 3
            return CGFloat(try XCTUnwrap(renderer.cgImage).height) / renderer.scale
        }
        let tallBody = "Line 1\nLine 2\nLine 3\nLine 4"
        let bodyPost = replyPost("swiftui-body", text: tallBody, user: profile, replyToHandle: nil)
        let bodyWithReply = replyPost("swiftui-body-reply", text: tallBody, user: profile, replyToHandle: "@context")
        let bodyNoHeader = replyPost("swiftui-body-no-header", text: tallBody, user: nil, replyToHandle: nil)
        let pollNoHeader = replyPost("swiftui-poll-no-header", text: "", user: nil, replyToHandle: nil, poll: poll)
        let prompt = ImageRenderer(content: HStack(spacing: 4) {
            Image(fontAwesome: .reply)
            Text("Reply to @context")
        }.font(.body))
        prompt.scale = 3
        let promptHeight = CGFloat(try XCTUnwrap(prompt.cgImage).height) / prompt.scale
        // With replyTo: header + 4 + prompt + 4 + body. Without replyTo: header + bodyTopSpacing + body.
        XCTAssertEqual(try measureSwiftUI(bodyWithReply) - measureSwiftUI(bodyPost), promptHeight + 4, accuracy: 1)
        // Poll-only and body share the exact same 4pt gap below the compact header.
        let headerPlusBodyGap = try measureSwiftUI(bodyPost) - measureSwiftUI(bodyNoHeader)
        let headerPlusPollGap = try measureSwiftUI(pollOnlyPost) - measureSwiftUI(pollNoHeader)
        XCTAssertEqual(headerPlusPollGap, headerPlusBodyGap, accuracy: 1)
    }

    func testAutoMediaLayoutResolvesPerPostAndReconfiguresOnPreferredLayoutChange() throws {
        let base = TimelineAppearance.companion.Default
        XCTAssertEqual(base.mediaLayout, .auto)
        let helper = TimelinePresentationAppearancePatchHelper.shared
        let autoAppearance = StatusUIKitAppearance(timeline: base)
        let gridAppearance = StatusUIKitAppearance(
            timeline: helper.resolve(base: base, patch: helper.setMediaLayout(patch: helper.empty, value: .grid))
        )
        let images: [UiMedia] = (0..<2).map { index in
            UiMediaImage(
                url: "https://example.invalid/auto-\(index).png",
                previewUrl: "https://example.invalid/auto-\(index).png",
                description: nil,
                height: 1200,
                width: 600,
                sensitive: false,
                customHeaders: nil,
                proxy: ProxyRef.Unbound.shared
            )
        }
        let view = StatusUIKitView()

        func configure(_ post: UiTimelineV2.Post, appearance: StatusUIKitAppearance) throws {
            view.configure(data: post, appearance: appearance, allowsMediaCarousel: true)
            view.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(view.timelineHeight(for: 370)))
            view.layoutIfNeeded()
        }

        let gridPost = replyPost("auto-layout-post", replyToHandle: nil, images: images, preferredMediaLayout: .grid)
        try configure(gridPost, appearance: autoAppearance)
        XCTAssertTrue(descendants(view).compactMap { $0 as? UICollectionView }.isEmpty)

        let carouselPost = replyPost("auto-layout-post", replyToHandle: nil, images: images, preferredMediaLayout: .carousel)
        try configure(carouselPost, appearance: autoAppearance)
        let carousel = try XCTUnwrap(descendants(view).compactMap { $0 as? UICollectionView }.first)
        XCTAssertFalse(carousel.isHidden)

        try configure(carouselPost, appearance: gridAppearance)
        let mediaView = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusMediaContentUIView }.first)
        XCTAssertFalse(mediaView.isShowingCarousel)
        XCTAssertTrue(carousel.isHidden)
    }

    func testAutoMediaLayoutResolvesOuterAndQuotedPostsIndependently() throws {
        let base = TimelineAppearance.companion.Default
        let autoAppearance = StatusUIKitAppearance(timeline: base)
        let images: [UiMedia] = (0..<2).map { index in
            UiMediaImage(
                url: "https://example.invalid/quote-auto-\(index).png",
                previewUrl: "https://example.invalid/quote-auto-\(index).png",
                description: nil,
                height: 1200,
                width: 600,
                sensitive: false,
                customHeaders: nil,
                proxy: ProxyRef.Unbound.shared
            )
        }
        let outer = replyPost("outer-auto", replyToHandle: nil, images: images, preferredMediaLayout: .grid)
        let quote = replyPost("quote-auto", replyToHandle: nil, images: images, preferredMediaLayout: .carousel)
        let view = StatusUIKitView()
        view.configure(data: outer, appearance: autoAppearance, quotes: [quote], allowsMediaCarousel: true)
        view.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(view.timelineHeight(for: 370)))
        view.layoutIfNeeded()

        let quoteView = try XCTUnwrap(descendants(view).compactMap { $0 as? StatusUIKitView }.first { $0 !== view })
        let quoteDescendants = Set(descendants(quoteView).map(ObjectIdentifier.init))
        let outerMediaView = try XCTUnwrap(
            descendants(view).compactMap { $0 as? StatusMediaContentUIView }.first { !quoteDescendants.contains(ObjectIdentifier($0)) }
        )
        let quoteMediaView = try XCTUnwrap(descendants(quoteView).compactMap { $0 as? StatusMediaContentUIView }.first)
        XCTAssertFalse(outerMediaView.isShowingCarousel)
        XCTAssertTrue(quoteMediaView.isShowingCarousel)
    }

    private func descendants(_ view: UIView) -> [UIView] {
        [view] + view.subviews.flatMap(descendants)
    }

    private func replyPost(_ id: String, text: String = "Reply body", user: UiProfile? = nil,
                           replyToHandle: String? = "@context", images: [UiMedia] = [], actions: [ActionMenu] = [],
                           translationDisplayState: TranslationDisplayState = .hidden,
                           visibility: UiTimelineV2.PostVisibility? = nil, createdAt: UiDateTime? = nil,
                           card: UiCard? = nil, communityNote: UiCommunityNote? = nil,
                           contentWarning: String? = nil, poll: UiPoll? = nil,
                           authorSubtitle: String? = nil,
                           preferredMediaLayout: PostMediaLayout = .grid) -> UiTimelineV2.Post {
        let style = RenderTextStyle(link: nil, bold: false, italic: false, strikethrough: false,
                                    monospace: false, code: false, underline: false, small: false, time: false, imageLink: nil)
        let rich = UiRichText(renderRuns: text.isEmpty ? [] : [RenderContent.Text(runs: [RenderRun.Text(text: text, style: style)], block: RenderBlockStyle())],
                              isRtl: false, raw: text, innerText: text, imageUrls: [])
        let cwRich = contentWarning.map {
            UiTranslatableText(
                original: UiRichText(renderRuns: [RenderContent.Text(runs: [RenderRun.Text(text: $0, style: style)], block: RenderBlockStyle())],
                                     isRtl: false, raw: $0, innerText: $0, imageUrls: []),
                translation: nil
            )
        }
        return UiTimelineV2.Post(platformId: "mastodon", images: images, sensitive: false, contentWarning: cwRich,
                                user: user, platformIcon: IconType.Material(icon: .world), sourceLanguages: [], translationDisplayState: translationDisplayState,
                                content: UiTranslatableText(original: rich, translation: nil), actions: actions, poll: poll,
                                statusKey: MicroBlogKey(id: id, host: "example.invalid"), card: card,
                                createdAt: createdAt ?? KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0).toUi(),
                                emojiReactions: [], sourceChannel: nil, visibility: visibility, replyToHandle: replyToHandle,
                                references: [], clickEvent: ClickEventNoop.shared, mediaClickPolicy: .openStatusMedia,
                                accountType: AccountType.Guest.shared, itemKey: id, pluginId: nil, authorSubtitleInternal: authorSubtitle, communityNote: communityNote,
                                preferredMediaLayout: preferredMediaLayout,
                                preferredShowGalleryContent: false,
                                pluginWidgets: [], translationBar: nil, detectedSourceLanguage: nil, translationSuppressed: false, canTriggerTranslation: true)
    }
}
