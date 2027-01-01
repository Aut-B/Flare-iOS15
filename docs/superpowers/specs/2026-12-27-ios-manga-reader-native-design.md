# iOS Manga Reader Native Redesign, Instant Tap Turning & Preload/Cache Overhaul

**Date:** 2026-12-27
**Status:** Approved
**Branch:** `ios_manga_reader_native`

---

## 1. Intent & Why

The current iOS manga reader (`MangaReaderScreen.swift`, `MangaReaderCanvas.swift`, and shared views in `MangaDetailComponents.swift`) works functionally, but feels rough and sluggish in daily reading compared to iOS native reading apps and Flare's freshly redesigned iOS manga detail screen (`MangaDetailScreen.swift`, `MangaDetailHeroViews.swift`, `MangaDetailChapterViews.swift`):

1. **Visual roughness & inconsistency**: The top HUD is three stretched/competing capsules floating without edge scrims over bright white manga pages; top and bottom bars use mismatched glass treatments; the iPhone settings sheet shows a 70%-empty `.medium` void; the chapter list still uses the older generic list layout and FontAwesome icons instead of the new Inset Grouped + SF Symbols style; boundary cards duplicate the chapter title.
2. **Sluggish tap page turns**: `SpatialTapGesture(count: 2).exclusively(before: SpatialTapGesture(count: 1))` forces an ~300 ms double-tap disambiguation delay on every single tap, and `pagedStepForward`/`pagedStepBackward` animate turns with a 0.22 s slide, making rapid reading feel laggy and prone to accidental zoom.
3. **Hard-to-tap error/boundary buttons**: Retry buttons in `ReaderPageErrorView` and CTA buttons in `MangaBoundaryCardView` sit inside a `UIScrollView` (`delaysContentTouches = true`) wrapped by parent `.mangaZoneTap` gestures, which frequently intercept taps and toggle the HUD instead of firing the button.
4. **Frequent loading stalls despite caching**: `mangaPrefetchMedia` keys a SwiftUI `.task(id:)` on the concatenated prefetch list so every single page turn cancels in-flight downloads for upcoming pages; the shared presenter only resolves/prefetches 3 pages ahead (and 0 behind); and even when a page is already in Kingfisher's memory cache, `ReaderPageCell` + `NetworkImage` still perform an async `prepare()`, async cache check, `ProgressView` overlay, and 0.25 s fade-in.

The goal is a cohesive, genuinely native iOS manga reading experience—visually grounded in Apple Books / iOS 26 Liquid Glass ergonomics (with clean iOS 17–25 material fallbacks) and paired with instant, zero-delay page turns and flicker-free preloaded rendering.

---

## 2. Goals, Non-Goals, and Anti-Goals

### Goals
- **Native iOS Reader Chrome (Approach A)**: Clean minimal top bar (circular back button, borderless centered two-line title, compact trailing pill for translation + overflow menu) + edge scrims + one-handed bottom dock (Chapters circular button, centered scrubber capsule with adjacent-chapter jump buttons, Reader Settings circular button) + floating page callout pill above the scrubber.
- **Native iOS Reader Sheets & States**: Content-fitting adaptive Reader Settings sheet with visual direction cards; Inset Grouped Chapter Directory sheet matching the redesigned iOS Manga Detail screen (SF Symbols, native `Menu` group selector, progress metadata); de-duplicated Boundary cards; informative page loading and elevated error cards.
- **Zero-Delay, Zero-Animation Tap Page Turning**: Left/right 30% zones turn pages immediately on touch-up (0 ms double-tap wait, no slide animation); center 40% retains double-tap zoom (and double-tap anywhere resets zoom when already zoomed); manual swipe retains physical paging; webtoon tap-stepping also jumps without animation.
- **Effortless Error & Boundary Button Tapping**: Interactive error and boundary card buttons reliably trigger on the first tap without being swallowed by canvas tap gestures or `UIScrollView` touch delays.
- **Smooth Preloading & Frame-0 Cached Rendering**: Rolling per-key prefetch queue that never aborts still-needed downloads on page turns, background image pre-decoding, widened shared presenter deferred-page resolution window, synchronous Kingfisher memory-cache rendering on frame 0 (no spinner/fade), and tuned iOS memory cache configuration.

### Non-Goals
- Redesigning macOS, Android, or Web reader UI, or modifying `compose-ui` or `feature/plugin` (macOS shares `MangaReaderCanvas`, `MangaBoundaryCardView`, and `MangaReaderPrefetcher`, so shared reliability/preload/instant-turn improvements benefit macOS cleanly without breaking macOS-specific chrome or `MacTimelineTests`).
- Adding new persisted reader preferences not in `MangaReaderPresenter.State` (e.g., paper background themes, brightness sliders, custom tap-zone percentages, or offline chapter downloads).
- Modifying the Manga Detail screen.

