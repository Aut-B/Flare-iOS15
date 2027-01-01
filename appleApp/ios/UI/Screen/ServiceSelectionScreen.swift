import SwiftUI
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import AuthenticationServices
import Foundation
import WebKit
import UIKit
import FlareAppleCore

/// 「粘贴 Cookie 登录」的文案与校验提示。
///
/// iOS 15 的 WebView 在 6s 这类老机器上连 X / Instagram / 小红书的登录页都
/// 加载不出来，所以所有 cookie 类平台都额外给一条「从别处复制 Cookie 贴进来」
/// 的通道 —— 和网页登录等价，只是把抓 cookie 这一步放到外面做。
struct CookieLoginHint {
    let platformName: String
    /// 必须包含的 cookie 名，用来给出能看懂的失败原因。
    let requiredKeys: String
    /// 判断「有没有登录态」的那一项。只贴了值没贴名字时，按它补上。
    let primaryKey: String
    let example: String

    var instruction: String {
        "iOS 15 的 WebView 无法完成 \(platformName) 网页登录。请在手机浏览器或电脑上登录 \(platformName)，把 Cookie 复制过来（需要 \(requiredKeys)）。只复制 \(primaryKey) 后面那串值也可以，会自动补上名字。"
    }

    var placeholder: String {
        "整行粘贴，或只贴 \(primaryKey) 的值（形如 \(example)）"
    }

    var actionTitle: String {
        "用 Cookie 登录 \(platformName)"
    }

    var invalidMessage: String {
        "Cookie 无效：没有找到 \(requiredKeys)。请确认复制的是登录后的 Cookie，且没有过期。"
    }

    /// 把用户可能贴进来的各种形态归一成 `k=v; k=v`。
    ///
    /// 最常见的错误是只复制了 `web_session` 后面那串值 —— 少了 `web_session=`
    /// 前缀，校验就找不到登录态。这里直接补上，别让人卡在格式上。
    func normalize(_ raw: String) -> String {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return text }
        if text.lowercased().hasPrefix("cookie:") {
            text = String(text.dropFirst("cookie:".count))
        }
        // 一行一条的粘贴方式：先按行拼回一行。
        text = text
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }
            .joined(separator: "; ")
        text = text.trimmingCharacters(in: CharacterSet(charactersIn: "; "))

        if !text.contains("=") {
            // DevTools 里按列复制会得到「web_session: xxxx」这种冒号形式。
            if let colon = text.range(of: ":") {
                let head = text[text.startIndex..<colon.lowerBound]
                    .trimmingCharacters(in: .whitespaces)
                let value = text[colon.upperBound...]
                    .trimmingCharacters(in: .whitespaces)
                if !value.isEmpty, head.isEmpty || head == primaryKey {
                    return "\(primaryKey)=\(value)"
                }
            }
            // 纯值：直接补上名字。
            return "\(primaryKey)=\(text)"
        }
        return text
    }

    /// 按平台决定要不要显示粘贴框。返回 nil 的平台还是走原来的网页登录。
    static func forPlatform(platformId: String, host: String) -> CookieLoginHint? {
        let p = platformId.lowercased()
        let h = host.lowercased()
        if p.contains("twitter") || p == "x" || h.contains("twitter") || h.contains("x.com") {
            return CookieLoginHint(
                platformName: "X",
                requiredKeys: "auth_token 与 ct0",
                primaryKey: "auth_token",
                example: "auth_token=...; ct0=..."
            )
        }
        if p.contains("instagram") || h.contains("instagram") {
            return CookieLoginHint(
                platformName: "Instagram",
                requiredKeys: "sessionid 与 ds_user_id",
                primaryKey: "sessionid",
                example: "sessionid=...; ds_user_id=..."
            )
        }
        if p.contains("xiaohongshu") || h.contains("xiaohongshu") {
            return CookieLoginHint(
                platformName: "小红书",
                requiredKeys: "web_session",
                primaryKey: "web_session",
                example: "web_session=...; a1=..."
            )
        }
        // 微信读书不在这里给粘贴框：它的登录表单里已经自带 Cookie 输入框
        // （Kotlin 侧 WeReadLoginProvider 直接给了一个输入框 + 说明），
        // 再给一个就重复了。
        return nil
    }
}

