import FlareAppleCore
import KotlinSharedUI
import PDFKit
import SwiftUI
import UIKit
import XCTest
@testable import FlareAppleUI

@MainActor
final class AccountEditViewTests: XCTestCase {
    private let accountKey = MicroBlogKey(id: "alice", host: "example.org")

    func testPublicInitializerSignatureMatchesContract() {
        let _: (MicroBlogKey, @escaping (AccountSettingDestination) -> Void, @escaping () -> Void) -> AccountEditView =
            AccountEditView.init
    }

    func testProfileHeaderAccessorySignatureTracksMyAccountKeyTransitions() {
        func signature(myAccountKey: UiState<MicroBlogKey>) -> ProfileHeaderAccessorySignature {
            ProfileHeaderAccessorySignature(
                userState: UiStateLoading(),
                relationState: UiStateLoading(),
                followButtonState: UiStateLoading(),
                isMe: UiStateSuccess(data: KotlinBoolean(bool: true)),
                myAccountKey: myAccountKey,
                accountSettingsAvailability: AccountSettingsAvailability(
                    canEditProfile: true,
                    hasAccountSettings: true
                ),
                timelineAppearance: TimelineAppearance.companion.Default,
                dynamicTypeSize: .medium,
                horizontalSizeClass: .compact,
                showsTimelineDivider: false
            )
        }

        let loading = signature(myAccountKey: UiStateLoading())
        let error = signature(myAccountKey: UiStateError(throwable: KotlinThrowable(message: "offline")))
        let aliceExample = signature(myAccountKey: UiStateSuccess(data: MicroBlogKey(id: "alice", host: "example.org")))
        let aliceExampleAgain = signature(myAccountKey: UiStateSuccess(data: MicroBlogKey(id: "alice", host: "example.org")))
        let aliceOtherHost = signature(myAccountKey: UiStateSuccess(data: MicroBlogKey(id: "alice", host: "other.org")))
        let bobExample = signature(myAccountKey: UiStateSuccess(data: MicroBlogKey(id: "bob", host: "example.org")))

        XCTAssertNotEqual(loading, error)
        XCTAssertNotEqual(loading, aliceExample)
        XCTAssertNotEqual(error, aliceExample)
        XCTAssertEqual(aliceExample, aliceExampleAgain)
        XCTAssertNotEqual(aliceExample, aliceOtherHost)
        XCTAssertNotEqual(aliceExample, bobExample)
    }

    func testSettingsOnlyModeHidesSaveButtonAndRendersSettingRows() async throws {
        let state = FakeAccountEditState(
            account: UiStateSuccess(data: makeAccount(platformId: "Nostr")),
            availability: AccountSettingsAvailability(canEditProfile: false, hasAccountSettings: true),
            settingEntries: [makeNostrRelaysEntry()],
            profileDraftState: nil,
            hasUnsavedChanges: false,
            canSave: false
        )

        let presentation = AccountEditPresentation(state: state)
        XCTAssertEqual(presentation.title, .accountSettingsTitle)
        XCTAssertFalse(presentation.showsSaveButton)
        XCTAssertFalse(presentation.isSaveEnabled)
        XCTAssertFalse(presentation.shouldConfirmDiscard)
        XCTAssertEqual(presentation.displayedSettingEntries.count, 1)

        let pdfText = try renderPDFText(makeFormContent(state: state, presentation: presentation))
        XCTAssertTrue(pdfText.contains("Managerelays"), "Expected settings row in rendered text: \(pdfText)")
        XCTAssertFalse(pdfText.contains("@alice@example.org"), "Settings-only mode should not display account handle")
        XCTAssertFalse(pdfText.contains("Accountsettings"), "Settings-only mode should not duplicate the navigation title as a section header")
        XCTAssertFalse(pdfText.contains("Displayname"), "Settings-only mode must not render profile fields")

        let view = AccountEditContentView(
            state: state,
            onOpenSettingDestination: { _ in },
            onDismiss: {}
        )
        let fixture = try Fixture(rootView: NavigationStack { view })
        defer { fixture.close() }
        try await fixture.settle()

        XCTAssertTrue(fixture.visibleLabels().contains("Account settings"))
        XCTAssertFalse(fixture.hasTextField(containing: "Alice"))
        XCTAssertFalse(fixture.hasSwitch())
    }

