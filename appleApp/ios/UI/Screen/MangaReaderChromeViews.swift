import FlareAppleCore
import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
import SwiftUI
import SwiftUIBackports
import UIKit

private extension BackportGlass {
    // Untinted glass still picks up white manga pages even in dark mode.
    static let readerTint = Color.black.opacity(0.55)
    static let readerControl = BackportGlass.tintedAndInteractive(color: readerTint, isEnabled: true)
    static let readerBadge = BackportGlass.tinted(readerTint)
}

struct IOSMangaReaderChromeFrames: Equatable {
    var edgeScrims: CGRect?
    var dock: CGRect?
    var chaptersButton: CGRect?
    var settingsButton: CGRect?
    var scrubberCapsule: CGRect?
    var translateButton: CGRect?
    var titleButton: CGRect?

    mutating func merge(_ next: IOSMangaReaderChromeFrames) {
        if let edgeScrims = next.edgeScrims { self.edgeScrims = edgeScrims }
        if let dock = next.dock { self.dock = dock }
        if let chaptersButton = next.chaptersButton { self.chaptersButton = chaptersButton }
        if let settingsButton = next.settingsButton { self.settingsButton = settingsButton }
        if let scrubberCapsule = next.scrubberCapsule { self.scrubberCapsule = scrubberCapsule }
        if let translateButton = next.translateButton { self.translateButton = translateButton }
        if let titleButton = next.titleButton { self.titleButton = titleButton }
    }
}

@MainActor
final class IOSMangaReaderChromeActionBridge {
    var openTitleChapters: (() -> Void)?
    var openDockChapters: (() -> Void)?
    var openSettings: (() -> Void)?
    private(set) var showChapters = false
    private(set) var showSettings = false

    func updateOverlayState(showChapters: Bool, showSettings: Bool) {
        self.showChapters = showChapters
        self.showSettings = showSettings
    }
}

struct IOSMangaReaderChromeFramesPreferenceKey: PreferenceKey {
    static let defaultValue = IOSMangaReaderChromeFrames()

    static func reduce(value: inout IOSMangaReaderChromeFrames, nextValue: () -> IOSMangaReaderChromeFrames) {
        value.merge(nextValue())
    }
}

struct IOSMangaReaderEdgeScrims: View {
    var body: some View {
        VStack(spacing: 0) {
            LinearGradient(
                colors: [.black.opacity(0.68), .clear],
                startPoint: .top,
                endPoint: .bottom
            )
            .frame(height: 115)

            Spacer(minLength: 0)

            LinearGradient(
                colors: [.clear, .black.opacity(0.74)],
                startPoint: .top,
                endPoint: .bottom
            )
            .frame(height: 145)
        }
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: IOSMangaReaderChromeFramesPreferenceKey.self,
                    value: IOSMangaReaderChromeFrames(edgeScrims: proxy.frame(in: .global))
                )
            }
            .allowsHitTesting(false)
        }
        .ignoresSafeArea()
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

struct IOSMangaReaderTopHudBar<MoreMenuContent: View>: View {
    let state: any MangaReaderPresenterState
    let currentReadyPage: PageMediaStatusReady?
    let hasChapterDirectory: Bool
    let hasMoreMenuActions: Bool
    let onBack: () -> Void
    let onOpenChapters: () -> Void
    var actionBridge: IOSMangaReaderChromeActionBridge?
    @ViewBuilder let moreMenuContent: () -> MoreMenuContent

    private var translationTarget: (ready: PageMediaStatusReady, item: ImageTranslationItem)? {
        guard let ready = currentReadyPage,
              state.imageTranslation.canToggle(media: ready.original)
        else {
            return nil
        }
        return (ready, state.imageTranslation.item(media: ready.original))
    }

