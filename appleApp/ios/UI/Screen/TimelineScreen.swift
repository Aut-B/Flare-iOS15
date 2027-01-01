import SwiftUI
import Combine
import UIKit
@preconcurrency import KotlinSharedUI
import FlareAppleCore
import FlareAppleUI

struct TimelineScreen: View {
    let tabItem: UiTimelineTabItem
    let allowGalleryMode: Bool
    let isHomeTimeline: Bool
    let accessoryItems: [UITimelineCollectionViewAccessoryItem]
    @Environment(\.timelineAppearance) private var timelineAppearance
    @Environment(\.appSettings) private var appSettings
    @Environment(\.scenePhase) private var scenePhase
    // iOS 15 回退：@Observable 不可用，presenter 以 @StateObject 持有（part 6 修复）。
    @StateObject var presenter: KotlinPresenter<TimelineItemPresenterState>
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.tabBarNotificationCenter) private var tabBarNotificationCenter
    @State private var isAtTop = true
    @State private var isTabRefreshInFlight = false
    init(
        tabItem: UiTimelineTabItem,
        allowGalleryMode: Bool = true,
        isHomeTimeline: Bool = false,
        accessoryItems: [UITimelineCollectionViewAccessoryItem] = []
    ) {
        self.tabItem = tabItem
        self.allowGalleryMode = allowGalleryMode
        self.isHomeTimeline = isHomeTimeline
        self.accessoryItems = accessoryItems
        self._presenter = .init(
            wrappedValue: .init(
                presenter: TimelineItemPresenter(
                    timelineTabItem: tabItem,
                    isHomeTimeline: isHomeTimeline
                )
            )
        )
    }
    var body: some View {
        UITimelinePagingView(
            data: presenter.state.listState,
            detailStatusKey: nil,
            key: "timeline:\(tabItem.id):\(tabItem.loaderKey)",
            allowGalleryMode: allowGalleryMode,
            accessoryItems: accessoryItems,
            onIsAtTopChanged: { isAtTop = $0 },
            autoHideChrome: isHomeTimeline
        )
            .environment(\.timelineAppearance, tabItem.resolveTimelineAppearance(base: timelineAppearance))
        .environment(\.timelineReading, presenter.state.reading)
        .overlay(alignment: .top) {
            VStack(spacing: 0) {
                if presenter.state.reading?.hasNewContent == true {
                    Button {
                        presenter.state.reading?.showLatest()
                    } label: {
                        Label("home_timeline_view_latest", systemImage: "chevron.up.2")
                            .font(.subheadline)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 8)
                    }
                    .buttonStyle(.plain)
                    .background(Material.regularMaterial, in: Capsule()) // iOS 15 回退：glassEffect 是 iOS 26+ API，改用 iOS 15 可用的 Material 胶囊背景
                    .accessibilityIdentifier("home-new-content")
                    .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
                }
            }
            .animation(
                reduceMotion ? .easeInOut(duration: 0.15) : .spring(response: 0.3, dampingFraction: 1),
                value: presenter.state.reading?.hasNewContent == true
            )
            .padding(.top, 8)
        }
            .refreshable {
                try? await presenter.state.refreshSuspend()
            }
            .onReceive((tabBarNotificationCenter ?? .default).publisher(for: .tabDoubleTapped)) { notification in
                guard notification.object as? String == HomeTabsPresenterStateHomeTabs.home.name.lowercased(),
                      isHomeTimeline, isAtTop, !isTabRefreshInFlight,
                      !presenter.state.isRefreshing else { return }
                isTabRefreshInFlight = true
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                Task {
                    defer { isTabRefreshInFlight = false }
                    try? await presenter.state.refreshSuspend()
                }
            }
            .task(id: "\(isHomeTimeline)-\(appSettings.homeTimelineAutoRefreshInterval.minutes)-\(scenePhase)") {
                try? await autoRefresh()
            }
    }

    private func autoRefresh() async throws {
        let minutes = appSettings.homeTimelineAutoRefreshInterval.minutes
        guard isHomeTimeline, minutes > 0, scenePhase == .active else { return }
        while true {
            try await Task.sleep(nanoseconds: UInt64(minutes) * 60 * 1_000_000_000)
            if !presenter.state.isRefreshing {
                try? await presenter.state.refreshSuspend()
            }
        }
    }
}

struct ListTimelineScreen:  View {
    let tabItem: UiTimelineTabItem
    var body: some View {
        TimelineScreen(tabItem: tabItem)
    }
}

struct TimelinePageScreen: View {
    let page: DeeplinkRoute.TimelinePage
    @Environment(\.timelineAppearance) private var timelineAppearance
    @StateObject private var presenter: KotlinPresenter<TimelinePagePresenterState>

    init(page: DeeplinkRoute.TimelinePage) {
        self.page = page
        _presenter = .init(wrappedValue: .init(presenter: TimelinePagePresenter(page: page)))
    }

    var body: some View {
        UITimelinePagingView(
            data: presenter.state.listState,
            detailStatusKey: page.detailStatusKey,
            key: presenter.key,
            allowGalleryMode: TimelinePagePresenter.companion.allowsGalleryMode(page: page),
            columnPolicy: .single
        )
        .environment(\.timelineAppearance, TimelinePagePresenter.companion.appearance(base: timelineAppearance, page: page))
        .navigationTitle(page.title.text)
        .refreshable { try? await presenter.state.refreshSuspend() }
        .onAppear { presenter.state.setActive(active: true) }
        .onDisappear { presenter.state.setActive(active: false) }
    }
}