private enum ServiceSelectionAnimation {
    static let standard: Animation = .easeInOut(duration: 0.22)
    static let panel: AnyTransition = .asymmetric(
        insertion: .opacity.combined(with: .move(edge: .bottom)),
        removal: .opacity
    )
    static let inline: AnyTransition = .asymmetric(
        insertion: .opacity.combined(with: .scale(scale: 0.96)),
        removal: .opacity
    )
}

struct ServiceSelectionScreen: View {
    let toHome: () -> Void
    @StateObject private var presenter: KotlinPresenter<ServiceSelectState>
    @State private var instanceInput = ""
    @State private var selectedMethods: [String: LoginMethodType] = [:]

    init(toHome: @escaping () -> Void) {
        self.toHome = toHome
        self._presenter = .init(wrappedValue: .init(presenter: ServiceSelectPresenter(toHome: toHome)))
    }

    var body: some View {
        List {
            Section {
                header
                    .flareTextBackground(.flareSystemGroupedBackground)
                    .listRowBackground(Color.clear)
            }

            Section {
                instanceInputView(state: presenter.state)
            } footer: {
                Text(ServiceSelectCopy.welcomeHint)
            }

            if let node = detectedNode(from: presenter.state.detectedPlatformId), presenter.state.canNext {
                Section {
                    loginContent(state: presenter.state, node: node)
                        .id("login-\(node.platformId)-\(node.host)")
                        .transition(ServiceSelectionAnimation.panel)
                }
            } else {
                Section {
                    recommendedInstances(state: presenter.state)
                        .id("recommendations")
                        .transition(ServiceSelectionAnimation.panel)
                } header: {
                    Text(ServiceSelectCopy.welcomeListHint)
                }
            }
        }
        .listStyle(.insetGrouped)
        .animation(ServiceSelectionAnimation.standard, value: serviceContentKey(state: presenter.state))
        .backportOnChange(of: instanceInput) { _, newValue in
            presenter.state.setFilter(value: newValue)
        }
    }

    private var header: some View {
        VStack(spacing: 8) {
            Text(ServiceSelectCopy.welcomeTitle)
                .font(.title)
                .fontWeight(.semibold)
                .multilineTextAlignment(.center)
            Text(ServiceSelectCopy.welcomeMessage)
                .font(.body)
                .flareSecondaryText()
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: 520)
    }

    private func instanceInputView(state: ServiceSelectState) -> some View {
        TextField(ServiceSelectCopy.instancePlaceholder, text: $instanceInput)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .keyboardType(.URL)
            .submitLabel(.done)
            .disabled(state.loading)
            .onSubmit {
                state.setFilter(value: instanceInput)
            }
            .safeAreaInset(edge: .leading) {
                platformIndicator(state: state)
                    .frame(width: 24, height: 24)
            }
            .safeAreaInset(edge: .trailing) {
                Button {
                    instanceInput = ""
                    state.setFilter(value: "")
                    selectedMethods.removeAll()
                } label: {
                    Image(fontAwesome: instanceInput.isEmpty ? .magnifyingGlass : .xmark)
                        .resizable()
                        .scaledToFit()
                        .frame(width: 16, height: 16)
                }
                .buttonStyle(.plain)
                .flareSecondaryText()
                .disabled(instanceInput.isEmpty)
                .accessibilityLabel(Text(instanceInput.isEmpty ? ServiceSelectCopy.search : ServiceSelectCopy.clear))
            }
            .frame(maxWidth: 420)
    }

    @ViewBuilder
    private func platformIndicator(state: ServiceSelectState) -> some View {
        ZStack {
            switch onEnum(of: state.detectedPlatformId) {
            case .success(let success):
                TabIcon(icon: success.data.platformIcon, size: 24)
                    .transition(ServiceSelectionAnimation.inline)
                    .accessibilityLabel(
                        Text(
                            verbatim: String(
                                format: String(localized: "service_select_detected_platform"),
                                success.data.platformId
                            )
                        )
                    )
            case .loading:
                ProgressView()
                    .controlSize(.small)
                    .transition(ServiceSelectionAnimation.inline)
                    .accessibilityLabel(Text("service_select_detecting_platform"))
            case .error:
                Image(systemName: "questionmark.circle")
                    .flareSecondaryText()
                    .transition(ServiceSelectionAnimation.inline)
                    .accessibilityLabel(Text("service_select_unknown_platform"))
            }
        }
        .animation(ServiceSelectionAnimation.standard, value: platformIndicatorKey(state: state))
    }

