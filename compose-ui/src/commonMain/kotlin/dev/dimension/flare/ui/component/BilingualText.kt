package dev.dimension.flare.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import dev.dimension.flare.ui.component.status.StatusComponentDefaults

internal object BilingualTextDefaults {
    const val OriginalFontScale: Float = 0.92f
    val DividerWidth = 24.dp
    val DividerHeight = 1.dp
    val Spacing = 6.dp
    const val DividerAlpha: Float = 0.28f
}

internal fun TextStyle.asBilingualOriginal(): TextStyle =
    copy(
        fontSize = if (fontSize.isSpecified) fontSize * BilingualTextDefaults.OriginalFontScale else fontSize,
        lineHeight = if (lineHeight.isSpecified) lineHeight * BilingualTextDefaults.OriginalFontScale else lineHeight,
    )

@Composable
internal fun BilingualDivider(modifier: Modifier = Modifier) {
    val dividerColor =
        StatusComponentDefaults.secondaryColor.let { base ->
            base.copy(alpha = (base.alpha * 0.45f).coerceAtMost(BilingualTextDefaults.DividerAlpha))
        }
    Box(
        modifier =
            modifier
                .size(
                    width = BilingualTextDefaults.DividerWidth,
                    height = BilingualTextDefaults.DividerHeight,
                ).background(
                    color = dividerColor,
                    shape = RoundedCornerShape(0.5.dp),
                ),
    )
}
