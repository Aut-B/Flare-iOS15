import SwiftUI
import FlareAppleUI
import KotlinSharedUI
import LazyPager
import AVKit
import UIKit
import FlareAppleCore
import NavigationBackport

struct MediaViewerShareContext {
    let statusKey: String?
    let userHandle: String?
}

struct MediaViewerScreen: View {
    @Environment(\.globalAppearance.showPostInMediaViewer) private var showPostInMediaViewer
    @Environment(\.timelineAppearance.postActionStyle) private var postActionStyle
    @Environment(\.timelineAppearance.postActionLayout) private var postActionLayout
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let medias: [any UiMedia]
    let initialIndex: Int
    let preview: String?
    let previewProxy: ProxyRef
    let previewAspectRatio: CGFloat?
    let previewIsImage: Bool
    let shareContext: MediaViewerShareContext?
    let post: UiTimelineV2.Post?
    let quotes: [UiTimelineV2.Post]

    @StateObject private var imageTranslation: KotlinPresenter<ImageTranslationPresenterState>
    @StateObject private var playbackSettings = KotlinPresenter(presenter: VideoPlaybackSettingsPresenter())
    @State private var selectedIndex: Int
    @State private var isPlaying: Bool = true
    @State private var videoState: VideoState = .idle
    @State private var playbackTimeStore = VideoPlaybackTimeStore()
    @State private var opacity: CGFloat = 1
    @State private var dismissTransform = MediaViewerDismissTransform()
    @State private var isDismissing = false
    @State private var showData = true
    @State private var chromeVisible = true
    @State private var lastChromeTapAt = Date.distantPast
    @State private var protectInitialPagerSelection: Bool
    @State private var didApplyInitialSelection = false
    @State private var isPreparingShare = false
    @State private var playbackRate: Float = 1
    @State private var isFastPlayback = false
    @State private var isLandscapeViewing = false
    @State private var postExpanded = false
    @State private var landscapeTransition = MediaViewerLandscapeTransitionState()
    @State private var postSheetPresented = false
    @State private var postSummary = MediaViewerPostSummaryState()
    @State private var postDetent: FlareSheetDetent = .height(120)
    @State private var postSummaryMeasureGeneration = 0
    @State private var postSheetSettleGeneration = 0

    init(
        medias: [any UiMedia],
        initialIndex: Int,
        preview: String?,
        previewProxy: ProxyRef = ProxyRef.Global.shared,
        previewAspectRatio: CGFloat? = nil,
        previewIsImage: Bool = true,
        shareContext: MediaViewerShareContext? = nil,
        post: UiTimelineV2.Post? = nil,
        quotes: [UiTimelineV2.Post] = []
    ) {
        self.medias = medias
        self.initialIndex = initialIndex
        self.preview = preview
        self.previewProxy = previewProxy
        self.previewAspectRatio = previewAspectRatio
        self.previewIsImage = previewIsImage
        self.shareContext = shareContext
        self.post = post
        self._imageTranslation = StateObject(wrappedValue: KotlinPresenter(presenter: ImageTranslationPresenter(accountType: post?.accountType)))
        self.quotes = quotes
        self.selectedIndex = max(0, initialIndex)
        self.protectInitialPagerSelection = initialIndex > 0
        MediaViewerZoomContentInset.install()
    }

