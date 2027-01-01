import Foundation
import GSPlayer
import Kingfisher
import KotlinSharedUI
import SwiftUI
import UIKit
import WebKit

@MainActor
enum MediaCacheMaintenance {
    private static let mebibyte: UInt = 1024 * 1024
    /// 图片磁盘上限：受限设备（6S 等 ≤2GB 内存）150MB，其它设备 250MB。
    /// 6S 的 16G 存储只剩几百 MB，图片缓存是仅次于网页缓存的第二大头。
    private static var kingfisherDiskLimit: UInt {
        let constrained = ProcessInfo.processInfo.physicalMemory <= 2 * 1024 * 1024 * 1024
        return UInt(constrained ? 150 : 250) * mebibyte
    }
    private static var videoCacheLimit: UInt {
        let constrained = ProcessInfo.processInfo.physicalMemory <= 2 * 1024 * 1024 * 1024
        return UInt(constrained ? 256 : 512) * mebibyte
    }
    nonisolated static let kingfisherMemoryLimitCap: Int = 192 * 1024 * 1024
    static let kingfisherMemoryExpirationSeconds: TimeInterval = 15 * 60
    private static let videoCheckInterval: TimeInterval = 24 * 60 * 60
    private static let lastVideoCheckKey = "mediaCacheMaintenance.lastVideoCacheCheck"
    private static var isVideoCheckRunning = false

    nonisolated static func memoryCostLimit(forPhysicalMemory bytes: UInt64) -> Int {
        Int(min(bytes / 5, UInt64(kingfisherMemoryLimitCap)))
    }

    static func configure() {
        let cache = KingfisherManager.shared.cache
        cache.memoryStorage.config.expiration = .seconds(kingfisherMemoryExpirationSeconds)
        cache.diskStorage.config.sizeLimit = kingfisherDiskLimit
        let retentionDays = 14
        cache.diskStorage.config.expiration = .days(retentionDays)
        ImageTranslationCachePolicy.shared.configure(ordinaryRetentionSeconds: Double(retentionDays) * 24 * 60 * 60)
        cache.cleanExpiredDiskCache()
        // Kingfisher 内存缓存上限：iOS 之前完全没设，2GB 的 6S 默认可吃数百 MB 图片内存
        // → 进程内存越占越多。受限设备(≤2GB)取 64MB 量级，非受限沿用 macOS 公式。
        let physical = ProcessInfo.processInfo.physicalMemory
        let megabyteByte: UInt64 = 1024 * 1024
        let memoryCostLimit: UInt64
        if physical <= 2 * 1024 * 1024 * 1024 {
            memoryCostLimit = min(max(physical / 32, 48 * megabyteByte), 96 * megabyteByte)
        } else {
            memoryCostLimit = min(max(physical / 64, 128 * megabyteByte), 512 * megabyteByte)
        }
        cache.memoryStorage.config.totalCostLimit = Int(memoryCostLimit)
        // 给 WebView 的 URLCache 设上限：内存 50MB / 磁盘 200MB，避免微读/XHS/IG 的
        // WebView 缓存无限增长把 6S 的 16G 撑满。（只设上限，不清 cookie / 登录态。）
        URLCache.shared = URLCache(
            memoryCapacity: 50 * 1024 * 1024,
            diskCapacity: 200 * 1024 * 1024,
            diskPath: nil
        )
        // 启动时若网页/图片缓存已超阈值，静默清一次（保 cookie / 登录态）。
        Task { await autoTrimWebCacheIfNeeded() }
        // 启动时若视频磁盘缓存已超限也清一次（原来只进后台 + 24h 间隔才清）。
        trimVideoCacheIfNeeded(force: true)
    }

    /// 内存告警：清掉图片内存缓存（Kingfisher），降低峰值；不动磁盘 / 登录态。
    static func handleMemoryWarning() {
        KingfisherManager.shared.cache.clearMemoryCache()
    }

    /// 当前磁盘缓存占用（Library/Caches 目录，含 URLCache / Kingfisher / WebView 缓存）。
    /// 只统计缓存目录，不含 cookie / 登录态。
    static func currentCacheSize() -> UInt64 {
        let fm = FileManager.default
        guard let caches = fm.urls(for: .cachesDirectory, in: .userDomainMask).first else { return 0 }
        return directorySize(caches, fm: fm)
    }

    /// 人类可读大小，例如 "632.2 MB"。
    static func format(_ bytes: UInt64) -> String {
        let formatter = ByteCountFormatter()
        formatter.allowedUnits = [.useMB, .useGB, .useKB]
        formatter.countStyle = .file
        return formatter.string(fromByteCount: Int64(bytes))
    }

