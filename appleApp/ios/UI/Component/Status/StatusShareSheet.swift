import SwiftUI
import UIKit
import Combine
import KotlinSharedUI
import SwiftUIBackports
import UniformTypeIdentifiers
import FlareAppleCore
import FlareAppleUI
import Kingfisher

struct StatusShareSheet: View {
    let statusKey: MicroBlogKey
    let accountType: AccountType
    let shareUrl: String
    let fxShareUrl: String?
    let fixvxShareUrl: String?
    let onCrossPost: (ComposePrefill) -> Void

    @StateObject private var presenter: KotlinPresenter<StatusSharePresenterState>

    init(
        statusKey: MicroBlogKey,
        accountType: AccountType,
        shareUrl: String,
        fxShareUrl: String?,
        fixvxShareUrl: String?,
        onCrossPost: @escaping (ComposePrefill) -> Void
    ) {
        self.statusKey = statusKey
        self.accountType = accountType
        self.shareUrl = shareUrl
        self.fxShareUrl = fxShareUrl
        self.fixvxShareUrl = fixvxShareUrl
        self.onCrossPost = onCrossPost
        self._presenter = .init(
            wrappedValue: .init(
                presenter: StatusSharePresenter(accountType: accountType, statusKey: statusKey)
            )
        )
    }

    var body: some View {
        StatusShareSheetContent(
            statusKey: statusKey,
            shareUrl: shareUrl,
            fxShareUrl: fxShareUrl,
            fixvxShareUrl: fixvxShareUrl,
            onCrossPost: onCrossPost,
            state: presenter.state
        )
    }
}

struct StatusShareSheetContent: View {
    let statusKey: MicroBlogKey
    let shareUrl: String
    let fxShareUrl: String?
    let fixvxShareUrl: String?
    let onCrossPost: (ComposePrefill) -> Void
    let state: StatusSharePresenterState

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss
    @Environment(\.timelineAppearance) private var timelineAppearance
    @Environment(\.translateConfig) private var translateConfig
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var theme: ColorScheme? = nil
    @State private var previewStyle: SharePreviewStyle = .card
    @State private var renderAttempt = 0
    @StateObject private var renderer = ScreenshotRenderCoordinator()
    @State private var showPreview = false

    /// 长截图的渲染指纹。状态、主题、版式、选中的评论、字号等任何一项变化都会换 revision，
    /// 由 `.task(id:)` 触发重新渲染。
    private var previewRevision: String {
        let statusHash: Int32 = if case .success(let data) = onEnum(of: state.status) { data.data.renderHash } else { 0 }
        return "\(statusHash)-\(Array(state.selectedReplies).map { $0.renderHash })-\(String(describing: theme ?? colorScheme))-\(previewStyle)-\(renderAttempt)-\(timelineAppearance.hash)-\(translateConfig.showOriginalWithTranslation)-\(dynamicTypeSize)"
    }

    /// 渲染出来的长图。真正持有它的是 `renderer`，这里只是转发一下，
    /// 让下面所有用到 `image` 的地方保持原样。
    private var image: UIImage? { renderer.image }

    /// 选中的评论（长截图会把它们一起画进去）。
    private var selectedComments: [UiTimelineV2] {
        Array(state.selectedReplies)
    }

