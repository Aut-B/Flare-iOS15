import XCTest
import UIKit
import SwiftUI
import KotlinSharedUI
import FlareAppleCore
import FlareAppleUI
@testable import Flare

@MainActor
final class DynamicTypeAndAvatarScalingTests: XCTestCase {
    func testFlareDynamicTypeAppliesRelativeOffsetAndClamps() {
        // System default (.large) maps to Flare's 1.8.0 baseline (.medium), preserving every slider step (-2...4).
        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.large, fontSizeDiff: -2), .xSmall)
        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.large, fontSizeDiff: -1), .small)
        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.large, fontSizeDiff: 0), .medium)
        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.large, fontSizeDiff: 1), .large)
        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.large, fontSizeDiff: 2), .xLarge)
        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.large, fontSizeDiff: 3), .xxLarge)
        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.large, fontSizeDiff: 4), .xxxLarge)

        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.xLarge, fontSizeDiff: 0), .large)
        XCTAssertEqual(FlareDynamicType.adjusted(DynamicTypeSize.accessibility2, fontSizeDiff: 0), .accessibility1)
        XCTAssertEqual(FlareDynamicType.adjusted(.xLarge, fontSizeDiff: 2), .xxLarge)
        XCTAssertEqual(FlareDynamicType.adjusted(.xxxLarge, fontSizeDiff: 2), .accessibility1)

        XCTAssertEqual(FlareDynamicType.adjusted(.xSmall, fontSizeDiff: 0), .xSmall)
        XCTAssertEqual(FlareDynamicType.adjusted(.xSmall, fontSizeDiff: -2), .xSmall)
        XCTAssertEqual(FlareDynamicType.adjusted(.small, fontSizeDiff: -2), .xSmall)
        XCTAssertEqual(FlareDynamicType.adjusted(.accessibility4, fontSizeDiff: 4), .accessibility5)
        XCTAssertEqual(FlareDynamicType.adjusted(.accessibility5, fontSizeDiff: 4), .accessibility5)
    }

    func testUIContentSizeCategoryRelativeOffsetAndBridgeRoundTrip() {
        XCTAssertEqual(FlareDynamicType.orderedSizes.count, FlareDynamicType.orderedContentSizeCategories.count)
        for (size, category) in zip(FlareDynamicType.orderedSizes, FlareDynamicType.orderedContentSizeCategories) {
            XCTAssertEqual(FlareDynamicType.contentSizeCategory(for: size), category)
            XCTAssertEqual(FlareDynamicType.dynamicTypeSize(for: category), size)
        }

        XCTAssertEqual(FlareDynamicType.normalized(.unspecified), .medium)
        XCTAssertEqual(FlareDynamicType.adjusted(UIContentSizeCategory.unspecified, fontSizeDiff: 0), .medium)
        XCTAssertEqual(FlareDynamicType.adjusted(UIContentSizeCategory.large, fontSizeDiff: 0), .medium)
        XCTAssertEqual(FlareDynamicType.adjusted(.extraLarge, fontSizeDiff: -1), .medium)
        XCTAssertEqual(FlareDynamicType.adjusted(.extraExtraExtraLarge, fontSizeDiff: 2), .accessibilityMedium)
        XCTAssertEqual(FlareDynamicType.adjusted(.extraSmall, fontSizeDiff: -2), .extraSmall)
        XCTAssertEqual(FlareDynamicType.adjusted(.accessibilityExtraExtraExtraLarge, fontSizeDiff: 4), .accessibilityExtraExtraExtraLarge)
    }

    func testUIKitAppearanceDefaultsToMediumAndHonorsRelativeOffset() {
        let defaultStatus = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default)
        XCTAssertEqual(defaultStatus.preferredContentSizeCategory, .medium)

        let shiftedStatus = StatusUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            baseContentSizeCategory: .extraLarge,
            fontSizeDiff: 2
        )
        XCTAssertEqual(shiftedStatus.preferredContentSizeCategory, .extraExtraLarge)

        let explicitStatus = StatusUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            preferredContentSizeCategory: .accessibilityMedium,
            fontSizeDiff: -2
        )
        XCTAssertEqual(explicitStatus.preferredContentSizeCategory, .accessibilityMedium)

        let defaultGallery = GalleryUIKitAppearance(timeline: TimelineAppearance.companion.Default)
        let largerGallery = GalleryUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            preferredContentSizeCategory: .extraExtraExtraLarge
        )
        XCTAssertEqual(defaultGallery.preferredContentSizeCategory, .medium)
        XCTAssertNotEqual(defaultGallery, largerGallery)
    }

    func testAvatarScaleRolesAreExactAtDefaultMonotonicAndClamped() {
        for role in AvatarScaleRole.allCases {
            XCTAssertEqual(role.maxSize, role.baseSize, "\(role) maxSize should match baseSize")
            XCTAssertEqual(role.scaledSize(for: DynamicTypeSize.medium), role.baseSize, "\(role) at .medium")
            XCTAssertEqual(role.scaledSize(for: UIContentSizeCategory.medium), role.baseSize, "\(role) at UIKit .medium")
            XCTAssertEqual(role.scaledSize(forFontScale: 0), role.baseSize)
            XCTAssertEqual(role.scaledSize(forFontScale: -1), role.baseSize)
            XCTAssertEqual(role.scaledSize(forFontScale: .nan), role.baseSize)
            XCTAssertEqual(role.scaledSize(forFontScale: .infinity), role.baseSize)
            XCTAssertEqual(role.scaledSize(forFontScale: -.infinity), role.baseSize)
            XCTAssertEqual(role.scaledSize(forFontScale: 0.5), role.minSize, "\(role) at 0.5x")

            var previous: CGFloat = 0
            for (swiftUISize, uiKitCategory) in zip(FlareDynamicType.orderedSizes, FlareDynamicType.orderedContentSizeCategories) {
                let swiftUIValue = role.scaledSize(for: swiftUISize)
                let uiKitValue = role.scaledSize(for: uiKitCategory)
                XCTAssertEqual(swiftUIValue, uiKitValue, "\(role) SwiftUI vs UIKit parity at \(swiftUISize)")
                XCTAssertGreaterThanOrEqual(swiftUIValue, role.minSize)
                XCTAssertLessThanOrEqual(swiftUIValue, role.maxSize)
                XCTAssertGreaterThanOrEqual(swiftUIValue, previous)
                if swiftUISize < FlareDynamicType.defaultDynamicTypeSize {
                    XCTAssertLessThanOrEqual(swiftUIValue, role.baseSize, "\(role) should not exceed baseSize at \(swiftUISize)")
                } else {
                    XCTAssertEqual(swiftUIValue, role.baseSize, "\(role) should stay at baseSize at \(swiftUISize)")
                }
                previous = swiftUIValue
            }
        }

        XCTAssertEqual(AvatarScaleRole.post.scaledSize(forFontScale: 0.75), 43)
        XCTAssertEqual(AvatarScaleRole.standard.scaledSize(forFontScale: 0.75), 39)
        XCTAssertEqual(AvatarScaleRole.dmMessage.scaledSize(forFontScale: 0.75), 36)
        XCTAssertEqual(AvatarScaleRole.inlineMedium.scaledSize(forFontScale: 0.75), 20)
        XCTAssertEqual(AvatarScaleRole.inline.scaledSize(forFontScale: 0.75), 17)

        XCTAssertEqual(AvatarScaleRole.post.scaledSize(for: UIContentSizeCategory.extraSmall), 45)
        XCTAssertEqual(AvatarScaleRole.standard.scaledSize(for: UIContentSizeCategory.extraSmall), 42)
        XCTAssertEqual(AvatarScaleRole.dmMessage.scaledSize(for: UIContentSizeCategory.extraSmall), 38)
        XCTAssertEqual(AvatarScaleRole.inlineMedium.scaledSize(for: UIContentSizeCategory.extraSmall), 22)
        XCTAssertEqual(AvatarScaleRole.inline.scaledSize(for: UIContentSizeCategory.extraSmall), 18)

        XCTAssertEqual(AvatarScaleRole.post.scaledSize(for: UIContentSizeCategory.extraExtraExtraLarge), 48)
        XCTAssertEqual(AvatarScaleRole.post.scaledSize(for: UIContentSizeCategory.accessibilityExtraExtraExtraLarge), 48)
        XCTAssertEqual(AvatarScaleRole.inline.scaledSize(for: UIContentSizeCategory.accessibilityExtraExtraExtraLarge), 20)
    }

    func testStatusUIKitViewScalesAvatarsThreadLineAndKeepsSideLayoutAtAXSizes() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let parent = try XCTUnwrap(makeTimelineTestRow(2, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)

        for category in [
            UIContentSizeCategory.extraSmall,
            .large,
            .extraExtraExtraLarge,
            .accessibilityExtraExtraExtraLarge,
        ] {
            let expectedPostAvatar = AvatarScaleRole.post.scaledSize(for: category)
            let expectedInlineAvatar = AvatarScaleRole.inline.scaledSize(for: category)
            let appearance = StatusUIKitAppearance(
                timeline: TimelineAppearance.companion.Default,
                preferredContentSizeCategory: category
            )

            // Side-avatar layout with parent thread line and quote (never auto-switches to full-width even at AX5).
            let view = StatusUIKitView()
            view.configure(
                data: row.post,
                appearance: appearance,
                isDetail: false,
                withLeadingPadding: false,
                showTranslate: false,
                inlineParents: [parent],
                quotes: [row.post]
            )
            view.prepareForFitting(width: 370)
            view.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(view.timelineHeight(for: 370)))
            view.layoutIfNeeded()

            let sideAvatar = try XCTUnwrap(view.subviews.compactMap { $0 as? AvatarUIView }.first)
            XCTAssertEqual(sideAvatar.frame.size, CGSize(width: expectedPostAvatar, height: expectedPostAvatar), "\(category)")

            let header = try XCTUnwrap(view.subviews.compactMap { $0 as? UserOnelineUIView }.first)
            XCTAssertEqual(header.frame.minX, expectedPostAvatar + 8, accuracy: 0.5, "\(category)")

            let parentContainer = try XCTUnwrap(
                view.subviews.first { $0.frame.minY == 0 && $0.subviews.contains { $0 is StatusUIKitView } }
            )
            parentContainer.layoutIfNeeded()
            let threadLine = try XCTUnwrap(parentContainer.subviews.first { $0.frame.width == 1 && $0.frame.height > 0 })
            XCTAssertEqual(threadLine.frame.minX, expectedPostAvatar / 2, accuracy: 0.5, "\(category)")

            let quoteView = try XCTUnwrap(
                descendants(view).compactMap { $0 as? StatusUIKitView }.first { $0 !== view && $0.superview !== parentContainer }
            )
            quoteView.layoutIfNeeded()
            let quoteHeader = try XCTUnwrap(quoteView.subviews.compactMap { $0 as? UserOnelineUIView }.first)
            quoteHeader.layoutIfNeeded()
            XCTAssertEqual(quoteHeader.avatar.frame.size, CGSize(width: expectedInlineAvatar, height: expectedInlineAvatar), "\(category)")

            // Detail / full-width header uses post-scaled UserCompatUIView avatar.
            let detailView = StatusUIKitView()
            detailView.configure(data: row.post, appearance: appearance, isDetail: true, showTranslate: false)
            detailView.prepareForFitting(width: 370)
            detailView.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(detailView.timelineHeight(for: 370)))
            detailView.layoutIfNeeded()
            let compatHeader = try XCTUnwrap(detailView.subviews.compactMap { $0 as? UserCompatUIView }.first)
            XCTAssertEqual(compatHeader.avatar.bounds.size, CGSize(width: expectedPostAvatar, height: expectedPostAvatar), "\(category)")
        }
    }

    func testTimelineTopMessageAndUserRowTrackScaledAvatarWidth() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let user = try XCTUnwrap(row.post.user)
        let message = UiTimelineV2.Message(
            user: user,
            statusKey: row.post.statusKey,
            icon: .retweet,
            type: UiTimelineV2.MessageTypeLocalized(data: .repost, args: []),
            createdAt: row.post.createdAt,
            clickEvent: ClickEventNoop.shared,
            accountType: row.post.accountType,
            itemKey: "msg"
        )
        let postWithMessage = UiTimelineV2.TimelinePostItem(
            post: row.post,
            presentation: UiTimelineV2.PostPresentation(
                message: message,
                inlineParents: [],
                quotes: [],
                repost: nil,
                notificationKey: nil
            ),
            itemKey: row.itemKey
        )
        let userRow = UiTimelineV2.User(
            message: message,
            value: user,
            createdAt: row.post.createdAt,
            statusKey: row.post.statusKey,
            button: [],
            accountType: row.post.accountType,
            itemKey: "user-row"
        )

        for category in [
            UIContentSizeCategory.extraSmall,
            .large,
            .extraExtraExtraLarge,
            .accessibilityExtraExtraExtraLarge,
        ] {
            let appearance = StatusUIKitAppearance(
                timeline: TimelineAppearance.companion.Default,
                preferredContentSizeCategory: category
            )
            let traits = UITraitCollection(preferredContentSizeCategory: category)
            let iconSize = UIFontMetrics(forTextStyle: .body).scaledValue(for: 15, compatibleWith: traits)

            let postTimeline = TimelineUIView()
            postTimeline.configure(
                data: postWithMessage,
                appearance: appearance,
                detailStatusKey: nil,
                showTranslate: false,
                onOpenURL: nil
            )
            postTimeline.prepareForFitting(width: 370)
            postTimeline.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(postTimeline.timelineHeight(for: 370)))
            postTimeline.layoutIfNeeded()
            let postMsgView = try XCTUnwrap(descendants(postTimeline).compactMap { $0 as? StatusTopMessageUIView }.first)
            let expectedPostLeading = max(0, AvatarScaleRole.post.scaledSize(for: category) - iconSize)
            XCTAssertEqual(postMsgView.convert(postMsgView.bounds, to: postTimeline).minX, expectedPostLeading, accuracy: 0.5)

            let userTimeline = TimelineUIView()
            userTimeline.configure(
                data: userRow,
                appearance: appearance,
                detailStatusKey: nil,
                showTranslate: false,
                onOpenURL: nil
            )
            userTimeline.prepareForFitting(width: 370)
            userTimeline.frame = CGRect(x: 0, y: 0, width: 370, height: try XCTUnwrap(userTimeline.timelineHeight(for: 370)))
            userTimeline.layoutIfNeeded()
            let userCompat = try XCTUnwrap(descendants(userTimeline).compactMap { $0 as? UserCompatUIView }.first)
            let expectedStandardAvatar = AvatarScaleRole.standard.scaledSize(for: category)
            XCTAssertEqual(userCompat.avatar.bounds.size, CGSize(width: expectedStandardAvatar, height: expectedStandardAvatar))
            let userMsgView = try XCTUnwrap(descendants(userTimeline).compactMap { $0 as? StatusTopMessageUIView }.first)
            let expectedStandardLeading = max(0, expectedStandardAvatar - iconSize)
            XCTAssertEqual(userMsgView.convert(userMsgView.bounds, to: userTimeline).minX, expectedStandardLeading, accuracy: 0.5)
        }
    }

    func testUIKitControllersPropagatePreferredContentSizeCategoryToTraits() {
        let timelineController = UITimelineCollectionViewController(detailStatusKey: nil)
        timelineController.loadViewIfNeeded()
        timelineController.appearance = TimelineUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            preferredContentSizeCategory: .extraExtraExtraLarge
        )
        XCTAssertEqual(timelineController.traitOverrides.preferredContentSizeCategory, .extraExtraExtraLarge)

        let dmController = DMConversationMessagesController()
        dmController.loadViewIfNeeded()
        dmController.appearance = StatusUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            preferredContentSizeCategory: .accessibilityMedium
        )
        XCTAssertEqual(dmController.traitOverrides.preferredContentSizeCategory, .accessibilityMedium)

        let galleryController = UIGalleryTimelineController()
        galleryController.loadViewIfNeeded()
        galleryController.appearance = GalleryUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            preferredContentSizeCategory: .extraLarge
        )
        XCTAssertEqual(galleryController.traitOverrides.preferredContentSizeCategory, .extraLarge)
    }

    func testDetachedUserCompatAndPlaceholderScaleWithPreferredContentSizeCategory() throws {
        let row = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let user = try XCTUnwrap(row.post.user)

        let compat = UserCompatUIView()
        compat.configure(data: user, trailing: nil, onClicked: nil, contentSizeCategory: .extraSmall)
        let smallSize = compat.systemLayoutSizeFitting(
            CGSize(width: 370, height: UIView.layoutFittingCompressedSize.height),
            withHorizontalFittingPriority: .required,
            verticalFittingPriority: .fittingSizeLevel
        )
        compat.frame = CGRect(origin: .zero, size: smallSize)
        compat.layoutIfNeeded()
        XCTAssertEqual(compat.avatar.bounds.size, CGSize(width: 42, height: 42))

        compat.configure(data: user, trailing: nil, onClicked: nil, contentSizeCategory: .extraExtraExtraLarge)
        let largeSize = compat.systemLayoutSizeFitting(
            CGSize(width: 370, height: UIView.layoutFittingCompressedSize.height),
            withHorizontalFittingPriority: .required,
            verticalFittingPriority: .fittingSizeLevel
        )
        compat.frame = CGRect(origin: .zero, size: largeSize)
        compat.layoutIfNeeded()
        XCTAssertEqual(compat.avatar.bounds.size, CGSize(width: 44, height: 44))

        compat.configure(data: user, trailing: nil, onClicked: nil, contentSizeCategory: .unspecified)
        let defaultSize = compat.systemLayoutSizeFitting(
            CGSize(width: 370, height: UIView.layoutFittingCompressedSize.height),
            withHorizontalFittingPriority: .required,
            verticalFittingPriority: .fittingSizeLevel
        )
        compat.frame = CGRect(origin: .zero, size: defaultSize)
        compat.layoutIfNeeded()
        XCTAssertEqual(compat.avatar.bounds.size, CGSize(width: 44, height: 44))

        let placeholder = TimelinePlaceholderUIView()
        placeholder.preferredContentSizeCategory = .extraSmall
        XCTAssertEqual(placeholder.timelineHeight(for: 370), 45 + 12 + 96)

        placeholder.preferredContentSizeCategory = .extraExtraExtraLarge
        XCTAssertEqual(placeholder.timelineHeight(for: 370), 48 + 12 + 96)

        let traitPlaceholder = TimelinePlaceholderUIView()
        traitPlaceholder.traitOverrides.preferredContentSizeCategory = .extraSmall
        traitPlaceholder.updateTraitsIfNeeded()
        XCTAssertEqual(traitPlaceholder.timelineHeight(for: 370), 45 + 12 + 96)

        traitPlaceholder.traitOverrides.preferredContentSizeCategory = .extraExtraExtraLarge
        traitPlaceholder.updateTraitsIfNeeded()
        XCTAssertEqual(traitPlaceholder.timelineHeight(for: 370), 48 + 12 + 96)
    }

    func testReplyPreviewUIViewScalesInlineAvatarWithPreferredContentSizeCategory() throws {
        let root = try XCTUnwrap(makeTimelineTestRow(1, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let replyRow = try XCTUnwrap(makeTimelineTestRow(3, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)
        let preview = UiTimelineV2.ReplyPreview(items: [replyRow.post], target: nil, totalCount: nil)

        for category in [
            UIContentSizeCategory.extraSmall,
            .large,
            .extraExtraExtraLarge,
            .accessibilityExtraExtraExtraLarge,
        ] {
            let expectedInlineAvatar = AvatarScaleRole.inline.scaledSize(for: category)
            let appearance = StatusUIKitAppearance(
                timeline: TimelineAppearance.companion.Default,
                preferredContentSizeCategory: category
            )
            let statusView = StatusUIKitView()
            statusView.configure(
                data: root.post,
                appearance: appearance,
                showTranslate: false,
                replyPreview: preview
            )
            statusView.prepareForFitting(width: 370)
            statusView.frame = CGRect(
                x: 0,
                y: 0,
                width: 370,
                height: try XCTUnwrap(statusView.timelineHeight(for: 370))
            )
            statusView.layoutIfNeeded()

            let previewView = try XCTUnwrap(descendants(statusView).compactMap { $0 as? ReplyPreviewUIView }.first)
            let replyAvatar = try XCTUnwrap(descendants(previewView).compactMap { $0 as? AvatarUIView }.first)
            XCTAssertEqual(replyAvatar.frame.size, CGSize(width: expectedInlineAvatar, height: expectedInlineAvatar), "\(category)")
            for row in previewView.subviews where !row.isHidden {
                XCTAssertLessThanOrEqual(row.frame.maxY, previewView.bounds.height + 0.5, "\(category)")
            }
        }

        let detachedPreview = ReplyPreviewUIView()
        detachedPreview.configure(
            preview: preview,
            ownerKey: root.post.stableItemKey,
            configuration: ReplyPreviewUIView.Configuration(
                showMedia: true,
                showSensitiveContent: false,
                expandContentWarning: false,
                showOriginalWithTranslation: false,
                absoluteTimestamp: false,
                postLineSpacing: .standard,
                avatarShape: TimelineAppearance.companion.Default.avatarShape,
                preferredContentSizeCategory: .unspecified
            )
        )
        let detachedHeight = try XCTUnwrap(detachedPreview.timelineHeight(for: 300))
        detachedPreview.frame = CGRect(x: 0, y: 0, width: 300, height: detachedHeight)
        detachedPreview.layoutIfNeeded()
        let detachedAvatar = try XCTUnwrap(descendants(detachedPreview).compactMap { $0 as? AvatarUIView }.first)
        XCTAssertEqual(detachedAvatar.frame.size, CGSize(width: 20, height: 20))
    }

    private func descendants(_ view: UIView) -> [UIView] {
        [view] + view.subviews.flatMap(descendants)
    }
}
