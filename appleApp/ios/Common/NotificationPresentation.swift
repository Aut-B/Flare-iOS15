import Foundation

nonisolated enum NotificationFilterKind: String, Hashable, CaseIterable, Sendable {
    case all
    case mention
    case comment
    case like
}

nonisolated struct NotificationAccountSummary: Equatable, Sendable {
    let stableKey: String
    let displayHandle: String
    let unreadCount: Int
}

nonisolated enum NotificationHeaderSubtitle: Equatable, Sendable {
    case none
    case notificationsLabel
    case unreadCount(Int)
    case notificationsWithUnread(Int)
    case notificationsWithOtherAccountsUnread(Int)
}

nonisolated enum NotificationAccountChromeMode: Equatable, Sendable {
    case none
    case compactTitleMenu
    case regularTitleMenu
    case verticalToolbarAvatarMenu(showsOtherAccountsUnreadDot: Bool)
}

nonisolated struct NotificationHeaderPresentation: Equatable, Sendable {
    let titleHandle: String?
    let subtitle: NotificationHeaderSubtitle
    let accountChromeMode: NotificationAccountChromeMode
    let selectedAccountUnreadCount: Int
    let otherAccountsUnreadCount: Int

    init(
        accounts: [NotificationAccountSummary],
        selectedStableKey: String?,
        canSwitchAccount: Bool,
        isRegularWidth: Bool,
        hasVerticalToolbar: Bool
    ) {
        let selectedAccount = accounts.first { $0.stableKey == selectedStableKey }
        let selectedUnread = max(selectedAccount?.unreadCount ?? 0, 0)
        let otherUnread = accounts.reduce(0) { partialResult, account in
            guard account.stableKey != selectedAccount?.stableKey else {
                return partialResult
            }
            return partialResult + max(account.unreadCount, 0)
        }

        self.selectedAccountUnreadCount = selectedUnread
        self.otherAccountsUnreadCount = otherUnread

        if canSwitchAccount, let selectedAccount {
            self.titleHandle = selectedAccount.displayHandle
            if selectedUnread > 0 {
                self.subtitle = .notificationsWithUnread(selectedUnread)
            } else if otherUnread > 0 {
                self.subtitle = .notificationsWithOtherAccountsUnread(otherUnread)
            } else {
                self.subtitle = .notificationsLabel
            }

            if hasVerticalToolbar {
                self.accountChromeMode = .verticalToolbarAvatarMenu(
                    showsOtherAccountsUnreadDot: otherUnread > 0
                )
            } else if isRegularWidth {
                self.accountChromeMode = .regularTitleMenu
            } else {
                self.accountChromeMode = .compactTitleMenu
            }
        } else {
            self.titleHandle = nil
            self.subtitle = selectedUnread > 0 ? .unreadCount(selectedUnread) : .none
            self.accountChromeMode = .none
        }
    }
}

nonisolated enum NotificationFilterBarPolicy {
    static func shouldShow(accountCount: Int, supportedFilterCount: Int) -> Bool {
        accountCount > 0 && supportedFilterCount > 1
    }
}

nonisolated struct NotificationEmptyStateDescriptor: Equatable, Sendable {
    let systemImage: String
    let titleKey: String
    let subtitleKey: String

    static func resolve(
        hasAccounts: Bool,
        filter: NotificationFilterKind?
    ) -> NotificationEmptyStateDescriptor {
        guard hasAccounts else {
            return NotificationEmptyStateDescriptor(
                systemImage: "bell.slash",
                titleKey: "notification_empty_no_accounts_title",
                subtitleKey: "notification_empty_no_accounts_subtitle"
            )
        }

        switch filter ?? .all {
        case .all:
            return NotificationEmptyStateDescriptor(
                systemImage: "bell.slash",
                titleKey: "notification_empty_all_title",
                subtitleKey: "notification_empty_all_subtitle"
            )
        case .mention:
            return NotificationEmptyStateDescriptor(
                systemImage: "at",
                titleKey: "notification_empty_mention_title",
                subtitleKey: "notification_empty_mention_subtitle"
            )
        case .comment:
            return NotificationEmptyStateDescriptor(
                systemImage: "bubble.left.and.bubble.right",
                titleKey: "notification_empty_comment_title",
                subtitleKey: "notification_empty_comment_subtitle"
            )
        case .like:
            return NotificationEmptyStateDescriptor(
                systemImage: "heart",
                titleKey: "notification_empty_like_title",
                subtitleKey: "notification_empty_like_subtitle"
            )
        }
    }
}

nonisolated enum NotificationActorSummary {
    static func shouldDisplayActorSummary(
        userCount: Int,
        messageHasUser: Bool,
        messageIsRaw: Bool
    ) -> Bool {
        userCount > 1 && !messageHasUser && !messageIsRaw
    }

    static func formatNames(
        _ names: [String],
        andOthersFormat: (String, Int) -> String
    ) -> String? {
        let cleaned = names
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
        guard !cleaned.isEmpty else {
            return nil
        }
        if cleaned.count == 1 {
            return cleaned[0]
        }
        let leading = "\(cleaned[0]), \(cleaned[1])"
        if cleaned.count == 2 {
            return leading
        }
        return andOthersFormat(leading, cleaned.count - 2)
    }
}
