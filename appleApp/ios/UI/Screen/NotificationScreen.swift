import SwiftUI
import Combine
import UIKit
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import FlareAppleCore

struct NotificationScreen: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @StateObject private var presenter: KotlinPresenter<AllNotificationPresenterState> = .init(presenter: AllNotificationPresenter())
    @State private var selectedAccountStableKey: String?
    @State private var selectedFilter: NotificationFilter?
    @State private var filterSegmentsHeight: CGFloat = 0
    /// 顶部「按账号未读横条 + 筛选分段」整块高度，用于补偿列表顶部 inset。
    @State private var stripHeight: CGFloat = 0
    @State private var isAtTop = true
    @State private var isTabRefreshInFlight = false

    private var notificationItems: [NotificationAccountItem] {
        presenter.state.notifications
    }

    /// 有未读的账号：把底栏铃铛那个「N」拆到具体账号上。
    private var unreadAccounts: [NotificationAccountItem] {
        notificationItems.filter { $0.badge > 0 }
    }

    private var totalUnreadCount: Int {
        unreadAccounts.reduce(0) { $0 + Int($1.badge) }
    }

    private var supportedFilters: [NotificationFilter] {
        switch onEnum(of: presenter.state.supportedNotificationFilters) {
        case .success(let data):
            data.data.cast(NotificationFilter.self)
        case .loading, .error:
            []
        }
    }

    private var presenterSelectedAccountStableKey: String? {
        presenter.state.selectedAccountKey.map { key in
            "\(key.host):\(key.id)"
        }
    }

    private var presenterSelectedFilterStableKey: String? {
        presenter.state.selectedFilter?.stableKey
    }

    private var notificationItemsSignature: String {
        notificationItems.map(\.stableKey).joined(separator: "|")
    }

    private var supportedFiltersSignature: String {
        supportedFilters.map(\.stableKey).joined(separator: "|")
    }

    private var isSyncingAccountSelection: Bool {
        selectedAccountStableKey != presenterSelectedAccountStableKey
    }

    private var timelineKey: String {
        [
            "notifications",
            presenterSelectedAccountStableKey ?? "none",
            presenterSelectedFilterStableKey ?? "none",
        ].joined(separator: "::")
    }

    private var filterSegments: some View {
        NotificationFilterSegments(
            allTypes: supportedFilters,
            selected: $selectedFilter
        )
        .padding(.horizontal)
        .background {
            GeometryReader { proxy in
                Color.clear
                    .onAppear {
                        filterSegmentsHeight = proxy.size.height
                    }
                    .backportOnChange(of: proxy.size.height) { height in
                        filterSegmentsHeight = height
                    }
            }
        }
    }

    /// 「未读按账号」横条：底栏铃铛的 N 拆成 @账号 · N，点一下切到该账号。
    /// 纯横向滚动 + 小头像，不轮询、不整屏重绘，6S 可承受。
    @ViewBuilder
    private var unreadAccountStrip: some View {
        if totalUnreadCount > 0 {
            VStack(alignment: .leading, spacing: 4) {
                Text("未读 \(totalUnreadCount) · 按账号")
                    .font(.caption2)
                    .flareSecondaryText()
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(unreadAccounts, id: \.stableKey) { item in
                            Button {
                                selectedAccountStableKey = item.stableKey
                            } label: {
                                HStack(spacing: 5) {
                                    AvatarView(data: item.profile.avatar)
                                        .frame(width: 18, height: 18)
                                    Text(item.profile.handle.display)
                                        .font(.caption2)
                                        .lineLimit(1)
                                    Text("\(item.badge)")
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1)
                                        .background(
                                            Capsule().fill(Color.accentColor)
                                        )
                                }
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(
                                    Capsule().fill(Color.secondary.opacity(0.12))
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .padding(.horizontal)
            .background {
                GeometryReader { proxy in
                    Color.clear
                        .onAppear { stripHeight = proxy.size.height }
                        .backportOnChange(of: proxy.size.height) { height in
                            stripHeight = height
                        }
                }
            }
        }
    }

    /// 顶部整块高度：由「分段高度 + (有未读时)横条高度」确定性计算，不再依赖对整块 header
    /// 的动态测量——整块 header 在未读清零收缩时 onChange 不一定触发，旧的大高度残留在
    /// topContentInset 里，就会在标题行下留一块空白（用户截图 6fb3da48）。
    private var computedHeaderHeight: CGFloat {
        filterSegmentsHeight + (totalUnreadCount > 0 ? stripHeight + 6 : 0)
    }

    /// 顶部整块：未读按账号横条 + 筛选分段。
    private var notificationHeader: some View {
        VStack(spacing: 6) {
            unreadAccountStrip
            filterSegments
        }
    }

    var body: some View {
        UITimelinePagingView(
            data: presenter.state.timeline,
            detailStatusKey: nil,
            key: timelineKey,
            topContentInset: horizontalSizeClass == .compact && !isSyncingAccountSelection ? computedHeaderHeight + 8 : 0,
            onIsAtTopChanged: { isAtTop = $0 }
        )
            .id(timelineKey)
            .refreshable {
                try? await presenter.state.refreshSuspend()
            }
            .onReceive(NotificationCenter.default.publisher(for: .tabDoubleTapped)) { notification in
                guard notification.object as? String == HomeTabsPresenterStateHomeTabs.notifications.name.lowercased(),
                      case .success(let timeline) = onEnum(of: presenter.state.timeline),
                      isAtTop, !isTabRefreshInFlight, !timeline.isRefreshing else { return }
                isTabRefreshInFlight = true
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                Task {
                    defer { isTabRefreshInFlight = false }
                    try? await presenter.state.refreshSuspend()
                }
            }
            .detectScrolling()
            .if(!notificationItems.isEmpty && horizontalSizeClass == .compact && !isSyncingAccountSelection) { view in
                view
                    .safeAreaInset(edge: .top) {
                        notificationHeader
                    }
            }
            .toolbar {
            // iOS 15 的 ToolbarContentBuilder 没有 buildIf，条件搬进 ToolbarItem 内部
            ToolbarItem {
                if notificationItems.count > 1 {
                    NotificationAccountsMenu(
                        items: notificationItems,
                        selectedStableKey: $selectedAccountStableKey
                    )
                }
            }
            ToolbarItem {
                if notificationItems.count > 1, horizontalSizeClass == .regular, !isSyncingAccountSelection {
                    filterSegments
                }
            }
            }
            .onAppear {
                syncSelectedAccountFromPresenter()
                syncSelectedFilterFromPresenter()
            }
            .backportOnChange(of: presenterSelectedAccountStableKey) { _ in
                syncSelectedAccountFromPresenter()
                syncSelectedFilterFromPresenter()
            }
            .backportOnChange(of: notificationItemsSignature) { _ in
                syncSelectedAccountFromPresenter()
            }
            .backportOnChange(of: selectedAccountStableKey) { _ in
                syncSelectedAccountToPresenter()
            }
            .backportOnChange(of: presenterSelectedFilterStableKey) { _ in
                syncSelectedFilterFromPresenter()
            }
            .backportOnChange(of: supportedFiltersSignature) { _ in
                syncSelectedFilterFromPresenter()
            }
            .backportOnChange(of: selectedFilter?.stableKey) { _ in
                syncSelectedFilterToPresenter()
            }
    }

    private func syncSelectedAccountFromPresenter() {
        if selectedAccountStableKey != presenterSelectedAccountStableKey {
            selectedAccountStableKey = presenterSelectedAccountStableKey
        }
    }

    private func syncSelectedAccountToPresenter() {
        guard
            let selectedAccountStableKey,
            selectedAccountStableKey != presenterSelectedAccountStableKey,
            let profile = notificationItems.first(where: { $0.stableKey == selectedAccountStableKey })?.profile
        else {
            return
        }
        presenter.state.setAccount(profile: profile)
    }

    private func syncSelectedFilterFromPresenter() {
        let resolvedFilter: NotificationFilter?
        if supportedFilters.isEmpty {
            resolvedFilter = presenter.state.selectedFilter
        } else if let presenterFilter = presenter.state.selectedFilter {
            resolvedFilter =
                supportedFilters.first(where: { $0.stableKey == presenterFilter.stableKey }) ??
                supportedFilters.first
        } else {
            resolvedFilter = supportedFilters.first
        }

        if selectedFilter?.stableKey != resolvedFilter?.stableKey {
            selectedFilter = resolvedFilter
        }
    }

    private func syncSelectedFilterToPresenter() {
        guard
            let selectedFilter,
            selectedFilter.stableKey != presenterSelectedFilterStableKey
        else {
            return
        }
        presenter.state.setFilter(filter: selectedFilter)
    }
}

struct NotificationFilterSegments: View {
    let allTypes: [NotificationFilter]
    @Binding var selected: NotificationFilter?

    private var resolvedSelection: NotificationFilter {
        if let selected = selected,
           let matchingFilter = allTypes.first(where: { $0.stableKey == selected.stableKey }) {
            return matchingFilter
        }
        return allTypes.first ?? .all
    }

    var body: some View {
        if allTypes.count > 1 {
            Picker("notification_type_title", selection: Binding<NotificationFilter>(
                get: { resolvedSelection },
                set: { value in selected = value }
            )) {
                ForEach(allTypes, id: \.self) { type in
                    switch type {
                    case .all:
                        Text("notification_type_all").tag(type)
                    case .comment:
                        Text("comment").tag(type)
                    case .like:
                        Text("like").tag(type)
                    case .mention:
                        Text("notification_type_mentions").tag(type)
                    }
                }
            }
            .pickerStyle(.segmented)
        }
    }
}

struct NotificationAccountsMenu: View {
    let items: [NotificationAccountItem]
    @Binding var selectedStableKey: String?

    private var unreadItems: [NotificationAccountItem] {
        items.filter { $0.badge > 0 }
    }

    private var totalUnreadCount: Int {
        unreadItems.reduce(0) { partialResult, item in
            partialResult + Int(item.badge)
        }
    }

    private var selectedItem: NotificationAccountItem? {
        items.first(where: { $0.stableKey == selectedStableKey })
    }

    private func unreadText(for count: Int) -> String? {
        guard count > 0 else {
            return nil
        }
        return "\(count) unread"
    }

    var body: some View {
        if !items.isEmpty {
            Menu {
                ForEach(items, id: \.stableKey) { item in
                    Toggle(isOn: Binding(
                        get: { selectedStableKey == item.stableKey },
                        set: { isSelected in
                            if isSelected {
                                selectedStableKey = item.stableKey
                            }
                        }
                    )) {
                        Label {
                            Text(item.profile.handle.display)
                        } icon: {
                            AvatarView(data: item.profile.avatar)
                        }
                        if let unreadText = unreadText(for: Int(item.badge)) {
                            Text(unreadText)
                        }
                    }
                }
            } label: {
                if let selectedItem {
                    let selectedAccount = selectedItem.profile
                    HStack(spacing: 8) {
                        AvatarView(data: selectedAccount.avatar)
                            .frame(width: 24, height: 24)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(selectedAccount.handle.display)
                                .lineLimit(1)
                            if let unreadText = unreadText(for: totalUnreadCount) {
                                Text(unreadText)
                                    .font(.caption2)
                                    .flareSecondaryText()
                                    .lineLimit(1)
                            }
                        }
                        Image(fontAwesome: .chevronDown)
                            .font(.footnote)
                            .flareSecondaryText()
                            .scaledToFit()
                            .frame(width: 8, height: 8)
                            .padding(8)
                            .background(
                                Circle()
                                    .fill(Color.secondary.opacity(0.2))
                            )
                            .scaleEffect(0.66)
                    }
                } else {
                    Text("home_tab_notifications_title")
                }
            }
        }
    }
}

private extension NotificationFilter {
    var stableKey: String {
        switch self {
        case .all:
            "all"
        case .comment:
            "comment"
        case .like:
            "like"
        case .mention:
            "mention"
        }
    }
}
