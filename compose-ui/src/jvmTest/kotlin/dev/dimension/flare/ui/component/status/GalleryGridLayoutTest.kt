package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import io.github.composefluent.FluentTheme
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.test.assertEquals

class GalleryGridLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    private fun laneCount(tileCount: Int = 6): Int =
        (0 until tileCount)
            .map { index ->
                compose
                    .onNodeWithTag("tile-$index", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .boundsInRoot
                    .left
                    .roundToInt()
            }.distinct()
            .size

    private fun LazyStaggeredGridScope.testTiles(count: Int = 6) {
        items(count) { index ->
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .testTag("tile-$index"),
            )
        }
    }

    @Test
    fun timelineGalleryUsesMultiColumnAcrossPhoneFoldableAndTabletWidths() {
        var width by mutableStateOf(340.dp)
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(timelineDisplayMode = TimelineDisplayMode.Gallery),
                    LocalDensity provides Density(1f),
                ) {
                    LazyStatusVerticalStaggeredGrid(
                        modifier = Modifier.width(width).height(400.dp),
                        allowGalleryMode = true,
                    ) {
                        testTiles()
                    }
                }
            }
        }

        val expectedByWidth =
            listOf(
                340.dp to 2,
                360.dp to 2,
                412.dp to 2,
                552.dp to 3,
                600.dp to 3,
                744.dp to 3,
                1016.dp to 4,
            )
        for ((targetWidth, expectedLanes) in expectedByWidth) {
            compose.runOnIdle { width = targetWidth }
            compose.waitForIdle()
            assertEquals(expectedLanes, laneCount(), "Expected $expectedLanes lanes at $targetWidth")
        }
    }

    @Test
    fun profileMediaGridStaysMultiColumnInSplitPaneWidths() {
        var width by mutableStateOf(380.dp)
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f),
                ) {
                    LazyVerticalStaggeredGrid(
                        modifier = Modifier.width(width).height(400.dp),
                        columns = ProfileGalleryGridCells,
                        verticalItemSpacing = 8.dp,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 8.dp, horizontal = 16.dp),
                    ) {
                        testTiles()
                    }
                }
            }
        }

        val expectedByWidth =
            listOf(
                380.dp to 2,
                412.dp to 3,
                440.dp to 3,
                1016.dp to 4,
            )
        for ((targetWidth, expectedLanes) in expectedByWidth) {
            compose.runOnIdle { width = targetWidth }
            compose.waitForIdle()
            assertEquals(expectedLanes, laneCount(), "Expected $expectedLanes lanes at $targetWidth")
        }
    }

    @Test
    fun compactGalleryRecommendationGridUsesAtLeastTwoColumns() {
        var width by mutableStateOf(360.dp)
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalDensity provides Density(1f),
                ) {
                    LazyVerticalStaggeredGrid(
                        modifier = Modifier.width(width).height(400.dp),
                        columns = CompactGalleryRecommendationGridCells,
                        verticalItemSpacing = 2.dp,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        testTiles()
                    }
                }
            }
        }

        compose.waitForIdle()
        assertEquals(2, laneCount(), "Expected 2 lanes at 360.dp")

        compose.runOnIdle { width = 540.dp }
        compose.waitForIdle()
        assertEquals(3, laneCount(), "Expected 3 lanes at 540.dp")
    }
}