    var body: some View {
        ZStack {
            Group {
                if medias.isEmpty {
                    Group {
                        if let preview {
                            LazyPager(data: [preview]) { preview in
                                Group {
                                    switch MediaViewerImageLayoutPolicy.previewLayout(isImage: previewIsImage) {
                                    case .adaptiveImage:
                                        AdaptiveKFImage(
                                            data: UiMediaImage(url: preview, proxy: previewProxy),
                                            placeholder: nil,
                                            mediaAspectRatio: previewAspectRatio
                                        )
                                    case .aspectFit:
                                        NetworkImage(data: UiMediaImage(url: preview, proxy: previewProxy))
                                            .scaledToFit()
                                    }
                                }
                                .modifier(MediaViewerDismissEffect(transform: $dismissTransform))
                            }
                            .zoomable(min: 1, max: 5, doubleTapGesture: .scale(2))
                        } else {
                            ProgressView()
                        }
                    }
                } else {
                    // LazyPager 1.2.1 only supports downward dismissal.
                    ZStack(alignment: .bottom) {
                        LazyPager(data: medias, page: pagerSelectedIndex) { media in
                            let translating = imageTranslation.state.item(media: media).loading
                            mediaContent(media)
                                .blur(radius: translating ? 8 : 0)
                                .overlay {
                                    if translating {
                                        ProgressView()
                                            .accessibilityLabel(Text("Translating image", bundle: .main))
                                            .transition(.opacity)
                                    }
                                }
                                .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: translating)
                                .accessibilityLabel(Text(verbatim: media.accessibleDescription))
                                .contextMenu {
                                    // Video long presses are reserved for temporary double-speed playback.
                                    if !media.isVideoMedia {
                                        MediaViewerContextMenu(
                                            media: media,
                                            showsDownloadAll: medias.count > 1,
                                            isPreparingShare: isPreparingShare,
                                            onDownload: {
                                                saveMedia(media)
                                            },
                                            onDownloadAll: {
                                                saveAllMedia()
                                            },
                                            onShareImage: {
                                                shareSelectedImage(media)
                                            },
                                            onCopyLink: {
                                                UIPasteboard.general.string = media.url
                                            }
                                        )
                                        if imageTranslation.state.canRegenerate(media: media) {
                                            Button { imageTranslation.state.regenerate(media: media) } label: {
                                                Text("Translate again", bundle: .main)
                                            }
                                        }
                                    }
                                }
                                // Move the content, keeping the pager's safe-area insets stable.
                                .modifier(MediaViewerDismissEffect(transform: $dismissTransform))
                        }
                        .onDrag {
                            protectInitialPagerSelection = false
                        }
                        .zoomable { item in
                            if item.isVideoMedia {
                                return .disabled
                            } else {
                                return .custom(min: 1, max: 5, doubleTap: .scale(2))
                            }
                        }
                        .settings { config in
                            // iOS 15 回退：99 会让 LazyPager 预载全部媒体页，在
                            // iPhone 6S（2GB）上直接触发内存压力（崩溃日志
                            // ktriageinfo 连续 5 次 "VM - Fault hit memory shortage"），
                            // 且瀑布流/分页在内存不足时做批量更新会抛断言。
                            // 1 页预载足够连续滑动，内存占用回归正常水平。
                            config.preloadAmount = 1
                        }

                        if (shouldShowBottomOverlay && !showPostCard && !postSheetPresented && !reservesPostSheet && !isDismissing)
                            || (shouldShowFloatingFastPlaybackOverlay && !showPostCard) {
                            bottomOverlay
                                .offset(
                                    y: MediaViewerDismissGesturePolicy.verticalOffset(
                                        for: .bottomOverlay,
                                        translationY: dismissTransform.offset.height
                                    )
                                )
                                .opacity(opacity)
                        }
                    }
                }
            }
            .ignoresSafeArea()

            MediaViewerDismissGestureHost(
                enabled: !postExpanded && !isPostSheetExpanded,
                chromeTapEnabled: true,
                chromeVisible: chromeVisible,
                onChanged: updateDismissGesture,
                onEnded: endDismissGesture,
                onCancelled: cancelDismissGesture,
                onChromeTap: toggleChrome
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .ignoresSafeArea()
            // Window recognizers handle input; the SwiftUI host must not block the pager on iOS 17.
            .allowsHitTesting(false)

            // The clear view only gives the bar a top edge. The bar itself slides by its height.
            ZStack(alignment: .top) {
                Color.clear
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .allowsHitTesting(false)
                if chromeVisible {
                    topOverlay
                        .opacity(opacity)
                        .transition(.move(edge: .top).combined(with: .opacity))
                        .allowsHitTesting(!isDismissing)
                }
            }
            .zIndex(3)
            if postExpanded || isPostSheetExpanded {
                expandedPostScrim
            }
            if showPostCard, let post {
                compactPostCard(post)
                    .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                    .offset(
                        y: MediaViewerDismissGesturePolicy.verticalOffset(
                            for: .bottomOverlay,
                            translationY: dismissTransform.offset.height
                        )
                    )
                    .opacity(opacity)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .allowsHitTesting(!isDismissing)
                    .zIndex(2)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .videoPlaybackPresentation(mediaURLs: medias.map(\.url), selectedMediaURL: selectedMedia?.url)
        .ugoiraExportStatus()
        .onAppear {
            applyInitialSelectionIfNeeded()
            playbackRate = selectedPlaybackSpeed?.rate ?? 1
        }
        .backportOnChange(of: mediaSignature) { _, _ in
            applyInitialSelectionIfNeeded()
        }
        .backportOnChange(of: selectedIndex) { _, _ in
            isPlaying = true
            videoState = .idle
            playbackRate = selectedPlaybackSpeed?.rate ?? 1
            isFastPlayback = false
        }
        .backportOnChange(of: isLandscapeViewing) { _, newValue in
            applyOrientationAction(
                landscapeTransition.requestLandscape(
                    newValue,
                    isCurrentlyLandscape: MediaOrientationController.isLandscape
                )
            )
        }
        .onDisappear {
            imageTranslation.presenter.close()
            applyOrientationAction(landscapeTransition.disappear(isLandscapeViewing: isLandscapeViewing))
        }
        .sheet(isPresented: $postExpanded) {
            postDetailSheet
        }
        .backportOnChange(of: shouldShowPostSheet) { _, visible in
            guard !visible else { return }
            if postSheetPresented {
                landscapeTransition.beginPostSheetDismissal()
                postSheetPresented = false
            }
            postSummary.reset()
            postSummaryMeasureGeneration = 0
            postSheetSettleGeneration = 0
        }
        .flareOnGeometry({ proxy in proxy.size.width > proxy.size.height }, action: { isWide in
            guard !isWide, let generation = landscapeTransition.portraitWaitGeneration else { return }
            MediaOrientationController.whenRotationCompletes {
                landscapeTransition.portraitRotationDidSettle(generation: generation)
            }
        })
        // Fallback if UIKit/SwiftUI cancels an unpresented sheet without firing onDismiss.
        .task(id: landscapeTransition.isDismissingPostSheet) {
            guard landscapeTransition.isDismissingPostSheet else { return }
            try? await Task.sleep(nanoseconds: 750_000_000)
            guard !Task.isCancelled else { return }
            applyOrientationAction(landscapeTransition.postSheetDidDismiss())
        }
        // Fallback when the scene stays wide after requesting portrait (e.g., iPad multitasking).
        .task(id: landscapeTransition.portraitWaitGeneration) {
            guard let generation = landscapeTransition.portraitWaitGeneration else { return }
            try? await Task.sleep(nanoseconds: 600_000_000)
            guard !Task.isCancelled else { return }
            landscapeTransition.portraitRotationDidSettle(generation: generation)
        }
        .task(id: postSummaryMeasureGeneration) {
            guard postSummaryMeasureGeneration > 0 else { return }
            try? await Task.sleep(nanoseconds: 50_000_000)
            guard !Task.isCancelled else { return }
            presentPostSheet()
        }
        .task(id: postSheetSettleGeneration) {
            guard postSheetSettleGeneration > 0 else { return }
            try? await Task.sleep(nanoseconds: 400_000_000)
            guard !Task.isCancelled else { return }
            if let height = postSummary.finishPresentation() {
                applyMeasuredPostSummaryHeight(height)
            }
        }
        .background(alignment: .top) {
            if shouldShowPostSheet, !postSheetPresented, let post {
                postSummary(for: post)
                    .frame(maxWidth: .infinity)
                    .flareOnGeometry({ proxy in proxy.size }, action: { size in
                        guard size.width > 1 else { return }
                        applyMeasuredPostSummaryHeight(size.height)
                    })
                    .opacity(0)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
        }
        .sheet(isPresented: $postSheetPresented, onDismiss: {
            applyOrientationAction(landscapeTransition.postSheetDidDismiss())
        }) {
            mediaPostSheet
                .onAppear {
                    landscapeTransition.postSheetDidAppear(isPresented: postSheetPresented)
                }
                .imageTranslationErrorAlert(state: imageTranslation.state, media: selectedMedia, enabled: postSheetPresented)
        }
        .imageTranslationErrorAlert(state: imageTranslation.state, media: selectedMedia, enabled: !postExpanded && !postSheetPresented)
        .background(.black.opacity(opacity))
        .background(ClearFullScreenBackground())
        .flareNavigationBarHidden()
        .alert(
            Text("media_playback_speed_save_error", bundle: .main),
            isPresented: Binding(get: { playbackSettings.state.saveFailed }, set: { if !$0 { playbackSettings.state.clearError() } })
        ) {
            Button("OK", role: .cancel) { playbackSettings.state.clearError() }
        }
    }

    @ViewBuilder
    private func mediaContent(_ media: any UiMedia) -> some View {
        switch onEnum(of: imageTranslation.state.displayed(media: media)) {
        case .ugoira(let animation):
            UgoiraPlayer(media: animation, active: selectedMedia?.url == animation.url)
        case .image(let image):
            AdaptiveKFImage(
                data: image,
                placeholder: image.preview,
                mediaAspectRatio: CGFloat(image.aspectRatio),
                onImageFailure: {
                    if image.url != media.url { imageTranslation.state.imageFailed(media: media, url: image.url) }
                }
            )
        case .video(let video):
            if medias.indices.contains(selectedIndex), medias[selectedIndex].url == video.url,
               let selectedSpeed = playbackSettings.state.speedFor(media: video) {
                StatusMediaVideoView(
                    data: video,
                    play: $isPlaying,
                    videoState: $videoState,
                    timeStore: playbackTimeStore,
                    playbackRate: $playbackRate,
                    normalPlaybackRate: selectedSpeed.rate,
                    onFastPlaybackChanged: { active in
                        withAnimation(.spring(response: 0.28, dampingFraction: 0.82)) {
                            isFastPlayback = active
                        }
                    }
                )
            } else {
                NetworkImage(data: video.preview)
                    .scaledToFit()
            }
        case .gif(let gif):
            NetworkImage(data: gif, placeholder: gif.preview)
                .originalImage()
                .scaledToFit()
        case .audio:
            EmptyView()
        }
    }

    private var topOverlay: some View {
        HStack(spacing: 8) {
            topOverlayButton(width: 44, action: {
                if postExpanded {
                    postExpanded = false
                } else if isPostSheetExpanded {
                    collapsePostSheet()
                } else {
                    landscapeTransition.beginViewerDismissal()
                    dismiss()
                }
            }) {
                Image(fontAwesome: .xmark)
            }
            .accessibilityLabel("Close")

            Spacer()

            if !medias.isEmpty {
                HStack(spacing: 0) {
                    topOverlayButton {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            isLandscapeViewing.toggle()
                        }
                    } label: {
                        Image(systemName: isLandscapeViewing ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right")
                    }
                    .accessibilityLabel(Text(verbatim: isLandscapeViewing ? "Exit landscape view" : "Landscape view"))

                    if let selectedMedia, case .image = onEnum(of: selectedMedia) {
                        if imageTranslation.state.canToggle(media: selectedMedia) {
                            let translationItem = imageTranslation.state.item(media: selectedMedia)
                            topOverlayButton {
                                imageTranslation.state.toggle(media: selectedMedia)
                            } label: {
                                Image(systemName: "translate")
                            }
                            .disabled(translationItem.loading)
                            .accessibilityLabel(Text(translationItem.showingTranslated ? "Show original" : translationItem.translated != nil ? "Show translation" : "Translate image", bundle: .main))
                            .accessibilityValue(Text(translationItem.loading ? "Translating image" : "", bundle: .main))
                        }
                        topOverlayButton {
                            saveMedia(selectedMedia)
                        } label: {
                            Image(fontAwesome: .download)
                        }
                        .accessibilityLabel(
                            Text("media_menu_download", bundle: .main)
                        )

                        topOverlayButton {
                            shareSelectedImage(selectedMedia)
                        } label: {
                            Image(fontAwesome: .shareNodes)
                        }
                        .disabled(isPreparingShare)
                        .accessibilityLabel("Share image")
                    } else if let selectedMedia, selectedMedia is UiMediaVideo || selectedMedia is UiMediaUgoira {
                        topOverlayButton {
                            saveMedia(selectedMedia)
                        } label: {
                            Image(fontAwesome: .download)
                        }
                        .accessibilityLabel(
                            Text("media_menu_download", bundle: .main)
                        )
                    }
                }
                .padding(.horizontal, 4)
            }
        }
        .buttonStyle(.plain)
        .foregroundStyle(.white)
    }

    private func topOverlayButton<Label: View>(
        width: CGFloat = 48,
        action: @escaping () -> Void,
        @ViewBuilder label: () -> Label
    ) -> some View {
        Button(action: action) {
            label()
                .frame(width: width, height: 44)
                .contentShape(Rectangle())
        }
        .font(.body)
        .imageScale(.large)
    }

    @ViewBuilder
    private var bottomOverlay: some View {
        let topPadding: CGFloat = showsPostSummaryVideoControls && !showsPostSummaryPageIndicator ? 12 : 16
        if #available(iOS 26.0, *) {
            bottomOverlayContent
                .padding(.top, topPadding)
                .padding(.horizontal, 16)
                .padding(.bottom, 16)
                .backport
                .glassEffect(.tinted(.init(.systemGroupedBackground).opacity(0.5)), in: .rect(corners: .concentric, isUniform: true), fallbackBackground: .regularMaterial)
                .padding()
                .transition(.move(edge: .bottom).combined(with: .opacity))
        } else if #available(iOS 17.0, *) {
            bottomOverlayContent
                .padding(.top, topPadding)
                .padding(.horizontal, 16)
                .padding(.bottom, 16)
                .safeAreaPadding(.bottom)
                .backport
                .glassEffect(.regular, in: .rect(cornerRadius: 24, style: .continuous), fallbackBackground: .regularMaterial)
                .transition(.move(edge: .bottom).combined(with: .opacity))
        } else {
            bottomOverlayContent
                .padding()
                .transition(.move(edge: .bottom).combined(with: .opacity))
        }
    }

    private var showsPostSummaryPageIndicator: Bool {
        (chromeVisible || showData) && !isLandscapeViewing && medias.count > 1
    }

    private var showsPostSummaryVideoControls: Bool {
        selectedMediaIsVideo && selectedPlaybackSpeed != nil
    }

    private var bottomOverlayContent: some View {
        VStack(spacing: 8) {
            if showsPostSummaryPageIndicator {
                if post == nil, medias.count > 10 {
                    MediaPageSlider(count: medias.count, page: $selectedIndex)
                } else {
                    LazyPagerIndicator(count: medias.count, page: $selectedIndex)
                }
            }

            if let selectedMedia, case .video(let video) = onEnum(of: selectedMedia), let selectedSpeed = selectedPlaybackSpeed {
                VideoControlView(
                    isPlaying: $isPlaying,
                    timeStore: playbackTimeStore,
                    mediaURL: selectedMedia.url,
                    videoState: videoState,
                    playbackRate: playbackRate,
                    selectedSpeed: selectedSpeed,
                    isFastPlayback: isFastPlayback,
                    onSpeedSelected: video.kind == .video ? { playbackSettings.state.selectSpeed(speed: $0) } : nil
                )
                .id(selectedMedia.url)
            }

        }
    }

    /// 折叠态紧凑帖子卡片的显示条件。点图片切换 showData 时它跟着隐藏/出现，
    /// 这就是「点击图片就不显示」的开关。
    private var showPostCard: Bool {
        if #available(iOS 16.0, *) {
            return false
        }
        return showPostInMediaViewer && post != nil && showData && !isLandscapeViewing && !isDismissing
    }

