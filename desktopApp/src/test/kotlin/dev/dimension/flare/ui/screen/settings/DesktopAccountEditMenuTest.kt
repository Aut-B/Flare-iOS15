package dev.dimension.flare.ui.screen.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingDestination
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingEntry
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.presenter.settings.AccountsState
import dev.dimension.flare.ui.route.Route
import dev.dimension.flare.ui.theme.FlareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DesktopAccountEditMenuTest {
    @get:Rule
    val compose = createComposeRule()

    private val key = MicroBlogKey("alice", "example.org")

    @Test
    fun exposesEditActionForLoadedAccountWithCanEditProfile() {
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "mastodon",
                        platformAvailable = true,
                    ),
                profile = UiState.Success(createSampleUser()),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
            )

        assertEquals(
            DesktopAccountMenuAction(label = UiStrings.AccountEditTitle, icon = UiIcon.Edit),
            resolveDesktopAccountSettingsMenuAction(item),
        )
    }

    @Test
    fun exposesAccountSettingsForLoadedReadOnlyAccountWithSettings() {
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "nostr",
                        platformAvailable = true,
                    ),
                profile = UiState.Success(createSampleUser()),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true),
            )

        assertEquals(
            DesktopAccountMenuAction(label = UiStrings.AccountSettingsTitle, icon = UiIcon.Settings),
            resolveDesktopAccountSettingsMenuAction(item),
        )
    }

    @Test
    fun exposesAccountSettingsForErroredProfileAccountWithSettings() {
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
            DesktopAccountMenuAction(label = UiStrings.AccountSettingsTitle, icon = UiIcon.Settings),
            resolveDesktopAccountSettingsMenuAction(item),
        )
    }

    @Test
    fun exposesEditActionForErroredProfileAccountWithEditAndSettings() {
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "nostr",
                        platformAvailable = true,
                    ),
                profile = UiState.Error(IllegalStateException("Relay timeout")),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
            )

        assertEquals(
            DesktopAccountMenuAction(label = UiStrings.AccountEditTitle, icon = UiIcon.Edit),
            resolveDesktopAccountSettingsMenuAction(item),
        )
    }

    @Test
    fun hidesActionWhenPlatformUnavailableOrAvailabilityDisabled() {
        val unavailable =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "plugin.missing",
                        platformAvailable = false,
                    ),
                profile = UiState.Error(IllegalStateException("Missing plugin")),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
            )
        val noCapability =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = key,
                        platformId = "nostr",
                        platformAvailable = true,
                    ),
                profile = UiState.Success(createSampleUser()),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = false),
            )

        assertNull(resolveDesktopAccountSettingsMenuAction(unavailable))
        assertNull(resolveDesktopAccountSettingsMenuAction(noCapability))
    }

    @Test
    fun filtersOutPluginSettingsPageAndKeepsNostrRelaysAndExternalUrl() {
        val nostrEntry =
            AccountSettingEntry.Navigation(
                id = "nostr.relays",
                title = UiText.Raw("Manage relays"),
                icon = UiIcon.List,
                destination = AccountSettingDestination.NostrRelays(key),
            )
        val pluginSettingsEntry =
            AccountSettingEntry.Navigation(
                id = "plugin.settings",
                title = UiText.Raw("Plugin settings"),
                icon = UiIcon.Settings,
                destination =
                    AccountSettingDestination.PluginSettingsPage(
                        pluginId = "example.plugin",
                        title = UiText.Raw("Example Plugin"),
                    ),
            )
        val externalEntry =
            AccountSettingEntry.Navigation(
                id = "external.security",
                title = UiText.Raw("Security"),
                icon = UiIcon.Settings,
                destination = AccountSettingDestination.ExternalUrl("https://example.org/settings#security"),
            )

        val filtered = filterDesktopAccountSettingEntries(listOf(nostrEntry, pluginSettingsEntry, externalEntry))

        assertEquals(listOf(nostrEntry, externalEntry), filtered)
    }

    @Test
    fun dispatchesNostrRelaysToRouteAndExternalUrlToCallbackAndIgnoresPluginSettings() {
        val routes = mutableListOf<Route>()
        val urls = mutableListOf<String>()

        dispatchDesktopAccountSettingDestination(
            destination = AccountSettingDestination.NostrRelays(key),
            onNavigate = { routes += it },
            onOpenExternalUrl = { urls += it },
        )
        dispatchDesktopAccountSettingDestination(
            destination = AccountSettingDestination.ExternalUrl("https://example.org/settings"),
            onNavigate = { routes += it },
            onOpenExternalUrl = { urls += it },
        )
        dispatchDesktopAccountSettingDestination(
            destination = AccountSettingDestination.PluginSettingsPage("example.plugin", UiText.Raw("Example")),
            onNavigate = { routes += it },
            onOpenExternalUrl = { urls += it },
        )

        assertEquals(listOf<Route>(Route.NostrRelays(key)), routes)
        assertEquals(listOf("https://example.org/settings"), urls)
    }

    @Test
    fun erroredProfileRowMenuShowsAccountSettingsAndNavigatesToAccountEdit() {
        val clickedAccounts = mutableListOf<MicroBlogKey>()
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

        compose.setContent {
            FlareTheme(isDarkTheme = false) {
                CompositionLocalProvider(LocalTimelineAppearance provides TimelineAppearance()) {
                    AccountRowTrailingActions(
                        account = item,
                        user = null,
                        isActive = false,
                        dragHandleModifier = androidx.compose.ui.Modifier,
                        onSelectAccount = {},
                        onAccountEdit = { clickedAccounts += it },
                        onRequestDelete = { _, _ -> },
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Account settings").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf(key), clickedAccounts)
        }
    }

    @Test
    fun loadedProfileRowMenuShowsEditAccountAndNavigatesToAccountEdit() {
        val clickedAccounts = mutableListOf<MicroBlogKey>()
        val profile = createSampleUser()
        val item =
            AccountsState.AccountItem(
                account =
                    UiAccount(
                        accountKey = profile.key,
                        platformId = "mastodon",
                        platformAvailable = true,
                    ),
                profile = UiState.Success(profile),
                accountSettingsAvailability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
            )

        compose.setContent {
            FlareTheme(isDarkTheme = false) {
                CompositionLocalProvider(LocalTimelineAppearance provides TimelineAppearance()) {
                    AccountRowTrailingActions(
                        account = item,
                        user = profile,
                        isActive = true,
                        dragHandleModifier = androidx.compose.ui.Modifier,
                        onSelectAccount = {},
                        onAccountEdit = { clickedAccounts += it },
                        onRequestDelete = { _, _ -> },
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Edit account").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(listOf(profile.key), clickedAccounts)
        }
    }

    @Test
    fun echoTrackerHandlesRapidEditsCoalescedEchoesAndExternalUpdates() {
        val tracker = TextFieldEchoTracker("a")

        // Rapid edits before any echo arrives must all be dispatched.
        assertTrue(tracker.onUserTextChanged("ab"))
        assertTrue(tracker.onUserTextChanged("abc"))
        assertFalse(tracker.onUserTextChanged("abc"))

        // Initial external value arriving late must not clobber user input.
        assertFalse(tracker.onExternalValue("a"))

        // Delayed sequential echoes are ignored without overwriting local text.
        assertFalse(tracker.onExternalValue("ab"))
        assertFalse(tracker.onExternalValue("abc"))

        // Coalesced echo consumes intermediate pending entries.
        assertTrue(tracker.onUserTextChanged("abcd"))
        assertTrue(tracker.onUserTextChanged("abcde"))
        assertFalse(tracker.onExternalValue("abcde"))

        // Backspace back to an earlier value echoes in FIFO order.
        assertTrue(tracker.onUserTextChanged("abcd"))
        assertTrue(tracker.onUserTextChanged("abc"))
        assertTrue(tracker.onUserTextChanged("abcd"))
        assertFalse(tracker.onExternalValue("abcd"))
        assertFalse(tracker.onExternalValue("abc"))
        assertFalse(tracker.onExternalValue("abcd"))

        // Genuine external update while idle replaces local text and suppresses re-dispatch.
        assertTrue(tracker.onExternalValue("reset"))
        assertFalse(tracker.onUserTextChanged("reset"))

        // Genuine external update while edits are in flight replaces local text.
        assertTrue(tracker.onUserTextChanged("reset!"))
        assertTrue(tracker.onExternalValue("reloaded"))
        assertFalse(tracker.onUserTextChanged("reloaded"))
    }

    @Test
    fun controlledTextFieldPreservesRapidEditsAcrossDelayedEchoAndAppliesExternalUpdates() {
        var externalValue by mutableStateOf("a")
        val dispatched = mutableListOf<String>()

        compose.setContent {
            FlareTheme(isDarkTheme = false) {
                CompositionLocalProvider(LocalTimelineAppearance provides TimelineAppearance()) {
                    FluentControlledTextField(
                        value = externalValue,
                        onValueChange = { dispatched += it },
                        modifier = Modifier.semantics { contentDescription = "Display name" },
                    )
                }
            }
        }

        val field = compose.onNodeWithContentDescription("Display name")
        field.performClick()
        // Rapid edits while externalValue lags at "a" (simulating Molecule recomposition lag).
        field.performTextInput("b")
        field.performTextInput("c")
        compose.runOnIdle {
            assertEquals(listOf("ab", "abc"), dispatched)
        }
        field.assertTextEquals("abc")

        // Stale intermediate echo must not erase "c".
        compose.runOnIdle {
            externalValue = "ab"
        }
        compose.waitForIdle()
        field.assertTextEquals("abc")

        // Final echo completes without re-dispatching.
        compose.runOnIdle {
            externalValue = "abc"
        }
        compose.waitForIdle()
        field.assertTextEquals("abc")
        compose.runOnIdle {
            assertEquals(listOf("ab", "abc"), dispatched)
        }

        // Genuine external update replaces the field without echoing back to onValueChange.
        compose.runOnIdle {
            externalValue = "reset"
        }
        compose.waitForIdle()
        field.assertTextEquals("reset")
        compose.runOnIdle {
            assertEquals(listOf("ab", "abc"), dispatched)
        }
    }

    @Test
    fun isMimeTypeAllowedMatchesExactWildcardParametersAndCaseInsensitively() {
        assertTrue(isMimeTypeAllowed("image/png", null))
        assertTrue(isMimeTypeAllowed("IMAGE/JPEG; charset=binary", null))
        assertFalse(isMimeTypeAllowed("video/mp4", null))
        assertFalse(isMimeTypeAllowed("", null))

        val strict = listOf("image/jpeg", "IMAGE/PNG")
        assertTrue(isMimeTypeAllowed("image/png", strict))
        assertTrue(isMimeTypeAllowed("image/jpeg; quality=90", strict))
        assertFalse(isMimeTypeAllowed("image/gif", strict))
        assertFalse(isMimeTypeAllowed("image/svg+xml", strict))

        assertTrue(isMimeTypeAllowed("image/webp", listOf("image/*")))
        assertFalse(isMimeTypeAllowed("video/webm", listOf("image/*")))
        assertFalse(isMimeTypeAllowed("image/png", emptyList()))
    }
}
