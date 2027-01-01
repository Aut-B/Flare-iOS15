import AppKit
import FlareAppleCore
@testable import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
@preconcurrency import Network
import WebKit
import XCTest

@MainActor
final class RssWebImageTests: XCTestCase {
    private static var servicesReady: Void {
        MacStatusActionAnimationTests.servicesReady
    }

    private var servers: [RssTestImageServer] = []
    private var handlers: [RssWebImageSchemeHandler] = []
    private var webViews: [WKWebView] = []
    private var window: NSWindow?

    override func setUp() async throws {
        try await super.setUp()
        _ = Self.servicesReady
    }

    override func tearDown() async throws {
        handlers.forEach { $0.close() }
        handlers.removeAll()
        webViews.forEach { $0.stopLoading(); $0.removeFromSuperview() }
        webViews.removeAll()
        window?.orderOut(nil)
        window = nil
        servers.forEach { $0.stop() }
        servers.removeAll()
        try await super.tearDown()
    }

    func testRewriteHTMLImagesProxiesImgPicturePosterAndPreservesCodeAndDataUris() throws {
        let baseURL = URL(string: "https://blog.example/posts/hello.html")!
        let html = """
        <p>Intro</p>
        <img src="/img/hero.jpg?w=800&amp;sig=a+b" loading="lazy" crossorigin="anonymous" alt="Quote &quot;ok&quot; > 0">
        <img src="data:image/svg+xml;base64,PHN2Zz4=" data-src="//cdn.example/lazy.webp" data-srcset="//cdn.example/w_400,q_auto/lazy.webp 400w, /img/lazy@2x.webp 800w">
        <img src="data:image/png;base64,iVBORw0KGgo=" alt="Inline">
        <picture>
          <source srcset="data:image/gif;base64,R0lGODlhAQABAAAAACw=" data-srcset="/img/pic.avif 1x, //cdn.example/pic@2x.avif 2x" type="image/avif">
          <img src="assets/pic.jpg" loading="lazy">
        </picture>
        <video controls crossorigin="use-credentials" poster="/img/poster.jpg"><source src="https://cdn.example/clip.mp4" type="video/mp4"></video>
        <pre><code><img src="https://blog.example/should-stay-literal.jpg"></code></pre>
        <!-- <img src="https://blog.example/commented.jpg"> -->
        """

        let rewritten = RssWebImageSupport.rewriteHTMLImages(html, baseURL: baseURL)

        let expectedHero = try XCTUnwrap(RssWebImageSupport.proxiedURL(for: URL(string: "https://blog.example/img/hero.jpg?w=800&sig=a+b")!))
        let expectedLazy = try XCTUnwrap(RssWebImageSupport.proxiedURL(for: URL(string: "https://cdn.example/lazy.webp")!))
        let expectedSrcset1 = try XCTUnwrap(RssWebImageSupport.proxiedURL(for: URL(string: "https://cdn.example/w_400,q_auto/lazy.webp")!))
        let expectedSrcset2 = try XCTUnwrap(RssWebImageSupport.proxiedURL(for: URL(string: "https://blog.example/img/lazy@2x.webp")!))
        let expectedAvif = try XCTUnwrap(RssWebImageSupport.proxiedURL(for: URL(string: "https://blog.example/img/pic.avif")!))
        let expectedPicImg = try XCTUnwrap(RssWebImageSupport.proxiedURL(for: URL(string: "https://blog.example/posts/assets/pic.jpg")!))
        let expectedPoster = try XCTUnwrap(RssWebImageSupport.proxiedURL(for: URL(string: "https://blog.example/img/poster.jpg")!))

        XCTAssertTrue(rewritten.contains(expectedHero.absoluteString.replacingOccurrences(of: "&", with: "&amp;")))
        XCTAssertTrue(expectedHero.absoluteString.contains("%2B"), "Expected '+' to be percent-encoded for URLSearchParams safety: \(expectedHero.absoluteString)")
        XCTAssertTrue(rewritten.contains("data-flare-original-src=\"https://blog.example/img/hero.jpg?w=800&amp;sig=a+b\""))
        XCTAssertTrue(rewritten.contains(expectedLazy.absoluteString))
        XCTAssertTrue(rewritten.contains("\(expectedSrcset1.absoluteString) 400w, \(expectedSrcset2.absoluteString) 800w"))
        XCTAssertTrue(rewritten.contains("src=\"data:image/png;base64,iVBORw0KGgo=\""))
        XCTAssertTrue(rewritten.contains(expectedAvif.absoluteString))
        XCTAssertTrue(rewritten.contains(expectedPicImg.absoluteString))
        XCTAssertTrue(rewritten.contains("poster=\"\(expectedPoster.absoluteString)\""))
        XCTAssertTrue(rewritten.contains("<source src=\"https://cdn.example/clip.mp4\" type=\"video/mp4\">"))
        XCTAssertTrue(rewritten.contains("<pre><code><img src=\"https://blog.example/should-stay-literal.jpg\"></code></pre>"))
        XCTAssertTrue(rewritten.contains("<!-- <img src=\"https://blog.example/commented.jpg\"> -->"))
        XCTAssertFalse(rewritten.contains("loading=\"lazy\""))
        XCTAssertFalse(rewritten.lowercased().contains("crossorigin"))
        XCTAssertTrue(rewritten.contains("loading=\"eager\""))
        XCTAssertEqual(
            RssWebImageSupport.originalURL(from: expectedHero)?.absoluteString,
            "https://blog.example/img/hero.jpg?w=800&sig=a+b"
        )
    }

