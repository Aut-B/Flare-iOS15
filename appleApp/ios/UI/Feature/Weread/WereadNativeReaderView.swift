import SwiftUI
import Combine
import AVFoundation
import WebKit
import UIKit
import CoreText
import ImageIO
import Photos
import os
import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import NavigationBackport

/// 原生书架点书后直接打开的目标。
struct WereadNativeTarget: Identifiable {
    let book: WereadBook

    var id: String { book.id }
}

/// 原生阅读页的正文字号范围。
///
/// 只改生成页面的 CSS 变量让浏览器重排，不缩放整页、不引入横向滚动；
/// 字号按 bookId 记在 UserDefaults 的小字典里，切章保持，重开同一本书沿用。
/// 只存一个数值，不存正文。
private enum WereadFontSize {
    static let minimum: CGFloat = 15
    static let maximum: CGFloat = 25
    static let step: CGFloat = 2
    static let initial: CGFloat = 17
}

/// 微信读书原生阅读页。
///
/// 不再先打开 `/web/shelf` 再让网页自己点书：目录走
/// `publicchapterInfos`，正文走 `chapter/e_*` + 解密，直接渲染当前章节。
/// 这样点书就是「目录 + 第一章」，不会白屏等网页阅读器加载，也不会出现
/// 标题还是上一本书、返回不到书架的问题。
///
/// 正文仍然用 `WKWebView` 渲染（章节 HTML 自带排版和图片），但页面是我们
/// 自己生成的：可以强制打开文本选择，并支持本地划线和想法。
struct WereadNativeReaderView: View {
    let target: WereadNativeTarget

    @ObservedObject private var store = WereadStore.shared
    /// 听书 TTS 播放器（系统 AVSpeechSynthesizer，单例）。
    @ObservedObject private var tts = WereadTTSPlayer.shared
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var colorScheme

    @State private var chapters: [WereadChapter] = []
    @State private var index = 0
    @State private var html = ""
    @State private var loading = true
    @State private var errorMessage: String?
    /// PDF 不能走原生 chapter 分片；置 true 后只显示跳转网页版的提示页。
    @State private var isPDF = false
    /// PDF 画布缩放倍数。只对官方网页阅读器的 canvas 整页做 GPU 缩放，
    /// 文字书仍走 `fontSize` 重排。纯内存状态，不写 UserDefaults。
    @State private var pdfZoomScale: CGFloat = 1
    /// 纯 PDF 书的原生按页阅读页是否呈现（用全屏 cover，不重建本视图的 WebView）。
    @State private var showPDFReader = false
    /// 用户在 PDF 阅读页点了「切换为电子书」后置 true，强制走可重排文本路径，
    /// 不再被 `isPDFBook` 分流回 PDF。
    @State private var forceTextMode = false
    /// 沉浸阅读：点正文空白处切换，隐藏上下栏。
    @State private var immersive = false
    /// 正文字号。切章时视图本身不重建，所以会保持；退出重进时由
    /// `restoreRememberedFontSize` 从按 bookId 的字号记忆恢复。
    @State private var fontSize: CGFloat = WereadFontSize.initial
    /// 自动翻页/自动阅读：驱动器 + 面板开关 + 阅读背景。
    @StateObject private var autoPager = WereadAutoPager()
    @State private var showAutoPager = false
    /// 阅读背景：默认跟随系统主题；用户手动选过就锁定、尊重其选择。
    @State private var readerBackground: WereadReaderBackground = .paper
    @State private var readerBackgroundLocked = false
    /// 阅读进度面板：本地时长累计 + 面板/明细开关 + 滑条拖动中的临时值。
    @StateObject private var readingClock = WereadReadingClock()
    @State private var showProgressPanel = false
    @State private var showReadingDetail = false
    @State private var progressDragValue: Double?
    /// 搜索本书：按章搜（不整本载入内存），结果含章节+命中片段。
    @State private var showBookSearch = false
    @State private var bookSearchText = ""
    @State private var bookSearchResults: [WereadBookSearchHit] = []
    @State private var bookSearching = false
    @State private var bookSearchDone = false
    /// 字体族：按书记住；默认系统字体。
    @State private var readerFont: WereadReaderFont = .system
    @State private var showChapters = false
    @State private var showWeb = false
    /// 「主页」按钮：以全屏浮层盖一个原生 Home，阅读页不 dismiss、WebView
    /// 不销毁，关掉浮层直接回原书位置（用户 6S 实测切 root tab 会重载，改浮层）。
    @State private var showHomeOverlay = false
    @State private var overlayChromeHidden = false
    /// 浮层 Home 里点发帖时，在这里 present 真正的 Compose 编辑页
    /// （在浮层内部，发完关掉回浮层 Home，不 dismiss 阅读浮层）。
    @State private var overlayComposeRoute: Route?
    /// 选区「拷贝/分享」后的轻提示。分享只写剪贴板，不自动发帖。
    @State private var copyNotice: String?
    @State private var copyNoticeOffersHome = false
    /// 旧的轻量发帖面板状态：按钮已不再用它，保留仅为兼容其它入口/if 分支，
    /// 不参与主页流程。
    @State private var showShareSheet = false
    @State private var shareDraft = ""
    /// 最近一次正文选句只做缓存，不参与视图刷新：拖选择手柄时每 300ms
    /// 就可能更新一次，用 @State String 会让整个阅读页反复重算。
    @State private var shareSelection = WereadShareSelection()
    @State private var cache: [Int: String] = [:]
    /// 章节正文缓存的「最近使用顺序」，队尾最新。配合 `cacheCapacity` 做淘汰。
    /// 以前 cache 只增不减，读一本几百章的书会把整本 HTML 都攒在内存里，
    /// iPhone 6s 只有 2GB，翻到后面容易被系统杀掉。
    @State private var cacheOrder: [Int] = []
    /// 本次会话里新增/兼容展示的划线只留内存，不再写 UserDefaults。
    @State private var highlights: [Int: [WereadHighlight]] = [:]
    /// 服务端同步的划线/想法，按 chapterUid 分组。和内存划线分开存，
    /// 合并时以云端为准，不再把服务端笔记写回本机。
    @State private var serverNotes: [Int: [WereadBookmark]] = [:]
    /// PDF 模式的目录只用于显示章节名，不写进 `chapters`：后者非空会
    /// 启用旧划线迁移，而 PDF canvas 没有可上传的文本 range。
    @State private var pdfChapterTitles: [Int: String] = [:]
    /// 云端划线是否至少成功拉取过一次（空数组也算）。旧本机数据迁移前
    /// 必须先拿到这份索引，否则无法判断哪些内容云端已有，容易重复上传。
    @State private var serverNotesLoaded = false
    /// 旧 UserDefaults 划线只在每本书首次打开时尝试迁移一次。
    @State private var legacyMigrationStarted = false
    /// 新增划线/想法上传失败时的明确提示，不能把会话内可见当成已同步。
    @State private var highlightSyncMessage: String?
    @State private var notesToken = 0
    @State private var notesLoading = false
    @State private var notesError: String?
    /// 最近一次「划线 + 想法索引」都成功刷新到的时间。只有晚于删除意图
    /// 创建时间的刷新，才能证明云端确实没有这条内容，避免拿旧索引误清队列。
    @State private var notesIndexUpdatedAt: TimeInterval = 0
    /// 最近一次刷新是否「划线与想法索引都成功落地」。loadBookmarks 失败时
    /// `serverNotesLoaded` 会停在上一次的 true，只凭它会把旧索引当新结果。
    @State private var notesRefreshSucceeded = false
    /// 每次双索引都成功刷新才 +1；待删重试只认这种刷新之后的索引。
    @State private var notesRefreshGeneration = 0
    @State private var showNotes = false
    /// 笔记面板里的搜索词。纯本地过滤 cloudNoteEntries，不碰云端请求。
    @State private var noteSearchText = ""
    @State private var scrollFraction: Double = 0
    /// 当前滚动位置对应的章内字符偏移（和微读 `chapterOffset` 同一口径）。
    /// 比比例更耐排版变化，上报和续读都用它。
    @State private var scrollOffset = 0
    /// 进章后要跳到的章内字符偏移。只在「打开这本书」时用一次，
    /// 翻章/重载都不该复用 —— 那些场景本来就要从头看。
    @State private var restoreOffset = 0
    /// 进章后要跳到的章内比例（0~1），文本长度量不出来时兜底。
    @State private var restoreFraction: Double = 0
    /// 当前章是否已经真正渲染出来。没渲染完就退出时不能把「0」当成
    /// 用户的阅读位置写回本地，否则会把上次读到的地方覆盖成章首。
    @State private var chapterReady = false
    /// 本章是否已经有可信位置（用户滚动过，或续读目标非 0）。
    /// 只有 true 才允许保存：打开书就退出时不能把章首 0 写成本机最新进度，
    /// 否则本机时间戳永远比官方新，下次就再也继承不到官方进度。
    @State private var hasReadingPosition = false
    /// 本章最后一个可信位置。退出瞬间若 `chapterReady` / `hasReadingPosition`
    /// 已被其它路径改掉，至少还能用它兜底，不能把进度退回本章开头。
    @State private var lastGoodProgress: WereadProgressReport?
    /// 正在退出/切到网页版：此后到达的滚动消息可能来自正在销毁的页面，
    /// 不能再用它覆盖刚落盘的位置。
    @State private var isLeavingReader = false
    /// 待执行的滚动请求。非 nil 时 `updateUIView` 会把它发给 JS，
    /// 发完立刻清空；用「值变化」驱动而不是闭包，避免 WebView 重建后请求丢失。
    @State private var scrollRequest: WereadScrollTarget?
    @State private var loadToken = 0
    /// 主页全屏浮层关闭后，若正文 WebView 已被系统驱逐成空白，用这个计数
    /// 强制重建**当前这一章**这一份 WebView（不常驻双份，守 6S 内存约束）。
    @State private var webRepairToken = 0
    /// 重建后要恢复到的阅读位置（章内字符偏移 + 比例兜底）。
    @State private var repairRestore: WereadScrollTarget?
    /// 同一次阅读里最多自动重建 3 次，防止探针误判造成反复重载。
    @State private var webRepairCount = 0
    /// 只持 WebView 弱引用的探针：浮层关闭后用它检查正文是否已空白。
    @State private var webViewProbe = WereadReaderWebViewProbe()
    /// 滚动时定期落本机的节流时间（秒）。
    @State private var lastCachedAt: TimeInterval = 0
    /// 前台阅读计时的锚点：从这一刻起的时间会算进下一次 `rt` 上报。
    @State private var readingFlushAnchor: Date?
    /// 已计时但还没上报的秒数。单次最多报 60 秒，多出的留到下一次。
    @State private var pendingReadingSeconds = 0
    /// 前台每 30 秒（官方 `startReportTimer` 的 30000ms）上报阅读时长的循环任务。
    @State private var readingTimer: Task<Void, Never>?
    /// 是否已有一条带 `rt` 的上报在路上；避免并发 flush 把同一段秒数发两遍。
    @State private var readingFlushInFlight = false
    /// 所有 `/web/book/read` 共用的串行任务链。前一条请求完整结束后才发下一条，
    /// 旧章快照即使晚到也只能排在以前，不会反超新章。
    @State private var reportTail: Task<Void, Never>?
    /// JS 点「想法」后发起的输入请求。走 SwiftUI 浮层而不是 `window.prompt`，
    /// 不依赖 WKUIDelegate 的 UIKit 弹窗回调链。
    @State private var noteRequest: WereadNoteRequest?
    @State private var noteDraft = ""
    /// 从笔记面板保存已有想法时置 true，避免重复提交。
    @State private var noteSaving = false
    /// 保存失败的提示。失败时编辑器不关闭，草稿还在。
    @State private var noteError: String?
    /// 服务端「我的想法」索引，用来把笔记面板里的一条对上 `reviewId`。
    @State private var ownReviews: [WereadOwnReview] = []
    /// `ownReviews` 是否至少成功拉过一次（空数组也是有效结果）。
    @State private var ownReviewsLoaded = false
    /// `review/list` 失败时单独提示，不能把「拉取失败」显示成「没有笔记」。
    @State private var ownReviewsError: String?
    /// 点了笔记面板里的条目后先收起面板，等 `onDismiss` 再弹编辑器。
    @State private var pendingEdit: WereadCloudNote?
    /// 点条目=跳到书里对应位置：先收面板，再在 onDismiss 里定位。
    /// 与 `pendingEdit` 分开，避免「点条目」和「编辑想法」互相顶掉。
    @State private var pendingJump: WereadCloudNote?
    /// PDF 笔记没有可定位的文本层，点条目后只按章节跳官方阅读器，
    /// 不进入原生编辑器。和 `pendingEdit` 分开，避免误弹编辑浮层。
    @State private var pendingPDFNoteJump: WereadCloudNote?
    /// 删除确认中的云端条目 / 正在删除的条目 id / 删除失败提示。
    @State private var pendingDelete: WereadCloudNote?
    @State private var deletingNoteID: String?
    @State private var deleteError: String?
    /// 点了正文里的划线：弹「删除划线 / 改想法」。带 id/text/note/range，
    /// 用 id 对回云端条目，确保删的是用户点的那一条。
    @State private var tappedHighlight: WereadNoteRequest?
    /// 划线/想法存图：离屏渲染中的标记（防连点）与失败提示。
    @State private var highlightImagePreparing = false
    @State private var highlightImageError: String?
    /// 正文里已本地移除、等待云端确认的删除意图。只存定位与云端 ID，
    /// 不存想法正文；成功以随后刷新到的服务端结果为准。
    @State private var pendingHighlightDeletions: [WereadPendingDeletion] = []
    @State private var pendingDeletionFlushInFlight = false
    @State private var pendingDeleteNotice: String?
    @State private var pendingDeleteNoticeToken = 0
    /// 正在上传的划线（章 + 本次 session 的条目 id）。上传未落地前，
    /// 待删除意图不能因为一次「暂时没查到」就清掉。
    @State private var inFlightHighlightUploadIDs: Set<String> = []
    /// 弱网/断网时没能上传成功的笔记。只存定位、原文和想法正文，
    /// 不进长期笔记库；上传确认后立即从本机和队列里清掉。
    @State private var pendingUploads: [WereadPendingUpload] = []
    @State private var pendingUploadFlushInFlight = false
    @State private var pendingUploadNotice: String?
    @State private var pendingUploadNoticeToken = 0
    /// 从笔记面板点一条时的「返回原位置」栈：先存当前章 + 章内偏移，
    /// 跳到笔记所在段落后，返回按钮据此恢复，像微信读书一样不丢位置。
    @State private var noteReturnStack: [WereadReadingPosition] = []
    /// 轻量书签：会话内记住一个位置（章 + 章内偏移），供「标记/回到」。
    /// 不落盘、不做多书签列表，避免 6S 上引入本机存储与同步复杂度。
    @State private var lightBookmark: WereadReadingPosition?
    /// 回传给 JS 的想法内容；`text == nil` 表示取消。
    @State private var noteReply: WereadNoteReply?
    @State private var noteReplyToken = 0
    /// 官方翻译实验。译文只活在 WebView 的章节 DOM 里；
    /// 这里只保留开关、显隐、节点数和轮询状态，不保存任何译文文本。
    @State private var translationOn = false
    @State private var translationVisible = false
    @State private var translationBusy = false
    @State private var translationStatus: String?
    @State private var translationMessage: String?
    /// 当前章节 `.wr-translation` 节点数；-1 表示还没收到本次页面回报。
    @State private var translationNodeCount = -1
    @State private var translationTask: Task<Void, Never>?
    /// 官方动态格式信息与切换状态。只有服务端提供 `otherType` 的书才会
    /// 出现入口；纯 PDF 不在本机造文本层。
    @State private var formatInfo: WereadBookFormatInfo?
    /// 本次打开是否已由 `/web/book/info` 确认过格式。纯 PDF 的提示只能
    /// 在服务端确认后给出，不能拿残缺的书架缓存冒充结论。
    @State private var formatConfirmedOnline = false
    @State private var formatBusy = false
    @State private var formatMessage: String?
    /// 切换格式后官方要求跳转的阅读器地址（带 `jumpType=switchFormat`）。
    @State private var webURLOverride: String?
    /// PDF 从笔记跳章后显示在画布顶部的说明；只存文案，不存笔记内容。
    @State private var pdfJumpNotice: String?
    /// 从 PDF 画布点「笔记」时，先关全屏 cover，等关闭完成后再开 sheet，
    /// 避免两个 presentation 同时进行导致 sheet 不出现。
    @State private var openNotesAfterPDFClose = false
    @FocusState private var noteDraftFocused: Bool

    /// 正文缓存最多留几章。一章 HTML 通常几十到几百 KB，留 3 章既能覆盖
    /// 「来回翻两页」，又不会在 2GB 设备上把内存顶满。
    private static let cacheCapacity = 3

    private var current: WereadChapter? {
        chapters.indices.contains(index) ? chapters[index] : nil
    }

    private var currentHighlights: [WereadHighlight] {
        guard let current else { return [] }
        var merged = highlights[current.uid] ?? []
        var indexByText: [String: Int] = [:]
        for (position, item) in merged.enumerated() {
            let key = normalizedText(item.text)
            if !key.isEmpty { indexByText[key] = position }
        }
        for bookmark in serverNotes[current.uid] ?? [] where !bookmark.markText.isEmpty {
            let key = normalizedText(bookmark.markText)
            if let position = indexByText[key] {
                let item = merged[position]
                // 服务端有想法时以服务端为准：旧本机镜像只用于兼容迁移，
                // 不能盖过云端内容，也不能反过来冒充成已同步笔记。
                if !bookmark.note.isEmpty {
                    merged[position] = WereadHighlight(
                        id: item.id,
                        text: item.text,
                        note: bookmark.note,
                        range: item.range ?? bookmark.range
                    )
                }
                continue
            }
            indexByText[key] = merged.count
            merged.append(
                WereadHighlight(
                    id: bookmark.id,
                    text: bookmark.markText,
                    note: bookmark.note,
                    range: bookmark.range
                )
            )
        }
        return merged.filter { item in
            !isPendingHighlightDeletion(
                chapterUid: current.uid,
                text: item.text,
                range: item.range,
                ids: [item.id]
            )
        }
    }

    /// 本章已本地移除、等待云端确认的删除签名。JS 只有拿到这份签名才拆旧
    /// mark；列表里暂时缺失但没被明确删除的旧划线/想法要保留。
    private var currentHighlightDeletions: [WereadHighlightRestoreDeletion] {
        guard let current else { return [] }
        return pendingHighlightDeletions
            .filter { $0.chapterUid == current.uid }
            .map { deletion in
                let ids = [
                    deletion.entryId,
                    deletion.bookmarkId ?? "",
                    deletion.reviewId ?? "",
                ].filter { !$0.isEmpty }
                return WereadHighlightRestoreDeletion(
                    ids: ids,
                    text: deletion.text,
                    range: deletion.range
                )
            }
    }

    private var pendingDeletionBanner: String {
        let count = pendingHighlightDeletions.count
        return count == 1
            ? "1 条划线删除待同步，联网后自动处理"
            : "\(count) 条划线删除待同步，联网后自动处理"
    }

    /// 顶栏/笔记面板都显示**全部书**的待上传总数，不只看当前书；
    /// 实际重试也按 bookId 分组逐本拉新索引，避免书 A 的队列卡在书 B。
    private var pendingUploadBanner: String {
        let count = pendingUploads.count
        return count == 1
            ? "1 条笔记待同步，联网后自动上传"
            : "\(count) 条笔记待同步，联网后自动上传"
    }

    /// 全书云端笔记 / 划线 / 想法。
    ///
    /// 只由 `serverNotes` 和 `ownReviews` 构造，**不读本地 UserDefaults
    /// 里的划线**，避免把本机记录冒充成云端已同步内容。条目按目录顺序、
    /// 创建时间排序；同一段划线上的多条想法各占一行，编辑/删除才不会
    /// 误改到别的想法。
    private var cloudNoteEntries: [WereadCloudNote] {
        var rows: [WereadCloudNote] = []
        var usedReviewIds = Set<String>()
        var coveredBookmarkIds = Set<String>()
        // 一次建好章节索引，避免每条笔记都线性扫一遍目录（6S 上章节多时很贵）。
        let chapterByUid = Dictionary(
            chapters.map { ($0.uid, $0) },
            uniquingKeysWith: { first, _ in first }
        )
        func chapterIndex(for uid: Int) -> Int {
            chapterByUid[uid]?.index ?? 0
        }
        func chapterSortKey(for uid: Int) -> Int {
            chapterByUid[uid]?.index ?? Int.max
        }
        func chapterTitle(for uid: Int) -> String {
            let title = chapterByUid[uid]?.title
                ?? pdfChapterTitles[uid]
                ?? ""
            return title.isEmpty ? "章节 \(uid)" : title
        }

        // 想法是编辑/删除的最小单位，先按 review 建行；能对上划线时把
        // bookmarkId 一起带上，删除整条（划线 + 想法）才有依据。
        let reviews = ownReviews.sorted { lhs, rhs in
            let left = chapterSortKey(for: lhs.chapterUid)
            let right = chapterSortKey(for: rhs.chapterUid)
            if left != right { return left < right }
            return lhs.reviewId < rhs.reviewId
        }
        for review in reviews {
            guard !review.content.isEmpty else { continue }
            let chapterBookmarks = serverNotes[review.chapterUid] ?? []
            let reviewRange = normalizedRange(review.range)
            let reviewText = normalizedText(review.abstract)
            // 想法和划线必须按 range + 原文绑定；同章同原文可能位于另一处，
            // 按 first(byText) 兜底会把另一条划线的 ID 绑到这条想法上，
            // 后续「删除划线及想法」就会误删用户没点的那一条。
            let bookmark: WereadBookmark? = {
                if !reviewRange.isEmpty {
                    return chapterBookmarks.first { item in
                        guard normalizedRange(item.range) == reviewRange else { return false }
                        return reviewText.isEmpty
                            || normalizedText(item.markText) == reviewText
                    }
                }
                guard !reviewText.isEmpty else { return nil }
                let sameText = chapterBookmarks.filter {
                    normalizedText($0.markText) == reviewText
                }
                return sameText.count == 1 ? sameText[0] : nil
            }()
            let bookmarkId = bookmark.flatMap(serverBookmarkId)
            if let bookmarkId { coveredBookmarkIds.insert(bookmarkId) }
            usedReviewIds.insert(review.reviewId)
            rows.append(
                WereadCloudNote(
                    id: "review:\(review.reviewId)",
                    chapterUid: review.chapterUid,
                    chapterIndex: chapterIndex(for: review.chapterUid),
                    chapterTitle: chapterTitle(for: review.chapterUid),
                    text: normalizedText(review.abstract),
                    note: review.content,
                    range: review.range,
                    createTime: bookmark?.createTime ?? 0,
                    kind: .thought,
                    bookmarkId: bookmarkId,
                    reviewId: review.reviewId
                )
            )
        }

        // 再补纯划线和「想法索引没拉到时」的服务端条目。
        for (chapterUid, list) in serverNotes {
            for bookmark in list {
                let text = normalizedText(bookmark.markText)
                let note = normalizedText(bookmark.note)
                guard !text.isEmpty || !note.isEmpty else { continue }
                let bookmarkId = serverBookmarkId(bookmark)
                if note.isEmpty {
                    rows.append(
                        WereadCloudNote(
                            id: "mark:\(bookmark.id)",
                            chapterUid: chapterUid,
                            chapterIndex: chapterIndex(for: chapterUid),
                            chapterTitle: chapterTitle(for: chapterUid),
                            text: text,
                            note: "",
                            range: bookmark.range,
                            createTime: bookmark.createTime,
                            kind: .highlight,
                            bookmarkId: bookmarkId,
                            reviewId: nil
                        )
                    )
                    continue
                }
                // id 本身就是 reviewId 的条目已经在上面按想法建过行。
                if usedReviewIds.contains(bookmark.id) { continue }
                if let bookmarkId, coveredBookmarkIds.contains(bookmarkId) { continue }
                // 这条 note 已经由上面的 ownReviews 行覆盖时不再重复；
                // 仅存在于 bookmarklist 的内联 note 仍然要展示。
                let coveredByNote = ownReviews.contains { review in
                    guard review.chapterUid == chapterUid else { return false }
                    let content = normalizedText(review.content)
                    return !content.isEmpty && (content == note || note.contains(content))
                }
                if coveredByNote { continue }
                rows.append(
                    WereadCloudNote(
                        id: "server:\(bookmark.id)",
                        chapterUid: chapterUid,
                        chapterIndex: chapterIndex(for: chapterUid),
                        chapterTitle: chapterTitle(for: chapterUid),
                        text: text,
                        note: note,
                        range: bookmark.range,
                        createTime: bookmark.createTime,
                        kind: .thought,
                        bookmarkId: bookmarkId,
                        reviewId: nil
                    )
                )
            }
        }

        let visibleRows = rows.filter { row in
            !isPendingHighlightDeletion(
                chapterUid: row.chapterUid,
                text: row.text,
                range: row.range,
                ids: [row.bookmarkId, row.reviewId].compactMap { $0 }
            )
        }
        return visibleRows.sorted { lhs, rhs in
            let left = chapterSortKey(for: lhs.chapterUid)
            let right = chapterSortKey(for: rhs.chapterUid)
            if left != right { return left < right }
            let lTime = lhs.createTime > 0 ? lhs.createTime : TimeInterval.greatestFiniteMagnitude
            let rTime = rhs.createTime > 0 ? rhs.createTime : TimeInterval.greatestFiniteMagnitude
            if lTime != rTime { return lTime < rTime }
            return lhs.id < rhs.id
        }
    }

    /// `bookmarklist` 的真实划线 id；`bookmark-...` / `thought-...`
    /// 是拉取失败时的合成 id，或本身是想法 id，不能拿去删划线。
    private func serverBookmarkId(_ bookmark: WereadBookmark) -> String? {
        let id = bookmark.id
        guard
            !id.isEmpty,
            !id.hasPrefix("bookmark-"),
            !id.hasPrefix("thought-"),
            !ownReviews.contains(where: { $0.reviewId == id })
        else {
            return nil
        }
        return id
    }

    private func normalizedText(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func normalizedRange(_ range: String) -> String {
        range.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        ZStack {
            readerBackground.swiftUIColor.ignoresSafeArea()

            // 章节 WebView 必须常驻：一旦从视图树里拿掉，WKWebView 就被销毁，
            // 再挂回来又要重新加载一次 HTML，白屏时间翻倍。
            if isPDF {
                // PDF 会自动进入官方阅读页（load() 里设 showWeb=true），这里只做
                // 全屏页弹出前的过渡；不再显示"点按钮跳转"的提示页。
                VStack(spacing: 12) {
                    ProgressView()
                    Text("正在打开《\(target.book.title)》…")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            } else {
                if !html.isEmpty {
                    // 浮层关闭后若正文被系统驱逐成空白，`webRepairToken` 变化会
                    // 让 SwiftUI 重建这一份 WebView，再用同一份 html 重排（不重新请求）。
                    reader.id(webRepairToken)
                }

                if loading, html.isEmpty {
                    loadingView
                } else if loading {
                    // 正文已经拿到、WebView 还在排版时盖一层加载提示，
                    // 不要让用户对着一片白屏等。
                    loadingOverlay
                } else if let errorMessage, html.isEmpty {
                    errorView(errorMessage)
                }
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            if !immersive { topBar }
        }
        // 左下 / 右下各一个单字按钮，只占自己的命中区域，不铺整条底栏。
        // 两个 overlay 分开做，避免再出现整层容器挡住正文的情况。
        .overlay(alignment: .bottomLeading) {
            if !isPDF, !chapters.isEmpty {
                pageTurnButton(
                    title: "上",
                    systemImage: "chevron.up",
                    accessibilityLabel: "上一章",
                    enabled: index > 0 && !loading
                ) {
                    Task { await open(index - 1) }
                }
                .padding(.leading, 16)
                .padding(.bottom, 12)
            }
        }
        // 「书架」：旧顶栏设置菜单整合到这里（目录/章节 + 自动翻译/背景/字体等），
        // 与 上/下/主页 同款圆形风格，位于「上」右侧（原目录位置）。
        .overlay(alignment: .bottomLeading) {
            if !isPDF, !chapters.isEmpty {
                Menu {
                    Button {
                        showChapters = true
                    } label: {
                        Label("目录 / 章节", systemImage: "list.bullet")
                    }
                    Divider()
                    Button { Task { await reloadChapter() } } label: {
                        Label("重新加载本章", systemImage: "arrow.clockwise")
                    }
                    Button { showWeb = true } label: {
                        Label("网页版阅读器", systemImage: "safari")
                    }
                    Button { showNotes = true } label: {
                        Label("笔记（\(cloudNoteEntries.count)）", systemImage: "text.quote")
                    }
                    // 一次点击直接开/关，不再「打开面板 → 再点开始」三步走。
                    Button { toggleAutoPager() } label: {
                        Label(
                            autoPager.isRunning ? "关闭自动翻页" : "自动翻页（开始）",
                            systemImage: autoPager.isRunning
                                ? "pause.circle"
                                : "text.line.last.and.arrowtriangle.forward"
                        )
                    }
                    // 设置项单独入口：调速/换方向/划线导读才需要进面板。
                    Button { showAutoPager = true } label: {
                        Label("自动翻页设置（速度/方向/导读）", systemImage: "slider.horizontal.3")
                    }
                    Menu {
                        ForEach(WereadReaderBackground.allCases, id: \.rawValue) { item in
                            Button { selectReaderBackground(item) } label: {
                                Label(item.title + (readerBackground == item ? " ✓" : ""), systemImage: "circle.fill")
                            }
                        }
                    } label: {
                        Label("阅读背景（\(readerBackground.title)）", systemImage: "paintpalette")
                    }
                    // 字体族切换已按用户要求移除：ios WebView 换中文字体不可靠，
                    // 不再暴露宋体/黑体/系统入口；字号 A-/A+ 仍然保留。
                    Button {
                        if let uid = current?.uid, uid > 0 {
                            lightBookmark = WereadReadingPosition(chapterUid: uid, offset: scrollOffset)
                        }
                    } label: {
                        Label("标记当前位置", systemImage: "bookmark")
                    }
                    if let bookmark = lightBookmark {
                        Button { Task { await jumpToBookmark(bookmark) } } label: {
                            Label("回到标记位置", systemImage: "bookmark.fill")
                        }
                    }
                    Divider()
                    Button { startTranslation() } label: {
                        Label(translationOn ? "翻译已开启" : "开启自动翻译（实验）", systemImage: "character.bubble")
                    }
                    .disabled(translationOn || translationBusy)
                    Button { showTranslation() } label: {
                        Label("显示译文", systemImage: "text.bubble")
                    }
                    .disabled(!translationOn || translationVisible || translationBusy)
                    Button { translationVisible = false } label: {
                        Label("只看原文", systemImage: "text.alignleft")
                    }
                    .disabled(!translationVisible)
                    if translationOn {
                        Button(role: .destructive) { startCancellingTranslation() } label: {
                            Label("取消翻译", systemImage: "xmark.circle")
                        }
                        .disabled(translationBusy)
                    }
                } label: {
                    Image(systemName: "books.vertical")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(pageTurnInk.opacity(0.82))
                        .frame(width: 48, height: 48)
                        .background(Circle().fill(pageTurnSurface).frame(width: 44, height: 44))
                        .overlay(Circle().strokeBorder(pageTurnInk.opacity(0.16), lineWidth: 0.75).frame(width: 44, height: 44))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(.leading, 72)
                .padding(.bottom, 12)
                .accessibilityLabel("书架与阅读设置")
            }
        }
        .overlay(alignment: .bottomTrailing) {
            if !isPDF, !chapters.isEmpty {
                pageTurnButton(
                    title: "下",
                    systemImage: "chevron.down",
                    accessibilityLabel: "下一章",
                    enabled: index < chapters.count - 1 && !loading
                ) {
                    Task { await open(index + 1) }
                }
                .padding(.trailing, 16)
                .padding(.bottom, 12)
            }
        }
        // 「主页」：和「上/下」同一套圆形实底 + 描边风格（house 图标）。
        // 用户要求去掉「主页」二字、只留图标，所以这里只有居中的 house。
        .overlay(alignment: .bottomTrailing) {
            if !isPDF, !chapters.isEmpty {
                Button(action: { showHomeOverlay = true }) {
                    Image(systemName: "house")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(pageTurnInk.opacity(0.82))
                        .frame(width: 48, height: 48)
                        .background(
                            Circle()
                                .fill(pageTurnSurface)
                                .frame(width: 44, height: 44)
                        )
                        .overlay(
                            Circle()
                                .strokeBorder(pageTurnInk.opacity(0.16), lineWidth: 0.75)
                                .frame(width: 44, height: 44)
                        )
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(.trailing, 72)
                .padding(.bottom, 12)
                .accessibilityLabel("回 Flare 主页")
                .accessibilityHint("切回 App 首页时间线，可刷可发；返回后继续读这本书")
            }
        }
        // 自动翻页一键开关：底部正中一个圆形按钮，**点一次**就开/关。
        // 原来要「书架菜单 → 自动翻页面板 → 开始」三步，用户明确要求做直白。
        // 面板仍然保留，但从「设置」入口进，只用来调速/换方向/导读。
        .overlay(alignment: .bottom) {
            if !isPDF, !chapters.isEmpty {
                Button { toggleAutoPager() } label: {
                    Image(systemName: autoPager.isRunning ? "pause.fill" : "play.fill")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(
                            autoPager.isRunning
                                ? pageTurnSurface
                                : pageTurnInk.opacity(0.82)
                        )
                        .frame(width: 48, height: 48)
                        .background(
                            Circle()
                                .fill(
                                    autoPager.isRunning
                                        ? pageTurnInk.opacity(0.85)
                                        : pageTurnSurface
                                )
                                .frame(width: 44, height: 44)
                        )
                        .overlay(
                            Circle()
                                .strokeBorder(pageTurnInk.opacity(0.16), lineWidth: 0.75)
                                .frame(width: 44, height: 44)
                        )
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .padding(.bottom, 12)
                .accessibilityLabel(autoPager.isRunning ? "关闭自动翻页" : "开始自动翻页")
                .accessibilityHint("点一次即开/关；速度/方向在「书架 → 自动翻页设置」里调")
            }
        }
        .overlay {
            if let request = noteRequest {
                noteEditor(request)
            }
        }
        // 自动翻页面板：照官方底部浮层（速度滑条 / 翻页方式 / 划线导读 / 关闭）。
        .overlay(alignment: .bottom) {
            if showAutoPager {
                autoPagerPanel
            }
        }
        // 阅读进度面板：照官方底部那块（百分比/读完时间/时长/笔记 + 滑条 + 明细）。
        .overlay(alignment: .bottom) {
            if showProgressPanel {
                readingProgressPanel
            }
        }
        .onAppear {
            readingClock.start(bookId: target.book.id)
            applyInitialReaderBackground()
        }
        .onChange(of: colorScheme) { _ in
            // 系统切深/浅色时，只有用户没手动锁定背景才跟着切。
            if !readerBackgroundLocked { readerBackground = Self.systemBackground(colorScheme) }
        }
        .onChange(of: autoPager.reachedEndToken) { _ in
            handleAutoPagerReachedEnd()
        }
        .onDisappear {
            // 离开阅读页一定停掉定时器，别在后台白烧 CPU（6S 硬约束）。
            autoPager.stop()
            readingClock.stop()
        }
        // 选区「拷贝/分享」后的轻提示：只告知已复制，分享时给「去主页」
        // 入口让用户自己粘贴，绝不自动发帖。
        .overlay(alignment: .bottom) {
            if let notice = copyNotice {
                HStack(spacing: 10) {
                    Text(notice)
                        .font(.system(size: 13))
                    if copyNoticeOffersHome {
                        Button("去主页") {
                            copyNotice = nil
                            copyNoticeOffersHome = false
                            showHomeOverlay = true
                        }
                        .font(.system(size: 13, weight: .semibold))
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .background(Capsule().fill(Color(.secondarySystemBackground)))
                .padding(.bottom, 72)
                .transition(.opacity)
            }
        }
        // 听书控制条：朗读时显示在右上角，不遮挡正文；可暂停/继续/停止。
        .overlay(alignment: .topTrailing) {
            if tts.isActive {
                HStack(spacing: 12) {
                    Image(systemName: "speaker.wave.2.fill")
                        .font(.system(size: 13))
                        .foregroundStyle(.secondary)
                    Button {
                        tts.togglePause()
                    } label: {
                        Image(systemName: tts.isPaused ? "play.fill" : "pause.fill")
                            .font(.system(size: 14))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(tts.isPaused ? "继续朗读" : "暂停朗读")
                    Button {
                        tts.stop()
                    } label: {
                        Image(systemName: "stop.fill")
                            .font(.system(size: 14))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("停止朗读")
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(Capsule().fill(Color(.secondarySystemBackground)))
                .padding(.top, 8)
                .padding(.trailing, 12)
            }
        }
        // 点正文里已有划线：弹「删除划线 / 改想法 / 取消」。
        .confirmationDialog(
            "这条划线",
            isPresented: Binding(
                get: { tappedHighlight != nil },
                set: { if !$0 { tappedHighlight = nil } }
            ),
            titleVisibility: .visible
        ) {
            if let tapped = tappedHighlight {
                Button("改想法") {
                    let entry = tapped
                    tappedHighlight = nil
                    editTappedHighlight(entry)
                }
                Button("存为图片") {
                    let entry = tapped
                    tappedHighlight = nil
                    saveTappedHighlightImage(entry, share: false)
                }
                Button("分享图片") {
                    let entry = tapped
                    tappedHighlight = nil
                    saveTappedHighlightImage(entry, share: true)
                }
                Button("删除划线", role: .destructive) {
                    let entry = tapped
                    tappedHighlight = nil
                    Task { await deleteTappedHighlight(entry) }
                }
            }
            Button("取消", role: .cancel) { tappedHighlight = nil }
        } message: {
            if let tapped = tappedHighlight {
                let note = tappedHighlightNote(tapped)
                if note.isEmpty {
                    Text(tapped.text)
                        .lineLimit(3)
                } else {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(note)
                            .lineLimit(6)
                        Text(tapped.text)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                }
            }
        }
        .overlay(alignment: .top) {
            VStack(spacing: 6) {
                if highlightImagePreparing {
                    HStack(spacing: 6) {
                        ProgressView()
                        Text("正在生成划线图片…")
                    }
                    .font(.caption2)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(Capsule())
                }
                if translationBusy || formatBusy {
                    HStack(spacing: 6) {
                        ProgressView()
                        Text(
                            formatBusy
                                ? "正在切换官方格式…"
                                : (translationStatus ?? "正在请求官方翻译…")
                        )
                            .font(.caption2)
                            .lineLimit(2)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(Capsule())
                }
                if let pendingDeleteNotice {
                    HStack(spacing: 6) {
                        Image(systemName: "checkmark.circle")
                        Text(pendingDeleteNotice)
                    }
                    .font(.caption2)
                    .lineLimit(2)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(Capsule())
                } else if !pendingHighlightDeletions.isEmpty {
                    HStack(spacing: 6) {
                        Image(systemName: "icloud.slash")
                        Text(pendingDeletionBanner)
                    }
                    .font(.caption2)
                    .lineLimit(2)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(Capsule())
                }
                if let pendingUploadNotice {
                    HStack(spacing: 6) {
                        Image(systemName: "checkmark.circle")
                        Text(pendingUploadNotice)
                    }
                    .font(.caption2)
                    .lineLimit(2)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(Capsule())
                } else if !pendingUploads.isEmpty {
                    HStack(spacing: 6) {
                        Image(systemName: "icloud.and.arrow.up")
                        Text(pendingUploadBanner)
                    }
                    .font(.caption2)
                    .lineLimit(2)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.secondarySystemBackground))
                    .clipShape(Capsule())
                }
            }
            .padding(.top, 8)
            .allowsHitTesting(false)
        }
        .statusBar(hidden: true)
        .task {
            restoreRememberedFontSize()
            pendingUploads = WereadPendingUploadStore.load()
            await load()
            await flushPendingUploads()
        }
        // 待同步删除意图：前台停留时也周期重试。网络恢复后不需要用户
        // 手动下拉刷新，成功清空队列即可让顶部「待同步」提示消失。
        .task(id: pendingHighlightDeletions.count) {
            guard !pendingHighlightDeletions.isEmpty, !store.cookie.isEmpty else { return }
            var delay: UInt64 = 15_000_000_000
            while !Task.isCancelled, !pendingHighlightDeletions.isEmpty {
                try? await Task.sleep(nanoseconds: delay)
                guard !Task.isCancelled, !pendingHighlightDeletions.isEmpty else { return }
                await refreshNotes()
                delay = min(delay * 2, 120_000_000_000)
            }
        }
        // 待上传笔记同样在阅读页前台周期重试；一次 flush 会覆盖所有 bookId，
        // 不只当前这本。失败只保留队列，不弹阻塞输入框的错误。
        .task(id: pendingUploads.count) {
            guard !pendingUploads.isEmpty, !store.cookie.isEmpty else { return }
            // 固定 15s 短重试，不再倍增到 120s：用户在线时待传项要尽快传完，
            // 倍增退避会让人觉得「联网后也不上传」。守 6S：15s 一次请求很轻。
            let delay: UInt64 = 15_000_000_000
            while !Task.isCancelled, !pendingUploads.isEmpty {
                try? await Task.sleep(nanoseconds: delay)
                guard !Task.isCancelled, !pendingUploads.isEmpty else { return }
                await flushPendingUploads()
            }
        }
        .sheet(isPresented: $showChapters) {
            chapterList
        }
        .sheet(isPresented: $showBookSearch) {
            bookSearchSheet
        }
        // 主页以全屏浮层盖在阅读页之上：阅读页不 dismiss、WKWebView 不销毁，
        // 关掉浮层直接回原书位置、不重载。Router 复用 App 现有导航栈，Home 里
        // 刷/发/跳详情都走原路径，不自造面板。右上角「返回阅读」关闭浮层。
        .fullScreenCover(isPresented: $showHomeOverlay, onDismiss: {
            // 6S 内存紧张时，被浮层盖住的 reader WKWebView 会被系统驱逐，
            // 关闭浮层后自绘 chrome 还在、正文却是一片白。这里延迟一次探针，
            // 只有确认真空白才重建本章，避免正常页面被多余重载。
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) {
                repairBlankReaderIfNeeded()
            }
        }) {
            homeOverlayView
        }
        .sheet(isPresented: $showShareSheet) {
            WereadReaderShareSheet(
                bookTitle: target.book.title,
                initialText: shareDraft,
                // 只翻发帖 sheet 的开关，绝不 dismiss 阅读页或清 nativeTarget，
                // 否则 WKWebView 会重建、正文和进度一起丢。
                onClose: { showShareSheet = false }
            )
        }
        .sheet(isPresented: $showNotes, onDismiss: {
            noteSearchText = ""
            // 点条目 = 跳到书中该划线/想法所在位置（不改内容）；
            // PDF 没有文本层时只按章节跳官方阅读器。
            if let entry = pendingJump {
                pendingJump = nil
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
                    Task { await jumpToNote(entry) }
                }
                return
            }
            if let entry = pendingPDFNoteJump {
                pendingPDFNoteJump = nil
                // sheet 完全收起后再重新呈现 PDF 全屏 cover，避免两个
                // presentation 抢同一个时机导致覆盖层不出现。
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
                    Task { await jumpToNote(entry) }
                }
                return
            }
            // 笔记面板里的条目在面板上层拿不到主视图的编辑浮层，先收面板再编辑；
            // 同时跳到该笔记在书里的位置，并记住原位置供返回。
            guard let entry = pendingEdit else {
                // PDF 用户直接关闭面板（没点条目）时，画布全屏页在打开面板
                // 前已经收起；必须重新呈现，否则底层会永久停在“正在打开”。
                guard isPDF, !showWeb else { return }
                // 把这个延迟动作抽成方法：body 已因多次新增变得很长，
                // 内联闭包（尤其含可选比较）会让 Swift type-check 超时。
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
                    rePresentPDFCanvasIfNeeded()
                }
                return
            }
            pendingEdit = nil
            beginEditing(entry)
            Task { await jumpToNote(entry) }
        }) {
            notesSheet
                .task {
                    await loadOwnReviews()
                    // 打开笔记面板本身也是「进入微读/刷新笔记」的重试时机，
                    // flush 会按 bookId 处理全部待传项，不只当前书。
                    await flushPendingUploads()
                }
        }
        .fullScreenCover(
            isPresented: $showWeb,
            onDismiss: {
                pdfJumpNotice = nil
                guard openNotesAfterPDFClose else { return }
                openNotesAfterPDFClose = false
                // 等全屏 cover 完全收起，再由主视图呈现笔记 sheet。
                DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) {
                    showNotes = true
                }
            }
        ) {
            if isPDF {
                // PDF 正文是官方网页阅读器画的 canvas，没有文本层；改字号只会
                // 让网页重排。这里给整页套一个可缩放画布，双指/按钮都是
                // GPU transform，不注入 CSS、不重绘文本。
                WereadPDFCanvasReader(
                    zoomScale: $pdfZoomScale,
                    canSwitchFormat: formatInfo?.canSwitch == true
                        && formatInfo?.current == .pdf,
                    notice: pdfJumpNotice ?? officialPDFNotice,
                    notesCount: cloudNoteEntries.count,
                    notesLoading: notesLoading,
                    formatBusy: formatBusy,
                    formatMessage: $formatMessage,
                    onSwitchFormat: {
                        Task { await requestFormatSwitch(to: .epub) }
                    },
                    onOpenNotes: {
                        openNotesAfterPDFClose = true
                        showWeb = false
                    },
                    onClose: { showWeb = false }
                ) {
                    WereadReaderView(target: webReaderTarget)
                }
            } else {
                WereadReaderView(target: webReaderTarget)
            }
        }
        .onAppear {
            // 被临时盖住/推入下一层后重新出现时恢复接收滚动消息；
            // 退出只该在真正离开阅读页后短暂忽略迟到消息，不能永久卡死。
            if scenePhase == .active, !showWeb {
                isLeavingReader = false
            }
        }
        .fullScreenCover(isPresented: $showPDFReader) {
            WereadPDFReaderView(
                book: target.book,
                onClose: {
                    showPDFReader = false
                    Task { await saveProgress() }
                    dismiss()
                },
                onSwitchToEbook: {
                    // PDF 阅读页「切换为电子书」：关掉 PDF 页，强制走可重排文本。
                    showPDFReader = false
                    forceTextMode = true
                    Task { await load(force: true) }
                },
                onOpenWeb: {
                    showPDFReader = false
                    showWeb = true
                }
            )
        }
        .onDisappear {
            handleReaderDisappear()
        }
        // 切后台/被系统回收前再落一次；强杀无法拦截，滚动节流和续读
        // 目标落盘才是「读到一半被杀」的主要保障。
        .backportOnChange(of: scenePhase) { _, phase in
            if phase == .active {
                isLeavingReader = false
                // 只算前台时间：回前台重新起锚点，不补后台停留的秒数。
                startReadingTimer()
                pendingUploads = WereadPendingUploadStore.load()
                // 切前台是「网络恢复」的主要时机：直接 flush 待传队列，
                // 不只刷索引。之前只 refreshNotes，索引拉取失败时 flush
                // 根本不跑，待传项就一直挂着「联网后自动上传」不动。
                if !pendingUploads.isEmpty {
                    Task { await flushPendingUploads() }
                }
                if !pendingHighlightDeletions.isEmpty {
                    Task { await refreshNotes() }
                }
            } else {
                isLeavingReader = true
                stopReadingTimer()
                persistLocalProgress()
                Task { await saveProgress() }
            }
        }
        .backportOnChange(of: showWeb) { _, shown in
            // 进了官方网页阅读器就交给它自己计时，避免两边同时上报。
            if shown {
                isLeavingReader = true
                stopReadingTimer()
                persistLocalProgress()
                Task { await saveProgress() }
            } else {
                isLeavingReader = false
                pdfZoomScale = 1
                startReadingTimer()
            }
        }
        .alert(
            "翻译（实验）",
            isPresented: Binding(
                get: { translationMessage != nil },
                set: { if !$0 { translationMessage = nil } }
            )
        ) {
            Button("好", role: .cancel) {}
        } message: {
            Text(translationMessage ?? "")
        }
        .alert(
            "切换格式",
            isPresented: Binding(
                // PDF 画布自己也会弹同一个 alert；只有画布不在屏幕上时
                // 才由外层兜底，避免两处同时呈现，也别因为 isPDF 吞掉提示。
                get: { formatMessage != nil && !(isPDF && showWeb) },
                set: { if !$0 { formatMessage = nil } }
            )
        ) {
            Button("好", role: .cancel) {}
        } message: {
            Text(formatMessage ?? "")
        }
        .alert(
            "划线未同步",
            isPresented: Binding(
                get: { highlightSyncMessage != nil },
                set: { if !$0 { highlightSyncMessage = nil } }
            )
        ) {
            Button("好", role: .cancel) {}
        } message: {
            Text(highlightSyncMessage ?? "")
        }
        .alert(
            "存图失败",
            isPresented: Binding(
                get: { highlightImageError != nil },
                set: { if !$0 { highlightImageError = nil } }
            )
        ) {
            Button("好", role: .cancel) {}
        } message: {
            Text(highlightImageError ?? "")
        }
    }

    /// PDF 直接给官方 `/web/reader/<hash>`，不再先落到网页书架自动点书。
    /// 非 PDF 保持原来的书架兜底，避免改掉已有的阅读器地址处理逻辑。
    private var webReaderTarget: WereadReaderTarget {
        if let webURLOverride, !webURLOverride.isEmpty {
            return WereadReaderTarget(
                url: webURLOverride,
                title: target.book.title,
                bookId: target.book.id,
                needsJump: false,
                isPDF: isPDF
            )
        }
        if isPDF,
           let url = WereadService.shared.readerURLString(bookId: target.book.id)
        {
            return WereadReaderTarget(
                url: url,
                title: target.book.title,
                bookId: target.book.id,
                needsJump: false,
                isPDF: true
            )
        }
        return WereadReaderTarget(
            url: "https://weread.qq.com/web/shelf",
            title: target.book.title,
            bookId: target.book.id,
            needsJump: true
        )
    }

    // MARK: - 页面

    private var reader: some View {
        // 记住生成这个 reader 时的加载代次；`onReady` 是 escaping 闭包，
        // 会晚于翻章触发，代次不一致就说明是上一章的渲染完成。
        let token = loadToken
        let chapterUid = current?.uid ?? 0
        let reply = noteReply
        return WereadChapterWebView(
            html: html,
            baseURL: URL(string: "https://weread.qq.com/"),
            cookie: store.cookie,
            probe: webViewProbe,
            isDark: colorScheme == .dark,
            fontSize: fontSize,
            translationVisible: translationVisible,
            autoPager: autoPager,
            // 面板打开或自动翻页进行中都视为「导读可见」：用户一点颜色就立刻
            // 在阅读位置看到导读带（点「无」立即消失），不会以为又是摆设。
            autoPaging: autoPager.isRunning || showAutoPager,
            guideColorIndex: autoPager.guideColor,
            readerBackground: readerBackground,
            readerFont: readerFont,
            highlights: currentHighlights,
            deletions: currentHighlightDeletions,
            onHighlight: { item in
                guard let chapter = current else { return }
                acknowledgeHighlightRecreated(item, chapterUid: chapter.uid)
                var list = highlights[chapter.uid] ?? []
                if let position = list.firstIndex(where: { $0.id == item.id }) {
                    list[position] = item
                } else {
                    list.append(item)
                }
                highlights[chapter.uid] = list

                // 新划线/想法只进内存并上传云端，不再写本机 UserDefaults。
                // 未登录或上传失败时只在本次会话可见，必须明确提示，不能
                // 把「看得见」当成「已同步」。
                let bookId = target.book.id
                let cookie = store.cookie
                let chapterUid = chapter.uid
                let chapterIdx = chapter.index
                guard !cookie.isEmpty else {
                    let line =
                        "划线仅保留在会话内，未登录未上传 book=\(bookId) " +
                        "chapter=\(chapterUid)"
                    WereadService.screenDiag(line)
                    FlareDiagnostics.shared.record(.weread, "ERR", line)
                    highlightSyncMessage =
                        "未登录微信读书，刚做的划线/想法只保留在本次阅读里，" +
                        "不会写入本机；登录后请重新划线。"
                    return
                }
                let token = loadToken
                let uploadKey = "\(chapterUid):\(item.id)"
                inFlightHighlightUploadIDs.insert(uploadKey)
                Task { @MainActor in
                    let ok = await WereadService.shared.uploadHighlight(
                        bookId: bookId,
                        chapterUid: chapterUid,
                        chapterIdx: chapterIdx,
                        range: item.range ?? "",
                        markText: item.text,
                        note: item.note,
                        cookie: cookie
                    )
                    inFlightHighlightUploadIDs.remove(uploadKey)
                    guard ok else {
                        if enqueuePendingUpload(
                            bookId: bookId,
                            chapterUid: chapterUid,
                            chapterIdx: chapterIdx,
                            range: item.range ?? "",
                            markText: item.text,
                            note: item.note,
                            reviewId: nil
                        ) {
                            highlightSyncMessage = nil
                            showPendingUploadNotice("已暂存，联网后自动上传")
                        } else {
                            highlightSyncMessage =
                                "划线/想法没有同步到微信读书云端。这条内容缺少" +
                                "可重试的位置信息；请检查登录或网络后重新划线。"
                        }
                        return
                    }
                    // 上传成功后重新拉云端索引，让笔记面板立刻以服务端为准。
                    guard token == loadToken else { return }
                    removePendingUploadsMatching(
                        bookId: bookId,
                        chapterUid: chapterUid,
                        reviewId: nil,
                        text: item.text,
                        range: item.range ?? "",
                        note: item.note,
                        matchAnyNote: true
                    )
                    await refreshNotes()
                }
            },
            onHighlightStart: { value, offset in
                guard token == self.loadToken, !isLeavingReader else { return }
                // 划线会改正文 DOM 并触发重排；用改 DOM 前取样并随消息
                // 送来的位置先同步落本机，即使随后排版异常或立即退出，
                // 也不会退回本章开头。
                let fraction = min(max(value, 0), 1)
                let position = max(offset, 0)
                if position > 0 || fraction > 0.001 {
                    scrollFraction = fraction
                    scrollOffset = position
                    if let chapter = current, chapter.uid == chapterUid {
                        rememberGoodProgress(
                            chapter: chapter,
                            offset: position,
                            fraction: fraction
                        )
                    }
                }
                persistLocalProgress()
            },
            onHighlightTap: { id, text, note, range in
                guard token == self.loadToken else { return }
                // 用 id / 原文对回云端条目，带上章信息，删除时才知道删哪条。
                let entry = WereadHighlight(
                    id: id,
                    text: text,
                    note: note,
                    range: range.isEmpty ? nil : range
                )
                tappedHighlight = WereadNoteRequest(
                    text: text,
                    entry: entry,
                    reviewId: nil,
                    chapterUid: chapterUid,
                    chapterIdx: current?.index ?? 0,
                    isEditing: true
                )
            },
            onScroll: { value, offset in
                // 旧页面的 pagehide / 迟到的滚动消息不能覆盖新章节的位置。
                guard token == self.loadToken, !isLeavingReader else { return }
                let fraction = min(max(value, 0), 1)
                let position = max(offset, 0)
                scrollFraction = fraction
                scrollOffset = position
                chapterReady = true
                // 有章节只靠滚动就绪（没走加载成功分支）时，也把阅读计时带起来。
                startReadingTimer()
                // 能收到滚动消息说明用户已经接管位置（恢复阶段 JS 不报）。
                hasReadingPosition = true
                if let chapter = current, chapter.uid == chapterUid {
                    rememberGoodProgress(
                        chapter: chapter,
                        offset: position,
                        fraction: fraction
                    )
                }
                // 滚动中每 2 秒落一次本机；正常退出仍由 saveProgress 兜底。
                let now = Date().timeIntervalSince1970
                if chapterUid > 0, now - lastCachedAt > 2 {
                    lastCachedAt = now
                    store.cacheProgress(
                        bookId: target.book.id,
                        chapterUid: chapterUid,
                        offset: position,
                        percent: Int(fraction * 100)
                    )
                }
            },
            onChapterLink: { href, text in
                // 章节 HTML 里的 partNNNN.html 相对链接在 loadHTMLString 的
                // 站点根基址下会变成 404。能对上目录就按目录跳章，对不上
                // 就弹目录让用户自己选，绝不让 WebView 去请求那个假地址。
                guard token == self.loadToken else { return }
                handleChapterLink(text, href: href)
            },
            onAnnotationLink: { href, text in
                // 正文里批注/想法/高亮的蓝色可点元素指向 /web/review/...
                // 或相对伪地址时也不该真的导航，统一落到笔记面板。
                guard token == self.loadToken else { return }
                handleAnnotationLink(text, href: href)
            },
            onToggleFullscreen: {
                // 官方 App 语义：调出上/下栏的同时暂停自动翻页；收起栏位后继续。
                // 只绑在「调出栏位」的这次点击上，不做长按/双击副作用。
                let willHideChrome = !immersive
                withAnimation(.easeInOut(duration: 0.2)) {
                    immersive.toggle()
                }
                if willHideChrome {
                    autoPager.resumeFromChromePause()
                } else {
                    autoPager.pauseForChrome()
                }
            },
            onSelection: { text in
                // 只缓存最近一次选句；不改工具条、不加状态刷新。
                guard token == self.loadToken, !text.isEmpty else { return }
                shareSelection.text = text
                shareSelection.chapterUid = chapterUid
            },
            onCopyText: { text in
                guard token == self.loadToken, !text.isEmpty else { return }
                UIPasteboard.general.string = text
                showCopyNotice("已拷贝选中文字", offerHome: false)
            },
            onShareText: { text in
                guard token == self.loadToken, !text.isEmpty else { return }
                // 只复制到剪贴板；给「去主页」入口，由用户自己粘贴到
                // 主页/某条串的评论区，绝不自动发帖。
                UIPasteboard.general.string = text
                showCopyNotice("已复制，去主页粘贴分享", offerHome: true)
            },
            onInfo: { message in
                guard token == self.loadToken else { return }
                showCopyNotice(message, offerHome: false)
            },
            noteReply: reply,
            onNoteRequest: { text in
                // 浮层已经开着时忽略重复请求，避免 JS 的待处理选区被覆盖。
                guard noteRequest == nil, !text.isEmpty else { return }
                noteDraft = ""
                noteSaving = false
                noteError = nil
                noteRequest = WereadNoteRequest(text: text)
            },
            onNoteReplyApplied: {
                if noteReply != nil { noteReply = nil }
            },
            onNoteApplyFailed: { text in
                guard token == self.loadToken else { return }
                self.handleNoteApplyFailed(text)
            },
            scrollRequest: scrollRequest,
            onScrollApplied: {
                // 请求已经交给 WebView，清掉，避免下次 updateUIView 重复滚。
                guard token == self.loadToken else { return }
                if scrollRequest != nil { scrollRequest = nil }
            },
            onReady: {
                // 只认当前这一次加载的渲染完成：翻章时旧页面的 ready
                // 不应该把新章节的 loading 提前关掉。
                guard token == self.loadToken else { return }
                loading = false
                // 空白重建后按重建前记下的位置回到原文处，不让用户重新找。
                if let target = repairRestore {
                    repairRestore = nil
                    scrollRequest = target
                }
            },
            onTranslationCount: { count in
                // 旧页面迟到的节点数不能覆盖新章节的统计。
                guard token == self.loadToken else { return }
                translationNodeCount = count
            }
        )
    }

    /// PDF 官方网页页的同步能力提示。
    ///
    /// 这一页是官方 WKWebView，正文只画在 canvas 上，Flare 不注入文本层，
    /// 也不能在 canvas 上渲染 Flare 高亮。云端笔记索引仍可从
    /// `bookmarklist` / `review/list` 读取，在「笔记」入口里查看；但没有
    /// 字符偏移，只能按 chapterUid 定位到章首。
    private var officialPDFNotice: String? {
        guard isPDF else { return nil }
        guard let info = formatInfo else {
            return "PDF canvas 无文本层：Flare 不能在这里渲染或点选文字高亮；" +
                "云端笔记可在「笔记」里查看，定位只能到章首。"
        }
        if info.current == .epub {
            return "已确认是电子书格式，但原生阅读器没有载入；请返回重试。"
        }
        if info.canSwitch {
            return "当前是 PDF canvas：Flare 不能把网页划线映射到文字位置；" +
                "云端笔记可在「笔记」查看，跳转只到章首。切为电子书后可按原文精确定位。"
        }
        if !formatConfirmedOnline {
            return "当前按 PDF 打开，格式尚未确认：canvas 没有文字层，" +
                "Flare 不能渲染文字高亮；云端笔记可在「笔记」查看，定位只到章首。" +
                "若官方 App 里有电子书版，切换后可按原文精确定位。"
        }
        return "纯 PDF 无文本层：官方没有可切换的电子书版。" +
            "Flare 不在 canvas 上伪造文字高亮；云端笔记可在「笔记」查看，定位只到章首。"
    }

    private var topBar: some View {
        HStack(spacing: 10) {
            Button {
                isLeavingReader = true
                persistLocalProgress()
                Task { await saveProgress() }
                dismiss()
            } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 16, weight: .semibold))
                    .frame(width: 36, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("返回书架")

            VStack(alignment: .leading, spacing: 1) {
                Text(target.book.title)
                    .font(.system(size: 11))
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                Text(isPDF ? "PDF · 网页版阅读" : (current?.title ?? "正在打开…"))
                    .font(.system(size: 14, weight: .semibold))
                    .lineLimit(1)
            }

            Spacer(minLength: 4)

            if isPDF {
                Button {
                    showWeb = true
                } label: {
                    Image(systemName: "safari")
                        .font(.system(size: 16, weight: .semibold))
                        .frame(width: 36, height: 36)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("网页版阅读器")
            } else {
                fontSizeControls

                // 阅读进度：百分比 / 读完时间 / 时长 / 笔记 + 滑条 + 明细。
                Button {
                    showProgressPanel.toggle()
                } label: {
                    Image(systemName: "chart.bar")
                        .font(.system(size: 15, weight: .semibold))
                        .frame(width: 34, height: 36)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("阅读进度")

                // 从笔记跳到文段后，给用户一条回原阅读位置的路径（微信读书行为）。
                if !noteReturnStack.isEmpty {
                    Button {
                        Task { await returnFromNote() }
                    } label: {
                        Image(systemName: "arrow.uturn.backward.circle")
                            .font(.system(size: 16, weight: .semibold))
                            .frame(width: 36, height: 36)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("返回原阅读位置")
                }

                // 顶栏右侧放大镜 = 搜索本书（原目录按钮的位置）。
                Button {
                    showBookSearch = true
                } label: {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 15, weight: .semibold))
                        .frame(width: 36, height: 36)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("搜索本书")

            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 4)
        .background(.ultraThinMaterial)
    }

    /// 主页浮层内容。抽成属性减轻 body 的 type-check 负担
    /// （整条 body modifier 链过长会让 Swift 编译器超时）。
    @ViewBuilder
    private var homeOverlayView: some View {
        // 「返回阅读」放**右上角**、导航栏编辑按钮左侧：左上角要留给
        // Home 自带的「多账号切换」（navigationBarLeading 头像按钮），
        // 之前放左上会盖住它、用户点不到多账号。
        // 用 trailing 76 让胶囊右边缘与编辑按钮左边缘留约 30pt（6S compact
        // 下右上只有一个编辑按钮，宽约 30pt + 16 边距），横向排开、热区不重叠。
        ZStack(alignment: .topTrailing) {
            Router { onNavigate in
                Route.home.view(
                    // 发帖类 route 拦截到浮层自己的 sheet：在浮层内真正
                    // 打开 Compose 编辑页（能选账号/写内容/可见性/发出去）。
                    onNavigate: { route in
                        if Self.isComposeRoute(route) {
                            overlayComposeRoute = route
                        } else {
                            onNavigate(route)
                        }
                    },
                    goBack: { showHomeOverlay = false }
                )
            }
            // 顶部给「阅读」胶囊预留高度（≈胶囊 34 + 上边距 8），让第一帖正文从胶囊下方开始，
            // 胶囊只悬在这条留白带里、不再压住第一条帖子的正文（用户图二红圈）。
            .safeAreaInset(edge: .top, spacing: 0) {
                Color.clear.frame(height: 42)
            }
            // 只用胶囊自身大小做热区，绝不铺满——铺满会把整屏变成
            // 「点哪都退出阅读」的误触陷阱。
            Button {
                showHomeOverlay = false
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "book.closed")
                        .font(.system(size: 13, weight: .semibold))
                    Text("阅读")
                        .font(.system(size: 12, weight: .medium))
                }
                .foregroundStyle(.primary)
                .padding(.horizontal, 10)
                .frame(height: 34)
                .background(Capsule().fill(Color(.secondarySystemBackground)))
            }
            .buttonStyle(.plain)
            .accessibilityLabel("返回阅读")
            // 顶栏被上滑隐藏时，这个胶囊一起收起、并停止命中，避免横亘在视频/正文上（用户截图 206f2844）。
            .opacity(overlayChromeHidden ? 0 : 1)
            .allowsHitTesting(!overlayChromeHidden)
            .padding(.trailing, 76)
            .padding(.top, 8)
        }
        .sheet(item: $overlayComposeRoute) { route in
            overlayComposeView(route)
        }
        .onReceive(NotificationCenter.default.publisher(for: ScrollChromeHider.visibilityChanged)) { note in
            let hidden = (note.userInfo?["hidden"] as? Bool) ?? false
            if overlayChromeHidden != hidden { overlayChromeHidden = hidden }
        }
    }

    /// 浮层内发帖编辑页视图。抽成方法减轻 body 的 type-check 负担。
    @ViewBuilder
    private func overlayComposeView(_ route: Route) -> some View {
        NBNavigationStack {
            route.view(
                onNavigate: { _ in },
                goBack: { overlayComposeRoute = nil }
            )
        }
    }

    /// 主页浮层里要拦截到浮层内 sheet 打开的发帖类 route。
    /// 与 Router.isSheetRoute 的 compose 分支保持一致，避免漏掉某种发帖入口。
    private static func isComposeRoute(_ route: Route) -> Bool {
        switch route {
        case .composeNew, .composeCrossPost, .composeDraft,
             .composeQuote, .composeReply, .composeVVOReplyComment:
            return true
        default:
            return false
        }
    }

    /// 选区「拷贝/分享」后的轻提示。分享只把文字写进剪贴板，
    /// 「去主页」只是打开浮层让用户自己粘贴，绝不自动发帖。
    private func showCopyNotice(_ message: String, offerHome: Bool) {
        copyNotice = message
        copyNoticeOffersHome = offerHome
        Task {
            try? await Task.sleep(nanoseconds: 2_600_000_000)
            copyNotice = nil
            copyNoticeOffersHome = false
        }
    }

    /// 左下 / 右下的单字翻章按钮：48pt 触控区，44pt 可见圆钮。
    /// 纸色实底 + 墨色字，方向箭头只做轻提示；不用材质、模糊或重阴影。
    private func pageTurnButton(
        title: String,
        systemImage: String,
        accessibilityLabel: String,
        enabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            VStack(spacing: -1) {
                Image(systemName: systemImage)
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(pageTurnInk.opacity(0.62))
                Text(title)
                    .font(.system(size: 16, weight: .medium, design: .serif))
                    .foregroundStyle(pageTurnInk)
            }
            .frame(width: 48, height: 48)
            .background(
                Circle()
                    .fill(pageTurnSurface)
                    .frame(width: 44, height: 44)
            )
            .overlay(
                Circle()
                    .strokeBorder(pageTurnInk.opacity(0.16), lineWidth: 0.75)
                    .frame(width: 44, height: 44)
            )
            .shadow(color: .black.opacity(0.06), radius: 2, y: 1)
            .contentShape(Circle())
        }
        .buttonStyle(PageTurnButtonStyle())
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.4)
        .accessibilityLabel(accessibilityLabel)
    }

    /// 翻章按钮的纸色与墨色。比纯系统灰更柔和，深色模式也不发白。
    private var pageTurnInk: Color {
        colorScheme == .dark
            ? Color(red: 0.88, green: 0.85, blue: 0.78)
            : Color(red: 0.30, green: 0.27, blue: 0.22)
    }

    private var pageTurnSurface: Color {
        colorScheme == .dark
            ? Color(red: 0.16, green: 0.15, blue: 0.13)
            : Color(red: 0.96, green: 0.95, blue: 0.92)
    }

    /// 笔记面板关闭后，PDF 画布页如果之前被收起就重新呈现。
    /// 从 body 抽出来：内联闭包里的可选比较会让 Swift type-check 超时。
    private func rePresentPDFCanvasIfNeeded() {
        guard isPDF, !showWeb else { return }
        if case .some = pendingPDFNoteJump { return }
        if case .some = pendingEdit { return }
        showWeb = true
    }

    /// 离开阅读页的收尾：抽成方法，避免把一堆语句堆在 body 的 .onDisappear
    /// 闭包里让 Swift 编译器 type-check 超时（body 已因数次新增变得很长）。
    private func handleReaderDisappear() {
        isLeavingReader = true
        translationTask?.cancel()
        stopReadingTimer()
        // 离开阅读页停掉朗读，别让声音在后台继续（6S 硬约束）。
        WereadTTSPlayer.shared.stop()
        // 先同步落本机再上报：上报要等网络，进程可能先被挂起/回收，
        // 不能把「退出前的最后一段位置」押在异步任务一定跑完上。
        persistLocalProgress()
        Task { await saveProgress() }
        // 离开阅读页顺手回收网页缓存（书页图片/字体每章都进 cache）；只清缓存，
        // 不动 cookie/localStorage 登录态，且 30 分钟节流，避免反复打 IO。
        MediaCacheMaintenance.trimWebCachesAfterReaderExit()
    }

    /// 主页浮层关闭后检查正文：只有确认真空白才重建当前这一章。
    /// 不常驻第二份 WebView（6S 内存约束），也不重新请求章节接口——复用内存里的 html。
    private func repairBlankReaderIfNeeded() {
        guard !isPDF, !html.isEmpty else { return }
        guard let webView = webViewProbe.webView else { return }
        let chapterUid = current?.uid ?? 0
        let offset = scrollOffset
        let fraction = scrollFraction
        let htmlSnapshot = html
        WereadChapterWebView.isContentBlank(webView) { blank in
            guard blank else { return }
            Task { @MainActor in
                // 探针是异步的：期间可能已经翻章/重建/退出，全部要放弃这次修复。
                guard !isPDF, !html.isEmpty, html == htmlSnapshot,
                      (current?.uid ?? 0) == chapterUid,
                      webRepairCount < 3
                else { return }
                webRepairCount += 1
                repairRestore = WereadScrollTarget(offset: offset, fraction: fraction)
                webRepairToken += 1
                let line = "reader blank after home overlay: rebuild chapter=\(chapterUid) " +
                    "offset=\(offset) fraction=\(String(format: "%.4f", fraction)) " +
                    "attempt=\(webRepairCount)"
                WereadService.screenDiag(line)
                FlareDiagnostics.shared.record(.weread, "WARN", line)
            }
        }
    }

    /// 自动翻页一键开/关（底部按钮与「书架」菜单共用同一条路径）。
    /// 开的时候用当前档位直接跑，并把档位/方向播报出来，用户不用进面板确认。
    private func toggleAutoPager() {
        if autoPager.isRunning {
            autoPager.stop()
            showCopyNotice("自动翻页已关闭", offerHome: false)
            return
        }
        if autoPager.pausedByChrome {
            autoPager.resumeFromChromePause()
        } else {
            autoPager.start()
        }
        let direction = autoPager.vertical ? "上下滚动" : "左右翻页"
        let speed = String(format: "%.1f", autoPager.speed)
        showCopyNotice(
            "自动翻页已开始（\(speed) 档 · \(direction)）；调速在「书架 → 自动翻页设置」",
            offerHome: false
        )
    }

    /// 自动翻页到达章末：翻下一章；最后一章停下（不空转）。
    private func handleAutoPagerReachedEnd() {
        guard let chapter = current else { return }
        let next = chapter.index + 1
        guard next < chapters.count else { return }
        Task { await open(next) }
    }

    /// 自动翻页面板（照官方底部浮层）：速度三档 / 翻页方式 / 划线导读 / 开关。
    ///
    /// 只驱动 `WereadAutoPager` 的定时器，本身不做任何渲染；滑条/分段改变
    /// 时重建定时器，6S 上开销就是一次 Timer 替换。
    private var autoPagerPanel: some View {
        VStack(spacing: 14) {
            HStack {
                Button {
                    showAutoPager = false
                } label: {
                    Image(systemName: "chevron.down")
                        .font(.system(size: 15, weight: .semibold))
                        .frame(width: 30, height: 30)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("收起自动翻页面板")
                Spacer()
                Text("自动翻页")
                    .font(.system(size: 15, weight: .semibold))
                Spacer()
                Color.clear.frame(width: 30, height: 30)
            }
            .padding(.horizontal, 14)
            .padding(.top, 10)

            // 速度：慢 —— 1.0 / 1.5 / 2.0 / 2.5 / 3.0 —— 快
            VStack(spacing: 4) {
                HStack(spacing: 8) {
                    Text("慢")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                    Slider(
                        value: Binding(
                            get: { autoPager.speed },
                            set: { newValue in
                                autoPager.speed = newValue
                                autoPager.restartIfNeeded()
                            }
                        ),
                        in: 1.0...3.0,
                        step: 0.5
                    )
                    Text("快")
                        .font(.system(size: 12))
                        .foregroundStyle(.secondary)
                }
                HStack {
                    ForEach([1.0, 1.5, 2.0, 2.5, 3.0], id: \.self) { value in
                        Text(String(format: "%.1f", value))
                            .font(.system(size: 11, weight: autoPager.speed == value ? .semibold : .regular))
                            .foregroundStyle(autoPager.speed == value ? Color.primary : Color.secondary)
                        if value != 3.0 { Spacer() }
                    }
                }
                .padding(.horizontal, 22)
            }
            .padding(.horizontal, 14)

            // 翻页方式
            HStack {
                Text("翻页方式")
                    .font(.system(size: 13))
                Spacer()
                Picker(
                    "",
                    selection: Binding(
                        get: { autoPager.vertical },
                        set: { newValue in
                            autoPager.vertical = newValue
                            autoPager.restartIfNeeded()
                        }
                    )
                ) {
                    Text("左右翻页").tag(false)
                    Text("上下翻页").tag(true)
                }
                .pickerStyle(.segmented)
                .frame(width: 168)
            }
            .padding(.horizontal, 14)

            // 划线导读：无 + 五色
            HStack {
                Text("划线导读")
                    .font(.system(size: 13))
                Spacer()
                HStack(spacing: 9) {
                    Button {
                        autoPager.guideColor = 0
                    } label: {
                        Text("无")
                            .font(.system(size: 12))
                            .foregroundStyle(autoPager.guideColor == 0 ? Color.primary : Color.secondary)
                            .frame(width: 24, height: 24)
                            .overlay(
                                Circle().strokeBorder(
                                    autoPager.guideColor == 0 ? Color.primary : Color.clear,
                                    lineWidth: 1.5
                                )
                            )
                    }
                    .buttonStyle(.plain)
                    ForEach(Array(Self.guidePalette.enumerated()), id: \.offset) { index, color in
                        Button {
                            autoPager.guideColor = index + 1
                        } label: {
                            Circle()
                                .fill(color)
                                .frame(width: 20, height: 20)
                                .overlay(
                                    Circle().strokeBorder(
                                        autoPager.guideColor == index + 1 ? Color.primary : Color.clear,
                                        lineWidth: 1.5
                                    )
                                )
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("划线导读颜色 \(index + 1)")
                    }
                }
            }
            .padding(.horizontal, 14)

            Button {
                if autoPager.isRunning {
                    autoPager.stop()
                } else {
                    autoPager.start()
                }
            } label: {
                Text(autoPager.isRunning ? "关闭自动翻页" : "开始自动翻页")
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(Color.accentColor)
                    .frame(maxWidth: .infinity)
                    .frame(height: 34)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .padding(.bottom, 12)
        }
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(Color(.secondarySystemBackground))
        )
        .padding(.horizontal, 6)
        .padding(.bottom, 6)
        .transition(.move(edge: .bottom))
    }

    // MARK: - 搜索本书

    /// 一条搜索命中：章节 + 命中附近的原文片段（关键词位置用于高亮）。
    private struct WereadBookSearchHit: Identifiable {
        let chapterUid: Int
        let chapterIndex: Int
        let chapterTitle: String
        let snippet: String
        /// 命中在「章内纯文本」里的绝对偏移（用于点结果后跳到该位置）。
        let chapterOffset: Int
        let range: NSRange
        var id: String { "\(chapterUid)-\(chapterOffset)" }
    }

    /// 从章节 HTML 里剥出可读纯文本（只保留 wr-content 里的正文）。
    private static func plainText(from html: String) -> String {
        guard let start = html.range(of: "<div id=\"wr-content\">"),
              let end = html.range(of: "</div>", range: start.upperBound..<html.endIndex)
        else { return "" }
        var body = String(html[start.upperBound..<end.lowerBound])
        // 换块级标签为换行，剥掉其余标签，解最常见实体。
        body = body.replacingOccurrences(of: "<br\\s*/?>", with: "\n", options: .regularExpression)
        body = body.replacingOccurrences(of: "</(p|div|h[1-6]|li)>", with: "\n", options: .regularExpression)
        body = body.replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
        body = body.replacingOccurrences(of: "&nbsp;", with: " ")
        body = body.replacingOccurrences(of: "&amp;", with: "&")
        body = body.replacingOccurrences(of: "&lt;", with: "<")
        body = body.replacingOccurrences(of: "&gt;", with: ">")
        body = body.replacingOccurrences(of: "&quot;", with: "\"")
        return body
    }

    /// 全书搜索：逐章取正文（用已有缓存优先），命中就记片段；最多取 20 章，
    /// 避免一次把整本书正文读进内存（6S 硬约束）。搜到指定条数即停。
    private func searchBook(keyword: String) async {
        let trimmed = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            bookSearchResults = []
            bookSearchDone = false
            return
        }
        bookSearching = true
        bookSearchDone = false
        bookSearchResults = []
        let needle = trimmed as NSString
        var hits: [WereadBookSearchHit] = []
        // 去重集合：同一章同一位置、或完全相同的片段只保留一条，
        // 避免同一 snippet 重复刷屏（用户截图 6 条全一样就是这个原因）。
        var seenKeys = Set<String>()
        var seenSnippets = Set<String>()
        let maxChapters = min(chapters.count, 20)
        for position in 0..<maxChapters {
            if Task.isCancelled { break }
            let chapter = chapters[position]
            // 缓存里有正文就直接用，没有才取这一章；不整本预取。
            let raw: String
            if let cached = cache[chapter.uid] {
                raw = cached
            } else if let content = try? await store.content(bookId: target.book.id, chapterUid: chapter.uid) {
                raw = WereadReaderHTML.wrap(content, dark: colorScheme == .dark)
                rememberInCache(chapter.uid, raw)
            } else {
                continue
            }
            let plain = Self.plainText(from: raw) as NSString
            var searchStart = 0
            while searchStart + needle.length <= plain.length {
                let found = plain.range(of: trimmed, options: [.caseInsensitive], range: NSRange(location: searchStart, length: plain.length - searchStart))
                if found.location == NSNotFound { break }
                let contextStart = max(0, found.location - 24)
                let contextLen = min(plain.length - contextStart, needle.length + 48)
                let snippet = plain.substring(with: NSRange(location: contextStart, length: contextLen))
                let key = "\(chapter.uid)-\(found.location)"
                let perChapter = hits.filter { $0.chapterUid == chapter.uid }.count
                if !seenKeys.contains(key), !seenSnippets.contains(snippet), perChapter < 4 {
                    seenKeys.insert(key)
                    seenSnippets.insert(snippet)
                    hits.append(WereadBookSearchHit(
                        chapterUid: chapter.uid,
                        chapterIndex: chapter.index,
                        chapterTitle: chapter.title,
                        snippet: snippet,
                        chapterOffset: found.location,
                        range: NSRange(location: found.location - contextStart, length: needle.length)
                    ))
                }
                searchStart = found.location + needle.length
                if hits.count >= 40 { break }
            }
            if hits.count >= 40 { break }
        }
        bookSearchResults = hits
        bookSearching = false
        bookSearchDone = true
    }

    // MARK: - 阅读背景（默认跟随系统）

    private static let backgroundKey = "weread.readerBackground"
    private static let backgroundLockedKey = "weread.readerBackgroundLocked"

    /// 系统外观 → 默认背景：深色=夜间，浅色=纸白。只映射这两种，
    /// 米黄/护眼绿是用户主动选的，系统不会替他选。
    private static func systemBackground(_ scheme: ColorScheme) -> WereadReaderBackground {
        scheme == .dark ? .night : .paper
    }

    /// 进书时：读用户是否手动锁定过。锁定→尊重其选择；没锁→按当前系统主题。
    /// 只动背景这一个设置，字号/行距/翻页等一概不碰。
    private func applyInitialReaderBackground() {
        let defaults = UserDefaults.standard
        let locked = defaults.bool(forKey: Self.backgroundLockedKey)
        readerBackgroundLocked = locked
        if locked,
           let raw = defaults.object(forKey: Self.backgroundKey) as? Int,
           let saved = WereadReaderBackground(rawValue: raw)
        {
            readerBackground = saved
        } else {
            readerBackground = Self.systemBackground(colorScheme)
        }
    }

    /// 用户手动选背景：记下来并锁定，之后系统切主题也不再覆盖。
    private func selectReaderBackground(_ value: WereadReaderBackground) {
        readerBackground = value
        readerBackgroundLocked = true
        UserDefaults.standard.set(value.rawValue, forKey: Self.backgroundKey)
        UserDefaults.standard.set(true, forKey: Self.backgroundLockedKey)
    }

    // MARK: - 阅读进度

    /// 全书总字数（按章字数累加；缺失按 1 算，避免除零）。
    private var bookTotalWords: Int {
        max(chapters.reduce(0) { $0 + max($1.wordCount, 1) }, 1)
    }

    /// 已读字数：已过章节的全字数 + 当前章按滚动比例折算。
    private var bookReadWords: Double {
        guard let cur = current else { return 0 }
        let before = chapters
            .filter { $0.index < cur.index }
            .reduce(0) { $0 + max($1.wordCount, 1) }
        let inChapter = Double(max(cur.wordCount, 1)) * min(max(scrollFraction, 0), 1)
        return Double(before) + inChapter
    }

    private var bookFraction: Double {
        min(max(bookReadWords / Double(bookTotalWords), 0), 1)
    }

    private var bookPercentText: String {
        "\(Int((bookFraction * 100).rounded()))%"
    }

    /// 剩余时间估算：已读时长 ÷ 已读比例 × 剩余比例。
    /// 样本太小时不给数字（避免 1% 就读出「约 300 小时」这种乱报）。
    private var remainingReadText: String {
        let fraction = bookFraction
        let seconds = readingClock.seconds
        guard fraction > 0.02, seconds >= 60 else { return "继续读一会再估算" }
        let remain = Double(seconds) / fraction * (1 - fraction)
        if remain >= 3600 {
            return "约 \(Int((remain / 3600).rounded())) 小时后读完"
        }
        return "约 \(max(Int((remain / 60).rounded()), 1)) 分钟后读完"
    }

    private var readingMinutesText: String {
        let minutes = readingClock.seconds / 60
        return minutes >= 1 ? "\(minutes) 分钟" : "不足 1 分钟"
    }

    /// 阅读进度面板：照官方底部那块（百分比/读完时间/时长/笔记 + 滑条 + 明细）。
    /// 纯本地计算 + 已有数据，不额外请求接口、不轮询。
    private var readingProgressPanel: some View {
        VStack(spacing: 14) {
            HStack(alignment: .top, spacing: 0) {
                progressStat(value: bookPercentText, caption: remainingReadText)
                progressDivider
                progressStat(value: readingMinutesText, caption: "阅读时长")
                progressDivider
                progressStat(value: "\(cloudNoteEntries.count) 条", caption: "笔记")
            }
            .padding(.horizontal, 12)
            .padding(.top, 16)

            HStack(spacing: 8) {
                Button {
                    let target = max((current?.index ?? 0) - 1, 0)
                    Task { await open(target) }
                } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 13, weight: .semibold))
                        .frame(width: 30, height: 30)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("上一章")

                // 拖动中只更新临时值，松手才跳章——避免拖一次连翻十几章。
                Slider(
                    value: Binding(
                        get: { progressDragValue ?? bookFraction },
                        set: { progressDragValue = $0 }
                    ),
                    in: 0...1,
                    onEditingChanged: { editing in
                        guard !editing, let value = progressDragValue else { return }
                        progressDragValue = nil
                        jumpToBookFraction(value)
                    }
                )

                Button {
                    let target = min((current?.index ?? 0) + 1, max(chapters.count - 1, 0))
                    Task { await open(target) }
                } label: {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 13, weight: .semibold))
                        .frame(width: 30, height: 30)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("下一章")
            }
            .padding(.horizontal, 12)

            HStack(spacing: 10) {
                Button {
                    showReadingDetail = true
                } label: {
                    panelActionLabel("阅读明细")
                }
                .buttonStyle(.plain)

                Button {
                    showProgressPanel = false
                    showAutoPager = true
                    autoPager.start()
                } label: {
                    panelActionLabel("开启自动翻页")
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 14)
        }
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(Color(.secondarySystemBackground))
        )
        .padding(.horizontal, 6)
        .padding(.bottom, 6)
        .transition(.move(edge: .bottom))
        .sheet(isPresented: $showReadingDetail) {
            readingDetailSheet
        }
    }

    private func progressStat(value: String, caption: String) -> some View {
        VStack(spacing: 3) {
            Text(value)
                .font(.system(size: 19, weight: .semibold))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Text(caption)
                .font(.system(size: 11))
                .foregroundStyle(.secondary)
                .lineLimit(2)
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
    }

    private var progressDivider: some View {
        Rectangle()
            .fill(Color.secondary.opacity(0.18))
            .frame(width: 0.5, height: 30)
    }

    private func panelActionLabel(_ title: String) -> some View {
        Text(title)
            .font(.system(size: 14, weight: .medium))
            .frame(maxWidth: .infinity)
            .frame(height: 38)
            .background(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(Color(.tertiarySystemFill))
            )
    }

    /// 按全书字数比例定位到目标章（章内位置回到章首，避免额外请求）。
    private func jumpToBookFraction(_ fraction: Double) {
        guard !chapters.isEmpty else { return }
        var target = Int(Double(bookTotalWords) * min(max(fraction, 0), 1))
        for chapter in chapters {
            let words = max(chapter.wordCount, 1)
            if target <= words {
                Task { await open(chapter.index) }
                return
            }
            target -= words
        }
        if let last = chapters.last {
            Task { await open(last.index) }
        }
    }

    /// 阅读明细：章节列表 + 每章已读/当前进度，点一条跳过去。
    private var readingDetailSheet: some View {
        NavigationView {
            List {
                Section {
                    HStack {
                        Text("全书进度")
                        Spacer()
                        Text("\(bookPercentText) · \(remainingReadText)")
                            .foregroundStyle(.secondary)
                    }
                    HStack {
                        Text("阅读时长")
                        Spacer()
                        Text(readingMinutesText)
                            .foregroundStyle(.secondary)
                    }
                    HStack {
                        Text("笔记")
                        Spacer()
                        Text("\(cloudNoteEntries.count) 条")
                            .foregroundStyle(.secondary)
                    }
                }
                Section("章节（共 \(chapters.count) 章）") {
                    ForEach(chapters, id: \.uid) { chapter in
                        HStack(spacing: 8) {
                            Text(chapter.title)
                                .font(.system(size: 14))
                                .lineLimit(1)
                            Spacer(minLength: 6)
                            if let cur = current {
                                if chapter.index < cur.index {
                                    Text("已读")
                                        .font(.system(size: 11))
                                        .foregroundStyle(.secondary)
                                } else if chapter.index == cur.index {
                                    Text("\(Int((scrollFraction * 100).rounded()))%")
                                        .font(.system(size: 11, weight: .semibold))
                                        .foregroundStyle(Color.accentColor)
                                }
                            }
                        }
                        .contentShape(Rectangle())
                        .onTapGesture {
                            showReadingDetail = false
                            Task { await open(chapter.index) }
                        }
                    }
                }
            }
            .navigationTitle("阅读明细")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { showReadingDetail = false }
                }
            }
        }
        .navigationViewStyle(.stack)
    }

    /// 划线导读的五个颜色（对齐官方截图：红 / 紫 / 蓝 / 绿 / 黄）。
    private static let guidePalette: [Color] = [.red, .purple, .blue, .green, .yellow]

    /// 顶部字号按钮。放在顶栏而不是正文底部，避免和左/右下翻章按钮、
    /// 网页里的划选工具条抢同一块区域；沉浸时随顶栏一起收起，不打断阅读。
    private var fontSizeControls: some View {
        HStack(spacing: 0) {
            fontSizeButton(
                label: "A−",
                accessibilityLabel: "缩小字体",
                enabled: fontSize > WereadFontSize.minimum
            ) {
                adjustFontSize(by: -WereadFontSize.step)
            }
            fontSizeButton(
                label: "A+",
                accessibilityLabel: "放大字体",
                enabled: fontSize < WereadFontSize.maximum
            ) {
                adjustFontSize(by: WereadFontSize.step)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityValue("当前字号 \(Int(fontSize))")
    }

    private func fontSizeButton(
        label: String,
        accessibilityLabel: String,
        enabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(enabled ? Color.primary : Color.secondary)
                .frame(width: 32, height: 36)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.35)
        .accessibilityLabel(accessibilityLabel)
    }

    /// 字号按固定步长增减并夹在上下限内；不带动画，6S 上点一下立即重排。
    private func adjustFontSize(by delta: CGFloat) {
        let next = min(
            max(fontSize + delta, WereadFontSize.minimum),
            WereadFontSize.maximum
        )
        guard next != fontSize else { return }
        fontSize = next
        // 点了 A−/A+ 立即写回，退出重进这本书直接沿用。
        store.cacheReaderFontSize(Double(next), for: target.book.id)
    }

    /// 进入这本书时套用上次记住的字号；从没调过的旧书仍用默认值。
    /// 只读一个数值，不重建 WebView，也不碰已验收的字号不溢出排版逻辑。
    private func restoreRememberedFontSize() {
        guard let remembered = store.readerFontSize(for: target.book.id) else { return }
        fontSize = min(
            max(CGFloat(remembered), WereadFontSize.minimum),
            WereadFontSize.maximum
        )
    }

    private var loadingView: some View {
        VStack(spacing: 12) {
            ProgressView()
            Text("正在打开《\(target.book.title)》…")
                .font(.footnote)
                .foregroundStyle(.secondary)
            Text("直接读取目录和章节，不再经过网页书架")
                .font(.system(size: 11))
                .foregroundStyle(.secondary)
        }
        .padding(32)
    }

    /// 正文已到、WebView 还在排版时的过渡层。
    private var loadingOverlay: some View {
        ZStack {
            Color(.systemBackground)
                .opacity(0.94)
                .ignoresSafeArea()
            VStack(spacing: 10) {
                ProgressView()
                Text(current?.title.isEmpty == false ? "正在排版本章…" : "正在打开…")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .transition(.opacity)
    }

    private func errorView(_ message: String) -> some View {
        VStack(spacing: 14) {
            Image(systemName: "exclamationmark.circle")
                .font(.system(size: 30))
                .foregroundStyle(.secondary)
            Text(message)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 30)
            Button("重试") {
                WereadService.resetScreenDiag()
                Task { await load(force: true) }
            }
            .buttonStyle(.borderedProminent)
            Button("用网页版打开") {
                showWeb = true
            }
            .font(.footnote)

            // 屏幕诊断：Windows 读不到 App 的 os_log，把关键请求结果直接显示出来，
            // 用户截图即可定位。只含状态码/字节数/返回体开头，不含 cookie。
            let diag = WereadService.takeScreenDiag()
            if !diag.isEmpty {
                VStack(alignment: .leading, spacing: 4) {
                    Text("诊断（请截图给开发者）").font(.caption2).foregroundStyle(.secondary)
                    ScrollView {
                        Text(diag)
                            .font(.system(size: 9, design: .monospaced))
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .frame(maxHeight: 150)
                    Button("复制诊断") {
                        UIPasteboard.general.string = diag
                    }
                    .font(.caption2)
                }
                .padding(8)
                .background(Color(.secondarySystemBackground))
                .cornerRadius(8)
            }
        }
        .padding(30)
    }

    /// 搜索本书 sheet：输入关键词搜索（按章取正文），列章节+命中片段，点击跳转。
    private var bookSearchSheet: some View {
        NavigationView {
            VStack(spacing: 0) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
                    TextField("搜索本书内容", text: $bookSearchText)
                        .textFieldStyle(.plain)
                        .onSubmit { Task { await searchBook(keyword: bookSearchText) } }
                    if !bookSearchText.isEmpty {
                        Button {
                            bookSearchText = ""
                            bookSearchResults = []
                            bookSearchDone = false
                        } label: {
                            Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                    Button("搜索") { Task { await searchBook(keyword: bookSearchText) } }
                        .disabled(bookSearchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || bookSearching)
                }
                .padding(12)

                if bookSearching {
                    VStack(spacing: 10) {
                        ProgressView()
                        Text("正在逐章搜索…").font(.footnote).foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if bookSearchDone, bookSearchResults.isEmpty {
                    VStack(spacing: 8) {
                        Image(systemName: "magnifyingglass").font(.system(size: 28)).foregroundStyle(.tertiary)
                        Text("没有找到「\(bookSearchText)」").font(.subheadline)
                        Text("换个关键词试试；只搜索已下载/可读的章节（前 20 章）")
                            .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .padding()
                } else {
                    List(bookSearchResults) { hit in
                        Button {
                            showBookSearch = false
                            // 跳到命中位置：先开该章，再按章内字符偏移滚过去。
                            let chapterIdx = hit.chapterIndex
                            let hitOffset = hit.chapterOffset
                            Task {
                                await open(chapterIdx)
                                scrollRequest = WereadScrollTarget(offset: hitOffset, fraction: 0)
                            }
                        } label: {
                            VStack(alignment: .leading, spacing: 5) {
                                Text(hit.chapterTitle.isEmpty ? "第 \(hit.chapterIndex + 1) 章" : hit.chapterTitle)
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundStyle(.secondary)
                                highlightedSnippet(hit)
                                    .font(.system(size: 14))
                                    .lineLimit(3)
                            }
                            .padding(.vertical, 2)
                        }
                        .buttonStyle(.plain)
                    }
                    .listStyle(.plain)
                }
            }
            .navigationTitle("搜索本书")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { showBookSearch = false }
                }
            }
        }
        .navigationViewStyle(.stack)
    }

    /// 把命中片段里的关键词高亮。用三个 Text 拼接（纯 UI，无 AttributedString
    /// 那套跨版本不稳的 Index API），轻量且 iOS 15 稳。
    private func highlightedSnippet(_ hit: WereadBookSearchHit) -> Text {
        let ns = hit.snippet as NSString
        let location = max(0, min(hit.range.location, ns.length - hit.range.length))
        let length = min(hit.range.length, ns.length - location)
        let before = ns.substring(to: location)
        let match = ns.substring(with: NSRange(location: location, length: length))
        let after = ns.substring(from: location + length)
        return Text(verbatim: before)
            + Text(verbatim: match).foregroundColor(.accentColor).bold()
            + Text(verbatim: after)
    }

    private var chapterList: some View {
        NavigationView {
            List {
                ForEach(Array(chapters.enumerated()), id: \.element.id) { offset, chapter in
                    Button {
                        showChapters = false
                        Task { await open(offset) }
                    } label: {
                        HStack(spacing: 10) {
                            Text(chapter.title.isEmpty ? "第 \(offset + 1) 章" : chapter.title)
                                .font(.system(size: 15))
                                .foregroundStyle(.primary)
                                .lineLimit(2)
                            Spacer(minLength: 0)
                            if offset == index {
                                Image(systemName: "checkmark")
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(.tint)
                            }
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .padding(.leading, CGFloat(max(chapter.level - 1, 0)) * 12)
                }
            }
            .listStyle(.plain)
            .navigationTitle("目录")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("完成") { showChapters = false }
                }
            }
        }
    }

    /// 笔记面板搜索结果：本地按划线原文、想法内容、章节标题过滤，
    /// 不新增任何云端请求，6S 上只在内存里过滤已加载的笔记。
    private var filteredCloudNoteEntries: [WereadCloudNote] {
        let query = noteSearchText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return cloudNoteEntries }
        return cloudNoteEntries.filter { item in
            item.text.localizedCaseInsensitiveContains(query)
                || item.note.localizedCaseInsensitiveContains(query)
                || item.chapterTitle.localizedCaseInsensitiveContains(query)
        }
    }

    /// 笔记面板顶部常驻的待同步入口：加载中、加载失败、空列表都能看到，
    /// 条数是所有书的总数，重试会先 flush 全部 bookId 再刷新当前书。
    @ViewBuilder
    private var pendingUploadsSheetBanner: some View {
        if !pendingUploads.isEmpty {
            HStack(spacing: 8) {
                Image(systemName: "icloud.and.arrow.up")
                VStack(alignment: .leading, spacing: 2) {
                    Text(pendingUploadBanner)
                        .font(.caption)
                    Text("退出阅读器也不会丢；联网后自动重试")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 0)
                Button("重试") {
                    Task { await refreshNotes() }
                }
                .buttonStyle(.bordered)
                .disabled(pendingUploadFlushInFlight || store.cookie.isEmpty)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .background(Color(.secondarySystemBackground))
            .overlay(alignment: .bottom) { Divider() }
        }
    }

    private var notesSheet: some View {
        NavigationView {
            VStack(spacing: 0) {
                pendingUploadsSheetBanner
                if isPDF {
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: "doc.text.magnifyingglass")
                        Text(
                            "PDF 由官方 canvas 渲染，没有文字层：这里可查看和删除云端笔记；" +
                                "点一条只会定位到所在章的章首，不能精确到原文或页码。"
                        )
                        .font(.caption2)
                        .fixedSize(horizontal: false, vertical: true)
                    }
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .background(Color(.secondarySystemBackground))
                    .overlay(alignment: .bottom) { Divider() }
                }
                if let ownReviewsError, !cloudNoteEntries.isEmpty {
                    HStack(spacing: 8) {
                        Image(systemName: "exclamationmark.icloud")
                        Text(ownReviewsError)
                            .font(.caption2)
                        Spacer(minLength: 0)
                        Button("重试") {
                            Task { await refreshNotes() }
                        }
                        .buttonStyle(.bordered)
                        .disabled(store.cookie.isEmpty)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(Color(.secondarySystemBackground))
                }
                Group {
                if notesLoading, cloudNoteEntries.isEmpty {
                    VStack(spacing: 12) {
                        ProgressView()
                        Text("正在同步微读笔记…")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let message = notesError ?? ownReviewsError,
                          cloudNoteEntries.isEmpty
                {
                    VStack(spacing: 12) {
                        Image(systemName: "exclamationmark.circle")
                            .font(.system(size: 30))
                            .foregroundStyle(.secondary)
                        Text("笔记加载失败")
                            .font(.footnote)
                        Text(message)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 30)
                        Button("重试") { Task { await refreshNotes() } }
                            .buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if cloudNoteEntries.isEmpty {
                    VStack(spacing: 12) {
                        Image(systemName: "text.quote")
                            .font(.system(size: 30))
                            .foregroundStyle(.secondary)
                        Text("这本书还没有同步的笔记")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        Text("在微读官方 App 或网页里做的划线和想法，会同步到这里")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 30)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List {
                        Section {
                            if filteredCloudNoteEntries.isEmpty {
                                VStack(spacing: 8) {
                                    Image(systemName: "magnifyingglass")
                                        .font(.system(size: 26))
                                        .foregroundStyle(.secondary)
                                    Text("没有匹配的笔记")
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                    Text("试试划线原文、想法里的词，或章节名")
                                        .font(.caption2)
                                        .foregroundStyle(.tertiary)
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 20)
                            }
                            ForEach(filteredCloudNoteEntries) { item in
                                Button {
                                    // 点一条 = 跳到书里对应位置并保留原位置返回；
                                    // 编辑/补想法是另一个动作（左滑或长按），不再互相顶掉。
                                    guard deletingNoteID == nil else { return }
                                    if isPDF {
                                        pendingPDFNoteJump = item
                                    } else {
                                        pendingJump = item
                                    }
                                    showNotes = false
                                } label: {
                                    noteRow(item)
                                }
                                .buttonStyle(.plain)
                                .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                                    Button(role: .destructive) {
                                        pendingDelete = item
                                    } label: {
                                        Label("删除", systemImage: "trash")
                                    }
                                }
                                .swipeActions(edge: .leading, allowsFullSwipe: false) {
                                    Button {
                                        pendingEdit = item
                                        showNotes = false
                                    } label: {
                                        Label(
                                            item.kind == .highlight ? "补想法" : "编辑",
                                            systemImage: "square.and.pencil"
                                        )
                                    }
                                    .tint(.blue)
                                }
                                .contextMenu {
                                    Button {
                                        pendingEdit = item
                                        showNotes = false
                                    } label: {
                                        Label(
                                            item.kind == .highlight ? "补想法" : "编辑想法",
                                            systemImage: "square.and.pencil"
                                        )
                                    }
                                    Button {
                                        saveHighlightAsImage(
                                            text: item.text,
                                            note: item.note,
                                            chapterTitle: item.chapterTitle
                                        )
                                    } label: {
                                        Label("存为图片", systemImage: "photo")
                                    }
                                    Button {
                                        shareHighlightAsImage(
                                            text: item.text,
                                            note: item.note,
                                            chapterTitle: item.chapterTitle
                                        )
                                    } label: {
                                        Label("分享图片", systemImage: "square.and.arrow.up")
                                    }
                                    Button(role: .destructive) {
                                        pendingDelete = item
                                    } label: {
                                        Label("删除云端笔记", systemImage: "trash")
                                    }
                                }
                            }
                        } footer: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(
                                    noteSearchText.isEmpty
                                        ? (
                                            isPDF
                                                ? "全书 \(cloudNoteEntries.count) 条，来自微信读书云端。点一条定位到所在章节，左滑 / 长按删除。"
                                                : "全书 \(cloudNoteEntries.count) 条，来自微信读书云端。点一条跳到原文，左滑/长按可编辑或补想法。"
                                        )
                                        : (
                                            isPDF
                                                ? "找到 \(filteredCloudNoteEntries.count) / \(cloudNoteEntries.count) 条。点一条定位到所在章节。"
                                                : "找到 \(filteredCloudNoteEntries.count) / \(cloudNoteEntries.count) 条。点一条跳到原文。"
                                        )
                                )
                                if serverNotesLoaded || ownReviewsLoaded {
                                    // 区分「接口返回空」和「被过滤掉」：面板 0 条时
                                    // 这行能直接看出云端到底给了多少条。
                                    Text(
                                        "同步明细：云端返回 " +
                                            "\(serverNotes.values.reduce(0) { $0 + $1.count }) 条，" +
                                            "想法索引 \(ownReviews.count) 条。"
                                    )
                                    .foregroundStyle(.secondary)
                                }
                                if !ownReviewsLoaded, !store.cookie.isEmpty {
                                    Text("想法索引未同步，编辑/删除可能暂不可用；点左上角刷新或稍后重试。")
                                        .foregroundStyle(.orange)
                                }
                                if !pendingUploads.isEmpty {
                                    Text("另有 \(pendingUploads.count) 条待同步，联网后自动上传。")
                                        .foregroundStyle(.orange)
                                }
                            }
                            .font(.caption2)
                        }
                    }
                    .listStyle(.plain)
                    .searchable(text: $noteSearchText, prompt: "搜索划线、想法、章节名")
                }
            }
            }
            .navigationTitle("笔记")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button {
                        Task { await refreshNotes() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .disabled(notesLoading || deletingNoteID != nil)
                }
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button("完成") { showNotes = false }
                }
            }
            .confirmationDialog(
                "从微信读书云端删除？",
                isPresented: Binding(
                    get: { pendingDelete != nil },
                    set: { if !$0 { pendingDelete = nil } }
                ),
                titleVisibility: .visible,
                presenting: pendingDelete
            ) { item in
                // 想法索引没拉到时不给会误导的删除按钮，只留取消和说明。
                if !(item.reviewId == nil && !item.note.isEmpty) {
                    if item.reviewId?.isEmpty == false {
                        Button("删除想法", role: .destructive) {
                            Task { await deleteCloudNote(item, removeHighlight: false) }
                        }
                    }
                    if item.bookmarkId?.isEmpty == false {
                        Button(
                            item.reviewId == nil ? "删除划线" : "删除划线及想法",
                            role: .destructive
                        ) {
                            Task { await deleteCloudNote(item, removeHighlight: true) }
                        }
                    }
                }
                Button("取消", role: .cancel) {}
            } message: { item in
                if item.reviewId == nil, !item.note.isEmpty {
                    Text("这条想法的云端索引还没同步，先刷新列表再删除；现在不会执行删除。")
                } else {
                    Text("会直接同步到微信读书云端，官方 App 里也会消失，且不可撤销。")
                }
            }
            .alert(
                "删除失败",
                isPresented: Binding(
                    get: { deleteError != nil },
                    set: { if !$0 { deleteError = nil } }
                )
            ) {
                Button("好", role: .cancel) {}
            } message: {
                Text(deleteError ?? "")
            }
        }
    }

    /// 笔记面板里的一行。整行可点，所以不再开 `textSelection` ——
    /// 文本选择会吞掉点击，用户会以为「点不进去」。
    private func noteRow(_ item: WereadCloudNote) -> some View {
        HStack(alignment: .top, spacing: 8) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Text(item.chapterTitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                    Text(item.kind.title)
                        .font(.caption2)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 1)
                        .background(Color.secondary.opacity(0.12))
                        .clipShape(Capsule())
                    Spacer(minLength: 0)
                }
                if !item.text.isEmpty {
                    Text(item.text)
                        .font(.system(size: 15))
                        .multilineTextAlignment(.leading)
                }
                if !item.note.isEmpty {
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: "text.bubble")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        Text(item.note)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.leading)
                    }
                } else {
                    Text(isPDF ? "点一下定位到章节" : "点一下跳到原文；左滑/长按可补想法")
                        .font(.caption2)
                        .foregroundStyle(.tertiary)
                }
            }
            Spacer(minLength: 0)
            if deletingNoteID == item.id {
                ProgressView()
                    .scaleEffect(0.7)
            } else if isPDF {
                Image(systemName: "arrow.up.forward")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            } else {
                Image(systemName: "square.and.pencil")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            }
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
    }

    // MARK: - 写想法

    /// 原生输入浮层：JS 只负责上报「用户点了想法 + 选中的文字」，
    /// 输入和回传都在 SwiftUI 里完成，不再走 `window.prompt`。
    private func noteEditor(_ request: WereadNoteRequest) -> some View {
        ZStack {
            Color.black.opacity(0.35)
                .ignoresSafeArea()
                .onTapGesture { cancelNote() }
            VStack(alignment: .leading, spacing: 12) {
                Text(request.isEditing ? "编辑想法" : "写想法")
                    .font(.headline)
                if !request.text.isEmpty {
                    Text(request.text)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(3)
                }
                TextEditor(text: $noteDraft)
                    .font(.system(size: 15))
                    .frame(height: 110)
                    .padding(6)
                    .background(Color(.secondarySystemBackground))
                    .cornerRadius(8)
                    .focused($noteDraftFocused)
                if let noteError {
                    Text(noteError)
                        .font(.caption2)
                        .foregroundStyle(.red)
                }
                HStack {
                    Button("取消") { cancelNote() }
                        .disabled(noteSaving)
                    Spacer(minLength: 12)
                    Button(noteSaving ? "保存中…" : "保存") { saveNote() }
                        .disabled(
                            noteSaving
                                || noteDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                        )
                }
                .font(.system(size: 15, weight: .medium))
            }
            .padding(18)
            .background(Color(.systemBackground))
            .cornerRadius(16)
            .shadow(color: .black.opacity(0.18), radius: 18)
            .padding(.horizontal, 24)
        }
        .onAppear {
            // 正在自动翻页时打开编辑器：先暂停，免得后台翻章打断输入。
            autoPager.pauseForEditor()
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
                noteDraftFocused = true
            }
        }
        .onDisappear {
            // 只有「编辑器暂停」才恢复；用户手动关掉的不替他开。
            autoPager.resumeFromEditorPause()
        }
    }

    /// JS 没拿到划线位置时的想法兜底：按整章想法入队，绝不让正文凭空消失。
    private func handleNoteApplyFailed(_ text: String) {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        if enqueuePendingUpload(
            bookId: target.book.id,
            chapterUid: current?.uid ?? 0,
            chapterIdx: current?.index ?? 0,
            range: "",
            markText: "",
            note: trimmed,
            reviewId: nil
        ) {
            showPendingUploadNotice("这句话没定位到划线位置，已按整章想法暂存，联网后自动上传")
            Task { await flushPendingUploads() }
        } else {
            highlightSyncMessage =
                "想法没有保存：既没定位到划线位置，也没能写进本地待传队列。" +
                "请检查登录后重新选一段文字写想法。"
        }
    }

    private func saveNote() {
        let text = noteDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        guard let request = noteRequest else {
            // 编辑器上下文被切章/刷新收掉时，绝不能静默 return 把用户刚写的内容
            // 丢掉：明确报错，并把正文按「整章想法」暂存，联网后自动上传。
            if enqueuePendingUpload(
                bookId: target.book.id,
                chapterUid: current?.uid ?? 0,
                chapterIdx: current?.index ?? 0,
                range: "",
                markText: "",
                note: text,
                reviewId: nil
            ) {
                noteDraft = ""
                showPendingUploadNotice("保存中被打断，内容已暂存，联网后自动上传")
            } else {
                noteError = "保存失败：编辑已中断；正文还在输入框，请重试"
            }
            return
        }
        guard let entry = request.entry else {
            // JS 选文新建：保持原来的回传链路，只进内存并上传云端，
            // 由 onHighlight 完成，不再写本机。
            noteReplyToken += 1
            noteReply = WereadNoteReply(id: noteReplyToken, text: text)
            noteRequest = nil
            noteDraft = ""
            noteDraftFocused = false
            return
        }
        guard !noteSaving else { return }
        noteSaving = true
        noteError = nil
        // 云端条目的章节跟着条目本身走，不能读 `current`：用户可能已经
        // 翻到别的章，按当前章保存会把想法写到错误章节。
        let chapterUid = request.chapterUid > 0 ? request.chapterUid : (current?.uid ?? 0)
        let chapterIdx = request.chapterIdx
        Task {
            await performSave(
                text: text,
                entry: entry,
                reviewId: request.reviewId,
                chapterUid: chapterUid,
                chapterIdx: chapterIdx,
                allowUnlocatedCreation: request.allowUnlocatedCreation
            )
        }
    }

    private func cancelNote() {
        guard noteRequest != nil, !noteSaving else { return }
        noteReplyToken += 1
        noteReply = WereadNoteReply(id: noteReplyToken, text: nil)
        noteRequest = nil
        noteDraft = ""
        noteError = nil
        noteDraftFocused = false
    }

    // MARK: - 存为图片

    /// 点正文划线 →「存为图片 / 分享图片」。
    ///
    /// 想法以点击时 JS 带上来的 mark 数据为准；同文异位的另一条划线即使
    /// 有想法，也不会混进这条纯划线的图里。未带 entry 的调用才回落云端。
    @MainActor
    private func saveTappedHighlightImage(_ tapped: WereadNoteRequest, share: Bool) {
        let cloudNote = cloudNote(for: tapped)
        let tappedText = tapped.text.trimmingCharacters(in: .whitespacesAndNewlines)
        let text = tappedText.isEmpty ? (cloudNote?.text ?? "") : tapped.text
        let note = tapped.entry?.note ?? cloudNote?.note ?? ""
        let chapterTitle = chapterTitle(forChapterUid: tapped.chapterUid)
        if share {
            shareHighlightAsImage(text: text, note: note, chapterTitle: chapterTitle)
        } else {
            saveHighlightAsImage(text: text, note: note, chapterTitle: chapterTitle)
        }
    }

    @MainActor
    private func saveHighlightAsImage(text: String, note: String, chapterTitle: String) {
        Task { @MainActor in
            guard await Self.requestPhotoAddAuthorization() else {
                highlightImageError = "没有相册写入权限，请在系统设置中允许写入相册"
                return
            }
            renderHighlightImage(text: text, note: note, chapterTitle: chapterTitle) { image in
                MediaSaver.shared.saveImage(image)
            }
        }
    }

    /// `MediaSaver.saveImage(_:)` 只写相册、不申请 add-only 权限；首次保存
    /// 时在这里补一次，避免用户还没保存过多图时第一张划线图直接失败。
    private static func requestPhotoAddAuthorization() async -> Bool {
        switch PHPhotoLibrary.authorizationStatus(for: .addOnly) {
        case .authorized, .limited:
            return true
        case .notDetermined:
            let status = await withCheckedContinuation {
                (continuation: CheckedContinuation<PHAuthorizationStatus, Never>) in
                PHPhotoLibrary.requestAuthorization(for: .addOnly) {
                    continuation.resume(returning: $0)
                }
            }
            return status == .authorized || status == .limited
        default:
            return false
        }
    }

    @MainActor
    private func shareHighlightAsImage(text: String, note: String, chapterTitle: String) {
        renderHighlightImage(text: text, note: note, chapterTitle: chapterTitle) { image in
            // 分享图片 = 复制图片到剪贴板 + 打开发帖编辑页把图片作为「带图草稿」插入。
            // 不再走系统分享面板，也不自动发布：正文留空由用户自己写主串，
            // 发不发、发到哪个账号/哪条串的评论区都由用户在编辑页自行决定。
            // renderHighlightImage 的 completion 不保证主线程，UI/剪贴板操作回到主actor。
            Task { @MainActor in
                // 从 confirmationDialog / 笔记面板点击时弹窗还在收，等它收完再
                // present fullScreenCover，避免被挂在正在 dismiss 的弹窗上吞掉
                // （6S 收弹窗慢，固定等 0.4s；原系统分享面板也做过同样的等待）。
                try? await Task.sleep(nanoseconds: 400_000_000)
                UIPasteboard.general.image = image
                guard let png = image.pngData() else { return }
                let prefill = ComposePrefill(
                    text: "",
                    cursorPosition: 0,
                    imageData: png,
                    fileName: "weread-highlight.png"
                )
                showHomeOverlay = true
                overlayComposeRoute = .composeCrossPost(prefill)
            }
        }
    }

    /// 图片只在后台画一次；主线程只负责收结果、存相册或弹分享面板。
    @MainActor
    private func renderHighlightImage(
        text: String,
        note: String,
        chapterTitle: String,
        completion: @escaping @MainActor (UIImage) -> Void
    ) {
        guard !highlightImagePreparing else { return }
        let bookTitle = target.book.title
        let scale = min(UIScreen.main.scale, 3)
        highlightImagePreparing = true
        highlightImageError = nil
        Task {
            let data = await Task.detached(priority: .userInitiated) {
                WereadHighlightImageRenderer.pngData(
                    bookTitle: bookTitle,
                    chapterTitle: chapterTitle,
                    text: text,
                    note: note,
                    scale: scale
                )
            }.value
            highlightImagePreparing = false
            guard let data, let image = UIImage(data: data) else {
                highlightImageError = "生成图片失败，请重试"
                return
            }
            completion(image)
        }
    }

    /// 正文划线点击时只带章 uid：当前章优先，其次用云端笔记里的章名。
    private func chapterTitle(forChapterUid uid: Int) -> String {
        if let current, current.uid == uid, !current.title.isEmpty {
            return current.title
        }
        return cloudNoteEntries.first {
            $0.chapterUid == uid && !$0.chapterTitle.isEmpty
        }?.chapterTitle ?? ""
    }

    /// 从笔记面板点一条笔记进入编辑。
    ///
    /// 打开面板时会先拉一次「我的想法」；没拉到才在这里补拉，避免用户
    /// 点得太快时把「编辑」误判成「新建」。
    private func beginEditing(_ entry: WereadCloudNote) {
        noteError = nil
        noteSaving = false
        if ownReviewsLoaded || store.cookie.isEmpty {
            presentEditor(for: entry)
            return
        }
        Task { await prepareEditor(for: entry) }
    }

    @MainActor
    private func prepareEditor(for entry: WereadCloudNote) async {
        await loadOwnReviews()
        presentEditor(for: entry)
    }

    private func presentEditor(for entry: WereadCloudNote) {
        let matched =
            entry.reviewId.flatMap { id in
                ownReviews.first { $0.reviewId == id }
            }
            ?? matchedReview(for: entry)
        let reviewId = entry.reviewId ?? matched?.reviewId
        noteDraft = matched?.content ?? entry.note
        let highlight = WereadHighlight(
            id: entry.id,
            text: entry.text,
            note: entry.note,
            range: entry.range.isEmpty ? nil : entry.range
        )
        noteRequest = WereadNoteRequest(
            text: entry.text,
            entry: highlight,
            reviewId: reviewId,
            chapterUid: entry.chapterUid,
            chapterIdx: entry.chapterIndex,
            isEditing: reviewId != nil || !entry.note.isEmpty
        )
    }

    /// 把一条笔记对上服务端 review：章内 range 优先，原文 / 想法兜底。
    private func matchedReview(for entry: WereadCloudNote) -> WereadOwnReview? {
        let text = normalizedText(entry.text)
        let candidates = ownReviews.filter { $0.chapterUid == entry.chapterUid }
        let range = entry.range
        if !range.isEmpty {
            if let exact = candidates.first(where: {
                $0.range == range && normalizedText($0.abstract) == text
            }) {
                return exact
            }
            if let byRange = candidates.first(where: { $0.range == range }) {
                return byRange
            }
        }
        guard !text.isEmpty else {
            // 整章想法没有划线原文，按想法正文兜底。
            let note = normalizedText(entry.note)
            guard !note.isEmpty else { return nil }
            return candidates.first(where: { normalizedText($0.content) == note })
        }
        return candidates.first(where: { normalizedText($0.abstract) == text })
    }

    /// 打开笔记面板时顺手拉一次「我的想法」，只用于定位 reviewId。
    /// 失败时保持 `ownReviewsLoaded == false`，下次点条目会再试。
    @MainActor
    private func loadOwnReviews() async {
        guard !store.cookie.isEmpty else {
            ownReviews = []
            ownReviewsLoaded = true
            ownReviewsError = nil
            return
        }
        let reviews = await WereadService.shared.ownReviews(
            bookId: target.book.id,
            cookie: store.cookie
        )
        guard let reviews else {
            ownReviews = []
            ownReviewsLoaded = false
            ownReviewsError = "想法列表（review/list）加载失败，请检查登录或网络后重试"
            return
        }
        ownReviews = reviews
        ownReviewsLoaded = true
        ownReviewsError = nil
    }

    /// 笔记面板里的保存：有 reviewId 就改那条想法；没有就按原有
    /// `addReview` 路径补一条（例如只是划线、或本地想法还没上传成功）。
    @MainActor
    private func performSave(
        text: String,
        entry: WereadHighlight,
        reviewId: String?,
        chapterUid: Int,
        chapterIdx: Int,
        allowUnlocatedCreation: Bool
    ) async {
        let service = WereadService.shared
        let cookie = store.cookie
        // 从笔记面板 / 已定位的云端条目进来时，索引没拿到就别降级成新建，
        // 硬建会多出一条重复笔记。唯独正文划线点「改想法」且云端匹配不到，
        // `allowUnlocatedCreation` 允许按 tapped 的章节 / range 直接新建。
        if reviewId == nil,
           !entry.note.isEmpty,
           (!ownReviewsLoaded || hasServerNote(entry, chapterUid: chapterUid)),
           !allowUnlocatedCreation {
            noteSaving = false
            noteError = "没能从云端定位到这条想法，先不新建以免重复，请稍后重试"
            return
        }
        // 同样的防重复判断也适用于「给纯划线补想法」：除非本次是正文划线
        // 的直接新建，否则先等想法索引，避免硬建出重复想法。
        if reviewId == nil, !ownReviewsLoaded, !cookie.isEmpty,
           !allowUnlocatedCreation {
            noteSaving = false
            noteError = "还没拉到云端想法索引，先刷新笔记列表再保存，避免重复新建"
            return
        }
        let ok: Bool
        if let reviewId, !reviewId.isEmpty {
            ok = await service.editReview(
                reviewId: reviewId,
                content: text,
                cookie: cookie
            )
        } else {
            ok = await service.uploadHighlight(
                bookId: target.book.id,
                chapterUid: chapterUid,
                chapterIdx: chapterIdx,
                range: entry.range ?? "",
                markText: entry.text,
                note: text,
                cookie: cookie
            )
        }
        noteSaving = false
        guard ok else {
            if enqueuePendingUpload(
                bookId: target.book.id,
                chapterUid: chapterUid,
                chapterIdx: chapterIdx,
                range: entry.range ?? "",
                markText: entry.text,
                note: text,
                reviewId: reviewId
            ) {
                // 已落临时队列，不再把用户困在输入框里；退出书也不会丢。
                noteRequest = nil
                noteDraft = ""
                noteError = nil
                noteDraftFocused = false
                showPendingUploadNotice("已暂存，联网后自动上传")
            } else if cookie.isEmpty {
                noteError = "未登录微信读书，想法没有保存；登录后请重新编辑"
            } else {
                noteError = "同步到微信读书失败，内容还在输入框里，可以稍后重试"
            }
            return
        }
        // 本次保存已经落地：清掉同一条待传项，避免稍后重试再传一遍。
        removePendingUploadsMatching(
            bookId: target.book.id,
            chapterUid: chapterUid,
            reviewId: reviewId,
            text: entry.text,
            range: entry.range ?? "",
            note: text,
            matchAnyNote: true
        )
        noteRequest = nil
        noteDraft = ""
        noteError = nil
        noteDraftFocused = false
        // 笔记只以服务端为准：保存成功后重新拉全书笔记和想法索引，
        // 不再把想法写进本机 UserDefaults。
        await refreshNotes()
    }

    /// 这条内容是否已由 `bookmarklist` 下发（说明云端已有想法）。
    private func hasServerNote(_ entry: WereadHighlight, chapterUid: Int) -> Bool {
        let text = normalizedText(entry.text)
        let note = normalizedText(entry.note)
        guard !text.isEmpty || !note.isEmpty else { return false }
        return (serverNotes[chapterUid] ?? []).contains {
            if !text.isEmpty {
                return normalizedText($0.markText) == text && !$0.note.isEmpty
            }
            // 整章想法没有划线原文，用想法正文判断是否来自服务端。
            return normalizedText($0.note) == note
        }
    }

    /// 删除一条云端笔记。想法和划线分别调官方 Web 删除接口；
    /// 删除成功后重新拉列表核对，不能只凭 HTTP 200 谎报已同步。
    @MainActor
    private func deleteCloudNote(_ note: WereadCloudNote, removeHighlight: Bool) async {
        guard deletingNoteID == nil else { return }
        guard !store.cookie.isEmpty else {
            deleteError = "微信读书登录已失效，请重新登录后再删除"
            return
        }
        let reviewId = note.reviewId
        let bookmarkId = note.bookmarkId
        if reviewId == nil, !note.note.isEmpty {
            deleteError = "这条想法的云端索引还没同步，先刷新笔记列表再删除，避免误删划线"
            return
        }
        guard reviewId != nil || (removeHighlight && bookmarkId != nil) else {
            deleteError = "这条笔记没有可用的云端 ID，刷新列表后再试"
            return
        }
        deletingNoteID = note.id
        deleteError = nil
        defer { deletingNoteID = nil }

        let service = WereadService.shared
        let cookie = store.cookie
        var deletedReview = false
        var deletedBookmark = false

        if let reviewId, !reviewId.isEmpty {
            guard await service.deleteReview(reviewId: reviewId, cookie: cookie) else {
                deleteError = "删除想法失败：微信读书没有确认删除，请稍后重试"
                return
            }
            deletedReview = true
        }

        if removeHighlight, let bookmarkId, !bookmarkId.isEmpty {
            guard await service.removeBookmark(bookmarkId: bookmarkId, cookie: cookie) else {
                if deletedReview {
                    clearLocalMirror(of: note, removeHighlight: false)
                    await refreshNotes()
                    deleteError = "想法已删除，但划线删除失败；列表已刷新，可以再删一次划线"
                } else {
                    deleteError = "删除划线失败：微信读书没有确认删除，请稍后重试"
                }
                return
            }
            deletedBookmark = true
        }

        guard deletedReview || deletedBookmark else {
            deleteError = "这条笔记没有可删除的云端内容"
            return
        }
        // 已删除的云端条目不能再被待传重试复活；只清精确对上的那一条。
        removePendingUploadsMatching(
            bookId: target.book.id,
            chapterUid: note.chapterUid,
            reviewId: reviewId,
            text: note.text,
            range: note.range,
            note: note.note
        )
        clearLocalMirror(of: note, removeHighlight: deletedBookmark)
        await refreshNotes()

        // 刷新失败时列表还是旧数据，不能把「请求发出去了」当成「已经删掉」。
        if deletedReview, !ownReviewsLoaded {
            deleteError = "删除想法请求已发出，但想法索引刷新失败，无法确认；请刷新列表或到官方 App 确认"
            return
        }
        if deletedBookmark, notesError != nil {
            deleteError = "划线删除请求已发出，但重新拉取失败，无法确认；请刷新列表或到官方 App 确认"
            return
        }
        var reviewStillThere = false
        if deletedReview, let reviewId {
            reviewStillThere = cloudNoteEntries.contains { $0.reviewId == reviewId }
        }
        var bookmarkStillThere = false
        if deletedBookmark, let bookmarkId {
            bookmarkStillThere = cloudNoteEntries.contains { $0.bookmarkId == bookmarkId }
        }
        if reviewStillThere || bookmarkStillThere {
            deleteError = "微信读书返回成功，但重新拉取仍看到这条笔记；请到官方 App 确认后再试"
        }
    }

    /// 把点中的划线对回笔记面板里的云端条目。
    /// mark 的 id 是 JS 生成的（`h时间戳`）或服务端 item.id，不足以可靠定位；
    /// 有 range 时只认 range 精确命中，没有 range 时才按服务端 ID 或同文唯一
    /// 回退。绝不把同章同原文、不同位置的另一条划线当成点击对象。
    private func cloudNote(for tapped: WereadNoteRequest) -> WereadCloudNote? {
        let text = normalizedText(tapped.text)
        let tappedRange = normalizedRange(tapped.entry?.range ?? "")
        let candidates = cloudNoteEntries.filter { $0.chapterUid == tapped.chapterUid }
        let sameText = candidates.filter { !text.isEmpty && normalizedText($0.text) == text }
        if !tappedRange.isEmpty {
            return sameText.first { normalizedRange($0.range) == tappedRange }
        }
        // 没有 range 时，先按点击带回的服务端 ID 精确对；否则只接受
        // 「本章同文唯一」的条目，同文多条宁可不匹配，交给新建 / 待同步。
        let tappedId = tapped.entry?.id ?? ""
        if !tappedId.isEmpty, let byID = candidates.first(where: {
            $0.bookmarkId == tappedId || $0.reviewId == tappedId
        }) {
            return byID
        }
        return sameText.count == 1 ? sameText[0] : nil
    }

    /// 点中划线弹层的主文案：带想法时优先想法正文，否则维持原文。
    /// 页面里的旧 mark 可能只带 `data-note`、没有 `data-hl-note`；
    /// 先用点击数据，再用 `cloudNote(for:)` 的精确匹配补一次，绝不按
    /// 同章同文异位兜底。
    private func tappedHighlightNote(_ tapped: WereadNoteRequest) -> String {
        let tappedNote = normalizedText(tapped.entry?.note ?? "")
        if !tappedNote.isEmpty {
            return tappedNote
        }
        return normalizedText(cloudNote(for: tapped)?.note ?? "")
    }

    /// 点正文划线 →「改想法」：能定位云端条目就编辑原想法；
    /// 定位不到时仍用点击时的 text/range/chapterUid 直接打开编辑器，
    /// 不再把「先刷新笔记」当成操作前置条件。
    private func editTappedHighlight(_ tapped: WereadNoteRequest) {
        if let note = cloudNote(for: tapped) {
            beginEditing(note)
            return
        }
        noteError = nil
        noteSaving = false
        noteDraft = tapped.entry?.note ?? ""
        var request = tapped
        request.isEditing = !(tapped.entry?.note.isEmpty ?? true)
        request.allowUnlocatedCreation = true
        noteRequest = request
    }

    /// 点正文划线 →「删除划线」：先让本书立刻看不到这条线，再记录删除意图。
    /// 云端是否真删仍以刷新后的服务端结果为准；失败不再弹裸「删除失败」。
    @MainActor
    private func deleteTappedHighlight(_ tapped: WereadNoteRequest) async {
        let note = cloudNote(for: tapped)
        let deletion = pendingDeletion(from: tapped, cloudNote: note)
        enqueuePendingDeletion(deletion)
        // 只清与本次删除精确对上的待传项（reviewId 或 range+原文+正文），
        // 同一段上的其它待传想法保留，不能被「删除划线」连带清掉。
        let tappedNote = normalizedText(tapped.entry?.note ?? "")
        let cloudNoteText = normalizedText(note?.note ?? "")
        removePendingUploadsMatching(
            bookId: target.book.id,
            chapterUid: tapped.chapterUid,
            reviewId: note?.reviewId,
            text: tapped.text,
            range: tapped.entry?.range ?? "",
            note: tappedNote.isEmpty ? cloudNoteText : tappedNote
        )
        let removedLocally = removeLocalHighlight(tapped)
        let hasCloudTarget =
            deletion.bookmarkId != nil || deletion.reviewId != nil
        if removedLocally || hasCloudTarget {
            showPendingDeleteNotice("已从本书移除，云端同步中")
        } else {
            showPendingDeleteNotice("已记录删除意图，联网后自动同步")
        }
        if !store.cookie.isEmpty {
            // 是否真删以「本次刷新后的服务端索引」为准；刷新失败就保留意图，
            // 交给前台轮询 / 下次刷新重试，绝不在旧索引上动手。
            await refreshNotes()
        }
    }

    private func pendingDeletion(
        from tapped: WereadNoteRequest,
        cloudNote: WereadCloudNote?
    ) -> WereadPendingDeletion {
        let tappedText = normalizedText(tapped.text)
        let tappedRange = normalizedRange(tapped.entry?.range ?? "")
        // cloudNote(for:) 现在只在 range 精确或同文唯一时返回；这里再校验
        // 一次，确保同章同原文但不同位置的条目不会把服务端 ID 带进意图。
        let exactNote: WereadCloudNote? = {
            guard let cloudNote else { return nil }
            guard normalizedText(cloudNote.text) == tappedText else {
                return nil
            }
            let noteRange = normalizedRange(cloudNote.range)
            if !tappedRange.isEmpty {
                return noteRange == tappedRange ? cloudNote : nil
            }
            // 无 range 时 cloudNote 只可能是同文唯一 / ID 精确命中；可采信
            // reviewId，bookmarkId 仍按下面的服务端索引重新定位。
            return cloudNote
        }()

        // 不直接采信 cloudNoteEntries 绑定的 bookmarkId：同章同原文可能有
        // 两条不同 range 的划线，必须用本次点击的 range + 原文重新对服务端
        // bookmark，唯一命中才记 ID。无 range 时只按服务端 ID + 原文对。
        let chapterBookmarks = serverNotes[tapped.chapterUid] ?? []
        let resolvedBookmark: WereadBookmark? = {
            if !tappedRange.isEmpty {
                let matches = chapterBookmarks.filter { bookmark in
                    normalizedRange(bookmark.range) == tappedRange
                        && normalizedText(bookmark.markText) == tappedText
                }
                return matches.count == 1 ? matches[0] : nil
            }
            let candidateId = exactNote?.bookmarkId ?? ""
            guard !candidateId.isEmpty else { return nil }
            let matches = chapterBookmarks.filter { bookmark in
                guard bookmark.id == candidateId else { return false }
                return tappedText.isEmpty || normalizedText(bookmark.markText) == tappedText
            }
            return matches.count == 1 ? matches[0] : nil
        }()
        var bookmarkId = resolvedBookmark.flatMap(serverBookmarkId)
        let reviewId = exactNote?.reviewId
        // 有想法但 review 索引还没到时只删 bookmark 会留下孤儿想法，
        // 先不记 ID，等刷新后按章 + range/原文重新定位。
        if exactNote?.note.isEmpty == false, reviewId == nil {
            bookmarkId = nil
        }
        return WereadPendingDeletion(
            id: UUID(),
            chapterUid: tapped.chapterUid,
            chapterIdx: tapped.chapterIdx,
            text: tapped.text,
            range: tapped.entry?.range ?? "",
            entryId: tapped.entry?.id ?? "",
            bookmarkId: bookmarkId,
            reviewId: reviewId,
            createdAt: Date().timeIntervalSince1970
        )
    }

    private func enqueuePendingDeletion(_ deletion: WereadPendingDeletion) {
        pendingHighlightDeletions.removeAll { existing in
            if !deletion.entryId.isEmpty, existing.entryId == deletion.entryId,
               existing.chapterUid == deletion.chapterUid {
                return true
            }
            return samePendingDeletionTarget(existing, deletion)
        }
        pendingHighlightDeletions.append(deletion)
        if pendingHighlightDeletions.count > 50 {
            pendingHighlightDeletions.removeFirst(pendingHighlightDeletions.count - 50)
        }
    }

    private func samePendingDeletionTarget(
        _ lhs: WereadPendingDeletion,
        _ rhs: WereadPendingDeletion
    ) -> Bool {
        if let left = lhs.bookmarkId, let right = rhs.bookmarkId, left == right {
            return true
        }
        if let left = lhs.reviewId, let right = rhs.reviewId, left == right {
            return true
        }
        guard lhs.chapterUid == rhs.chapterUid else { return false }
        guard normalizedText(lhs.text) == normalizedText(rhs.text) else { return false }
        let leftRange = normalizedRange(lhs.range)
        let rightRange = normalizedRange(rhs.range)
        if !leftRange.isEmpty || !rightRange.isEmpty {
            return leftRange == rightRange
        }
        return true
    }

    private func showPendingDeleteNotice(_ message: String) {
        pendingDeleteNoticeToken += 1
        let token = pendingDeleteNoticeToken
        pendingDeleteNotice = message
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            guard token == pendingDeleteNoticeToken else { return }
            pendingDeleteNotice = nil
        }
    }

    // MARK: - 待上传队列

    /// 保存失败时把这条想法写进小体积临时队列。返回 false 表示没有可重试的
    /// 定位信息（例如新建缺 range/原文），调用方仍应提示失败。
    @MainActor
    @discardableResult
    private func enqueuePendingUpload(
        bookId: String,
        chapterUid: Int,
        chapterIdx: Int,
        range: String,
        markText: String,
        note: String,
        reviewId: String?
    ) -> Bool {
        // 没有账号就不写队列：待传项只对当前登录用户有意义。
        guard !store.cookie.isEmpty, !bookId.isEmpty else { return false }
        let rangeKey = normalizedRange(range)
        let textKey = normalizedText(markText)
        let noteKey = normalizedText(note)
        let reviewKey = normalizedText(reviewId ?? "")
        // 编辑已有想法靠 reviewId 定位，不依赖原文/range（整章想法没有原文）；
        // 新建必须同时有原文与 range，否则刷新后无法可靠定位。
        // 唯一例外：整章想法（range 与原文都空、但有想法正文）**必须允许入队**——
        // 否则「不划线直接写笔记」在云端失败时连本地兜底都没有，等于直接丢内容。
        let isChapterThought = rangeKey.isEmpty && textKey.isEmpty && !noteKey.isEmpty
        if reviewKey.isEmpty, !isChapterThought, rangeKey.isEmpty || textKey.isEmpty {
            return false
        }
        if isChapterThought, reviewKey.isEmpty {
            let line =
                "待传整章想法暂存 book=\(bookId) chapter=\(chapterUid) noteLen=\(noteKey.count)"
            WereadService.screenDiag(line)
            FlareDiagnostics.shared.record(.weread, "WARN", line)
        }

        let now = Date().timeIntervalSince1970
        let item = WereadPendingUpload(
            bookId: bookId,
            chapterUid: chapterUid,
            chapterIdx: chapterIdx,
            range: rangeKey,
            markText: textKey,
            note: noteKey,
            reviewId: reviewKey.isEmpty ? nil : reviewKey,
            createdAt: now
        )
        pendingUploads = WereadPendingUploadStore.insert(
            item,
            into: pendingUploads,
            now: now
        )
        persistPendingUploads()
        let line =
            "待传笔记暂存 book=\(bookId) chapter=\(chapterUid) " +
            "count=\(pendingUploads.count)"
        WereadService.screenDiag(line)
        FlareDiagnostics.shared.record(.weread, "WARN", line)
        return true
    }

    @MainActor
    private func persistPendingUploads() {
        pendingUploads = WereadPendingUploadStore.normalized(pendingUploads)
        WereadPendingUploadStore.save(pendingUploads)
    }

    /// 上传成功 / 用户删除某条内容后，按「reviewId 精确」或
    /// 「章 + range + 原文 + 想法正文」精确移除队列项。
    ///
    /// `matchAnyNote` 只给「本次保存已经覆盖同段新建草稿」用：同段同原文在
    /// 队列里只会保留一条新建项，这次成功的新正文就是它的最终版本，旧正文
    /// 必须清掉，否则稍后重试会把刚保存的内容又改回旧稿。
    @MainActor
    private func removePendingUploadsMatching(
        bookId: String,
        chapterUid: Int,
        reviewId: String?,
        text: String,
        range: String,
        note: String,
        matchAnyNote: Bool = false
    ) {
        let reviewKey = normalizedText(reviewId ?? "")
        let textKey = normalizedText(text)
        let rangeKey = normalizedRange(range)
        let noteKey = normalizedText(note)
        guard !reviewKey.isEmpty || (!textKey.isEmpty && !rangeKey.isEmpty) else {
            return
        }
        let before = pendingUploads.count
        pendingUploads.removeAll { item in
            guard item.bookId == bookId, item.chapterUid == chapterUid else {
                return false
            }
            if !reviewKey.isEmpty, normalizedText(item.reviewId ?? "") == reviewKey {
                return true
            }
            // 本次保存已经覆盖了同一段的新建项：即使草稿正文变过，
            // 旧待传项也不能留着在稍后重试时覆盖刚保存的新正文。
            if matchAnyNote, item.reviewId == nil,
               normalizedRange(item.range) == rangeKey,
               normalizedText(item.markText) == textKey {
                return true
            }
            return normalizedRange(item.range) == rangeKey
                && normalizedText(item.markText) == textKey
                && normalizedText(item.note) == noteKey
        }
        guard pendingUploads.count != before else { return }
        persistPendingUploads()
        if pendingUploads.isEmpty {
            pendingUploadNoticeToken += 1
            pendingUploadNotice = nil
        }
    }

    private func showPendingUploadNotice(_ message: String) {
        pendingUploadNoticeToken += 1
        let token = pendingUploadNoticeToken
        pendingUploadNotice = message
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 4_000_000_000)
            guard token == pendingUploadNoticeToken else { return }
            pendingUploadNotice = nil
        }
    }

    /// 逐本重试队列里的**全部** bookId，不只当前书。每本先拉新的划线与
    /// 想法索引做去重，再逐条 editReview / uploadHighlight；成功即清。
    /// 任何一本索引拉取失败时保留该本队列，等前台重试或下次刷新。
    @MainActor
    private func flushPendingUploads() async {
        guard !pendingUploadFlushInFlight else { return }
        // 过期清理不能只在 App 启动时做：前台长期挂着重试时，也要让超过
        // 7 天的失败项及时消失，避免一直占 UserDefaults。
        let fresh = WereadPendingUploadStore.normalized(pendingUploads)
        if fresh != pendingUploads {
            pendingUploads = fresh
            WereadPendingUploadStore.save(fresh)
            if pendingUploads.isEmpty {
                pendingUploadNoticeToken += 1
                pendingUploadNotice = nil
            }
        }
        guard !pendingUploads.isEmpty else { return }
        let cookie = store.cookie
        guard !cookie.isEmpty else { return }

        pendingUploadFlushInFlight = true
        defer { pendingUploadFlushInFlight = false }

        let service = WereadService.shared
        let snapshot = pendingUploads
        let groups = Dictionary(grouping: snapshot, by: { $0.bookId })
        var changed = false
        var uploadedCount = 0

        for bookId in groups.keys.sorted() {
            guard let items = groups[bookId], !items.isEmpty else { continue }
            guard !Task.isCancelled else { break }

            let bookmarks: [WereadBookmark]
            do {
                bookmarks = try await service.bookmarks(
                    bookId: bookId,
                    cookie: cookie
                )
            } catch {
                continue
            }
            // nil 表示想法索引拉取失败，不是「云端没有想法」；整本保留。
            guard let reviews = await service.ownReviews(
                bookId: bookId,
                cookie: cookie
            ) else {
                continue
            }

            for item in items {
                guard !Task.isCancelled else { break }
                guard pendingUploads.contains(where: { $0 == item }) else {
                    continue
                }
                let outcome = await flushPendingUpload(
                    item,
                    bookmarks: bookmarks,
                    reviews: reviews,
                    cookie: cookie
                )
                switch outcome {
                case .kept:
                    break
                case .removed:
                    pendingUploads.removeAll { $0 == item }
                    changed = true
                case .uploaded:
                    pendingUploads.removeAll { $0 == item }
                    changed = true
                    uploadedCount += 1
                }
            }
        }

        guard changed else { return }
        persistPendingUploads()
        // 队列一有变化就重新拉当前书的双索引：除了真正上传成功，
        // 「服务端已经有了、只是移掉本地项」也必须刷新，否则列表仍停在旧索引。
        await reloadNotesForSync()
        if pendingUploads.isEmpty {
            showPendingUploadNotice(
                uploadedCount > 0 ? "暂存笔记已全部上传" : "暂存笔记已与云端一致"
            )
        } else if uploadedCount > 0 {
            showPendingUploadNotice("已上传 \(uploadedCount) 条暂存笔记")
        } else {
            showPendingUploadNotice("待同步笔记已核对")
        }
        let line =
            "待传笔记上传 uploaded=\(uploadedCount) 剩余=\(pendingUploads.count)"
        WereadService.screenDiag(line)
        FlareDiagnostics.shared.record(
            .weread,
            pendingUploads.isEmpty ? "RES" : "WARN",
            line
        )
    }

    /// 单条重试：reviewId 走幂等编辑；新建先按 range + 原文/正文找服务端
    /// 已有条目，命中就转为编辑或确认，找不到才真正新建。
    @MainActor
    private func flushPendingUpload(
        _ item: WereadPendingUpload,
        bookmarks: [WereadBookmark],
        reviews: [WereadOwnReview],
        cookie: String
    ) async -> WereadPendingUploadOutcome {
        let service = WereadService.shared
        let reviewKey = normalizedText(item.reviewId ?? "")
        let rangeKey = normalizedRange(item.range)
        let textKey = normalizedText(item.markText)
        let noteKey = normalizedText(item.note)
        let chapterBookmarks = bookmarks.filter { $0.chapterUid == item.chapterUid }
        let chapterReviews = reviews.filter { $0.chapterUid == item.chapterUid }

        if !reviewKey.isEmpty {
            if let existing = chapterReviews.first(where: {
                $0.reviewId == reviewKey
            }) {
                if normalizedText(existing.content) == noteKey {
                    return .removed
                }
            }
            // 索引可能被截断或还没刷新；按 reviewId 编辑只命中那一条。
            let ok = await service.editReview(
                reviewId: reviewKey,
                content: noteKey,
                cookie: cookie
            )
            return ok ? .uploaded : .kept
        }

        // 整章想法：没有划线位置，按 chapterUid + 正文对齐/新建（type=4）。
        if rangeKey.isEmpty, textKey.isEmpty {
            guard !noteKey.isEmpty else { return .kept }
            if chapterReviews.contains(where: {
                normalizedText($0.content) == noteKey
            }) {
                return .removed
            }
            let ok = await service.uploadHighlight(
                bookId: item.bookId,
                chapterUid: item.chapterUid,
                chapterIdx: item.chapterIdx,
                range: "",
                markText: "",
                note: noteKey,
                cookie: cookie
            )
            return ok ? .uploaded : .kept
        }

        guard !rangeKey.isEmpty, !textKey.isEmpty else { return .kept }

        let exactReviews = chapterReviews.filter { review in
            guard normalizedRange(review.range) == rangeKey else { return false }
            if normalizedText(review.abstract) == textKey { return true }
            // 服务端可能截断 abstract；同 range 且正文一致时仍视为同一条。
            return !noteKey.isEmpty && normalizedText(review.content) == noteKey
        }
        let exactBookmarks = chapterBookmarks.filter { bookmark in
            normalizedRange(bookmark.range) == rangeKey
                && normalizedText(bookmark.markText) == textKey
        }

        // 同段多想法对不上具体一条时宁可不传，避免改错或重复新建。
        guard exactReviews.count <= 1 else { return .kept }
        if let review = exactReviews.first {
            if noteKey.isEmpty { return .removed }
            if normalizedText(review.content) == noteKey { return .removed }
            let ok = await service.editReview(
                reviewId: review.reviewId,
                content: noteKey,
                cookie: cookie
            )
            return ok ? .uploaded : .kept
        }

        if noteKey.isEmpty {
            // 纯划线：range + 原文命中任意 bookmark 就说明云端已有这段线。
            if !exactBookmarks.isEmpty { return .removed }
        } else if exactBookmarks.contains(where: {
            normalizedText($0.note) == noteKey
        }) {
            // bookmark 已带同一条想法（服务端把 review 关联进 note 的情况）。
            return .removed
        }

        let ok = await service.uploadHighlight(
            bookId: item.bookId,
            chapterUid: item.chapterUid,
            chapterIdx: item.chapterIdx,
            range: rangeKey,
            markText: textKey,
            note: noteKey,
            cookie: cookie
        )
        return ok ? .uploaded : .kept
    }

    /// 用户重新划了同一段：旧删除意图视为已被新操作覆盖，不能继续遮住新划线。
    private func acknowledgeHighlightRecreated(
        _ item: WereadHighlight,
        chapterUid: Int
    ) {
        let text = normalizedText(item.text)
        let range = normalizedRange(item.range ?? "")
        pendingHighlightDeletions.removeAll { deletion in
            guard deletion.chapterUid == chapterUid else { return false }
            if !item.id.isEmpty, deletion.entryId == item.id { return true }
            guard normalizedText(deletion.text) == text else { return false }
            let deletionRange = normalizedRange(deletion.range)
            if !deletionRange.isEmpty || !range.isEmpty {
                return deletionRange == range
            }
            return true
        }
        if pendingHighlightDeletions.isEmpty {
            pendingDeleteNoticeToken += 1
            pendingDeleteNotice = nil
        }
    }

    @discardableResult
    private func removeLocalHighlight(_ tapped: WereadNoteRequest) -> Bool {
        let chapterUid = tapped.chapterUid
        guard chapterUid > 0 else { return false }
        let entryId = tapped.entry?.id ?? ""
        let text = normalizedText(tapped.text)
        let range = normalizedRange(tapped.entry?.range ?? "")
        var list = highlights[chapterUid] ?? []
        var removed = false
        let position: Int?
        if !entryId.isEmpty, let exact = list.firstIndex(where: { $0.id == entryId }) {
            position = exact
        } else {
            let matches = list.indices.filter { offset in
                guard normalizedText(list[offset].text) == text else { return false }
                if !range.isEmpty {
                    return normalizedRange(list[offset].range ?? "") == range
                }
                return true
            }
            position = matches.count == 1 ? matches.first : nil
        }
        if let position {
            list.remove(at: position)
            highlights[chapterUid] = list
            removed = true
        }
        if WereadLegacyHighlightStore.removeMatching(
            bookId: target.book.id,
            chapterUid: chapterUid,
            entryId: entryId,
            text: tapped.text,
            range: range
        ) {
            removed = true
        }
        return removed
    }

    private func isPendingHighlightDeletion(
        chapterUid: Int,
        text: String,
        range: String?,
        ids: [String]
    ) -> Bool {
        let textKey = normalizedText(text)
        let rangeKey = normalizedRange(range ?? "")
        return pendingHighlightDeletions.contains { deletion in
            guard deletion.chapterUid == chapterUid else { return false }
            if ids.contains(where: { id in
                !id.isEmpty
                    && (id == deletion.entryId
                        || id == deletion.bookmarkId
                        || id == deletion.reviewId)
            }) {
                return true
            }
            guard !textKey.isEmpty, normalizedText(deletion.text) == textKey else {
                return false
            }
            let deletionRange = normalizedRange(deletion.range)
            if !deletionRange.isEmpty {
                return deletionRange == rangeKey
            }
            return true
        }
    }

    private func matchingBookmarks(
        for deletion: WereadPendingDeletion
    ) -> [WereadBookmark] {
        let bookmarks = serverNotes[deletion.chapterUid] ?? []
        let text = normalizedText(deletion.text)
        let range = normalizedRange(deletion.range)
        if !range.isEmpty {
            // range 存在时只认 range 精确命中，原文只做一致性校验。
            // 查不到必须返回空：同章同原文可能落在别的位置，按原文兜底会误删。
            return bookmarks.filter { bookmark in
                guard normalizedRange(bookmark.range) == range else { return false }
                return normalizedText(bookmark.markText) == text
            }
        }
        // 没有 range 时不能只凭同文去删云端：旧本机镜像可能刚好和另一条
        // 云端划线同文，但并不是同一条。只接受点击时带回来的服务端 id。
        // bookmarkId 是服务端索引里确认过的划线 ID，优先于页面可能携带的
        // 临时 entryId；否则会把「云端确实还在」误判成「按临时 ID 查不到」。
        let id = !(deletion.bookmarkId ?? "").isEmpty
            ? (deletion.bookmarkId ?? "")
            : deletion.entryId
        guard !id.isEmpty else { return [] }
        return bookmarks.filter {
            guard $0.id == id else { return false }
            return text.isEmpty || normalizedText($0.markText) == text
        }
    }

    private func matchingReviews(
        for deletion: WereadPendingDeletion,
        bookmark: WereadBookmark?
    ) -> [WereadOwnReview] {
        let reviews = ownReviews.filter { $0.chapterUid == deletion.chapterUid }
        let text = normalizedText(deletion.text)
        let bookmarkText = normalizedText(bookmark?.markText ?? "")
        let range = normalizedRange(deletion.range)
        if !range.isEmpty {
            // 同上：range 存在就只认 range 精确命中，原文用于一致性校验。
            // 查不到返回空，不能用「同章同 abstract」兜底误删别的想法。
            return reviews.filter { review in
                guard normalizedRange(review.range) == range else { return false }
                let abstract = normalizedText(review.abstract)
                if !text.isEmpty { return abstract == text }
                if !bookmarkText.isEmpty { return abstract == bookmarkText }
                return false
            }
        }
        // 无 range 时只接受能精确对上的服务端想法 id。
        // reviewId 同理是服务端确认过的想法 ID，优先于页面临时 entryId。
        let id = !(deletion.reviewId ?? "").isEmpty
            ? (deletion.reviewId ?? "")
            : deletion.entryId
        guard !id.isEmpty else { return [] }
        return reviews.filter { review in
            guard review.reviewId == id else { return false }
            return text.isEmpty || normalizedText(review.abstract) == text
        }
    }

    private func pendingDeletionTarget(
        for deletion: WereadPendingDeletion
    ) -> WereadPendingDeletionTarget {
        let bookmarks = serverNotes[deletion.chapterUid] ?? []
        var bookmark: WereadBookmark?
        if let bookmarkId = deletion.bookmarkId, !bookmarkId.isEmpty,
           let exact = bookmarks.first(where: { $0.id == bookmarkId }),
           bookmarkMatchesDeletion(exact, deletion) {
            bookmark = exact
        } else {
            // 服务端 ID 失效（如删除后重新上传换了 ID）时，退回严格 range 匹配；
            // 仍然绝不按同文兜底。
            let matches = matchingBookmarks(for: deletion)
            if matches.count > 1 {
                return WereadPendingDeletionTarget(bookmark: nil, review: nil, ambiguous: true)
            }
            bookmark = matches.first
        }

        var review: WereadOwnReview?
        if let reviewId = deletion.reviewId, !reviewId.isEmpty,
           let exact = ownReviews.first(where: { $0.reviewId == reviewId }),
           reviewMatchesDeletion(exact, deletion) {
            review = exact
        } else {
            let matches = matchingReviews(for: deletion, bookmark: bookmark)
            if matches.count > 1 {
                return WereadPendingDeletionTarget(bookmark: bookmark, review: nil, ambiguous: true)
            }
            review = matches.first
        }
        return WereadPendingDeletionTarget(
            bookmark: bookmark,
            review: review,
            ambiguous: false
        )
    }

    /// 服务端 ID 只有在 range + 原文都对得上时才能用于删除；否则同章同原文
    /// 的另一条条目可能被绑错 ID，直接删就会误删。
    private func bookmarkMatchesDeletion(
        _ bookmark: WereadBookmark,
        _ deletion: WereadPendingDeletion
    ) -> Bool {
        let text = normalizedText(deletion.text)
        if !text.isEmpty, normalizedText(bookmark.markText) != text {
            return false
        }
        let range = normalizedRange(deletion.range)
        if !range.isEmpty {
            return normalizedRange(bookmark.range) == range
        }
        return true
    }

    /// 想法 ID 同样要校验章与 range；无 range 时 ID 精确即可。
    private func reviewMatchesDeletion(
        _ review: WereadOwnReview,
        _ deletion: WereadPendingDeletion
    ) -> Bool {
        guard review.chapterUid == deletion.chapterUid else { return false }
        let text = normalizedText(deletion.text)
        if !text.isEmpty, normalizedText(review.abstract) != text {
            return false
        }
        let range = normalizedRange(deletion.range)
        if !range.isEmpty {
            return normalizedRange(review.range) == range
        }
        return true
    }

    /// 只有「晚于意图创建时间」且本次成功刷到的双索引才能证明云端已无此条；
    /// 旧索引里找不到不能算删除成功，否则上传稍晚落地会把划线又带回来。
    private func pendingDeletionIsGone(
        _ deletion: WereadPendingDeletion,
        generation: Int
    ) -> Bool {
        guard serverNotesLoaded, ownReviewsLoaded, notesRefreshSucceeded else {
            return false
        }
        guard generation == notesRefreshGeneration else { return false }
        guard notesIndexUpdatedAt >= deletion.createdAt else { return false }
        if !deletion.entryId.isEmpty,
           inFlightHighlightUploadIDs.contains("\(deletion.chapterUid):\(deletion.entryId)") {
            return false
        }
        let hasLocator =
            !normalizedText(deletion.text).isEmpty
            || !normalizedRange(deletion.range).isEmpty
            || !deletion.entryId.isEmpty
            || !(deletion.bookmarkId ?? "").isEmpty
            || !(deletion.reviewId ?? "").isEmpty
        guard hasLocator else { return false }
        let target = pendingDeletionTarget(for: deletion)
        guard !target.ambiguous else { return false }
        guard target.bookmark == nil, target.review == nil else { return false }

        let range = normalizedRange(deletion.range)
        if !range.isEmpty {
            // range 查不到时，若同 range 仍有别的条目（原文变了），或没有
            // 服务端 ID、仅靠 range 定位且本章别处仍有同原文条目（range 格式
            // 可能不一致），都不能确认目标已删；保留意图下次再核对。
            // 有服务端 ID 时以 ID 从索引消失为准，同文另一条不算目标仍在。
            let text = normalizedText(deletion.text)
            let bookmarkId = deletion.bookmarkId ?? ""
            let reviewId = deletion.reviewId ?? ""
            let hasServerID = !bookmarkId.isEmpty || !reviewId.isEmpty
            let chapterBookmarks = serverNotes[deletion.chapterUid] ?? []
            let chapterReviews = ownReviews.filter { $0.chapterUid == deletion.chapterUid }
            // 只要原记录的服务端 ID 还在，就不能因 range/原文暂时对不上而
            // 清掉意图；否则用户会看到「待同步」消失但云端划线仍存在。
            if !bookmarkId.isEmpty,
               chapterBookmarks.contains(where: { $0.id == bookmarkId }) {
                return false
            }
            if !reviewId.isEmpty,
               chapterReviews.contains(where: { $0.reviewId == reviewId }) {
                return false
            }
            if chapterBookmarks.contains(where: { normalizedRange($0.range) == range }) {
                return false
            }
            if chapterReviews.contains(where: { normalizedRange($0.range) == range }) {
                return false
            }
            if !hasServerID, !text.isEmpty,
               chapterBookmarks.contains(where: { normalizedText($0.markText) == text }) {
                return false
            }
            if !hasServerID, !text.isEmpty,
               chapterReviews.contains(where: { normalizedText($0.abstract) == text }) {
                return false
            }
            return true
        }
        // 有服务端 ID 且无 range：ID 已从本次索引消失才算云端确实删了。
        // 若 ID 还在但原文对不上，不能当「已删」静默清队列，否则会留一条
        // 用户以为已删除的划线。
        let bookmarkId = deletion.bookmarkId ?? ""
        let reviewId = deletion.reviewId ?? ""
        if !bookmarkId.isEmpty,
           (serverNotes[deletion.chapterUid] ?? []).contains(where: { $0.id == bookmarkId }) {
            return false
        }
        if !reviewId.isEmpty,
           ownReviews.contains(where: {
               $0.chapterUid == deletion.chapterUid && $0.reviewId == reviewId
           }) {
            return false
        }
        if !bookmarkId.isEmpty || !reviewId.isEmpty {
            return true
        }
        // 既没有服务端 ID 也没有 range：只有本章完全不含这段原文，
        // 才能确认云端确实没有；同文但定位不明时保留意图，绝不猜着删。
        let text = normalizedText(deletion.text)
        guard !text.isEmpty else { return false }
        let chapterBookmarks = serverNotes[deletion.chapterUid] ?? []
        if chapterBookmarks.contains(where: { normalizedText($0.markText) == text }) {
            return false
        }
        let chapterReviews = ownReviews.filter { $0.chapterUid == deletion.chapterUid }
        if chapterReviews.contains(where: { normalizedText($0.abstract) == text }) {
            return false
        }
        return true
    }

    @MainActor
    private func flushPendingDeletions(generation: Int) async {
        guard !pendingDeletionFlushInFlight else { return }
        guard !pendingHighlightDeletions.isEmpty else {
            pendingDeleteNotice = nil
            return
        }
        guard !store.cookie.isEmpty, deletingNoteID == nil else { return }
        // 只在「划线与想法索引刚在本轮成功刷新」后动手。loadBookmarks 失败时
        // serverNotesLoaded 还是上次的 true，光凭它会把旧索引当新结果误删。
        guard notesRefreshSucceeded, generation == notesRefreshGeneration else {
            return
        }
        guard serverNotesLoaded, ownReviewsLoaded else { return }

        pendingDeletionFlushInFlight = true
        defer { pendingDeletionFlushInFlight = false }
        pendingHighlightDeletions.removeAll {
            pendingDeletionIsGone($0, generation: generation)
        }
        guard !pendingHighlightDeletions.isEmpty else {
            pendingDeleteNotice = nil
            return
        }

        let service = WereadService.shared
        let cookie = store.cookie
        var acted = false
        for deletion in pendingHighlightDeletions {
            // flush 期间可能有新的 refresh 开始/失败，索引会变旧；每删一条前
            // 重新确认仍是「本次成功刷新 + 同一 generation」。
            guard notesRefreshSucceeded, generation == notesRefreshGeneration else {
                return
            }
            let target = pendingDeletionTarget(for: deletion)
            guard !target.ambiguous else { continue }
            // 想法索引没拉到时不删任何可能带想法的条目；纯划线仍可先删
            // bookmark，等索引恢复后再核对/清理，避免整个队列被卡住。
            let needsReviewIndex =
                !(deletion.reviewId ?? "").isEmpty
                || target.bookmark?.note.isEmpty == false
            if needsReviewIndex, !ownReviewsLoaded {
                continue
            }

            var reviewDeleted = false
            if let reviewId = target.review?.reviewId, !reviewId.isEmpty {
                guard await service.deleteReview(reviewId: reviewId, cookie: cookie) else {
                    continue
                }
                acted = true
                reviewDeleted = true
                guard notesRefreshSucceeded, generation == notesRefreshGeneration else {
                    return
                }
            }

            if let bookmark = target.bookmark,
               let bookmarkId = serverBookmarkId(bookmark) {
                let intentHadReview = !(deletion.reviewId ?? "").isEmpty
                if !bookmark.note.isEmpty, target.review == nil,
                   !intentHadReview, !reviewDeleted {
                    // 只有内联想法、又没有可安全删除的 reviewId：
                    // 不能只删划线留下孤儿想法。
                    continue
                }
                guard await service.removeBookmark(bookmarkId: bookmarkId, cookie: cookie) else {
                    continue
                }
                acted = true
            }
        }

        guard acted else { return }
        guard await reloadNotesForSync() else { return }
        let confirmGeneration = notesRefreshGeneration
        pendingHighlightDeletions.removeAll {
            pendingDeletionIsGone($0, generation: confirmGeneration)
        }
        if pendingHighlightDeletions.isEmpty {
            pendingDeleteNotice = nil
        }
    }

    /// 只清理内存里的划线镜像，不写本机。
    /// 删除想法时只清 note，删除整条时把内存镜像一起移除；真正的删除
    /// 结果以随后 `refreshNotes()` 拉到的云端数据为准。
    private func clearLocalMirror(of note: WereadCloudNote, removeHighlight: Bool) {
        let chapterUid = note.chapterUid
        guard chapterUid > 0 else { return }
        var list = highlights[chapterUid] ?? WereadLegacyHighlightStore.load(
            bookId: target.book.id,
            chapterUid: chapterUid
        )
        guard !list.isEmpty else { return }
        let text = normalizedText(note.text)
        let ids = Set([note.id, note.bookmarkId, note.reviewId].compactMap { $0 })
        let matches: (WereadHighlight) -> Bool = { item in
            ids.contains(item.id) || (!text.isEmpty && normalizedText(item.text) == text)
        }
        if removeHighlight {
            let filtered = list.filter { !matches($0) }
            guard filtered.count != list.count else { return }
            list = filtered
        } else {
            var changed = false
            for position in list.indices where matches(list[position]) {
                if !list[position].note.isEmpty {
                    list[position] = WereadHighlight(
                        id: list[position].id,
                        text: list[position].text,
                        note: "",
                        range: list[position].range
                    )
                    changed = true
                }
            }
            guard changed else { return }
        }
        highlights[chapterUid] = list
    }

    // MARK: - 加载

    /// 通过官方 `/web/trans/pdfepub` 在 PDF / 电子书之间切换。
    ///
    /// 点下去后先重新拉 `/web/book/info` 核对服务端当前格式、`otherType`
    /// 和阅读权益；只有确认另一格式确实存在且就是目标格式才发切换请求。
    /// 纯 PDF 没有 `otherType`，只给明确提示，不 POST、不展示官方 404
    /// 原文，也不在本机 OCR 或伪造文本层。
    @MainActor
    private func requestFormatSwitch(to newFormat: WereadBookFormatKind) async {
        guard newFormat == .pdf || newFormat == .epub else { return }
        guard !formatBusy else { return }
        formatBusy = true
        formatMessage = nil
        defer { formatBusy = false }

        let bookId = target.book.id
        let service = WereadService.shared
        // 纯 PDF 书且用户没点「切换为电子书」：直接走原生按页渲染（不甩网页版）。
        if !forceTextMode, service.isPDFBook(id: target.book.id) {
            loadToken += 1
            notesToken += 1
            chapters = []
            html = ""
            cache = [:]
            cacheOrder = []
            highlights = [:]
            serverNotes = [:]
            ownReviews = []
            ownReviewsLoaded = false
            isPDF = true
            loading = false
            errorMessage = nil
            showPDFReader = true
            return
        }
        // 过期 cookie 会让详情接口拿不到格式；先走和首开相同的会话恢复，
        // 再以详情接口为准，避免拿旧缓存直接点出 404。
        await prepareSessionForFormat()
        // 点切换时那一次 /web/book/info 可能因网络抖动/8s 超时失败，
        // 单次失败就弹「暂时无法切换」是用户报的 bug。加有限重试：
        // 共 3 次、短退避，仍拿不到才提示，并区分「网络/超时」与「官方无格式」。
        var verified: WereadBookFormatInfo?
        for attempt in 0..<3 {
            if attempt > 0 {
                try? await Task.sleep(nanoseconds: 600_000_000) // 0.6s
            }
            guard !Task.isCancelled else { return }
            verified = await service.bookFormat(
                bookId: bookId,
                cookie: store.cookie,
                forceRefresh: true
            )
            if verified != nil { break }
        }
        guard let verified else {
            WereadService.screenDiag(
                "book/info book=\(bookId) 切换前拉格式 3 次均失败(cookie空=\(store.cookie.isEmpty))"
            )
            formatMessage = store.cookie.isEmpty
                ? "微信读书登录状态失效，请重新登录后切换格式。"
                : "暂时连不上微信读书（网络或超时），已重试 3 次仍拿不到官方格式，请联网后重试。"
            return
        }
        formatInfo = verified
        formatConfirmedOnline = true

        var chapterUid = current?.uid ?? 0
        var offset = max(scrollOffset, 0)
        if !isPDF, offset <= 0, scrollFraction > 0.001, let chapter = current {
            offset = Int(Double(max(chapter.wordCount, 1)) * scrollFraction)
        }
        // PDF 画布没有原生章节目录，切换位置以官方同步的阅读进度为准。
        if isPDF || chapterUid <= 0 {
            if let progress = await store.progress(for: bookId) {
                chapterUid = progress.chapterUid
                offset = progress.chapterOffset
            }
        }

        if verified.current == newFormat {
            // 服务端已经是目标格式（例如刚在官方 App 切过），本地状态
            // 过期。不需要再 POST，直接按目标格式重新载入并保持进度。
            await applyFormatSwitch(
                to: newFormat,
                bookId: bookId,
                chapterUid: chapterUid,
                offset: offset
            )
            return
        }
        guard verified.canSwitch, verified.alternate == newFormat else {
            formatMessage = formatSwitchUnavailableMessage(
                for: verified,
                target: newFormat
            )
            return
        }
        // 官方只要求回包的 `chapterUid >= 0`，请求侧没有进度时也照样
        // 发 `uid = 0`，由服务端决定切到哪一章；不要在本机提前判死。

        do {
            let result = try await service.switchBookFormat(
                bookId: bookId,
                to: newFormat,
                chapterUid: chapterUid,
                offset: offset,
                cookie: store.cookie
            )
            formatInfo = verified.switching(to: newFormat)
            await applyFormatSwitch(
                to: newFormat,
                bookId: bookId,
                chapterUid: result.chapterUid,
                offset: result.chapterOffset
            )
        } catch {
            // 404 不等于「官方没有该格式」：服务端 book/info 已声明
            // alternate/canSwitch，说明有另一格式，此时 404 更可能是
            // /web/trans/pdfepub 路径或参数不被当前官方接受（该接口本就是
            // 我们自己对接的、并非抓包证实）。给准确判据，不一口咬定不支持。
            WereadService.screenDiag(
                "trans/pdfepub book=\(bookId) to=\(newFormat.rawValue) " +
                "current=\(verified.current.rawValue) alt=\(verified.alternate?.rawValue ?? "nil") " +
                "canSwitch=\(verified.canSwitch) 失败: \(error.localizedDescription)"
            )
            formatMessage = formatSwitchFailureMessage(
                error,
                target: newFormat,
                info: verified
            )
        }
    }

    /// 按切换结果跳到目标阅读器。PDF 用官方阅读器 URL 带章节/偏移，
    /// 电子书恢复原生阅读器并沿用同一进度。
    @MainActor
    private func applyFormatSwitch(
        to newFormat: WereadBookFormatKind,
        bookId: String,
        chapterUid: Int,
        offset: Int
    ) async {
        // 旧格式遗留的笔记跳转/面板恢复意图不能跨格式生效，否则切回 PDF
        // 后可能被迟到的 onDismiss 再次收起阅读页。
        pendingPDFNoteJump = nil
        openNotesAfterPDFClose = false
        pdfJumpNotice = nil
        if newFormat == .pdf {
            webURLOverride = WereadService.shared.readerURLString(
                bookId: bookId,
                chapterUid: chapterUid,
                jumpType: "switchFormat",
                offset: offset
            )
            pdfZoomScale = 1
            isPDF = true
            showWeb = true
        } else {
            webURLOverride = nil
            showWeb = false
            isPDF = false
            pdfZoomScale = 1
            await load(
                force: true,
                restore: WereadFormatSwitchResult(
                    chapterUid: chapterUid,
                    chapterOffset: offset
                )
            )
        }
    }

    private func formatSwitchUnavailableMessage(
        for info: WereadBookFormatInfo,
        target: WereadBookFormatKind
    ) -> String {
        if info.current == .pdf, target == .epub {
            return "这本书官方没有可切换的电子书版。纯 PDF 无法在本机生成文本版。"
        }
        if info.current == .epub, target == .pdf {
            return "这本书官方没有提供可切换的 PDF 版。"
        }
        return "这本书官方没有提供可切换的其他格式。"
    }

    private func formatSwitchFailureMessage(
        _ error: Error,
        target: WereadBookFormatKind,
        info: WereadBookFormatInfo
    ) -> String {
        let targetName = target == .pdf ? "PDF" : "电子书"
        if let wereadError = error as? WereadError {
            switch wereadError {
            case .http(let code) where code == 404:
                // 服务端已声明有 alternate 且可切，接口却 404 → 是切换接口
                // 本身失效/参数不对，不是「这本书没这个格式」。据实说明。
                if info.canSwitch, info.alternate == target {
                    return "这本书官方显示有\(targetName)版，但切换接口暂时不可用（404），" +
                        "已记录诊断；不是这本书没有该格式。"
                }
                return "这本书官方没有提供可切换的\(targetName)版。"
            case .notLoggedIn:
                return "登录状态已过期，请重新登录后再切换格式。"
            default:
                break
            }
        }
        return "暂时无法切换到\(targetName)。请确认网络和阅读权益后重试；" +
            "纯 PDF 不会在本机生成文本层。"
    }

    /// 切到官方网页阅读页，并清掉原生章节状态。
    ///
    /// PDF 没有文本层，原生的目录/正文接口只会回空。格式未确认、
    /// 或正文接口已经回空的书都走这里，绝不停在白屏。
    @MainActor
    private func enterOfficialReaderPage(bookId: String) {
        loadToken += 1
        notesToken += 1
        chapters = []
        html = ""
        cache = [:]
        cacheOrder = []
        highlights = [:]
        serverNotes = [:]
        serverNotesLoaded = false
        ownReviews = []
        ownReviewsLoaded = false
        notesLoading = true
        notesError = nil
        ownReviewsError = nil
        pdfJumpNotice = nil
        pdfChapterTitles = [:]
        isPDF = true
        loading = false
        errorMessage = nil
        webURLOverride = WereadService.shared.readerURLString(bookId: bookId)
        showWeb = true
        let bookmarkToken = notesToken
        Task {
            await loadOfficialPDFNotes(bookId: bookId, token: bookmarkToken)
        }
        WereadService.screenDiag(
            "进官方阅读页 book=\(bookId) 格式=\(formatInfo?.current.rawValue ?? "nil")"
        )
    }

    /// PDF 不进入原生章节阅读器，但云端笔记索引仍要拉。
    ///
    /// `bookmarklist` 和 `review/list` 与正文分片无关，PDF 也能正常返回。
    /// 这里只把结果装进内存供笔记面板显示；`chapters` 为空时旧划线迁移
    /// 会在 `migrateLegacyHighlightsIfNeeded` 里直接跳过，不会误上传。
    @MainActor
    private func loadOfficialPDFNotes(bookId: String, token: Int) async {
        guard token == notesToken else { return }
        await loadPDFChapterTitles(bookId: bookId, token: token)
        guard token == notesToken else { return }
        await loadBookmarks(bookId: bookId, token: token)
        guard token == notesToken else { return }
        // loadBookmarks 结束时会先把 notesLoading 置 false；想法索引还没回来，
        // 继续显示同步状态，避免面板短暂误报「没有笔记」。
        notesLoading = true
        await loadOwnReviews()
        guard token == notesToken else { return }
        notesLoading = false
    }

    /// PDF 只缓存目录标题用于列表显示，不填 `chapters`。
    ///
    /// `chapters` 非空会启用旧本机划线迁移（`migrateLegacyHighlightsIfNeeded`
    /// 的 guard），而 PDF canvas 没有可上传的文本 range，不能为了标题破坏
    /// 这个边界。目录接口失败不影响笔记本身，列表退化为「章节 <uid>」。
    @MainActor
    private func loadPDFChapterTitles(bookId: String, token: Int) async {
        guard !store.cookie.isEmpty else { return }
        guard let list = try? await store.chapters(for: bookId) else { return }
        guard token == notesToken, isPDF else { return }
        var titles: [Int: String] = [:]
        for chapter in list where !chapter.title.isEmpty {
            titles[chapter.uid] = chapter.title
        }
        pdfChapterTitles = titles
    }

    /// 首开时先等会话恢复完成，再判格式。
    ///
    /// 刚进页 cookie 可能还没从系统仓库恢复完；`recoverSessionOnEntry`
    /// 发现另一个探活任务在跑时会立即返回，所以这里跟着恢复状态再等
    /// 一小会儿（最多 3 秒），恢复完成前不拿旧 cookie 白判。
    @MainActor
    private func prepareSessionForFormat() async {
        await store.recoverSessionOnEntry()
        var waited = 0
        while store.entryRecoveryState == .recovering,
              waited < 30
        {
            try? await Task.sleep(nanoseconds: 100_000_000)
            waited += 1
        }
    }

    /// 空正文兜底判据：本书没有被确认是 EPUB，且接口回的是「没内容」。
    /// PDF 没有文本层，章节接口只会回空；这类书必须切官方阅读页。
    private func shouldFallbackToOfficialPage(for error: Error) -> Bool {
        guard formatInfo?.current != .epub else { return false }
        guard let wereadError = error as? WereadError,
              case .empty = wereadError
        else {
            return false
        }
        return true
    }

    @MainActor
    private func load(
        force: Bool = false,
        restore: WereadFormatSwitchResult? = nil
    ) async {
        if !force, !chapters.isEmpty { return }
        let service = WereadService.shared
        let bookId = target.book.id
        // 先等首开会话恢复，再判格式：空 cookie 的请求只会把新 PDF
        // 当成普通电子书，取不到文本层后白屏。
        await prepareSessionForFormat()
        let pdfMarker = service.isPDFBook(id: bookId)
        var format = service.bookFormatIfCached(bookId: bookId)
        formatConfirmedOnline = false
        // PDF 标记可能来自旧书架缓存：用户可能已在官方 App 里切成电子书，
        // 本机却还记着 pdf。详情接口才是当前格式的准绳，所以 PDF 标记、
        // 格式未知的书都强制重新确认一次；已确认 EPUB 的书仍走缓存。
        let shouldConfirmFormat = format?.current != .epub
        if shouldConfirmFormat {
            // 书架条目可能被裁剪掉 `format`/`otherType`，真实格式只有详情
            // 接口知道。强制刷新还能拿到用户在官方 App 里刚切过的格式。
            if let refreshed = await service.bookFormat(
                bookId: bookId,
                cookie: store.cookie,
                forceRefresh: true
            ) {
                format = refreshed
                formatConfirmedOnline = true
            }
        }
        formatInfo = format
        // 有 epub 版就优先走原生渲染：服务端把书判成 PDF 时，官方 /web/reader
        // 页在 6S 上 canvas 探针为 0（白屏、正文根本没渲染），而书的 otherType
        // 声明了 epub（diag: format=pdf type=11 otherType={epub:1}）。build148
        // 正是走原生 epub 才能读。纯 PDF（无 epub alternate）才用官方网页页。
        let hasReadableEpubAlternate = format?.alternate == .epub
        let isPDFNow =
            (format?.current == .pdf
            || (format?.current != .epub && pdfMarker))
            && !hasReadableEpubAlternate
        if isPDFNow {
            // 纯 PDF（无可切的 epub 版）首开直接走原生按页渲染（WereadPDFReaderView，
            // PDFKit/页图 + 翻页 + 划线想法 +「切换为电子书」入口），不再甩官方网页页
            // ——官方 /web/reader 在 6S 上 canvas 探针为 0（白屏）且慢。网页版仍留在
            // PDF 阅读页菜单里兜底（build201 修复：合并把首开接线丢回官方页了）。
            loadToken += 1
            notesToken += 1
            chapters = []
            html = ""
            cache = [:]
            cacheOrder = []
            highlights = [:]
            serverNotes = [:]
            ownReviews = []
            ownReviewsLoaded = false
            isPDF = true
            loading = false
            errorMessage = nil
            WereadService.screenDiag(
                "book/info book=\(bookId) 纯PDF首开走原生按页渲染"
            )
            showPDFReader = true
            return
        }
        if hasReadableEpubAlternate, format?.current == .pdf {
            WereadService.screenDiag(
                "book/info book=\(bookId) 服务端判 PDF 但有 epub 版，走原生 epub 渲染避开官方页白屏"
            )
        }
        if pdfMarker, format?.current == .epub {
            WereadService.screenDiag(
                "book/info book=\(bookId) 旧 PDF 标记改判 EPUB，走原生阅读器"
            )
        }
        isPDF = false
        webURLOverride = nil
        showWeb = false
        WereadService.resetScreenDiag()
        loadToken += 1
        let token = loadToken
        notesToken += 1
        let bookmarkToken = notesToken
        if force {
            serverNotes = [:]
            serverNotesLoaded = false
            ownReviews = []
            ownReviewsLoaded = false
        }
        notesError = nil
        loading = true
        errorMessage = nil
        html = ""
        do {
            // 目录和阅读进度互不依赖，并行发出去，少等一个来回。
            // 三个请求都走 Store 的会话恢复，过期的 cookie 会先续期再重试。
            let bookId = target.book.id
            Task { await loadBookmarks(bookId: bookId, token: bookmarkToken) }
            async let progressTask = store.progress(for: bookId)
            let list = try await store.chapters(for: target.book.id)
            guard token == loadToken else { return }
            // 目录为空时 store.chapters 已经抛错；这里再兜一次，
            // 但**必须把 loading 关掉**，否则界面永远停在「正在打开…」，
            // 既没有正文也没有错误提示 —— 也就是纯白屏。
            guard !list.isEmpty else {
                // 目录为空且格式未确认 EPUB：大概率是没标出来的 PDF。
                // 直接进官方阅读页，别停在「取不到正文」的错误页。
                if formatInfo?.current != .epub {
                    enterOfficialReaderPage(bookId: bookId)
                    return
                }
                loading = false
                errorMessage = WereadError.empty.localizedDescription
                return
            }
            chapters = list
            // 旧本机划线迁移不挡正文：等云端索引可用后再在后台补一次。
            Task { await migrateLegacyHighlightsIfNeeded() }

            var start = 0
            // 续读位置：章由 chapterUid 定位，章内位置优先用字符偏移。
            // 以前只把 offset 换成比例、比例又依赖 wordCount，wordCount 为 0
            // 时会直接算成 1.0 跳到章尾；这里把 offset 原样交给 WebView，
            // 由 JS 按正文文本长度定位，比例只做兜底（见 restoreOffset）。
            var resumeOffset = 0
            var resumeFraction: Double = 0
            let progress = await progressTask
            if let restore, restore.chapterUid >= 0,
               let position = list.firstIndex(where: { $0.uid == restore.chapterUid })
            {
                start = position
                resumeOffset = restore.chapterOffset
            } else if let progress {
                let position = list.firstIndex { $0.uid == progress.chapterUid }
                if let position {
                    start = position
                    if progress.chapterOffset > 0 {
                        resumeOffset = progress.chapterOffset
                        let words = list[position].wordCount
                        // offset 超过章节字数时 ratio 会被截成 1；一旦 DOM
                        // 定位失败就会直接跳到章尾。宁可不用这个比例，
                        // 改用服务端给的章内百分比。
                        if words > 0, progress.chapterOffset <= words {
                            resumeFraction = min(
                                max(Double(progress.chapterOffset) / Double(words), 0),
                                1
                            )
                        } else if progress.percent > 0 {
                            resumeFraction = min(max(Double(progress.percent) / 100, 0), 1)
                        }
                    } else if progress.percent > 0 {
                        resumeFraction = min(max(Double(progress.percent) / 100, 0), 1)
                    }
                }
            }
            index = start
            restoreOffset = resumeOffset
            restoreFraction = resumeFraction
            scrollOffset = resumeOffset
            scrollFraction = resumeFraction
            await loadChapter(at: start, token: token)
        } catch {
            guard token == loadToken else { return }
            // 目录接口回空且格式未确认 EPUB：按疑似 PDF 切官方页兜底。
            if shouldFallbackToOfficialPage(for: error) {
                enterOfficialReaderPage(bookId: bookId)
                return
            }
            loading = false
            errorMessage = error.localizedDescription
        }
    }

    /// 服务端笔记单独拉：慢或失败都不能挡住正文。
    @MainActor
    private func loadBookmarks(bookId: String, token: Int) async {
        guard token == notesToken else { return }
        notesLoading = true
        do {
            // 走 Store 的会话恢复：过期 cookie 时先续期，避免 bookmarklist
            // 静默返回 `{}` 被当成「云端没有笔记」。
            let list = try await store.bookmarks(for: bookId)
            guard token == notesToken else { return }
            serverNotes = Dictionary(grouping: list) { $0.chapterUid }
            serverNotesLoaded = true
            notesError = nil
            notesLoading = false
            // 云端索引到手后再迁移旧本机数据，避免把云端已有的笔记重复上传。
            await migrateLegacyHighlightsIfNeeded()
        } catch {
            guard token == notesToken else { return }
            notesLoading = false
            notesError = error.localizedDescription
        }
    }

    /// 编辑 / 删除后重新拉全书划线和「我的想法」索引，供列表与核对使用。
    @MainActor
    private func refreshNotes() async {
        // 刷新失败时索引仍是旧的，不能触发待删重试，否则会拿旧索引删云端。
        guard await reloadNotesForSync() else { return }
        await flushPendingDeletions(generation: notesRefreshGeneration)
        // 双索引已成功刷新，待传项可以按「云端已有」去重后重试。
        await flushPendingUploads()
    }

    /// 只刷新云端索引，不触发待删重试；避免删除确认流程递归刷新。
    @MainActor
    @discardableResult
    private func reloadNotesForSync() async -> Bool {
        let refreshStartedAt = Date().timeIntervalSince1970
        notesToken += 1
        let token = notesToken
        notesError = nil
        notesRefreshSucceeded = false
        await loadBookmarks(bookId: target.book.id, token: token)
        await loadOwnReviews()
        let succeeded =
            token == notesToken
            && serverNotesLoaded
            && ownReviewsLoaded
            && notesError == nil
        if succeeded {
            notesIndexUpdatedAt = max(notesIndexUpdatedAt, refreshStartedAt)
            notesRefreshGeneration += 1
        }
        notesRefreshSucceeded = succeeded
        return succeeded
    }

    /// 旧版本把划线和想法写在 UserDefaults。6S 存储硬约束下不再新增落盘，
    /// 但也不能静默丢弃：每本书首次打开时读一次旧 key，逐条对照云端补传；
    /// 只有整章都确认在云端（或上传成功）后才删除该章旧 key。缺 range、
    /// 未登录、网络或想法索引失败时原样保留，下次打开继续尝试。
    @MainActor
    private func migrateLegacyHighlightsIfNeeded() async {
        guard !legacyMigrationStarted else { return }
        guard !chapters.isEmpty, serverNotesLoaded else { return }
        let bookId = target.book.id
        guard !bookId.isEmpty else { return }

        let cookie = store.cookie
        guard !cookie.isEmpty else {
            let line = "旧划线迁移跳过 book=\(bookId) 未登录，旧数据保留"
            WereadService.screenDiag(line)
            FlareDiagnostics.shared.record(.weread, "WARN", line)
            return
        }
        legacyMigrationStarted = true

        var pending: [(chapter: WereadChapter, highlights: [WereadHighlight])] = []
        // 按目录逐章查旧 key，不再整份 `dictionaryRepresentation()` 拷贝；
        // 6S 上章节多时也更省内存。
        for chapter in chapters {
            let legacy = WereadLegacyHighlightStore.load(
                bookId: bookId,
                chapterUid: chapter.uid
            )
            guard !legacy.isEmpty else { continue }
            pending.append((chapter, legacy))
        }
        guard !pending.isEmpty else { return }

        // 想法只在能确认云端索引时迁移；否则可能把已有想法重复上传。
        let needsReviewIndex = pending.contains { entry in
            entry.highlights.contains { item in
                !normalizedText(item.note).isEmpty
                    && !legacyItemIsInServerNotes(item, chapterUid: entry.chapter.uid)
            }
        }
        var reviews: [WereadOwnReview]? = nil
        if needsReviewIndex {
            reviews = await WereadService.shared.ownReviews(
                bookId: bookId,
                cookie: cookie
            )
        }

        var uploaded = 0
        var kept = 0
        for entry in pending {
            var allSynced = true
            for item in entry.highlights {
                if isPendingHighlightDeletion(
                    chapterUid: entry.chapter.uid,
                    text: item.text,
                    range: item.range,
                    ids: [item.id]
                ) {
                    // 用户已经删掉这条旧划线；不能迁移上传把它复活。
                    continue
                }
                if legacyItemIsInServerNotes(item, chapterUid: entry.chapter.uid) {
                    continue
                }
                if !normalizedText(item.note).isEmpty {
                    guard let reviews else {
                        // 想法索引没拿到，无法判断云端是否已有，保留旧 key。
                        allSynced = false
                        kept += 1
                        continue
                    }
                    if legacyItemIsInReviews(
                        item,
                        chapterUid: entry.chapter.uid,
                        reviews: reviews
                    ) {
                        continue
                    }
                }
                let ok = await WereadService.shared.uploadHighlight(
                    bookId: bookId,
                    chapterUid: entry.chapter.uid,
                    chapterIdx: entry.chapter.index,
                    range: item.range ?? "",
                    markText: item.text,
                    note: item.note,
                    cookie: cookie
                )
                if ok {
                    uploaded += 1
                } else {
                    allSynced = false
                    kept += 1
                }
            }
            if allSynced {
                WereadLegacyHighlightStore.remove(
                    bookId: bookId,
                    chapterUid: entry.chapter.uid
                )
            }
        }

        let line =
            "旧划线迁移 book=\(bookId) chapters=\(pending.count) " +
            "uploaded=\(uploaded) 保留=\(kept)"
        WereadService.screenDiag(line)
        FlareDiagnostics.shared.record(.weread, kept == 0 ? "RES" : "WARN", line)
        if uploaded > 0 {
            await refreshNotes()
        }
    }

    /// 旧镜像条目是否已经能从云端划线索引里对上。
    private func legacyItemIsInServerNotes(
        _ item: WereadHighlight,
        chapterUid: Int
    ) -> Bool {
        let text = normalizedText(item.text)
        let note = normalizedText(item.note)
        let range = (item.range ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty || !note.isEmpty else { return false }
        return (serverNotes[chapterUid] ?? []).contains { bookmark in
            let sameRange = !range.isEmpty && bookmark.range == range
            let sameText = !text.isEmpty && normalizedText(bookmark.markText) == text
            guard sameRange || sameText else { return false }
            guard !note.isEmpty else { return true }
            let cloudNote = normalizedText(bookmark.note)
            return !cloudNote.isEmpty && (cloudNote == note || cloudNote.contains(note))
        }
    }

    /// 旧镜像里的想法是否已经在云端「我的想法」索引里。
    ///
    /// 同一位置只要云端已有想法就算迁移过：本机镜像可能是上传时的旧稿，
    /// 用户后来在官方端改过，这时应保留云端版本，不能拿旧稿再传一条。
    private func legacyItemIsInReviews(
        _ item: WereadHighlight,
        chapterUid: Int,
        reviews: [WereadOwnReview]
    ) -> Bool {
        let text = normalizedText(item.text)
        let note = normalizedText(item.note)
        let range = (item.range ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        guard !note.isEmpty else { return true }
        return reviews.contains { review in
            guard review.chapterUid == chapterUid else { return false }
            let sameRange = !range.isEmpty && review.range == range
            let sameText = !text.isEmpty && normalizedText(review.abstract) == text
            let sameContent = normalizedText(review.content) == note
            return sameRange || sameText || sameContent
        }
    }

    @MainActor
    private func reloadChapter() async {
        guard let current else { return }
        // 重载有可能发生在弱网下：先把上一段时长取成快照再后台上报，
        // 不能像以前那样在 loadChapter 里 await 网络，点一下要等十几秒。
        let leaveToken = loadToken
        let timeReport = makeReadingTimeReport()
        stopReadingTimer()
        if let timeReport {
            _ = enqueueReadingTime(
                timeReport,
                token: leaveToken,
                fallback: nil
            )
        }
        // 清缓存要连 LRU 队列一起清，否则队列里留着一个永远不存在的条目。
        cache[current.uid] = nil
        cacheOrder.removeAll { $0 == current.uid }
        // 重新加载本章是用户主动动作，从章首开始，不要复用续读位置。
        restoreOffset = 0
        restoreFraction = 0
        loadToken += 1
        await loadChapter(at: index, token: loadToken)
    }

    @MainActor
    private func open(_ position: Int) async {
        guard chapters.indices.contains(position) else { return }
        guard position != index else { return }
        // 翻章进行中（含正文还没排版完）不接第二次点击，避免连点排出一串
        // 网络请求；按钮同时会显示为禁用态。
        guard !loading else { return }
        // 先落本机并快照旧章位置 / 时长。下面会立刻切 index，之后不能再
        // 回头读 `current` 和 `scrollOffset`，所以这两个快照必须在这里取。
        let fallback = persistLocalProgress()
        let timeReport = makeReadingTimeReport()
        let leaveToken = loadToken
        stopReadingTimer()

        // 在 `loadToken` 进到下一章前**同步入队**，旧章请求因此一定排在
        // 新章请求之前；真正的切章只等本地状态准备和正文请求，不等网络。
        if let timeReport {
            let queued = enqueueReadingTime(
                timeReport,
                token: leaveToken,
                fallback: fallback
            )
            if !queued, let fallback {
                reportLegacyProgress(fallback, token: leaveToken)
            }
        } else if let fallback {
            reportLegacyProgress(fallback, token: leaveToken)
        }

        // 手动翻章从章首开始，不能把「打开这本书」的续读位置带过去。
        restoreOffset = 0
        restoreFraction = 0
        loadToken += 1
        await loadChapter(at: position, token: loadToken)
    }

    /// 从笔记面板点一条：跳到该笔记在书里的位置。
    ///
    /// 先把「当前章 + 章内偏移」压进返回栈，切章时不能丢；到目标章后按
    /// note.range 的起点（章内字符偏移）滚到那段。目标就是当前章时只滚动、
    /// 不重新加载。
    ///
    /// PDF 例外：官方阅读页是 canvas，`__wrRestore` / `__wrRestoreProgress`
    /// 都靠 `#wr-content` 文本节点和字符偏移定位，无法把云端 range 映射到
    /// 画布；只读探针（`probeCanvasDOMIfNeeded`）把 wr-content / __wrRestore /
    /// mark.wr-hl 的实际 DOM 证据写进 diag，作为「官方没有可直接复用的
    /// Flare 高亮接口」的运行时判据。因此这里只按 chapterUid 重新打开官方
    /// 阅读器落到章首，并明确提示不能精确到原文字符。
    @MainActor
    private func jumpToNote(_ item: WereadCloudNote) async {
        showNotes = false
        // PDF canvas 没有文本节点，`range` 的字符偏移无法映射到画布位置，
        // 也不能伪造 DOM 文本层。这里只按 chapterUid 重新打开官方阅读器，
        // 落到该章章首，并明确告诉用户不能精确到原文。
        if isPDF {
            guard item.chapterUid > 0 else {
                pdfJumpNotice =
                    "这条笔记没有章节编号，无法定位；可以在笔记列表里查看原文。"
                showWeb = true
                return
            }
            guard let url = WereadService.shared.readerURLString(
                bookId: target.book.id,
                chapterUid: item.chapterUid
            ) else {
                pdfJumpNotice =
                    "没能生成这本书的官方阅读器地址，笔记暂时无法定位。"
                showWeb = true
                return
            }
            let loadedTitle = pdfChapterTitles[item.chapterUid] ?? ""
            let title = !loadedTitle.isEmpty
                ? loadedTitle
                : (item.chapterTitle.isEmpty
                    ? "章节 \(item.chapterUid)"
                    : item.chapterTitle)
            webURLOverride = url
            pdfZoomScale = 1
            pdfJumpNotice = "PDF 无文本层：已定位到「\(title)」章首，" +
                "无法精确到该段文字或页码。"
            showWeb = true
            return
        }
        // 存返回位置：即便当前章还没就绪也用已知 offset，别存 0 之外的值冒充。
        let fromUid = current?.uid ?? 0
        if fromUid > 0 {
            noteReturnStack.append(WereadReadingPosition(chapterUid: fromUid, offset: scrollOffset))
        }
        let targetOffset = Self.rangeStart(item.range)
        guard let targetIndex = chapters.firstIndex(where: { $0.uid == item.chapterUid }) else {
            // 目录里找不到这章（书换了版本）时不乱跳，提示用户。
            deleteError = "找不到这条笔记所在的章节，可能书本版本已更新"
            return
        }
        if targetIndex == index {
            // 同一章：直接滚到文段，不走网络。
            restoreOffset = targetOffset
            restoreFraction = 0
            scrollRequest = WereadScrollTarget(offset: targetOffset, fraction: 0)
            return
        }
        // 跨章：把目标偏移交给 loadChapter 之后的 restoreScrollIfNeeded。
        restoreOffset = targetOffset
        restoreFraction = 0
        loadToken += 1
        await loadChapter(at: targetIndex, token: loadToken)
    }

    /// 笔记定位后返回到原来的阅读位置（微信读书行为）。
    @MainActor
    private func returnFromNote() async {
        guard let origin = noteReturnStack.popLast() else { return }
        guard let targetIndex = chapters.firstIndex(where: { $0.uid == origin.chapterUid }) else {
            return
        }
        restoreOffset = origin.offset
        restoreFraction = 0
        if targetIndex == index {
            scrollRequest = WereadScrollTarget(offset: origin.offset, fraction: 0)
            return
        }
        loadToken += 1
        await loadChapter(at: targetIndex, token: loadToken)
    }

    /// 回到轻量书签标记的位置：同章直接滚，跨章带偏移切章恢复。
    @MainActor
    private func jumpToBookmark(_ bookmark: WereadReadingPosition) async {
        guard let targetIndex = chapters.firstIndex(where: { $0.uid == bookmark.chapterUid }) else {
            return
        }
        restoreOffset = bookmark.offset
        restoreFraction = 0
        if targetIndex == index {
            scrollRequest = WereadScrollTarget(offset: bookmark.offset, fraction: 0)
            return
        }
        loadToken += 1
        await loadChapter(at: targetIndex, token: loadToken)
    }

    /// `range` 形如 `123-456`，取起点作为章内字符偏移。取不到返回 0（章首）。
    private static func rangeStart(_ range: String) -> Int {
        let parts = range.split(separator: "-", maxSplits: 1, omittingEmptySubsequences: false)
        guard let first = parts.first else { return 0 }
        return Int(first) ?? 0
    }

    /// 把章节正文里的相对链接对回目录。
    ///
    /// epub/azw3 的目录页链接形如 `part0012.html#chapter_3`，文件名是打包
    /// 时的 spine 序号，和 `chapterIdx` 不一定同序，按数字猜会跳错章。
    /// 所以只认链接文字：上一章 / 下一章 / 章节标题（精确 → 唯一包含）。
    /// 对不上返回 nil，由调用方弹目录兜底，绝不把用户送到 404。
    private func chapterPosition(forLinkText text: String) -> Int? {
        let label = chapterTitleKey(text)
        if label.contains("上一章") {
            return index > 0 ? index - 1 : nil
        }
        if label.contains("下一章") {
            return index + 1 < chapters.count ? index + 1 : nil
        }
        if label.contains("目录") { return nil }

        if !label.isEmpty {
            if let exact = chapters.firstIndex(where: { chapterTitleKey($0.title) == label }) {
                return exact
            }
            let partial = chapters.indices.filter { position in
                let title = chapterTitleKey(chapters[position].title)
                return !title.isEmpty && (title.contains(label) || label.contains(title))
            }
            // 只认唯一命中：「第一章」这类短标题容易同时包含在多章里。
            if partial.count == 1 { return partial[0] }
        }
        return nil
    }

    /// 相对章节链接的落点：能对上目录就跳章，对不上就弹目录兜底。
    /// 宁可多弹一次目录，也不要让链接静默失效或落进 404。
    private func handleChapterLink(_ text: String, href: String = "") {
        let link = href.isEmpty ? "-" : String(href.prefix(120))
        if let position = chapterPosition(forLinkText: text) {
            WereadService.screenDiag("目录链接→第\(position + 1)章 \(link)")
            Task { await open(position) }
            return
        }
        WereadService.screenDiag("目录链接未匹配，打开目录 \(link)")
        showChapters = true
    }

    /// 正文里批注/想法/高亮的蓝色可点元素：不请求它指向的地址，
    /// 打开笔记面板。能按文字对上一条笔记时只记诊断，面板里可直接看。
    private func handleAnnotationLink(_ text: String, href: String = "") {
        let link = href.isEmpty ? "-" : String(href.prefix(120))
        let key = normalizedText(text)
        let matched = !key.isEmpty && cloudNoteEntries.contains {
            normalizedText($0.text) == key
        }
        WereadService.screenDiag(
            "批注蓝条→笔记面板 matched=\(matched ? 1 : 0) \(link)"
        )
        showNotes = true
    }

    private func chapterTitleKey(_ text: String) -> String {
        text
            .replacingOccurrences(of: "\\s+", with: "", options: .regularExpression)
            .replacingOccurrences(of: "[、。，：；·,.:;\"'“”‘’《》()（）\\[\\]]", with: "", options: .regularExpression)
            .lowercased()
    }

    @MainActor
    private func loadChapter(at position: Int, token: Int) async {
        guard chapters.indices.contains(position) else { return }
        // 时长上报已由调用方在切 index 前取好快照、放到后台发送。
        // 这里不再 await 网络，否则弱网下按钮会像「按不动」。
        stopReadingTimer()
        readingFlushAnchor = nil
        index = position
        scrollFraction = 0
        scrollOffset = 0
        chapterReady = false
        hasReadingPosition = false
        // 快照只属于上一章；新章没拿到可信位置前不能拿它冒充进度。
        lastGoodProgress = nil
        lastCachedAt = 0
        // 上一章还没执行完的续读滚动不能落到新章上。
        scrollRequest = nil
        loading = true
        errorMessage = nil
        // 换章时上一章的待处理想法必须丢掉，否则会包到新章的文本上。
        // 但想法编辑器正开着（用户正在输入）时不能连草稿一起清掉：
        // 那会让「点保存」落空、内容静默消失。编辑器关闭时自己会清。
        if noteRequest == nil {
            noteReply = nil
            noteDraft = ""
        }
        // 先清掉上一章正文：否则请求期间标题已经换成新章，正文还是旧章，
        // 看起来像「点进去内容不对」。
        html = ""
        // 新章还没回报译文节点数，菜单不能拿上一章的数字当真。
        translationNodeCount = -1

        let chapter = chapters[position]
        if highlights[chapter.uid] == nil {
            // 旧本机镜像只读兼容：能迁移的会在 `migrateLegacyHighlightsIfNeeded`
            // 上传云端后删掉旧 key，这里不再新增任何落盘。
            highlights[chapter.uid] = WereadLegacyHighlightStore.load(
                bookId: target.book.id,
                chapterUid: chapter.uid
            )
        }
        if !translationOn, let cached = cache[chapter.uid] {
            html = cached
            await waitForRender(token: token)
            restoreScrollIfNeeded(token: token)
            if token == loadToken {
                chapterReady = true
                startReadingTimer()
            }
            prefetch(after: position)
            return
        }

        do {
            let raw = try await store.content(bookId: target.book.id, chapterUid: chapter.uid)
            guard token == loadToken else { return }
            // 接口回了非空响应，但剥掉样式/标签后没有可读正文（txt 书只回
            // `<style>`/空壳时会这样）。不能让 WebView 显示一片白页：
            // 疑似 PDF 仍走官方页；普通书给明确提示，用户可重试/切网页版。
            guard WereadReaderHTML.hasVisibleContent(raw) else {
                if shouldFallbackToOfficialPage(for: WereadError.empty) {
                    enterOfficialReaderPage(bookId: target.book.id)
                    return
                }
                loading = false
                errorMessage =
                    "本章没有可显示的正文（接口只返回了样式或空内容）。" +
                    "请重试，或点「用网页版打开」查看官方页面"
                return
            }
            let wrapped = WereadReaderHTML.wrap(raw, dark: colorScheme == .dark)
            rememberInCache(chapter.uid, wrapped)
            html = wrapped
            // 不再「赋完 html 就算加载完」：那时候 WebView 还没排版，
            // 用户看到的是白屏。等 `onReady` 或超时兜底。
            await waitForRender(token: token)
            restoreScrollIfNeeded(token: token)
            if token == loadToken {
                chapterReady = true
                startReadingTimer()
            }
            prefetch(after: position)
        } catch {
            guard token == loadToken else { return }
            // 空正文且格式未确认 EPUB：疑似 PDF（无文本层），切官方阅读页，
            // 不要停在白屏或「取不到正文」。
            if shouldFallbackToOfficialPage(for: error) {
                enterOfficialReaderPage(bookId: target.book.id)
                return
            }
            loading = false
            errorMessage = error.localizedDescription
        }
    }

    /// 写缓存并按 LRU 淘汰。
    ///
    /// `cacheOrder` 队尾是最近用过的；超过 `cacheCapacity` 就从队头丢。
    /// 只丢正文，不碰 `highlights`（划线是用户数据，不是缓存）。
    private func rememberInCache(_ uid: Int, _ html: String) {
        // 双语译文会让一章 HTML 接近翻倍；翻译开启期间一律不进缓存，
        // 避免 6S 的内存被「原文 + 译文 + 预取」顶满。
        guard !translationOn else { return }
        cache[uid] = html
        cacheOrder.removeAll { $0 == uid }
        cacheOrder.append(uid)
        while cacheOrder.count > Self.cacheCapacity {
            let evicted = cacheOrder.removeFirst()
            cache[evicted] = nil
        }
    }

    /// 打开书之后，把 WebView 滚到上次读到的位置。
    ///
    /// 只在「这本书第一次进章」时执行一次：`restoreFraction` 用完立刻清零，
    /// 否则后面手动翻章会被反复拽回原位（用户会觉得页面在抢滚动）。
    /// 调用点都在 `waitForRender` 之后，确保 DOM 已排版，`scrollTo` 才有意义。
    @MainActor
    private func restoreScrollIfNeeded(token: Int) {
        let offset = restoreOffset
        let fraction = restoreFraction
        guard token == loadToken else { return }
        restoreOffset = 0
        restoreFraction = 0
        guard offset > 0 || fraction > 0.001 else { return }
        hasReadingPosition = true
        // 先把「目标位置」记成本地状态：即使滚动因图片未加载完失败，
        // 退出时也不会把刚恢复到的位置又覆盖成 0。
        scrollOffset = offset
        scrollFraction = fraction
        if let chapter = current {
            rememberGoodProgress(chapter: chapter, offset: offset, fraction: fraction)
        }
        // 这里不再回写本机：恢复目标要么刚从本机读出，要么刚由
        // `progress(for:)` 把服务端进度 remember 下来，缓存已经是它；
        // 再用当前时间写一遍只会抬高 savedAt，压过后来的官方进度。
        // 之后的位置落盘统一走 onScroll / persistLocalProgress。
        WereadService.screenDiag(
            "进度恢复 book=\(target.book.id) chapter=\(current?.uid ?? 0) offset=\(offset) fraction=\(Int((fraction * 100).rounded()))%"
        )
        scrollRequest = WereadScrollTarget(offset: offset, fraction: fraction)
    }

    /// 等 WebView 真正渲染完（`didFinish` / JS `ready`）。
    /// 图片一直加载时 `didFinish` 也可能迟迟不来，最多等 3 秒就放行，
    /// 免得一直卡在转圈。
    @MainActor
    private func waitForRender(token: Int) async {
        for _ in 0..<30 {
            if token != loadToken { return }
            if !loading { return }
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        if token == loadToken {
            loading = false
        }
    }

    /// 预取下一章：翻章时不用再等网络。失败就算了，不影响当前章。
    private func prefetch(after position: Int) {
        guard !translationOn else { return }
        let next = position + 1
        guard chapters.indices.contains(next) else { return }
        let chapter = chapters[next]
        guard cache[chapter.uid] == nil else { return }
        let bookId = target.book.id
        let dark = colorScheme == .dark
        Task {
            guard let raw = try? await store.content(bookId: bookId, chapterUid: chapter.uid),
                  WereadReaderHTML.hasVisibleContent(raw)
            else {
                return
            }
            let wrapped = WereadReaderHTML.wrap(raw, dark: dark)
            await MainActor.run {
                if self.cache[chapter.uid] == nil {
                    // 预取也走 LRU：否则预取会把缓存撑到无上限，
                    // A3 那个内存问题就等于没修。
                    self.rememberInCache(chapter.uid, wrapped)
                }
            }
        }
    }

    // MARK: - 翻译（实验）

    /// 译文由官方随章节正文返回，Swift 侧只切 CSS 显隐并统计节点数。
    /// 没有本地机翻、没有译文落盘/日志正文，也没有新增缓存。
    @MainActor
    private func startTranslation() {
        translationTask?.cancel()
        translationTask = Task { await enableTranslation() }
    }

    @MainActor
    private func startCancellingTranslation() {
        translationTask?.cancel()
        translationTask = Task { await cancelTranslation() }
    }

    @MainActor
    private func enableTranslation() async {
        guard !translationBusy else { return }
        translationBusy = true
        defer { translationBusy = false }
        translationMessage = nil
        translationStatus = "正在开启官方翻译…"
        translationNodeCount = -1

        let cookie = store.cookie
        guard !cookie.isEmpty else {
            translationStatus = nil
            translationMessage = "未登录微信读书，请先在微读页重新扫码登录。"
            return
        }

        var warning: String?
        do {
            let ack = try await WereadService.shared.setTranslation(
                bookId: target.book.id,
                enabled: true,
                cookie: cookie
            )
            switch ack {
            case .accepted:
                break
            case .uncertain(let message):
                warning = message
            case .rejected(let message):
                translationStatus = nil
                translationMessage = message
                return
            }
        } catch is CancellationError {
            translationStatus = nil
            return
        } catch {
            guard !Task.isCancelled else {
                translationStatus = nil
                return
            }
            translationStatus = nil
            translationMessage = "开启翻译失败：\(error.localizedDescription)"
            return
        }

        // 官方开关已经发出去。先按「可能产生双倍正文」处理：
        // 清缓存，翻译期间不写缓存、不预取。
        translationOn = true
        translationVisible = false
        cache = [:]
        cacheOrder = []

        guard let chapter = current else {
            translationStatus = nil
            translationMessage = warning ?? "当前章节还没就绪，已开启翻译；翻到正文后再试。"
            return
        }

        var tip: String?
        var pollNote: String?
        // 未翻译章节的官方原版本是 0；发送版本也从章节真实版本开始，
        // 之后只跟回包/curStatus 的新版本递增，绝不用 1 冒充已持有译文。
        let chapterVersion = chapter.translateVersion
        var version = chapterVersion
        var completed = false
        // 官方每 2 秒轮询一次；给生成留 90 秒，超时后仍然重载数节点，
        // 节点为 0 就如实报失败，不把「轮询次数用完」当成完成。
        let deadline = Date().addingTimeInterval(90)
        do {
            var attempt = 0
            while Date() < deadline {
                try Task.checkCancellation()
                attempt += 1
                translationStatus = "官方正在生成译文（第 \(attempt) 次）…"
                let trigger = try await WereadService.shared.requestTranslation(
                    bookId: target.book.id,
                    uid: chapter.uid,
                    chapterVersion: chapterVersion,
                    translateVersion: version,
                    cookie: cookie
                )
                tip = trigger.tip ?? tip
                if let next = trigger.translateVersion, next > version {
                    version = next
                }
                if trigger.state == .completed {
                    completed = true
                    break
                }
                if trigger.state == .stop {
                    pollNote = "官方已停止轮询，但回包未确认译文已生成。"
                    break
                }
                try await Task.sleep(nanoseconds: 2_000_000_000)
            }
            if !completed, Date() >= deadline {
                pollNote = "官方译文生成超过 90 秒仍未完成（轮询超时）。"
            }
        } catch is CancellationError {
            translationStatus = nil
            return
        } catch {
            guard !Task.isCancelled else {
                translationStatus = nil
                return
            }
            pollNote = "触发译文生成失败：\(error.localizedDescription)"
        }
        guard !Task.isCancelled else {
            translationStatus = nil
            return
        }

        translationStatus = "正在读取官方译文…"
        let count = await reloadForTranslation()
        guard !Task.isCancelled else {
            translationStatus = nil
            return
        }
        var lines: [String] = []
        if let warning { lines.append(warning) }
        if let pollNote { lines.append(pollNote) }
        if let tip, !tip.isEmpty { lines.append("官方提示：\(tip)") }
        if count > 0 {
            translationVisible = true
            translationStatus = nil
            return
        }

        // 节点数为 0 就是失败：不把「请求已发出」冒充成「已取到译文」。
        translationStatus = "正在核对失败原因…"
        if let member = await WereadService.shared.memberCardStatus(cookie: cookie) {
            lines.append(
                member
                    ? "会员摘要显示有会员记录，但本书/本章仍未返回译文。"
                    : "会员摘要未显示会员记录；本功能不据此拦截，仅作提示。"
            )
        }
        lines.append(
            "官方未返回译文（本章 .wr-translation 节点为 0）。"
                + "可能原因：本书/本章不支持翻译、账号没有对应权益，或请求被风控。"
                + "未使用本地机翻替代。"
        )
        translationMessage = lines.joined(separator: "\n")
        translationStatus = nil
    }

    @MainActor
    private func cancelTranslation() async {
        translationVisible = false
        translationBusy = true
        translationStatus = "正在关闭官方翻译…"
        translationMessage = nil
        defer { translationBusy = false }

        let cookie = store.cookie
        guard !cookie.isEmpty else {
            translationStatus = nil
            translationMessage = "未登录微信读书，无法确认关闭官方翻译；本页译文已隐藏。"
            return
        }

        do {
            let ack = try await WereadService.shared.setTranslation(
                bookId: target.book.id,
                enabled: false,
                cookie: cookie
            )
            switch ack {
            case .accepted:
                // 只有官方明确接受才恢复缓存/预取，并重载回不带译文的正文。
                translationOn = false
                translationStatus = "正在恢复原文…"
                let count = await reloadForTranslation()
                guard !Task.isCancelled else {
                    translationStatus = nil
                    return
                }
                translationNodeCount = count
            case .uncertain(let message):
                translationMessage = message
                    + "\n译文已隐藏，翻译期间仍不缓存章节；可再试一次或到网页版关闭。"
            case .rejected(let message):
                translationMessage = message
                    + "\n译文已隐藏，但官方可能仍在开启翻译。"
            }
        } catch is CancellationError {
            translationStatus = nil
            return
        } catch {
            guard !Task.isCancelled else {
                translationStatus = nil
                return
            }
            translationMessage = "关闭翻译失败：\(error.localizedDescription)"
                + "\n译文已隐藏，但官方可能仍在开启翻译。"
        }
        translationStatus = nil
    }

    @MainActor
    private func showTranslation() {
        guard translationNodeCount > 0 else {
            translationMessage = translationNodeCount < 0
                ? "还没收到本页译文状态，请稍后再试。"
                : "当前章节没有官方译文节点。请先开启自动翻译，或换一本支持翻译的外语书。"
            return
        }
        translationVisible = true
    }

    /// 重载当前章并等 WebView 回报译文节点数。翻译期间
    /// `rememberInCache` 会拒绝写入，双倍 HTML 不会留在内存缓存里。
    @MainActor
    private func reloadForTranslation() async -> Int {
        guard let chapter = current else { return 0 }
        let offset = scrollOffset
        let fraction = scrollFraction
        // 重载同一章也会走 loadChapter 的 stopReadingTimer/清 anchor；
        // 先把这段前台时长并进 pending，避免白丢最多 30 秒。
        _ = peekReadingSeconds()
        cache[chapter.uid] = nil
        cacheOrder.removeAll { $0 == chapter.uid }
        translationNodeCount = -1
        restoreOffset = offset
        restoreFraction = fraction
        loadToken += 1
        await loadChapter(at: index, token: loadToken)
        return await waitForTranslationCount()
    }

    @MainActor
    private func waitForTranslationCount() async -> Int {
        for _ in 0..<50 {
            if Task.isCancelled { break }
            if translationNodeCount >= 0 { return translationNodeCount }
            try? await Task.sleep(nanoseconds: 100_000_000)
        }
        return max(translationNodeCount, 0)
    }

    /// 把从锚点到现在的秒数记进 `pendingReadingSeconds`，但不扣减。
    /// 单次最多报 60 秒，多出的留给后面的上报。
    @MainActor
    private func peekReadingSeconds() -> Int {
        if let anchor = readingFlushAnchor {
            let now = Date()
            let seconds = Int(now.timeIntervalSince(anchor))
            if seconds > 0 {
                readingFlushAnchor = now
                pendingReadingSeconds += seconds
            }
        }
        return min(max(pendingReadingSeconds, 0), 60)
    }

    /// 服务端确认收到后才扣掉这一段；失败时保留，下一轮原样重发。
    @MainActor
    private func consumeReadingSeconds(_ rt: Int) {
        pendingReadingSeconds = max(pendingReadingSeconds - rt, 0)
    }

    /// 把当前章待报的时长取成快照；必须在切 index / 清滚动之前调用。
    ///
    /// 快照里的章、位置、秒数都是取的那一刻的值，后台网络期间视图可以继续
    /// 换章，不会再读错章节。未登录时清掉累计秒数，避免登录后补报离线时长。
    @MainActor
    private func makeReadingTimeReport() -> WereadReadingTimeReport? {
        // 已有一条时长上报在队列里等待或正在发送时，pending 还没扣减；
        // 再取一次快照会把同一段秒数重复入队。
        guard !readingFlushInFlight else { return nil }
        guard !isPDF, chapterReady, let chapter = current, chapter.uid > 0 else {
            return nil
        }
        guard !store.cookie.isEmpty else {
            readingFlushAnchor = Date()
            pendingReadingSeconds = 0
            return nil
        }
        let rt = peekReadingSeconds()
        guard rt > 0 else { return nil }
        var offset = max(scrollOffset, 0)
        if offset <= 0, scrollFraction > 0.001 {
            offset = Int(Double(max(chapter.wordCount, 1)) * scrollFraction)
        }
        return WereadReadingTimeReport(
            bookId: target.book.id,
            chapterUid: chapter.uid,
            chapterIndex: chapter.index,
            offset: offset,
            percent: Int((scrollFraction * 100).rounded()),
            rt: rt
        )
    }

    /// 把快照发出去。调用方必须已经把它排进统一上报队列。
    @MainActor
    @discardableResult
    private func sendReadingTime(
        _ report: WereadReadingTimeReport
    ) async -> WereadReadReportOutcome {
        let outcome = await store.report(
            bookId: report.bookId,
            chapterUid: report.chapterUid,
            offset: report.offset,
            chapterIndex: report.chapterIndex,
            percent: report.percent,
            rt: report.rt,
            // 快照不是当前视图：只发网络，绝不回写本机。
            cacheLocal: false
        )
        switch outcome {
        case .accepted:
            consumeReadingSeconds(report.rt)
        case .uncertain:
            // 官方成功回调就是 2xx `{}`（诊断实测 200·2B·{}）。按「已发送」
            // 扣掉这段，避免每 30 秒重复累加；但它没有 succ/errCode，
            // 只能标成未确认，真机再看阅读时长是否增加。
            consumeReadingSeconds(report.rt)
            WereadService.screenDiag(
                "阅读时长未确认（2xx {}），不重复发也未宣称已计入 rt=\(report.rt)"
            )
        case .missingToken, .failed, .rejected:
            // peek 没扣减，pending 原样保留；调用方继续发旧进度兜底。
            break
        }
        return outcome
    }

    /// 把阅读时长快照追加到统一串行队列。
    ///
    /// `fallback` 只在这个任务里、且时长没有明确 accepted 时才补发，因此
    /// 时长与旧进度天然一前一后，不会另起一条并发请求。已有上报在队列中
    /// 时返回 false，调用方可以把 fallback 单独入队（仍排在它后面）。
    @MainActor
    @discardableResult
    private func enqueueReadingTime(
        _ report: WereadReadingTimeReport,
        token: Int,
        fallback: WereadProgressReport? = nil
    ) -> Bool {
        guard !readingFlushInFlight else { return false }
        readingFlushInFlight = true
        let queued = enqueueReadReport(token: token, label: "阅读时长") {
            defer { readingFlushInFlight = false }
            let outcome = await sendReadingTime(report)
            if case .accepted = outcome { return }
            if let fallback {
                await postLegacyProgress(fallback)
            }
        }
        if !queued {
            readingFlushInFlight = false
        }
        return queued
    }

    /// 把累计的前台阅读时长追加到串行队列。
    @MainActor
    private func flushReadingTime() {
        guard let report = makeReadingTimeReport() else { return }
        _ = enqueueReadingTime(report, token: loadToken)
    }

    /// 所有 `/web/book/read` 的唯一入口：先验代次，再按调用顺序串行执行。
    ///
    /// 入队发生在 MainActor 上，因此旧章后台任务若在换章后才醒来，会因
    /// `token != loadToken` 在这里被丢弃；已经排在前面的旧章请求则一定在
    /// 新章请求之前完整结束。
    @MainActor
    @discardableResult
    private func enqueueReadReport(
        token: Int,
        label: String,
        operation: @escaping @MainActor () async -> Void
    ) -> Bool {
        guard token == loadToken else {
            WereadService.screenDiag(
                "\(label)丢弃过期代次 token=\(token) current=\(loadToken)"
            )
            return false
        }
        let previous = reportTail
        let next = Task { @MainActor in
            await previous?.value
            await operation()
        }
        reportTail = next
        return true
    }

    /// 前台每 30 秒上报一次阅读时长；切后台、翻章、退出都会先 flush。
    @MainActor
    private func startReadingTimer() {
        if let existing = readingTimer, !existing.isCancelled { return }
        readingTimer = nil
        guard !isPDF, !showWeb, chapterReady, scenePhase == .active,
              let chapter = current, chapter.uid > 0,
              !store.cookie.isEmpty
        else { return }
        readingFlushAnchor = Date()
        readingTimer = Task { @MainActor in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 30_000_000_000)
                if Task.isCancelled { return }
                guard scenePhase == .active, !showWeb, chapterReady, !isPDF else { continue }
                flushReadingTime()
            }
        }
    }

    private func stopReadingTimer() {
        readingTimer?.cancel()
        readingTimer = nil
    }

    /// 把当前章的位置取成快照，供异步上报使用。
    @MainActor
    private func progressReport() -> WereadProgressReport? {
        guard let current, current.uid > 0 else {
            // 退出瞬间目录/章节状态可能已经失效；有本章快照就继续用，
            // 不能因为读不到当前视图而让保存链路直接放弃。
            return lastGoodProgress
        }
        // 退出/换页瞬间状态可能已被别的路径清掉；只要本章还有最后可信
        // 位置，就返回它，绝不把「拿不到当前状态」当作章首 0 写盘。
        guard chapterReady, hasReadingPosition else {
            guard let snapshot = lastGoodProgress,
                  snapshot.chapterUid == current.uid else {
                return nil
            }
            return snapshot
        }
        var offset = scrollOffset
        if offset <= 0, scrollFraction > 0.001 {
            offset = Int(Double(max(current.wordCount, 1)) * scrollFraction)
        }
        let resolvedOffset = max(offset, 0)
        let percent = Int((scrollFraction * 100).rounded())
        // 划线重排若仍把页面带回章首，不能把 0 当成本次真实进度写下去；
        // 本章已有可信位置时用它兜底。用户真的读回章首时也只是下次从
        // 旧位置附近续读，不会丢掉已读进度。
        if resolvedOffset == 0, percent == 0,
           let snapshot = lastGoodProgress,
           snapshot.chapterUid == current.uid {
            return snapshot
        }
        return WereadProgressReport(
            bookId: target.book.id,
            chapterUid: current.uid,
            chapterIndex: current.index,
            offset: resolvedOffset,
            percent: percent
        )
    }

    /// 记下本章可信位置，供退出瞬间状态失效时兜底。
    /// 只在确实有位置时记录；章首 0 不能盖掉已经读到的位置。
    @MainActor
    private func rememberGoodProgress(
        chapter: WereadChapter,
        offset: Int,
        fraction: Double
    ) {
        guard offset > 0 || fraction > 0.001 else { return }
        var resolved = max(offset, 0)
        if resolved == 0 {
            resolved = Int(Double(max(chapter.wordCount, 1)) * fraction)
        }
        lastGoodProgress = WereadProgressReport(
            bookId: target.book.id,
            chapterUid: chapter.uid,
            chapterIndex: chapter.index,
            offset: resolved,
            percent: Int((max(fraction, 0) * 100).rounded())
        )
    }

    /// 把进度兜底追加到统一串行队列；不再允许旧章在换章后补发。
    @MainActor
    @discardableResult
    private func reportLegacyProgress(
        _ report: WereadProgressReport,
        token: Int
    ) -> Bool {
        enqueueReadReport(token: token, label: "进度保存") {
            await postLegacyProgress(report)
        }
    }

    @MainActor
    private func postLegacyProgress(_ report: WereadProgressReport) async {
        WereadService.screenDiag(
            "进度保存 book=\(report.bookId) chapter=\(report.chapterUid) offset=\(report.offset) percent=\(report.percent)"
        )
        _ = await store.report(
            bookId: report.bookId,
            chapterUid: report.chapterUid,
            offset: report.offset,
            chapterIndex: report.chapterIndex,
            percent: report.percent,
            // 兜底上报的是快照，不是当前视图：只发网络，绝不回写本机。
            cacheLocal: false
        )
    }

    /// 只把当前阅读位置同步落本机，不发网络。
    ///
    /// 退出/切后台时系统可能在网络 `await` 期间就挂起进程，所以必须先落盘；
    /// 返回值是这次快照，供调用方在异步上报里继续兜底，避免网络期间翻章
    /// 后把旧位置写进新章。
    @MainActor
    @discardableResult
    private func persistLocalProgress() -> WereadProgressReport? {
        guard let report = progressReport() else { return nil }
        if report.offset > 0 || report.percent > 0 {
            lastGoodProgress = report
        }
        store.cacheProgress(
            bookId: report.bookId,
            chapterUid: report.chapterUid,
            offset: report.offset,
            percent: report.percent
        )
        return report
    }

    @MainActor
    private func saveProgress() async {
        // 先落本机：后面的 flush 要等 getConfig / 阅读器页 / POST，
        // 切后台或退出时不能保证 await 之后还有机会写 UserDefaults。
        let token = loadToken
        let snapshot = persistLocalProgress()
        // 有时长就把快照和兜底放进同一个队列任务；没有时长或已有上报
        // 在队列中时，兜底也单独入队，绝不绕过串行链直接发。
        if let timeReport = makeReadingTimeReport() {
            let queued = enqueueReadingTime(
                timeReport,
                token: token,
                fallback: snapshot
            )
            if !queued, let snapshot {
                reportLegacyProgress(snapshot, token: token)
            }
        } else if let snapshot {
            reportLegacyProgress(snapshot, token: token)
        }
    }
}

/// 翻章按钮的按压反馈：即时轻微缩小，不做动画。
private struct PageTurnButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed ? 0.96 : 1)
            .opacity(configuration.isPressed ? 0.85 : 1)
    }
}

// MARK: - 划线 / 想法

/// 直接把系统分享面板挂在当前最上层控制器上。
///
/// 不用 SwiftUI `.sheet`：笔记面板本身是一个 sheet，同一个视图同时弹两个
/// sheet 时第二个会被系统丢掉；这里从 presenter 的 `presentedViewController`
/// 往下找，从笔记面板上分享也能正常弹出。iOS 15 无 `ShareLink`，仍用
/// `UIActivityViewController`，不引入额外依赖。
private enum WereadImageSharePresenter {
    @MainActor
    static func present(_ image: UIImage) {
        Task { @MainActor in
            // 正文划线是从 confirmationDialog 里点的：动作返回时弹窗还在收，
            // 直接 present 会挂在正在 dismiss 的 UIAlertController 上被吞掉。
            // 先等最多 1s；6S 收弹窗慢时不再静默放弃，而是回退到它的
            // presentingViewController 上弹分享面板。
            for _ in 0..<20 {
                guard let current = topViewController() else { return }
                if !current.isBeingDismissed, !(current is UIAlertController) { break }
                try? await Task.sleep(nanoseconds: 50_000_000)
            }
            var presenter = topViewController()
            while let current = presenter, current.isBeingDismissed || current is UIAlertController {
                presenter = current.presentingViewController
            }
            guard let presenter, presenter.view.window != nil else { return }
            let controller = UIActivityViewController(
                activityItems: [image],
                applicationActivities: nil
            )
            if let popover = controller.popoverPresentationController {
                popover.sourceView = presenter.view
                popover.sourceRect = CGRect(
                    x: presenter.view.bounds.midX,
                    y: presenter.view.bounds.midY,
                    width: 1,
                    height: 1
                )
                popover.permittedArrowDirections = []
            }
            presenter.present(controller, animated: true)
        }
    }

    @MainActor
    private static func topViewController() -> UIViewController? {
        let scene = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }
        var controller = scene?.windows.first { $0.isKeyWindow }?.rootViewController
        while let presented = controller?.presentedViewController {
            controller = presented
        }
        return controller
    }
}

/// 把一条划线（可选带想法）排成白底卡片。
///
/// 版式按用户描述的最小语义复刻：正文 + 底部《书名》出处；有想法时在
/// 正文下方加「想法」区。微信读书原版分享卡的 logo / 二维码 / 底纹会随
/// 版本变化，本机没有原版截图可校准，所以不复刻这些装饰。
/// 判据：纯白底、正文可读、书名出处可见；`note` 为空时图上不出现想法区。
///
/// 只用 CoreGraphics / CoreText / ImageIO 的 C API 离屏绘制：`pngData`
/// 会被 `Task.detached` 直接放到后台线程，工程默认 `MainActor` 隔离下
/// 在后台闭包里碰 UIKit 渲染类型容易触发隔离 / Sendable 诊断；这些 C
/// API 没有 actor 隔离，6S 上也不会把排版挪回主线程。
private nonisolated enum WereadHighlightImageRenderer {
    /// 一段已排好的文本：framesetter 按宽度换行，height 是实际高度。
    private typealias TextBlock = (framesetter: CTFramesetter, height: CGFloat)

    nonisolated static func pngData(
        bookTitle: String,
        chapterTitle: String,
        text: String,
        note: String,
        scale: CGFloat
    ) -> Data? {
        let body = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let thought = note.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !body.isEmpty || !thought.isEmpty else { return nil }

        let cardWidth: CGFloat = 360
        let padding: CGFloat = 24
        let contentWidth = cardWidth - padding * 2
        let noteIndent: CGFloat = 12
        let noteWidth = contentWidth - noteIndent

        guard
            let bodyFont = CTFontCreateUIFontForLanguage(.system, 17, nil),
            let noteFont = CTFontCreateUIFontForLanguage(.system, 15, nil),
            let labelFont = CTFontCreateUIFontForLanguage(.system, 11, nil),
            let footerFont = CTFontCreateUIFontForLanguage(.system, 12, nil)
        else { return nil }

        let source = footerText(bookTitle: bookTitle, chapterTitle: chapterTitle)
        let bodyBlock = layout(
            body,
            font: bodyFont,
            color: CGColor(red: 0.13, green: 0.13, blue: 0.13, alpha: 1),
            lineSpacing: 7,
            width: contentWidth,
            maxHeight: 1_200
        )
        let labelBlock = thought.isEmpty ? nil : layout(
            "想法",
            font: labelFont,
            color: CGColor(red: 0.55, green: 0.55, blue: 0.55, alpha: 1),
            lineSpacing: 0,
            width: noteWidth,
            maxHeight: 40
        )
        let noteBlock = layout(
            thought,
            font: noteFont,
            color: CGColor(red: 0.32, green: 0.32, blue: 0.32, alpha: 1),
            lineSpacing: 5,
            width: noteWidth,
            maxHeight: 600
        )
        let footerBlock = layout(
            source,
            font: footerFont,
            color: CGColor(red: 0.52, green: 0.52, blue: 0.52, alpha: 1),
            lineSpacing: 0,
            width: contentWidth,
            maxHeight: 40
        )

        let bodyHeight = bodyBlock?.height ?? 0
        let noteLabelHeight = labelBlock?.height ?? 0
        let noteHeight = noteBlock?.height ?? 0
        let footerHeight = footerBlock?.height ?? 0
        let noteGap: CGFloat = thought.isEmpty ? 0 : 22
        let noteLabelGap: CGFloat = thought.isEmpty ? 0 : 6
        let sourceGap: CGFloat = source.isEmpty ? 0 : 26
        let separatorGap: CGFloat = source.isEmpty ? 0 : 12
        let totalHeight = ceil(
            padding
                + bodyHeight
                + noteGap + noteLabelHeight + noteLabelGap + noteHeight
                + sourceGap + (source.isEmpty ? 0 : 1) + separatorGap + footerHeight
                + padding
        )
        guard totalHeight > 0 else { return nil }

        let pixelScale = max(1, min(scale, 3))
        let pixelWidth = Int(ceil(cardWidth * pixelScale))
        let pixelHeight = Int(ceil(totalHeight * pixelScale))
        guard
            pixelWidth > 0,
            pixelHeight > 0,
            let colorSpace = CGColorSpace(name: CGColorSpace.sRGB),
            let context = CGContext(
                data: nil,
                width: pixelWidth,
                height: pixelHeight,
                bitsPerComponent: 8,
                bytesPerRow: 0,
                space: colorSpace,
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
            )
        else { return nil }
        // CoreGraphics 原点在左下角；下面的 `top` 都按白卡顶部往下记，
        // 真正落笔时再换算成 bottom-left 的 y。
        context.scaleBy(x: pixelScale, y: pixelScale)
        context.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: cardWidth, height: totalHeight))

        var top = padding
        if let bodyBlock {
            draw(bodyBlock, width: contentWidth, x: padding, top: top, totalHeight: totalHeight, in: context)
            top += bodyBlock.height
        }
        if let noteBlock {
            top += noteGap
            let noteX = padding + noteIndent
            if let labelBlock {
                let barHeight = labelBlock.height + noteLabelGap + noteHeight
                context.setFillColor(CGColor(red: 0.82, green: 0.82, blue: 0.82, alpha: 1))
                context.fill(
                    CGRect(
                        x: padding,
                        y: totalHeight - top - barHeight,
                        width: 2.5,
                        height: barHeight
                    )
                )
                draw(labelBlock, width: noteWidth, x: noteX, top: top, totalHeight: totalHeight, in: context)
                top += labelBlock.height + noteLabelGap
            }
            draw(noteBlock, width: noteWidth, x: noteX, top: top, totalHeight: totalHeight, in: context)
            top += noteHeight
        }
        if let footerBlock, !source.isEmpty {
            top += sourceGap
            context.setFillColor(CGColor(red: 0.90, green: 0.90, blue: 0.90, alpha: 1))
            context.fill(CGRect(x: padding, y: totalHeight - top - 1, width: contentWidth, height: 1))
            top += 1 + separatorGap
            draw(footerBlock, width: contentWidth, x: padding, top: top, totalHeight: totalHeight, in: context)
        }

        guard let image = context.makeImage() else { return nil }
        let data = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(
            data,
            "public.png" as CFString,
            1,
            nil
        ) else { return nil }
        CGImageDestinationAddImage(destination, image, nil)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return data as Data
    }

    /// CoreText 先按宽度排一次拿实际高度；超过上限就按上限截断绘制。
    private nonisolated static func layout(
        _ text: String,
        font: CTFont,
        color: CGColor,
        lineSpacing: CGFloat,
        width: CGFloat,
        maxHeight: CGFloat
    ) -> TextBlock? {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, width > 0, maxHeight > 0 else { return nil }
        let attributed = NSAttributedString(
            string: trimmed,
            attributes: [
                NSAttributedString.Key(kCTFontAttributeName as String): font,
                NSAttributedString.Key(kCTForegroundColorAttributeName as String): color,
                NSAttributedString.Key(kCTParagraphStyleAttributeName as String): paragraphStyle(
                    lineSpacing: lineSpacing
                ),
            ]
        )
        let framesetter = CTFramesetterCreateWithAttributedString(attributed as CFAttributedString)
        let suggested = CTFramesetterSuggestFrameSizeWithConstraints(
            framesetter,
            CFRange(location: 0, length: 0),
            nil,
            CGSize(width: width, height: maxHeight),
            nil
        )
        let height = min(ceil(suggested.height), maxHeight)
        guard height > 0 else { return nil }
        return (framesetter, height)
    }

    private nonisolated static func draw(
        _ block: TextBlock,
        width: CGFloat,
        x: CGFloat,
        top: CGFloat,
        totalHeight: CGFloat,
        in context: CGContext
    ) {
        let rect = CGRect(
            x: x,
            y: totalHeight - top - block.height,
            width: width,
            height: block.height
        )
        let frame = CTFramesetterCreateFrame(
            block.framesetter,
            CFRange(location: 0, length: 0),
            CGPath(rect: rect, transform: nil),
            nil
        )
        context.saveGState()
        context.textMatrix = .identity
        CTFrameDraw(frame, context)
        context.restoreGState()
    }

    private nonisolated static func paragraphStyle(lineSpacing: CGFloat) -> CTParagraphStyle {
        var spacing = max(0, lineSpacing)
        var setting = CTParagraphStyleSetting(
            spec: .lineSpacingAdjustment,
            valueSize: MemoryLayout<CGFloat>.size,
            value: &spacing
        )
        return CTParagraphStyleCreate(&setting, 1)
    }

    private nonisolated static func footerText(bookTitle: String, chapterTitle: String) -> String {
        let book = bookTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        let chapter = chapterTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        if book.isEmpty { return chapter }
        let quoted = "《\(book)》"
        return chapter.isEmpty ? quoted : "\(quoted) · \(chapter)"
    }
}

struct WereadHighlight: Codable, Hashable, Identifiable {
    let id: String
    let text: String
    let note: String
    /// 章内文本偏移 `start-end`，用于回传服务端划线 / 想法。
    /// 官方按自己的渲染对象算 offset，这里用 DOM 文本长度近似，位置可能有偏差，
    /// 需真机校准。旧版本本机镜像里没有这个字段，Optional 解码会得到 nil。
    let range: String?

    init(id: String, text: String, note: String, range: String? = nil) {
        self.id = id
        self.text = text
        self.note = note
        self.range = range
    }
}

/// 传给正文 JS 的「已确认删除」签名：本轮恢复必须拆掉这些旧 mark，
/// 同时不能把只是暂时不在列表里的旧划线当成删除。
private struct WereadHighlightRestoreDeletion: Codable, Hashable {
    let ids: [String]
    let text: String
    let range: String
}

/// 笔记面板里的一条**服务端**笔记。只由 `serverNotes` / `ownReviews`
/// 构造，不读也不写 UserDefaults；6S 存储硬约束下笔记只留云端。
private struct WereadCloudNote: Identifiable, Hashable {
    enum Kind: String, Hashable {
        case thought
        case highlight

        var title: String {
            switch self {
            case .thought: return "想法"
            case .highlight: return "划线"
            }
        }
    }

    let id: String
    let chapterUid: Int
    let chapterIndex: Int
    let chapterTitle: String
    let text: String
    let note: String
    let range: String
    let createTime: TimeInterval
    let kind: Kind
    let bookmarkId: String?
    let reviewId: String?
}

/// 旧版本把划线和想法写在 `UserDefaults`。6S 存储硬约束下不再新增落盘：
/// 这里只保留「读一次旧数据 + 迁移成功后删除旧 key」的能力；唯一的写回
/// 是删除单条划线时清理该条，不新增正文笔记存储。
/// 迁移失败的旧数据原样留在本机，下次打开这本书继续尝试，不静默丢弃。
enum WereadLegacyHighlightStore {
    private static let prefix = "weread.highlights."

    private static func key(bookId: String, chapterUid: Int) -> String {
        "\(prefix)\(bookId).\(chapterUid)"
    }

    static func load(bookId: String, chapterUid: Int) -> [WereadHighlight] {
        guard
            let data = UserDefaults.standard.data(forKey: key(bookId: bookId, chapterUid: chapterUid)),
            let list = try? JSONDecoder().decode([WereadHighlight].self, from: data)
        else {
            return []
        }
        return list
    }

    /// 迁移确认云端已有后清理旧 key。
    static func remove(bookId: String, chapterUid: Int) {
        UserDefaults.standard.removeObject(forKey: key(bookId: bookId, chapterUid: chapterUid))
    }

    /// 用户删掉旧镜像里的某一条划线时，只移除这一条；定位不唯一就不动，
    /// 避免把同章其它旧划线一起删掉。有其它条目时仍写回旧 key，
    /// 因为这属于清理既有数据，不新增正文笔记存储。
    @discardableResult
    static func removeMatching(
        bookId: String,
        chapterUid: Int,
        entryId: String,
        text: String,
        range: String
    ) -> Bool {
        let list = load(bookId: bookId, chapterUid: chapterUid)
        guard !list.isEmpty else { return false }
        let textKey = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let rangeKey = range.trimmingCharacters(in: .whitespacesAndNewlines)
        let position: Int?
        if !entryId.isEmpty, let exact = list.firstIndex(where: { $0.id == entryId }) {
            position = exact
        } else {
            let matches = list.indices.filter { offset in
                let item = list[offset]
                let itemText = item.text.trimmingCharacters(in: .whitespacesAndNewlines)
                let itemRange = (item.range ?? "")
                    .trimmingCharacters(in: .whitespacesAndNewlines)
                if !textKey.isEmpty, itemText != textKey { return false }
                if !rangeKey.isEmpty { return itemRange == rangeKey }
                return !textKey.isEmpty
            }
            position = matches.count == 1 ? matches.first : nil
        }
        guard let position else { return false }
        var updated = list
        updated.remove(at: position)
        if updated.isEmpty {
            remove(bookId: bookId, chapterUid: chapterUid)
            return true
        }
        guard let data = try? JSONEncoder().encode(updated) else { return false }
        UserDefaults.standard.set(data, forKey: key(bookId: bookId, chapterUid: chapterUid))
        return true
    }
}

/// 弱网/断网时保存失败的待传项。只存重新调用微读接口所需的定位与正文，
/// 不存章节 HTML、图片等大对象；上传确认后立刻移除，不是长期本地笔记库。
/// 新建按「书 + 章 + range + 原文」去重，编辑按 `reviewId` 去重。
private struct WereadPendingUpload: Codable, Equatable, Identifiable, Sendable {
    let bookId: String
    let chapterUid: Int
    let chapterIdx: Int
    let range: String
    let markText: String
    let note: String
    let reviewId: String?
    let createdAt: TimeInterval

    var id: String {
        if let reviewId, !reviewId.isEmpty {
            return "r:\(reviewId)"
        }
        // 整章想法没有 range/原文：用正文区分，否则同章两条想法 id 相同，
        // normalized() 会把其中一条当重复项丢掉（等于静默丢内容）。
        if range.isEmpty, markText.isEmpty {
            return "c:\(bookId):\(chapterUid):\(note)"
        }
        return "h:\(bookId):\(chapterUid):\(range):\(markText)"
    }
}

private enum WereadPendingUploadOutcome {
    case kept
    case removed
    case uploaded
}

/// 待传队列的轻量落盘：单一 UserDefaults key，条数上限 50、7 天过期。
/// 只有「上传失败待重试」这一种临时状态会写；成功即从队列移除。
private enum WereadPendingUploadStore {
    private static let key = "weread.pendingUploads.v1"
    private static let maxCount = 50
    private static let maxAge: TimeInterval = 7 * 24 * 60 * 60

    private static func textKey(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    static func load(
        now: TimeInterval = Date().timeIntervalSince1970
    ) -> [WereadPendingUpload] {
        guard
            let data = UserDefaults.standard.data(forKey: key),
            let list = try? JSONDecoder().decode([WereadPendingUpload].self, from: data)
        else {
            return []
        }
        let fresh = normalized(list, now: now)
        if fresh != list {
            save(fresh)
        }
        return fresh
    }

    static func save(_ items: [WereadPendingUpload]) {
        guard !items.isEmpty else {
            UserDefaults.standard.removeObject(forKey: key)
            return
        }
        guard let data = try? JSONEncoder().encode(items) else { return }
        UserDefaults.standard.set(data, forKey: key)
    }

    static func insert(
        _ item: WereadPendingUpload,
        into items: [WereadPendingUpload],
        now: TimeInterval = Date().timeIntervalSince1970
    ) -> [WereadPendingUpload] {
        var list = normalized(items, now: now)
        let position = list.firstIndex { existing in
            if let left = existing.reviewId, !left.isEmpty,
               let right = item.reviewId, !right.isEmpty {
                return left == right
            }
            // 整章想法没有 range/原文：按正文区分，否则同章两条想法会互相覆盖。
            if textKey(existing.range).isEmpty, textKey(existing.markText).isEmpty,
               textKey(item.range).isEmpty, textKey(item.markText).isEmpty {
                return existing.bookId == item.bookId
                    && existing.chapterUid == item.chapterUid
                    && textKey(existing.note) == textKey(item.note)
            }
            return existing.bookId == item.bookId
                && existing.chapterUid == item.chapterUid
                && textKey(existing.range) == textKey(item.range)
                && textKey(existing.markText) == textKey(item.markText)
        }
        if let position {
            let existing = list[position]
            // 同一条内容被再次编辑：换掉正文并刷新时间戳，避免 7 天过期
            // 把刚改过的内容清掉。
            list[position] = WereadPendingUpload(
                bookId: existing.bookId,
                chapterUid: existing.chapterUid,
                chapterIdx: item.chapterIdx != 0
                    ? item.chapterIdx
                    : existing.chapterIdx,
                range: textKey(item.range).isEmpty
                    ? existing.range
                    : textKey(item.range),
                markText: textKey(item.markText).isEmpty
                    ? existing.markText
                    : textKey(item.markText),
                note: textKey(item.note),
                reviewId: (existing.reviewId?.isEmpty == false)
                    ? existing.reviewId
                    : item.reviewId,
                createdAt: now
            )
        } else {
            list.append(item)
        }
        return normalized(list, now: now)
    }

    static func normalized(
        _ items: [WereadPendingUpload],
        now: TimeInterval = Date().timeIntervalSince1970
    ) -> [WereadPendingUpload] {
        var seen = Set<String>()
        var fresh: [WereadPendingUpload] = []
        for item in items {
            guard item.createdAt <= now + 60 else { continue }
            guard now - item.createdAt <= maxAge else { continue }
            guard seen.insert(item.id).inserted else { continue }
            fresh.append(item)
        }
        guard fresh.count > maxCount else { return fresh }
        return Array(fresh.sorted { $0.createdAt < $1.createdAt }.suffix(maxCount))
    }
}

/// 一条「已从本书移除、等待云端确认」的划线删除意图。
///
/// `entryId` 来自当前页面（可能是 JS 生成的临时 id），只在本次会话内
/// 做精确匹配；跨刷新定位仍以章 + range/原文 + 服务端 ID 为准。
private struct WereadPendingDeletion: Identifiable {
    let id: UUID
    let chapterUid: Int
    let chapterIdx: Int
    let text: String
    let range: String
    let entryId: String
    let bookmarkId: String?
    let reviewId: String?
    let createdAt: TimeInterval
}

private struct WereadPendingDeletionTarget {
    let bookmark: WereadBookmark?
    let review: WereadOwnReview?
    let ambiguous: Bool
}

/// 一次「写想法 / 编辑想法」请求。
///
/// JS 新建时只带选中的文字（原始 Range 留在 JS 侧）；从笔记面板点进来时
/// 还带原条目和匹配到的服务端 `reviewId`。
private struct WereadNoteRequest: Identifiable {
    let id = UUID()
    let text: String
    var entry: WereadHighlight? = nil
    var reviewId: String? = nil
    /// 编辑云端条目时必须带上条目自己的章节，不能读当前阅读章。
    var chapterUid: Int = 0
    var chapterIdx: Int = 0
    /// 编辑已有想法；否则是给划线补想法（或新建）。
    var isEditing: Bool = false
    /// 正文划线尚未进入云端索引时，允许按点击时的 tapped 直接新建想法。
    var allowUnlocatedCreation: Bool = false
}

/// 上报进度用的位置快照。退出/翻章后视图状态会变，异步任务不能回头再读。
private struct WereadProgressReport: Sendable {
    let bookId: String
    let chapterUid: Int
    let chapterIndex: Int
    let offset: Int
    let percent: Int
}

/// 离开当前章时的阅读时长快照。取完后视图可以立刻切到下一章，
/// 后台只用这份值上报，不再读 `current` / `scrollOffset`。
private struct WereadReadingTimeReport: Sendable {
    let bookId: String
    let chapterUid: Int
    let chapterIndex: Int
    let offset: Int
    let percent: Int
    let rt: Int
}

/// 一次续读滚动请求：优先按章内字符偏移定位，比例只在量不出文本长度时兜底。
private struct WereadScrollTarget: Equatable {
    let offset: Int
    let fraction: Double
}

/// 笔记「跳过去看文段」之前的阅读位置，用于返回时恢复。
/// 章用 chapterUid 定位（翻章不丢），章内位置优先用字符偏移。
private struct WereadReadingPosition: Equatable {
    let chapterUid: Int
    let offset: Int
}

/// SwiftUI 回传给 JS 的结果；`text == nil` 表示取消。
private struct WereadNoteReply: Equatable {
    let id: Int
    let text: String?
}

// MARK: - 章节 WebView

/// 章节正文用的 WKWebView。
///
/// 长按选中文字时，UIKit 会额外弹一个系统编辑菜单（iOS 15 是
/// `UIMenuController`，iOS 16+ 是 `UIEditMenuInteraction`）。它在独立的
/// 系统窗口里，层级高于整个 WKWebView，网页里的 `z-index` 再大也压不住，
/// 正好盖住网页自己的「划线 / 想法」工具条，导致按钮看得见却点不到。
///
/// 这里只在「正文有选区且 `#wr-tools` 已显示、焦点不在输入框」时暂时收起
/// 系统编辑菜单；其余状态仍交给系统，保留正文的拷贝 / 查询等能力，也不影响
/// 写想法浮层里的 SwiftUI `TextEditor`。
private final class WereadChapterWKWebView: WKWebView {
    /// 网页工具条是否已显示（由 JS 上报）。
    private var selectionToolsVisible = false
    /// 工具条仍在使用的正文选区（点工具条时选区可能临时收成光标）。
    private var bodyHasSelection = false

    override init(frame: CGRect, configuration: WKWebViewConfiguration) {
        super.init(frame: frame, configuration: configuration)
        observeEditMenu()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        observeEditMenu()
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    /// JS 上报工具条显示状态和正文选区状态。
    func updateSelectionTools(visible: Bool, hasSelection: Bool) {
        selectionToolsVisible = visible
        bodyHasSelection = hasSelection
        hideSystemEditMenuIfNeeded()
    }

    private func observeEditMenu() {
        let center = NotificationCenter.default
        center.addObserver(
            self,
            selector: #selector(handleEditMenuWillShow(_:)),
            name: UIMenuController.willShowMenuNotification,
            object: nil
        )
        center.addObserver(
            self,
            selector: #selector(handleEditMenuDidShow(_:)),
            name: UIMenuController.didShowMenuNotification,
            object: nil
        )
    }

    @objc private func handleEditMenuWillShow(_ notification: Notification) {
        hideSystemEditMenuIfNeeded()
    }

    @objc private func handleEditMenuDidShow(_ notification: Notification) {
        hideSystemEditMenuIfNeeded()
    }

    /// 系统发完通知后还会再摆一次菜单：先同步收，再补一轮异步。
    private func hideSystemEditMenuIfNeeded() {
        guard shouldSuppressSystemEditMenu else { return }
        UIMenuController.shared.setMenuVisible(false, animated: false)
        DispatchQueue.main.async { [weak self] in
            guard let self = self, self.shouldSuppressSystemEditMenu else { return }
            UIMenuController.shared.setMenuVisible(false, animated: false)
        }
    }

    /// 只有「正文选区 + 工具条可见 + 当前焦点不在输入框」才拦截系统菜单。
    private var shouldSuppressSystemEditMenu: Bool {
        guard selectionToolsVisible, bodyHasSelection, window != nil else { return false }
        guard let responder = currentFirstResponder() else { return false }
        // 写想法浮层里的 SwiftUI TextEditor 或网页输入框拿焦点时放行。
        if responder is UITextView || responder is UITextField { return false }
        guard let view = responder as? UIView else { return false }
        return view === self || view.isDescendant(of: self)
    }

    private func currentFirstResponder() -> UIResponder? {
        guard let window = window else { return nil }
        return Self.firstResponder(in: window)
    }

    private static func firstResponder(in view: UIView) -> UIResponder? {
        if view.isFirstResponder { return view }
        for subview in view.subviews {
            if let responder = firstResponder(in: subview) { return responder }
        }
        return nil
    }

    override func canPerformAction(_ action: Selector, withSender sender: Any?) -> Bool {
        if shouldSuppressSystemEditMenu { return false }
        return super.canPerformAction(action, withSender: sender)
    }

    /// iOS 16+ 的标准编辑菜单走 UIMenuBuilder，不走 canPerformAction；
    /// 只在拦截状态下临时移除，工具条收起后仍保留系统菜单。
    override func buildMenu(with builder: UIMenuBuilder) {
        super.buildMenu(with: builder)
        guard shouldSuppressSystemEditMenu else { return }
        if #available(iOS 16.0, *) {
            if builder.menu(for: .standardEdit) != nil {
                builder.remove(menu: .standardEdit)
            }
        }
    }
}

/// 本地阅读时长累计（按 bookId 存 UserDefaults）。
///
/// 6S 低性能：60 秒一跳，只做一次整数加法和一次 UserDefaults 写，
/// 不轮询接口、不驱动任何渲染刷新（面板关闭时连 @Published 变化都没人看）。
final class WereadReadingClock: ObservableObject {
    @Published private(set) var seconds: Int = 0
    private var timer: Timer?
    private var bookId: String = ""

    private func key(_ id: String) -> String { "weread.readSeconds.\(id)" }

    func start(bookId: String) {
        guard !bookId.isEmpty else { return }
        if self.bookId == bookId, timer != nil { return }
        stop()
        self.bookId = bookId
        seconds = UserDefaults.standard.integer(forKey: key(bookId))
        let timer = Timer(timeInterval: 60, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        RunLoop.main.add(timer, forMode: .common)
        self.timer = timer
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        persist()
    }

    private func tick() {
        seconds += 60
        persist()
    }

    private func persist() {
        guard !bookId.isEmpty else { return }
        UserDefaults.standard.set(seconds, forKey: key(bookId))
    }
}

/// 自动翻页 / 自动阅读的驱动器。
///
/// 6S 低性能约束：只对 WKWebView 的 `scrollView` 做**原生位移**，不跑 JS、
/// 不重排文本、不逐帧重绘；20fps 定时器每次只算一个 offset，开销可忽略。
/// 到本章末尾时回调父视图翻下一章，不在这里猜章节。
final class WereadAutoPager: ObservableObject {
    /// 1.0 / 1.5 / 2.0 / 2.5 / 3.0 五档（对应截图滑条），映射成每秒滚动像素。
    @Published var speed: Double = 1.5
    /// true = 上下翻页（连续滚动）；false = 左右翻页（一屏一跳）。
    @Published var vertical: Bool = true
    /// 划线导读：0 = 无，1...5 = 颜色索引（对应截图五个圆点）。
    @Published var guideColor: Int = 0
    @Published var isRunning: Bool = false
    /// 「调出上/下栏 → 暂停，收起 → 继续」的标记（对齐官方 App 语义）。
    /// 只有 pauseForChrome 会置 true，用户手动关掉自动翻页不会自动恢复。
    @Published private(set) var pausedByChrome: Bool = false

    weak var webView: WKWebView?
    private var timer: Timer?
    private var accumulator: CGFloat = 0
    /// 到章末时 +1；父视图 onChange 监听后翻下一章。
    /// 不用 escaping 闭包回调：Swift 6 的 MainActor 默认隔离下，闭包捕获
    /// SwiftUI View 会触发 Sendable 诊断，用 @Published 令牌最干净。
    @Published private(set) var reachedEndToken: Int = 0

    func attach(_ view: WKWebView?) {
        webView = view
    }

    private var pixelsPerSecond: CGFloat {
        switch speed {
        case ..<1.25: return 12
        case ..<1.75: return 18
        case ..<2.25: return 26
        case ..<2.75: return 34
        default: return 44
        }
    }

    private var pageTurnInterval: TimeInterval {
        switch speed {
        case ..<1.25: return 12
        case ..<1.75: return 8
        case ..<2.25: return 5
        case ..<2.75: return 4
        default: return 3
        }
    }

    func start() {
        guard !isRunning, webView != nil else { return }
        isRunning = true
        accumulator = 0
        timer?.invalidate()
        if vertical {
            let timer = Timer(timeInterval: 0.05, repeats: true) { [weak self] _ in
                // Timer block 是 nonisolated；类在 Swift 6 默认 MainActor 隔离下，
                // 必须显式跳回主 actor（定时器本身就在主 RunLoop）。
                Task { @MainActor in self?.tickScroll() }
            }
            RunLoop.main.add(timer, forMode: .common)
            self.timer = timer
        } else {
            let timer = Timer(timeInterval: pageTurnInterval, repeats: true) { [weak self] _ in
                Task { @MainActor in self?.tickPage() }
            }
            RunLoop.main.add(timer, forMode: .common)
            self.timer = timer
        }
    }

    func stop() {
        timer?.invalidate()
        timer = nil
        isRunning = false
        accumulator = 0
        // 用户手动停止：取消「栏位暂停」标记，收起栏位时不会再自己开起来。
        pausedByChrome = false
    }

    /// 调出上/下栏时暂停（官方 App 语义：调出栏位即暂停）。
    /// 不停用 stop()，否则会清掉 pausedByChrome、收起栏位后无法自动继续。
    func pauseForChrome() {
        guard isRunning else { return }
        timer?.invalidate()
        timer = nil
        isRunning = false
        accumulator = 0
        pausedByChrome = true
    }

    /// 收起栏位：只有「栏位暂停」才自动继续；用户手动关掉的不替他开。
    func resumeFromChromePause() {
        guard pausedByChrome else { return }
        pausedByChrome = false
        start()
    }

    /// 写想法编辑器打开时暂停自动翻页：否则翻章会打断输入、甚至把草稿清掉。
    @Published private(set) var pausedByEditor: Bool = false

    func pauseForEditor() {
        guard isRunning else { return }
        timer?.invalidate()
        timer = nil
        isRunning = false
        accumulator = 0
        pausedByEditor = true
    }

    func resumeFromEditorPause() {
        guard pausedByEditor else { return }
        pausedByEditor = false
        start()
    }

    /// 速度/翻页方式改了：重建定时器，保持运行状态。
    func restartIfNeeded() {
        guard isRunning else { return }
        stop()
        start()
    }

    private func scrollBounds(_ scrollView: UIScrollView) -> (y: CGFloat, maxY: CGFloat) {
        let maxY = max(0, scrollView.contentSize.height - scrollView.bounds.height)
        return (scrollView.contentOffset.y, maxY)
    }

    private func tickScroll() {
        guard isRunning, let scrollView = webView?.scrollView else { return }
        let (y, maxY) = scrollBounds(scrollView)
        if y >= maxY - 2 {
            stop()
            reachedEndToken += 1
            return
        }
        accumulator += pixelsPerSecond * 0.05
        let step = floor(accumulator)
        guard step >= 1 else { return }
        accumulator -= step
        let target = min(y + step, maxY)
        scrollView.setContentOffset(CGPoint(x: 0, y: target), animated: false)
    }

    private func tickPage() {
        guard isRunning, let scrollView = webView?.scrollView else { return }
        let (y, maxY) = scrollBounds(scrollView)
        if y >= maxY - 2 {
            stop()
            reachedEndToken += 1
            return
        }
        // 「左右翻页」：整屏跳一页，不逐帧滚动。用 CATransition 横向推入做出
        // 翻书的观感（合成层一次性动画，比逐帧重绘正文便宜，6S 也能扛）。
        let step = scrollView.bounds.height * 0.92
        let target = min(y + step, maxY)
        let transition = CATransition()
        transition.type = .push
        transition.subtype = .fromRight
        transition.duration = 0.26
        transition.timingFunction = CAMediaTimingFunction(name: .easeInEaseOut)
        scrollView.layer.add(transition, forKey: "weread.pageTurn")
        scrollView.setContentOffset(CGPoint(x: 0, y: target), animated: false)
    }
}

/// 阅读背景：只切页面 `--wr-bg` / `--wr-fg` 两个 CSS 变量，浏览器只重绘背景，
/// 不重排正文（比换主题 class 更轻）。
/// 阅读字体族：等图三截图对齐具体列表，先做这几种常见字体。
enum WereadReaderFont: Int, CaseIterable {
    case system = 0
    case serif = 1   // 宋体
    case sans = 2    // 黑体

    var title: String {
        switch self {
        case .system: return "系统"
        case .serif: return "宋体"
        case .sans: return "黑体"
        }
    }

    /// CSS font-family 值。系统用 Apple 系统字体栈；宋体/黑体用对应中文字体。
    var css: String {
        switch self {
        case .system: return "-apple-system, BlinkMacSystemFont, \"PingFang SC\", sans-serif"
        case .serif: return "\"Songti SC\", \"STSong\", \"SimSun\", serif"
        case .sans: return "\"Heiti SC\", \"STHeiti\", \"PingFang SC\", sans-serif"
        }
    }
}

enum WereadReaderBackground: Int, CaseIterable {
    case paper = 0
    case sepia = 1
    case green = 2
    case night = 3

    var title: String {
        switch self {
        case .paper: return "纸白"
        case .sepia: return "米黄"
        case .green: return "护眼绿"
        case .night: return "夜间"
        }
    }

    /// (背景, 前景)。夜间是深底浅字，其余都是浅底深字。
    var colors: (bg: String, fg: String) {
        switch self {
        case .paper: return ("#ffffff", "#1c1c1e")
        case .sepia: return ("#f5ecd9", "#3a3327")
        case .green: return ("#dcecdc", "#20301f")
        case .night: return ("#111111", "#c9c9cc")
        }
    }

    /// 阅读页容器底色：必须和正文底色一致，否则安全区/内容未铺满处会露出
    /// 系统白底，在 15PM 这类大安全区机型上表现为上下白边。
    var swiftUIColor: Color {
        switch self {
        case .paper: return Color(red: 1.0, green: 1.0, blue: 1.0)
        case .sepia: return Color(red: 0xF5 / 255.0, green: 0xEC / 255.0, blue: 0xD9 / 255.0)
        case .green: return Color(red: 0xDC / 255.0, green: 0xEC / 255.0, blue: 0xDC / 255.0)
        case .night: return Color(red: 0x11 / 255.0, green: 0x11 / 255.0, blue: 0x11 / 255.0)
        }
    }
}

/// 正文 WebView 的弱引用探针：不持有 WebView，只让外层能对它做一次只读检查。
/// 系统在低内存下驱逐 WebView 内容后，SwiftUI 手里这层视图不会自动重绘，
/// 只能靠探针发现空白、显式重建。
private final class WereadReaderWebViewProbe {
    weak var webView: WKWebView?
}

private struct WereadChapterWebView: UIViewRepresentable {
    let html: String
    let baseURL: URL?
    let cookie: String
    /// 只存弱引用，给外层在浮层关闭后检查正文是否已被系统清空。
    let probe: WereadReaderWebViewProbe
    /// 当前系统外观。显式传给页面切 CSS 主题，不依赖 WKWebView 的 prefers-color-scheme。
    let isDark: Bool
    /// 正文字号（px）。只改页面 CSS 变量，不缩放 WKWebView。
    let fontSize: CGFloat
    /// 官方译文默认隐藏，打开时只切 CSS class；译文文本始终留在 DOM 里。
    let translationVisible: Bool
    /// 自动翻页驱动器：把 webView 交给它做原生位移。
    let autoPager: WereadAutoPager
    /// 自动翻页是否进行中（用于显示「划线导读」）。
    let autoPaging: Bool
    /// 划线导读颜色索引：0 = 无，1...5 = 红/紫/蓝/绿/黄。
    let guideColorIndex: Int
    /// 阅读背景：只切 --wr-bg / --wr-fg，不重排正文。
    let readerBackground: WereadReaderBackground
    /// 字体族：只切 --wr-font-family，不改字号/行距。
    let readerFont: WereadReaderFont
    let highlights: [WereadHighlight]
    /// 已本地移除、等待云端确认的删除签名；恢复时只拆这些旧 mark。
    let deletions: [WereadHighlightRestoreDeletion]
    let onHighlight: (WereadHighlight) -> Void
    /// 划线即将改 DOM 前发出（滚动比例、章内字符偏移）：Swift 侧先落一次
    /// 进度，防排版异常丢位置。
    let onHighlightStart: (Double, Int) -> Void
    /// 点正文里已有划线：id/text/note/range，Swift 侧弹「删除/改想法」。
    let onHighlightTap: (String, String, String, String) -> Void
    let onScroll: (Double, Int) -> Void
    /// 章节内相对链接（epub/azw3 的 partNNNN.html#...）被点击。
    /// 参数是原始 href 和链接文字，由 Swift 侧对回目录再跳章。
    let onChapterLink: (String, String) -> Void
    /// 正文里批注/想法/高亮的蓝色可点元素被点击。
    /// 参数是原始 href 和元素文字，由 Swift 侧打开笔记面板。
    let onAnnotationLink: (String, String) -> Void
    /// 点正文空白处：切换沉浸阅读（隐藏/显示上下栏）。
    let onToggleFullscreen: () -> Void
    /// 正文选区变化后的选句文本（仅缓存，不自动发帖）。
    let onSelection: (String) -> Void
    /// 选区菜单「拷贝」「分享」：Swift 只写系统剪贴板，不自动发布。
    let onCopyText: (String) -> Void
    let onShareText: (String) -> Void
    /// 选区工具条里「翻译 / 听当前」的明确说明（Flare 暂无对应能力）。
    let onInfo: (String) -> Void
    let noteReply: WereadNoteReply?
    let onNoteRequest: (String) -> Void
    let onNoteReplyApplied: () -> Void
    /// JS 没拿到划线位置时的想法正文兜底（按整章想法暂存，绝不静默丢）。
    let onNoteApplyFailed: (String) -> Void
    /// 待执行的续读位置。非 nil 时在页面 ready 之后滚过去。
    let scrollRequest: WereadScrollTarget?
    /// 滚动请求已经处理（无论成功失败都要回调，否则会一直重试）。
    let onScrollApplied: () -> Void
    let onReady: () -> Void
    /// 本次页面 `.wr-translation` 节点数；0 表示官方没给译文。
    let onTranslationCount: (Int) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.defaultWebpagePreferences.allowsContentJavaScript = true
        // 和网页版阅读器保持一致：按字符选中，并显式打开文本交互。
        // 默认的 dynamic 粒度会把整段/整页当成一个可选块，正文里的
        // 内联 user-select 锁又会让长按根本起不了选区。
        configuration.selectionGranularity = .character
        configuration.preferences.isTextInteractionEnabled = true
        configuration.userContentController.add(context.coordinator, name: "weread")

        let webView = WereadChapterWKWebView(frame: .zero, configuration: configuration)
        webView.isOpaque = true
        webView.backgroundColor = .systemBackground
        webView.scrollView.backgroundColor = .systemBackground
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        // 字号放大后正文只纵向重排，禁止任何横向弹性滚动。
        webView.scrollView.alwaysBounceHorizontal = false
        webView.scrollView.showsHorizontalScrollIndicator = false
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator
        // 自动翻页只操作这个 scrollView（原生位移，不跑 JS）。
        autoPager.attach(webView)
        probe.webView = webView
        return webView
    }

    /// 只读探针：当前 WebView 的正文是否已经成了空白页。
    /// 判定口径只认「正文容器几乎没文字，或文档高度塌成 0」；
    /// JS 求值失败（内容进程被系统杀掉时的典型表现）也算空白，需要重建。
    static func isContentBlank(_ webView: WKWebView, completion: @escaping (Bool) -> Void) {
        let script = """
        (function () {
          try {
            var root = document.getElementById('wr-content') || document.body;
            if (!root) { return 'blank'; }
            var text = String(root.textContent || '').replace(/\\s+/g, '');
            var height = document.documentElement.scrollHeight || 0;
            if (text.length < 20) { return 'blank'; }
            if (height < 80) { return 'blank'; }
            return 'ok';
          } catch (e) { return 'blank'; }
        })();
        """
        DispatchQueue.main.async {
            webView.evaluateJavaScript(script) { value, error in
                if error != nil {
                    completion(true)
                    return
                }
                completion((value as? String) == "blank")
            }
        }
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        context.coordinator.parent = self
        // 翻章会重建 WebView：每轮都重新挂上，自动翻页才能持续作用。
        autoPager.attach(webView)
        // 划线导读：自动翻页时在阅读位置叠一条彩色导读带（见 Coordinator）。
        context.coordinator.applyReadingGuide(
            autoPaging: autoPaging,
            guideColorIndex: guideColorIndex,
            in: webView
        )
        let style: UIUserInterfaceStyle = isDark ? .dark : .light
        if webView.overrideUserInterfaceStyle != style {
            webView.overrideUserInterfaceStyle = style
        }
        context.coordinator.load(html, in: webView, baseURL: baseURL, cookie: cookie)
        context.coordinator.apply(highlights, deletions: deletions, in: webView)
        context.coordinator.applyNoteReply(noteReply, in: webView)
        context.coordinator.requestScroll(scrollRequest, in: webView)
        context.coordinator.applyFontSize(fontSize, in: webView)
        context.coordinator.applyTranslation(translationVisible, in: webView)
        context.coordinator.applyTheme(isDark, in: webView)
        context.coordinator.applyReaderBackground(readerBackground, in: webView)
        context.coordinator.applyReaderFont(readerFont, in: webView)
    }

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        webView.configuration.userContentController.removeScriptMessageHandler(forName: "weread")
        webView.stopLoading()
        // 探针不能留着一份已销毁 WebView 的引用。
        if coordinator.parent.probe.webView === webView {
            coordinator.parent.probe.webView = nil
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
        /// 统一日志：只看失败原因，不打印正文/划线内容。
        static let log = Logger(subsystem: "dev.dimension.flare.weread", category: "reader")

        var parent: WereadChapterWebView
        private var lastHTML = ""
        private var lastHighlights = ""
        private var lastNoteReplyID: Int?
        private var lastFontSize: CGFloat?
        private var lastTranslationVisible: Bool?
        private var lastDark: Bool?
        /// 上次应用的阅读背景；页面重载后置空以便重新注入。
        private var lastReaderBackground: WereadReaderBackground?
        /// 上次应用的字体族；页面重载后置空。
        private var lastReaderFont: WereadReaderFont?
        private var loaded = false
        /// 页面还没 ready 时收到的滚动请求，等 `markReady` 再补执行。
        private var pendingScroll: WereadScrollTarget?
        /// 页面高度还没撑开时的重试次数。
        private var scrollRetries = 0

        init(_ parent: WereadChapterWebView) {
            self.parent = parent
        }

        /// 「划线导读」的彩色导读带（固定在屏幕阅读位置）。
        private var readingGuide: UIView?
        /// 上次应用的导读状态（颜色索引 / off），避免重复增删子视图。
        private var lastGuideKey: String?
        /// 五个导读颜色，对齐官方截图：红 / 紫 / 蓝 / 绿 / 黄。
        static let guideUIColors: [UIColor] = [
            .systemRed, .systemPurple, .systemBlue, .systemGreen, .systemYellow
        ]

        /// 应用/更新划线导读：自动翻页进行且选了颜色时，在阅读位置叠一条
        /// 半透明彩色导读带；选「无」或未在自动翻页时移除。
        ///
        /// 只加/改一个固定子视图，不跑 JS、不改正文 DOM、不重排，6S 低开销。
        /// 导读带 `isUserInteractionEnabled = false`，不影响选字/点击。
        func applyReadingGuide(autoPaging: Bool, guideColorIndex: Int, in webView: WKWebView) {
            let key = (autoPaging && guideColorIndex > 0) ? "\(guideColorIndex)" : "off"
            if key == lastGuideKey {
                // 状态没变也要跟随 webView 尺寸（转屏 / 字号变化后重排）。
                if key != "off" { layoutReadingGuide(in: webView, index: guideColorIndex) }
                return
            }
            lastGuideKey = key
            if key == "off" {
                readingGuide?.removeFromSuperview()
                readingGuide = nil
                return
            }
            layoutReadingGuide(in: webView, index: guideColorIndex)
        }

        private func layoutReadingGuide(in webView: WKWebView, index: Int) {
            let guide: UIView
            if let existing = readingGuide, existing.superview === webView {
                guide = existing
            } else {
                readingGuide?.removeFromSuperview()
                guide = UIView()
                guide.isUserInteractionEnabled = false
                guide.layer.cornerRadius = 3
                webView.addSubview(guide)
                readingGuide = guide
            }
            let colors = Self.guideUIColors
            let color = colors[min(max(index - 1, 0), colors.count - 1)]
            guide.backgroundColor = color.withAlphaComponent(0.26)
            let lineHeight = max(24, parent.fontSize * 1.85)
            guide.frame = CGRect(
                x: 8,
                y: webView.bounds.height * 0.34,
                width: max(0, webView.bounds.width - 16),
                height: lineHeight
            )
            webView.bringSubviewToFront(guide)
        }

        func load(_ html: String, in webView: WKWebView, baseURL: URL?, cookie: String) {
            guard !html.isEmpty, html != lastHTML else { return }
            lastHTML = html
            lastHighlights = ""
            lastFontSize = nil
            lastTranslationVisible = nil
            lastDark = nil
            lastReaderBackground = nil
            lastReaderFont = nil
            loaded = false
            pendingScroll = nil
            scrollRetries = 0
            install(cookies: cookie, in: webView) {
                webView.loadHTMLString(html, baseURL: baseURL)
            }
        }

        func apply(
            _ highlights: [WereadHighlight],
            deletions: [WereadHighlightRestoreDeletion],
            in webView: WKWebView
        ) {
            let encoder = JSONEncoder()
            guard
                let highlightData = try? encoder.encode(highlights),
                let highlightJSON = String(data: highlightData, encoding: .utf8),
                let deletionData = try? encoder.encode(deletions),
                let deletionJSON = String(data: deletionData, encoding: .utf8)
            else {
                return
            }
            // 删除签名和划线列表一起做变更比较：只删不增时列表可能不变，
            // 只比较 highlights 会漏掉「旧 mark 还留在正文」的删除。
            let json = highlightJSON + "\n" + deletionJSON
            guard
                json != lastHighlights,
                loaded
            else {
                return
            }
            lastHighlights = json
            // 直接拼 JSON 有两个坑：
            // 1. `JSONEncoder` 不转义 U+2028/U+2029，而 `evaluateJavaScript`
            //    是把整段当源码解析 —— 旧引擎语义下这两个字符等同于换行，
            //    拼出来的脚本会语法错误，划线整批恢复不了。
            // 2. 以前 `completionHandler: nil`，失败了没有任何痕迹。
            // 这里转义 + 记录失败原因（只记条数和错误，不记划线正文）。
            let literal = Self.javaScriptStringLiteral(highlightJSON)
            let deletedLiteral = Self.javaScriptStringLiteral(deletionJSON)
            webView.evaluateJavaScript(
                "window.__wrRestore(\(literal), \(deletedLiteral));"
            ) { _, error in
                guard let error = error else { return }
                Self.log.error(
                    "weread restore highlights failed (count=\(highlights.count, privacy: .public)): \(String(describing: error), privacy: .public)"
                )
            }
        }

        /// 把 JSON 文本包成一个 JS 字符串并安全传给 `JSON.parse`。
        ///
        /// 走两个反斜杠转义而不是直接内联，是为了彻底绕开 U+2028/U+2029 和
        /// 任何引号/反斜杠问题：`JSON.parse` 只认纯 JSON，比内联字面量稳。
        private static func javaScriptStringLiteral(_ text: String) -> String {
            var escaped = text
            escaped = escaped.replacingOccurrences(of: "\\", with: "\\\\")
            escaped = escaped.replacingOccurrences(of: "\"", with: "\\\"")
            escaped = escaped.replacingOccurrences(of: "\n", with: "\\n")
            escaped = escaped.replacingOccurrences(of: "\r", with: "\\r")
            escaped = escaped.replacingOccurrences(of: "\t", with: "\\t")
            escaped = escaped.replacingOccurrences(of: "\u{2028}", with: "\\u2028")
            escaped = escaped.replacingOccurrences(of: "\u{2029}", with: "\\u2029")
            return "JSON.parse(\"\(escaped)\")"
        }

        /// 在页面 ready 之后把 WebView 滚到指定位置。
        ///
        /// 只在 `loaded == true` 时执行：排版前 `scrollTo` 会落到 0（页面高度还是 0），
        /// 那就是「每次都回到章首」的老毛病。还没 ready 就先记着，等 `markReady` 再补。
        func requestScroll(_ target: WereadScrollTarget?, in webView: WKWebView) {
            guard let target = target else { return }
            guard loaded else {
                pendingScroll = target
                return
            }
            scrollRetries = 0
            performScroll(target, in: webView)
        }

        private func performScroll(_ target: WereadScrollTarget, in webView: WKWebView) {
            pendingScroll = target
            let script = """
            window.__wrRestoreProgress(\(target.offset), \(target.fraction));
            """
            webView.evaluateJavaScript(script) { value, error in
                if let error = error {
                    Self.log.error(
                        "weread restore scroll failed: \(String(describing: error), privacy: .public)"
                    )
                    // 页面脚本还没装好时 evaluate 会报 undefined；和
                    // 「页面还不可滚动」一样重试，不能第一次失败就放弃。
                    self.retryScroll(in: webView)
                    return
                }
                if (value as? Bool) == true {
                    self.pendingScroll = nil
                    self.scrollRetries = 0
                    DispatchQueue.main.async { self.parent.onScrollApplied() }
                    return
                }
                // 图片还没加载完时页面可能量不出可滚动高度。隔一会儿再试，
                // 不要一次失败就放弃 —— 那就是「回到章首」的直接原因。
                self.retryScroll(in: webView)
            }
        }

        private func retryScroll(in webView: WKWebView) {
            if scrollRetries >= 8 {
                Self.log.debug("weread restore scroll gave up before page was scrollable")
                pendingScroll = nil
                scrollRetries = 0
                DispatchQueue.main.async { self.parent.onScrollApplied() }
                return
            }
            scrollRetries += 1
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.2) {
                guard let pending = self.pendingScroll else { return }
                self.performScroll(pending, in: webView)
            }
        }

        private func install(cookies header: String, in webView: WKWebView, completion: @escaping () -> Void) {
            let cookies = WereadCookieParser.parse(header)
            guard !cookies.isEmpty else {
                DispatchQueue.main.async(execute: completion)
                return
            }
            let store = webView.configuration.websiteDataStore.httpCookieStore
            let group = DispatchGroup()
            for cookie in cookies {
                group.enter()
                store.setCookie(cookie) { group.leave() }
            }
            group.notify(queue: .main, execute: completion)
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            markReady(in: webView)
        }

        /// 兜底：JS 拦不到的章节链接（onclick / JS 改 location、target=_blank、
        /// 多指点击等）也不要真的去请求 `partNNNN.html` —— 服务端没有这个
        /// 文件，只会把 WebView 带到 404 页。
        ///
        /// 这里不能要求 `navigationType == .linkActivated`：JS 路由式跳转在
        /// WKWebView 里的类型是 `.other`，按类型过滤就会把 404 放过去。
        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            guard let url = navigationAction.request.url else {
                decisionHandler(.allow)
                return
            }
            // 只处理主框架；章节页里的子框架导航与跳章无关。
            if let frame = navigationAction.targetFrame, !frame.isMainFrame {
                decisionHandler(.allow)
                return
            }
            let path = url.path.lowercased()
            let isChapterFile = path.hasSuffix(".html")
                || path.hasSuffix(".htm")
                || path.hasSuffix(".xhtml")
            let isWeread = url.host == "weread.qq.com"
            // 批注/想法详情页（`/web/review/...`）在静态章节页的会话里
            // 同样会落到 404，属于本批要拦的「批注蓝条」，不是章文件。
            // 放在章节判断之前：批注链接也可能带 `.html` 后缀。
            let isAnnotationPath = path.hasPrefix("/web/review")
                || path.contains("/review/detail/")
            if isWeread, isAnnotationPath {
                decisionHandler(.cancel)
                let href = url.absoluteString
                WereadService.screenDiag(
                    "已拦截批注伪链接 path=\(String(url.path.prefix(120)))"
                )
                DispatchQueue.main.async {
                    self.parent.onAnnotationLink(href, "")
                }
                return
            }
            if isWeread, isChapterFile {
                decisionHandler(.cancel)
                let href = url.absoluteString
                WereadService.screenDiag(
                    "已拦截章节伪链接 path=\(String(url.path.prefix(120)))"
                )
                DispatchQueue.main.async {
                    self.parent.onChapterLink(href, "")
                }
                return
            }
            decisionHandler(.allow)
        }

        /// 页面可交互了：恢复本地划线，并通知 SwiftUI 收起加载层。
        private func markReady(in webView: WKWebView?) {
            loaded = true
            lastHighlights = ""
            if let webView = webView {
                apply(parent.highlights, deletions: parent.deletions, in: webView)
                // 先按当前字号重排，再执行挂起的续读滚动，落点才是最终排版。
                // 这时续读位置还没恢复，用 silent 只排版，不锚定也不上报，
                // 否则会把刚恢复的滚动状态冲成章首。
                applyFontSize(parent.fontSize, in: webView, silent: true)
                applyTranslation(parent.translationVisible, in: webView)
                applyTheme(parent.isDark, in: webView)
                // 排版完成后再补执行挂起的续读滚动。
                if let pending = pendingScroll {
                    scrollRetries = 0
                    performScroll(pending, in: webView)
                }
            }
            DispatchQueue.main.async {
                self.parent.onReady()
            }
        }

        /// 应用正文字号。页面还没 ready 时先跳过，等 `markReady` 再补；
        /// 值没变化时不重复 evaluate，避免无谓的整页重排。
        func applyFontSize(
            _ size: CGFloat,
            in webView: WKWebView,
            silent: Bool = false
        ) {
            guard loaded else { return }
            let clamped = min(
                max(size, WereadFontSize.minimum),
                WereadFontSize.maximum
            )
            guard lastFontSize != clamped else { return }
            lastFontSize = clamped
            let px = Int(clamped.rounded())
            let silentArg = silent ? "true" : "false"
            webView.evaluateJavaScript(
                "window.__wrSetFont(\(px), \(silentArg));"
            ) { _, error in
                guard let error = error else { return }
                // 脚本尚未装好时下次页面更新还可以重试，不能把失败值记成已应用。
                self.lastFontSize = nil
                Self.log.error(
                    "weread apply font size failed: \(String(describing: error), privacy: .public)"
                )
            }
        }

        /// 只切页面的译文显隐 class，并回报节点数；不把译文文本带回 Swift。
        func applyTranslation(_ visible: Bool, in webView: WKWebView) {
            guard loaded else { return }
            guard lastTranslationVisible != visible else { return }
            lastTranslationVisible = visible
            let value = visible ? "true" : "false"
            webView.evaluateJavaScript(
                "window.__wrSetTranslation(\(value));"
            ) { result, error in
                if let error = error {
                    // 脚本没装好时下次更新还能重试，不能把失败值记成已应用。
                    self.lastTranslationVisible = nil
                    Self.log.error(
                        "weread apply translation failed: \(String(describing: error), privacy: .public)"
                    )
                    return
                }
                let count = (result as? NSNumber)?.intValue ?? 0
                DispatchQueue.main.async {
                    self.parent.onTranslationCount(count)
                }
            }
        }

        /// 只切 html 上的主题 class；背景、文字和划线底色都由页面 CSS 变量决定。
        func applyTheme(_ dark: Bool, in webView: WKWebView) {
            guard loaded else { return }
            guard lastDark != dark else { return }
            lastDark = dark
            let value = dark ? "true" : "false"
            webView.evaluateJavaScript(
                "document.documentElement.classList.toggle('wr-dark', \(value));"
            ) { _, error in
                guard let error = error else { return }
                // 页面切换或脚本尚未就绪时，下次更新再试。
                self.lastDark = nil
                Self.log.error(
                    "weread apply theme failed: \(String(describing: error), privacy: .public)"
                )
            }
        }

        /// 阅读背景：只改两个 CSS 变量，浏览器只重绘背景、不重排正文。
        func applyReaderBackground(_ background: WereadReaderBackground, in webView: WKWebView) {
            guard loaded else { return }
            guard lastReaderBackground != background else { return }
            lastReaderBackground = background
            let colors = background.colors
            webView.evaluateJavaScript(
                "document.documentElement.style.setProperty('--wr-bg', '\(colors.bg)');" +
                    "document.documentElement.style.setProperty('--wr-fg', '\(colors.fg)');" +
                    "document.body && (document.body.style.background = '\(colors.bg)');"
            ) { _, error in
                guard let error = error else { return }
                self.lastReaderBackground = nil
                Self.log.error(
                    "weread apply background failed: \(String(describing: error), privacy: .public)"
                )
            }
        }

        /// 字体族：只改 body 的 font-family，不改字号/行距（浏览器只重排文本）。
        func applyReaderFont(_ font: WereadReaderFont, in webView: WKWebView) {
            guard loaded else { return }
            guard lastReaderFont != font else { return }
            lastReaderFont = font
            let css = font.css.replacingOccurrences(of: "\\", with: "\\\\")
                .replacingOccurrences(of: "\"", with: "\\\"")
            webView.evaluateJavaScript(
                "document.documentElement.style.setProperty('--wr-font-family', \"\(css)\");" +
                    "document.body && (document.body.style.fontFamily = \"\(css)\");" +
                    // 服务端正文元素常带内联 font-family（甚至带 !important），光靠样式表规则会被内联盖住，
                    // 所以对 #wr-content 整棵子树的每个元素直接写 inline !important——这是最强覆盖，必胜内联。
                    // 再加 MutationObserver，服务端动态插入的节点（译文/懒加载段落）也自动套上。
                    "var fam = \"\(css)\";" +
                    "var root = document.getElementById('wr-content');" +
                    "function wrApplyFontFam(){" +
                    "  var r = document.getElementById('wr-content'); if(!r) return;" +
                    "  var nodes = [r].concat(Array.prototype.slice.call(r.querySelectorAll('*')));" +
                    "  for (var i=0;i<nodes.length;i++){ try{ nodes[i].style.setProperty('font-family', fam, 'important'); }catch(e){} }" +
                    "}" +
                    "wrApplyFontFam();" +
                    "var id='wr-font-override';var el=document.getElementById(id);" +
                    "if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}" +
                    "el.textContent='#wr-content, #wr-content * { font-family: ' + fam + ' !important; }';" +
                    "if(!window.__wrFontObs && root){ window.__wrFontObs = new MutationObserver(function(){ wrApplyFontFam(); }); window.__wrFontObs.observe(root, {childList:true, subtree:true}); }"
            ) { _, error in
                guard let error = error else { return }
                self.lastReaderFont = nil
                Self.log.error(
                    "weread apply font failed: \(String(describing: error), privacy: .public)"
                )
            }
        }

        func userContentController(
            _ userContentController: WKUserContentController,
            didReceive message: WKScriptMessage
        ) {
            guard
                let body = message.body as? [String: Any],
                let type = body["type"] as? String
            else {
                return
            }
            switch type {
            case "ready":
                // JS 解析完正文就会发 ready，比 didFinish 更早，先用它把
                // 白屏收掉；两边都调一次，markReady 本身是幂等的。
                markReady(in: message.webView)
            case "highlightStart":
                // 划线改 DOM / 重排前先让阅读器同步落一次进度；位置用
                // JS 改 DOM 前取样的值，不能等重排后再读。
                let value = (body["value"] as? NSNumber)?.doubleValue ?? 0
                let offset = (body["offset"] as? NSNumber)?.intValue ?? 0
                DispatchQueue.main.async {
                    self.parent.onHighlightStart(value, offset)
                }
            case "highlight":
                let id = (body["id"] as? String) ?? UUID().uuidString
                let text = (body["text"] as? String) ?? ""
                let note = (body["note"] as? String) ?? ""
                let rawRange = (body["range"] as? String) ?? ""
                let range = rawRange.isEmpty ? nil : rawRange
                guard !text.isEmpty else { return }
                DispatchQueue.main.async {
                    self.parent.onHighlight(
                        WereadHighlight(id: id, text: text, note: note, range: range)
                    )
                }
            case "highlightTap":
                let id = (body["id"] as? String) ?? ""
                let text = (body["text"] as? String) ?? ""
                let note = (body["note"] as? String) ?? ""
                let range = (body["range"] as? String) ?? ""
                guard !text.isEmpty else { return }
                DispatchQueue.main.async {
                    self.parent.onHighlightTap(id, text, note, range)
                }
            case "noteRequest":
                let text = (body["text"] as? String) ?? ""
                guard !text.isEmpty else { return }
                DispatchQueue.main.async {
                    self.parent.onNoteRequest(text)
                }
            case "noteApplyFailed":
                // JS 侧没拿到划线位置（页面重排/重载清掉了 pendingNoteRange）：
                // 想法正文不能被静默丢弃，交回 Swift 按整章想法暂存。
                let text = (body["text"] as? String) ?? ""
                guard !text.isEmpty else { return }
                DispatchQueue.main.async {
                    self.parent.onNoteApplyFailed(text)
                }
            case "selectionTools":
                // 只同步工具条状态，由 WebView 自己决定是否收起系统菜单；
                // 工具条隐藏或选区清空后必须放行系统菜单。
                let visible = (body["visible"] as? Bool) ?? false
                let hasSelection = (body["hasSelection"] as? Bool) ?? visible
                (message.webView as? WereadChapterWKWebView)?
                    .updateSelectionTools(visible: visible, hasSelection: hasSelection)
            case "selectionText":
                // 独立的选句上报通道，和 selectionTools 的节流/菜单逻辑分开，
                // 不改动已验收的划线工具条行为。
                let text = (body["text"] as? String) ?? ""
                guard !text.isEmpty else { return }
                DispatchQueue.main.async {
                    self.parent.onSelection(text)
                }
            case "copyText":
                // 拷贝：Swift 写系统剪贴板，不弹任何自动发布。
                let text = (body["text"] as? String) ?? ""
                guard !text.isEmpty else { return }
                DispatchQueue.main.async {
                    self.parent.onCopyText(text)
                }
            case "shareText":
                // 分享：同样只写剪贴板，Swift 侧弹「已复制 + 去主页」轻提示，
                // 由用户自己进主页/评论区粘贴，绝不自动发帖。
                let text = (body["text"] as? String) ?? ""
                guard !text.isEmpty else { return }
                DispatchQueue.main.async {
                    self.parent.onShareText(text)
                }
            case "translateSelection":
                // Flare 没有独立的选段翻译服务；官方译文用顶部菜单的译文开关。
                // 明确提示，不假装实现。
                DispatchQueue.main.async {
                    self.parent.onInfo("选中文字暂不支持单独翻译；请用菜单里的「译文」开关看全书翻译。")
                }
            case "listenSelection":
                // 真朗读：用系统 AVSpeechSynthesizer 读选中的文字。
                let text = (body["text"] as? String) ?? ""
                guard !text.isEmpty else { return }
                DispatchQueue.main.async {
                    WereadTTSPlayer.shared.speak(text)
                }
            case "scroll":
                let value = (body["value"] as? NSNumber)?.doubleValue ?? 0
                let offset = (body["offset"] as? NSNumber)?.intValue ?? 0
                DispatchQueue.main.async {
                    self.parent.onScroll(value, offset)
                }
            case "chapterLink":
                let href = (body["href"] as? String) ?? ""
                let text = (body["text"] as? String) ?? ""
                DispatchQueue.main.async {
                    self.parent.onChapterLink(href, text)
                }
            case "annotationLink":
                let href = (body["href"] as? String) ?? ""
                let text = (body["text"] as? String) ?? ""
                DispatchQueue.main.async {
                    self.parent.onAnnotationLink(href, text)
                }
            case "toggleFullscreen":
                DispatchQueue.main.async {
                    self.parent.onToggleFullscreen()
                }
            default:
                break
            }
        }

        /// 把 SwiftUI 浮层里的想法（或取消）回传给 JS。
        ///
        /// 用「值 + token」而不是闭包，和 `scrollRequest` 一样能扛住
        /// WKWebView 重建；每条结果只应用一次。
        func applyNoteReply(_ reply: WereadNoteReply?, in webView: WKWebView) {
            guard let reply = reply, reply.id != lastNoteReplyID else { return }
            lastNoteReplyID = reply.id
            let script: String
            if let text = reply.text {
                let payload = ["note": text]
                guard
                    let data = try? JSONSerialization.data(withJSONObject: payload),
                    let json = String(data: data, encoding: .utf8)
                else {
                    DispatchQueue.main.async { self.parent.onNoteReplyApplied() }
                    return
                }
                script = "window.__wrApplyNote(\(Self.javaScriptStringLiteral(json)).note);"
            } else {
                script = "window.__wrApplyNote(null);"
            }
            webView.evaluateJavaScript(script) { _, error in
                if let error = error {
                    Self.log.error(
                        "weread apply note failed: \(String(describing: error), privacy: .public)"
                    )
                }
                DispatchQueue.main.async { self.parent.onNoteReplyApplied() }
            }
        }

        func webView(
            _ webView: WKWebView,
            runJavaScriptTextInputPanelWithPrompt prompt: String,
            defaultText: String?,
            initiatedByFrame frame: WKFrameInfo,
            completionHandler: @escaping (String?) -> Void
        ) {
            let alert = UIAlertController(title: prompt, message: nil, preferredStyle: .alert)
            alert.addTextField { field in
                field.text = defaultText
                field.placeholder = "写点什么…"
            }
            alert.addAction(UIAlertAction(title: "取消", style: .cancel) { _ in
                completionHandler(nil)
            })
            alert.addAction(UIAlertAction(title: "保存", style: .default) { _ in
                completionHandler(alert.textFields?.first?.text ?? "")
            })
            // 找不到 presenter 时必须回调，否则 `window.prompt` 永远不返回，
            // 整个页面的 JS 会卡住。原生输入浮层已不走这里，这里只做兜底。
            guard let presenter = topViewController() else {
                Self.log.error("weread prompt has no presenter")
                completionHandler(nil)
                return
            }
            presenter.present(alert, animated: true) {
                alert.textFields?.first?.becomeFirstResponder()
            }
        }

        private func topViewController() -> UIViewController? {
            let scene = UIApplication.shared.connectedScenes
                .compactMap { $0 as? UIWindowScene }
                .first { $0.activationState == .foregroundActive }
            var controller = scene?.windows.first { $0.isKeyWindow }?.rootViewController
            while let presented = controller?.presentedViewController {
                controller = presented
            }
            return controller
        }
    }
}

private enum WereadCookieParser {
    static func parse(_ header: String) -> [HTTPCookie] {
        header
            .split(separator: ";")
            .compactMap { part in
                let pieces = part.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
                guard pieces.count == 2 else { return nil }
                let name = pieces[0].trimmingCharacters(in: .whitespacesAndNewlines)
                let value = pieces[1].trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty, !value.isEmpty else { return nil }
                return HTTPCookie(properties: [
                    .domain: ".weread.qq.com",
                    .path: "/",
                    .name: name,
                    .value: value,
                    .secure: "TRUE",
                ])
            }
    }
}

// MARK: - 章节 HTML

enum WereadReaderHTML {
    static func wrap(_ body: String, dark: Bool) -> String {
        let normalized = normalize(body)
        let themeClass = dark ? "wr-dark" : "wr-light"
        return """
        <!doctype html>
        <html class="\(themeClass)">
        <head>
        <meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no">
        <style>
        :root {
            color-scheme: light;
            /* 固定的前景/背景色对，由 Swift 按当前 colorScheme 切 wr-dark class。 */
            --wr-bg: #ffffff;
            --wr-fg: #1c1c1e;
            --wr-hl-bg: #ffe58a;
            /* 纯划线只有黄底；有想法的划线换更深的底色并加下划线。 */
            --wr-note-bg: #ffd45e;
            --wr-note-line: #d98a00;
            /* 正文字号只改这个变量，由浏览器重排；不缩放整页。 */
            --wr-font-size: \(Int(WereadFontSize.initial))px;
        }
        html.wr-dark {
            color-scheme: dark;
            --wr-bg: #000000;
            --wr-fg: #e5e5e7;
            --wr-hl-bg: #6b5a00;
            --wr-note-bg: #806b0c;
            --wr-note-line: #ffc45c;
        }
        html {
            font-size: var(--wr-font-size);
            max-width: 100%;
        }
        html, body {
            margin: 0;
            /* 左右留白尽量小，把屏宽让给正文；底部留出翻页栏的空间。 */
            padding: 8px 8px 48px;
            background: var(--wr-bg);
            color: var(--wr-fg);
            box-sizing: border-box;
            font-family: -apple-system, BlinkMacSystemFont, "PingFang SC", "Hiragino Sans GB", sans-serif;
            line-height: 1.85;
            -webkit-text-size-adjust: 100%;
            max-width: 100%;
            word-wrap: break-word;
            overflow-wrap: break-word;
            word-break: break-word;
            -webkit-user-select: text;
            user-select: text;
            -webkit-touch-callout: default;
        }
        /* 横向裁剪不能用 overflow-x: hidden：只要另一轴是 visible，规范就会
           把它算成 auto，html/body 于是带上纵向滚动容器语义。iOS 拖选择柄
           到屏幕底边时 WebKit 会去滚这个容器而不是页面，表现就是必须先手动
           滚一下才能继续扩选。overflow: clip 不生成滚动容器，也不会把另一轴
           提升为 auto；iOS 15/6S 的 WebKit 不支持时整条规则不生效，横向溢出
           由下面的断行、图片和表格约束从源头挡住。 */
        @supports (overflow-x: clip) {
            html, body {
                overflow-x: clip;
            }
        }
        /* 正文所有节点都放开选择。WeRead 章节 HTML 自带内联
           `-webkit-user-select:none`（有时还带 !important），只给 p/span
           列白名单盖不住更深层的 div，所以这里用 ID 选择器覆盖整棵正文树；
           内联锁由下面的 JS 在页面加载后直接 removeProperty 清掉。 */
        #wr-content,
        #wr-content * {
            -webkit-user-select: text !important;
            user-select: text !important;
            -webkit-touch-callout: default !important;
        }
        #wr-content img, #wr-content svg, #wr-content video, #wr-content button {
            -webkit-user-select: none !important;
            user-select: none !important;
            -webkit-touch-callout: none !important;
        }
        #wr-tools, #wr-tools * {
            -webkit-user-select: none !important;
            user-select: none !important;
            -webkit-touch-callout: none !important;
        }
        /* 字号放大到上限时，长英文 / URL / 代码 / 表格 / 图片都不能把正文
           撑出屏幕。正文只纵向重排；横向兜底交给 html/body 的 clip，正文自己
           不能加 overflow-x 裁剪，否则又会变成纵向滚动容器。 */
        #wr-content {
            box-sizing: border-box;
            font-size: var(--wr-font-size);
            line-height: 1.85;
            max-width: 100%;
            /* 同理不能给正文加 overflow-x: hidden：会把 #wr-content 变成
               纵向滚动容器。横向溢出一律靠断行和下面的最大宽度约束消化。 */
            overflow-wrap: break-word;
            word-break: break-word;
        }
        /* 暗色浅字的兜底：正文整棵子树继承前景色（body 的 --wr-fg），
           避免服务端内联深色字盖掉它。划线 mark.wr-hl 同样是 inherit，
           前景自动跟随主题、黄底由 --wr-hl-bg 保留，两者都不受影响。 */
        #wr-content, #wr-content * {
            color: inherit !important;
        }
        /* 官方译文随章节正文返回，节点带 class="wr-translation"。
           默认隐藏；只有翻译开关打开时才用 CSS 显示，不复制、不落本地。 */
        #wr-content .wr-translation {
            display: none !important;
        }
        html.wr-translation-on #wr-content .wr-translation {
            display: block !important;
        }
        #wr-content pre, #wr-content code {
            max-width: 100% !important;
            white-space: pre-wrap !important;
            overflow-wrap: break-word !important;
            word-break: break-word !important;
        }
        #wr-content table {
            max-width: 100% !important;
            width: 100% !important;
            table-layout: fixed;
        }
        #wr-content th, #wr-content td {
            overflow-wrap: break-word !important;
            word-break: break-word !important;
        }
        img, svg, video, canvas, iframe, embed, object {
            max-width: 100% !important;
            height: auto !important;
        }
        p { margin: 0 0 1em; }
        h1, h2, h3, h4 { line-height: 1.4; margin: 1.2em 0 0.6em; }
        mark.wr-hl {
            /* 只做行内包裹：任何块级 display / 纵向 margin 都会把正文段距
               撑开；跨段选择时也绝不把 <p> 等块节点搬进 mark。 */
            display: inline !important;
            margin: 0 !important;
            padding: 0 1px !important;
            background: var(--wr-hl-bg);
            color: inherit;
            border-radius: 2px;
            line-height: inherit;
            vertical-align: baseline;
            box-decoration-break: clone;
            -webkit-box-decoration-break: clone;
        }
        /* 两种样式必须能从 DOM 属性直接区分：
           - 简单高亮：data-hl-note 缺失或为空，只保留基础黄底；
           - 带笔记划线：data-hl-note 非空，换底色并加下划线。
           `data-note` 选择器保留作旧 DOM 的兼容兜底。 */
        mark.wr-hl:not([data-hl-note]),
        mark.wr-hl[data-hl-note=""],
        mark.wr-hl:not([data-note]),
        mark.wr-hl[data-note=""] {
            background: var(--wr-hl-bg);
            border-bottom: 0;
        }
        mark.wr-hl[data-hl-note]:not([data-hl-note=""]),
        mark.wr-hl[data-note]:not([data-note=""]) {
            background: var(--wr-note-bg);
            border-bottom: 2px solid var(--wr-note-line);
        }
        #wr-tools {
            position: fixed;
            display: none;
            z-index: 99999;
            gap: 1px;
            padding: 6px 4px;
            border-radius: 12px;
            background: rgba(44, 44, 46, 0.96);
            box-shadow: 0 4px 16px rgba(0, 0, 0, 0.3);
            max-width: calc(100vw - 16px);
        }
        /* App 同款 6 按钮：图标在上、文字在下，等宽；深色底跟随主题。 */
        #wr-tools button {
            border: 0;
            border-radius: 8px;
            padding: 5px 3px;
            min-width: 44px;
            font: 11px -apple-system, BlinkMacSystemFont, "PingFang SC", sans-serif;
            color: #fff;
            background: transparent;
            display: flex;
            flex-direction: column;
            align-items: center;
            gap: 4px;
        }
        #wr-tools button svg { width: 17px; height: 17px; stroke: #fff; fill: none; stroke-width: 1.6; }
        #wr-tools button:active { background: rgba(255, 255, 255, 0.16); }
        </style>
        </head>
        <body>
        <div id="wr-content">\(normalized)</div>
        <div id="wr-tools">
            <button id="wr-copy" type="button" aria-label="复制">
                <svg viewBox="0 0 24 24"><rect x="8" y="8" width="12" height="12" rx="2"/><path d="M16 8V6a2 2 0 0 0-2-2H6a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h2"/></svg>
                <span>复制</span>
            </button>
            <button id="wr-hl" type="button" aria-label="划线">
                <svg viewBox="0 0 24 24"><path d="M4 20h16M6 16l9-9 3 3-9 9H6z"/></svg>
                <span>划线</span>
            </button>
            <button id="wr-note" type="button" aria-label="写想法">
                <svg viewBox="0 0 24 24"><path d="M12 3a6 6 0 0 0-3.5 10.9V17h7v-3.1A6 6 0 0 0 12 3zM9 20h6"/></svg>
                <span>写想法</span>
            </button>
            <button id="wr-share" type="button" aria-label="分享书摘">
                <svg viewBox="0 0 24 24"><path d="M12 16V4M8 8l4-4 4 4M5 14v5a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-5"/></svg>
                <span>分享书摘</span>
            </button>
            <button id="wr-translate" type="button" aria-label="翻译">
                <svg viewBox="0 0 24 24"><path d="M4 5h9M8 3v2c0 4-2 7-5 9M6 9c1 3 3 5 6 6M14 20l4-9 4 9M15.5 17h5"/></svg>
                <span>翻译</span>
            </button>
            <button id="wr-listen" type="button" aria-label="听当前">
                <svg viewBox="0 0 24 24"><path d="M4 9v6h4l5 4V5L8 9H4zM17 9a4 4 0 0 1 0 6"/></svg>
                <span>听当前</span>
            </button>
        </div>
        <script>
        (function () {
            var tools = document.getElementById('wr-tools');
            var savedRange = null;
            var lastSelectionMenuPost = 0;
            var toolsShown = false;
            var toolsFollowFrame = 0;
            // 划线/恢复划线会改正文 DOM 并触发重排，浏览器会补发 scroll。
            // 这种 scroll 可能是「撑空隙」后的伪位置（甚至回到章首），不能
            // 直接当阅读位置上报。必须等用户下一次真实拖动手势产生滚动后
            // 才恢复信任；单纯点一下（没有 scroll）不解除，避免 touchend
            // 把重排后的伪位置补报上去。
            var scrollReportsSuppressed = false;
            var userGestureSinceSuppress = false;
            var suppressTouchStartY = null;
            function suppressScrollReports() {
                scrollReportsSuppressed = true;
                userGestureSinceSuppress = false;
                suppressTouchStartY = null;
            }
            function resumeScrollReports() {
                scrollReportsSuppressed = false;
                userGestureSinceSuppress = false;
                suppressTouchStartY = null;
            }
            // 只上报两种状态：工具条显示/隐藏，以及工具条是否还持有正文选区。
            // Swift 只在「两者都为真且焦点不在输入框」时收起系统编辑菜单。
            function reportTools(visible, hasSelection) {
                try {
                    window.webkit.messageHandlers.weread.postMessage({
                        type: 'selectionTools',
                        visible: !!visible,
                        hasSelection: !!hasSelection
                    });
                } catch (e) {}
            }

            // 「主页」发帖面板只预填最近选句。独立节流 + 去重，避免拖选择
            // 手柄时反复过桥；2000 字上限防止整章选中时把大字符串带进内存。
            var lastSelectionTextPost = 0;
            var lastReportedSelectionText = '';
            function reportSelectionText(text) {
                var value = String(text || '').trim();
                if (!value || value === lastReportedSelectionText) return;
                var now = Date.now();
                if (now - lastSelectionTextPost < 300) return;
                lastSelectionTextPost = now;
                lastReportedSelectionText = value;
                try {
                    window.webkit.messageHandlers.weread.postMessage({
                        type: 'selectionText',
                        text: value.slice(0, 2000)
                    });
                } catch (e) {}
            }

            // epub/azw3 的章内链接是 `part0012.html#chapter_3` 这种相对地址。
            // 页面是 loadHTMLString 生成的，基址是站点根，直接放行会请求
            // 一个不存在的 partNNNN.html（404）。这里拦下来交给 Swift 按目录跳章。
            //
            // 蓝色可点文字不一定写成 `<a href>`：打包后的页面里还有
            // `data-href` / `data-url` / `onclick="location='part0003.html'"`。
            // 只认 `<a href>` 会漏拦，所以两类都抽。
            var CHAPTER_ATTRS = [
                'href', 'data-href', 'data-url', 'data-src',
                'data-target', 'data-link', 'data-chapter', 'data-chapter-url'
            ];

            function chapterHrefFrom(raw) {
                if (!raw) return '';
                var value = String(raw).trim();
                if (!value) return '';
                var lower = value.toLowerCase();
                if (lower.charAt(0) === '#') return '';
                if (lower.indexOf('javascript:') === 0) return '';
                if (lower.indexOf('mailto:') === 0 || lower.indexOf('tel:') === 0) return '';
                if (lower.indexOf('data:') === 0) return '';
                // 外链、协议相对地址放行；微读本站的绝对地址还原成相对路径。
                if (lower.indexOf('//') === 0) return '';
                if (lower.indexOf('http://') === 0 || lower.indexOf('https://') === 0) {
                    if (lower.indexOf('https://weread.qq.com/') !== 0
                        && lower.indexOf('http://weread.qq.com/') !== 0) return '';
                    value = value.replace(/^https?:\\/\\/weread\\.qq\\.com/i, '');
                    if (value.charAt(0) !== '/') return '';
                    value = value.slice(1);
                    lower = value.toLowerCase();
                }
                // 站点绝对路径（/web/...）不拦，那是微读自己的页面。
                if (value.charAt(0) === '/') return '';
                var file = lower.split('#')[0].split('?')[0];
                if (!file) return '';
                return /\\.(html?|xhtml)$/.test(file) ? value : '';
            }

            // 从 onclick / javascript: 里抠章文件名，例如
            // `javascript:location='part0003.html#c1'`。
            function chapterFileIn(text) {
                if (!text) return '';
                var pattern = /(?:\\.{0,2}\\/)?[A-Za-z0-9_\\-.\\/%]+\\.(?:html?|xhtml)(?:\\?[^'"\\s)]*)?(?:#[^'"\\s)]*)?/ig;
                var match;
                while ((match = pattern.exec(String(text))) !== null) {
                    var candidate = chapterHrefFrom(match[0]);
                    if (candidate) return candidate;
                }
                return '';
            }

            function chapterHref(node) {
                if (!node || node.nodeType !== 1) return '';
                for (var i = 0; i < CHAPTER_ATTRS.length; i++) {
                    var candidate = chapterHrefFrom(node.getAttribute(CHAPTER_ATTRS[i]));
                    if (candidate) return candidate;
                }
                return chapterFileIn(
                    node.getAttribute('onclick') || node.getAttribute('href') || ''
                );
            }

            function chapterLinkTarget(start) {
                var node = start;
                var depth = 0;
                while (node && node !== document && depth < 8) {
                    if (node.nodeType === 1) {
                        var href = chapterHref(node);
                        if (href) return { node: node, href: href };
                    }
                    node = node.parentElement;
                    depth += 1;
                }
                return null;
            }

            // 正文里的「批注蓝条」不止 <a href>：服务端章节 HTML 还会用
            // data-review-id / data-note-id / .wr_highlight_char 标出想法
            // 或高亮，官方阅读器的点按逻辑会跳到 `/web/review/...`。
            // 静态章节页没有那套路由，点了就 404；这里统一拦下来交给 Swift
            // 打开笔记面板。脚注（data-wr-footernote）是原地气泡，不拦。
            var NOTE_ATTRS = [
                'data-review-id', 'data-reviewid',
                'data-note-id', 'data-noteid',
                'data-bookmark-id', 'data-bookmarkid'
            ];

            function annotationHint(value) {
                if (!value) return '';
                var lower = String(value).toLowerCase();
                if (lower.indexOf('/web/review') >= 0) return 'review';
                if (lower.indexOf('reviewid') >= 0) return 'review';
                if (lower.indexOf('gotoreview') >= 0) return 'review';
                if (lower.indexOf('bookmarkid') >= 0) return 'bookmark';
                if (lower.indexOf('shownote') >= 0) return 'note';
                if (lower.indexOf('weread://') === 0
                    && lower.indexOf('note') >= 0) return 'note';
                return '';
            }

            function annotationHref(node) {
                if (!node || node.nodeType !== 1) return '';
                var attrs = ['href', 'data-href', 'data-url', 'data-link'];
                for (var i = 0; i < attrs.length; i++) {
                    var raw = node.getAttribute(attrs[i]);
                    if (!raw) continue;
                    var value = String(raw).trim();
                    if (!value) continue;
                    var lower = value.toLowerCase();
                    // 章内脚注锚点交给浏览器原地滚，不算批注链接。
                    if (lower.charAt(0) === '#') continue;
                    if (lower.indexOf('javascript:') === 0) {
                        if (annotationHint(value)) return value.slice(0, 200);
                        continue;
                    }
                    return value.slice(0, 200);
                }
                return '';
            }

            function annotationMark(node) {
                if (!node || node.nodeType !== 1) return '';
                if (annotationHint(node.getAttribute('onclick'))) return 'onclick';
                for (var i = 0; i < NOTE_ATTRS.length; i++) {
                    var raw = node.getAttribute(NOTE_ATTRS[i]);
                    if (raw && String(raw).trim()) return NOTE_ATTRS[i];
                }
                var cls = String(node.getAttribute('class') || '');
                if (/(^|\\s)(wr_highlight\\w*|reader_note|reader_review)(\\s|$)/i.test(cls)) {
                    return 'class';
                }
                if (node.tagName && node.tagName.toLowerCase() === 'mark'
                    && /(^|\\s)wr-hl(\\s|$)/i.test(cls)
                    && String(node.getAttribute('data-note') || '').trim()) {
                    return 'mark';
                }
                if (annotationHint(node.getAttribute('href'))) return 'href';
                return '';
            }

            function annotationLinkTarget(start) {
                var node = start;
                var depth = 0;
                while (node && node !== document && depth < 8) {
                    if (node.nodeType === 1) {
                        if (annotationMark(node)) {
                            var href = annotationHref(node);
                            var text = '';
                            try {
                                text = node.innerText || node.textContent || '';
                            } catch (e) { text = ''; }
                            if (!text) {
                                text = node.getAttribute('title')
                                    || node.getAttribute('aria-label')
                                    || '';
                            }
                            return {
                                node: node,
                                href: href,
                                text: String(text).replace(/\\s+/g, ' ').trim().slice(0, 80)
                            };
                        }
                    }
                    node = node.parentElement;
                    depth += 1;
                }
                return null;
            }

            document.addEventListener('click', function (event) {
                // 划线优先：点已有黄底划线要弹操作（删除/改想法），不能再
                // 被当成「点正文空白」触发全屏，也不能当成链接换章。
                // App 注入的 mark 带 class=wr-hl；服务端自带的划线是
                // wr_highlight*/reader_note/reader_review，一并识别。
                var hlMark = null;
                try { hlMark = event.target.closest('mark.wr-hl, .wr_highlight_char'); } catch (e) {}
                if (!hlMark) {
                    try { hlMark = event.target.closest('[class*="wr_highlight"], [class*="reader_note"], [class*="reader_review"]'); } catch (e) {}
                }
                if (hlMark) {
                    event.preventDefault();
                    event.stopImmediatePropagation();
                    var sel = '';
                    try { sel = String(window.getSelection() || '').trim(); } catch (e) {}
                    // 用户正在重新选文字时不要抢点击；只有空选区才算「点划线」。
                    if (!sel) {
                        window.webkit.messageHandlers.weread.postMessage({
                            type: 'highlightTap',
                            // 一条划线可能被拆成多段行内 mark；点任意一段都
                            // 报整条划线的逻辑 id，避免 Swift 侧按段 id 对不上。
                            id: hlMark.getAttribute('data-hl-id') || hlMark.id || '',
                            text: String(hlMark.getAttribute('data-hl-text') || hlMark.textContent || '').trim(),
                            note: String(hlMark.getAttribute('data-hl-note') || ''),
                            range: String(hlMark.getAttribute('data-hl-range') || '')
                        });
                        return;
                    }
                }
                // 批注优先：蓝条可能同时带 `partNNNN.html` 和批注标记，
                // 这种情况要进笔记面板，不能当成目录链接去换章。
                var noteHit = annotationLinkTarget(event.target);
                if (noteHit) {
                    event.preventDefault();
                    event.stopImmediatePropagation();
                    window.webkit.messageHandlers.weread.postMessage({
                        type: 'annotationLink',
                        href: noteHit.href,
                        text: noteHit.text
                    });
                    return;
                }
                var hit = chapterLinkTarget(event.target);
                // 点正文空白处切换沉浸阅读（隐藏/显示上下栏）。只在没有选中
                // 文字、不是链接/批注、不在浮动工具条上时触发，避免干扰划线。
                if (!hit && !noteHit) {
                    var sel = '';
                    try { sel = String(window.getSelection() || '').trim(); } catch (e) { sel = ''; }
                    var onTools = false;
                    try { onTools = !!event.target.closest('#wr-tools'); } catch (e) { onTools = false; }
                    if (!sel && !onTools && event.target.closest && event.target.closest('#wr-content')) {
                        window.webkit.messageHandlers.weread.postMessage({ type: 'toggleFullscreen' });
                    }
                }
                if (!hit) return;
                // 用 stopImmediatePropagation：stopPropagation 不拦同一元素上
                // 其它 listener，微读页面自己绑的跳转仍可能把 404 放出去。
                event.preventDefault();
                event.stopImmediatePropagation();
                var href = hit.href;
                // 同一篇里的脚注锚点（`part0012.html#note3` 但 note3 就在
                // 本文档里）直接滚过去，不要当成换章。
                var hashAt = href.indexOf('#');
                if (hashAt >= 0) {
                    var id = href.slice(hashAt + 1);
                    try { id = decodeURIComponent(id); } catch (e) {}
                    var target = null;
                    try {
                        target = document.getElementById(id)
                            || document.getElementsByName(id)[0];
                    } catch (e) { target = null; }
                    if (target && target.scrollIntoView) {
                        target.scrollIntoView();
                        return;
                    }
                }
                var text = '';
                try {
                    text = hit.node.innerText || hit.node.textContent || '';
                } catch (e) { text = ''; }
                if (!text) {
                    text = hit.node.getAttribute('title')
                        || hit.node.getAttribute('aria-label')
                        || '';
                }
                window.webkit.messageHandlers.weread.postMessage({
                    type: 'chapterLink',
                    href: href,
                    text: String(text).trim()
                });
            }, true);

            // 章节 HTML 会在元素上内联写 user-select:none / touch-callout:none，
            // 且可能带 !important。样式表里的 !important 压不过内联 !important，
            // 所以加载后直接把正文树上的这些内联属性删掉。
            //
            // 同时清掉服务端正文元素上写死的内联 color / background-color：
            // 暗色下这些内联深色字会盖掉 wrap 的 --wr-fg（浅字），变成黑字黑底
            // 看不见（只有黄底划线那几行能读）。这是独立于 B10「整页空白」的
            // 另一条渲染路径。划线 mark.wr-hl 的黄底是用户可读的关键，必须保留：
            // 高亮节点只清 color（让它继承），绝不清它的 background-color。
            function stripSelectionLocks(root) {
                if (!root) return;
                var nodes = [root];
                var descendants = root.querySelectorAll('*');
                for (var i = 0; i < descendants.length; i++) {
                    nodes.push(descendants[i]);
                }
                for (var j = 0; j < nodes.length; j++) {
                    var el = nodes[j];
                    try {
                        el.removeAttribute('unselectable');
                        if (!el.style) continue;
                        el.style.removeProperty('-webkit-user-select');
                        el.style.removeProperty('user-select');
                        el.style.removeProperty('-webkit-touch-callout');
                        // 划线节点保留黄底，只让前景继承主题色。要同时认两类：
                        // ① App 注入的 <mark class="wr-hl" data-note>；
                        // ② 服务端自带的 class=wr_highlight*/reader_note/reader_review
                        //    （和 annotationKind 的识别口径一致），别把它们的黄底清掉。
                        var cls = String(el.getAttribute('class') || '');
                        var isHighlight =
                            (el.tagName === 'MARK' && el.classList.contains('wr-hl'))
                            || /(^|\\s)(wr_highlight\\w*|reader_note|reader_review)(\\s|$)/i.test(cls)
                            || el.getAttribute('data-note') !== null
                            || el.getAttribute('data-note-id') !== null;
                        el.style.removeProperty('color');
                        if (!isHighlight) {
                            el.style.removeProperty('background-color');
                            el.style.removeProperty('background');
                        }
                    } catch (e) {}
                }
            }
            stripSelectionLocks(document.getElementById('wr-content'));
            window.addEventListener('load', function () {
                stripSelectionLocks(document.getElementById('wr-content'));
            });

            function hideTools() {
                tools.style.display = 'none';
                if (toolsShown) {
                    toolsShown = false;
                    reportTools(false, false);
                }
            }

            function selectedText() {
                var selection = window.getSelection();
                if (!selection || selection.rangeCount === 0 || selection.isCollapsed) return null;
                var text = String(selection.toString() || '').trim();
                if (!text) return null;
                return { selection: selection, range: selection.getRangeAt(0), text: text };
            }

            // 把工具条贴到 Range 当前的屏幕位置。滚动时每帧只量一次矩形，
            // 不遍历文本、不改正文 DOM，老设备也只是一次布局读取。
            function placeTools(range) {
                if (!range) return false;
                var rect;
                try {
                    rect = range.getBoundingClientRect();
                } catch (e) {
                    return false;
                }
                if (!rect || (rect.width === 0 && rect.height === 0)) return false;
                // 先显示（隐藏可见性）量出工具栏真实宽高，再按实际尺寸定位：
                // 不再按旧的「4 按钮宽 124px」写死，否则 6 按钮在 6S 窄屏会偏右、
                // 后两个（翻译/听当前）被挤出屏幕，且错位盖住选区手柄。
                tools.style.display = 'flex';
                tools.style.visibility = 'hidden';
                var tw = tools.offsetWidth || 0;
                var th = tools.offsetHeight || 0;
                if (tw <= 0) tw = 300;
                if (th <= 0) th = 44;
                // 水平：以选区中心居中，按真实宽度左右夹取，绝不出屏。
                var left = rect.left + rect.width / 2 - tw / 2;
                left = Math.max(8, Math.min(left, window.innerWidth - tw - 8));
                // 垂直：优先选区上方留 8px（不遮字）；上方不够放下方；仍放不下夹取。
                var top = rect.top - th - 8;
                if (top < 8) top = rect.bottom + 8;
                if (top + th > window.innerHeight - 8) {
                    top = Math.max(8, window.innerHeight - th - 8);
                }
                tools.style.top = top + 'px';
                tools.style.left = left + 'px';
                tools.style.visibility = 'visible';
                toolsShown = true;
                return true;
            }

            // 滚动时让固定工具条跟着选中文字走；选区本身是 DOM Range，
            // 高亮由 WebKit 随正文一起滚，这里只补工具条的位置。
            function followToolsOnScroll() {
                if (!savedRange || !toolsShown || toolsFollowFrame) return;
                toolsFollowFrame = window.requestAnimationFrame(function () {
                    toolsFollowFrame = 0;
                    if (!savedRange || !toolsShown) return;
                    if (!placeTools(savedRange)) hideTools();
                });
            }

            // 微读服务端的 range 是章内文本偏移，必须在 surroundContents 之前算：
            // 包上 mark 之后文本节点会被拆开，再算就不准了。这里用 DOM 文本长度
            // 近似官方渲染口径，落点可能需要真机校准。
            function textOffset(root, container, offset) {
                if (!root) return 0;
                if (container !== root && !root.contains(container)) return 0;
                var probe = document.createRange();
                probe.setStart(root, 0);
                probe.setEnd(container, offset);
                return String(probe.toString() || '').length;
            }

            document.addEventListener('selectionchange', function () {
                setTimeout(function () {
                    var current = selectedText();
                    if (!current) {
                        // 点工具条时系统会先收起选区，但 click 可能晚一拍才到；
                        // 只要 savedRange 还在就保留工具条，避免第一下点击落空。
                        if (!savedRange) {
                            // 选区和暂存 Range 都清空：工具条收起，停止拦截系统菜单。
                            hideTools();
                        } else if (toolsShown) {
                            // 工具条仍持有暂存 Range，选区按未清空处理。
                            reportTools(true, true);
                        }
                        return;
                    }
                    if (!placeTools(current.range)) { hideTools(); return; }
                    savedRange = current.range.cloneRange();
                    // 只更新「主页」面板的预填缓存，不影响工具条/系统菜单。
                    reportSelectionText(current.text);
                    // 工具条已经显示。iOS 15 的编辑菜单偶尔由 WKContentView
                    // 直接询问，canPerformAction 兜不住；通知 Swift 再收一次，
                    // 避免菜单压住按钮。节流，拖选择手柄时不刷消息。
                    var now = Date.now();
                    if (now - lastSelectionMenuPost > 250) {
                        lastSelectionMenuPost = now;
                        reportTools(true, true);
                    }
                }, 120);
            });

            // —— 划线注入：只包文本节点，绝不把 <p>/<div> 等块节点搬进
            // <mark>。surroundContents 只要范围跨到一个非文本节点就会抛错，
            // 旧代码回退 extractContents() 后把整段块结构塞进行内 mark，
            // 浏览器用匿名块排版，段距被撑开；再划一次继续嵌套，空隙叠加。
            // 这里按章内文本偏移切成单文本节点片段，逐段用行内 mark 包。
            function textNodeSegments(root, start, end) {
                var segments = [];
                if (!root || end <= start) return segments;
                var cursor = 0;
                var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
                var node = null;
                while ((node = walker.nextNode())) {
                    var value = node.nodeValue || '';
                    var nodeStart = cursor;
                    var nodeEnd = nodeStart + value.length;
                    cursor = nodeEnd;
                    if (!value.length) continue;
                    // 已经在本 App 的 mark 里就不再包：多次划线/恢复时选区
                    // 可能部分重叠，跳过已覆盖部分才能避免 mark 嵌套。
                    if (node.parentElement
                        && node.parentElement.closest('mark.wr-hl')) continue;
                    var from = start > nodeStart ? start : nodeStart;
                    var to = end < nodeEnd ? end : nodeEnd;
                    if (to <= from) continue;
                    // 纯空白片段（常见于 <p> 之间的格式化缩进）不包 mark：
                    // 行内 mark 带 padding 后不再算「可忽略空白」，可能凭空
                    // 多出一个行盒，反而制造新的段间距。
                    var slice = value.slice(from - nodeStart, to - nodeStart);
                    if (!/\\S/.test(slice)) continue;
                    segments.push({
                        node: node,
                        start: from - nodeStart,
                        end: to - nodeStart
                    });
                }
                return segments;
            }

            function highlightSpan(root, mark) {
                try {
                    var range = document.createRange();
                    range.selectNodeContents(mark);
                    var start = textOffset(root, range.startContainer, range.startOffset);
                    var end = textOffset(root, range.endContainer, range.endOffset);
                    if (end < start) {
                        var swap = start;
                        start = end;
                        end = swap;
                    }
                    return { start: start, end: end };
                } catch (e) {
                    return null;
                }
            }

            // 选区里已经存在的划线区间。再次点「划线」时用它判断幂等，
            // 避免同一段文字生成嵌套 mark / 重复上传。
            function coveredHighlightSpans(root, start, end) {
                var spans = [];
                var marks = root ? root.querySelectorAll('mark.wr-hl') : [];
                for (var i = 0; i < marks.length; i++) {
                    var span = highlightSpan(root, marks[i]);
                    if (!span || span.end <= start || span.start >= end) continue;
                    spans.push(span);
                }
                spans.sort(function (a, b) { return a.start - b.start; });
                return spans;
            }

            // 选区减去已经划过的区间，只给新文字包 mark，避免嵌套。
            function uncoveredRanges(start, end, spans) {
                var ranges = [];
                var cursor = start;
                for (var i = 0; i < spans.length; i++) {
                    var span = spans[i];
                    if (span.end <= cursor) continue;
                    if (span.start >= end) break;
                    if (span.start > cursor) {
                        ranges.push({
                            start: cursor,
                            end: span.start < end ? span.start : end
                        });
                    }
                    if (span.end > cursor) cursor = span.end;
                    if (cursor >= end) break;
                }
                if (cursor < end) ranges.push({ start: cursor, end: end });
                var open = [];
                for (var j = 0; j < ranges.length; j++) {
                    if (ranges[j].end > ranges[j].start) open.push(ranges[j]);
                }
                return open;
            }

            function makeHighlightMark(groupId, index, text, note, rangeText) {
                var mark = document.createElement('mark');
                mark.className = 'wr-hl';
                mark.id = index === 0 ? groupId : (groupId + '-' + index);
                mark.setAttribute('data-hl-id', groupId);
                mark.setAttribute('data-note', note || '');
                if (note) mark.title = note;
                // 点划线删除/改想法时要取回整条划线的完整数据：每一段都带
                // 同一份，点到任意一段都能对回同一条云端条目。
                mark.setAttribute('data-hl-text', text);
                mark.setAttribute('data-hl-note', note || '');
                mark.setAttribute('data-hl-range', rangeText);
                return mark;
            }

            // 每个片段都在单个文本节点内，surroundContents 不需要处理块节点；
            // 失败也不能回退 extractContents，否则又会把块结构塞进行内 mark。
            function wrapTextSegments(segments, groupId, text, note, rangeText, indexOffset) {
                var created = [];
                var base = indexOffset || 0;
                for (var i = 0; i < segments.length; i++) {
                    var segment = segments[i];
                    try {
                        var range = document.createRange();
                        range.setStart(segment.node, segment.start);
                        range.setEnd(segment.node, segment.end);
                        var mark = makeHighlightMark(
                            groupId,
                            base + created.length,
                            text,
                            note,
                            rangeText
                        );
                        range.surroundContents(mark);
                        created.push(mark);
                    } catch (e) {
                        // 文本节点在包裹过程中被替换：跳过这一段，绝不搬块节点。
                    }
                }
                return created;
            }

            function clearSelectionAndTools() {
                var selection = window.getSelection();
                if (selection) selection.removeAllRanges();
                hideTools();
                savedRange = null;
            }

            function wrapSelection(note, rangeOverride) {
                var current = rangeOverride ? null : selectedText();
                var range = rangeOverride || (current ? current.range : savedRange);
                if (!range) return;
                var text = String(range.toString() || '').trim();
                if (!text) return;

                var root = document.getElementById('wr-content');
                if (!root) return;
                var start = textOffset(root, range.startContainer, range.startOffset);
                var end = textOffset(root, range.endContainer, range.endOffset);
                if (end < start) {
                    var swap = start;
                    start = end;
                    end = swap;
                }
                if (end <= start) {
                    clearSelectionAndTools();
                    return;
                }

                // 同一段文字再点一次「划线」：已有 mark 完全覆盖就什么都不做，
                // 不重复注入、不重复上传；部分覆盖只包没划过的文字，绝不嵌套。
                var covered = coveredHighlightSpans(root, start, end);
                var open = uncoveredRanges(start, end, covered);
                if (!open.length) {
                    // 已经划过的文字再点「想法」：把想法挂到已有划线上，
                    // 不重新包 mark、不新增云端划线；只在整段被同一条划线
                    // 覆盖时才这么做，避免把想法挂错位置。
                    if (note) {
                        var existing = null;
                        var allMarks = root.querySelectorAll('mark.wr-hl');
                        for (var e = 0; e < allMarks.length; e++) {
                            var span = highlightSpan(root, allMarks[e]);
                            if (!span || span.start > start || span.end < end) continue;
                            existing = allMarks[e];
                            break;
                        }
                        if (existing) {
                            var groupId = existing.getAttribute('data-hl-id') || existing.id || '';
                            var groupText = existing.getAttribute('data-hl-text') || text;
                            var groupRange = existing.getAttribute('data-hl-range') || '';
                            for (var n = 0; n < allMarks.length; n++) {
                                if (highlightGroupKey(allMarks[n]) !== groupId) continue;
                                allMarks[n].setAttribute('data-note', note);
                                allMarks[n].setAttribute('data-hl-note', note);
                                allMarks[n].title = note;
                            }
                            window.webkit.messageHandlers.weread.postMessage({
                                type: 'highlight',
                                id: groupId,
                                text: groupText,
                                note: note || '',
                                range: groupRange
                            });
                        }
                    }
                    clearSelectionAndTools();
                    return;
                }

                var groupId = 'h' + Date.now();
                var rangeText = start + '-' + end;
                var created = [];
                // 接下来要改正文 DOM 并重排；先把划线前的位置随消息交给
                // Swift 同步落盘，再抑制这段时间的伪 scroll。位置在改 DOM
                // 前取样，即使随后的重排异常或立即退出也能保住进度。
                suppressScrollReports();
                var maxScroll = document.documentElement.scrollHeight - window.innerHeight;
                var scrollValue = maxScroll > 0
                    ? Math.min(Math.max(window.scrollY / maxScroll, 0), 1)
                    : 0;
                window.webkit.messageHandlers.weread.postMessage({
                    type: 'highlightStart',
                    value: scrollValue,
                    offset: currentOffset()
                });
                for (var i = 0; i < open.length; i++) {
                    var part = wrapTextSegments(
                        textNodeSegments(root, open[i].start, open[i].end),
                        groupId,
                        text,
                        note || '',
                        rangeText,
                        created.length
                    );
                    for (var j = 0; j < part.length; j++) created.push(part[j]);
                }
                if (!created.length) {
                    clearSelectionAndTools();
                    return;
                }

                window.webkit.messageHandlers.weread.postMessage({
                    type: 'highlight',
                    id: groupId,
                    text: text,
                    note: note || '',
                    range: rangeText
                });
                clearSelectionAndTools();
            }

            function keepSelection(event) {
                event.stopPropagation();
            }
            // 不能 preventDefault：touchend 被拦后 iOS 不会再合成 click，
            // 划线和想法按钮就成了「看得见但点不动」。
            ['touchstart', 'pointerdown', 'mousedown'].forEach(function (name) {
                document.getElementById('wr-hl').addEventListener(name, keepSelection, { passive: true });
                document.getElementById('wr-note').addEventListener(name, keepSelection, { passive: true });
                document.getElementById('wr-copy').addEventListener(name, keepSelection, { passive: true });
                document.getElementById('wr-share').addEventListener(name, keepSelection, { passive: true });
            });
            // 只在「真的点了空白/正文且选区已空」时收起工具条并清掉暂存
            // Range。不能用 touchstart/mousedown：滚动也是从 touchstart
            // 开始，一滚就清 savedRange 会让选中态和正文脱节。
            document.addEventListener('click', function (event) {
                if (event.target && tools.contains(event.target)) return;
                var selection = window.getSelection();
                if (selection && selection.rangeCount && !selection.isCollapsed) return;
                savedRange = null;
                hideTools();
            }, true);

            document.getElementById('wr-hl').addEventListener('click', function (event) {
                event.preventDefault();
                wrapSelection('');
            });

            // 「想法」不再调用 window.prompt：WKWebView 的 prompt 依赖
            // WKUIDelegate 的 UIKit 弹窗回调，presenter 找不到时 JS 会一直挂起，
            // 表现就是「点了没反应」。这里把选区和文字留在 JS，交给 Swift
            // 原生浮层输入，结果通过 __wrApplyNote 回传。
            var pendingNoteRange = null;

            document.getElementById('wr-note').addEventListener('click', function (event) {
                event.preventDefault();
                if (pendingNoteRange) return;
                var current = selectedText();
                var range = current ? current.range.cloneRange() : savedRange;
                if (!range) return;
                var text = String(range.toString() || '').trim();
                if (!text) return;
                pendingNoteRange = range;
                // 想法浮层马上覆盖阅读页：收起工具条并停止拦截系统菜单，
                // 让 TextEditor 的拷贝/粘贴菜单保持可用。
                savedRange = null;
                hideTools();
                window.webkit.messageHandlers.weread.postMessage({
                    type: 'noteRequest',
                    text: text
                });
            });

            // 「拷贝」「分享」：都只把选中文本交给 Swift 写系统剪贴板，
            // 绝不自动发帖。分享额外让 Swift 弹「去主页」提示，由用户自己粘贴。
            function copySelectionToClipboard(kind) {
                var current = selectedText();
                var range = current ? current.range.cloneRange() : savedRange;
                if (!range) return;
                var text = String(range.toString() || '').trim();
                if (!text) return;
                savedRange = null;
                hideTools();
                window.webkit.messageHandlers.weread.postMessage({
                    type: kind,
                    text: text
                });
            }
            document.getElementById('wr-copy').addEventListener('click', function (event) {
                event.preventDefault();
                copySelectionToClipboard('copyText');
            });
            document.getElementById('wr-share').addEventListener('click', function (event) {
                event.preventDefault();
                copySelectionToClipboard('shareText');
            });
            // 翻译 / 听当前：Flare 没有独立的选段翻译与朗读服务，发给 Swift
            // 给明确提示（不假装实现、不跳外部）。选中文本一并带过去备用。
            function postSelectionAction(kind) {
                var current = selectedText();
                var range = current ? current.range.cloneRange() : savedRange;
                var text = range ? String(range.toString() || '').trim() : '';
                savedRange = null;
                hideTools();
                window.webkit.messageHandlers.weread.postMessage({ type: kind, text: text });
            }
            document.getElementById('wr-translate').addEventListener('click', function (event) {
                event.preventDefault();
                postSelectionAction('translateSelection');
            });
            document.getElementById('wr-listen').addEventListener('click', function (event) {
                event.preventDefault();
                postSelectionAction('listenSelection');
            });

            window.__wrApplyNote = function (note) {
                var range = pendingNoteRange;
                pendingNoteRange = null;
                if (!range) {
                    // 位置被页面重排/重载清掉了：不能再静默丢掉想法正文。
                    // 交回 Swift 按「整章想法」暂存，保证内容不丢、能自动重传。
                    var value = (note === null || note === undefined)
                        ? ''
                        : String(note);
                    if (value.trim() !== '') {
                        try {
                            window.webkit.messageHandlers.weread.postMessage({
                                type: 'noteApplyFailed',
                                text: value
                            });
                        } catch (e) {}
                    }
                    return;
                }
                if (note === null || note === undefined || String(note).trim() === '') {
                    var selection = window.getSelection();
                    if (selection) selection.removeAllRanges();
                    savedRange = null;
                    hideTools();
                    return;
                }
                wrapSelection(String(note), range);
            };

            function highlightGroupKey(mark) {
                return mark.getAttribute('data-hl-id') || mark.id || '';
            }

            function parseHighlightRange(value) {
                var match = /^\\s*(\\d+)\\s*-\\s*(\\d+)\\s*$/.exec(String(value || ''));
                if (!match) return null;
                var start = parseInt(match[1], 10);
                var end = parseInt(match[2], 10);
                if (!(end > start)) return null;
                return { start: start, end: end };
            }

            function normalizedSlice(value) {
                return String(value || '').replace(/\\s+/g, '');
            }

            window.__wrRestore = function (list, deleted) {
                list = list || [];
                deleted = deleted || [];
                var root = document.getElementById('wr-content');
                if (!root) return;
                // 恢复/拆除划线同样会重排；这段时间的 scroll 是副作用，
                // 不能覆盖用户真实阅读位置。
                suppressScrollReports();
                function markTextOf(mark) {
                    return String(
                        mark.getAttribute('data-hl-text') || mark.textContent || ''
                    );
                }

                // 想法/笔记挂在已经存在的划线上时，只更新整组的 note 属性，
                // 不重新包 mark：同一 id 的 mark 早已在正文里，旧逻辑直接
                // return，导致 CSS 的 [data-note] 下划线永远不出现。
                function applyGroupNote(group, note, rangeText) {
                    var value = String(note || '');
                    for (var i = 0; i < group.marks.length; i++) {
                        var mark = group.marks[i];
                        mark.setAttribute('data-note', value);
                        mark.setAttribute('data-hl-note', value);
                        if (value) mark.title = value;
                        else mark.removeAttribute('title');
                        if (rangeText) mark.setAttribute('data-hl-range', rangeText);
                    }
                }

                // 组内所有行内片段合起来才是整条画线的区间；按需计算并缓存，
                // 避免每次 apply 都对每个 mark 做整章 Range.toString。
                function groupSpan(group) {
                    if (group.span !== undefined) return group.span;
                    var start = Infinity;
                    var end = -1;
                    for (var i = 0; i < group.marks.length; i++) {
                        var span = highlightSpan(root, group.marks[i]);
                        if (!span) continue;
                        if (span.start < start) start = span.start;
                        if (span.end > end) end = span.end;
                    }
                    group.span = end > start ? { start: start, end: end } : null;
                    return group.span;
                }

                function groupHasNote(group) {
                    for (var i = 0; i < group.marks.length; i++) {
                        if (group.marks[i].getAttribute('data-note')) return true;
                    }
                    return false;
                }

                // 整章文本只取一次；range 校验和唯一原文兜底共用。
                var chapterTextCache = null;
                function chapterText() {
                    if (chapterTextCache !== null) return chapterTextCache;
                    var probe = document.createRange();
                    probe.selectNodeContents(root);
                    chapterTextCache = String(probe.toString() || '');
                    return chapterTextCache;
                }

                // 明确删除的划线：列表里不再有它，但正文里可能还留着旧 mark。
                // 这些才是真正该拆的组；只是「本轮列表暂时没带」的旧划线不能拆，
                // 否则多选大段后已有想法会跟着整组消失。
                var deletedIds = Object.create(null);
                var deletedRanges = [];
                deleted.forEach(function (entry) {
                    var ids = entry && entry.ids ? entry.ids : [];
                    for (var d = 0; d < ids.length; d++) {
                        if (ids[d]) deletedIds[ids[d]] = true;
                    }
                    var entryText = String(entry && entry.text || '');
                    var entryRange = String(entry && entry.range || '');
                    if (entryText || entryRange) {
                        deletedRanges.push({
                            text: entryText,
                            range: entryRange,
                            hasIds: ids.length > 0
                        });
                    }
                });

                function explicitlyDeleted(group) {
                    if (deletedIds[group.key]) return true;
                    var groupText = normalizedSlice(group.text || '');
                    var groupRange = groupSpan(group);
                    for (var d = 0; d < deletedRanges.length; d++) {
                        var entry = deletedRanges[d];
                        // 有精确 ID 的删除只认 ID；同章同原文可能有多条划线，
                        // 不能再按 range/text 兜底，否则会误删另一条旧划线/想法。
                        if (entry.hasIds) continue;
                        var entryText = normalizedSlice(entry.text);
                        var entryRange = parseHighlightRange(entry.range);
                        if (entryRange && groupRange
                            && entryRange.start === groupRange.start
                            && entryRange.end === groupRange.end
                            && (!entryText || !groupText || entryText === groupText)) {
                            return true;
                        }
                        if (!entryRange && entryText && entryText === groupText) {
                            return true;
                        }
                    }
                    return false;
                }

                // 先把本轮列表里已不存在的 App 划线拆掉。删除划线后本地镜像
                // 已移除，正文也要立即恢复成普通文字；服务端自己的划线
                // （wr_highlight_char 等）不在这里处理。
                // 同一条划线可能被拆成多个行内 mark（跨文本节点），按
                // data-hl-id 分组：整组保留或整组拆掉，不能只拆其中一段。
                var keepIds = Object.create(null);
                var textQuota = Object.create(null);
                list.forEach(function (item) {
                    if (item.id) keepIds[item.id] = true;
                    var text = String(item.text || '');
                    if (!text) return;
                    textQuota[text] = (textQuota[text] || 0) + 1;
                });

                var groups = [];
                var groupByKey = Object.create(null);
                var marks = root.querySelectorAll('mark.wr-hl');
                for (var index = 0; index < marks.length; index++) {
                    var mark = marks[index];
                    var key = highlightGroupKey(mark);
                    if (!key) key = 'anon-' + index;
                    var group = groupByKey[key];
                    if (!group) {
                        group = {
                            key: key,
                            text: markTextOf(mark),
                            marks: [],
                            span: undefined
                        };
                        groupByKey[key] = group;
                        groups.push(group);
                    }
                    group.marks.push(mark);
                }

                // 本轮要恢复/新增的区间先量出来：旧划线即使暂时不在列表里，
                // 只要和新划线重叠也必须保留；多选大段新增纯划线时，选中范围
                // 内的旧想法不能被整组拆掉。
                var requestedSpans = [];
                list.forEach(function (item) {
                    var span = itemSpan(item);
                    if (span) requestedSpans.push(span);
                });

                function overlapsRequested(span) {
                    if (!span) return false;
                    for (var r = 0; r < requestedSpans.length; r++) {
                        if (spanOverlaps(span, requestedSpans[r])) return true;
                    }
                    return false;
                }

                function unwrapGroup(group) {
                    for (var part = 0; part < group.marks.length; part++) {
                        var staleMark = group.marks[part];
                        var staleParent = staleMark.parentNode;
                        if (!staleParent) continue;
                        while (staleMark.firstChild) {
                            staleParent.insertBefore(staleMark.firstChild, staleMark);
                        }
                        staleParent.removeChild(staleMark);
                    }
                    group.marks = [];
                }

                // 这条旧划线要按新一轮原文重新包 mark 时，整组拆掉并让列表里
                // 对应的条目在本轮稍后重建；只拆含 note 组以外的大段纯划线，
                // 绝不把别人的想法一起拆掉。
                function forgetGroup(group) {
                    if (!group || group.dropped) return;
                    group.dropped = true;
                    if (groupByKey[group.key] === group) delete groupByKey[group.key];
                    var at = groups.indexOf(group);
                    if (at >= 0) groups.splice(at, 1);
                    unwrapGroup(group);
                }

                // id 已命中的组先占用对应文本的名额（一条划线只占一个名额，
                // 哪怕它被拆成多个行内片段）。文本只按「本轮列表里该文本的
                // 名额」保留，避免同文两条划线删掉一条后旧 mark 继续赖着。
                groups.forEach(function (group) {
                    if (!keepIds[group.key]) return;
                    group.keep = true;
                    if (group.text && textQuota[group.text] > 0) {
                        textQuota[group.text] -= 1;
                    }
                });
                groups.forEach(function (group) {
                    if (group.keep) return;
                    var text = group.text || '';
                    if (text && textQuota[text] > 0) {
                        textQuota[text] -= 1;
                        group.keep = true;
                        return;
                    }
                    // 列表里没带、但和新划线重叠的旧组先保留。删除必须由
                    // Swift 的显式删除签名确认，不能被「列表暂时没带」误删。
                    if (!explicitlyDeleted(group) && overlapsRequested(groupSpan(group))) {
                        group.keep = true;
                        group.preserved = true;
                        return;
                    }
                    if (groupByKey[group.key] === group) delete groupByKey[group.key];
                    unwrapGroup(group);
                });
                groups = groups.filter(function (group) { return group.keep; });
                if (!list.length) return;

                // 已保留组按文本建索引，供「id 变了但原文相同且唯一」时补想法。
                var keptByText = Object.create(null);
                groups.forEach(function (group) {
                    if (!group.keep || !group.text) return;
                    if (!keptByText[group.text]) keptByText[group.text] = [];
                    keptByText[group.text].push(group);
                });

                var desiredNotes = Object.create(null);

                function rememberNote(target, note) {
                    if (!target) return;
                    if (note) {
                        desiredNotes[target.key] = desiredNotes[target.key]
                            ? desiredNotes[target.key] + '；' + note
                            : note;
                    } else if (!desiredNotes[target.key]) {
                        // 空 note 只用来清掉旧下划线；已有非空 note 优先，
                        // 防止同一轮里纯划线条目后到把想法冲掉。
                        desiredNotes[target.key] = '';
                    }
                }

                // id 对不上时，想法条目才按 range / 唯一原文找已保留组；
                // 纯划线不做这种猜测，避免贴到另一处同文划线上。
                function findTarget(item) {
                    var groupId = item.id || '';
                    var target = groupId ? groupByKey[groupId] : null;
                    if (target && (target.dropped || !target.keep)) target = null;
                    if (target) return target;
                    var full = String(item.text || '');
                    var note = String(item.note || '');
                    if (!note) return null;
                    // 云端想法索引与本机镜像可能是不同 id：range 完全相等就是
                    // 同一段正文，直接把 note 补到已保留的组上。
                    var known = parseHighlightRange(String(item.range || ''));
                    if (known) {
                        for (var g = 0; g < groups.length; g++) {
                            var candidate = groups[g];
                            if (candidate.dropped || !candidate.keep) continue;
                            var candidateSpan = groupSpan(candidate);
                            if (!candidateSpan) continue;
                            if (candidateSpan.start === known.start
                                && candidateSpan.end === known.end) {
                                return candidate;
                            }
                        }
                    }
                    // range 对不上时，只有原文在正文里唯一对应一条已保留划线
                    // 才补 note；同文多条不猜，避免把想法挂到另一处。
                    if (full) {
                        var sameText = keptByText[full] || [];
                        if (sameText.length === 1) return sameText[0];
                    }
                    return null;
                }

                function spanFromRange(item) {
                    var full = String(item.text || '');
                    var span = parseHighlightRange(String(item.range || ''));
                    if (!span) return null;
                    var allText = chapterText();
                    if (span.start < 0 || span.end > allText.length) return null;
                    if (normalizedSlice(allText.slice(span.start, span.end))
                        !== normalizedSlice(full)) return null;
                    return span;
                }

                function uniqueTextSpan(full) {
                    if (full.length < 4) return null;
                    var allText = chapterText();
                    var at = allText.indexOf(full);
                    if (at >= 0 && allText.indexOf(full, at + full.length) < 0) {
                        return { start: at, end: at + full.length };
                    }
                    // range 对不上（旧镜像/空白差异）时用前 40 字兜底；前缀
                    // 必须在整章唯一，否则宁可不下划线，也不猜位置。
                    var needle = full.slice(0, 40);
                    if (needle.length < 4) return null;
                    at = allText.indexOf(needle);
                    if (at >= 0 && allText.indexOf(needle, at + needle.length) < 0) {
                        return {
                            start: at,
                            end: Math.min(at + full.length, allText.length)
                        };
                    }
                    return null;
                }

                function itemSpan(item) {
                    return spanFromRange(item) || uniqueTextSpan(String(item.text || ''));
                }

                function spanOverlaps(a, b) {
                    return !!a && !!b && a.end > b.start && a.start < b.end;
                }

                function wrapItem(item, span, note, blocked, groupId, indexOffset) {
                    var full = String(item.text || '');
                    var rangeText = String(item.range || '');
                    var targetId = groupId || item.id
                        || ('h' + Date.now() + '-' + groups.length);
                    var open = uncoveredRanges(span.start, span.end, blocked || []);
                    var wrapped = [];
                    for (var i = 0; i < open.length; i++) {
                        var part = wrapTextSegments(
                            textNodeSegments(root, open[i].start, open[i].end),
                            targetId,
                            full,
                            note,
                            rangeText,
                            (indexOffset || 0) + wrapped.length
                        );
                        for (var j = 0; j < part.length; j++) wrapped.push(part[j]);
                    }
                    return wrapped;
                }

                // 已保留的组可能只覆盖整条划线的一部分：旧 mark 被另一条划线
                // 挡开时就只包了露出的那段，或者先落纯划线、后来才补上想法。
                // 想法原文完整不代表正文高亮完整，必须按 itemSpan 把缺口补回
                // 同一组，否则末尾几个字会一直漏着。已有完整覆盖时直接返回，
                // 不重复拆包。
                function extendGroupToItem(group, item, note) {
                    var itemRange = itemSpan(item);
                    if (!itemRange) return null;
                    var covered = coveredHighlightSpans(
                        root,
                        itemRange.start,
                        itemRange.end
                    );
                    var open = uncoveredRanges(
                        itemRange.start,
                        itemRange.end,
                        covered
                    );
                    if (!open.length) return itemRange;
                    var extra = wrapItem(
                        item,
                        itemRange,
                        note || '',
                        covered,
                        group.key,
                        group.marks.length
                    );
                    for (var i = 0; i < extra.length; i++) {
                        group.marks.push(extra[i]);
                    }
                    if (extra.length) group.span = undefined;
                    return itemRange;
                }

                var noteItems = [];
                var plainItems = [];
                list.forEach(function (item) {
                    if (String(item.note || '')) noteItems.push(item);
                    else plainItems.push(item);
                });

                // 想法先占原文：纯划线可能在列表里排在这条想法前面（云端索引
                // 常按新到旧返回），如果先包整段，textNodeSegments 会跳过
                // mark 内文字，后到的想法就再也挂不上，看上去就是旧想法被
                // 多选划线覆盖了。这里先还原想法，再让纯划线只包剩余原文。
                var reservedSpans = [];
                noteItems.forEach(function (item) {
                    var note = String(item.note || '');
                    var full = String(item.text || '');
                    var target = findTarget(item);
                    if (target) {
                        rememberNote(target, note);
                        var targetRange = extendGroupToItem(target, item, note);
                        var targetSpan = groupSpan(target);
                        if (targetRange) reservedSpans.push(targetRange);
                        else if (targetSpan) reservedSpans.push(targetSpan);
                        return;
                    }
                    var span = itemSpan(item);
                    if (!span) return;
                    // 之前恢复时若只拿到纯划线列表，旧想法原文可能已经被
                    // 一条大段纯划线包住；先拆这条纯划线，再把想法原样包回。
                    var conflicts = [];
                    groups.forEach(function (group) {
                        if (group.dropped || groupHasNote(group)) return;
                        if (spanOverlaps(groupSpan(group), span)) conflicts.push(group);
                    });
                    for (var c = 0; c < conflicts.length; c++) {
                        forgetGroup(conflicts[c]);
                    }
                    var blocked = coveredHighlightSpans(root, span.start, span.end);
                    var wrapped = wrapItem(item, span, note, blocked, item.id);
                    if (!wrapped.length) return;
                    var createdKey = highlightGroupKey(wrapped[0])
                        || item.id
                        || ('h' + Date.now());
                    var createdGroup = {
                        key: createdKey,
                        text: full,
                        marks: wrapped,
                        span: span,
                        keep: true
                    };
                    groups.push(createdGroup);
                    groupByKey[createdKey] = createdGroup;
                    desiredNotes[createdGroup.key] = note;
                    reservedSpans.push(span);
                });

                // 纯划线后处理：已被想法占住的原文不再包进纯划线 mark，
                // 只补想法之间/之外的空白段，旧 data-note 不丢、不重建。
                reservedSpans.sort(function (a, b) { return a.start - b.start; });
                plainItems.forEach(function (item) {
                    var target = findTarget(item);
                    if (target) {
                        if (!Object.prototype.hasOwnProperty.call(desiredNotes, target.key)) {
                            desiredNotes[target.key] = '';
                        }
                        // 同 id 的划线已存在但可能只覆盖了部分原文：之前被
                        // 另一条旧划线挡开，而那条旧划线本轮已显式删除。
                        // 把剩下的空白补回同一组，避免删除后大段划线中间留洞。
                        extendGroupToItem(target, item, '');
                        return;
                    }
                    var span = itemSpan(item);
                    if (!span) return;
                    var blocked = reservedSpans.concat(
                        coveredHighlightSpans(root, span.start, span.end)
                    );
                    blocked.sort(function (a, b) { return a.start - b.start; });
                    wrapItem(item, span, '', blocked, item.id);
                });

                // 本轮列表里已经没有想法的旧组要清掉 data-note，黄底保留；
                // 这样删除想法后下划线消失，不会继续冒充「有想法」。
                groups.forEach(function (group) {
                    if (!group.keep) return;
                    if (Object.prototype.hasOwnProperty.call(desiredNotes, group.key)) {
                        applyGroupNote(group, desiredNotes[group.key], '');
                    } else if (group.preserved) {
                        // 旧想法只是本轮列表暂时没带：保留原 data-note，
                        // 不能因为多选新增划线就把它清空/覆盖。
                        return;
                    } else if (groupHasNote(group)) {
                        applyGroupNote(group, '', '');
                    }
                });
            };

            // —— 阅读进度：续读定位 + 位置上报 ——
            // Swift 传进来的 offset 是章内字符偏移（和微读 chapterOffset 同口径）；
            // fraction 只在正文还没量出文本长度时兜底。
            var pendingRestore = null;
            var restoreAt = 0;
            // 恢复落点和上报取样必须用同一个视口锚点，否则每进一次会漂一行。
            var progressAnchorY = 48;
            // 取样点要落在视口顶部那一行的字形盒里，不能正好压在行的上边界上，
            // 否则 caretRangeFromPoint 可能取到上一行，每重进一次就往上漂一行。
            var progressProbeY = progressAnchorY + 12;
            var scrollStopTimer = 0;

            function textNodeAt(root, offset) {
                var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
                var remaining = offset;
                var last = null;
                var node = null;
                while ((node = walker.nextNode())) {
                    var value = node.nodeValue || '';
                    if (!value.length) continue;
                    if (remaining < value.length) return { node: node, at: remaining };
                    remaining -= value.length;
                    last = node;
                }
                // offset 正好落在文末：退到最后一个字符，保证还能量出矩形。
                if (last) return { node: last, at: last.nodeValue.length - 1 };
                return null;
            }

            function applyRestore() {
                if (!pendingRestore) return true;
                // 用户已经自己滑动/点按，就别再按旧位置把人拽回去。
                if (pendingRestore.moved) return true;
                var root = document.getElementById('wr-content');
                var max = document.documentElement.scrollHeight - window.innerHeight;
                if (!(max > 0)) return false;
                var target = 0;
                var found = false;
                var total = root ? String(root.textContent || '').length : 0;
                // 官方 chapterOffset 和 DOM 文本口径可能不同（TXT 章节会
                // 去掉行首空白/空行，长度偏短）。offset 明显超过 DOM 全长时
                // textNodeAt 会退到最后一个字符，反而跳到章尾；这种时候只用
                // 比例兜底，宁可略偏也不要固定跑到章尾。
                var offsetTooLarge = total > 0
                    && pendingRestore.offset > Math.max(total * 1.5, total + 2000);
                if (pendingRestore.offset > 0 && root && !offsetTooLarge) {
                    var position = textNodeAt(root, pendingRestore.offset);
                    if (position) {
                        try {
                            var length = position.node.nodeValue.length;
                            var range = document.createRange();
                            range.setStart(position.node, position.at);
                            range.setEnd(
                                position.node,
                                Math.min(position.at + 1, length)
                            );
                            var rect = range.getBoundingClientRect();
                            target = window.scrollY + rect.top - progressAnchorY;
                            found = true;
                        } catch (e) {}
                    }
                    if (!found && total > 0) {
                        target = max * Math.min(pendingRestore.offset / total, 1);
                    }
                }
                // 只有「按 offset 根本没定位到」时才用比例兜底；定位到章首
                // 附近（target <= 0）是合法结果，不能再用比例把人往前推。
                if (!found && pendingRestore.fraction > 0) {
                    target = max * Math.min(Math.max(pendingRestore.fraction, 0), 1);
                }
                target = Math.min(Math.max(target, 0), max);
                restoreAt = Date.now();
                window.scrollTo(0, Math.round(target));
                pendingRestore.applied = true;
                return true;
            }

            window.__wrRestoreProgress = function (offset, fraction) {
                // 书签/笔记跳转是用户明确选定的位置，恢复后要允许上报，
                // 不能被之前划线留下的抑制挡住。
                resumeScrollReports();
                pendingRestore = {
                    offset: Number(offset) || 0,
                    fraction: Number(fraction) || 0,
                    applied: false,
                    moved: false
                };
                return applyRestore();
            };

            // 图片加载完正文会重新排版，落点会偏；再校一次。用户已经自己
            // 滚动过就不再拽回去。
            window.addEventListener('load', function () {
                if (pendingRestore && !pendingRestore.moved) applyRestore();
            });

            // 视口顶部那一行对应的章内字符偏移。取不到文本节点时按比例折算。
            function currentOffset() {
                var root = document.getElementById('wr-content');
                if (!root) return 0;
                try {
                    if (document.caretRangeFromPoint) {
                        var caret = document.caretRangeFromPoint(
                            window.innerWidth / 2,
                            progressProbeY
                        );
                        if (caret && root.contains(caret.startContainer)) {
                            var probe = document.createRange();
                            probe.setStart(root, 0);
                            probe.setEnd(caret.startContainer, caret.startOffset);
                            return String(probe.toString() || '').length;
                        }
                    }
                    // 新版 WebKit 可能只实现标准接口，补一条同样的兜底。
                    if (document.caretPositionFromPoint) {
                        var caret = document.caretPositionFromPoint(
                            window.innerWidth / 2,
                            progressProbeY
                        );
                        if (caret && caret.offsetNode && root.contains(caret.offsetNode)) {
                            var probe = document.createRange();
                            probe.setStart(root, 0);
                            probe.setEnd(caret.offsetNode, caret.offset);
                            return String(probe.toString() || '').length;
                        }
                    }
                } catch (e) {}
                var max = document.documentElement.scrollHeight - window.innerHeight;
                var total = String(root.textContent || '').length;
                if (!(max > 0) || total <= 0) return 0;
                var ratio = Math.min(Math.max(window.scrollY / max, 0), 1);
                return Math.round(total * ratio);
            }

            // —— 正文字号 ——
            // 只改 :root 的 CSS 变量，由浏览器按新字号重排；不缩放整页，
            // 也不产生横向滚动。改前先记住视口顶部那一行的字符偏移，
            // 改完按同一锚点恢复，避免每点一次就跳回章首。
            // silent = true 用于章节加载完成时先按当前字号排版：
            // 服务端正文可能带内联 font-size(px)，会盖掉 --wr-font-size，
            // 导致点 A+/A- 只改行距、字号不变。改字号时一并剥掉正文的
            // 内联 font-size，让 CSS 变量真正生效（只清这一项，不碰其它样式）。
            function clearInlineFontSizes() {
                var content = document.getElementById('wr-content');
                if (!content) return;
                var nodes = content.querySelectorAll('[style]');
                for (var i = 0; i < nodes.length; i++) {
                    try { nodes[i].style.removeProperty('font-size'); } catch (e) {}
                }
            }
            // 此时续读位置还没恢复，只改字号并重排，不锚定也不上报。
            window.__wrSetFont = function (px, silent) {
                var size = Math.round(Number(px) || 0);
                var min = \(Int(WereadFontSize.minimum));
                var max = \(Int(WereadFontSize.maximum));
                size = Math.min(Math.max(size, min), max);
                var root = document.documentElement;
                var next = size + 'px';
                var current = window.getComputedStyle(root)
                    .getPropertyValue('--wr-font-size')
                    .trim();
                if (current === next) {
                    return true;
                }
                if (silent) {
                    clearInlineFontSizes();
                    root.style.setProperty('--wr-font-size', next);
                    void document.documentElement.offsetHeight;
                    return true;
                }
                // 续读落点已经用过后，用户改字号即视为接管位置：
                // 清掉旧锚点，下面的上报才不会被 restoring() 吞掉，
                // 图片加载完也不会再按旧锚点把人拉回去。
                if (pendingRestore && pendingRestore.applied) {
                    pendingRestore = null;
                }
                var content = document.getElementById('wr-content');
                var offset = currentOffset();
                var oldMax = root.scrollHeight - window.innerHeight;
                var fraction = oldMax > 0
                    ? Math.min(Math.max(window.scrollY / oldMax, 0), 1)
                    : 0;
                clearInlineFontSizes();
                root.style.setProperty('--wr-font-size', next);
                // 读一次高度，强制在量新位置前完成重排。
                void document.documentElement.offsetHeight;
                var target = null;
                if (content) {
                    var position = textNodeAt(content, offset);
                    if (position) {
                        try {
                            var length = position.node.nodeValue.length;
                            var range = document.createRange();
                            range.setStart(position.node, position.at);
                            range.setEnd(
                                position.node,
                                Math.min(position.at + 1, length)
                            );
                            var rect = range.getBoundingClientRect();
                            // currentOffset 取样在 progressProbeY，这里用同一
                            // 个锚点落回去，连续点按也不会逐次漂移。
                            target = window.scrollY + rect.top - progressProbeY;
                        } catch (e) { target = null; }
                    }
                }
                if (target === null) {
                    var newMax = root.scrollHeight - window.innerHeight;
                    target = newMax > 0 ? newMax * fraction : 0;
                }
                var limit = root.scrollHeight - window.innerHeight;
                if (limit < 0) limit = 0;
                window.scrollTo(
                    0,
                    Math.round(Math.min(Math.max(target, 0), limit))
                );
                // 字号变了，旧的滚动比例已经不准，立即上报新 offset。
                // 这是按正文偏移算出的用户主动落点，不受划线抑制影响。
                resumeScrollReports();
                reportScroll(true);
                return true;
            };

            var lastReport = 0;
            var lastSent = null;

            function restoring() {
                return pendingRestore && !pendingRestore.moved;
            }

            function reportScroll(force) {
                // 恢复本身也会触发 scroll；这时候报上去的落点和 Swift 记的目标
                // 可能差一行，反复进出就会漂。恢复阶段先不报，等用户自己滚动。
                if (restoring()) return;
                // 划线重排触发的 scroll 不是用户滚动，位置可能被撑出的空隙
                // 带偏；在用户真实拖动产生下一条 scroll 前一律不报。
                if (scrollReportsSuppressed) return;
                var max = document.documentElement.scrollHeight - window.innerHeight;
                var value = max > 0 ? window.scrollY / max : 0;
                var offset = currentOffset();
                var now = Date.now();
                if (!force && now - lastReport < 200) return;
                lastReport = now;
                if (lastSent && lastSent.value === value && lastSent.offset === offset) return;
                lastSent = { value: value, offset: offset };
                window.webkit.messageHandlers.weread.postMessage({
                    type: 'scroll',
                    value: value,
                    offset: offset
                });
            }

            window.addEventListener('scroll', function () {
                // 真实拖动产生的第一条 scroll 才恢复进度上报；划线重排
                // 自己补发的 scroll 不算数。
                if (scrollReportsSuppressed && userGestureSinceSuppress) {
                    resumeScrollReports();
                }
                followToolsOnScroll();
                if (pendingRestore && !pendingRestore.moved && Date.now() - restoreAt > 400) {
                    pendingRestore.moved = true;
                    reportScroll(true);
                }
                reportScroll(false);
                // 老 iOS 没有 scrollend：滚动停下 180ms 后强制补一次，
                // 惯性滚动结束后的最终位置才不会被 200ms 节流吞掉。
                clearTimeout(scrollStopTimer);
                scrollStopTimer = setTimeout(function () { reportScroll(true); }, 180);
            }, { passive: true });

            // 手指一碰就代表用户接管阅读位置，恢复阶段立即结束。
            ['touchstart', 'mousedown'].forEach(function (name) {
                window.addEventListener(name, function () {
                    // 单纯碰一下不解禁：划线后点一下也可能遇到图片加载/重排
                    // 的伪 scroll，必须看到真实拖动才恢复上报。
                    if (pendingRestore) pendingRestore.moved = true;
                }, { passive: true });
            });
            window.addEventListener('touchstart', function (event) {
                if (!scrollReportsSuppressed) return;
                var touch = event.touches && event.touches[0];
                suppressTouchStartY = touch ? touch.clientY : null;
            }, { passive: true });
            window.addEventListener('touchmove', function (event) {
                if (!scrollReportsSuppressed) return;
                var touch = event.touches && event.touches[0];
                if (!touch) return;
                if (suppressTouchStartY === null) {
                    suppressTouchStartY = touch.clientY;
                    return;
                }
                if (Math.abs(touch.clientY - suppressTouchStartY) > 6) {
                    userGestureSinceSuppress = true;
                }
            }, { passive: true });
            // 桌面/辅助输入的滚轮是明确的用户滚动，同样可以解禁。
            window.addEventListener('wheel', function () {
                if (scrollReportsSuppressed) userGestureSinceSuppress = true;
            }, { passive: true });

            // 退出前/手指松开时立刻补一次，别被 200ms 节流吞掉最后一段。
            ['touchend', 'scrollend', 'pagehide'].forEach(function (name) {
                window.addEventListener(name, function () { reportScroll(true); }, { passive: true });
            });

            // —— 官方译文显隐 ——
            // 译文节点由微读正文接口随章节返回（class="wr-translation"）。
            // 这里只切 CSS class，不抽取、不复制文本；返回节点数给 Swift
            // 用来判断「官方到底有没有给译文」，0 不能冒充成功。
            window.__wrSetTranslation = function (visible) {
                var root = document.documentElement;
                if (visible) {
                    root.classList.add('wr-translation-on');
                } else {
                    root.classList.remove('wr-translation-on');
                }
                return document.querySelectorAll('#wr-content .wr-translation').length;
            };

            window.webkit.messageHandlers.weread.postMessage({ type: 'ready' });
        })();
        </script>
        </body>
        </html>
        """
    }

    /// 纯文本章节（老 txt 书）里没有任何标签，整章会变成**一个文本节点**：
    /// 长按要么选不动、要么一拖就整章全选。这里按行包成 `<p>`，
    /// 划线 / 想法才能按段落工作。
    ///
    /// 讲稿类书会把排版 HTML（`<h2>` / `<p>` 等）随 txt 正文一起返回。
    /// 这些必须按 HTML 渲染，不能再转义 —— 否则用户看到的就是满屏标签和
    /// CSS 源码。
    private static func normalize(_ body: String) -> String {
        let trimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return body }
        if containsHTMLMarkup(trimmed) {
            return trimmed
        }
        let paragraphs = trimmed
            .components(separatedBy: "\n")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .map { "<p>\(escape($0))</p>" }
        return paragraphs.isEmpty ? trimmed : paragraphs.joined()
    }

    /// 这些标签说明正文本身已是 HTML，直接交给 WebView 排版。
    private static let htmlMarkers: [String] = [
        "<p", "<div", "<br", "<h1", "<h2", "<h3", "<h4", "<h5", "<h6",
        "<section", "<article", "<blockquote", "<ul", "<ol", "<li",
        "<table", "<tr", "<td", "<th", "<figure", "<figcaption", "<img",
        "<pre", "<hr", "<span", "<a ", "<em", "<strong", "<b>", "<i>",
    ]

    private static func containsHTMLMarkup(_ text: String) -> Bool {
        let lower = text.lowercased()
        return htmlMarkers.contains { lower.contains($0) }
    }

    /// 判断一章内容是否有可显示的文字或媒体。
    ///
    /// 服务端已把 txt 路径的 `<style>` 剥掉；但「非空但视觉上全空」
    /// （只剩样式/注释/空标签）仍可能发生。这里作为最后一道兜底，
    /// 让界面显示明确提示，而不是停在空白页。
    static func hasVisibleContent(_ body: String) -> Bool {
        let trimmed = body.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        // 章节元数据 JSON 被当正文时，剥完标签仍会剩下 bookId / chapterUid
        // 之类的键，会被误判成「有可见内容」。先按 JSON 对象排掉。
        if isChapterMetadataJSON(trimmed) { return false }

        let lower = trimmed.lowercased()
        if lower.contains("<img") || lower.contains("<svg")
            || lower.contains("<video") || lower.contains("<audio")
            || lower.contains("<canvas")
        {
            return true
        }
        var text = body
        text = text.replacingOccurrences(
            of: "(?is)<script\\b[^>]*>.*?</script>",
            with: "",
            options: .regularExpression
        )
        text = text.replacingOccurrences(
            of: "(?is)<style\\b[^>]*>.*?</style>",
            with: "",
            options: .regularExpression
        )
        text = text.replacingOccurrences(
            of: "(?is)<head\\b[^>]*>.*?</head>",
            with: "",
            options: .regularExpression
        )
        text = text.replacingOccurrences(
            of: "(?s)<!--.*?-->",
            with: "",
            options: .regularExpression
        )
        text = text.replacingOccurrences(
            of: "(?s)<[^>]*>",
            with: "",
            options: .regularExpression
        )
        text = text.replacingOccurrences(of: "&nbsp;", with: " ", options: .caseInsensitive)
        text = text.replacingOccurrences(of: "&#160;", with: " ", options: .caseInsensitive)
        return !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// 服务端有时把章节元数据 JSON 当正文返回。它不是正文，即使剥完标签
    /// 还剩可打印字符也不能渲染。
    private static func isChapterMetadataJSON(_ text: String) -> Bool {
        guard text.hasPrefix("{"),
              let data = text.data(using: .utf8),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        else {
            return false
        }
        let keys: Set<String> = [
            "bookId", "chapterUid", "chapterName", "bookName",
            "title", "errCode", "errMsg",
        ]
        return json.keys.contains { keys.contains($0) }
    }

    private static func escape(_ text: String) -> String {
        text
            .replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
    }
}

// MARK: - PDF 画布缩放

/// PDF 画布缩放的上下限与步长。
private enum WereadPDFZoomLimits {
    static let minScale: CGFloat = 1
    static let maxScale: CGFloat = 3
    static let step: CGFloat = 0.25
}

/// PDF 全屏阅读器 + 未缩放的关闭/缩放控件。
///
/// 只给 PDF 用。EPUB 文字书继续走 `WereadNativeReaderView.reader` 里的
/// `fontSize` 重排，不经过这里。
private struct WereadPDFCanvasReader<Content: View>: View {
    @Binding var zoomScale: CGFloat
    let canSwitchFormat: Bool
    let notice: String?
    let notesCount: Int
    let notesLoading: Bool
    let formatBusy: Bool
    @Binding var formatMessage: String?
    let onSwitchFormat: () -> Void
    let onOpenNotes: () -> Void
    let onClose: () -> Void
    private let content: Content

    init(
        zoomScale: Binding<CGFloat>,
        canSwitchFormat: Bool,
        notice: String?,
        notesCount: Int,
        notesLoading: Bool,
        formatBusy: Bool,
        formatMessage: Binding<String?>,
        onSwitchFormat: @escaping () -> Void,
        onOpenNotes: @escaping () -> Void,
        onClose: @escaping () -> Void,
        @ViewBuilder content: () -> Content
    ) {
        self._zoomScale = zoomScale
        self.canSwitchFormat = canSwitchFormat
        self.notice = notice
        self.notesCount = notesCount
        self.notesLoading = notesLoading
        self.formatBusy = formatBusy
        self._formatMessage = formatMessage
        self.onSwitchFormat = onSwitchFormat
        self.onOpenNotes = onOpenNotes
        self.onClose = onClose
        self.content = content()
    }

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            WereadPDFCanvasHost(zoomScale: $zoomScale) { content }
                .ignoresSafeArea()

            // 外层关闭按钮不跟着画布缩放，放大后也一定能退出。位置和样式
            // 对齐内层网页阅读器自带的关闭按钮：那个按钮在手动宿主的
            // UIHostingController 里拿不到全屏 cover 的 dismiss，会点不动，
            // 这里用同位置的按钮接住它。
            VStack {
                HStack {
                    if canSwitchFormat {
                        Button(action: onSwitchFormat) {
                            HStack(spacing: 5) {
                                if formatBusy {
                                    ProgressView()
                                        .tint(.white)
                                        .scaleEffect(0.7)
                                }
                                Text(formatBusy ? "正在切换…" : "切换为电子书")
                                    .font(.system(size: 12, weight: .semibold))
                            }
                            .foregroundStyle(.white)
                            .padding(.horizontal, 12)
                            .frame(height: 32)
                            .background(Color.black.opacity(0.32))
                            .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                        .disabled(formatBusy)
                        .accessibilityLabel("切换为电子书")
                    }
                    Button(action: onOpenNotes) {
                        HStack(spacing: 5) {
                            if notesLoading {
                                ProgressView()
                                    .tint(.white)
                                    .scaleEffect(0.7)
                            }
                            Image(systemName: "note.text")
                                .font(.system(size: 11, weight: .semibold))
                            Text(
                                notesLoading
                                    ? "同步笔记…"
                                    : "笔记 \(notesCount)"
                            )
                            .font(.system(size: 12, weight: .semibold))
                        }
                        .foregroundStyle(.white)
                        .padding(.horizontal, 12)
                        .frame(height: 32)
                        .background(Color.black.opacity(0.32))
                        .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(
                        notesLoading ? "正在同步笔记" : "查看云端笔记，共 \(notesCount) 条"
                    )
                    Spacer()
                    Button(action: onClose) {
                        Image(systemName: "xmark")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.white)
                            .frame(width: 32, height: 32)
                            .background(Color.black.opacity(0.32))
                            .clipShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("关闭 PDF")
                }
                if let notice {
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: "icloud.slash")
                            .font(.system(size: 11))
                        Text(notice)
                            .font(.system(size: 11))
                            .multilineTextAlignment(.leading)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    .foregroundStyle(.white)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color.black.opacity(0.45))
                    .clipShape(RoundedRectangle(cornerRadius: 8))
                    .frame(maxWidth: 340, alignment: .leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityLabel("PDF 同步提示")
                }
                Spacer()
            }
            .padding(.leading, 10)
            .padding(.trailing, 10)
            .padding(.top, 6)

            zoomControls
                .padding(.trailing, 14)
                .padding(.bottom, 16)
        }
        .background(Color(.systemBackground))
        .statusBar(hidden: true)
        .alert(
            "切换格式",
            isPresented: Binding(
                get: { formatMessage != nil },
                set: { if !$0 { formatMessage = nil } }
            )
        ) {
            Button("好", role: .cancel) {}
        } message: {
            Text(formatMessage ?? "")
        }
    }

    private var zoomControls: some View {
        HStack(spacing: 0) {
            zoomButton(
                "−",
                label: "缩小 PDF 页面",
                enabled: zoomScale > WereadPDFZoomLimits.minScale + 0.01
            ) {
                zoomScale = max(
                    WereadPDFZoomLimits.minScale,
                    zoomScale - WereadPDFZoomLimits.step
                )
            }

            Button {
                zoomScale = WereadPDFZoomLimits.minScale
            } label: {
                Text("\(Int((zoomScale * 100).rounded()))%")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(.primary)
                    .frame(width: 52, height: 36)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("恢复 PDF 原始大小")
            .accessibilityValue("\(Int((zoomScale * 100).rounded()))%")

            zoomButton(
                "+",
                label: "放大 PDF 页面",
                enabled: zoomScale < WereadPDFZoomLimits.maxScale - 0.01
            ) {
                zoomScale = min(
                    WereadPDFZoomLimits.maxScale,
                    zoomScale + WereadPDFZoomLimits.step
                )
            }
        }
        .background(Color(uiColor: .systemGray5))
        .clipShape(Capsule())
        .overlay(Capsule().strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.5))
        .shadow(color: .black.opacity(0.12), radius: 5, y: 2)
    }

    private func zoomButton(
        _ title: String,
        label: String,
        enabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(enabled ? Color.primary : Color.secondary)
                .frame(width: 40, height: 36)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.35)
        .accessibilityLabel(label)
    }
}

/// 把整个网页阅读器放进 `UIScrollView` 做 zoom。
///
/// 这里缩放的是承载 WKWebView 的 hosting view，canvas 和页面一起做
/// GPU transform；没有改字号、没有改 DOM，所以不会重排。1x 时单指滚动
/// 仍交给网页；放大后单指仍滚网页，双指拖动平移画布查看边缘。
private struct WereadPDFCanvasHost<Content: View>: UIViewControllerRepresentable {
    @Binding var zoomScale: CGFloat
    private let content: Content

    init(zoomScale: Binding<CGFloat>, @ViewBuilder content: () -> Content) {
        self._zoomScale = zoomScale
        self.content = content()
    }

    func makeUIViewController(
        context: Context
    ) -> WereadPDFCanvasController<Content> {
        let controller = WereadPDFCanvasController(content: content)
        bindZoomHandler(on: controller)
        return controller
    }

    func updateUIViewController(
        _ controller: WereadPDFCanvasController<Content>,
        context: Context
    ) {
        // 不替换 `hosting.rootView`：内容就是网页阅读器本身，重建会把
        // WKWebView 和正在读的页面一起重置。
        bindZoomHandler(on: controller)
        controller.applyZoom(zoomScale)
    }

    /// 手势缩放结束后把倍数回写给 SwiftUI 的百分比控件。
    private func bindZoomHandler(
        on controller: WereadPDFCanvasController<Content>
    ) {
        let binding = $zoomScale
        controller.onZoomChanged = { scale in
            guard abs(binding.wrappedValue - scale) > 0.001 else { return }
            binding.wrappedValue = scale
        }
    }
}

private final class WereadPDFCanvasController<Content: View>: UIViewController, UIScrollViewDelegate {
    private let hosting: UIHostingController<Content>
    private let scrollView = UIScrollView()
    private weak var nestedScrollView: UIScrollView?
    private var lastLayoutSize: CGSize = .zero
    private var requestedScale: CGFloat = WereadPDFZoomLimits.minScale
    private var userZooming = false
    private var probedCanvasDOM = false
    private var probingCanvasDOM = false
    private var canvasProbeAttempts = 0
    var onZoomChanged: ((CGFloat) -> Void)?

    init(content: Content) {
        hosting = UIHostingController(rootView: content)
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    // 显式空 deinit：Swift 6.3.3/Xcode 26.6 优化器（EarlyPerfInliner）
    // 在编译本类「编译器合成 deinit」时稳定 SIGSEGV（build132/135 两次
    // ARCHIVE FAILED，堆栈 EarlyPerfInliner → SILPerformanceInlinerPass）。
    // 本类没有额外清理逻辑，显式声明等价于合成版本，但让优化器不再走
    // 合成 deinit 的那条内联路径，规避编译器自身 bug。
    deinit {}

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground

        scrollView.translatesAutoresizingMaskIntoConstraints = false
        scrollView.delegate = self
        scrollView.minimumZoomScale = WereadPDFZoomLimits.minScale
        scrollView.maximumZoomScale = WereadPDFZoomLimits.maxScale
        scrollView.zoomScale = WereadPDFZoomLimits.minScale
        scrollView.bouncesZoom = false
        scrollView.bounces = false
        scrollView.contentInsetAdjustmentBehavior = .never
        scrollView.showsVerticalScrollIndicator = false
        scrollView.showsHorizontalScrollIndicator = false
        // 外层画布只吃双指拖动：1x 时单指留给网页滚动，放大后单指仍滚网页，
        // 双指负责在放大后的整页里平移。
        scrollView.panGestureRecognizer.minimumNumberOfTouches = 2
        scrollView.panGestureRecognizer.maximumNumberOfTouches = 2
        scrollView.delaysContentTouches = false
        scrollView.canCancelContentTouches = true
        view.addSubview(scrollView)
        NSLayoutConstraint.activate([
            scrollView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            scrollView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            scrollView.topAnchor.constraint(equalTo: view.topAnchor),
            scrollView.bottomAnchor.constraint(equalTo: view.bottomAnchor)
        ])

        addChild(hosting)
        hosting.view.backgroundColor = .clear
        hosting.view.translatesAutoresizingMaskIntoConstraints = true
        scrollView.addSubview(hosting.view)
        hosting.didMove(toParent: self)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let size = scrollView.bounds.size
        guard size.width > 0, size.height > 0 else { return }
        if size != lastLayoutSize {
            lastLayoutSize = size
            resizeCanvas(to: size)
        }
        configureNestedScrollViewIfNeeded()
        updateInteractionMode()
        if !userZooming, abs(scrollView.zoomScale - requestedScale) > 0.01 {
            applyZoom(requestedScale)
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        configureNestedScrollViewIfNeeded()
        // 网页阅读器的 WKWebView 可能晚一拍才挂进 hosting view；
        // 等首屏稳定后再找一次，确保关掉网页自带的 pinch。
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { [weak self] in
            self?.configureNestedScrollViewIfNeeded()
        }
    }

    func applyZoom(_ scale: CGFloat) {
        let clamped = min(
            max(scale, WereadPDFZoomLimits.minScale),
            WereadPDFZoomLimits.maxScale
        )
        requestedScale = clamped
        // 用户双指缩放期间不要被 SwiftUI 的刷新回写打断。
        guard !userZooming else { return }
        guard scrollView.bounds.width > 0, scrollView.bounds.height > 0 else {
            return
        }
        guard abs(clamped - scrollView.zoomScale) > 0.01 else {
            updateInteractionMode()
            return
        }
        if clamped <= WereadPDFZoomLimits.minScale + 0.001 {
            scrollView.setZoomScale(WereadPDFZoomLimits.minScale, animated: false)
            scrollView.setContentOffset(.zero, animated: false)
        } else {
            let current = max(scrollView.zoomScale, WereadPDFZoomLimits.minScale)
            let center = CGPoint(
                x: (scrollView.contentOffset.x + scrollView.bounds.width / 2) / current,
                y: (scrollView.contentOffset.y + scrollView.bounds.height / 2) / current
            )
            let width = max(scrollView.bounds.width / clamped, 1)
            let height = max(scrollView.bounds.height / clamped, 1)
            let rect = CGRect(
                x: center.x - width / 2,
                y: center.y - height / 2,
                width: width,
                height: height
            )
            scrollView.zoom(to: rect, animated: false)
        }
        updateInteractionMode()
    }

    func viewForZooming(in scrollView: UIScrollView) -> UIView? {
        hosting.view
    }

    func scrollViewDidZoom(_ scrollView: UIScrollView) {
        let insetX = max(
            (scrollView.bounds.width - scrollView.contentSize.width) / 2,
            0
        )
        let insetY = max(
            (scrollView.bounds.height - scrollView.contentSize.height) / 2,
            0
        )
        scrollView.contentInset = UIEdgeInsets(
            top: insetY,
            left: insetX,
            bottom: insetY,
            right: insetX
        )
        updateInteractionMode()
    }

    func scrollViewWillBeginZooming(_ scrollView: UIScrollView, with view: UIView?) {
        userZooming = true
    }

    func scrollViewDidEndZooming(
        _ scrollView: UIScrollView,
        with view: UIView?,
        atScale scale: CGFloat
    ) {
        userZooming = false
        requestedScale = min(
            max(scale, WereadPDFZoomLimits.minScale),
            WereadPDFZoomLimits.maxScale
        )
        updateInteractionMode()
        // 只在手势结束时回写一次，缩放过程中不逐帧刷新 SwiftUI。
        onZoomChanged?(requestedScale)
    }

    private func configureNestedScrollViewIfNeeded() {
        if let nestedScrollView {
            nestedScrollView.pinchGestureRecognizer?.isEnabled = false
            probeCanvasDOMIfNeeded()
            return
        }
        guard let nested = Self.findWebScrollView(in: hosting.view) else { return }
        nestedScrollView = nested
        // 外层统一接管双指缩放，关掉网页自带的 pinch，避免两套 zoom 打架。
        nested.pinchGestureRecognizer?.isEnabled = false
        updateInteractionMode()
        probeCanvasDOMIfNeeded()
    }

    /// 只在首页跑一次只读探针，确认官方 canvas 阅读器有没有可复用的
    /// 文本层/高亮接口；不注入节点、不改页面 DOM。
    private func probeCanvasDOMIfNeeded() {
        guard !probedCanvasDOM, !probingCanvasDOM,
              let web = Self.findWebView(in: hosting.view)
        else {
            return
        }
        probingCanvasDOM = true
        canvasProbeAttempts += 1
        let script = """
        (() => {
          const count = (selector) => document.querySelectorAll(selector).length;
          const content = document.getElementById('wr-content');
          const wrKeys = Object.keys(window)
            .filter((key) => key.startsWith('__wr'))
            .slice(0, 24);
          return JSON.stringify({
            readyState: document.readyState,
            canvas: count('canvas'),
            wrContent: content ? 1 : 0,
            wrTextLen: content ? (content.textContent || '').length : 0,
            restore: typeof window.__wrRestore,
            restoreProgress: typeof window.__wrRestoreProgress,
            hlMarks: count('mark.wr-hl'),
            noteMarks: count('[data-note], [data-hl-note]'),
            wrKeys: wrKeys
          });
        })()
        """
        web.evaluateJavaScript(script) { [weak self] result, error in
            guard let self else { return }
            self.probingCanvasDOM = false
            if let error {
                self.probedCanvasDOM = true
                WereadService.screenDiag(
                    "PDF canvas 探针失败: \(error.localizedDescription)"
                )
                return
            }
            let json = result as? String ?? "nil"
            // 页面还在加载时 canvas 可能尚未挂出，最多补探三次再下结论。
            if (json.contains("\"readyState\":\"loading\"")
                || json.contains("\"canvas\":0")),
               self.canvasProbeAttempts < 3 {
                DispatchQueue.main.asyncAfter(deadline: .now() + 1.0) {
                    self.probeCanvasDOMIfNeeded()
                }
                return
            }
            self.probedCanvasDOM = true
            WereadService.screenDiag(
                "PDF canvas 探针 \(json)"
            )
        }
    }

    /// 尺寸变化（旋转 / 分屏）时重设画布大小。
    ///
    /// 放大状态下 hosting.view 带 zoom transform，不能直接改 frame；
    /// 先回到 1x 再量尺寸，最后恢复原来的倍数。
    private func resizeCanvas(to size: CGSize) {
        let scale = scrollView.zoomScale
        let zoomed = scale > WereadPDFZoomLimits.minScale + 0.001
        if zoomed {
            scrollView.setZoomScale(WereadPDFZoomLimits.minScale, animated: false)
        }
        hosting.view.frame = CGRect(origin: .zero, size: size)
        scrollView.contentSize = size
        if zoomed {
            let restored = min(scale, WereadPDFZoomLimits.maxScale)
            scrollView.setZoomScale(restored, animated: false)
            requestedScale = restored
        } else {
            scrollView.contentOffset = .zero
            requestedScale = WereadPDFZoomLimits.minScale
        }
    }

    private func updateInteractionMode() {
        // 外层画布始终只认双指，避免抢走网页的单指滚动。
        scrollView.panGestureRecognizer.minimumNumberOfTouches = 2
        scrollView.panGestureRecognizer.maximumNumberOfTouches = 2
        // 网页滚动始终只认单指；双指全部让给外层的缩放 / 平移。
        nestedScrollView?.panGestureRecognizer.minimumNumberOfTouches = 1
        nestedScrollView?.panGestureRecognizer.maximumNumberOfTouches = 1
    }

    private static func findWebScrollView(in view: UIView) -> UIScrollView? {
        findWebView(in: view)?.scrollView
    }

    private static func findWebView(in view: UIView) -> WKWebView? {
        if let web = view as? WKWebView { return web }
        for sub in view.subviews {
            if let found = findWebView(in: sub) {
                return found
            }
        }
        return nil
    }
}

// MARK: - 主页发帖面板

/// 最近一次正文选句的缓存。放在 @State 里只改引用内容，不触发视图刷新；
/// 选句更新很频繁，不能让它把整个阅读页和 WebView 的 updateUIView 拖着重算。
private final class WereadShareSelection {
    var text = ""
    var chapterUid = 0
}

/// 一次待发送的草稿。id 用来把回调限定在本次请求上，超时兜底和真实
/// 回调不会互相覆盖。
private struct WereadShareRequest {
    let id = UUID()
    let accountKey: MicroBlogKey
    let text: String
}

/// 阅读页「主页」按钮弹出的轻量面板：选账号、看书名、改妙句、发送/取消。
/// 只是 sheet，阅读页和 WKWebView 都不销毁；发送交给 Flare 现有的
/// ComposePresenter，面板关闭即释放，不在阅读期间常驻发帖 presenter。
private struct WereadReaderShareSheet: View {
    let bookTitle: String
    /// 由阅读页传进来，只关闭当前 sheet；面板自己不持有 presentation 的
    /// dismiss，保证收尾路径不会误伤下层阅读页。
    let onClose: () -> Void

    /// 草稿只存在面板内：输入时只重算面板，不会带着阅读页和
    /// WKWebView 一起重算，键盘输入不会碰正文进度。
    @State private var draftText: String
    // 面板关掉就释放，不在阅读期间常驻账号 presenter。
    @StateObject private var accounts = KotlinPresenter(presenter: AccountsPresenter())
    @State private var selectedAccountKey: MicroBlogKey? = nil
    @State private var pendingSend: WereadShareRequest? = nil
    @State private var sendError: String? = nil

    init(bookTitle: String, initialText: String, onClose: @escaping () -> Void) {
        self.bookTitle = bookTitle
        self.onClose = onClose
        self._draftText = State(initialValue: initialText)
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Text("发到 Flare")
                    .font(.headline)
                Spacer()
                Button("取消") { onClose() }
                    .buttonStyle(.plain)
                    .foregroundStyle(.secondary)
                    .disabled(isSending)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)

            Divider()

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    accountSection
                    Divider()
                    quoteSection
                }
                // 发送期间锁住草稿输入和滚动：请求里已经带走了按下发送
                // 那一刻的文案，界面不能再改出和实际发送不一致的内容。
                .disabled(isSending)
                .padding(16)
            }

            Divider()

            VStack(spacing: 8) {
                if let sendError = sendError {
                    Text(sendError)
                        .font(.caption)
                        .foregroundStyle(.red)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                if isSending {
                    HStack(spacing: 8) {
                        ProgressView()
                        Text("正在发送…")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                Button(action: startSend) {
                    Text(isSending ? "发送中…" : "发送")
                        .font(.body.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .background(Color.accentColor.opacity(canSend ? 1 : 0.35))
                        .foregroundStyle(.white)
                        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
                .buttonStyle(.plain)
                .disabled(!canSend)
            }
            .padding(16)
        }
        .background(senderHost)
        .backportOnChange(of: accounts.state.accounts, initial: true) { _, _ in
            ensureSelectedAccount()
        }
        // 发送中禁止下滑关闭：面板一旦消失，这次回调就没人接，用户会
        // 误以为已经发出去了。等回调或超时兜底回来再恢复。
        .interactiveDismissDisabled(isSending)
    }

    private var isSending: Bool {
        pendingSend != nil
    }

    private var canSend: Bool {
        !isSending
            && selectedAccountKey != nil
            && !draftText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// 发送执行器只在这一条请求存在时创建，请求结束就随面板一起释放。
    @ViewBuilder
    private var senderHost: some View {
        if let request = pendingSend {
            WereadShareSender(accountKey: request.accountKey, text: request.text) { success in
                handleDispatched(request.id, success: success)
            }
            .frame(width: 0, height: 0)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
    }

    private func startSend() {
        guard let key = selectedAccountKey else { return }
        let text = draftText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return }
        sendError = nil
        pendingSend = WereadShareRequest(accountKey: key, text: text)
    }

    /// `success == true` 表示草稿已经交给 Flare 的发送队列（ComposePresenter
    /// 的 onDispatched 语义），最终网络结果由既有的 InAppNotification 提示。
    /// 这里只关掉面板本身；阅读页的 dismiss/nativeTarget 一律不碰。
    private func handleDispatched(_ requestID: UUID, success: Bool) {
        guard pendingSend?.id == requestID else { return }
        pendingSend = nil
        if success {
            onClose()
        } else {
            sendError = "发送没有完成：请确认该账号可以发帖、内容符合平台限制后重试。"
        }
    }

    private var accountItems: [AccountsStateAccountItem] {
        if case .success(let success) = onEnum(of: accounts.state.accounts) {
            return success.data.cast(AccountsStateAccountItem.self)
        }
        return []
    }

    private func ensureSelectedAccount() {
        guard selectedAccountKey == nil else { return }
        if case .success(let active) = onEnum(of: accounts.state.activeAccount) {
            selectedAccountKey = active.data.accountKey
            return
        }
        selectedAccountKey = accountItems.first?.account.accountKey
    }

    @ViewBuilder
    private var accountSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("选择账号")
                .font(.subheadline.weight(.semibold))
            if case .success = onEnum(of: accounts.state.accounts) {
                if accountItems.isEmpty {
                    Text("还没有登录 Flare 账号，请先到设置里登录。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } else {
                    ForEach(accountItems, id: \.account.accountKey) { item in
                        accountRow(item)
                    }
                }
            } else if case .error = onEnum(of: accounts.state.accounts) {
                Text("账号列表加载失败，请确认 Flare 已登录。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } else {
                HStack(spacing: 8) {
                    ProgressView()
                    Text("正在读取账号…")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    private func accountRow(_ item: AccountsStateAccountItem) -> some View {
        let isSelected = selectedAccountKey == item.account.accountKey
        return Button {
            selectedAccountKey = item.account.accountKey
        } label: {
            HStack(spacing: 10) {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(isSelected ? Color.accentColor : Color.secondary)
                VStack(alignment: .leading, spacing: 2) {
                    Text(accountTitle(item))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    Text(accountSubtitle(item))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(
                isSelected ? Color.accentColor.opacity(0.1) : Color.clear,
                in: RoundedRectangle(cornerRadius: 8, style: .continuous)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func accountTitle(_ item: AccountsStateAccountItem) -> String {
        if case .success(let profile) = onEnum(of: item.profile) {
            let name = profile.data.name.innerText
            if !name.isEmpty { return name }
            let handle = profile.data.handle.display
            if !handle.isEmpty { return handle }
        }
        return item.account.platformDisplayNameText.text
    }

    private func accountSubtitle(_ item: AccountsStateAccountItem) -> String {
        if case .success(let profile) = onEnum(of: item.profile) {
            let handle = profile.data.handle.display
            if !handle.isEmpty { return handle }
            return profile.data.key.id
        }
        return item.account.accountKey.id
    }

    @ViewBuilder
    private var quoteSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("书名")
                .font(.subheadline.weight(.semibold))
            Text("《\(bookTitle)》")
                .font(.body)
                .lineLimit(2)

            Text("妙句")
                .font(.subheadline.weight(.semibold))
                .padding(.top, 2)

            ZStack(alignment: .topLeading) {
                TextEditor(text: $draftText)
                    .font(.body)
                    // 面板整体在 ScrollView 里；TextEditor 必须给定高度，
                    // 否则 iOS 15 下没有确定尺寸，可能被压成一条缝。
                    .frame(height: 150)
                    .padding(4)
                    .overlay(
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .strokeBorder(Color.secondary.opacity(0.25), lineWidth: 1)
                    )
                if draftText.isEmpty {
                    Text("选一句正文，或在这里写下想发的内容…")
                        .font(.footnote)
                        .foregroundStyle(.tertiary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 12)
                        .allowsHitTesting(false)
                }
            }
        }
    }
}

/// 面板里的发送执行器：只负责把一条草稿交给 Flare 现成的 ComposePresenter。
/// 按请求创建、请求结束即释放，不把发帖 presenter 常驻到阅读页。
private struct WereadShareSender: View {
    let accountKey: MicroBlogKey
    let text: String
    let onDispatched: (Bool) -> Void

    @StateObject private var presenter: KotlinPresenter<ComposeState>
    @StateObject private var content: ComposeContentViewModel
    @State private var didStart = false
    @State private var didFinish = false

    private enum AccountSelection {
        case matched
        case mismatched
        case pending
    }

    init(
        accountKey: MicroBlogKey,
        text: String,
        onDispatched: @escaping (Bool) -> Void
    ) {
        self.accountKey = accountKey
        self.text = text
        self.onDispatched = onDispatched
        _presenter = StateObject(
            wrappedValue: KotlinPresenter<ComposeState>(
                presenter: ComposePresenter(
                    accountType: AccountType.Specific(accountKey: accountKey),
                    status: nil,
                    draftGroupId: nil,
                    suppressInitialText: true
                )
            )
        )
        // 正文只用于 makeComposeData；能不能发由 presenter 的 canSend 决定。
        _content = StateObject(wrappedValue: ComposeContentViewModel(text: text))
    }

    var body: some View {
        Color.clear
            .onAppear {
                // ComposePresenter 初始化时不带正文，这里补上，让它自己的
                // 文本校验从不可发送进入可发送。
                presenter.state.setText(value: text)
            }
            .backportOnChange(of: sendGate, initial: true) { _, gate in
                switch gate {
                case 1:
                    performSend()
                case 2:
                    finish(false)
                default:
                    break
                }
            }
            .task {
                // 账号不可发帖时 canSend 可能永远不为 true。到点收尾，
                // 不能让面板一直转圈、也不能把用户困在不能下滑的 sheet 里。
                try? await Task.sleep(nanoseconds: 12_000_000_000)
                guard !Task.isCancelled else { return }
                // 一旦 send 已经交给 ComposePresenter，就不能再按超时报失败：
                // 草稿可能已进发送队列，误报会让用户重试造成重复发帖。
                // 交给 onDispatched 的失败回调（账号不可发/准备失败）收尾。
                guard !didStart else { return }
                finish(false)
            }
    }

    /// 0 还不能发；1 已确认选中的就是用户点的那一个；2 账号资料已就绪
    /// 但不是它；3 仍在等账号/资料就绪。用 Int 让 backportOnChange 只在
    /// 判断真的变化时触发，账号资料逐条加载不会反复推进。
    private var sendGate: Int {
        guard presenter.state.canSend else { return 0 }
        switch checkSelectedAccount() {
        case .matched: return 1
        case .mismatched: return 2
        case .pending: return 3
        }
    }

    /// ComposePresenter 在指定账号不可发帖时可能回退到第一个可发帖账号，
    /// 发之前必须确认它选中的就是用户点的那一个，绝不发错账号。
    private func checkSelectedAccount() -> AccountSelection {
        guard case .success(let success) = onEnum(of: presenter.state.selectedUsers) else {
            return .pending
        }
        let users = (success.data as? NSArray)?.cast(UiState<UiProfile>.self) ?? []
        guard !users.isEmpty else { return .pending }
        var allLoaded = true
        for userState in users {
            guard case .success(let userSuccess) = onEnum(of: userState) else {
                allLoaded = false
                continue
            }
            let key = userSuccess.data.key
            if key.id == accountKey.id && key.host == accountKey.host {
                return .matched
            }
        }
        return allLoaded ? .mismatched : .pending
    }

    private func performSend() {
        guard !didStart, !didFinish else { return }
        didStart = true
        let data = content.makeComposeData(
            visibility: presenter.state.visibility,
            medias: [],
            sensitive: false,
            composeStatus: nil
        )
        presenter.state.send(data: data) { dispatched in
            finish(dispatched.boolValue)
        }
    }

    private func finish(_ success: Bool) {
        guard !didFinish else { return }
        didFinish = true
        // 从视图更新里同步改父级 state 会触发 SwiftUI 的
        // "modifying state during update"；挪到下一轮 runloop 再回调。
        DispatchQueue.main.async {
            onDispatched(success)
        }
    }
}


/// 听书播放器：系统 AVSpeechSynthesizer（AVFoundation 内置，无需联网，6S 可跑）。
/// 普通 class + 内部主线程派发，避免 Swift 并发标注引发编译问题；
/// 所有对 AVSpeechSynthesizer 的访问都在主线程。
final class WereadTTSPlayer: ObservableObject {
    static let shared = WereadTTSPlayer()

    @Published private(set) var isSpeaking = false
    @Published private(set) var isPaused = false

    /// 控制条是否显示：朗读中或暂停中都显示（暂停时用户能继续/停止）。
    var isActive: Bool { isSpeaking || isPaused }

    private let synthesizer = AVSpeechSynthesizer()
    private let delegate = WereadTTSDelegate()
    /// 当前这条 utterance。快速重读时用来忽略上一条的 didCancel，
    /// 避免把新朗读的状态 / 音频会话误清掉。
    private var activeUtterance: AVSpeechUtterance?
    /// 是否已把音频会话切到 .playback（忽略静音键）。由共享管理器做引用计数。
    private var holdsAudioSession = false

    private init() {
        synthesizer.delegate = delegate
        // 朗读状态变化回主线程更新 UI（delegate 回调可能在内部队列）。
        delegate.onState = { [weak self] speaking, paused, utterance in
            DispatchQueue.main.async {
                guard let self = self else { return }
                // 旧 utterance 被顶掉时的 didCancel 不处理，否则会把新朗读
                // 刚设好的状态和音频会话清掉。
                if !speaking, let utterance = utterance, let active = self.activeUtterance,
                   utterance !== active {
                    return
                }
                self.isSpeaking = speaking
                self.isPaused = paused
                if speaking {
                    self.acquireAudioSession()
                } else if !paused {
                    self.releaseAudioSession()
                }
            }
        }
    }

    /// 从当前位置朗读所选文字。重复点会先停掉旧的再读新的。
    func speak(_ text: String) {
        DispatchQueue.main.async {
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return }
            // 关键修复：App 启动时把全局音频会话固定成 .ambient（尊重静音拨片）。
            // TTS 若留在 .ambient，只要手机静音键打开就完全没声，用户就会以为
            // 「点了没用」。朗读前借共享管理器切到 .playback（忽略静音键，和
            // 微信读书一致），读完 / 停止再归还，不长期占用、不影响别的音频。
            self.acquireAudioSession()
            if self.synthesizer.isSpeaking {
                self.synthesizer.stopSpeaking(at: .immediate)
            }
            let utterance = AVSpeechUtterance(string: trimmed)
            utterance.voice = AVSpeechSynthesisVoice(language: "zh-CN")
                ?? AVSpeechSynthesisVoice(language: "zh")
            utterance.rate = AVSpeechUtteranceDefaultSpeechRate
            self.activeUtterance = utterance
            self.synthesizer.speak(utterance)
            self.isSpeaking = true
            self.isPaused = false
        }
    }

    /// 暂停 / 继续切换。
    func togglePause() {
        DispatchQueue.main.async {
            if self.synthesizer.isPaused {
                self.synthesizer.continueSpeaking()
                self.isPaused = false
                self.isSpeaking = true
            } else if self.synthesizer.isSpeaking {
                self.synthesizer.pauseSpeaking(at: .immediate)
                self.isPaused = true
            }
        }
    }

    /// 停止并清理状态。
    func stop() {
        DispatchQueue.main.async {
            if self.synthesizer.isSpeaking || self.synthesizer.isPaused {
                self.synthesizer.stopSpeaking(at: .immediate)
            }
            self.activeUtterance = nil
            self.isSpeaking = false
            self.isPaused = false
            self.releaseAudioSession()
        }
    }

    /// 切到可无视静音键的 .playback（幂等；共享管理器内部引用计数）。
    private func acquireAudioSession() {
        guard !holdsAudioSession else { return }
        holdsAudioSession = true
        Task { @MainActor in AudioSessionManager.shared.beginPlayback() }
    }

    /// 归还 .playback（幂等）。
    private func releaseAudioSession() {
        guard !holdsAudioSession else { return }
        holdsAudioSession = false
        Task { @MainActor in AudioSessionManager.shared.endPlayback() }
    }
}

/// AVSpeechSynthesizer 的回调桥：把开始/结束/暂停/继续连同 utterance 一起回传，
/// 供播放器区分「当前这条」和「被顶掉的旧这条」。
final class WereadTTSDelegate: NSObject, AVSpeechSynthesizerDelegate {
    var onState: ((Bool, Bool, AVSpeechUtterance?) -> Void)?

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer,
                           didStart utterance: AVSpeechUtterance) {
        onState?(true, false, utterance)
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer,
                           didFinish utterance: AVSpeechUtterance) {
        onState?(false, false, utterance)
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer,
                           didCancel utterance: AVSpeechUtterance) {
        onState?(false, false, utterance)
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer,
                           didPause utterance: AVSpeechUtterance) {
        onState?(true, true, utterance)
    }

    func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer,
                           didContinue utterance: AVSpeechUtterance) {
        onState?(true, false, utterance)
    }
}