    @ViewBuilder
    private func loginContent(state: ServiceSelectState, node: NodeData) -> some View {
        if !node.loginMethods.isEmpty {
            let key = "\(node.platformId)-\(node.host)"
            VStack(spacing: 14) {
                platformHeader(state: state, node: node)

                if node.compatibleMode {
                    Text(ServiceSelectCopy.compatibilityWarning(node.software))
                        .font(.caption)
                        .flareSecondaryText()
                        .multilineTextAlignment(.center)
                        .transition(ServiceSelectionAnimation.inline)
                }

                LoginPanel(
                    methods: node.loginMethods,
                    selectedMethod: Binding(
                        get: { selectedMethods[key] },
                        set: { selectedMethods[key] = $0 }
                    ),
                    flowId: key,
                    cookieHint: CookieLoginHint.forPlatform(
                        platformId: node.platformId,
                        host: node.host
                    ),
                    agreementUrl: state.agreementUrl(platformId: node.platformId, host: node.host)
                ) { method in
                    state.createLoginHandler(
                        platformId: node.platformId,
                        host: node.host,
                        methodType: method,
                        redirectUri: nil,
                    )
                }
            }
        }
    }

    private func platformHeader(state: ServiceSelectState, node: NodeData) -> some View {
        HStack(spacing: 8) {
            TabIcon(icon: node.platformIcon, size: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(node.platformDisplayNameText.text)
                    .font(.headline)
                Text(node.host)
                    .font(.caption)
                    .flareSecondaryText()
            }
            Spacer()
        }
    }

    private func recommendedInstances(state: ServiceSelectState) -> some View {
        PagingView(
            data: state.instances,
            successContent: { instance in
                ServiceInstanceRow(
                    instance: instance
                ) {
                    select(instance: instance, state: state)
                }
            },
            loadingContent: {
                ServiceInstancePlaceholderRow()
            },
            errorContent: { error, retry in
                ListErrorView(error: error, onRetry: retry)
            },
            emptyContent: {
                Text(ServiceSelectCopy.emptyMessage)
                    .font(.headline)
                    .flareSecondaryText()
                    .frame(maxWidth: .infinity)
                    .padding()
            }
        )
    }

    private func select(instance: UiInstance, state: ServiceSelectState) {
        withAnimation(ServiceSelectionAnimation.standard) {
            instanceInput = instance.domain
            state.setFilter(value: instance.domain)
            selectedMethods.removeAll()
        }
    }

    private func detectedNode(from state: UiState<NodeData>) -> NodeData? {
        guard case .success(let success) = onEnum(of: state) else {
            return nil
        }
        return success.data
    }

    private func serviceContentKey(state: ServiceSelectState) -> String {
        if let node = detectedNode(from: state.detectedPlatformId), state.canNext {
            return "login-\(node.platformId)-\(node.host)-\(node.compatibleMode)"
        }
        return "recommendations"
    }

    private func platformIndicatorKey(state: ServiceSelectState) -> String {
        switch onEnum(of: state.detectedPlatformId) {
        case .success(let success):
            return "success-\(success.data.platformId)-\(success.data.host)"
        case .loading:
            return "loading"
        case .error:
            return "error"
        }
    }

}

struct ReloginScreen: View {
    let target: ReloginTarget
    let toHome: () -> Void
    @Environment(\.dismiss) private var dismiss

    @StateObject private var presenter: KotlinPresenter<ReloginState>
    @State private var selectedMethod: LoginMethodType?

    init(target: ReloginTarget, toHome: @escaping () -> Void) {
        self.target = target
        self.toHome = toHome
        self._presenter = .init(wrappedValue: .init(presenter: ReloginPresenter(target: target, onSuccess: toHome)))
    }

