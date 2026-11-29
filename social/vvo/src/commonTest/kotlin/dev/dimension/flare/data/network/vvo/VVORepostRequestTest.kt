package dev.dimension.flare.data.network.vvo

import dev.dimension.flare.data.datasource.vvo.toVvoPicId
import dev.dimension.flare.data.platform.VVoCredential
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * 微博转发请求对齐回归（W01 证据 A/B 级）。
 *
 * 公开转发只发 `{id, content, st, mid}`，`mid` 必须等于原微博 id；
 * 无附件时不发 `picId`。
 *
 * 2026-11-29 更新：此前断言 UA / X-Requested-With / MWeibo-Pwa 必须为 null，
 * 导致转发请求与官方网页端 ajax 形态不符（服务端疑似据此判异常→「操作频繁」）。
 * 现按 m.weibo.cn 公开的标准 ajax 形态补齐这三个头 + `Origin`，并追加
 * 全局 `_T_WM` 防刷 cookie（按小时算）与转发请求的 `XSRF-TOKEN=st` cookie。
 * `_s` 签名与 `from` 无公开算法/真机报文，仍未硬编。
 * 注意：本测试只校验请求形态，不代表真机已消除「操作频繁」，需用户连转验证。
 */
class VVORepostRequestTest {
    @Test
    fun repostUsesOfficialEndpointAndOnlyOriginalStatusId() =
        runTest {
            var request: RepostRequest? = null
            val service = repostService { request = it.toRepostRequest() }

            service.repostStatus(
                id = "original-status-id",
                content = "hello #weibo#",
                st = "st-value",
            )

            val captured = requireNotNull(request)
            assertEquals(HttpMethod.Post, captured.method)
            assertEquals("https", captured.protocol)
            assertEquals("m.weibo.cn", captured.host)
            assertEquals("/api/statuses/repost", captured.path)
            assertEquals("x-www-form-urlencoded", captured.contentSubtype)
            assertEquals(setOf("id", "content", "st", "mid"), captured.form.names())
            assertEquals("original-status-id", captured.form["id"])
            assertEquals("original-status-id", captured.form["mid"])
            assertEquals("hello #weibo#", captured.form["content"])
            assertEquals("st-value", captured.form["st"])
            assertNull(captured.form["visible"])
            assertNull(captured.form["picId"])
        }

    @Test
    fun repostHeadersOnlyCarrySessionAndEvidenceBackedValues() =
        runTest {
            var headers: Headers? = null
            val service = repostService { headers = it.headers }

            service.repostStatus(
                id = "original-status-id",
                content = "hello",
                st = "st-value",
            )

            val captured = requireNotNull(headers)
            assertEquals("st-value", captured["X-Xsrf-Token"])
            // 全局 VVOHeaderPlugin 在会话 cookie 后追加按小时变化的 _T_WM 防刷 cookie。
            val cookie = requireNotNull(captured[HttpHeaders.Cookie])
            kotlin.test.assertTrue(cookie.contains("MLOGIN=1; SUB=test-sub"), cookie)
            kotlin.test.assertTrue(cookie.contains("_T_WM="), cookie)
            assertEquals("https://m.weibo.cn/", captured["Referer"])
            assertEquals(
                "Mozilla/5.0 (iPhone; CPU iPhone OS 15_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.0 Mobile/15E148 Safari/604.1",
                captured[HttpHeaders.UserAgent],
            )
            assertEquals("XMLHttpRequest", captured["X-Requested-With"])
            assertEquals("1", captured["MWeibo-Pwa"])
            assertEquals("https://m.weibo.cn", captured["Origin"])
        }

    @Test
    fun repostWithAttachmentsSendsJoinedPicId() =
        runTest {
            var form: Parameters? = null
            val service = repostService { form = it.toRepostRequest().form }

            service.repostStatus(
                id = "original-status-id",
                content = "hello",
                st = "st-value",
                picId = listOf("100", "200").toVvoPicId(),
            )

            assertEquals("100,200", requireNotNull(form)["picId"])
        }

    @Test
    fun repostMergesXsrfTokenIntoCookie() =
        runTest {
            var headers: Headers? = null
            val service = repostService { headers = it.headers }

            service.repostStatus(
                id = "original-status-id",
                content = "hello",
                st = "st-value",
                extraCookie = "XSRF-TOKEN=st-value",
            )

            val cookie = requireNotNull(requireNotNull(headers)[HttpHeaders.Cookie])
            kotlin.test.assertTrue(cookie.contains("XSRF-TOKEN=st-value"), cookie)
            kotlin.test.assertTrue(cookie.contains("_T_WM="), cookie)
        }

    @Test
    fun emptyMediaListMapsToNullPicId() {
        assertNull(emptyList<String>().toVvoPicId())
        assertEquals("100,200", listOf("100", "200").toVvoPicId())
    }

    private fun repostService(
        onRepost: (HttpRequestData) -> Unit,
    ): VVOService =
        VVOService(
            credentialFlow = flowOf(VVoCredential(chocolate = "MLOGIN=1; SUB=test-sub")),
            httpClientFactory = mockHttpClientFactory { request ->
                onRepost(request)
                respond(
                    content = """{"ok":1,"data":{"id":"reposted"}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                )
            },
        )

    private fun mockHttpClientFactory(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): (HttpClientConfig<*>.() -> Unit) -> HttpClient =
        { config ->
            HttpClient(
                MockEngine { request ->
                    handler(request)
                },
            ) {
                config.invoke(this)
            }
        }
}

private data class RepostRequest(
    val method: HttpMethod,
    val protocol: String,
    val host: String,
    val path: String,
    val contentSubtype: String?,
    val form: Parameters,
    val headers: Headers,
)

private fun HttpRequestData.toRepostRequest(): RepostRequest {
    val form = assertIs<FormDataContent>(body).formData
    return RepostRequest(
        method = method,
        protocol = url.protocol.name,
        host = url.host,
        path = url.encodedPath,
        contentSubtype = body.contentType?.contentSubtype,
        form = form,
        headers = headers,
    )
}