    func testEditableModeRendersHeaderSectionsAndDisabledSaveUntilDirty() async throws {
        let cleanState = makeEditableState(hasUnsavedChanges: false, canSave: false)
        let cleanPresentation = AccountEditPresentation(state: cleanState)
        XCTAssertEqual(cleanPresentation.title, .accountEditTitle)
        XCTAssertTrue(cleanPresentation.showsSaveButton)
        XCTAssertFalse(cleanPresentation.isSaveEnabled)
        XCTAssertFalse(cleanPresentation.shouldConfirmDiscard)

        let dirtyState = makeEditableState(hasUnsavedChanges: true, canSave: true)
        let dirtyPresentation = AccountEditPresentation(state: dirtyState)
        XCTAssertEqual(dirtyPresentation.title, .accountEditTitle)
        XCTAssertTrue(dirtyPresentation.showsSaveButton)
        XCTAssertTrue(dirtyPresentation.isSaveEnabled)
        XCTAssertTrue(dirtyPresentation.shouldConfirmDiscard)
        XCTAssertTrue(dirtyState.save())
        XCTAssertFalse(cleanState.save())

        let pdfText = try renderPDFText(makeFormContent(state: cleanState, presentation: cleanPresentation))
        XCTAssertTrue(pdfText.contains("Displayname") && pdfText.contains("5/50"), "Expected display name label & counter in rendered text: \(pdfText)")
        XCTAssertTrue(pdfText.contains("Bio") && pdfText.contains("11/160"), "Expected bio label & counter in rendered text: \(pdfText)")
        XCTAssertTrue(pdfText.contains("Profileoptions"), "Expected section header in rendered text: \(pdfText)")
        XCTAssertTrue(pdfText.contains("Website") && pdfText.contains("19/100"), "Expected text field label & counter in rendered text: \(pdfText)")
        XCTAssertTrue(pdfText.contains("Botaccount"), "Expected toggle label in rendered text: \(pdfText)")
        XCTAssertTrue(pdfText.contains("Links"), "Expected key-value list label in rendered text: \(pdfText)")
        XCTAssertTrue(pdfText.contains("Addfield"), "Expected add-field button in rendered text: \(pdfText)")
        XCTAssertTrue(pdfText.contains("Managerelays"), "Expected settings row in rendered text: \(pdfText)")

        guard case .success(let formSuccess) = onEnum(of: cleanState.profileDraftState!) else {
            return XCTFail("Expected loaded form state")
        }
        let headerHost = UIHostingController(
            rootView: AccountEditHeaderPreview(
                banner: formSuccess.data.banner,
                avatar: formSuccess.data.avatar,
                bannerLocalPreview: nil,
                avatarLocalPreview: nil,
                onChooseImage: { _ in },
                onEnterUrl: { _, _ in },
                onRemove: { _ in },
                onReset: { _ in }
            )
            .frame(width: 390)
        )
        let headerSize = headerHost.sizeThatFits(in: CGSize(width: 390, height: UIView.layoutFittingExpandedSize.height))
        XCTAssertGreaterThanOrEqual(headerSize.height, 180, "Overlapping banner+avatar header must reserve full preview height")

        let cleanView = AccountEditContentView(
            state: cleanState,
            onOpenSettingDestination: { _ in },
            onDismiss: {}
        )
        let cleanFixture = try Fixture(rootView: NavigationStack { cleanView })
        defer { cleanFixture.close() }
        try await cleanFixture.settle()

        let labels = cleanFixture.visibleLabels()
        XCTAssertTrue(labels.contains("Edit account"), "Expected 'Edit account' title in labels: \(labels)")
        XCTAssertEqual(UiStrings.accountEditReset.text, "Reset")
        XCTAssertEqual(UiStrings.accountEditNone.text, "None")
        XCTAssertEqual(UiStrings.accountEditRetry.text, "Retry")
        XCTAssertEqual(UiStrings.accountEditSaveFailed.text, "Failed to save profile")
        XCTAssertTrue(labels.contains("Public"), "Expected single-select current option in labels: \(labels)")
        XCTAssertTrue(cleanFixture.hasTextField(containing: "Alice"))
        XCTAssertTrue(cleanFixture.hasSwitch())
        XCTAssertGreaterThan(cleanFixture.collectionCellCount(), 3)
    }

