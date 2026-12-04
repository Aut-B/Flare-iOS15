import Foundation
import KotlinSharedUI

/// 把「设置 → 账号 → 添加」里登录到的微信读书 cookie 交给 `WereadStore`。
///
/// 微信读书的书架是原生页面，Kotlin 侧只负责让它能在实例列表里被搜到、
/// 能走完登录流程。登录成功后 cookie 落到 `WereadStore` 存的同一个 key 上，
/// 书架页立刻就能用 —— 和走 `WereadLoginView` 扫码的效果完全一致。
final class WereadSwiftBridge: NSObject, WeReadBridge {
    /// 任意线程直接调 `WereadStore.adopt`，不阻塞、不同步主队列。
    ///
    /// `WereadStore.adopt` 只做 `UserDefaults.set`（线程安全）+ 把 @Published 的
    /// 刷新 `DispatchQueue.main.async` 出去，从任何线程直接调都安全。之前那层
    /// `DispatchQueue.main.sync` 在 LiveContainer（guest App 跑在非标准的主队列/
    /// 线程绑定下）会在「当前线程持有主队列、但线程本身不是 main 线程」时命中
    /// libdispatch 的 `dispatch_sync called on queue already owned by current thread`
    /// 断言，直接 SIGTRAP —— 15PM 主页 root-render 崩溃即它。这里彻底去掉同步等待，
    /// 同时标 nonisolated，避免 Swift 6 默认 MainActor 隔离在 Kotlin 跨线程调用时
    /// 再插一层隔离检查。
    nonisolated func adopt(cookie: String) -> Bool {
        WereadStore.shared.adopt(cookieHeader: cookie)
    }
}