    private var moreMenuSymbolName: String {
        if #available(iOS 26.0, *) {
            return "ellipsis"
        }
        return "ellipsis.circle"
    }

    private var titleAccessibilityLabel: String {
        if state.mangaTitle.isEmpty {
            return state.chapterTitle
        }
        return "\(state.chapterTitle), \(state.mangaTitle)"
    }

    static func translationAccessibilityLabel(for item: ImageTranslationItem) -> String {
        if item.showingTranslated {
            return FlareAppleUILocalization.string("Show original", fallback: "Show original")
        }
        if item.translated != nil {
            return FlareAppleUILocalization.string("Show translation", fallback: "Show translation")
        }
        return FlareAppleUILocalization.string("Translate image", fallback: "Translate image")
    }

    static func translationAccessibilityValue(for item: ImageTranslationItem) -> String {
        item.loading
            ? FlareAppleUILocalization.string("Translating image", fallback: "Translating image")
            : ""
    }

    static func isTranslationActive(for item: ImageTranslationItem) -> Bool {
        item.showingTranslated && !item.loading
    }

    var body: some View {
        let openTitleChaptersAction: () -> Void = {
            if hasChapterDirectory {
                onOpenChapters()
            }
        }
        return HStack(spacing: 10) {
            Button(action: onBack) {
                Image(systemName: "chevron.backward")
                    .font(.body.weight(.semibold))
                    .frame(width: 44, height: 44)
                    .contentShape(Circle())
                    .accessibilityHidden(true)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("manga_reader_back")
            .accessibilityLabel(
                Text(verbatim: FlareAppleUILocalization.string("Back", fallback: "Back"))
            )
            .backport
            .glassEffect(.readerControl, in: .circle, fallbackBackground: .regularMaterial)

            Button(action: openTitleChaptersAction) {
                VStack(alignment: .center, spacing: 1) {
                    Text(verbatim: state.chapterTitle)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                    if !state.mangaTitle.isEmpty {
                        Text(verbatim: state.mangaTitle)
                            .font(.caption2)
                            .foregroundStyle(.white.opacity(0.76))
                            .lineLimit(1)
                    }
                }
                .multilineTextAlignment(.center)
                .shadow(color: .black.opacity(0.55), radius: 4, y: 1)
                .frame(maxWidth: .infinity, minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!hasChapterDirectory)
            .background {
                GeometryReader { proxy in
                    Color.clear.preference(
                        key: IOSMangaReaderChromeFramesPreferenceKey.self,
                        value: IOSMangaReaderChromeFrames(titleButton: proxy.frame(in: .global))
                    )
                }
                .allowsHitTesting(false)
            }
            .accessibilityIdentifier("manga_reader_title_chapters_button")
            .accessibilityLabel(Text(verbatim: titleAccessibilityLabel))
            .accessibilityHint(
                hasChapterDirectory
                    ? Text(
                        verbatim: FlareAppleUILocalization.string(
                            "manga_reader_chapters",
                            fallback: "Chapters"
                        )
                    )
                    : Text(verbatim: "")
            )

            if translationTarget != nil || hasMoreMenuActions {
                HStack(spacing: 0) {
                    if let target = translationTarget {
                        translationButton(ready: target.ready, item: target.item)
                    }

                    if hasMoreMenuActions {
                        Menu {
                            moreMenuContent()
                        } label: {
                            Image(systemName: moreMenuSymbolName)
                                .font(.body)
                                .imageScale(.large)
                                .frame(width: 44, height: 44)
                                .contentShape(Rectangle())
                                .accessibilityHidden(true)
                        }
                        .accessibilityIdentifier("manga_reader_more_menu")
                        .accessibilityLabel(
                            Text(verbatim: FlareAppleUILocalization.string("more", fallback: "More"))
                        )
                    }
                }
                .padding(.horizontal, translationTarget != nil && hasMoreMenuActions ? 2 : 0)
                .backport
                .glassEffect(.readerControl, in: .capsule, fallbackBackground: .regularMaterial)
            } else {
                Color.clear
                    .frame(width: 44, height: 44)
                    .accessibilityHidden(true)
            }
        }
        .buttonStyle(.plain)
        .backport
        .glassEffectContainer()
        .foregroundStyle(.white)
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .onAppear {
            actionBridge?.openTitleChapters = openTitleChaptersAction
        }
        .onChange(of: hasChapterDirectory) { _, _ in
            actionBridge?.openTitleChapters = openTitleChaptersAction
        }
    }

    private func translationButton(ready: PageMediaStatusReady, item: ImageTranslationItem) -> some View {
        Button {
            state.imageTranslation.toggle(media: ready.original)
        } label: {
            ZStack {
                if item.loading {
                    ProgressView()
                        .controlSize(.small)
                        .tint(.white)
                        .accessibilityHidden(true)
                } else {
                    Image(systemName: "translate")
                        .font(.body)
                        .imageScale(.medium)
                        .foregroundStyle(item.showingTranslated ? Color.accentColor : Color.white)
                        .accessibilityHidden(true)
                }
            }
            .frame(width: 36, height: 36)
            .background {
                if item.showingTranslated && !item.loading {
                    Circle()
                        .fill(Color.accentColor.opacity(0.24))
                }
            }
            .frame(width: 44, height: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(item.loading)
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: IOSMangaReaderChromeFramesPreferenceKey.self,
                    value: IOSMangaReaderChromeFrames(translateButton: proxy.frame(in: .global))
                )
            }
            .allowsHitTesting(false)
        }
        .accessibilityIdentifier("manga_reader_translate_button")
        .accessibilityLabel(Text(verbatim: Self.translationAccessibilityLabel(for: item)))
        .accessibilityValue(Text(verbatim: Self.translationAccessibilityValue(for: item)))
        .accessibilityAddTraits(item.showingTranslated && !item.loading ? .isSelected : [])
    }
}

