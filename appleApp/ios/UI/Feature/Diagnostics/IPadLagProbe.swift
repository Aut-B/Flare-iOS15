import Foundation

/// 轻量 iPad/时间线卡顿探针：后台每 50ms 往主线程 ping 一次，测主线程延迟（stall）；
/// 另计 `CollectionViewTimeline` 的 invalidateLayout 次数。只读计数、不改任何正常行为。
/// 结果并入 FlareDiagnostics 导出（build 242 的 iPad 卡顿诊断）。
final class IPadLagProbe: @unchecked Sendable {
    static let shared = IPadLagProbe()

    private let lock = NSLock()
    private var started = false
    private var timer: DispatchSourceTimer?
    private var stalls50 = 0
    private var stalls100 = 0
    private var maxStallMs: Double = 0
    private var invalidates = 0
    private let tickMs: Int = 50

    /// 首次计数/被调用时懒启动后台 ping，不占额外常驻开销（仅一个 50ms 定时器）。
    func startIfNeeded() {
        lock.lock()
        if started { lock.unlock(); return }
        started = true
        lock.unlock()

        let t = DispatchSource.makeTimerSource(queue: DispatchQueue.global(qos: .background))
        t.schedule(deadline: .now() + .milliseconds(tickMs), repeating: .milliseconds(tickMs))
        t.setEventHandler { [weak self] in
            guard let self else { return }
            let sent = Date()
            DispatchQueue.main.async {
                let lagMs = Date().timeIntervalSince(sent) * 1000.0
                self.lock.lock()
                if lagMs > 50 { self.stalls50 += 1 }
                if lagMs > 100 { self.stalls100 += 1 }
                if lagMs > self.maxStallMs { self.maxStallMs = lagMs }
                self.lock.unlock()
            }
        }
        t.resume()
        lock.lock()
        timer = t
        lock.unlock()
    }

    func markInvalidate() {
        startIfNeeded()
        lock.lock()
        invalidates += 1
        lock.unlock()
    }

    func snapshotText() -> String {
        lock.lock()
        defer { lock.unlock() }
        let maxStr = String(format: "%.1f", maxStallMs)
        return """
        ----- iPad 卡顿诊断（性能）-----
        主线程 stall：>50ms \(stalls50) 次，>100ms \(stalls100) 次，最长 \(maxStr) ms（后台 50ms ping 主线程测得）
        invalidateLayout 次数：\(invalidates)
        判读：主线程 stall 多且长=主线程被堵（测高/图片解码/布局）；invalidateLayout 多=整条重排频繁。
          两者都高 → 三栏瀑布流重排+主线程测高是瓶颈；都低但仍卡 → 看播放器/渲染或离屏解码。
        """
    }
}