    var body: some View {
        List {
            StateView(state: state.status) { data in
                ViewBox {
                    previewView(data: data)
                        .padding()
                        .allowsHitTesting(false)
                }
                .frame(height: 360)
                .listRowSeparator(.hidden)
                .listRowInsets(.init(top: 0, leading: 0, bottom: 0, trailing: 0))
                .flareTextBackground(.flareSystemGroupedBackground)
                .listRowBackground(Color.clear)

                previewSection
                    .listRowSeparator(.hidden)
                    .listRowInsets(.init(top: 0, leading: 0, bottom: 0, trailing: 0))
                    .listRowBackground(Color.clear)

                if let renderError = renderer.renderError {
                    Section {
                        Text(renderError)
                        Button("share_replies_retry") { renderAttempt += 1 }
                    }
                }

                Section {
                    // 截图放在最前面：这是这个面板的主功能。
                    if let image, renderer.isFinal {
                        BackportShareLink(item: image) {
                            Label("share_screenshot", systemImage: "photo")
                        }
                    } else {
                        // 渲染中保留占位，避免「分享截图」按钮突然消失、看起来像没有截图功能。
                        HStack(spacing: 12) {
                            Label("share_screenshot", systemImage: "photo")
                            Spacer(minLength: 0)
                            ProgressView()
                        }
                        .foregroundStyle(.secondary)
                    }

                    Button {
                        saveImage()
                    } label: {
                        Label("save_screenshot", systemImage: "arrow.down.circle")
                    }
                    .disabled(image == nil || !renderer.isFinal)

                    // 保存博文里带的原图（不是截图）。长按图片也有同样入口，
                    // 这里放一份是因为长按不容易被发现。
                    if let post = StatusShareSheet.postOf(data), !post.images.isEmpty {
                        Button {
                            saveOriginalImages(post: post)
                        } label: {
                            Label {
                                if post.images.count > 1 {
                                    Text("media_menu_download_all")
                                } else {
                                    Text("media_menu_download")
                                }
                            } icon: {
                                Image(systemName: "arrow.down.to.line")
                            }
                        }
                    }

                    Button {
                        crossPost()
                    } label: {
                        Label {
                            Text("share_crosspost")
                        } icon: {
                            Image(fontAwesome: .retweet)
                        }
                    }
                    .disabled(image == nil || !renderer.isFinal)

                    if let url = URL(string: shareUrl) {
                        BackportShareLink(item: url) {
                            Label("share_link", systemImage: "link")
                        }
                    }

                    if let fxShareUrl, let url = URL(string: fxShareUrl) {
                        BackportShareLink(item: url) {
                            Label("share_via_fxembed", systemImage: "link")
                        }
                    }

                    if let fixvxShareUrl, let url = URL(string: fixvxShareUrl) {
                        BackportShareLink(item: url) {
                            Label("share_via_fixvx", systemImage: "link")
                        }
                    }
                }

                Section {
                    Picker("appearance_layout_group_title", selection: $previewStyle) {
                        Text("appearance_timeline_display_mode_card").tag(SharePreviewStyle.card)
                        Text("status_share_sheet_preview_content").tag(SharePreviewStyle.content)
                    }

                    Picker("appearance_theme", selection: $theme) {
                        Text("appearance_theme_system").tag(nil as ColorScheme?)
                        Text("appearance_theme_light").tag(Optional(ColorScheme.light))
                        Text("appearance_theme_dark").tag(Optional(ColorScheme.dark))
                    }

                    Button {
                        state.selectReplies()
                    } label: {
                        HStack {
                            Text("share_replies_title")
                                .foregroundStyle(.primary)
                            Spacer()
                            Text(String(format: String(localized: "share_replies_count"), Int(state.selectedCount)))
                                .flareSecondaryText()
                            Image(systemName: "chevron.forward")
                                .font(.caption.weight(.semibold))
                                .flareTertiaryText()
                        }
                    }
                }
            } loadingContent: {
                TimelinePlaceholderView()
            }
        }
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(
                    role: .cancel
                ) {
                    dismiss()
                } label: {
                    Label {
                        Text("Cancel")
                    } icon: {
                        Image(fontAwesome: .xmark)
                    }
                }
            }
        }
        .navigationTitle("fx_share")
        .sheet(isPresented: Binding(
            get: { state.selecting },
            set: { if !$0 { state.cancelSelection() } }
        )) {
            StatusShareReplyPicker(state: state)
                .environment(\.timelineAppearance, timelineAppearance)
                .environment(\.translateConfig, translateConfig)
                .flareSharePresentationDetents()
        }
        .sheet(isPresented: $showPreview) {
            ScrollView {
                if let image {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFit()
                        .frame(maxWidth: .infinity)
                }
            }
            .background(Color(.systemBackground))
        }
        .task(id: previewRevision) {
            guard case .success(let data) = onEnum(of: state.status) else { return }
            render(data: data.data)
        }
    }

    private func render(data: UiTimelineV2) {
        var sources = StatusShareSheet.sources(of: data)
        for comment in selectedComments {
            sources.merge(StatusShareSheet.sources(of: comment))
        }
        renderer.render(
            item: data,
            comments: selectedComments,
            showsCard: previewStyle == .card,
            colorScheme: theme ?? colorScheme,
            urls: sources.urls,
            headers: sources.headers
        )
    }

    @ViewBuilder
    private func previewView(data: UiTimelineV2) -> some View {
        ShareSheetCardContainer(
            previewStyle: previewStyle,
            theme: theme ?? colorScheme,
            appliesContentPadding: true
        ) {
            StatusShareContent(data: data, statusKey: statusKey, replies: Array(state.selectedReplies))
        }
        .environment(\.timelineAppearance, timelineAppearance)
        .environment(\.translateConfig, translateConfig)
    }

    /// 已经渲染好的长图预览。点一下可以放大看细节，确认没问题再保存/分享。
    @ViewBuilder
    private var previewSection: some View {
        if let image {
            VStack(spacing: 8) {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                    .frame(maxHeight: 340)
                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(Color.flareSeparator, lineWidth: 0.5)
                    )
                    .contentShape(Rectangle())
                    .onTapGesture {
                        showPreview = true
                    }
                    .overlay(alignment: .bottomTrailing) {
                        // 第一帧先让用户看到东西，配图还在补的时候给个小提示，
                        // 免得他以为这就是最终效果。
                        if !renderer.isFinal {
                            HStack(spacing: 6) {
                                ProgressView()
                                    .scaleEffect(0.7)
                                Text("share_screenshot_rendering")
                                    .font(.caption2)
                            }
                            .padding(.horizontal, 8)
                            .padding(.vertical, 5)
                            .background(.thinMaterial, in: Capsule())
                            .padding(8)
                        }
                    }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
        } else {
            VStack(spacing: 10) {
                ProgressView()
                Text("share_screenshot_rendering")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, minHeight: 180)
        }
    }

    private func saveImage() {
        guard let image = image else { return }
        MediaSaver.shared.saveImage(image)
        dismiss()
    }

    /// 把这条博文里的图片/动图原图存进相册（多图一次性批量写入，避免只存进去一两张）。
    private func saveOriginalImages(post: UiTimelineV2.Post) {
        let items = post.images.compactMap { MediaSaver.imageSaveItem(for: $0) }
        guard !items.isEmpty else { return }
        MediaSaver.shared.saveImages(items)
        dismiss()
    }

    private func crossPost() {
        guard let imageData = image?.pngData() else { return }
        onCrossPost(
            ComposePrefill(
                text: "\n\n\(shareUrl)",
                cursorPosition: 0,
                imageData: imageData,
                fileName: "flare-crosspost.png"
            )
        )
    }
}