struct IOSMangaReaderBottomDock: View {
    let state: any MangaReaderPresenterState
    let isWideViewport: Bool
    let hasChapterDirectory: Bool
    let horizontalSizeClass: UserInterfaceSizeClass?
    let reduceMotion: Bool
    @Binding var showChapters: Bool
    @Binding var showSettings: Bool
    @Binding var isScrubbing: Bool
    @Binding var scrubbingPageIndex: Int
    @Binding var settingsMeasuredHeight: CGFloat
    let onOpenExternalURL: ((String) -> Void)?
    var actionBridge: IOSMangaReaderChromeActionBridge?

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var scrubberCapsuleWidth: CGFloat = 0

    static func showsInlineChapterJumpButtons(capsuleWidth: CGFloat, isAccessibilitySize: Bool) -> Bool {
        !isAccessibilitySize && capsuleWidth >= 244
    }

    static func pageCalloutPercent(
        state: any MangaReaderPresenterState,
        isScrubbing: Bool,
        scrubbingPageIndex: Int
    ) -> Int {
        let total = state.pages.count
        let clampedPage = min(max(isScrubbing ? scrubbingPageIndex : Int(state.currentPageIndex), 0), max(total - 1, 0))
        let percentPage: Int
        if !isScrubbing && state.direction != .webtoon,
           state.slots.indices.contains(Int(state.currentSlotIndex)),
           let doubleSlot = state.slots[Int(state.currentSlotIndex)] as? ReaderSlotDouble {
            percentPage = min(max(Int(max(doubleSlot.leftPageIndex, doubleSlot.rightPageIndex)), 0), max(total - 1, 0)) + 1
        } else {
            percentPage = clampedPage + 1
        }
        return Int(((Double(percentPage) / Double(max(total, 1))) * 100.0).rounded())
    }

    private var openDockChaptersAction: () -> Void {
        {
            if hasChapterDirectory {
                showChapters = true
            }
        }
    }

    private var openSettingsAction: () -> Void {
        {
            showSettings = true
        }
    }

    var body: some View {
        VStack(spacing: 8) {
            if !state.pages.isEmpty {
                pageCalloutPill
            }

            HStack(spacing: 10) {
                chaptersButton

                if !state.pages.isEmpty {
                    scrubberCapsule
                } else {
                    Spacer(minLength: 0)
                }

                settingsButton
            }
            .background {
                GeometryReader { proxy in
                    Color.clear.preference(
                        key: IOSMangaReaderChromeFramesPreferenceKey.self,
                        value: IOSMangaReaderChromeFrames(dock: proxy.frame(in: .global))
                    )
                }
                .allowsHitTesting(false)
            }
            .backport
            .glassEffectContainer()
        }
        .frame(maxWidth: 640)
        .padding(.horizontal, 16)
        .padding(.bottom, 12)
        .onAppear {
            actionBridge?.openDockChapters = openDockChaptersAction
            actionBridge?.openSettings = openSettingsAction
            actionBridge?.updateOverlayState(showChapters: showChapters, showSettings: showSettings)
        }
        .onChange(of: hasChapterDirectory) { _, _ in
            actionBridge?.openDockChapters = openDockChaptersAction
        }
        .onChange(of: showChapters) { _, newValue in
            actionBridge?.updateOverlayState(showChapters: newValue, showSettings: showSettings)
        }
        .onChange(of: showSettings) { _, newValue in
            actionBridge?.updateOverlayState(showChapters: showChapters, showSettings: newValue)
        }
    }