### Anti-Goals
- Breaking manual horizontal swipe paging, pinch-to-zoom, pan-while-zoomed, long-press page context menus, or hardware keyboard navigation (`IOSReaderKeyCommandViewController` 11 commands and Escape overlay/zoom/back priority).
- Breaking RTL vs LTR mirroring on double-page spreads, tap zones, scrubber direction, or adjacent chapter navigation.
- Causing `LazyHStack` scroll-offset drift, single-frame jumps back to previous pages, or memory exhaustion on long chapters.
- Breaking existing macOS tests (`MacTimelineTests`) or leaving iOS tests out of sync with the redesigned chrome.

---

## 3. Constraints

- **Platform & Toolchain**: iOS 17.0+ deployment target, macOS 14.0+ shared targets (`FlareAppleCore` / `FlareAppleUI`), Swift 6.3 (`SWIFT_DEFAULT_ACTOR_ISOLATION = MainActor` on `iOS` target; `nonisolated` in test targets), XcodeGen (`appleApp/project.yml` auto-includes `appleApp/ios/**` and `appleApp/Shared/FlareAppleCore/Sources/FlareAppleUI/**`).
- **Liquid Glass Compatibility**: Use `SwiftUIBackports` (`.backport.glassEffect(...)`, `.glassEffectContainer()` on iOS 26+ with `.regularMaterial` fallback on iOS 17–25; `ellipsis` SF Symbol on iOS 26+ vs `ellipsis.circle` on iOS 17–25, matching `MangaDetailScreen.swift`).
- **Shared Presenter Contract**: `MangaReaderPresenter.State` in `shared/.../MangaReaderPresenter.kt` drives all platforms. Widening its resolution/prefetch windows must keep `MangaReaderPresenterTest.kt` green (updating exact window assertions where intentionally widened) and preserve challenge/retry isolation semantics.
- **Test & Accessibility Contracts**: Preserve `IOSMangaReaderShareButtonVisiblePreferenceKey`, `MangaChapterFramesPreferenceKey`, `MangaReaderScrubberFramesPreferenceKey`, `MangaReaderPageFramesPreferenceKey`, `MangaReaderRetryPageIdsPreferenceKey`, and existing `accessibilityIdentifier`s (updating layout assertions in `MangaReaderAndDetailTests.swift` where Approach A intentionally changes bottom dock geometry).
- **Accessibility**: Support Dynamic Type, VoiceOver labels/values, and `accessibilityReduceMotion` (no sliding/scaling motion when Reduce Motion is enabled).

---

## 4. Approaches Considered

Three concrete approaches were compared with interactive side-by-side iPhone mockups in the browser:

1. **Approach A — Apple Books / iOS 26 Floating Liquid Glass HUD + Single-Hand Bottom Dock (Selected)**
   - Keeps `.toolbar(.hidden, for: .navigationBar)` for flicker-free full-screen dark canvas.
   - Adds soft top/bottom edge scrims, removes the stretched top title dropdown pill in favor of a borderless centered two-line title, trims the trailing top pill to Translate + More, and places Chapters (`list.bullet`) and Reader Settings (`slider.horizontal.3`) as independent circular glass buttons flanking the bottom scrubber capsule, with a floating page callout pill above the scrubber.
   - Adds dedicated iOS-native adaptive Settings and Inset Grouped Chapter sheets matching the redesigned Manga Detail screen.
   - *Trade-off*: Slightly more iOS-specific UI code (separate sheet views from macOS), but yields the cleanest native iOS 26 look, best one-handed ergonomics on large iPhones, and zero safe-area jump when toggling HUD.

2. **Approach B — Classic Top-Anchored Entry Points + Pure Scrubber Bottom Bar (Rejected)**
   - Keeps Chapters on the top title and Settings in the top-right pill while refining glass styling, scrims, and sheets.
   - *Trade-off*: Minimal muscle-memory shift and simplest bottom bar, but leaves high-frequency Chapters and Settings controls hard to reach one-handed at the top of large iPhones.

3. **Approach C — System `NavigationBar` + `.toolbar` Chrome (Rejected)**
   - Restores system `.navigationBar` and `.toolbar`, toggling visibility with `hudVisible`.
   - *Trade-off*: Native navigation bar and system back gesture out of the box, but visually heavier over a dark full-screen manga canvas and prone to safe-area layout jitter on iOS 17–26 when toggling bar visibility.

**Selection**: User selected **Approach A** after comparing all three mockups visually.

---

## 5. Detailed Design

### 5.1 Part 1 — iOS Native UI (Approach A)

