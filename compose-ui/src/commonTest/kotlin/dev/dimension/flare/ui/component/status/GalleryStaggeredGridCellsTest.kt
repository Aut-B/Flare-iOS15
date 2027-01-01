package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GalleryStaggeredGridCellsTest {
    private val density = Density(1f)
    private val spacingDp = 8

    private fun columnCount(
        cells: StaggeredGridCells,
        availableDp: Int,
        testDensity: Density = density,
    ): Int =
        with(testDensity) {
            with(cells) {
                calculateCrossAxisCellSizes(
                    availableSize = availableDp.dp.roundToPx(),
                    spacing = spacingDp.dp.roundToPx(),
                ).size
            }
        }

    @Test
    fun timelineGalleryGuaranteesAtLeastTwoColumnsAndScalesMonotonically() {
        val zeroWidthSizes =
            with(density) {
                with(TimelineGalleryGridCells) {
                    calculateCrossAxisCellSizes(availableSize = 0, spacing = 8.dp.roundToPx())
                }
            }
        assertEquals(2, zeroWidthSizes.size)
        assertTrue(zeroWidthSizes.all { it >= 0 })

        val negativeInputSizes =
            with(density) {
                with(TimelineGalleryGridCells) {
                    calculateCrossAxisCellSizes(availableSize = -10, spacing = -4)
                }
            }
        assertEquals(2, negativeInputSizes.size)
        assertTrue(negativeInputSizes.all { it >= 0 })

        assertEquals(2, columnCount(TimelineGalleryGridCells, 288))
        assertEquals(2, columnCount(TimelineGalleryGridCells, 312))
        assertEquals(2, columnCount(TimelineGalleryGridCells, 328))
        assertEquals(2, columnCount(TimelineGalleryGridCells, 380))
        assertEquals(2, columnCount(TimelineGalleryGridCells, 472))
        assertEquals(2, columnCount(TimelineGalleryGridCells, 519))
        assertEquals(3, columnCount(TimelineGalleryGridCells, 520))
        assertEquals(3, columnCount(TimelineGalleryGridCells, 568))
        assertEquals(3, columnCount(TimelineGalleryGridCells, 712))
        assertEquals(3, columnCount(TimelineGalleryGridCells, 736))
        assertEquals(4, columnCount(TimelineGalleryGridCells, 984))
        assertEquals(5, columnCount(TimelineGalleryGridCells, 1232))
    }

    @Test
    fun profileGalleryKeepsMultiColumnAcrossSplitPaneAndPhoneWidths() {
        assertEquals(2, columnCount(ProfileGalleryGridCells, 288))
        assertEquals(2, columnCount(ProfileGalleryGridCells, 328))
        assertEquals(2, columnCount(ProfileGalleryGridCells, 348))
        assertEquals(2, columnCount(ProfileGalleryGridCells, 375))
        assertEquals(3, columnCount(ProfileGalleryGridCells, 376))
        assertEquals(3, columnCount(ProfileGalleryGridCells, 380))
        assertEquals(3, columnCount(ProfileGalleryGridCells, 432))
        assertEquals(3, columnCount(ProfileGalleryGridCells, 487))
        assertEquals(3, columnCount(ProfileGalleryGridCells, 688))
        assertEquals(4, columnCount(ProfileGalleryGridCells, 984))
    }

    @Test
    fun compactGalleryRecommendationUsesAtLeastTwoColumns() {
        assertEquals(2, columnCount(CompactGalleryRecommendationGridCells, 328))
        assertEquals(2, columnCount(CompactGalleryRecommendationGridCells, 507))
        assertEquals(3, columnCount(CompactGalleryRecommendationGridCells, 508))
        assertEquals(4, columnCount(CompactGalleryRecommendationGridCells, 680))
    }

    @Test
    fun columnCountIsMonotonicAcrossDensities() {
        val presets =
            listOf(
                TimelineGalleryGridCells,
                ProfileGalleryGridCells,
                CompactGalleryRecommendationGridCells,
            )
        val densities = listOf(1f, 2f, 2.625f, 2.75f, 3f).map { Density(it) }
        for (preset in presets) {
            for (testDensity in densities) {
                var previous = 2
                for (widthDp in 0..2000) {
                    val count = columnCount(preset, widthDp, testDensity)
                    assertTrue(
                        count >= 2,
                        "Expected >= 2 columns at ${widthDp}dp (density=${testDensity.density}), got $count",
                    )
                    assertTrue(
                        count >= previous,
                        "Column count decreased from $previous to $count at ${widthDp}dp (density=${testDensity.density})",
                    )
                    previous = count
                }
            }
        }
    }

    @Test
    fun rejectsNonFiniteMinWidths() {
        assertFailsWith<IllegalArgumentException> {
            GalleryStaggeredGridCells(adaptiveCellMinWidth = Dp.Infinity)
        }
        assertFailsWith<IllegalArgumentException> {
            GalleryStaggeredGridCells(adaptiveCellMinWidth = Dp.Unspecified)
        }
        assertFailsWith<IllegalArgumentException> {
            GalleryStaggeredGridCells(threeColumnMinWidth = Dp.Infinity)
        }
    }

    @Test
    fun galleryStaggeredGridCellsImplementsStructuralEquality() {
        val first = GalleryStaggeredGridCells(minColumns = 2, threeColumnMinWidth = 520.dp, adaptiveCellMinWidth = 240.dp)
        val second = GalleryStaggeredGridCells(minColumns = 2, threeColumnMinWidth = 520.dp, adaptiveCellMinWidth = 240.dp)
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())
    }
}
