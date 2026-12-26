import XCTest
import UIKit
import SwiftUI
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

    func testUserListUIViewSingleUserRendersCompactBorderlessRow() throws {
        let user = makeProfile(id: "u1", name: "Alice", handle: "alice")
        let message = makeMessage(icon: .like, messageId: .like, user: user)
        let userList = makeUserList(message: message, users: [user], post: nil)

        let view = UserListUIView()
        view.configure(data: userList)
        view.prepareForFitting(width: 350)
        let height = try XCTUnwrap(view.timelineHeight(for: 350))

        XCTAssertTrue(height.isFinite)
        XCTAssertGreaterThan(height, 0)
        XCTAssertTrue(view.isShowingSingleUserRowForTesting)
        XCTAssertEqual(view.activeAvatarCountForTesting, 0)
        XCTAssertNil(view.actorSummaryTextForTesting)
    }

    func testUserListUIViewMultiUserShowsAvatarStripAndNonDuplicatingSummary() throws {
        let users = ["Alice", "Bob", "Carol", "Dave"].enumerated().map { idx, name in
            makeProfile(id: "u\(idx)", name: name, handle: name.lowercased())
        }
        let view = UserListUIView()

        // Case A: Bluesky-style localized message without actor user -> shows compact actor summary.
        let blueskyMessage = makeMessage(icon: .like, messageId: .like, user: nil)
        view.configure(data: makeUserList(message: blueskyMessage, users: users, post: nil))
        view.prepareForFitting(width: 350)
        let blueskyHeight = try XCTUnwrap(view.timelineHeight(for: 350))
        XCTAssertTrue(blueskyHeight.isFinite)
        XCTAssertGreaterThan(blueskyHeight, 0)
        XCTAssertFalse(view.isShowingSingleUserRowForTesting)
        XCTAssertEqual(view.activeAvatarCountForTesting, 4)
        let summary = try XCTUnwrap(view.actorSummaryTextForTesting)
        XCTAssertTrue(summary.contains("Alice"))
        XCTAssertTrue(summary.contains("Bob"))

        // Case B: XQT-style raw message already containing actor sentence -> hides duplicate summary.
        let rawMessage = makeRawMessage(icon: .like, content: "Alice and 3 others liked your post")
        view.configure(data: makeUserList(message: rawMessage, users: users, post: nil))
        view.prepareForFitting(width: 350)
        XCTAssertEqual(view.activeAvatarCountForTesting, 4)
        XCTAssertNil(view.actorSummaryTextForTesting)

        // Case C: 20 users + embedded target post -> soft tertiarySystemFill continuous quote container + clean pool removal.
        let manyUsers = (0..<20).map { makeProfile(id: "m\($0)", name: "User \($0)", handle: "user\($0)") }
        let post = try XCTUnwrap((makeTimelineTestRow(42, mediaCount: 0, textRepeatCount: 1) as? UiTimelineV2.TimelinePostItem)?.post)
        view.configure(data: makeUserList(message: blueskyMessage, users: manyUsers, post: post))
        view.prepareForFitting(width: 350)
        let fullHeight = try XCTUnwrap(view.timelineHeight(for: 350))
        view.frame = CGRect(x: 0, y: 0, width: 350, height: fullHeight)
        view.layoutIfNeeded()

        XCTAssertTrue(fullHeight.isFinite)
        XCTAssertGreaterThan(fullHeight, blueskyHeight)
        XCTAssertEqual(view.activeAvatarCountForTesting, 20)
        XCTAssertEqual(view.quoteContainerBackgroundColorForTesting, .tertiarySystemFill)
        XCTAssertEqual(view.quoteContainerCornerCurveForTesting, .continuous)

        view.prepareForPoolRemoval()
        XCTAssertEqual(view.activeAvatarCountForTesting, 0)
        XCTAssertNil(view.actorSummaryTextForTesting)
    }

    func testUserListUIViewEmptyUsersWithNoPostReturnsZeroHeightSafely() throws {
        let message = makeMessage(icon: .like, messageId: .like, user: nil)
        let view = UserListUIView()
        view.configure(data: makeUserList(message: message, users: [], post: nil))
        view.prepareForFitting(width: 350)
        let height = try XCTUnwrap(view.timelineHeight(for: 350))
        XCTAssertEqual(height, 0)
    }

    func testNotificationFilterBarSizesCleanlyInPillAndUnderlineStyles() {
        for style in [FlareTabBarStyle.pill, .underline] {
            for isMultipleColumn in [false, true] {
                let host = UIHostingController(
                    rootView: NotificationFilterBar(
                        filters: [.all, .mention, .comment, .like],
                        selected: .mention,
                        style: style,
                        isMultipleColumn: isMultipleColumn,
                        onSelect: { _ in }
                    )
                )
                let size = host.sizeThatFits(in: CGSize(width: 390, height: CGFloat.greatestFiniteMagnitude))
                XCTAssertGreaterThanOrEqual(size.height, 44, "style=\(style), multi=\(isMultipleColumn)")
                XCTAssertLessThan(size.height, 100, "style=\(style), multi=\(isMultipleColumn)")
            }
        }
    }

    func testNotificationNavigationChromeAttachesTitleMenuInCompactAndRegular() async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let alice = makeProfile(id: "1", name: "Alice", handle: "alice")
        let bob = makeProfile(id: "2", name: "Bob", handle: "bob")
        let items = [
            NotificationAccountItem(stableKey: "example.social:1", profile: alice, badge: 3),
            NotificationAccountItem(stableKey: "example.social:2", profile: bob, badge: 2),
        ]
        let summaries = items.map {
            NotificationAccountSummary(stableKey: $0.stableKey, displayHandle: $0.profile.handle.display, unreadCount: Int($0.badge))
        }

        for (sizeClass, width, label) in [(UserInterfaceSizeClass.compact, CGFloat(390), "compact"), (.regular, CGFloat(820), "regular")] {
            let header = NotificationHeaderPresentation(
                accounts: summaries,
                selectedStableKey: items[0].stableKey,
                canSwitchAccount: true,
                isRegularWidth: sizeClass == .regular,
                hasVerticalToolbar: false
            )
            let root = NavigationStack {
                Color.clear
                    .modifier(
                        NotificationNavigationChrome(
                            horizontalHeader: header,
                            accounts: items,
                            selectedAccount: items[0],
                            selectedStableKey: items[0].stableKey,
                            isRegularWidth: sizeClass == .regular,
                            canSwitchAccount: true,
                            accountSummaries: summaries,
                            onSelectAccount: { _ in }
                        )
                    )
            }
            .environment(\.horizontalSizeClass, sizeClass)

            let host = UIHostingController(rootView: root)
            if sizeClass == .regular {
                host.traitOverrides.horizontalSizeClass = .regular
            } else {
                host.traitOverrides.horizontalSizeClass = .compact
            }
            let window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: width, height: 844)
            window.rootViewController = host
            window.makeKeyAndVisible()
            defer {
                window.isHidden = true
                window.rootViewController = nil
                previousKeyWindow?.makeKey()
            }

            for _ in 0..<25 {
                host.view.layoutIfNeeded()
                try? await Task.sleep(for: .milliseconds(10))
            }

            let navController = try XCTUnwrap(findNavigationController(from: host), "Missing UINavigationController for \(label)")
            let navItem = try XCTUnwrap(navController.topViewController?.navigationItem)
            let barSubtitleView = navItem.value(forKey: "subtitleView")
            XCTAssertNotNil(navItem.titleMenuProvider, "Expected ToolbarTitleMenu to attach in \(label)")
            if #available(iOS 26.0, *) {
                if sizeClass == .compact {
                    XCTAssertNotNil(navItem.titleView, "Expected custom compact title view with avatar")
                    XCTAssertNotNil(barSubtitleView, "Expected compact ToolbarItem(.subtitle) view")
                } else {
                    let renderedSubtitle = navItem.value(forKey: "subtitle") as? String
                    XCTAssertNotNil(renderedSubtitle, "Expected native regular navigationSubtitle")
                    XCTAssertFalse(renderedSubtitle?.isEmpty ?? true)
                }
            }
        }
    }

    private func findNavigationController(from root: UIViewController) -> UINavigationController? {
        if let nav = root as? UINavigationController {
            return nav
        }
        for child in root.children {
            if let nav = findNavigationController(from: child) {
                return nav
            }
        }
        return nil
    }

    private func makeProfile(id: String, name: String, handle: String) -> UiProfile {
        let style = RenderTextStyle(
            link: nil, bold: false, italic: false, strikethrough: false, monospace: false,
            code: false, underline: false, small: false, time: false, imageLink: nil
        )
        let rich = UiRichText(
            renderRuns: [RenderContent.Text(runs: [RenderRun.Text(text: name, style: style)], block: RenderBlockStyle())],
            isRtl: false, raw: name, innerText: name, imageUrls: []
        )
        return UiProfile(
            key: MicroBlogKey(id: id, host: "example.social"),
            handle: UiHandle(raw: handle, host: "example.social", displayOverride: nil),
            avatar: nil as UiMediaImage?,
            nameInternal: rich,
            platformId: "bluesky",
            platformIcon: IconType.Material(icon: .bluesky),
            clickEvent: ClickEventNoop.shared,
            banner: nil,
            description: nil,
            sourceLanguages: [],
            translationDisplayState: .hidden,
            matrices: UiProfile.Matrices(fansCount: 0, followsCount: 0, statusesCount: 0, platformFansCount: nil),
            mark: [],
            bottomContent: nil,
            pluginId: nil,
            clearedMarks: [],
            url: nil,
            descriptionTranslation: nil,
            translationBar: nil
        )
    }

    private func makeUserList(
        message: UiTimelineV2.Message?,
        users: [UiProfile],
        post: UiTimelineV2.Post?
    ) -> UiTimelineV2.UserList {
        UiTimelineV2.UserList(
            message: message,
            users: users,
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_700_000_000_000).toUi(),
            statusKey: MicroBlogKey(id: "userlist-1", host: "example.social"),
            post: post,
            accountType: AccountType.Guest.shared,
            itemKey: "userlist-item-1"
        )
    }

    private func makeMessage(
        icon: UiIcon,
        messageId: UiTimelineV2.MessageTypeLocalizedMessageId,
        user: UiProfile? = nil
    ) -> UiTimelineV2.Message {
        let key = MicroBlogKey(id: "notif-1", host: "example.social")
        return UiTimelineV2.Message(
            user: user,
            statusKey: key,
            icon: icon,
            type: UiTimelineV2.MessageTypeLocalized(data: messageId, args: []),
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_700_000_000_000).toUi(),
            clickEvent: ClickEventNoop.shared,
            accountType: AccountType.Guest.shared,
            itemKey: "msg-\(icon.name)"
        )
    }

    private func makeRawMessage(icon: UiIcon, content: String) -> UiTimelineV2.Message {
        let key = MicroBlogKey(id: "notif-raw", host: "example.social")
        return UiTimelineV2.Message(
            user: nil,
            statusKey: key,
            icon: icon,
            type: UiTimelineV2.MessageTypeRaw(content: content),
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_700_000_000_000).toUi(),
            clickEvent: ClickEventNoop.shared,
            accountType: AccountType.Guest.shared,
            itemKey: "msg-raw"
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