#### A. Full-Screen Canvas & Edge Scrims
- Canvas remains pure black (`Color.black.ignoresSafeArea()`), `.preferredColorScheme(.dark)`, `.toolbar(.hidden, for: .navigationBar)`, `.toolbar(.hidden, for: .tabBar)`, `.statusBarHidden(!hudVisible)`, `.persistentSystemOverlays(hudVisible ? .automatic : .hidden)`.
- When `hudVisible` is `true`, render non-interactive (`allowsHitTesting(false)`) vertical edge gradient scrims behind the HUD bars:
  - Top scrim: black ~68% at top edge fading cleanly to 0% over ~115 pt (extending into top safe area).
  - Bottom scrim: black ~74% at bottom edge fading cleanly to 0% over ~145 pt (extending into bottom safe area).
- HUD enter/exit transition uses smooth opacity + subtle edge shift (opacity-only when `accessibilityReduceMotion` is enabled).

#### B. Minimal Top HUD Bar (`MangaReaderScreen.swift`)
- Layout: `HStack(spacing: 10)` inside a `GlassEffectContainer` (on iOS 26+, plain container on older iOS) with `.safeAreaPadding([.top, .horizontal])`.
- **Leading**: 44×44 circular glass back button (`chevron.backward`, `.font(.body.weight(.semibold))`, `.backport.glassEffect(.regularInteractive, in: .circle, fallbackBackground: .regularMaterial)`, `accessibilityIdentifier("manga_reader_back")`).
- **Center**: Borderless centered two-line title button (no capsule background):
  - Line 1: `state.chapterTitle` (`.subheadline.weight(.semibold)`, `.white`, `lineLimit(1)`).
  - Line 2 (when `!state.mangaTitle.isEmpty`): `state.mangaTitle` (`.caption2`, `.white.opacity(0.76)`, `lineLimit(1)`).
  - Subtle dark text shadow for legibility over bright panels.
  - Tapping opens the chapter directory if `hasChapterDirectory` (secondary convenient entry point alongside the bottom dock Chapters button; disabled when no chapter directory exists).
- **Trailing**: Compact trailing glass pill (`.backport.glassEffect(.regularInteractive, in: .capsule, fallbackBackground: .regularMaterial)`), omitted cleanly (replaced by a 44 pt balancing spacer so the center title stays visually centered) if neither translation nor more actions are available:
  - **Translation button** (shown when `currentReadyPage` supports `state.imageTranslation.canToggle(media:)`):
    - When `item.loading`: shows `ProgressView().controlSize(.small).tint(.white)` inside the 44×44 slot (disabled).
    - When `item.showingTranslated`: highlights with accent tint (e.g., `Color.accentColor` foreground or subtle tinted circular highlight inside the pill) so the active translated state is immediately visible.
    - Default state: white `Image(systemName: "translate")`.
    - Accessibility label reflects current action (`Show original` / `Show translation` / `Translate image`).
  - **Overflow `Menu`** (shown when `hasMoreMenuActions`):
    - Icon: `ellipsis` on iOS 26+, `ellipsis.circle` on iOS 17–25 (`accessibilityIdentifier("manga_reader_more_menu")`).
    - Contents unchanged functionally: Save (single or per-page `(P1)`/`(P2)` in double-page spread), Share (same), Translate again, Open in browser.
    - No loose non-Menu `UIButton`s in the top bar; continues reporting `IOSMangaReaderShareButtonVisiblePreferenceKey`.

#### C. Single-Hand Bottom Dock & Floating Page Callout (`MangaReaderScreen.swift`)
- Shown whenever `hudVisible` is `true` (including while a chapter is loading, failed, or locked so Chapters and Settings remain reachable and iPad `.popover` anchors never unmount), centered with `.frame(maxWidth: 640)`, `.padding(.horizontal, 16)`, `.padding(.bottom, 12)`. *(Design call settled during review to keep chapter switching, settings, and iPad popover anchors reliable when `state.pages.isEmpty`.)*
- **Floating Page Callout Pill** (shown only when `!state.pages.isEmpty`, positioned directly above the dock row, `spacing: 8`):
  - Displays the live page indicator (`formatMangaReaderPageBadge` at rest; live scrubbing target `"\(scrubPage + 1) / \(total)"` while dragging the slider) plus compact percentage (`"\(percent)%"`, muted `.white.opacity(0.68)`, `.monospacedDigit()`).
  - Styled with `.backport.glassEffect(.regular, in: .capsule, fallbackBackground: .regularMaterial)`.
  - While actively scrubbing (`isScrubbing == true`), smoothly emphasizes (slightly larger scale/padding and brighter contrast, respecting Reduce Motion) so the user's thumb on the slider never hides the page number.
