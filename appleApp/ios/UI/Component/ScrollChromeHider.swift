import UIKit

/// 主页「下滑隐藏顶栏+底栏、上滑再出现」——单层控制版（v2）。
///
/// v1 失败的根因：直接改 `UINavigationBar.transform/alpha` 与 SwiftUI/NavigationBackport
/// 的每帧布局互相抢（系统把 transform 重置回 identity）→ 6S 连续布局卡死、15PM 顶栏
/// 半隐半现与正文叠画出的「重影」。
///
/// v2 做法（单层 + 原生）：
/// - 顶栏：打开 `UINavigationController.hidesBarsOnSwipe`。这是 UIKit 原生能力，自己把
///   导航栏整体移出渲染树、无双层合成、无自绘动画、无每帧布局，且上滑/下滑方向天然正确。
/// - 底栏：跟随顶栏可见性，把 `UITabBar` 用 `isHidden` 从渲染树摘掉（不叠画、不参与合成）；
///   顶栏被隐藏→底栏隐藏，顶栏恢复→底栏恢复。
/// - 滚动回调里只读一个 `isNavigationBarHidden` 布尔并仅在变化时改一次 isHidden，
///   不做任何每帧 layout / 动画 / 重建 → 6S 不掉帧。
/// - 仅在手机端、仅主页时间线激活；离开主页立即关闭并复位，不误伤阅读页/其它页。
@MainActor
final class ScrollChromeHider {
    static let shared = ScrollChromeHider()

    /// 顶栏显隐变化广播：value=userInfo["hidden"]: Bool。供浮层内胶囊等跟随显隐。
    static let visibilityChanged = Notification.Name("ScrollChromeHider.visibilityChanged")

    /// 只读：当前顶栏是否隐藏（供外部轻量查询，不做每帧轮询）。
    var isChromeHidden: Bool { navController?.isNavigationBarHidden ?? false }

    private weak var owner: UIViewController?
    private weak var navController: UINavigationController?
    private weak var tabBar: UITabBar?

    private init() {}

    private var isSupported: Bool {
        UIDevice.current.userInterfaceIdiom == .phone
    }

    // MARK: - Lifecycle

    /// 主页时间线出现：打开原生顶栏自动隐藏，并把底栏复位为可见。
    func activate(owner: UIViewController) {
        if let current = activeOwner(), current !== owner {
            deactivate(owner: current)
        }
        guard isSupported else { return }
        self.owner = owner
        let nav = owner.navigationController
        navController = nav
        tabBar = owner.tabBarController?.tabBar
        nav?.setNavigationBarHidden(false, animated: false)
        tabBar?.isHidden = false
        // 原生「滚动隐藏导航栏」：UIKit 内部处理，零自绘、零每帧布局。
        nav?.hidesBarsOnSwipe = true
        // 首次进入：布局尚未完成时若立刻发生滚动，可能被 hidesBarsOnSwipe 抓住而定格在
        // 隐藏态（用户报「第一次进去上滑就卡死，重进又好了」）。下一拍强制复位为可见。
        DispatchQueue.main.async { [weak self] in
            self?.showChrome()
        }
    }

    /// 离开主页（push 详情、切 tab、消失）：关闭自动隐藏并把顶/底栏复位为可见。
    func deactivate(owner: UIViewController) {
        guard activeOwner() === owner else { return }
        navController?.hidesBarsOnSwipe = false
        navController?.setNavigationBarHidden(false, animated: false)
        tabBar?.isHidden = false
        self.owner = nil
        navController = nil
        tabBar = nil
    }

    /// 旋转等布局变化：复位为可见（避免残留隐藏态）。
    func reset(owner: UIViewController) {
        guard activeOwner() === owner else { return }
        navController?.setNavigationBarHidden(false, animated: false)
        tabBar?.isHidden = false
    }

    /// 强制顶/底栏复位为可见：回顶、刷新完成时调用，不依赖 hidesBarsOnSwipe 当前状态，
    /// 避免「回顶/刷新后卡在隐藏态、什么都点不了」。
    func showChrome() {
        navController?.setNavigationBarHidden(false, animated: false)
        tabBar?.isHidden = false
    }

    /// 滚动/滑动结束时同步一次底栏可见性（只在可见性变化时改一次 isHidden）。
    func syncTabBarWithNavigationBar() {
        guard let nav = navController, let bar = tabBar else { return }
        let shouldHide = nav.isNavigationBarHidden
        if bar.isHidden != shouldHide {
            bar.isHidden = shouldHide
        }
        // 广播当前显隐（仅在变化时意义重大，但发送成本极低）；供浮层内胶囊跟随隐藏/恢复。
        NotificationCenter.default.post(
            name: Self.visibilityChanged,
            object: nil,
            userInfo: ["hidden": shouldHide]
        )
    }

    private func activeOwner() -> UIViewController? { owner }
}
