import FlareAppleCore
import Foundation
import ImageIO
@preconcurrency import KotlinSharedUI
import SwiftUI
import SwiftUIBackports
import UniformTypeIdentifiers

#if os(iOS)
import PhotosUI
import UIKit
#elseif os(macOS)
import AppKit
#endif

public struct AccountEditView: View {
    @State private var presenter: KotlinPresenter<AccountEditState>
    private let onOpenSettingDestination: (AccountSettingDestination) -> Void
    private let onDismiss: () -> Void

    public init(
        accountKey: MicroBlogKey,
        onOpenSettingDestination: @escaping (AccountSettingDestination) -> Void,
        onDismiss: @escaping () -> Void
    ) {
        self.onOpenSettingDestination = onOpenSettingDestination
        self.onDismiss = onDismiss
        _presenter = .init(
            wrappedValue: .init(
                presenter: AccountEditPresenter(accountKey: accountKey)
            )
        )
    }

    public var body: some View {
        AccountEditContentView(
            state: presenter.state,
            onOpenSettingDestination: onOpenSettingDestination,
            onDismiss: onDismiss
        )
    }
}

nonisolated struct AccountEditPresentation {
    let title: UiStrings
    let showsSaveButton: Bool
    let isSaveEnabled: Bool
    let shouldConfirmDiscard: Bool
    let displayedSettingEntries: [AccountSettingEntry]

    init(state: AccountEditState) {
        title = state.availability.canEditProfile ? .accountEditTitle : .accountSettingsTitle
        showsSaveButton = state.availability.canEditProfile
        isSaveEnabled = state.availability.canEditProfile && state.canSave
        shouldConfirmDiscard = state.hasUnsavedChanges
        displayedSettingEntries = state.settingEntries.filter { entry in
            #if os(macOS)
            if case .navigation(let navigation) = onEnum(of: entry),
               case .nostrRelays = onEnum(of: navigation.destination) {
                return false
            }
            #endif
            return true
        }
    }
}

struct AccountEditContentView: View {
    let state: AccountEditState
    let onOpenSettingDestination: (AccountSettingDestination) -> Void
    let onDismiss: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var showDiscardAlert = false
    @State private var activeUrlTarget: AccountEditImageTarget?
    @State private var urlDraft = ""
    @State private var bannerLocalPreview: Image?
    @State private var avatarLocalPreview: Image?
    @State private var imageImportError: String?
    @State private var bannerImportTask: Task<Void, Never>?
    @State private var avatarImportTask: Task<Void, Never>?
    @State private var bannerImportGeneration: UInt64 = 0
    @State private var avatarImportGeneration: UInt64 = 0

    #if os(iOS)
    @State private var activePhotoPickerTarget: AccountEditImageTarget?
    @State private var pendingPhotoPickerTarget: AccountEditImageTarget?
    @State private var pickedPhotoItem: PhotosPickerItem?
    #elseif os(macOS)
    @State private var activeFileImporterTarget: AccountEditImageTarget?
    @State private var pendingFileImporterTarget: AccountEditImageTarget?
    #endif

    private var presentation: AccountEditPresentation {
        AccountEditPresentation(state: state)
    }

    private var shouldConfirmDiscard: Bool {
        presentation.shouldConfirmDiscard
    }

    private var displayedSettingEntries: [AccountSettingEntry] {
        presentation.displayedSettingEntries
    }

    private var draftStatePhase: AccountEditDraftPhase {
        guard state.availability.canEditProfile, let draftState = state.profileDraftState else {
            return .empty
        }
        return switch onEnum(of: draftState) {
        case .loading: .loading
        case .error: .error
        case .success: .loaded
        }
    }

    private var keyValueRowIdsSignature: [String] {
        guard let draftState = state.profileDraftState,
              case .success(let success) = onEnum(of: draftState) else {
            return []
        }
        return success.data.sections.flatMap { section in
            section.fields.compactMap { field -> String? in
                guard case .keyValueList(let kvField) = onEnum(of: field) else {
                    return nil
                }
                let ids = kvField.items.map { String($0.id) }.joined(separator: ",")
                return "\(kvField.id):\(ids)"
            }
        }
    }

    @ViewBuilder
    var formContent: some View {
        AccountEditFormContentView(
            state: state,
            bannerLocalPreview: bannerLocalPreview,
            avatarLocalPreview: avatarLocalPreview,
            imageImportError: imageImportError,
            displayedSettingEntries: displayedSettingEntries,
            onClearImageImportError: { imageImportError = nil },
            onChooseImage: presentImagePicker(for:),
            onEnterUrl: { target, currentUrl in
                urlDraft = currentUrl ?? ""
                activeUrlTarget = target
            },
            onRemoveImage: { target in
                cancelImageImport(for: target)
                switch target {
                case .banner:
                    bannerLocalPreview = nil
                    state.removeBanner()
                case .avatar:
                    avatarLocalPreview = nil
                    state.removeAvatar()
                }
            },
            onResetImage: { target in
                cancelImageImport(for: target)
                switch target {
                case .banner:
                    bannerLocalPreview = nil
                    state.resetBanner()
                case .avatar:
                    avatarLocalPreview = nil
                    state.resetAvatar()
                }
            },
            onOpenSettingDestination: onOpenSettingDestination
        )
    }

