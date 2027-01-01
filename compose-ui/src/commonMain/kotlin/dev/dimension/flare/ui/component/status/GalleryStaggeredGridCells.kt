package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
internal data class GalleryStaggeredGridCells(
    val minColumns: Int = 2,
    val threeColumnMinWidth: Dp? = null,
    val adaptiveCellMinWidth: Dp = 240.dp,
) : StaggeredGridCells {
    init {
        require(minColumns >= 1) { "minColumns must be >= 1" }
        require(adaptiveCellMinWidth.value.isFinite() && adaptiveCellMinWidth > 0.dp) {
            "adaptiveCellMinWidth must be finite and > 0.dp"
        }
        require(
            threeColumnMinWidth == null ||
                (threeColumnMinWidth.value.isFinite() && threeColumnMinWidth > 0.dp),
        ) {
            "threeColumnMinWidth must be finite and > 0.dp"
        }
    }

    override fun Density.calculateCrossAxisCellSizes(
        availableSize: Int,
        spacing: Int,
    ): IntArray {
        val safeAvailable = availableSize.coerceAtLeast(0)
        val safeSpacing = spacing.coerceAtLeast(0)
        val count = calculateColumnCount(availableSize = safeAvailable, spacing = safeSpacing)
        return with(StaggeredGridCells.Fixed(count)) {
            calculateCrossAxisCellSizes(safeAvailable, safeSpacing)
        }
    }

    private fun Density.calculateColumnCount(
        availableSize: Int,
        spacing: Int,
    ): Int {
        val adaptiveCellPx = adaptiveCellMinWidth.roundToPx().coerceAtLeast(1)
        val adaptiveColumns = ((availableSize.toLong() + spacing) / (adaptiveCellPx.toLong() + spacing)).toInt()
        val progressiveMin =
            if (threeColumnMinWidth != null && availableSize >= threeColumnMinWidth.roundToPx()) {
                3
            } else {
                minColumns
            }
        return maxOf(adaptiveColumns, progressiveMin, minColumns)
    }
}

internal val TimelineGalleryGridCells: StaggeredGridCells =
    GalleryStaggeredGridCells(
        minColumns = 2,
        threeColumnMinWidth = 520.dp,
        adaptiveCellMinWidth = 240.dp,
    )

public val ProfileGalleryGridCells: StaggeredGridCells =
    GalleryStaggeredGridCells(
        minColumns = 2,
        threeColumnMinWidth = 376.dp,
        adaptiveCellMinWidth = 240.dp,
    )

public val CompactGalleryRecommendationGridCells: StaggeredGridCells =
    GalleryStaggeredGridCells(
        minColumns = 2,
        threeColumnMinWidth = null,
        adaptiveCellMinWidth = 164.dp,
    )
