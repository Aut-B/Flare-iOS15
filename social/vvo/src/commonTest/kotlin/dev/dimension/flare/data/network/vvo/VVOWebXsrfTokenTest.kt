package dev.dimension.flare.data.network.vvo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VVOWebXsrfTokenTest {
    @Test
    fun shortTokenIsAcceptedAndSent() {
        // 2026-12-05 真机纠正：6 位短值不判废。之前按长度拦下，导致转发请求
        // 根本没出网（诊断 REQ=0），比发出去被服务端拒更糟。
        assertTrue(isValidWebXsrfToken("AbC123"))
    }

    @Test
    fun nineteenCharTokenIsAccepted() {
        assertTrue(isValidWebXsrfToken("a".repeat(19)))
    }

    @Test
    fun thirtyTwoCharTokenIsAccepted() {
        assertTrue(isValidWebXsrfToken("f".repeat(32)))
    }

    @Test
    fun nullAndBlankAreRejected() {
        assertFalse(isValidWebXsrfToken(null))
        assertFalse(isValidWebXsrfToken(""))
        assertFalse(isValidWebXsrfToken("   "))
    }

    @Test
    fun picksLongestNonBlankToken() {
        val pairs =
            listOf(
                "SUB" to "x",
                "XSRF-TOKEN" to "AbC123",
                "xsrf-token" to "0123456789abcdef0123456789abcdef",
                "XSRF-TOKEN" to "",
            )
        assertEquals("0123456789abcdef0123456789abcdef", pickWebXsrfToken(pairs))
    }

    @Test
    fun pickReturnsNullWhenAbsent() {
        assertNull(pickWebXsrfToken(listOf("SUB" to "x", "SUBP" to "y")))
    }
}