// MARK: - 图片预加载

extension StatusShareSheet {
    static func postOf(_ item: UiTimelineV2) -> UiTimelineV2.Post? {
        switch onEnum(of: item) {
        case .post(let post):
            return post
        case .timelinePostItem(let wrapped):
            return wrapped.post
        default:
            return nil
        }
    }

    /// 截图要预载的图片，以及它们各自需要的请求头。
    ///
    /// 微博原图、毛象媒体都校验 `Referer`：时间线里的 `KFImage` 一直带着这些头，
    /// 截图这边之前直接裸请求，原图被拒 → 悄悄退回 600px 的缩略图 → 存出来糊。
    struct ScreenshotSources {
        var urls: [URL] = []
        var headers: [String: [String: String]] = [:]

        mutating func append(_ value: String?, headers customHeaders: [String: String]?) {
            guard let value, let url = URL(string: value) else { return }
            urls.append(url)
            if let customHeaders, !customHeaders.isEmpty {
                headers[url.absoluteString] = customHeaders
            }
        }

        mutating func merge(_ other: ScreenshotSources) {
            urls.append(contentsOf: other.urls)
            headers.merge(other.headers) { current, _ in current }
        }
    }

    static func sources(of item: UiTimelineV2) -> ScreenshotSources {
        var result = ScreenshotSources()

        func walk(_ post: UiTimelineV2.Post) {
            result.append(post.user?.avatar?.url, headers: post.user?.avatar?.customHeaders)
            for media in post.images {
                switch onEnum(of: media) {
                case .image(let image):
                    result.append(image.previewUrl, headers: image.customHeaders)
                    result.append(image.url, headers: image.customHeaders)
                case .gif(let gif):
                    result.append(gif.previewUrl, headers: gif.customHeaders)
                    result.append(gif.url, headers: gif.customHeaders)
                case .video(let video):
                    result.append(video.thumbnailUrl, headers: video.customHeaders)
                case .ugoira(let ugoira):
                    result.append(ugoira.previewUrl, headers: ugoira.customHeaders)
                default:
                    break
                }
            }
        }

        if let post = postOf(item) {
            walk(post)
        }
        // 长截图里会把转发的原微博一起画出来，它的头像和配图也要预载。
        if case .timelinePostItem(let wrapped) = onEnum(of: item) {
            for quote in wrapped.presentation.quotes {
                walk(quote)
            }
        }
        return result
    }

