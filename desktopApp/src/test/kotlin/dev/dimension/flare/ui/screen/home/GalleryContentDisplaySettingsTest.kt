package dev.dimension.flare.ui.screen.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.dimension.flare.data.model.GalleryContentDisplay
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.appearance.AppearanceKeys
import dev.dimension.flare.data.model.appearance.AppearancePatch
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.data.model.tab.TimelineFilterConfig
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.theme.FlareTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class GalleryContentDisplaySettingsTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var previousLocale: Locale

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
    }

    @After
    fun tearDown() {
        Locale.setDefault(previousLocale)
    }

    @Test
    fun galleryContentDisplayIsVisibleOnlyInGalleryModeAndListsAutoShowHideInOrder() {
        val state =
            showEditor(
                initialMode = TimelineDisplayMode.Plain,
                initialPatch = AppearancePatch.EMPTY.set(AppearanceKeys.TimelineDisplayMode, TimelineDisplayMode.Plain),
            )

        compose.onNodeWithText("Gallery text content").assertDoesNotExist()

        compose.runOnIdle { state.displayMode = TimelineDisplayMode.Card }
        compose.onNodeWithText("Gallery text content").assertDoesNotExist()

        compose.runOnIdle { state.displayMode = TimelineDisplayMode.Gallery }
        compose.onNodeWithText("Gallery text content").performScrollTo().assertIsDisplayed()

        compose
            .onNodeWithText("Auto")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        val autoBounds =
            compose
                .onNode(hasText("Auto") and hasAnyAncestor(isPopup()))
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val showBounds =
            compose
                .onNode(hasText("Show") and hasAnyAncestor(isPopup()))
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val hideBounds =
            compose
                .onNode(hasText("Hide") and hasAnyAncestor(isPopup()))
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot

        assertTrue(
            "Expected menu order Auto < Show < Hide, got top positions: auto=${autoBounds.top}, show=${showBounds.top}, hide=${hideBounds.top}",
            autoBounds.top < showBounds.top && showBounds.top < hideBounds.top,
        )
    }

    @Test
    fun layoutOverridesToggleSetsAndClearsGalleryContentDisplay() {
        val state =
            showEditor(
                initialMode = TimelineDisplayMode.Gallery,
                initialDisplay = GalleryContentDisplay.Show,
                initialPatch = AppearancePatch.EMPTY,
            )

        val layoutOverrideSwitch =
            hasAnyAncestor(hasText("Layout")) and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

        compose
            .onAllNodes(layoutOverrideSwitch)
            .onFirst()
            .performScrollTo()
            .performClick()

        compose.runOnIdle {
            assertTrue(
                "Expected enabling Layout overrides to set AppearanceKeys.GalleryContentDisplay",
                state.patch.contains(AppearanceKeys.GalleryContentDisplay),
            )
            assertEquals(
                GalleryContentDisplay.Show,
                state.patch[AppearanceKeys.GalleryContentDisplay],
            )
        }

        compose
            .onAllNodes(layoutOverrideSwitch)
            .onFirst()
            .performScrollTo()
            .performClick()

        compose.runOnIdle {
            assertFalse(
                "Expected disabling Layout overrides to clear AppearanceKeys.GalleryContentDisplay",
                state.patch.contains(AppearanceKeys.GalleryContentDisplay),
            )
        }
    }

    private fun showEditor(
        initialMode: TimelineDisplayMode,
        initialDisplay: GalleryContentDisplay = GalleryContentDisplay.Auto,
        initialPatch: AppearancePatch,
    ): EditorState {
        val state = EditorState(initialMode, initialDisplay, initialPatch)
        compose.setContent {
            FlareTheme(isDarkTheme = false) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    TimelinePresentationEditor(
                        text = rememberTextFieldState("Home"),
                        icon = IconType.Material(UiIcon.Home),
                        availableIcons = emptyList(),
                        showIconPicker = false,
                        onShowIconPickerChange = {},
                        withAvatar = false,
                        canUseAvatar = false,
                        onWithAvatarChange = {},
                        enabled = true,
                        onEnabledChange = {},
                        filterConfig = TimelineFilterConfig(),
                        onFilterConfigChange = {},
                        timelineAppearance =
                            TimelineAppearance(
                                timelineDisplayMode = state.displayMode,
                                galleryContentDisplay = state.galleryContentDisplay,
                            ),
                        appearancePatch = state.patch,
                        onAppearancePatchChange = { state.patch = it },
                        onIconChange = {},
                        showEnabled = false,
                    )
                }
            }
        }
        compose.waitForIdle()
        return state
    }

    private class EditorState(
        initialMode: TimelineDisplayMode,
        initialDisplay: GalleryContentDisplay,
        initialPatch: AppearancePatch,
    ) {
        var displayMode by mutableStateOf(initialMode)
        var galleryContentDisplay by mutableStateOf(initialDisplay)
        var patch by mutableStateOf(initialPatch)
    }
}
