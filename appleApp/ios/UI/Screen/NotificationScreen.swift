import SwiftUI
import Combine
import UIKit
import FlareAppleUI
import SwiftUIBackports
@preconcurrency import KotlinSharedUI
import FlareAppleCore

struct NotificationScreen: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.tabBarNotificationCenter) private var tabBarNotificationCenter
    @Environment(\.self) private var environment

    @State private var presenter: KotlinPresenter<AllNotificationPresenterState> = .init(
        presenter: AllNotificationPresenter()
    )
    @State private var filterAccessoryView = TimelineHostedAccessoryView()
    @State private var isAtTop = true
    @State private var isTabRefreshInFlight = false

    private var notificationItems: [NotificationAccountItem] {
        presenter.state.notifications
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

    private var selectedAccountItem: NotificationAccountItem? {
        notificationItems.first { $0.stableKey == selectedAccountStableKey }
    }

    private var resolvedSelectedFilter: NotificationFilter? {
        if let current = presenter.state.selectedFilter,
           supportedFilters.contains(where: { $0.filterKind == current.filterKind }) {
            return current
        }
        return supportedFilters.first ?? presenter.state.selectedFilter
    }

    private var accountSummaries: [NotificationAccountSummary] {
        notificationItems.map { item in
            NotificationAccountSummary(
                stableKey: item.stableKey,
                displayHandle: item.profile.handle.display,
                unreadCount: Int(item.badge)
            )
        }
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

    var body: some View {
        let horizontalHeader = NotificationHeaderPresentation(
            accounts: accountSummaries,
            selectedStableKey: selectedAccountStableKey,
            canSwitchAccount: presenter.state.canSwitchAccount,
            isRegularWidth: horizontalSizeClass == .regular,
            hasVerticalToolbar: false
        )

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
        .modifier(
            NotificationNavigationChrome(
                horizontalHeader: horizontalHeader,
                accounts: notificationItems,
                selectedAccount: selectedAccountItem,
                selectedStableKey: selectedAccountStableKey,
                isRegularWidth: horizontalSizeClass == .regular,
                canSwitchAccount: presenter.state.canSwitchAccount,
                accountSummaries: accountSummaries,
                onSelectAccount: { item in
                    presenter.state.setAccount(profile: item.profile)
                }
            )
        )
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
                id: "notification_filter_bar",
                view: filterAccessoryView
            ),
        ]
    }
}

// MARK: - Navigation Chrome

struct NotificationNavigationChrome: ViewModifier {
    let horizontalHeader: NotificationHeaderPresentation
    let accounts: [NotificationAccountItem]
    let selectedAccount: NotificationAccountItem?
    let selectedStableKey: String?
    let isRegularWidth: Bool
    let canSwitchAccount: Bool
    let accountSummaries: [NotificationAccountSummary]
    let onSelectAccount: (NotificationAccountItem) -> Void

    private var navigationTitleText: Text {
        if let titleHandle = horizontalHeader.titleHandle {
            Text(verbatim: titleHandle)
        } else {
            Text("home_tab_notifications_title")
        }
    }

    private var subtitleString: String? {
        horizontalHeader.subtitle.localizedString
    }

    /// In compact multi-account on iOS 26+, `ToolbarItem(placement: .subtitle)` supplies
    /// the subtitle alongside `ToolbarItem(placement: .title)` so a custom `.title` view
    /// does not suppress `.navigationSubtitle(...)`.
    private var appliesNavigationSubtitleModifier: Bool {
        if #available(iOS 26.0, *), horizontalHeader.accountChromeMode == .compactTitleMenu {
            return false
        }
        return subtitleString != nil
    }

    func body(content: Content) -> some View {
        content
            .navigationTitle(navigationTitleText)
            .navigationBarTitleDisplayMode(.inline)
            .if(appliesNavigationSubtitleModifier) { view in
                view.backport.navigationSubtitle(subtitleString ?? "")
            }
            .modifier(ScrollMinimizingNavigationBar())
            .toolbar {
                if #available(iOS 27.1, *) {
                    NotificationDuoAwareToolbar(
                        accounts: accounts,
                        selectedAccount: selectedAccount,
                        selectedStableKey: selectedStableKey,
                        isRegularWidth: isRegularWidth,
                        canSwitchAccount: canSwitchAccount,
                        accountSummaries: accountSummaries,
                        onSelectAccount: onSelectAccount
                    )
                } else {
                    NotificationStandardToolbar(
                        header: horizontalHeader,
                        accounts: accounts,
                        selectedAccount: selectedAccount,
                        selectedStableKey: selectedStableKey,
                        onSelectAccount: onSelectAccount
                    )
                }
            }
    }
}

@available(iOS 27.1, *)
private struct NotificationDuoAwareToolbar: ToolbarContent {
    @Environment(\.toolbarVerticalEdge) private var toolbarVerticalEdge

    let accounts: [NotificationAccountItem]
    let selectedAccount: NotificationAccountItem?
    let selectedStableKey: String?
    let isRegularWidth: Bool
    let canSwitchAccount: Bool
    let accountSummaries: [NotificationAccountSummary]
    let onSelectAccount: (NotificationAccountItem) -> Void

