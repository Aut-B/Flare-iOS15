#if DEBUG
import AVFoundation
import FlareAppleCore
import FlareAppleUI
import Kingfisher
import KotlinSharedUI
import LazyPager
import NavigationBackport
import SwiftUI
import UIKit

/// Offline fixtures exercise the real viewer and translation settings.
struct MediaViewerTestFixture: View {
    @State private var presented = false
    @State private var dismissed = false
    @State private var medias: [any UiMedia] = []
    @State private var pastedErrorDetails = ""
    @State private var orientationTransitions: [String] = []
    private let video = ProcessInfo.processInfo.arguments.contains("--video")
    private let indicator = ProcessInfo.processInfo.arguments.contains("--indicator")
    private let withoutPost = ProcessInfo.processInfo.arguments.contains("--without-post")
    private let hidePostActions = ProcessInfo.processInfo.arguments.contains("--hide-post-actions")
    private let translationSettings = ProcessInfo.processInfo.arguments.contains("--translation-settings")
    private let tallImage = ProcessInfo.processInfo.arguments.contains("--tall-image")

    var body: some View {
        VStack {
            if !medias.isEmpty {
                Button("Open media") {
                    orientationTransitions = []
                    presented = true
                }
                .accessibilityIdentifier("media-fixture-open")
            }
            if dismissed { Text("Media dismissed") }
            if ProcessInfo.processInfo.arguments.contains("--image-translation-error-fixture") {
                TextEditor(text: $pastedErrorDetails)
                    .frame(height: 120)
                    .accessibilityLabel("Paste error details")
                    .accessibilityIdentifier("media-fixture-paste-error-details")
            }
        }
        .task {
            await configureTranslationFixture()
            var items = [await makeMedia()]
            if indicator { items.append(await makeMedia(index: 1)) }
            medias = items
        }
        .fullScreenCover(isPresented: $presented, onDismiss: { dismissed = true }) {
            NBNavigationStack {
                if translationSettings {
                    TranslationConfigScreen()
                } else if !medias.isEmpty {
                    MediaViewerScreen(
                        medias: medias, initialIndex: 0, preview: nil,
                        post: withoutPost ? nil : makePost(medias: medias)
                    )
                    .environment(\.globalAppearance, GlobalAppearance.companion.Default)
                    .environment(\.timelineAppearance, TimelinePresentationAppearancePatchHelper.shared.setPostActionStyle(
                        patch: AppearancePatch.companion.EMPTY,
                        value: hidePostActions ? .hidden : .leftAligned
                    ).toTimelineAppearance())
                }
            }
            .background(ClearFullScreenBackground())
            .background(
                MediaViewerOrientationTransitionObserver { orientation in
                    orientationTransitions.append(orientation)
                }
            )
            .overlay(alignment: .topLeading) {
                Color.clear
                    .frame(width: 1, height: 1)
                    .allowsHitTesting(false)
                    .accessibilityElement(children: .ignore)
                    .accessibilityIdentifier("media-fixture-orientation-transitions")
                    .accessibilityValue(orientationTransitions.joined(separator: ","))
            }
            .preferredColorScheme(.dark)
        }
    }

    @MainActor
    private func configureTranslationFixture() async {
        let settings = KotlinPresenter(presenter: ImageTranslationSettingsPresenter())
        if ProcessInfo.processInfo.arguments.contains("--image-translation-prefill-fixture") {
            let basic = KotlinPresenter(presenter: AiConfigPresenter(agentConfig: false))
            basic.state.setOpenAIServerUrl(value: "http://127.0.0.1:18473/v1")
            basic.state.setOpenAIApiKey(value: "prefill-fixture-key")
            basic.state.setOpenAIModel(value: "prefill-fixture-image")
            for _ in 0..<250 {
                if basic.state.openAIModel == "prefill-fixture-image"
                    && basic.state.openAIApiKey == "prefill-fixture-key"
                    && basic.state.openAIServerUrl == "http://127.0.0.1:18473/v1" { break }
                try? await Task.sleep(nanoseconds: 20_000_000)
            }
            settings.state.selectProvider(provider: .openAiimages)
            for _ in 0..<250 {
                if settings.state.config.provider == .openAiimages { break }
                try? await Task.sleep(nanoseconds: 20_000_000)
            }
            let state = settings.state
            state.setUseSharedConfig(value: true)
            state.setField(id: "baseUrl", value: "")
            state.setField(id: "apiKey", value: "")
            state.setField(id: "model", value: "")
            let prompt = "Keep the image prompt " + UUID().uuidString
            state.setField(id: "prompt", value: prompt)
            for _ in 0..<250 {
                if settings.state.useSharedConfig
                    && settings.state.config.value(id: "model") == "prefill-fixture-image"
                    && settings.state.config.value(id: "prompt") == prompt { return }
                try? await Task.sleep(nanoseconds: 20_000_000)
            }
            assertionFailure("Could not prepare persisted empty fields with shared AI configuration")
            return
        }
        if translationSettings {
            settings.state.selectProvider(provider: .gemini)
            for _ in 0..<250 {
                if settings.state.config.provider == .gemini { break }
                try? await Task.sleep(nanoseconds: 20_000_000)
            }
            settings.state.setField(id: "baseUrl", value: "http://127.0.0.1:18473/v1beta")
            for _ in 0..<250 {
                if settings.state.config.value(id: "baseUrl") == "http://127.0.0.1:18473/v1beta" { break }
                try? await Task.sleep(nanoseconds: 20_000_000)
            }
        }
        if !ProcessInfo.processInfo.arguments.contains("--image-translation-fixture") {
            settings.state.selectProvider(provider: .disabled)
            for _ in 0..<250 {
                if settings.state.config.provider == .disabled { return }
                try? await Task.sleep(nanoseconds: 20_000_000)
            }
            assertionFailure("Could not disable providers for the offline fixture")
            return
        }
        settings.state.selectProvider(provider: .openAiimages)
        for _ in 0..<250 {
            if settings.state.config.provider == .openAiimages { break }
            try? await Task.sleep(nanoseconds: 20_000_000)
        }
        let state = settings.state
        state.setUseSharedConfig(value: false)
        let prompt = "Translate visible text into {targetLanguage}. Offline fixture " + UUID().uuidString
        state.setField(id: "prompt", value: prompt)
        state.setField(id: "baseUrl", value: "http://127.0.0.1:18473/v1")
        state.setField(id: "apiKey", value: "offline-fixture-key")
        let model = ProcessInfo.processInfo.arguments.contains("--image-translation-error-fixture") ? "offline-fixture-error" : "offline-fixture"
        state.setField(id: "model", value: model)
        for _ in 0..<250 {
            if settings.state.config.configured && settings.state.config.value(id: "baseUrl") == "http://127.0.0.1:18473/v1" && settings.state.config.value(id: "prompt") == prompt && settings.state.config.value(id: "model") == model { return }
            try? await Task.sleep(nanoseconds: 20_000_000)
        }
        assertionFailure("Could not configure the local image translation fixture")
    }

