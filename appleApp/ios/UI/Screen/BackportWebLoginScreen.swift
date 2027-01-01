import SwiftUI
import WebKit
import UIKit
import Perception
import FlareAppleUI
import NavigationBackport

struct BackportWebLoginScreen: View {
    @Environment(\.dismiss) var dismiss
    let session: WebLoginSession
    private var viewModel: BackportWebLoginViewModel? { session.viewModel as? BackportWebLoginViewModel }
    /// 诊断日志面板开关。
    @State private var showDebugLog = false

    var body: some View {
        let initialOrigin = webLoginHTTPSOrigin(URL(string: session.url))
        NBNavigationStack {
            ProxyWebContent.content(proxy: session.proxy) { route in
                // iOS 15 回退：viewModel 是 @Perceptible，NBNavigationStack 的内容闭包
                // 是惰性求值的，必须把读取点包进 WithPerceptionTracking，否则
                // 加载状态/错误状态变化时视图不会重算。
                WithPerceptionTracking {
                    Group {
                        if let viewModel, viewModel.route === route {
                            ZStack {
                                BackportWebView(webView: viewModel.webView)
                                    .task { await viewModel.pollCookies() }
                                if viewModel.isLoading {
                                    ProgressView()
                                        .progressViewStyle(.circular)
                                }
                                // 加载失败时给出可见的错误与重试入口，不再是一片纯白。
                                if let loadError = viewModel.loadError {
                                    VStack(spacing: 12) {
                                        Image(systemName: "exclamationmark.icloud")
                                            .font(.system(size: 40))
                                            .foregroundStyle(.secondary)
                                        Text("加载失败")
                                            .font(.headline)
                                        Text(loadError)
                                            .font(.footnote)
                                            .foregroundStyle(.secondary)
                                            .multilineTextAlignment(.center)
                                        Button {
                                            viewModel.loadError = nil
                                            viewModel.webView.reload()
                                        } label: {
                                            Text("重试")
                                        }
                                        .buttonStyle(.borderedProminent)
                                    }
                                    .padding(24)
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                                    .background(Color(.secondarySystemBackground))
                                }
                                // 诊断入口：X 登录「输入邮箱后走不到下一步」这类 JS 流程卡死，
                                // 只能靠页面内部的 fetch/XHR/window.open 事件定位。
                                VStack {
                                    Spacer()
                                    HStack {
                                        Spacer()
                                        Button {
                                            showDebugLog = true
                                        } label: {
                                            Text("诊断")
                                                .font(.caption2)
                                                .padding(.horizontal, 10)
                                                .padding(.vertical, 6)
                                                .background(.black.opacity(0.55))
                                                .foregroundStyle(.white)
                                                .clipShape(Capsule())
                                        }
                                        .padding(12)
                                    }
                                }
                                .allowsHitTesting(true)
                            }
                        } else {
                            ProgressView()
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                .task(id: ObjectIdentifier(route)) { [session] in
                    let viewModel = session.viewModel as? BackportWebLoginViewModel
                    guard route.isValid, viewModel?.route !== route else { return }
                    session.viewModel = BackportWebLoginViewModel(
                        onCookie: { [weak session] cookies in
                            session?.checkCookies(cookies)
                        },
                        onUserAgent: { [weak session] userAgent in
                            session?.updateUserAgent(userAgent)
                        },
                        url: session.url,
                        route: route
                    )
                }
            }
            .toolbar {
                ToolbarItem(placement: .principal) {
                    WebLoginOriginLabel(current: viewModel?.currentOrigin ?? initialOrigin ?? "", initial: initialOrigin)
                }
                ToolbarItem(placement: .cancellationAction) {
                    Button { dismiss() } label: { Label("Cancel", systemImage: "xmark") }
                }
            }
        }
        .background(
            // 给 WKDelegate 提供宿主 VC：window.open 的真子窗口要从这里全屏 present。
            // pageSheet 在 iOS 15 上带高斯模糊背景且一被下拉关闭流程就断，
            // 所以子窗口用 fullScreen。
            HostingControllerFinder(onFound: { controller in
                viewModel?.hostController = controller
            })
        )
        .onDisappear {
            // 登录流程结束（成功/取消）时关掉还挂着的 window.open 子窗口。
            if let child = viewModel?.hostController?.presentedViewController as? ChildWebViewController {
                child.dismiss(animated: true)
            }
        }
        .sheet(isPresented: $showDebugLog) {
            NBNavigationStack {
                WithPerceptionTracking {
                    debugLogSheet
                }
            }
        }
    }

    @ViewBuilder
    private var debugLogSheet: some View {
        let lines = viewModel?.debugLog ?? []
        List {
            ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                Text(line)
                    .font(.system(size: 10, design: .monospaced))
                    .textSelection(.enabled)
            }
        }
        .navigationTitle("登录诊断日志")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button {
                    UIPasteboard.general.string = lines.joined(separator: "\n")
                } label: {
                    Label {
                        Text("复制")
                    } icon: {
                        Image(systemName: "doc.on.doc")
                    }
                }
            }
            ToolbarItem(placement: .confirmationAction) {
                Button {
                    showDebugLog = false
                } label: {
                    Label {
                        Text("关闭")
                    } icon: {
                        Image(systemName: "xmark")
                    }
                }
            }
        }
    }
}