    private static func directorySize(_ url: URL, fm: FileManager) -> UInt64 {
        guard let enumerator = fm.enumerator(
            at: url,
            includingPropertiesForKeys: [.isRegularFileKey, .totalFileAllocatedSizeKey, .fileAllocatedSizeKey, .fileSizeKey],
            options: [.skipsHiddenFiles],
            errorHandler: nil
        ) else { return 0 }
        var total: UInt64 = 0
        for case let fileURL as URL in enumerator {
            guard let values = try? fileURL.resourceValues(
                forKeys: [.isRegularFileKey, .totalFileAllocatedSizeKey, .fileAllocatedSizeKey, .fileSizeKey]
            ) else { continue }
            guard values.isRegularFile == true else { continue }
            if let allocated = values.totalFileAllocatedSize ?? values.fileAllocatedSize {
                total += UInt64(allocated)
            } else if let size = values.fileSize {
                total += UInt64(size)
            }
        }
        return total
    }

    static func handleScenePhase(_ phase: ScenePhase) {
        switch phase {
        case .background:
            AppleSharedHelper.shared.onCacheDatabaseBackground()
            trimVideoCacheIfNeeded()
        case .active:
            // 回前台：网页/图片缓存超过 150MB 自动清一次（保 cookie / 登录态）。
            Task { await autoTrimWebCacheIfNeeded() }
        default:
            break
        }
    }

    private static func trimVideoCacheIfNeeded(now: Date = .now, force: Bool = false) {
        guard !isVideoCheckRunning else { return }

        let defaults = UserDefaults.standard
        if !force,
           let lastCheck = defaults.object(forKey: lastVideoCheckKey) as? Date,
           now >= lastCheck,
           now.timeIntervalSince(lastCheck) < videoCheckInterval {
            return
        }

        isVideoCheckRunning = true
        let backgroundTask = CacheCleanupBackgroundTask()
        let sizeLimit = videoCacheLimit
        DispatchQueue.global(qos: .utility).async {
            if VideoCacheManager.calculateCachedSize() >= sizeLimit {
                try? VideoCacheManager.cleanAllCache()
            }

            Task { @MainActor in
                UserDefaults.standard.set(now, forKey: lastVideoCheckKey)
                isVideoCheckRunning = false
                backgroundTask.end()
            }
        }
    }
    // MARK: - 网页数据清理 / 分项统计（存储页用）

    /// 分项统计：网页数据（Library/WebKit）、图片缓存（Kingfisher + URLCache）、其他（Caches 余量）。
    /// 只用于展示，帮助用户看清 558MB 的组成。
    /// 存储分项明细：网页数据(WebKit) / 图片(Kingfisher) / URLCache / 视频(GSPlayer) / Cookie(条数) / 其他。
    /// 让用户一眼看清 818MB 花在哪；只读统计，不触碰 cookie/localStorage。
    static func cacheBreakdown() -> (web: UInt64, image: UInt64, urlCache: UInt64, video: UInt64, cookieCount: Int, other: UInt64) {
        let fm = FileManager.default
        var web: UInt64 = 0
        if let lib = fm.urls(for: .libraryDirectory, in: .userDomainMask).first {
            web = directorySize(lib.appendingPathComponent("WebKit"), fm: fm)
        }
        let image = UInt64((try? KingfisherManager.shared.cache.diskStorage.totalSize()) ?? 0)
        let urlCache = UInt64(max(URLCache.shared.currentDiskUsage, 0))
        let video = UInt64(VideoCacheManager.calculateCachedSize())
        let cookieCount = HTTPCookieStorage.shared.cookies?.count ?? 0
        let cachesTotal = currentCacheSize()
        let accounted = image &+ urlCache
        let other = cachesTotal > accounted ? cachesTotal - accounted : 0
        return (web, image, urlCache, video, cookieCount, other)
    }

