package dev.dimension.flare.ui.screen.profile

import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.dimension.flare.ui.component.adaptive.PrimaryWidthStrategy
import dev.dimension.flare.ui.component.adaptive.SplitPaneMode
import dev.dimension.flare.ui.component.adaptive.calculateSplitPaneMode
import dev.dimension.flare.ui.component.status.ProfileGalleryGridCells
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileMediaGalleryLayoutTest {
    @Test
    fun splitPaneProfileMediaGridNeverCollapsesToSingleColumn() {
        val density = Density(1f)
        val railWidthDp = 96.dp
        val horizontalPaddingDp = 32.dp
        val spacingPx = with(density) { 8.dp.roundToPx() }
        val columnsByWindowWidth = mutableMapOf<Int, Int>()
        val legacyColumnsByWindowWidth = mutableMapOf<Int, Int>()

        for (windowWidthDp in 840..1440) {
            val sideWidth = if (windowWidthDp >= 1024) 432.dp else 332.dp
            val containerWidth = windowWidthDp.dp - railWidthDp
            val containerWidthPx = with(density) { containerWidth.toPx() }
            val mode =
                calculateSplitPaneMode(
                    containerBoundsInWindow = Rect(0f, 0f, containerWidthPx, 900f),
                    density = density,
                    isBigScreen = true,
                    hinge = null,
                    primaryWidthStrategy = PrimaryWidthStrategy.Fixed(sideWidth + horizontalPaddingDp),
                )
            val secondaryPaneWidth =
                when (mode) {
                    is SplitPaneMode.HorizontalSplit -> containerWidth - mode.primaryWidth - mode.gapWidth
                    SplitPaneMode.Compact, is SplitPaneMode.VerticalSplit -> containerWidth
                }
            val availableWidthPx = with(density) { (secondaryPaneWidth - horizontalPaddingDp).roundToPx() }
            val columns =
                with(density) {
                    with(ProfileGalleryGridCells) {
                        calculateCrossAxisCellSizes(availableWidthPx, spacingPx).size
                    }
                }
            val legacyColumns =
                with(density) {
                    with(StaggeredGridCells.Adaptive(240.dp)) {
                        calculateCrossAxisCellSizes(availableWidthPx, spacingPx).size
                    }
                }
            columnsByWindowWidth[windowWidthDp] = columns
            legacyColumnsByWindowWidth[windowWidthDp] = legacyColumns
            assertTrue(
                "Expected >= 2 columns at windowWidth=${windowWidthDp}dp (secondary=$secondaryPaneWidth), got $columns",
                columns >= 2,
            )
        }

        // Regression guard against the old Adaptive(240.dp) single-column collapse
        for (windowWidthDp in listOf(840, 979, 1024, 1079)) {
            assertEquals(1, legacyColumnsByWindowWidth[windowWidthDp])
        }
        assertEquals(2, columnsByWindowWidth[840])
        for (windowWidthDp in listOf(900, 979, 1024, 1079, 1280)) {
            assertEquals(3, columnsByWindowWidth[windowWidthDp])
        }
    }
}