    var body: some View {
        List {
            Section {
                header
                    .flareTextBackground(.flareSystemGroupedBackground)
                    .listRowBackground(Color.clear)
            }

            Section {
                LoginPanel(
                    methods: presenter.state.methods,
                    selectedMethod: $selectedMethod,
                    flowId: "\(target.platformId)-\(target.accountKey)",
                    cookieHint: CookieLoginHint.forPlatform(
                        platformId: target.platformId,
                        host: target.accountKey.host
                    ),
                    agreementUrl: presenter.state.agreementUrl()
                ) { method in
                    presenter.state.createLoginHandler(methodType: method)
                }
            }
        }
        .listStyle(.insetGrouped)
        .navigationTitle(ServiceSelectCopy.loginExpired)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button {
                    dismiss()
                } label: {
                    Label {
                        Text("Cancel")
                    } icon: {
                        Image(fontAwesome: .xmark)
                    }
                }
            }
        }
    }

    private var header: some View {
        VStack(spacing: 8) {
            TabIcon(icon: presenter.state.platformIcon(), size: 36)
            Text(ServiceSelectCopy.loginExpired)
                .font(.title2.weight(.semibold))
                .multilineTextAlignment(.center)
            Text("\(target.accountKey.id)@\(target.accountKey.host)")
                .font(.headline)
                .multilineTextAlignment(.center)
            Text(ServiceSelectCopy.loginExpiredMessage)
                .font(.caption)
                .flareSecondaryText()
                .multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity)
    }
}

struct LoginPanel: View {
    let methods: [LoginMethodSpec]
    @Binding var selectedMethod: LoginMethodType?
    let flowId: String
    let cookieHint: CookieLoginHint?
    let agreementUrl: String?
    let createLoginHandler: (LoginMethodType) -> LoginMethodHandler

    var body: some View {
        if let firstMethod = methods.first {
            let method = selectedMethod ?? firstMethod.type
            VStack(spacing: 14) {
                if methods.count > 1 {
                    Picker("", selection: Binding(
                        get: { method },
                        set: { method in
                            withAnimation(ServiceSelectionAnimation.standard) {
                                selectedMethod = method
                            }
                        }
                    )) {
                        ForEach(methods.indices, id: \.self) { index in
                            Text(methods[index].title.text).tag(methods[index].type)
                        }
                    }
                    .pickerStyle(.segmented)
                    .transition(ServiceSelectionAnimation.inline)
                }

                LoginFlowView(handler: {
                    createLoginHandler(method)
                }, cookieHint: cookieHint)
                    .id("\(flowId)-\(method)")
                    .transition(ServiceSelectionAnimation.panel)

                LoginAgreementView(urlString: agreementUrl)
                    .transition(ServiceSelectionAnimation.inline)
            }
            .animation(ServiceSelectionAnimation.standard, value: "\(method)")
        }
    }
}

private struct LoginFlowView: View {
    @StateObject private var presenter: KotlinPresenter<LoginFlowPresenterState>
    @State private var qrContent: String?
    /// cookie 类平台（X / Instagram / 小红书）在 iOS 15 的 WebView 上走不完登录
    /// —— 6s 这类老机器连登录页都加载不出来。这里提供「粘贴会话 Cookie」的替代入口：
    /// 用户在别处登录后导出 Cookie 贴进来，直接喂给既有的 `canResume` / `resume`，
    /// 等价于 WebView 自动抓到的 cookie。
    @State private var pasteCookie = ""
    @State private var pasteError: String?
    let cookieHint: CookieLoginHint?
    @State private var webLogin: WebLoginSession?
    @State private var webCookieCheck = WebLoginSession.CookieCheck()

    init(handler: @escaping () -> LoginMethodHandler, cookieHint: CookieLoginHint? = nil) {
        self._presenter = .init(wrappedValue: .init(presenter: LoginFlowPresenter(handler: handler())))
        self.cookieHint = cookieHint
    }

