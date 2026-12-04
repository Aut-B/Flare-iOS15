import SwiftUI
import WebKit

/// 微信读书书架（原生）。
///
/// 书单来自 `shelf/sync`（`books` + `bookProgress`），分组来自 `archive[]`
/// （每项 `{name, bookIds}`，真机实测顶层没有 `bookGroups`）。点书直接全屏进原生
/// 阅读器 —— 不再「先进线上书架、再点一次」。
///
/// 书架主体按**组卡片**呈现（对齐官方 App）：3 列、每卡一组，卡内是组内 2~4 本
/// 封面拼贴（单本组只显示一张），卡下是组名（超长省略）。点组卡进组内书列表，
/// 点书开书。
struct WereadShelfView: View {
    @ObservedObject private var store = WereadStore.shared
    @State private var showLogin = false
    @State private var nativeTarget: WereadNativeTarget?
    /// 顶部搜索栏输入。纯本地按书名/作者过滤，不额外发请求（6S 友好）。
    @State private var searchText = ""
    /// 顶部排序 tab：默认 / 更新 / 进度 / 推荐值 / 书名 / 分类。
    @State private var shelfSort: WereadShelfSort = .recent
    /// 当前点开的组（nil = 组卡片总览，非 nil = 组内书列表）。
    @State private var drilldownID: String?
    /// 「书城」网页入口。
    @State private var showStore = false

    /// 3 列等分：组卡片、组内书格、搜索结果都用它。
    /// 固定 3 列让宽封面各占一格、碰不到邻格；6S 上比 adaptive 更稳。
    private let groupColumns = [
        GridItem(.flexible(), spacing: 10, alignment: .top),
        GridItem(.flexible(), spacing: 10, alignment: .top),
        GridItem(.flexible(), spacing: 10, alignment: .top)
    ]