    var body: some View {
        Group {
            #if os(macOS)
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Text(presentation.title.text)
                    .font(.headline)
                Spacer()
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 14)

            Divider()

            Form {
                formContent
            }
            .formStyle(.grouped)
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.24), value: draftStatePhase)
            .animation(reduceMotion ? nil : .snappy(duration: 0.28, extraBounce: 0.04), value: keyValueRowIdsSignature)

            Divider()

            HStack(spacing: 10) {
                Spacer()
                if presentation.showsSaveButton {
                    Button(UiStrings.cancel.text) {
                        requestDismiss()
                    }
                    .keyboardShortcut(.cancelAction)

                    AccountEditSaveButton(isEnabled: presentation.isSaveEnabled) {
                        if state.save() {
                            onDismiss()
                        }
                    }
                } else {
                    Button(FlareAppleUILocalization.string("done", fallback: "Done")) {
                        requestDismiss()
                    }
                    .buttonStyle(.borderedProminent)
                    .keyboardShortcut(.defaultAction)
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
        .background(Color(nsColor: .windowBackgroundColor))
        .interactiveDismissDisabled(shouldConfirmDiscard)
        #else
        Form {
            formContent
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.24), value: draftStatePhase)
        .animation(reduceMotion ? nil : .snappy(duration: 0.28, extraBounce: 0.04), value: keyValueRowIdsSignature)
        .navigationTitle(presentation.title.text)
        .navigationBarTitleDisplayMode(.inline)
        .interactiveDismissDisabled(shouldConfirmDiscard)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button(role: .cancel) {
                    requestDismiss()
                } label: {
                    Label {
                        Text(UiStrings.cancel.text)
                    } icon: {
                        Image(systemName: "xmark")
                    }
                }
            }

            if presentation.showsSaveButton {
                ToolbarItem(placement: .confirmationAction) {
                    AccountEditSaveButton(isEnabled: presentation.isSaveEnabled) {
                        if state.save() {
                            onDismiss()
                        }
                    }
                }
            }
        }
        #endif
        }
        .alert(
            UiStrings.accountEditDiscardTitle.text,
            isPresented: $showDiscardAlert
        ) {
            Button(UiStrings.cancel.text, role: .cancel) {}
            Button(UiStrings.accountEditDiscardConfirm.text, role: .destructive) {
                onDismiss()
            }
        } message: {
            Text(UiStrings.accountEditDiscardMessage.text)
        }
        .alert(
            UiStrings.accountEditEnterImageUrl.text,
            isPresented: Binding(
                get: { activeUrlTarget != nil },
                set: { isPresented in
                    if !isPresented {
                        activeUrlTarget = nil
                    }
                }
            )
        ) {
            TextField(text: $urlDraft) {
                Text(verbatim: "https://")
            }
            #if os(iOS)
            .keyboardType(.URL)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            #endif
            Button(UiStrings.cancel.text, role: .cancel) {
                activeUrlTarget = nil
            }
            Button(FlareAppleUILocalization.string("Ok", fallback: "OK")) {
                let target = activeUrlTarget
                let trimmed = urlDraft.trimmingCharacters(in: .whitespacesAndNewlines)
                activeUrlTarget = nil
                guard let target else { return }
                cancelImageImport(for: target)
                switch target {
                case .banner:
                    bannerLocalPreview = nil
                    state.setBannerUrl(url: trimmed)
                case .avatar:
                    avatarLocalPreview = nil
                    state.setAvatarUrl(url: trimmed)
                }
            }
        }
        #if os(iOS)
        .photosPicker(
            isPresented: Binding(
                get: { activePhotoPickerTarget != nil },
                set: { isPresented in
                    if !isPresented {
                        activePhotoPickerTarget = nil
                    }
                }
            ),
            selection: $pickedPhotoItem,
            matching: .images
        )
        .onChange(of: pickedPhotoItem) { _, newItem in
            guard let newItem else { return }
            let target = pendingPhotoPickerTarget ?? activePhotoPickerTarget
            pendingPhotoPickerTarget = nil
            pickedPhotoItem = nil
            guard let target else { return }
            startPhotoImport(newItem, for: target)
        }
        #elseif os(macOS)
        .fileImporter(
            isPresented: Binding(
                get: { activeFileImporterTarget != nil },
                set: { isPresented in
                    if !isPresented {
                        activeFileImporterTarget = nil
                    }
                }
            ),
            allowedContentTypes: [.image],
            allowsMultipleSelection: false
        ) { result in
            let target = pendingFileImporterTarget ?? activeFileImporterTarget
            pendingFileImporterTarget = nil
            activeFileImporterTarget = nil
            guard let target else { return }
            switch result {
            case .success(let urls):
                guard let url = urls.first else { return }
                startFileImport(from: url, for: target)
            case .failure(let error):
                imageImportError = error.localizedDescription
            }
        }
        #endif
        .onDisappear {
            cancelImageImport(for: .banner)
            cancelImageImport(for: .avatar)
        }
    }

    private func cancelImageImport(for target: AccountEditImageTarget) {
        switch target {
        case .banner:
            bannerImportGeneration &+= 1
            bannerImportTask?.cancel()
            bannerImportTask = nil
        case .avatar:
            avatarImportGeneration &+= 1
            avatarImportTask?.cancel()
            avatarImportTask = nil
        }
    }

    private func currentImportGeneration(for target: AccountEditImageTarget) -> UInt64 {
        switch target {
        case .banner: bannerImportGeneration
        case .avatar: avatarImportGeneration
        }
    }

    private func setImportTask(_ task: Task<Void, Never>?, for target: AccountEditImageTarget) {
        switch target {
        case .banner: bannerImportTask = task
        case .avatar: avatarImportTask = task
        }
    }

    private func finishImportTask(for target: AccountEditImageTarget, generation: UInt64) {
        guard currentImportGeneration(for: target) == generation else { return }
        setImportTask(nil, for: target)
    }

    private func requestDismiss() {
        if shouldConfirmDiscard {
            showDiscardAlert = true
        } else {
            onDismiss()
        }
    }

    private func presentImagePicker(for target: AccountEditImageTarget) {
        imageImportError = nil
        #if os(iOS)
        pendingPhotoPickerTarget = target
        activePhotoPickerTarget = target
        #elseif os(macOS)
        pendingFileImporterTarget = target
        activeFileImporterTarget = target
        #endif
    }

    #if os(iOS)
    private func startPhotoImport(_ item: PhotosPickerItem, for target: AccountEditImageTarget) {
        cancelImageImport(for: target)
        let generation = currentImportGeneration(for: target)
        let task = Task { @MainActor in
            await importPickedPhoto(item, for: target, generation: generation)
        }
        setImportTask(task, for: target)
    }

    private func importPickedPhoto(
        _ item: PhotosPickerItem,
        for target: AccountEditImageTarget,
        generation: UInt64
    ) async {
        defer { finishImportTask(for: target, generation: generation) }
        do {
            let picked = try await item.loadTransferable(type: PickedAccountImage.self)
            guard !Task.isCancelled, currentImportGeneration(for: target) == generation else { return }
            guard let picked else {
                imageImportError = FlareAppleUILocalization.string("import_error", fallback: "Failed to import image")
                return
            }
            applyImportedImage(
                file: picked.file,
                mimeType: picked.mimeType,
                preview: picked.previewCGImage.map { Image(decorative: $0, scale: 1) },
                for: target
            )
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, currentImportGeneration(for: target) == generation else { return }
            imageImportError = error.localizedDescription
        }
    }
    #elseif os(macOS)
    private func startFileImport(from url: URL, for target: AccountEditImageTarget) {
        cancelImageImport(for: target)
        let generation = currentImportGeneration(for: target)
        let task = Task { @MainActor in
            await importFile(from: url, for: target, generation: generation)
        }
        setImportTask(task, for: target)
    }

    private func importFile(
        from url: URL,
        for target: AccountEditImageTarget,
        generation: UInt64
    ) async {
        defer { finishImportTask(for: target, generation: generation) }
        do {
            let copied = try await Self.copyImage(from: url)
            guard !Task.isCancelled, currentImportGeneration(for: target) == generation else { return }
            applyImportedImage(
                file: copied.file,
                mimeType: copied.mimeType,
                preview: copied.previewCGImage.map { Image(decorative: $0, scale: 1) },
                for: target
            )
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, currentImportGeneration(for: target) == generation else { return }
            imageImportError = error.localizedDescription
        }
    }

    @concurrent
    private static func copyImage(from url: URL) async throws -> (file: ComposeMediaFile, mimeType: String?, previewCGImage: CGImage?) {
        let file = try ComposeMediaFile(copying: url)
        guard let source = CGImageSourceCreateWithURL(file.url as CFURL, nil),
              let identifier = CGImageSourceGetType(source) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        let preview = decodeAccountEditPreviewCGImage(from: source)
        return (file, UTType(identifier as String)?.preferredMIMEType, preview)
    }
    #endif

    private func applyImportedImage(
        file: ComposeMediaFile,
        mimeType: String?,
        preview: Image?,
        for target: AccountEditImageTarget
    ) {
        let fileItem = FileItem(
            name: file.url.lastPathComponent,
            pathProvider: { @Sendable [file] in file.url.path },
            type: .image,
            mimeType: mimeType
        )
        switch target {
        case .banner:
            bannerLocalPreview = preview
            state.setBannerFile(file: fileItem)
        case .avatar:
            avatarLocalPreview = preview
            state.setAvatarFile(file: fileItem)
        }
    }
}

