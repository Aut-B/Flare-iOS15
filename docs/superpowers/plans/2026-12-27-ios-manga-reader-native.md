# iOS Manga Reader Native Redesign, Instant Tap Turning & Preload/Cache Overhaul Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Redesign the iOS manga reader to Approach A (Apple Books / iOS 26 Liquid Glass HUD, one-handed bottom dock, native adaptive Settings & Inset Grouped Chapter sheets), make tap page turns instant with zero delay/animation, unblock error/boundary button taps from canvas gestures, and deliver flicker-free rolling preloading with frame-0 memory-cache rendering.

**Architecture:** Shared Kotlin (`MangaReaderPresenter.kt`) widens only deferred-page URL resolution (`[-2 ... +6]`) while keeping `resolveSemaphore = Semaphore(3)` and `prefetchMedia` at `[+1 ... +3]` so Android/Desktop (`compose-ui`) and `feature/plugin` have zero regression. Shared Apple UI (`FlareAppleUI`) hosts the rolling `MangaReaderPrefetcher`, `ProxyMediaImages` prep cache, synchronous Kingfisher memory-cache rendering in `ReaderPageCell`, UIKit zone-aware zero-delay tap & button-isolation bridge (`IOSMangaZoneTapBridge`), zero-animation tap turns, and refined `MangaBoundaryCardView` / `ReaderPageErrorView`. iOS-only views (`appleApp/ios/UI/Screen/`) provide the Approach A chrome (`MangaReaderChromeViews.swift`) and native sheets (`MangaReaderSheetViews.swift`) while preserving macOS views and tests untouched.

**Tech Stack:** Swift 6.3, SwiftUI, UIKit (`UITapGestureRecognizer`, `UIScrollView`), SwiftUIBackports (Liquid Glass iOS 26+ with material fallback on iOS 17–25), Kingfisher 8.17.2, Kotlin Multiplatform (`shared`), XcodeGen, XCTest, JUnit/Kotlin Test.