    private var header: NotificationHeaderPresentation {
        NotificationHeaderPresentation(
            accounts: accountSummaries,
            selectedStableKey: selectedStableKey,
            canSwitchAccount: canSwitchAccount,
            isRegularWidth: isRegularWidth,
            hasVerticalToolbar: toolbarVerticalEdge != nil
        )
    }

    var body: some ToolbarContent {
        NotificationStandardToolbar(
            header: header,
            accounts: accounts,
            selectedAccount: selectedAccount,
            selectedStableKey: selectedStableKey,
            onSelectAccount: onSelectAccount
        )
    }
}

private struct NotificationStandardToolbar: ToolbarContent {
    let header: NotificationHeaderPresentation
    let accounts: [NotificationAccountItem]
    let selectedAccount: NotificationAccountItem?
    let selectedStableKey: String?
    let onSelectAccount: (NotificationAccountItem) -> Void

    var body: some ToolbarContent {
        switch header.accountChromeMode {
        case .none:
            ToolbarItemGroup(placement: .primaryAction) {}

        case .compactTitleMenu:
            if let selectedAccount {
                ToolbarItem(placement: .title) {
                    HStack(spacing: 6) {
                        AvatarView(data: selectedAccount.profile.avatar)
                            .frame(width: 20, height: 20)
                        Text(verbatim: selectedAccount.profile.handle.display)
                            .font(.headline)
                            .lineLimit(1)
                    }
                    .accessibilityElement(children: .combine)
                }
                if #available(iOS 26.0, *), let subtitle = header.subtitle.localizedString {
                    ToolbarItem(placement: .subtitle) {
                        Text(verbatim: subtitle)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                ToolbarTitleMenu {
                    NotificationAccountMenuItems(
                        accounts: accounts,
                        selectedStableKey: selectedStableKey,
                        onSelectAccount: onSelectAccount
                    )
                }
            }

        case .regularTitleMenu:
            ToolbarTitleMenu {
                NotificationAccountMenuItems(
                    accounts: accounts,
                    selectedStableKey: selectedStableKey,
                    onSelectAccount: onSelectAccount
                )
            }

        case .verticalToolbarAvatarMenu(let showsOtherAccountsUnreadDot):
            ToolbarItem(placement: .primaryAction) {
                Menu {
                    NotificationAccountMenuItems(
                        accounts: accounts,
                        selectedStableKey: selectedStableKey,
                        onSelectAccount: onSelectAccount
                    )
                } label: {
                    ZStack(alignment: .topTrailing) {
                        if let selectedAccount {
                            AvatarView(data: selectedAccount.profile.avatar)
                                .frame(width: 28, height: 28)
                        } else {
                            Image(systemName: "person.crop.circle")
                        }
                        if showsOtherAccountsUnreadDot {
                            Circle()
                                .fill(Color.accentColor)
                                .frame(width: 8, height: 8)
                                .overlay {
                                    Circle()
                                        .stroke(Color(.systemBackground), lineWidth: 1.5)
                                }
                                .offset(x: 1, y: -1)
                        }
                    }
                }
                .accessibilityLabel(Text(verbatim: verticalMenuAccessibilityLabel))
            }
        }
    }

    private var verticalMenuAccessibilityLabel: String {
        let base = selectedAccount?.profile.handle.display
            ?? FlareAppleUILocalization.string("home_tab_notifications_title")
        if let subtitle = header.subtitle.localizedString {
            return "\(base), \(subtitle)"
        }
        return base
    }
}

private struct NotificationAccountMenuItems: View {
    let accounts: [NotificationAccountItem]
    let selectedStableKey: String?
    let onSelectAccount: (NotificationAccountItem) -> Void

    var body: some View {
        ForEach(accounts, id: \.stableKey) { item in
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
                    menuPlatformIcon(for: item.profile.platformIcon)
                }
                if item.badge > 0 {
                    Text(verbatim: notificationUnreadCountString(Int(item.badge)))
                }
            }
        }
    }

    @ViewBuilder
    private func menuPlatformIcon(for icon: IconType) -> some View {
        switch onEnum(of: icon) {
        case .material(let material):
            Image(fontAwesome: material.icon.fontAwesomeIcon)
        case .mixed(let mixed):
            Image(fontAwesome: mixed.icon.fontAwesomeIcon)
        case .avatar, .url, .favIcon:
            Image(systemName: "person.crop.circle")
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
            ScrollView(.horizontal) {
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
            .scrollIndicators(.hidden)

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

extension NotificationHeaderSubtitle {
    var localizedString: String? {
        switch self {
        case .none:
            return nil
        case .notificationsLabel:
            return FlareAppleUILocalization.string("home_tab_notifications_title")
        case .unreadCount(let count):
            return notificationUnreadCountString(count)
        case .notificationsWithUnread(let count):
            return FlareAppleUILocalization.string(
                "notification_subtitle_with_unread",
                fallback: "Notifications · %lld unread",
                arguments: [Int64(count)]
            )
        case .notificationsWithOtherAccountsUnread(let count):
            return FlareAppleUILocalization.string(
                "notification_subtitle_other_unread",
                fallback: "Notifications · %lld in other accounts",
                arguments: [Int64(count)]
            )
        }
    }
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
