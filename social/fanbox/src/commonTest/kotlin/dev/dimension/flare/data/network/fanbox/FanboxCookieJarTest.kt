package dev.dimension.flare.data.network.fanbox

import dev.dimension.flare.data.platform.FANBOX_HOST
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.data.platform.FanboxStoredCookie
import dev.dimension.flare.ui.presenter.login.LoginCookieAttributes
import dev.dimension.flare.ui.presenter.login.LoginCookieSnapshot
import dev.dimension.flare.ui.presenter.login.LoginCookieValue
import io.ktor.http.Url
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FanboxCookieJarTest {
    @Test
    fun legacySessionIdCredentialSendsCookieAcrossFanboxSubdomains() {
        val credential = FanboxCredential(sessionId = "legacy-sess", userId = "1")
        val jar = FanboxCookieJar.fromCredential(credential)

        assertEquals("FANBOXSESSID=legacy-sess", jar.cookieHeaderFor(Url("https://api.fanbox.cc/post.info"), 1_000L))
        assertEquals("FANBOXSESSID=legacy-sess", jar.cookieHeaderFor(Url("https://www.fanbox.cc/"), 1_000L))
        assertEquals("FANBOXSESSID=legacy-sess", jar.cookieHeaderFor(Url("https://downloads.fanbox.cc/file.png"), 1_000L))
        assertNull(jar.cookieHeaderFor(Url("https://pixiv.pximg.net/image.png"), 1_000L))
    }

    @Test
    fun setCookieHandlesUpdatesDuplicatesPartitionedAndExpiry() {
        val now = 1_700_000_000_000L
        val jar =
            FanboxCookieJar.fromCredential(
                FanboxCredential(sessionId = "old-sess", userId = "1"),
            )

        val changed =
            jar.applySetCookies(
                requestUrl = Url("https://api.fanbox.cc/pop.registerKey"),
                setCookieHeaders =
                    listOf(
                        "FANBOXSESSID=new-sess; expires=Wed, 09 Dec 2099 12:00:01 GMT; Max-Age=3600; path=/; domain=.fanbox.cc; secure; HttpOnly",
                        "FANBOXSESSID=new-sess; Max-Age=3600; path=/; domain=.fanbox.cc; secure; HttpOnly",
                        "__cf_bm=bm-token; HttpOnly; SameSite=None; Partitioned; Secure; Path=/; Domain=fanbox.cc",
                        "evil=1; Domain=evil.example; Path=/",
                    ),
                nowEpochMillis = now,
            )

        assertTrue(changed)
        assertEquals("new-sess", jar.sessionIdFor(now))
        val apiCookies = jar.cookieMapFor(Url("https://api.fanbox.cc/post.info"), now)
        assertEquals("new-sess", apiCookies["FANBOXSESSID"])
        assertEquals("bm-token", apiCookies["__cf_bm"])
        assertNull(apiCookies["evil"])

        // Max-Age=0 deletes cookie
        val deleted =
            jar.applySetCookies(
                requestUrl = Url("https://api.fanbox.cc/"),
                setCookieHeaders = listOf("__cf_bm=; Max-Age=0; Path=/; Domain=fanbox.cc"),
                nowEpochMillis = now,
            )
        assertTrue(deleted)
        assertNull(jar.cookieMapFor(Url("https://api.fanbox.cc/post.info"), now)["__cf_bm"])
    }

    @Test
    fun domainPathSecureAndExpiryAreEnforcedOnMatch() {
        val now = 10_000L
        val jar =
            FanboxCookieJar(
                listOf(
                    FanboxStoredCookie(
                        name = "host_only",
                        value = "v1",
                        domain = "www.fanbox.cc",
                        hostOnly = true,
                        path = "/posts",
                        expiresAtEpochMillis = now + 5_000L,
                        secure = true,
                    ),
                    FanboxStoredCookie(
                        name = "expired",
                        value = "gone",
                        domain = FANBOX_HOST,
                        hostOnly = false,
                        path = "/",
                        expiresAtEpochMillis = now - 1L,
                        secure = true,
                    ),
                ),
            )

        assertEquals(mapOf("host_only" to "v1"), jar.cookieMapFor(Url("https://www.fanbox.cc/posts/123"), now))
        assertTrue(jar.cookieMapFor(Url("https://www.fanbox.cc/other"), now).isEmpty())
        assertTrue(jar.cookieMapFor(Url("https://api.fanbox.cc/posts/123"), now).isEmpty())
        assertTrue(jar.cookieMapFor(Url("http://www.fanbox.cc/posts/123"), now).isEmpty())
        assertFalse(jar.cookieMapFor(Url("https://www.fanbox.cc/posts"), now).containsKey("expired"))
    }

    @Test
    fun loginSnapshotPromotesAndroidAttributeLessFanboxSessionAndSharedCookies() {
        val now = 1_000_000L
        val snapshot =
            LoginCookieSnapshot(
                values =
                    listOf(
                        LoginCookieValue(
                            sourceUrl = "https://www.fanbox.cc/",
                            name = "FANBOXSESSID",
                            value = "android-sess",
                            attributes = null,
                        ),
                        LoginCookieValue(
                            sourceUrl = "https://www.fanbox.cc/",
                            name = "cf_clearance",
                            value = "cf-1",
                            attributes = null,
                        ),
                        LoginCookieValue(
                            sourceUrl = "https://api.fanbox.cc/",
                            name = "cf_clearance",
                            value = "cf-1",
                            attributes = null,
                        ),
                        LoginCookieValue(
                            sourceUrl = "https://www.fanbox.cc/",
                            name = "web_only",
                            value = "w1",
                            attributes = null,
                        ),
                        LoginCookieValue(
                            sourceUrl = "https://www.fanbox.cc/",
                            name = "explicit_domain",
                            value = "e1",
                            attributes = LoginCookieAttributes(domain = ".fanbox.cc", path = "/", secure = true),
                        ),
                    ),
                userAgent = "CustomUA/1.0",
            )

        val jar = FanboxCookieJar.fromLoginSnapshot(snapshot, now)
        assertEquals("android-sess", jar.sessionIdFor(now))

        val apiCookies = jar.cookieMapFor(Url("https://api.fanbox.cc/post.info"), now)
        assertEquals("android-sess", apiCookies["FANBOXSESSID"])
        assertEquals("cf-1", apiCookies["cf_clearance"])
        assertEquals("e1", apiCookies["explicit_domain"])
        assertNull(apiCookies["web_only"])

        val webCookies = jar.cookieMapFor(Url("https://www.fanbox.cc/"), now)
        assertEquals("w1", webCookies["web_only"])

        val updated =
            jar.applyToCredential(
                base = FanboxCredential(sessionId = "", userId = "10"),
                userAgent = snapshot.userAgent,
                nowEpochMillis = now,
            )
        assertEquals("android-sess", updated.sessionId)
        assertTrue(updated.cookiesMigrated)
        assertEquals("CustomUA/1.0", updated.userAgent)
        assertNotNull(updated.cookies.firstOrNull { it.name == "FANBOXSESSID" && !it.hostOnly && it.domain == FANBOX_HOST })
    }

    @Test
    fun expiredStoredSessionCookieIsNotResurrectedFromLegacySessionId() {
        val now = 1_000_000L
        val expiredCookie =
            FanboxStoredCookie(
                name = FANBOX_SESSION_COOKIE_NAME,
                value = "expired-sess",
                domain = FANBOX_HOST,
                hostOnly = false,
                path = "/",
                expiresAtEpochMillis = now - 1L,
                secure = true,
                httpOnly = true,
            )

        for (migratedFlag in listOf(false, true)) {
            val jar =
                FanboxCookieJar.fromCredential(
                    FanboxCredential(
                        sessionId = "expired-sess",
                        userId = "1",
                        cookies = listOf(expiredCookie),
                        cookiesMigrated = migratedFlag,
                    ),
                )
            assertNull(jar.sessionIdFor(now))
            assertNull(jar.cookieHeaderFor(Url("https://api.fanbox.cc/post.info"), now))
        }
    }

    @Test
    fun deletingSessionCookieClearsLegacySessionIdAndStaysDeleted() {
        val now = 1_000_000L
        val jar = FanboxCookieJar.fromCredential(FanboxCredential(sessionId = "old-sess", userId = "1"))
        val deleted =
            jar.applySetCookies(
                requestUrl = Url("https://api.fanbox.cc/logout"),
                setCookieHeaders = listOf("FANBOXSESSID=; Max-Age=0; Path=/; Domain=.fanbox.cc; Secure"),
                nowEpochMillis = now,
            )
        assertTrue(deleted)

        val updated = jar.applyToCredential(base = FanboxCredential(sessionId = "old-sess", userId = "1"), nowEpochMillis = now)
        assertEquals("", updated.sessionId)
        assertTrue(updated.cookiesMigrated)
        assertTrue(updated.cookies.isEmpty())

        val reloadedJar = FanboxCookieJar.fromCredential(updated)
        assertNull(reloadedJar.sessionIdFor(now))
        assertNull(reloadedJar.cookieHeaderFor(Url("https://api.fanbox.cc/post.info"), now))
    }

    @Test
    fun hostOnlyStoredSessionCookieIsNotBroadenedToRootDomain() {
        val now = 1_000_000L
        val jar =
            FanboxCookieJar.fromCredential(
                FanboxCredential(
                    sessionId = "web-sess",
                    userId = "1",
                    cookies =
                        listOf(
                            FanboxStoredCookie(
                                name = FANBOX_SESSION_COOKIE_NAME,
                                value = "web-sess",
                                domain = "www.fanbox.cc",
                                hostOnly = true,
                                path = "/",
                                secure = true,
                                httpOnly = true,
                            ),
                        ),
                    cookiesMigrated = true,
                ),
            )
        assertEquals("FANBOXSESSID=web-sess", jar.cookieHeaderFor(Url("https://www.fanbox.cc/"), now))
        assertNull(jar.cookieHeaderFor(Url("https://api.fanbox.cc/post.info"), now))
    }
}
