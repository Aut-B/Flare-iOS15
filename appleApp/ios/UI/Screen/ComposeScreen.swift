import Combine
import SwiftUI
import KotlinSharedUI
import FlareAppleCore
import FlareAppleUI
import PhotosUI
import UniformTypeIdentifiers
import SwiftUIIntrospect
import Perception
import NavigationBackport

final class ComposePrefill: Hashable {
    let id = UUID()
    let text: String
    let cursorPosition: Int
    let imageData: Data
    let fileName: String

    init(
        text: String,
        cursorPosition: Int,
        imageData: Data,
        fileName: String
    ) {
        self.text = text
        self.cursorPosition = cursorPosition
        self.imageData = imageData
        self.fileName = fileName
    }

    static func == (lhs: ComposePrefill, rhs: ComposePrefill) -> Bool {
        lhs.id == rhs.id
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(id)
    }
}

struct ComposeScreen: View {
    @Environment(\.dismiss) var dismiss
    let accountType: AccountType?
    let composeStatus: ComposeStatus?
    let draftGroupId: String?
    let prefill: ComposePrefill?
    // 转发评论时预填的「//@作者：评论内容」，普通转发为空。
    let initialText: String
    @FocusState private var keyboardFocused: Bool

    // iOS 15 回退：@Observable 不可用，KotlinPresenter/ComposeContentViewModel/
    // MediaViewModel 均以 ObservableObject/@Perceptible + @StateObject 持有（part 6 修复）。
    @StateObject private var presenter: KotlinPresenter<ComposeState>
    @StateObject private var viewModel = ComposeContentViewModel()
    @State private var mediaViewModel = MediaViewModel()
    @State private var imageInput = ComposeImageInput()
    @State private var uiTextView: UITextView?
    @State private var cwTextFieldRef = ComposeTextFieldBox()
    @State private var pendingCursor: Int?
    @State private var initialTextApplied = false
    @State private var prefillApplied = false
    @State private var initialTextFromRouteApplied = false
    @State private var defaultFocusRequested = false
    @State private var showDraftSheet = false
    @State private var showDraftConfirmation = false
    @State private var showAccountPicker = false
    @State private var shouldFocusFirstPollChoice = false
    @State private var shouldFocusCW = false
    @State private var maxTextLength: Int?

