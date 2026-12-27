import FlareAppleCore
import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
import Observation
import SwiftUI
import SwiftUIBackports
import UIKit

nonisolated struct IOSMangaExportAlert: Identifiable, Equatable, Sendable {
    let id = UUID()
    let title: String
    let message: String
}

struct IOSMangaReaderShareButtonVisiblePreferenceKey: PreferenceKey {
    static var defaultValue: Bool { false }

    static func reduce(value: inout Bool, nextValue: () -> Bool) {
        value = value || nextValue()
    }
}

private enum IOSMangaShareError: LocalizedError {
    case missingPresenter

    var errorDescription: String? {
        String(localized: "Unable to present the share sheet")
    }
}

@MainActor
@Observable
final class IOSMangaReaderShareCoordinator {
    var isPreparingShare = false
    var exportAlert: IOSMangaExportAlert?

    func sharePage(
        displayed: any UiMedia,
        mangaId: String,
        chapterId: String,
        pageIndex: Int,
        chapterUrl: String?,
        onShareChapterURL: (String) -> Void,
        onPreparingNeeded: @escaping @Sendable () -> Void = { MediaSaver.showPreparingMedia() },
        presentFile: @escaping @MainActor (URL) throws -> Void
    ) async {
        if let localURL = URL(string: displayed.url), localURL.isFileURL {
            do {
                let exportedFile = try ImageTranslationExportFile.prepare(localURL)
                try presentFile(exportedFile)
            } catch {
                exportAlert = IOSMangaExportAlert(
                    title: FlareAppleUILocalization.string("fx_share", fallback: "Share"),
                    message: error.localizedDescription
                )
            }
            return
        }

        if displayed is UiMediaImage || displayed is UiMediaGif {
            guard !isPreparingShare else { return }
            isPreparingShare = true
            defer { isPreparingShare = false }
            do {
                let fileURL = try await OriginalImageShareFile.make(
                    media: displayed,
                    statusKey: "\(mangaId)_\(chapterId)",
                    userHandle: "p\(pageIndex + 1)",
                    onPreparingNeeded: onPreparingNeeded
                )
                guard !Task.isCancelled else { return }
                try presentFile(fileURL)
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                exportAlert = IOSMangaExportAlert(
                    title: FlareAppleUILocalization.string("fx_share", fallback: "Share"),
                    message: error.localizedDescription
                )
            }
            return
        }

        if let shareUrl = chapterUrl?.trimmingCharacters(in: .whitespacesAndNewlines),
           !shareUrl.isEmpty {
            onShareChapterURL(shareUrl)
        }
    }
}

@MainActor
private final class WindowAnchorBox {
    weak var window: UIWindow?
}

private struct WindowReaderView: UIViewRepresentable {
    let anchor: WindowAnchorBox

    final class TrackingView: UIView {
        var onWindowChange: ((UIWindow?) -> Void)?

        override func didMoveToWindow() {
            super.didMoveToWindow()
            onWindowChange?(window)
        }
    }

    func makeUIView(context: Context) -> TrackingView {
        let view = TrackingView(frame: .zero)
        view.isHidden = true
        view.isUserInteractionEnabled = false
        view.onWindowChange = { window in
            anchor.window = window
        }
        return view
    }

    func updateUIView(_ uiView: TrackingView, context: Context) {
        uiView.onWindowChange = { window in
            anchor.window = window
        }
        anchor.window = uiView.window
    }
}

struct MangaReaderScreen: View {
    @State private var presenter: KotlinPresenter<MangaReaderPresenterState>
    @State private var hudVisible = true
    @State private var shareCoordinator = IOSMangaReaderShareCoordinator()
    @State private var windowAnchor = WindowAnchorBox()

    private let accountType: AccountType
    private let mangaKey: MicroBlogKey
    private let onNavigate: (Route) -> Void
    private let goBack: () -> Void

    init(
        accountType: AccountType,
        mangaKey: MicroBlogKey,
        chapterId: String,
        initialPage: Int?,
        onNavigate: @escaping (Route) -> Void,
        goBack: @escaping () -> Void
    ) {
        self.accountType = accountType
        self.mangaKey = mangaKey
        self.onNavigate = onNavigate
        self.goBack = goBack
        self._presenter = State(
            initialValue: KotlinPresenter(
                presenter: MangaReaderPresenter(
                    accountType: accountType,
                    mangaKey: mangaKey,
                    initialChapterId: chapterId,
                    initialPage: initialPage.map { KotlinInt(int: Int32($0)) }
                )
            )
        )
    }