struct AccountEditFormContentView: View {
    let state: AccountEditState
    let bannerLocalPreview: Image?
    let avatarLocalPreview: Image?
    let imageImportError: String?
    let displayedSettingEntries: [AccountSettingEntry]
    let onClearImageImportError: () -> Void
    let onChooseImage: (AccountEditImageTarget) -> Void
    let onEnterUrl: (AccountEditImageTarget, String?) -> Void
    let onRemoveImage: (AccountEditImageTarget) -> Void
    let onResetImage: (AccountEditImageTarget) -> Void
    let onOpenSettingDestination: (AccountSettingDestination) -> Void

    #if os(macOS)
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    #endif

    private static let singleSelectNoneTag = "__flare_account_edit_none__"

    var body: some View {
        if let imageImportError {
            Section {
                errorBanner(message: imageImportError, onDismiss: onClearImageImportError)
            }
        }

        if state.availability.canEditProfile, let draftState = state.profileDraftState {
            profileEditorSections(draftState: draftState)
        }

        if !displayedSettingEntries.isEmpty {
            accountSettingsSection(showHeader: state.availability.canEditProfile)
        }
    }

    @ViewBuilder
    private func profileEditorSections(draftState: UiState<AccountEditFormState>) -> some View {
        switch onEnum(of: draftState) {
        case .loading:
            AccountEditLoadingPlaceholderView()
                .transition(.opacity)
        case .error(let error):
            Section {
                VStack(alignment: .leading, spacing: 12) {
                    Text(verbatim: error.throwable.message ?? FlareAppleUILocalization.string("error", fallback: "Error"))
                        .foregroundStyle(.red)
                    Button(UiStrings.accountEditRetry.text) {
                        state.retryLoad()
                    }
                    .buttonStyle(.bordered)
                    .accessibilityIdentifier("account_edit_retry_button")
                }
                .padding(.vertical, 4)
            }
        case .success(let success):
            let form = success.data
            if form.banner != nil || form.avatar != nil {
                Section {
                    AccountEditHeaderPreview(
                        banner: form.banner,
                        avatar: form.avatar,
                        bannerLocalPreview: bannerLocalPreview,
                        avatarLocalPreview: avatarLocalPreview,
                        onChooseImage: onChooseImage,
                        onEnterUrl: onEnterUrl,
                        onRemove: onRemoveImage,
                        onReset: onResetImage
                    )
                    .listRowInsets(EdgeInsets())
                    #if os(iOS)
                    .listRowBackground(Color.clear)
                    #endif
                } footer: {
                    if form.banner?.error != nil || form.avatar?.error != nil {
                        VStack(alignment: .leading, spacing: 4) {
                            if let bannerError = form.banner?.error {
                                Text("\(UiStrings.accountEditBanner.text): \(validationErrorMessage(bannerError))")
                                    .font(.caption)
                                    .foregroundStyle(.red)
                            }
                            if let avatarError = form.avatar?.error {
                                Text("\(UiStrings.accountEditAvatar.text): \(validationErrorMessage(avatarError))")
                                    .font(.caption)
                                    .foregroundStyle(.red)
                            }
                        }
                    }
                }
            }

            #if os(iOS)
            if let displayName = form.displayName {
                Section {
                    LabeledContent(UiStrings.accountEditDisplayName.text) {
                        AccountEditControlledTextField(
                            value: displayName.value,
                            placeholder: displayName.placeholder?.text ?? UiStrings.accountEditDisplayName.text,
                            singleLine: true,
                            inputKind: .plain,
                            trailingAligned: true,
                            onValueChange: { state.updateDisplayName(value: $0) }
                        )
                    }
                } footer: {
                    coreSlotFooter(slot: displayName)
                }
            }

            if let bio = form.bio {
                Section {
                    AccountEditControlledTextField(
                        value: bio.value,
                        placeholder: bio.placeholder?.text ?? UiStrings.accountEditBio.text,
                        singleLine: false,
                        inputKind: .plain,
                        onValueChange: { state.updateBio(value: $0) }
                    )
                    .padding(.vertical, 2)
                } header: {
                    Text(UiStrings.accountEditBio.text)
                } footer: {
                    coreSlotFooter(slot: bio)
                }
            }
            #else
            if let displayName = form.displayName {
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        LabeledContent(UiStrings.accountEditDisplayName.text) {
                            HStack(spacing: 8) {
                                AccountEditControlledTextField(
                                    value: displayName.value,
                                    placeholder: displayName.placeholder?.text ?? UiStrings.accountEditDisplayName.text,
                                    singleLine: true,
                                    inputKind: .plain,
                                    onValueChange: { state.updateDisplayName(value: $0) }
                                )
                                .frame(width: 230)
                                if let maxLength = displayName.maxLength {
                                    Text("\(displayName.currentLength) / \(maxLength.int32Value)")
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(displayName.currentLength > maxLength.int32Value ? Color.red : Color.secondary)
                                        .frame(minWidth: 56, alignment: .trailing)
                                }
                            }
                        }
                        if let error = displayName.error {
                            Text(validationErrorMessage(error))
                                .font(.caption)
                                .foregroundStyle(.red)
                        }
                    }
                }
            }

            if let bio = form.bio {
                Section {
                    AccountEditControlledTextField(
                        value: bio.value,
                        placeholder: bio.placeholder?.text ?? UiStrings.accountEditBio.text,
                        singleLine: false,
                        inputKind: .plain,
                        plainMacStyle: true,
                        onValueChange: { state.updateBio(value: $0) }
                    )
                    .padding(.vertical, 2)
                } header: {
                    HStack {
                        Text(UiStrings.accountEditBio.text)
                        Spacer()
                        if let maxLength = bio.maxLength {
                            Text("\(bio.currentLength) / \(maxLength.int32Value)")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(bio.currentLength > maxLength.int32Value ? Color.red : Color.secondary)
                        }
                    }
                } footer: {
                    if let error = bio.error {
                        Text(validationErrorMessage(error))
                            .foregroundStyle(.red)
                    }
                }
            }
            #endif

