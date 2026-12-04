import Foundation
import CryptoKit
import FlareAppleUI
import KotlinSharedUI
import os

/// 内置插件引导：把随包分发的官方 .flare-plugin 装成「已安装」，
/// 让设置→插件（Beta）不再是空页，用户不必手动粘 GitHub URL。
///
/// 完整性：与仓库里提交的字节逐字节比对 sha256（常量白名单），不符就跳过，
/// 绝不因为内置资源异常导致插件页白屏或启动崩溃。
/// 说明：本 fork 的本地安装链路并不做 publishers 公钥验签（只有目录解析），
/// 内置包随 App 一起签名分发，信任根即 App 二进制；因此这里用 sha256 做完整性校验，
/// 失败一律降级为「不预装」，用户仍可在插件页手动从 GitHub 安装。
enum BundledPluginBootstrap {
    private static let log = Logger(subsystem: "dev.dimension.flare", category: "BundledPlugin")
    private static let fileName = "flare.xiaohongshu-1.0.4"
    private static let fileExt = "flare-plugin"
    private static let expectedSHA256 = "15b70f21ced2695d7d9dedc431414a493616a8740326eb8ef33087ac65f09c90"
    private static let installedFlagKey = "plugin.bundled.flare.xiaohongshu.1_0_4"

    /// 只在启动时调一次；已装过（本版本）直接返回，避免每次冷启动重装。
    static func installIfNeeded() {
        let defaults = UserDefaults.standard
        if defaults.bool(forKey: installedFlagKey) { return }
        guard let url = locateBundledPackage() else {
            log.notice("bundled plugin resource not found (skip)")
            return
        }
        guard let data = try? Data(contentsOf: url) else {
            log.error("bundled plugin unreadable")
            return
        }
        let digest = SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
        guard digest == expectedSHA256 else {
            log.error("bundled plugin sha256 mismatch: \(digest, privacy: .public)")
            return
        }
        let tmp = FileManager.default.temporaryDirectory
            .appendingPathComponent("\(fileName).\(fileExt)")
        do {
            try data.write(to: tmp, options: .atomic)
        } catch {
            log.error("bundled plugin temp write failed")
            return
        }

        let facade = PluginAppleFacadeV1()
        Task {
            do {
                _ = try await facade.inspect(path: tmp.path)
                try await facade.confirmInstall()
                defaults.set(true, forKey: installedFlagKey)
                log.notice("bundled plugin installed: \(fileName, privacy: .public)")
            } catch {
                // 降级：不写标记，下次启动再试；插件页照常可用（可手动从 GitHub 装）。
                log.error("bundled plugin install failed: \(String(describing: error), privacy: .public)")
            }
        }
    }

    private static func locateBundledPackage() -> URL? {
        var candidates: [URL] = []
        if let u = Bundle.main.url(forResource: fileName, withExtension: fileExt) { candidates.append(u) }
        if let root = Bundle.main.resourceURL {
            candidates.append(root.appendingPathComponent("\(fileName).\(fileExt)"))
            candidates.append(root.appendingPathComponent("BundledPlugins/\(fileName).\(fileExt)"))
            candidates.append(root.appendingPathComponent("Resources/BundledPlugins/\(fileName).\(fileExt)"))
        }
        return candidates.first { FileManager.default.fileExists(atPath: $0.path) }
    }
}