    var body: some View {
        WithPerceptionTracking {
        ScrollView(.vertical, showsIndicators: false) {
            VStack(alignment: .leading, spacing: 0) {
                ComposeCollapsibleBanner(isExpanded: viewModel.enableContentWarning) {
                    contentWarningBanner
                        .padding(.bottom, 12)
                }

                VStack(alignment: .leading, spacing: 14) {
                    TextEditor(text: $viewModel.text)
                        .foregroundStyle(FlarePrimaryTextStyle())
                        .font(.body)
                        .textInputAutocapitalization(.sentences)
                        .keyboardType(.twitter)
                        .introspect(.textEditor, on: .iOS(.v16, .v17)) { textView in
                            self.uiTextView = textView
                            imageInput.receiveImage = { [weak mediaViewModel] in mediaViewModel?.importImage($0) }
                            imageInput.install(on: textView)
                            applyCursorIfPossible()
                        }
                        .frame(minHeight: 140)
                        .focused($keyboardFocused)
                        .overlay(alignment: .topLeading) {
                            if viewModel.text.isEmpty {
                                Text("compose_placeholder")
                                    .flareTertiaryText()
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 8)
                                    .allowsHitTesting(false)
                            }
                        }
                        .onAppear {
                            requestDefaultFocus()
                        }

                    if !mediaViewModel.items.isEmpty {
                        mediaSection
                    }

                    if viewModel.pollViewModel.enabled {
                        ComposePollSection(
                            viewModel: viewModel.pollViewModel,
                            config: presenter.state.pollConfig,
                            autoFocusFirstChoice: shouldFocusFirstPollChoice,
                            onDidAutoFocusFirstChoice: {
                                shouldFocusFirstPollChoice = false
                            },
                            onReturnToContent: {
                                uiTextView?.becomeFirstResponder()
                                keyboardFocused = true
                            }
                        )
                        .transition(.opacity)
                    }

                    if let replyState = presenter.state.replyState,
                       case .success(let reply) = onEnum(of: replyState),
                       let content = reply.data.timelineContentPost {
                        ComposeReferenceStatusPreview(data: content)
                    }
                }
                .animation(.easeInOut(duration: 0.22), value: viewModel.pollViewModel.enabled)
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
            .padding(.bottom, 16)
        }
        .onDrop(of: [.image, .text], isTargeted: nil) { providers in
            mediaViewModel.importDrop(providers, insert: insertDroppedText)
            return true
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            composeActionBar
                .flareTextBackground(nil)
                .padding(.horizontal, 16)
                .padding(.top, 6)
                .padding(.bottom, 8)
        }
        .flareTextBackground(.flareSystemBackground)
        .interactiveDismissDisabled(hasDraftContent)
        .task(id: composeConfigTaskID) {
            guard case .success(let config) = onEnum(of: presenter.state.composeConfig),
                  let textConfig = config.data.text else {
                maxTextLength = nil
                return
            }
            for await length in textConfig.maxLength {
                maxTextLength = Int(truncating: length)
            }
        }
        .task(id: shouldFocusCW) {
            guard shouldFocusCW, viewModel.enableContentWarning else { return }
            try? await Task.sleep(nanoseconds: 250_000_000)
            guard !Task.isCancelled, shouldFocusCW, viewModel.enableContentWarning else { return }
            shouldFocusCW = false
            cwTextFieldRef.value?.becomeFirstResponder()
        }
        .onAppear {
            let currentPresenter = presenter
            let content = viewModel
            let mediaVM = mediaViewModel
            mediaViewModel.imagesAllowed = { [weak mediaVM] in
                guard let mediaVM else { return false }
                return currentPresenter.state.mediaEnabled &&
                    !content.pollViewModel.enabled &&
                    mediaVM.items.count < Int(currentPresenter.state.mediaMaxCount)
            }
            mediaViewModel.onError = { error in
                SwiftInAppNotification.shared.onError(message: .compose, throwable: KotlinThrowable(message: error.localizedDescription))
            }
            imageInput.receiveImage = { [weak mediaViewModel] in mediaViewModel?.importImage($0) }
            if let uiTextView { imageInput.install(on: uiTextView) }
            applyPrefillIfNeeded()
            applyInitialTextIfNeeded()
        }
        .onDisappear {
            mediaViewModel.cancelImports()
            mediaViewModel.imagesAllowed = { false }
            imageInput.receiveImage = nil
            uiTextView?.pasteDelegate = nil
        }
        .backportOnChange(of: presenter.state.initialTextState) { _, newValue in
            guard !initialTextApplied else { return }
            if case .success(let initialText) = onEnum(of: newValue) {
                initialTextApplied = true
                let prefill = initialText.data.text
                viewModel.text = prefill
                pendingCursor = Int(initialText.data.cursorPosition)
                requestComposerFocus()
                applyCursorIfPossible()
            }
        }
        .onSuccessOf(of: presenter.state.composeConfig) { config in
            mediaViewModel.maxSize = Int(config.media?.maxCount ?? 0)
            if let media = config.media {
                mediaViewModel.enableAltText = media.altTextMaxLength > 0
                mediaViewModel.altTextMaxLength = Int(media.altTextMaxLength)
            }
        }
        .backportOnChange(of: presenter.state.loadedDraftState) { _, newValue in
            guard let newValue, case .success(let loadedDraft) = onEnum(of: newValue) else { return }
            applyDraft(loadedDraft.data)
            presenter.state.consumeLoadedDraft()
        }
        .backportOnChange(of: viewModel.enableContentWarning ? viewModel.contentWarning : nil, initial: true) { _, newValue in
            presenter.state.setSpoilerText(value: newValue)
        }
        .backportOnChange(of: viewModel.text) { _, newValue in
            presenter.state.setText(value: newValue)
        }
        .backportOnChange(of: keyboardFocused) { _, isFocused in
            if isFocused {
                applyCursorIfPossible()
            }
        }
        .backportOnChange(of: mediaViewModel.items.map { $0.mimeType ?? "" }) { _, mimeTypes in
            presenter.state.setMediaMimeTypes(value: mimeTypes)
        }
        .backportOnChange(of: mediaViewModel.items.count) { _, newValue in
            presenter.state.setMediaSize(value: Int32(newValue))
        }
        .sheet(isPresented: $showDraftSheet) {
            draftSheet
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                headerIdentityControl
            }
            ToolbarItem(placement: .cancellationAction) {
                Button {
                    if hasDraftContent {
                        showDraftConfirmation = true
                    } else {
                        dismiss()
                    }
                } label: {
                    Label {
                        Text("Cancel")
                    } icon: {
                        Image(systemName: "xmark")
                    }
                }
                .confirmationDialog("Draft", isPresented: $showDraftConfirmation, titleVisibility: .visible) {
                    if #available(iOS 26.0, *) {
                        Button("Save Draft", role: .confirm) {
                            saveDraft(shouldDismiss: true)
                        }
                    } else {
                        Button("Save Draft") {
                            saveDraft(shouldDismiss: true)
                        }
                    }
                    Button("compose_discard_draft", role: .destructive) {
                        dismiss()
                    }
                    Button("Cancel", role: .cancel) {}
                } message: {
                    Text("compose_save_draft_prompt")
                }
            }
            ToolbarItem(placement: .primaryAction) {
                if presenter.state.showDraft {
                    Button {
                        showDraftSheet = true
                    } label: {
                        Text("Drafts")
                    }
                }
            }
            ToolbarItem(placement: .confirmationAction) {
                Button {
                    send()
                } label: {
                    Label {
                        Text("agent_chat_send")
                    } icon: {
                        Image(systemName: "paperplane.fill")
                    }
                }
                .disabled(
                    !presenter.state.canSend ||
                    !viewModel.pollViewModel.canSend(config: presenter.state.pollConfig, hasMedia: !mediaViewModel.items.isEmpty) ||
                    mediaViewModel.items.contains { !$0.isReady }
                )
            }
        }
        }
    }

    private var composeTitleKey: LocalizedStringKey {
        switch onEnum(of: presenter.state.composeStatus) {
        case .none:
            "compose_title_new"
        case .quote:
            "compose_title_quote"
        case .reply:
            "compose_title_reply"
        }
    }

    private var headerIdentityControl: some View {
        let selected = successProfiles(from: presenter.state.selectedUsers)
        let accounts = successProfiles(from: presenter.state.accountUsers)
        let canSwitch = accounts.count > 1 || (!accounts.isEmpty && selected.isEmpty)

        return Group {
            if accounts.isEmpty {
                Text(composeTitleKey)
                    .font(.headline)
            } else {
                Button {
                    guard canSwitch else { return }
                    showAccountPicker.toggle()
                } label: {
                    VStack(spacing: 1) {
                        Text(composeTitleKey)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)

                        HStack(spacing: 4) {
                            if !selected.isEmpty {
                                ComposeHeaderAvatarStack(users: selected)
                            }
                            Text(headerAccountSummary(selected: selected))
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                                .truncationMode(.tail)
                            if canSwitch {
                                Image(systemName: "chevron.down")
                                    .font(.system(size: 8.5, weight: .bold))
                                    .foregroundStyle(.tertiary)
                            }
                        }
                    }
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!canSwitch)
                .accessibilityElement(children: .combine)
                .if(canSwitch) { view in
                    view
                        .accessibilityLabel(
                            Text(
                                String(
                                    localized: "compose_select_accounts",
                                    defaultValue: "Select posting accounts"
                                )
                            )
                        )
                        .accessibilityValue(Text(selected.map { $0.handle.display }.joined(separator: ", ")))
                }
                .popover(isPresented: $showAccountPicker, arrowEdge: .top) {
                    ComposeAccountPickerSheet(
                        accounts: accounts,
                        selected: selected,
                        onToggleAccount: { user in
                            presenter.state.selectAccount(accountKey: user.key)
                        },
                        onDone: {
                            showAccountPicker = false
                        }
                    )
                }
            }
        }
    }

    private func headerAccountSummary(selected: [UiProfile]) -> String {
        guard let first = selected.first else {
            return String(
                localized: "compose_select_accounts",
                defaultValue: "Select posting accounts"
            )
        }
        if selected.count == 1 {
            return first.handle.display
        }
        return "\(first.handle.display) +\(selected.count - 1)"
    }

    private var contentWarningBanner: some View {
        HStack(spacing: 10) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.subheadline)
                .foregroundStyle(.orange)

            ComposeSingleLineTextField(
                text: $viewModel.contentWarning,
                placeholder: String(localized: "compose_cw_placeholder"),
                textStyle: .subheadline,
                returnKeyType: .next,
                onBind: { field in
                    cwTextFieldRef.value = field
                },
                onUnbind: { field in
                    if cwTextFieldRef.value === field {
                        cwTextFieldRef.value = nil
                    }
                },
                onSubmit: {
                    uiTextView?.becomeFirstResponder()
                    keyboardFocused = true
                }
            )

            Button {
                shouldFocusCW = false
                uiTextView?.becomeFirstResponder()
                keyboardFocused = true
                viewModel.contentWarning = ""
                viewModel.enableContentWarning = false
            } label: {
                Image(systemName: "xmark.circle.fill")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .frame(width: 28, height: 28)
                    .contentShape(Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("Cancel"))
        }
        .padding(.leading, 12)
        .padding(.trailing, 8)
        .padding(.vertical, 9)
        .background(
            Color.orange.opacity(0.10),
            in: RoundedRectangle(cornerRadius: 14, style: .continuous)
        )
        .overlay {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(Color.orange.opacity(0.24), lineWidth: 0.5)
        }
    }

    private var mediaSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(mediaViewModel.items) { item in
                        ComposeMediaItemView(item: item, mediaViewModel: mediaViewModel)
                    }
                }
            }

            StateView(state: presenter.state.composeConfig) { config in
                if let media = config.media, media.canSensitive {
                    Toggle(isOn: $mediaViewModel.sensitive) {
                        Label {
                            Text("compose_media_mark_sensitive")
                                .font(.subheadline)
                        } icon: {
                            Image(systemName: "eye.slash")
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(
                        Color(.secondarySystemBackground),
                        in: RoundedRectangle(cornerRadius: 12, style: .continuous)
                    )
                }
            }
        }
    }

    private var supportsMedia: Bool {
        presenter.state.mediaEnabled
    }

    private var canAcceptMedia: Bool {
        supportsMedia &&
        !viewModel.pollViewModel.enabled &&
        mediaViewModel.items.count < Int(presenter.state.mediaMaxCount)
    }

    private var supportsPoll: Bool {
        presenter.state.pollMaxOptions != nil || viewModel.pollViewModel.enabled
    }

    private var canTogglePoll: Bool {
        viewModel.pollViewModel.enabled ||
        (presenter.state.pollMaxOptions != nil && mediaViewModel.items.isEmpty)
    }

    private var composeActionBar: some View {
        ComposeActionBarContent(
            isPollEnabled: viewModel.pollViewModel.enabled,
            isContentWarningEnabled: viewModel.enableContentWarning,
            showMediaControl: supportsMedia,
            isMediaEnabled: canAcceptMedia,
            showPollControl: supportsPoll,
            isPollActionEnabled: canTogglePoll,
            canUseContentWarning: presenter.state.contentWarningEnabled,
            visibility: composeVisibility,
            allVisibilities: composeVisibilities,
            replyRestriction: presenter.state.replyRestriction,
            emojiState: presenter.state.emojiState,
            isEmojiPresented: $viewModel.showEmoji,
            languageCodes: Array(presenter.state.languageCodes),
            selectedLanguages: $viewModel.languages,
            maxLanguageSelectionCount: languageMaxCount,
            remainingTextLength: remainingTextLength,
            maxTextLength: maxTextLength,
            style: .floatingGlass,
            onTogglePoll: {
                shouldFocusCW = false
                if viewModel.pollViewModel.enabled {
                    shouldFocusFirstPollChoice = false
                    if cwTextFieldRef.value?.isFirstResponder != true {
                        uiTextView?.becomeFirstResponder()
                        keyboardFocused = true
                    }
                } else {
                    shouldFocusFirstPollChoice = true
                }
                viewModel.togglePoll()
            },
            onToggleContentWarning: {
                if viewModel.enableContentWarning {
                    shouldFocusCW = false
                    uiTextView?.becomeFirstResponder()
                    keyboardFocused = true
                    viewModel.enableContentWarning = false
                } else {
                    shouldFocusFirstPollChoice = false
                    shouldFocusCW = true
                    viewModel.enableContentWarning = true
                }
            },
            onSelectVisibility: setVisibility,
            onSelectReplyRestriction: { presenter.state.setReplyRestriction(value: $0) },
            onSelectEmoji: { item in
                viewModel.addEmoji(emoji: item)
                insert(item.insertText)
            }
        ) {
            composeMediaPicker
        }
    }

    @ViewBuilder
    private var composeMediaPicker: some View {
        if supportsMedia {
            if canAcceptMedia {
                BackportPhotosPicker(
                    selection: Binding(get: {
                        mediaViewModel.selectedItems
                    }, set: { value in
                        mediaViewModel.selectedItems = value
                        mediaViewModel.update()
                    }),
                    maxSelectionCount: mediaViewModel.maxSize,
                    matching: .any(of: [.images, .videos])
                ) {
                    Image(systemName: "photo")
                        .foregroundStyle(Color.primary)
                        .frame(width: 36, height: 36)
                        .contentShape(Circle())
                }
                .accessibilityLabel(
                    Text(
                        String(
                            localized: "compose_add_media",
                            defaultValue: "Add image or video"
                        )
                    )
                )
            } else {
                Button {} label: {
                    Image(systemName: "photo")
                        .foregroundStyle(Color.primary.opacity(0.35))
                        .frame(width: 36, height: 36)
                        .contentShape(Circle())
                }
                .disabled(true)
                .accessibilityLabel(
                    Text(
                        String(
                            localized: "compose_add_media",
                            defaultValue: "Add image or video"
                        )
                    )
                )
            }
        }
    }

    private var composeConfigTaskID: ObjectIdentifier? {
        guard case .success(let config) = onEnum(of: presenter.state.composeConfig) else {
            return nil
        }
        return ObjectIdentifier(config.data)
    }

    private func successProfiles<T>(from state: UiState<T>) -> [UiProfile] {
        guard case .success(let success) = onEnum(of: state) else {
            return []
        }
        let items = (success.data as? NSArray)?.cast(UiState<UiProfile>.self) ?? []
        return items.compactMap { userState in
            guard case .success(let userSuccess) = onEnum(of: userState) else {
                return nil
            }
            return userSuccess.data
        }
    }

    private func applyCursorIfPossible() {
        guard uiTextView != nil, pendingCursor != nil else { return }
        DispatchQueue.main.async {
            guard let textView = uiTextView, let pendingCursor else { return }
            let length = (textView.text as NSString).length
            let clamped = NSRange(location: max(0, min(pendingCursor, length)),
                                  length: 0)
            textView.selectedRange = clamped
            textView.scrollRangeToVisible(clamped)
            if textView.isFirstResponder {
                self.pendingCursor = nil
            }
        }
    }

    private func applyPrefillIfNeeded() {
        guard !prefillApplied, let prefill else { return }
        prefillApplied = true
        initialTextApplied = true
        viewModel.text = prefill.text
        mediaViewModel.setInitialImage(
            data: prefill.imageData,
            fileName: prefill.fileName
        )
        presenter.state.setText(value: prefill.text)
        presenter.state.setMediaMimeTypes(value: mediaViewModel.items.map { $0.mimeType ?? "" })
        pendingCursor = prefill.cursorPosition
        requestComposerFocus()
        applyCursorIfPossible()
    }

    /// 转发评论时把「//@作者：评论内容」填进输入框。
    /// 只在没有草稿/图片预填、输入框还空着的时候生效，避免覆盖已有内容。
    private func applyInitialTextIfNeeded() {
        guard !initialTextFromRouteApplied else { return }
        initialTextFromRouteApplied = true
        guard prefill == nil, !initialText.isEmpty, viewModel.text.isEmpty else { return }
        initialTextApplied = true
        viewModel.text = initialText
        presenter.state.setText(value: initialText)
        pendingCursor = initialText.count
        requestComposerFocus()
        applyCursorIfPossible()
    }

    private func requestDefaultFocus() {
        guard !defaultFocusRequested else { return }
        defaultFocusRequested = true
        requestComposerFocus()
    }

    private func requestComposerFocus() {
        DispatchQueue.main.async {
            keyboardFocused = true
            applyCursorIfPossible()
        }
    }

    private func insert(_ s: String) {
        guard let textView = uiTextView else {
            viewModel.text += s
            return
        }

        if textView.markedTextRange != nil { return }

        let sel = textView.selectedRange
        let current = textView.text ?? ""
        let ns = current as NSString
        let newText = ns.replacingCharacters(in: sel, with: s)

        textView.text = newText
        viewModel.text = newText

        let newLocation = sel.location + (s as NSString).length
        textView.selectedRange = NSRange(location: newLocation, length: 0)
        textView.scrollRangeToVisible(NSRange(location: max(0, newLocation - 1), length: 1))
    }

    private func insertDroppedText(_ text: String) {
        guard let textView = uiTextView else {
            viewModel.text += text
            return
        }
        textView.unmarkText()
        textView.insertText(text)
        viewModel.text = textView.text
    }

    private func getComposeData() -> ComposeData {
        viewModel.makeComposeData(
            visibility: getVisibility(),
            medias: getMedia(),
            sensitive: mediaViewModel.sensitive,
            composeStatus: presenter.state.composeStatus,
            replyRestriction: presenter.state.replyRestriction,
            pollConfig: presenter.state.pollConfig
        )
    }

    private var hasDraftContent: Bool {
        viewModel.hasDraftContent ||
        !mediaViewModel.items.isEmpty || mediaViewModel.hasPendingImports
    }

    private func send() {
        mediaViewModel.dispatchWhenReady({ completed in
            presenter.state.send(data: getComposeData()) { completed($0.boolValue) }
        }) { dispatched in
            if dispatched { dismiss() }
        }
    }

    private func saveDraft(shouldDismiss: Bool = false) {
        mediaViewModel.dispatchWhenReady({ completed in
            presenter.state.saveDraft(data: getComposeData()) { completed($0.boolValue) }
        }) { dispatched in
            if dispatched && shouldDismiss { dismiss() }
        }
    }

    private func applyDraft(_ draft: UiDraft) {
        shouldFocusCW = false
        shouldFocusFirstPollChoice = false
        viewModel.applyDraft(draft)
        mediaViewModel.sensitive = draft.data.sensitive
        mediaViewModel.restore(draftMedias: draft.medias)
        requestComposerFocus()
    }

    private func getMedia() -> [ComposeData.Media] {
        return mediaViewModel.items.compactMap { item in
            let file: FileItem
            if let source = item.file {
                file = .init(name: item.fileName, path: source.url.path, type: item.type, mimeType: item.mimeType)
            } else if let data = item.data {
                file = .init(name: item.fileName, data: KotlinByteArray.from(data: data), type: item.type, mimeType: item.mimeType)
            } else {
                return nil
            }
            return .init(file: file, altText: item.altText.isEmpty ? nil : item.altText)
        }
    }

    private func getVisibility() -> UiTimelineV2.PostVisibility? {
        presenter.state.visibility
    }

    private func setVisibility(_ visibility: UiTimelineV2.PostVisibility) {
        presenter.state.setVisibility(value: visibility)
    }

    private var composeVisibility: UiTimelineV2.PostVisibility? {
        if case .success(let visibilityState) = onEnum(of: presenter.state.visibilityState) {
            return visibilityState.data.visibility
        }
        return nil
    }

    private var composeVisibilities: [UiTimelineV2.PostVisibility] {
        if case .success(let visibilityState) = onEnum(of: presenter.state.visibilityState) {
            let list = Array(visibilityState.data.allVisibilities)
            if !list.isEmpty { return list }
        }
        return []
    }

    private var remainingTextLength: Int? {
        presenter.state.remainingLength.map { Int(truncating: $0) }
    }

    private var languageMaxCount: Int {
        guard case .success(let config) = onEnum(of: presenter.state.composeConfig),
              let language = config.data.language else {
            return 1
        }
        return Int(language.maxCount)
    }

    private var draftSheet: some View {
        NBNavigationStack {
            DraftBoxScreen { groupId in
                presenter.state.loadDraft(groupId: groupId)
                showDraftSheet = false
            }
        }
    }
}

