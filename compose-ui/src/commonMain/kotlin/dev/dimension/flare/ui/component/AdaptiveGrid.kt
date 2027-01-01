package dev.dimension.flare.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastForEachIndexed
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.model.TimelineSingleMediaLayout
import dev.dimension.flare.ui.theme.PlatformTheme
import kotlin.math.roundToInt

private const val ADAPTIVE_GRID_MAX_ITEMS = 9
private const val ADAPTIVE_GRID_OVERFLOW_DISPLAY_LIMIT = 100

@Composable
internal fun AdaptiveGrid(
    itemCount: Int,
    itemContent: @Composable (Int) -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = 4.dp,
    expandedSize: Boolean = true,
    singleMediaAspectRatio: Float = 1f,
    singleMediaMaxHeight: Dp? = null,
    maxItems: Int = ADAPTIVE_GRID_MAX_ITEMS,
    overflowContent: @Composable (Int) -> Unit = { AdaptiveGridOverflow(it, Modifier.fillMaxSize()) },
) {
    val visibleCount = minOf(itemCount, maxItems)
    val overflowCount = itemCount - visibleCount
    // Compose the count and indexed items together to avoid stale indices when the list shrinks.
    Layout(
        contents =
            listOf(
                { repeat(visibleCount) { itemContent(it) } },
                { if (visibleCount > 0 && overflowCount > 0) overflowContent(overflowCount) },
            ),
        modifier = modifier,
        measurePolicy = { (visibleMeasurables, overflowMeasurables), constraints ->
            var overflowX = 0
            var overflowY = 0
            var overflowWidth = 0
            var overflowHeight = 0

            if (visibleMeasurables.isEmpty()) {
                return@Layout layout(0, 0) {}
            }

            if (visibleMeasurables.size == 1) {
                val placeable =
                    if (expandedSize && singleMediaMaxHeight != null) {
                        val ratio = TimelineSingleMediaLayout.aspectRatio(singleMediaAspectRatio, cropTallMedia = false)
                        val heightLimit = minOf(singleMediaMaxHeight.roundToPx(), constraints.maxHeight)
                        val width =
                            TimelineSingleMediaLayout
                                .width(
                                    availableWidth = constraints.maxWidth.toFloat(),
                                    aspectRatio = ratio,
                                    maximumHeight = heightLimit.toFloat(),
                                ).roundToInt()
                        visibleMeasurables[0].measure(
                            Constraints.fixed(width, minOf((width / ratio).roundToInt(), heightLimit)),
                        )
                    } else if (expandedSize) {
                        visibleMeasurables[0].measure(
                            Constraints(
                                maxWidth = constraints.maxWidth,
                                maxHeight = constraints.maxWidth * 21 / 9,
                            ),
                        )
                    } else {
                        visibleMeasurables[0].measure(
                            Constraints(
                                maxWidth = constraints.maxWidth,
                                maxHeight = constraints.maxWidth * 9 / 16,
                            ),
                        )
                    }
                overflowWidth = placeable.width
                overflowHeight = placeable.height
                val overflowPlaceables =
                    if (overflowCount > 0) {
                        overflowMeasurables.map {
                            it.measure(Constraints.fixed(overflowWidth, overflowHeight))
                        }
                    } else {
                        emptyList()
                    }
                return@Layout layout(placeable.width, placeable.height) {
                    placeable.placeRelative(0, 0)
                    overflowPlaceables.fastForEach {
                        it.placeRelative(overflowX, overflowY)
                    }
                }
            }

            if (visibleMeasurables.size in 2..4) {
                val width = constraints.maxWidth
                val height = (width * 9) / 16
                val containerHeight =
                    if (expandedSize) {
                        height.coerceIn(constraints.minHeight, constraints.maxHeight)
                    } else {
                        height
                    }
                val gapPx = spacing.roundToPx().coerceIn(0, minOf(width, containerHeight))
                val leadingWidth = (width - gapPx) / 2
                val trailingWidth = width - gapPx - leadingWidth
                val topHeight = (containerHeight - gapPx) / 2
                val bottomHeight = containerHeight - gapPx - topHeight

                val placeables =
                    visibleMeasurables.mapIndexed { index, measurable ->
                        val isLeadingColumn = if (visibleMeasurables.size == 3) index == 0 else index % 2 == 0
                        val cellHeight =
                            when (visibleMeasurables.size) {
                                2 -> {
                                    containerHeight
                                }

                                3 -> {
                                    when (index) {
                                        0 -> containerHeight
                                        1 -> topHeight
                                        else -> bottomHeight
                                    }
                                }

                                else -> {
                                    if (index < 2) topHeight else bottomHeight
                                }
                            }
                        measurable.measure(
                            Constraints(
                                maxWidth = if (isLeadingColumn) leadingWidth else trailingWidth,
                                maxHeight = cellHeight,
                            ),
                        )
                    }

                when (visibleMeasurables.size) {
                    2 -> {
                        overflowX = placeables[0].width + gapPx
                        overflowWidth = placeables[1].width
                        overflowHeight = placeables[1].height
                    }

                    3 -> {
                        overflowX = placeables[0].width + gapPx
                        overflowY = placeables[1].height + gapPx
                        overflowWidth = placeables[2].width
                        overflowHeight = placeables[2].height
                    }

                    4 -> {
                        overflowX = placeables[0].width + gapPx
                        overflowY = placeables[0].height + gapPx
                        overflowWidth = placeables[3].width
                        overflowHeight = placeables[3].height
                    }
                }
                val overflowPlaceables =
                    if (overflowCount > 0) {
                        overflowMeasurables.map {
                            it.measure(Constraints.fixed(overflowWidth, overflowHeight))
                        }
                    } else {
                        emptyList()
                    }

                return@Layout layout(width, containerHeight) {
                    when (visibleMeasurables.size) {
                        2 -> {
                            placeables[0].placeRelative(0, 0)
                            placeables[1].placeRelative(placeables[0].width + gapPx, 0)
                        }

                        3 -> {
                            placeables[0].placeRelative(0, 0)
                            val xRight = placeables[0].width + gapPx
                            placeables[1].placeRelative(xRight, 0)
                            placeables[2].placeRelative(
                                xRight,
                                placeables[1].height + gapPx,
                            )
                        }

                        4 -> {
                            val cellW = placeables[0].width
                            val cellH = placeables[0].height
                            placeables.fastForEachIndexed { index, p ->
                                val col = index % 2
                                val row = index / 2
                                p.placeRelative(
                                    x = col * (cellW + gapPx),
                                    y = row * (cellH + gapPx),
                                )
                            }
                        }
                    }
                    overflowPlaceables.fastForEach {
                        it.placeRelative(overflowX, overflowY)
                    }
                }
            }

            val columns = 3
            val width = constraints.maxWidth
            val gapPx = spacing.roundToPx().coerceIn(0, width / (columns - 1))
            val itemSize = (width - gapPx * (columns - 1)) / columns
            val rows = (visibleMeasurables.size + columns - 1) / columns

            val lastRowCount = visibleMeasurables.size - (rows - 1) * columns
            val lastRowCellWidth = (width - gapPx * (lastRowCount - 1)) / lastRowCount

            fun cellWidthForRow(row: Int): Int = if (row == rows - 1) lastRowCellWidth else itemSize

            val placeables =
                visibleMeasurables.mapIndexed { index, measurable ->
                    val column = index % columns
                    val cellWidth = cellWidthForRow(index / columns)
                    val childWidth =
                        if (column == columns - 1 || index == visibleMeasurables.lastIndex) {
                            width - column * (cellWidth + gapPx)
                        } else {
                            cellWidth
                        }

                    measurable.measure(
                        Constraints(
                            maxWidth = childWidth,
                            maxHeight = itemSize,
                        ),
                    )
                }

            val totalHeight = rows * itemSize + gapPx * (rows - 1)
            overflowX = (lastRowCount - 1) * (lastRowCellWidth + gapPx)
            overflowY = (rows - 1) * (itemSize + gapPx)
            overflowWidth = placeables.last().width
            overflowHeight = placeables.last().height
            val overflowPlaceables =
                if (overflowCount > 0) {
                    overflowMeasurables.map {
                        it.measure(Constraints.fixed(overflowWidth, overflowHeight))
                    }
                } else {
                    emptyList()
                }

            layout(width, totalHeight) {
                placeables.fastForEachIndexed { index, p ->
                    val row = index / columns
                    val col = index % columns

                    p.placeRelative(
                        x = col * (cellWidthForRow(row) + gapPx),
                        y = row * (itemSize + gapPx),
                    )
                }
                overflowPlaceables.fastForEach {
                    it.placeRelative(overflowX, overflowY)
                }
            }
        },
    )
}

@Composable
internal fun AdaptiveGridOverflow(
    count: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        PlatformText(
            text = count.displayText,
            color = Color.White,
            style = PlatformTheme.typography.headline,
        )
    }
}

private val Int.displayText: String
    get() =
        if (this >= ADAPTIVE_GRID_OVERFLOW_DISPLAY_LIMIT) {
            "99+"
        } else {
            "+$this"
        }