    var body: some View {
        MangaReaderContentView(
            state: presenter.state,
            hudVisible: $hudVisible,
            goBack: goBack,
            onSavePage: { original, displayed, pageIndex in
                savePage(original: original, displayed: displayed, pageIndex: pageIndex)
            },
            onSharePage: { _, displayed, pageIndex in
                sharePage(displayed: displayed, pageIndex: pageIndex)
            }
        )
        .background(WindowReaderView(anchor: windowAnchor))
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .statusBarHidden(!hudVisible)
        .persistentSystemOverlays(hudVisible ? .automatic : .hidden)
        .preferredColorScheme(.dark)
        .alert(item: $shareCoordinator.exportAlert) { alert in
            Alert(
                title: Text(verbatim: alert.title),
                message: Text(verbatim: alert.message),
                dismissButton: .default(
                    Text(verbatim: FlareAppleUILocalization.string("Ok", fallback: "OK"))
                )
            )
        }
    }

    private func savePage(original: any UiMedia, displayed: any UiMedia, pageIndex: Int) {
        let fileName = mangaPageFileName(original: original, displayed: displayed, pageIndex: pageIndex)
        switch onEnum(of: displayed) {
        case .ugoira(let animation):
            MediaSaver.shared.saveUgoira(animation, fileName: fileName)
        case .image(let image):
            MediaSaver.shared.saveImage(media: image)
        case .gif(let gif):
            MediaSaver.shared.saveImage(media: gif)
        case .video(let video):
            MediaSaver.shared.saveVideo(media: video)
        case .audio(let audio):
            MediaSaver.shared.saveFile(media: audio, fileName: fileName)
        }
    }

    private func sharePage(displayed: any UiMedia, pageIndex: Int) {
        let activeChapter = presenter.state.activeChapterId
        let chapterUrl = presenter.state.chapterUrl
        Task { @MainActor in
            await shareCoordinator.sharePage(
                displayed: displayed,
                mangaId: mangaKey.id,
                chapterId: activeChapter,
                pageIndex: pageIndex,
                chapterUrl: chapterUrl,
                onShareChapterURL: { shareUrl in
                    onNavigate(.statusShareSheet(accountType, mangaKey, shareUrl, nil, nil))
                },
                presentFile: { fileURL in
                    guard let host = Self.presenterViewController(in: windowAnchor.window) else {
                        throw IOSMangaShareError.missingPresenter
                    }
                    presentActivitySheet(items: [fileURL], from: host)
                }
            )
        }
    }

    private func mangaPageFileName(original: any UiMedia, displayed: any UiMedia, pageIndex: Int) -> String {
        MediaFileNamePolicy.shared.mangaPageFileName(
            mangaId: mangaKey.id,
            chapterId: presenter.state.activeChapterId,
            pageIndex: Int32(pageIndex),
            original: original,
            displayed: displayed
        )
    }

    private func presentActivitySheet(items: [Any], from presenter: UIViewController) {
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        controller.popoverPresentationController?.sourceView = presenter.view
        controller.popoverPresentationController?.sourceRect = CGRect(
            x: presenter.view.bounds.midX,
            y: 44,
            width: 1,
            height: 1
        )
        presenter.present(controller, animated: true)
    }

    static func presenterViewController(in preferredWindow: UIWindow?) -> UIViewController? {
        if let preferredWindow {
            return topViewController(from: preferredWindow.rootViewController)
        }
        return topViewController()
    }

    private static func topViewController() -> UIViewController? {
        let rootViewController = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }?
            .windows
            .first { $0.isKeyWindow }?
            .rootViewController
        return topViewController(from: rootViewController)
    }

    private static func topViewController(from viewController: UIViewController?) -> UIViewController? {
        if let nav = viewController as? UINavigationController {
            return topViewController(from: nav.visibleViewController)
        }
        if let tab = viewController as? UITabBarController {
            return topViewController(from: tab.selectedViewController)
        }
        if let presented = viewController?.presentedViewController {
            return topViewController(from: presented)
        }
        return viewController
    }
}