            ForEach(form.sections, id: \.id) { section in
                let chunks = partitionAppleSectionFields(section.fields)
                let firstStandardRunIndex = chunks.firstIndex {
                    if case .standardRun = $0 { return true }
                    return false
                }
                ForEach(Array(chunks.enumerated()), id: \.element.id) { chunkIndex, chunk in
                    switch chunk {
                    case .standardRun(_, let fields):
                        Section {
                            ForEach(fields, id: \.id) { field in
                                declarativeFieldRow(field)
                            }
                        } header: {
                            if chunkIndex == firstStandardRunIndex, let title = section.title {
                                Text(title.text)
                            }
                        }
                    case .keyValueGroup(let kvField):
                        #if os(iOS)
                        iosKeyValueListSection(kvField)
                        #else
                        macKeyValueListSection(kvField)
                        #endif
                    }
                }
            }
        }
    }

    private var keyValueRowTransition: AnyTransition {
        .asymmetric(
            insertion: .move(edge: .top).combined(with: .opacity),
            removal: .opacity.combined(with: .scale(scale: 0.96))
        )
    }

    #if os(iOS)
    @ViewBuilder
    private func coreSlotFooter(slot: EditableTextState) -> some View {
        let isOverLimit = slot.maxLength.map { slot.currentLength > $0.int32Value } ?? false
        if slot.error != nil || slot.maxLength != nil {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                if let error = slot.error {
                    Text(validationErrorMessage(error))
                        .foregroundStyle(.red)
                }
                Spacer(minLength: 0)
                if let maxLength = slot.maxLength {
                    Text("\(slot.currentLength) / \(maxLength.int32Value)")
                        .monospacedDigit()
                        .foregroundStyle(isOverLimit ? Color.red : Color.secondary)
                }
            }
        }
    }

    private func iosKeyValueListSection(_ kvField: EditableFieldStateKeyValueList) -> some View {
        Section {
            ForEach(kvField.items, id: \.id) { entry in
                HStack(alignment: .center, spacing: 12) {
                    Button(role: .destructive) {
                        state.removeKeyValueItem(fieldId: kvField.id, rowId: entry.id)
                    } label: {
                        Image(systemName: "minus.circle.fill")
                            .font(.title3)
                            .foregroundStyle(.red)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text(FlareAppleUILocalization.string("delete", fallback: "Delete")))

                    VStack(alignment: .leading, spacing: 4) {
                        AccountEditControlledTextField(
                            value: entry.key,
                            placeholder: kvField.keyPlaceholder?.text ?? UiStrings.accountEditFieldKeyPlaceholder.text,
                            singleLine: true,
                            inputKind: .plain,
                            onValueChange: { newKey in
                                state.updateKeyValueKey(
                                    fieldId: kvField.id,
                                    rowId: entry.id,
                                    key: newKey
                                )
                            }
                        )
                        .font(.subheadline.weight(.semibold))

                        AccountEditControlledTextField(
                            value: entry.value,
                            placeholder: kvField.valuePlaceholder?.text ?? UiStrings.accountEditFieldValuePlaceholder.text,
                            singleLine: true,
                            inputKind: .plain,
                            onValueChange: { newValue in
                                state.updateKeyValueValue(
                                    fieldId: kvField.id,
                                    rowId: entry.id,
                                    value: newValue
                                )
                            }
                        )
                        .font(.body)
                    }
                }
                .padding(.vertical, 2)
                .transition(keyValueRowTransition)
                .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                    Button(role: .destructive) {
                        state.removeKeyValueItem(fieldId: kvField.id, rowId: entry.id)
                    } label: {
                        Label(
                            FlareAppleUILocalization.string("delete", fallback: "Delete"),
                            systemImage: "trash"
                        )
                    }
                }
            }

            if kvField.items.count < Int(kvField.maxItems) {
                Button {
                    state.addKeyValueItem(fieldId: kvField.id)
                } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "plus.circle.fill")
                            .font(.title3)
                            .foregroundStyle(.green)
                        Text(UiStrings.accountEditAddField.text)
                            .foregroundStyle(.primary)
                    }
                }
                .transition(.opacity)
            }
        } header: {
            Text(kvField.label.text)
        } footer: {
            if kvField.description_ != nil || kvField.error != nil {
                VStack(alignment: .leading, spacing: 4) {
                    if let description = kvField.description_ {
                        Text(description.text)
                    }
                    if let error = kvField.error {
                        Text(validationErrorMessage(error))
                            .foregroundStyle(.red)
                    }
                }
            }
        }
    }
    #else
    private func macKeyValueListSection(_ kvField: EditableFieldStateKeyValueList) -> some View {
        let countAnimation: Animation? = reduceMotion ? nil : .snappy(duration: 0.24)
        return Section {
            ForEach(kvField.items, id: \.id) { entry in
                HStack(alignment: .center, spacing: 8) {
                    AccountEditControlledTextField(
                        value: entry.key,
                        placeholder: kvField.keyPlaceholder?.text ?? UiStrings.accountEditFieldKeyPlaceholder.text,
                        singleLine: true,
                        inputKind: .plain,
                        onValueChange: { newKey in
                            state.updateKeyValueKey(
                                fieldId: kvField.id,
                                rowId: entry.id,
                                key: newKey
                            )
                        }
                    )
                    .frame(width: 140)
                    AccountEditControlledTextField(
                        value: entry.value,
                        placeholder: kvField.valuePlaceholder?.text ?? UiStrings.accountEditFieldValuePlaceholder.text,
                        singleLine: true,
                        inputKind: .plain,
                        onValueChange: { newValue in
                            state.updateKeyValueValue(
                                fieldId: kvField.id,
                                rowId: entry.id,
                                value: newValue
                            )
                        }
                    )
                    .frame(maxWidth: .infinity)
                    Button(role: .destructive) {
                        state.removeKeyValueItem(fieldId: kvField.id, rowId: entry.id)
                    } label: {
                        Image(systemName: "minus.circle.fill")
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.borderless)
                    .help(FlareAppleUILocalization.string("delete", fallback: "Delete"))
                    .accessibilityLabel(Text(FlareAppleUILocalization.string("delete", fallback: "Delete")))
                }
                .transition(keyValueRowTransition)
            }

            if kvField.items.count < Int(kvField.maxItems) {
                HStack {
                    Button {
                        state.addKeyValueItem(fieldId: kvField.id)
                    } label: {
                        Label(UiStrings.accountEditAddField.text, systemImage: "plus")
                    }
                    .controlSize(.small)
                    Spacer()
                }
                .transition(.opacity)
            }
        } header: {
            HStack {
                Text(kvField.label.text)
                Spacer()
                Text("\(kvField.items.count) / \(kvField.maxItems)")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .contentTransition(.numericText())
                    .animation(countAnimation, value: kvField.items.count)
            }
        } footer: {
            if kvField.description_ != nil || kvField.error != nil {
                VStack(alignment: .leading, spacing: 4) {
                    if let description = kvField.description_ {
                        Text(description.text)
                    }
                    if let error = kvField.error {
                        Text(validationErrorMessage(error))
                            .foregroundStyle(.red)
                    }
                }
            }
        }
    }
    #endif

    @ViewBuilder
    private func declarativeFieldRow(_ field: any EditableFieldState) -> some View {
        switch onEnum(of: field) {
        case .text(let textField):
            #if os(iOS)
            if textField.singleLine {
                VStack(alignment: .leading, spacing: 6) {
                    LabeledContent(textField.label.text) {
                        AccountEditControlledTextField(
                            value: textField.value,
                            placeholder: textField.placeholder?.text ?? (textField.inputKind == .date ? "YYYY-MM-DD" : textField.label.text),
                            singleLine: true,
                            inputKind: textField.inputKind,
                            trailingAligned: true,
                            onValueChange: { state.updateTextField(fieldId: textField.id, value: $0) }
                        )
                    }
                    if textField.description_ != nil || textField.maxLength != nil || textField.error != nil {
                        HStack(alignment: .firstTextBaseline, spacing: 8) {
                            if let error = textField.error {
                                Text(validationErrorMessage(error))
                                    .font(.caption)
                                    .foregroundStyle(.red)
                            } else if let description = textField.description_ {
                                Text(description.text)
                                    .font(.caption)
                                    .flareSecondaryText()
                            }
                            Spacer(minLength: 0)
                            if let maxLength = textField.maxLength {
                                Text("\(textField.currentLength) / \(maxLength.int32Value)")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(textField.currentLength > maxLength.int32Value ? Color.red : Color.secondary)
                            }
                        }
                    }
                }
                .padding(.vertical, 2)
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(textField.label.text)
                            .font(.subheadline.weight(.medium))
                        Spacer()
                        if let maxLength = textField.maxLength {
                            Text("\(textField.currentLength) / \(maxLength.int32Value)")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(textField.currentLength > maxLength.int32Value ? Color.red : Color.secondary)
                        }
                    }
                    AccountEditControlledTextField(
                        value: textField.value,
                        placeholder: textField.placeholder?.text ?? "",
                        singleLine: false,
                        inputKind: textField.inputKind,
                        onValueChange: { state.updateTextField(fieldId: textField.id, value: $0) }
                    )
                    if let error = textField.error {
                        Text(validationErrorMessage(error))
                            .font(.caption)
                            .foregroundStyle(.red)
                    } else if let description = textField.description_ {
                        Text(description.text)
                            .font(.caption)
                            .flareSecondaryText()
                    }
                }
                .padding(.vertical, 2)
            }
            #else
            if textField.singleLine {
                VStack(alignment: .leading, spacing: 4) {
                    LabeledContent {
                        HStack(spacing: 8) {
                            AccountEditControlledTextField(
                                value: textField.value,
                                placeholder: textField.placeholder?.text ?? (textField.inputKind == .date ? "YYYY-MM-DD" : ""),
                                singleLine: true,
                                inputKind: textField.inputKind,
                                onValueChange: { state.updateTextField(fieldId: textField.id, value: $0) }
                            )
                            .frame(width: 230)
                            if let maxLength = textField.maxLength {
                                Text("\(textField.currentLength) / \(maxLength.int32Value)")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(textField.currentLength > maxLength.int32Value ? Color.red : Color.secondary)
                                    .frame(minWidth: 56, alignment: .trailing)
                            }
                        }
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(textField.label.text)
                            if let description = textField.description_ {
                                Text(description.text)
                                    .font(.caption)
                                    .flareSecondaryText()
                            }
                        }
                    }
                    if let error = textField.error {
                        Text(validationErrorMessage(error))
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text(textField.label.text)
                            .font(.subheadline.weight(.medium))
                        Spacer()
                        if let maxLength = textField.maxLength {
                            Text("\(textField.currentLength) / \(maxLength.int32Value)")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(textField.currentLength > maxLength.int32Value ? Color.red : Color.secondary)
                        }
                    }
                    if let description = textField.description_ {
                        Text(description.text)
                            .font(.caption)
                            .flareSecondaryText()
                    }
                    AccountEditControlledTextField(
                        value: textField.value,
                        placeholder: textField.placeholder?.text ?? "",
                        singleLine: false,
                        inputKind: textField.inputKind,
                        onValueChange: { state.updateTextField(fieldId: textField.id, value: $0) }
                    )
                    if let error = textField.error {
                        Text(validationErrorMessage(error))
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }
                .padding(.vertical, 2)
            }
            #endif

        case .toggle(let toggleField):
            VStack(alignment: .leading, spacing: 4) {
                Toggle(
                    isOn: Binding(
                        get: { toggleField.value },
                        set: { state.updateToggleField(fieldId: toggleField.id, value: $0) }
                    )
                ) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(toggleField.label.text)
                        if let description = toggleField.description_ {
                            Text(description.text)
                                .font(.caption)
                                .flareSecondaryText()
                        }
                    }
                }
                if let error = toggleField.error {
                    Text(validationErrorMessage(error))
                        .font(.caption)
                        .foregroundStyle(.red)
                }
            }

        case .keyValueList:
            // Key-value list fields are partitioned into dedicated sections by partitionAppleSectionFields.
            EmptyView()

        case .singleSelect(let selectField):
            let selectionBinding = Binding<String>(
                get: { selectField.selectedId ?? Self.singleSelectNoneTag },
                set: { newValue in
                    state.updateSingleSelectField(
                        fieldId: selectField.id,
                        selectedId: newValue == Self.singleSelectNoneTag ? nil : newValue
                    )
                }
            )
            VStack(alignment: .leading, spacing: 4) {
                #if os(iOS)
                HStack(alignment: .center, spacing: 12) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(selectField.label.text)
                        if let description = selectField.description_ {
                            Text(description.text)
                                .font(.caption)
                                .flareSecondaryText()
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Picker(selectField.label.text, selection: selectionBinding) {
                        if selectField.allowNone || selectField.selectedId == nil {
                            Text(UiStrings.accountEditNone.text)
                                .tag(Self.singleSelectNoneTag)
                        }
                        ForEach(selectField.options, id: \.id) { option in
                            Text(option.label.text)
                                .tag(option.id)
                        }
                    }
                    .labelsHidden()
                    .pickerStyle(.menu)
                    .tint(.secondary)
                    .fixedSize()
                }
                #else
                Picker(selection: selectionBinding) {
                    if selectField.allowNone || selectField.selectedId == nil {
                        Text(UiStrings.accountEditNone.text)
                            .tag(Self.singleSelectNoneTag)
                    }
                    ForEach(selectField.options, id: \.id) { option in
                        Text(option.label.text)
                            .tag(option.id)
                    }
                } label: {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(selectField.label.text)
                        if let description = selectField.description_ {
                            Text(description.text)
                                .font(.caption)
                                .flareSecondaryText()
                        }
                    }
                }
                #endif
                if let error = selectField.error {
                    Text(validationErrorMessage(error))
                        .font(.caption)
                        .foregroundStyle(.red)
                }
            }
        }
    }

    private func accountSettingsSection(showHeader: Bool) -> some View {
        Section {
            ForEach(displayedSettingEntries, id: \.id) { entry in
                switch onEnum(of: entry) {
                case .navigation(let navigation):
                    Button {
                        onOpenSettingDestination(navigation.destination)
                    } label: {
                        HStack(spacing: 12) {
                            #if os(iOS)
                            ZStack {
                                RoundedRectangle(cornerRadius: 7, style: .continuous)
                                    .fill(settingBadgeColor(for: navigation.icon))
                                Image(systemName: settingBadgeSymbol(for: navigation.icon))
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundStyle(.white)
                            }
                            .frame(width: 29, height: 29)
                            #else
                            ZStack {
                                RoundedRectangle(cornerRadius: 6, style: .continuous)
                                    .fill(settingBadgeColor(for: navigation.icon))
                                Image(systemName: settingBadgeSymbol(for: navigation.icon))
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(.white)
                            }
                            .frame(width: 24, height: 24)
                            #endif

                            VStack(alignment: .leading, spacing: 2) {
                                Text(navigation.title.text)
                                    .foregroundStyle(.primary)
                                if let subtitle = navigation.subtitle {
                                    Text(subtitle.text)
                                        .font(.caption)
                                        .flareSecondaryText()
                                }
                            }
                            Spacer()
                            #if os(macOS)
                            let isExternal: Bool = if case .externalUrl = onEnum(of: navigation.destination) {
                                true
                            } else {
                                false
                            }
                            Image(systemName: isExternal ? "arrow.up.right" : "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                            #else
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                            #endif
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("account_setting_\(navigation.id)")
                }
            }
        } header: {
            if showHeader {
                Text(UiStrings.accountEditSectionAccountSettings.text)
            }
        }
    }

    private func settingBadgeSymbol(for icon: UiIcon) -> String {
        switch icon {
        case .list:
            "list.bullet"
        case .settings:
            "gearshape.fill"
        case .world:
            "globe"
        case .profile:
            "person.fill"
        case .notification:
            "bell.fill"
        default:
            "slider.horizontal.3"
        }
    }

    private func settingBadgeColor(for icon: UiIcon) -> Color {
        switch icon {
        case .list:
            .teal
        case .settings:
            .indigo
        case .world:
            .blue
        default:
            .pink
        }
    }

    private func errorBanner(message: String, onDismiss: @escaping () -> Void) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: "exclamationmark.circle.fill")
                .foregroundStyle(.red)
            Text(verbatim: message)
                .font(.subheadline)
                .foregroundStyle(.red)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(action: onDismiss) {
                Image(systemName: "xmark")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(FlareAppleUILocalization.string("Close", fallback: "Close")))
        }
    }

    private func validationErrorMessage(_ error: AccountEditValidationError) -> String {
        switch onEnum(of: error) {
        case .required:
            UiStrings.accountEditErrorBlank.text
        case .tooLong(let tooLong):
            "\(UiStrings.accountEditErrorTooLong.text) (\(tooLong.maxLength))"
        case .invalidUrl:
            UiStrings.accountEditErrorInvalidUrl.text
        case .invalidDate:
            UiStrings.accountEditErrorInvalidDate.text
        }
    }
}

