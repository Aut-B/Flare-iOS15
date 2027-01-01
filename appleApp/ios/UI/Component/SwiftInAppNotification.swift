import FlareAppleCore
import KotlinSharedUI
import Drops
import Foundation
import SwiftUI

/// 微博写操作（转发 / 评论 / 发博）的最近一次时间，用于诊断「操作频繁」。
/// 服务端限频是按时间间隔判的，报告里带上「距上次 X 秒」就能一眼确认是不是
/// 短时间连续转发触发的风控，而不是客户端一次点击发了两次请求。
private final class WeiboWriteTiming {
    static let shared = WeiboWriteTiming()
    private let lock = NSLock()
    private var last: Date?
    func mark() -> String {
        lock.lock()
        defer { lock.unlock() }
        let now = Date()
        let gap: String
        if let last {
            gap = String(format: "距上次 %.1f 秒", now.timeIntervalSince(last))
        } else {
            gap = "本轮首次"
        }
        last = now
        return gap
    }
    func reset() {
        lock.lock(); last = nil; lock.unlock()
    }
}

struct LoginExpiredToast: Identifiable {
    let id = UUID()
    let accountKey: MicroBlogKey
    let platformId: String
}

final class SwiftInAppNotification: InAppNotification {
    private init() {}
    static let shared = SwiftInAppNotification()
    var onRelogin: ((LoginExpiredToast) -> Void)?
    
    func onError(message: Message, throwable: KotlinThrowable) {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            switch message {
            case .compose:
                // 把微博/服务端返回的真实原因带出来（比如「重复转发」「操作频繁」），
                // 否则用户只看到「发送失败」，无法判断是客户端还是账号被限流。
                let detail = throwable.message?.trimmingCharacters(in: .whitespacesAndNewlines)
                let gap = WeiboWriteTiming.shared.mark()
                let kind = String(describing: type(of: throwable))
                let raw = detail ?? "(无信息)"
                FlareDiagnostics.shared.record(
                    .weibo, "ERR",
                    "写操作失败 · \(gap) · 原因: \(raw)"
                )
                // 发帖（含 Mastodon / Misskey / X）单独记一条：带异常类名 + 原文。
                // 原文里通常就含 endpoint / HTTP 状态码 / NSURLError 码（如 -1200 / -1001），
                // 用它定位"发不出去"到底落在：网络/代理、token 失效、还是接口/附件被拒。
                FlareDiagnostics.shared.record(
                    .compose, "ERR",
                    "发帖失败 · \(gap) · 异常类=\(kind) · 原文: \(raw)"
                )
                Drops.show(
                    .init(
                        title: .init(localized: "notification_compose_error"),
                        subtitle: (detail?.isEmpty == false) ? Self.friendlyComposeError(raw) : nil,
                        subtitleNumberOfLines: 3,
                        icon: UIImage(fontAwesome: .circleExclamation),
                        duration: .seconds(5)
                    )
                )
            case .loginExpired:
                if let expiredError = throwable as? LoginExpiredException {
                    let toast = LoginExpiredToast(
                        accountKey: expiredError.accountKey,
                        platformId: expiredError.platformId
                    )
                    Drops.show(
                        .init(
                            title: String(localized: "login_expired", defaultValue: "Login session expired"),
                            subtitle: "\(expiredError.accountKey)",
                            subtitleNumberOfLines: 1,
                            icon: UIImage(fontAwesome: .circleExclamation),
                            action: .init(icon: UIImage(fontAwesome: .arrowsRotate)) { [weak self] in
                                Drops.hideCurrent()
                                self?.onRelogin?(toast)
                            },
                            duration: .seconds(5)
                        )
                    )
                } else {
                    Drops.show(.init(stringLiteral: .init(localized: "notification_login_expired")))
                }
            case .plugin:
                Drops.show(
                    .init(
                        title: String(
                            localized: "plugin_operation_failed",
                            defaultValue: "The plugin operation failed. Try again or restart Flare."
                        ),
                        icon: UIImage(fontAwesome: .circleExclamation)
                    )
                )
            case .accountEdit:
                Drops.show(
                    .init(
                        title: String(
                            localized: "notification_account_edit_error",
                            defaultValue: "Failed to update profile"
                        ),
                        icon: UIImage(fontAwesome: .circleExclamation)
                    )
                )
            }
        }
    }

    func onProgress(message: Message, progress: Int32, total: Int32) {
        
    }

    func onSuccess(message: Message) {
        DispatchQueue.main.async {
            switch message {
            case .compose:
                let gap = WeiboWriteTiming.shared.mark()
                FlareDiagnostics.shared.record(.weibo, "RES", "写操作成功 · \(gap)")
                FlareDiagnostics.shared.record(.compose, "RES", "发帖成功 · \(gap)")
                Drops.show(
                    .init(
                        title: .init(localized: "notification_compose_success"),
                        icon: UIImage(fontAwesome: .circleCheck)
                    )
                )
            case .loginExpired:
                // do nothing
                break
            case .plugin:
                // Only plugin failures are surfaced globally.
                break
            case .accountEdit:
                Drops.show(
                    .init(
                        title: String(
                            localized: "notification_account_edit_success",
                            defaultValue: "Profile updated"
                        ),
                        icon: UIImage(fontAwesome: .circleCheck)
                    )
                )
            }
        }
    }

    /// 把发帖失败的底层异常原文翻译成用户能懂的文案；原始错误仍完整写进诊断（.compose 段）。
    private static func friendlyComposeError(_ raw: String) -> String {
        // 已经是 App 侧生成的中文原因（如 Misskey 上传预校验/上传失败），直接透传/轻度改写，别再被下面的通用规则吞掉。
        if raw.contains("图片过大") { return raw }
        if raw.contains("图片上传失败") { return "图片上传失败，可尝试删掉图片只发文字后重试" }
        if raw.contains("未返回 fileId") { return "图片上传失败（服务端未返回文件ID）" }
        let m = raw.lowercased()
        if m.contains("nsurlerrordomain") || m.contains("-1200") || m.contains("-1001")
            || m.contains("-1009") || m.contains("-1005") || m.contains("secure connection")
            || m.contains("tls") || m.contains("timed out") || m.contains("network connection")
            || m.contains("网络连接") || m.contains("代理") {
            return "网络/代理连接被中断，可尝试关闭代理后重试"
        }
        if m.contains("413") { return "图片过大被服务器拒绝，请换小图或在实例允许范围内重试" }
        if m.contains("403") { return "没有上传权限（可能登录 token 缺 write:drive），请重新登录该账号" }
        if m.contains("401") || m.contains("unauthorized") || m.contains("invalid token")
            || m.contains("authentication") || m.contains("token expired") {
            return "登录态可能失效，请重新登录该账号"
        }
        if m.contains("422") || m.contains("413") || m.contains("media") || m.contains("upload")
            || m.contains("file") {
            return "内容或附件被服务端拒绝（可能是图片上传失败）"
        }
        return "发送失败，请重试（详细原因见诊断）"
    }
}