/// window.open 的真子窗口容器：iOS 15 上系统默认把新窗口呈现成带高斯模糊的
/// pageSheet，一被下拉关闭登录流程就断；这里用自己的 fullScreen VC。
final class ChildWebViewController: UIViewController {
    let webView: WKWebView

    init(webView: WKWebView) {
        self.webView = webView
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) has not been implemented")
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        overrideUserInterfaceStyle = .dark
        view.backgroundColor = .black
        webView.frame = view.bounds
        webView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(webView)

        let closeButton = UIButton(type: .system)
        closeButton.setImage(UIImage(systemName: "xmark"), for: .normal)
        closeButton.tintColor = .white
        closeButton.backgroundColor = UIColor.black.withAlphaComponent(0.55)
        closeButton.layer.cornerRadius = 18
        closeButton.frame = CGRect(x: 12, y: 48, width: 36, height: 36)
        closeButton.addTarget(self, action: #selector(close), for: .touchUpInside)
        view.addSubview(closeButton)
    }

    @objc private func close() {
        dismiss(animated: true)
    }
}

/// 从 SwiftUI 视图树里拿宿主 UIViewController（responder 链向上找）。
private extension UIView {
    var parentViewController: UIViewController? {
        var responder: UIResponder? = self
        while let current = responder {
            if let controller = current as? UIViewController {
                return controller
            }
            responder = current.next
        }
        return nil
    }
}

private struct HostingControllerFinder: UIViewRepresentable {
    var onFound: (UIViewController) -> Void

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.isUserInteractionEnabled = false
        view.isHidden = true
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        if let controller = uiView.parentViewController {
            onFound(controller)
        }
    }
}