@MainActor
private final class ComposeTextFieldBox {
    weak var value: ComposeFocusableTextField?
}

private struct ComposeCollapsibleBanner<Content: View>: View {
    let isExpanded: Bool
    @ViewBuilder let content: () -> Content

    var body: some View {
        Group {
            if isExpanded {
                content()
            }
        }
        .animation(.easeInOut(duration: 0.24), value: isExpanded)
    }
}

private struct ComposeHeaderAvatarStack: View {
    let users: [UiProfile]

    private var visibleUsers: [UiProfile] {
        Array(users.prefix(3))
    }

    private var overflowCount: Int {
        max(0, users.count - visibleUsers.count)
    }

    var body: some View {
        HStack(spacing: -5) {
            ForEach(visibleUsers, id: \.accountPickerKey) { user in
                AvatarView(data: user.avatar)
                    .scaledToFill()
                    .frame(width: 16, height: 16)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(Color(.systemBackground), lineWidth: 1.5))
            }
            if overflowCount > 0 {
                Text("+\(overflowCount)")
                    .font(.system(size: 8.5, weight: .bold))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 4)
                    .frame(height: 16)
                    .background(Color(.tertiarySystemFill), in: Capsule())
                    .overlay(Capsule().stroke(Color(.systemBackground), lineWidth: 1.5))
            }
        }
    }
}

