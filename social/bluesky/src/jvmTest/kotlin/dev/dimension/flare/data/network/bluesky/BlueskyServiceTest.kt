package dev.dimension.flare.data.network.bluesky

import app.bsky.feed.GetFeedQueryParams
import com.sun.net.httpserver.HttpServer
import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.data.platform.BlueskyCredential
import dev.dimension.flare.di.startProxyTestStore
import dev.dimension.flare.model.MicroBlogKey
import io.ktor.http.Url
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import sh.christian.ozone.api.AtUri
import sh.christian.ozone.api.Did
import sh.christian.ozone.oauth.DpopKeyPair
import sh.christian.ozone.oauth.OAuthScope
import sh.christian.ozone.oauth.OAuthToken
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class BlueskyServiceTest {
    private lateinit var proxyStore: AutoCloseable
    @BeforeTest fun setUpProxy() { proxyStore = startProxyTestStore() }
    @AfterTest fun tearDownProxy() { proxyStore.close() }
    @Test
    fun videoServiceAuthRequestsPdsAudienceAndBlobUploadScope() =
        runBlocking {
            assertVideoServiceAuth(UploadMedia.fromBytes("clip.mp4", byteArrayOf(1)))
        }

    @Test
    fun gifRequestsVideoServiceAuth() =
        runBlocking {
            assertVideoServiceAuth(UploadMedia.fromBytes("clip.gif", "GIF89a".encodeToByteArray()))
        }

    @Test
    fun quickTimeRequestsVideoServiceAuth() =
        runBlocking {
            assertVideoServiceAuth(UploadMedia.fromBytes("clip.mov", byteArrayOf(0, 0, 0, 20) + "ftypqt  ".encodeToByteArray()))
        }

    private suspend fun assertVideoServiceAuth(media: UploadMedia) {
        val pdsServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pdsOrigin = "http://127.0.0.1:${pdsServer.address.port}"
        val requests = Collections.synchronizedList(mutableListOf<Url>())
        pdsServer.createContext("/xrpc/com.atproto.server.getServiceAuth") { exchange ->
            requests += Url("$pdsOrigin${exchange.requestURI}")
            // Stop at the auth boundary so this test never contacts the real video service.
            val body = """{"error":"InvalidRequest","message":"Service auth disabled for this test"}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(400, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        pdsServer.start()
        try {
            val service = BlueskyService(pdsOrigin)
            withTimeout(10_000) {
                val error = assertFailsWith<IllegalArgumentException> { service.uploadVideo(media) }
                assertTrue(error.message.orEmpty().contains("Service auth disabled for this test"))
            }
            val query = requests.single().parameters
            assertEquals("did:web:127.0.0.1", query["aud"])
            assertEquals("com.atproto.repo.uploadBlob", query["lxm"])
        } finally {
            pdsServer.stop(0)
        }
    }

    @Test
    fun switchingResourceServerMustKeepOAuthRefreshOnIssuer() =
        runBlocking {
            assertOAuthRefreshRouting(separateTokenEndpoint = false)
        }

    @Test
    fun metadataTokenEndpointMustKeepItsOwnOrigin() =
        runBlocking {
            assertOAuthRefreshRouting(separateTokenEndpoint = true)
        }

    private suspend fun assertOAuthRefreshRouting(separateTokenEndpoint: Boolean) {
        val authServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val pdsServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val tokenServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val authOrigin = "http://127.0.0.1:${authServer.address.port}"
        val pdsOrigin = "http://127.0.0.1:${pdsServer.address.port}"
        val tokenOrigin = if (separateTokenEndpoint) "http://127.0.0.1:${tokenServer.address.port}" else authOrigin
        val requests = Collections.synchronizedList(mutableListOf<String>())
        val tokenBody =
            """{"access_token":"access-new","token_type":"DPoP","expires_in":3600,
            |"refresh_token":"refresh-new","scope":"atproto","sub":"did:plc:alice"}
            """.trimMargin()
        authServer.createContext("/") { exchange ->
            requests += "issuer:${exchange.requestURI.path}"
            val body =
                when (exchange.requestURI.path) {
                    "/.well-known/oauth-authorization-server" -> {
                        """{"issuer":"$authOrigin","authorization_endpoint":"$authOrigin/authorize","token_endpoint":"$tokenOrigin/token"}"""
                    }

                    "/token" -> {
                        tokenBody
                    }

                    else -> {
                        error("Unexpected issuer path")
                    }
                }.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.responseHeaders.add("DPoP-Nonce", "auth-nonce")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        tokenServer.createContext("/token") { exchange ->
            requests += "token:${exchange.requestURI.path}"
            val bytes = tokenBody.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.responseHeaders.add("DPoP-Nonce", "auth-nonce")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        pdsServer.createContext("/") { exchange ->
            requests += "pds:${exchange.requestURI.path}"
            val (status, body) =
                when {
                    exchange.requestURI.path != "/xrpc/com.atproto.server.getSession" -> {
                        404 to """{"error":"NotFound"}"""
                    }

                    exchange.requestHeaders.getFirst("Authorization") == "DPoP access-old" -> {
                        401 to """{"error":"invalid_token","message":"token expired"}"""
                    }

                    else -> {
                        200 to """{"did":"did:plc:alice","handle":"alice.bsky.social"}"""
                    }
                }
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.responseHeaders.add("DPoP-Nonce", "pds-nonce")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        authServer.start()
        pdsServer.start()
        tokenServer.start()
        try {
            val credentials =
                MutableStateFlow<BlueskyCredential>(
                    BlueskyCredential.OAuthCredential(
                        baseUrl = authOrigin,
                        oAuthToken =
                            OAuthToken(
                                accessToken = "access-old",
                                refreshToken = "refresh-old",
                                keyPair = DpopKeyPair.generateKeyPair(),
                                expiresIn = 10.minutes,
                                scopes = listOf(OAuthScope.AtProto),
                                subject = Did("did:plc:alice"),
                                nonce = "auth-nonce",
                                clientId = "https://client.example/metadata.json",
                                pdsUrl = pdsOrigin,
                            ),
                        pdsUrlVerified = true,
                    ),
                )
            val service =
                BlueskyService(
                    accountKey = MicroBlogKey("did:plc:alice", "auth.example"),
                    credentialFlow = credentials,
                    onCredentialRefreshed = { credentials.value = it },
                ).newBaseUrlService(pdsOrigin)
            val result = runCatching { withTimeout(10_000) { service.getSession().requireResponse() } }
            assertTrue(
                result.isSuccess,
                "Expected refresh on issuer. Observed $requests; error=${result.exceptionOrNull()?.javaClass?.simpleName}",
            )
            assertEquals(
                listOf(
                    "pds:/xrpc/com.atproto.server.getSession",
                    "issuer:/.well-known/oauth-authorization-server",
                    if (separateTokenEndpoint) "token:/token" else "issuer:/token",
                    "pds:/xrpc/com.atproto.server.getSession",
                ),
                requests.toList(),
            )
            assertEquals("access-new", credentials.value.accessToken)
            assertEquals("refresh-new", credentials.value.refreshToken)
        } finally {
            authServer.stop(0)
            pdsServer.stop(0)
            tokenServer.stop(0)
        }
    }

    @Test
    fun authenticatedBlueskyOwnedFeedSendsLocaleGeoTimezoneAndTopicsHeaders() =
        runBlocking {
            val geoServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val pdsServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val geoOrigin = "http://127.0.0.1:${geoServer.address.port}"
            val pdsOrigin = "http://127.0.0.1:${pdsServer.address.port}"
            val capturedFeedHeaders = Collections.synchronizedList(mutableListOf<Map<String, String>>())
            val geoRequests = AtomicInteger(0)
            val preferenceRequests = AtomicInteger(0)

            geoServer.createContext("/geolocation") { exchange ->
                geoRequests.incrementAndGet()
                val body = """{"countryCode":"JP","regionCode":"13","city":"東京","ip":"2001:db8::1"}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            pdsServer.createContext("/") { exchange ->
                val path = exchange.requestURI.path
                val body =
                    when (path) {
                        "/xrpc/app.bsky.actor.getPreferences" -> {
                            preferenceRequests.incrementAndGet()
                            """
                            {
                              "preferences": [
                                {
                                  "${'$'}type": "app.bsky.actor.defs#interestsPref",
                                  "tags": ["video", "音楽", "news"],
                                  "updatedAt": "2026-11-01T00:00:00.000Z"
                                }
                              ]
                            }
                            """.trimIndent()
                        }

                        "/xrpc/app.bsky.feed.getFeed" -> {
                            capturedFeedHeaders +=
                                exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(",") }
                            """{"feed":[]}"""
                        }

                        else -> {
                            error("Unexpected PDS path: $path")
                        }
                    }.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            geoServer.start()
            pdsServer.start()
            try {
                val credentials =
                    MutableStateFlow<BlueskyCredential>(
                        BlueskyCredential.Password(
                            accessToken = "test-access",
                            refreshToken = "test-refresh",
                            baseUrl = pdsOrigin,
                        ),
                    )
                val geoResolver = BlueskyGeolocationResolver(endpoint = "$geoOrigin/geolocation")
                val service =
                    BlueskyService(
                        accountKey = MicroBlogKey("did:plc:alice", "bsky.social"),
                        credentialFlow = credentials,
                        geolocationResolver = geoResolver,
                        onCredentialRefreshed = { credentials.value = it },
                    )

                withTimeout(10_000) {
                    service
                        .getFeed(
                            GetFeedQueryParams(
                                feed = AtUri("at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.generator/thevids"),
                            ),
                        ).requireResponse()
                    service
                        .getFeed(
                            GetFeedQueryParams(
                                feed = AtUri("at://did:plc:thirdparty/app.bsky.feed.generator/other"),
                            ),
                        ).requireResponse()
                }

                assertEquals(2, capturedFeedHeaders.size)
                val expectedAcceptLanguage = formatBlueskyAcceptLanguage(defaultBlueskyLocaleTag())
                val videoHeaders = capturedFeedHeaders[0]
                assertEquals(expectedAcceptLanguage, videoHeaders["accept-language"])
                assertEquals("JP", videoHeaders[HEADER_BSKY_GEO_COUNTRY])
                assertEquals("13", videoHeaders[HEADER_BSKY_GEO_REGION])
                assertEquals("%E6%9D%B1%E4%BA%AC", videoHeaders[HEADER_BSKY_GEO_CITY])
                assertEquals("2001:db8::1", videoHeaders[HEADER_BSKY_GEO_IP])
                assertNotNull(videoHeaders[HEADER_BSKY_TIMEZONE])
                assertEquals(blueskyClientPlatform, videoHeaders[HEADER_BSKY_PLATFORM])
                assertEquals("video,news;2026-11-01T00:00:00.000Z", videoHeaders[HEADER_BSKY_TOPICS])

                val thirdPartyHeaders = capturedFeedHeaders[1]
                assertEquals(expectedAcceptLanguage, thirdPartyHeaders["accept-language"])
                assertNull(thirdPartyHeaders[HEADER_BSKY_GEO_COUNTRY])
                assertNull(thirdPartyHeaders[HEADER_BSKY_TIMEZONE])
                assertNull(thirdPartyHeaders[HEADER_BSKY_PLATFORM])
                assertNull(thirdPartyHeaders[HEADER_BSKY_TOPICS])

                assertEquals(1, geoRequests.get())
                assertEquals(1, preferenceRequests.get())
            } finally {
                geoServer.stop(0)
                pdsServer.stop(0)
            }
        }

    @Test
    fun expiredPasswordTokenRefreshesOnceDuringBlueskyOwnedFeedAndRecoversTopicsNextCall() =
        runBlocking {
            val geoServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val pdsServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val geoOrigin = "http://127.0.0.1:${geoServer.address.port}"
            val pdsOrigin = "http://127.0.0.1:${pdsServer.address.port}"
            val refreshCalls = AtomicInteger(0)
            val prefCalls = AtomicInteger(0)
            val capturedFeedHeaders = Collections.synchronizedList(mutableListOf<Map<String, String>>())

            geoServer.createContext("/geolocation") { exchange ->
                val body = """{"countryCode":"JP","regionCode":"13","city":"Tokyo","ip":"2001:db8::1"}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            pdsServer.createContext("/") { exchange ->
                val path = exchange.requestURI.path
                val auth = exchange.requestHeaders.getFirst("Authorization")
                val (status, body) =
                    when (path) {
                        "/xrpc/com.atproto.server.refreshSession" -> {
                            refreshCalls.incrementAndGet()
                            if (auth == "Bearer refresh-old") {
                                200 to
                                    """{"accessJwt":"access-new","refreshJwt":"refresh-new","handle":"alice.bsky.social","did":"did:plc:alice"}"""
                            } else {
                                400 to """{"error":"ExpiredToken","message":"refresh already rotated"}"""
                            }
                        }

                        "/xrpc/app.bsky.actor.getPreferences" -> {
                            prefCalls.incrementAndGet()
                            if (auth == "Bearer access-new") {
                                200 to """{"preferences":[{"${'$'}type":"app.bsky.actor.defs#interestsPref","tags":["gaming"]}]}"""
                            } else {
                                400 to """{"error":"ExpiredToken","message":"access expired"}"""
                            }
                        }

                        "/xrpc/app.bsky.feed.getFeed" -> {
                            if (auth == "Bearer access-new") {
                                capturedFeedHeaders +=
                                    exchange.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(",") }
                                200 to """{"feed":[]}"""
                            } else {
                                400 to """{"error":"ExpiredToken","message":"access expired"}"""
                            }
                        }

                        else -> {
                            404 to """{"error":"NotFound"}"""
                        }
                    }
                val bytes = body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            geoServer.start()
            pdsServer.start()
            try {
                val credentials =
                    MutableStateFlow<BlueskyCredential>(
                        BlueskyCredential.Password(
                            accessToken = "access-old",
                            refreshToken = "refresh-old",
                            baseUrl = pdsOrigin,
                        ),
                    )
                val service =
                    BlueskyService(
                        accountKey = MicroBlogKey("did:plc:alice", "bsky.social"),
                        credentialFlow = credentials,
                        geolocationResolver = BlueskyGeolocationResolver(endpoint = "$geoOrigin/geolocation"),
                        onCredentialRefreshed = { credentials.value = it },
                    ).newBaseUrlService(pdsOrigin)

                withTimeout(10_000) {
                    val feedParams = GetFeedQueryParams(feed = AtUri("at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.generator/thevids"))
                    service.getFeed(feedParams).requireResponse()
                    service.getFeed(feedParams).requireResponse()
                }

                assertEquals(1, refreshCalls.get())
                assertEquals(2, prefCalls.get())
                assertEquals("access-new", credentials.value.accessToken)
                assertEquals("refresh-new", credentials.value.refreshToken)
                assertEquals(2, capturedFeedHeaders.size)
                assertEquals("JP", capturedFeedHeaders[0][HEADER_BSKY_GEO_COUNTRY])
                assertNull(capturedFeedHeaders[0][HEADER_BSKY_TOPICS])
                assertEquals("gaming", capturedFeedHeaders[1][HEADER_BSKY_TOPICS])
            } finally {
                geoServer.stop(0)
                pdsServer.stop(0)
            }
        }
}
