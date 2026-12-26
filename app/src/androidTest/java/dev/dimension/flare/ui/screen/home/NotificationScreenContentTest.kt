package dev.dimension.flare.ui.screen.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.dimension.flare.common.collectPagingState
import dev.dimension.flare.data.datasource.microblog.NotificationFilter
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.appearance.GlobalAppearance
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.presenter.home.NotificationAccountItem
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.theme.FlareTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class)
@RunWith(AndroidJUnit4::class)
class NotificationScreenContentTest {
    private val originalMediaQueryIntegration = ComposeUiFlags.isMediaQueryIntegrationEnabled

    init {
        ComposeUiFlags.isMediaQueryIntegrationEnabled = true
    }

    @After
    fun restoreMediaQueryIntegration() {
        ComposeUiFlags.isMediaQueryIntegrationEnabled = originalMediaQueryIntegration
    }

    @get:Rule
    val compose = createComposeRule()

    private val noopUriHandler =
        object : UriHandler {
            override fun openUri(uri: String) = Unit
        }

    @Test
    fun fewAccountsRenderInlinePillsAndSwitchAccountAndFilter() {
        val alice = sampleProfile("alice", "mstdn.jp", "Alice")
        val bob = sampleProfile("bob", "bsky.social", "Bob")
        var selectedAccount: NotificationAccountItem? = null
        var selectedFilter: NotificationFilter? = null

        compose.setContent {
            val timeline by remember { flowOf(emptyList<UiTimelineV2>()) }.collectPagingState()
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(),
                LocalTimelineAppearance provides TimelineAppearance(timelineDisplayMode = TimelineDisplayMode.Card),
                LocalUriHandler provides noopUriHandler,
            ) {
                FlareTheme(darkTheme = false, dynamicColor = false) {
                    NotificationScreenContent(
                        notifications =
                            persistentListOf(
                                NotificationAccountItem("mstdn.jp:alice", alice, badge = 2),
                                NotificationAccountItem("bsky.social:bob", bob, badge = 1),
                            ),
                        selectedAccountKey = alice.key,
                        canSwitchAccount = true,
                        supportedNotificationFilters =
                            UiState.Success(
                                persistentListOf(
                                    NotificationFilter.All,
                                    NotificationFilter.Mention,
                                ),
                            ),
                        selectedFilter = NotificationFilter.All,
                        timeline = timeline,
                        onSelectAccount = { selectedAccount = it },
                        onSelectFilter = { selectedFilter = it },
                        onRefresh = {},
                    )
                }
            }
        }

        compose.onNodeWithText(alice.handle.display).assertIsDisplayed()
        compose.onNodeWithText(bob.handle.display).assertIsDisplayed().performClick()
        assertEquals(bob.key, selectedAccount?.profile?.key)

