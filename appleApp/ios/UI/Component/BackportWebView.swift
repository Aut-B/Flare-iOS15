import SwiftUI
import WebKit

struct BackportWebView: UIViewRepresentable {
    let webView: WKWebView

    func makeUIView(context: Context) -> WKWebView { webView }

    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

#if os(iOS)
/// iOS 15 专用容器：等 WebView 真正进入窗口层级后再发起加载。
/// makeUIView 里立即 load 时视图还没附着（初始 frame 为 0），x.com 这类
/// 重 JS 页面会以空视口启动、渲染成一片白屏；上游 iOS 26 版是在 WebView 的
/// onAppear 里加载的，这里把时机对齐——didMoveToWindow 时窗口非空即加载。
final class BackportWebViewContainer: WKWebView {
    var pendingRequest: URLRequest?
    private var hasStartedLoad = false

    override func didMoveToWindow() {
        super.didMoveToWindow()
        guard !hasStartedLoad, window != nil, let request = pendingRequest else { return }
        hasStartedLoad = true
        load(request)
    }
}
#endif