    func testWebViewLoadsCorpRefererProtectedAndSrcsetFallbackImagesThroughSchemeHandler() async throws {
        let server = try RssTestImageServer()
        servers.append(server)
        try await eventually { (server.port ?? 0) > 0 }
        let port = try XCTUnwrap(server.port)
        let articleBaseURL = URL(string: "http://127.0.0.1:\(port)/posts/1")!
        let crossOriginHost = "http://localhost:\(port)"

        let handler = RssWebImageSchemeHandler(baseURL: articleBaseURL)
        handlers.append(handler)

        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.setURLSchemeHandler(handler, forURLScheme: RssWebImageSupport.mediaScheme)

        let win = NSWindow(
            contentRect: NSRect(x: 0, y: 0, width: 600, height: 600),
            styleMask: [.titled],
            backing: .buffered,
            defer: false
        )
        let webView = WKWebView(frame: NSRect(x: 0, y: 0, width: 600, height: 600), configuration: config)
        win.contentView = webView
        win.makeKeyAndOrderFront(nil)
        self.window = win
        webViews.append(webView)

        let navDelegate = TestNavDelegate()
        webView.navigationDelegate = navDelegate

        let rawArticleHtml = """
        <p>Article</p>
        <img id="corp" loading="lazy" src="\(crossOriginHost)/corp.png?sig=a+b">
        <img id="crossorigin-anon" crossorigin="anonymous" src="\(crossOriginHost)/corp.png">
        <img id="crossorigin-creds" crossorigin="use-credentials" src="\(crossOriginHost)/good.png">
        <img id="needs-referer" src="\(crossOriginHost)/require-referer.png">
        <img id="forbids-referer" src="\(crossOriginHost)/forbid-referer.png">
        <img id="srcset-fallback" src="\(crossOriginHost)/good.png" srcset="\(crossOriginHost)/missing-404.png 2x">
        <img id="srcset-only-plus" srcset="\(crossOriginHost)/good.png?token=x+y 1x">
        <img id="non-image" src="\(crossOriginHost)/not-an-image.html">
        """
        let rewritten = RssWebImageSupport.rewriteHTMLImages(rawArticleHtml, baseURL: articleBaseURL)
        let pageHTML = """
        <!doctype html>
        <html>
        <head>
          <meta charset="utf-8">
          <style>.markdown-body img { display: block; width: 100%; height: auto; }</style>
          <script>
            \(RssWebImageSupport.imageEnhancementScript(onLayoutChange: nil))
            document.addEventListener('DOMContentLoaded', bindFlareImageClicks);
          </script>
        </head>
        <body>
          <article class="markdown-body">\(rewritten)</article>
          <script>bindFlareImageClicks();</script>
        </body>
        </html>
        """
        webView.loadHTMLString(pageHTML, baseURL: articleBaseURL)

        try await eventually {
            guard let raw = try? await webView.evaluateJavaScript("""
                JSON.stringify(Array.from(document.querySelectorAll('img')).map(i => ({
                    id: i.id,
                    nw: i.naturalWidth,
                    nh: i.naturalHeight,
                    complete: i.complete,
                    loading: i.loading
                })))
            """) as? String,
                  let data = raw.data(using: .utf8),
                  let items = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
                return false
            }
            let byId = Dictionary(uniqueKeysWithValues: items.compactMap { item -> (String, [String: Any])? in
                guard let id = item["id"] as? String else { return nil }
                return (id, item)
            })
            let expectedLoaded = [
                "corp",
                "crossorigin-anon",
                "crossorigin-creds",
                "needs-referer",
                "forbids-referer",
                "srcset-fallback",
                "srcset-only-plus",
            ]
            let loadedOk = expectedLoaded.allSatisfy { id in
                guard let item = byId[id] else { return false }
                return (item["nw"] as? Int ?? 0) > 0 && (item["loading"] as? String) == "eager"
            }
            let nonImageRejected = (byId["non-image"]?["complete"] as? Bool == true) &&
                ((byId["non-image"]?["nw"] as? Int ?? -1) == 0)
            return loadedOk && nonImageRejected
        }

