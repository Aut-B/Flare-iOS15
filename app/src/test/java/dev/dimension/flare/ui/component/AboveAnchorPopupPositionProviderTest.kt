package dev.dimension.flare.ui.component

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class AboveAnchorPopupPositionProviderTest {
    private val provider =
        AboveAnchorPopupPositionProvider(
            verticalGapPx = 16,
            windowMarginPx = 24,
        )

    @Test
    fun placesAboveAnchorAndAlignsLeftInLtr() {
        val pos =
            provider.calculatePosition(
                anchorBounds = IntRect(left = 300, top = 700, right = 396, bottom = 796),
                windowSize = IntSize(width = 1600, height = 1000),
                layoutDirection = LayoutDirection.Ltr,
                popupContentSize = IntSize(width = 720, height = 560),
            )
        assertEquals(IntOffset(x = 300, y = 700 - 560 - 16), pos)
    }

    @Test
    fun alignsRightInRtlAndClampsNearLeftAndRightEdges() {
        val posRtl =
            provider.calculatePosition(
                anchorBounds = IntRect(left = 1000, top = 700, right = 1096, bottom = 796),
                windowSize = IntSize(width = 1600, height = 1000),
                layoutDirection = LayoutDirection.Rtl,
                popupContentSize = IntSize(width = 720, height = 560),
            )
        assertEquals(IntOffset(x = 1096 - 720, y = 700 - 560 - 16), posRtl)

        val posNearLeftEdge =
            provider.calculatePosition(
                anchorBounds = IntRect(left = 4, top = 700, right = 100, bottom = 796),
                windowSize = IntSize(width = 1600, height = 1000),
                layoutDirection = LayoutDirection.Ltr,
                popupContentSize = IntSize(width = 720, height = 560),
            )
        assertEquals(IntOffset(x = 24, y = 700 - 560 - 16), posNearLeftEdge)

        val posNearRightEdge =
            provider.calculatePosition(
                anchorBounds = IntRect(left = 1200, top = 700, right = 1296, bottom = 796),
                windowSize = IntSize(width = 1600, height = 1000),
                layoutDirection = LayoutDirection.Ltr,
                popupContentSize = IntSize(width = 720, height = 560),
            )
        assertEquals(IntOffset(x = 1600 - 24 - 720, y = 700 - 560 - 16), posNearRightEdge)
    }

    @Test
    fun flipsBelowAnchorWhenNearTopOfWindow() {
        val pos =
            provider.calculatePosition(
                anchorBounds = IntRect(left = 200, top = 80, right = 296, bottom = 176),
                windowSize = IntSize(width = 1600, height = 1000),
                layoutDirection = LayoutDirection.Ltr,
                popupContentSize = IntSize(width = 720, height = 560),
            )
        assertEquals(IntOffset(x = 200, y = 176 + 16), pos)
    }

    @Test
    fun relaxesMarginWhenWindowIsTightOrSmallerThanPopup() {
        val posExactFit =
            provider.calculatePosition(
                anchorBounds = IntRect(left = 100, top = 300, right = 148, bottom = 348),
                windowSize = IntSize(width = 720, height = 560),
                layoutDirection = LayoutDirection.Ltr,
                popupContentSize = IntSize(width = 720, height = 560),
            )
        assertEquals(IntOffset(x = 0, y = 0), posExactFit)

        val posTinyWindow =
            provider.calculatePosition(
                anchorBounds = IntRect(left = 100, top = 200, right = 148, bottom = 248),
                windowSize = IntSize(width = 400, height = 400),
                layoutDirection = LayoutDirection.Ltr,
                popupContentSize = IntSize(width = 600, height = 500),
            )
        assertEquals(IntOffset(x = 0, y = 0), posTinyWindow)
    }
}
