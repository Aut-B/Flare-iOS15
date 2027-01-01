import SwiftUI
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import FlareAppleCore
import NavigationBackport
import ImageIO
import PhotosUI
import SwiftUIBackports
import UniformTypeIdentifiers
import UIKit

struct DMListScreen: View {
    let accountType: AccountType
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @StateObject private var presenter: KotlinPresenter<DMListState>
    var body: some View {
        let avatarSize = AvatarScaleRole.post.scaledSize(for: dynamicTypeSize)
        List {
            PagingView(data: presenter.state.items, id: { $0.id }) { item in
                NBNavigationLink(value: Route.dmConversation(accountType, item.key, item.displayTitle?.innerText ?? String(localized: "direct_messages_title"))) {
                    HStack {
                        if let image = item.displayAvatar {
                            AvatarView(data: image)
                                .frame(width: avatarSize, height: avatarSize)
                        } else {
                            Image(fontAwesome: .list)
                        }
                        VStack(
                            alignment: .leading,
                            spacing: 8
                        ) {
                            HStack {
                                if let title = item.title, !title.raw.isEmpty {
                                    RichText(text: title)
                                        .lineLimit(1)
                                } else if item.hasUser {
                                    ForEach(item.users, id: \.key) { user in
                                        RichText(text: user.name)
                                            .lineLimit(1)
                                        if (item.users.count == 1) {
                                            Text(user.handle.display)
                                                .lineLimit(1)
                                                .font(.caption)
                                                .flareSecondaryText()
                                        }
                                    }
                                }
                                Spacer()
                                if let lasMessage = item.lastMessage {
                                    DateTimeText(data: lasMessage.timestamp)
                                        .lineLimit(1)
                                        .font(.caption)
                                        .flareSecondaryText()
                                }
                            }
                            Text(item.lastMessageText)
                                .lineLimit(2)
                                .font(.caption)
                                .flareSecondaryText()
                        }
                        if item.unreadCount > 0 {
                            Spacer()
                            Text("\(item.unreadCount)")
                                .lineLimit(1)
                                .font(.caption)
                                .padding(6)
                                .background(
                                    Circle()
                                        .fill(Color.accentColor)
                                )
                                .foregroundStyle(.white)
                        }
                    }
                }
            } loadingContent: {
                UiListPlaceholder()
            }
        }
        .refreshable {
            try? await presenter.state.refreshSuspend()
        }
        .navigationTitle("direct_messages_title")
    }
}

extension DMListScreen {
    init(accountType: AccountType) {
        self.accountType = accountType
        self._presenter = .init(wrappedValue: .init(presenter: DMListPresenter(accountType: accountType)))
    }
}

struct UserDMConversationScreen: View {
    @StateObject private var presenter: KotlinPresenter<UserDMConversationPresenterState>
    private let accountType: AccountType
    
    init(accountType: AccountType, userKey: MicroBlogKey) {
        self.accountType = accountType
        self._presenter = .init(wrappedValue: .init(presenter: UserDMConversationPresenter(accountType: accountType, userKey: userKey)))
    }
    
    var body: some View {
        StateView(state: presenter.state.roomKey) { roomKey in
            DMConversationScreen(accountType: accountType, roomKey: roomKey)
                .id(roomKey)
        } errorContent: { error in
            ListErrorView(error: error) {
                
            }
        } loadingContent: {
            ProgressView()
        }
    }
}

struct DMConversationScreen: View {
    @Environment(\.openURL) private var openURL
    @StateObject private var presenter: KotlinPresenter<DMConversationState>
    var body: some View {
        let state = presenter.state
        DMConversationMessagesView(
            data: state.items,
            onRetry: { key in
                state.retry(key: key)
            },
            onOpenURL: { url in
                openURL(url)
            }
        )
        .background(Color(.systemGroupedBackground))
        .safeAreaInset(edge: .bottom) {
            DMConversationInputBar(
                canSendImage: state.canSendImage,
                selectedImage: state.selectedImage,
                isSendingImage: state.isSendingImage,
                imageSendFailed: state.imageSendFailed,
                onSelectImage: { file in
                    state.selectImage(file: file)
                },
                onSendImage: {
                    state.sendImage()
                },
                onSendText: { message in
                    state.send(message: message)
                }
            )
        }
    }
}

private struct DMConversationInputBar: View {
    let canSendImage: Bool
    let selectedImage: FileItem?
    let isSendingImage: Bool
    let imageSendFailed: Bool
    let onSelectImage: (FileItem?) -> Void
    let onSendImage: () -> Void
    let onSendText: (String) -> Void