        // Clicking a proxied image must emit the original remote URL with '+' preserved.
        _ = try await webView.evaluateJavaScript("document.getElementById('corp').click();")
        try await eventually { navDelegate.lastClickedImageURL != nil }
        XCTAssertEqual(navDelegate.lastClickedImageURL, "\(crossOriginHost)/corp.png?sig=a+b")

        // Srcset-only image without data-flare-original-src must also unwrap '+' cleanly via URLSearchParams.
        navDelegate.lastClickedImageURL = nil
        _ = try await webView.evaluateJavaScript("document.getElementById('srcset-only-plus').click();")
        try await eventually { navDelegate.lastClickedImageURL != nil }
        XCTAssertEqual(navDelegate.lastClickedImageURL, "\(crossOriginHost)/good.png?token=x+y")

        // Scheme handler must preserve the winning Referer choice when generating fullscreen media deeplinks.
        let corpDeeplink = try XCTUnwrap(handler.mediaImageDeeplinkURL(fromClickURL: "\(crossOriginHost)/corp.png?sig=a+b"))
        let corpMedia = try XCTUnwrap(DeeplinkRoute.companion.parse(uri: corpDeeplink.absoluteString) as? DeeplinkRoute.Media.MediaImage)
        XCTAssertEqual(corpMedia.customHeaders?["Referer"], "http://127.0.0.1:\(port)/")
        XCTAssertEqual(corpMedia.customHeaders?["User-Agent"], RssWebImageSupport.imageUserAgent)

        let forbidRefererDeeplink = try XCTUnwrap(handler.mediaImageDeeplinkURL(fromClickURL: "\(crossOriginHost)/forbid-referer.png"))
        let forbidRefererMedia = try XCTUnwrap(
            DeeplinkRoute.companion.parse(uri: forbidRefererDeeplink.absoluteString) as? DeeplinkRoute.Media.MediaImage
        )
        XCTAssertEqual(forbidRefererMedia.uri, "\(crossOriginHost)/forbid-referer.png")
        XCTAssertNil(forbidRefererMedia.customHeaders?["Referer"])
        XCTAssertEqual(forbidRefererMedia.customHeaders?["User-Agent"], RssWebImageSupport.imageUserAgent)

