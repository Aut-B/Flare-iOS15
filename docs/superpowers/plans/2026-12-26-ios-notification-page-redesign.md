# iOS Notification Page Redesign Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Redesign Flare's iOS `NotificationScreen` and its notification-specific UIKit components (`UserListUIView`, `StatusTopMessageUIView`, `ListEmptyUIView`) to match native iOS 17–27 Liquid Glass and iPhone Duo conventions.

**Architecture:** Replace the homemade toolbar account menu, missing navigation title, and floating `.safeAreaInset` + `GeometryReader` segmented picker with a native inline navigation title + `ToolbarTitleMenu` (with iOS 26+ subtitle and iOS 27.1+ Duo `toolbarVerticalEdge` circular avatar menu fallback) plus an inline `FlareTabBarStyle` filter bar hosted as a `UITimelineCollectionView` top accessory. Drive filter/account transitions smoothly via `contentKey` with scroll-to-top reset (eliminating `.id(timelineKey)` teardowns), add opt-in semantic tinting for notification action icons, refactor `UserListUIView` into a compact tappable avatar strip + soft nested post preview, and render filter-specific native empty states via `UIContentUnavailableView`.

**Tech Stack:** Swift 6.3 (`MainActor` default isolation), SwiftUI, UIKit (`UICollectionView`, `UIContentUnavailableView`), XcodeGen (`appleApp/project.yml`), XCTest (`iOSTests`, `TimelineControllerTests`), String Catalog (`Localizable.xcstrings`), KotlinSharedUI (`AllNotificationPresenter`, `UiTimelineV2`, `NotificationFilter`, `UiIcon`).