    func testSettingsRowsRenderImmediatelyWhileDraftErrorsAndLoading() async throws {
        let errorState = FakeAccountEditState(
            account: UiStateSuccess(data: makeAccount(platformId: "Nostr")),
            availability: AccountSettingsAvailability(canEditProfile: true, hasAccountSettings: true),
            settingEntries: [makeNostrRelaysEntry()],
            profileDraftState: UiStateError(throwable: KotlinThrowable(message: "All relays unreachable")),
            hasUnsavedChanges: false,
            canSave: false
        )
        let errorText = try renderPDFText(makeFormContent(state: errorState, presentation: AccountEditPresentation(state: errorState)))
        XCTAssertTrue(errorText.contains("Allrelaysunreachable"), "Expected load error text in rendered text: \(errorText)")
        XCTAssertTrue(errorText.contains("Retry"), "Expected Retry button in rendered text: \(errorText)")
        XCTAssertTrue(errorText.contains("Managerelays"), "Static settings rows must appear when draft load fails: \(errorText)")

        let loadingState = FakeAccountEditState(
            account: UiStateSuccess(data: makeAccount(platformId: "Nostr")),
            availability: AccountSettingsAvailability(canEditProfile: true, hasAccountSettings: true),
            settingEntries: [makeNostrRelaysEntry()],
            profileDraftState: UiStateLoading(),
            hasUnsavedChanges: false,
            canSave: false
        )
        let loadingText = try renderPDFText(makeFormContent(state: loadingState, presentation: AccountEditPresentation(state: loadingState)))
        XCTAssertTrue(loadingText.contains("Managerelays"), "Static settings rows must appear while draft loads: \(loadingText)")
    }

    private func makeFormContent(
        state: AccountEditState,
        presentation: AccountEditPresentation
    ) -> AccountEditFormContentView {
        AccountEditFormContentView(
            state: state,
            bannerLocalPreview: nil,
            avatarLocalPreview: nil,
            imageImportError: nil,
            displayedSettingEntries: presentation.displayedSettingEntries,
            onClearImageImportError: {},
            onChooseImage: { _ in },
            onEnterUrl: { _, _ in },
            onRemoveImage: { _ in },
            onResetImage: { _ in },
            onOpenSettingDestination: { _ in }
        )
    }

    private func renderPDFText<Content: View>(_ content: Content) throws -> String {
        let wrapped = VStack(alignment: .leading, spacing: 12) {
            content
        }
        .padding(16)
        .frame(width: 390, alignment: .leading)

        let data = NSMutableData()
        let consumer = try XCTUnwrap(CGDataConsumer(data: data))
        var bounds = CGRect(x: 0, y: 0, width: 390, height: 1800)
        let context = try XCTUnwrap(CGContext(consumer: consumer, mediaBox: &bounds, nil))
        context.beginPDFPage(nil)
        let renderer = ImageRenderer(content: wrapped)
        renderer.proposedSize = ProposedViewSize(width: 390, height: 1800)
        renderer.render { _, draw in draw(context) }
        context.endPDFPage()
        context.closePDF()
        let text = try XCTUnwrap(PDFDocument(data: data as Data)?.string)
        return text.filter { !$0.isWhitespace }
    }

