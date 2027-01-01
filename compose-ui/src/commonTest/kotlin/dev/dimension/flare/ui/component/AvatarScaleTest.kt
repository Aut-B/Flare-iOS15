package dev.dimension.flare.ui.component

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AvatarScaleTest {
    @Test
    fun defaultScaleMatchesBaseSizes() {
        for (role in AvatarScaleRole.entries) {
            assertEquals(role.baseSize, role.scaledSize(1f), "Base size mismatch for $role")
        }
    }

    @Test
    fun invalidFontScalesFallbackToBaseSize() {
        for (role in AvatarScaleRole.entries) {
            for (invalid in listOf(0f, -0.5f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
                assertEquals(role.baseSize, role.scaledSize(invalid), "$role for $invalid")
            }
        }
    }

    @Test
    fun scalingIsMonotonicAndClampedToRoleBounds() {
        val scales = listOf(0.5f, 0.75f, 0.85f, 1.0f, 1.15f, 1.25f, 1.35f, 1.5f, 1.75f, 2.0f, 3.0f)
        for (role in AvatarScaleRole.entries) {
            assertEquals(role.baseSize, role.maxSize, "$role maxSize should match baseSize")
            var previous = 0.dp
            for (scale in scales) {
                val scaled = role.scaledSize(scale)
                assertTrue(scaled >= role.minSize, "$role at $scale was $scaled < ${role.minSize}")
                assertTrue(scaled <= role.maxSize, "$role at $scale was $scaled > ${role.maxSize}")
                assertTrue(scaled >= previous, "$role decreased at $scale: $scaled < $previous")
                if (scale >= 1.0f) {
                    assertEquals(role.baseSize, scaled, "$role should stay at baseSize for scale=$scale")
                }
                previous = scaled
            }
            assertEquals(role.minSize, role.scaledSize(0.5f), "$role should hit minSize at 0.5x")
            assertEquals(role.baseSize, role.scaledSize(3.0f), "$role should stay at baseSize at 3.0x")
        }
    }

    @Test
    fun spotCheckValuesMatchCrossPlatformFormula() {
        assertEquals(40.dp, AvatarScaleRole.Post.scaledSize(0.5f))
        assertEquals(43.dp, AvatarScaleRole.Post.scaledSize(0.75f))
        assertEquals(48.dp, AvatarScaleRole.Post.scaledSize(1.0f))
        assertEquals(48.dp, AvatarScaleRole.Post.scaledSize(1.25f))
        assertEquals(48.dp, AvatarScaleRole.Post.scaledSize(1.5f))
        assertEquals(48.dp, AvatarScaleRole.Post.scaledSize(2.0f))

        assertEquals(36.dp, AvatarScaleRole.Standard.scaledSize(0.5f))
        assertEquals(39.dp, AvatarScaleRole.Standard.scaledSize(0.75f))
        assertEquals(44.dp, AvatarScaleRole.Standard.scaledSize(1.0f))
        assertEquals(44.dp, AvatarScaleRole.Standard.scaledSize(2.0f))

        assertEquals(20.dp, AvatarScaleRole.InlineMedium.scaledSize(0.5f))
        assertEquals(20.dp, AvatarScaleRole.InlineMedium.scaledSize(0.75f))
        assertEquals(24.dp, AvatarScaleRole.InlineMedium.scaledSize(1.0f))
        assertEquals(24.dp, AvatarScaleRole.InlineMedium.scaledSize(2.0f))

        assertEquals(16.dp, AvatarScaleRole.Inline.scaledSize(0.5f))
        assertEquals(17.dp, AvatarScaleRole.Inline.scaledSize(0.75f))
        assertEquals(20.dp, AvatarScaleRole.Inline.scaledSize(1.0f))
        assertEquals(20.dp, AvatarScaleRole.Inline.scaledSize(2.0f))
    }
}
