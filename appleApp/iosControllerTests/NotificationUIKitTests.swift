import XCTest
import UIKit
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