    var body: some View {
        Group {
            if store.isLoggedIn {
                shelf
            } else {
                loginPrompt
            }
        }
        .navigationTitle("微信读书")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $searchText, prompt: "搜索书名/作者")
        .toolbar {
            // iOS 15 的 ToolbarContentBuilder 没有 buildIf，不能在 .toolbar 里写 if，
            // 所以条件放在 ToolbarItem 的 ViewBuilder 里面。
            ToolbarItem(placement: .navigationBarTrailing) {
                if store.isLoggedIn {
                    Menu {
                        Button {
                            Task { await store.refreshShelf() }
                        } label: {
                            Label("刷新书架", systemImage: "arrow.clockwise")
                        }
                        Button {
                            // 手动同步是用户的明确意图，安全模式也放行一次。
                            LaunchGuard.allowThisRun()
                            store.syncWebShelf()
                        } label: {
                            Label("重新同步线上书架", systemImage: "arrow.triangle.2.circlepath")
                        }
                        Button {
                            store.clearReaderLinks()
                        } label: {
                            Label("清除阅读器地址缓存", systemImage: "trash.slash")
                        }
                        Button(role: .destructive) {
                            store.logout()
                        } label: {
                            Label("退出登录", systemImage: "rectangle.portrait.and.arrow.right")
                        }
                    } label: {
                        Image(systemName: "person.crop.circle")
                    }
                }
            }
        }
        .sheet(isPresented: $showLogin) {
            WereadLoginView { _ in
                Task { await store.refreshShelf() }
            }
        }
        .sheet(isPresented: $showStore) {
            storeSheet
        }
        .fullScreenCover(item: $nativeTarget) { item in
            // `.id` 必须跟着书走：fullScreenCover 会复用上一次的视图实例，
            // 不加 id 时换书打开会沿用上一本的 @State（标题、章节、正文），
            // 看起来就像「点了 A 显示 B」。
            WereadNativeReaderView(target: item)
                .id(item.id)
        }
        .task {
            guard store.isLoggedIn else { return }
            if store.books.isEmpty {
                await store.refreshShelf()
            }
        }
    }

    // MARK: - 排序与分组
    //
    // 具体规则在 WereadShelfSections 里（纯数据变换，有单元测试盯着）。

    /// 搜索命中结果（纯内存过滤；书已在 store.books，不新增网络/解码）。
    private var searchResults: [WereadBook] {
        let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !q.isEmpty else { return [] }
        return WereadShelfSections.sorted(store.books, by: shelfSort).filter {
            $0.title.localizedCaseInsensitiveContains(q) ||
                $0.author.localizedCaseInsensitiveContains(q)
        }
    }

    private var shelfSections: [WereadShelfSection] {
        WereadShelfSections.make(store.books, sort: shelfSort)
    }

    /// 当前下钻的组（按 id 现算，刷新后自动跟上最新的书；组没了就回总览）。
    private var drilldownSection: WereadShelfSection? {
        guard let id = drilldownID else { return nil }
        return shelfSections.first { $0.id == id }
    }

    // MARK: - 书架

    private var shelf: some View {
        ScrollView {
            if store.isLoading, store.books.isEmpty {
                ProgressView()
                    .frame(maxWidth: .infinity)
                    .padding(.top, 80)
            } else if let message = store.shelfFailureMessage, store.books.isEmpty {
                // 暂时失败（网络/超时）：保留登录态，只给重试，不弹「重新登录」，
                // 也绝不白屏 —— 这是用户「第二次进去什么都没有」的那条路径。
                VStack(spacing: 14) {
                    Image(systemName: "wifi.exclamationmark")
                        .font(.system(size: 30))
                        .foregroundStyle(.secondary)
                    Text(message)
                        .font(.footnote)
                        .multilineTextAlignment(.center)
                        .foregroundStyle(.secondary)
                    HStack(spacing: 12) {
                        Button("重试") {
                            // force 复用进页的有界重试（最多 3 次、0.6s 退避），
                            // 不新增另一条无限重试路径。
                            Task { await store.recoverSessionOnEntry(force: true) }
                        }
                        .buttonStyle(.borderedProminent)
                        // 登录态已失效（-2012 续期也救不回）时，重试只会一直失败；
                        // 给一个明确的重新登录出口，别让用户卡在「重试没用」。
                        Button("重新登录") { showLogin = true }
                            .buttonStyle(.bordered)
                    }
                }
                .padding(32)
            } else if store.books.isEmpty, store.shelfSyncedEmpty {
                // 同步成功但账号确实没有书：给空态，不冒充网络失败。
                VStack(spacing: 14) {
                    Image(systemName: "books.vertical")
                        .font(.system(size: 30))
                        .foregroundStyle(.secondary)
                    Text("书架里还没有书。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button("重试") {
                        Task { await store.recoverSessionOnEntry(force: true) }
                    }
                    .buttonStyle(.borderedProminent)
                }
                .padding(32)
            } else if let message = store.errorMessage, store.books.isEmpty {
                VStack(spacing: 14) {
                    Image(systemName: "exclamationmark.circle")
                        .font(.system(size: 30))
                        .foregroundStyle(.secondary)
                    Text(message)
                        .font(.footnote)
                        .multilineTextAlignment(.center)
                        .foregroundStyle(.secondary)
                    Button("重新登录") { showLogin = true }
                        .buttonStyle(.borderedProminent)
                }
                .padding(32)
            } else if store.books.isEmpty {
                // 兜底：书架空、又没有任何明确状态时也不许无限转圈。
                // 给可操作出口：重试 + 重新登录。
                VStack(spacing: 14) {
                    Image(systemName: "book.closed")
                        .font(.system(size: 30))
                        .foregroundStyle(.secondary)
                    Text("书架暂时没有内容。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    HStack(spacing: 12) {
                        Button("重试") {
                            Task { await store.recoverSessionOnEntry(force: true) }
                        }
                        .buttonStyle(.borderedProminent)
                        Button("重新登录") { showLogin = true }
                            .buttonStyle(.bordered)
                    }
                }
                .padding(32)
            } else {
                shelfContent()
            }
        }
        .background(Color(.systemGroupedBackground))
        .refreshable {
            await store.refreshShelf()
        }
    }

    /// 认不出分组时的平铺书单（已经按当前排序排好）。
    private var flatBooks: [WereadBook] {
        shelfSections.first?.books ?? []
    }

    /// 书架主体：组卡片总览，或者点进某个组后的书列表。
    @ViewBuilder
    private func shelfContent() -> some View {
        if let section = drilldownSection {
            groupDetail(section)
        } else {
            VStack(alignment: .leading, spacing: 0) {
                header
                sortBar
                if !searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    searchResultSection()
                } else if shelfSections.count == 1, shelfSections.first?.id == "__all__" {
                    // 认不出任何分组（全是未分组）：平铺书格，不硬造分组。
                    bookGrid(flatBooks).padding(.vertical, 8)
                } else {
                    groupCardsGrid()
                }
            }
        }
    }

    /// 顶部：标题「书架」+「书城」入口。
    private var header: some View {
        HStack(alignment: .firstTextBaseline) {
            Text("书架")
                .font(.system(size: 22, weight: .bold))
            Spacer(minLength: 8)
            Button {
                showStore = true
            } label: {
                Label("书城", systemImage: "bag")
                    .font(.system(size: 13, weight: .medium))
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 12)
        .padding(.top, 8)
        .padding(.bottom, 2)
    }

    /// 排序 tab：横向可滚动的轻量胶囊（6 项在 6S 窄屏不会被 segmented 挤爆）。
    private var sortBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(WereadShelfSort.allCases) { mode in
                    let selected = mode == shelfSort
                    Button {
                        shelfSort = mode
                    } label: {
                        Text(mode.label)
                            .font(.system(size: 12, weight: selected ? .semibold : .regular))
                            .foregroundStyle(selected ? Color.accentColor : Color.secondary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(
                                Capsule().fill(
                                    selected
                                        ? Color.accentColor.opacity(0.14)
                                        : Color(.secondarySystemBackground)
                                )
                            )
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 12)
        }
        .padding(.vertical, 6)
    }

    /// 搜索结果区：命中平铺、无结果明确提示。
    @ViewBuilder
    private func searchResultSection() -> some View {
        if searchResults.isEmpty {
            VStack(spacing: 10) {
                Image(systemName: "magnifyingglass")
                    .font(.system(size: 26))
                    .foregroundStyle(.secondary)
                Text("没有找到匹配「\(searchText)」的书")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity)
            .padding(.top, 60)
        } else {
            bookGrid(searchResults).padding(.vertical, 8)
        }
    }

    // MARK: - 组卡片（3 列）

    private func groupCardsGrid() -> some View {
        LazyVGrid(columns: groupColumns, alignment: .leading, spacing: 14) {
            ForEach(shelfSections) { section in
                Button {
                    drilldownID = section.id
                } label: {
                    groupCard(section)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12)
        .padding(.top, 4)
        .padding(.bottom, 16)
    }

    private func groupCard(_ section: WereadShelfSection) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            groupCollage(section.books)
            Text(section.title.isEmpty ? "全部" : section.title)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(.primary)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(maxWidth: .infinity, alignment: .leading)
            Text("\(section.books.count) 本")
                .font(.system(size: 10))
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
    }

    /// 组封面拼贴：单本组显示单封面；2 本并排；3~4 本拼 2×2。
    /// 每张都是 ~120px 缩略图（缓存 + 懒加载），6S 不会把整张大图拉进内存。
    private func groupCollage(_ books: [WereadBook]) -> some View {
        let shown = Array(books.prefix(4))
        return ZStack {
            Color(.secondarySystemBackground)
            if shown.count == 1 {
                collageCell(shown[0])
            } else if shown.count == 2 {
                HStack(spacing: 2) {
                    collageCell(shown[0])
                    collageCell(shown[1])
                }
            } else {
                VStack(spacing: 2) {
                    HStack(spacing: 2) {
                        collageCell(shown[0])
                        collageCell(shown[1])
                    }
                    HStack(spacing: 2) {
                        collageCell(shown[2])
                        if shown.count >= 4 {
                            collageCell(shown[3])
                        } else {
                            Color(.tertiarySystemFill)
                        }
                    }
                }
            }
        }
        .aspectRatio(3.0 / 4.0, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 8, style: .continuous)
                .strokeBorder(Color.black.opacity(0.06), lineWidth: 0.5)
        )
    }

    private func collageCell(_ book: WereadBook) -> some View {
        WereadCover(url: book.cover, maxPixel: 120)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .clipped()
    }

    // MARK: - 组内书列表

    private func groupDetail(_ section: WereadShelfSection) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 10) {
                Button {
                    drilldownID = nil
                } label: {
                    HStack(spacing: 2) {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 13, weight: .semibold))
                        Text("书架")
                            .font(.system(size: 14))
                    }
                }
                .buttonStyle(.plain)
                Text(section.title.isEmpty ? "全部" : section.title)
                    .font(.system(size: 16, weight: .semibold))
                    .lineLimit(1)
                Text("\(section.books.count) 本")
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12)
            .padding(.top, 8)
            .padding(.bottom, 4)

            bookGrid(section.books)
                .padding(.vertical, 8)
        }
    }

    /// 3 列书格（组内列表 / 平铺 / 搜索结果共用）。
    private func bookGrid(_ books: [WereadBook]) -> some View {
        LazyVGrid(columns: groupColumns, alignment: .leading, spacing: 14) {
            ForEach(books) { book in
                Button {
                    open(book)
                } label: {
                    bookCell(book)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 12)
    }

    /// 点书立刻进原生阅读器。
    ///
    /// 目录和正文都直接走接口，不再先打开 `/web/shelf`，所以不会出现
    /// 「正在打开」很久、网页书架盖在书上面、或者标题还是上一本书的问题。
    private func open(_ book: WereadBook) {
        nativeTarget = WereadNativeTarget(book: book)
    }

    private func bookCell(_ book: WereadBook) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            cover(book)
            Text(book.title)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(.primary)
                .lineLimit(2)
                .truncationMode(.tail)
                .multilineTextAlignment(.leading)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, minHeight: 32, maxHeight: 32, alignment: .topLeading)
            Text(book.author.isEmpty ? progressText(book) : "\(book.author) · \(progressText(book))")
                .font(.system(size: 9))
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        // 整格裁在自己的 bounds 内，宽幅套装封面或超长书名都碰不到相邻格。
        .clipped()
        .contentShape(Rectangle())
    }

    private func progressText(_ book: WereadBook) -> String {
        if book.finished {
            return "已读完"
        }
        if book.progress > 0 {
            return "已读 \(book.progress)%"
        }
        return "未读"
    }

    private func cover(_ book: WereadBook) -> some View {
        // Color 先锁死封面比例，再让缩略图 cover 填满并裁切；
        // 宽幅多册套装图不会按原图宽度撑开格子。
        Color(.tertiarySystemFill)
            .aspectRatio(3.0 / 4.2, contentMode: .fit)
            .overlay {
                WereadCover(url: book.cover, maxPixel: 240)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .clipped()
            }
            .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .strokeBorder(Color.black.opacity(0.06), lineWidth: 0.5)
            )
            .clipped()
    }

    // MARK: - 书城

    private var storeSheet: some View {
        NavigationView {
            WereadStoreWebView(url: URL(string: "https://weread.qq.com/web/store")!)
                .ignoresSafeArea(edges: .bottom)
                .navigationTitle("书城")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .navigationBarLeading) {
                        Button("关闭") { showStore = false }
                    }
                }
        }
        .navigationViewStyle(.stack)
    }

    private var loginPrompt: some View {
        VStack(spacing: 16) {
            Image(systemName: "books.vertical")
                .font(.system(size: 40))
                .foregroundStyle(.secondary)
            Text("登录微信读书")
                .font(.headline)
            if store.entryRecoveryState == .needsLogin, let message = store.errorMessage {
                // 服务端明确判失效时露出失效原因，和弱网/拉取失败文案区分。
                Text(message)
                    .font(.footnote)
                    .multilineTextAlignment(.center)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 32)
            }
            Text("扫码登录后可以看自己的书架，读到哪里会同步回账号。网页打不开的话，也可以在登录页里选「粘贴 Cookie」。")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 40)
            Button {
                showLogin = true
            } label: {
                Text("登录")
                    .font(.system(size: 15, weight: .semibold))
                    .frame(maxWidth: 220)
                    .padding(.vertical, 12)
            }
            .buttonStyle(.borderedProminent)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(.systemGroupedBackground))
    }
}
