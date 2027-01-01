package dev.dimension.flare.ui.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

internal object TranslationBarIcons {
    private val StrokeBrush = SolidColor(Color.Black)

    val Translate: ImageVector by lazy {
        ImageVector
            .Builder(
                name = "TranslationBarIcons.Translate",
                defaultWidth = 16.dp,
                defaultHeight = 16.dp,
                viewportWidth = 16f,
                viewportHeight = 16f,
            ).apply {
                path(
                    stroke = StrokeBrush,
                    strokeLineWidth = 1.45f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                ) {
                    moveTo(2f, 3.5f)
                    horizontalLineToRelative(7f)
                    moveTo(5.5f, 2f)
                    verticalLineToRelative(1.5f)
                    moveTo(7.5f, 3.5f)
                    curveToRelative(-0.5f, 2.4f, -2f, 4.6f, -4.5f, 6f)
                    moveTo(3.5f, 5.5f)
                    curveToRelative(0.8f, 1.5f, 2f, 2.9f, 3.5f, 3.8f)
                    moveTo(8.5f, 14f)
                    lineToRelative(2.75f, -7f)
                    lineToRelative(2.75f, 7f)
                    moveTo(9.4f, 11.75f)
                    horizontalLineToRelative(3.7f)
                }
            }.build()
    }

    val Warning: ImageVector by lazy {
        ImageVector
            .Builder(
                name = "TranslationBarIcons.Warning",
                defaultWidth = 16.dp,
                defaultHeight = 16.dp,
                viewportWidth = 16f,
                viewportHeight = 16f,
            ).apply {
                path(
                    stroke = StrokeBrush,
                    strokeLineWidth = 1.45f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                ) {
                    moveTo(7.14f, 2.5f)
                    arcToRelative(
                        a = 1f,
                        b = 1f,
                        theta = 0f,
                        isMoreThanHalf = false,
                        isPositiveArc = true,
                        dx1 = 1.72f,
                        dy1 = 0f,
                    )
                    lineToRelative(5.4f, 9.25f)
                    arcToRelative(
                        a = 1f,
                        b = 1f,
                        theta = 0f,
                        isMoreThanHalf = false,
                        isPositiveArc = true,
                        dx1 = -0.86f,
                        dy1 = 1.5f,
                    )
                    horizontalLineTo(2.6f)
                    arcToRelative(
                        a = 1f,
                        b = 1f,
                        theta = 0f,
                        isMoreThanHalf = false,
                        isPositiveArc = true,
                        dx1 = -0.86f,
                        dy1 = -1.5f,
                    )
                    close()
                    moveTo(8f, 6f)
                    verticalLineToRelative(3f)
                }
                path(fill = StrokeBrush) {
                    moveTo(8.7f, 11.2f)
                    arcToRelative(
                        a = 0.7f,
                        b = 0.7f,
                        theta = 0f,
                        isMoreThanHalf = false,
                        isPositiveArc = true,
                        dx1 = -1.4f,
                        dy1 = 0f,
                    )
                    arcToRelative(
                        a = 0.7f,
                        b = 0.7f,
                        theta = 0f,
                        isMoreThanHalf = false,
                        isPositiveArc = true,
                        dx1 = 1.4f,
                        dy1 = 0f,
                    )
                    close()
                }
            }.build()
    }
}
