import SwiftUI
import UIKit
import PDFKit
import Combine
import NavigationBackport
import os

/// 微信读书「纯 PDF 书」的原生按页阅读页。
///
/// 背景：这类书的章节接口返回的是**原始页**（PDF 字节或页图），不是可重排
/// 文本。以前「电子书里的 PDF 转换入口」思路是把它当 HTML 渲染，结果要么白屏、
/// 要么只剩重排文本；直接甩给官方网页阅读器在 6S 上又慢又卡。这里改成原生按页
/// 渲染：PDFKit 光栅当前页、或直接显示页图，一次只解当前页及相邻页，缓存有上限。
///
/// 6S 硬约束：
/// - 绝不整本载入：PDF 字节写临时文件 + `PDFDocument(url:)` 走 mmap，逐页 `thumbnail`；
///   只有 `pageCount` 是元数据，不触发整本光栅。
/// - 页图缓存 `NSCache` 只留 4 张、总量 48MB，离开时 `purge()`。
/// - 单张页图按屏幕像素降采样，避免 4K 扫描图原样解码吃内存。
struct WereadPDFReaderView: View {
    let book: WereadBook
    @ObservedObject private var store = WereadStore.shared
    /// 关闭整本（返回书架）。
    var onClose: () -> Void
    /// 切换为电子书（本书有可重排文本时）。
    var onSwitchToEbook: () -> Void
    /// 打开官方网页版阅读器（兜底）。
    var onOpenWeb: () -> Void

    @State private var chapters: [WereadChapter] = []
    @State private var index = 0
    @State private var renderer: WereadPDFPageRenderer?
    @State private var payloadKind: WereadPDFPayloadKind = .empty
    @State private var pageIndex = 0
    @State private var loading = true
    @State private var errorMessage: String?
    @State private var showChapters = false
    @State private var showNotes = false
    @State private var notes: [Int: [WereadBookmark]] = [:]
    @State private var loadToken = 0
    /// 章内页码恢复：进章时若与已存页码对得上才回跳（页数可能变，对不上就老实回章首）。
    @State private var savedPageInChapter = 0

    /// 本机进度键：bookId → {chapterUid, pageIndex, savedAt}。几十字节，UserDefaults 足够，
    /// 不占 6S 存储；与 EPUB 阅读页的本机进度（chapterUid+offset）互不冲突。
    private static let progressKey = "weread.pdfReader.progress"

    private var current: WereadChapter? {
        chapters.indices.contains(index) ? chapters[index] : nil
    }

    var body: some View {
        ZStack {
            Color(.systemBackground).ignoresSafeArea()
            content
            overlays
        }
        .safeAreaInset(edge: .top, spacing: 0) { topBar }
        .safeAreaInset(edge: .bottom, spacing: 0) { bottomBar }
        .statusBar(hidden: true)
        .task { await initialLoad() }
        .onDisappear {
            // 退出 PDF 阅读页兜底落一次（翻页时已实时落，这里防最后几页没触发）。
            saveLocalProgress()
        }
        .sheet(isPresented: $showChapters) { chapterSheet }
        .sheet(isPresented: $showNotes) { notesSheet }
    }

    // MARK: - 内容