    private func makeMedia(index: Int = 0) async -> any UiMedia {
        if tallImage, !video {
            return await makeTallImage()
        }
        let image = UIGraphicsImageRenderer(size: CGSize(width: 320, height: 240)).image { context in
            (index == 0 ? UIColor.systemTeal : UIColor.systemOrange).setFill()
            context.fill(CGRect(x: 0, y: 0, width: 320, height: 240))
        }
        let imageURL = FileManager.default.temporaryDirectory.appendingPathComponent("media-fixture-\(index).png")
        try? image.pngData()?.write(to: imageURL)
        try? await ImageCache.default.store(image, forKey: imageURL.absoluteString, toDisk: false)
        guard video else {
            return UiMediaImage(url: imageURL.absoluteString, previewUrl: imageURL.absoluteString, description: "Fixture image", height: 240, width: 320, sensitive: false, customHeaders: nil, proxy: ProxyRef.Unbound.shared)
        }
        let videoURL = FileManager.default.temporaryDirectory.appendingPathComponent("media-fixture.mp4")
        try? FileManager.default.removeItem(at: videoURL)
        do {
            let writer = try AVAssetWriter(url: videoURL, fileType: .mp4)
            let input = AVAssetWriterInput(mediaType: .video, outputSettings: [AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: 32, AVVideoHeightKey: 32])
            let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32ARGB, kCVPixelBufferWidthKey as String: 32, kCVPixelBufferHeightKey as String: 32])
            writer.add(input)
            writer.startWriting()
            writer.startSession(atSourceTime: .zero)
            for frame in 0..<4 {
                while !input.isReadyForMoreMediaData { try await Task.sleep(nanoseconds: 10_000_000) }
                var buffer: CVPixelBuffer?
                CVPixelBufferCreate(nil, 32, 32, kCVPixelFormatType_32ARGB, nil, &buffer)
                if let buffer {
                    CVPixelBufferLockBaseAddress(buffer, [])
                    memset(CVPixelBufferGetBaseAddress(buffer), 120, CVPixelBufferGetDataSize(buffer))
                    CVPixelBufferUnlockBaseAddress(buffer, [])
                    adaptor.append(buffer, withPresentationTime: CMTime(value: Int64(frame), timescale: 1))
                }
            }
            input.markAsFinished()
            await writer.finishWriting()
        } catch {
            assertionFailure("Could not create video fixture: \(error)")
        }
        return UiMediaVideo(url: videoURL.absoluteString, thumbnailUrl: imageURL.absoluteString, description: "Fixture video", height: 240, width: 320, customHeaders: nil, proxy: ProxyRef.Unbound.shared, downloadUrl: nil,
                            kind: ProcessInfo.processInfo.arguments.contains("--live-photo") ? .livePhoto : ProcessInfo.processInfo.arguments.contains("--gif-video") ? .gif : .video, livePhotoCoverUrl: nil)
    }

    /// A long screenshot-style image that the viewer shows at full width inside a vertical scroll view.
    private func makeTallImage() async -> any UiMedia {
        let size = CGSize(width: 320, height: 2_400)
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: size, format: format).image { context in
            for band in 0..<Int(size.height / 200) {
                (band.isMultiple(of: 2) ? UIColor.systemTeal : UIColor.systemIndigo).setFill()
                context.fill(CGRect(x: 0, y: CGFloat(band) * 200, width: size.width, height: 200))
            }
        }
        let imageURL = FileManager.default.temporaryDirectory.appendingPathComponent("media-fixture-tall.png")
        try? image.pngData()?.write(to: imageURL)
        try? await ImageCache.default.store(image, forKey: imageURL.absoluteString, toDisk: false)
        return UiMediaImage(url: imageURL.absoluteString, previewUrl: imageURL.absoluteString, description: "Fixture tall image", height: 2_400, width: 320, sensitive: false, customHeaders: nil, proxy: ProxyRef.Unbound.shared)
    }

    private func richText(_ text: String) -> UiRichText {
        let style = RenderTextStyle(link: nil, bold: false, italic: false, strikethrough: false, monospace: false, code: false, underline: false, small: false, time: false, imageLink: nil)
        return UiRichText(renderRuns: [RenderContent.Text(runs: [RenderRun.Text(text: text, style: style)], block: RenderBlockStyle())], isRtl: false, raw: text, innerText: text, imageUrls: [])
    }

    private func makePost(medias: [any UiMedia]) -> UiTimelineV2.Post {
        let profile = UiProfile(key: MicroBlogKey(id: "reader", host: "example.invalid"), handle: UiHandle(raw: "reader", host: "example.invalid", displayOverride: nil), avatar: nil as UiMediaImage?, nameInternal: richText("Media Test User"), platformId: "mastodon", platformIcon: IconType.Material(icon: .world), clickEvent: ClickEventNoop.shared, banner: nil, description: nil, sourceLanguages: [], translationDisplayState: .hidden, matrices: UiProfile.Matrices(fansCount: 0, followsCount: 0, statusesCount: 0, platformFansCount: nil), mark: [], bottomContent: nil, pluginId: nil, clearedMarks: [], url: nil, descriptionTranslation: nil, translationBar: nil)
        let action = ActionMenu.Item(updateKey: "like", icon: .like, text: nil, count: UiNumber(value: 1), color: .contentColor, clickEvent: ClickEventNoop.shared, actionFamily: .like, enabled: true)
        return UiTimelineV2.Post(platformId: "mastodon", images: medias, sensitive: false, contentWarning: nil, user: profile, platformIcon: IconType.Material(icon: .world), sourceLanguages: [], translationDisplayState: .hidden, content: UiTranslatableText(original: richText(String(repeating: "Post details for the native media sheet. ", count: 40)), translation: nil), actions: [action], poll: nil, statusKey: MicroBlogKey(id: "media-fixture", host: "example.invalid"), card: nil, createdAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0).toUi(), emojiReactions: [], sourceChannel: nil, visibility: nil, replyToHandle: nil, references: [], clickEvent: ClickEventNoop.shared, mediaClickPolicy: .openStatusMedia, accountType: AccountType.Guest.shared, itemKey: "media-fixture", pluginId: nil, authorSubtitleInternal: nil, communityNote: nil, preferredMediaLayout: .grid, preferredShowGalleryContent: false, pluginWidgets: [], translationBar: nil, detectedSourceLanguage: nil, translationSuppressed: false, canTriggerTranslation: true, ipLocation: nil)
    }
}