    static func preload(urls: [URL]) async {
        let unique = Array(Set(urls))
        guard !unique.isEmpty else { return }
        await withTaskGroup(of: Void.self) { group in
            for url in unique {
                group.addTask {
                    await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                        KingfisherManager.shared.retrieveImage(
                            with: url,
                            options: [.backgroundDecode]
                        ) { _ in
                            continuation.resume()
                        }
                    }
                }
            }
        }
    }
}

// MARK: - 截图渲染调度
//
// 之前是「等所有图片下载完 → 挂 window → 固定等 500ms → 截图」，图一多就要
// 用户干等好几秒。现在拆成两段：
//   第一段只用内存缓存里已有的图（时间线刚显示过，同步就能拿到），立刻出一版；
//   第二段把缓存里缺的图补下来，再出一版更完整的覆盖上去。
// 用户感知上就是「点一下马上有图」，跟 VVebo 一样。

@MainActor
private final class ScreenshotRenderCoordinator: ObservableObject {
    @Published private(set) var image: UIImage?
    /// 图里的配图是不是都到位了。第一帧可能还有图没下下来，
    /// 这时候允许保存就会存出一张缺图的截图。
    @Published private(set) var isFinal = false
    /// 渲染彻底失败（两帧都没出图）时给 UI 的错误文案，点重试会重新触发渲染。
    @Published private(set) var renderError: String?

    private var task: Task<Void, Never>?
    /// 上一次成功出图时的请求指纹。store 重发同一条数据（onSuccess 反复触发）时
    /// 不必再取消并重画一遍：6S 上每次重画都要重新解码一遍配图，白费内存。
    private var lastRequestKey: String?

    func render(
        item: UiTimelineV2,
        comments: [UiTimelineV2],
        showsCard: Bool,
        colorScheme: ColorScheme,
        urls: [URL],
        headers: [String: [String: String]] = [:]
    ) {
        let postTextLength = StatusShareSheet.postOf(item)?.content.original.innerText.utf16.count ?? 0
        let commentSignature = comments
            .map { "\(StatusShareSheet.postOf($0)?.content.original.innerText.utf16.count ?? 0)" }
            .joined(separator: ",")
        let requestKey = [
            "\(showsCard)",
            "\(colorScheme)",
            "\(postTextLength)",
            commentSignature,
            urls.map(\.absoluteString).joined(separator: "|"),
        ].joined(separator: "#")
        if requestKey == lastRequestKey, isFinal, image != nil {
            return
        }
        lastRequestKey = requestKey
        task?.cancel()
        isFinal = false
        renderError = nil

        // 第一帧的素材：纯内存查表，不碰网络。
        let cached = ScreenshotImageLoader.cached(urls: urls)
        // 一张缓存都没有时先别画：那样只能画出一版灰块，比直接转圈更难看。
        let showsQuickFrame = !cached.isEmpty || urls.isEmpty
        if !showsQuickFrame {
            image = nil
        }

        task = Task { [weak self] in
            guard let self else { return }

            // 下载和第一帧渲染**同时**开始。
            // 之前是先画完 quick frame 才去发请求，白白多等一次完整布局的时间；
            // 图多的时候这一下就是好几秒，用户感觉「点了没反应」。
            async let pending = ScreenshotImageLoader.load(
                urls: urls,
                skipping: Set(cached.keys),
                headers: headers
            )

            if showsQuickFrame {
                let quick = await Self.makeImage(
                    item: item,
                    comments: comments,
                    showsCard: showsCard,
                    colorScheme: colorScheme,
                    images: cached,
                    fastPreview: true
                )
                guard !Task.isCancelled else { return }
                if let quick { self.image = quick }
            }

            // 第二帧：补齐缓存里没有的图。没有缺失就不必再渲染一次。
            let missing = await pending
            guard !Task.isCancelled else { return }
            if !showsQuickFrame || !missing.isEmpty {
                let merged = cached.merging(missing) { current, _ in current }
                let full = await Self.makeImage(
                    item: item,
                    comments: comments,
                    showsCard: showsCard,
                    colorScheme: colorScheme,
                    images: merged
                )
                guard !Task.isCancelled else { return }
                if let full { self.image = full }
            }
            self.isFinal = true
            if self.image == nil {
                self.renderError = String(localized: "share_screenshot_failed")
            }
        }
    }

