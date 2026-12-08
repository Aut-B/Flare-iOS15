// iOS 15 回退：SwiftUI 的 PhotosPicker 是 iOS 16+，这里用 iOS 14 就有的
// PHPickerViewController（PhotosUI 框架）包一层，对外 API 尽量贴近 PhotosPicker。
import Photos
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// 把非 Sendable 的 completion 包成 @unchecked Sendable，才能安全传入 loadFileRepresentation /
/// PHImageManager 的 @Sendable 回调（修 Swift6 strict concurrency：sending 'completion' risks data races）。
private final class BoxedCompletion: @unchecked Sendable {
    let run: (Result<URL?, Error>) -> Void
    init(_ run: @escaping (Result<URL?, Error>) -> Void) { self.run = run }
}

public final class BackportPhotosPickerItem: Hashable {
    public static func == (lhs: BackportPhotosPickerItem, rhs: BackportPhotosPickerItem) -> Bool {
        lhs.id == rhs.id
    }

    public func hash(into hasher: inout Hasher) {
        hasher.combine(id)
    }

    let provider: NSItemProvider
    public let id: String
    /// PHPicker 提供的照片库资源标识（用于 PHAsset 兜底取静态图）；非相册来源时为 nil。
    public let assetIdentifier: String?

    public var itemIdentifier: String? { id }

    public var supportedContentTypes: [UTType] {
        provider.registeredTypeIdentifiers.compactMap { UTType($0) }
    }

    init(provider: NSItemProvider, id: String, assetIdentifier: String? = nil) {
        self.provider = provider
        self.id = id
        self.assetIdentifier = assetIdentifier
    }

    /// 以文件副本形式交付原始数据。两条路，效果等价于上游 PhotosPicker 的
    /// `FileRepresentation(importedContentType: .image)`（iOS15 无 PhotosPicker，这里做等价实现）：
    /// (1) 优先：按明确 conform 到 .image / .movie 的类型用 loadFileRepresentation；
    /// (2) 兜底：实况照片只暴露 live-photo bundle、拿不到独立静态图类型时，用 PHPickerResult 的
    ///    assetIdentifier 取 PHAsset → PHImageManager 直接拿那张静态图的原始字节，绝不含 .pvt 视频分量。
    /// 回调里的 URL 需立即复制（MediaItem 已在回调内同步复制）。
    public func loadFile(completion: @escaping (Result<URL?, Error>) -> Void) {
        let box = BoxedCompletion(completion)
        let identifiers = provider.registeredTypeIdentifiers
        let nonLive = identifiers.filter { !Self.isLivePhotoIdentifier($0) }
        let types = nonLive.compactMap { UTType($0) }
        let imageType = types.first { $0.conforms(to: .image) }
        let movieType = types.first { $0.conforms(to: .movie) }
        if let chosen = imageType ?? movieType {
            provider.loadFileRepresentation(forTypeIdentifier: chosen.identifier) { [weak self] url, error in
                if let url {
                    box.run(.success(url))
                } else {
                    // 有 image/movie 类型却取失败 → 退到 PHAsset 静态图兜底
                    self?.loadStillImageFallback(originalError: error, completion: box)
                }
            }
            return
        }
        // 只有 live-photo bundle / 无可用静态图类型 → 直接走 PHAsset 兜底
        loadStillImageFallback(originalError: nil, completion: box)
    }

    private static func isLivePhotoIdentifier(_ identifier: String) -> Bool {
        let lower = identifier.lowercased()
        return lower.contains("live-photo") || lower.contains("livephoto")
    }

    /// 兜底：用相册资源标识直接取静态图原始字节，写临时文件后交付。等价于原版 Transferable 的 .image 语义。
    private func loadStillImageFallback(
        originalError: Error?,
        completion box: BoxedCompletion,
    ) {
        guard let assetIdentifier else {
            box.run(.failure(originalError ?? NSError(
                domain: "Flare.PhotosPicker", code: 1,
                userInfo: [NSLocalizedDescriptionKey: "未能打开该照片（无相册资源标识）"],
            )))
            return
        }
        let assets = PHAsset.fetchAssets(withLocalIdentifiers: [assetIdentifier], options: nil)
        guard let asset = assets.firstObject else {
            box.run(.failure(originalError ?? NSError(
                domain: "Flare.PhotosPicker", code: 2,
                userInfo: [NSLocalizedDescriptionKey: "未能读取所选照片（可能需要在 系统设置 中允许 Flare 访问相册）"],
            )))
            return
        }
        let options = PHImageRequestOptions()
        options.isNetworkAccessAllowed = true
        options.deliveryMode = .highQualityFormat
        options.version = .current
        var finished = false
        PHImageManager.default().requestImageDataAndOrientation(for: asset, options: options) { data, uti, _, info in
            if finished { return }
            let degraded = (info?[PHImageResultIsDegradedKey] as? Bool) ?? false
            if degraded { return }
            finished = true
            guard let data, let url = Self.writeTemporaryImage(data: data, uti: uti) else {
                box.run(.failure(originalError ?? NSError(
                    domain: "Flare.PhotosPicker", code: 3,
                    userInfo: [NSLocalizedDescriptionKey: "未能保存所选照片的临时文件"],
                )))
                return
            }
            box.run(.success(url))
        }
    }