    var body: some View {
        VStack(spacing: 12) {
            ForEach(presenter.state.flowState.fields, id: \.id) { field in
                LoginFieldView(field: field) { id, value in
                    presenter.state.updateField(id: id, value: value)
                } onSubmit: {
                    if let action = presenter.state.flowState.actions.first(where: { $0.enabled }) {
                        presenter.state.perform(actionId: action.id)
                    }
                }
                .transition(ServiceSelectionAnimation.inline)
            }

            if let qr = presenter.state.flowState.qrCode {
                if let content = qr.content {
                    QRLoginView(content: content, qrCode: qr)
                        .transition(ServiceSelectionAnimation.panel)
                } else {
                    Text(ServiceSelectCopy.pluginQRExpired)
                        .multilineTextAlignment(.center)
                }
            } else if let qrContent, !presenter.state.flowState.loading, presenter.state.flowState.error == nil {
                QRLoginView(content: qrContent)
                    .transition(ServiceSelectionAnimation.panel)
            }

            ForEach(presenter.state.flowState.actions, id: \.id) { action in
                Button {
                    presenter.state.perform(actionId: action.id)
                    if action.id == "cancel" {
                        withAnimation(ServiceSelectionAnimation.standard) {
                            qrContent = nil
                        }
                    }
                } label: {
                    progressButtonLabel(title: action.label.text, isLoading: presenter.state.flowState.loading)
                }
                .buttonStyle(.borderedProminent)
                .frame(maxWidth: .infinity)
                .disabled(!action.enabled || presenter.state.flowState.loading)
                .transition(ServiceSelectionAnimation.inline)
            }

            LoginErrorText(message: presenter.state.flowState.error)
                .transition(ServiceSelectionAnimation.inline)

            if let hint = cookieHint {
                Divider()
                VStack(spacing: 10) {
                    Text(hint.instruction)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    TextField(hint.placeholder, text: $pasteCookie)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .textFieldStyle(.roundedBorder)
                    Button {
                        let cookie = hint.normalize(pasteCookie)
                        pasteError = nil
                        guard !cookie.isEmpty else {
                            pasteError = "请先粘贴 Cookie 字符串。"
                            return
                        }
                        pasteCookie = cookie
                        if presenter.state.canResume(value: cookie) {
                            presenter.state.resume(value: cookie)
                        } else {
                            pasteError = hint.invalidMessage
                        }
                    } label: {
                        Text(hint.actionTitle)
                    }
                    .buttonStyle(.borderedProminent)
                    .frame(maxWidth: .infinity)
                    Button {
                        let raw = UIPasteboard.general.string ?? ""
                        let cookie = hint.normalize(raw)
                        pasteError = nil
                        guard !cookie.isEmpty else {
                            pasteError = "剪贴板为空，请先在别处复制 Cookie。"
                            return
                        }
                        pasteCookie = cookie
                        if presenter.state.canResume(value: cookie) {
                            presenter.state.resume(value: cookie)
                        } else {
                            pasteError = hint.invalidMessage
                        }
                    } label: {
                        Text("从剪贴板读取并登录")
                    }
                    .buttonStyle(.bordered)
                    .frame(maxWidth: .infinity)
                    if let pasteError {
                        Text(pasteError)
                            .font(.caption)
                            .foregroundStyle(.red)
                            .multilineTextAlignment(.center)
                    }
                }
                .transition(ServiceSelectionAnimation.inline)
            }
        }
        .animation(ServiceSelectionAnimation.standard, value: flowAnimationKey)
        .task {
            await collectEffects()
        }
        .sheet(isPresented: Binding(
            get: { webLogin != nil },
            set: { value in
                if !value {
                    closeWebLogin()
                }
            }
        )) {
            if let webLogin {
                if #available(iOS 26.0, *) {
                    WebLoginScreen(session: webLogin)
                } else {
                    BackportWebLoginScreen(session: webLogin)
                }
            }
        }
        .backportOnChange(of: webLogin?.completed) { _, completed in
            if completed == true {
                closeWebLogin()
            }
        }
    }

    private func collectEffects() async {
        for await effect in presenter.state.effects {
            switch onEnum(of: effect) {
            case .openUrl(let openUrl):
                await authenticate(url: openUrl.url)
            case .showQr(let showQr):
                withAnimation(ServiceSelectionAnimation.standard) {
                    qrContent = showQr.content
                }
            case .openWebCookieLogin(let webCookie):
                // Built-in requests can repeat before the sheet appears. Plugin attempts carry probes.
                if webCookie.probes.isEmpty, webLogin?.url == webCookie.url { continue }
                closeWebLogin()
                let presenter = presenter
                webLogin = WebLoginSession(url: webCookie.url, cookieCheck: webCookieCheck) { cookies, userAgent in
                    let snapshot = loginCookieSnapshot(
                        cookies: cookies,
                        probes: webCookie.probes,
                        fallbackUrl: webCookie.url,
                        userAgent: userAgent
                    )
                    return (try? await presenter.state.checkCookies(snapshot: snapshot)) == true
                }
            }
        }
    }

    private func closeWebLogin() {
        webLogin?.close()
        webLogin = nil
    }

    private func progressButtonLabel(title: String, isLoading: Bool) -> some View {
        HStack(spacing: 8) {
            if isLoading {
                ProgressView()
                    .controlSize(.small)
                    .transition(ServiceSelectionAnimation.inline)
            }
            Text(title)
        }
        .frame(maxWidth: .infinity)
    }

    private var flowAnimationKey: String {
        let flowState = presenter.state.flowState
        let fields =
            flowState.fields
                .map { "\($0.id):\($0.type):\($0.readOnly)" }
                .joined(separator: ",")
        let actions =
            flowState.actions
                .map { "\($0.id):\($0.label):\($0.enabled)" }
                .joined(separator: ",")
        return [
            fields,
            actions,
            "\(flowState.loading)",
            flowState.error ?? "",
            qrContent ?? "",
        ].joined(separator: "|")
    }

    private func authenticate(url: String) async {
        guard let authURL = URL(string: url) else {
            presenter.state.onExternalAuthenticationDismissed(
                error: URLError(.badURL).localizedDescription
            )
            return
        }
        do {
            // iOS 15 回退：SwiftUI 的 webAuthenticationSession 环境值是 iOS 16.4 API，
            // 这里改用 iOS 12 起就有的 ASWebAuthenticationSession。
            let response = try await FlareWebAuthSession.authenticate(
                using: authURL,
                callbackURLScheme: authURL.isPixivOAuthUrl ? "pixiv" : APPSCHEMA
            )
            presenter.state.resume(value: response.absoluteString)
        } catch is CancellationError {
            presenter.state.onExternalAuthenticationDismissed(error: nil)
        } catch {
            presenter.state.onExternalAuthenticationDismissed(
                error: error.isCanceledWebAuthentication ? nil : error.localizedDescription
            )
        }
    }
}