    private static func makeImage(
        item: UiTimelineV2,
        comments: [UiTimelineV2],
        showsCard: Bool,
        colorScheme: ColorScheme,
        images: [String: UIImage],
        fastPreview: Bool = false
    ) async -> UIImage? {
        await ScreenshotPostView(
            item: item,
            comments: comments,
            contentWidth: 390,
            showsCard: showsCard
        )
        .environment(\.screenshotImages, images)
        .environment(\.colorScheme, colorScheme)
        .screenshot(
            colorScheme: colorScheme,
            // 第一帧只是让用户先看到东西，1x 渲染快一个数量级（像素少 7 倍）。
            // 原图到位后第二帧才按 2.8x 出成品。
            delay: fastPreview ? 0.01 : 0.05,
            scaleOverride: fastPreview ? 1 : nil,
            trimPageBackground: showsCard
        )
    }
}

/// 截图输出倍率的计算。
private enum ScreenshotRenderMetrics {
    /// 目标输出宽度（像素）。1080 是社交平台通用的清晰度门槛，
    /// 低于这个数在原尺寸下看就会觉得糊。
    private static let targetWidthPixels: CGFloat = 1440

    /// 位图内存预算。9 张图的 3:4 长截图按 2.8x 渲染约 120MB，这里给到
    /// 160MB 留余量；6s 这类 2GB 内存的机器也不至于被系统杀掉。
    /// 单块位图像素预算（≈40MB / 4B per px）：分块渲染时每块单独按此控制块高，
    /// 整图不再被"总高度"拖到降倍率糊掉。
    static let chunkPixelBudget: CGFloat = 40 * 1024 * 1024 / 4

    /// 长图整张位图的内存预算。分块只压「单块」峰值，拼合图还要再占一份整图像素；
    /// 6S 只有 2GB 内存，超过这个预算就整体降采样（内容完整保留，只降清晰度），
    /// 绝不截断——截断才是真丢内容。
    static let outputByteBudget: CGFloat = 64 * 1024 * 1024

    /// 超过这个高度(pt)就强制分块渲染（不再只看 12000px 像素阈值），
    /// 防「12000px 以下但超出 hosting 容器」的长文本被一次性截断。
    static let forceChunkMinHeightPt: CGFloat = 2400

    /// 超高画布分块渲染的单块像素高度上限（防单张超长画布爆内存/变黑）
    static let maxBandPixels: CGFloat = 12000

    static func scale(for size: CGSize) -> CGFloat {
        guard size.width > 0 else { return 2 }
        // 只按宽度定清晰度（目标 1440px 宽），不再因整图总高度降倍率导致长图糊。
        // 内存预算交给分块渲染的「每块」单独控制。
        return min(max(targetWidthPixels / size.width, 1), 3)
    }
}

private extension View {
    @ViewBuilder
    func flareSharePresentationDetents() -> some View {
        if #available(iOS 16.0, *) {
            self.presentationDetents([.large])
        } else {
            self
        }
    }
}

