package dev.dimension.flare.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.platform.PlatformTextStyle
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.presenter.profile.FollowButtonState
import dev.dimension.flare.ui.presenter.profile.ProfileState
import dev.dimension.flare.ui.theme.PlatformTheme
import io.github.composefluent.FluentTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.assertEquals
import kotlin.time.Instant

class ProfileHeaderAccountEditTest {
    @get:Rule
    val compose = createComposeRule()

    companion object {
        private var ownsKoin = false

        @JvmStatic
        @BeforeClass
        fun setUpFormatting() {
            if (GlobalContext.getOrNull() == null) {
                startKoin {
                    modules(
                        module {
                            single<PlatformFormatter> {
                                object : PlatformFormatter {
                                    override fun formatNumber(number: Long) = number.toString()

                                    override fun formatRelativeInstant(instant: Instant) = "5m"

                                    override fun formatFullInstant(instant: Instant) = "5m"

                                    override fun formatAbsoluteInstant(instant: Instant) = "5m"
                                }
                            }
                        },
                    )
                }
                ownsKoin = true
            }
        }

        @JvmStatic
        @AfterClass
        fun stopFormatting() {
            if (ownsKoin) stopKoin()
        }
    }

    @Test
    fun isMeWithCanEditProfileShowsEditProfileButtonAndInvokesCallback() {
        var clicks = 0
        renderHeader(
            isMe = true,
            availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
            onEditAccountClick = { clicks++ },
        )

        compose.onNodeWithText("Edit profile").assertIsDisplayed().performClick()
        compose.onNodeWithText("Follow").assertDoesNotExist()
        compose.onNodeWithText("Account settings").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun isMeWithOnlyAccountSettingsShowsAccountSettingsButtonAndInvokesCallback() {
        var clicks = 0
        renderHeader(
            isMe = true,
            availability = AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true),
            onEditAccountClick = { clicks++ },
        )

        compose.onNodeWithText("Account settings").assertIsDisplayed().performClick()
        compose.onNodeWithText("Edit profile").assertDoesNotExist()
        compose.onNodeWithText("Follow").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, clicks) }
    }

    @Test
    fun isMeWithoutAccountSettingsAvailabilityRendersNeitherFollowNorEditButton() {
        renderHeader(
            isMe = true,
            availability = AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = false),
        )

        compose.onNodeWithText("Edit profile").assertDoesNotExist()
        compose.onNodeWithText("Account settings").assertDoesNotExist()
        compose.onNodeWithText("Follow").assertDoesNotExist()
    }

    @Test
    fun otherUserShowsFollowButtonAndNeverShowsEditOrSettingsButton() {
        renderHeader(
            isMe = false,
            availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
        )

        compose.onNodeWithText("Follow").assertIsDisplayed()
        compose.onNodeWithText("Edit profile").assertDoesNotExist()
        compose.onNodeWithText("Account settings").assertDoesNotExist()
    }

    private fun renderHeader(
        isMe: Boolean,
        availability: AccountSettingsAvailability,
        onEditAccountClick: () -> Unit = {},
    ) {
        val state =
            object : ProfileState(
                userState = UiState.Success(createSampleUser()),
                relationState = UiState.Loading(),
                followButtonState = UiState.Success(FollowButtonState.Follow),
                isMe = UiState.Success(isMe),
                actions = persistentListOf(),
                myAccountKey = UiState.Success(MicroBlogKey("me", "example.org")),
                tabs = UiState.Loading(),
                accountSettingsAvailability = availability,
            ) {
                override fun follow(userKey: MicroBlogKey) = Unit

                override fun unfollow(userKey: MicroBlogKey) = Unit

                override fun unblock(userKey: MicroBlogKey) = Unit

                override fun report(userKey: MicroBlogKey) = Unit

                override fun retryTabs() = Unit
            }

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(),
                    PlatformTextStyle provides PlatformTheme.typography.body,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(400.dp)) {
                        ProfileHeader(
                            state = state,
                            onAvatarClick = {},
                            onBannerClick = {},
                            menu = {},
                            onFollowListClick = {},
                            onFansListClick = {},
                            onEditAccountClick = onEditAccountClick,
                        )
                    }
                }
            }
        }
    }
}