    @ViewBuilder
    private var content: some View {
        if let renderer, renderer.pageCount > 0 {
            pager(renderer)
        } else if loading {
            VStack(spacing: 12) {
                ProgressView()
                Text("正在打开《\(book.title)》…")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        } else if payloadKind == .textHTML {
            textModeHint
        } else if let errorMessage {
            errorView(errorMessage)
        } else {
            textModeHint
        }
    }

    private func pager(_ renderer: WereadPDFPageRenderer) -> some View {
        TabView(selection: $pageIndex) {
            ForEach(Array(0..<renderer.pageCount), id: \.self) { i in
                WereadPDFPageCell(
                    index: i,
                    renderer: renderer,
                    cookie: store.cookie
                )
                .tag(i)
            }
        }
        .onChange(of: pageIndex) { _ in
            saveLocalProgress()
        }
        .tabViewStyle(.page(indexDisplayMode: .never))
        .overlay(alignment: .bottom) {
            pageIndicator(renderer)
                .padding(.bottom, 8)
        }
    }

    private func pageIndicator(_ renderer: WereadPDFPageRenderer) -> some View {
        Text("第 \(pageIndex + 1) / \(renderer.pageCount) 页")
            .font(.system(size: 12, weight: .medium))
            .foregroundStyle(.secondary)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(.ultraThinMaterial, in: Capsule())
    }

    private var textModeHint: some View {
        VStack(spacing: 16) {
            Image(systemName: "doc.richtext")
                .font(.system(size: 40))
                .foregroundStyle(.secondary)
            Text("本书可重排为电子书阅读")
                .font(.headline)
            Text("这是排版文本，用电子书模式体验更好、更省内存。")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            Button {
                onSwitchToEbook()
            } label: {
                Label("切换为电子书", systemImage: "text.book.closed")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .padding(.horizontal, 40)
        }
        .padding()
    }

    private func errorView(_ message: String) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "exclamationmark.triangle")
                .font(.system(size: 34))
                .foregroundStyle(.orange)
            Text(message)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            HStack(spacing: 12) {
                Button("重试") { Task { await reloadCurrent() } }
                    .buttonStyle(.bordered)
                Button("网页版阅读") { onOpenWeb() }
                    .buttonStyle(.borderedProminent)
            }
        }
        .padding()
    }

    @ViewBuilder
    private var overlays: some View {
        EmptyView()
    }

    // MARK: - 顶栏 / 底栏

    private var topBar: some View {
        HStack(spacing: 10) {
            Button { onClose() } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 36, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("返回书架")

            VStack(alignment: .leading, spacing: 1) {
                Text(book.title)
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Text("PDF · \(current?.title ?? "正在打开…")")
                    .font(.system(size: 14, weight: .semibold))
                    .lineLimit(1)
            }

            Spacer(minLength: 4)

            // 官方 PDF 阅读页就有「切换为电子书」，这里有可重排文本时保留同一入口。
            Button { onSwitchToEbook() } label: {
                Image(systemName: "text.book.closed")
                    .font(.system(size: 15, weight: .semibold))
                    .frame(width: 36, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("切换为电子书")

            Button { showChapters = true } label: {
                Image(systemName: "list.bullet")
                    .font(.system(size: 15, weight: .semibold))
                    .frame(width: 36, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("目录")

            Menu {
                Button { Task { await reloadCurrent() } } label: {
                    Label("重新加载本页", systemImage: "arrow.clockwise")
                }
                Button { showNotes = true } label: {
                    Label("笔记（\(noteCount)）", systemImage: "text.quote")
                }
                Button { onOpenWeb() } label: {
                    Label("网页版阅读器", systemImage: "safari")
                }
            } label: {
                Image(systemName: "ellipsis.circle")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 36, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .background(.ultraThinMaterial)
    }

    private var bottomBar: some View {
        HStack {
            Button {
                Task { await open(index - 1) }
            } label: {
                Image(systemName: "chevron.left.circle.fill")
                    .font(.system(size: 30))
                    .foregroundStyle(index > 0 ? Color.accentColor : Color.secondary.opacity(0.4))
            }
            .disabled(index <= 0)
            Spacer()
            if let renderer, renderer.pageCount > 0 {
                Text("\(index + 1) / \(chapters.count)")
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(.secondary)
            }
            Spacer()
            Button {
                Task { await open(index + 1) }
            } label: {
                Image(systemName: "chevron.right.circle.fill")
                    .font(.system(size: 30))
                    .foregroundStyle(index < chapters.count - 1 ? Color.accentColor : Color.secondary.opacity(0.4))
            }
            .disabled(index >= chapters.count - 1)
        }
        .padding(.horizontal, 24)
        .padding(.vertical, 6)
        .background(.ultraThinMaterial)
    }

    private var noteCount: Int {
        notes.values.reduce(0) { $0 + $1.count }
    }

    // MARK: - 目录 / 笔记

    private var chapterSheet: some View {
        NBNavigationStack {
            List {
                ForEach(chapters.indices, id: \.self) { offset in
                    let chapter = chapters[offset]
                    Button {
                        showChapters = false
                        Task { await open(offset) }
                    } label: {
                        HStack {
                            Text(chapter.title).lineLimit(2)
                            Spacer()
                            if offset == index {
                                Image(systemName: "checkmark").foregroundStyle(.tint)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }
            }
            .navigationTitle("目录")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private var notesSheet: some View {
        NBNavigationStack {
            List {
                if notes.isEmpty {
                    Text("这本书还没有笔记").foregroundStyle(.secondary)
                } else {
                    ForEach(notes.keys.sorted(), id: \.self) { uid in
                        Section(titleForChapter(uid)) {
                            ForEach(notes[uid] ?? []) { note in
                                VStack(alignment: .leading, spacing: 4) {
                                    if !note.markText.isEmpty {
                                        Text(note.markText).font(.callout)
                                    }
                                    if !note.note.isEmpty {
                                        Text(note.note).font(.footnote).foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("笔记")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func titleForChapter(_ uid: Int) -> String {
        chapters.first(where: { $0.uid == uid })?.title ?? "第 \(uid) 章"
    }

    // MARK: - 加载

    @MainActor
    private func initialLoad() async {
        let token = nextToken()
        loading = true
        errorMessage = nil
        do {
            let list = try await store.chapters(for: book.id)
            guard token == loadToken else { return }
            guard !list.isEmpty else {
                loading = false
                errorMessage = WereadError.empty.localizedDescription
                return
            }
            chapters = list

            var start = 0
            if let progress = await store.progress(for: book.id),
               let position = list.firstIndex(where: { $0.uid == progress.chapterUid }) {
                start = position
            }
            // 本机 PDF 进度优先于云端（云端只精确到章，本机精确到页）：
            // 同一章且本机更新就用本机页码，否则仍按云端章定位。
            if let saved = Self.loadLocalProgress(bookId: book.id),
               let position = list.firstIndex(where: { $0.uid == saved.chapterUid }) {
                start = position
                savedPageInChapter = saved.pageIndex
            }
            await loadChapter(at: start, token: token)
            Task { await loadNotes(token: token) }
        } catch {
            guard token == loadToken else { return }
            loading = false
            errorMessage = error.localizedDescription
        }
    }

    @MainActor
    private func open(_ position: Int) async {
        guard chapters.indices.contains(position), position != index || renderer == nil else { return }
        let token = nextToken()
        await loadChapter(at: position, token: token)
    }

    // MARK: - 本机进度（章内页码）

    /// 翻页/进章/离开时落本机：几十字节，UserDefaults 原子写，6S 无压力。
    private func saveLocalProgress() {
        guard let chapter = current, renderer != nil else { return }
        let defaults = UserDefaults.standard
        var all = defaults.dictionary(forKey: Self.progressKey) as? [String: [String: Any]] ?? [:]
        all[book.id] = [
            "chapterUid": chapter.uid,
            "pageIndex": pageIndex,
            "savedAt": Date().timeIntervalSince1970
        ]
        defaults.set(all, forKey: Self.progressKey)
    }

    /// 进书时取上次本机进度；跨书不串。
    private static func loadLocalProgress(bookId: String) -> (chapterUid: Int, pageIndex: Int)? {
        let defaults = UserDefaults.standard
        guard let all = defaults.dictionary(forKey: progressKey) as? [String: [String: Any]],
              let entry = all[bookId],
              let chapterUid = entry["chapterUid"] as? Int,
              let pageIndex = entry["pageIndex"] as? Int else { return nil }
        return (chapterUid, pageIndex)
    }

    @MainActor
    private func reloadCurrent() async {
        let token = nextToken()
        await loadChapter(at: index, token: token)
    }

    @MainActor
    private func loadChapter(at position: Int, token: Int) async {
        guard chapters.indices.contains(position) else { return }
        let chapter = chapters[position]
        loading = true
        errorMessage = nil
        // 章内恢复：只有「刚进书时的初始章」才回跳到上次页码；
        // 用户主动翻章回 0。页数对不上（文档分页可能变）就老实回章首。
        if position == index, savedPageInChapter > 0 {
            pageIndex = savedPageInChapter
            savedPageInChapter = 0
        } else {
            pageIndex = 0
        }
        do {
            let payload = try await store.pdfChapterPayload(bookId: book.id, chapterUid: chapter.uid)
            guard token == loadToken else { return }
            index = position
            payloadKind = payload.kind
            WereadService.screenDiag(
                "PDF打开 book=\(book.id) chapter=\(chapter.uid) kind=\(payload.kind.rawValue) pages=\(payload.pages.count) diag=\(payload.diag)"
            )
            switch payload.kind {
            case .pdfDocument, .pages:
                renderer?.purge()
                renderer = WereadPDFPageRenderer(payload: payload)
                // 页数可能因文档分页变化：已存页码超出当前页数就老实回章首。
                if pageIndex >= max(renderer?.pageCount ?? 1, 1) {
                    pageIndex = 0
                }
                loading = false
                if let renderer, renderer.pageCount == 0 {
                    errorMessage = "这一页没有可渲染的内容"
                    loading = false
                }
            case .textHTML:
                renderer?.purge()
                renderer = nil
                loading = false
            case .empty:
                renderer?.purge()
                renderer = nil
                loading = false
                errorMessage = WereadError.empty.localizedDescription
            }
        } catch {
            guard token == loadToken else { return }
            loading = false
            errorMessage = error.localizedDescription
        }
    }

    @MainActor
    private func loadNotes(token: Int) async {
        guard let list = try? await store.bookmarks(for: book.id) else { return }
        guard token == loadToken else { return }
        var grouped: [Int: [WereadBookmark]] = [:]
        for bookmark in list {
            grouped[bookmark.chapterUid, default: []].append(bookmark)
        }
        notes = grouped
    }

    @MainActor
    private func nextToken() -> Int {
        loadToken += 1
        return loadToken
    }
}

// MARK: - 单页渲染

/// 一页的显示单元：按需异步取图，`onDisappear` 释放本视图持有的解码图，
/// 真正的上限由 `WereadPDFPageRenderer` 的 `NSCache` 兜住。
private struct WereadPDFPageCell: View {
    let index: Int
    @ObservedObject var renderer: WereadPDFPageRenderer
    let cookie: String

    @State private var image: UIImage?
    @State private var failed = false

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color(.systemBackground)
                if let image {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFit()
                        .frame(width: geo.size.width, height: geo.size.height)
                } else if failed {
                    VStack(spacing: 8) {
                        Image(systemName: "photo").font(.system(size: 28)).foregroundStyle(.secondary)
                        Text("这一页加载失败").font(.footnote).foregroundStyle(.secondary)
                    }
                } else {
                    ProgressView()
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .task(id: index) {
                failed = false
                image = nil
                let target = max(geo.size.width, 320)
                image = await renderer.image(for: index, targetWidth: target, cookie: cookie)
                failed = image == nil
            }
            .onDisappear { image = nil }
        }
    }
}

// MARK: - 页渲染器 / 缓存

/// 负责把「PDF 文档」或「页图数组」按页光栅成 `UIImage`，并做有上限的缓存。
///
/// - PDF 走临时文件 + `PDFDocument(url:)`（mmap），只有 `pageCount` 是便宜的元数据；
///   每页用 `PDFPage.thumbnail(of:for:)` 只光栅当前请求的一页。
/// - 页图按屏幕像素降采样后再入缓存，避免原图撑爆 6S。
/// - `NSCache` 上限 4 张 / 48MB，`purge()` 在切章、离开时清空。
@MainActor
final class WereadPDFPageRenderer: ObservableObject {
    // 本类无 @Published，ObservableObject 合成不出 objectWillChange，显式提供以满足协议
    // （视图用 @ObservedObject 观察它，实际刷新由翻页状态驱动）。
    let objectWillChange = ObservableObjectPublisher()
    private let payload: WereadPDFPayload
    private var document: PDFDocument?
    /// deinit（非隔离）里要删临时文件，用 nonisolated(unsafe) 让析构可读。
    private nonisolated(unsafe) var tempURL: URL?
    private let cache = NSCache<NSNumber, UIImage>()

    let pageCount: Int

    init(payload: WereadPDFPayload) {
        self.payload = payload
        cache.countLimit = 4
        cache.totalCostLimit = 48 * 1024 * 1024
        switch payload.kind {
        case .pdfDocument:
            var doc: PDFDocument?
            if let data = payload.pdfData {
                let url = FileManager.default.temporaryDirectory
                    .appendingPathComponent("weread-pdf-\(UUID().uuidString).pdf")
                do {
                    try data.write(to: url, options: .atomic)
                    tempURL = url
                    doc = PDFDocument(url: url)
                } catch {
                    doc = PDFDocument(data: data)
                }
            }
            document = doc
            pageCount = doc?.pageCount ?? 0
        case .pages:
            pageCount = payload.pages.count
        default:
            pageCount = 0
        }
    }

    deinit {
        if let url = tempURL {
            try? FileManager.default.removeItem(at: url)
        }
    }

    func purge() {
        cache.removeAllObjects()
    }

    func image(for index: Int, targetWidth: CGFloat, cookie: String) async -> UIImage? {
        let key = NSNumber(value: index)
        if let cached = cache.object(forKey: key) { return cached }
        guard index >= 0, index < pageCount else { return nil }

        let scale = min(UIScreen.main.scale, 2)
        let targetPixels = max(targetWidth, 320) * scale

        var decoded: UIImage?
        switch payload.kind {
        case .pdfDocument:
            if let page = document?.page(at: index) {
                let bounds = page.bounds(for: .mediaBox)
                guard bounds.width > 0, bounds.height > 0 else { break }
                let width = targetPixels
                let height = width * bounds.height / bounds.width
                decoded = page.thumbnail(of: CGSize(width: width, height: height), for: .mediaBox)
            }
        case .pages:
            guard payload.pages.indices.contains(index) else { break }
            let page = payload.pages[index]
            if let data = page.data {
                decoded = Self.downscaled(data: data, maxPixel: targetPixels)
            } else if let urlString = page.url, let url = URL(string: urlString) {
                if let data = await Self.download(url: url, cookie: cookie) {
                    decoded = Self.downscaled(data: data, maxPixel: targetPixels)
                }
            }
        default:
            break
        }

        if let decoded {
            cache.setObject(decoded, forKey: key, cost: Self.cost(decoded))
        }
        return decoded
    }

    // MARK: helpers

    private static func cost(_ image: UIImage) -> Int {
        let pixels = Int(image.size.width * image.size.height * image.scale * image.scale)
        return max(pixels * 4, 1)
    }

    /// 按最大边降采样，把扫描大图压到屏幕级像素，避免整张 4K 图解码常驻。
    private static func downscaled(data: Data, maxPixel: CGFloat) -> UIImage? {
        guard let source = UIImage(data: data) else { return nil }
        let w = source.size.width, h = source.size.height
        guard w > 0, h > 0 else { return source }
        let longest = max(w, h)
        guard longest > maxPixel else { return source }
        let ratio = maxPixel / longest
        let newSize = CGSize(width: floor(w * ratio), height: floor(h * ratio))
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: newSize, format: format)
        return renderer.image { _ in
            source.draw(in: CGRect(origin: .zero, size: newSize))
        }
    }

    private static func download(url: URL, cookie: String) async -> Data? {
        var request = URLRequest(url: url)
        request.timeoutInterval = 20
        if !cookie.isEmpty {
            request.setValue(cookie, forHTTPHeaderField: "Cookie")
        }
        request.setValue(
            "Mozilla/5.0 (iPhone; CPU iPhone OS 15_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148",
            forHTTPHeaderField: "User-Agent"
        )
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            if let http = response as? HTTPURLResponse, http.statusCode >= 400 { return nil }
            return data
        } catch {
            return nil
        }
    }
}

// MARK: - 坐标映射

/// 屏幕坐标 ↔ PDF 页坐标 的映射工具。
///
/// 微信读书 PDF 页没有文本层时（纯扫描件）只能按坐标框定位划线；有文本层时
/// 可先用 PDFKit 的选择结果拿到精确矩形，再映射到屏幕。两种都归一到「页内归一化
/// 坐标（0~1，左上原点）」，这样与具体缩放/设备像素无关，可持久化、可同步。
enum WereadPDFGeometry {
    /// 把页内归一化坐标（0~1，左上原点）映射到给定显示矩形内的屏幕点。
    static func screenPoint(normalized: CGPoint, in displayRect: CGRect) -> CGPoint {
        CGPoint(
            x: displayRect.minX + normalized.x * displayRect.width,
            y: displayRect.minY + normalized.y * displayRect.height
        )
    }

    /// 把屏幕点映射回页内归一化坐标（0~1，左上原点）。越界会被夹到 0~1。
    static func normalizedPoint(screen: CGPoint, in displayRect: CGRect) -> CGPoint {
        guard displayRect.width > 0, displayRect.height > 0 else { return .zero }
        let x = (screen.x - displayRect.minX) / displayRect.width
        let y = (screen.y - displayRect.minY) / displayRect.height
        return CGPoint(x: min(max(x, 0), 1), y: min(max(y, 0), 1))
    }

    /// 把页内归一化矩形转成显示矩形内的屏幕矩形（用于画高亮）。
    static func screenRect(normalized: CGRect, in displayRect: CGRect) -> CGRect {
        CGRect(
            x: displayRect.minX + normalized.minX * displayRect.width,
            y: displayRect.minY + normalized.minY * displayRect.height,
            width: normalized.width * displayRect.width,
            height: normalized.height * displayRect.height
        )
    }

    /// PDFKit 页坐标（points，左下原点）→ 页内归一化（0~1，左上原点）。
    static func normalizedRect(pdfRect: CGRect, pageBounds: CGRect) -> CGRect {
        guard pageBounds.width > 0, pageBounds.height > 0 else { return .zero }
        let x = (pdfRect.minX - pageBounds.minX) / pageBounds.width
        // PDF 原点在左下，翻转 Y。
        let y = 1 - (pdfRect.maxY - pageBounds.minY) / pageBounds.height
        return CGRect(
            x: min(max(x, 0), 1),
            y: min(max(y, 0), 1),
            width: min(max(pdfRect.width / pageBounds.width, 0), 1),
            height: min(max(pdfRect.height / pageBounds.height, 0), 1)
        )
    }
}