    private var reservesPostSheet: Bool {
        guard #available(iOS 16.0, *) else { return false }
        return showPostInMediaViewer && post != nil && !isLandscapeViewing && !isDismissing
    }

    private var shouldShowPostSheet: Bool {
        reservesPostSheet && showData && !landscapeTransition.blocksPostSheetPresentation
    }

    private func applyOrientationAction(_ action: MediaViewerOrientationAction) {
        switch action {
        case .none:
            return
        case .setLandscape(true):
            MediaOrientationController.setLandscape(true)
        case .setLandscape(false):
            let generation = landscapeTransition.portraitWaitGeneration
            MediaOrientationController.setLandscape(false) {
                if let generation {
                    landscapeTransition.portraitRotationDidSettle(generation: generation)
                }
            }
        }
    }

    @ViewBuilder
    private func compactPostCard(_ post: UiTimelineV2.Post) -> some View {
        VStack(spacing: 0) {
            RoundedRectangle(cornerRadius: 2.5)
                .fill(.white.opacity(0.35))
                .frame(width: 36, height: 5)
                .padding(.top, 6)
                .padding(.bottom, 8)

            if !isLandscapeViewing, medias.count > 1 {
                LazyPagerIndicator(count: medias.count, page: $selectedIndex)
            }

            if let selectedMedia, case .video = onEnum(of: selectedMedia) {
                VideoControlView(
                    isPlaying: $isPlaying,
                    currentTime: timeBinding(for: selectedMedia.url),
                    videoState: videoState,
                    playbackRate: $playbackRate
                )
                .id(selectedMedia.url)
            }

            if let user = post.user {
                HStack(spacing: 8) {
                    AvatarView(data: user.avatar?.url, customHeader: user.avatar?.customHeaders)
                        .frame(width: 32, height: 32)
                    VStack(alignment: .leading, spacing: 0) {
                        RichText(text: user.name)
                        Text(user.handle.canonical)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                    .onTapGesture {
                        user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                    }
                    if postActionStyle != .hidden {
                        StatusActionsView(data: Array(post.actions), useText: false)
                    }
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.bottom, 10)
        .frame(maxWidth: .infinity)
        .background(Color.black.opacity(0.72))
        .onTapGesture {
            postExpanded = true
        }
    }

    private func toggleChrome() {
        let now = Date()
        // The second tap of a double tap scales the image. Dropping it keeps the
        // chrome from hiding and showing again now that the toggle is immediate.
        guard now.timeIntervalSince(lastChromeTapAt) >= 0.25 else { return }
        lastChromeTapAt = now

        let next = !chromeVisible
        // The card carries the bottom controls, so it has to commit in the same
        // transaction; deferring it used to start the card 320 ms after the bar.
        withAnimation(.easeInOut(duration: 0.2)) {
            chromeVisible = next
            showData = next
        }
    }

    private var isPostSheetExpanded: Bool {
        postSheetPresented && postDetent == .large
    }

    private func collapsePostSheet() {
        withAnimation {
            postDetent = .height(postSummary.height)
        }
    }

    private func presentPostSheet() {
        guard postSummary.hasMeasurement, shouldShowPostSheet, !postSheetPresented else { return }
        postDetent = .height(postSummary.height)
        landscapeTransition.postSheetWillPresent()
        postSheetPresented = true
        postSummary.beginPresentation()
        postSheetSettleGeneration += 1
    }

    private func applyMeasuredPostSummaryHeight(_ height: CGFloat) {
        guard shouldShowPostSheet else { return }
        var transaction = Transaction()
        transaction.disablesAnimations = true
        withTransaction(transaction) {
            guard postSummary.measure(height), postDetent != .large else { return }
            postDetent = .height(postSummary.height)
        }
        guard postSummary.hasMeasurement, !postSheetPresented else { return }
        postSummaryMeasureGeneration += 1
    }

    private var expandedPostScrim: some View {
        Color.black.opacity(0.32)
            .ignoresSafeArea()
            .onTapGesture { collapsePostSheet() }
            .accessibilityAddTraits(.isButton)
            .accessibilityLabel(Text("media_post_collapse"))
            .zIndex(4)
    }

    private func showsPostActions(for post: UiTimelineV2.Post) -> Bool {
        StatusPostLayoutMetrics.hasVisiblePostActions(
            actions: Array(post.actions),
            postActionStyle: postActionStyle,
            postActionLayout: postActionLayout,
            isDetail: true,
            forceHideActions: postActionStyle == .hidden
        )
    }
    @ViewBuilder
    private var postDetailSheet: some View {
        if let post {
            NBNavigationStack {
                ScrollView {
                    StatusView(
                        data: post,
                        isDetail: true,
                        isClickable: false,
                        showAttachments: false,
                        forceHideActions: postActionStyle == .hidden,
                        showParents: false,
                        quotes: quotes
                    )
                    .padding(.horizontal)
                    .padding(.bottom)
                }
                .padding(.top, 24)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button {
                            postExpanded = false
                        } label: {
                            Label {
                                Text("Close")
                            } icon: {
                                Image(systemName: "xmark")
                            }
                        }
                    }
                }
            }
            .flarePresentationDragIndicatorVisible()
            .flarePresentationCompactAdaptationNone()
            .flarePresentationContentInteractionResizes()
            .preferredColorScheme(.dark)
        }
    }

    @ViewBuilder
    private var mediaPostSheet: some View {
        if let post {
            let showsActions = showsPostActions(for: post)
            let content = VStack(spacing: 0) {
                if postDetent == .large {
                    ScrollView {
                        StatusView(
                            data: post,
                            isDetail: true,
                            isClickable: false,
                            showAttachments: false,
                            forceHideActions: postActionStyle == .hidden,
                            showParents: false,
                            quotes: quotes
                        )
                        .padding(.horizontal)
                        .padding(.bottom, StatusPostLayoutMetrics.bottomPadding(showsActions: showsActions))
                    }
                    .padding(.top, 24)
                } else {
                    postSummary(for: post)
                        .flareOnGeometry({ proxy in proxy.size }, action: { size in
                            guard size.width > 1 else { return }
                            applyMeasuredPostSummaryHeight(size.height)
                        })
                        .frame(minHeight: 0, maxHeight: .infinity, alignment: .top)
                }
            }

            Group {
                if #available(iOS 26.0, *) {
                    content
                } else {
                    content.flarePresentationBackgroundMaterial(regular: postDetent == .large)
                }
            }
            #if DEBUG
            .mediaViewerTestSheetLayout(isCompact: postDetent != .large)
            #endif
            .mediaViewerPresentationDetents(height: postSummary.height, selection: $postDetent)
            .flarePresentationCompactAdaptationNone()
            .flarePresentationDragIndicatorVisible()
            .flarePresentationContentInteractionResizes()
            .flarePresentationBackgroundInteractionEnabled()
            .interactiveDismissDisabled()
            .preferredColorScheme(.dark)
        }
    }