    @State private var inputText: String = ""
    @State private var pickedImage: BackportPhotosPickerItem?
    @State private var imageImportFailed = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if canSendImage {
                imageAttachment
            }
            HStack {
                if canSendImage {
                    BackportPhotosPicker(selection: $pickedImage, matching: .images) {
                        Image(systemName: "photo")
                    }
                    .backport
                    .glassButtonStyle()
                    .disabled(attachmentBusy)
                    .accessibilityLabel(Text("dm_add_image"))
                }
                TextField("dm_conversation_input_placeholder", text: $inputText)
                    .padding()
                    .backport
                    .glassEffect(.regularInteractive, in: .capsule, fallbackBackground: .regularMaterial)
                Button(action: send) {
                    Image(systemName: "paperplane.fill")
                        .font(.title2)
                }
                .backport
                .glassProminentButtonStyle()
                .disabled(attachmentBusy || (selectedImage == nil && inputText.isEmpty))
                .accessibilityLabel(Text("agent_chat_send"))
            }
            .backport
            .glassEffectContainer()
        }
        .padding([.horizontal, .bottom])
        .task(id: pickedImage) {
            await loadPickedImage()
        }
        .onDisappear {
            pickedImage = nil
        }
        .backportOnChange(of: attachmentStatus) { _, status in
            if let status {
                UIAccessibility.post(notification: .announcement, argument: status)
            }
        }
    }

    @ViewBuilder
    private var imageAttachment: some View {
        if let file = selectedImage {
            HStack {
                Label(file.name ?? String(localized: "dm_image_attached"), systemImage: "photo")
                    .lineLimit(1)
                Button {
                    onSelectImage(nil)
                    imageImportFailed = false
                } label: {
                    Image(systemName: "xmark.circle.fill")
                }
                .disabled(attachmentBusy)
                .accessibilityLabel(Text("dm_remove_image"))
            }
            .font(.subheadline)
        }
        if let attachmentStatus {
            if attachmentBusy {
                ProgressView(attachmentStatus)
                    .controlSize(.small)
            } else {
                Text(attachmentStatus)
                    .font(.caption)
                    .foregroundStyle(Color.red)
            }
        }
    }

    private var attachmentBusy: Bool {
        pickedImage != nil || isSendingImage
    }

    private var attachmentStatus: String? {
        guard canSendImage else { return nil }
        if isSendingImage { return String(localized: "dm_sending") }
        if pickedImage != nil { return String(localized: "#loading") }
        if imageImportFailed { return String(localized: "import_error") }
        if imageSendFailed { return String(localized: "dm_image_send_failed") }
        return nil
    }

    private func loadPickedImage() async {
        guard let item = pickedImage else { return }
        let outcome: Result<ComposeMediaFile, Error> = await withCheckedContinuation { continuation in
            item.loadFile { result in
                let outcome: Result<ComposeMediaFile, Error>
                do {
                    guard let url = try result.get() else {
                        throw CocoaError(.fileReadUnknown)
                    }
                    outcome = .success(try ComposeMediaFile(copying: url))
                } catch {
                    outcome = .failure(error)
                }
                continuation.resume(returning: outcome)
            }
        }
        guard !Task.isCancelled, pickedImage == item else { return }
        pickedImage = nil
        switch outcome {
        case let .success(file):
            imageImportFailed = false
            guard canSendImage else { return }
            let source = CGImageSourceCreateWithURL(file.url as CFURL, nil)
            let mimeType = source
                .flatMap { CGImageSourceGetType($0) }
                .flatMap { UTType($0 as String) }
                ?.preferredMIMEType
            onSelectImage(FileItem(
                name: file.url.lastPathComponent,
                pathProvider: { @Sendable [file = file] in file.url.path },
                type: .image,
                mimeType: mimeType
            ))
        case .failure:
            imageImportFailed = true
        }
    }

    private func send() {
        guard !attachmentBusy else { return }
        if selectedImage != nil {
            imageImportFailed = false
            onSendImage()
        } else if !inputText.isEmpty {
            onSendText(inputText)
            inputText = ""
        }
    }
}

extension DMConversationScreen {
    init(accountType: AccountType, roomKey: MicroBlogKey) {
        self._presenter = .init(wrappedValue: .init(presenter: DMConversationPresenter(accountType: accountType, roomKey: roomKey)))
    }
}
