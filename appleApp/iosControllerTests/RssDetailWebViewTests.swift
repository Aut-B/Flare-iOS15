import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
@preconcurrency import Network
import Observation
import SwiftUI
import UIKit
import WebKit
import XCTest
@testable import Flare
@testable import FlareAppleCore

@MainActor
final class RssDetailWebViewTests: XCTestCase {
    private var presenter: KotlinPresenter<ProxySettingsState>!
    private var originalPolicy: ProxyPolicy!
    private var sessions: [WebViewProxy] = []
    private var servers: [RssDetailTestImageServer] = []
    private var window: UIWindow!
    private var previousWindow: UIWindow?

    override func setUp() async throws {
        try await super.setUp()
        presenter = KotlinPresenter(presenter: ProxySettingsPresenter())
        try await eventually { self.presenter.state.settings is UiStateSuccess<ProxySettings> }
        originalPolicy = (presenter.state.settings as! UiStateSuccess<ProxySettings>).data.global
        try await select(ProxyPolicy(mode: .system, proxyId: nil))

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        previousWindow = scene.windows.first(where: \.isKeyWindow)
        window = UIWindow(windowScene: scene)
        window.rootViewController = UIViewController()
        window.makeKeyAndVisible()
    }

    override func tearDown() async throws {
        sessions.forEach { $0.stop() }
        sessions.removeAll()
        window.isHidden = true
        window.rootViewController = nil
        window = nil
        previousWindow?.makeKey()
        if let originalPolicy {
            try await select(originalPolicy)
        }
        servers.forEach { $0.stop() }
        servers.removeAll()
        presenter = nil
        try await super.tearDown()
    }

    func testHtmlWebViewLoadsBelowFoldLazyCorpRefererAndSrcsetFallbackImagesAndResizesHeight() async throws {
        let server = try RssDetailTestImageServer(imageData: Self.makeTestPNG(width: 200, height: 100))
        servers.append(server)
        try await eventually { (server.port ?? 0) > 0 }
        let port = try XCTUnwrap(server.port)
        let articleBaseURL = URL(string: "http://127.0.0.1:\(port)/posts/1")!
        let crossOriginHost = "http://localhost:\(port)"

        let session = try await makeProxySession()
        let route = try XCTUnwrap(session.route)

        let state = RssHarnessState(
            html: """
            <div style="height: 1600px">Long intro pushing images below the initial viewport</div>
            <img id="corp" loading="lazy" src="\(crossOriginHost)/corp.png">
            <img id="crossorigin" loading="lazy" crossorigin="anonymous" src="\(crossOriginHost)/corp.png?cors=1">
            <img id="needs-referer" loading="lazy" src="\(crossOriginHost)/require-referer.png">
            <img id="forbids-referer" loading="lazy" src="\(crossOriginHost)/forbid-referer.png">
            <img id="srcset-fallback" loading="lazy" src="\(crossOriginHost)/good.png" srcset="\(crossOriginHost)/missing-404.png 2x">
            """,
            baseURL: articleBaseURL
        )
        var openedURLs: [URL] = []
        let host = UIHostingController(rootView: RssDetailWebViewHarness(
            state: state,
            route: route,
            onOpenURL: { openedURLs.append($0) }
        ))
        window.rootViewController = host
        window.layoutIfNeeded()

        var foundWebView: WKWebView?
        try await eventually {
            foundWebView = Self.findWebView(in: host.view)
            return foundWebView != nil
        }
        let webView = try XCTUnwrap(foundWebView)

        try await eventually(timeout: 15) {
            guard let raw = try? await webView.evaluateJavaScript("""
                JSON.stringify(Array.from(document.querySelectorAll('img')).map(i => ({
                    id: i.id,
                    nw: i.naturalWidth,
                    nh: i.naturalHeight,
                    loading: i.loading
                })))
            """) as? String,
                  let data = raw.data(using: .utf8),
                  let items = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
                return false
            }
            return items.count == 5 && items.allSatisfy {
                ($0["nw"] as? Int) == 200 &&
                    ($0["nh"] as? Int) == 100 &&
                    ($0["loading"] as? String) == "eager"
            }
        }

        // Dynamic height must expand well past the 1600px spacer plus rendered images.
        try await eventually(timeout: 10) {
            state.webViewHeight > 2000
        }