    private func postSummary(for post: UiTimelineV2.Post) -> some View {
        let showsActions = showsPostActions(for: post)
        return VStack(spacing: 8) {
            bottomOverlayContent
            VStack(spacing: 0) {
                if let user = post.user {
                    UserCompatView(data: user, subtitle: post.authorSubtitle, trailing: { EmptyView() }) {
                        user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                    }
                    .environment(\.isPostContent, true)
                }
                if showsActions {
                    StatusActionsView(
                        data: Array(post.actions),
                        useText: false,
                        topPadding: post.user != nil ? StatusPostLayoutMetrics.actionsSpacing : 0,
                        isDetail: true,
                        postKey: String(describing: post.statusKey)
                    )
                    .padding(.horizontal, -4)
                }
            }
        }
        .padding(.horizontal)
        .padding(
            .top,
            MediaViewerPostSummaryState.topPadding(
                showsVideoControls: showsPostSummaryVideoControls,
                showsPageIndicator: showsPostSummaryPageIndicator
            )
        )
        .padding(.bottom, StatusPostLayoutMetrics.bottomPadding(showsActions: showsActions))
        .fixedSize(horizontal: false, vertical: true)
    }

    private var pagerSelectedIndex: Binding<Int> {
        Binding(
            get: {
                selectedIndex
            },
            set: { newValue in
                let nextIndex = clampedIndex(newValue, count: medias.count)
                if protectInitialPagerSelection,
                   selectedIndex > 0,
                   nextIndex < selectedIndex {
                    return
                }
                protectInitialPagerSelection = false
                selectedIndex = nextIndex
            }
        )
    }

    private var selectedMedia: (any UiMedia)? {
        guard medias.indices.contains(selectedIndex) else {
            return nil
        }
        return medias[selectedIndex]
    }

    private var selectedMediaIsVideo: Bool {
        selectedMedia?.isVideoMedia == true
    }

    private var shouldShowBottomOverlay: Bool {
        if selectedMediaIsVideo {
            return chromeVisible
        }
        return chromeVisible && !isLandscapeViewing && (medias.count > 1)
    }

    private var shouldShowFloatingFastPlaybackOverlay: Bool {
        selectedMediaIsVideo && isFastPlayback && !postSheetPresented && !shouldShowPostSheet && !isDismissing
    }

    private var mediaSignature: String {
        medias.map { $0.url }.joined(separator: "\n")
    }

