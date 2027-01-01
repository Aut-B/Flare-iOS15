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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.TimelineMediaLayout
import dev.dimension.flare.data.model.appearance.AppearanceKeys
import dev.dimension.flare.data.model.appearance.AppearancePatch
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.data.model.tab.TimelineFilterConfig
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.theme.FlareTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.Locale

class MediaLayoutSettingsTest {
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
    fun autoIsDisplayedAndMenuListsAutoGridCarouselInOrder() {
        showEditor(initialLayout = TimelineMediaLayout.Auto)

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
        val gridBounds =
            compose
                .onNode(hasText("Grid") and hasAnyAncestor(isPopup()))
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
        val carouselBounds =
            compose
                .onNode(hasText("Carousel") and hasAnyAncestor(isPopup()))
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot

        assertTrue(
            "Expected menu order Auto < Grid < Carousel, got top positions: auto=${autoBounds.top}, grid=${gridBounds.top}, carousel=${carouselBounds.top}",
            autoBounds.top < gridBounds.top && gridBounds.top < carouselBounds.top,
        )
    }

    @Test
    fun limitMediaGridToNineIsVisibleForAutoAndGridAndHiddenForCarousel() {
        val state = showEditor(initialLayout = TimelineMediaLayout.Auto)

        compose.onNodeWithText("Limit media grids to 9 items").performScrollTo().assertIsDisplayed()

        compose.runOnIdle { state.layout = TimelineMediaLayout.Grid }
        compose.onNodeWithText("Limit media grids to 9 items").performScrollTo().assertIsDisplayed()

        compose.runOnIdle { state.layout = TimelineMediaLayout.Carousel }
        compose.onNodeWithText("Limit media grids to 9 items").assertDoesNotExist()
    }

    private fun showEditor(initialLayout: TimelineMediaLayout): EditorState {
        val state = EditorState(initialLayout)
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
                                showMedia = true,
                                mediaLayout = state.layout,
                            ),
                        appearancePatch = AppearancePatch.EMPTY.set(AppearanceKeys.MediaLayout, state.layout),
                        onAppearancePatchChange = {},
                        onIconChange = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        return state
    }

    private class EditorState(
        initialLayout: TimelineMediaLayout,
    ) {
        var layout by mutableStateOf(initialLayout)
    }
}