extension View {
    /// 自定义长截图入口。
    ///
    /// 不叫 `snapshot`：上游 `ShareSheetSupport.swift` 里已有
    /// `snapshot(colorScheme:dynamicTypeSize:)`，同名重载会让单参
    /// `.snapshot(colorScheme:)` 产生歧义（StatusShareTests / ProfileShareTests 大量调用）。
    @MainActor
    func screenshot(
        colorScheme: ColorScheme,
        delay: TimeInterval = 0.05,
        scaleOverride: CGFloat? = nil,
        trimPageBackground: Bool = false
    ) async -> UIImage? {
        let controller = UIHostingController(rootView: self.edgesIgnoringSafeArea(.top))
        controller.overrideUserInterfaceStyle = colorScheme == .dark ? .dark : .light
        guard let view = controller.view else { return nil }

        // UIHostingController 的 intrinsicContentSize 有时会是 -1 或 0（内含
        // UIViewRepresentable 时尤其常见），直接用会渲染出一张空图。
        var targetSize = view.intrinsicContentSize
        if targetSize.width < 1 || targetSize.height < 1 {
            targetSize = controller.sizeThatFits(
                in: CGSize(
                    width: UIView.layoutFittingCompressedSize.width,
                    height: UIView.layoutFittingCompressedSize.height
                )
            )
        }
        // 关键修法：按已知宽度、无界高度重测真实内容高度。hosting 容器压缩尺寸会把
        // 超长正文的高度算小 → 渲染时被截断；用 .greatestFiniteMagnitude 高度量出全高。
        if targetSize.width >= 1, targetSize.width.isFinite {
            let unbounded = controller.sizeThatFits(
                in: CGSize(width: targetSize.width, height: .greatestFiniteMagnitude)
            )
            if unbounded.height.isFinite, unbounded.height > targetSize.height {
                targetSize.height = unbounded.height
            }
        }
        guard targetSize.width >= 1,
              targetSize.height >= 1,
              targetSize.width.isFinite,
              targetSize.height.isFinite
        else {
            return nil
        }

        view.bounds = CGRect(origin: .zero, size: targetSize)
        view.backgroundColor = .systemGroupedBackground
        view.layoutIfNeeded()
        FlareDiagnostics.shared.record(
            .pip,
            "screenshot_render",
            "stage=measure_initial heightPt=\(Int(targetSize.height)) widthPt=\(Int(targetSize.width))"
        )

        // SwiftUI 的 onAppear 只有在 view 真正挂进 window 后才会触发，
        // 而 KFImage / AsyncImage 是在 onAppear 里才去取图的。离屏的
        // UIHostingController 直接截图，图片永远停在占位色块上。
        // 这里挂一个几乎透明、层级最高的临时 window，截完立刻销毁。
        let window: UIWindow
        if let scene = UIApplication.shared.connectedScenes
            .compactMap({ $0 as? UIWindowScene })
            .first(where: { $0.activationState == .foregroundActive }) {
            window = UIWindow(windowScene: scene)
            window.frame = CGRect(origin: .zero, size: targetSize)
        } else {
            window = UIWindow(frame: CGRect(origin: .zero, size: targetSize))
        }
        window.windowLevel = UIWindow.Level(rawValue: UIWindow.Level.alert.rawValue + 1)
        window.backgroundColor = .clear
        window.alpha = 0.01
        window.rootViewController = controller
        window.isHidden = false
        window.layoutIfNeeded()
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }

