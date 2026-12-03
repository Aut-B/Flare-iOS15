import SwiftUI
import UIKit
import ImageIO
import WebKit

/// 微信读书封面缩略图缓存。
///
/// `AsyncImage` 每次滚回来都会重新下载 + 全尺寸解码，6S 上直接卡。
/// 这里和 `XhsImageCache` / `IGImageCache` 一套思路：NSCache + URLCache，
/// 解码 + 降采样放后台队列，主线程只接已经能画的小图。
/// 书架分组卡片的拼贴、以及组内书格，都只按目标像素取图（约 120px），
/// 一张几百 KB 的封面不会被整张拉进 6S 内存里。
final class WereadCoverCache {
    static let shared = WereadCoverCache()

    private let cache = NSCache<NSString, UIImage>()
    private var waiters: [String: [(UIImage?) -> Void]] = [:]
    private let session: URLSession

    nonisolated private static let decodeQueue = DispatchQueue(
        label: "dev.dimension.flare.weread.cover-decode",
        qos: .utility,
        attributes: .concurrent
    )

    private init() {
        cache.totalCostLimit = 48 * 1024 * 1024
        cache.countLimit = 300
        let configuration = URLSessionConfiguration.default
        configuration.requestCachePolicy = .returnCacheDataElseLoad
        configuration.urlCache = URLCache(
            memoryCapacity: 16 * 1024 * 1024,
            diskCapacity: 96 * 1024 * 1024,
            diskPath: "weread-covers"
        )
        configuration.timeoutIntervalForRequest = 15
        configuration.timeoutIntervalForResource = 30
        session = URLSession(configuration: configuration)
    }

    /// 128 像素一档：拼贴(120px)和书格(240px)分开缓存，避免缩略图把大图糊掉。
    private static func key(_ url: String, _ maxPixel: Int) -> String {
        guard maxPixel > 0 else { return url }
        let bucket = ((maxPixel + 127) / 128) * 128
        return "\(url)|\(bucket)"
    }

    func cached(_ url: String, maxPixel: Int) -> UIImage? {
        cache.object(forKey: Self.key(url, maxPixel: maxPixel) as NSString)
    }

    func image(for url: String, maxPixel: Int, completion: @escaping (UIImage?) -> Void) {
        let cacheKey = Self.key(url, maxPixel: maxPixel)
        if let cached = cache.object(forKey: cacheKey as NSString) {
            completion(cached)
            return
        }
        if waiters[cacheKey] != nil {
            waiters[cacheKey]?.append(completion)
            return
        }
        waiters[cacheKey] = [completion]

        var value = url
        if value.hasPrefix("//") { value = "https:" + value }
        if value.hasPrefix("http://") { value = "https://" + value.dropFirst(7) }
        guard let target = URL(string: value) else {
            finish(cacheKey, nil)
            return
        }
        var request = URLRequest(url: target)
        request.timeoutInterval = 12
        request.setValue("image/avif,image/webp,image/apng,image/*,*/*;q=0.8", forHTTPHeaderField: "Accept")
        session.dataTask(with: request) { [weak self] data, _, _ in
            guard let self = self else { return }
            guard let data = data else {
                DispatchQueue.main.async { self.finish(cacheKey, nil) }
                return
            }
            Self.decodeQueue.async {
                let image = Self.decode(data, maxPixel: maxPixel)
                DispatchQueue.main.async { self.finish(cacheKey, image) }
            }
        }.resume()
    }

    nonisolated private static func decode(_ data: Data, maxPixel: Int) -> UIImage? {
        guard
            let source = CGImageSourceCreateWithData(
                data as CFData,
                [kCGImageSourceShouldCache: false] as CFDictionary
            )
        else { return nil }
        if maxPixel > 0 {
            let options: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceShouldCacheImmediately: true,
                kCGImageSourceThumbnailMaxPixelSize: maxPixel,
            ]
            if let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) {
                return UIImage(cgImage: cgImage)
            }
        }
        if let cgImage = CGImageSourceCreateImageAtIndex(
            source,
            0,
            [kCGImageSourceShouldCacheImmediately: true] as CFDictionary
        ) {
            return UIImage(cgImage: cgImage)
        }
        return nil
    }

    nonisolated private static func cost(of image: UIImage) -> Int {
        guard let cgImage = image.cgImage else { return 1 }
        return max(cgImage.bytesPerRow * cgImage.height, 1)
    }

    private func finish(_ cacheKey: String, _ image: UIImage?) {
        if let image = image {
            cache.setObject(image, forKey: cacheKey as NSString, cost: Self.cost(of: image))
        }
        let list = waiters[cacheKey] ?? []
        waiters[cacheKey] = nil
        for item in list { item(image) }
    }
}

/// 带缓存 + 降采样的封面视图。`maxPixel` 传目标像素（点尺寸×屏倍数即可），
/// 6S 上单张封面按 ~120px 取就行，别把原图整张解进内存。
struct WereadCover: View {
    let url: String?
    var maxPixel: Int = 120

    @State private var image: UIImage?

    var body: some View {
        Group {
            if let image = image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else {
                Color(.tertiarySystemFill)
                    .overlay(
                        Image(systemName: "book.closed")
                            .font(.system(size: 14))
                            .foregroundStyle(.secondary)
                    )
            }
        }
        .onAppear(perform: load)
    }

    private func load() {
        guard image == nil, let url = url, !url.isEmpty else { return }
        if let cached = WereadCoverCache.shared.cached(url, maxPixel: maxPixel) {
            image = cached
            return
        }
        // 懒加载：只有真正上屏（LazyVGrid 里滚到）才发请求。
        WereadCoverCache.shared.image(for: url, maxPixel: maxPixel) { loaded in
            if let loaded = loaded { image = loaded }
        }
    }
}

/// 「书城」用的轻量网页视图（桌面 UA，避免微信读书把网页换成「打开 App」引导）。
struct WereadStoreWebView: UIViewRepresentable {
    let url: URL

    func makeUIView(context: Context) -> WKWebView {
        let webView = WKWebView()
        webView.customUserAgent = WebPlatformUserAgent.desktop
        webView.load(URLRequest(url: url))
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {}
}