private enum AccountEditDraftPhase: Equatable {
    case empty
    case loading
    case error
    case loaded
}

private struct AccountEditSaveButton: View {
    let isEnabled: Bool
    let action: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let transitionAnimation: Animation? = reduceMotion ? nil : .snappy(duration: 0.24)
        Button(UiStrings.accountEditSave.text, action: action)
            .buttonStyle(.borderedProminent)
            #if os(iOS)
            .fontWeight(.semibold)
            #elseif os(macOS)
            .keyboardShortcut("s", modifiers: .command)
            #endif
            .disabled(!isEnabled)
            .opacity(isEnabled ? 1.0 : 0.85)
            .scaleEffect(reduceMotion || isEnabled ? 1.0 : 0.96)
            .animation(transitionAnimation, value: isEnabled)
            .accessibilityIdentifier("account_edit_save_button")
    }
}

private struct AccountEditShimmerShape<S: Shape>: View {
    let shape: S
    let fillStyle: FillStyle

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var colorScheme
    @State private var phase: CGFloat = 0

    init(_ shape: S, fillStyle: FillStyle = FillStyle()) {
        self.shape = shape
        self.fillStyle = fillStyle
    }

    var body: some View {
        let baseOpacity = colorScheme == .dark ? 0.14 : 0.085
        let highlightOpacity = colorScheme == .dark ? 0.16 : 0.55

        shape
            .fill(Color.primary.opacity(baseOpacity), style: fillStyle)
            .overlay {
                if !reduceMotion {
                    GeometryReader { proxy in
                        let width = max(proxy.size.width, 1)
                        let shimmerWidth = max(width * 0.65, 90)
                        let travel = width + shimmerWidth * 2
                        LinearGradient(
                            colors: [
                                .clear,
                                Color.white.opacity(highlightOpacity),
                                .clear,
                            ],
                            startPoint: .topLeading,
                            endPoint: .bottomTrailing
                        )
                        .frame(width: shimmerWidth)
                        .offset(x: -shimmerWidth + phase * travel)
                    }
                    .allowsHitTesting(false)
                }
            }
            .clipShape(shape, style: fillStyle)
            .task(id: reduceMotion) {
                phase = 0
                guard !reduceMotion else { return }
                await Task.yield()
                guard !Task.isCancelled else { return }
                withAnimation(.linear(duration: 1.35).repeatForever(autoreverses: false)) {
                    phase = 1
                }
            }
            .onDisappear {
                phase = 0
            }
    }
}

