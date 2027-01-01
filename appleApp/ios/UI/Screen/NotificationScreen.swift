import SwiftUI
import Combine
import UIKit
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import FlareAppleCore

struct NotificationScreen: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.tabBarNotificationCenter) private var tabBarNotificationCenter
    @Environment(\.self) private var environment

    @StateObject private var presenter: KotlinPresenter<AllNotificationPresenterState> = .init(
        presenter: AllNotificationPresenter()
    )
    @State private var filterAccessoryView = TimelineHostedAccessoryView()
    @State private var isAtTop = true
    @State private var isTabRefreshInFlight = false

    private var notificationItems: [NotificationAccountItem] {
        presenter.state.notifications
    }

    private var unreadAccounts: [NotificationAccountItem] {
        notificationItems.filter { $0.badge > 0 }
    }

    private var totalUnreadCount: Int {
        unreadAccounts.reduce(0) { $0 + Int($1.badge) }
    }

    private var unreadAccountStripTitle: String {
        let prefix = String(String.UnicodeScalarView([
            UnicodeScalar(0x672A)!, UnicodeScalar(0x8BFB)!,
        ]))
        let suffix = String(String.UnicodeScalarView([
            UnicodeScalar(0x20)!, UnicodeScalar(0x00B7)!, UnicodeScalar(0x20)!,
            UnicodeScalar(0x6309)!, UnicodeScalar(0x8D26)!, UnicodeScalar(0x53F7)!,
        ]))
        return prefix + " " + String(totalUnreadCount) + suffix
    }

    private var supportedFilters: [NotificationFilter] {
        switch onEnum(of: presenter.state.supportedNotificationFilters) {
        case .success(let data):
            data.data.cast(NotificationFilter.self)
        case .loading, .error:
            []
        }
    }

    private var selectedAccountStableKey: String? {
        presenter.state.selectedAccountKey.map { key in
            "\(key.host):\(key.id)"
        }
    }

    private var resolvedSelectedFilter: NotificationFilter? {
        if let current = presenter.state.selectedFilter,
           supportedFilters.contains(where: { $0.filterKind == current.filterKind }) {
            return current
        }
        return supportedFilters.first ?? presenter.state.selectedFilter
    }

    private var contentKey: String {
        [
            "notifications",
            selectedAccountStableKey ?? "none",
            resolvedSelectedFilter?.filterKind.rawValue ?? "none",
        ].joined(separator: "::")
    }

    private var emptyState: TimelineEmptyState {
        let descriptor = NotificationEmptyStateDescriptor.resolve(
            hasAccounts: !notificationItems.isEmpty,
            filter: resolvedSelectedFilter?.filterKind
        )
        return TimelineEmptyState(
            systemImage: descriptor.systemImage,
            title: FlareAppleUILocalization.string(descriptor.titleKey),
            subtitle: FlareAppleUILocalization.string(descriptor.subtitleKey)
        )
    }

    @ViewBuilder
    private var unreadAccountStrip: some View {
        if totalUnreadCount > 0 {
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: unreadAccountStripTitle)
                    .font(.caption2)
                    .flareSecondaryText()
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(unreadAccounts, id: \.stableKey) { item in
                            Button {
                                presenter.state.setAccount(profile: item.profile)
                            } label: {
                                HStack(spacing: 5) {
                                    AvatarView(data: item.profile.avatar)
                                        .frame(width: 18, height: 18)
                                    Text(item.profile.handle.display)
                                        .font(.caption2)
                                        .lineLimit(1)
                                    Text(verbatim: String(item.badge))
                                        .font(.caption2.weight(.semibold))
                                        .foregroundStyle(.white)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1)
                                        .background(Capsule().fill(Color.accentColor))
                                }
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(Capsule().fill(Color.secondary.opacity(0.12)))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .padding(.horizontal)
        }
    }

    var body: some View {
        GeometryReader { proxy in
            let isMultipleColumn = TimelineColumnPolicy.adaptive.columnCount(for: proxy.size.width) > 1
            UITimelinePagingView(
                data: presenter.state.timeline,
                detailStatusKey: nil,
                key: "notifications",
                accessoryItems: filterAccessories(isMultipleColumn: isMultipleColumn),
                contentKey: contentKey,
                retainsScrollPositionOnContentSwitch: false,
                emptyState: emptyState,
                usesSemanticMessageIconTint: true,
                onIsAtTopChanged: { isAtTop = $0 }
            )
        }
        .if(!notificationItems.isEmpty && horizontalSizeClass == .compact) { view in
            view.safeAreaInset(edge: .top) {
                unreadAccountStrip
            }
        }
        .refreshable {
            try? await presenter.state.refreshSuspend()
        }
        .onReceive((tabBarNotificationCenter ?? .default).publisher(for: .tabDoubleTapped)) { notification in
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
        .toolbar {
            ToolbarItem {
                if presenter.state.canSwitchAccount {
                    NotificationAccountsMenu(
                        items: notificationItems,
                        selectedStableKey: selectedAccountStableKey,
                        onSelectAccount: { item in
                            presenter.state.setAccount(profile: item.profile)
                        }
                    )
                }
            }
        }
    }

    private func filterAccessories(isMultipleColumn: Bool) -> [UITimelineCollectionViewAccessoryItem] {
        guard NotificationFilterBarPolicy.shouldShow(
            accountCount: notificationItems.count,
            supportedFilterCount: supportedFilters.count
        ) else {
            return []
        }

        let style: FlareTabBarStyle = (isMultipleColumn || timelineDisplayMode != .plain) ? .pill : .underline
        let filterKinds = supportedFilters.map(\.filterKind)
        let selectedKind = resolvedSelectedFilter?.filterKind ?? filterKinds.first ?? .all
        let cacheKey: [AnyHashable] = [
            filterKinds,
            selectedKind,
            style,
            isMultipleColumn,
            environment.colorScheme,
            environment.colorSchemeContrast,
            environment.dynamicTypeSize,
            environment.locale,
            environment.layoutDirection,
            environment.accessibilityReduceMotion,
        ]
        let filters = supportedFilters

        filterAccessoryView.update(
            AnyView(
                NotificationFilterBar(
                    filters: filterKinds,
                    selected: selectedKind,
                    style: style,
                    isMultipleColumn: isMultipleColumn,
                    onSelect: { [presenter] kind in
                        guard let match = filters.first(where: { $0.filterKind == kind }) else { return }
                        presenter.state.setFilter(filter: match)
                    }
                )
                .environment(\.self, environment)
            ),
            key: cacheKey
        )

        return [
            UITimelineCollectionViewAccessoryItem(
                id: "notification_filters",
                view: filterAccessoryView
            ),
        ]
    }
}

