package dev.dimension.flare.data.network.vvo

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VVOWebXsrfTokenTest {
    @Test
    fun sixCharShortTokenIsRejected() {
        // 6 位短值（m.weibo.cn 登录残留的 st/XSRF-TOKEN）必须判废，不能发给 weibo.com。
        assertFalse(isValidWebXsrfToken("AbC123"))
    }

    @Test
    fun nineteenCharTokenIsRejected() {
        assertFalse(isValidWebXsrfToken("a".repeat(19)))
    }

    @Test
    fun twentyCharTokenIsAccepted() {
        assertTrue(isValidWebXsrfToken("a".repeat(20)))
    }

    @Test
    fun thirtyTwoCharTokenIsAccepted() {
        assertTrue(isValidWebXsrfToken("f".repeat(32)))
    }

    @Test
    fun nullAndEmptyAreRejected() {
        assertFalse(isValidWebXsrfToken(null))
        assertFalse(isValidWebXsrfToken(""))
    }
}
