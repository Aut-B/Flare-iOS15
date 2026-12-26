import XCTest
import UIKit
import FlareAppleUI
import KotlinSharedUI
@testable import Flare

@MainActor
final class NotificationUIKitTests: XCTestCase {
    func testListEmptyUIViewRendersCustomStateAndUpdatesConfiguration() throws {
        let initial = TimelineEmptyState(
            systemImage: "at",
            title: "No Mentions Yet",
            subtitle: "Posts that mention you will appear here."
        )
        let view = ListEmptyUIView(state: initial)
        view.frame = CGRect(x: 0, y: 0, width: 320, height: 220)
        view.layoutIfNeeded()

        let unavailableView = try XCTUnwrap(descendants(of: view).compactMap { $0 as? UIContentUnavailableView }.first)
        let config1 = try XCTUnwrap(unavailableView.configuration as? UIContentUnavailableConfiguration)
        XCTAssertEqual(config1.text, "No Mentions Yet")
        XCTAssertEqual(config1.secondaryText, "Posts that mention you will appear here.")

        let updated = TimelineEmptyState(
            systemImage: "heart",
            title: "No Likes Yet",
            subtitle: "Likes and reactions to your posts will appear here."
        )
        view.configure(state: updated)
        let config2 = try XCTUnwrap(unavailableView.configuration as? UIContentUnavailableConfiguration)
        XCTAssertEqual(config2.text, "No Likes Yet")
        XCTAssertEqual(config2.secondaryText, "Likes and reactions to your posts will appear here.")
    }

