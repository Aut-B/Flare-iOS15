import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import SwiftUI
import UIKit
import XCTest
@testable import Flare

@MainActor
final class TabSettingsAndRssPinTests: XCTestCase {
    private var window: UIWindow!
    private var previousWindow: UIWindow?

    override func setUp() async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        previousWindow = scene.windows.first(where: \.isKeyWindow)
        window = UIWindow(windowScene: scene)
        window.rootViewController = UIViewController()
        window.makeKeyAndVisible()
    }

    override func tearDown() async throws {
        window.rootViewController?.dismiss(animated: false)
        window.isHidden = true
        window.rootViewController = nil
        window = nil
        previousWindow?.makeKey()
    }

    func testAddTabSheetShowsDoneConfirmationButtonWithoutCancelButtonAndDismisses() async throws {
        let state = AddTabSheetHostState()
        let controller = UIHostingController(rootView: AddTabSheetHost(state: state))
        window.rootViewController = controller
        window.layoutIfNeeded()

        try await Task.sleep(for: .milliseconds(100))
        state.isPresented = true

        try await eventually {
            guard let nav = self.presentedNavigationController(from: controller),
                  let navigationItem = nav.navigationBar.topItem ?? nav.topViewController?.navigationItem
            else {
                return false
            }
            return !self.trailingBarButtonItems(in: navigationItem).isEmpty
        }

        let nav = try XCTUnwrap(presentedNavigationController(from: controller))
        let navigationItem = try XCTUnwrap(nav.navigationBar.topItem ?? nav.topViewController?.navigationItem)

        let leadingItems = leadingBarButtonItems(in: navigationItem)
        XCTAssertTrue(
            leadingItems.isEmpty,
            "AddTabSheet applies selections immediately and must not show a misleading Cancel/Close button on the leading edge"
        )

        let trailingItems = trailingBarButtonItems(in: navigationItem)
        XCTAssertEqual(trailingItems.count, 1)
        let doneItem = try XCTUnwrap(trailingItems.first)
        XCTAssertEqual(doneItem.title, NSLocalizedString("done", bundle: .main, comment: ""))

        if let action = doneItem.action, let target = doneItem.target {
            _ = UIApplication.shared.sendAction(action, to: target, from: doneItem, for: nil)
        } else if let primaryAction = doneItem.primaryAction {
            primaryAction.performWithSender(doneItem, target: nil)
        } else if let button = doneItem.customView as? UIControl {
            button.sendActions(for: .touchUpInside)
        } else {
            let navBarControls = descendants(nav.navigationBar).compactMap { $0 as? UIControl }
            let doneButton = try XCTUnwrap(navBarControls.last)
            doneButton.sendActions(for: .touchUpInside)
        }

        try await eventually {
            controller.presentedViewController == nil && !state.isPresented
        }
    }

    func testTabSettingsTabsReducerSyncsSystemHomeMixedTimelineAcrossMutations() throws {
        let presenter = RssListWithTabsPresenter()
        defer { presenter.close() }
        let tab1 = presenter.models.value.timelineTabItem(item: makeRssSource(id: 101, url: "https://one.example/feed.xml", title: "One"))
        let tab2 = presenter.models.value.timelineTabItem(item: makeRssSource(id: 102, url: "https://two.example/feed.xml", title: "Two"))
        let tab3 = presenter.models.value.timelineTabItem(item: makeRssSource(id: 103, url: "https://three.example/feed.xml", title: "Three"))

        var tabs = [tab1]
        XCTAssertFalse(TabSettingsTabsReducer.canShowMixedTimelineSetting(in: tabs))
        XCTAssertFalse(TabSettingsTabsReducer.isMixedTimelineEnabled(in: tabs))

        tabs = TabSettingsTabsReducer.add(tab2, to: tabs)
        XCTAssertTrue(TabSettingsTabsReducer.canShowMixedTimelineSetting(in: tabs))
        XCTAssertFalse(TabSettingsTabsReducer.isMixedTimelineEnabled(in: tabs))
        XCTAssertEqual(tabs.map(\.id), [tab1.id, tab2.id])

        tabs = TabSettingsTabsReducer.setMixedTimelineEnabled(true, in: tabs)
        XCTAssertTrue(TabSettingsTabsReducer.isMixedTimelineEnabled(in: tabs))
        XCTAssertEqual(systemMixedChildrenIDs(in: tabs), [tab1.id, tab2.id])

        tabs = TabSettingsTabsReducer.add(tab3, to: tabs)
        XCTAssertTrue(TabSettingsTabsReducer.isMixedTimelineEnabled(in: tabs))
        XCTAssertEqual(systemMixedChildrenIDs(in: tabs), [tab1.id, tab2.id, tab3.id])

        tabs = TabSettingsTabsReducer.setMixedTimelineEnabled(true, mergePolicy: .time, in: tabs)
        XCTAssertEqual(TabSettingsTabsReducer.systemHomeMergePolicy(in: tabs), .time)

        tabs = TabSettingsTabsReducer.remove(id: tab3.id, from: tabs)
        XCTAssertEqual(systemMixedChildrenIDs(in: tabs), [tab1.id, tab2.id])

        tabs = TabSettingsTabsReducer.remove(id: tab2.id, from: tabs)
        XCTAssertFalse(TabSettingsTabsReducer.isMixedTimelineEnabled(in: tabs))
        XCTAssertEqual(tabs.map(\.id), [tab1.id])

        tabs = TabSettingsTabsReducer.add(tab2, to: tabs)
        tabs = TabSettingsTabsReducer.setMixedTimelineEnabled(true, in: tabs)
        let mixedId = try XCTUnwrap(tabs.first(where: \.isSystemHomeMixedTimeline)?.id)
        tabs = TabSettingsTabsReducer.remove(id: mixedId, from: tabs)
        XCTAssertFalse(TabSettingsTabsReducer.isMixedTimelineEnabled(in: tabs))
        XCTAssertEqual(tabs.map(\.id), [tab1.id, tab2.id])
    }

    func testRssListWithTabsPresenterPinAndUnpinUpdatesPins() async throws {
        let presenter = KotlinPresenter(presenter: RssListWithTabsPresenter())
        let source = makeRssSource(
            id: 9999,
            url: "https://pin-test-\(UUID().uuidString).example/feed.xml",
            title: "Pin Test Feed"
        )
        var didUnpin = false

        do {
            try await eventually {
                if case .success = onEnum(of: presenter.state.pins) {
                    return true
                }
                return false
            }

            XCTAssertEqual(pinnedValue(in: presenter.state.pins, for: source), false)

            presenter.state.pinTabs(items: [source])
            try await eventually {
                self.pinnedValue(in: presenter.state.pins, for: source) == true
            }

            presenter.state.unpinTab(item: source)
            try await eventually {
                self.pinnedValue(in: presenter.state.pins, for: source) == false
            }
            didUnpin = true
        } catch {
            if !didUnpin {
                presenter.state.unpinTab(item: source)
                _ = try? await eventually {
                    self.pinnedValue(in: presenter.state.pins, for: source) == false
                }
            }
            throw error
        }
    }

    func testRssPinReconciliationPlansOriginalPinUpdatesWhenUrlChanges() throws {
        let original = makeRssSource(id: 7, url: "https://old.example/feed.xml", title: "Old")
        let updated = makeRssSource(id: 7, url: "https://new.example/feed.xml", title: "New")

        let keepPinnedPlan = try XCTUnwrap(RssPinReconciliation.plan(
            isEditing: true,
            showPinToHomeTabs: true,
            pinnedInTabsOverride: nil,
            currentPinnedInTabs: true,
            originalSource: original,
            savedSources: [updated]
        ))
        XCTAssertEqual(keepPinnedPlan.pin.map(\.url), [updated.url])
        XCTAssertEqual(keepPinnedPlan.unpin.map(\.url), [original.url])

        let unpinPlan = try XCTUnwrap(RssPinReconciliation.plan(
            isEditing: true,
            showPinToHomeTabs: true,
            pinnedInTabsOverride: false,
            currentPinnedInTabs: true,
            originalSource: original,
            savedSources: [updated]
        ))
        XCTAssertTrue(unpinPlan.pin.isEmpty)
        XCTAssertEqual(unpinPlan.unpin.map(\.url), [original.url, updated.url])

        XCTAssertNil(RssPinReconciliation.plan(
            isEditing: true,
            showPinToHomeTabs: true,
            pinnedInTabsOverride: nil,
            currentPinnedInTabs: nil,
            originalSource: original,
            savedSources: [updated]
        ))

        XCTAssertNil(RssPinReconciliation.plan(
            isEditing: false,
            showPinToHomeTabs: true,
            pinnedInTabsOverride: nil,
            currentPinnedInTabs: nil,
            originalSource: nil,
            savedSources: [updated]
        ))

        let newPinPlan = try XCTUnwrap(RssPinReconciliation.plan(
            isEditing: false,
            showPinToHomeTabs: true,
            pinnedInTabsOverride: true,
            currentPinnedInTabs: nil,
            originalSource: nil,
            savedSources: [updated]
        ))
        XCTAssertEqual(newPinPlan.pin.map(\.url), [updated.url])
        XCTAssertTrue(newPinPlan.unpin.isEmpty)

        XCTAssertNil(RssPinReconciliation.plan(
            isEditing: true,
            showPinToHomeTabs: false,
            pinnedInTabsOverride: true,
            currentPinnedInTabs: true,
            originalSource: original,
            savedSources: [updated]
        ))
    }

    func testRssListWithTabsPresenterUpdatePinsReconcilesEditedFeedUrl() async throws {
        let presenter = KotlinPresenter(presenter: RssListWithTabsPresenter())
        let token = UUID().uuidString
        let original = makeRssSource(id: 9998, url: "https://old-\(token).example/feed.xml", title: "Old Feed")
        let updated = makeRssSource(id: 9998, url: "https://new-\(token).example/feed.xml", title: "New Feed")
        let third = makeRssSource(id: 9998, url: "https://third-\(token).example/feed.xml", title: "Third Feed")

        do {
            try await eventually {
                if case .success = onEnum(of: presenter.state.pins) {
                    return true
                }
                return false
            }

            presenter.state.pinTabs(items: [original])
            try await eventually {
                self.pinnedValue(in: presenter.state.pins, for: original) == true
            }

            let replacePlan = try XCTUnwrap(RssPinReconciliation.plan(
                isEditing: true,
                showPinToHomeTabs: true,
                pinnedInTabsOverride: nil,
                currentPinnedInTabs: true,
                originalSource: original,
                savedSources: [updated]
            ))
            presenter.state.updatePins(pin: replacePlan.pin, unpin: replacePlan.unpin)
            try await eventually {
                self.pinnedValue(in: presenter.state.pins, for: original) == false
                    && self.pinnedValue(in: presenter.state.pins, for: updated) == true
            }

            let disablePlan = try XCTUnwrap(RssPinReconciliation.plan(
                isEditing: true,
                showPinToHomeTabs: true,
                pinnedInTabsOverride: false,
                currentPinnedInTabs: true,
                originalSource: updated,
                savedSources: [third]
            ))
            presenter.state.updatePins(pin: disablePlan.pin, unpin: disablePlan.unpin)
            try await eventually {
                self.pinnedValue(in: presenter.state.pins, for: updated) == false
                    && self.pinnedValue(in: presenter.state.pins, for: third) == false
            }
        } catch {
            presenter.state.updatePins(pin: [], unpin: [original, updated, third])
            _ = try? await eventually {
                self.pinnedValue(in: presenter.state.pins, for: original) == false
                    && self.pinnedValue(in: presenter.state.pins, for: updated) == false
                    && self.pinnedValue(in: presenter.state.pins, for: third) == false
            }
            throw error
        }
    }

    private func pinnedValue(in state: UiState<PinTabs<AnyObject>>, for source: UiRssSource) -> Bool? {
        guard case .success(let success) = onEnum(of: state) else {
            return nil
        }
        return success.data.contains(item: source)
    }

    private func systemMixedChildrenIDs(in tabs: [UiTimelineTabItem]) -> [String] {
        (tabs.first(where: \.isSystemHomeMixedTimeline) as? UiGroupTimelineTabItem)?
            .children
            .map(\.id) ?? []
    }

    private func makeRssSource(id: Int32, url: String, title: String) -> UiRssSource {
        UiRssSource(
            id: id,
            url: url,
            title: title,
            lastUpdate: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_700_000_000_000).toUi(),
            favIcon: nil,
            displayMode: .fullContent,
            type: .rss
        )
    }

    private func presentedNavigationController(from root: UIViewController) -> UINavigationController? {
        guard let presented = root.presentedViewController else {
            return nil
        }
        return findNavigationController(in: presented)
    }

    private func findNavigationController(in controller: UIViewController) -> UINavigationController? {
        if let nav = controller as? UINavigationController {
            return nav
        }
        for child in controller.children {
            if let nav = findNavigationController(in: child) {
                return nav
            }
        }
        return nil
    }

    private func leadingBarButtonItems(in navigationItem: UINavigationItem) -> [UIBarButtonItem] {
        (navigationItem.leftBarButtonItems ?? []) + navigationItem.leadingItemGroups.flatMap(\.barButtonItems)
    }

    private func trailingBarButtonItems(in navigationItem: UINavigationItem) -> [UIBarButtonItem] {
        (navigationItem.rightBarButtonItems ?? []) + navigationItem.trailingItemGroups.flatMap(\.barButtonItems)
    }

    private func descendants(_ view: UIView) -> [UIView] {
        [view] + view.subviews.flatMap(descendants)
    }

    private func eventually(
        timeout: Duration = .seconds(3),
        condition: @MainActor () -> Bool
    ) async throws {
        let deadline = ContinuousClock.now + timeout
        while !condition() {
            if ContinuousClock.now >= deadline {
                XCTFail("Timed out waiting for condition")
                return
            }
            try await Task.sleep(for: .milliseconds(20))
        }
    }
}

@Observable
@MainActor
private final class AddTabSheetHostState {
    var isPresented = false
    var selectedTabs: [UiTimelineTabItem] = []
}

private struct AddTabSheetHost: View {
    @Bindable var state: AddTabSheetHostState

    var body: some View {
        Color.clear
            .sheet(isPresented: $state.isPresented) {
                NavigationStack {
                    AddTabSheet(
                        selectedTabs: state.selectedTabs,
                        filterIsTimeline: true,
                        onDelete: { item in
                            state.selectedTabs.removeAll { $0.id == item.id }
                        },
                        onAdd: { item in
                            if !state.selectedTabs.contains(where: { $0.id == item.id }) {
                                state.selectedTabs.append(item)
                            }
                        }
                    )
                }
            }
    }
}
