import FlareAppleCore
import KotlinSharedUI
import XCTest
@testable import FlareAppleUI

final class AccountEditEntryPolicyTests: XCTestCase {
    private let key = MicroBlogKey(id: "alice", host: "example.org")

    func testProfileHeaderButtonTitlePolicy() {
        let isMeTrue = UiStateSuccess(data: KotlinBoolean(bool: true))
        let isMeFalse = UiStateSuccess(data: KotlinBoolean(bool: false))
        let isMeLoading = UiStateLoading<KotlinBoolean>()

        XCTAssertEqual(
            AccountEditEntryPolicy.profileHeaderButtonTitle(
                isMe: isMeTrue,
                availability: AccountSettingsAvailability(canEditProfile: true, hasAccountSettings: false)
            ),
            .accountEditProfile
        )
        XCTAssertEqual(
            AccountEditEntryPolicy.profileHeaderButtonTitle(
                isMe: isMeTrue,
                availability: AccountSettingsAvailability(canEditProfile: true, hasAccountSettings: true)
            ),
            .accountEditProfile
        )
        XCTAssertEqual(
            AccountEditEntryPolicy.profileHeaderButtonTitle(
                isMe: isMeTrue,
                availability: AccountSettingsAvailability(canEditProfile: false, hasAccountSettings: true)
            ),
            .accountSettingsTitle
        )
        XCTAssertNil(
            AccountEditEntryPolicy.profileHeaderButtonTitle(
                isMe: isMeTrue,
                availability: AccountSettingsAvailability(canEditProfile: false, hasAccountSettings: false)
            )
        )
        XCTAssertNil(
            AccountEditEntryPolicy.profileHeaderButtonTitle(
                isMe: isMeFalse,
                availability: AccountSettingsAvailability(canEditProfile: true, hasAccountSettings: true)
            )
        )
        XCTAssertNil(
            AccountEditEntryPolicy.profileHeaderButtonTitle(
                isMe: isMeLoading,
                availability: AccountSettingsAvailability(canEditProfile: true, hasAccountSettings: true)
            )
        )
    }

    func testAccountManagementMenuActionForErroredProfileWithSettings() {
        let erroredSettingsOnly = makeAccountItem(
            platformId: "Nostr",
            platformAvailable: true,
            profile: UiStateError(throwable: KotlinThrowable(message: "All relays unreachable")),
            canEditProfile: false,
            hasAccountSettings: true
        )
        XCTAssertEqual(
            AccountEditEntryPolicy.accountManagementMenuAction(item: erroredSettingsOnly),
            AccountSettingsMenuAction(title: .accountSettingsTitle, icon: .settings)
        )

        let erroredEditableAndSettings = makeAccountItem(
            platformId: "Nostr",
            platformAvailable: true,
            profile: UiStateError(throwable: KotlinThrowable(message: "Relay timeout")),
            canEditProfile: true,
            hasAccountSettings: true
        )
        XCTAssertEqual(
            AccountEditEntryPolicy.accountManagementMenuAction(item: erroredEditableAndSettings),
            AccountSettingsMenuAction(title: .accountEditTitle, icon: .edit)
        )
    }

    func testAccountManagementMenuActionHidesUnavailableOrUnsupportedAccounts() {
        let missingPlugin = makeAccountItem(
            platformId: "plugin.missing",
            platformAvailable: false,
            profile: UiStateError(throwable: KotlinThrowable(message: "Plugin unavailable")),
            canEditProfile: true,
            hasAccountSettings: true
        )
        XCTAssertNil(AccountEditEntryPolicy.accountManagementMenuAction(item: missingPlugin))

        let unsupported = makeAccountItem(
            platformId: "Pixiv",
            platformAvailable: true,
            profile: UiStateLoading(),
            canEditProfile: false,
            hasAccountSettings: false
        )
        XCTAssertNil(AccountEditEntryPolicy.accountManagementMenuAction(item: unsupported))
    }

    private func makeAccountItem(
        platformId: String,
        platformAvailable: Bool,
        profile: UiState<UiProfile>,
        canEditProfile: Bool,
        hasAccountSettings: Bool
    ) -> AccountsStateAccountItem {
        let account = UiAccount(
            accountKey: key,
            platformId: platformId,
            platformDisplayName: platformId,
            platformIcon: IconType.Material(icon: .world),
            platformAvailable: platformAvailable,
            platformDisplayNameText: UiTextRaw(string: platformId)
        )
        return AccountsStateAccountItem(
            account: account,
            profile: profile,
            accountSettingsAvailability: AccountSettingsAvailability(
                canEditProfile: canEditProfile,
                hasAccountSettings: hasAccountSettings
            )
        )
    }
}
