import SwiftUI
@preconcurrency import KotlinSharedUI
import Kingfisher
import UniformTypeIdentifiers
import GSPlayer
import VideoPlayer
import Drops
import WebKit
import FlareAppleCore
import NavigationBackport

struct StorageScreen: View {
    private let storagePresenter: StoragePresenter
    @StateObject private var presenter: KotlinPresenter<StorageState>
    @StateObject private var exportPresenter = KotlinPresenter(presenter: ExportDataPresenter())
    @State private var showDatabaseClearAlert = false
    @State private var showImageClearAlert = false
    @State private var showFileExporter = false
    @State private var showFileImporter = false
    @State private var showImportConfirmation = false
    @State private var pendingImportJson: String?
    @State private var jsonFile: JSONFile?
    @State private var isClearingImageCache = false
    @State private var isClearingDatabaseCache = false
    @State private var cacheSizeBytes: UInt64 = 0
    @State private var webDataBytes: UInt64 = 0
    @State private var imageCacheBytes: UInt64 = 0
    @State private var otherBytes: UInt64 = 0
    @State private var urlCacheBytes: UInt64 = 0
    @State private var videoBytes: UInt64 = 0
    @State private var cookieCount: Int = 0

    init() {
        let storagePresenter = StoragePresenter()
        self.storagePresenter = storagePresenter
        _presenter = StateObject(wrappedValue: KotlinPresenter(presenter: storagePresenter))
    }

    private func breakdownRow(_ title: String, _ bytes: UInt64) -> some View {
        HStack {
            Text(title)
            Spacer()
            Text(MediaCacheMaintenance.format(bytes))
                .foregroundStyle(.secondary)
        }
    }

    private var isClearingStorage: Bool {
        isClearingImageCache || isClearingDatabaseCache
    }