/// iOS 15 可用的 Web 登录会话封装，接口对齐 SwiftUI 的 `webAuthenticationSession`。
private final class FlareWebAuthSession: NSObject, ASWebAuthenticationPresentationContextProviding {
    private var session: ASWebAuthenticationSession?
    private var continuation: CheckedContinuation<URL, Error>?

    static func authenticate(using url: URL, callbackURLScheme: String?) async throws -> URL {
        let box = FlareWebAuthSession()
        return try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<URL, Error>) in
            box.continuation = continuation
            let session = ASWebAuthenticationSession(url: url, callbackURLScheme: callbackURLScheme) { callbackURL, error in
                if let callbackURL {
                    box.finish(.success(callbackURL))
                } else {
                    box.finish(.failure(error ?? URLError(.badURL)))
                }
            }
            box.session = session
            session.presentationContextProvider = box
            // 不用 ephemeral：与 Safari 共享 cookie 容器，x.com 这类对匿名容器敏感的
            // 登录流程才不会在中间步骤卡住。
            session.prefersEphemeralWebBrowserSession = false
            // ASWebAuthenticationSession 必须在主线程启动，否则 present 出来的网页
            // 事件链不完整（页面能显示、点了没反应）。
            DispatchQueue.main.async {
                if !session.start() {
                    box.finish(.failure(URLError(.cannotLoadFromNetwork)))
                }
            }
        }
    }

    private func finish(_ result: Result<URL, Error>) {
        let continuation = self.continuation
        self.continuation = nil
        // 断掉 session→闭包→box→session 的引用环，让本对象可以释放。
        session = nil
        switch result {
        case let .success(url):
            continuation?.resume(returning: url)
        case let .failure(error):
            continuation?.resume(throwing: error)
        }
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        // 前台 scene 的 keyWindow 优先；拿不到时退到该 scene 的任意窗口。
        if let scene = scenes.first(where: { $0.activationState == .foregroundActive }) ?? scenes.first {
            if let window = scene.windows.first(where: { $0.isKeyWindow }) ?? scene.windows.first {
                return window
            }
        }
        // 最后兜底：造一个可见窗口。绝不能再返回空 UIWindow()——
        // 那会把登录网页 present 到脱离层级的窗口上，触摸事件全部丢失，
        // 表现就是「页面出来了，点下一步没反应」。
        let fallbackWindow = UIWindow(frame: UIScreen.main.bounds)
        fallbackWindow.rootViewController = UIViewController()
        fallbackWindow.makeKeyAndVisible()
        return fallbackWindow
    }
}