private struct AccountEditSkeletonBone: View {
    let cornerRadius: CGFloat

    init(cornerRadius: CGFloat = 6) {
        self.cornerRadius = cornerRadius
    }

    var body: some View {
        AccountEditShimmerShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
    }
}

private struct AccountEditLoadingPlaceholderView: View {
    #if os(iOS)
    private let bannerHeight: CGFloat = 144
    private let avatarSize: CGFloat = 88
    #else
    private let bannerHeight: CGFloat = 140
    private let avatarSize: CGFloat = 84
    #endif

    #if os(iOS)
    private var ringColor: Color {
        Color(uiColor: .systemGroupedBackground)
    }
    #endif

    var body: some View {
        Section {
            heroSkeleton
                .listRowInsets(EdgeInsets())
                #if os(iOS)
                .listRowBackground(Color.clear)
                #endif
        }
        .accessibilityHidden(true)

        Section {
            HStack(spacing: 12) {
                AccountEditSkeletonBone()
                    .frame(width: 96, height: 14)
                Spacer()
                AccountEditSkeletonBone()
                    #if os(iOS)
                    .frame(width: 148, height: 15)
                    #else
                    .frame(width: 230, height: 22)
                    #endif
            }
            .padding(.vertical, 2)
        }
        .accessibilityHidden(true)

        Section {
            VStack(alignment: .leading, spacing: 10) {
                AccountEditSkeletonBone()
                    .frame(maxWidth: .infinity)
                    .frame(height: 13)
                AccountEditSkeletonBone()
                    .frame(width: 240, height: 13)
                AccountEditSkeletonBone()
                    .frame(width: 164, height: 13)
            }
            .padding(.vertical, 6)
        } header: {
            AccountEditSkeletonBone(cornerRadius: 4)
                .frame(width: 48, height: 11)
        }
        .accessibilityHidden(true)

        Section {
            ForEach(0..<3, id: \.self) { index in
                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 6) {
                        AccountEditSkeletonBone()
                            .frame(width: index == 1 ? 132 : 112, height: 14)
                        AccountEditSkeletonBone()
                            .frame(width: index == 1 ? 188 : 164, height: 11)
                    }
                    Spacer()
                    AccountEditSkeletonBone(cornerRadius: 13)
                        .frame(width: index == 1 ? 84 : 46, height: 26)
                }
                .padding(.vertical, 2)
            }
        } header: {
            AccountEditSkeletonBone(cornerRadius: 4)
                .frame(width: 112, height: 11)
        }
        .accessibilityHidden(true)
    }

    private var heroSkeleton: some View {
        ZStack(alignment: .topLeading) {
            VStack(spacing: 0) {
                #if os(iOS)
                AccountEditShimmerShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                    .frame(maxWidth: .infinity)
                    .frame(height: bannerHeight)
                Color.clear
                    .frame(height: avatarSize / 2 + 8)
                #else
                AccountEditShimmerShape(
                    BannerAvatarCutoutShape(
                        cornerRadius: 10,
                        cutoutRect: CGRect(
                            x: 16 - 3.5,
                            y: bannerHeight - (avatarSize + 7) / 2,
                            width: avatarSize + 7,
                            height: avatarSize + 7
                        )
                    ),
                    fillStyle: FillStyle(eoFill: true)
                )
                .frame(maxWidth: .infinity)
                .frame(height: bannerHeight)
                HStack(spacing: 8) {
                    Spacer(minLength: 0)
                    AccountEditSkeletonBone(cornerRadius: 6)
                        .frame(width: 78, height: 24)
                    AccountEditSkeletonBone(cornerRadius: 6)
                        .frame(width: 82, height: 24)
                }
                .padding(.leading, avatarSize + 28)
                .padding(.trailing, 2)
                .padding(.top, 10)
                .padding(.bottom, 4)
                .frame(minHeight: avatarSize / 2 + 8, alignment: .center)
                #endif
            }

            #if os(iOS)
            Circle()
                .fill(ringColor)
                .overlay {
                    AccountEditShimmerShape(Circle())
                        .padding(3.5)
                }
                .frame(width: avatarSize, height: avatarSize)
                .padding(.leading, 16)
                .padding(.top, bannerHeight - avatarSize / 2)
            #else
            AccountEditShimmerShape(Circle())
                .frame(width: avatarSize, height: avatarSize)
                .padding(.leading, 16)
                .padding(.top, bannerHeight - avatarSize / 2)
            #endif
        }
    }
}

private enum AppleSectionFieldChunk: Identifiable {
    case standardRun(id: String, fields: [any EditableFieldState])
    case keyValueGroup(EditableFieldStateKeyValueList)