    private static func writeTemporaryImage(data: Data, uti: String?) -> URL? {
        let ext = uti.flatMap { UTType($0)?.preferredFilenameExtension } ?? "jpg"
        let url = FileManager.default.temporaryDirectory
            .appendingPathComponent("flare-picked-\(UUID().uuidString).\(ext)")
        do {
            try data.write(to: url)
            return url
        } catch {
            return nil
        }
    }

    public func loadTransferable(type: Data.Type) async throws -> Data? {
        try await withCheckedThrowingContinuation { continuation in
            loadFile { result in
                switch result {
                case .success(let url):
                    guard let url, let data = try? Data(contentsOf: url) else {
                        continuation.resume(returning: nil)
                        return
                    }
                    continuation.resume(returning: data)
                case .failure(let error):
                    continuation.resume(throwing: error)
                }
            }
        }
    }
}

private struct BackportPickerHost: UIViewControllerRepresentable {
    let filter: PHPickerFilter?
    let selectionLimit: Int
    let onPick: ([BackportPhotosPickerItem]) -> Void

    func makeUIViewController(context: Context) -> PHPickerViewController {
        var configuration = PHPickerConfiguration()
        configuration.selectionLimit = selectionLimit
        if let filter {
            configuration.filter = filter
        }
        let controller = PHPickerViewController(configuration: configuration)
        controller.delegate = context.coordinator
        return controller
    }

    func updateUIViewController(_ uiViewController: PHPickerViewController, context: Context) {}

    func makeCoordinator() -> Coordinator {
        Coordinator(onPick: onPick)
    }

    final class Coordinator: NSObject, PHPickerViewControllerDelegate {
        let onPick: ([BackportPhotosPickerItem]) -> Void

        init(onPick: @escaping ([BackportPhotosPickerItem]) -> Void) {
            self.onPick = onPick
        }

        func picker(_ picker: PHPickerViewController, didFinishPicking results: [PHPickerResult]) {
            picker.dismiss(animated: true)
            guard !results.isEmpty else { return }
            onPick(
                results.map {
                    BackportPhotosPickerItem(
                        provider: $0.itemProvider,
                        id: $0.assetIdentifier ?? UUID().uuidString,
                        assetIdentifier: $0.assetIdentifier
                    )
                }
            )
        }
    }
}

public struct BackportPhotosPicker<Label: View>: View {
    @Binding private var multiple: [BackportPhotosPickerItem]
    @Binding private var single: BackportPhotosPickerItem?
    private let isMultiple: Bool
    private let maxSelectionCount: Int
    private let filter: PHPickerFilter?
    private let label: Label
    @State private var isPresented = false

    public init(
        selection: Binding<[BackportPhotosPickerItem]>,
        maxSelectionCount: Int = 1,
        matching filter: PHPickerFilter? = nil,
        @ViewBuilder label: () -> Label
    ) {
        self._multiple = selection
        self._single = .constant(nil)
        self.isMultiple = true
        self.maxSelectionCount = maxSelectionCount
        self.filter = filter
        self.label = label()
    }

    public init(
        selection: Binding<BackportPhotosPickerItem?>,
        matching filter: PHPickerFilter? = nil,
        @ViewBuilder label: () -> Label
    ) {
        self._multiple = .constant([])
        self._single = selection
        self.isMultiple = false
        self.maxSelectionCount = 1
        self.filter = filter
        self.label = label()
    }

    public var body: some View {
        Button {
            isPresented = true
        } label: {
            label
        }
        .sheet(isPresented: $isPresented) {
            BackportPickerHost(
                filter: filter,
                selectionLimit: isMultiple ? maxSelectionCount : 1
            ) { picked in
                if isMultiple {
                    multiple = picked
                } else {
                    single = picked.first
                }
            }
            .ignoresSafeArea()
        }
    }
}
