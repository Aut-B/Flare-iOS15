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
    @State private var tmpBytes: UInt64 = 0
    /// 逐项/一键清理进行中（低频按钮，复用同一忙碌位）。
    @State private var isClearingGranular = false
    /// 上一次清理真实释放的字节数（页内显示，不只弹 toast）。
    @State private var lastFreedBytes: UInt64 = 0
    @State private var showClearAllAlert = false

    init() {
        let storagePresenter = StoragePresenter()
        self.storagePresenter = storagePresenter
        _presenter = StateObject(wrappedValue: KotlinPresenter(presenter: storagePresenter))
    }

    private func breakdownRow(
        _ title: String,
        _ bytes: UInt64,
        clear: (() -> Void)? = nil
    ) -> some View {
        HStack {
            Text(title)
            Spacer()
            Text(MediaCacheMaintenance.format(bytes))
                .foregroundStyle(.secondary)
            if let clear {
                Button("清理", action: clear)
                    .buttonStyle(.borderless)
                    .font(.caption)
                    .disabled(isClearingStorage)
            }
        }
    }

    /// 逐项清理：清完刷新分项并记录真实释放量（页内可见）。
    private func clearGranular(_ action: @escaping () async -> Void) {
        guard !isClearingStorage else { return }
        isClearingGranular = true
        let before = MediaCacheMaintenance.currentCacheSize()
        Task { @MainActor in
            await action()
            await refreshBreakdown()
            let after = MediaCacheMaintenance.currentCacheSize()
            lastFreedBytes = before > after ? before - after : 0
            Drops.show(.init(stringLiteral: "已释放 \(MediaCacheMaintenance.format(lastFreedBytes))"))
            isClearingGranular = false
        }
    }

    private func clearAllCaches() {
        guard !isClearingStorage else { return }
        isClearingGranular = true
        let before = MediaCacheMaintenance.currentCacheSize()
        Task { @MainActor in
            _ = await MediaCacheMaintenance.clearAllCaches()
            try? await storagePresenter.clearMediaCache()
            await refreshBreakdown()
            let after = MediaCacheMaintenance.currentCacheSize()
            lastFreedBytes = before > after ? before - after : 0
            Drops.show(.init(stringLiteral: "已释放 \(MediaCacheMaintenance.format(lastFreedBytes))"))
            isClearingGranular = false
        }
    }

    private func refreshBreakdown() async {
        let now = MediaCacheMaintenance.currentCacheSize()
        let breakdown = MediaCacheMaintenance.cacheBreakdown()
        cacheSizeBytes = now
        webDataBytes = breakdown.web
        imageCacheBytes = breakdown.image
        urlCacheBytes = breakdown.urlCache
        videoBytes = breakdown.video
        cookieCount = breakdown.cookieCount
        otherBytes = breakdown.other
        tmpBytes = MediaCacheMaintenance.temporaryFilesSize()
    }

    private var isClearingStorage: Bool {
        isClearingImageCache || isClearingDatabaseCache || isClearingGranular
    }

    var body: some View {
        ZStack {
            List {
                Section {
                    breakdownRow("网页数据", webDataBytes) {
                        clearGranular { await MediaCacheMaintenance.clearWebCaches() }
                    }
                    breakdownRow("图片缓存", imageCacheBytes) {
                        clearGranular { await MediaCacheMaintenance.clearKingfisherImageCache() }
                    }
                    breakdownRow("URLCache", urlCacheBytes) {
                        clearGranular { MediaCacheMaintenance.clearURLCacheOnly() }
                    }
                    breakdownRow("视频缓存", videoBytes) {
                        clearGranular { await MediaCacheMaintenance.clearVideoCacheOnly() }
                    }
                    breakdownRow("临时文件", tmpBytes) {
                        clearGranular { MediaCacheMaintenance.clearTemporaryFiles() }
                    }
                    HStack {
                        Text("Cookie（登录态，不清理）")
                        Spacer()
                        Text("\(cookieCount) 条")
                            .foregroundStyle(.secondary)
                    }
                    breakdownRow("其他缓存", otherBytes)
                    if lastFreedBytes > 0 {
                        HStack {
                            Text("上次清理释放")
                            Spacer()
                            Text(MediaCacheMaintenance.format(lastFreedBytes))
                                .foregroundStyle(.secondary)
                        }
                        .font(.caption)
                    }
                } header: {
                    Text("缓存明细（共 \(MediaCacheMaintenance.format(cacheSizeBytes))）")
                }
                Button {
                    guard !isClearingStorage else { return }
                    showClearAllAlert = true
                } label: {
                    Label {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("一键清理全部缓存")
                            if cacheSizeBytes > 0 {
                                Text("预计可回收 \(MediaCacheMaintenance.format(cacheSizeBytes))")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    } icon: {
                        Image(fontAwesome: .trash)
                    }
                }
                .alert("清理全部缓存", isPresented: $showClearAllAlert) {
                    Button("取消", role: .cancel) { showClearAllAlert = false }
                    Button("清理", role: .destructive) {
                        showClearAllAlert = false
                        clearAllCaches()
                    }
                } message: {
                    Text("只清可再生缓存（网页/图片/URLCache/视频/临时文件），不动 cookie 与登录态。")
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
                        isClearingDatabaseCache = true
                        Task { @MainActor in
                            defer { isClearingDatabaseCache = false }
                            do {
                                let reclaimed = try await storagePresenter.clearCacheSuspend()
                                if !reclaimed.boolValue {
                                    Drops.show(.init(stringLiteral: .init(localized: "storage_clear_database_cache_busy")))
                                }
                            } catch {
                                Drops.show(.init(stringLiteral: error.localizedDescription))
                            }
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
                .fileImporter(isPresented: $showFileImporter, allowedContentTypes: [.json, .data]) { result in
                    switch result {
                    case .success(let url):
                        guard url.startAccessingSecurityScopedResource() else {
                            Drops.show(.init(stringLiteral: .init(localized: "import_error")))
                            return
                        }
                        Task { @MainActor in
                            defer { url.stopAccessingSecurityScopedResource() }
                            do {
                                let data = try await readImportData(from: url)
                                // 严格校验：必须是合法 JSON（UTF-8 文本 + 可解析），否则明确提示，不静默失败、不崩。
                                guard let json = String(data: data, encoding: .utf8),
                                      (try? JSONSerialization.jsonObject(with: data)) != nil else {
                                    Drops.show(.init(stringLiteral: "不是有效的 Flare 导出文件（请选择 Flare 导出的 .json 文件）"))
                                    return
                                }
                                pendingImportJson = json
                                showImportConfirmation = true
                            } catch {
                                Drops.show(.init(stringLiteral: .init(localized: "import_error")))
                            }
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

/// 读取导入文件：若是 iCloud 未下载的占位文件，先触发下载并等待就绪（最多约 15s），
/// 避免读到空数据；读不到则抛错，由调用方转成「导入失败」提示。
/// 放宽 allowedContentTypes 到 [.json, .data] 后，public.data / 无后缀文件也能选中，
/// 但要经这里读到真实字节再校验是否为合法 JSON。
private func readImportData(from url: URL) async throws -> Data {
    let fm = FileManager.default
    if let values = try? url.resourceValues(forKeys: [.isUbiquitousItemKey, .ubiquitousItemDownloadingStatusKey]),
       values.isUbiquitousItem == true,
       values.ubiquitousItemDownloadingStatus != .current {
        try? fm.startDownloadingUbiquitousItem(at: url)
        for _ in 0..<60 {
            try? await Task.sleep(nanoseconds: 250_000_000)
            let status = try? url.resourceValues(forKeys: [.ubiquitousItemDownloadingStatusKey]).ubiquitousItemDownloadingStatus
            if status == .current { break }
        }
    }
    return try Data(contentsOf: url)
}