        // JS fetch() against the custom scheme must be blocked by CORS (no Access-Control-Allow-Origin: *).
        let proxiedCorp = try XCTUnwrap(RssWebImageSupport.proxiedURL(for: URL(string: "\(crossOriginHost)/corp.png")!))
        let fetchOutcome = try await webView.callAsyncJavaScript(
            "try { const r = await fetch(url); return 'ok:' + r.status; } catch (e) { return 'blocked'; }",
            arguments: ["url": proxiedCorp.absoluteString],
            in: nil,
            contentWorld: .page
        ) as? String
        XCTAssertEqual(fetchOutcome, "blocked")
    }

    func testRefererHeaderAndURLUnwrappingEnforceHttpSchemes() {
        XCTAssertEqual(
            RssWebImageSupport.refererHeader(for: URL(string: "http://legacy.example:8080/posts/1")),
            "http://legacy.example:8080/"
        )
        XCTAssertEqual(
            RssWebImageSupport.refererHeader(for: URL(string: "https://blog.example/posts/1")),
            "https://blog.example/"
        )
        XCTAssertNil(RssWebImageSupport.refererHeader(for: URL(string: "file:///etc/passwd")))
        XCTAssertNil(RssWebImageSupport.unwrapOriginalImageURL("file:///etc/passwd"))
        XCTAssertNil(RssWebImageSupport.unwrapOriginalImageURL("javascript:alert(1)"))
        XCTAssertNil(RssWebImageSupport.unwrapOriginalImageURL("flare://login"))
        XCTAssertNil(RssWebImageSupport.mediaImageDeeplinkURL(fromClickURL: "file:///etc/passwd", articleURL: nil))
    }

    func testShouldAllowMainFrameNavigationHandlesNilBaseURLAboutBlank() {
        XCTAssertTrue(
            RssWebImageSupport.shouldAllowMainFrameNavigation(
                targetURL: URL(string: "about:blank")!,
                navigationType: .other,
                baseURL: nil
            )
        )
        XCTAssertFalse(
            RssWebImageSupport.shouldAllowMainFrameNavigation(
                targetURL: URL(string: "https://external.example/page")!,
                navigationType: .linkActivated,
                baseURL: URL(string: "https://blog.example/post")!
            )
        )
    }

    private func eventually(_ condition: @escaping @MainActor () async -> Bool, timeout: TimeInterval = 10) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if await condition() { return }
            try await Task.sleep(for: .milliseconds(30))
        }
        XCTFail("Condition not met within \(timeout)s")
    }
}

@MainActor
private final class TestNavDelegate: NSObject, WKNavigationDelegate {
    var lastClickedImageURL: String?

    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping @MainActor (WKNavigationActionPolicy) -> Void
    ) {
        guard let url = navigationAction.request.url else {
            decisionHandler(.allow)
            return
        }
        if url.scheme == "flare-media-image",
           let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
           let imageUrl = components.queryItems?.first(where: { $0.name == "url" })?.value {
            lastClickedImageURL = imageUrl
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }
}

private final class SilentRssNotification: NSObject, InAppNotification {
    nonisolated func onError(message: Message, throwable: KotlinThrowable) {}
    nonisolated func onProgress(message: Message, progress: Int32, total: Int32) {}
    nonisolated func onSuccess(message: Message) {}
}

@MainActor
private final class RssTestImageServer {
    private let listener: NWListener
    private let pngBytes: Data
    var port: UInt16? { listener.port?.rawValue }

    init() throws {
        pngBytes = Data(base64Encoded:
            "iVBORw0KGgoAAAANSUhEUgAAAAoAAAAKCAYAAACNMs+9AAAAFUlEQVR42mP8z8BQz0AEYBxVSF+FABJADveWkH6oAAAAAElFTkSuQmCC"
        )!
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
                case "/not-an-image.html":
                    let body = Data("<html><body>secret</body></html>".utf8)
                    response = Data("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n".utf8) + body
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