**Spec:** [docs/superpowers/specs/2026-12-27-ios-manga-reader-native-design.md](file:///Users/tlaster/.gemini/antigravity/worktrees/Flare/ios_manga_reader_native/docs/superpowers/specs/2026-12-27-ios-manga-reader-native-design.md)

## Global Constraints

- **Deployment targets:** iOS 17.0+, macOS 14.0+ (`appleApp/project.yml`).
- **Swift settings:** Swift 6.3, `SWIFT_DEFAULT_ACTOR_ISOLATION = MainActor` on app targets (`iOS`, `macOS`, `FlareAppleUI`, `FlareAppleCore`), `nonisolated` in test targets (`TimelineControllerTests`, `iOSTests`, `MacTimelineTests`).
- **XcodeGen:** Run `xcodegen generate --spec appleApp/project.yml` after creating new Swift files under `appleApp/ios/` or `appleApp/Shared/`.
- **Liquid Glass compatibility:** Use `.backport.glassEffect(...)` and `.glassEffectContainer()` on iOS 26+ with `.regularMaterial`/`.ultraThinMaterial` fallback on iOS 17–25; use `"ellipsis"` on iOS 26+ and `"ellipsis.circle"` on iOS 17–25.
- **No regressions outside scope:** Do not modify `compose-ui` or `feature/plugin`; keep `MangaReaderSettingsView` and `MangaReaderChapterListView` in `FlareAppleUI` intact for macOS and existing shared tests; keep all 11 hardware keyboard shortcuts (`IOSReaderKeyCommandViewController`) and Escape priority intact.
- **Preserved contracts:** Maintain `IOSMangaReaderShareButtonVisiblePreferenceKey`, `MangaChapterFramesPreferenceKey`, `MangaReaderScrubberFramesPreferenceKey`, `MangaReaderPageFramesPreferenceKey`, `MangaReaderRetryPageIdsPreferenceKey`, and existing `accessibilityIdentifier`s (`manga_reader_back`, `manga_reader_chapters_button`, `manga_reader_settings_button`, `manga_reader_more_menu`, `manga_reader_page_slider`, `manga_reader_collapsed_page_badge`, `manga_reader_direction_*`, `manga_reader_*_toggle`, `manga_reader_chapter_sort_toggle`, `manga_reader_chapter_group_*`, `manga_reader_chapter_row_*`, `manga_boundary_*_action`, `manga_locked_chapter_open`, `manga_page_retry_*`, `manga_page_verify_*`).
- **Accessibility:** Respect `accessibilityReduceMotion` (opacity-only HUD/callout transitions when enabled), Dynamic Type, and VoiceOver labels/values.

## Review Focus

1. **Empty-pages iPad `.popover` & chapter switching:** When `state.pages.isEmpty` (loading, locked, or chapter load error) on iPad regular width with `hasChapterDirectory == true`, tapping the top title or bottom Chapters button must still open the chapter directory popover (never strand `showChapters == true` without a mounted anchor) and Settings must remain reachable. *(Pinned in Task 5.)*
2. **Rapid consecutive edge taps on unzoomed pages:** Three fast taps (<150 ms apart) in the left or right 30% zone must step 3 slots immediately with zero animation and must never accidentally trigger double-tap zoom (`activeZoomScale == 1.0`). *(Pinned in Task 3.)*
3. **Zoomed double-tap reset from edge zones:** When `activeZoomScale > 1.0`, double-tapping inside the left or right 30% zone must still be accepted by `doubleTap` and reset zoom to `1.0`. *(Pinned in Task 3.)*
4. **Translating / GIF / Ugoira pages bypassing static memory-cache fast path:** A memory-cached static image whose `imageTranslation.item(media:).loading == true` must still render blur + `ProgressView`, and `UiMediaGif` / `UiMediaUgoira` pages must never flatten into a static `UIImage`. *(Pinned in Task 2.)*
5. **Proxy revision invalidation mid-chapter:** When `ProxyMediaImages.shared.revision` increments while prefetches are active, `MangaReaderPrefetcher` must cancel stale in-flight tasks, discard cached preparation headers, and re-prefetch with the new proxy route. *(Pinned in Task 2.)*

## File Map

| File | Action | Responsibility |
|------|--------|----------------|
| `shared/src/commonMain/kotlin/dev/dimension/flare/ui/presenter/manga/MangaReaderPresenter.kt` | Modify | Widen `syncResolutionWindow` to `[-2 ... +6]` with `PAGE_RESOLVE_BEHIND = 2`, `PAGE_RESOLVE_AHEAD = 6`; keep `Semaphore(3)` and `prefetchMedia` `[+1 ... +3]`. |
| `shared/src/jvmTest/kotlin/dev/dimension/flare/ui/presenter/manga/MangaReaderPresenterTest.kt` | Modify | Update deferred resolution window test fixture/assertions to `[-2 ... +6]` while pinning `prefetchMedia` at `[+1 ... +3]`. |
| `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaReaderPrefetcher.swift` | Create | `@MainActor` rolling per-key prefetcher (`[-2 ... +6]`, max 4 concurrent downloads, `.backgroundDecode`, `.cacheOriginalImage`, memory-cache skip, revision invalidation). |
| `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/ProxyMediaImages.swift` | Modify | Cache prepared route/header signatures per `(ProxyRef, originHost, customHeaders, revision)` invalidated on `ProxyNetwork.shared.changes`. |
| `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/NetworkImage.swift` | Modify | Add `.noFade()` modifier to opt out of the 0.25 s `KFImage`/`KFAnimatedImage` fade inside manga pages. |
| `appleApp/ios/Common/MediaCacheMaintenance.swift` | Modify | Configure iOS Kingfisher `memoryStorage.config` (`totalCostLimit <= 192 MB`, `expiration = .seconds(900)`). |
| `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaReaderCanvas.swift` | Modify | Wire `MangaReaderPrefetcher`, frame-0 memory-cache rendering + loading watermark + elevated `ReaderPageErrorView`, `MangaReaderInteractiveFramesPreferenceKey`, UIKit `IOSMangaZoneTapBridge`, `delaysContentTouches = false`, and `animated: false` tap turns. |
| `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaDetailComponents.swift` | Modify | Refine `MangaBoundaryCardView` (SF Symbols, de-duplicated eyebrow, elevated capsule CTA, interactive frame reporting) and add optional `onScrubbingChanged` + `compactSpacing` to `MangaReaderScrubberView`. |
| `appleApp/ios/UI/Screen/MangaReaderSheetViews.swift` | Create | iOS-native `IOSMangaReaderSettingsSheet` (adaptive height, 3 visual direction cards, wide toggles) and `IOSMangaReaderChapterListSheet` (NavigationStack, Menu group picker, Inset Grouped rows, SF Symbols). |
| `appleApp/ios/UI/Screen/MangaReaderChromeViews.swift` | Create | Approach A iOS chrome: `IOSMangaReaderEdgeScrims`, `IOSMangaReaderTopHudBar`, `IOSMangaReaderBottomDock`, `IOSMangaReaderCollapsedPageBadge`. |
| `appleApp/ios/UI/Screen/MangaReaderScreen.swift` | Modify | Integrate Approach A chrome + iOS native sheets/popovers while keeping share/save/key-command/alert contracts intact. |
| `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift` | Modify | Update bottom dock geometry assertions for Approach A and add tests covering Tasks 2–5 and all 5 Review Focus failure modes. |

---

### Task 1: Widen Shared Deferred-Page Resolution Window (`[-2 ... +6]`)

**Files:**
- Modify: `shared/src/commonMain/kotlin/dev/dimension/flare/ui/presenter/manga/MangaReaderPresenter.kt:145-160,2065-2110`
- Test: `shared/src/jvmTest/kotlin/dev/dimension/flare/ui/presenter/manga/MangaReaderPresenterTest.kt:215-360`

**Interfaces:**
- Consumes: Existing `MangaReaderPresenter.State`, `ChapterPagesSession.syncResolutionWindow`.
- Produces: Deferred pages in `[currentPageIndex - 2 ... currentPageIndex + 6]` resolve proactively with priority `[0, 1, 2, -1, 3, 4, 5, 6, -2]` and `resolveSemaphore = Semaphore(3)`; `prefetchMedia` stays `[currentPageIndex + 1 ... currentPageIndex + 3]` for `compose-ui` safety.

- [ ] **Step 1: Update `MangaReaderPresenterTest.kt` to assert the `[-2 ... +6]` resolution window and unchanged `[+1 ... +3]` `prefetchMedia`**

In `coldEntryLoadsDetailBeforePagesHandlesLockedRetryAndBoundedResolutionWindow` (`MangaReaderPresenterTest.kt:218-355`):
- Expand the `ch-2` deferred page fixture from `0 until 8` to `0 until 12` (`p-0` ... `p-11`), with `unlockedPresenter` landing at `initialPage = 3`.
- Assert `loadingWindowState.pages.size == 12`, `loadingWindowState.currentPageIndex == 3`, `pages[0]` (`p-0`, outside `-2`) is `PageMediaStatus.Loading` with bound `ProxyRef.Account(accountKey)`.
- After releasing `releaseResolveGate`, await `(1..9).all { idx -> state.pages[idx].status is PageMediaStatus.Ready }`.
- Assert `maxObservedConcurrency.get() <= 3`, `resolvedPageIds.toSet() == setOf("p-1", "p-2", "p-3", "p-4", "p-5", "p-6", "p-7", "p-8", "p-9")`, `pages[0]`, `pages[10]`, `pages[11]` remain `PageMediaStatus.Loading`.
- Assert `prefetchMedia.map { it.url } == listOf("https://manga.example/full/p-4.jpg", "https://manga.example/full/p-5.jpg", "https://manga.example/full/p-6.jpg")` (confirming `[+1 ... +3]` contract is preserved for `compose-ui`).

- [ ] **Step 2: Run the test to verify it fails against the current `[-1 ... +3]` window**

Run: `./gradlew :shared:jvmTest --tests "dev.dimension.flare.ui.presenter.manga.MangaReaderPresenterTest.coldEntryLoadsDetailBeforePagesHandlesLockedRetryAndBoundedResolutionWindow"`
Expected: FAIL (only `p-2..p-6` resolve instead of `p-1..p-9`, timeout or assertion failure).

- [ ] **Step 3: Implement widened resolution window constants in `MangaReaderPresenter.kt`**

Add private constants near line 150:
- `private const val PAGE_RESOLVE_BEHIND: Int = 2`
- `private const val PAGE_RESOLVE_AHEAD: Int = 6`
- `private val PAGE_RESOLVE_PRIORITY_OFFSETS = intArrayOf(0, 1, 2, -1, 3, 4, 5, 6, -2)`

In `ChapterPagesSession.syncResolutionWindow` (`MangaReaderPresenter.kt:2067-2105`):
- Compute `start = (clampedCurrent - PAGE_RESOLVE_BEHIND).coerceAtLeast(0)` and `end = (clampedCurrent + PAGE_RESOLVE_AHEAD).coerceAtMost(total - 1)`.
- Iterate `PAGE_RESOLVE_PRIORITY_OFFSETS` instead of `intArrayOf(0, 1, -1, 2, 3)`.
- Leave `resolveSemaphore = Semaphore(3)` and `prefetchMedia` (`clampedPageIndex + 1 .. minOf(clampedPageIndex + 3, pages.lastIndex)`) untouched.

- [ ] **Step 4: Run the full `MangaReaderPresenterTest` suite to verify pass and zero regressions**

Run: `./gradlew :shared:jvmTest --tests "dev.dimension.flare.ui.presenter.manga.MangaReaderPresenterTest"`
Expected: BUILD SUCCESSFUL, all tests pass.

- [ ] **Step 5: Commit**

```bash
git add shared/src/commonMain/kotlin/dev/dimension/flare/ui/presenter/manga/MangaReaderPresenter.kt \
        shared/src/jvmTest/kotlin/dev/dimension/flare/ui/presenter/manga/MangaReaderPresenterTest.kt
git commit -m "feat(manga): widen deferred page resolution window to [-2..+6]"
```

---

### Task 2: Rolling Prefetcher, Prep Cache, Memory Cache Tuning & Frame-0 Cached Page Rendering

**Files:**
- Create: `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaReaderPrefetcher.swift`
- Modify: `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/ProxyMediaImages.swift:25-100`
- Modify: `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/NetworkImage.swift:10-48,90-170,380-387`
- Modify: `appleApp/ios/Common/MediaCacheMaintenance.swift:10-25`
- Modify: `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaReaderCanvas.swift:380-415,575-605,2944-3078`
- Test: `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift`

**Interfaces:**
- Consumes: `ProxyMediaImages.shared.retrieve(_:options:)`, `KingfisherManager.shared.cache`, `MangaReaderPresenterState.pages`, `MangaReaderPresenterState.currentPageIndex`, `MangaReaderPresenterState.prefetchMedia`.
- Produces:
  - `@MainActor public final class MangaReaderPrefetcher` with:
    - `public static func targetMedia(state: any MangaReaderPresenterState, ahead: Int = 6, behind: Int = 2) -> [UiMediaImage]`
    - `public func update(targets: [UiMediaImage], displayScale: CGFloat, revision: UInt64)`
    - `public func cancelAll()`
    - Injectable `retrieveMedia` / `isMemoryCached` closures (defaulting to `ProxyMediaImages.shared.retrieve` and `KingfisherManager.shared.cache.isCached(forKey:)` memory check) for deterministic unit testing.
  - `NetworkImage.noFade() -> Self` (disables the 0.25 s `KFImage`/`KFAnimatedImage` fade).
  - `ProxyMediaImages.shared.invalidatePreparationCache()` (called automatically on `ProxyNetwork.shared.changes`).
  - `ReaderPageCell` synchronous Kingfisher memory-cache hit fast path (skipped when translating, GIF, or Ugoira) and `MediaCacheMaintenance.memoryCostLimit(forPhysicalMemory:) -> Int` helper in `MediaCacheMaintenance.swift`.

- [ ] **Step 1: Write failing iOS tests for `MangaReaderPrefetcher`, `ProxyMediaImages` revision invalidation, `MediaCacheMaintenance` memory limit, and frame-0 memory-cache rendering**

In `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift`, add:
1. `testMangaReaderPrefetcherPreservesInFlightAcrossTurnsSkipsMemoryCacheAndCancelsOnRevision()`:
   - Build a `MangaReaderPrefetcher` with injectable `isMemoryCached` and gated `retrieveMedia` recording started keys, active concurrency peak, and cancelled keys.
   - Verify `MangaReaderPrefetcher.targetMedia(state:)` produces priority order `[+1, +2, +3, +4, +5, +6, -1, -2]` deduplicated by `cacheKey`.
   - Call `update(targets: [p1, p2, p3, p4, p5], displayScale: 3, revision: 1)` -> assert max concurrent starts <= `4`, `p1` skipped when `isMemoryCached` returns `true`.
   - Advance page (`update(targets: [p2, p3, p4, p5, p6], displayScale: 3, revision: 1)`) while `p2`/`p3` are still suspended -> assert `p2` and `p3` are **NOT** cancelled and **NOT** started twice.
   - Evict `p2` (`update(targets: [p4, p5, p6], displayScale: 3, revision: 1)`) -> assert `p2` IS cancelled.
   - Increment `revision` to `2` with the same targets -> assert all active tasks from revision `1` are cancelled and re-started for revision `2` *(Review Focus #5)*.
2. `testReaderPageCellRendersMemoryCachedStaticImageWithoutSpinnerAndPreservesTranslatingAndGifPaths()`:
   - Store a 100×140 `UIImage` in `KingfisherManager.shared.cache` under `page0.cacheKey`.
   - Mount `MangaReaderCanvas` with `page0` (`UiMediaImage` cached), `page1` (`UiMediaImage` cached but `imageTranslation.item(media:).loading == true`), and `page2` (`UiMediaGif` cached).
   - Assert for `page0`: zero `UIActivityIndicatorView` subviews appear on frame 0 and `onPageDimensionsLoaded` receives `(100, 140)`.
   - Assert for `page1` (translating): `UIActivityIndicatorView` IS visible *(Review Focus #4)*.
   - Assert for `page2` (`UiMediaGif`): renders through `KFAnimatedImage` (does not take the static `Image(uiImage:)` branch) *(Review Focus #4)*.
3. `testMediaCacheMaintenanceMemoryCostLimitPolicy()`:
   - Assert `MediaCacheMaintenance.memoryCostLimit(forPhysicalMemory: 4 * 1024 * 1024 * 1024) == 192 * 1024 * 1024` (capped at 192 MB) and `MediaCacheMaintenance.memoryCostLimit(forPhysicalMemory: 512 * 1024 * 1024) == 512 * 1024 * 1024 / 5`.

- [ ] **Step 2: Regenerate Xcode project and run the new tests to verify they fail**

Run:
```bash
xcodegen generate --spec appleApp/project.yml && \
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testMangaReaderPrefetcherPreservesInFlightAcrossTurnsSkipsMemoryCacheAndCancelsOnRevision \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testReaderPageCellRendersMemoryCachedStaticImageWithoutSpinnerAndPreservesTranslatingAndGifPaths \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testMediaCacheMaintenanceMemoryCostLimitPolicy
```
Expected: FAIL (compile error: `MangaReaderPrefetcher` / `memoryCostLimit` not defined).

- [ ] **Step 3: Implement `MangaReaderPrefetcher.swift`, `ProxyMediaImages` prep cache, `NetworkImage.noFade()`, `MediaCacheMaintenance` memory tuning, and `ReaderPageCell` frame-0 cache path**

1. **`MangaReaderPrefetcher.swift`**:
   - `@MainActor public final class MangaReaderPrefetcher` with `maxConcurrentDownloads: Int = 4`, `inFlight: [String: Task<Void, Never>]`, `pendingQueue: [UiMediaImage]`, `lastRevision: UInt64?`.
   - `targetMedia(state:ahead:behind:)` iterates offsets `(1...ahead)` then `(1...behind).map(-)` over `state.pages` (extracting `ready.displayed as? UiMediaImage ?? ready.original as? UiMediaImage`), then appends any unique items from `state.prefetchMedia`.
   - `update(targets:displayScale:revision:)`: on revision change calls `cancelAll()` and records `lastRevision = revision`; cancels keys not in `targetKeys`; drops already-cached keys (`retrieveImageInMemoryCache(forKey:) != nil`) and already-in-flight keys; pumps up to `maxConcurrentDownloads` tasks passing `[.cacheOriginalImage, .backgroundDecode, .scaleFactor(displayScale)]`. On task completion, removes key from `inFlight` and pumps next pending item.
   - `deinit` / `cancelAll()` cancels all tasks.
2. **`ProxyMediaImages.swift`**:
   - Add a `@MainActor` cache dictionary `preparedContextCache: [String: PreparedRouteContext]` keyed by `"\(revision)|\(String(describing: media.proxy))|\(url.host ?? "")|\(customHeadersSignature)"` storing `(routeKey, headers, headerKey, downloader)` so repeated `prepare(_:)` calls for images on the same host/account skip redundant async `ProxyNetwork.shared.snapshot` and `MediaRequestHeaders.shared.accountHeaders` calls. Clear `preparedContextCache` inside the `ProxyNetwork.shared.changes` sink whenever `revision` increments.
3. **`NetworkImage.swift`**:
   - Add `private var fadeDisabled = false` and `public func noFade() -> Self`; propagate `fadeDisabled` into `ResolvedNetworkImage` so `.fade(duration: fadeDisabled || keepsCurrentImage ? 0 : (shareImageLoading == nil ? 0.25 : 0))`.
4. **`MediaCacheMaintenance.swift`**:
   - Add `static let kingfisherMemoryLimitCap: Int = 192 * 1024 * 1024`, `static let kingfisherMemoryExpirationSeconds: TimeInterval = 15 * 60`, and `nonisolated static func memoryCostLimit(forPhysicalMemory bytes: UInt64) -> Int`. Apply both to `cache.memoryStorage.config` inside `MediaCacheMaintenance.configure()`.
5. **`MangaReaderCanvas.swift`**:
   - Own `@State private var prefetcher = MangaReaderPrefetcher()` and `@Environment(\.displayScale) private var displayScale` on `MangaReaderCanvas`; call `prefetcher.update(targets: MangaReaderPrefetcher.targetMedia(state: state), displayScale: displayScale, revision: ProxyMediaImages.shared.revision)` via lightweight `.onAppear` / `.onChange` (on `currentPageIndex`, `activeChapterId`, `pages.count`, `ProxyMediaImages.shared.revision`, and ready-page count signature) and `prefetcher.cancelAll()` on `onDisappear`. Remove old `.mangaPrefetchMedia` `.task(id:)` modifier.
   - In `ReaderPageCell`: compute `synchronousMemoryCachedImage(for: ready, isTranslating: translating)`: returns `nil` if `ready.displayed is UiMediaUgoira || ready.displayed is UiMediaGif || AppleMediaFileExtension.isGIF(url: URL(string: ready.displayed.url))`; otherwise checks `KingfisherManager.shared.cache.retrieveImageInMemoryCache(forKey: ready.displayed.cacheKey)` (or synchronous local file load when `!ready.displayed.isRemote && ImageTranslationExportFile.isOwned(url)`).
   - When non-nil: render `Image(uiImage:)` (iOS) / `Image(nsImage:)` (macOS) `.resizable().aspectRatio(contentMode: contentMode)` directly on frame 0 with blur + `ProgressView` ONLY if `translating == true`, and report `state.onPageDimensionsLoaded(pageId:width:height:)` on appear / URL change.
   - When nil: render `NetworkImage(...).originalImage().noFade()` (eliminating the 0.25 s dissolve).

- [ ] **Step 4: Run the new tests and existing `MangaReaderAndDetailTests` to verify pass**

Run:
```bash
xcodegen generate --spec appleApp/project.yml && \
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testMangaReaderPrefetcherPreservesInFlightAcrossTurnsSkipsMemoryCacheAndCancelsOnRevision \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testReaderPageCellRendersMemoryCachedStaticImageWithoutSpinnerAndPreservesTranslatingAndGifPaths \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testMediaCacheMaintenanceMemoryCostLimitPolicy
```
Expected: All 3 new tests PASS.

- [ ] **Step 5: Commit**

```bash
git add appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaReaderPrefetcher.swift \
        appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/ProxyMediaImages.swift \
        appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/NetworkImage.swift \
        appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaReaderCanvas.swift \
        appleApp/ios/Common/MediaCacheMaintenance.swift \
        appleApp/iosControllerTests/MangaReaderAndDetailTests.swift
git commit -m "feat(apple-ui): add rolling manga prefetcher, prep cache, and frame-0 memory rendering"
```

---

### Task 3: Zero-Delay UIKit Zone Tap, Zero-Animation Tap Turns, Button Tap Isolation & Refined Error/Boundary States

**Files:**
- Modify: `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaReaderCanvas.swift:36-100,1045-1280,1680-1740,2080-2135,2330-2410,2575-2685,2805-2860,2955-3260`
- Modify: `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaDetailComponents.swift:1068-1210`
- Test: `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift`

**Interfaces:**
- Consumes: `MangaReaderInteractionController`, `PagerScrollInteractionTracker`, `WebtoonScrollController`.
- Produces:
  - `public struct MangaReaderInteractiveFramesPreferenceKey: PreferenceKey` (`[String: CGRect]` in `"manga_reader_canvas"` coordinate space) reported by `ReaderPageErrorView`, `MangaBoundaryCardView`, and `ListErrorView` inside `MangaReaderCanvas`.
  - Pure testable zone-routing policy `IOSMangaZoneTapPolicy` (`nonisolated enum` or struct in `FlareAppleUI`):
    - `static func shouldDoubleTapReceive(pointX: CGFloat, containerWidth: CGFloat, isZoomed: Bool) -> Bool`
    - `static func shouldTapRecognizerYield(pointInCanvas: CGPoint, interactiveFrames: [String: CGRect], hitsUIControl: Bool) -> Bool`
  - UIKit `IOSMangaZoneTapBridge` (`UIViewRepresentable` on iOS) installing `singleTap` + `doubleTap` `UITapGestureRecognizer`s on the canvas/container with delegate rules using `IOSMangaZoneTapPolicy`, and `scrollView.delaysContentTouches = false` on both paged and webtoon `UIScrollView`s.
  - Zero-animation tap turning (`animated: false` + immediate iOS `alignScrollOffsetIfNeeded` in `scrollProgrammatically`; `animated: false` in `webtoonStepForward` / `webtoonStepBackward`).
  - Refined `MangaBoundaryCardView` (SF Symbols `lock.fill`/`book.pages.fill`, de-duplicated eyebrow using `"manga_reader_previous_chapter"`/`"manga_reader_next_chapter"`, `.ultraThinMaterial` 22 pt card, capsule `.borderedProminent` `.controlSize(.large)` button), `ReaderPageCell` loading page watermark, and elevated `ReaderPageErrorView` card.

- [ ] **Step 1: Write failing iOS tests for zone-tap policy, rapid unzoomed edge taps, zoomed edge double-tap reset, zero-animation immediate offset jump, error/boundary button tap isolation, and boundary card de-duplication**

In `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift`, add:
1. `testIOSMangaZoneTapPolicyZeroDelayEdgesZoomedResetAndInteractiveCardYield()`:
   - Assert `IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 80, containerWidth: 400, isZoomed: false) == false` (left 30% -> 0 ms single tap, no double-tap wait).
   - Assert `IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 350, containerWidth: 400, isZoomed: false) == false` (right 30% -> 0 ms single tap).
   - Assert `IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 200, containerWidth: 400, isZoomed: false) == true` (center 40% -> double-tap zoom active).
   - Assert `IOSMangaZoneTapPolicy.shouldDoubleTapReceive(pointX: 40, containerWidth: 400, isZoomed: true) == true` and `pointX: 360` == `true` *(Review Focus #3: zoomed double-tap reset works from edge zones)*.
   - Assert `IOSMangaZoneTapPolicy.shouldTapRecognizerYield(pointInCanvas: CGPoint(x: 200, y: 300), interactiveFrames: ["err": CGRect(x: 100, y: 240, width: 200, height: 120)], hitsUIControl: false) == true` (touch inside error card yields!), and `pointInCanvas: CGPoint(x: 40, y: 300)` returns `false` (touch outside card on left 30% still turns page!).
2. `testReaderTapTurnIsImmediateWithoutAnimationAndRapidEdgeTapsNeverZoom()`:
   - Mount `MangaReaderCanvas` with 5 LTR single-page slots in a `400×700` `UIWindow`.
   - Assert underlying `UIScrollView.delaysContentTouches == false`.
   - Trigger 3 rapid edge taps (`x = 360, y = 350`, <150 ms apart) via `controller.handleTap` and verify `fakeState.currentSlotIndex == 3`, `controller.activeZoomScale == 1.0`, and `scrollView.contentOffset.x` equals `3 * 400` synchronously right after step without waiting for a 0.22 s animation *(Review Focus #2)*.
3. `testReaderErrorAndBoundaryCardsReportInteractiveFramesAndDeduplicateBoundaryTitle()`:
   - Render `MangaBoundaryCardView` for unlocked `"Chapter 13: Dawn"` (`isPrevious: false`) via `renderPDFText` -> verify `"Chapter 13: Dawn"` appears **exactly once** (not duplicated inside `"Next chapter: Chapter 13: Dawn"`).
   - Mount `MangaReaderCanvas` on a failed page -> verify `MangaReaderInteractiveFramesPreferenceKey` publishes a non-empty frame enclosing the retry card, and tapping inside it yields the zone-tap recognizer while `triggerPageRetryForTesting` still succeeds.

- [ ] **Step 2: Run the new tests to verify they fail**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSMangaZoneTapPolicyZeroDelayEdgesZoomedResetAndInteractiveCardYield \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testReaderTapTurnIsImmediateWithoutAnimationAndRapidEdgeTapsNeverZoom \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testReaderErrorAndBoundaryCardsReportInteractiveFramesAndDeduplicateBoundaryTitle
```
Expected: FAIL (`IOSMangaZoneTapPolicy` not defined / boundary title duplicated / `delaysContentTouches` is `true`).

- [ ] **Step 3: Implement `IOSMangaZoneTapBridge`, zero-animation stepping, `delaysContentTouches = false`, interactive frame yielding, and refined Error/Boundary/Loading views**

1. **`MangaReaderCanvas.swift`**:
   - Define `public struct MangaReaderInteractiveFramesPreferenceKey: PreferenceKey` (`[String: CGRect]`) and `IOSMangaZoneTapPolicy` (`shouldDoubleTapReceive` with `0.30`/`0.70` fractions, `shouldTapRecognizerYield` expanding each interactive frame by 6 pt).
   - Collect interactive frames at `MangaReaderCanvas` via `.onPreferenceChange(MangaReaderInteractiveFramesPreferenceKey.self)` and store them on `MangaReaderInteractionController` (or pass directly to `IOSMangaZoneTapBridge`).
   - Implement `#if os(iOS)` `IOSMangaZoneTapBridge: UIViewRepresentable` attaching `singleTap` (`cancelsTouchesInView = false`) and `doubleTap` (`cancelsTouchesInView = false`) to the target container view with `UIGestureRecognizerDelegate`:
     - `shouldReceive(touch:)`: return `false` if `shouldTapRecognizerYield` is true (checks `UIControl` ancestor walk AND `interactiveFrames`); for `doubleTap`, also require `shouldDoubleTapReceive(pointX:containerWidth:isZoomed:)` and `onDoubleTap != nil`; also return `false` when `controller.isOverlayPresented` is true.
     - `shouldRequireFailureOf`: `singleTap` requires failure of `doubleTap` (only matters when `doubleTap` actually accepted the touch; when `doubleTap` returned `false` in `shouldReceive`, UIKit fires `singleTap` immediately with **0 ms delay**!).
     - `shouldRecognizeSimultaneouslyWith`: allow pan/pinch/scroll gestures to fail/arbitrate cleanly without blocking swipes or long-press context menus (`singleTap` fails if pan/scroll begins).
   - Keep `#if os(macOS)` using existing `SpatialTapGesture` in `mangaZoneTap`.
   - In `PagerScrollInteractionTracker.attach(to:)` and `WebtoonScrollController.attach(to:)` (`#if os(iOS)`): set `candidate.delaysContentTouches = false`.
   - In `MangaPagedCanvas`: switch all `pagedStepForward` / `pagedStepBackward` calls to `scrollProgrammatically(to: ..., animated: false, scrollProxy: scrollProxy)`; inside `scrollProgrammatically` when `!animated`, call `interactionTracker.alignScrollOffsetIfNeeded(pagerPage: clamped, totalPages: totalPagerPages, expectedWidth: viewportSize.width, isRtl: isRtl, isZoomed: isCurrentPageZoomed)` immediately after `withTransaction(transaction)` so `UIScrollView.contentOffset` updates synchronously.
   - In `MangaWebtoonStrip`: switch `webtoonStepForward` / `webtoonStepBackward` to `animated: false`.
   - In `ReaderPageCell` `.loading` (without `previewUrl`): dark `Color.white.opacity(0.04)` surface with centered `VStack(spacing: 12)` showing `"\(page.index + 1)"` (`.title2.weight(.light).monospacedDigit()`, `.white.opacity(0.28)`) above `ProgressView().tint(.white.opacity(0.75))`.
   - In `ReaderPageErrorView`: wrap content in an elevated translucent card (`padding(20)`, `frame(maxWidth: 320)`, `.background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 22, style: .continuous))`, subtle 0.5 pt white 12% stroke) with SF Symbol `exclamationmark.triangle.fill` / `exclamationmark.shield.fill`, `.buttonStyle(.borderedProminent).buttonBorderShape(.capsule).controlSize(.large)`, and attach `.background` geometry reporting `MangaReaderInteractiveFramesPreferenceKey` under key `"error_\(pageId)"` in `.named("manga_reader_canvas")`. Also report interactive frame on chapter-level `ListErrorView` in `MangaReaderCanvas`.
2. **`MangaDetailComponents.swift`**:
   - Update `MangaBoundaryCardView`:
     - Replace `Image(fontAwesome: .lock)` with `Image(systemName: "lock.fill")`; unlocked header icon uses `Image(systemName: "book.pages.fill")` inside a 48×48 `Color.accentColor.opacity(0.18)` circle.
     - Eyebrow uses `FlareAppleUILocalization.string(isPrevious ? "manga_reader_previous_chapter" : "manga_reader_next_chapter", fallback: isPrevious ? "Previous chapter" : "Next chapter")` (no `%@`), headline shows `chapter.title` once.
     - Surface: `.ultraThinMaterial` in `RoundedRectangle(cornerRadius: 22, style: .continuous)` with 0.5 pt white 12% hairline border.
     - Primary button: `.buttonStyle(.borderedProminent).buttonBorderShape(.capsule).controlSize(.large)`, preserving `accessibilityIdentifier(actionIdentifier)`.
     - Report card frame via `MangaReaderInteractiveFramesPreferenceKey` under key `"boundary_\(actionIdentifier)"` in `.named("manga_reader_canvas")`.

- [ ] **Step 4: Run the new tests + existing paged/webtoon/boundary/retry tests to verify pass**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSMangaZoneTapPolicyZeroDelayEdgesZoomedResetAndInteractiveCardYield \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testReaderTapTurnIsImmediateWithoutAnimationAndRapidEdgeTapsNeverZoom \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testReaderErrorAndBoundaryCardsReportInteractiveFramesAndDeduplicateBoundaryTitle \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testReaderRtlDoublePageScrubberTapZonesAndKeyboard \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testReaderBoundaryTransitionAndReadyPageRetry \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testWebtoonViewportSteppingZoomEdgesAndDoubleSlotBoundaryInwardGuard
```
Expected: All 6 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaReaderCanvas.swift \
        appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaDetailComponents.swift \
        appleApp/iosControllerTests/MangaReaderAndDetailTests.swift
git commit -m "feat(apple-ui): add zero-delay UIKit tap turns, button tap isolation, and refined error/boundary cards"
```

---

### Task 4: iOS-Native Adaptive Settings Sheet, Inset Grouped Chapter List Sheet & Scrubber Live-Drag Hook

**Files:**
- Create: `appleApp/ios/UI/Screen/MangaReaderSheetViews.swift`
- Modify: `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaDetailComponents.swift:1211-1340`
- Test: `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift`

**Interfaces:**
- Consumes: `MangaReaderPresenterState`, `UiMangaChapterGroup`, `ReaderChapterItem`, `FlareAppleUILocalization`, `DateTimeText`, `MangaChapterFramesPreferenceKey`, `MangaReaderScrubberFramesPreferenceKey`.
- Produces:
  - `MangaReaderScrubberView` gains backward-compatible optional parameters `compactSpacing: Bool = false` and `onScrubbingChanged: ((Bool, Int) -> Void)? = nil` (called with `(true, page)` during drag and `(false, finalPage)` on end).
  - `struct IOSMangaReaderSettingsSheet: View` (`state`, `isWideViewport`, `showsCloseButton: Bool`, `onDismiss: () -> Void`, `onMeasuredHeightChange: ((CGFloat) -> Void)? = nil`) with static helper `IOSMangaReaderSettingsSheet.clampedDetentHeight(measured: CGFloat, isWideViewport: Bool) -> CGFloat`.
  - `struct IOSMangaReaderChapterListSheet: View` (`state`, `showsCloseButton: Bool`, `onDismiss: () -> Void`, `onOpenExternalURL: ((String) -> Void)? = nil`) with `static func handleToggleSort(state:)` and `static func handleChapterTap(_:state:onDismiss:) -> UiMangaChapter?`, matching `IOSMangaChapterRowView`'s Inset Grouped 18 pt continuous card styling, SF Symbols status indicators, and native `Menu` group picker.

- [ ] **Step 1: Write failing iOS tests for `IOSMangaReaderSettingsSheet`, `IOSMangaReaderChapterListSheet`, and `MangaReaderScrubberView` scrubbing callback**

In `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift`, add:
1. `testIOSMangaReaderSettingsSheetVisualDirectionsAdaptiveHeightAndWideToggles()`:
   - Mount `IOSMangaReaderSettingsSheet` for narrow (`isWideViewport: false`), wide paged (`isWideViewport: true`, `.rtl`), and wide webtoon (`isWideViewport: true`, `.webtoon`).
   - Assert narrow viewport mounts `0` `UISwitch`es and reports a compact `clampedDetentHeight` < `280` (no half-screen void).
   - Assert wide paged viewport with `doublePageSpread == true` mounts `2` `UISwitch`es and is taller than narrow.
   - Assert wide webtoon mounts `1` `UISwitch`.
   - Verify `renderPDFText` includes localized labels for `rtl`, `ltr`, and `webtoon`.
2. `testIOSMangaReaderChapterListSheetInsetGroupedRowsGroupMenuSortAndLockedAlert()`:
   - Mount `IOSMangaReaderChapterListSheet` with 2 groups (`Main Story`, `Extras`), descending sort, 3 chapters (current, read, locked, plus one unread with `lastPageIndex = 5`).
   - Assert `MangaChapterFramesPreferenceKey` orders `ch-3` above `ch-1` when descending, and flips after `IOSMangaReaderChapterListSheet.handleToggleSort(state:)`.
   - Assert group switcher uses a `Menu`-backed `UIButton` (`showsMenuAsPrimaryAction == true`) when `chapterGroups.count > 1` (not loose flow chips).
   - Assert `renderPDFText` renders resume page `"Page 6"` for the unread partially-read chapter, omits `"Page 1"` and read chapter page number, and `handleChapterTap` returns locked chapter without dismissing while unlocked chapter selects + dismisses.

- [ ] **Step 2: Regenerate Xcode project and run the new tests to verify they fail**

Run:
```bash
xcodegen generate --spec appleApp/project.yml && \
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSMangaReaderSettingsSheetVisualDirectionsAdaptiveHeightAndWideToggles \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSMangaReaderChapterListSheetInsetGroupedRowsGroupMenuSortAndLockedAlert
```
Expected: FAIL (`IOSMangaReaderSettingsSheet` / `IOSMangaReaderChapterListSheet` not defined).

- [ ] **Step 3: Implement `MangaReaderScrubberView` scrubbing hook and `MangaReaderSheetViews.swift`**

1. **`MangaDetailComponents.swift` (`MangaReaderScrubberView`)**:
   - Add `public let compactSpacing: Bool` (default `false`) and `public let onScrubbingChanged: ((Bool, Int) -> Void)?` (default `nil`).
   - Use `spacing: compactSpacing ? 6 : 10` and `.font(compactSpacing ? .caption2.monospacedDigit() : .caption.monospacedDigit())`.
   - Invoke `onScrubbingChanged?(true, clampedPage)` on drag start & slider value change while dragging, and `onScrubbingChanged?(false, clampedPage)` when editing ends. Keep all existing `MangaReaderScrubberFramesPreferenceKey` and accessibility contracts identical.
2. **`appleApp/ios/UI/Screen/MangaReaderSheetViews.swift`**:
   - Implement `IOSMangaReaderSettingsSheet`:
     - `NavigationStack` with `.navigationTitle(manga_reader_settings)` (`.inline`), trailing `xmark` button when `showsCloseButton == true`.
     - Content container on `Color(.systemGroupedBackground)` measuring total height via `.onGeometryChange(for: CGFloat.self)` -> reports to `onMeasuredHeightChange`.
     - 3 equal-width visual direction cards (`HStack(spacing: 10)`) for `.rtl`, `.ltr`, `.webtoon` with SF Symbol directional glyphs (`arrow.left.to.line` / `book.pages`, `arrow.right.to.line` / `book.pages`, `arrow.up.and.down` / `rectangle.portrait.on.rectangle.portrait`), accent border/tint when selected, `.sensoryFeedback(.selection, trigger: state.direction)`, and `accessibilityIdentifier("manga_reader_direction_\(direction.name.lowercased())")`.
     - Conditional Inset Grouped toggle card (`Color(.secondarySystemGroupedBackground)`, 16 pt continuous corners, 0.5 pt divider) for `isWideViewport` paged (`doublePageSpread`, conditional `spreadCoverSinglePage`) or webtoon (`webtoonConstrainWidthOnWideScreen`), preserving all existing toggle accessibility IDs.
     - `static func clampedDetentHeight(measured: CGFloat, isWideViewport: Bool) -> CGFloat`: clamps measured height (plus nav bar allowance if needed) to `200...480` (fallback estimate `isWideViewport ? 340 : 230` before first measure).
   - Implement `IOSMangaReaderChapterListSheet`:
     - `NavigationStack` with inline title `"\(chaptersTitle) (\(state.chapterItems.count))"` and `.toolbar`:
       - When `state.chapterGroups.count > 1`: native `Menu` picker (`chevron.up.chevron.down` pill/button) listing each group with checkmark on selected (`accessibilityIdentifier("manga_reader_chapter_group_\(group.id)")`).
       - Sort toggle button (`arrow.up.arrow.down`, `.sensoryFeedback(.selection, trigger: state.chapterSortDescending)`, `accessibilityIdentifier("manga_reader_chapter_sort_toggle")`).
       - Trailing `xmark` close button when `showsCloseButton == true`.
     - Single titled group renders a subtle secondary capsule header above the list.
     - Inset Grouped `ScrollViewReader` + `ScrollView` over `Color(.systemGroupedBackground)` using `UnevenRoundedRectangle` 18 pt top/bottom corners, `Color(.secondarySystemGroupedBackground)` fill, and 0.5 pt leading-indented (44 pt) separators; SF Symbols status slot (8 pt accent dot = current, `lock.fill` = locked, `checkmark.circle.fill` = read); metadata joined with `·` (`subtitle`, `"Page %lld"` in accent when `!item.isRead && item.lastPageIndex > 0`, `uploadedAt`); trailing `chevron.right` on unlocked rows; auto-scrolls to `state.activeChapterId`; locked-chapter alert and `MangaChapterFramesPreferenceKey` preserved.

- [ ] **Step 4: Regenerate Xcode project and run the new sheet tests + existing shared chapter list tests**

Run:
```bash
xcodegen generate --spec appleApp/project.yml && \
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSMangaReaderSettingsSheetVisualDirectionsAdaptiveHeightAndWideToggles \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSMangaReaderChapterListSheetInsetGroupedRowsGroupMenuSortAndLockedAlert \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSReaderChapterProgressAndNonPrimaryTranslationErrorResolution
```
Expected: All 3 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add appleApp/ios/UI/Screen/MangaReaderSheetViews.swift \
        appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/MangaDetailComponents.swift \
        appleApp/iosControllerTests/MangaReaderAndDetailTests.swift
git commit -m "feat(ios): add native adaptive reader settings sheet and Inset Grouped chapter list sheet"
```

---

### Task 5: Approach A iOS Reader Chrome & `MangaReaderScreen.swift` Integration

**Files:**
- Create: `appleApp/ios/UI/Screen/MangaReaderChromeViews.swift`
- Modify: `appleApp/ios/UI/Screen/MangaReaderScreen.swift:380-795`
- Test: `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift:3179-3805`

**Interfaces:**
- Consumes: `IOSMangaReaderSettingsSheet`, `IOSMangaReaderChapterListSheet`, `MangaReaderScrubberView`, `formatMangaReaderPageBadge`, `MangaReaderCanvas`, `IOSMangaReaderShareButtonVisiblePreferenceKey`.
- Produces:
  - `IOSMangaReaderEdgeScrims` (non-interactive top/bottom gradients).
  - `IOSMangaReaderTopHudBar` (circular glass back button, borderless centered two-line title tapping to Chapters, compact trailing pill with stateful Translate button + iOS 26 adaptive `ellipsis`/`ellipsis.circle` overflow Menu, balanced trailing spacer when empty).
  - `IOSMangaReaderBottomDock` (always mounted when `hudVisible == true`; floating page callout pill + center scrubber capsule shown when `!state.pages.isEmpty`, `Spacer()` when `state.pages.isEmpty`; circular Chapters and Settings buttons with iPad `.popover` anchors always mounted while `hudVisible == true`).
  - `IOSMangaReaderCollapsedPageBadge` (lightweight bottom-trailing capsule when `!hudVisible && !state.pages.isEmpty`).
  - Updated `MangaReaderContentView` wiring Approach A chrome, dynamic settings sheet detent height, compact chapter sheet, and Reduce Motion transitions.

- [ ] **Step 1: Update `testIOSReaderBottomScrubberCapsuleAndWideViewportBounds` and add Approach A chrome + empty-pages iPad popover tests**

In `appleApp/iosControllerTests/MangaReaderAndDetailTests.swift`:
1. Update `testIOSReaderBottomScrubberCapsuleAndWideViewportBounds` to verify Approach A bottom dock geometry across `393×852`, `1024×1366`, and `1366×1024`:
   - Dock container is centered with width `min(safeRect.width - 32, 640)` within 16 pt safe-area horizontal insets.
   - `UISlider` width > 100 pt and RTL/LTR scrubber labels remain vertically aligned with `UISlider` inside the center scrubber capsule.
   - Circular Chapters and Settings buttons sit at the leading/trailing edges of the dock within the centered `<= 640 pt` container.
2. Add `testIOSReaderApproachATopBarTranslationStatesAndEmptyPagesDockPopovers()`:
   - Mount `MangaReaderContentView` with `hudVisible == true`:
     - Verify top bar has no loose non-Menu `UIButton`s for download/safari (`testIOSReaderChapterSheetMoreMenuAndSpreadPageActions` remains green).
     - Verify when `imageTranslation.item(media:).loading == true`, the top bar displays a `UIActivityIndicatorView` in the translate slot; when `showingTranslated == true`, the translate control reflects active translated state.
   - Mount `MangaReaderContentView` with `pages = []` (locked/loading/error chapter), `hasChapterDirectory = true`, `horizontalSizeClass = .regular` (`800×600` iPad window) *(Review Focus #1)*:
     - Verify the bottom dock Chapters (`manga_reader_chapters_button`) and Settings (`manga_reader_settings_button`) buttons remain mounted and visible (width/height >= 44 pt) while `UISlider` is absent.
     - Verify tapping the top title or Chapters button opens the chapter popover cleanly rather than stranding `showChapters` without an anchor.

- [ ] **Step 2: Regenerate Xcode project and run the chrome tests to verify they fail**

Run:
```bash
xcodegen generate --spec appleApp/project.yml && \
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSReaderBottomScrubberCapsuleAndWideViewportBounds \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSReaderApproachATopBarTranslationStatesAndEmptyPagesDockPopovers
```
Expected: FAIL (old `bottomHudBar` hides when `pages.isEmpty` and has no dock circles / callout / loading indicator).

- [ ] **Step 3: Implement `MangaReaderChromeViews.swift` and wire `MangaReaderScreen.swift`**

1. **`appleApp/ios/UI/Screen/MangaReaderChromeViews.swift`**:
   - `IOSMangaReaderEdgeScrims`: top 115 pt black(0.68 -> 0) and bottom 145 pt black(0.74 -> 0) linear gradients ignoring top/bottom safe areas, `.allowsHitTesting(false)`.
   - `IOSMangaReaderTopHudBar`:
     - Uses `GlassEffectContainer` on iOS 26+ (or plain `HStack(spacing: 10)` fallback).
     - Leading 44×44 circular glass back button (`chevron.backward`, `manga_reader_back`).
     - Center borderless two-line button (`chapterTitle` `.subheadline.weight(.semibold)` + optional `mangaTitle` `.caption2` `.white.opacity(0.76)`, `.shadow(color: .black.opacity(0.55), radius: 4, y: 1)`), tapping triggers `onOpenChapters` when `hasChapterDirectory`.
     - Trailing compact glass pill containing:
       - Translation button (when `canToggleTranslation`): `ProgressView().controlSize(.small).tint(.white)` when loading; accent-tinted highlight when `isShowingTranslated`; white `Image(systemName: "translate")` otherwise; localized accessibility label.
       - Overflow `Menu` (when `hasMoreMenuActions`): `ellipsis` on iOS 26+ / `ellipsis.circle` on iOS 17–25 (`manga_reader_more_menu`).
     - When trailing pill is absent, place a `Color.clear.frame(width: 44, height: 44)` balancing spacer so the center title stays visually centered.
   - `IOSMangaReaderBottomDock`:
     - Floating page callout pill above the dock (shown only when `!state.pages.isEmpty`): displays live page badge (`formatMangaReaderPageBadge` at rest, `"\(scrubPage + 1) / \(total)"` while scrubbing) + percentage (`"\(percent)%"`, `.white.opacity(0.68)`), `.backport.glassEffect(.regular, in: .capsule, fallbackBackground: .regularMaterial)`, scales cleanly (`isScrubbing ? 1.08 : 1.0`, animation nil when `reduceMotion`).
     - Dock `HStack(spacing: 10)` inside `GlassEffectContainer` (iOS 26+) clamped to `.frame(maxWidth: 640)`:
       - Leading 44×44 circular glass Chapters button (`list.bullet`, `manga_reader_chapters_button`, disabled/0.4 opacity when `!hasChapterDirectory`), hosting the iPad `.popover` for `IOSMangaReaderChapterListSheet` (`showsCloseButton: false`).
       - Center: when `!state.pages.isEmpty`, flexible 44 pt Liquid Glass capsule (`.regularInteractive`, `.capsule`, fallback `.regularMaterial`) holding `[left jump 32×32] [MangaReaderScrubberView(..., compactSpacing: true, onScrubbingChanged: ...)] [right jump 32×32]`; when `state.pages.isEmpty`, `Spacer(minLength: 0)`.
       - Trailing 44×44 circular glass Settings button (`slider.horizontal.3`, `manga_reader_settings_button`), hosting the iPad `.popover` for `IOSMangaReaderSettingsSheet` (`showsCloseButton: false`).
   - `IOSMangaReaderCollapsedPageBadge`: bottom-trailing lightweight capsule (`formatMangaReaderPageBadge`, `.white.opacity(0.86)`, `.backport.glassEffect(.regular, in: .capsule, fallbackBackground: .ultraThinMaterial)`, `allowsHitTesting(false)`, `manga_reader_collapsed_page_badge`).
2. **`appleApp/ios/UI/Screen/MangaReaderScreen.swift`**:
   - Add `@Environment(\.accessibilityReduceMotion) private var reduceMotion` and `@State private var settingsMeasuredHeight: CGFloat = 0`, `@State private var isScrubbing = false`, `@State private var scrubbingPageIndex = 0`.
   - Render `IOSMangaReaderEdgeScrims`, `IOSMangaReaderTopHudBar`, `IOSMangaReaderBottomDock` (gated on `hudVisible`, NOT `!state.pages.isEmpty`), and `IOSMangaReaderCollapsedPageBadge` with Reduce Motion-aware transitions.
   - Replace compact `.sheet` bodies with `IOSMangaReaderSettingsSheet(showsCloseButton: true, onDismiss: { showSettings = false }, onMeasuredHeightChange: { settingsMeasuredHeight = $0 })` using `.presentationDetents([.height(IOSMangaReaderSettingsSheet.clampedDetentHeight(measured: settingsMeasuredHeight, isWideViewport: isWideViewport))])` + `.presentationDragIndicator(.visible)`, and `IOSMangaReaderChapterListSheet(showsCloseButton: true, onDismiss: { showChapters = false }, onOpenExternalURL: onOpenExternalURL)` using `.presentationDetents([.medium, .large])` + `.presentationDragIndicator(.visible)`.
   - Preserve `IOSMangaReaderShareButtonVisiblePreferenceKey`, `imageTranslationErrorAlert`, `resolveActiveTranslationErrorMedia`, `resolveVisibleReadyPageTargets`, `pageContextMenuContent`, and `moreMenuContent`.

- [ ] **Step 4: Regenerate Xcode project and run chrome + chapter sheet + keyboard tests**

Run:
```bash
xcodegen generate --spec appleApp/project.yml && \
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSReaderBottomScrubberCapsuleAndWideViewportBounds \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSReaderApproachATopBarTranslationStatesAndEmptyPagesDockPopovers \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests/testIOSReaderChapterSheetMoreMenuAndSpreadPageActions
```
Expected: All 3 tests PASS.

- [ ] **Step 5: Commit**

```bash
git add appleApp/ios/UI/Screen/MangaReaderChromeViews.swift \
        appleApp/ios/UI/Screen/MangaReaderScreen.swift \
        appleApp/iosControllerTests/MangaReaderAndDetailTests.swift
git commit -m "feat(ios): implement Approach A Liquid Glass HUD, bottom dock, and native sheets in MangaReaderScreen"
```

---

### Task 6: Full Cross-Target Regression Verification

**Files:**
- Verify only (fix any failures discovered across iOS, macOS, and shared Kotlin test suites).

- [ ] **Step 1: Run the entire `MangaReaderPresenterTest` suite in `shared`**

Run: `./gradlew :shared:jvmTest --tests "dev.dimension.flare.ui.presenter.manga.MangaReaderPresenterTest"`
Expected: BUILD SUCCESSFUL, 0 failures.

- [ ] **Step 2: Run the entire `MangaReaderAndDetailTests` suite on iOS Simulator**

Run:
```bash
xcodegen generate --spec appleApp/project.yml && \
xcodebuild test -project appleApp/Flare.xcodeproj -scheme TimelineControllerTests \
  -destination "platform=iOS Simulator,id=E04D68CD-440F-4054-8374-A5738A185843" \
  -only-testing:TimelineControllerTests/MangaReaderAndDetailTests
```
Expected: TEST SUCCEEDED, all manga reader & detail tests pass.

- [ ] **Step 3: Run `MacTimelineTests/MangaScreenTests` on macOS to verify shared `FlareAppleUI` compatibility**

Run:
```bash
xcodebuild test -project appleApp/Flare.xcodeproj -scheme MacTimelineTests \
  -destination "platform=macOS" \
  -only-testing:MacTimelineTests/MangaScreenTests
```
Expected: TEST SUCCEEDED, all macOS manga screen tests pass.

- [ ] **Step 4: Check `git status` and `git diff --stat master...HEAD` to ensure no stray files or unintended edits**

Run: `git status -sb && git log --oneline master..HEAD`
Expected: Clean working tree, focused commits covering spec, plan, and Tasks 1–5.