private struct ComposeAccountPickerSheet: View {
    let accounts: [UiProfile]
    let selected: [UiProfile]
    let onToggleAccount: (UiProfile) -> Void
    let onDone: () -> Void

    @State private var orderedKeys: [String]

    init(
        accounts: [UiProfile],
        selected: [UiProfile],
        onToggleAccount: @escaping (UiProfile) -> Void,
        onDone: @escaping () -> Void
    ) {
        self.accounts = accounts
        self.selected = selected
        self.onToggleAccount = onToggleAccount
        self.onDone = onDone
        let selectedList = accounts.filter { selected.containsAccount($0) }
        let unselectedList = accounts.filter { !selected.containsAccount($0) }
        _orderedKeys = State(initialValue: (selectedList + unselectedList).map(\.accountPickerKey))
    }

    private var orderedAccounts: [UiProfile] {
        guard !orderedKeys.isEmpty else { return accounts }
        let byKey = Dictionary(
            accounts.map { ($0.accountPickerKey, $0) },
            uniquingKeysWith: { first, _ in first }
        )
        let known = orderedKeys.compactMap { byKey[$0] }
        let knownSet = Set(orderedKeys)
        let extras = accounts.filter { !knownSet.contains($0.accountPickerKey) }
        return known + extras
    }

