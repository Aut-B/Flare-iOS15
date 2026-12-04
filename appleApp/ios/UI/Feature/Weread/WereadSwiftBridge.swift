import Foundation
import KotlinSharedUI

/// 判断「当前线程是否正在执行 `DispatchQueue.main` 上的任务」。
///
/// `Thread.isMainThread` 只看 pthread 主线程；在 LiveContainer 这类侧载环境里，
/// guest App 的主队列可能被绑定到非 main 线程——此时 `Thread.isMainThread` 为
/// false，但当前队列其实就是 main，再去做 `DispatchQueue.main.sync` 会命中
/// libdispatch「对已持有队列做 sync」的重入断言，直接 SIGTRAP（15PM 主页
/// root-render 崩溃即此）。在 main 队列上挂一个 specific，用 `getSpecific`
/// 就能可靠认出「已在 main 队列」，从而走直接调用、不再做同步等待。
enum MainQueueProbe {
    private static let key = DispatchSpecificKey<Bool>()

    /// 必须在主队列上（`FlareApp.init`）调用一次。
    static func install() {
        DispatchQueue.main.setSpecific(key: key, value: true)
    }

    static var isOnMainQueue: Bool {
        DispatchQueue.getSpecific(key: key) == true
    }
}

/// 把「设置 → 账号 → 添加」里登录到的微信读书 cookie 交给 `WereadStore`。
///
/// 微信读书的书架是原生页面，Kotlin 侧只负责让它能在实例列表里被搜到、
/// 能走完登录流程。登录成功后 cookie 落到 `WereadStore` 存的同一个 key 上，
/// 书架页立刻就能用 —— 和走 `WereadLoginView` 扫码的效果完全一致。
final class WereadSwiftBridge: NSObject, WeReadBridge {
    func adopt(cookie: String) -> Bool {
        // 只要当前已经在 main 队列上（main 线程，或 LiveContainer 的等效主队列线程），
        // 就直接调；绝不对「本线程已持有」的 main 队列再做一次 sync。
        if Thread.isMainThread || MainQueueProbe.isOnMainQueue {
            return WereadStore.shared.adopt(cookieHeader: cookie)
        }
        var accepted = false
        DispatchQueue.main.sync {
            accepted = WereadStore.shared.adopt(cookieHeader: cookie)
        }
        return accepted
    }
}