- **Bottom Dock Row** (`HStack(spacing: 10)` inside `GlassEffectContainer` on iOS 26+):
  - **Leading Chapters button**: 44×44 circular glass button (`Image(systemName: "list.bullet")`, `.backport.glassEffect(.regularInteractive, in: .circle, fallbackBackground: .regularMaterial)`, `accessibilityIdentifier("manga_reader_chapters_button")`, disabled/dimmed when `!hasChapterDirectory`).
    - On iPad (`horizontalSizeClass == .regular`), anchors `.popover` presenting `IOSMangaReaderChapterListSheet`—and stays mounted whenever `hudVisible` is `true`, so tapping either the top title or this button always has a live popover anchor even on locked/loading/error chapters.
    - On compact width (`!= .regular`), toggles the compact chapter `.sheet`.
  - **Center Scrubber Capsule** (rendered when `!state.pages.isEmpty`; replaced by `Spacer(minLength: 0)` when `state.pages.isEmpty` so the Chapters & Settings circles remain anchored cleanly at opposite bottom corners without obscuring loading/locked/error states): Flexible width (`frame(maxWidth: .infinity)`), 44 pt min height, unified `.backport.glassEffect(.regularInteractive, in: .capsule, fallbackBackground: .regularMaterial)` (replacing the mismatched gray `.tinted(.systemGroupedBackground)`):
    - Leading jump button (`backward.end.fill`, 32×32, bound to `leftTarget` respecting RTL/LTR).
    - `MangaReaderScrubberView` (with RTL/LTR `.layoutDirection` mirroring, haptic `.sensoryFeedback(.selection, trigger: displayedPage)`, reporting scrubbing state via optional binding/callback so the floating callout pill tracks live drags without jitter, and continuing to publish `MangaReaderScrubberFramesPreferenceKey` and `manga_reader_page_slider`).
      - *Builder note on compact width*: Inside the center capsule on narrow iPhones (where the capsule is ~253 pt wide), keep current/total labels compact (`.caption2.monospacedDigit()`, tight spacing 6 pt) so `UISlider` retains comfortable thumb travel (> 110 pt) while still satisfying RTL/LTR frame alignment and VoiceOver contracts.
    - Trailing jump button (`forward.end.fill`, 32×32, bound to `rightTarget` respecting RTL/LTR).
  - **Trailing Settings button**: 44×44 circular glass button (`Image(systemName: "slider.horizontal.3")`, `.backport.glassEffect(.regularInteractive, in: .circle, fallbackBackground: .regularMaterial)`, `accessibilityIdentifier("manga_reader_settings_button")`).
    - On iPad (`horizontalSizeClass == .regular`), anchors `.popover` presenting `IOSMangaReaderSettingsSheet`.
    - On compact width (`!= .regular`), toggles the compact adaptive settings `.sheet`.
- **Collapsed Page Badge** (when `!hudVisible && !state.pages.isEmpty`):
  - Bottom-trailing compact capsule (`formatMangaReaderPageBadge(state:)`, `.caption2.monospacedDigit()`, `.white.opacity(0.86)`, `.backport.glassEffect(.regular, in: .capsule, fallbackBackground: .ultraThinMaterial)`, `.padding(.trailing, 16).padding(.bottom, 12)`, `allowsHitTesting(false)`, `accessibilityIdentifier("manga_reader_collapsed_page_badge")`).

#### D. iOS-Native Adaptive Reader Settings Sheet (`IOSMangaReaderSettingsSheet`)
- Lives in `appleApp/ios/UI/Screen/` (leaving shared `MangaReaderSettingsView` in `FlareAppleUI` intact for macOS and existing shared tests).
- Presented in dark color scheme (`.preferredColorScheme(.dark)`).
- Structure:
  - `NavigationStack` with `.navigationTitle(manga_reader_settings)` (`.inline`) and, when presented as a compact sheet, a trailing circular `xmark` close button in `.toolbar` (omitted when presented in an iPad `.popover`).
  - **Reading Direction Section**: Section header (`manga_reader_direction`), followed by 3 equal-width visual cards in an `HStack(spacing: 10)`:
    - Right to Left (`manga_reader_direction_rtl`): directional SF Symbol composition + short label.
    - Left to Right (`manga_reader_direction_ltr`): directional SF Symbol composition + short label.
    - Webtoon (`manga_reader_direction_webtoon`): vertical scroll SF Symbol composition + short label.
    - Selected state uses `Color.accentColor.opacity(0.18)` fill + `Color.accentColor` 1.5 pt stroke + primary label + `.sensoryFeedback(.selection, trigger: state.direction)`.
    - Unselected state uses `Color(.secondarySystemGroupedBackground)` surface.
  - **Wide-Viewport Layout Section** (Inset Grouped card, rendered only when `isWideViewport` matches current business rules):
    - When `state.direction != .webtoon`: `Double-page spread` toggle (`manga_reader_double_spread_toggle`), plus `Single cover page` toggle (`manga_reader_single_cover_toggle`) when `state.doublePageSpread` is `true`, separated by a hairline inset divider.
    - When `state.direction == .webtoon`: `Constrain webtoon width` toggle (`manga_reader_webtoon_constrain_width_toggle`).