    var body: some View {
        NBNavigationStack {
            List {
                Section {
                    ForEach(orderedAccounts, id: \.accountPickerKey) { user in
                        let isSelected = selected.containsAccount(user)
                        Button {
                            onToggleAccount(user)
                        } label: {
                            HStack(spacing: 12) {
                                ComposeAccountAvatar(user: user, size: 36)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(user.handle.display)
                                        .font(.body)
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    Text(user.key.host)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 8)
                                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                                    .font(.title3)
                                    .foregroundStyle(isSelected ? Color.accentColor : Color(.tertiaryLabel))
                                            .animation(.easeInOut(duration: 0.24), value: isSelected)
                            }
                            .contentShape(Rectangle())
                        }
                        .tint(.primary)
                        .accessibilityLabel(Text(user.handle.display))
                        .accessibilityValue(
                            Text(isSelected ? String(localized: "selected") : String(localized: "not_selected"))
                        )
                        .listRowInsets(EdgeInsets(top: 8, leading: 14, bottom: 8, trailing: 14))
                    }
                }
            }
            .listStyle(.insetGrouped)
            .navigationTitle(
                Text(
                    String(
                        localized: "compose_select_accounts",
                        defaultValue: "Select posting accounts"
                    )
                )
            )
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("done") {
                        onDone()
                    }
                }
            }
        }
        .frame(idealWidth: 340, idealHeight: 420)
        .flarePresentationDragIndicatorVisible()
    }
}

