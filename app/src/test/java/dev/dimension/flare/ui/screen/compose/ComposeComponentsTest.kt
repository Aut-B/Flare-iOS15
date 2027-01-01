package dev.dimension.flare.ui.screen.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComposeComponentsTest {
    @Test
    fun composeCharacterProgressClampsAndHandlesNullOrNonPositiveMaxLength() {
        assertNull(composeCharacterProgress(remaining = 100, maxLength = null))
        assertNull(composeCharacterProgress(remaining = 100, maxLength = 0))
        assertNull(composeCharacterProgress(remaining = 100, maxLength = -10))
        assertEquals(0f, composeCharacterProgress(remaining = 500, maxLength = 500)!!, 0.0001f)
        assertEquals(0.5f, composeCharacterProgress(remaining = 250, maxLength = 500)!!, 0.0001f)
        assertEquals(1f, composeCharacterProgress(remaining = 0, maxLength = 500)!!, 0.0001f)
        assertEquals(1f, composeCharacterProgress(remaining = -25, maxLength = 500)!!, 0.0001f)
        assertEquals(0f, composeCharacterProgress(remaining = 520, maxLength = 500)!!, 0.0001f)
    }
}