    private var pageCalloutPill: some View {
        let total = state.pages.count
        let clampedPage = min(max(isScrubbing ? scrubbingPageIndex : Int(state.currentPageIndex), 0), max(total - 1, 0))
        let badgeText = isScrubbing
            ? "\(clampedPage + 1) / \(total)"
            : formatMangaReaderPageBadge(state: state)
        let percent = Self.pageCalloutPercent(
            state: state,
            isScrubbing: isScrubbing,
            scrubbingPageIndex: scrubbingPageIndex
        )

        return HStack(spacing: 6) {
            Text(verbatim: badgeText)
                .font(.caption.weight(.semibold).monospacedDigit())
                .foregroundStyle(.white)
            Text(verbatim: "\(percent)%")
                .font(.caption2.monospacedDigit())
                .foregroundStyle(.white.opacity(isScrubbing ? 0.90 : 0.68))
        }
        .padding(.horizontal, isScrubbing && !reduceMotion ? 14 : 12)
        .padding(.vertical, 6)
        .backport
        .glassEffect(.readerBadge, in: .capsule, fallbackBackground: .regularMaterial)
        .scaleEffect(isScrubbing && !reduceMotion ? 1.08 : 1.0)
        .animation(reduceMotion ? nil : .spring(response: 0.24, dampingFraction: 0.78), value: isScrubbing)
        .allowsHitTesting(false)
        .accessibilityIdentifier("manga_reader_page_callout")
        .accessibilityHidden(true)
    }