private struct ComposeAccountAvatar: View {
    let user: UiProfile
    let size: CGFloat

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            AvatarView(data: user.avatar)
                .scaledToFill()
                .frame(width: size, height: size)
                .clipShape(Circle())
                .overlay(Circle().stroke(Color(.systemBackground), lineWidth: 1.5))
            TabIcon(icon: user.platformIcon, size: size * 0.36)
                .foregroundStyle(.primary)
                .padding(2.5)
                .background(Color(.systemBackground), in: Circle())
                .shadow(color: Color.black.opacity(0.14), radius: 1, x: 0, y: 0.5)
        }
        .frame(width: size, height: size)
    }
}

extension UiDraftStatus {
    fileprivate var title: String {
        switch self {
        case .draft:
            return "Draft"
        case .failed:
            return "Failed"
        case .sending:
            return "Sending"
        default:
            return "Draft"
        }
    }

    fileprivate var tint: Color {
        switch self {
        case .draft:
            return .secondary
        case .failed:
            return .red
        case .sending:
            return .orange
        default:
            return .secondary
        }
    }
}

extension ComposeScreen {
    init(
        accountType: AccountType?,
        composeStatus: ComposeStatus? = nil,
        draftGroupId: String? = nil,
        prefill: ComposePrefill? = nil,
        initialText: String = ""
    ) {
        self.accountType = accountType
        self.composeStatus = composeStatus
        self.draftGroupId = draftGroupId
        self.prefill = prefill
        self.initialText = initialText
        self._presenter = .init(
            wrappedValue: .init(
                presenter: ComposePresenter(
                    accountType: accountType,
                    status: composeStatus,
                    draftGroupId: draftGroupId,
                    suppressInitialText: !initialText.isEmpty
                )
            )
        )
    }
}