// MARK: - Account Toolbar Menu

struct NotificationAccountsMenu: View {
    let items: [NotificationAccountItem]
    let selectedStableKey: String?
    let onSelectAccount: (NotificationAccountItem) -> Void

    private var accountSummaries: [NotificationAccountSummary] {
        items.map { item in
            NotificationAccountSummary(
                stableKey: item.stableKey,
                displayHandle: item.profile.handle.display,
                unreadCount: Int(item.badge)
            )
        }
    }

    private var totalUnreadCount: Int {
        NotificationAccountsSummary.totalUnreadCount(in: accountSummaries)
    }

    private var selectedItem: NotificationAccountItem? {
        items.first(where: { $0.stableKey == selectedStableKey })
    }

    var body: some View {
        if !items.isEmpty {
            Menu {
                ForEach(items, id: \.stableKey) { item in
                    Toggle(
                        isOn: Binding(
                            get: { selectedStableKey == item.stableKey },
                            set: { isSelected in
                                if isSelected {
                                    onSelectAccount(item)
                                }
                            }
                        )
                    ) {
                        Label {
                            Text(verbatim: item.profile.handle.display)
                        } icon: {
                            AvatarView(data: item.profile.avatar)
                        }
                        if item.badge > 0 {
                            Text(verbatim: notificationUnreadCountString(Int(item.badge)))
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
                            Text(verbatim: selectedAccount.handle.display)
                                .lineLimit(1)
                            if totalUnreadCount > 0 {
                                Text(verbatim: notificationUnreadCountString(totalUnreadCount))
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

// MARK: - Inline Filter Bar

struct NotificationFilterBar: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Namespace private var pillNamespace

    let filters: [NotificationFilterKind]
    let selected: NotificationFilterKind
    let style: FlareTabBarStyle
    let isMultipleColumn: Bool
    let onSelect: (NotificationFilterKind) -> Void

    private var horizontalEdgeInset: CGFloat {
        switch style {
        case .pill:
            return isMultipleColumn
                ? TimelineHorizontalInsets.multiColumnGrid + FlarePillTabMetrics.spacing
                : FlarePillTabMetrics.edgeInset
        case .underline:
            return 8
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: style == .pill ? FlarePillTabMetrics.spacing : 0) {
                    ForEach(filters, id: \.self) { filter in
                        let isSelected = filter == selected
                        Button {
                            guard !isSelected else { return }
                            onSelect(filter)
                        } label: {
                            filterLabel(filter: filter, isSelected: isSelected)
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(isSelected ? .isSelected : [])
                    }
                }
                .padding(.horizontal, horizontalEdgeInset)
                .animation(
                    reduceMotion ? nil : .spring(response: 0.25, dampingFraction: 0.85),
                    value: selected
                )
            }

            if style.showsDivider {
                Divider()
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder
    private func filterLabel(filter: NotificationFilterKind, isSelected: Bool) -> some View {
        let title = Text(filter.localizedTitleKey)
            .font(.subheadline)
            .fontWeight(isSelected ? .semibold : .regular)
            .foregroundStyle(isSelected ? Color.primary : Color.secondary)

        switch style {
        case .pill:
            title
                .flarePillTabLabel()
                .background {
                    if isSelected {
                        FlarePillTabIndicator()
                            .matchedGeometryEffect(id: "notification_filter_pill", in: pillNamespace)
                    }
                }
                .flarePillTabRowItem()

        case .underline:
            title
                .padding(.horizontal, 12)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
                .overlay(alignment: .bottom) {
                    if isSelected {
                        Capsule()
                            .fill(Color.accentColor)
                            .frame(height: 2)
                            .matchedGeometryEffect(id: "notification_filter_underline", in: pillNamespace)
                    }
                }
        }
    }
}

// MARK: - Formatting & Bridges

private func notificationUnreadCountString(_ count: Int) -> String {
    FlareAppleUILocalization.string(
        "notification_unread_count",
        fallback: "%lld unread",
        arguments: [Int64(count)]
    )
}

private extension NotificationFilter {
    var filterKind: NotificationFilterKind {
        switch self {
        case .all:
            return .all
        case .mention:
            return .mention
        case .comment:
            return .comment
        case .like:
            return .like
        }
    }
}

private extension NotificationFilterKind {
    var localizedTitleKey: LocalizedStringKey {
        switch self {
        case .all:
            return "notification_type_all"
        case .comment:
            return "comment"
        case .like:
            return "like"
        case .mention:
            return "notification_type_mentions"
        }
    }
}