    var id: String {
        switch self {
        case .standardRun(let id, _): id
        case .keyValueGroup(let field): "kv_\(field.id)"
        }
    }
}

private func partitionAppleSectionFields(_ fields: [any EditableFieldState]) -> [AppleSectionFieldChunk] {
    var chunks: [AppleSectionFieldChunk] = []
    var currentRun: [any EditableFieldState] = []
    for field in fields {
        if case .keyValueList(let kvField) = onEnum(of: field) {
            if !currentRun.isEmpty {
                chunks.append(.standardRun(id: "run_\(chunks.count)_\(currentRun[0].id)", fields: currentRun))
                currentRun.removeAll()
            }
            chunks.append(.keyValueGroup(kvField))
        } else {
            currentRun.append(field)
        }
    }
    if !currentRun.isEmpty {
        chunks.append(.standardRun(id: "run_\(chunks.count)_\(currentRun[0].id)", fields: currentRun))
    }
    return chunks
}

enum AccountEditImageTarget: Identifiable {
    case banner
    case avatar

    var id: Self { self }
}

struct AccountEditHeaderPreview: View {
    let banner: EditableImageState?
    let avatar: EditableImageState?
    let bannerLocalPreview: Image?
    let avatarLocalPreview: Image?
    let onChooseImage: (AccountEditImageTarget) -> Void
    let onEnterUrl: (AccountEditImageTarget, String?) -> Void
    let onRemove: (AccountEditImageTarget) -> Void
    let onReset: (AccountEditImageTarget) -> Void

    #if os(iOS)
    private let bannerHeight: CGFloat = 144
    private let avatarSize: CGFloat = 88
    #else
    private let bannerHeight: CGFloat = 140
    private let avatarSize: CGFloat = 84
    #endif

    private var ringColor: Color {
        #if os(iOS)
        Color(uiColor: .systemGroupedBackground)
        #else
        Color(nsColor: .controlBackgroundColor)
        #endif
    }