        // Clicking a proxied image opens the original remote URL with Referer and User-Agent headers.
        _ = try await webView.evaluateJavaScript("document.getElementById('corp').click();")
        try await eventually { !openedURLs.isEmpty }
        let clickedURL = try XCTUnwrap(openedURLs.last)
        let parsedRoute = DeeplinkRoute.companion.parse(uri: clickedURL.absoluteString)
        let mediaImage = try XCTUnwrap(parsedRoute as? DeeplinkRoute.Media.MediaImage)
        XCTAssertEqual(mediaImage.uri, "\(crossOriginHost)/corp.png")
        XCTAssertEqual(mediaImage.customHeaders?["Referer"], "http://127.0.0.1:\(port)/")
        XCTAssertEqual(mediaImage.customHeaders?["User-Agent"], RssWebImageSupport.imageUserAgent)

        // Clicking an image that succeeded only after no-Referer fallback must omit Referer so the viewer loads it.
        openedURLs.removeAll()
        _ = try await webView.evaluateJavaScript("document.getElementById('forbids-referer').click();")
        try await eventually { !openedURLs.isEmpty }
        let forbidClickedURL = try XCTUnwrap(openedURLs.last)
        let forbidRoute = DeeplinkRoute.companion.parse(uri: forbidClickedURL.absoluteString)
        let forbidMedia = try XCTUnwrap(forbidRoute as? DeeplinkRoute.Media.MediaImage)
        XCTAssertEqual(forbidMedia.uri, "\(crossOriginHost)/forbid-referer.png")
        XCTAssertNil(forbidMedia.customHeaders?["Referer"])
        XCTAssertEqual(forbidMedia.customHeaders?["User-Agent"], RssWebImageSupport.imageUserAgent)
        let viewerMedia = UiMediaImage(
            url: forbidMedia.uri,
            proxy: forbidMedia.proxy,
            headers: forbidMedia.customHeaders
        )
        _ = try await ProxyMediaImages.shared.retrieve(viewerMedia)
        let downloaded = try await MediaTransfer.data(viewerMedia)
        let downloadedImage = try XCTUnwrap(UIImage(data: downloaded))
        XCTAssertEqual(Int(downloadedImage.size.width * downloadedImage.scale), 200)
        XCTAssertEqual(Int(downloadedImage.size.height * downloadedImage.scale), 100)

        // Switching to shorter content (e.g. toggling translation) must shrink dynamicHeight instead of pinning it.
        let expandedHeight = state.webViewHeight
        state.html = "<p>Short translated summary</p>"
        try await eventually(timeout: 10) {
            state.webViewHeight < expandedHeight / 2 && state.webViewHeight < 400
        }
    }

    func testHtmlWebViewAllowsNilBaseURLAndLoadsRemoteImage() async throws {
        let server = try RssDetailTestImageServer(imageData: Self.makeTestPNG(width: 200, height: 100))
        servers.append(server)
        try await eventually { (server.port ?? 0) > 0 }
        let port = try XCTUnwrap(server.port)

        let session = try await makeProxySession()
        let route = try XCTUnwrap(session.route)

        let state = RssHarnessState(
            html: """
            <p>Article without base URL</p>
            <img id="solo" loading="lazy" src="http://127.0.0.1:\(port)/good.png">
            """,
            baseURL: nil
        )
        var openedURLs: [URL] = []
        let host = UIHostingController(rootView: RssDetailWebViewHarness(
            state: state,
            route: route,
            onOpenURL: { openedURLs.append($0) }
        ))
        window.rootViewController = host
        window.layoutIfNeeded()

        var foundWebView: WKWebView?
        try await eventually {
            foundWebView = Self.findWebView(in: host.view)
            return foundWebView != nil
        }
        let webView = try XCTUnwrap(foundWebView)

        try await eventually(timeout: 15) {
            let width = (try? await webView.evaluateJavaScript("document.getElementById('solo')?.naturalWidth ?? 0")) as? Int
            return width == 200
        }
        try await eventually(timeout: 10) {
            state.webViewHeight > 50
        }
        XCTAssertTrue(openedURLs.isEmpty, "about:blank initial load must not trigger external openURL: \(openedURLs)")
    }

    private func makeProxySession() async throws -> WebViewProxy {
        let session = WebViewProxy()
        sessions.append(session)
        session.start()
        try await eventually { session.route != nil || session.failed }
        XCTAssertFalse(session.failed)
        return session
    }

    private func select(_ policy: ProxyPolicy) async throws {
        if (presenter.state.settings as? UiStateSuccess<ProxySettings>)?.data.global == policy { return }
        presenter.state.select(accountKey: nil, policy: policy)
        try await eventually {
            (self.presenter.state.settings as? UiStateSuccess<ProxySettings>)?.data.global == policy
        }
        XCTAssertNil(presenter.state.error)
    }

    private func eventually(
        timeout: TimeInterval = 10,
        file: StaticString = #filePath,
        line: UInt = #line,
        _ condition: @escaping @MainActor () async -> Bool
    ) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if await condition() { return }
            try await Task.sleep(for: .milliseconds(30))
        }
        XCTFail("Condition not met within \(timeout)s", file: file, line: line)
    }

    private static func findWebView(in view: UIView) -> WKWebView? {
        if let webView = view as? WKWebView { return webView }
        for subview in view.subviews {
            if let found = findWebView(in: subview) { return found }
        }
        return nil
    }

    private static func makeTestPNG(width: Int, height: Int) -> Data {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format)
        let image = renderer.image { ctx in
            UIColor.systemBlue.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
        }
        return image.pngData()!
    }
}