    private func makeEditableState(
        hasUnsavedChanges: Bool,
        canSave: Bool
    ) -> FakeAccountEditState {
        let form = AccountEditFormState(
            banner: EditableImageState(
                currentImage: nil,
                currentUrl: nil,
                proxy: ProxyRef.Account(accountKey: accountKey),
                supportsUpload: true,
                supportsUrlInput: true,
                canRemove: true,
                supportedMimeTypes: nil,
                maxSizeBytes: nil,
                change: ProfileImageChangeUnchanged.shared,
                error: nil
            ),
            avatar: EditableImageState(
                currentImage: nil,
                currentUrl: nil,
                proxy: ProxyRef.Account(accountKey: accountKey),
                supportsUpload: true,
                supportsUrlInput: true,
                canRemove: true,
                supportedMimeTypes: nil,
                maxSizeBytes: nil,
                change: ProfileImageChangeUnchanged.shared,
                error: nil
            ),
            displayName: EditableTextState(
                value: "Alice",
                currentLength: 5,
                maxLength: KotlinInt(int: 50),
                lengthMode: .codePoints,
                allowBlank: false,
                placeholder: nil,
                error: nil
            ),
            bio: EditableTextState(
                value: "Hello Flare",
                currentLength: 11,
                maxLength: KotlinInt(int: 160),
                lengthMode: .codePoints,
                allowBlank: true,
                placeholder: nil,
                error: nil
            ),
            sections: [
                EditableSectionState(
                    id: "options",
                    title: UiTextRaw(string: "Profile options"),
                    fields: [
                        EditableFieldStateText(
                            id: "website",
                            label: UiTextRaw(string: "Website"),
                            description: nil,
                            value: "https://example.org",
                            placeholder: UiTextRaw(string: "https://"),
                            currentLength: 19,
                            maxLength: KotlinInt(int: 100),
                            lengthMode: .codePoints,
                            singleLine: true,
                            inputKind: .url,
                            error: nil
                        ),
                        EditableFieldStateToggle(
                            id: "bot",
                            label: UiTextRaw(string: "Bot account"),
                            description: nil,
                            value: false,
                            error: nil
                        ),
                        EditableFieldStateKeyValueList(
                            id: "fields",
                            label: UiTextRaw(string: "Links"),
                            description: nil,
                            items: [EditableKeyValueRow(id: 1, key: "Blog", value: "https://example.org")],
                            maxItems: 4,
                            maxKeyLength: KotlinInt(int: 64),
                            maxValueLength: KotlinInt(int: 128),
                            keyPlaceholder: UiTextRaw(string: "Label"),
                            valuePlaceholder: UiTextRaw(string: "Value"),
                            error: nil
                        ),
                        EditableFieldStateSingleSelect(
                            id: "privacy",
                            label: UiTextRaw(string: "Default privacy"),
                            description: nil,
                            selectedId: "public",
                            options: [
                                AccountEditFieldSingleSelect.Option(id: "public", label: UiTextRaw(string: "Public")),
                                AccountEditFieldSingleSelect.Option(id: "private", label: UiTextRaw(string: "Private")),
                            ],
                            allowNone: false,
                            error: nil
                        ),
                    ]
                ),
            ]
        )
        return FakeAccountEditState(
            account: UiStateSuccess(data: makeAccount(platformId: "Nostr")),
            availability: AccountSettingsAvailability(canEditProfile: true, hasAccountSettings: true),
            settingEntries: [makeNostrRelaysEntry()],
            profileDraftState: UiStateSuccess(data: form),
            hasUnsavedChanges: hasUnsavedChanges,
            canSave: canSave
        )
    }

