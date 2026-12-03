import UIKit

/// 主页「下滑隐藏顶栏+底栏、上滑再出现」的 UIKit 实现。
///
/// 设计约束（6S / iOS 15 低性能）：
/// - 只改 `transform`（位移）与 `alpha`（透明度），走图层合成，不触发重绘/布局；
/// - 只在方向上跨过阈值时切换一次状态，滚动每一帧只做一个减法比较（节流）；
/// - 仅在手机端生效，仅在主页时间线激活，离开主页立即复位，避免误伤阅读页/其它页。
///
/// 触发源复用主页时间线已有的 `UIScrollViewDelegate.scrollViewDidScroll`（不另起一套监听）。
@MainActor
final class ScrollChromeHider {
    static let shared = ScrollChromeHider()

    private weak var navigationBar: UINavigationBar?
    private weak var tabBar: UITabBar?
    private weak var activeOwner: UIViewController?

    private var appliedHidden = false
    private var anchorOffset: CGFloat = 0
    private var hasAnchor = false

    // 阈值（点）：向下累计超过 hide 才隐藏，向上累计超过 show 才显示，避免抖动来回闪。
    private let hideThreshold: CGFloat = 16
    private let showThreshold: CGFloat = 12
    // 靠近顶部这一区间强制显示（回到列表开头时顶/底栏一定可见）。
    private let topRevealThreshold: CGFloat = 24

    private let animationDuration: TimeInterval = 0.22

    private init() {}

    private var isSupported: Bool {
        UIDevice.current.userInterfaceIdiom == .phone
    }

    // MARK: - Lifecycle

    /// 主页时间线出现时调用：绑定当前导航栏/底栏，并复位为可见。
    func activate(owner: UIViewController) {
        guard isSupported else { return }
        if let current = activeOwner, current !== owner {
            detach(current, animated: false)
        }
        activeOwner = owner
        navigationBar = owner.navigationController?.navigationBar
        tabBar = owner.tabBarController?.tabBar
        appliedHidden = false
        hasAnchor = false
        applyHidden(false, animated: false)
    }

    /// 离开主页时间线（push 详情、切 tab、消失）时调用：立即复位并解绑。
    func deactivate(owner: UIViewController) {
        guard activeOwner === owner else { return }
        detach(owner, animated: false)
    }

    /// 布局变化（旋转屏等）时复位：保证栏位可见且 transform 干净。
    func reset(owner: UIViewController) {
        guard activeOwner === owner else { return }
        appliedHidden = false
        hasAnchor = false
        applyHidden(false, animated: false)
    }

    private func detach(_ owner: UIViewController, animated: Bool) {
        guard activeOwner === owner else { return }
        appliedHidden = false
        hasAnchor = false
        applyHidden(false, animated: animated)
        activeOwner = nil
        navigationBar = nil
        tabBar = nil
    }

    // MARK: - Scroll feed

    /// 主页时间线滚动时喂入「当前有效内容偏移」（顶部为 0，向下滚动增大）。
    /// 调用方需保证只在用户拖拽/惯性滚动时调用；程序化复原不喂入，避免刷新/恢复位置误触发。
    func update(offsetY: CGFloat) {
        guard activeOwner != nil, isSupported, navigationBar != nil || tabBar != nil else { return }
        let y = max(0, offsetY)
        if !hasAnchor {
            anchorOffset = y
            hasAnchor = true
            return
        }

        if !appliedHidden {
            if y <= topRevealThreshold {                 // 在顶部：保持可见
                anchorOffset = y
                return
            }
            if y - anchorOffset >= hideThreshold {       // 下滑（内容上推）足够多 → 隐藏
                applyHidden(true, animated: true)
                anchorOffset = y
            } else if y < anchorOffset {                 // 回拉：锚点压到最小值
                anchorOffset = y
            }
        } else {
            if y <= topRevealThreshold || anchorOffset - y >= showThreshold { // 上滑足够多 → 出现
                applyHidden(false, animated: true)
                anchorOffset = y
            } else if y > anchorOffset {                 // 继续下探：抬高锚点
                anchorOffset = y
            }
        }
    }

    // MARK: - Apply

    private func applyHidden(_ hidden: Bool, animated: Bool) {
        if appliedHidden == hidden && animated { return }
        appliedHidden = hidden
        let changes = { self.setChrome(hidden: hidden) }
        if animated && !UIAccessibility.isReduceMotionEnabled {
            UIView.animate(
                withDuration: animationDuration,
                delay: 0,
                options: [.allowUserInteraction, .beginFromCurrentState, .curveEaseOut],
                animations: changes
            )
        } else {
            changes()
        }
    }

    private func setChrome(hidden: Bool) {
        if let bar = navigationBar {
            bar.transform = hidden ? hiddenNavTransform(bar) : .identity
            bar.alpha = hidden ? 0 : 1
        }
        if let bar = tabBar {
            bar.transform = hidden ? hiddenTabTransform(bar) : .identity
        }
    }

    /// 把导航栏整体推到窗口顶部之上（含状态栏背景）。
    private func hiddenNavTransform(_ bar: UINavigationBar) -> CGAffineTransform {
        guard let window = bar.window else {
            return CGAffineTransform(translationX: 0, y: -bar.bounds.height)
        }
        let frame = bar.convert(bar.bounds, to: window)
        return CGAffineTransform(translationX: 0, y: -frame.maxY - 1)
    }

    /// 把底栏整体推到窗口底部之下。
    private func hiddenTabTransform(_ bar: UITabBar) -> CGAffineTransform {
        guard let window = bar.window else {
            return CGAffineTransform(translationX: 0, y: bar.bounds.height)
        }
        let frame = bar.convert(bar.bounds, to: window)
        return CGAffineTransform(translationX: 0, y: max(window.bounds.height - frame.minY, bar.bounds.height) + 1)
    }
}