**Spec:** [docs/superpowers/specs/2026-12-26-ios-notification-page-redesign-design.md](file:///Users/tlaster/.gemini/antigravity/worktrees/Flare/optimize_ios_notification_page/docs/superpowers/specs/2026-12-26-ios-notification-page-redesign-design.md)

## Global Constraints

- Deployment target: iOS 17.0+, compiled with iOS 27.3 SDK, Swift 6.3 (`SWIFT_DEFAULT_ACTOR_ISOLATION: MainActor`). Guard iOS 26 / 27.0 / 27.1 APIs with `@available` / `#available`.
- Do NOT modify Kotlin presenters (`AllNotificationPresenter`), Kotlin models (`UiTimelineV2`), or macOS/Android/Desktop/Web screens.
- Never place a horizontal `SegmentedPicker` or custom multi-line `HStack` in `.toolbar`; never hide type filters when `!canSwitchAccount`; never use `.safeAreaInset(edge: .top)` + `GeometryReader` `topContentInset` for the notification filter strip.
- Preserve backwards compatibility for regular timelines (`TimelineScreen`, `ProfileScreen`, `StatusDetailScreen`, `DiscoverScreen`): defaults for `retainsScrollPositionOnContentSwitch` (`true`), `emptyState` (`.default`), and `usesSemanticMessageIconTint` (`false`) must leave all non-notification screens unchanged.
- Support `TimelineDisplayMode.card` and `.plain`, single-column and multi-column, Light/Dark, Increased Contrast, Dynamic Type, Reduce Motion, RTL, and VoiceOver.
- Add all new user-facing copy (`en`, `zh-Hans`, `zh-Hant`) to `appleApp/Shared/FlareAppleResource/Resources/Localizable.xcstrings` and register any new unit-tested pure Swift files in `appleApp/project.yml` (`iOSTests` target), regenerating `appleApp/Flare.xcodeproj` via `xcodegen generate`.

## Review Focus

- Single-account user on Regular width / Duo unfolded with multiple filters (`canSwitchAccount == false`, `supportedFilters.count > 1`): filter strip must remain visible and header must show the `"Notifications"` title without an account menu (pinned in Task 1).
- Selected account has `0` unread while another account has unread notifications (`selectedBadge == 0, otherAccountsUnread > 0`): subtitle must report other-account unread rather than misattributing it to the selected account, and Duo's vertical avatar button must show the unread indicator dot (pinned in Task 1).
- Switching between two empty filters (e.g. `.mention` → `.like`) and switching away from a scrolled-down list (`effectiveContentOffsetY > 0`): `UITimelineCollectionViewController` must immediately reconfigure the `emptyID` cell with the new `TimelineEmptyState` and reset scroll offset to `0` when `retainsScrollPositionOnContentSwitch == false`, while preserving scroll offset when `true` (pinned in Task 2).
- Regular timeline top messages (`usesSemanticMessageIconTint == false`) vs notification top messages (`usesSemanticMessageIconTint == true`): regular timelines must keep monochrome secondary tint, while notifications apply semantic system colors and fall back to default tint for neutral icons like `.pin` / `.notification` (pinned in Task 3).
- `UserListUIView` edge inputs: single user (borderless row), multiple users with unnamed localized message (Bluesky actor summary shown), multiple users with named or raw message (VVO/XQT — actor summary suppressed to avoid duplication), 0 users, and 20+ users — all must produce finite positive layout heights and survive reuse/pool cleanup without stale subviews (pinned in Task 1 & Task 4).

---

### Task 1: Notification Presentation Models & Localization

**Files:**
- Create: `appleApp/ios/Common/NotificationPresentation.swift`
- Modify: `appleApp/Shared/FlareAppleResource/Resources/Localizable.xcstrings`
- Modify: `appleApp/project.yml` (add `ios/Common/NotificationPresentation.swift` to `iOSTests` sources)
- Test: `appleApp/iosTests/NotificationPresentationTests.swift`

**Interfaces:**
- Consumes: `Foundation` (keep pure Swift without `KotlinSharedUI` imports so `iOSTests` tests run with zero Kotlin runtime host coupling, plus small convenience adapters in `NotificationScreen.swift` / `UserListUIView.swift` that bridge `NotificationAccountItem`, `NotificationFilter`, and `UiTimelineV2.UserList`).
- Produces:
  - `nonisolated enum NotificationFilterKind: String, Hashable, CaseIterable, Sendable { case all, mention, comment, like }`
  - `nonisolated struct NotificationAccountSummary: Equatable, Sendable { let stableKey: String; let displayHandle: String; let unreadCount: Int }`
  - `nonisolated enum NotificationHeaderSubtitle: Equatable, Sendable { case none; case notificationsLabel; case unreadCount(Int); case notificationsWithUnread(Int); case notificationsWithOtherAccountsUnread(Int) }`
  - `nonisolated enum NotificationAccountChromeMode: Equatable, Sendable { case none; case compactTitleMenu; case regularTitleMenu; case verticalToolbarAvatarMenu(showsOtherAccountsUnreadDot: Bool) }`
  - `nonisolated struct NotificationHeaderPresentation: Equatable, Sendable` with `init(accounts: [NotificationAccountSummary], selectedStableKey: String?, canSwitchAccount: Bool, isRegularWidth: Bool, hasVerticalToolbar: Bool)` exposing:
    - `let titleHandle: String?` (`nil` means use localized `"home_tab_notifications_title"`)
    - `let subtitle: NotificationHeaderSubtitle`
    - `let accountChromeMode: NotificationAccountChromeMode`
    - `let selectedAccountUnreadCount: Int`
    - `let otherAccountsUnreadCount: Int`
  - `nonisolated enum NotificationFilterBarPolicy` with `static func shouldShow(accountCount: Int, supportedFilterCount: Int) -> Bool` (`accountCount > 0 && supportedFilterCount > 1`).
  - `nonisolated struct NotificationEmptyStateDescriptor: Equatable, Sendable { let systemImage: String; let titleKey: String; let subtitleKey: String }` with `static func resolve(hasAccounts: Bool, filter: NotificationFilterKind?) -> NotificationEmptyStateDescriptor`.
  - `nonisolated enum NotificationActorSummary` with:
    - `static func shouldDisplayActorSummary(userCount: Int, messageHasUser: Bool, messageIsRaw: Bool) -> Bool` (`userCount > 1 && !messageHasUser && !messageIsRaw`)
    - `static func formatNames(_ names: [String], andOthersFormat: (String, Int) -> String) -> String?` (filters empty/whitespace names; 1 name → `"Alice"`; 2 names → `"Alice, Bob"`; ≥ 3 names → `andOthersFormat("Alice, Bob", count - 2)`).
  - Localization keys added to `appleApp/Shared/FlareAppleResource/Resources/Localizable.xcstrings` (`en`, `zh-Hans`, `zh-Hant`):
    - `notification_unread_count` (`"%lld unread"` / `"%lld 条未读"` / `"%lld 則未讀"`)
    - `notification_subtitle_with_unread` (`"Notifications · %lld unread"` / `"通知 · %lld 条未读"` / `"通知 · %lld 則未讀"`)
    - `notification_subtitle_other_unread` (`"Notifications · %lld in other accounts"` / `"通知 · 其他账号 %lld 条未读"` / `"通知 · 其他帳號 %lld 則未讀"`)
    - `notification_actor_summary_others` (`"%@ and %lld others"` / `"%@ 及其他 %lld 人"` / `"%@ 及其他 %lld 人"`, always receiving `(leadingNames, othersCount)` where `othersCount = count - 2`)
    - `notification_empty_no_accounts_title`, `notification_empty_no_accounts_subtitle`
    - `notification_empty_all_title`, `notification_empty_all_subtitle`
    - `notification_empty_mention_title`, `notification_empty_mention_subtitle`
    - `notification_empty_comment_title`, `notification_empty_comment_subtitle`
    - `notification_empty_like_title`, `notification_empty_like_subtitle`

- [ ] **Step 1: Register `NotificationPresentation.swift` in `appleApp/project.yml` and write failing unit tests in `appleApp/iosTests/NotificationPresentationTests.swift`**

Add `ios/Common/NotificationPresentation.swift` under `targets.iOSTests.sources` in `appleApp/project.yml`, then write `appleApp/iosTests/NotificationPresentationTests.swift` covering:
- `testSingleAccountHeaderShowsDefaultTitleAndUnreadSubtitleWithoutAccountMenu`:
  - `accounts: [Account(a, "@alice", 3)], selected: a, canSwitchAccount: false, isRegularWidth: true, hasVerticalToolbar: false` → `titleHandle == nil`, `subtitle == .unreadCount(3)`, `accountChromeMode == .none`.
  - Same with `unreadCount: 0` → `subtitle == .none`.
- `testMultiAccountHeaderPrefersSelectedUnreadAndSeparatesOtherAccountUnread`:
  - `accounts: [a("@alice", 0), b("@bob", 5)], selected: a, canSwitchAccount: true, isRegularWidth: false, hasVerticalToolbar: false` → `titleHandle == "@alice"`, `selectedAccountUnreadCount == 0`, `otherAccountsUnreadCount == 5`, `subtitle == .notificationsWithOtherAccountsUnread(5)`, `accountChromeMode == .compactTitleMenu`.
  - When `selected` has `badge == 2` and `other` has `5` → `subtitle == .notificationsWithUnread(2)`.
  - When all badges are `0` → `subtitle == .notificationsLabel`.
- `testMultiAccountHeaderAdaptsToRegularWidthAndDuoVerticalToolbar`:
  - `isRegularWidth: true, hasVerticalToolbar: false` → `accountChromeMode == .regularTitleMenu`.
  - `isRegularWidth: false, hasVerticalToolbar: true, otherUnread: 4` → `accountChromeMode == .verticalToolbarAvatarMenu(showsOtherAccountsUnreadDot: true)`.
  - `isRegularWidth: true, hasVerticalToolbar: true, otherUnread: 0` → `accountChromeMode == .verticalToolbarAvatarMenu(showsOtherAccountsUnreadDot: false)`.
- `testFilterBarPolicyStaysVisibleForSingleAccountWithMultipleFilters`:
  - `NotificationFilterBarPolicy.shouldShow(accountCount: 1, supportedFilterCount: 4) == true` (pins single-account regression).
  - `shouldShow(accountCount: 1, supportedFilterCount: 1) == false`, `shouldShow(accountCount: 0, supportedFilterCount: 4) == false`.
- `testEmptyStateDescriptorsCoverNoAccountsAndEveryFilter`:
  - `hasAccounts: false` → `systemImage == "bell.slash"`, `titleKey == "notification_empty_no_accounts_title"`.
  - `.all` / `nil` → `"bell.slash"` / `"notification_empty_all_title"`.
  - `.mention` → `"at"` / `"notification_empty_mention_title"`.
  - `.comment` → `"bubble.left.and.bubble.right"` / `"notification_empty_comment_title"`.
  - `.like` → `"heart"` / `"notification_empty_like_title"`.
- `testActorSummarySuppressesDuplicationAndFormatsGroups`:
  - `shouldDisplayActorSummary(userCount: 3, messageHasUser: false, messageIsRaw: false) == true` (Bluesky).
  - `shouldDisplayActorSummary(userCount: 3, messageHasUser: true, messageIsRaw: false) == false` (VVO).
  - `shouldDisplayActorSummary(userCount: 3, messageHasUser: false, messageIsRaw: true) == false` (XQT).
  - `shouldDisplayActorSummary(userCount: 1, messageHasUser: false, messageIsRaw: false) == false` and `userCount: 0` → `false`.
  - `formatNames(["Alice", "Bob", "Carol", "Dave"])` formats leading `"Alice, Bob"` with `othersCount == 2`; whitespace-only names are skipped; empty input returns `nil`.

- [ ] **Step 2: Generate Xcode project and run tests to verify failure**

Run:
```bash
cd appleApp && xcodegen generate && xcodebuild test -project Flare.xcodeproj -scheme iOS -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:iOSTests/NotificationPresentationTests
```
Expected: FAIL (missing `NotificationPresentation.swift` symbols).

- [ ] **Step 3: Implement `appleApp/ios/Common/NotificationPresentation.swift` and add localization strings to `Localizable.xcstrings`**

Implement all types defined in **Interfaces** cleanly in `appleApp/ios/Common/NotificationPresentation.swift` (all `nonisolated` / `Sendable` so `iOSTests` with `SWIFT_DEFAULT_ACTOR_ISOLATION: nonisolated` compiles cleanly alongside `iOS` with `MainActor`).
Add the 14 localization entries (`en`, `zh-Hans`, `zh-Hant`) to `appleApp/Shared/FlareAppleResource/Resources/Localizable.xcstrings` using a small python script or targeted edit so JSON remains valid and properly formatted.

- [ ] **Step 4: Run unit tests to verify they pass**

Run:
```bash
cd appleApp && xcodegen generate && xcodebuild test -project Flare.xcodeproj -scheme iOS -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:iOSTests/NotificationPresentationTests
```
Expected: PASS (all `NotificationPresentationTests` pass).

- [ ] **Step 5: Commit**

```bash
git add appleApp/project.yml appleApp/ios/Common/NotificationPresentation.swift appleApp/iosTests/NotificationPresentationTests.swift appleApp/Shared/FlareAppleResource/Resources/Localizable.xcstrings
git commit -m "feat(ios): add notification presentation policies and localized strings"
```

---

### Task 2: Contextual Empty State (`ListEmptyUIView`) & Smooth Scroll-to-Top Content Switching (`CollectionViewTimeline` / `TimelinePagingView`)

**Files:**
- Modify: `appleApp/ios/UI/Component/ListEmptyUIView.swift`
- Modify: `appleApp/ios/UI/Component/CollectionViewTimeline.swift`
- Modify: `appleApp/ios/UI/Component/TimelinePagingView.swift`
- Create: `appleApp/iosControllerTests/NotificationUIKitTests.swift`

**Interfaces:**
- Consumes: `UIKit` (`UIContentUnavailableView`, `UIContentUnavailableConfiguration`).
- Produces:
  - `struct TimelineEmptyState: Equatable, Sendable { let systemImage: String; let title: String; let subtitle: String?; static let \`default\`: Self }` in `ListEmptyUIView.swift`.
  - `ListEmptyUIView.init(state: TimelineEmptyState = .default)` and `func configure(state: TimelineEmptyState)` (renders native `UIContentUnavailableView` with `UIContentUnavailableConfiguration.empty()` configured with SF Symbol image, title, and optional secondary text; preserves centered layout inside `CenteredCellContentView`).
  - `UITimelineCollectionViewController`:
    - `var emptyState: TimelineEmptyState = .default` (when changed while `content.state == .empty`, inserts `Self.emptyID` into `pendingReconfigureIDs` and calls `scheduleSubmission()`, and `configureHostedCell` applies `emptyState` to `ListEmptyUIView`).
    - `var retainsScrollPositionOnContentSwitch: Bool = true` (when `switchedContent == true` in `applyPendingInput()` and `!retainsScrollPositionOnContentSwitch`, sets `offsetY = 0`, `minimumVerticalScrollDistance = 0`, `pendingEffectiveContentOffsetYAfterSnapshot = 0`, calls `collectionView.resetReadingPosition()` and `resetInitialRefreshIndicatorSuppression()`, so the list resets cleanly to the top without tearing down the controller; when `true`, preserves existing behavior).
    - `update(data:columnCount:headerState:leadingPosts:contentKey:)` only captures `retainedOffset = max(effectiveContentOffsetY, 0)` when `retainsScrollPositionOnContentSwitch` is `true` (passes `0` when `false`).
  - `UITimelineCollectionView` & `UITimelinePagingView`:
    - Add optional defaulted parameters: `contentKey: AnyHashable? = nil` (to `UITimelinePagingView`; already on `UITimelineCollectionView`), `retainsScrollPositionOnContentSwitch: Bool = true`, `emptyState: TimelineEmptyState = .default`, and `usesSemanticMessageIconTint: Bool = false` (forwarded to `StatusUIKitAppearance` in Task 3 — or add `usesSemanticMessageIconTint` in Task 3 so Task 2 stays cleanly scoped!). Keep `usesSemanticMessageIconTint` in Task 3 so each task owns its own interface end-to-end.

- [ ] **Step 1: Write failing controller tests in `appleApp/iosControllerTests/NotificationUIKitTests.swift`**

Write tests in `NotificationUIKitTests`:
- `testListEmptyUIViewRendersCustomStateAndUpdatesConfiguration`: instantiates `ListEmptyUIView(state: TimelineEmptyState(systemImage: "at", title: "No mentions yet", subtitle: "Mentions appear here"))`, asserts `UIContentUnavailableView` is embedded with matching `text` and `secondaryText`, and calling `configure(state:)` updates them.
- `testContentSwitchWithRetainsScrollPositionFalseResetsOffsetToTop`: hosts a `UITimelineCollectionViewController` in a window (`390x844`), loads enough items to scroll down to `effectiveContentOffsetY >= 120`, sets `retainsScrollPositionOnContentSwitch = false`, submits a second `TimelineContent` with a new `contentKey`, drains the main runloop/snapshot, and asserts `controller.effectiveContentOffsetY <= 1` (at top). Also verifies a companion assertion with `retainsScrollPositionOnContentSwitch = true` retains `effectiveContentOffsetY > 50` (existing `StatusDetailScreen` contract).
- `testUpdatingEmptyStateReconfiguresVisibleEmptyCell`: loads `.empty` content with `emptyState = .mention`, drains snapshot, switches `emptyState` to `.like` with a new `contentKey`, drains snapshot, and asserts the visible `ListEmptyUIView` reflects the updated title.

- [ ] **Step 2: Run controller tests to verify failure**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:TimelineControllerTests/NotificationUIKitTests
```
Expected: FAIL (missing `TimelineEmptyState`, `retainsScrollPositionOnContentSwitch`, `emptyState`).

- [ ] **Step 3: Implement `TimelineEmptyState` in `ListEmptyUIView.swift` and wire `emptyState` / `retainsScrollPositionOnContentSwitch` / `contentKey` in `CollectionViewTimeline.swift` and `TimelinePagingView.swift`**

- In `ListEmptyUIView.swift`: define `TimelineEmptyState` (`Equatable, Sendable`) with `.default` (`systemImage: "questionmark.text.page"`, `title: String(localized: "list_empty_title")`, `subtitle: nil`). Host a `UIContentUnavailableView(configuration:)` pinned to edges, updated by `configure(state:)`.
- In `CollectionViewTimeline.swift`:
  - Add `emptyState: TimelineEmptyState = .default` and `retainsScrollPositionOnContentSwitch: Bool = true` to `UITimelineCollectionView` and `UITimelineCollectionViewController`.
  - In `UITimelineCollectionViewController.emptyState.didSet`: if `oldValue != emptyState && isViewLoaded && content.state == .empty`, add `Self.emptyID` to `pendingReconfigureIDs` and call `scheduleSubmission()`.
  - In `configureHostedCell` for `Self.emptyID`: pass `ListEmptyUIView(state: emptyState)` (or reuse a stored `emptyView` updated via `configure(state: emptyState)`).
  - In `update(data:...)` and `applyPendingInput()`: honor `retainsScrollPositionOnContentSwitch` so `false` resets `offsetY = 0` and clears `minimumVerticalScrollDistance = 0`.
  - Also ensure `submit(_ input:columns:)` checks `switchedContent` / `retainsScrollPositionOnContentSwitch` consistently for tests.
- In `TimelinePagingView.swift`: accept defaulted `contentKey: AnyHashable? = nil`, `retainsScrollPositionOnContentSwitch: Bool = true`, `emptyState: TimelineEmptyState = .default`, and forward them to `UITimelineCollectionView` (and avoid resetting SwiftUI view `.id(...)` unnecessarily when `contentKey != nil` — keep `.id("\(accountID):\(key)")` driven by a stable screen `key` like `"notifications"` while `contentKey` changes per account/filter!).

- [ ] **Step 4: Run controller tests to verify they pass**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:TimelineControllerTests/NotificationUIKitTests
```
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add appleApp/ios/UI/Component/ListEmptyUIView.swift appleApp/ios/UI/Component/CollectionViewTimeline.swift appleApp/ios/UI/Component/TimelinePagingView.swift appleApp/iosControllerTests/NotificationUIKitTests.swift
git commit -m "feat(ios): support native contextual empty states and scroll-resetting contentKey switches"
```

---

### Task 3: Semantic Notification Icon Tinting (`StatusTopMessageUIView`)

**Files:**
- Modify: `appleApp/ios/UI/Component/UIKitAppearance.swift`
- Modify: `appleApp/ios/UI/Component/Status/StatusTopMessageUIView.swift`
- Modify: `appleApp/ios/UI/Component/Status/TimelineUIView.swift`
- Modify: `appleApp/ios/UI/Component/CollectionViewTimeline.swift`
- Modify: `appleApp/ios/UI/Component/TimelinePagingView.swift`
- Test: `appleApp/iosControllerTests/NotificationUIKitTests.swift`

**Interfaces:**
- Consumes: `UiIcon` (`KotlinSharedUI`).
- Produces:
  - `extension UiIcon { var notificationSemanticTintColor: UIColor? }` in `StatusTopMessageUIView.swift`:
    - `.like`, `.heart` → `.systemPink`
    - `.favourite` → `.systemOrange`
    - `.retweet` → `.systemGreen`
    - `.reply`, `.comment`, `.mention`, `.chatMessage` → `.systemBlue`
    - `.follow` → `.systemIndigo`
    - `.quote` → `.systemTeal`
    - `.poll` → `.systemPurple`
    - default → `nil`
  - `StatusUIKitAppearance.usesSemanticMessageIconTint: Bool` (default `false`, included in `StatusUIKitAppearance.==`).
  - `TimelineUIKitAppearance.init(..., usesSemanticMessageIconTint: Bool = false)` forwarding to `StatusUIKitAppearance`.
  - `UITimelineCollectionView` & `UITimelinePagingView`: `usesSemanticMessageIconTint: Bool = false`.
  - `StatusTopMessageUIView.configure(message:topMessageOnly:postTextContentSizeCategory:isAbovePost:usesSemanticIconTint: Bool = false)` and exposed `internal var iconTintColorForTesting: UIColor? { iconView.tintColor }` (or inspectable `iconView`).

- [ ] **Step 1: Add failing semantic tint tests to `appleApp/iosControllerTests/NotificationUIKitTests.swift`**

Add tests:
- `testNotificationSemanticIconTintMappingCoversActionIconsAndNeutralFallback`: asserts `UiIcon.like.notificationSemanticTintColor == .systemPink`, `.heart == .systemPink`, `.favourite == .systemOrange`, `.retweet == .systemGreen`, `.reply == .systemBlue`, `.comment == .systemBlue`, `.mention == .systemBlue`, `.chatMessage == .systemBlue`, `.follow == .systemIndigo`, `.quote == .systemTeal`, `.poll == .systemPurple`, and `.pin == nil`, `.notification == nil`.
- `testStatusTopMessageAppliesSemanticTintOnlyWhenEnabled`: configures `StatusTopMessageUIView` with a `.like` message with `usesSemanticIconTint: false` → asserts icon tint stays default monochrome (`.flarePostSecondaryLabel` / `.secondaryLabel`); reconfigures with `usesSemanticIconTint: true` → asserts icon tint is `.systemPink`; reconfigures with `.pin` and `usesSemanticIconTint: true` → asserts fallback to default monochrome tint.
- `testStatusUIKitAppearanceEqualityIncludesSemanticTintFlag`: asserts `StatusUIKitAppearance(..., usesSemanticMessageIconTint: false) != StatusUIKitAppearance(..., usesSemanticMessageIconTint: true)`.

- [ ] **Step 2: Run tests to verify failure**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:TimelineControllerTests/NotificationUIKitTests
```
Expected: FAIL (missing `notificationSemanticTintColor` / `usesSemanticMessageIconTint`).

- [ ] **Step 3: Implement semantic tinting and appearance plumbing**

- Add `usesSemanticMessageIconTint: Bool = false` to `StatusUIKitAppearance` (and `==`) and `TimelineUIKitAppearance` in `UIKitAppearance.swift`.
- Add `UiIcon.notificationSemanticTintColor` and `usesSemanticIconTint: Bool = false` parameter in `StatusTopMessageUIView.swift`.
- Pass `usesSemanticIconTint: appearance.usesSemanticMessageIconTint` from `TimelineUIView.configureMessage(...)`.
- Forward `usesSemanticMessageIconTint: Bool = false` through `UITimelinePagingView` → `UITimelineCollectionView` → `TimelineUIKitAppearance`.

- [ ] **Step 4: Run controller tests to verify they pass**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:TimelineControllerTests/NotificationUIKitTests
```
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add appleApp/ios/UI/Component/UIKitAppearance.swift appleApp/ios/UI/Component/Status/StatusTopMessageUIView.swift appleApp/ios/UI/Component/Status/TimelineUIView.swift appleApp/ios/UI/Component/CollectionViewTimeline.swift appleApp/ios/UI/Component/TimelinePagingView.swift appleApp/iosControllerTests/NotificationUIKitTests.swift
git commit -m "feat(ios): add opt-in semantic tint colors for notification message icons"
```

---

### Task 4: Lightweight Native Grouped Notification View (`UserListUIView`)

**Files:**
- Modify: `appleApp/ios/UI/Component/Status/UserListUIView.swift`
- Test: `appleApp/iosControllerTests/NotificationUIKitTests.swift`

**Interfaces:**
- Consumes: `NotificationActorSummary` (Task 1), `AvatarUIView`, `UserCompatUIView`, `StatusUIKitView`, `StatusQuoteLayout`, `AvatarScaleRole`.
- Produces: Redesigned `UserListUIView` (preserving its exact public API: `onOpenURL`, `appearance`, `configure(data:)`, `prepareForFitting(width:)`, `timelineHeight(for:)`, `prepareForPoolRemoval()`, `performLightweightPoolCleanup()`, `performDeferredPoolCleanup()`):
  - `users.count == 1`: renders borderless `UserCompatUIView` (tappable to open user profile).
  - `users.count > 1`: renders horizontal scrollable avatar strip (`AvatarUIView` buttons, 32pt base scaled monotonically via `AvatarScaleRole.standard` or `min(32, ...)` respecting `appearance.preferredContentSizeCategory` and `appearance.avatarShape`, `8pt` spacing, each tappable with user's `accessibilityLabel`), plus a single-line bold `.subheadline` actor summary `UILabel` ONLY when `NotificationActorSummary.shouldDisplayActorSummary(...)` is `true` (uses localized `notification_actor_summary_others`).
  - `users.isEmpty`: hides user strip cleanly and collapses height to `0` (or embedded post height if present).
  - `data.post != nil`: renders `quoteContainer` with `backgroundColor = .tertiarySystemFill`, `layer.cornerRadius = StatusQuoteLayout.cornerRadius`, `layer.cornerCurve = .continuous`, hairline border `1.0 / UIScreen.main.scale` in `UIColor.separator.withAlphaComponent(0.25)` (dynamically updated on trait changes via `registerForTraitChanges`), containing `StatusUIKitView(isQuote: true, forceHideActions: true)`.
  - No `280pt` `UserChipView` bordered cards remain.

- [ ] **Step 1: Add failing `UserListUIView` layout & behavior tests to `appleApp/iosControllerTests/NotificationUIKitTests.swift`**

Add tests:
- `testUserListUIViewSingleUserRendersCompactBorderlessRow`: configures with 1 user and no post; asserts finite positive `timelineHeight(for: 350)` smaller than an old bordered 280pt chip + borders, and asserts single-user row is visible while multi-user avatar strip & actor summary label are hidden.
- `testUserListUIViewMultiUserShowsAvatarStripAndNonDuplicatingSummary`:
  - Case A (Bluesky: 4 users, `message.user == nil`, `message.type == Localized(.like)`): asserts 4 avatar views visible, actor summary label visible and non-empty, `timelineHeight(for: 350)` is finite and `> 0`.
  - Case B (XQT: 4 users, `message.user == nil`, `message.type == Raw("Alice and 3 others liked")`): asserts 4 avatar views visible and actor summary label is hidden (no duplication).
  - Case C (20 users + embedded post): asserts `timelineHeight(for: 350)` is finite and `> 0`, quote container uses `.tertiarySystemFill` and continuous corner curve, and `prepareForPoolRemoval()` resets active avatar views and quote view cleanly.
- `testUserListUIViewEmptyUsersWithNoPostReturnsZeroHeightSafely`: configures with `users = []`, `post = nil` → asserts `timelineHeight(for: 350) == 0` with no crash.

- [ ] **Step 2: Run tests to verify failure**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:TimelineControllerTests/NotificationUIKitTests
```
Expected: FAIL (existing `UserListUIView` uses bordered `UserChipView` and has no actor summary / `.tertiarySystemFill`).

- [ ] **Step 3: Refactor `appleApp/ios/UI/Component/Status/UserListUIView.swift`**

Implement the redesigned manual-layout `UserListUIView`:
- Replace `UserChipView` with lightweight `NotificationAvatarButton` (wrapping `AvatarUIView`, `accessibilityTraits = .button`, `accessibilityLabel`, tap handler opening `user.onClicked(...)`).
- Add `singleUserView = UserCompatUIView()` for `users.count == 1`, and `actorSummaryLabel: UILabel` for multi-user Bluesky-style grouped notifications.
- Style `quoteContainer` with `.tertiarySystemFill`, continuous corners, and dynamic hairline separator border (`registerForTraitChanges(UITraitCollection.systemTraitsAffectingColorAppearance)`).
- Ensure `timelineHeight(for:)`, `layoutSubviews()`, `prepareForFitting(width:)`, `prepareForPoolRemoval()`, `performLightweightPoolCleanup()`, and `performDeferredPoolCleanup()` all measure and lay out cleanly without Auto Layout ambiguity.

- [ ] **Step 4: Run controller tests to verify they pass**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:TimelineControllerTests/NotificationUIKitTests
```
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add appleApp/ios/UI/Component/Status/UserListUIView.swift appleApp/iosControllerTests/NotificationUIKitTests.swift
git commit -m "feat(ios): redesign grouped notification UserListUIView with compact avatars and soft quote surface"
```

---

### Task 5: Rewrite `NotificationScreen` with Native Navigation, Duo Vertical Toolbar Adaptation & Inline Filter Bar

**Files:**
- Modify: `appleApp/ios/UI/Screen/NotificationScreen.swift`
- Verify: `appleApp/iosTests/NotificationPresentationTests.swift`, `appleApp/iosControllerTests/NotificationUIKitTests.swift`, full `iOS` build & simulator check

**Interfaces:**
- Consumes:
  - `NotificationPresentation.swift` (Task 1): `NotificationFilterKind`, `NotificationAccountSummary`, `NotificationHeaderPresentation`, `NotificationFilterBarPolicy`, `NotificationEmptyStateDescriptor`.
  - `UITimelinePagingView` (Tasks 2 & 3): `contentKey`, `retainsScrollPositionOnContentSwitch: false`, `emptyState`, `usesSemanticMessageIconTint: true`, `accessoryItems`.
  - `TimelineHostedAccessoryView`, `FlareTabBarStyle`, `FlarePillTabMetrics`, `FlarePillTabIndicator`, `ScrollMinimizingNavigationBar`, `Backport.navigationSubtitle`.
- Produces: Redesigned `NotificationScreen`:
  - Removes `@State selectedAccountStableKey`, `isSyncingAccountSelection`, `filterSegmentsHeight`, `.safeAreaInset(edge: .top)`, `.id(timelineKey)`, `NotificationFilterSegments`, and `NotificationAccountsMenu`.
  - Directly reads `presenter.state.selectedAccountKey` and calls `presenter.state.setAccount(profile:)` (zero account-switch filter flicker!).
  - Computes `NotificationHeaderPresentation` (handling iOS 27.1+ `@Environment(\.toolbarVerticalEdge)` in a dedicated `@available(iOS 27.1, *)` `ToolbarContent` wrapper, matching `ProfileScreen.swift` & `MangaDetailScreen.swift`):
    - Always sets `.navigationTitle(...)`, `.navigationBarTitleDisplayMode(.inline)`, and `.modifier(ScrollMinimizingNavigationBar())`.
    - Applies `.backport.navigationSubtitle(...)` for single-account unread and regular-width multi-account subtitle; in `compact` multi-account on iOS 26+, pairs `ToolbarItem(placement: .title)` (`AvatarView` 20×20 + `handle.display`) + `ToolbarItem(placement: .subtitle)` + `ToolbarTitleMenu` (or falls back per spec priority if simulator testing shows title/subtitle attachment conflict!).
    - In Duo vertical toolbar (`toolbarVerticalEdge != nil`): omits custom `.title` / `ToolbarTitleMenu` and places a compact `28×28` circular `AvatarView` `Menu` button in `ToolbarItem(placement: .primaryAction)` with an `8pt` accent unread dot when `otherAccountsUnreadCount > 0`.
    - Account menu items use `Toggle(isOn:)` with handle title, vector platform icon (`Image(fontAwesome: item.profile.platformIcon.fontAwesomeIcon)`), and localized unread subtitle (`notification_unread_count`) when `item.badge > 0`.
  - Inline `NotificationFilterBar` hosted in `@State private var filterAccessoryView = TimelineHostedAccessoryView()` whenever `NotificationFilterBarPolicy.shouldShow(...)` is `true`:
    - Uses `GeometryReader` width (or `TimelineColumnPolicy.adaptive.columnCount(for:)`) + `timelineDisplayMode` to pick `FlareTabBarStyle` (`.pill` for card or multi-column, `.underline` for plain single-column).
    - Smooth capsule indicator (`matchedGeometryEffect`, honoring `accessibilityReduceMotion`), `>= 44×44` hit targets, localized filter titles, `.accessibilityAddTraits(isSelected ? .isSelected : [])`.
  - Passes `contentKey: timelineKey`, `retainsScrollPositionOnContentSwitch: false`, `usesSemanticMessageIconTint: true`, and filter-aware `TimelineEmptyState` into `UITimelinePagingView`.
  - Retains pull-to-refresh (`.refreshable`) and double-tap on Notifications tab to refresh when at top (`.onReceive(.tabDoubleTapped)`).

- [ ] **Step 1: Implement redesigned `NotificationScreen.swift`**

Rewrite `appleApp/ios/UI/Screen/NotificationScreen.swift` implementing the exact architecture above:
- Include private `@available(iOS 27.1, *) struct NotificationDuoAwareToolbar: ToolbarContent` reading `@Environment(\.toolbarVerticalEdge)` plus an `< iOS 27.1` toolbar helper sharing `NotificationAccountMenuItems`.
- Include `private struct NotificationFilterBar: View` implementing both `.pill` (matching `ProfileTabBar` / `StatusDetailControls`) and `.underline` styles with `reduceMotion` support.
- Update `filterAccessoryView.update(...)` with a clean equatable cache key containing `[supportedFilters, selectedFilter, isMultipleColumn, timelineDisplayMode, colorScheme, colorSchemeContrast, dynamicTypeSize, locale, layoutDirection]` so UIKit doesn't needlessly invalidate accessory heights on unrelated state updates.

- [ ] **Step 2: Build iOS app and run all notification unit + controller tests**

Run:
```bash
xcodebuild build -project appleApp/Flare.xcodeproj -scheme iOS -destination 'platform=iOS Simulator,name=iPhone 17 Pro'
xcodebuild test -project appleApp/Flare.xcodeproj -scheme iOS -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:iOSTests/NotificationPresentationTests
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:TimelineControllerTests/NotificationUIKitTests
```
Expected: Zero compiler errors/warnings in touched files; all tests PASS.

- [ ] **Step 3: Run regression tests across related timeline suites (`iOSTests` & existing `TimelineControllerTests`)**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme iOS -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:iOSTests
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -only-testing:TimelineControllerTests/DynamicTypeAndAvatarScalingTests -only-testing:TimelineControllerTests/FlareTextColorIntegrationTests -only-testing:TimelineControllerTests/RichTextClippingTests
```
Expected: All existing suites PASS with zero regressions.

- [ ] **Step 4: Verify iOS 26/27 compact & regular toolbar attachment in simulator**

Inspect runtime behavior (or add a quick UIKit/SwiftUI hosting verification test in `NotificationUIKitTests` verifying `NotificationScreen` toolbar & `NotificationFilterBar` rendering under both `.compact` and `.regular` size classes) to confirm:
- In `compact`: `ToolbarItem(placement: .title)` + `ToolbarItem(placement: .subtitle)` + `ToolbarTitleMenu` coexist cleanly (otherwise apply the spec's documented fallback to plain `.navigationTitle` + `.backport.navigationSubtitle` + `ToolbarTitleMenu`).
- In `regular`: `ToolbarTitleMenu` attaches cleanly to the leading title without crowding `TabView(.sidebarAdaptable)` (otherwise apply the spec's documented `.topBarLeading` `Menu` fallback).

- [ ] **Step 5: Commit**

```bash
git add appleApp/ios/UI/Screen/NotificationScreen.swift appleApp/iosControllerTests/NotificationUIKitTests.swift
git commit -m "feat(ios): redesign NotificationScreen with native navigation, Duo adaptation, and inline filter bar"
```
