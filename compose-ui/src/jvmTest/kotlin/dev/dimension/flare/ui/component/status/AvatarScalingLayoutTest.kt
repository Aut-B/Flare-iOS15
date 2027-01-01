package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.dimension.flare.data.model.VideoAutoplay
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.ui.component.AvatarScaleRole
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.platform.PlatformTextStyle
import dev.dimension.flare.ui.component.scaledSize
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.theme.PlatformTheme
import io.github.composefluent.FluentTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class AvatarScalingLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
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
    }

    @After
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun sideAvatarAndContentColumnTrackFontScaleWithoutAutoSwitchingToFullWidth() {
        val user = createSampleUser().copy(nameInternal = "Reader".toUiPlainText(), avatar = null)
        val post =
            createSampleStatus(user).copy(
                content = UiTranslatableText("Body".toUiPlainText()),
                actions = persistentListOf(),
            )
        var fontScale by mutableStateOf(1f)
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            fullWidthPost = false,
                            expandContentWarning = true,
                            showPlatformLogo = false,
                            videoAutoplay = VideoAutoplay.NEVER,
                        ),
                    PlatformTextStyle provides PlatformTheme.typography.body,
                    LocalDensity provides Density(density = 1f, fontScale = fontScale),
                ) {
                    Box(Modifier.width(360.dp)) {
                        CommonStatusComponent(
                            item = post,
                            isClickable = false,
                        )
                    }
                }
            }
        }

        val avatarLabel = "Open profile for ${user.handle.display}"
        for (scale in listOf(0.75f, 1.0f, 1.35f, 2.5f)) {
            compose.runOnIdle { fontScale = scale }
            compose.waitForIdle()
            val expected = AvatarScaleRole.Post.scaledSize(scale).value
            val avatar = compose.onNodeWithContentDescription(avatarLabel, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val headerName = compose.onNodeWithText("Reader", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals(expected, avatar.width, 0.5f, "Side avatar width at fontScale=$scale")
            assertEquals(expected, avatar.height, 0.5f, "Side avatar height at fontScale=$scale")
            if (scale < 1f) {
                assertTrue(avatar.width < AvatarScaleRole.Post.baseSize.value, "Side avatar should shrink at fontScale=$scale")
            } else {
                assertEquals(
                    AvatarScaleRole.Post.baseSize.value,
                    avatar.width,
                    0.5f,
                    "Side avatar should stay at baseSize at fontScale=$scale",
                )
            }
            assertEquals(avatar.right + 8f, headerName.left, 0.5f, "Header remains beside avatar at fontScale=$scale")
            assertTrue(headerName.top < avatar.bottom, "Must not auto-switch to full-width header at fontScale=$scale")
        }
    }

    @Test
    fun fullWidthPostStandardUserAndQuoteInlineAvatarsScaleByRole() {
        val user = createSampleUser().copy(nameInternal = "Author".toUiPlainText(), avatar = null)
        var fontScale by mutableStateOf(1f)
        var mode by mutableStateOf("post")
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance.Default,
                    PlatformTextStyle provides PlatformTheme.typography.body,
                    LocalDensity provides Density(density = 1f, fontScale = fontScale),
                ) {
                    Box(Modifier.width(360.dp)) {
                        when (mode) {
                            "post" -> CommonStatusHeaderComponent(data = user, onUserClick = {}, isPost = true)
                            "standard" -> CommonStatusHeaderComponent(data = user, onUserClick = {}, isPost = false)
                            else -> UserCompat(user = user, isPost = true)
                        }
                    }
                }
            }
        }

        val avatarLabel = "Open profile for ${user.handle.display}"
        val roles =
            listOf(
                "post" to AvatarScaleRole.Post,
                "standard" to AvatarScaleRole.Standard,
                "inline" to AvatarScaleRole.Inline,
            )
        for ((targetMode, role) in roles) {
            compose.runOnIdle { mode = targetMode }
            for (scale in listOf(0.8f, 1.0f, 1.5f, 2.5f)) {
                compose.runOnIdle { fontScale = scale }
                compose.waitForIdle()
                val expected = role.scaledSize(scale).value
                val avatar = compose.onNodeWithContentDescription(avatarLabel, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                assertEquals(expected, avatar.width, 0.5f, "$targetMode avatar width at fontScale=$scale")
                assertEquals(expected, avatar.height, 0.5f, "$targetMode avatar height at fontScale=$scale")
                if (scale < 1f) {
                    assertTrue(avatar.width < role.baseSize.value, "$targetMode avatar should shrink at fontScale=$scale")
                } else {
                    assertEquals(role.baseSize.value, avatar.width, 0.5f, "$targetMode avatar should stay at baseSize at fontScale=$scale")
                }
            }
        }
    }
}
