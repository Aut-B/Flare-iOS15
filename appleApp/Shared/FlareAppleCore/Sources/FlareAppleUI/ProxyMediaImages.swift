import Combine
import CryptoKit
import FlareAppleCore
import Foundation
import Kingfisher
@preconcurrency import KotlinSharedUI
import Observation

public extension UiMediaImage {
    convenience init(url: String, proxy: ProxyRef, headers: [String: String]? = nil) {
        self.init(url: url, previewUrl: url, description: nil, height: 0, width: 0,
                  sensitive: false, customHeaders: headers, proxy: proxy)
    }
}

public struct PreparedMediaImage {
    public let source: Source
    public let options: KingfisherOptionsInfo
    public let redirectHandler: AnyRedirectHandler
    public let downloader: ImageDownloader
    let requestModifier: AnyModifier
    public let key: String
}

@MainActor
@Observable
public final class ProxyMediaImages {
    private struct RouteCacheKey: Hashable {
        let generation: UInt64
        let proxy: ProxyRef
    }

    private struct AccountHeadersCacheKey: Hashable {
        let generation: UInt64
        let proxy: ProxyRef
        let url: String
    }

    private struct CachedAccountHeaders {
        let headers: [String: String]
        let cachedAt: Date
    }

    private static let maxAccountHeadersCacheEntries = 256
    static let accountHeadersTTL: TimeInterval = 15

    public static let shared = ProxyMediaImages()
    public private(set) var revision: UInt64 = 0
    @ObservationIgnored private var cacheGeneration: UInt64 = 0
    @ObservationIgnored private var observation: AnyCancellable?
    @ObservationIgnored private var downloaders: [String: (ProxyRef, String, ImageDownloader)] = [:]
    @ObservationIgnored private var routeCache: [RouteCacheKey: ProxySnapshot] = [:]
    @ObservationIgnored private var accountHeadersCache: [AccountHeadersCacheKey: CachedAccountHeaders] = [:]
    @ObservationIgnored private let fetchRoute: @MainActor (ProxyRef) async throws -> ProxySnapshot
    @ObservationIgnored private let fetchAccountHeaders: @MainActor (String, ProxyRef) async throws -> [String: String]
    @ObservationIgnored private let now: @MainActor () -> Date

    var routeCacheCount: Int { routeCache.count }
    var accountHeadersCacheCount: Int { accountHeadersCache.count }

