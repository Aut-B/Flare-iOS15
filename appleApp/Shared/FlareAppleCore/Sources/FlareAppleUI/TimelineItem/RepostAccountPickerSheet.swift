import SwiftUI
import KotlinSharedUI
import FlareAppleCore

/// 「用哪个账号转发」弹层：列出所有已登录的毛象/Misskey 账号，每个账号可转发/取消转发。
/// 依赖共享层 `StatusManageActions.reblogableAccounts` + `reblogAs(accountType,url,reblogged)`。
public struct RepostAccountPickerSheet: View {
    private let statusUrl: String
    private let onClose: () -> Void

    @State private var isLoading = true
    @State private var accounts: [ReblogAccountRow] = []
    @State private var loadError: String?
    @State private var rows: [String: RowState] = [:]

    private enum RowState: Equatable {
        case idle
        case working
        case reblogged
        case failed(String)
    }

    public init(statusUrl: String, onClose: @escaping () -> Void) {
        self.statusUrl = statusUrl
        self.onClose = onClose
    }

    public var body: some View {
        NavigationView {
            Group {
                if isLoading {
                    ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if let loadError {
                    VStack(spacing: 10) {
                        Image(systemName: "exclamationmark.circle").font(.system(size: 26)).foregroundStyle(.secondary)
                        Text(loadError).font(.footnote).multilineTextAlignment(.center).foregroundStyle(.secondary)
                    }
                    .padding(24)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else if accounts.isEmpty {
                    Text("没有可用于转发的已登录毛象 / Misskey 账号")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(24)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                } else {
                    List {
                        ForEach(Array(accounts.enumerated()), id: \.offset) { _, account in
                            row(account)
                        }
                    }
                }
            }
            .navigationTitle(Text("用哪个账号转发"))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button { onClose() } label: { Text("关闭") }
                }
            }
        }
        .onAppear(perform: load)
        #if os(iOS)
        .navigationViewStyle(.stack)
        #endif
    }

    @ViewBuilder
    private func row(_ account: ReblogAccountRow) -> some View {
        let key = accountKeyString(account)
        let isMisskey = (account.platformId.lowercased() == "misskey")
        let state = rows[key] ?? .idle
        let reblogged: Bool = { if case .reblogged = state { return true } else { return false } }()

        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 10) {
                avatar(account)
                    .frame(width: 36, height: 36)
                    .clipShape(Circle())
                VStack(alignment: .leading, spacing: 2) {
                    Text(account.displayName).font(.body).lineLimit(1)
                    Text("@" + account.handle + " · " + account.platformName)
                        .font(.caption2).foregroundStyle(.secondary).lineLimit(1).truncationMode(.middle)
                }
                Spacer()
                actionButton(account: account, key: key, isMisskey: isMisskey, reblogged: reblogged, state: state)
            }
            if case .failed(let message) = state {
                Text(message).font(.caption2).foregroundStyle(.red)
            } else if reblogged && isMisskey {
                Text("Misskey 暂不支持取消转发").font(.caption2).foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 2)
    }

    @ViewBuilder
    private func avatar(_ account: ReblogAccountRow) -> some View {
        if let urlString = account.avatarUrl, let url = URL(string: urlString) {
            AsyncImage(url: url) { image in
                image.resizable().scaledToFill()
            } placeholder: {
                Image(systemName: "person.crop.circle").resizable().foregroundStyle(.secondary)
            }
        } else {
            Image(systemName: "person.crop.circle").resizable().foregroundStyle(.secondary)
        }
    }

    @ViewBuilder
    private func actionButton(account: ReblogAccountRow, key: String, isMisskey: Bool, reblogged: Bool, state: RowState) -> some View {
        if case .working = state {
            ProgressView()
        } else if reblogged {
            Button("取消转发") {
                if isMisskey { return }
                perform(account, reblogged: true)
            }
            .buttonStyle(.bordered)
            .disabled(isMisskey)
        } else {
            Button("转发") { perform(account, reblogged: false) }
                .buttonStyle(.borderedProminent)
        }
    }

    private func load() {
        guard isLoading else { return }
        StatusManageActions.shared.reblogableAccounts { list in
            DispatchQueue.main.async {
                isLoading = false
                accounts = (list as? [ReblogAccountRow]) ?? []
            }
        }
    }

    private func perform(_ account: ReblogAccountRow, reblogged: Bool) {
        let key = accountKeyString(account)
        rows[key] = .working
        let accountType = AccountType.Specific(accountKey: account.accountKey)
        StatusManageActions.shared.reblogAs(accountType: accountType, url: statusUrl, reblogged: reblogged) { error in
            DispatchQueue.main.async {
                if let error, !error.isEmpty {
                    rows[key] = .failed(Self.friendly(error))
                } else {
                    rows[key] = .reblogged
                }
            }
        }
    }

    private func accountKeyString(_ account: ReblogAccountRow) -> String {
        account.accountKey.id + "@" + account.accountKey.host
    }

    private static func friendly(_ raw: String) -> String {
        let m = raw.lowercased()
        if m.contains("登录") || m.contains("401") || m.contains("token") || m.contains("unauthorized") {
            return "该账号登录已失效，请重新登录"
        }
        if m.contains("看不到") || m.contains("not found") || m.contains("解析") || m.contains("server") {
            return "这个账号的服务器看不到这条帖子"
        }
        if m.contains("限制") || m.contains("visibility") || m.contains("私信") || m.contains("关注者") || m.contains("renoteable") {
            return "作者限制了转发"
        }
        return "转发失败，请重试（详情见诊断）"
    }
}
