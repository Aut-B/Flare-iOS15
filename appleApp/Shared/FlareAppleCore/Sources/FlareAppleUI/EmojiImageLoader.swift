import CoreGraphics
import FlareAppleCore
import Foundation
import ImageIO
import Kingfisher
@preconcurrency import KotlinSharedUI
import SwiftUI
#if canImport(UIKit)
import UIKit
#elseif canImport(AppKit)
import AppKit
#endif

/// Decodes only frame 0 directly at a bounded thumbnail pixel size using ImageIO,
/// preventing animated WebP/GIF/APNG custom emojis from decoding full-resolution multi-frame buffers in picker grids.
public nonisolated struct EmojiStaticThumbnailProcessor: ImageProcessor {
    public let maxPixelSize: Int
    public var identifier: String { "dev.dimension.flare.emoji-thumb(\(maxPixelSize))" }

    public init(maxPixelSize: Int) {
        self.maxPixelSize = max(16, maxPixelSize)
    }

    public func process(item: ImageProcessItem, options: KingfisherParsedOptionsInfo) -> KFCrossPlatformImage? {
        switch item {
        case .data(let data):
            guard let source = CGImageSourceCreateWithData(
                data as CFData,
                [kCGImageSourceShouldCache: false] as CFDictionary
            ) else {
                return DefaultImageProcessor.default.process(item: item, options: options)
            }
            let thumbnailOptions: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceShouldCacheImmediately: true,
            ]
            guard let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbnailOptions as CFDictionary) else {
                return DefaultImageProcessor.default.process(item: item, options: options)
            }
            let scale = max(options.scaleFactor, 1)
            #if canImport(UIKit)
            return UIImage(cgImage: cgImage, scale: scale, orientation: .up)
            #elseif canImport(AppKit)
            return NSImage(
                cgImage: cgImage,
                size: NSSize(
                    width: CGFloat(cgImage.width) / scale,
                    height: CGFloat(cgImage.height) / scale
                )
            )
            #endif
        case .image(let image):
            return image
        }
    }
}

@MainActor
public final class EmojiImageLoader {
    public static let shared = EmojiImageLoader()

    private struct ProxyTransport {
        let downloader: ImageDownloader
    }

    private var cachedRevision: UInt64 = ProxyMediaImages.shared.revision
    private var transports: [String: ProxyTransport] = [:]
    private var pendingTransports: [String: Task<ProxyTransport, Error>] = [:]
    private var prefetchTasks: [String: Task<Void, Never>] = [:]

    private init() {}

    public static func canonicalPixelSize(for displayScale: CGFloat) -> Int {
        max(32, Int(ceil(32 * max(displayScale, 1))))
    }

    public func cachedThumbnail(
        for media: UiMediaImage,
        maxPixelSize: Int
    ) -> KFCrossPlatformImage? {
        let processor = EmojiStaticThumbnailProcessor(maxPixelSize: maxPixelSize)
        return KingfisherManager.shared.cache.retrieveImageInMemoryCache(
            forKey: media.cacheKey,
            options: [.processor(processor)]
        )
    }

    public func loadThumbnail(
        for media: UiMediaImage,
        maxPixelSize: Int,
        displayScale: CGFloat
    ) async -> KFCrossPlatformImage? {
        if let cached = cachedThumbnail(for: media, maxPixelSize: maxPixelSize) {
            return cached
        }
        guard let (source, transportOptions) = try? await resolveRequest(for: media) else {
            return nil
        }
        guard !Task.isCancelled else { return nil }

        let processor = EmojiStaticThumbnailProcessor(maxPixelSize: maxPixelSize)
        let options: KingfisherOptionsInfo = [
            .processor(processor),
            .scaleFactor(max(displayScale, 1)),
            .cacheOriginalImage,
            .onlyLoadFirstFrame,
            .backgroundDecode,
            .diskCacheExpiration(.days(30)),
        ] + transportOptions

        return try? await KingfisherManager.shared.retrieveImage(
            with: source,
            options: options
        ).image
    }

    public func prefetch(
        _ medias: [UiMediaImage],
        maxPixelSize: Int,
        displayScale: CGFloat
    ) {
        for media in medias {
            let key = media.cacheKey
            guard prefetchTasks[key] == nil,
                  cachedThumbnail(for: media, maxPixelSize: maxPixelSize) == nil else {
                continue
            }
            prefetchTasks[key] = Task { @MainActor [weak self] in
                defer { self?.prefetchTasks.removeValue(forKey: key) }
                _ = await self?.loadThumbnail(
                    for: media,
                    maxPixelSize: maxPixelSize,
                    displayScale: displayScale
                )
            }
        }
    }