class WKDelegate: NSObject, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
    let route: WebViewProxyRoute
    let decidePolicy: () -> Void
    var onOriginChange: (String) -> Void = { _ in }
    /// 加载失败/开始时把状态送到界面（ViewModel 初始化完成后赋值）。
    weak var owner: BackportWebLoginViewModel?

    init(route: WebViewProxyRoute, decidePolicy: @escaping () -> Void
    ) {
        self.route = route
        self.decidePolicy = decidePolicy
    }

    private static let timeFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss.SSS"
        return formatter
    }()

    private func log(_ text: String) {
        let stamp = Self.timeFormatter.string(from: Date())
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.owner?.appendDebug("\(stamp) \(text)")
        }
    }

    // MARK: - 导航策略

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard route.isValid else { return .cancel }
        log("导航: \(navigationAction.request.httpMethod ?? "?") \(navigationAction.request.url?.absoluteString ?? "nil")")
        guard navigationAction.targetFrame?.isMainFrame != false else {
            return .allow
        }
        guard let origin = webLoginHTTPSOrigin(navigationAction.request.url) else {
            return .cancel
        }
        onOriginChange(origin)
        return .allow
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse) async -> WKNavigationResponsePolicy {
        guard route.isValid else { return .cancel }
        log("响应: \(navigationResponse.response.url?.absoluteString ?? "nil")")
        decidePolicy()
        return webLoginHTTPSOrigin(navigationResponse.response.url) == nil ? .cancel : .allow
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        log("开始加载: \(webView.url?.absoluteString ?? "nil")")
        owner?.isLoading = true
        owner?.loadError = nil
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        log("加载完成: \(webView.url?.absoluteString ?? "nil")")
        owner?.isLoading = false
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        reportError(error)
        route.report(error)
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        reportError(error)
        route.report(error)
    }

    private func reportError(_ error: Error) {
        let nsError = error as NSError
        // window.open 拦截是我们主动 cancel 的导航，不算加载失败。
        if nsError.domain == NSURLErrorDomain, nsError.code == NSURLErrorCancelled {
            return
        }
        log("加载失败: \(error.localizedDescription)")
        owner?.isLoading = false
        owner?.loadError = error.localizedDescription
    }

    // MARK: - WKUIDelegate（window.open / 子窗口）

    /// window.open：创建真正的子窗口并全屏呈现。系统默认的模态 pageSheet
    /// （高斯模糊）一被下拉关闭流程就断；自己的 fullScreen VC 可控可关。
    /// 已经开着子窗口时不再嵌套，直接复用。
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        let request = navigationAction.request
        log("window.open: \(request.httpMethod ?? "?") \(request.url?.absoluteString ?? "nil")")

        if let existing = owner?.hostController?.presentedViewController as? ChildWebViewController {
            existing.webView.load(request)
            return existing.webView
        }

        guard let scheme = request.url?.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else {
            // 占位窗口（about:blank/javascript:）不接管，交给页面自己处理。
            return nil
        }

        // 用系统传入的 configuration 建子窗口（dataStore 与登录页共享，
        // cookie 写入对父窗口可见）。注意必须手动 load——系统不会自动加载。
        let child = WKWebView(frame: .zero, configuration: configuration)
        child.uiDelegate = self
        child.navigationDelegate = self
        child.customUserAgent = webView.customUserAgent
        child.load(request)

        if let host = owner?.hostController {
            let controller = ChildWebViewController(webView: child)
            controller.modalPresentationStyle = .fullScreen
            host.present(controller, animated: true)
        } else {
            log("window.open 无宿主 VC，退回主窗口加载")
            webView.load(request)
        }
        return child
    }

    /// JS window.close()：把对应子窗口收掉。
    func webViewDidClose(_ webView: WKWebView) {
        log("webViewDidClose")
        if let child = owner?.hostController?.presentedViewController as? ChildWebViewController,
           child.webView === webView {
            child.dismiss(animated: true)
        }
    }

    // MARK: - JS 诊断回传

    /// 登录页注入的脚本把 js_error / promise_reject / fetch / xhr /
    /// window_open / submit 事件回传到这里，「输入邮箱后走不到下一步」
    /// 这类卡死只能靠这些事件定位（是 XHR 403 风控、JS 报错还是弹窗被拦）。
    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let body = message.body as? [String: Any],
              let type = body["type"] as? String,
              let detail = body["detail"] as? String else {
            return
        }
        log("\(type): \(detail)")
    }
}

/// WKUserContentController 强引用 message handler，用代理断开环：
/// controller → proxy -(weak)→ WKDelegate -(weak)→ ViewModel。
private final class MessageHandlerProxy: NSObject, WKScriptMessageHandler {
    weak var delegate: WKScriptMessageHandler?

    init(delegate: WKScriptMessageHandler) {
        self.delegate = delegate
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        delegate?.userContentController(userContentController, didReceive: message)
    }
}