    func testContentSwitchWithRetainsScrollPositionFalseResetsOffsetToTop() async throws {
        let resetController = UITimelineCollectionViewController(detailStatusKey: nil)
        resetController.retainsScrollPositionOnContentSwitch = false
        resetController.loadViewIfNeeded()
        resetController.view.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        let resetCollection = try XCTUnwrap(resetController.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        resetCollection.contentInsetAdjustmentBehavior = .never

        var first = TimelineContent()
        first.state = .loaded
        first.key = "notifications::a::all"
        first.items = (0..<25).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        resetController.submit(first, columns: 1)
        await settle(controller: resetController, collection: resetCollection)

        resetCollection.setContentOffset(CGPoint(x: 0, y: 360), animated: false)
        resetCollection.layoutIfNeeded()
        XCTAssertGreaterThanOrEqual(resetController.effectiveContentOffsetY, 120)

        var second = TimelineContent()
        second.state = .loaded
        second.key = "notifications::a::mention"
        second.items = (100..<125).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        resetController.submit(second, columns: 1)
        await settle(controller: resetController, collection: resetCollection)

        XCTAssertLessThanOrEqual(resetController.effectiveContentOffsetY, 1)

        // Companion check: retainsScrollPositionOnContentSwitch == true preserves scroll offset.
        let retainController = UITimelineCollectionViewController(detailStatusKey: nil)
        retainController.retainsScrollPositionOnContentSwitch = true
        retainController.loadViewIfNeeded()
        retainController.view.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        let retainCollection = try XCTUnwrap(retainController.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        retainCollection.contentInsetAdjustmentBehavior = .never

        retainController.submit(first, columns: 1)
        await settle(controller: retainController, collection: retainCollection)

        retainCollection.setContentOffset(CGPoint(x: 0, y: 360), animated: false)
        retainCollection.layoutIfNeeded()
        XCTAssertGreaterThanOrEqual(retainController.effectiveContentOffsetY, 120)

        retainController.submit(second, columns: 1)
        await settle(controller: retainController, collection: retainCollection)

        XCTAssertGreaterThan(retainController.effectiveContentOffsetY, 50)
    }

    func testUpdatingEmptyStateReconfiguresVisibleEmptyCell() async throws {
        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        controller.retainsScrollPositionOnContentSwitch = false
        controller.emptyState = TimelineEmptyState(
            systemImage: "at",
            title: "No Mentions Yet",
            subtitle: "Posts that mention you will appear here."
        )
        controller.loadViewIfNeeded()
        controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        let collection = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        collection.contentInsetAdjustmentBehavior = .never

        var mentionEmpty = TimelineContent()
        mentionEmpty.state = .empty
        mentionEmpty.key = "notifications::a::mention"
        controller.submit(mentionEmpty, columns: 1)
        await settle(controller: controller, collection: collection)

        let firstUnavailable = try XCTUnwrap(descendants(of: collection).compactMap { $0 as? UIContentUnavailableView }.first)
        XCTAssertEqual((firstUnavailable.configuration as? UIContentUnavailableConfiguration)?.text, "No Mentions Yet")

        controller.emptyState = TimelineEmptyState(
            systemImage: "heart",
            title: "No Likes Yet",
            subtitle: "Likes and reactions to your posts will appear here."
        )
        var likeEmpty = TimelineContent()
        likeEmpty.state = .empty
        likeEmpty.key = "notifications::a::like"
        controller.submit(likeEmpty, columns: 1)
        await settle(controller: controller, collection: collection)

        let updatedUnavailable = try XCTUnwrap(descendants(of: collection).compactMap { $0 as? UIContentUnavailableView }.first)
        XCTAssertEqual((updatedUnavailable.configuration as? UIContentUnavailableConfiguration)?.text, "No Likes Yet")
    }

    func testNotificationSemanticIconTintMappingCoversActionIconsAndNeutralFallback() {
        XCTAssertEqual(UiIcon.like.notificationSemanticTintColor, .systemPink)
        XCTAssertEqual(UiIcon.heart.notificationSemanticTintColor, .systemPink)
        XCTAssertEqual(UiIcon.favourite.notificationSemanticTintColor, .systemOrange)
        XCTAssertEqual(UiIcon.retweet.notificationSemanticTintColor, .systemGreen)
        XCTAssertEqual(UiIcon.reply.notificationSemanticTintColor, .systemBlue)
        XCTAssertEqual(UiIcon.comment.notificationSemanticTintColor, .systemBlue)
        XCTAssertEqual(UiIcon.mention.notificationSemanticTintColor, .systemBlue)
        XCTAssertEqual(UiIcon.chatMessage.notificationSemanticTintColor, .systemBlue)
        XCTAssertEqual(UiIcon.follow.notificationSemanticTintColor, .systemIndigo)
        XCTAssertEqual(UiIcon.quote.notificationSemanticTintColor, .systemTeal)
        XCTAssertEqual(UiIcon.poll.notificationSemanticTintColor, .systemPurple)
        XCTAssertNil(UiIcon.pin.notificationSemanticTintColor)
        XCTAssertNil(UiIcon.notification.notificationSemanticTintColor)
    }

    func testStatusTopMessageAppliesSemanticTintOnlyWhenEnabled() {
        let likeMessage = makeMessage(icon: .like, messageId: .like)
        let pinMessage = makeMessage(icon: .pin, messageId: .pinned)
        let view = StatusTopMessageUIView()

        view.configure(
            message: likeMessage,
            topMessageOnly: false,
            postTextContentSizeCategory: .medium,
            isAbovePost: true,
            usesSemanticIconTint: false
        )
        XCTAssertEqual(view.iconTintColorForTesting, .flarePostSecondaryLabel)

        view.configure(
            message: likeMessage,
            topMessageOnly: false,
            postTextContentSizeCategory: .medium,
            isAbovePost: true,
            usesSemanticIconTint: true
        )
        XCTAssertEqual(view.iconTintColorForTesting, .systemPink)

        view.configure(
            message: pinMessage,
            topMessageOnly: false,
            postTextContentSizeCategory: .medium,
            isAbovePost: true,
            usesSemanticIconTint: true
        )
        XCTAssertEqual(view.iconTintColorForTesting, .flarePostSecondaryLabel)
    }

    func testStatusUIKitAppearanceEqualityIncludesSemanticTintFlag() {
        let regular = StatusUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            usesSemanticMessageIconTint: false
        )
        let notification = StatusUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            usesSemanticMessageIconTint: true
        )
        XCTAssertNotEqual(regular, notification)
    }

    private func makeMessage(
        icon: UiIcon,
        messageId: UiTimelineV2.MessageTypeLocalizedMessageId
    ) -> UiTimelineV2.Message {
        let key = MicroBlogKey(id: "notif-1", host: "example.social")
        return UiTimelineV2.Message(
            user: nil,
            statusKey: key,
            icon: icon,
            type: UiTimelineV2.MessageTypeLocalized(data: messageId, args: []),
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_700_000_000_000).toUi(),
            clickEvent: ClickEventNoop.shared,
            accountType: AccountType.Guest.shared,
            itemKey: "msg-\(icon.name)"
        )
    }

    private func settle(controller: UITimelineCollectionViewController, collection: UICollectionView) async {
        for _ in 0..<25 {
            controller.view.setNeedsLayout()
            controller.view.layoutIfNeeded()
            collection.layoutIfNeeded()
            try? await Task.sleep(for: .milliseconds(10))
        }
    }

    private func descendants(of view: UIView) -> [UIView] {
        var result: [UIView] = []
        var stack = view.subviews
        while let current = stack.popLast() {
            result.append(current)
            stack.append(contentsOf: current.subviews)
        }
        return result
    }
}
