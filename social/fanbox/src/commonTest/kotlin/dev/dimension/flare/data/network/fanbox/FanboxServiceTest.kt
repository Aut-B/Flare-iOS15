package dev.dimension.flare.data.network.fanbox

import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.platform.FANBOX_PLATFORM_ID
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.data.repository.RequireReLoginException
import dev.dimension.flare.model.MicroBlogKey
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FanboxServiceTest {
    private val accountKey = MicroBlogKey(id = "42", host = "fanbox.cc")

    @Test
    fun writeRequestsSendJsonContentTypeAndHandleStaleCsrfRetry() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = "stale-csrf",
                        userId = "42",
                        userAgent = "CustomUA/2.0",
                    ),
                )
            var likeCalls = 0
            val likeCsrfHeaders = mutableListOf<String>()

            val mockEngine =
                MockEngine { request ->
                    assertEquals(1, request.headers.getAll(HttpHeaders.UserAgent)?.size)
                    assertEquals("CustomUA/2.0", request.headers[HttpHeaders.UserAgent])
                    assertEquals(1, request.headers.getAll(HttpHeaders.Accept)?.size)
                    val expectedAccept =
                        if (request.url.host == "www.fanbox.cc") {
                            "text/html,*/*"
                        } else {
                            "application/json, text/plain, */*"
                        }
                    assertEquals(expectedAccept, request.headers[HttpHeaders.Accept])
                    when (request.url.host) {
                        "www.fanbox.cc" -> {
                            respond(
                                content =
                                    """<html><head><meta name="metadata" """ +
                                        """content='{"csrfToken":"fresh-csrf","context":{"user":{"userId":"42","name":"Tester"}}}'></head></html>""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                            )
                        }

                        "api.fanbox.cc" -> {
                            assertEquals("/post.likePost", request.url.encodedPath)
                            assertEquals(HttpMethod.Post, request.method)
                            val body = request.body as TextContent
                            assertEquals(ContentType.Application.Json, body.contentType)
                            assertEquals("""{"postId":"123"}""", body.text)
                            likeCalls += 1
                            likeCsrfHeaders += request.headers["x-csrf-token"].orEmpty()
                            if (likeCalls == 1) {
                                respond(
                                    content = """{"error":"invalid_csrf_token"}""",
                                    status = HttpStatusCode.Forbidden,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            } else {
                                respond(
                                    content = """{"body":null}""",
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            }
                        }

                        else -> {
                            error("Unexpected URL: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            service.likePostWithCsrf("123")

            assertEquals(listOf("stale-csrf", "fresh-csrf"), likeCsrfHeaders)
            assertEquals("fresh-csrf", credentialState.value.csrfToken)
            service.close()
        }

    @Test
    fun followAndUnfollowTreatAlreadyApplied400AsSuccessAndDoNotRefreshCsrf() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-1",
                        csrfToken = "csrf-1",
                        userId = "42",
                    ),
                )
            var homepageCalls = 0
            val mockEngine =
                MockEngine { request ->
                    if (request.url.host == "www.fanbox.cc") {
                        homepageCalls += 1
                        error("Should not refresh CSRF on follow_failure")
                    }
                    val body = request.body as TextContent
                    assertEquals(ContentType.Application.Json, body.contentType)
                    when (request.url.encodedPath) {
                        "/follow.create" -> {
                            when {
                                body.text.contains("u1") -> {
                                    respond(
                                        content = """{"error":"follow_failure","body":{"type":"follow_already_created"}}""",
                                        status = HttpStatusCode.BadRequest,
                                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                    )
                                }

                                body.text.contains("u2") -> {
                                    respond(
                                        content = """{"error":"follow_failure","body":{"type":"already_followed"}}""",
                                        status = HttpStatusCode.BadRequest,
                                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                    )
                                }

                                body.text.contains("u5") -> {
                                    respond(
                                        content = """{"error":"follow_already_created"}""",
                                        status = HttpStatusCode.BadRequest,
                                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                    )
                                }

                                else -> {
                                    respond(
                                        content = """{"error":"follow_failure","body":{"type":"limit_reached"}}""",
                                        status = HttpStatusCode.BadRequest,
                                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                    )
                                }
                            }
                        }

                        "/follow.delete" -> {
                            respond(
                                content = """{"error":"follow_failure","body":{"type":"follow_already_deleted"}}""",
                                status = HttpStatusCode.BadRequest,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        else -> {
                            error("Unexpected path: ${request.url.encodedPath}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            service.followCreatorWithCsrf("u1")
            service.followCreatorWithCsrf("u2")
            service.followCreatorWithCsrf("u5")
            service.unfollowCreatorWithCsrf("u3")

            val limitError = assertFailsWith<ClientRequestException> { service.followCreatorWithCsrf("u4") }
            assertEquals(HttpStatusCode.BadRequest, limitError.response.status)
            assertEquals(0, homepageCalls)
            service.close()
        }

    @Test
    fun unauthorizedMapsToRequireReLoginWithoutOverwritingSessionCookie() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "real-sess",
                        csrfToken = "csrf-1",
                        userId = "42",
                    ),
                )

            val mockEngine =
                MockEngine {
                    respond(
                        content = """{"error":"general_error"}""",
                        status = HttpStatusCode.Unauthorized,
                        headers =
                            headersOf(
                                HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                                HttpHeaders.SetCookie to listOf("FANBOXSESSID=guest-sess; Path=/; Domain=.fanbox.cc; Secure"),
                            ),
                    )
                }

            val service = createService(credentialState, mockEngine)
            val exception = assertFailsWith<RequireReLoginException> { service.postInfo("1") }
            assertEquals(accountKey, exception.accountKey)
            assertEquals(FANBOX_PLATFORM_ID, exception.platformId)
            assertEquals("real-sess", credentialState.value.sessionId)
            service.close()
        }

    @Test
    fun forceRefresh401RefreshesSessionAndRetriesOnce() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "old-sess",
                        csrfToken = "old-csrf",
                        userId = "42",
                    ),
                )
            var postInfoCalls = 0
            val seenCookies = mutableListOf<String>()

            val mockEngine =
                MockEngine { request ->
                    when (request.url.host) {
                        "www.fanbox.cc" -> {
                            respond(
                                content =
                                    """<html><head><meta name="metadata" """ +
                                        """content='{"csrfToken":"new-csrf","context":{"user":{"userId":"42","name":"Tester"}}}'></head></html>""",
                                status = HttpStatusCode.OK,
                                headers =
                                    headersOf(
                                        HttpHeaders.ContentType to listOf(ContentType.Text.Html.toString()),
                                        HttpHeaders.SetCookie to listOf("FANBOXSESSID=refreshed-sess; Path=/; Domain=.fanbox.cc; Secure"),
                                    ),
                            )
                        }

                        "api.fanbox.cc" -> {
                            postInfoCalls += 1
                            seenCookies += request.headers[HttpHeaders.Cookie].orEmpty()
                            if (postInfoCalls == 1) {
                                respond(
                                    content = """{"error":"force_refresh"}""",
                                    status = HttpStatusCode.Unauthorized,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            } else {
                                respond(
                                    content =
                                        """{"body":{"post":{"id":"5","title":"AfterRefresh",""" +
                                            """"publishedDatetime":"2026-01-01T00:00:00+00:00"}}}""",
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                                )
                            }
                        }

                        else -> {
                            error("Unexpected host: ${request.url}")
                        }
                    }
                }

            val service = createService(credentialState, mockEngine)
            val result = service.postInfo("5")
            assertEquals("AfterRefresh", result.body.title)
            assertEquals(listOf("FANBOXSESSID=old-sess", "FANBOXSESSID=refreshed-sess"), seenCookies)
            assertEquals("new-csrf", credentialState.value.csrfToken)
            assertEquals("refreshed-sess", credentialState.value.sessionId)
            service.close()
        }

    @Test
    fun authenticatedMetadataReturningNullUserThrowsRequireReLoginWithoutGuestOverwrite() =
        runTest {
            val credentialState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "expired-sess",
                        csrfToken = null,
                        userId = "42",
                    ),
                )
            val mockEngine =
                MockEngine {
                    respond(
                        content =
                            """<html><head><meta name="metadata" """ +
                                """content='{"csrfToken":"guest-csrf","context":{"user":{"userId":null,"name":""}}}'></head></html>""",
                        status = HttpStatusCode.OK,
                        headers =
                            headersOf(
                                HttpHeaders.ContentType to listOf(ContentType.Text.Html.toString()),
                                HttpHeaders.SetCookie to listOf("FANBOXSESSID=guest-sess; Path=/; Domain=.fanbox.cc; Secure"),
                            ),
                    )
                }

            val service = createService(credentialState, mockEngine)
            assertFailsWith<RequireReLoginException> { service.credentialWithCsrf() }
            assertFalse(credentialState.value.csrfToken == "guest-csrf")
            assertEquals("expired-sess", credentialState.value.sessionId)
            assertTrue(credentialState.value.cookies.none { it.value == "guest-sess" })
            service.close()
        }

    @Test
    fun noopMutateCredentialUsesLatestDbSnapshotInsteadOfStaleCache() =
        runTest {
            val dbState =
                MutableStateFlow(
                    FanboxCredential(
                        sessionId = "sess-v1",
                        csrfToken = "csrf-1",
                        userId = "42",
                    ),
                )
            val seenCookies = mutableListOf<String>()
            var callCount = 0
            val engine =
                MockEngine { request ->
                    callCount += 1
                    seenCookies += request.headers[HttpHeaders.Cookie].orEmpty()
                    val header =
                        if (callCount == 1) {
                            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                        } else {
                            headersOf(
                                HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                                HttpHeaders.SetCookie to listOf("FANBOXSESSID=sess-v2; Path=/; Domain=.fanbox.cc; Secure; HttpOnly"),
                            )
                        }
                    respond(
                        content = """{"body":{"post":{"id":"$callCount","title":"OK","publishedDatetime":"2026-01-01T00:00:00+00:00"}}}""",
                        status = HttpStatusCode.OK,
                        headers = header,
                    )
                }
            val service =
                FanboxService(
                    credentialFlow = dbState,
                    accountKey = accountKey,
                    mutateCredential = { transform ->
                        val next = transform(dbState.value) ?: return@FanboxService null
                        dbState.value = next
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
                )

            service.postInfo("1")
            // DB now holds sess-v2 with matching stored cookie, so Set-Cookie becomes a no-op (transform returns null)
            dbState.value =
                FanboxCookieJar
                    .fromRawCookieHeader("FANBOXSESSID=sess-v2")
                    .applyToCredential(dbState.value.copy(sessionId = "sess-v2"))
            service.postInfo("2")
            service.postInfo("3")
            assertEquals("FANBOXSESSID=sess-v2", seenCookies.last())
            assertEquals("sess-v2", service.currentCredential().sessionId)
            service.close()
        }

    private fun createService(
        credentialState: MutableStateFlow<FanboxCredential>,
        engine: MockEngine,
    ): FanboxService =
        FanboxService(
            credentialFlow = credentialState,
            accountKey = accountKey,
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
        )
}
