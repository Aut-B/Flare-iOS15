import Foundation
import GSPlayer
import Kingfisher
import KotlinSharedUI
import SwiftUI
import UIKit

@MainActor
enum MediaCacheMaintenance {
    private static let mebibyte: UInt = 1024 * 1024
    private static let kingfisherDiskLimit = 250 * mebibyte
    private static let videoCacheLimit = 512 * mebibyte
    private static let videoCheckInterval: TimeInterval = 24 * 60 * 60
    private static let lastVideoCheckKey = "mediaCacheMaintenance.lastVideoCacheCheck"
    private static var isVideoCheckRunning = false

    static func configure() {
        let cache = KingfisherManager.shared.cache
        cache.diskStorage.config.sizeLimit = kingfisherDiskLimit
        let retentionDays = 14
        cache.diskStorage.config.expiration = .days(retentionDays)
        ImageTranslationCachePolicy.shared.configure(ordinaryRetentionSeconds: Double(retentionDays) * 24 * 60 * 60)
        cache.cleanExpiredDiskCache()
        // 给 WebView 的 URLCache 设上限：内存 50MB / 磁盘 200MB，避免微读/XHS/IG 的
        // WebView 缓存无限增长把 6S 的 16G 撑满。（只设上限，不清 cookie / 登录态。）
        URLCache.shared = URLCache(
            memoryCapacity: 50 * 1024 * 1024,
            diskCapacity: 200 * 1024 * 1024,
            diskPath: nil
        )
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
        guard phase == .background else { return }
        trimVideoCacheIfNeeded()
    }

    private static func trimVideoCacheIfNeeded(now: Date = .now) {
        guard !isVideoCheckRunning else { return }

        let defaults = UserDefaults.standard
        if let lastCheck = defaults.object(forKey: lastVideoCheckKey) as? Date,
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
