package dev.dimension.flare.data.network.bluesky

import app.bsky.actor.GetPreferencesResponse
import app.bsky.feed.GetFeedQueryParams
import app.bsky.unspecced.GetPopularFeedGeneratorsQueryParams
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.model.MicroBlogKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import sh.christian.ozone.BlueskyJson
import sh.christian.ozone.XrpcBlueskyApi
import sh.christian.ozone.api.AtUri
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlueskyFeedHeadersPluginTest {
    private val videoFeedUri = "at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.generator/thevids"
    private val discoverFeedUri = "at://did:plc:z72i7hdynmk6r22z27h6tvur/app.bsky.feed.generator/whats-hot"
    private val thirdPartyFeedUri = "at://did:plc:thirdparty/app.bsky.feed.generator/custom"

    @Test
    fun identifiesBlueskyOwnedFeedsOnly() {
        assertTrue(isBlueskyOwnedFeed(videoFeedUri))
        assertTrue(isBlueskyOwnedFeed(discoverFeedUri))
        assertTrue(isBlueskyOwnedFeed("at://did:plc:vpkhqolt662uhesyj6nxm7ys/app.bsky.feed.generator/test"))
        assertTrue(isBlueskyOwnedFeed("at://did:plc:q6gjnaw2blty4crticxkmujt/app.bsky.feed.generator/test"))

        assertFalse(isBlueskyOwnedFeed(thirdPartyFeedUri))
        assertFalse(isBlueskyOwnedFeed("https://bsky.app/profile/bsky.app/feed/thevids"))
        assertFalse(isBlueskyOwnedFeed("at://bsky.app/app.bsky.feed.generator/thevids"))
        assertFalse(isBlueskyOwnedFeed(""))
        assertFalse(isBlueskyOwnedFeed(null))
    }

    @Test
    fun formatsAcceptLanguageWithPrimaryFallbackAndStripsExtensions() {
        assertEquals("ja-JP,ja;q=0.9", formatBlueskyAcceptLanguage("ja-JP"))
        assertEquals("zh-Hans-CN,zh;q=0.9", formatBlueskyAcceptLanguage("zh_Hans_CN"))
        assertEquals("pt-BR,pt;q=0.9", formatBlueskyAcceptLanguage(" pt-BR "))
        assertEquals("en-US,en;q=0.9", formatBlueskyAcceptLanguage("en-US-u-fw-mon-mu-celsius"))
        assertEquals("ja-JP,ja;q=0.9", formatBlueskyAcceptLanguage("ja-JP-u-ca-japanese"))
        assertEquals("en-US,en;q=0.9", formatBlueskyAcceptLanguage("en-US-x-lvariant-POSIX"))
        assertEquals("zh-Hans-CN,zh;q=0.9", formatBlueskyAcceptLanguage("zh_Hans_CN@rg=jpzzzz"))
        assertEquals("ja", formatBlueskyAcceptLanguage("ja"))
        assertEquals("en", formatBlueskyAcceptLanguage("EN"))
        assertNull(formatBlueskyAcceptLanguage(""))
        assertNull(formatBlueskyAcceptLanguage("   "))
        assertNull(formatBlueskyAcceptLanguage("und"))
        assertNull(formatBlueskyAcceptLanguage("POSIX"))
        assertNull(formatBlueskyAcceptLanguage("C"))
        assertNull(formatBlueskyAcceptLanguage(null))
    }

    @Test
    fun selectsFirstValidPreferredAppleLanguage() {
        assertEquals("th-TH", preferredAppleLanguageTag(listOf("th-TH", "en-TH")))
        assertEquals("zh-Hans-JP", preferredAppleLanguageTag(listOf("C", "POSIX", "zh_Hans_JP@calendar=chinese")))
        assertNull(preferredAppleLanguageTag(listOf("C", "POSIX", "und")))
    }

    @Test
    fun sanitizesAsciiHeaderValues() {
        assertEquals("JP", sanitizeAsciiHeaderValue(" JP "))
        assertEquals("Asia/Tokyo", sanitizeAsciiHeaderValue("Asia/Tokyo"))
        assertNull(sanitizeAsciiHeaderValue(""))
        assertNull(sanitizeAsciiHeaderValue("   "))
        assertNull(sanitizeAsciiHeaderValue("JP\r\nX-Injected: 1"))
        assertNull(sanitizeAsciiHeaderValue("JP\n13"))
        assertNull(sanitizeAsciiHeaderValue("音楽"))
        assertNull(sanitizeAsciiHeaderValue("café"))
    }

    @Test
    fun encodesGeoCityUsingUriComponentEncoding() {
        assertEquals("Tokyo", encodeBlueskyGeoCity("Tokyo"))
        assertEquals("New%20York", encodeBlueskyGeoCity("New York"))
        assertEquals("%E6%9D%B1%E4%BA%AC", encodeBlueskyGeoCity("東京"))
        assertEquals("S%C3%A3o%20Paulo", encodeBlueskyGeoCity("São Paulo"))
    }

    @Test
    fun extractsSanitizedUserInterestsFromPreferences() {
        val withUpdatedAt =
            BlueskyJson.decodeFromString<GetPreferencesResponse>(
                """
                {
                  "preferences": [
                    {"${'$'}type":{"unexpected":"object"}},
                    {"${'$'}type":"app.bsky.actor.defs#adultContentPref","enabled":true},
                    {
                      "${'$'}type":"app.bsky.actor.defs#interestsPref",
                      "tags":["tech","音楽","art","bad,tag","bad;tag","evil\r\ntag","gaming"],
                      "updatedAt":"2026-10-01T12:00:00.000Z"
                    }
                  ]
                }
                """.trimIndent(),
            )
        assertEquals(
            "tech,art,gaming;2026-10-01T12:00:00.000Z",
            extractBlueskyUserInterests(withUpdatedAt.preferences),
        )

        val withoutUpdatedAt =
            BlueskyJson.decodeFromString<GetPreferencesResponse>(
                """
                {
                  "preferences": [
                    {"${'$'}type":"app.bsky.actor.defs#interestsPref","tags":["music","film"]}
                  ]
                }
                """.trimIndent(),
            )
        assertEquals("music,film", extractBlueskyUserInterests(withoutUpdatedAt.preferences))

        val emptyTagsOnly =
            BlueskyJson.decodeFromString<GetPreferencesResponse>(
                """
                {
                  "preferences": [
                    {"${'$'}type":"app.bsky.actor.defs#interestsPref","tags":[]}
                  ]
                }
                """.trimIndent(),
            )
        assertNull(extractBlueskyUserInterests(emptyTagsOnly.preferences))

        val nonAsciiTagsOnly =
            BlueskyJson.decodeFromString<GetPreferencesResponse>(
                """
                {
                  "preferences": [
                    {"${'$'}type":"app.bsky.actor.defs#interestsPref","tags":["音楽","アニメ"]}
                  ]
                }
                """.trimIndent(),
            )
        assertNull(extractBlueskyUserInterests(nonAsciiTagsOnly.preferences))

        val withoutInterests =
            BlueskyJson.decodeFromString<GetPreferencesResponse>(
                """
                {
                  "preferences": [
                    {"${'$'}type":"app.bsky.actor.defs#adultContentPref","enabled":false}
                  ]
                }
                """.trimIndent(),
            )
        assertNull(extractBlueskyUserInterests(withoutInterests.preferences))
    }

    @Test
    fun addsFullPersonalizationHeadersForBlueskyOwnedFeeds() =
        runTest {
            var capturedHeaders: Headers? = null
            var geoCalls = 0
            var topicsCalls = 0
            val client =
                HttpClient(
                    MockEngine { request ->
                        capturedHeaders = request.headers
                        respond(
                            content = """{"feed":[]}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                ) {
                    install(BlueskyFeedHeadersPlugin) {
                        localeProvider = { "ja-JP" }
                        platformProvider = { "android" }
                        timeZoneProvider = { "Asia/Tokyo" }
                        resolveGeolocation = {
                            geoCalls++
                            BlueskyGeolocation(
                                countryCode = "JP",
                                regionCode = "13",
                                city = "東京",
                                ip = "2001:db8::1",
                            )
                        }
                        resolveTopics = { _ ->
                            topicsCalls++
                            "anime,games;2026-10-01T00:00:00.000Z"
                        }
                    }
                }

            try {
                XrpcBlueskyApi(client).getFeed(GetFeedQueryParams(feed = AtUri(videoFeedUri), limit = 20))
            } finally {
                client.close()
            }

            val headers = requireNotNull(capturedHeaders)
            assertEquals("ja-JP,ja;q=0.9", headers[HttpHeaders.AcceptLanguage])
            assertEquals("android", headers[HEADER_BSKY_PLATFORM])
            assertEquals("Asia/Tokyo", headers[HEADER_BSKY_TIMEZONE])
            assertEquals("JP", headers[HEADER_BSKY_GEO_COUNTRY])
            assertEquals("13", headers[HEADER_BSKY_GEO_REGION])
            assertEquals("%E6%9D%B1%E4%BA%AC", headers[HEADER_BSKY_GEO_CITY])
            assertEquals("2001:db8::1", headers[HEADER_BSKY_GEO_IP])
            assertEquals("anime,games;2026-10-01T00:00:00.000Z", headers[HEADER_BSKY_TOPICS])
            assertEquals(1, geoCalls)
            assertEquals(1, topicsCalls)
        }

    @Test
    fun omitsBlueskyInternalHeadersAndSkipsGeoLookupForThirdPartyAndAmbiguousFeeds() =
        runTest {
            val captured = mutableListOf<Headers>()
            var geoCalls = 0
            var topicsCalls = 0
            val client =
                HttpClient(
                    MockEngine { request ->
                        captured += request.headers
                        respond(
                            content = """{"feed":[]}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                ) {
                    install(BlueskyFeedHeadersPlugin) {
                        localeProvider = { "zh-CN" }
                        platformProvider = { "ios" }
                        timeZoneProvider = { "Asia/Shanghai" }
                        resolveGeolocation = {
                            geoCalls++
                            BlueskyGeolocation(countryCode = "CN", regionCode = "SH", city = "Shanghai", ip = "192.0.2.1")
                        }
                        resolveTopics = { _ ->
                            topicsCalls++
                            "tech"
                        }
                    }
                }

            try {
                XrpcBlueskyApi(client).getFeed(GetFeedQueryParams(feed = AtUri(thirdPartyFeedUri), limit = 20))
                client.get("https://pds.test/xrpc/app.bsky.feed.getFeed") {
                    url.parameters.append("feed", videoFeedUri)
                    url.parameters.append("feed", thirdPartyFeedUri)
                }
            } finally {
                client.close()
            }

            assertEquals(2, captured.size)
            captured.forEach { headers ->
                assertEquals("zh-CN,zh;q=0.9", headers[HttpHeaders.AcceptLanguage])
                assertNull(headers[HEADER_BSKY_PLATFORM])
                assertNull(headers[HEADER_BSKY_TIMEZONE])
                assertNull(headers[HEADER_BSKY_GEO_COUNTRY])
                assertNull(headers[HEADER_BSKY_GEO_REGION])
                assertNull(headers[HEADER_BSKY_GEO_CITY])
                assertNull(headers[HEADER_BSKY_GEO_IP])
                assertNull(headers[HEADER_BSKY_TOPICS])
            }
            assertEquals(0, geoCalls)
            assertEquals(0, topicsCalls)
        }

    @Test
    fun omitsUnsafeHeaderValuesInsteadOfThrowing() =
        runTest {
            var capturedHeaders: Headers? = null
            val client =
                HttpClient(
                    MockEngine { request ->
                        capturedHeaders = request.headers
                        respond(
                            content = """{"feed":[]}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                ) {
                    install(BlueskyFeedHeadersPlugin) {
                        localeProvider = { "ja-JP" }
                        platformProvider = { "android\r\nX-Bad: 1" }
                        timeZoneProvider = { "Asia/東京" }
                        resolveGeolocation = {
                            BlueskyGeolocation(
                                countryCode = "JP\n",
                                regionCode = "東京",
                                city = "東京",
                                ip = "1.2.3.4\r\n",
                            )
                        }
                        resolveTopics = { _ -> "音楽" }
                    }
                }

            try {
                XrpcBlueskyApi(client).getFeed(GetFeedQueryParams(feed = AtUri(videoFeedUri)))
            } finally {
                client.close()
            }

            val headers = requireNotNull(capturedHeaders)
            assertEquals("ja-JP,ja;q=0.9", headers[HttpHeaders.AcceptLanguage])
            assertNull(headers[HEADER_BSKY_PLATFORM])
            assertNull(headers[HEADER_BSKY_TIMEZONE])
            assertNull(headers[HEADER_BSKY_GEO_COUNTRY])
            assertNull(headers[HEADER_BSKY_GEO_REGION])
            assertEquals("%E6%9D%B1%E4%BA%AC", headers[HEADER_BSKY_GEO_CITY])
            assertNull(headers[HEADER_BSKY_GEO_IP])
            assertNull(headers[HEADER_BSKY_TOPICS])
        }

    @Test
    fun addsAcceptLanguageForOtherAppBskyEndpointsAndSkipsComAtprotoAndChat() =
        runTest {
            val captured = linkedMapOf<String, Headers>()
            val client =
                HttpClient(
                    MockEngine { request ->
                        val method = request.url.segments.last()
                        captured[method] = request.headers
                        val body =
                            when (method) {
                                "app.bsky.unspecced.getPopularFeedGenerators" -> """{"feeds":[]}"""
                                else -> """{"ok":true}"""
                            }
                        respond(
                            content = body,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                ) {
                    install(BlueskyFeedHeadersPlugin) {
                        localeProvider = { "ko-KR" }
                        platformProvider = { "ios" }
                        timeZoneProvider = { "Asia/Seoul" }
                        resolveGeolocation = { error("Must not resolve geolocation for non-getFeed endpoints") }
                        resolveTopics = { _ -> error("Must not resolve topics for non-getFeed endpoints") }
                    }
                }

            try {
                XrpcBlueskyApi(client).getPopularFeedGeneratorsUnspecced(GetPopularFeedGeneratorsQueryParams(limit = 10))
                client.get("https://pds.test/xrpc/app.bsky.actor.getSuggestions") {
                    header(HttpHeaders.AcceptLanguage, "fr")
                }
                client.get("https://pds.test/xrpc/com.atproto.server.getSession")
                client.get("https://pds.test/xrpc/chat.bsky.convo.listConvos")
            } finally {
                client.close()
            }

            assertEquals("ko-KR,ko;q=0.9", captured.getValue("app.bsky.unspecced.getPopularFeedGenerators")[HttpHeaders.AcceptLanguage])
            assertEquals("fr", captured.getValue("app.bsky.actor.getSuggestions")[HttpHeaders.AcceptLanguage])
            assertNull(captured.getValue("com.atproto.server.getSession")[HttpHeaders.AcceptLanguage])
            assertNull(captured.getValue("chat.bsky.convo.listConvos")[HttpHeaders.AcceptLanguage])
        }

    @Test
    fun continuesWithoutGeoOrTopicsWhenResolversThrowErrors() =
        runTest {
            var capturedHeaders: Headers? = null
            val client =
                HttpClient(
                    MockEngine { request ->
                        capturedHeaders = request.headers
                        respond(
                            content = """{"feed":[]}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                ) {
                    install(BlueskyFeedHeadersPlugin) {
                        localeProvider = { "ja-JP" }
                        platformProvider = { "android" }
                        timeZoneProvider = { "Asia/Tokyo" }
                        resolveGeolocation = { throw AssertionError("wasm fetch error") }
                        resolveTopics = { _ -> error("prefs unavailable") }
                    }
                }

            try {
                XrpcBlueskyApi(client).getFeed(GetFeedQueryParams(feed = AtUri(videoFeedUri)))
            } finally {
                client.close()
            }

            val headers = requireNotNull(capturedHeaders)
            assertEquals("ja-JP,ja;q=0.9", headers[HttpHeaders.AcceptLanguage])
            assertEquals("android", headers[HEADER_BSKY_PLATFORM])
            assertEquals("Asia/Tokyo", headers[HEADER_BSKY_TIMEZONE])
            assertNull(headers[HEADER_BSKY_GEO_COUNTRY])
            assertNull(headers[HEADER_BSKY_TOPICS])
        }

    @Test
    fun geolocationResolverCachesRefreshesOnProxyChangeAndHandlesFailures() =
        runTest {
            var now = 1_000L
            var proxyRevision = 1L
            var requestCount = 0
            val responses =
                ArrayDeque(
                    listOf(
                        HttpStatusCode.OK to """{"countryCode":"JP","regionCode":"13","city":"Tokyo","ip":"2001:db8::1"}""",
                        HttpStatusCode.OK to """{"countryCode":"US","regionCode":"CA","city":"San Francisco","ip":"198.51.100.2"}""",
                        HttpStatusCode.InternalServerError to """{"error":"boom"}""",
                        HttpStatusCode.OK to """{"countryCode":"DE","regionCode":"BE","city":"Berlin","ip":"203.0.113.5"}""",
                    ),
                )
            val mockClient =
                mockClient {
                    requestCount++
                    val (status, body) = responses.removeFirst()
                    respond(
                        content = body,
                        status = status,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val resolver =
                BlueskyGeolocationResolver(
                    client = mockClient,
                    proxyRevisionProvider = { proxyRevision },
                    nowMillis = { now },
                )

            try {
                val first = resolver.resolve(ProxyRef.Global)
                assertEquals(BlueskyGeolocation("JP", "13", "Tokyo", "2001:db8::1"), first)
                assertEquals(1, requestCount)

                // Cached within TTL and same proxy revision
                now += 60_000L
                val cached = resolver.resolve(ProxyRef.Global)
                assertEquals(first, cached)
                assertEquals(1, requestCount)

                // Proxy change invalidates cache immediately
                proxyRevision = 2L
                val afterProxySwitch = resolver.resolve(ProxyRef.Global)
                assertEquals(BlueskyGeolocation("US", "CA", "San Francisco", "198.51.100.2"), afterProxySwitch)
                assertEquals(2, requestCount)

                // TTL expiry triggers refresh; failure backs off and returns null
                now += 31 * 60 * 1_000L
                assertNull(resolver.resolve(ProxyRef.Global))
                assertEquals(3, requestCount)

                // Backoff avoids immediate retry
                now += 10_000L
                assertNull(resolver.resolve(ProxyRef.Global))
                assertEquals(3, requestCount)

                // After backoff expires, retries and succeeds
                now += 60_000L
                val recovered = resolver.resolve(ProxyRef.Global)
                assertEquals(BlueskyGeolocation("DE", "BE", "Berlin", "203.0.113.5"), recovered)
                assertEquals(4, requestCount)
            } finally {
                mockClient.close()
            }
        }

    @Test
    fun geolocationResolverDeduplicatesConcurrentRequestsAndDropsMidFlightProxyChanges() =
        runTest {
            var proxyRevision = 1L
            var requests = 0
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val mockClient =
                mockClient {
                    requests++
                    if (requests == 1) {
                        started.complete(Unit)
                        gate.await()
                        respond(
                            content = """{"countryCode":"JP","regionCode":"13","city":"Tokyo","ip":"2001:db8::1"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    } else {
                        // Simulate proxy changing while request #2 is in flight
                        proxyRevision = 3L
                        respond(
                            content = """{"countryCode":"US","regionCode":"CA","city":"LA","ip":"198.51.100.1"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                }
            val resolver =
                BlueskyGeolocationResolver(
                    client = mockClient,
                    proxyRevisionProvider = { proxyRevision },
                    nowMillis = { 1_000L },
                )

            try {
                val first = async { resolver.resolve(ProxyRef.Global) }
                started.await()
                val second = async { resolver.resolve(ProxyRef.Global) }
                testScheduler.runCurrent()
                gate.complete(Unit)
                assertEquals(BlueskyGeolocation("JP", "13", "Tokyo", "2001:db8::1"), first.await())
                assertEquals(BlueskyGeolocation("JP", "13", "Tokyo", "2001:db8::1"), second.await())
                assertEquals(1, requests)

                // Proxy changes before and again during request #2: stale result must neither be returned nor cached
                proxyRevision = 2L
                assertNull(resolver.resolve(ProxyRef.Global))
                assertEquals(2, requests)
            } finally {
                mockClient.close()
            }
        }

    @Test
    fun geolocationResolverTimesOutGracefullyAndEvictsOldCacheEntries() =
        runTest {
            var now = 1_000L
            var slow = true
            var requests = 0
            val mockClient =
                mockClient {
                    requests++
                    if (slow) delay(10_000)
                    respond(
                        content = """{"countryCode":"JP","regionCode":"13","city":"Tokyo","ip":"2001:db8::1"}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val resolver =
                BlueskyGeolocationResolver(
                    client = mockClient,
                    proxyRevisionProvider = { 1L },
                    nowMillis = { now },
                )

            try {
                assertNull(resolver.resolve(ProxyRef.Global))
                assertEquals(1, requests)

                slow = false
                now += 61_000L
                assertEquals(BlueskyGeolocation("JP", "13", "Tokyo", "2001:db8::1"), resolver.resolve(ProxyRef.Global))
                assertEquals(2, requests)

                // Fill past MAX_GEOLOCATION_CACHE_ENTRIES (64) to verify eviction evicts the oldest entry cleanly
                repeat(65) { index ->
                    val proxy = ProxyRef.forAccount(MicroBlogKey("did:plc:user-$index", "bsky.social"))
                    assertEquals("JP", resolver.resolve(proxy)?.countryCode)
                }
                val requestsBefore = requests
                assertEquals("JP", resolver.resolve(ProxyRef.Global)?.countryCode)
                assertEquals(requestsBefore + 1, requests)
            } finally {
                mockClient.close()
            }
        }

    @Test
    fun userInterestsCacheDistinguishesSuccessNullFailureAndRetryable() =
        runTest {
            var now = 1_000L
            var calls = 0
            val cache = BlueskyUserInterestsCache(nowMillis = { now })

            // Retryable (e.g. 401 skipped refresh) does NOT cache backoff
            assertNull(
                cache.resolve {
                    calls++
                    BlueskyTopicsResult.Retryable
                },
            )
            assertEquals(1, calls)

            // Immediately retries on next call; Success(null) (HTTP 200 with no interestsPref) caches for 30m
            assertNull(
                cache.resolve {
                    calls++
                    BlueskyTopicsResult.Success(null)
                },
            )
            assertEquals(2, calls)

            now += 10 * 60 * 1_000L
            assertNull(
                cache.resolve {
                    calls++
                    BlueskyTopicsResult.Success("tech")
                },
            )
            assertEquals(2, calls)

            // After 30m TTL expires, Failure backs off for 60s
            now += 25 * 60 * 1_000L
            assertNull(
                cache.resolve {
                    calls++
                    BlueskyTopicsResult.Failure
                },
            )
            assertEquals(3, calls)

            now += 10_000L
            assertNull(
                cache.resolve {
                    calls++
                    BlueskyTopicsResult.Success("tech")
                },
            )
            assertEquals(3, calls)

            // After 60s backoff, succeeds and caches
            now += 60_000L
            assertEquals(
                "tech,art",
                cache.resolve {
                    calls++
                    BlueskyTopicsResult.Success("tech,art")
                },
            )
            assertEquals(4, calls)

            now += 5 * 60 * 1_000L
            assertEquals(
                "tech,art",
                cache.resolve {
                    calls++
                    BlueskyTopicsResult.Success("changed")
                },
            )
            assertEquals(4, calls)
        }

    private fun TestScope.mockClient(handler: MockRequestHandler): HttpClient =
        HttpClient(MockEngine) {
            engine {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler(handler)
            }
        }
}
