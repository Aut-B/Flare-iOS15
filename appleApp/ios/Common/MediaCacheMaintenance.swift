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
    nonisolated static let kingfisherMemoryLimitCap: Int = 192 * 1024 * 1024
    static let kingfisherMemoryExpirationSeconds: TimeInterval = 15 * 60
    private static let videoCacheLimit = 512 * mebibyte
    private static let videoCheckInterval: TimeInterval = 24 * 60 * 60
    private static let lastVideoCheckKey = "mediaCacheMaintenance.lastVideoCacheCheck"
    private static var isVideoCheckRunning = false

    nonisolated static func memoryCostLimit(forPhysicalMemory bytes: UInt64) -> Int {
        Int(min(bytes / 5, UInt64(kingfisherMemoryLimitCap)))
    }

    static func configure() {
        let cache = KingfisherManager.shared.cache
        cache.memoryStorage.config.totalCostLimit = memoryCostLimit(forPhysicalMemory: ProcessInfo.processInfo.physicalMemory)
        cache.memoryStorage.config.expiration = .seconds(kingfisherMemoryExpirationSeconds)
        cache.diskStorage.config.sizeLimit = kingfisherDiskLimit
        let retentionDays = 14
        cache.diskStorage.config.expiration = .days(retentionDays)
        ImageTranslationCachePolicy.shared.configure(ordinaryRetentionSeconds: Double(retentionDays) * 24 * 60 * 60)
        cache.cleanExpiredDiskCache()
    }

    static func handleScenePhase(_ phase: ScenePhase) {
        guard phase == .background else { return }
        AppleSharedHelper.shared.onCacheDatabaseBackground()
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