        compose.onNodeWithText("Mentions").assertIsDisplayed().performClick()
        assertEquals(NotificationFilter.Mention, selectedFilter)
    }

    @Test
    fun manyAccountsSwitchToDropdownMenuAndSelectTargetAccount() {
        val accounts =
            listOf("alice", "bob", "carol", "dave").mapIndexed { index, id ->
                val profile = sampleProfile(id, "example.social", id.replaceFirstChar(Char::uppercaseChar))
                NotificationAccountItem("example.social:$id", profile, badge = if (index == 0) 3 else 0)
            }
        var selectedAccount: NotificationAccountItem? = null

        compose.setContent {
            val timeline by remember { flowOf(emptyList<UiTimelineV2>()) }.collectPagingState()
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(),
                LocalTimelineAppearance provides TimelineAppearance(timelineDisplayMode = TimelineDisplayMode.Card),
                LocalUriHandler provides noopUriHandler,
            ) {
                FlareTheme(darkTheme = false, dynamicColor = false) {
                    NotificationScreenContent(
                        notifications = persistentListOf(*accounts.toTypedArray()),
                        selectedAccountKey = accounts[0].profile.key,
                        canSwitchAccount = true,
                        supportedNotificationFilters = UiState.Success(persistentListOf(NotificationFilter.All)),
                        selectedFilter = NotificationFilter.All,
                        timeline = timeline,
                        onSelectAccount = { selectedAccount = it },
                        onSelectFilter = {},
                        onRefresh = {},
                    )
                }
            }
        }

        compose
            .onNodeWithContentDescription("Switch notification account, currently ${accounts[0].profile.handle.display}")
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithText(accounts[3].profile.handle.display).assertIsDisplayed().performClick()
        assertEquals(accounts[3].profile.key, selectedAccount?.profile?.key)
    }

    @Test
    fun singleAccountShowsTitleContextualEmptyStateAndTriggersRefresh() {
        val alice = sampleProfile("alice", "mstdn.jp", "Alice")
        var refreshed = false

        compose.setContent {
            val timeline by remember { flowOf(emptyList<UiTimelineV2>()) }.collectPagingState()
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(),
                LocalTimelineAppearance provides TimelineAppearance(timelineDisplayMode = TimelineDisplayMode.Card),
                LocalUriHandler provides noopUriHandler,
            ) {
                FlareTheme(darkTheme = false, dynamicColor = false) {
                    NotificationScreenContent(
                        notifications = persistentListOf(NotificationAccountItem("mstdn.jp:alice", alice, badge = 0)),
                        selectedAccountKey = alice.key,
                        canSwitchAccount = false,
                        supportedNotificationFilters =
                            UiState.Success(
                                persistentListOf(NotificationFilter.All, NotificationFilter.Mention),
                            ),
                        selectedFilter = NotificationFilter.Mention,
                        timeline = timeline,
                        onSelectAccount = {},
                        onSelectFilter = {},
                        onRefresh = { refreshed = true },
                    )
                }
            }
        }

        compose.onNodeWithText("Notifications").assertIsDisplayed()
        compose.onNodeWithText("No Mentions Yet").assertIsDisplayed()
        compose.onNodeWithText("Refresh").assertIsDisplayed().performClick()
        assertTrue(refreshed)
    }

    @Test
    fun groupedUserListRendersActorSummaryAndOpensClickedUser() {
        val me = sampleProfile("me", "bsky.social", "Me")
        val alice = sampleProfile("alice", "bsky.social", "Alice", clickUri = "flare://user/alice")
        val bob = sampleProfile("bob", "bsky.social", "Bob")
        val carol = sampleProfile("carol", "bsky.social", "Carol")
        val openedUris = mutableListOf<String>()
        val createdAt = Instant.parse("2026-12-26T14:00:00Z").toUi()
        val accountType = AccountType.Specific(me.key)

        val groupedItem =
            UiTimelineV2.UserList(
                message =
                    UiTimelineV2.Message(
                        user = null,
                        statusKey = MicroBlogKey("msg-like", me.key.host),
                        icon = UiIcon.Like,
                        type = UiTimelineV2.Message.Type.Localized(UiTimelineV2.Message.Type.Localized.MessageId.Favourite),
                        createdAt = createdAt,
                        clickEvent = ClickEvent.Noop,
                        accountType = accountType,
                    ),
                users = persistentListOf(alice, bob, carol),
                createdAt = createdAt,
                statusKey = MicroBlogKey("group-like", me.key.host),
                post =
                    UiTimelineV2.Post(
                        platformId = "Bluesky",
                        images = persistentListOf(),
                        sensitive = false,
                        contentWarning = null,
                        user = me,
                        content = UiTranslatableText("Quoted notification post".toUiPlainText()),
                        actions = persistentListOf(),
                        poll = null,
                        statusKey = MicroBlogKey("quoted-post", me.key.host),
                        card = null,
                        createdAt = createdAt,
                        clickEvent = ClickEvent.Noop,
                        accountType = accountType,
                    ),
                accountType = accountType,
                itemKey = "group-like",
            )

        compose.setContent {
            val timeline by remember { flowOf(listOf<UiTimelineV2>(groupedItem)) }.collectPagingState()
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(),
                LocalTimelineAppearance provides TimelineAppearance(timelineDisplayMode = TimelineDisplayMode.Card),
                LocalUriHandler provides
                    object : UriHandler {
                        override fun openUri(uri: String) {
                            openedUris += uri
                        }
                    },
            ) {
                FlareTheme(darkTheme = false, dynamicColor = false) {
                    NotificationScreenContent(
                        notifications = persistentListOf(NotificationAccountItem("bsky.social:me", me, badge = 0)),
                        selectedAccountKey = me.key,
                        canSwitchAccount = false,
                        supportedNotificationFilters = UiState.Success(persistentListOf(NotificationFilter.All)),
                        selectedFilter = NotificationFilter.All,
                        timeline = timeline,
                        onSelectAccount = {},
                        onSelectFilter = {},
                        onRefresh = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Alice, Bob and 1 other").assertIsDisplayed()
        compose.onNodeWithText("Quoted notification post").assertIsDisplayed()
        compose.onNodeWithContentDescription("Open profile for Alice").assertIsDisplayed().performClick()
        assertEquals(listOf("flare://user/alice"), openedUris)
    }

    private fun sampleProfile(
        id: String,
        host: String,
        displayName: String,
        clickUri: String? = null,
    ): UiProfile =
        createSampleUser().copy(
            key = MicroBlogKey(id, host),
            handle = UiHandle(raw = id, host = host),
            avatar = null,
            banner = null,
            nameInternal = displayName.toUiPlainText(),
            platformId = "Bluesky",
            platformIcon = UiIcon.Bluesky.asType(),
            clickEvent = clickUri?.let { ClickEvent.Deeplink(it) } ?: ClickEvent.Noop,
        )
}