    var body: some View {
        ZStack {
            List {
                Section {
                    breakdownRow("网页数据", webDataBytes)
                    breakdownRow("图片缓存", imageCacheBytes)
                    breakdownRow("URLCache", urlCacheBytes)
                    breakdownRow("视频缓存", videoBytes)
                    HStack {
                        Text("Cookie（登录态，不清理）")
                        Spacer()
                        Text("\(cookieCount) 条")
                            .foregroundStyle(.secondary)
                    }
                    breakdownRow("其他缓存", otherBytes)
                } header: {
                    Text("缓存明细（共 \(MediaCacheMaintenance.format(cacheSizeBytes))）")
                }
                Button(role: .destructive) {
                    guard !isClearingStorage else { return }
                    showImageClearAlert = true
                } label: {
                    Label {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("storage_clear_image_cache")
                            if cacheSizeBytes > 0 {
                                Text("当前缓存 \(MediaCacheMaintenance.format(cacheSizeBytes))")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    } icon: {
                        Image(fontAwesome: .image)
                    }
                }
                .alert("storage_clear_image_cache_confirm", isPresented: $showImageClearAlert) {
                    Button("Cancel", role: .cancel) {
                        showImageClearAlert = false
                    }
                    Button("Ok", role: .destructive) {
                        guard !isClearingStorage else { return }
                        showImageClearAlert = false
                        isClearingImageCache = true
                        KingfisherManager.shared.cache.clearMemoryCache()
                        try? VideoCacheManager.cleanAllCache()
                        VideoPlayer.cleanAllCache()
                        let types: Set<String> = [
                            WKWebsiteDataTypeMemoryCache,
                            WKWebsiteDataTypeDiskCache
                        ]

                        WKWebsiteDataStore.default().removeData(
                            ofTypes: types,
                            modifiedSince: .distantPast
                        ) {
                        }
                        let freedBefore = cacheSizeBytes
                        Task { @MainActor in
                            // 清 WKWebView 网站数据缓存（保留 cookie / localStorage 登录态）。
                            await MediaCacheMaintenance.clearWebCaches()
                            KingfisherManager.shared.cache.clearMemoryCache()
                            URLCache.shared.removeAllCachedResponses()
                            KingfisherManager.shared.cache.clearDiskCache {
                                Task { @MainActor in
                                    try? await storagePresenter.clearMediaCache()
                                    let now = MediaCacheMaintenance.currentCacheSize()
                                    let breakdown = MediaCacheMaintenance.cacheBreakdown()
                                    cacheSizeBytes = now
                                    webDataBytes = breakdown.web
                                    imageCacheBytes = breakdown.image
                                    urlCacheBytes = breakdown.urlCache
                                    videoBytes = breakdown.video
                                    cookieCount = breakdown.cookieCount
                                    otherBytes = breakdown.other
                                    let freed = freedBefore > now ? freedBefore - now : 0
                                    Drops.show(.init(stringLiteral: "已释放 \(MediaCacheMaintenance.format(freed))"))
                                    isClearingImageCache = false
                                }
                            }
                        }
                    }
                }
                
                
                Button(role: .destructive) {
                    guard !isClearingStorage else { return }
                    showDatabaseClearAlert = true
                } label: {
                    Label {
                        Text("storage_clear_database_cache\(presenter.state.userCount) \(presenter.state.statusCount)")
                    } icon: {
                        Image(fontAwesome: .database)
                    }
                }
                .alert("storage_clear_database_cache_confirm", isPresented: $showDatabaseClearAlert) {
                    Button("Cancel", role: .cancel) {
                        showDatabaseClearAlert = false
                    }
                    Button("Ok", role: .destructive) {
                        guard !isClearingStorage else { return }
                        showDatabaseClearAlert = false
                        Task { @MainActor in
                            isClearingDatabaseCache = true
                            defer {
                                isClearingDatabaseCache = false
                            }
                            try? await storagePresenter.clearCacheSuspend()
                        }
                    }
                }
                
                NBNavigationLink(value: Route.appLog) {
                    Label {
                        Text("app_log")
                    } icon: {
                        Image(fontAwesome: .envelope)
                    }
                }
                
                Button {
                    guard !isClearingStorage else { return }
                    Task {
                        do {
                            let json = try await exportPresenter.state.export()
                            self.jsonFile = JSONFile(text: json)
                            self.showFileExporter = true
                        } catch {
                            Drops.show(.init(stringLiteral: .init(localized: "export_error")))
                        }
                    }
                } label: {
                    Label {
                        Text("settings_storage_export_data")
                        Text("settings_storage_export_data_desc")
                    } icon: {
                        Image(fontAwesome: .fileExport)
                    }
                }
                .fileExporter(isPresented: $showFileExporter, document: jsonFile, contentType: .json, defaultFilename: "flare_data_export") { result in
                    switch result {
                    case .success:
                        Drops.show(.init(stringLiteral: .init(localized: "save_completed")))
                    case .failure:
                        Drops.show(.init(stringLiteral: .init(localized: "save_error")))
                    }
                }
                
                Button {
                    guard !isClearingStorage else { return }
                    showFileImporter = true
                } label: {
                    Label {
                        Text("settings_storage_import_data")
                        Text("settings_storage_import_data_desc")
                    } icon: {
                        Image(fontAwesome: .fileImport)
                    }
                }
                .fileImporter(isPresented: $showFileImporter, allowedContentTypes: [.json]) { result in
                    switch result {
                    case .success(let url):
                        guard url.startAccessingSecurityScopedResource() else { return }
                        defer { url.stopAccessingSecurityScopedResource() }
                        
                        do {
                            let data = try Data(contentsOf: url)
                            if let json = String(data: data, encoding: .utf8) {
                                pendingImportJson = json
                                showImportConfirmation = true
                            }
                        } catch {
                            Drops.show(.init(stringLiteral: .init(localized: "import_error")))
                        }
                    case .failure:
                        Drops.show(.init(stringLiteral: .init(localized: "import_error")))
                    }
                }
                .alert("import_confirmation_title", isPresented: $showImportConfirmation) {
                    Button("Cancel", role: .cancel) {
                        showImportConfirmation = false
                        pendingImportJson = nil
                    }
                    Button("Ok") {
                        if let json = pendingImportJson {
                            let importPresenter = ImportDataPresenter(jsonContent: json)
                            Task {
                                do {
                                    try await importPresenter.models.value.import()
                                    Drops.show(.init(stringLiteral: .init(localized: "import_completed")))
                                } catch {
                                    Drops.show(.init(stringLiteral: .init(localized: "import_error")))
                                }
                            }
                        }
                        showImportConfirmation = false
                        pendingImportJson = nil
                    }
                } message: {
                    Text("import_confirmation_message")
                }
            }
            .disabled(isClearingStorage)
            .task {
                cacheSizeBytes = MediaCacheMaintenance.currentCacheSize()
                let b = MediaCacheMaintenance.cacheBreakdown()
                webDataBytes = b.web
                imageCacheBytes = b.image
                urlCacheBytes = b.urlCache
                videoBytes = b.video
                cookieCount = b.cookieCount
                otherBytes = b.other
            }
            if isClearingStorage {
                Color.black.opacity(0.2)
                    .ignoresSafeArea()
                ProgressView()
                    .controlSize(.large)
            }
        }
        .navigationTitle("storage_title")
    }
}

struct JSONFile: FileDocument {
    static let readableContentTypes = [UTType.json]
    var text = ""

    init(text: String = "") {
        self.text = text
    }

    init(configuration: ReadConfiguration) throws {
        if let data = configuration.file.regularFileContents {
            text = String(decoding: data, as: UTF8.self)
        }
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        let data = Data(text.utf8)
        return FileWrapper(regularFileWithContents: data)
    }
}
