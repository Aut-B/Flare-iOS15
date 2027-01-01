import KotlinSharedUI
import SwiftUI
import UIKit
import XCTest
@testable import Flare
@testable import FlareAppleUI

@MainActor
final class PluginMarketplaceLayoutTests: XCTestCase {
    func testNarrowReleaseMetadataMovesTheWholeUpdatedDateBelowTheVersion() throws {
        let version = Text(verbatim: "v0.1.8")
        let updated = Text("plugin_updated_at \("2026年11月9日")")
        let metadata = PluginReleaseMetadata(version: "0.1.8", updatedAt: "2026-11-09")
        let stacked = VStack(alignment: .leading, spacing: 2) {
            version
            updated
        }
        .font(.caption)
        .monospacedDigit()
        .foregroundStyle(.secondary)

        func render(_ content: some View) throws -> Data {
            let view = content
                .frame(width: 140, alignment: .leading)
                .environment(\.locale, Locale(identifier: "zh_CN"))
                .dynamicTypeSize(.large)
            return try XCTUnwrap(ImageRenderer(content: view).uiImage?.pngData())
        }
        XCTAssertEqual(try render(metadata), try render(stacked))
    }

    func testPrimaryButtonKeepsAMinimumTouchTargetAtSmallTextSizes() {
        let button = pluginRowButton("plugin_update") {}.buttonStyle(.borderedProminent).dynamicTypeSize(.small)
        let size = UIHostingController(rootView: button).sizeThatFits(in: CGSize(width: 180, height: 120))
        XCTAssertGreaterThanOrEqual(size.width, 44)
        XCTAssertGreaterThanOrEqual(size.height, 44)
    }

