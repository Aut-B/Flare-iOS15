import Foundation
import KotlinSharedUI

/// main 队列探针（保留：FlareApp.init 会 install；本身无害，供需要判断“已在 main 队列”处使用）。
enum MainQueueProbe {
    private static let key = DispatchSpecificKey<Bool>()
    static func install() { DispatchQueue.main.setSpecific(key: key, value: true) }
    static var isOnMainQueue: Bool { DispatchQueue.getSpecific(key: key) == true }
}

/// 把「设置 → 账号 → 添加」里登录到的微信读书 cookie 交给 `WereadStore`。
///
/// 微信读书的书架是原生页面，Kotlin 侧只负责让它能在实例列表里被搜到、
/// 能走完登录流程。登录成功后 cookie 落到 `WereadStore` 存的同一个 key 上，
/// 书架页立刻就能用 —— 和走 `WereadLoginView` 扫码的效果完全一致。
///
/// 关键：本方法是 ObjC 协议 `WeReadBridge` 的实现，Kotlin 会从任意线程/协程上下文
/// 直接调用它。工程开着 `-default-isolation=MainActor`，若在此**同步**触达
/// `WereadStore`（@MainActor），编译器会插入 `MainActor.assumeIsolated`；在
/// LiveContainer 下主 dispatch 队列不绑定进程 main 线程时该校验失败 →
/// libswift_Concurrency → libdispatch 断言 → SIGTRAP（15PM 主页 root-render 崩溃即此）。
/// 所以这里把方法标 `nonisolated`，只做纯字符串校验，真正的落库丢到 main 异步执行，
/// 不同步触达任何 @MainActor 成员。
final class WereadSwiftBridge: NSObject, WeReadBridge {
    nonisolated func adopt(cookie: String) -> Bool {
        var text = cookie.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.lowercased().hasPrefix("cookie:") {
            text = String(text.dropFirst("cookie:".count))
        }
        let header = text
            .replacingOccurrences(of: "\r\n", with: "; ")
            .replacingOccurrences(of: "\n", with: "; ")
            .replacingOccurrences(of: "\r", with: "; ")
            .trimmingCharacters(in: CharacterSet(charactersIn: "; "))
        // 纯校验：wr_vid（账号）与 wr_skey（会话）都必须有非空值才认。
        var hasUserId = false
        var hasSession = false
        for part in header.split(separator: ";") {
            let pieces = part.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            guard pieces.count == 2 else { continue }
            let name = pieces[0].trimmingCharacters(in: .whitespacesAndNewlines)
            let value = pieces[1].trimmingCharacters(in: .whitespacesAndNewlines)
            guard !value.isEmpty else { continue }
            if name == "wr_vid" { hasUserId = true }
            if name == "wr_skey" { hasSession = true }
        }
        guard hasUserId && hasSession else { return false }
        // 落库在主线程做（@Published 刷新需要主线程）；这里只异步派发，不同步等待。
        DispatchQueue.main.async {
            _ = WereadStore.shared.adopt(cookieHeader: cookie)
        }
        return true
    }
}