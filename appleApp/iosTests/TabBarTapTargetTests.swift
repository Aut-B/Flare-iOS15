import UIKit
import XCTest

@MainActor
final class TabBarTapTargetTests: XCTestCase {
    func testDoubleTapOnSelectedTabFiresWithoutAccessibilityTraits() async {
        let fixture = makeFixture()
        var tapCount = 0
        var doubleTapCount = 0
        let target = TabBarTapTarget()
        target.install(
            on: fixture.tabBar,
            onTap: { tapCount += 1 },
            onDoubleTap: { doubleTapCount += 1 }
        )

        XCTAssertTrue(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))
        XCTAssertTrue(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.labels[0])))

        target.handleDoubleTap()
        await drainMainQueue()

        XCTAssertEqual(doubleTapCount, 1)
        XCTAssertEqual(tapCount, 0)
    }

    func testSingleTapOnSelectedTabFiresWithoutAccessibilityTraits() {
        let fixture = makeFixture()
        var tapCount = 0
        var doubleTapCount = 0
        let target = TabBarTapTarget()
        target.install(
            on: fixture.tabBar,
            onTap: { tapCount += 1 },
            onDoubleTap: { doubleTapCount += 1 }
        )

        XCTAssertTrue(target.gestureRecognizer(target.singleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))

        target.handleTap()

        XCTAssertEqual(tapCount, 1)
        XCTAssertEqual(doubleTapCount, 0)
    }

    func testTapsOnUnselectedTabOrTabBarBackgroundAreIgnored() {
        let fixture = makeFixture()
        let target = TabBarTapTarget()
        target.install(on: fixture.tabBar, onTap: {}, onDoubleTap: {})

        let ignoredViews: [UIView?] = [
            fixture.buttons[1],
            fixture.labels[1],
            fixture.tabBar,
            nil,
        ]
        for view in ignoredViews {
            XCTAssertFalse(target.gestureRecognizer(target.singleTap, shouldReceive: StubTouch(view: view)))
            XCTAssertFalse(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: view)))
        }
    }

    func testSwitchingSelectedTabRoutesTapsToNewlySelectedTab() async {
        let fixture = makeFixture()
        var doubleTapCount = 0
        let target = TabBarTapTarget()
        target.install(on: fixture.tabBar, onTap: {}, onDoubleTap: { doubleTapCount += 1 })

        fixture.tabBar.selectedItem = fixture.items[1]

        XCTAssertFalse(target.gestureRecognizer(target.singleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))
        XCTAssertFalse(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))
        XCTAssertTrue(target.gestureRecognizer(target.singleTap, shouldReceive: StubTouch(view: fixture.buttons[1])))
        XCTAssertTrue(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[1])))

        target.handleDoubleTap()
        await drainMainQueue()

        XCTAssertEqual(doubleTapCount, 1)
    }

    func testSelectionChangeBeforeActionCancelsPendingTapAndDoubleTap() async {
        let fixture = makeFixture()
        var tapCount = 0
        var doubleTapCount = 0
        let target = TabBarTapTarget()
        target.install(
            on: fixture.tabBar,
            onTap: { tapCount += 1 },
            onDoubleTap: { doubleTapCount += 1 }
        )

        XCTAssertTrue(target.gestureRecognizer(target.singleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))
        XCTAssertTrue(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))

        fixture.tabBar.selectedItem = fixture.items[1]

        target.handleTap()
        target.handleDoubleTap()
        await drainMainQueue()

        XCTAssertEqual(tapCount, 0)
        XCTAssertEqual(doubleTapCount, 0)
    }

    func testRightToLeftTabBarMatchesSelectedItemByVisualOrder() async {
        let fixture = makeFixture(rtl: true)
        var doubleTapCount = 0
        let target = TabBarTapTarget()
        target.install(on: fixture.tabBar, onTap: {}, onDoubleTap: { doubleTapCount += 1 })

        XCTAssertTrue(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))
        XCTAssertFalse(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[2])))

        target.handleDoubleTap()
        await drainMainQueue()

        XCTAssertEqual(doubleTapCount, 1)
    }

    func testDoubleTapOnlyModeSkipsSelectionFilterAndSingleTap() async {
        let fixture = makeFixture()
        var doubleTapCount = 0
        let target = TabBarTapTarget()
        target.install(on: fixture.tabBar, onTap: nil, onDoubleTap: { doubleTapCount += 1 })

        let tapRecognizers = (fixture.tabBar.gestureRecognizers ?? []).compactMap { $0 as? UITapGestureRecognizer }
        XCTAssertEqual(tapRecognizers.count, 1)
        XCTAssertTrue(tapRecognizers.first === target.doubleTap)
        XCTAssertTrue(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[1])))

        target.handleDoubleTap()
        await drainMainQueue()

        XCTAssertEqual(doubleTapCount, 1)
    }

    func testHiddenControlsAreIgnoredAndCountMismatchFailsClosed() {
        let fixture = makeFixture()
        let target = TabBarTapTarget()
        target.install(on: fixture.tabBar, onTap: {}, onDoubleTap: {})

        let hiddenControl = UIControl(frame: CGRect(x: 0, y: 0, width: 40, height: 49))
        hiddenControl.isHidden = true
        fixture.tabBar.addSubview(hiddenControl)

        let emptyFrameControl = UIControl(frame: .zero)
        fixture.tabBar.addSubview(emptyFrameControl)

        XCTAssertTrue(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))

        let extraVisibleControl = UIControl(frame: CGRect(x: 400, y: 0, width: 40, height: 49))
        fixture.tabBar.addSubview(extraVisibleControl)

        XCTAssertFalse(target.gestureRecognizer(target.doubleTap, shouldReceive: StubTouch(view: fixture.buttons[0])))
    }

    private func drainMainQueue() async {
        await withCheckedContinuation { continuation in
            DispatchQueue.main.async {
                continuation.resume()
            }
        }
    }

    private func makeFixture(rtl: Bool = false) -> TabBarFixture {
        let tabBar = UITabBar(frame: CGRect(x: 0, y: 0, width: 390, height: 83))
        if rtl {
            tabBar.semanticContentAttribute = .forceRightToLeft
        }
        let items = [
            UITabBarItem(title: "Home", image: nil, tag: 0),
            UITabBarItem(title: "Notifications", image: nil, tag: 1),
            UITabBarItem(title: "Discover", image: nil, tag: 2),
        ]
        tabBar.items = items
        tabBar.selectedItem = items[0]

        var buttons: [UIControl] = []
        var labels: [UILabel] = []
        for index in items.indices {
            let x = rtl ? CGFloat(2 - index) * 130 : CGFloat(index) * 130
            let button = UIControl(frame: CGRect(x: x, y: 0, width: 130, height: 49))
            button.accessibilityTraits = []
            button.isSelected = false
            let label = UILabel(frame: CGRect(x: 10, y: 10, width: 80, height: 20))
            button.addSubview(label)
            tabBar.addSubview(button)
            buttons.append(button)
            labels.append(label)
        }

        return TabBarFixture(tabBar: tabBar, items: items, buttons: buttons, labels: labels)
    }
}

@MainActor
private struct TabBarFixture {
    let tabBar: UITabBar
    let items: [UITabBarItem]
    let buttons: [UIControl]
    let labels: [UILabel]
}

@MainActor
private final class StubTouch: UITouch {
    private let stubbedView: UIView?

    init(view: UIView?) {
        self.stubbedView = view
        super.init()
    }

    override var view: UIView? { stubbedView }
}