extension View {
    @ViewBuilder
    func mediaViewerTestSheetLayout(isCompact: Bool) -> some View {
        if isCompact,
           ProcessInfo.processInfo.arguments.contains("--media-viewer-test"),
           ProcessInfo.processInfo.arguments.contains("--zero-height-media-summary") {
            // Simulate a zero-height layout proposal while keeping the native sheet at its measured detent.
            frame(height: 0)
                .frame(maxHeight: .infinity, alignment: .top)
        } else {
            self
        }
    }
}

private struct MediaViewerOrientationTransitionObserver: UIViewControllerRepresentable {
    let onTransition: (String) -> Void

    func makeUIViewController(context: Context) -> ObserverViewController {
        ObserverViewController(onTransition: onTransition)
    }

    func updateUIViewController(_ uiViewController: ObserverViewController, context: Context) {
        uiViewController.onTransition = onTransition
    }

    final class ObserverViewController: UIViewController {
        var onTransition: (String) -> Void

        init(onTransition: @escaping (String) -> Void) {
            self.onTransition = onTransition
            super.init(nibName: nil, bundle: nil)
        }

        @available(*, unavailable)
        required init?(coder: NSCoder) {
            fatalError("init(coder:) has not been implemented")
        }

        override func loadView() {
            let view = UIView()
            view.backgroundColor = .clear
            view.isUserInteractionEnabled = false
            self.view = view
        }

        override func viewWillTransition(
            to size: CGSize,
            with coordinator: any UIViewControllerTransitionCoordinator
        ) {
            super.viewWillTransition(to: size, with: coordinator)
            guard coordinator.targetTransform != .identity else { return }
            let label = size.width > size.height ? "landscape" : "portrait"
            DispatchQueue.main.async { [onTransition] in
                onTransition(label)
            }
        }
    }
}
#endif
