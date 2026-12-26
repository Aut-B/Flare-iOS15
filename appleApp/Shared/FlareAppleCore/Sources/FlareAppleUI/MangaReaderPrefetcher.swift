import CoreGraphics
import FlareAppleCore
import Foundation
import Kingfisher
@preconcurrency import KotlinSharedUI

@MainActor
public final class MangaReaderPrefetcher {
    private let maxConcurrentDownloads: Int
    private let isMemoryCached: @MainActor (String) -> Bool
    private let retrieveMedia: @MainActor (UiMediaImage, KingfisherOptionsInfo) async throws -> Void
    private var inFlight: [String: (id: UUID, task: Task<Void, Never>)] = [:]
    private var pendingQueue: [UiMediaImage] = []
    private var lastRevision: UInt64?
    private var lastDisplayScale: CGFloat = 1

    public init(
        maxConcurrentDownloads: Int = 4,
        isMemoryCached: @escaping @MainActor (String) -> Bool = { key in
            KingfisherManager.shared.cache.retrieveImageInMemoryCache(forKey: key) != nil
        },
        retrieveMedia: @escaping @MainActor (UiMediaImage, KingfisherOptionsInfo) async throws -> Void = { media, options in
            _ = try await ProxyMediaImages.shared.retrieve(media, options: options)
        }
    ) {
        self.maxConcurrentDownloads = max(1, maxConcurrentDownloads)
        self.isMemoryCached = isMemoryCached
        self.retrieveMedia = retrieveMedia
    }

    deinit {
        for entry in inFlight.values {
            entry.task.cancel()
        }
    }

    public static func targetMedia(
        state: any MangaReaderPresenterState,
        ahead: Int = 6,
        behind: Int = 2
    ) -> [UiMediaImage] {
        let pages = state.pages
        let current = Int(state.currentPageIndex)
        var result: [UiMediaImage] = []
        var seen: Set<String> = []

        func appendUnique(_ media: UiMediaImage) {
            if seen.insert(media.cacheKey).inserted {
                result.append(media)
            }
        }

        if ahead > 0 {
            for offset in 1...ahead {
                let index = current + offset
                guard pages.indices.contains(index),
                      let ready = pages[index].status as? PageMediaStatusReady,
                      let media = (ready.displayed as? UiMediaImage) ?? (ready.original as? UiMediaImage) else {
                    continue
                }
                appendUnique(media)
            }
        }

        if behind > 0 {
            for offset in 1...behind {
                let index = current - offset
                guard pages.indices.contains(index),
                      let ready = pages[index].status as? PageMediaStatusReady,
                      let media = (ready.displayed as? UiMediaImage) ?? (ready.original as? UiMediaImage) else {
                    continue
                }
                appendUnique(media)
            }
        }

        for media in state.prefetchMedia {
            appendUnique(media)
        }

        return result
    }

    public func update(targets: [UiMediaImage], displayScale: CGFloat, revision: UInt64) {
        if let lastRevision, lastRevision != revision {
            cancelAll()
        }
        lastRevision = revision
        lastDisplayScale = displayScale

        var uniqueTargets: [UiMediaImage] = []
        var targetKeys: Set<String> = []
        for media in targets where targetKeys.insert(media.cacheKey).inserted {
            uniqueTargets.append(media)
        }

        let evictedKeys = inFlight.keys.filter { !targetKeys.contains($0) }
        for key in evictedKeys {
            if let entry = inFlight.removeValue(forKey: key) {
                entry.task.cancel()
            }
        }

        pendingQueue = uniqueTargets.filter { media in
            inFlight[media.cacheKey] == nil && !isMemoryCached(media.cacheKey)
        }
        pump()
    }

    public func cancelAll() {
        let activeEntries = Array(inFlight.values)
        inFlight.removeAll()
        pendingQueue.removeAll()
        for entry in activeEntries {
            entry.task.cancel()
        }
    }

    private func pump() {
        while inFlight.count < maxConcurrentDownloads, !pendingQueue.isEmpty {
            let media = pendingQueue.removeFirst()
            let key = media.cacheKey
            guard inFlight[key] == nil, !isMemoryCached(key) else { continue }

            var options: KingfisherOptionsInfo = [
                .cacheOriginalImage,
                .backgroundDecode,
                .scaleFactor(lastDisplayScale),
            ]
            if URL(string: media.url).map(ImageTranslationExportFile.isOwned) == true {
                options.append(.cacheMemoryOnly)
            }
            let token = UUID()
            let task = Task { @MainActor [weak self] in
                guard let self else { return }
                try? await self.retrieveMedia(media, options)
                guard self.inFlight[key]?.id == token else { return }
                self.inFlight.removeValue(forKey: key)
                self.pump()
            }
            inFlight[key] = (id: token, task: task)
        }
    }
}