    private var selectedPlaybackSpeed: VideoPlaybackSpeed? {
        guard let selectedMedia, case .video(let video) = onEnum(of: selectedMedia) else { return nil }
        return playbackSettings.state.speedFor(media: video)
    }

    private func applyInitialSelectionIfNeeded() {
        guard !medias.isEmpty else {
            return
        }
        if !didApplyInitialSelection || selectedIndex >= medias.count {
            let initialSelection = clampedIndex(initialIndex, count: medias.count)
            selectedIndex = initialSelection
            protectInitialPagerSelection = initialSelection > 0
            didApplyInitialSelection = true
        }
    }

    private func clampedIndex(_ index: Int, count: Int) -> Int {
        guard count > 0 else {
            return 0
        }
        return min(max(index, 0), count - 1)
    }

    private func updateDismissGesture(_ pan: MediaViewerDismissPan) {
        guard !isDismissing else { return }
        dismissTransform = MediaViewerDismissGesturePolicy.transform(
            translation: pan.translation,
            startLocation: pan.startLocation,
            containerSize: pan.containerSize
        )
        opacity = 1 - MediaViewerDismissGesturePolicy.progress(
            translationY: pan.translation.y,
            containerHeight: pan.containerSize.height
        )
    }

    private func endDismissGesture(_ pan: MediaViewerDismissPan) -> Bool {
        guard !isDismissing else { return true }
        let shouldDismiss: Bool
        if let edge = pan.overscrollEdge {
            shouldDismiss = MediaViewerDismissGesturePolicy.shouldDismissOverscroll(
                translationY: pan.translation.y,
                velocityY: pan.velocity.y,
                containerHeight: pan.containerSize.height,
                edge: edge
            )
        } else {
            shouldDismiss = MediaViewerDismissGesturePolicy.shouldDismiss(
                translationY: pan.translation.y,
                velocityY: pan.velocity.y,
                containerHeight: pan.containerSize.height
            )
        }
        guard shouldDismiss else {
            cancelDismissGesture()
            return false
        }

        isDismissing = true
        landscapeTransition.beginViewerDismissal()
        let direction = pan.overscrollEdge ?? MediaViewerDismissGesturePolicy.dismissDirection(
            translationY: pan.translation.y,
            velocityY: pan.velocity.y
        )
        withAnimation(.linear(duration: 0.2)) {
            dismissTransform.offset.height = direction * pan.containerSize.height
            opacity = 0
        }
        // iOS 15 回退：withAnimation(_:completionCriteria:_:completion:) 是 iOS 17 API，
        // 这里按动画时长延迟收尾，效果一致。
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                dismiss()
            }
        }
        return true
    }

    private func cancelDismissGesture() {
        guard !isDismissing else { return }
        withAnimation(.spring(response: 0.25, dampingFraction: 0.9)) {
            // Keep the anchor so the media springs back along the path it was dragged.
            dismissTransform.offset = .zero
            dismissTransform.scale = 1
            opacity = 1
        }
    }

    private func saveMedia(
        _ media: any UiMedia,
        showsDownloadStarted: Bool = true,
        showsSaveResult: Bool = true,
        completion: (@Sendable (Bool) -> Void)? = nil
    ) {
        let media = imageTranslation.state.displayed(media: media)
        switch onEnum(of: media) {
        case .ugoira(let animation):
            MediaSaver.shared.saveUgoira(animation, fileName: fileName(for: media), showsSaveResult: showsSaveResult, completion: completion)
        case .image(let image):
            MediaSaver.shared.saveImage(
                media: image,
                showsDownloadStarted: showsDownloadStarted,
                showsSaveResult: showsSaveResult,
                completion: completion
            )
        case .gif(let gif):
            MediaSaver.shared.saveImage(
                media: gif,
                showsDownloadStarted: showsDownloadStarted,
                showsSaveResult: showsSaveResult,
                completion: completion
            )
        case .video(let video):
            MediaSaver.shared.saveVideo(
                media: video,
                showsDownloadStarted: showsDownloadStarted,
                showsSaveResult: showsSaveResult,
                completion: completion
            )
        case .audio(let audio):
            MediaSaver.shared.saveFile(
                media: audio,
                fileName: fileName(for: media),
                showsDownloadStarted: showsDownloadStarted,
                showsSaveResult: showsSaveResult,
                completion: completion
            )
        }
    }

    private func saveAllMedia() {
        guard !medias.isEmpty else {
            return
        }

        // 纯图片的帖子一次性批量写入相册（单个 performChanges），
        // 逐张并发写会让系统只接受其中一个，表现就是「下载全部」只存进去一部分。
        let imageItems = medias.compactMap { MediaSaver.imageSaveItem(for: $0) }
        if imageItems.count == medias.count {
            MediaSaver.shared.saveImages(imageItems)
            return
        }

        MediaSaver.shared.showDownloadStarted()
        let tracker = MediaViewerBatchSaveTracker(count: medias.count)

        let onComplete: @Sendable (Bool) -> Void = { success in
            Task {
                if let batchSuccess = await tracker.complete(success: success) {
                    await MainActor.run {
                        MediaSaver.shared.showBatchSaveResult(success: batchSuccess)
                    }
                }
            }
        }

        for media in medias {
            saveMedia(
                media,
                showsDownloadStarted: false,
                showsSaveResult: false,
                completion: onComplete
            )
        }
    }

    private func fileName(for media: any UiMedia) -> String {
        if let statusKey = shareContext?.statusKey {
            let mediaIndex = medias.firstIndex { $0.url == media.url } ?? 0
            return MediaFileNamePolicy.shared.statusMediaFileName(
                statusKey: statusKey,
                userHandle: shareContext?.userHandle ?? "unknown",
                media: media,
                mediaIndex: Int32(mediaIndex)
            )
        }
        return MediaFileNamePolicy.shared.rawMediaFileName(media: media)
    }

    private func shareSelectedImage(_ media: any UiMedia) {
        let displayed = imageTranslation.state.displayed(media: media)
        if let url = URL(string: displayed.url), url.isFileURL {
            guard let file = try? ImageTranslationExportFile.prepare(url), let presenter = topViewController() else { return }
            let controller = UIActivityViewController(activityItems: [file], applicationActivities: nil)
            controller.popoverPresentationController?.sourceView = presenter.view
            controller.popoverPresentationController?.sourceRect = presenter.view.bounds
            presenter.present(controller, animated: true)
            return
        }
        guard !isPreparingShare,
              case .image(let image) = onEnum(of: media) else {
            return
        }

        let sourceURL = image.url
        isPreparingShare = true
        Task {
            defer {
                isPreparingShare = false
            }
            do {
                let fileURL = try await OriginalImageShareFile.make(
                    media: image,
                    statusKey: shareContext?.statusKey,
                    userHandle: shareContext?.userHandle,
                    onPreparingNeeded: {
                        MediaSaver.showPreparingMedia()
                    }
                )
                guard !Task.isCancelled,
                      selectedMedia?.url == sourceURL,
                      let presenter = topViewController() else {
                    return
                }
                let controller = UIActivityViewController(activityItems: [fileURL], applicationActivities: nil)
                controller.popoverPresentationController?.sourceView = presenter.view
                controller.popoverPresentationController?.sourceRect = presenter.view.bounds
                presenter.present(controller, animated: true)
            } catch {
                return
            }
        }
    }

    private func topViewController() -> UIViewController? {
        let rootViewController = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }?
            .windows
            .first { $0.isKeyWindow }?
            .rootViewController
        return topViewController(from: rootViewController)
    }

    private func topViewController(from viewController: UIViewController?) -> UIViewController? {
        if let navigationController = viewController as? UINavigationController {
            return topViewController(from: navigationController.visibleViewController)
        }
        if let tabBarController = viewController as? UITabBarController {
            return topViewController(from: tabBarController.selectedViewController)
        }
        if let presentedViewController = viewController?.presentedViewController {
            return topViewController(from: presentedViewController)
        }
        return viewController
    }
}