    var body: some View {
        ZStack(alignment: .topLeading) {
            VStack(spacing: 0) {
                if let banner {
                    #if os(iOS)
                    ZStack(alignment: .bottomTrailing) {
                        slotImageView(
                            slot: banner,
                            localPreview: bannerLocalPreview,
                            isAvatar: false
                        )
                        .frame(maxWidth: .infinity)
                        .frame(height: bannerHeight)
                        .clipped()

                        imageSlotMenu(slot: banner, target: .banner) {
                            Label {
                                Text(UiStrings.accountEditBanner.text)
                            } icon: {
                                Image(systemName: "camera.fill")
                            }
                            .font(.caption.weight(.semibold))
                            .padding(.horizontal, 12)
                            .padding(.vertical, 7)
                            .foregroundStyle(.primary)
                            .backport
                            .glassEffect(.regularInteractive, in: .capsule, fallbackBackground: .regularMaterial)
                        }
                        .buttonStyle(.plain)
                        .tint(.primary)
                        .padding(12)
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
                    if avatar != nil {
                        Color.clear
                            .frame(height: avatarSize / 2 + 8)
                    }
                    #else
                    slotImageView(
                        slot: banner,
                        localPreview: bannerLocalPreview,
                        isAvatar: false
                    )
                    .frame(maxWidth: .infinity)
                    .frame(height: bannerHeight)
                    .clipped()
                    .clipShape(
                        BannerAvatarCutoutShape(
                            cornerRadius: 10,
                            cutoutRect: avatar != nil
                                ? CGRect(
                                    x: 16 - 3.5,
                                    y: bannerHeight - (avatarSize + 7) / 2,
                                    width: avatarSize + 7,
                                    height: avatarSize + 7
                                )
                                : nil
                        ),
                        style: FillStyle(eoFill: true)
                    )
                    .contextMenu {
                        imageSlotMenuItems(slot: banner, target: .banner)
                    }
                    macHeroActionStrip
                    #endif
                } else if avatar != nil {
                    #if os(macOS)
                    macHeroActionStrip
                        .frame(minHeight: avatarSize + 16, alignment: .center)
                    #else
                    Color.clear
                        .frame(height: avatarSize + 16)
                    #endif
                }
            }

            if let avatar {
                let topOffset = banner != nil ? bannerHeight - avatarSize / 2 : 8
                #if os(macOS)
                slotImageView(
                    slot: avatar,
                    localPreview: avatarLocalPreview,
                    isAvatar: true
                )
                .frame(width: avatarSize, height: avatarSize)
                .clipShape(Circle())
                .overlay {
                    Circle()
                        .strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.5)
                }
                .contextMenu {
                    imageSlotMenuItems(slot: avatar, target: .avatar)
                }
                .padding(.leading, 16)
                .padding(.top, topOffset)
                #else
                imageSlotMenu(slot: avatar, target: .avatar) {
                    ZStack(alignment: .bottomTrailing) {
                        slotImageView(
                            slot: avatar,
                            localPreview: avatarLocalPreview,
                            isAvatar: true
                        )
                        .frame(width: avatarSize, height: avatarSize)
                        .clipShape(Circle())
                        .overlay {
                            Circle()
                                .stroke(ringColor, lineWidth: 3.5)
                        }

                        Image(systemName: "camera.fill")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.primary)
                            .padding(8)
                            .backport
                            .glassEffect(.regularInteractive, in: .circle, fallbackBackground: .regularMaterial)
                    }
                }
                .buttonStyle(.plain)
                .tint(.secondary)
                .padding(.leading, 16)
                .padding(.top, topOffset)
                #endif
            }
        }
        .accessibilityElement(children: .contain)
    }

    #if os(macOS)
    private var macHeroActionStrip: some View {
        HStack(spacing: 8) {
            Spacer(minLength: 0)
            if let avatar {
                Menu {
                    imageSlotMenuItems(slot: avatar, target: .avatar)
                } label: {
                    Label(UiStrings.accountEditAvatar.text, systemImage: "person.crop.circle")
                }
                .menuStyle(.borderedButton)
                .controlSize(.regular)
                .fixedSize()
            }
            if let banner {
                Menu {
                    imageSlotMenuItems(slot: banner, target: .banner)
                } label: {
                    Label(UiStrings.accountEditBanner.text, systemImage: "photo")
                }
                .menuStyle(.borderedButton)
                .controlSize(.regular)
                .fixedSize()
            }
        }
        .padding(.leading, avatar != nil ? avatarSize + 28 : 16)
        .padding(.trailing, 2)
        .padding(.top, 10)
        .padding(.bottom, 4)
        .frame(minHeight: avatar != nil ? avatarSize / 2 + 8 : 40, alignment: .center)
    }
    #endif

    @ViewBuilder
    private func slotImageView(
        slot: EditableImageState,
        localPreview: Image?,
        isAvatar: Bool
    ) -> some View {
        switch onEnum(of: slot.change) {
        case .remove:
            placeholderView(isAvatar: isAvatar, isRemoved: true)
        case .upload:
            if let localPreview {
                localPreview
                    .resizable()
                    .scaledToFill()
            } else {
                placeholderView(isAvatar: isAvatar, isRemoved: false)
            }
        case .setUrl(let change):
            let trimmed = change.url.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty, slot.error == nil {
                NetworkImage(data: UiMediaImage(url: trimmed, proxy: slot.proxy), contentMode: .fill)
            } else {
                placeholderView(isAvatar: isAvatar, isRemoved: false)
            }
        case .unchanged:
            if let currentImage = slot.currentImage {
                NetworkImage(data: currentImage, contentMode: .fill)
            } else if let rawUrl = slot.currentUrl?.trimmingCharacters(in: .whitespacesAndNewlines), !rawUrl.isEmpty {
                NetworkImage(data: UiMediaImage(url: rawUrl, proxy: slot.proxy), contentMode: .fill)
            } else {
                placeholderView(isAvatar: isAvatar, isRemoved: false)
            }
        }
    }

    private func placeholderView(isAvatar: Bool, isRemoved: Bool) -> some View {
        ZStack {
            ringColor
            if isAvatar {
                #if os(iOS)
                Color(uiColor: .secondarySystemGroupedBackground)
                Color.accentColor.opacity(0.12)
                #else
                Color.accentColor.opacity(0.14)
                #endif
            } else {
                LinearGradient(
                    colors: [
                        Color.accentColor.opacity(0.18),
                        Color.indigo.opacity(0.12),
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
            }
            Image(systemName: isRemoved ? "trash" : (isAvatar ? "person.fill" : "photo"))
                .font(.system(size: isAvatar ? 32 : 24, weight: .medium))
                .foregroundStyle(.secondary)
        }
    }

    @ViewBuilder
    private func imageSlotMenuItems(
        slot: EditableImageState,
        target: AccountEditImageTarget
    ) -> some View {
        let isChanged: Bool = switch onEnum(of: slot.change) {
        case .unchanged: false
        case .upload, .setUrl, .remove: true
        }
        let hasImage: Bool = switch onEnum(of: slot.change) {
        case .remove:
            false
        case .upload, .setUrl:
            true
        case .unchanged:
            slot.currentImage != nil || !(slot.currentUrl?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        }
        if slot.supportsUpload {
            Button {
                onChooseImage(target)
            } label: {
                Label {
                    Text(UiStrings.accountEditChooseImage.text)
                } icon: {
                    Image(systemName: "photo.on.rectangle")
                }
            }
        }
        if slot.supportsUrlInput {
            Button {
                let initialUrl: String? = switch onEnum(of: slot.change) {
                case .setUrl(let setUrl): setUrl.url
                default: slot.currentUrl
                }
                onEnterUrl(target, initialUrl)
            } label: {
                Label {
                    Text(UiStrings.accountEditEnterImageUrl.text)
                } icon: {
                    Image(systemName: "link")
                }
            }
        }
        if slot.canRemove && hasImage {
            Button(role: .destructive) {
                onRemove(target)
            } label: {
                Label {
                    Text(UiStrings.accountEditRemoveImage.text)
                } icon: {
                    Image(systemName: "trash")
                }
            }
        }
        if isChanged {
            Button {
                onReset(target)
            } label: {
                Label {
                    Text(UiStrings.accountEditReset.text)
                } icon: {
                    Image(systemName: "arrow.counterclockwise")
                }
            }
        }
    }

    @ViewBuilder
    private func imageSlotMenu<LabelContent: View>(
        slot: EditableImageState,
        target: AccountEditImageTarget,
        @ViewBuilder label: () -> LabelContent
    ) -> some View {
        Menu {
            imageSlotMenuItems(slot: slot, target: target)
        } label: {
            label()
        }
        .menuStyle(.borderlessButton)
    }
}

private struct AccountEditControlledTextField: View {
    let value: String
    let placeholder: String
    let singleLine: Bool
    let inputKind: AccountEditFieldText.InputKind
    let trailingAligned: Bool
    let plainMacStyle: Bool
    let onValueChange: (String) -> Void

    @State private var localText: String
    @State private var lastDispatched: String
    @State private var pendingEchoes: [String] = []

    init(
        value: String,
        placeholder: String,
        singleLine: Bool,
        inputKind: AccountEditFieldText.InputKind,
        trailingAligned: Bool = false,
        plainMacStyle: Bool = false,
        onValueChange: @escaping (String) -> Void
    ) {
        self.value = value
        self.placeholder = placeholder
        self.singleLine = singleLine
        self.inputKind = inputKind
        self.trailingAligned = trailingAligned
        self.plainMacStyle = plainMacStyle
        self.onValueChange = onValueChange
        _localText = State(initialValue: value)
        _lastDispatched = State(initialValue: value)
    }

    var body: some View {
        Group {
            if singleLine {
                TextField(text: $localText, prompt: placeholder.isEmpty ? nil : Text(verbatim: placeholder)) {
                    EmptyView()
                }
            } else {
                TextField(text: $localText, prompt: placeholder.isEmpty ? nil : Text(verbatim: placeholder), axis: .vertical) {
                    EmptyView()
                }
                .lineLimit(3...8)
            }
        }
        #if os(iOS)
        .multilineTextAlignment(trailingAligned && singleLine ? .trailing : .leading)
        .keyboardType(inputKind == .url ? .URL : .default)
        .textInputAutocapitalization(inputKind == .url || inputKind == .date ? .never : .sentences)
        .autocorrectionDisabled(inputKind == .url || inputKind == .date)
        #elseif os(macOS)
        .labelsHidden()
        .modifier(MacTextFieldStyleModifier(plain: plainMacStyle))
        .multilineTextAlignment(.leading)
        #endif
        .onChange(of: localText) { _, newValue in
            guard newValue != lastDispatched else { return }
            lastDispatched = newValue
            pendingEchoes.append(newValue)
            onValueChange(newValue)
        }
        .onChange(of: value) { _, externalValue in
            if let matchIndex = pendingEchoes.firstIndex(of: externalValue) {
                pendingEchoes.removeFirst(matchIndex + 1)
                return
            }
            if externalValue != localText {
                pendingEchoes.removeAll()
                lastDispatched = externalValue
                localText = externalValue
            }
        }
    }
}

#if os(macOS)
private nonisolated struct BannerAvatarCutoutShape: Shape {
    let cornerRadius: CGFloat
    let cutoutRect: CGRect?

    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.addPath(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous).path(in: rect))
        if let cutoutRect {
            path.addEllipse(in: cutoutRect)
        }
        return path
    }
}

private struct MacTextFieldStyleModifier: ViewModifier {
    let plain: Bool

    @ViewBuilder
    func body(content: Content) -> some View {
        if plain {
            content
                .textFieldStyle(.plain)
                .font(.body.weight(.regular))
        } else {
            content.textFieldStyle(.roundedBorder)
        }
    }
}
#endif

private nonisolated func decodeAccountEditPreviewCGImage(from source: CGImageSource) -> CGImage? {
    let options: [CFString: Any] = [
        kCGImageSourceCreateThumbnailFromImageAlways: true,
        kCGImageSourceCreateThumbnailWithTransform: true,
        kCGImageSourceShouldCacheImmediately: true,
        kCGImageSourceThumbnailMaxPixelSize: 1200,
    ]
    return CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary)
        ?? CGImageSourceCreateImageAtIndex(source, 0, nil)
}

#if os(iOS)
private nonisolated struct PickedAccountImage: Transferable {
    let file: ComposeMediaFile
    let mimeType: String?
    let previewCGImage: CGImage?

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(importedContentType: .image) { received in
            let file = try ComposeMediaFile(copying: received.file)
            guard let source = CGImageSourceCreateWithURL(file.url as CFURL, nil),
                  let identifier = CGImageSourceGetType(source) else {
                throw CocoaError(.fileReadCorruptFile)
            }
            return PickedAccountImage(
                file: file,
                mimeType: UTType(identifier as String)?.preferredMIMEType,
                previewCGImage: decodeAccountEditPreviewCGImage(from: source)
            )
        }
    }
}
#endif
