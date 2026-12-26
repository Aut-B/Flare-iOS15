import XCTest

final class NotificationPresentationTests: XCTestCase {
    func testAccountsSummarySumsPositiveUnreadCountsAcrossAccounts() {
        let mixed = [
            NotificationAccountSummary(stableKey: "a:1", displayHandle: "@alice", unreadCount: 3),
            NotificationAccountSummary(stableKey: "b:2", displayHandle: "@bob", unreadCount: 0),
            NotificationAccountSummary(stableKey: "c:3", displayHandle: "@carol", unreadCount: 5),
            NotificationAccountSummary(stableKey: "d:4", displayHandle: "@dave", unreadCount: -2),
        ]
        XCTAssertEqual(NotificationAccountsSummary.totalUnreadCount(in: mixed), 8)
        XCTAssertEqual(NotificationAccountsSummary.totalUnreadCount(in: []), 0)
        XCTAssertEqual(
            NotificationAccountsSummary.totalUnreadCount(in: [
                NotificationAccountSummary(stableKey: "a:1", displayHandle: "@alice", unreadCount: 0),
            ]),
            0
        )
    }

    func testFilterBarPolicyStaysVisibleForSingleAccountWithMultipleFilters() {
        XCTAssertTrue(NotificationFilterBarPolicy.shouldShow(accountCount: 1, supportedFilterCount: 4))
        XCTAssertTrue(NotificationFilterBarPolicy.shouldShow(accountCount: 2, supportedFilterCount: 2))
        XCTAssertFalse(NotificationFilterBarPolicy.shouldShow(accountCount: 1, supportedFilterCount: 1))
        XCTAssertFalse(NotificationFilterBarPolicy.shouldShow(accountCount: 1, supportedFilterCount: 0))
        XCTAssertFalse(NotificationFilterBarPolicy.shouldShow(accountCount: 0, supportedFilterCount: 4))
    }

    func testEmptyStateDescriptorsCoverNoAccountsAndEveryFilter() {
        let noAccounts = NotificationEmptyStateDescriptor.resolve(hasAccounts: false, filter: .all)
        XCTAssertEqual(noAccounts.systemImage, "bell.slash")
        XCTAssertEqual(noAccounts.titleKey, "notification_empty_no_accounts_title")
        XCTAssertEqual(noAccounts.subtitleKey, "notification_empty_no_accounts_subtitle")

        let all = NotificationEmptyStateDescriptor.resolve(hasAccounts: true, filter: .all)
        XCTAssertEqual(all.systemImage, "bell.slash")
        XCTAssertEqual(all.titleKey, "notification_empty_all_title")
        XCTAssertEqual(all.subtitleKey, "notification_empty_all_subtitle")

        let nilFilter = NotificationEmptyStateDescriptor.resolve(hasAccounts: true, filter: nil)
        XCTAssertEqual(nilFilter, all)

        let mention = NotificationEmptyStateDescriptor.resolve(hasAccounts: true, filter: .mention)
        XCTAssertEqual(mention.systemImage, "at")
        XCTAssertEqual(mention.titleKey, "notification_empty_mention_title")
        XCTAssertEqual(mention.subtitleKey, "notification_empty_mention_subtitle")

        let comment = NotificationEmptyStateDescriptor.resolve(hasAccounts: true, filter: .comment)
        XCTAssertEqual(comment.systemImage, "bubble.left.and.bubble.right")
        XCTAssertEqual(comment.titleKey, "notification_empty_comment_title")
        XCTAssertEqual(comment.subtitleKey, "notification_empty_comment_subtitle")

        let like = NotificationEmptyStateDescriptor.resolve(hasAccounts: true, filter: .like)
        XCTAssertEqual(like.systemImage, "heart")
        XCTAssertEqual(like.titleKey, "notification_empty_like_title")
        XCTAssertEqual(like.subtitleKey, "notification_empty_like_subtitle")
    }

    func testActorSummarySuppressesDuplicationAndFormatsGroups() {
        XCTAssertTrue(NotificationActorSummary.shouldDisplayActorSummary(userCount: 3, messageHasUser: false, messageIsRaw: false))
        XCTAssertFalse(NotificationActorSummary.shouldDisplayActorSummary(userCount: 3, messageHasUser: true, messageIsRaw: false))
        XCTAssertFalse(NotificationActorSummary.shouldDisplayActorSummary(userCount: 3, messageHasUser: false, messageIsRaw: true))
        XCTAssertFalse(NotificationActorSummary.shouldDisplayActorSummary(userCount: 1, messageHasUser: false, messageIsRaw: false))
        XCTAssertFalse(NotificationActorSummary.shouldDisplayActorSummary(userCount: 0, messageHasUser: false, messageIsRaw: false))

        let formattedFour = NotificationActorSummary.formatNames(
            ["Alice", " ", "Bob", "Carol", "Dave"],
            andOthersFormat: { "\($0) and \($1) others" }
        )
        XCTAssertEqual(formattedFour, "Alice, Bob and 2 others")

        let formattedTwo = NotificationActorSummary.formatNames(
            ["  Alice  ", "Bob"],
            andOthersFormat: { "\($0) and \($1) others" }
        )
        XCTAssertEqual(formattedTwo, "Alice, Bob")

        let formattedOne = NotificationActorSummary.formatNames(
            ["Alice"],
            andOthersFormat: { "\($0) and \($1) others" }
        )
        XCTAssertEqual(formattedOne, "Alice")

        let formattedEmpty = NotificationActorSummary.formatNames(
            [" ", "\n"],
            andOthersFormat: { "\($0) and \($1) others" }
        )
        XCTAssertNil(formattedEmpty)
    }
}