private struct MediaViewerDismissPan {
    let translation: CGPoint
    let velocity: CGPoint
    let startLocation: CGPoint
    let containerSize: CGSize
    /// Set when a tall image's scroll drag was continued past its top (1) or bottom (-1) edge.
    var overscrollEdge: CGFloat? = nil
}

private struct MediaViewerDismissGestureHost: UIViewRepresentable {
    let enabled: Bool
    let chromeTapEnabled: Bool
    let chromeVisible: Bool
    let onChanged: (MediaViewerDismissPan) -> Void
    let onEnded: (MediaViewerDismissPan) -> Bool
    let onCancelled: () -> Void
    let onChromeTap: () -> Void

    func makeUIView(context: Context) -> MediaViewerDismissGestureHostView {
        let view = MediaViewerDismissGestureHostView()
        view.backgroundColor = .clear
        view.onWindowChanged = { [weak coordinator = context.coordinator, weak view] in
            coordinator?.installGesture(from: view)
        }
        return view
    }

    func updateUIView(_ uiView: MediaViewerDismissGestureHostView, context: Context) {
        context.coordinator.enabled = enabled
        context.coordinator.chromeTapEnabled = chromeTapEnabled
        context.coordinator.chromeVisible = chromeVisible
        context.coordinator.onChanged = onChanged
        context.coordinator.onEnded = onEnded
        context.coordinator.onCancelled = onCancelled
        context.coordinator.onChromeTap = onChromeTap
        DispatchQueue.main.async {
            context.coordinator.installGesture(from: uiView)
        }
    }

