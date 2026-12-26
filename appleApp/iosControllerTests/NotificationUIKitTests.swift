import XCTest
import UIKit
import Combine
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
            XCTAssertNotNil(navItem.titleMenuProvider, "Expected ToolbarTitleMenu to attach in \(label)")
            if #available(iOS 26.0, *) {
                if sizeClass == .compact {
                    XCTAssertNotNil(navItem.titleView, "Expected custom compact title view with avatar")
                    XCTAssertNotNil(navItem.subtitleView, "Expected compact ToolbarItem(.subtitle) view")
                } else {
                    XCTAssertNotNil(navItem.subtitle, "Expected native regular navigationSubtitle")
                    XCTAssertFalse(navItem.subtitle?.isEmpty ?? true)
                }
            }
        }
    }

    func testNotificationNavigationChromePreservesChildIdentityAcrossUnreadAndSizeClassFlips() async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
        let alice = makeProfile(id: "1", name: "Alice", handle: "alice")
        let bob = makeProfile(id: "2", name: "Bob", handle: "bob")

        final class Counter { var makeCount = 0 }
        let counter = Counter()

        struct IdentitySentinel: UIViewControllerRepresentable {
            let counter: Counter
            func makeUIViewController(context: Context) -> UIViewController {
                counter.makeCount += 1
                return UIViewController()
            }
            func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
        }

        final class Model: ObservableObject {
            @Published var unreadCount: Int32 = 0
            @Published var canSwitch = false
            @Published var sizeClass: UserInterfaceSizeClass = .compact
        }

        struct Harness: View {
            @ObservedObject var model: Model
            let alice: UiProfile
            let bob: UiProfile
            let counter: Counter

            var body: some View {
                let items: [NotificationAccountItem] = model.canSwitch
                    ? [
                        NotificationAccountItem(stableKey: "a:1", profile: alice, badge: model.unreadCount),
                        NotificationAccountItem(stableKey: "b:2", profile: bob, badge: 1),
                    ]
                    : [NotificationAccountItem(stableKey: "a:1", profile: alice, badge: model.unreadCount)]
                let summaries = items.map {
                    NotificationAccountSummary(stableKey: $0.stableKey, displayHandle: $0.profile.handle.display, unreadCount: Int($0.badge))
                }
                let header = NotificationHeaderPresentation(
                    accounts: summaries,
                    selectedStableKey: items[0].stableKey,
                    canSwitchAccount: model.canSwitch,
                    isRegularWidth: model.sizeClass == .regular,
                    hasVerticalToolbar: false
                )
                NavigationStack {
                    IdentitySentinel(counter: counter)
                        .modifier(
                            NotificationNavigationChrome(
                                horizontalHeader: header,
                                accounts: items,
                                selectedAccount: items[0],
                                selectedStableKey: items[0].stableKey,
                                isRegularWidth: model.sizeClass == .regular,
                                canSwitchAccount: model.canSwitch,
                                accountSummaries: summaries,
                                onSelectAccount: { _ in }
                            )
                        )
                }
                .environment(\.horizontalSizeClass, model.sizeClass)
            }
        }

        let model = Model()
        let host = UIHostingController(rootView: Harness(model: model, alice: alice, bob: bob, counter: counter))
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(x: 0, y: 0, width: 390, height: 844)
        window.rootViewController = host
        window.makeKeyAndVisible()
        defer {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        func pump() async {
            for _ in 0..<10 {
                host.view.layoutIfNeeded()
                try? await Task.sleep(for: .milliseconds(10))
            }
        }

        await pump()
        XCTAssertEqual(counter.makeCount, 1)

        // Single-account unread 0 -> 3 -> 0 must not recreate child UIViewController.
        model.unreadCount = 3
        await pump()
        XCTAssertEqual(counter.makeCount, 1, "Flipping single-account unread 0 -> 3 recreated child controller")

        model.unreadCount = 0
        await pump()
        XCTAssertEqual(counter.makeCount, 1, "Flipping single-account unread 3 -> 0 recreated child controller")

        // Multi-account compact <-> regular flip must not recreate child UIViewController.
        model.canSwitch = true
        model.unreadCount = 2
        await pump()
        XCTAssertEqual(counter.makeCount, 1, "Switching to multi-account recreated child controller")

        model.sizeClass = .regular
        await pump()
        XCTAssertEqual(counter.makeCount, 1, "Unfolding compact -> regular recreated child controller")

        model.sizeClass = .compact
        await pump()
        XCTAssertEqual(counter.makeCount, 1, "Folding regular -> compact recreated child controller")
    }

    func testUserListUIViewResetsAvatarScrollOffsetOnReuseAndAlignsRTLOverflow() throws {
        let manyUsers = (0..<20).map { makeProfile(id: "m\($0)", name: "User \($0)", handle: "user\($0)") }
        let fewUsers = (0..<3).map { makeProfile(id: "f\($0)", name: "Few \($0)", handle: "few\($0)") }
        let message = makeMessage(icon: .like, messageId: .like, user: nil)

        let view = UserListUIView()
        view.configure(data: makeUserList(message: message, users: manyUsers, post: nil, itemKey: "ul-many"))
        let manyHeight = try XCTUnwrap(view.timelineHeight(for: 300))
        view.frame = CGRect(x: 0, y: 0, width: 300, height: manyHeight)
        view.layoutIfNeeded()

        let scrollView = try XCTUnwrap(descendants(of: view).compactMap { $0 as? UIScrollView }.first)
        scrollView.setContentOffset(CGPoint(x: 220, y: 0), animated: false)
        XCTAssertEqual(scrollView.contentOffset.x, 220, accuracy: 1)

        // Direct reuse for a different overflowing item (15 users) must STILL reset horizontal scroll offset to 0.
        let otherOverflowUsers = (0..<15).map { makeProfile(id: "o\($0)", name: "Other \($0)", handle: "other\($0)") }
        view.configure(data: makeUserList(message: message, users: otherOverflowUsers, post: nil, itemKey: "ul-other-many"))
        let otherHeight = try XCTUnwrap(view.timelineHeight(for: 300))
        view.frame = CGRect(x: 0, y: 0, width: 300, height: otherHeight)
        view.layoutIfNeeded()
        XCTAssertGreaterThan(scrollView.contentSize.width, 300)
        XCTAssertEqual(scrollView.contentOffset.x, 0, accuracy: 1, "Reused overflowing avatar strip kept stale contentOffset.x")

        // Direct reuse for a different item with fewer users must reset horizontal scroll offset to 0.
        scrollView.setContentOffset(CGPoint(x: 140, y: 0), animated: false)
        view.configure(data: makeUserList(message: message, users: fewUsers, post: nil, itemKey: "ul-few"))
        let fewHeight = try XCTUnwrap(view.timelineHeight(for: 300))
        view.frame = CGRect(x: 0, y: 0, width: 300, height: fewHeight)
        view.layoutIfNeeded()
        XCTAssertEqual(scrollView.contentOffset.x, 0, accuracy: 1, "Reused avatar strip kept stale contentOffset.x")

        // RTL overflowing strip must start scrolled to the trailing (right) edge where index 0 sits.
        let rtlView = UserListUIView()
        rtlView.semanticContentAttribute = .forceRightToLeft
        rtlView.configure(data: makeUserList(message: message, users: manyUsers, post: nil, itemKey: "ul-rtl"))
        let rtlHeight = try XCTUnwrap(rtlView.timelineHeight(for: 300))
        rtlView.frame = CGRect(x: 0, y: 0, width: 300, height: rtlHeight)
        rtlView.layoutIfNeeded()
        let rtlScroll = try XCTUnwrap(descendants(of: rtlView).compactMap { $0 as? UIScrollView }.first)
        XCTAssertGreaterThan(rtlScroll.contentSize.width, 300)
        XCTAssertEqual(rtlScroll.contentOffset.x, rtlScroll.contentSize.width - 300, accuracy: 1, "RTL overflowing strip should start at actor 0 on the right")
    }

    func testUserListUIViewThreeUsersUsesSingularOtherGrammar() throws {
        let englishBundlePath = try XCTUnwrap(Bundle.main.path(forResource: "en", ofType: "lproj"))
        let englishBundle = try XCTUnwrap(Bundle(path: englishBundlePath))
        let singularFormat = englishBundle.localizedString(
            forKey: "notification_actor_summary_one_other",
            value: nil,
            table: nil
        )
        let pluralFormat = englishBundle.localizedString(
            forKey: "notification_actor_summary_others",
            value: nil,
            table: nil
        )
        let singularRendered = String(format: singularFormat, "Alice, Bob")
        let pluralRendered = String(format: pluralFormat, "Alice, Bob", Int64(2))

        XCTAssertEqual(singularRendered, "Alice, Bob and 1 other")
        XCTAssertEqual(pluralRendered, "Alice, Bob and 2 others")

        let users = ["Alice", "Bob", "Carol"].enumerated().map { idx, name in
            makeProfile(id: "g\(idx)", name: name, handle: name.lowercased())
        }
        let view = UserListUIView()
        view.configure(data: makeUserList(message: makeMessage(icon: .like, messageId: .like, user: nil), users: users, post: nil))
        let summary = try XCTUnwrap(view.actorSummaryTextForTesting)
        XCTAssertFalse(summary.contains("1 others"), "Unexpected ungrammatical plural in: \(summary)")
        XCTAssertTrue(summary.contains("1"))
    }

    func testEmptyStateCellExpandsBeyond240AtAccessibilityDynamicType() async throws {
        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        controller.emptyState = TimelineEmptyState(
            systemImage: "bell.slash",
            title: "No Notification Accounts",
            subtitle: "Sign in to an account that supports notifications to see activity here."
        )
        controller.appearance = TimelineUIKitAppearance(
            timeline: TimelineAppearance.companion.Default,
            preferredContentSizeCategory: .accessibilityExtraExtraExtraLarge
        )
        controller.loadViewIfNeeded()
        controller.traitOverrides.preferredContentSizeCategory = .accessibilityExtraExtraExtraLarge
        controller.view.frame = CGRect(x: 0, y: 0, width: 320, height: 800)
        let collection = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        collection.contentInsetAdjustmentBehavior = .never

        var empty = TimelineContent()
        empty.state = .empty
        empty.key = "notifications::empty-a11y"
        controller.submit(empty, columns: 1)
        await settle(controller: controller, collection: collection)

        let emptyCell = try XCTUnwrap(collection.visibleCells.first)
        XCTAssertGreaterThan(emptyCell.frame.height, 240, "Empty state cell must expand beyond fixed 240pt at Accessibility Dynamic Type")
    }

    func testUserListUIViewAvatarStripProvides44ptVerticalHitTarget() throws {
        let users = ["Alice", "Bob", "Carol", "Dave"].enumerated().map { idx, name in
            makeProfile(id: "h\(idx)", name: name, handle: name.lowercased())
        }
        let view = UserListUIView()
        view.configure(data: makeUserList(message: makeMessage(icon: .like, messageId: .like, user: nil), users: users, post: nil))
        let height = try XCTUnwrap(view.timelineHeight(for: 350))
        view.frame = CGRect(x: 0, y: 0, width: 350, height: height)
        view.layoutIfNeeded()

        let buttons = descendants(of: view).compactMap { $0 as? UIControl }.filter { !$0.isHidden }
        XCTAssertEqual(buttons.count, 4)
        for button in buttons {
            XCTAssertGreaterThanOrEqual(button.frame.height, 44, "Avatar button vertical hit target must be >= 44pt")
        }
    }

    func testContentSwitchResetToTopPreservesActiveRefreshOnNewContent() async throws {
        let controller = UITimelineCollectionViewController(detailStatusKey: nil)
        controller.retainsScrollPositionOnContentSwitch = false
        controller.loadViewIfNeeded()
        controller.view.frame = CGRect(x: 0, y: 0, width: 390, height: 600)
        let collection = try XCTUnwrap(controller.view.subviews.compactMap { $0 as? TimelineCollectionView }.first)
        collection.contentInsetAdjustmentBehavior = .never

        var first = TimelineContent()
        first.state = .loaded
        first.key = "notifications::a::all"
        first.items = (0..<25).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        controller.submit(first, columns: 1)
        await settle(controller: controller, collection: collection)

        collection.setContentOffset(CGPoint(x: 0, y: 300), animated: false)
        collection.layoutIfNeeded()
        XCTAssertGreaterThanOrEqual(controller.effectiveContentOffsetY, 120)

        var refreshingSecond = TimelineContent()
        refreshingSecond.state = .loaded
        refreshingSecond.isRefreshing = true
        refreshingSecond.key = "notifications::b::all"
        refreshingSecond.items = (200..<225).map { .post(makeTimelineTestRow($0, mediaCount: 0, textRepeatCount: 2)) }
        controller.submit(refreshingSecond, columns: 1)
        await settle(controller: controller, collection: collection)

        XCTAssertLessThanOrEqual(controller.effectiveContentOffsetY, 1)
        XCTAssertTrue(collection.isPresentingRefresh, "Resetting to top on content switch must not cancel the new content's active refresh indicator")
    }

    func testUserListUIViewSingleUserRespectsAvatarShapeAndClearsOnPoolRemoval() throws {
        let user = makeProfile(id: "s1", name: "Alice", handle: "alice")
        let base = TimelineAppearance.companion.Default
        let squareTimeline = TimelineAppearance(
            avatarShape: .square,
            showMedia: base.showMedia,
            showSensitiveContent: base.showSensitiveContent,
            expandContentWarning: base.expandContentWarning,
            expandMediaSize: base.expandMediaSize,
            limitSingleMediaHeight: base.limitSingleMediaHeight,
            mediaLayout: base.mediaLayout,
            limitMediaGridToNine: base.limitMediaGridToNine,
            videoAutoplay: base.videoAutoplay,
            showLinkPreview: base.showLinkPreview,
            compatLinkPreview: base.compatLinkPreview,
            showEmojiReactions: base.showEmojiReactions,
            showNumbers: base.showNumbers,
            postActionStyle: base.postActionStyle,
            postActionLayout: base.postActionLayout,
            postActionFixedWidth: base.postActionFixedWidth,
            fullWidthPost: base.fullWidthPost,
            absoluteTimestamp: base.absoluteTimestamp,
            showPlatformLogo: base.showPlatformLogo,
            timelineDisplayMode: base.timelineDisplayMode,
            galleryContentDisplay: base.galleryContentDisplay,
            aiConfig: base.aiConfig,
            lineLimit: base.lineLimit,
            showTranslateButton: base.showTranslateButton
        )

        let view = UserListUIView()
        view.appearance = StatusUIKitAppearance(timeline: squareTimeline)
        view.configure(data: makeUserList(message: makeMessage(icon: .like, messageId: .like, user: user), users: [user], post: nil))

        let compat = try XCTUnwrap(descendants(of: view).compactMap { $0 as? UserCompatUIView }.first)
        XCTAssertEqual(compat.avatar.avatarShape, .square, "Single-user UserList row must honor appearance.avatarShape")
        XCTAssertNotNil(compat.onTapped)

        view.prepareForPoolRemoval()
        XCTAssertNil(compat.onTapped, "prepareForPoolRemoval must clear singleUserView.onTapped to avoid retaining old profile")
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
        post: UiTimelineV2.Post?,
        itemKey: String = "userlist-item-1"
    ) -> UiTimelineV2.UserList {
        UiTimelineV2.UserList(
            message: message,
            users: users,
            createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_700_000_000_000).toUi(),
            statusKey: MicroBlogKey(id: itemKey, host: "example.social"),
            post: post,
            accountType: AccountType.Guest.shared,
            itemKey: itemKey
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