@MainActor
@Observable
private final class RssHarnessState {
    var webViewHeight: CGFloat = 1
    var html: String
    var baseURL: URL?

    init(html: String, baseURL: URL?) {
        self.html = html
        self.baseURL = baseURL
    }
}

private struct RssDetailWebViewHarness: View {
    @Bindable var state: RssHarnessState
    let route: WebViewProxyRoute
    let onOpenURL: (URL) -> Void

    var body: some View {
        ScrollView {
            VStack {
                VStack(spacing: 16) {
                    HtmlWebView(
                        dynamicHeight: $state.webViewHeight,
                        htmlString: state.html,
                        baseURL: state.baseURL,
                        onOpenURL: onOpenURL,
                        route: route
                    )
                    .frame(height: state.webViewHeight)
                }
                .frame(maxWidth: 600)
                .padding()
            }
            .frame(maxWidth: .infinity)
        }
    }
}

@MainActor
private final class RssDetailTestImageServer {
    private let listener: NWListener
    private let pngBytes: Data
    var port: UInt16? { listener.port?.rawValue }

    init(imageData: Data) throws {
        pngBytes = imageData
        listener = try NWListener(using: .tcp, on: .any)
        listener.newConnectionHandler = { [weak self] connection in
            Task { @MainActor in self?.handle(connection) }
        }
        listener.start(queue: .main)
    }

    private func handle(_ connection: NWConnection) {
        connection.start(queue: .main)
        connection.receive(minimumIncompleteLength: 1, maximumLength: 65536) { [weak self] data, _, _, _ in
            Task { @MainActor in
                guard let self, let data, let text = String(data: data, encoding: .utf8) else {
                    connection.cancel()
                    return
                }
                let lines = text.components(separatedBy: "\r\n")
                let rawPath = lines.first?.split(separator: " ").dropFirst().first.map(String.init) ?? "/"
                let path = rawPath.split(separator: "?").first.map(String.init) ?? rawPath
                let hasReferer = lines.contains { $0.lowercased().hasPrefix("referer:") }

                let response: Data
                switch path {
                case "/missing-404.png":
                    response = Data("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8)
                case "/require-referer.png":
                    if hasReferer {
                        response = self.okResponse(extraHeaders: [])
                    } else {
                        response = Data("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8)
                    }
                case "/forbid-referer.png":
                    if hasReferer {
                        response = Data("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8)
                    } else {
                        response = self.okResponse(extraHeaders: [])
                    }
                case "/corp.png":
                    response = self.okResponse(extraHeaders: ["Cross-Origin-Resource-Policy: same-origin"])
                default:
                    response = self.okResponse(extraHeaders: [])
                }

                connection.send(content: response, isComplete: true, completion: .contentProcessed { _ in
                    connection.cancel()
                })
            }
        }
    }

    private func okResponse(extraHeaders: [String]) -> Data {
        var headerLines = [
            "HTTP/1.1 200 OK",
            "Content-Type: image/png",
            "Content-Length: \(pngBytes.count)",
            "Connection: close",
        ]
        headerLines.append(contentsOf: extraHeaders)
        return Data((headerLines.joined(separator: "\r\n") + "\r\n\r\n").utf8) + pngBytes
    }

    func stop() {
        listener.cancel()
    }
}
