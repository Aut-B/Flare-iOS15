package dev.dimension.flare.data.network.xqt

import dev.dimension.flare.common.Locale
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.ktorClient
import dev.dimension.flare.data.network.ktorfit
import dev.dimension.flare.data.network.xqt.api.CardsApi
import dev.dimension.flare.data.network.xqt.api.DefaultApi
import dev.dimension.flare.data.network.xqt.api.HomeTimelineApi
import dev.dimension.flare.data.network.xqt.api.ListsApi
import dev.dimension.flare.data.network.xqt.api.MediaApi
import dev.dimension.flare.data.network.xqt.api.OtherApi
import dev.dimension.flare.data.network.xqt.api.PinnableTimelineApi
import dev.dimension.flare.data.network.xqt.api.PostApi
import dev.dimension.flare.data.network.xqt.api.TweetApi
import dev.dimension.flare.data.network.xqt.api.UserApi
import dev.dimension.flare.data.network.xqt.api.UserListApi
import dev.dimension.flare.data.network.xqt.api.V11GetApi
import dev.dimension.flare.data.network.xqt.api.V11PostApi
import dev.dimension.flare.data.network.xqt.api.V20GetApi
import dev.dimension.flare.data.network.xqt.api.VDmPostJsonPostApi
import dev.dimension.flare.data.network.xqt.api.createCardsApi
import dev.dimension.flare.data.network.xqt.api.createDefaultApi
import dev.dimension.flare.data.network.xqt.api.createHomeTimelineApi
import dev.dimension.flare.data.network.xqt.api.createListsApi
import dev.dimension.flare.data.network.xqt.api.createMediaApi
import dev.dimension.flare.data.network.xqt.api.createOtherApi
import dev.dimension.flare.data.network.xqt.api.createPinnableTimelineApi
import dev.dimension.flare.data.network.xqt.api.createPostApi
import dev.dimension.flare.data.network.xqt.api.createTweetApi
import dev.dimension.flare.data.network.xqt.api.createUserApi
import dev.dimension.flare.data.network.xqt.api.createUserListApi
import dev.dimension.flare.data.network.xqt.api.createV11GetApi
import dev.dimension.flare.data.network.xqt.api.createV11PostApi
import dev.dimension.flare.data.network.xqt.api.createV20GetApi
import dev.dimension.flare.data.network.xqt.api.createVDmPostJsonPostApi
import dev.dimension.flare.data.network.xqt.elonmusk114514.ElonMusk1145141919810
import dev.dimension.flare.data.platform.XQT_PLATFORM_ID
import dev.dimension.flare.data.repository.LoginExpiredException
import dev.dimension.flare.data.translation.canonicalTranslationLanguage
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.xqtHost
import io.ktor.client.call.body
import io.ktor.client.plugins.BrowserUserAgent
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.accept
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

// private val baseUrl = "https://$xqtHost/i/api/"
private val baseUrl = "https://api.$xqtHost/"
private val uploadUrl = "https://upload.$xqtHost/i/"
private val token =
    "AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA"

private fun config(
    url: String = baseUrl,
    accountKey: MicroBlogKey? = null,
    chocolateFlow: Flow<String>? = null,
    validateStatus: Boolean = false,
) = ktorfit(url, json = XQT_JSON, proxy = ProxyRef.forAccount(accountKey)) {
    expectSuccess = validateStatus
    install(XQTHeaderPlugin) {
        this.chocolateFlow = chocolateFlow
        this.accountKey = accountKey
    }
}