    public func cancelPrefetch(cacheKeys: [String]) {
        for key in cacheKeys {
            prefetchTasks.removeValue(forKey: key)?.cancel()
        }
    }

    public func cancelAllPrefetches() {
        for task in prefetchTasks.values {
            task.cancel()
        }
        prefetchTasks.removeAll()
    }

    private func resolveRequest(for media: UiMediaImage) async throws -> (Source, KingfisherOptionsInfo) {
        guard let url = URL(string: media.url) else {
            throw URLError(.badURL)
        }
        // Preserve full MediaRequestHeaders / custom header / local file semantics when present.
        if !media.isRemote || media.customHeaders != nil || url.host == "attachment.api.weibo.com" {
            let prepared = try await ProxyMediaImages.shared.prepare(media)
            return (prepared.source, prepared.options)
        }

        let transport = try await resolveTransport(for: media.proxy)
        let redirect = AnyRedirectHandler { _, _, request, completion in
            completion(MediaTransfer.redirectedRequest(request, origin: url, headerNames: []))
        }
        let source: Source = .network(ImageResource(downloadURL: url, cacheKey: media.cacheKey))
        return (source, [.downloader(transport.downloader), .redirectHandler(redirect)])
    }

    private func resolveTransport(for proxy: ProxyRef) async throws -> ProxyTransport {
        let revision = ProxyMediaImages.shared.revision
        if revision != cachedRevision {
            cachedRevision = revision
            transports.removeAll()
            for task in pendingTransports.values {
                task.cancel()
            }
            pendingTransports.removeAll()
        }

        let transportKey = "\(revision)|\(String(describing: proxy))"
        if let existing = transports[transportKey] {
            return existing
        }
        if let pending = pendingTransports[transportKey] {
            return try await pending.value
        }

        let task = Task<ProxyTransport, Error> { @MainActor in
            let route = try await ProxyNetwork.shared.snapshot(ref: proxy)
            let downloader = ImageDownloader(name: "emoji|\(route.key)")
            let configuration = URLSessionConfiguration.ephemeral
            configuration.urlCredentialStorage = nil
            configuration.urlCache = nil
            configuration.httpCookieStorage = nil
            ProxySessionConfigurator().configure(configuration: configuration, connection: route.connection)
            downloader.sessionConfiguration = configuration
            return ProxyTransport(downloader: downloader)
        }
        pendingTransports[transportKey] = task

        do {
            let resolved = try await task.value
            pendingTransports.removeValue(forKey: transportKey)
            if cachedRevision == revision {
                transports[transportKey] = resolved
            }
            return resolved
        } catch {
            pendingTransports.removeValue(forKey: transportKey)
            throw error
        }
    }
}

struct EmojiThumbnailView: View {
    let media: UiMediaImage
    let displaySize: CGFloat

    @Environment(\.displayScale) private var displayScale
    @State private var loadedImage: (cacheKey: String, image: KFCrossPlatformImage)?

    var body: some View {
        let maxPixelSize = EmojiImageLoader.canonicalPixelSize(for: displayScale)
        let image = resolveImmediateImage(maxPixelSize: maxPixelSize)

        Group {
            if let image {
                #if canImport(UIKit)
                Image(uiImage: image)
                    .resizable()
                    .scaledToFit()
                #elseif canImport(AppKit)
                Image(nsImage: image)
                    .resizable()
                    .scaledToFit()
                #endif
            } else {
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .fill(Color.secondary.opacity(0.08))
            }
        }
        .frame(width: displaySize, height: displaySize)
        .task(id: "\(media.cacheKey)|\(maxPixelSize)|\(ProxyMediaImages.shared.revision)") {
            if resolveImmediateImage(maxPixelSize: maxPixelSize) != nil {
                return
            }
            let fetched = await EmojiImageLoader.shared.loadThumbnail(
                for: media,
                maxPixelSize: maxPixelSize,
                displayScale: displayScale
            )
            guard !Task.isCancelled, let fetched else { return }
            loadedImage = (media.cacheKey, fetched)
        }
    }

    private func resolveImmediateImage(maxPixelSize: Int) -> KFCrossPlatformImage? {
        if let loadedImage, loadedImage.cacheKey == media.cacheKey {
            return loadedImage.image
        }
        return EmojiImageLoader.shared.cachedThumbnail(for: media, maxPixelSize: maxPixelSize)
    }
}