private extension URL {
    var isPixivOAuthUrl: Bool {
        scheme == "https" &&
            host == "app-api.pixiv.net" &&
            path == "/web/v1/login"
    }
}

private extension Error {
    var isCanceledWebAuthentication: Bool {
        let error = self as NSError
        return error.domain == ASWebAuthenticationSessionErrorDomain &&
            error.code == ASWebAuthenticationSessionError.Code.canceledLogin.rawValue
    }
}

private struct LoginFieldView: View {
    let field: LoginField
    let onUpdate: (String, String) -> Void
    let onSubmit: () -> Void

    @State private var value: String

    init(
        field: LoginField,
        onUpdate: @escaping (String, String) -> Void,
        onSubmit: @escaping () -> Void
    ) {
        self.field = field
        self.onUpdate = onUpdate
        self.onSubmit = onSubmit
        self.value = field.value
    }

    var body: some View {
        Group {
            switch field.type {
            case .passwordInput:
                SecureField(field.label.text, text: $value)
                    .textContentType(.password)
            case .displayText:
                Text(field.value)
                    .font(.caption)
                    .flareSecondaryText()
                    .multilineTextAlignment(.center)
            default:
                TextField(field.label.text, text: $value)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .textContentType(field.id == "username" ? .username : nil)
            }
        }
        .textFieldStyle(.roundedBorder)
        .disabled(field.readOnly)
        .backportOnChange(of: value) { _, newValue in
            onUpdate(field.id, newValue)
        }
        .onSubmit {
            onSubmit()
        }

        LoginErrorText(message: field.error)
    }
}

private struct QRLoginView: View {
    let content: String
    var qrCode: LoginQrCode? = nil

    var body: some View {
        VStack(spacing: 10) {
            Text(qrCode.map { $0.hint?.text ?? ServiceSelectCopy.pluginQRHint } ?? ServiceSelectCopy.nostrQRHint)
                .font(.caption)
                .flareSecondaryText()
                .multilineTextAlignment(.center)
            QRCodeView(text: content)
                .frame(width: 220, height: 220)
                .background(.white, in: RoundedRectangle(cornerRadius: 8))
                .accessibilityLabel(qrCode == nil ? ServiceSelectCopy.nostrQRLinkLabel : ServiceSelectCopy.pluginQRLabel)
            HStack(spacing: 8) {
                ProgressView()
                    .controlSize(.small)
                Text(qrCode.map { $0.scanned ? ServiceSelectCopy.pluginQRScanned : ServiceSelectCopy.pluginQRWaiting }
                    ?? ServiceSelectCopy.nostrQRWaiting)
                    .font(.caption)
            }
            if qrCode == nil {
                Text(ServiceSelectCopy.nostrQRLinkLabel)
                    .font(.caption)
                    .flareSecondaryText()
                Text(content)
                    .font(.caption2)
                    .textSelection(.enabled)
                    .multilineTextAlignment(.center)
                    .lineLimit(4)
            }
        }
    }
}

private struct ServiceInstanceRow: View {
    let instance: UiInstance
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            Label {
                Text(instance.name)
                    .lineLimit(1)
                Text(instance.domain)
                    .lineLimit(1)
                if let description = instance.description_, !description.isEmpty {
                    Text(description)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                }
            } icon: {
                instanceIcon
                    .frame(width: 32, height: 32)
            }
        }
        .buttonStyle(.plain)
    }

    @ViewBuilder
    private var instanceIcon: some View {
        if let iconUrl = instance.iconUrl, !iconUrl.isEmpty {
            NetworkImage(data: UiMediaImage(url: iconUrl, proxy: ProxyRef.Global.shared))
                .frame(maxWidth: 32)
                .clipShape(RoundedRectangle(cornerRadius: 4))
        } else {
            TabIcon(icon: instance.platformIcon, size: 32)
        }
    }
}

