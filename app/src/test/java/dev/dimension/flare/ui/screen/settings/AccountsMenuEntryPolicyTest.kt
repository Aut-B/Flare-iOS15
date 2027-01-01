package dev.dimension.flare.ui.screen.settings

import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.presenter.settings.AccountsState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountsMenuEntryPolicyTest {
    private val key = MicroBlogKey("alice", "example.org")

    @Test
    fun showsEditActionWhenPlatformAvailableAndCanEditProfile() {
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "mastodon",
                        platformAvailable = true,
                    ),
                profile = UiState.Loading(),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
            )

        assertEquals(
            AccountMenuAction(label = UiStrings.AccountEditTitle, icon = UiIcon.Edit),
            resolveAccountSettingsMenuAction(item),
        )
    }

    @Test
    fun showsAccountSettingsWhenErroredProfileHasAccountSettings() {
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "nostr",
                        platformAvailable = true,
                    ),
                profile = UiState.Error(IllegalStateException("All relays unreachable")),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true),
            )

        assertEquals(
            AccountMenuAction(label = UiStrings.AccountSettingsTitle, icon = UiIcon.Settings),
            resolveAccountSettingsMenuAction(item),
        )
    }

    @Test
    fun hidesActionWhenAvailabilityIsUnavailable() {
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "nostr",
                        platformAvailable = true,
                    ),
                profile = UiState.Error(IllegalStateException("relay down")),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = false),
            )

        assertNull(resolveAccountSettingsMenuAction(item))
    }

    @Test
    fun hidesActionWhenPlatformIsUnavailable() {
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "plugin.missing",
                        platformAvailable = false,
                    ),
                profile = UiState.Error(IllegalStateException("missing plugin")),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
            )

        assertNull(resolveAccountSettingsMenuAction(item))
    }

    @Test
    fun showsEditActionWhenErroredProfileSupportsEditingAndSettings() {
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "nostr",
                        platformAvailable = true,
                    ),
                profile = UiState.Error(IllegalStateException("relay timeout")),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
            )

        assertEquals(
            AccountMenuAction(label = UiStrings.AccountEditTitle, icon = UiIcon.Edit),
            resolveAccountSettingsMenuAction(item),
        )
    }
}
