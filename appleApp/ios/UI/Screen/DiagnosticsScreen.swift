import FlareAppleUI
import SwiftUI
import UIKit

/// 通用诊断导出页：一次抓透微信读书 / 小红书 / Instagram / 微博转发 / 画中画并存状态。
/// 用户复现问题后进来点「抓当前状态快照」和「导出诊断 zip」，
/// 把整个 zip 分享给开发者即可，不用 Mac、不用抓系统日志、不用每个 bug 出一个专项包。
struct DiagnosticsScreen: View {
    @ObservedObject private var weread = WereadStore.shared
    @State private var reportText: String = ""
    @State private var sharedFile: SharedFile?
    @State private var copied = false
    /// 非 nil 时表示后台正在采集 / 导出，按钮禁用并显示进度，避免重复点导致排队。
    @State private var busyText: String?
    @State private var exportError: String?
    @State private var selectedBookID: String = ""

    private struct SharedFile: Identifiable {
        let id = UUID()
        let url: URL
    }

    var body: some View {
        List {
            Section {
                Text("先在 App 里复现一次（微读翻一章 / 小红书点开笔记看评论 / Instagram 刷新并点赞 / 微博连续转发两次 / 开画中画同时播视频），再回来导出。zip 含五个模块的状态、请求状态码、错误原文与设备/PiP 环境；cookie、token 已脱敏，成功响应体不落盘。诊断包不含笔记正文，笔记可在下方单独导出为临时 Markdown。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            Section {
                if let busyText {
                    HStack(spacing: 8) {
                        ProgressView()
                        Text(busyText)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                Button {
                    Task { await captureOnly() }
                } label: {
                    Label("抓当前状态快照", systemImage: "camera.viewfinder")
                }
                .disabled(busyText != nil)
                Button {
                    Task { await captureAndExportZip() }
                } label: {
                    Label("导出诊断 zip（推荐）", systemImage: "square.and.arrow.up")
                }
                .disabled(busyText != nil)
                Button {
                    Task { await exportTextOnly() }
                } label: {
                    Label("只导出文本（txt）", systemImage: "doc.text")
                }
                .disabled(busyText != nil)
                Button {
                    Task { await copyReport() }
                } label: {
                    Label(
                        copied ? "已复制" : "复制报告全文",
                        systemImage: copied ? "checkmark.circle" : "doc.on.doc"
                    )
                }
                .disabled(busyText != nil)
                Button(role: .destructive) {
                    Task { await clearRecords() }
                } label: {
                    Label("清空本轮记录", systemImage: "trash")
                }
                .disabled(busyText != nil)
            } header: {
                Text("导出")
            } footer: {
                Text("zip 内含 README / report / device / weread / xhs / instagram / weibo / pip-system 八个文本文件；zip 写入失败会自动改导出 txt。")
                    .font(.caption2)
            }

            Section {
                if weread.books.isEmpty {
                    Text("书架为空：先到「微信读书」页登录并刷新书架，再回来导出笔记。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                } else {
                    Picker(
                        "选择书",
                        selection: Binding(
                            get: { selectedBook?.id ?? "" },
                            set: { selectedBookID = $0 }
                        )
                    ) {
                        ForEach(weread.books) { book in
                            Text(book.title.isEmpty ? book.id : book.title).tag(book.id)
                        }
                    }
                    Button {
                        Task { await exportSelectedNotes() }
                    } label: {
                        Label("导出所选书笔记（Markdown）", systemImage: "doc.richtext")
                    }
                    .disabled(busyText != nil || selectedBook == nil)
                    if let book = selectedBook {
                        Text("将拉取《\(book.title)》的云端划线 + 想法，按书名 / 章节 / 原文 / 想法导出。只写临时文件，分享后可清，不建本地笔记库。")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
            } header: {
                Text("导出笔记")
            }

            Section {
                ScrollView {
                    Text(reportText.isEmpty ? (busyText == nil ? "本轮暂无记录" : "正在采集…") : reportText)
                        .font(.system(size: 11, design: .monospaced))
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .frame(maxHeight: 320)
            } header: {
                Text("报告预览（可直接截图给开发者）")
            }
        }
        .navigationTitle("诊断报告")
        .task { await captureOnly() }
        .onChange(of: weread.books.count) { _ in ensureSelectedBook() }
        .sheet(item: $sharedFile) { file in
            IGShareSheet(items: [file.url])
        }
        .alert(
            "导出失败",
            isPresented: Binding(
                get: { exportError != nil },
                set: { if !$0 { exportError = nil } }
            )
        ) {
            Button("好", role: .cancel) { exportError = nil }
        } message: {
            Text(exportError ?? "未知错误")
        }
    }

    private var selectedBook: WereadBook? {
        weread.books.first { $0.id == selectedBookID } ?? weread.books.first
    }

    private func ensureSelectedBook() {
        if !weread.books.contains(where: { $0.id == selectedBookID }) {
            selectedBookID = weread.books.first?.id ?? ""
        }
    }

    private func captureOnly() async {
        guard busyText == nil else { return }
        busyText = "正在采集快照…"
        defer { busyText = nil }
        ensureSelectedBook()
        reportText = await FlareDiagnostics.shared.captureSnapshot()
    }

    private func captureAndExportZip() async {
        guard busyText == nil else { return }
        busyText = "正在采集并生成诊断包…"
        defer { busyText = nil }
        reportText = await FlareDiagnostics.shared.captureSnapshot()
        do {
            let url = try await FlareDiagnostics.shared.exportZip()
            sharedFile = SharedFile(url: url)
        } catch {
            // zip 失败退回 txt；两个都失败才弹出错误。
            do {
                let url = try await FlareDiagnostics.shared.exportFileURL()
                sharedFile = SharedFile(url: url)
            } catch let textError {
                exportError = "诊断 zip 与 txt 都导出失败：\(error.localizedDescription)；\(textError.localizedDescription)"
            }
        }
    }

    private func exportTextOnly() async {
        guard busyText == nil else { return }
        busyText = "正在生成文本…"
        defer { busyText = nil }
        do {
            let url = try await FlareDiagnostics.shared.exportFileURL()
            sharedFile = SharedFile(url: url)
        } catch {
            exportError = error.localizedDescription
        }
    }

    private func copyReport() async {
        guard busyText == nil else { return }
        busyText = "正在整理报告…"
        defer { busyText = nil }
        // 剪贴板可能跨 App / 跨设备同步，只复制落盘安全版（无响应体、无笔记正文）。
        UIPasteboard.general.string = await FlareDiagnostics.shared.exportText()
        copied = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { copied = false }
    }

    private func clearRecords() async {
        guard busyText == nil else { return }
        busyText = "正在清空…"
        defer { busyText = nil }
        FlareDiagnostics.shared.clear()
        reportText = await FlareDiagnostics.shared.currentReport()
    }

    private func exportSelectedNotes() async {
        guard busyText == nil, let book = selectedBook else { return }
        busyText = "正在拉取《\(book.title)》的云端笔记…"
        defer { busyText = nil }
        do {
            let result = try await FlareDiagnostics.shared.exportNotesFile(
                bookId: book.id,
                title: book.title,
                author: book.author
            )
            sharedFile = SharedFile(url: result.url)
            reportText = await FlareDiagnostics.shared.currentReport()
        } catch {
            exportError = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
        }
    }
}