internal class XQTService(
    private val chocolateFlow: Flow<String>? = null,
    private val accountKey: MicroBlogKey? = null,
) : DefaultApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createDefaultApi(),
    OtherApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createOtherApi(),
    PinnableTimelineApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createPinnableTimelineApi(),
    PostApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createPostApi(),
    TweetApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createTweetApi(),
    HomeTimelineApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createHomeTimelineApi(),
    UserApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createUserApi(),
    UserListApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createUserListApi(),
    V11GetApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createV11GetApi(),
    V11PostApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createV11PostApi(),
    V20GetApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createV20GetApi(),
    MediaApi by config(
        url = uploadUrl,
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
        validateStatus = true,
    ).createMediaApi(),
    CardsApi by config(
        url = "https://caps.$xqtHost/",
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createCardsApi(),
    ListsApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createListsApi(),
    VDmPostJsonPostApi by config(
        accountKey = accountKey,
        chocolateFlow = chocolateFlow,
    ).createVDmPostJsonPostApi() {
    companion object {
        fun checkChocolate(value: String) =
            extractCookieValue(value, "ct0") != null && extractCookieValue(value, "auth_token") != null
    }

    suspend fun getInitialUserId(chocolate: String): String? {
        extractTwidUserId(chocolate)?.let { return it }
        val client =
            ktorClient(ProxyRef.forAccount(accountKey)) {
                BrowserUserAgent()
                defaultRequest {
                    headers {
                        append("Cookie", chocolate)
                        append("sec-fetch-dest", "document")
                        append("sec-fetch-mode", "navigate")
                        append("sec-fetch-site", "cross-site")
                        append("sec-gpc", "1")
                        append("upgrade-insecure-requests", "1")
                        append("accept-language", Locale.language.ifBlank { "en" })
                        append("dnt", "1")
                        append("host", "x" + ".com")
                    }
                    accept(ContentType.Text.Html)
                }
            }
        return try {
            val httpResponse = client.get("https://" + "x" + ".com" + "/home")
            extractTwidUserIdFromSetCookies(httpResponse.headers.getAll(HttpHeaders.SetCookie).orEmpty())
                ?: extractInitialUserIdFromHtml(httpResponse.bodyAsText())
        } finally {
            client.close()
            client.engine.close()
        }
    }
}

private val TWID_USER_ID_REGEX = Regex("""^"?u(?:=|%3[dD])([0-9]+)"?$""")
private val SET_COOKIE_TWID_USER_ID_REGEX = Regex("""(?:^|,\s*)twid=("?u(?:=|%3[dD])([0-9]+)"?)(?=\s*(?:;|,|$))""")
private val INITIAL_DATA_VIEWER_ID_REGEX = Regex(""""viewerId"\s*:\s*"([0-9]+)"""")
private val LEGACY_USER_ID_REGEX = Regex(""""user_id"\s*:\s*"([0-9]+)"""")

internal fun extractCookieValue(
    cookieHeader: String,
    name: String,
): String? =
    cookieHeader
        .split(';')
        .firstNotNullOfOrNull { segment ->
            val trimmed = segment.trim()
            val separatorIndex = trimmed.indexOf('=')
            if (separatorIndex <= 0) {
                return@firstNotNullOfOrNull null
            }
            val cookieName = trimmed.substring(0, separatorIndex).trim()
            if (cookieName != name) {
                return@firstNotNullOfOrNull null
            }
            trimmed.substring(separatorIndex + 1).trim().takeIf(String::isNotEmpty)
        }

internal fun extractTwidUserId(chocolate: String): String? {
    val twid = extractCookieValue(chocolate, "twid") ?: return null
    return TWID_USER_ID_REGEX.matchEntire(twid)?.groupValues?.get(1)
}

internal fun extractTwidUserIdFromSetCookies(setCookies: List<String>): String? =
    setCookies.firstNotNullOfOrNull { header ->
        SET_COOKIE_TWID_USER_ID_REGEX.find(header)?.groupValues?.get(2)
    }

internal fun extractInitialUserIdFromHtml(html: String): String? =
    INITIAL_DATA_VIEWER_ID_REGEX.find(html)?.groupValues?.get(1)
        ?: LEGACY_USER_ID_REGEX.find(html)?.groupValues?.get(1)

private class XQTHeaderConfig {
    var chocolateFlow: Flow<String>? = null
    var accountKey: MicroBlogKey? = null
}

private val XQTHeaderPlugin =
    createClientPlugin("XQTHeaderPlugin", ::XQTHeaderConfig) {
        val chocolateFlow = pluginConfig.chocolateFlow
        val accountKey = pluginConfig.accountKey
        onRequest { request, body ->
            val elonMusk1145141919810 =
                runCatching {
                    ElonMusk1145141919810.senpaiSukissu(
                        method = request.method.value,
                        path = request.url.encodedPath,
                        proxy = ProxyRef.forAccount(accountKey),
                    )
                }.getOrNull()
            val chocolate = chocolateFlow?.firstOrNull()
            request.headers {
                append("Authorization", "Bearer $token")
                append("x-twitter-client-language", xTwitterClientLanguage(Locale.language))
                append(
                    "Sec-Ch-Ua",
                    "\"Chromium\";v=\"116\", \"Not)A;Brand\";v=\"24\", \"Google Chrome\";v=\"116\"",
                )
                append("Sec-Ch-Ua-Mobile", "?0")
                append("Sec-Fetch-Dest", "empty")
                append("Sec-Fetch-Mode", "cors")
                append("Sec-Fetch-Site", "same-origin")
                append("Sec-Ch-Ua-Platform", "\"Windows\"")
                append(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/112.0.0.0 Safari/537.36",
                )
                if (chocolate != null) {
                    if (elonMusk1145141919810 != null) {
                        append(
                            "x-client-transaction-id",
                            elonMusk1145141919810,
                        )
                    }
                    val guestToken = extractCookieValue(chocolate, "gt")
                    val csrfToken = extractCookieValue(chocolate, "ct0")
                    if (guestToken != null) {
                        append("x-guest-token", guestToken)
                    }
                    if (csrfToken != null) {
                        append("x-twitter-active-user", "yes")
                        append("x-twitter-auth-type", "OAuth2Session")
                        append("x-csrf-token", csrfToken)
                    }
                    append("Cookie", chocolate)
                }
            }
        }
        onResponse { response ->
            val error =
                runCatching {
                    val bodyJson = response.body<JsonObject>()
                    bodyJson["errors"]
                        ?.jsonArray
                        ?.firstOrNull()
                        ?.jsonObject
                        ?.get("code")
                        ?.jsonPrimitive
                        ?.longOrNull
                }.getOrNull()
            if ((error == 215L || response.status == HttpStatusCode.Forbidden) && accountKey != null) {
                throw LoginExpiredException(
                    accountKey,
                    XQT_PLATFORM_ID,
                )
            }
        }
    }

internal fun xTwitterClientLanguage(locale: String): String {
    val normalized = locale.trim().replace('_', '-')
    if (normalized.equals("en-GB", ignoreCase = true)) {
        return "en-GB"
    }
    return when (val language = canonicalTranslationLanguage(normalized)) {
        "zh", "zh-hans" -> "zh-cn"
        "zh-hant" -> "zh-tw"
        "ms" -> "msa"
        "nb", "nn", "no" -> "no"
        "fil", "tl" -> "tl"
        null, "und" -> "en"
        else -> language
    }
}