    /// 清 WKWebView 网站数据缓存：disk/memory cache、IndexedDB、ServiceWorker、离线 web 缓存、fetch 缓存。
    /// **保留 cookie 与 localStorage**（登录态/令牌常在这两处，清了会掉登录）。
    static func clearWebCaches() async {
        let types: Set<String> = [
            WKWebsiteDataTypeDiskCache,
            WKWebsiteDataTypeMemoryCache,
            WKWebsiteDataTypeOfflineWebApplicationCache,
            WKWebsiteDataTypeFetchCache,
            WKWebsiteDataTypeServiceWorkerRegistrations,
            WKWebsiteDataTypeIndexedDBDatabases,
        ]
        let store = WKWebsiteDataStore.default()
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            store.removeData(ofTypes: types, modifiedSince: .distantPast) {
                continuation.resume()
            }
        }
    }

    /// 网页 + 图片缓存超阈值（默认 150MB）就自动清一次，防止 16G 机器被内置网页缓存撑满。
    /// 只清缓存，保留 cookie / localStorage 登录态。
    static func autoTrimWebCacheIfNeeded(threshold: UInt64 = 150 * 1024 * 1024) async {
        let breakdown = cacheBreakdown()
        let webAndImage = breakdown.web &+ breakdown.image
        guard webAndImage > threshold else { return }
        await clearWebCaches()
        URLCache.shared.removeAllCachedResponses()
        KingfisherManager.shared.cache.clearMemoryCache()
    }

    private static let lastWebTrimKey = "mediaCacheMaintenance.lastWebTrim"
    private static var isWebTrimRunning = false

    /// 退出微读阅读页后回收网页缓存（书页图片/字体，每章渲染都进 cache）。
    /// WK 的公开 API 没有「只清某一个 origin」的入口，只能按数据类型整体清
    /// （disk/memory/ServiceWorker/IndexedDB/fetch）；**绝不动 cookie 与 localStorage**。
    /// 为免每次退出都打 IO：30 分钟内已回收过就跳过，除非网页数据已超 200MB。
    static func trimWebCachesAfterReaderExit() {
        guard !isWebTrimRunning else { return }
        let defaults = UserDefaults.standard
        let now = Date()
        if let last = defaults.object(forKey: lastWebTrimKey) as? Date,
           now.timeIntervalSince(last) < 30 * 60 {
            let web = cacheBreakdown().web
            guard web >= 200 * 1024 * 1024 else { return }
        }
        isWebTrimRunning = true
        Task {
            await clearWebCaches()
            URLCache.shared.removeAllCachedResponses()
            UserDefaults.standard.set(now, forKey: lastWebTrimKey)
            isWebTrimRunning = false
        }
    }

    // MARK: - 存储页「逐项清理」入口（低频操作，从简实现，不加重常驻）

    /// 只清 Kingfisher 图片磁盘缓存（保留登录态）。
    static func clearKingfisherImageCache() async {
        KingfisherManager.shared.cache.clearMemoryCache()
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            KingfisherManager.shared.cache.clearDiskCache {
                continuation.resume()
            }
        }
    }

    /// 只清 URLCache（可再生）。
    static func clearURLCacheOnly() {
        URLCache.shared.removeAllCachedResponses()
    }

    /// 只清视频缓存（GSPlayer）。
    static func clearVideoCacheOnly() async {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            DispatchQueue.global(qos: .utility).async {
                try? VideoCacheManager.cleanAllCache()
                continuation.resume()
            }
        }
    }

    /// 只清 App 临时文件（tmp 下可再生数据；不动 UserDefaults / cookie）。
    @discardableResult
    static func clearTemporaryFiles() -> UInt64 {
        let fm = FileManager.default
        let tmp = fm.temporaryDirectory
        var freed: UInt64 = 0
        if let items = try? fm.contentsOfDirectory(
            at: tmp,
            includingPropertiesForKeys: [.fileSizeKey]
        ) {
            for url in items {
                let size = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize)
                    .flatMap { UInt64($0) } ?? 0
                if (try? fm.removeItem(at: url)) != nil {
                    freed &+= size
                }
            }
        }
        return freed
    }

    /// 只读：临时文件当前占用（存储页显示用）。
    static func temporaryFilesSize() -> UInt64 {
        let fm = FileManager.default
        var total: UInt64 = 0
        if let items = try? fm.contentsOfDirectory(
            at: fm.temporaryDirectory,
            includingPropertiesForKeys: [.fileSizeKey]
        ) {
            for url in items {
                total &+= (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize)
                    .flatMap { UInt64($0) } ?? 0
            }
        }
        return total
    }

    /// 「一键清理全部缓存」：逐项清，返回前后差值（真实释放量）。
    static func clearAllCaches() async -> UInt64 {
        let before = currentCacheSize()
        await clearWebCaches()
        await clearKingfisherImageCache()
        clearURLCacheOnly()
        await clearVideoCacheOnly()
        clearTemporaryFiles()
        // 磁盘统计需要一点时间收尾（异步删除），让调用方拿到接近真实的差值。
        try? await Task.sleep(nanoseconds: 300_000_000)
        let after = currentCacheSize()
        return before > after ? before - after : 0
    }

}
@MainActor
private final class CacheCleanupBackgroundTask {
    private var identifier: UIBackgroundTaskIdentifier = .invalid

    init() {
        identifier = UIApplication.shared.beginBackgroundTask(
            withName: "MediaCacheMaintenance"
        ) { [weak self] in
            Task { @MainActor in
                self?.end()
            }
        }
    }

    func end() {
        guard identifier != .invalid else { return }
        UIApplication.shared.endBackgroundTask(identifier)
        identifier = .invalid
    }


}