@Perceptible
final class BackportWebLoginViewModel: WebLoginPageModel {
    let route: WebViewProxyRoute
    let url: String
    let onCookie: ([HTTPCookie]) -> Void
    let onUserAgent: (String?) -> Void
    var currentOrigin: String
    /// WebView 是否还在加载。x.com 在 iPhone 6S 上首屏可能要十几秒，
    /// 没有指示时看起来就像「点进去一片白屏」。
    var isLoading = true
    /// 最近一次加载失败的用户可读信息；nil 表示正常。
    var loadError: String?
    /// 登录页内部事件流水（诊断用），最多保留 80 条。
    var debugLog: [String] = []
    /// window.open 子窗口的呈现宿主（登录屏的 UIHostingController）。
    @PerceptionIgnored weak var hostController: UIViewController?
    @PerceptionIgnored private var userAgentResolved = false
    @PerceptionIgnored private var evaluatingUserAgent = false
    @PerceptionIgnored private var userAgentTask: Task<Void, Never>?
    @PerceptionIgnored private lazy var delegate: WKDelegate = {
        let delegate = WKDelegate(route: route) { [weak self] in
            guard let self else { return }
            self.triggerUserAgentRefresh()
            route.dataStore.httpCookieStore.getAllCookies { cookies in
                guard self.route.isValid else { return }
                self.onCookie(cookies)
            }
        }
        delegate.onOriginChange = { [weak self] origin in
            self?.currentOrigin = origin
        }
        delegate.owner = self
        return delegate
    }()
    @PerceptionIgnored private(set) lazy var webView: WKWebView = {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = route.dataStore
        configuration.defaultWebpagePreferences.allowsContentJavaScript = true
        // iOS 15 回退：WKPreferences.javaScriptCanOpenWindowsAutomatically 默认 false，
        // window.open 会被静默拦掉（页面像卡住）。打开后 window.open 会走
        // uiDelegate 的 createWebViewWith，由 WKDelegate 创建真子窗口。
        configuration.preferences.javaScriptCanOpenWindowsAutomatically = true
        // 诊断脚本：documentStart 注入，把页面内部的 JS 错误 / fetch / XHR /
        // window.open / 表单提交事件回传到 native（见 WKDelegate.userContentController）。
        let userContentController = WKUserContentController()
        userContentController.addUserScript(
            WKUserScript(
                source: Self.debugScript,
                injectionTime: .atDocumentStart,
                forMainFrameOnly: false
            )
        )
        userContentController.add(MessageHandlerProxy(delegate: delegate), name: "flareLoginDebug")
        configuration.userContentController = userContentController
        let webView = BackportWebViewContainer(frame: .zero, configuration: configuration)
        webView.customUserAgent = "Mozilla/5.0 (iPhone; CPU iPhone OS 15_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.0 Mobile/15E148 Safari/604.1"
        // uiDelegate 与 navigationDelegate 都由 WKDelegate 承担：
        // window.open 的拦截在 uiDelegate，URL 策略在 navigationDelegate。
        webView.uiDelegate = delegate
        webView.navigationDelegate = delegate
        route.onStop { [weak self, weak webView] in
            self?.userAgentTask?.cancel()
            webView?.navigationDelegate = nil
            webView?.uiDelegate = nil
        }
        route.bind(webView)
        // iOS 15 回退：不在懒加载初始化里立即 load，等 BackportWebViewContainer
        // 进入窗口层级（didMoveToWindow）后再发起请求，避免 x.com 首屏白屏。
        if route.isValid, let requestURL = URL(string: url), webLoginHTTPSOrigin(requestURL) != nil {
            webView.pendingRequest = URLRequest(url: requestURL)
        }
        userAgentTask = Task { @MainActor [weak self, weak webView] in
            await self?.refreshUserAgent(using: webView)
        }
        return webView
    }()