    func testTrailingActionsStaySideBySideWithLargeLocalizedText() async throws {
        var frames = [String: CGRect]()
        func measure(_ view: some View, _ name: String) -> some View {
            view.onGeometryChange(for: CGRect.self) { $0.frame(in: .global) } action: { frames[name] = $0 }
        }
        let more = Color.clear.frame(width: 44, height: 44)
        let rows = VStack {
            measure(pluginListRow(name: "Community Timeline Reader", iconPath: "") {
                measure(Text(verbatim: "example/community-plugins/social/timeline-reader")
                    .frame(maxWidth: .infinity, alignment: .leading), "details")
            } actions: {
                measure(pluginRowButton("plugin_ai_stop") {}.buttonStyle(.bordered), "stop")
                measure(more, "more")
            }, "row")
            pluginListRow(name: "Pixelfed", iconPath: "") {
                Text(verbatim: "v0.1.0")
            } actions: {
                measure(more, "onlyMore")
            }
        }
        .frame(width: 260)
        .environment(\.locale, Locale(identifier: "ca"))
        .dynamicTypeSize(.accessibility3)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.rootViewController = UIHostingController(rootView: rows)
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        for _ in 0..<60 where frames.count < 5 {
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(15))
        }
        let row = try XCTUnwrap(frames["row"])
        let details = try XCTUnwrap(frames["details"])
        let stop = try XCTUnwrap(frames["stop"])
        let menu = try XCTUnwrap(frames["more"])
        let onlyMenu = try XCTUnwrap(frames["onlyMore"])
        XCTAssertEqual(row.width, 260, accuracy: 1)
        XCTAssertGreaterThan(details.width, 80)
        XCTAssertLessThan(details.maxX, stop.minX)
        XCTAssertLessThan(stop.maxX, menu.minX)
        XCTAssertEqual(stop.midY, row.midY, accuracy: 1)
        XCTAssertEqual(menu.midY, row.midY, accuracy: 1)
        XCTAssertEqual(menu.maxX, onlyMenu.maxX, accuracy: 1)
    }

    func testLongRepositoryAndTitleFitAtAccessibilityTextSizes() {
        let entry = PluginMarketplaceEntryV1(
            id: "dev.example.reader", name: "Community Timeline Reader",
            description: "Read timelines and saved posts.",
            repository: "https://github.com/example/community-plugins?path=/social/timeline-reader",
            icon: "", version: "0.1.11", updatedAt: "2026-11-11", commitSha: nil,
            defaultLocale: nil, localizations: [:]
        )
        func rowSize(at textSize: DynamicTypeSize) -> CGSize {
            let row = PluginMarketplaceRow(entry: entry, installed: true, managed: true, canInstall: true, onInstall: {}, onManage: {})
                .dynamicTypeSize(textSize)
            let host = UIHostingController(rootView: row)
            return host.sizeThatFits(in: CGSize(width: 290, height: 2_000))
        }
        let normal = rowSize(at: .large)
        let accessible = rowSize(at: .accessibility3)
        XCTAssertEqual(normal.width, 290, accuracy: 1)
        XCTAssertEqual(accessible.width, 290, accuracy: 1)
        XCTAssertGreaterThan(accessible.height, normal.height)
    }

    func testMarketplaceRowUsesLocalizedEntryTextForEnvironmentLocale() {
        let entry = PluginMarketplaceEntryV1(
            id: "dev.maxlec.zhihu",
            name: "知乎",
            description: "中文简介",
            repository: "https://github.com/anamaxlec/flare-zhihu-plugin",
            icon: "",
            version: nil,
            updatedAt: nil,
            commitSha: nil,
            defaultLocale: "zh-Hans",
            localizations: [
                "en": PluginMarketplaceLocalizationV1(name: "Zhihu", description: "English summary"),
                "zh-Hans": PluginMarketplaceLocalizationV1(name: "知乎", description: "中文简介"),
                "zh-Hant": PluginMarketplaceLocalizationV1(name: "知乎（繁體）", description: "繁體簡介"),
            ]
        )

        XCTAssertEqual(entry.localizedName(locale: "en_US"), "Zhihu")
        XCTAssertEqual(entry.localizedDescription(locale: "en_US"), "English summary")
        XCTAssertEqual(entry.localizedName(locale: "zh_Hans_CN"), "知乎")
        XCTAssertEqual(entry.localizedDescription(locale: "zh_Hans_CN"), "中文简介")
        XCTAssertEqual(entry.localizedName(locale: "zh_Hant_TW"), "知乎（繁體）")
        XCTAssertEqual(entry.localizedDescription(locale: "zh_Hant_TW"), "繁體簡介")
        XCTAssertEqual(entry.localizedName(locale: "ja_JP"), "Zhihu")
        XCTAssertEqual(entry.localizedDescription(locale: "ja_JP"), "English summary")

        let moreLabel = String(localized: "more")
        XCTAssertEqual(
            PluginMarketplaceRow.repositoryMenuAccessibilityLabel(for: entry, localeIdentifier: "en_US"),
            "\(moreLabel): Zhihu"
        )
        XCTAssertEqual(
            PluginMarketplaceRow.repositoryMenuAccessibilityLabel(for: entry, localeIdentifier: "zh_Hans_CN"),
            "\(moreLabel): 知乎"
        )
        XCTAssertEqual(
            PluginMarketplaceRow.repositoryMenuAccessibilityLabel(for: entry, localeIdentifier: "zh_Hant_TW"),
            "\(moreLabel): 知乎（繁體）"
        )

        for localeIdentifier in ["en_US", "zh_Hans_CN", "zh_Hant_TW", "ja_JP"] {
            let row = PluginMarketplaceRow(
                entry: entry, installed: false, managed: false, canInstall: true,
                onInstall: {}, onManage: {}
            )
            .environment(\.locale, Locale(identifier: localeIdentifier))
            let size = UIHostingController(rootView: row).sizeThatFits(in: CGSize(width: 290, height: 2_000))
            XCTAssertGreaterThan(size.height, 0, "Expected non-zero row height for \(localeIdentifier)")
        }
    }

    func testPluginManagementAndMarketplaceUseDistinctRouteAndViewTypes() async throws {
        XCTAssertNotEqual(Route.pluginManagement, Route.pluginMarketplace)
        let management = PluginManagementView(marketplaceDestination: Route.pluginMarketplace, onCreateWithAI: {})
        let marketplace = PluginMarketplaceView()
        XCTAssertNotEqual(String(describing: type(of: management)), String(describing: type(of: marketplace)))

        let managementRouteView = Route.pluginManagement.view(onNavigate: { _ in }, goBack: {})
        let marketplaceRouteView = Route.pluginMarketplace.view(onNavigate: { _ in }, goBack: {})
        XCTAssertTrue(String(describing: managementRouteView).contains("PluginManagementView"))
        XCTAssertTrue(String(describing: marketplaceRouteView).contains("PluginMarketplaceView"))

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        defer {
            window.isHidden = true
            window.rootViewController = nil
        }

        // Plain NavigationStack (used inside iOS 17 sheet presentation)
        let plainHost = UIHostingController(
            rootView: NavigationStack {
                PluginManagementView(marketplaceDestination: Route.pluginMarketplace, onCreateWithAI: {})
                    .navigationDestination(for: Route.self) { route in
                        route.view(onNavigate: { _ in }, goBack: {})
                    }
            }
        )
        window.rootViewController = plainHost
        window.makeKeyAndVisible()
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(50))

        // Path-backed NavigationStack (used by iOS 18+ Router)
        var path: [Route] = [.pluginManagement, .pluginMarketplace]
        let pathBinding = Binding(get: { path }, set: { path = $0 })
        let pathHost = UIHostingController(
            rootView: NavigationStack(path: pathBinding) {
                Color.clear
                    .navigationDestination(for: Route.self) { route in
                        route.view(onNavigate: { _ in }, goBack: {})
                    }
            }
        )
        window.rootViewController = pathHost
        window.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(50))
        XCTAssertEqual(path, [.pluginManagement, .pluginMarketplace])
    }
}