    static func dismantleUIView(
        _ uiView: MediaViewerDismissGestureHostView,
        coordinator: Coordinator
    ) {
        coordinator.uninstallGesture()
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(
            onChanged: onChanged,
            onEnded: onEnded,
            onCancelled: onCancelled,
            onChromeTap: onChromeTap
        )
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var enabled = true
        var chromeTapEnabled = true
        var chromeVisible = true
        var onChanged: (MediaViewerDismissPan) -> Void
        var onEnded: (MediaViewerDismissPan) -> Bool
        var onCancelled: () -> Void
        var onChromeTap: () -> Void

        private weak var sourceView: UIView?
        private weak var installedWindow: UIWindow?
        private weak var touchedZoomScrollView: UIScrollView?
        private weak var touchedVerticalScrollView: UIScrollView?
        private var touchedZoomScrollViewInitialOffset: CGPoint?
        private var panRecognizer: UIPanGestureRecognizer?
        private var chromeTapRecognizer: UITapGestureRecognizer?
        private var panStartLocation: CGPoint = .zero
        private var panDidBegin = false
        /// A tall image's own scroll view, watched so a drag that reaches its edge can turn into a dismiss.
        private weak var overscrollScrollView: UIScrollView?
        private weak var overscrollZoomScrollView: UIScrollView?
        private var overscrollEdge: CGFloat?
        private var overscrollBaseLocation: CGPoint = .zero
        private var overscrollStartLocation: CGPoint = .zero

        init(
            onChanged: @escaping (MediaViewerDismissPan) -> Void,
            onEnded: @escaping (MediaViewerDismissPan) -> Bool,
            onCancelled: @escaping () -> Void,
            onChromeTap: @escaping () -> Void
        ) {
            self.onChanged = onChanged
            self.onEnded = onEnded
            self.onCancelled = onCancelled
            self.onChromeTap = onChromeTap
        }

        func installGesture(from view: UIView?) {
            sourceView = view
            guard let window = view?.window, installedWindow !== window else { return }
            uninstallGesture()
            sourceView = view

            let recognizer = MediaViewerDismissPanGestureRecognizer(target: self, action: #selector(handlePan(_:)))
            recognizer.maximumNumberOfTouches = 1
            recognizer.cancelsTouchesInView = false
            // iOS 15 回退：默认 delaysTouchesEnded=true 会让窗口级手势在判定期间
            // 扣留"抬起"事件，导致下方 PagerView/ZoomableView 的捏合与点按识别器
            // 收不到完整触摸序列而失效。显式关掉，让缩放与点按正常触发。
            recognizer.delaysTouchesBegan = false
            recognizer.delaysTouchesEnded = false
            recognizer.delegate = self
            window.addGestureRecognizer(recognizer)

            let tap = UITapGestureRecognizer(target: self, action: #selector(handleChromeTap(_:)))
            tap.cancelsTouchesInView = false
            tap.delaysTouchesEnded = false
            tap.delegate = self
            window.addGestureRecognizer(tap)

            installedWindow = window
            panRecognizer = recognizer
            chromeTapRecognizer = tap
        }

        func uninstallGesture() {
            if let panRecognizer {
                installedWindow?.removeGestureRecognizer(panRecognizer)
            }
            if let chromeTapRecognizer {
                installedWindow?.removeGestureRecognizer(chromeTapRecognizer)
            }
            installedWindow = nil
            touchedZoomScrollView = nil
            touchedVerticalScrollView = nil
            touchedZoomScrollViewInitialOffset = nil
            panRecognizer = nil
            chromeTapRecognizer = nil
            cancelOverscrollHandoff()
            observeOverscroll(of: nil, zoomScrollView: nil)
        }

        @objc private func handleChromeTap(_ recognizer: UITapGestureRecognizer) {
            guard chromeTapEnabled, recognizer.state == .ended else { return }
            onChromeTap()
        }

        @objc private func handlePan(_ recognizer: UIPanGestureRecognizer) {
            guard let sourceView else { return }
            let translation = recognizer.translation(in: sourceView)
            if recognizer.state == .began {
                // Recognition starts after some movement; anchor where the finger first landed.
                let location = recognizer.location(in: sourceView)
                panStartLocation = CGPoint(x: location.x - translation.x, y: location.y - translation.y)
            }
            let pan = MediaViewerDismissPan(
                translation: translation,
                velocity: recognizer.velocity(in: sourceView),
                startLocation: panStartLocation,
                containerSize: sourceView.bounds.size
            )

            switch recognizer.state {
            case .began, .changed:
                panDidBegin = true
                holdTouchedZoomScrollPosition()
                onChanged(pan)
            case .ended:
                let didDismiss = onEnded(pan)
                finishTrackingTouchedScrollView(didDismiss: didDismiss)
                panDidBegin = false
            case .cancelled, .failed:
                // Yielding before the pan begins must not spring the image or pin the scroll view.
                if panDidBegin {
                    onCancelled()
                    finishTrackingTouchedScrollView(didDismiss: false)
                } else {
                    touchedZoomScrollView = nil
                    touchedVerticalScrollView = nil
                    touchedZoomScrollViewInitialOffset = nil
                }
                panDidBegin = false
            default:
                break
            }
        }

        private func owningViewController(of view: UIView) -> UIViewController? {
            var responder: UIResponder? = view
            while let current = responder {
                if let controller = current as? UIViewController { return controller }
                responder = current.next
            }
            return nil
        }

        func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
            guard gestureRecognizer === panRecognizer else { return true }
            guard enabled,
                  let panRecognizer,
                  let sourceView else { return false }
            let velocity = panRecognizer.velocity(in: sourceView)
            let translation = panRecognizer.translation(in: sourceView)
            guard MediaViewerDismissGesturePolicy.shouldBegin(
                velocityX: velocity.x,
                velocityY: velocity.y,
                zoomScale: touchedZoomScrollView?.zoomScale,
                minimumZoomScale: touchedZoomScrollView?.minimumZoomScale,
                translationX: translation.x,
                translationY: translation.y
            ) else {
                return false
            }
            return MediaViewerDismissGesturePolicy.shouldBeginDismissPan(
                in: touchedVerticalScrollView,
                velocityY: velocity.y,
                translationY: translation.y
            )
        }

        func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
            guard let sourceView, let window = installedWindow else { return false }
            // The recognizer is installed on UIWindow, so screen bounds alone also include sheets.
            guard let viewer = owningViewController(of: sourceView)?.view,
                  let touchedView = touch.view,
                  MediaViewerDismissGesturePolicy.belongsToViewer(touchedView, viewer: viewer) else {
                return false
            }
            let point = touch.location(in: window)
            guard sourceView.convert(sourceView.bounds, to: window).contains(point) else {
                return false
            }
            if gestureRecognizer === chromeTapRecognizer {
                guard chromeTapEnabled else { return false }
                return !chromeVisible || MediaViewerDismissGesturePolicy.touchesPager(touchedView)
            }
            guard enabled else { return false }
            guard !MediaViewerDismissGesturePolicy.touchesInteractiveControl(touchedView) else {
                return false
            }
            let touchedScrollViews = ancestorScrollViews(from: touch.view)
            touchedZoomScrollView = touchedScrollViews.first {
                $0.maximumZoomScale > $0.minimumZoomScale
            }
            touchedVerticalScrollView = touchedScrollViews.first {
                MediaViewerDismissGesturePolicy.hasScrollableVerticalContent($0)
            }
            touchedZoomScrollViewInitialOffset = touchedZoomScrollView?.contentOffset
            // Only a tall image scrolling inside the pager's zoom view hands its edge drag to the dismiss.
            if let vertical = touchedVerticalScrollView,
               let zoom = touchedZoomScrollView,
               vertical !== zoom,
               vertical.isDescendant(of: zoom) {
                observeOverscroll(of: vertical, zoomScrollView: zoom)
            } else {
                observeOverscroll(of: nil, zoomScrollView: nil)
            }
            return true
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldBeRequiredToFailBy otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            guard gestureRecognizer === panRecognizer else { return false }
            let velocityY = panRecognizer?.velocity(in: sourceView).y ?? 0
            let translationY = panRecognizer?.translation(in: sourceView).y ?? 0
            if MediaViewerDismissGesturePolicy.shouldTakePriority(
                over: otherGestureRecognizer,
                velocityY: velocityY,
                translationY: translationY
            ) {
                return true
            }
            guard let sourceView,
                  let viewer = owningViewController(of: sourceView)?.view else {
                return false
            }
            return MediaViewerDismissGesturePolicy.delaysPanOutsideViewer(
                otherGestureRecognizer,
                viewer: viewer
            )
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            MediaViewerDismissGesturePolicy.allowsSimultaneousRecognition(
                chromeTap: gestureRecognizer === chromeTapRecognizer,
                otherIsTap: otherGestureRecognizer is UITapGestureRecognizer
            )
        }

        private func observeOverscroll(of scrollView: UIScrollView?, zoomScrollView: UIScrollView?) {
            // The watched page went away mid-handoff (LazyPager reuse, or the image switching layout),
            // so no end event will arrive. Release the media instead of leaving it part-way dismissed.
            if overscrollEdge != nil, overscrollScrollView == nil {
                cancelOverscrollHandoff()
            }
            // Never swap the watched view in the middle of a handoff.
            guard overscrollEdge == nil else { return }
            overscrollZoomScrollView = zoomScrollView
            guard overscrollScrollView !== scrollView else { return }
            overscrollScrollView?.panGestureRecognizer.removeTarget(
                self,
                action: #selector(handleOverscrollPan(_:))
            )
            overscrollScrollView = scrollView
            // Added after UIScrollView's own target, so it runs after the scroll view applied each pan
            // update. Pinning the offset and stopping deceleration on release both rely on that order.
            scrollView?.panGestureRecognizer.addTarget(self, action: #selector(handleOverscrollPan(_:)))
        }

        private func cancelOverscrollHandoff() {
            guard overscrollEdge != nil else { return }
            overscrollEdge = nil
            onCancelled()
        }

        /// A tall image's scroll drag that reaches an edge keeps going as a dismiss in the same gesture.
        /// The image stays pinned to that edge while the finger past it drives the dismiss transform.
        @objc private func handleOverscrollPan(_ recognizer: UIPanGestureRecognizer) {
            guard let sourceView,
                  let scrollView = recognizer.view as? UIScrollView,
                  scrollView === overscrollScrollView else { return }
            let location = recognizer.location(in: sourceView)
            let velocity = recognizer.velocity(in: sourceView)

            switch recognizer.state {
            case .began, .changed:
                if let edge = overscrollEdge {
                    // A second finger is a pinch, not a dismiss.
                    guard recognizer.numberOfTouches <= 1 else {
                        cancelOverscrollHandoff()
                        return
                    }
                    let edgeOffsetY = MediaViewerDismissGesturePolicy.edgeOffsetY(in: scrollView, edge: edge)
                    guard let translationY = MediaViewerDismissGesturePolicy.overscrollTranslationY(
                        locationY: location.y,
                        baseLocationY: overscrollBaseLocation.y,
                        edge: edge
                    ) else {
                        // The finger came back past the edge: the image scrolls again, from the edge
                        // by only the distance the finger moved back past it.
                        overscrollEdge = nil
                        scrollView.contentOffset.y = edgeOffsetY - (location.y - overscrollBaseLocation.y)
                        onChanged(overscrollPan(translationY: 0, location: location, velocity: velocity, edge: edge))
                        return
                    }
                    if scrollView.contentOffset.y != edgeOffsetY {
                        scrollView.contentOffset.y = edgeOffsetY
                    }
                    onChanged(overscrollPan(translationY: translationY, location: location, velocity: velocity, edge: edge))
                } else {
                    guard enabled, !panDidBegin, recognizer.numberOfTouches <= 1, overscrollZoomIsAtMinimum,
                          let edge = MediaViewerDismissGesturePolicy.overscrollEdge(
                              in: scrollView,
                              fingerVelocityY: velocity.y
                          ) else { return }
                    let edgeOffsetY = MediaViewerDismissGesturePolicy.edgeOffsetY(in: scrollView, edge: edge)
                    let alreadyPulled = MediaViewerDismissGesturePolicy.overscrollAmount(
                        contentOffsetY: scrollView.contentOffset.y,
                        edgeOffsetY: edgeOffsetY,
                        edge: edge
                    )
                    overscrollEdge = edge
                    overscrollStartLocation = location
                    // Start from the rubber-band distance so the media does not jump at the handoff.
                    overscrollBaseLocation = CGPoint(x: location.x, y: location.y - alreadyPulled * edge)
                    scrollView.contentOffset.y = edgeOffsetY
                    onChanged(overscrollPan(
                        translationY: alreadyPulled * edge,
                        location: location,
                        velocity: velocity,
                        edge: edge
                    ))
                }
            case .ended:
                guard let edge = overscrollEdge else { return }
                overscrollEdge = nil
                let didDismiss = onEnded(overscrollPan(
                    translationY: location.y - overscrollBaseLocation.y,
                    location: location,
                    velocity: velocity,
                    edge: edge
                ))
                // Stop the scroll view's bounce at the edge, but keep a deliberate fling back into the image.
                if MediaViewerDismissGesturePolicy.shouldStopScrollAtEdgeOnRelease(
                    didDismiss: didDismiss,
                    velocityY: velocity.y,
                    edge: edge
                ) {
                    let edgeOffsetY = MediaViewerDismissGesturePolicy.edgeOffsetY(in: scrollView, edge: edge)
                    scrollView.setContentOffset(CGPoint(x: scrollView.contentOffset.x, y: edgeOffsetY), animated: false)
                }
            case .cancelled, .failed:
                cancelOverscrollHandoff()
            default:
                break
            }
        }

        private var overscrollZoomIsAtMinimum: Bool {
            guard let zoom = overscrollZoomScrollView else { return true }
            return zoom.zoomScale <= zoom.minimumZoomScale + 0.001
        }

        private func overscrollPan(
            translationY: CGFloat,
            location: CGPoint,
            velocity: CGPoint,
            edge: CGFloat
        ) -> MediaViewerDismissPan {
            MediaViewerDismissPan(
                translation: CGPoint(
                    x: translationY == 0 ? 0 : location.x - overscrollBaseLocation.x,
                    y: translationY
                ),
                velocity: velocity,
                startLocation: overscrollStartLocation,
                containerSize: sourceView?.bounds.size ?? .zero,
                overscrollEdge: edge
            )
        }

        private func ancestorScrollViews(from view: UIView?) -> [UIScrollView] {
            var scrollViews: [UIScrollView] = []
            var candidate = view
            while let current = candidate, current !== installedWindow {
                if let scrollView = current as? UIScrollView {
                    scrollViews.append(scrollView)
                }
                candidate = current.superview
            }
            return scrollViews
        }

        private func holdTouchedZoomScrollPosition() {
            guard let touchedZoomScrollView, let touchedZoomScrollViewInitialOffset else { return }
            guard touchedZoomScrollView.contentOffset != touchedZoomScrollViewInitialOffset else { return }
            touchedZoomScrollView.setContentOffset(touchedZoomScrollViewInitialOffset, animated: false)
        }

        private func finishTrackingTouchedScrollView(didDismiss: Bool) {
            if MediaViewerDismissGesturePolicy.shouldHoldTouchedScrollPosition(didDismiss: didDismiss) {
                holdTouchedZoomScrollPosition()
            }
            touchedZoomScrollView = nil
            touchedVerticalScrollView = nil
            touchedZoomScrollViewInitialOffset = nil
        }
    }
}

private final class MediaViewerDismissPanGestureRecognizer: UIPanGestureRecognizer {
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) {
        super.touchesMoved(touches, with: event)
        guard state == .possible, let view else { return }
        let translation = translation(in: view)
        if MediaViewerDismissGesturePolicy.shouldYieldToHorizontalPan(
            translationX: translation.x,
            translationY: translation.y
        ) {
            state = .failed
        }
    }
}