    init(
        onCookie: @escaping ([HTTPCookie]) -> Void,
        onUserAgent: @escaping (String?) -> Void,
        url: String,
        route: WebViewProxyRoute
    ) {
        self.route = route
        self.onCookie = onCookie
        self.onUserAgent = onUserAgent
        self.url = url
        self.currentOrigin = webLoginHTTPSOrigin(URL(string: url)) ?? ""
    }

    private func triggerUserAgentRefresh() {
        guard !userAgentResolved, !evaluatingUserAgent, route.isValid else { return }
        userAgentTask = Task { @MainActor [weak self] in
            guard let self else { return }
            await self.refreshUserAgent(using: self.webView)
        }
    }

    func refreshUserAgent(using targetWebView: WKWebView?) async {
        guard !userAgentResolved, !evaluatingUserAgent, route.isValid, let targetWebView else { return }
        evaluatingUserAgent = true
        defer { evaluatingUserAgent = false }
        guard let ua = try? await targetWebView.evaluateJavaScript("navigator.userAgent") as? String else { return }
        let trimmed = ua.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        userAgentResolved = true
        onUserAgent(trimmed)
    }

    func getCookies() {
        route.dataStore.httpCookieStore.getAllCookies { cookies in
            guard self.route.isValid else { return }
            self.onCookie(cookies)
        }
    }

    func appendDebug(_ line: String) {
        debugLog.append(line)
        if debugLog.count > 80 {
            debugLog.removeFirst(debugLog.count - 80)
        }
    }

    func pollCookies() async {
        await refreshUserAgent(using: webView)
        while !Task.isCancelled && route.isValid {
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            guard !Task.isCancelled && route.isValid else { return }
            await refreshUserAgent(using: webView)
            getCookies()
        }
    }

    /// 登录页内部事件采集脚本。注入时机 atDocumentStart，先于页面自身脚本执行，
    /// 因此 fetch/XHR/window.open 的包装不会被页面绕过。
    static let debugScript = #"""
(function(){
var h = window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.flareLoginDebug;
function send(t, d){ if(!h) return; try { h.postMessage({type: t, detail: String(d).substring(0, 300)}); } catch(e){} }
send('injected', location.href);
window.addEventListener('error', function(e){
  send('js_error', (e.message || '?') + ' @' + ((e.filename || '?').split('/').pop()) + ':' + (e.lineno || 0));
});
window.addEventListener('unhandledrejection', function(e){
  var r = e.reason;
  send('promise_reject', (r && (r.message || r.status || r.code)) || String(r));
});
var of = window.fetch;
if (typeof of === 'function') {
  window.fetch = function(){
    var input = arguments[0];
    var url = (typeof input === 'string') ? input : ((input && input.url) || '?');
    send('fetch', url);
    var p = of.apply(this, arguments);
    if (p && p.then) {
      p.then(function(r){ send('fetch_done', r.status + ' ' + url); },
             function(err){ send('fetch_fail', ((err && err.message) || err) + ' ' + url); });
    }
    return p;
  };
}
var oo = window.open;
window.open = function(){ send('window_open', arguments[0]); return oo.apply(this, arguments); };
var xo = XMLHttpRequest.prototype.open, xs = XMLHttpRequest.prototype.send;
XMLHttpRequest.prototype.open = function(m, u){
  this.__flareUrl = m + ' ' + ((typeof u === 'string') ? u : ((u && u.url) || '?'));
  return xo.apply(this, arguments);
};
XMLHttpRequest.prototype.send = function(){
  var x = this;
  try {
    x.addEventListener('loadend', function(){ send('xhr', (x.__flareUrl || '?') + ' -> ' + x.status); });
    x.addEventListener('error', function(){ send('xhr_error', x.__flareUrl || '?'); });
    x.addEventListener('timeout', function(){ send('xhr_timeout', x.__flareUrl || '?'); });
  } catch(e) {}
  return xs.apply(this, arguments);
};
document.addEventListener('submit', function(e){ send('submit', (e.target && e.target.action) || 'form'); }, true);
window.addEventListener('DOMContentLoaded', function(){ send('dom_ready', location.href); });
})();
"""#
}