private extension UiProfile {
    var accountPickerKey: String {
        "\(key.id)-\(key.host)"
    }
}

private extension Array where Element == UiProfile {
    func containsAccount(_ user: UiProfile) -> Bool {
        contains { item in
            item.key.id == user.key.id && item.key.host == user.key.host
        }
    }
}

struct ComposeMediaItemView: View {
    var item: MediaItem
    var mediaViewModel: MediaViewModel
    @State private var showAltTextEditor = false

    var body: some View {
        WithPerceptionTracking {
        ZStack {
            if let image = item.image {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
            } else if let error = item.loadError {
                VStack(spacing: 4) {
                    Image(systemName: "exclamationmark.triangle")
                        .foregroundStyle(.orange)
                    Text(verbatim: error)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(3)
                        .multilineTextAlignment(.center)
                }
                .padding(8)
            } else if item.isReady {
                Image(systemName: item.type == .video ? "video.fill" : "photo")
                    .font(.title2)
                    .foregroundStyle(.secondary)
            } else {
                ProgressView()
            }
        }
        .frame(width: 116, height: 116)
        .background(Color(.secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        .accessibilityLabel(Text(verbatim: mediaDescription))
        .overlay {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.5)
        }
        .overlay(alignment: .topTrailing) {
            Button {
                withAnimation(.easeInOut(duration: 0.22)) {
                    mediaViewModel.remove(item: item)
                }
            } label: {
                Image(systemName: "xmark")
                    .font(.system(size: 10, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 22, height: 22)
                    .background(Color.black.opacity(0.62), in: Circle())
                    .padding(6)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("delete"))
        }
        .overlay(alignment: .bottomLeading) {
            if mediaViewModel.enableAltText {
                let hasAlt = !item.altText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                Button {
                    showAltTextEditor = true
                } label: {
                    HStack(spacing: 3) {
                        if hasAlt {
                            Text(verbatim: "ALT")
                            Image(systemName: "checkmark")
                                .font(.system(size: 8.5, weight: .bold))
                        } else {
                            Text(verbatim: "+ ALT")
                        }
                    }
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(hasAlt ? Color.white : Color.white.opacity(0.92))
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(
                        hasAlt ? Color.accentColor.opacity(0.92) : Color.black.opacity(0.58),
                        in: Capsule()
                    )
                    .padding(6)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Edit Description"))
            }
        }
        .onTapGesture {
            if mediaViewModel.enableAltText {
                showAltTextEditor = true
            }
        }
        .contextMenu {
            if mediaViewModel.enableAltText {
                Button {
                    showAltTextEditor = true
                } label: {
                    Label("Edit Description", systemImage: "pencil")
                }
            }

            Button(role: .destructive) {
                withAnimation(.easeInOut(duration: 0.22)) {
                    mediaViewModel.remove(item: item)
                }
            } label: {
                Label("delete", systemImage: "trash")
            }
        }
        .sheet(isPresented: $showAltTextEditor) {
            AltTextEditSheet(item: item, maxLength: mediaViewModel.altTextMaxLength)
        }
        }
    }

    private var mediaDescription: String {
        let trimmedAltText = item.altText.trimmingCharacters(in: CharacterSet.whitespacesAndNewlines)
        if !trimmedAltText.isEmpty {
            return trimmedAltText
        }
        if item.type == .video {
            return String(
                localized: "media_video_no_alt",
                defaultValue: "Video, no alternative text provided"
            )
        }
        return String(
            localized: "media_image_no_alt",
            defaultValue: "Image, no alternative text provided"
        )
    }
}