- **Dynamic Content-Fitting Height (Compact Sheet)**:
  - Measures rendered sheet content height via `.onGeometryChange` and binds `.presentationDetents([.height(clampedHeight)])` (clamped to e.g. `200...480`, with sensible initial estimate based on `isWideViewport` so the sheet opens smoothly without jumping) + `.presentationDragIndicator(.visible)`. Eliminates the empty dark void on narrow iPhones.
  - On iPad popover: fixed comfortable ideal width (~340 pt), content-fitting height.

#### E. iOS-Native Chapter Directory Sheet (`IOSMangaReaderChapterListSheet`)
- Lives in `appleApp/ios/UI/Screen/` (leaving shared `MangaReaderChapterListView` intact for macOS and existing shared tests).
- Presented in dark color scheme (`.preferredColorScheme(.dark)`), `.presentationDetents([.medium, .large])`, `.presentationDragIndicator(.visible)` on compact sheet; `frame(minWidth: 340, idealWidth: 380, minHeight: 420, maxHeight: 560)` on iPad popover.
- Structure (visually unified with `MangaDetailChapterViews.swift`):
  - `NavigationStack` with inline title (`"\(chaptersTitle) (\(state.chapterItems.count))"` or title + count), `.toolbar`:
    - When `state.chapterGroups.count > 1`: native `Menu` picker displaying selected group with `chevron.up.chevron.down` (matching `IOSMangaChaptersHeaderView`, preserving `manga_reader_chapter_group_<id>` IDs); when there is 1 titled group, show a compact secondary capsule header above the list.
    - Sort toggle button (`arrow.up.arrow.down`, `.sensoryFeedback(.selection, trigger: state.chapterSortDescending)`, `accessibilityIdentifier("manga_reader_chapter_sort_toggle")`).
    - Compact sheet includes a trailing `xmark` Close button; iPad popover omits it.
  - **Inset Grouped Chapter List**:
    - `ScrollViewReader` + `ScrollView` over `Color(.systemGroupedBackground)` with continuous 18 pt top/bottom corners on the chapter card stack (`UnevenRoundedRectangle`), `Color(.secondarySystemGroupedBackground)` row fill, and 0.5 pt leading-indented (44 pt) separators between rows—identical visual craft to `IOSMangaChapterRowView`.
    - Row content uses pure SF Symbols in an 18×18 leading slot:
      - Current chapter: 8 pt `Color.accentColor` circle dot + semibold accent title.
      - Locked chapter: `lock.fill` + secondary title.
      - Read chapter (non-current): `checkmark.circle.fill` + secondary title.
      - Unread chapter: empty leading slot + primary title.
    - Metadata row joins non-empty `subtitle`, unread resume page (`"Page %lld"` in accent color when `!item.isRead && item.lastPageIndex > 0`), and `uploadedAt` with `·` separators.
    - Trailing subtle `chevron.right` on unlocked rows.
    - Auto-scrolls to `state.activeChapterId` (`anchor: .center`) on appear and on `activeChapterId` / `selectedChapterGroupId` change.
    - Preserves locked-chapter confirmation alert, `onOpenExternalURL` routing, `MangaChapterFramesPreferenceKey`, and `manga_reader_chapter_row_<id>`.

#### F. Refined Boundary Cards, Page Loading, and Error Views (`FlareAppleUI`)
- **`MangaBoundaryCardView`** (`MangaDetailComponents.swift`):
  - Replace FontAwesome lock with SF Symbol `lock.fill`; use `book.pages.fill` inside a subtle circular accent badge for unlocked boundaries.
  - Remove duplicated chapter title: eyebrow displays directional label (`manga_reader_previous_chapter` / `manga_reader_next_chapter`—"Previous chapter" / "Next chapter"), headline displays `chapter.title` once.
  - Surface: rounded card (`cornerRadius: 22`, `.continuous`), `.ultraThinMaterial` fill, subtle `0.5 pt` white 12% stroke.
  - CTA button: `.buttonStyle(.borderedProminent)`, `.buttonBorderShape(.capsule)`, `.controlSize(.large)`, preserving existing `actionIdentifier` (`manga_boundary_prev_action`, `manga_boundary_next_action`, `manga_locked_chapter_open`).
- **`ReaderPageCell` Loading Placeholder** (`MangaReaderCanvas.swift`):
  - When no `previewUrl` is present, show a subtle dark elevated canvas (`Color.white.opacity(0.04)`) with the 1-indexed page number (`"\(page.index + 1)"`, `.title2.weight(.light).monospacedDigit()`, `.white.opacity(0.28)`) stacked cleanly above a small `ProgressView().tint(.white.opacity(0.75))`.