struct MangaReaderContentView: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let state: any MangaReaderPresenterState
    @Binding var hudVisible: Bool
    let goBack: () -> Void
    let controller: MangaReaderInteractionController?
    let onSavePage: ((any UiMedia, any UiMedia, Int) -> Void)?
    let onSharePage: ((any UiMedia, any UiMedia, Int) -> Void)?
    let onOpenExternalURL: ((String) -> Void)?
    let chromeActionBridge: IOSMangaReaderChromeActionBridge?

    @State private var showSettings = false
    @State private var showChapters = false
    @State private var settingsMeasuredHeight: CGFloat = 0
    @State private var isScrubbing = false
    @State private var scrubbingPageIndex = 0

    init(
        state: any MangaReaderPresenterState,
        hudVisible: Binding<Bool>,
        goBack: @escaping () -> Void,
        controller: MangaReaderInteractionController? = nil,
        onSavePage: ((any UiMedia, any UiMedia, Int) -> Void)? = nil,
        onSharePage: ((any UiMedia, any UiMedia, Int) -> Void)? = nil,
        onOpenExternalURL: ((String) -> Void)? = nil,
        chromeActionBridge: IOSMangaReaderChromeActionBridge? = nil
    ) {
        self.state = state
        self._hudVisible = hudVisible
        self.goBack = goBack
        self.controller = controller
        self.onSavePage = onSavePage
        self.onSharePage = onSharePage
        self.onOpenExternalURL = onOpenExternalURL
        self.chromeActionBridge = chromeActionBridge
    }

    struct VisiblePageTarget {
        let pageIndex: Int
        let ready: PageMediaStatusReady
    }

    private var currentReadyPage: PageMediaStatusReady? {
        let idx = Int(state.currentPageIndex)
        guard state.pages.indices.contains(idx) else { return nil }
        return state.pages[idx].status as? PageMediaStatusReady
    }

    static func resolveActiveTranslationErrorMedia(state: any MangaReaderPresenterState) -> (any UiMedia)? {
        for page in state.pages {
            guard let ready = page.status as? PageMediaStatusReady else { continue }
            let item = state.imageTranslation.item(media: ready.original)
            if item.error != nil || item.errorDetailsVisible {
                return ready.original
            }
        }
        let idx = Int(state.currentPageIndex)
        guard state.pages.indices.contains(idx),
              let ready = state.pages[idx].status as? PageMediaStatusReady else {
            return nil
        }
        return ready.original
    }

    private var activeTranslationErrorMedia: (any UiMedia)? {
        Self.resolveActiveTranslationErrorMedia(state: state)
    }

    static func resolveVisibleReadyPageTargets(state: any MangaReaderPresenterState) -> [VisiblePageTarget] {
        if state.direction != .webtoon {
            let slotIdx = Int(state.currentSlotIndex)
            if state.slots.indices.contains(slotIdx),
               let doubleSlot = state.slots[slotIdx] as? ReaderSlotDouble {
                let orderedIndices = [Int(doubleSlot.leftPageIndex), Int(doubleSlot.rightPageIndex)]
                return orderedIndices.compactMap { index in
                    guard state.pages.indices.contains(index),
                          let ready = state.pages[index].status as? PageMediaStatusReady else {
                        return nil
                    }
                    return VisiblePageTarget(pageIndex: index, ready: ready)
                }
            }
        }
        let idx = Int(state.currentPageIndex)
        guard state.pages.indices.contains(idx),
              let ready = state.pages[idx].status as? PageMediaStatusReady else {
            return []
        }
        return [VisiblePageTarget(pageIndex: idx, ready: ready)]
    }

    private var visibleReadyPageTargets: [VisiblePageTarget] {
        Self.resolveVisibleReadyPageTargets(state: state)
    }

    private var canShareAnyVisiblePage: Bool {
        guard onSharePage != nil else { return false }
        return visibleReadyPageTargets.contains { target in
            target.ready.displayed is UiMediaImage || target.ready.displayed is UiMediaGif
        }
    }

    private var hasMoreMenuActions: Bool {
        let canSaveAny = onSavePage != nil && visibleReadyPageTargets.contains { !($0.ready.original is UiMediaUgoira) }
        let canRegenerate = currentReadyPage.map { state.imageTranslation.canRegenerate(media: $0.original) } ?? false
        let hasChapterURL = state.chapterUrl?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
        return canSaveAny || canShareAnyVisiblePage || canRegenerate || hasChapterURL
    }

    var body: some View {
        GeometryReader { proxy in
            let isWideViewport = proxy.size.width >= 720
            let hasChapterDirectory = state.chapterGroups.contains { !$0.chapters.isEmpty }

            ZStack {
                Color.black.ignoresSafeArea()

                MangaReaderCanvas(
                    state: state,
                    hudVisible: hudVisible,
                    onToggleHud: {
                        withAnimation(reduceMotion ? .linear(duration: 0.12) : .smooth(duration: 0.2)) {
                            hudVisible.toggle()
                        }
                    },
                    onBack: goBack,
                    onOpenExternalURL: onOpenExternalURL,
                    isOverlayPresented: showChapters || showSettings,
                    onDismissOverlay: {
                        guard showChapters || showSettings else { return false }
                        showChapters = false
                        showSettings = false
                        return true
                    },
                    controller: controller,
                    pageContextMenu: { page, ready in
                        AnyView(pageContextMenuContent(page: page, ready: ready))
                    }
                )
                .ignoresSafeArea()

                if hudVisible {
                    IOSMangaReaderEdgeScrims()
                        .transition(.opacity)
                }

                VStack(spacing: 0) {
                    if hudVisible {
                        IOSMangaReaderTopHudBar(
                            state: state,
                            currentReadyPage: currentReadyPage,
                            hasChapterDirectory: hasChapterDirectory,
                            hasMoreMenuActions: hasMoreMenuActions,
                            onBack: goBack,
                            onOpenChapters: { showChapters = true },
                            actionBridge: chromeActionBridge,
                            moreMenuContent: { moreMenuContent }
                        )
                        .preference(key: IOSMangaReaderShareButtonVisiblePreferenceKey.self, value: canShareAnyVisiblePage)
                        .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
                    }

                    Spacer(minLength: 0)

                    if hudVisible {
                        IOSMangaReaderBottomDock(
                            state: state,
                            isWideViewport: isWideViewport,
                            hasChapterDirectory: hasChapterDirectory,
                            horizontalSizeClass: horizontalSizeClass,
                            reduceMotion: reduceMotion,
                            showChapters: $showChapters,
                            showSettings: $showSettings,
                            isScrubbing: $isScrubbing,
                            scrubbingPageIndex: $scrubbingPageIndex,
                            settingsMeasuredHeight: $settingsMeasuredHeight,
                            onOpenExternalURL: onOpenExternalURL,
                            actionBridge: chromeActionBridge
                        )
                        .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
                    }
                }

                if !hudVisible && !state.pages.isEmpty {
                    IOSMangaReaderCollapsedPageBadge(state: state)
                        .transition(.opacity)
                }
            }
            .onChange(of: hudVisible) { _, visible in
                if !visible {
                    isScrubbing = false
                }
            }
            .onChange(of: state.pages.count) { _, count in
                if count == 0 {
                    isScrubbing = false
                }
            }
            .sheet(isPresented: Binding(
                get: { showSettings && horizontalSizeClass != .regular },
                set: { if !$0 { showSettings = false } }
            )) {
                IOSMangaReaderSettingsSheet(
                    state: state,
                    isWideViewport: isWideViewport,
                    showsCloseButton: true,
                    onDismiss: { showSettings = false },
                    onMeasuredHeightChange: { settingsMeasuredHeight = $0 }
                )
                .presentationDetents([
                    .height(
                        IOSMangaReaderSettingsSheet.clampedDetentHeight(
                            measured: settingsMeasuredHeight,
                            isWideViewport: isWideViewport
                        )
                    )
                ])
                .presentationDragIndicator(.visible)
                .preferredColorScheme(.dark)
            }
            .sheet(isPresented: Binding(
                get: { showChapters && horizontalSizeClass != .regular },
                set: { if !$0 { showChapters = false } }
            )) {
                IOSMangaReaderChapterListSheet(
                    state: state,
                    showsCloseButton: true,
                    onDismiss: { showChapters = false },
                    onOpenExternalURL: onOpenExternalURL
                )
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
                .preferredColorScheme(.dark)
            }
        }
        // A pushed reader shares the app's presentation, which may prefer light mode.
        .environment(\.colorScheme, .dark)
        .persistentSystemOverlays(hudVisible ? .automatic : .hidden)
        .imageTranslationErrorAlert(
            state: state.imageTranslation,
            media: activeTranslationErrorMedia
        )
    }

    @ViewBuilder
    private var moreMenuContent: some View {
        let targets = visibleReadyPageTargets
        let isSpread = targets.count > 1
        let saveBase = FlareAppleUILocalization.string("media_menu_download", fallback: "Save")
        let shareBase = FlareAppleUILocalization.string("media_menu_share_image", fallback: "Share image")

        if let onSavePage {
            ForEach(targets, id: \.pageIndex) { target in
                if !(target.ready.original is UiMediaUgoira) {
                    let title = isSpread ? "\(saveBase) (P\(target.pageIndex + 1))" : saveBase
                    Button {
                        onSavePage(target.ready.original, target.ready.displayed, target.pageIndex)
                    } label: {
                        Label(title, systemImage: "square.and.arrow.down")
                    }
                }
            }
        }

        if let onSharePage {
            ForEach(targets, id: \.pageIndex) { target in
                if target.ready.displayed is UiMediaImage || target.ready.displayed is UiMediaGif {
                    let title = isSpread ? "\(shareBase) (P\(target.pageIndex + 1))" : shareBase
                    Button {
                        onSharePage(target.ready.original, target.ready.displayed, target.pageIndex)
                    } label: {
                        Label(title, systemImage: "square.and.arrow.up")
                    }
                }
            }
        }

        if let ready = currentReadyPage {
            let item = state.imageTranslation.item(media: ready.original)
            if state.imageTranslation.canRegenerate(media: ready.original) {
                Button {
                    state.imageTranslation.regenerate(media: ready.original)
                } label: {
                    Label(
                        FlareAppleUILocalization.string("Translate again", fallback: "Translate again"),
                        systemImage: "arrow.clockwise"
                    )
                }
                .disabled(item.loading)
            }
        }

        if let chapterUrl = state.chapterUrl?.trimmingCharacters(in: .whitespacesAndNewlines),
           !chapterUrl.isEmpty {
            Button {
                openChapterURL(chapterUrl)
            } label: {
                Label(
                    FlareAppleUILocalization.string("manga_open_in_browser", fallback: "Open in browser"),
                    systemImage: "safari"
                )
            }
        }
    }

    @ViewBuilder
    private func pageContextMenuContent(page: ReaderPageState, ready: PageMediaStatusReady) -> some View {
        let pageIdx = Int(page.index)
        if let onSavePage, !(ready.original is UiMediaUgoira) {
            Button {
                onSavePage(ready.original, ready.displayed, pageIdx)
            } label: {
                Label(
                    FlareAppleUILocalization.string("media_menu_download", fallback: "Save"),
                    systemImage: "square.and.arrow.down"
                )
            }
        }

        if let onSharePage, ready.displayed is UiMediaImage || ready.displayed is UiMediaGif {
            Button {
                onSharePage(ready.original, ready.displayed, pageIdx)
            } label: {
                Label(
                    FlareAppleUILocalization.string("media_menu_share_image", fallback: "Share image"),
                    systemImage: "square.and.arrow.up"
                )
            }
        }

        let item = state.imageTranslation.item(media: ready.original)
        if state.imageTranslation.canToggle(media: ready.original) {
            let toggleLabel = item.showingTranslated
                ? FlareAppleUILocalization.string("Show original", fallback: "Show original")
                : (item.translated != nil
                    ? FlareAppleUILocalization.string("Show translation", fallback: "Show translation")
                    : FlareAppleUILocalization.string("Translate image", fallback: "Translate image"))
            Button {
                state.imageTranslation.toggle(media: ready.original)
            } label: {
                Label(toggleLabel, systemImage: "translate")
            }
            .disabled(item.loading)
        }

        if state.imageTranslation.canRegenerate(media: ready.original) {
            Button {
                state.imageTranslation.regenerate(media: ready.original)
            } label: {
                Label(
                    FlareAppleUILocalization.string("Translate again", fallback: "Translate again"),
                    systemImage: "arrow.clockwise"
                )
            }
            .disabled(item.loading)
        }
    }

    private func openChapterURL(_ rawURL: String) {
        if let onOpenExternalURL {
            onOpenExternalURL(rawURL)
            return
        }
        let uri = DeeplinkRoute.OpenLinkDirectly(url: rawURL).toUri()
        if let url = URL(string: uri) {
            openURL(url)
        } else if let direct = URL(string: rawURL) {
            openURL(direct)
        }
    }
}
