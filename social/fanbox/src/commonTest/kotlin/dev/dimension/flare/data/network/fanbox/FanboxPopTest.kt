package dev.dimension.flare.data.network.fanbox

import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.platform.FanboxCredential
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class FanboxPopTest {
    @Test
    fun defaultCryptoGeneratesLoadsAndSignsRawP256EcdsaInWebCryptoFormat() =
        runTest {
            val key = DefaultFanboxPopCrypto.generateKey()
            val reloaded = DefaultFanboxPopCrypto.loadKey(key.privateKeyJwk)

            assertEquals(key.publicKeyX, reloaded.publicKeyX)
            assertEquals(key.publicKeyY, reloaded.publicKeyY)

            val challenge = "abc-\u00e9-challenge"
            val signatureBase64Url = reloaded.signRawBase64Url(challenge)
            assertFalse(signatureBase64Url.contains('='))
            assertFalse(signatureBase64Url.contains('+'))
            assertFalse(signatureBase64Url.contains('/'))

            val rawSig = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).decode(signatureBase64Url)
            assertEquals(64, rawSig.size)

            val publicJwk =
                """{"kty":"EC","crv":"P-256","x":"${key.publicKeyX}","y":"${key.publicKeyY}"}"""
            val verifier =
                CryptographyProvider.Default
                    .get(ECDSA)
                    .publicKeyDecoder(EC.Curve.P256)
                    .decodeFromByteArray(EC.PublicKey.Format.JWK, publicJwk.encodeToByteArray())
                    .signatureVerifier(SHA256, ECDSA.SignatureFormat.RAW)

            assertTrue(verifier.tryVerifySignature(popSigningMessageOf(challenge), rawSig))
            // Verify charCodeAt(0) semantics differ from UTF-8 for U+00E9 (0xE9 vs 0xC3 0xA9)
            assertFalse(verifier.tryVerifySignature(challenge.encodeToByteArray(), rawSig))
        }

    @Test
    fun protocolParsersAndRequestBuildersMatchWebFormat() {
        assertEquals(
            FanboxPopError.KeyRegistrationRequired,
            popErrorOf("""{"error":"pop_key_registration_required","body":{"redirectTo":"https://www.fanbox.cc/pop?mode=register"}}"""),
        )
        assertEquals(
            FanboxPopError.SignatureRequired,
            popErrorOf("""{"error":"pop_signature_required","body":{"redirectTo":"https://www.fanbox.cc/pop?mode=verify"}}"""),
        )
        assertNull(popErrorOf("""{"error":"general_error"}"""))
        assertNull(popErrorOf("<html>403</html>"))
        assertEquals("ch-123", popChallengeOf("""{"body":{"challenge":"ch-123"}}"""))
        assertNull(popChallengeOf("""{"body":{"challenge":""}}"""))

        val registerJson =
            JSON
                .parseToJsonElement(
                    popRegisterKeyRequestBody(publicKeyX = "xVal", publicKeyY = "yVal", signature = "sigVal"),
                ).jsonObject
        val pub = registerJson["publicKey"]!!.jsonObject
        assertEquals("EC", pub["kty"]!!.jsonPrimitive.content)
        assertEquals("P-256", pub["crv"]!!.jsonPrimitive.content)
        assertEquals("xVal", pub["x"]!!.jsonPrimitive.content)
        assertEquals("yVal", pub["y"]!!.jsonPrimitive.content)
        assertEquals(
            "verify",
            pub["key_ops"]!!
                .jsonArray
                .single()
                .jsonPrimitive.content,
        )
        assertEquals("sigVal", registerJson["signature"]!!.jsonPrimitive.content)
        assertEquals("https://www.fanbox.cc/", registerJson["returnTo"]!!.jsonPrimitive.content)

        val verifyJson = JSON.parseToJsonElement(popVerifySignatureRequestBody(signature = "sig2")).jsonObject
        assertNull(verifyJson["publicKey"])
        assertEquals("sig2", verifyJson["signature"]!!.jsonPrimitive.content)
        assertEquals("https://www.fanbox.cc/", verifyJson["returnTo"]!!.jsonPrimitive.content)
    }

    @Test
    fun popKeyRegistrationRequiredRegistersKeyAppliesCookieAndRetriesPostInfo() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = "csrf-1",
                        userId = "42",
                    ),
                )
            val recordedPaths = mutableListOf<String>()
            var postInfoAttempts = 0
            val postInfoCookies = mutableListOf<String>()

            val mockEngine =
                testMockEngine { request ->
                    recordedPaths += request.url.encodedPath
                    when (request.url.encodedPath) {
                        "/post.info" -> {
                            postInfoAttempts += 1
                            postInfoCookies += request.headers[HttpHeaders.Cookie].orEmpty()
                            if (postInfoAttempts == 1) {
                                respond(
                                    content =
                                        """{"error":"pop_key_registration_required",""" +
                                            """"body":{"redirectTo":"https://www.fanbox.cc/pop?mode=register"}}""",
                                    status = HttpStatusCode.Forbidden,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            } else {
                                respond(
                                    content =
                                        """{"body":{"post":{"id":"999","title":"Unlocked Post",""" +
                                            """"publishedDatetime":"2026-01-01T00:00:00+00:00"}}}""",
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            }
                        }

                        "/pop.createChallenge" -> {
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals("csrf-1", request.headers["x-csrf-token"])
                            assertEquals("", (request.body as? TextContent)?.text.orEmpty())
                            respond(
                                content = """{"body":{"challenge":"chal-reg"}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/pop.registerKey" -> {
                            assertEquals(HttpMethod.Post, request.method)
                            assertEquals("csrf-1", request.headers["x-csrf-token"])
                            val body = request.body as TextContent
                            assertEquals(ContentType.Application.Json, body.contentType)
                            val obj = JSON.parseToJsonElement(body.text) as JsonObject
                            assertNotNull(obj["publicKey"])
                            assertNotNull(obj["signature"])
                            respond(
                                content = """{"body":{}}""",
                                status = HttpStatusCode.OK,
                                headers =
                                    headersOf(
                                        HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                                        HttpHeaders.SetCookie to
                                            listOf("FANBOXSESSID=sess-pop; Path=/; Domain=.fanbox.cc; Secure; HttpOnly"),
                                    ),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            val response = service.postInfo("999")

            assertEquals("999", response.body.id)
            assertEquals("Unlocked Post", response.body.title)
            assertEquals(listOf("/post.info", "/pop.createChallenge", "/pop.registerKey", "/post.info"), recordedPaths)
            assertEquals(listOf("FANBOXSESSID=sess-1", "FANBOXSESSID=sess-pop"), postInfoCookies)
            assertEquals("sess-pop", credentialState.value.sessionId)
            assertNotNull(credentialState.value.popPrivateKeyJwk)
            service.close()
        }

    @Test
    fun popSignatureRequiredVerifiesExistingKeyWithoutSendingPublicKey() =
        runTest {
            val initialKey = DefaultFanboxPopCrypto.generateKey()
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = "csrf-1",
                        userId = "42",
                        popPrivateKeyJwk = initialKey.privateKeyJwk,
                    ),
                )
            val paths = mutableListOf<String>()
            var postInfoCalls = 0

            val mockEngine =
                testMockEngine { request ->
                    paths += request.url.encodedPath
                    when (request.url.encodedPath) {
                        "/post.info" -> {
                            postInfoCalls += 1
                            if (postInfoCalls == 1) {
                                respond(
                                    content = """{"error":"pop_signature_required"}""",
                                    status = HttpStatusCode.Forbidden,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            } else {
                                respond(
                                    content =
                                        """{"body":{"post":{"id":"10","title":"Verified",""" +
                                            """"publishedDatetime":"2026-01-01T00:00:00+00:00"}}}""",
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            }
                        }

                        "/pop.createChallenge" -> {
                            respond(
                                content = """{"body":{"challenge":"chal-verify"}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/pop.verifySignature" -> {
                            val body = request.body as TextContent
                            val obj = JSON.parseToJsonElement(body.text).jsonObject
                            assertNull(obj["publicKey"])
                            assertNotNull(obj["signature"])
                            respond(
                                content = """{"body":{}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            val result = service.postInfo("10")

            assertEquals("Verified", result.body.title)
            assertEquals(listOf("/post.info", "/pop.createChallenge", "/pop.verifySignature", "/post.info"), paths)
            assertEquals(initialKey.privateKeyJwk, credentialState.value.popPrivateKeyJwk)
            service.close()
        }

    @Test
    fun popSignatureRejectedFallsBackOnceToRegisterSameKey() =
        runTest {
            val initialKey = DefaultFanboxPopCrypto.generateKey()
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = "csrf-1",
                        userId = "42",
                        popPrivateKeyJwk = initialKey.privateKeyJwk,
                    ),
                )
            val paths = mutableListOf<String>()
            var postInfoCalls = 0

            val mockEngine =
                testMockEngine { request ->
                    paths += request.url.encodedPath
                    when (request.url.encodedPath) {
                        "/post.info" -> {
                            postInfoCalls += 1
                            if (postInfoCalls == 1) {
                                respond(
                                    content = """{"error":"pop_signature_required"}""",
                                    status = HttpStatusCode.Forbidden,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            } else {
                                respond(
                                    content =
                                        """{"body":{"post":{"id":"10","title":"FallbackOK",""" +
                                            """"publishedDatetime":"2026-01-01T00:00:00+00:00"}}}""",
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            }
                        }

                        "/pop.createChallenge" -> {
                            respond(
                                content = """{"body":{"challenge":"chal-fb"}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/pop.verifySignature" -> {
                            respond(
                                content = """{"error":"pop_key_not_found"}""",
                                status = HttpStatusCode.Forbidden,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/pop.registerKey" -> {
                            respond(
                                content = """{"body":{}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            val result = service.postInfo("10")

            assertEquals("FallbackOK", result.body.title)
            assertEquals(
                listOf(
                    "/post.info",
                    "/pop.createChallenge",
                    "/pop.verifySignature",
                    "/pop.createChallenge",
                    "/pop.registerKey",
                    "/post.info",
                ),
                paths,
            )
            assertEquals(initialKey.privateKeyJwk, credentialState.value.popPrivateKeyJwk)
            service.close()
        }

    @Test
    fun popSignatureRequiredWithoutStoredKeyRegistersNewKey() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = "csrf-1",
                        userId = "42",
                        popPrivateKeyJwk = null,
                    ),
                )
            val paths = mutableListOf<String>()
            var postInfoCalls = 0

            val mockEngine =
                testMockEngine { request ->
                    paths += request.url.encodedPath
                    when (request.url.encodedPath) {
                        "/post.info" -> {
                            postInfoCalls += 1
                            if (postInfoCalls == 1) {
                                respond(
                                    content = """{"error":"pop_signature_required"}""",
                                    status = HttpStatusCode.Forbidden,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            } else {
                                respond(
                                    content =
                                        """{"body":{"post":{"id":"11","title":"OK",""" +
                                            """"publishedDatetime":"2026-01-01T00:00:00+00:00"}}}""",
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            }
                        }

                        "/pop.createChallenge" -> {
                            respond(
                                content = """{"body":{"challenge":"c1"}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/pop.registerKey" -> {
                            respond(
                                content = """{"body":{}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            val result = service.postInfo("11")
            assertEquals("OK", result.body.title)
            assertEquals(listOf("/post.info", "/pop.createChallenge", "/pop.registerKey", "/post.info"), paths)
            assertNotNull(credentialState.value.popPrivateKeyJwk)
            service.close()
        }

    @Test
    fun concurrentPopChallengesCoalesceIntoSingleHandshake() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = "csrf-1",
                        userId = "42",
                    ),
                )
            var registerCalls = 0
            var registered = false

            val mockEngine =
                testMockEngine { request ->
                    when (request.url.encodedPath) {
                        "/post.info" -> {
                            if (!registered) {
                                respond(
                                    content = """{"error":"pop_key_registration_required"}""",
                                    status = HttpStatusCode.Forbidden,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            } else {
                                respond(
                                    content =
                                        """{"body":{"post":{"id":"1","title":"Post",""" +
                                            """"publishedDatetime":"2026-01-01T00:00:00+00:00"}}}""",
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            }
                        }

                        "/post.getComments" -> {
                            if (!registered) {
                                respond(
                                    content = """{"error":"pop_key_registration_required"}""",
                                    status = HttpStatusCode.Forbidden,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            } else {
                                respond(
                                    content = """{"body":{"commentList":null}}""",
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            }
                        }

                        "/pop.createChallenge" -> {
                            respond(
                                content = """{"body":{"challenge":"c-concurrent"}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/pop.registerKey" -> {
                            registerCalls += 1
                            registered = true
                            respond(
                                content = """{"body":{}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            val (detail, comments) =
                awaitAll(
                    async { service.postInfo("1") },
                    async { service.getComments("1", 0, 20) },
                )

            assertEquals("Post", (detail as FanboxPostDetailResponse).body.title)
            assertNull((comments as FanboxCommentListResponse).body.commentList)
            assertEquals(1, registerCalls)
            service.close()
        }

    @Test
    fun failedPopEntersCooldownAndSurfacesOriginal403Not401() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = "csrf-1",
                        userId = "42",
                    ),
                )
            val timeSource = TestTimeSource()
            var challengeCalls = 0
            var registerCalls = 0

            val mockEngine =
                testMockEngine { request ->
                    when (request.url.encodedPath) {
                        "/post.info" -> {
                            respond(
                                content = """{"error":"pop_key_registration_required"}""",
                                status = HttpStatusCode.Forbidden,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/pop.createChallenge" -> {
                            challengeCalls += 1
                            respond(
                                content = """{"body":{"challenge":"c-fail"}}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        "/pop.registerKey" -> {
                            registerCalls += 1
                            respond(
                                content = """{"error":"general_error"}""",
                                status = HttpStatusCode.Unauthorized,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine, timeSource)
            val firstError = assertFailsWith<ClientRequestException> { service.postInfo("1") }
            assertEquals(HttpStatusCode.Forbidden, firstError.response.status)
            assertEquals(1, challengeCalls)
            assertEquals(1, registerCalls)

            // Within 60s cooldown: should not call pop.* again
            timeSource += 10.seconds
            val secondError = assertFailsWith<ClientRequestException> { service.postInfo("2") }
            assertEquals(HttpStatusCode.Forbidden, secondError.response.status)
            assertEquals(1, challengeCalls)
            assertEquals(1, registerCalls)

            // Past 60s cooldown: retries pop.* once
            timeSource += 55.seconds
            val thirdError = assertFailsWith<ClientRequestException> { service.postInfo("3") }
            assertEquals(HttpStatusCode.Forbidden, thirdError.response.status)
            assertEquals(2, challengeCalls)
            assertEquals(2, registerCalls)
            service.close()
        }

    @Test
    fun missingCsrfTokenRefreshesFromHomepageBeforePopWithoutRecursion() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = null,
                        userId = "42",
                    ),
                )
            var homepageFetches = 0
            var postInfoCalls = 0
            var challengeCsrf: String? = null

            val mockEngine =
                testMockEngine { request ->
                    when (request.url.host) {
                        "www.fanbox.cc" -> {
                            homepageFetches += 1
                            respond(
                                content =
                                    """<html><head><meta name="metadata" """ +
                                        """content='{"csrfToken":"fresh-csrf","context":{"user":{"userId":"42","name":"Tester"}}}'></head></html>""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                            )
                        }

                        "api.fanbox.cc" -> {
                            when (request.url.encodedPath) {
                                "/post.info" -> {
                                    postInfoCalls += 1
                                    if (postInfoCalls == 1) {
                                        respond(
                                            content = """{"error":"pop_key_registration_required"}""",
                                            status = HttpStatusCode.Forbidden,
                                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                        )
                                    } else {
                                        respond(
                                            content =
                                                """{"body":{"post":{"id":"7","title":"Refreshed",""" +
                                                    """"publishedDatetime":"2026-01-01T00:00:00+00:00"}}}""",
                                            status = HttpStatusCode.OK,
                                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                        )
                                    }
                                }

                                "/pop.createChallenge" -> {
                                    challengeCsrf = request.headers["x-csrf-token"]
                                    respond(
                                        content = """{"body":{"challenge":"c-csrf"}}""",
                                        status = HttpStatusCode.OK,
                                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                    )
                                }

                                "/pop.registerKey" -> {
                                    assertEquals("fresh-csrf", request.headers["x-csrf-token"])
                                    respond(
                                        content = """{"body":{}}""",
                                        status = HttpStatusCode.OK,
                                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                    )
                                }

                                else -> {
                                    error("Unexpected API path: ${request.url.encodedPath}")
                                }
                            }
                        }

                        else -> {
                            error("Unexpected host: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            val result = service.postInfo("7")

            assertEquals("Refreshed", result.body.title)
            assertEquals(1, homepageFetches)
            assertEquals("fresh-csrf", challengeCsrf)
            assertEquals("fresh-csrf", credentialState.value.csrfToken)
            assertNotEquals(null, credentialState.value.popPrivateKeyJwk)
            service.close()
        }

    @Test
    fun loggedOutHomepageDuringPopCsrfRefreshDoesNotCorruptCredentialOrThrowReLogin() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "real-sess",
                        csrfToken = null,
                        userId = "42",
                        name = "Alice",
                        isSupporter = true,
                        isCreator = true,
                    ),
                )
            val mockEngine =
                testMockEngine { request ->
                    when (request.url.host) {
                        "www.fanbox.cc" -> {
                            respond(
                                content =
                                    """<html><head><meta name="metadata" """ +
                                        """content='{"csrfToken":"guest-csrf","context":{"user":{"userId":null,"name":"",""" +
                                        """"isSupporter":false,"isCreator":false}}}'></head></html>""",
                                status = HttpStatusCode.OK,
                                headers =
                                    headersOf(
                                        HttpHeaders.ContentType to listOf(ContentType.Text.Html.toString()),
                                        HttpHeaders.SetCookie to listOf("FANBOXSESSID=guest-sess; Path=/; Domain=.fanbox.cc; Secure"),
                                    ),
                            )
                        }

                        "api.fanbox.cc" -> {
                            respond(
                                content = """{"error":"pop_key_registration_required"}""",
                                status = HttpStatusCode.Forbidden,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected host: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            val error = assertFailsWith<ClientRequestException> { service.postInfo("9") }
            assertEquals(HttpStatusCode.Forbidden, error.response.status)
            assertEquals("real-sess", credentialState.value.sessionId)
            assertNull(credentialState.value.csrfToken)
            assertEquals("Alice", credentialState.value.name)
            assertTrue(credentialState.value.isSupporter)
            assertTrue(credentialState.value.isCreator)
            assertTrue(credentialState.value.cookies.none { it.value == "guest-sess" })
            service.close()
        }

    private fun TestScope.testMockEngine(handler: MockRequestHandler): MockEngine =
        MockEngine(
            MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler(handler)
            },
        )

    private fun createService(
        credentialState: MutableStateFlow<FanboxCredential>,
        engine: MockEngine,
        timeSource: TestTimeSource = TestTimeSource(),
    ): FanboxService =
        FanboxService(
            credentialFlow = credentialState,
            accountKey =
                dev.dimension.flare.model
                    .MicroBlogKey("42", "fanbox.cc"),
            mutateCredential = { transform ->
                val next = transform(credentialState.value) ?: return@FanboxService null
                credentialState.value = next
                next
            },
            httpClientFactory = { config ->
                HttpClient(engine) {
                    install(ContentNegotiation) {
                        nullableFallbackJson(JSON)
                    }
                    config()
                }
            },
            timeSource = timeSource,
        )
}