- **`ReaderPageErrorView`** (`MangaReaderCanvas.swift`):
  - Centered elevated translucent card (`maxWidth: 320`, `cornerRadius: 22`, `.ultraThinMaterial` + subtle 0.5 pt border) with SF Symbol (`exclamationmark.triangle.fill` or `exclamationmark.shield.fill` for challenge errors), localized title/message, and large capsule `.borderedProminent` primary button (`.controlSize(.large)`, min height 44 pt) + optional capsule `.bordered` secondary retry button for challenge flows. Preserves existing `accessibilityIdentifier`s and `MangaReaderRetryPageIdsPreferenceKey`.

---

### 5.2 Part 2 — Instant Zero-Delay Tap Turning & Error Button Fix

#### A. UIKit Zone-Aware Tap Gesture Engine (iOS)
Replace SwiftUI's `.mangaZoneTap` (`SpatialTapGesture(count: 2).exclusively(before: SpatialTapGesture(count: 1))`) on iOS with a UIKit gesture bridge (`IOSMangaZoneTapBridge`) attached to the canvas/slot/webtoon container:

1. **Two `UITapGestureRecognizer`s with delegate arbitration**:
   - `singleTap` (`numberOfTapsRequired = 1`, `cancelsTouchesInView = false`)
   - `doubleTap` (`numberOfTapsRequired = 2`, `cancelsTouchesInView = false`)
2. **Zone-based zero-delay routing (`UIGestureRecognizerDelegate`)**:
   - Let `fraction = locationInCanvas.x / max(canvasWidth, 1)`.
   - **When `!isZoomed`**:
     - `fraction < 0.30 || fraction > 0.70` (left/right flip zones): `gestureRecognizer(doubleTap, shouldReceive: touch)` returns `false`. Because `doubleTap` never activates on edge touches, `singleTap` does NOT wait for `doubleTap` to fail and fires **immediately on touch-up (0 ms delay)**, calling `controller.handleTap(at:in:)`. Rapid consecutive edge taps flip pages cleanly without ever zooming.
     - `0.30 <= fraction <= 0.70` (center HUD zone): `doubleTap` receives the touch, and `gestureRecognizer(singleTap, shouldRequireFailureOf: doubleTap)` returns `true`. Single tap toggles HUD; double tap invokes `onDoubleTap(location)` to zoom to `2.5x`.
   - **When `isZoomed == true`**:
     - `doubleTap` receives touches across the entire viewport (`0.0 ... 1.0`) so double-tapping anywhere zooms back out to `1.0x`, and `singleTap` waits for `doubleTap` failure.
   - **macOS**: Keeps existing SwiftUI `SpatialTapGesture` path (macOS trackpad/mouse clicks are separate from iOS touch delay).
3. **Interactive Control & Error/Boundary Card Yielding (Fixes Hard-to-Tap Retry Buttons)**:
   - On iOS, set `scrollView.delaysContentTouches = false` when attaching in both `PagerScrollInteractionTracker.attach(to:)` and `WebtoonScrollController.attach(to:)` so SwiftUI buttons inside `ScrollView` receive touch-down immediately.
   - Introduce `MangaReaderInteractiveFramesPreferenceKey` (reporting global or `"manga_reader_canvas"` `CGRect`s of interactive card surfaces: `ReaderPageErrorView` card, `MangaBoundaryCardView` card, and `ListErrorView`).
   - In `IOSMangaZoneTapBridge`'s `gestureRecognizer(_:shouldReceive: touch)`:
     - Return `false` if `touch.view` (or any superview up to the canvas view) is a `UIControl`.
     - Return `false` if `touch.location(in: canvas)` lies inside any currently reported interactive card `CGRect` (with a small ~6 pt touch-forgiveness expansion around the card/button).
   - Result: Tapping anywhere on an error retry card or chapter boundary card bypasses canvas tap recognizers completely and fires the SwiftUI `Button` on the very first tap. Tapping outside the card (e.g., left/right 30% edges to skip past a failed page, or above/below the card to toggle HUD) still works normally.

#### B. Zero-Animation Tap Page Turns
- In `MangaPagedCanvas`:
  - Update `controller.pagedStepForward` and `controller.pagedStepBackward` to call `scrollProgrammatically(to: ..., animated: false, scrollProxy: scrollProxy)`.
  - Inside `scrollProgrammatically(to:animated:scrollProxy:)` when `animated == false`: after updating `activePagerPage` and calling `scrollProxy?.scrollTo(clamped, anchor: .leading)` inside a `Transaction(disablesAnimations: true)`, immediately invoke `interactionTracker.alignScrollOffsetIfNeeded(pagerPage: clamped, totalPages: totalPagerPages, expectedWidth: viewportSize.width, isRtl: isRtl, isZoomed: isCurrentPageZoomed)` on iOS so `UIScrollView.setContentOffset(..., animated: false)` commits synchronously without waiting for SwiftUI's next layout pass.
- In `MangaWebtoonStrip`:
  - Update `controller.webtoonStepForward` and `controller.webtoonStepBackward` to call `scrollController.scrollByRawDeltaY(..., animated: false)` for instant tap stepping.