    private var chaptersButton: some View {
        Button(action: openDockChaptersAction) {
            Image(systemName: "list.bullet")
                .font(.body.weight(.semibold))
                .foregroundStyle(hasChapterDirectory ? Color.white : Color.white.opacity(0.4))
                .frame(width: 44, height: 44)
                .contentShape(Circle())
                .accessibilityHidden(true)
        }
        .buttonStyle(.plain)
        .disabled(!hasChapterDirectory)
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: IOSMangaReaderChromeFramesPreferenceKey.self,
                    value: IOSMangaReaderChromeFrames(chaptersButton: proxy.frame(in: .global))
                )
            }
            .allowsHitTesting(false)
        }
        .backport
        .glassEffect(.readerControl, in: .circle, fallbackBackground: .regularMaterial)
        .accessibilityIdentifier("manga_reader_chapters_button")
        .accessibilityLabel(
            Text(
                verbatim: FlareAppleUILocalization.string(
                    "manga_reader_chapters",
                    fallback: "Chapters"
                )
            )
        )
        .popover(isPresented: Binding(
            get: { showChapters && horizontalSizeClass == .regular },
            set: { if !$0 { showChapters = false } }
        )) {
            IOSMangaReaderChapterListSheet(
                state: state,
                showsCloseButton: false,
                onDismiss: { showChapters = false },
                onOpenExternalURL: onOpenExternalURL
            )
            .frame(minWidth: 340, idealWidth: 380, minHeight: 420, maxHeight: 560)
            .preferredColorScheme(.dark)
        }
    }

    private var scrubberCapsule: some View {
        let isRtl = state.direction == .rtl
        let prevUnlocked = state.previousBoundary as? ChapterBoundaryUnlocked
        let nextUnlocked = state.nextBoundary as? ChapterBoundaryUnlocked
        let leftTarget = isRtl ? nextUnlocked : prevUnlocked
        let rightTarget = isRtl ? prevUnlocked : nextUnlocked
        let leftLabel = isRtl
            ? FlareAppleUILocalization.string("manga_reader_next_chapter", fallback: "Next chapter")
            : FlareAppleUILocalization.string("manga_reader_previous_chapter", fallback: "Previous chapter")
        let rightLabel = isRtl
            ? FlareAppleUILocalization.string("manga_reader_previous_chapter", fallback: "Previous chapter")
            : FlareAppleUILocalization.string("manga_reader_next_chapter", fallback: "Next chapter")

        let showJumpButtons = Self.showsInlineChapterJumpButtons(
            capsuleWidth: scrubberCapsuleWidth,
            isAccessibilitySize: dynamicTypeSize.isAccessibilitySize
        )
        let jumpButtonWidth: CGFloat = scrubberCapsuleWidth < 280 ? 28 : 32

        return HStack(spacing: 4) {
            if showJumpButtons {
                Button {
                    if let leftTarget {
                        state.openAdjacentChapter(boundary: leftTarget)
                    }
                } label: {
                    Image(systemName: "backward.end.fill")
                        .font(.subheadline)
                        .frame(width: jumpButtonWidth, height: 32)
                        .contentShape(Rectangle())
                        .accessibilityHidden(true)
                }
                .buttonStyle(.plain)
                .foregroundStyle(leftTarget == nil ? .white.opacity(0.35) : .white)
                .disabled(leftTarget == nil)
                .accessibilityIdentifier(isRtl ? "manga_reader_next_chapter" : "manga_reader_previous_chapter")
                .accessibilityLabel(Text(verbatim: leftLabel))
            }

            MangaReaderScrubberView(
                pageCount: state.pages.count,
                currentPageIndex: Int(state.currentPageIndex),
                isRtl: isRtl,
                compactSpacing: true,
                onScrubbingChanged: { scrubbing, page in
                    isScrubbing = scrubbing
                    scrubbingPageIndex = page
                },
                onPageSelected: { page in
                    state.goToPage(pageIndex: Int32(page))
                }
            )
            .id(state.activeChapterId)

            if showJumpButtons {
                Button {
                    if let rightTarget {
                        state.openAdjacentChapter(boundary: rightTarget)
                    }
                } label: {
                    Image(systemName: "forward.end.fill")
                        .font(.subheadline)
                        .frame(width: jumpButtonWidth, height: 32)
                        .contentShape(Rectangle())
                        .accessibilityHidden(true)
                }
                .buttonStyle(.plain)
                .foregroundStyle(rightTarget == nil ? .white.opacity(0.35) : .white)
                .disabled(rightTarget == nil)
                .accessibilityIdentifier(isRtl ? "manga_reader_previous_chapter" : "manga_reader_next_chapter")
                .accessibilityLabel(Text(verbatim: rightLabel))
            }
        }
        .padding(.horizontal, showJumpButtons ? 6 : 12)
        .padding(.vertical, dynamicTypeSize.isAccessibilitySize ? 6 : 0)
        .frame(maxWidth: .infinity, minHeight: 44)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { scrubberCapsuleWidth = $0 }
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: IOSMangaReaderChromeFramesPreferenceKey.self,
                    value: IOSMangaReaderChromeFrames(scrubberCapsule: proxy.frame(in: .global))
                )
            }
            .allowsHitTesting(false)
        }
        .backport
        .glassEffect(.readerControl, in: .capsule, fallbackBackground: .regularMaterial)
    }

    private var settingsButton: some View {
        Button(action: openSettingsAction) {
            Image(systemName: "slider.horizontal.3")
                .font(.body.weight(.semibold))
                .foregroundStyle(.white)
                .frame(width: 44, height: 44)
                .contentShape(Circle())
                .accessibilityHidden(true)
        }
        .buttonStyle(.plain)
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: IOSMangaReaderChromeFramesPreferenceKey.self,
                    value: IOSMangaReaderChromeFrames(settingsButton: proxy.frame(in: .global))
                )
            }
            .allowsHitTesting(false)
        }
        .backport
        .glassEffect(.readerControl, in: .circle, fallbackBackground: .regularMaterial)
        .accessibilityIdentifier("manga_reader_settings_button")
        .accessibilityLabel(
            Text(
                verbatim: FlareAppleUILocalization.string(
                    "manga_reader_settings",
                    fallback: "Reader settings"
                )
            )
        )
        .popover(isPresented: Binding(
            get: { showSettings && horizontalSizeClass == .regular },
            set: { if !$0 { showSettings = false } }
        )) {
            IOSMangaReaderSettingsSheet(
                state: state,
                isWideViewport: isWideViewport,
                showsCloseButton: false,
                onDismiss: { showSettings = false },
                onMeasuredHeightChange: { settingsMeasuredHeight = $0 }
            )
            .frame(
                minWidth: 320,
                idealWidth: 360,
                idealHeight: IOSMangaReaderSettingsSheet.clampedDetentHeight(
                    measured: settingsMeasuredHeight,
                    isWideViewport: isWideViewport
                )
            )
            .preferredColorScheme(.dark)
        }
    }
}

struct IOSMangaReaderCollapsedPageBadge: View {
    let state: any MangaReaderPresenterState

    var body: some View {
        Text(verbatim: formatMangaReaderPageBadge(state: state))
            .font(.caption2.monospacedDigit())
            .foregroundStyle(.white.opacity(0.86))
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .backport
            .glassEffect(.readerBadge, in: .capsule, fallbackBackground: .ultraThinMaterial)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            .padding(.trailing, 16)
            .padding(.bottom, 12)
            .accessibilityIdentifier("manga_reader_collapsed_page_badge")
            .allowsHitTesting(false)
    }
}