    private func makeAccount(platformId: String) -> UiAccount {
        UiAccount(
            accountKey: accountKey,
            platformId: platformId,
            platformDisplayName: platformId,
            platformIcon: IconType.Material(icon: .nostr),
            platformAvailable: true,
            platformDisplayNameText: UiTextRaw(string: platformId)
        )
    }

    private func makeNostrRelaysEntry() -> AccountSettingEntry {
        AccountSettingEntryNavigation(
            id: "nostr.relays",
            title: UiTextRaw(string: "Manage relays"),
            subtitle: nil,
            icon: .list,
            destination: AccountSettingDestinationNostrRelays(accountKey: accountKey)
        )
    }

    @MainActor
    private final class Fixture {
        let window: UIWindow
        let previousWindow: UIWindow?

        init<Content: View>(rootView: Content) throws {
            let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
            previousWindow = scene.windows.first { $0.isKeyWindow }
            window = UIWindow(windowScene: scene)
            window.frame = CGRect(x: 0, y: 0, width: 390, height: 1400)
            window.rootViewController = UIHostingController(rootView: rootView)
            window.makeKeyAndVisible()
            window.layoutIfNeeded()
        }

        func settle() async throws {
            for _ in 0..<15 {
                window.layoutIfNeeded()
                try await Task.sleep(for: .milliseconds(25))
            }
        }

        func visibleLabels() -> [String] {
            descendants(of: window).compactMap { ($0 as? UILabel)?.text }.filter { !$0.isEmpty }
        }

        func hasTextField(containing text: String) -> Bool {
            descendants(of: window).contains { view in
                guard let field = view as? UITextField else { return false }
                return (field.text ?? "").contains(text)
            }
        }

        func hasSwitch() -> Bool {
            descendants(of: window).contains { $0 is UISwitch }
        }

        func collectionCellCount() -> Int {
            descendants(of: window).filter { $0 is UICollectionViewCell }.count
        }

        private func descendants(of root: UIView) -> [UIView] {
            [root] + root.subviews.flatMap(descendants(of:))
        }

        func close() {
            window.isHidden = true
            window.rootViewController = nil
            previousWindow?.makeKeyAndVisible()
        }
    }
}

private final class FakeAccountEditState: AccountEditState {
    var account: UiState<UiAccount>
    var availability: AccountSettingsAvailability
    var settingEntries: [AccountSettingEntry]
    var profileDraftState: UiState<AccountEditFormState>?
    var hasUnsavedChanges: Bool
    var canSave: Bool

    init(
        account: UiState<UiAccount>,
        availability: AccountSettingsAvailability,
        settingEntries: [AccountSettingEntry],
        profileDraftState: UiState<AccountEditFormState>?,
        hasUnsavedChanges: Bool,
        canSave: Bool
    ) {
        self.account = account
        self.availability = availability
        self.settingEntries = settingEntries
        self.profileDraftState = profileDraftState
        self.hasUnsavedChanges = hasUnsavedChanges
        self.canSave = canSave
    }

    func addKeyValueItem(fieldId: String) {}
    func removeAvatar() {}
    func removeBanner() {}
    func removeKeyValueItem(fieldId: String, rowId: Int64) {}
    func resetAvatar() {}
    func resetBanner() {}
    func retryLoad() {}
    func save() -> Bool { canSave }
    func setAvatarFile(file: FileItem) {}
    func setAvatarUrl(url: String) {}
    func setBannerFile(file: FileItem) {}
    func setBannerUrl(url: String) {}
    func updateBio(value: String) {}
    func updateDisplayName(value: String) {}
    func updateKeyValueKey(fieldId: String, rowId: Int64, key: String) {}
    func updateKeyValueValue(fieldId: String, rowId: Int64, value: String) {}
    func updateSingleSelectField(fieldId: String, selectedId: String?) {}
    func updateTextField(fieldId: String, value: String) {}
    func updateToggleField(fieldId: String, value: Bool) {}
}