- Manual horizontal swiping in paged mode and vertical scrolling in webtoon mode remain completely unchanged and physically fluid.

---

### 5.3 Part 3 — Preload & Cache Pipeline Overhaul

#### A. Shared Presenter Deferred-Resolution Window Widening (`MangaReaderPresenter.kt`)
- Widen deferred page URL resolution (`syncResolutionWindow`) in `MangaReaderPresenter.kt` from `[-1 ... +3]` to `[-2 ... +6]` (`PAGE_RESOLVE_BEHIND = 2`, `PAGE_RESOLVE_AHEAD = 6`, priority order `[0, 1, 2, -1, 3, 4, 5, 6, -2]`).
- **Keep `resolveSemaphore = Semaphore(3)`** *(design call)*: `PluginExtraCapabilitiesV1.MangaAdapter` caps `manga.pageImage` at `MANGA_PAGE_IMAGE_MAX_WORKERS = 3` (`PluginRuntimePool.DEFAULT_MAX_WORKERS = 3`). Keeping the semaphore at `3` avoids extra JS runtime worker memory in `feature/plugin` while the widened `[-2 ... +6]` window keeps all 3 workers productively resolving upcoming pages well ahead of fast tapping and double-page spreads.
- **Keep `MangaReaderPresenter.prefetchMedia` at `[+1 ... +3]`** *(design call)*: Android/Desktop's `compose-ui` `PrefetchReaderMediaEffect` currently cancels and re-enqueues every item in `prefetchMedia` at `Size.ORIGINAL` on each page turn. Keeping `prefetchMedia` at `[+1 ... +3]` prevents any Android/Desktop decode-spike regression and keeps `compose-ui` out of scope, while Apple's `MangaReaderPrefetcher` drives its full `[-2 ... +6]` rolling download window directly from `state.pages`.
- Update `MangaReaderPresenterTest.kt` resolution-window assertions (`resolvedPageIds` / `Loading` boundary indices) to match `[-2 ... +6]` while `prefetchMedia` assertions remain at `[+1 ... +3]`.

#### B. Non-Cancelling Rolling Prefetcher (`MangaReaderPrefetcher` in `FlareAppleUI`)
- Replace `.mangaPrefetchMedia`'s `.task(id: taskKey)` (which cancels all in-flight downloads on every page change) with a `@MainActor` `MangaReaderPrefetcher` instance owned per `MangaReaderCanvas` via `@State`:
  - **Target set computation**: Computes ready `UiMediaImage` pages directly from `state.pages` around `state.currentPageIndex` in priority order (`+1, +2, +3, +4, +5, +6, -1, -2`, bounded by `state.pages.indices`), unioned with `state.prefetchMedia` (deduplicated by `cacheKey`).
  - **Per-key task management**:
    - Maintains `inFlight: [String: Task<Void, Never>]` and a bounded HTTP download concurrency limit (`4` simultaneous Kingfisher retrievals, independent of the JS resolver pool).
    - On each `update(targets:displayScale:revision:)`:
      - If `ProxyMediaImages.shared.revision` changed, cancel all tasks and clear cached preparation state.
      - Cancel ONLY tasks whose `cacheKey` is no longer in the target set.
      - Keep all still-needed in-flight tasks running uninterrupted!
      - Skip any target already present in `KingfisherManager.shared.cache.retrieveImageInMemoryCache(forKey: media.cacheKey)` (zero wasted work).
      - Enqueue missing targets in priority order (nearest forward page first, then nearest backward page) up to concurrency limit `4`.
  - **Pre-decoding & cache alignment**:
    - Calls `ProxyMediaImages.shared.retrieve(media, options: [.cacheOriginalImage, .backgroundDecode, .scaleFactor(displayScale)])` so images are downloaded, stored on disk, AND decoded into Kingfisher's memory cache on a background thread before the user turns to the page.
  - **Preparation caching in `ProxyMediaImages`**:
    - Cache resolved `(ProxyNetworkSnapshot, accountHeaders, downloader)` or prepared header signatures per `(ProxyRef, originHost, revision)` with short-lived reuse invalidated on `ProxyNetwork.shared.changes`, avoiding repeated Kotlin suspend round-trips on every page mount and prefetch item.
  - **Lifecycle**: `cancelAll()` called on `MangaReaderCanvas.onDisappear`.