private final class MediaViewerDismissGestureHostView: UIView {
    var onWindowChanged: (() -> Void)?

    override func didMoveToWindow() {
        super.didMoveToWindow()
        onWindowChanged?()
    }

    // iOS 16/17 上 SwiftUI 会尊重此覆写让覆盖层透传触摸；iOS 15 的可靠透传
    // 由 SwiftUI 侧的 .allowsHitTesting(false) 保证（见 body 中对该宿主的使用）。
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        false
    }
}

private struct MediaViewerContextMenu: View {
    let media: any UiMedia
    let showsDownloadAll: Bool
    let isPreparingShare: Bool
    let onDownload: () -> Void
    let onDownloadAll: () -> Void
    let onShareImage: () -> Void
    let onCopyLink: () -> Void

    var body: some View {
        Button(action: onDownload) {
            Label {
                Text("media_menu_download", bundle: .main)
            } icon: {
                Image(fontAwesome: .download)
            }
        }

        if showsDownloadAll {
            Button(action: onDownloadAll) {
                Label {
                    Text("media_menu_download_all", bundle: .main)
                } icon: {
                    Image(fontAwesome: .download)
                }
            }
        }

        if case .image = onEnum(of: media) {
            Button(action: onShareImage) {
                Label {
                    Text("media_menu_share_image", bundle: .main)
                } icon: {
                    Image(fontAwesome: .shareNodes)
                }
            }
            .disabled(isPreparingShare)
        }

        Button(action: onCopyLink) {
            Label {
                Text("media_menu_copy_link", bundle: .main)
            } icon: {
                Image(systemName: "doc.on.doc")
            }
        }
    }
}

private actor MediaViewerBatchSaveTracker {
    private var remainingCount: Int
    private var hasFailure = false

    init(count: Int) {
        remainingCount = count
    }

    func complete(success: Bool) -> Bool? {
        hasFailure = hasFailure || !success
        remainingCount -= 1
        guard remainingCount == 0 else {
            return nil
        }
        return !hasFailure
    }
}

private struct MediaPageSlider: View {
    let count: Int
    @Binding var page: Int

    var body: some View {
        let maxPage = max(count - 1, 0)
        let displayedPage = clampedPage(page, maxPage: maxPage)

        HStack(spacing: 10) {
            Text(verbatim: "\(displayedPage + 1)")
                .frame(minWidth: 24, alignment: .trailing)

            Slider(
                value: Binding(
                    get: {
                        Double(displayedPage)
                    },
                    set: { newValue in
                        page = clampedPage(Int(newValue.rounded()), maxPage: maxPage)
                    }
                ),
                in: 0...Double(maxPage),
                step: 1
            )
            .accessibilityLabel(
                Text("media_page_position", bundle: .main)
            )
            .accessibilityValue(Text(verbatim: "\(displayedPage + 1) of \(count)"))

            Text(verbatim: "\(count)")
                .frame(minWidth: 24, alignment: .leading)
        }
        .font(.caption.weight(.semibold))
        .monospacedDigit()
        .frame(minWidth: 220, maxWidth: 360)
    }

    private func clampedPage(_ value: Int, maxPage: Int) -> Int {
        min(max(value, 0), maxPage)
    }
}

private extension View {
    @ViewBuilder
    func mediaViewerPresentationDetents(
        height: CGFloat,
        selection: Binding<FlareSheetDetent>
    ) -> some View {
        if #available(iOS 16.0, *) {
            self.presentationDetents(
                [.height(height), .large],
                selection: Binding<PresentationDetent>(
                    get: { selection.wrappedValue == .large ? .large : .height(height) },
                    set: { detent in
                        selection.wrappedValue = detent == .large ? .large : .height(height)
                    }
                )
            )
        } else {
            self
        }
    }
}