        // 图片已经是预加载好的 UIImage 了，这里不需要等网络，只要等 SwiftUI
        // 走完一次布局 + 提交渲染。之前固定等 0.5s 纯属浪费。
        await Task.yield()
        CATransaction.flush()
        try? await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000))
        view.setNeedsLayout()
        view.layoutIfNeeded()
        CATransaction.flush()

        // 只测一次高不够：富文本里的内联图/表情、异步配图会在挂进 window 之后
        // 继续把内容撑高。按旧高度出图，尾部就被裁掉——这正是 208 里
        // 「有的截图全、带图的 X/微博却不全」的来源。这里做「布局 → 重量 →
        // 收敛」循环：高度还在长就扩大画布再量；连续两轮不再长才定稿，
        // 最多 5 轮（≈0.3s），避免长图尾部被裁。
        var finalSize = targetSize
        var stableRounds = 0
        for attempt in 0..<8 {
            let remeasured = controller.sizeThatFits(
                in: CGSize(width: finalSize.width, height: .greatestFiniteMagnitude)
            )
            if remeasured.height.isFinite, remeasured.height > finalSize.height + 0.5 {
                stableRounds = 0
                finalSize.height = remeasured.height
                view.bounds = CGRect(origin: .zero, size: finalSize)
                window.frame = CGRect(origin: .zero, size: finalSize)
                view.setNeedsLayout()
                window.layoutIfNeeded()
                CATransaction.flush()
                FlareDiagnostics.shared.record(
                    .pip,
                    "screenshot_render",
                    "stage=settle attempt=\(attempt + 1) heightPt=\(Int(finalSize.height))"
                )
            } else {
                stableRounds += 1
                if stableRounds >= 2 { break }
            }
            try? await Task.sleep(nanoseconds: 80_000_000)
        }
        targetSize = finalSize

        // 输出倍率：先保宽度清晰度，再按位图内存预算退让。
        //
        // 之前是按「像素高度超过 12000 就降倍率」砍的，9 张 3:4 竖图铺开约
        // 9700pt，9700×3 = 29000 超了 → 降到 2 → 还超 → 直接砍到 1x，
        // 390pt 宽的截图只剩 390px，原图里的水印和小字全糊。
        // 真正该限制的是位图内存，不是高度 —— 长图本来就该长。
        let scale = scaleOverride ?? ScreenshotRenderMetrics.scale(for: targetSize)

        // 超高/长文本：单次 drawHierarchy 会整张变黑且峰值内存爆，且 hosting 容器会把
        // 中等高度也算小导致截断。强制分块：像素高 > 单块上限 或 高度 > forceChunkMinHeightPt。
        let pixelHeight = targetSize.height * scale
        let shouldChunk = pixelHeight > ScreenshotRenderMetrics.maxBandPixels
            || targetSize.height > ScreenshotRenderMetrics.forceChunkMinHeightPt
        FlareDiagnostics.shared.record(
            .pip,
            "screenshot_render",
            "stage=measure heightPt=\(Int(targetSize.height)) scale=\(String(format: "%.2f", scale)) pixelH=\(Int(pixelHeight)) chunked=\(shouldChunk)"
        )
        if shouldChunk {
            if let stitched = Self.renderChunked(
                view: view,
                size: targetSize,
                scale: scale,
                maxBandPx: ScreenshotRenderMetrics.maxBandPixels
            ) {
                return trimPageBackground ? Self.trimPageBackground(stitched) : stitched
            }
            // 分块仍没出图（大画布分配失败 / 整张变黑）：降倍率再拼一次。
            // 宁可略糊也不能退回单次 drawHierarchy——那条路在超高视图上
            // 会画黑或只画出一部分，正是「保存出来不全」的来源之一。
            let retryScale = max(scale * 0.6, 1)
            FlareDiagnostics.shared.record(
                .pip,
                "screenshot_render",
                "stage=chunk_retry scale=\(String(format: "%.2f", retryScale)) heightPt=\(Int(targetSize.height))"
            )
            if let retried = Self.renderChunked(
                view: view,
                size: targetSize,
                scale: retryScale,
                maxBandPx: ScreenshotRenderMetrics.maxBandPixels
            ) {
                return trimPageBackground ? Self.trimPageBackground(retried) : retried
            }
        }

        let format = UIGraphicsImageRendererFormat()
        format.scale = scale
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: targetSize, format: format)
        let drawn = renderer.image { _ in
            view.drawHierarchy(in: view.bounds, afterScreenUpdates: true)
        }
        if !Self.isBlank(drawn) { return trimPageBackground ? Self.trimPageBackground(drawn) : drawn }

        // drawHierarchy 在超高视图上会整张画成黑的，退回 layer 渲染再来一次。
        let layered = renderer.image { context in
            view.layer.render(in: context.cgContext)
        }
        let chosen = Self.isBlank(layered) ? drawn : layered
        return trimPageBackground ? Self.trimPageBackground(chosen) : chosen
    }

    /// 把超高视图分块渲染并竖直拼成一张长图。每块把 layer 平移到对应位置后画进小画布，
    /// 峰值内存只与单块大小相关；最终再合成长图（长图本身的大小不可免，但绘制不再一次性 drawHierarchy）。
    static func renderChunked(
        view: UIView,
        size: CGSize,
        scale: CGFloat,
        maxBandPx: CGFloat
    ) -> UIImage? {
        // 整图预算：先按常规倍率算像素，超过预算就整体降采样，
        // 保证「内容完整、只是略糊」，而不是把长图截断或让 6S 被系统杀掉。
        var drawScale = scale
        var pxW = size.width * drawScale
        var pxH = size.height * drawScale
        let rawBytes = pxW * pxH * 4
        var downsampled = false
        if rawBytes > ScreenshotRenderMetrics.outputByteBudget {
            let ratio = Double(ScreenshotRenderMetrics.outputByteBudget / max(rawBytes, 1))
            let factor = CGFloat(sqrt(max(ratio, 0.0001)))
            drawScale = max(drawScale * factor, 1)
            pxW = size.width * drawScale
            pxH = size.height * drawScale
            downsampled = true
        }
        guard pxW >= 1, pxH >= 1, maxBandPx >= 1 else { return nil }
        // 预算只作用于单块：pxW × bandPx × 4B ≤ chunkPixelBudget，块与块清晰度一致。
        let maxBandByBudget = max(512, ScreenshotRenderMetrics.chunkPixelBudget / max(pxW, 1))
        let bandPx = min(maxBandPx, maxBandByBudget)
        let bandCount = Int(ceil(pxH / bandPx))
        guard bandCount > 0 else { return nil }

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true

        FlareDiagnostics.shared.record(
            .pip,
            "screenshot_render",
            "stage=chunk bands=\(bandCount) bandPx=\(Int(bandPx)) pxW=\(Int(pxW)) pxH=\(Int(pxH)) scale=\(String(format: "%.2f", drawScale)) downsampled=\(downsampled)"
        )

        // 每块直接画进最终画布的对应切片：不再先攒一个 bands 数组，
        // 峰值内存从「整图 + 整图」降到只占一份整图（6S 关键）。
        let total = CGSize(width: pxW, height: pxH)
        let stitched = UIGraphicsImageRenderer(size: total, format: format).image { ctx in
            var yPx: CGFloat = 0
            while yPx < pxH {
                let hPx = min(bandPx, pxH - yPx)
                guard hPx >= 1 else { break }
                ctx.cgContext.saveGState()
                ctx.cgContext.clip(
                    to: CGRect(x: 0, y: yPx, width: pxW, height: hPx)
                )
                // 先按 scale 放大坐标系（pt -> px），再把整层上移，让第 index 块顶部对齐画布顶部。
                ctx.cgContext.scaleBy(x: drawScale, y: drawScale)
                ctx.cgContext.translateBy(x: 0, y: -(yPx / drawScale))
                view.layer.render(in: ctx.cgContext)
                ctx.cgContext.restoreGState()
                yPx += hPx
            }
        }
        return Self.isBlank(stitched) ? nil : stitched
    }

    /// 裁掉卡片图片顶部/底部「整行都是页面底色」的实心带，保证输出首行 = 第一张卡片顶边。
    ///
    /// 只对卡片样式调用。做法是零拷贝：直接读 CGImage 的底层像素（dataProvider），
    /// 用左上角像素（圆角外、必为页面底色）作参照，逐行判断是否整行同色。
    /// 圆角处只有两端是页底色、中间是卡片色，故圆角行不会被当成整行底色裁掉。
    /// 安全阀：单侧最多裁 20% 高，防止异常图片被误裁掉内容。无实心带时原样返回。
    static func trimPageBackground(_ image: UIImage) -> UIImage {
        guard let cg = image.cgImage,
              let data = cg.dataProvider?.data,
              let ptr = CFDataGetBytePtr(data)
        else { return image }
        let w = cg.width
        let h = cg.height
        guard w > 0, h > 0 else { return image }
        let bytesPerRow = cg.bytesPerRow
        let bytesPerPixel = max(cg.bitsPerPixel / 8, 1)
        func rgb(_ x: Int, _ y: Int) -> (Int, Int, Int) {
            let offset = y * bytesPerRow + x * bytesPerPixel
            return (Int(ptr[offset]), Int(ptr[offset + 1]), Int(ptr[offset + 2]))
        }
        let ref = rgb(0, 0)
        let tol = 8
        func rowIsBand(_ y: Int) -> Bool {
            var x = 0
            let step = max(1, w / 48)
            while x < w {
                let c = rgb(x, y)
                if abs(c.0 - ref.0) > tol || abs(c.1 - ref.1) > tol || abs(c.2 - ref.2) > tol {
                    return false
                }
                x += step
            }
            return true
        }
        var top = 0
        while top < h && rowIsBand(top) { top += 1 }
        var bottom = h - 1
        while bottom > top && rowIsBand(bottom) { bottom -= 1 }
        let maxTrim = Int(CGFloat(h) * 0.20)
        if top > maxTrim { top = 0 }
        if (h - 1 - bottom) > maxTrim { bottom = h - 1 }
        if top == 0 && bottom == h - 1 { return image }
        let rect = CGRect(x: 0, y: top, width: w, height: max(1, bottom - top + 1))
        guard let cropped = cg.cropping(to: rect) else { return image }
        return UIImage(cgImage: cropped, scale: image.scale, orientation: image.imageOrientation)
    }

    /// 采样几个点判断是不是整张黑（drawHierarchy 失败时的典型表现）。
    static func isBlank(_ image: UIImage) -> Bool {
        guard let cgImage = image.cgImage else { return true }
        let width = cgImage.width
        let height = cgImage.height
        guard width > 0, height > 0 else { return true }
        guard let data = cgImage.dataProvider?.data,
              let bytes = CFDataGetBytePtr(data)
        else { return false }
        let bytesPerRow = cgImage.bytesPerRow
        let bytesPerPixel = max(cgImage.bitsPerPixel / 8, 1)
        let points: [(Int, Int)] = [
            (width / 2, height / 2),
            (width / 2, height / 4),
            (width / 2, height * 3 / 4),
            (width / 4, height / 2),
        ]
        for (x, y) in points {
            let offset = y * bytesPerRow + x * bytesPerPixel
            guard offset + 2 < CFDataGetLength(data) else { continue }
            if bytes[offset] > 12 || bytes[offset + 1] > 12 || bytes[offset + 2] > 12 {
                return false
            }
        }
        return true
    }
}