#### C. Synchronous Frame-0 Memory-Cache Rendering (`ReaderPageCell` in `MangaReaderCanvas.swift`)
- For static image pages (`ready.displayed` is `UiMediaImage` and not GIF/Ugoira):
  - Check `KingfisherManager.shared.cache.retrieveImageInMemoryCache(forKey: ready.displayed.cacheKey)` synchronously in `ReaderPageCell` (plus handle local `file://` translated images synchronously via `UIImage(contentsOfFile:)` / `NSImage(contentsOfFile:)` when small/owned, or keep a `@State` loaded image).
  - **Cache hit fast path**:
    - Render `Image(uiImage: cachedImage).resizable().aspectRatio(contentMode: contentMode)` directly on **frame 0**—no `NetworkImage` async `prepare()`, no `ProgressView` spinner overlay, no placeholder flash, and no 0.25 s fade-in!
    - Call `state.onPageDimensionsLoaded(pageId:width:height:)` once for the cached image's pixel/point size via `onAppear` / `onChange` so spread & webtoon geometry stays accurate.
  - **Cache miss path** (disk hit or network download):
    - Pass `fadeDuration: 0` (add an optional `fadeDuration: TimeInterval? = nil` or `.noFade()` modifier to `NetworkImage` so existing timeline/gallery crossfades stay unaffected) to eliminate the 250 ms dissolve lag in the manga reader.
    - When `NetworkImage` completes (`onImageSize`), the image is now in Kingfisher's memory cache and displays immediately without flicker on subsequent revisits.

#### D. iOS Kingfisher Memory Cache Tuning (`MediaCacheMaintenance.swift`)
- In `MediaCacheMaintenance.configure()` on iOS, configure `cache.memoryStorage.config`:
  - `totalCostLimit`: `min(Int(ProcessInfo.processInfo.physicalMemory / 5), 192 * 1024 * 1024)` (up to 192 MB, bounded by 20% of physical RAM, automatically purged on iOS memory warning by Kingfisher).
  - `expiration`: `.seconds(15 * 60)` (15 minutes, preventing recently read chapter pages from expiring after Kingfisher's default 5 minutes).

---

## 6. Verification Plan (High-Level)

- **Shared Kotlin Unit Tests**: Run `./gradlew :shared:jvmTest --tests "*MangaReaderPresenterTest*"` confirming the widened `[-2 ... +6]` deferred-page resolution window, preserved `[+1 ... +3]` `prefetchMedia` contract (no `compose-ui` regression), and unchanged challenge/retry isolation.
- **iOS Controller & UI Tests**: Run `TimelineControllerTests` (`MangaReaderAndDetailTests`) covering:
  - Approach A top bar (no loose non-Menu buttons, translation loading/active state, `ellipsis` vs `ellipsis.circle`, `IOSMangaReaderShareButtonVisiblePreferenceKey`).
  - Approach A bottom dock (centered ≤ 640 pt across iPhone 393×852 and iPad 1024×1366 / 1366×1024, circular Chapters & Settings buttons, floating page callout pill, RTL/LTR scrubber mirroring, AND empty-pages state where Chapters & Settings buttons and iPad `.popover` anchors remain mounted while the scrubber/callout hide).
  - Adaptive `IOSMangaReaderSettingsSheet` (visual direction selection, wide vs narrow toggle visibility, content-fitting height) and `IOSMangaReaderChapterListSheet` (group menu, sort toggle, SF Symbols status, locked chapter alert, active-chapter scroll).
  - Zero-delay zone tap disambiguation (left/right 30% immediate fire without waiting for double-tap, center 40% double-tap zoom + HUD toggle, zoomed double-tap anywhere reset, zero-animation immediate `UIScrollView.contentOffset` jump).
  - Error & boundary button tap isolation (touch inside `ReaderPageErrorView` / `MangaBoundaryCardView` card frames yields canvas tap recognizer and invokes retry/open action directly).
  - Rolling `MangaReaderPrefetcher` (does not cancel still-in-window tasks across page turns, cancels out-of-window tasks, skips memory-cached keys, respects concurrency bound) and synchronous memory-cache hit rendering in `ReaderPageCell` (zero spinner on cached page).
- **macOS Regression Tests**: Run `MacTimelineTests` (`MangaScreenTests`) to verify shared `FlareAppleUI` changes (`MangaReaderCanvas`, `MangaBoundaryCardView`, `MangaReaderPrefetcher`, `NetworkImage`) remain 100% green on macOS.

---

## 7. Left to the Builder

- Exact SwiftUI animation timings/springs for HUD fade, scrim fade, and scrubbing callout emphasis.
- Exact visual styling details (gradient stop opacities, directional card SF Symbol composition, spacing fine-tuning within HIG bounds).
- File breakdown under `appleApp/ios/UI/Screen/` (e.g., splitting sheet/chrome views into `MangaReaderChromeViews.swift` / `MangaReaderSheetViews.swift` alongside `MangaReaderScreen.swift`) and localization string additions to `Localizable.xcstrings` if any new labels (such as standalone eyebrow `"Previous chapter"` / `"Next chapter"` without `%@`) are needed.
- Exact `ProxyMediaImages` preparation-cache key structure and thread-safety details under Swift 6.3 strict concurrency.