    init(
        observeChanges: Bool = true,
        fetchRoute: @escaping @MainActor (ProxyRef) async throws -> ProxySnapshot = {
            try await ProxyNetwork.shared.snapshot(ref: $0)
        },
        fetchAccountHeaders: @escaping @MainActor (String, ProxyRef) async throws -> [String: String] = {
            try await MediaRequestHeaders.shared.accountHeaders(url: $0, proxy: $1)
        },
        now: @escaping @MainActor () -> Date = { .now }
    ) {
        self.fetchRoute = fetchRoute
        self.fetchAccountHeaders = fetchAccountHeaders
        self.now = now
        guard observeChanges else { return }
        observation = ProxyNetwork.shared.changes.toPublisher()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] _ in
                guard let self else { return }
                self.revision &+= 1
                self.invalidatePreparationCache()
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    for (key, value) in self.downloaders {
                        let current = try? await self.fetchRoute(value.0)
                        if current?.key != value.1 {
                            value.2.cancelAll()
                            self.downloaders.removeValue(forKey: key)
                        }
                    }
                }
            }
    }

    public func invalidatePreparationCache() {
        cacheGeneration &+= 1
        routeCache.removeAll()
        accountHeadersCache.removeAll()
    }

    public func prepare(_ media: any UiMedia) async throws -> PreparedMediaImage {
        guard let url = URL(string: media.url) else { throw URLError(.badURL) }
        if !media.isRemote {
            let fileURL = url.isFileURL ? url : URL(fileURLWithPath: media.url)
            return PreparedMediaImage(source: .provider(LocalFileImageDataProvider(fileURL: fileURL)),
                                      options: [], redirectHandler: AnyRedirectHandler { _, _, request, completion in completion(request) },
                                      downloader: .default, requestModifier: AnyModifier { $0 }, key: media.cacheKey)
        }
        let startGeneration = cacheGeneration
        let routeKey = RouteCacheKey(generation: startGeneration, proxy: media.proxy)
        let route: ProxySnapshot
        if let cachedRoute = routeCache[routeKey] {
            route = cachedRoute
        } else {
            let resolvedRoute = try await fetchRoute(media.proxy)
            if cacheGeneration == startGeneration {
                routeCache[routeKey] = resolvedRoute
            }
            route = resolvedRoute
        }
        let headersKey = AccountHeadersCacheKey(generation: startGeneration, proxy: media.proxy, url: url.absoluteString)
        let currentNow = now()
        let accountHeaders: [String: String]
        if let cachedEntry = accountHeadersCache[headersKey],
           currentNow.timeIntervalSince(cachedEntry.cachedAt) < Self.accountHeadersTTL {
            accountHeaders = cachedEntry.headers
        } else {
            let resolvedHeaders = try await fetchAccountHeaders(url.absoluteString, media.proxy)
            if cacheGeneration == startGeneration {
                if accountHeadersCache.count >= Self.maxAccountHeadersCacheEntries {
                    accountHeadersCache.removeAll()
                }
                accountHeadersCache[headersKey] = CachedAccountHeaders(
                    headers: resolvedHeaders,
                    cachedAt: now()
                )
            }
            accountHeaders = resolvedHeaders
        }
        let headers = (media.customHeaders ?? [:]).merging(accountHeaders) { _, accountValue in accountValue }
        let headerData = headers.sorted { $0.key < $1.key }.map { "\($0.key):\($0.value)" }.joined(separator: "\n")
        let headerKey = SHA256.hash(data: Data(headerData.utf8)).map { String(format: "%02x", $0) }.joined()
        let key = route.key + "|" + headerKey
        let downloader: ImageDownloader
        if let existing = downloaders[key] {
            downloader = existing.2
        } else {
            downloader = ImageDownloader(name: key)
            let configuration = URLSessionConfiguration.ephemeral
            configuration.urlCredentialStorage = nil
            configuration.urlCache = nil
            configuration.httpCookieStorage = nil
            ProxySessionConfigurator().configure(configuration: configuration, connection: route.connection)
            downloader.sessionConfiguration = configuration
            downloaders[key] = (media.proxy, route.key, downloader)
        }
        let redirect = AnyRedirectHandler { _, _, request, completion in
            completion(MediaTransfer.redirectedRequest(request, origin: url, headerNames: Array(headers.keys)))
        }
        let modifier = AnyModifier { request in
            var request = request
            headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
            return request
        }
        return PreparedMediaImage(
            source: .network(ImageResource(downloadURL: url, cacheKey: media.cacheKey)),
            options: [.downloader(downloader), .requestModifier(modifier), .redirectHandler(redirect)],
            redirectHandler: redirect,
            downloader: downloader,
            requestModifier: modifier,
            key: key + "|" + media.cacheKey
        )
    }

    public func retrieve(_ media: any UiMedia, options: KingfisherOptionsInfo = []) async throws -> RetrieveImageResult {
        let prepared = try await prepare(media)
        return try await KingfisherManager.shared.retrieveImage(with: prepared.source, options: options + prepared.options)
    }
}

#if canImport(UIKit)
import UIKit
import ObjectiveC

@MainActor private var mediaLoadKey: UInt8 = 0

private final class MediaImageLoad {
    var task: Task<Void, Never>?
    var observation: AnyCancellable?
    deinit { task?.cancel() }
}

public extension UIImageView {
    func cancelMediaLoad() {
        objc_setAssociatedObject(self, &mediaLoadKey, nil, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        kf.cancelDownloadTask()
    }

    func setMedia(_ media: (any UiMedia)?, options: KingfisherOptionsInfo = [],
                  completion: (@MainActor @Sendable (Result<RetrieveImageResult, KingfisherError>) -> Void)? = nil) {
        cancelMediaLoad()
        if media == nil || !options.contains(where: { if case .keepCurrentImageWhileLoading = $0 { return true }; return false }) {
            image = nil
        }
        guard let media else { return }
        let load = MediaImageLoad()
        objc_setAssociatedObject(self, &mediaLoadKey, load, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        load.observation = ProxyNetwork.shared.changes.toPublisher()
            .receive(on: DispatchQueue.main)
            .sink { [weak self, weak load] _ in
                guard let self, let load else { return }
                load.task?.cancel()
                load.task = Task { @MainActor [weak self, weak load] in
                    guard let self, let load else { return }
                    do {
                        let prepared = try await ProxyMediaImages.shared.prepare(media)
                        guard !Task.isCancelled,
                              objc_getAssociatedObject(self, &mediaLoadKey) as? MediaImageLoad === load else { return }
                        self.kf.setImage(with: prepared.source, options: options + prepared.options, completionHandler: completion)
                    } catch {
                        guard !Task.isCancelled else { return }
                        completion?(.failure(.requestError(reason: .emptyRequest)))
                    }
                }
            }
    }
}
#endif