private struct ServiceInstancePlaceholderRow: View {
    var body: some View {
        Label {
            Text("Placeholder")
                .lineLimit(1)
            Text("placeholder")
                .lineLimit(1)
            Text("Description Placeholder")
                .lineLimit(2)
                .multilineTextAlignment(.leading)
        } icon: {
            Image(systemName: "questionmark.circle")
        }
        .redacted(reason: .placeholder)
    }
}

private struct LoginErrorText: View {
    let message: String?

    var body: some View {
        if let message, !message.isEmpty {
            Text(message)
                .font(.caption)
                .foregroundStyle(.red)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .transition(ServiceSelectionAnimation.inline)
        }
    }
}

private struct LoginAgreementView: View {
    let urlString: String?

    var body: some View {
        if let urlString, let url = URL(string: urlString) {
            Text(agreement(url: url))
                .font(.caption)
                .flareSecondaryText()
                .multilineTextAlignment(.center)
        }
    }

    private func agreement(url: URL) -> AttributedString {
        var text = AttributedString(ServiceSelectCopy.loginAgreementPrefix + ServiceSelectCopy.eulaPrivacyPolicy + ".")
        if let range = text.range(of: ServiceSelectCopy.eulaPrivacyPolicy) {
            text[range].link = url
            text[range].foregroundColor = .accentColor
        }
        return text
    }
}

private enum ServiceSelectCopy {
    static let welcomeTitle = String(localized: "service_select_welcome_title", defaultValue: "Welcome to Flare")
    static let welcomeMessage = String(localized: "service_select_welcome_message", defaultValue: "Enter a server to get started.")
    static let welcomeHint = String(localized: "service_select_welcome_hint", defaultValue: "Flare supports Mastodon, Misskey, Bluesky, Nostr, and X.")
    static let welcomeListHint = String(localized: "service_select_welcome_list_hint", defaultValue: "Or choose from these servers")
    static let instancePlaceholder = String(localized: "service_select_instance_input_placeholder", defaultValue: "Instance URL")
    static let emptyMessage = String(localized: "service_select_empty_message", defaultValue: "No instances found")
    static let nostrQRHint = String(localized: "nostr_login_qr_hint", defaultValue: "Scan with Amber, Alby, or another Nostr Connect signer.")
    static let nostrQRWaiting = String(localized: "nostr_login_qr_waiting", defaultValue: "Waiting for signer approval...")
    static let nostrQRLinkLabel = String(localized: "nostr_login_qr_link_label", defaultValue: "Nostr Connect link")
    static let pluginQRHint = localizedPresentationString("plugin_login_qr_hint", fallback: "Scan this code with your phone.")
    static let pluginQRLabel = localizedPresentationString("plugin_login_qr_label", fallback: "Sign-in QR code")
    static let pluginQRWaiting = localizedPresentationString("plugin_login_qr_waiting", fallback: "Waiting for you to scan…")
    static let pluginQRScanned = localizedPresentationString("plugin_login_qr_scanned", fallback: "Confirm sign-in on your phone.")
    static let pluginQRExpired = localizedPresentationString("plugin_login_qr_expired", fallback: "This QR code has expired.")
    static let eulaPrivacyPolicy = String(localized: "eula_privacy_policy", defaultValue: "EULA and Privacy Policy")
    static let loginAgreementPrefix = String(localized: "login_agreement_prefix", defaultValue: "By logging in, you agree to the ")
    static let loginExpired = String(localized: "login_expired", defaultValue: "Login session expired")
    static let loginExpiredMessage = String(localized: "login_expired_message", defaultValue: "Log in again to continue using this account.")
    static let search = String(localized: "search")
    static let clear = String(localized: "Clear")

    static func compatibilityWarning(_ software: String) -> String {
        String(
            format: String(
                localized: "service_select_compatibility_warning",
                defaultValue: "This server uses %@, Flare will run in compatibility mode. Some features may not work properly."
            ),
            software
        )
    }
}
