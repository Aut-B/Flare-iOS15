package dev.dimension.flare.data.network.xqt

import de.jensklingenberg.ktorfit.Response
import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.data.datasource.xqt.userById
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.xqt.api.UserApi
import dev.dimension.flare.data.network.xqt.api.createUserApi
import dev.dimension.flare.data.network.xqt.model.GetUserByRestId200Response
import dev.dimension.flare.ui.presenter.login.resolveXqtLoginAccount
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class XQTLoginIdentityTest {
    @Test
    fun checkChocolateAndExtractCookieValueHandleFormattingAndBoundaries() {
        assertEquals("abc123", extractCookieValue("ct0=abc123; auth_token=tok456", "ct0"))
        assertEquals("tok456", extractCookieValue("ct0=abc123;auth_token=tok456", "auth_token"))
        assertEquals("\"u=44196397\"", extractCookieValue("twid=\"u=44196397\"; ct0=abc", "twid"))

        assertTrue(XQTService.checkChocolate("ct0=abc123; auth_token=tok456"))
        assertTrue(XQTService.checkChocolate("ct0=abc123;auth_token=tok456"))
        assertFalse(XQTService.checkChocolate("ct0=; auth_token=tok456"))
        assertFalse(XQTService.checkChocolate("my_ct0=abc123; my_auth_token=tok456"))
    }

    @Test
    fun extractTwidUserIdSupportsCookieAndSetCookieFormats() {
        assertEquals("44196397", extractTwidUserId("ct0=a; twid=u%3D44196397; auth_token=b"))
        assertEquals("44196397", extractTwidUserId("twid=u%3d44196397"))
        assertEquals("44196397", extractTwidUserId("""twid="u=44196397""""))
        assertEquals("44196397", extractTwidUserId("twid=u=44196397"))
        assertEquals("44196397", extractTwidUserId("""twid="u%3D44196397""""))

        assertNull(extractTwidUserId("twid=u%3Dabc"))
        assertNull(extractTwidUserId("twid=u%3D"))
        assertNull(extractTwidUserId("twid=44196397"))
        assertNull(extractTwidUserId("other_twid=u%3D44196397"))

        assertEquals(
            "44196397",
            extractTwidUserIdFromSetCookies(
                listOf(
                    "guest_id=v1%3A123; Path=/; Domain=.x.com",
                    "twid=u%3D44196397; Max-Age=31536000; Path=/; Domain=.x.com; Secure",
                ),
            ),
        )
        assertEquals(
            "44196397",
            extractTwidUserIdFromSetCookies(
                listOf(
                    "guest_id=v1%3A123; Expires=Tue, 05 Dec 2028 15:50:12 GMT; Path=/; Domain=.x.com, twid=u%3D44196397; Max-Age=31536000; Path=/; Domain=.x.com; Secure",
                ),
            ),
        )
        assertNull(
            extractTwidUserIdFromSetCookies(
                listOf(
                    "other_twid=u%3D44196397; Path=/",
                    "foo=twid=u%3D44196397; Path=/",
                ),
            ),
        )
    }

    @Test
    fun extractInitialUserIdFromHtmlSupportsXWebAndLegacyPayloads() {
        val xWebHtml =
            """<script>window.__INITIAL_DATA__={"appMetadata":{},"viewerId":"44196397","viewerScreenName":"elonmusk"}</script>"""
        assertEquals("44196397", extractInitialUserIdFromHtml(xWebHtml))

        val loggedOutXWebHtml =
            """<script>window.__INITIAL_DATA__={"appMetadata":{"appEnvironment":"prod"},"featureSwitchPayload":{}}</script>"""
        assertNull(extractInitialUserIdFromHtml(loggedOutXWebHtml))

        val legacyHtml =
            """<script>window.__INITIAL_STATE__={"session":{"user_id":"44196397"}}</script>"""
        assertEquals("44196397", extractInitialUserIdFromHtml(legacyHtml))

        val bothHtml =
            """<script>window.__INITIAL_DATA__={"viewerId":"111","other":{"user_id":"222"}}</script>"""
        assertEquals("111", extractInitialUserIdFromHtml(bothHtml))
    }

    @Test
    fun getInitialUserIdUsesTwidFastPathWithoutNetwork() =
        runTest {
            val cookie = "ct0=abc; auth_token=def; twid=u%3D44196397"
            assertEquals("44196397", XQTService(flowOf(cookie)).getInitialUserId(cookie))
        }

    @Test
    fun resolveXqtLoginAccountSurfacesDiagnosticErrorsAndResolvesUser() =
        runTest {
            var status = HttpStatusCode.OK
            var body = """{"data":{"user":{"result":{"__typename":"User","rest_id":"44196397"}}}}"""
            val client =
                HttpClient(MockEngine { respond(body, status, headersOf(HttpHeaders.ContentType, "application/json")) }) {
                    install(ContentNegotiation) { nullableFallbackJson(XQT_JSON) }
                }
            val api: UserApi =
                ktorfit {
                    baseUrl("https://example.com/")
                    httpClient(client)
                    converterFactories(ResponseConverterFactory())
                }.createUserApi()

            try {
                for (missingId in listOf(null, "", "   ")) {
                    val missingError =
                        assertFailsWith<IllegalStateException> {
                            resolveXqtLoginAccount(
                                getInitialUserId = { missingId },
                                fetchUserById = { api.userById(it) },
                            )
                        }
                    assertContains(missingError.message.orEmpty(), "Could not determine X user ID")
                }

                status = HttpStatusCode.NotFound
                val notFoundError =
                    assertFailsWith<IllegalStateException> {
                        resolveXqtLoginAccount(
                            getInitialUserId = { "44196397" },
                            fetchUserById = { api.userById(it) },
                        )
                    }
                assertContains(notFoundError.message.orEmpty(), "HTTP 404")

                status = HttpStatusCode.TooManyRequests
                val rateLimitHttpError =
                    assertFailsWith<IllegalStateException> {
                        resolveXqtLoginAccount(
                            getInitialUserId = { "44196397" },
                            fetchUserById = { api.userById(it) },
                        )
                    }
                assertContains(rateLimitHttpError.message.orEmpty(), "HTTP 429")

                status = HttpStatusCode.OK
                body = "{}"
                val rawOkResponse = client.get("https://example.com/")
                val emptyBodyError =
                    assertFailsWith<IllegalStateException> {
                        resolveXqtLoginAccount(
                            getInitialUserId = { "44196397" },
                            fetchUserById = {
                                @Suppress("UNCHECKED_CAST")
                                (Response.success(null, rawOkResponse) as Response<GetUserByRestId200Response>)
                            },
                        )
                    }
                assertContains(emptyBodyError.message.orEmpty(), "empty account profile response")

                body = """{"data":{"user":{}},"errors":[{"message":"Rate limit exceeded"}]}"""
                val apiError =
                    assertFailsWith<IllegalStateException> {
                        resolveXqtLoginAccount(
                            getInitialUserId = { "44196397" },
                            fetchUserById = { api.userById(it) },
                        )
                    }
                assertContains(apiError.message.orEmpty(), "Rate limit exceeded")

                body = """{"data":{"user":{}}}"""
                val missingUserError =
                    assertFailsWith<IllegalStateException> {
                        resolveXqtLoginAccount(
                            getInitialUserId = { "44196397" },
                            fetchUserById = { api.userById(it) },
                        )
                    }
                assertContains(missingUserError.message.orEmpty(), "no user profile")

                body = """{"data":{"user":{"result":{"__typename":"UserUnavailable","reason":"Suspended","message":"Account suspended"}}}}"""
                val unavailableError =
                    assertFailsWith<IllegalStateException> {
                        resolveXqtLoginAccount(
                            getInitialUserId = { "44196397" },
                            fetchUserById = { api.userById(it) },
                        )
                    }
                assertContains(unavailableError.message.orEmpty(), "Account suspended")

                body = """{"data":{"user":{"result":{"__typename":"UserUnavailable","reason":"Suspended","message":"   "}}}}"""
                val blankUnavailableError =
                    assertFailsWith<IllegalStateException> {
                        resolveXqtLoginAccount(
                            getInitialUserId = { "44196397" },
                            fetchUserById = { api.userById(it) },
                        )
                    }
                assertContains(blankUnavailableError.message.orEmpty(), "Suspended")

                body = """{"data":{"user":{"result":{"__typename":"User","rest_id":"44196397"}}},"errors":[{"message":"Non-fatal warning"}]}"""
                val user =
                    resolveXqtLoginAccount(
                        getInitialUserId = { "44196397" },
                        fetchUserById = { api.userById(it) },
                    )
                assertEquals("44196397", user.restId)
            } finally {
                client.close()
            }
        }
}
