package dev.dimension.flare.data.network.vvo

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.appendMedia
import dev.dimension.flare.data.network.ktorClient
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.vvo.api.ConfigApi
import dev.dimension.flare.data.network.vvo.api.StatusApi
import dev.dimension.flare.data.network.vvo.api.VVO_MOBILE_UA
import dev.dimension.flare.data.network.vvo.api.TimelineApi
import dev.dimension.flare.data.network.vvo.api.UserApi
import dev.dimension.flare.data.network.vvo.api.createConfigApi
import dev.dimension.flare.data.network.vvo.api.createStatusApi
import dev.dimension.flare.data.network.vvo.api.createTimelineApi
import dev.dimension.flare.data.network.vvo.api.createUserApi
import dev.dimension.flare.data.network.vvo.model.Config
import dev.dimension.flare.data.network.vvo.model.EmojiData
import dev.dimension.flare.data.network.vvo.model.Status
import dev.dimension.flare.data.network.vvo.model.UploadResponse
import dev.dimension.flare.data.network.vvo.model.VVOResponse
import dev.dimension.flare.data.platform.VVoCredential
import dev.dimension.flare.model.vvoHost
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.append
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.encodedPath
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.takeFrom
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private val baseUrl = "https://$vvoHost/"

// SUB rotates well before the ALF session window ends, so refresh proactively
// while the app is in use instead of waiting a full day.
private val chocolateRefreshInterval = 6.hours
private val defaultConfigLoginRetryDelay = 500.milliseconds
private const val CONFIG_LOGIN_RETRY_LIMIT = 5

// m.weibo.cn bounces an expired SUB through passport.weibo.cn to re-sign it.
private const val REFRESH_REDIRECT_LIMIT = 5

private typealias VVOHttpClientFactory = (HttpClientConfig<*>.() -> Unit) -> HttpClient

private fun vvoKtorfit(
    url: String = baseUrl,
    chocolateProvider: suspend () -> String?,
    httpClientFactory: VVOHttpClientFactory,
) = de.jensklingenberg.ktorfit.ktorfit {
    baseUrl(url)
    httpClient(
        httpClientFactory {
            install(ContentNegotiation) {
                nullableFallbackJson(JSON)
            }
            // 微博风控/频控（如 getIndex 返回 HTTP 432、ContentType null、体非 JSON）时，
            // 在反序列化前拦截并抛可展示的人话错误，避免崩成 `Expected ... 'tjl' but was 's3i'`。
            install(VVOBlockPlugin)
            install(VVOHeaderPlugin) {
                this.chocolateProvider = chocolateProvider
            }
        },
    )
    converterFactories(
        VVOResponseConverterFactory(),
        ResponseConverterFactory(),
    )
}

private class VVOApis(
    chocolateProvider: suspend () -> String?,
    httpClientFactory: VVOHttpClientFactory,
) {
    private val ktorfit =
        vvoKtorfit(
            chocolateProvider = chocolateProvider,
            httpClientFactory = httpClientFactory,
        )
    val timelineApi: TimelineApi = ktorfit.createTimelineApi()
    val userApi: UserApi = ktorfit.createUserApi()
    val configApi: ConfigApi = ktorfit.createConfigApi()
    val statusApi: StatusApi = ktorfit.createStatusApi()
}

internal class VVOService private constructor(
    private val credentialFlow: Flow<VVoCredential>,
    private val refreshCookieWhenStale: Boolean,
    private val configLoginRetryDelay: Duration,
    private val onCredentialRefreshed: suspend (VVoCredential) -> Unit,
    private val httpClientFactory: VVOHttpClientFactory,
    private val apis: VVOApis,
) : TimelineApi by apis.timelineApi,
    UserApi by apis.userApi,
    ConfigApi by apis.configApi,
    StatusApi by apis.statusApi {
    constructor(
        credentialFlow: Flow<VVoCredential>,
        refreshCookieWhenStale: Boolean = false,
        configLoginRetryDelay: Duration = defaultConfigLoginRetryDelay,
        onCredentialRefreshed: suspend (VVoCredential) -> Unit = {},
        proxy: ProxyRef = ProxyRef.Global,
        httpClientFactory: (HttpClientConfig<*>.() -> Unit) -> HttpClient = { ktorClient(proxy, it) },
    ) : this(
        credentialFlow = credentialFlow,
        refreshCookieWhenStale = refreshCookieWhenStale,
        configLoginRetryDelay = configLoginRetryDelay,
        onCredentialRefreshed = onCredentialRefreshed,
        httpClientFactory = httpClientFactory,
        apis =
            VVOApis(
                chocolateProvider = { credentialFlow.firstOrNull()?.chocolate },
                httpClientFactory = httpClientFactory,
            ),
    )

    private val refreshMutex = Mutex()

    companion object {
        fun checkChocolates(chocolate: String): Boolean =
            chocolate
                .split(';')
                .mapNotNull { it.toCookiePairOrNull() }
                .toMap()
                .let {
                    it.containsKey("MLOGIN") && it["MLOGIN"] == "1"
                }
    }

    override suspend fun config(): VVOResponse<Config> {
        val refreshedCredential = refreshChocolateIfNeeded()
        var requestCredential = refreshedCredential ?: currentCredential()

        var response = configApi(refreshedCredential).config()
        if (response.data?.login == true) {
            return response
        }

        repeat(CONFIG_LOGIN_RETRY_LIMIT) {
            val recoveredCredential = refreshChocolate(credentialToRefresh = requestCredential) ?: return response
            if (recoveredCredential.chocolate.isBlank()) {
                return response
            }
            requestCredential = recoveredCredential
            delayConfigLoginRetry()
            response = configApi(recoveredCredential).config()
            if (response.data?.login == true) {
                return response
            }
        }

        return response
    }

    suspend fun getUid(screenName: String): String? {
        val response =
            httpClientFactory {
                followRedirects = false
                install(VVOHeaderPlugin) {
                    chocolateProvider = ::currentChocolate
                }
            }.get("https://$vvoHost/n/$screenName")
        return response.headers["Location"]?.let {
            return it.split('/').last()
        }
    }

    suspend fun uploadPic(
        st: String,
        media: UploadMedia,
        xsrfToken: String = st,
        type: String = "json",
    ): UploadResponse =
        coroutineScope {
            httpClientFactory {
                install(HttpTimeout) {
                    connectTimeoutMillis = 2.minutes.inWholeMilliseconds
                    requestTimeoutMillis = 2.minutes.inWholeMilliseconds
                    socketTimeoutMillis = 2.minutes.inWholeMilliseconds
                }
                install(VVOHeaderPlugin) {
                    chocolateProvider = ::currentChocolate
                }
            }.submitFormWithBinaryData(
                url = "https://$vvoHost/api/statuses/uploadPic",
                formData =
                    formData {
                        append("type", type)
                        appendMedia("pic", media, this@coroutineScope)
                        append("st", st)
                    },
                block = {
                    header("X-Xsrf-Token", xsrfToken)
                },
            ).bodyAsText()
                .decodeJson<UploadResponse>()
        }

    suspend fun emojis(): EmojiData =
        httpClientFactory {
            install(ContentNegotiation) {
                nullableFallbackJson(JSON)
            }
        }.get("https://flareapp.moe/emoji.json")
            .body()

    private suspend fun delayConfigLoginRetry() {
        if (configLoginRetryDelay > Duration.ZERO) {
            delay(configLoginRetryDelay)
        }
    }

    private fun configApi(credential: VVoCredential?): ConfigApi =
        credential
            ?.let {
                VVOApis(
                    chocolateProvider = { it.chocolate },
                    httpClientFactory = httpClientFactory,
                ).configApi
            }
            ?: apis.configApi

    private suspend fun refreshChocolateIfNeeded(): VVoCredential? {
        if (!refreshCookieWhenStale) {
            return null
        }
        val lastRefreshEpochMillis = currentCredential()?.lastCookieRefreshEpochMillis
        val now = Clock.System.now().toEpochMilliseconds()
        return if (shouldRefreshVvoCookie(lastRefreshEpochMillis, now)) {
            runCatching {
                refreshChocolate(
                    refreshedAtEpochMillis = now,
                    refreshOnlyWhenStale = true,
                )
            }.getOrNull()
        } else {
            null
        }
    }

    private suspend fun refreshChocolate(
        refreshedAtEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
        refreshOnlyWhenStale: Boolean = false,
        credentialToRefresh: VVoCredential? = null,
    ): VVoCredential? {
        return refreshMutex.withLock {
            val latestCredential = currentCredential()
            val currentCredential =
                credentialToRefresh
                    ?.let { requestedCredential ->
                        if (latestCredential != null && latestCredential.isRefreshedAfter(requestedCredential)) {
                            return@withLock latestCredential
                        }
                        requestedCredential
                    }
                    ?: latestCredential
                    ?: return@withLock null
            if (refreshOnlyWhenStale &&
                !shouldRefreshVvoCookie(
                    lastRefreshEpochMillis = currentCredential.lastCookieRefreshEpochMillis,
                    nowEpochMillis = refreshedAtEpochMillis,
                )
            ) {
                return@withLock currentCredential
            }
            val currentChocolate =
                currentCredential
                    .chocolate
                    .takeIf { it.isNotBlank() }
                    ?: return@withLock null

            // Once the ALF window closes the cookies can no longer be re-signed,
            // so stop spending requests and let the caller surface a re-login.
            if (isVvoSessionExpired(currentChocolate, refreshedAtEpochMillis)) {
                return@withLock currentCredential
            }

            val refreshedChocolate =
                followRefreshRedirects(
                    startUrl = "https://$vvoHost/",
                    initialCookieHeader = currentChocolate,
                )

            currentCredential
                .copy(
                    chocolate = refreshedChocolate,
                    lastCookieRefreshEpochMillis = refreshedAtEpochMillis,
                ).also {
                    onCredentialRefreshed(it)
                }
        }
    }

    // Follows the redirect chain by hand, carrying every freshly set cookie to
    // the next hop so the passport SSO leg can mint a new SUB from ALF/SCF.
    // shortcut: Keep the legacy shared Cookie header; use scoped storage if per-site isolation is required.
    private suspend fun followRefreshRedirects(
        startUrl: String,
        initialCookieHeader: String,
    ): String {
        var cookieHeader = initialCookieHeader
        var url = startUrl
        repeat(REFRESH_REDIRECT_LIMIT + 1) {
            val response =
                httpClientFactory {
                    followRedirects = false
                    install(VVOHeaderPlugin) {
                        chocolateProvider = { cookieHeader }
                    }
                }.get(url)
            mergeVvoCookieHeader(
                currentCookieHeader = cookieHeader,
                setCookieHeaders = response.headers.getAll(HttpHeaders.SetCookie).orEmpty(),
            )?.let { cookieHeader = it }
            val location = response.headers[HttpHeaders.Location]
            if (!isRefreshRedirect(response.status.value, location)) {
                return cookieHeader
            }
            url = resolveRefreshRedirectUrl(current = url, location = location!!) ?: return cookieHeader
        }
        return cookieHeader
    }

    private suspend fun currentCredential(): VVoCredential? = credentialFlow.firstOrNull()

    private suspend fun currentChocolate(): String? = currentCredential()?.chocolate

    /// 当前凭据里的 cookie 原文（网页版转发要拿它和 XSRF-TOKEN 同源配对）。
    suspend fun currentCookieHeader(): String = currentChocolate().orEmpty()

    /// 微博网页版（weibo.com/ajax）要的 XSRF-TOKEN 在 cookie 里。
    /// **不再按长度判废**：208 的「6 位短值判废」只是假设（认为 6 位是
    /// m.weibo.cn 的 st 残留），但从没有服务端报文证明短值一定无效；
    /// 本地直接判废等于把「可能可用」变成「一定失败」（诊断里 REQ=0 就是这么来的）。
    /// 这里改为：同类 cookie 有多份时取**最长**（同域真值通常更长），任何非空值都返回。
    suspend fun webXsrfToken(): String? =
        pickWebXsrfToken(
            currentChocolate()
                ?.split(';')
                ?.mapNotNull { it.toCookiePairOrNull() }
                .orEmpty()
        )

    /// 网页版 XSRF-TOKEN 只有访问过 weibo.com 才会由服务端 Set-Cookie 下发；
    /// m.weibo.cn 登录的 cookie 里通常没有。转发前先 warm-up GET weibo.com，
    /// 把响应里新下发的 XSRF-TOKEN（以及被刷新的 SUB/SUBP）merge 回 cookie 并落库。
    /// 返回的 cookieHeader 是**含这个 token 的那一份 cookie**——网页版请求的
    /// X-Xsrf-Token 与 Cookie 必须同源：warm-up 轮换了 token 而凭据流还没把新
    /// cookie 推给请求时，header 是新 token、cookie 是旧的，weibo.com 直接拒。
    suspend fun warmupWebXsrf(): VVOWebXsrf {
        val cred = currentCredential()
            ?: return VVOWebXsrf(token = null, cookieHeader = "", note = "无凭据")
        return try {
            // 不挂 VVOHeaderPlugin：它会给请求补 Referer=https://m.weibo.cn/、
            // X-Requested-With 等 m 站 ajax 头，weibo.com 看到「m 站 referer 的 ajax
            // 请求」不会按正常页面下发 XSRF-TOKEN（warm-up 总拿不到 token 的嫌疑之一）。
            // 手动跟重定向：Ktor 自动跟随会丢掉 302 那一跳的 Set-Cookie，而
            // XSRF-TOKEN 常常就种在 302 上。
            val client = httpClientFactory { followRedirects = false }
            var cookie = cred.chocolate
            var merged: String? = null
            var token: String? = null
            var hops = 0
            var lastStatus = 0
            var setCookieCount = 0
            var url = "https://weibo.com/"
            while (hops < 4 && token == null) {
                val response =
                    client.get(url) {
                        header(HttpHeaders.Cookie, cookie)
                        // weibo.com 反爬：不带浏览器 UA 可能回反爬页、根本不下发 XSRF-TOKEN Set-Cookie。
                        header(HttpHeaders.UserAgent, VVO_WEB_BROWSER_UA)
                        header(
                            HttpHeaders.Accept,
                            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                        )
                        header("Accept-Language", "zh-CN,zh;q=0.9")
                        if (hops > 0) header(HttpHeaders.Referer, "https://weibo.com/")
                    }
                lastStatus = response.status.value
                val setCookies = response.headers.getAll(HttpHeaders.SetCookie).orEmpty()
                setCookieCount += setCookies.size
                if (setCookies.isNotEmpty()) {
                    mergeVvoCookieHeader(currentCookieHeader = cookie, setCookieHeaders = setCookies)?.let {
                        cookie = it
                        merged = it
                    }
                    // 短值也收——由服务端判定，不在本地拦。
                    pickWebXsrfToken(setCookies.mapNotNull { it.toSetCookiePairOrNull() })?.let { token = it }
                }
                if (token == null) {
                    val location = response.headers[HttpHeaders.Location]
                    val next =
                        if (lastStatus in 300..399 && !location.isNullOrBlank()) {
                            resolveRefreshRedirectUrl(current = url, location = location)
                        } else {
                            null
                        }
                    if (next != null && next != url) {
                        url = next
                        hops += 1
                    } else {
                        break
                    }
                }
            }
            // 合并后的 cookie 有变化才回写；用 let 收窄，去掉多余 `!!`
            merged?.let { m ->
                if (m != cred.chocolate) {
                    onCredentialRefreshed(cred.copy(chocolate = m))
                }
            }
            // 响应没给就用 cookie 里现有的（可能是 6 位短值）：照样发送并在诊断里标长度。
            val resolved =
                token
                    ?: pickWebXsrfToken(cookie.split(';').mapNotNull { it.toCookiePairOrNull() })
            val source =
                when {
                    token != null -> "Set-Cookie"
                    resolved != null -> "cookie(未刷新)"
                    else -> "无"
                }
            VVOWebXsrf(
                token = resolved,
                cookieHeader = cookie,
                note = "hops=$hops status=$lastStatus SetCookie=${setCookieCount}条 来源=$source 长度=${resolved?.length ?: 0}",
            )
        } catch (t: Throwable) {
            val existing =
                pickWebXsrfToken(cred.chocolate.split(';').mapNotNull { it.toCookiePairOrNull() })
            VVOWebXsrf(
                token = existing,
                cookieHeader = cred.chocolate,
                note = "warmup异常(${t.message?.take(80) ?: "unknown"}) 沿用cookie长度=${existing?.length ?: 0}",
            )
        }
    }

    /// 网页版转发一次尝试：成功（ok!=0）返回 response，失败返回失败原因（给诊断/用户看）。
    /// xsrfToken 与 cookieHeader 必须是同一份 cookie 里的一对。
    suspend fun repostStatusWebAttempt(
        url: String,
        id: String,
        comment: String,
        visible: String?,
        xsrfToken: String,
        cookieHeader: String,
    ): Pair<VVOResponse<Status>?, String?> =
        try {
            val response =
                repostStatusWeb(
                    url = url,
                    id = id,
                    comment = comment,
                    visible = visible,
                    xsrfToken = xsrfToken,
                    cookie = cookieHeader,
                )
            if (response.ok == 0L) {
                val http = response.httpCode?.let { " http=$it" }.orEmpty()
                null to "被拒(ok=0 msg=${response.msg ?: "无"}$http)"
            } else {
                response to null
            }
        } catch (t: Throwable) {
            null to "异常(${t.message?.take(120) ?: "unknown"})"
        }
}

/// 网页版转发用的一次 XSRF 解析结果：token 与它所在的 cookie 必须成对使用。
internal data class VVOWebXsrf(
    val token: String?,
    val cookieHeader: String,
    val note: String,
)

/// 从 cookie 对里挑 XSRF-TOKEN：同名多份取最长，空值忽略（顶层函数，便于单测）。
internal fun pickWebXsrfToken(pairs: List<Pair<String, String>>): String? =
    pairs
        .filter { it.first.equals("XSRF-TOKEN", ignoreCase = true) }
        .mapNotNull { it.second.takeIf { value -> value.isNotBlank() } }
        .maxByOrNull { it.length }

private fun VVoCredential.isRefreshedAfter(other: VVoCredential): Boolean {
    val lastRefresh = lastCookieRefreshEpochMillis ?: return false
    val otherLastRefresh = other.lastCookieRefreshEpochMillis
    return this != other && (otherLastRefresh == null || lastRefresh > otherLastRefresh)
}

internal fun shouldRefreshVvoCookie(
    lastRefreshEpochMillis: Long?,
    nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
): Boolean =
    lastRefreshEpochMillis == null ||
        nowEpochMillis - lastRefreshEpochMillis > chocolateRefreshInterval.inWholeMilliseconds

internal fun isRefreshRedirect(
    statusCode: Int,
    location: String?,
): Boolean = statusCode in 300..399 && !location.isNullOrBlank()

internal fun resolveRefreshRedirectUrl(
    current: String,
    location: String,
): String? =
    URLBuilder()
        .takeFrom(current)
        .apply {
            parameters.clear()
            takeFrom(location)
        }.build()
        .takeIf {
            val host = it.host.lowercase()
            it.protocol == URLProtocol.HTTPS &&
                it.port == URLProtocol.HTTPS.defaultPort &&
                it.user == null &&
                it.password == null &&
                (
                    host == "weibo.cn" || host.endsWith(".weibo.cn") ||
                        host == "weibo.com" || host.endsWith(".weibo.com") ||
                        host == "login.sina.com.cn"
                )
        }?.toString()

// ALF carries the session's absolute expiry as epoch seconds.
internal fun vvoSessionExpiryEpochMillis(cookieHeader: String): Long? =
    cookieHeader
        .split(';')
        .mapNotNull { it.toCookiePairOrNull() }
        .firstOrNull { it.first.equals("ALF", ignoreCase = true) }
        ?.second
        ?.toLongOrNull()
        ?.takeIf { it > 0 }
        ?.let { it * 1000 }

internal fun isVvoSessionExpired(
    cookieHeader: String,
    nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
): Boolean {
    val expiry = vvoSessionExpiryEpochMillis(cookieHeader) ?: return false
    return nowEpochMillis >= expiry
}

/// 网页版 XSRF-TOKEN 的**参考**长度：weibo.com 常见的是 32 位。
/// 2026-12-05 真机诊断纠正：把它当「合法门槛」（<20 判废）是错的——没有任何
/// 服务端报文证明短值一定无效，本地拦下只会把「可能可用」变成「一定失败」
/// （诊断里 REQ=0 就是被这道本地校验拦出来的）。现在长度只用于诊断标记。
internal const val VVO_MIN_XSRF_LENGTH: Int = 20

/// weibo.com 桌面端 UA：网页版文章/转发接口用它，别用 m 站 UA（会被反爬页挡）。
internal const val VVO_WEB_BROWSER_UA: String =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"

/// 非空即可发送；空/null 才是真的没有。是否有效由服务端判定。
internal fun isValidWebXsrfToken(token: String?): Boolean =
    token != null && token.isNotBlank()

internal fun mergeVvoCookieHeader(
    currentCookieHeader: String,
    setCookieHeaders: List<String>,
): String? {
    if (setCookieHeaders.isEmpty()) {
        return null
    }

    val cookies = linkedMapOf<String, String>()
    currentCookieHeader
        .split(';')
        .mapNotNull { it.toCookiePairOrNull() }
        .forEach { (key, value) ->
            cookies[key] = value
        }

    var changed = false
    setCookieHeaders
        .mapNotNull { it.toSetCookiePairOrNull() }
        .forEach { (key, value) ->
            val previous = cookies.put(key, value)
            changed = previous != value || changed
        }

    if (!changed) {
        return null
    }
    return cookies.entries.joinToString("; ") { (key, value) -> "$key=$value" }
}

private fun String.toCookiePairOrNull(): Pair<String, String>? {
    val separator = indexOf('=')
    if (separator <= 0) {
        return null
    }
    val key = substring(0, separator).trim()
    val value = substring(separator + 1).trim()
    return if (key.isBlank()) {
        null
    } else {
        key to value
    }
}

private fun String.toSetCookiePairOrNull(): Pair<String, String>? {
    val cookie = substringBefore(';').toCookiePairOrNull() ?: return null
    return cookie.takeUnless { isExpiredSetCookie() }
}

private fun String.isExpiredSetCookie(): Boolean =
    split(';')
        .drop(1)
        .map { it.trim().lowercase() }
        .any { attribute ->
            when {
                attribute.startsWith("max-age=") -> {
                    attribute.substringAfter("=").toLongOrNull()?.let { it <= 0 } == true
                }

                attribute.startsWith("expires=") -> {
                    parseCookieExpiresEpochSeconds(attribute.substringAfter("="))
                        ?.let { it <= Clock.System.now().epochSeconds } == true
                }

                else -> {
                    false
                }
            }
        }

private fun parseCookieExpiresEpochSeconds(value: String): Long? {
    val match =
        CookieExpiresRegex
            .find(value.trim())
            ?: return null
    val day = match.groupValues[1].toIntOrNull() ?: return null
    val month = monthNumber(match.groupValues[2]) ?: return null
    val year =
        match.groupValues[3]
            .toIntOrNull()
            ?.let { year ->
                when (year) {
                    in 0..69 -> 2000 + year
                    in 70..99 -> 1900 + year
                    else -> year
                }
            } ?: return null
    val hour = match.groupValues[4].toIntOrNull() ?: return null
    val minute = match.groupValues[5].toIntOrNull() ?: return null
    val second = match.groupValues[6].toIntOrNull() ?: return null

    if (day !in 1..31 || hour !in 0..23 || minute !in 0..59 || second !in 0..59) {
        return null
    }

    return daysFromCivil(year, month, day) * 86_400L + hour * 3_600L + minute * 60L + second
}

private val CookieExpiresRegex =
    Regex(
        pattern = """(?i)(?:[a-z]{3},\s*)?(\d{1,2})[-\s]([a-z]{3})[-\s](\d{2,4})\s+(\d{1,2}):(\d{2}):(\d{2})\s*(?:gmt|utc)?""",
    )

private fun monthNumber(value: String): Int? =
    when (value.lowercase()) {
        "jan" -> 1
        "feb" -> 2
        "mar" -> 3
        "apr" -> 4
        "may" -> 5
        "jun" -> 6
        "jul" -> 7
        "aug" -> 8
        "sep" -> 9
        "oct" -> 10
        "nov" -> 11
        "dec" -> 12
        else -> null
    }

private fun daysFromCivil(
    year: Int,
    month: Int,
    day: Int,
): Long {
    val adjustedYear = year - if (month <= 2) 1 else 0
    val era = adjustedYear / 400
    val yearOfEra = adjustedYear - era * 400
    val monthPrime = month + if (month > 2) -3 else 9
    val dayOfYear = (153 * monthPrime + 2) / 5 + day - 1
    val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
    return era * 146_097L + dayOfEra - 719_468L
}

private class VVOHeaderConfig {
    var chocolateProvider: (suspend () -> String?)? = null
}

/**
 * 最近一次「微博写操作」**真实 on-wire 请求头**的快照（只记有无/长度，不记值）。
 *
 * 起因：build166 诊断里的 `header[UA=无 …]` 其实是 VVODataSource 里硬编码的
 * 静态文案，不是真实请求，导致「补头到底有没有发出去」被误判成没生效。
 * 这里在 client plugin 的 onRequest（request 构建完、发送前）抓真实 headers，
 * 诊断读它，才能核对补头是否真的在线上请求里。
 */
internal object VVOWriteRequestSnapshot {
    // commonMain 不能用 JVM 的 synchronized；这里只是诊断快照（非关键数据），
    // 普通 var 在 Kotlin/Native 新内存模型下可跨线程访问，最坏情况只是快照
    // 偶尔滞后一次，不影响转发逻辑本身。
    private var text: String = ""
    private var attempt: String = ""
    private var lastStHash: Int = 0
    private var hasLast: Boolean = false

    fun update(value: String) {
        text = value
    }

    fun read(): String = text

    /**
     * 一次写操作的「尝试链」摘要（已有 token → 网页版结果 → warm-up → 网页版结果）。
     * 单独存一份，不被 plugin 的 on-wire 快照覆盖——兜底请求发出时 plugin 会 update()，
     * 以前直接把网页版失败原因冲掉，诊断里只剩兜底那一条（分不清是网页版被拒还是
     * 网页版成功过、只是兜底被限流）。
     */
    fun setAttempt(value: String) {
        attempt = value
    }

    fun readAttempt(): String = attempt

    /**
     * 本次 st 与上一次写操作相比是否变了。只存哈希、不存 st 本身，
     * 用来判断「第二条失败」是不是因为一次性 token 被首条消费后仍复用。
     */
    fun stChanged(st: String): Boolean {
        val hash = st.hashCode()
        val changed = !hasLast || hash != lastStHash
        lastStHash = hash
        hasLast = true
        return changed
    }
}

// 432/429（微博风控/频控）在响应到达、反序列化前就抛可展示的人话，避免崩溃成 tjl/s3i。
private val VVOBlockPlugin =
    createClientPlugin("VVOBlockPlugin") {
        onResponse { response ->
            val code = response.status.value
            if (code == 432 || code == 429) {
                throw VVORequestBlockedException("微博暂时限制了访问（HTTP $code），请稍后重试，或点右上角用网页版打开")
            }
        }
    }

private val VVOHeaderPlugin =
    createClientPlugin("VVOHeaderPlugin", ::VVOHeaderConfig) {
        val chocolateProvider = pluginConfig.chocolateProvider
        onRequest { request, _ ->
            // 网页版转发走 weibo.com（@Url 绝对地址），其余写操作走 m.weibo.cn。
            val isWebRepost =
                request.url.host == "weibo.com" &&
                    request.url.encodedPath.contains("normal_repost")
            chocolateProvider?.let { provider ->
                val chocolate = provider()
                // 请求自己带了 Cookie（网页版转发传的同源 cookie）就不再追加，
                // 否则线上会出现两条 Cookie 头，服务端只认其中一条。
                if (!chocolate.isNullOrBlank() && request.headers["Cookie"] == null) {
                    request.headers.append("Cookie", chocolate)
                }
            }
            if (request.headers["Referer"] == null) {
                request.headers.append(
                    "Referer",
                    if (isWebRepost) "https://weibo.com/" else "https://$vvoHost/",
                )
            }
            // 写操作抓真实请求头快照（此处 request 已带上 Ktorfit 的 @Header 默认值，
            // 所以能反映「补头是否真的发出去」）。只记有无与 st 长度，绝不记值。
            val path = request.url.encodedPath
            val isWrite =
                path.contains("statuses/repost") ||
                    path.contains("normal_repost") ||
                    path.contains("statuses/update") ||
                    path.contains("comments/create") ||
                    path.contains("comments/reply")
            // 读请求也补官方 ajax 标识：getIndex 等读接口少了 UA/X-Requested-With/MWeibo-Pwa
            // 易被微博当爬虫挡到 → HTTP 432（用户主页帖子列表曾因此崩），这里对全部请求兜底补。
            if (request.headers["User-Agent"] == null) request.headers.append("User-Agent", VVO_MOBILE_UA)
            if (request.headers["X-Requested-With"] == null) request.headers.append("X-Requested-With", "XMLHttpRequest")
            if (request.headers["MWeibo-Pwa"] == null) request.headers.append("MWeibo-Pwa", "1")
            if (isWrite) {
                // 双保险：不依赖 Ktorfit 的 @Header 默认值是否真的落到 request 上，
                // 这里在发送前确认网页端 ajax 标准头存在，缺了就补。
                // Ktor 的 Headers get 大小写不敏感，用「取得到就是有」判断，
                // 不依赖 names()（本项目此前没用过该 API，避免编译风险）。
                fun has(name: String) = request.headers[name] != null
                fun ensure(name: String, value: String) {
                    if (!has(name)) request.headers.append(name, value)
                }
                ensure("User-Agent", VVO_MOBILE_UA)
                ensure("X-Requested-With", "XMLHttpRequest")
                ensure("MWeibo-Pwa", "1")
                ensure("Origin", if (isWebRepost) "https://weibo.com" else "https://$vvoHost")
                val st = request.headers["X-Xsrf-Token"].orEmpty()
                val cookieLen = request.headers["Cookie"]?.length ?: 0
                // Xsrf 来源判据：网页版来自 cookie 的 XSRF-TOKEN；**短值也照发**，
                // 只在诊断里标出来，不再本地判废（判废=请求根本发不出去）。
                val xsrfSource = when {
                    st.isEmpty() -> "无"
                    isWebRepost && st.length >= VVO_MIN_XSRF_LENGTH -> "cookie(XSRF-TOKEN)"
                    isWebRepost -> "cookie(XSRF-TOKEN,短值已发)"
                    else -> "st(m.weibo.cn)"
                }
                // 用「Xxx长度=N」而不是「Xxx=N字符」：后者会被 Redaction 当成
                // 敏感值抹成 <redacted>，导致诊断反而看不出真实长度。
                VVOWriteRequestSnapshot.update(
                    "endpoint=${request.url.host}${request.url.encodedPath}" +
                        " · body字段=${if (isWebRepost) "id/comment/is_comment/comment_ori/is_repost/visible(无st/_s/from)" else "id/content/st/mid"}" +
                        " · 真实请求头: UA=${if (has("User-Agent")) "有" else "无"}" +
                        " · X-Requested-With=${if (has("X-Requested-With")) "有" else "无"}" +
                        " · MWeibo-Pwa=${if (has("MWeibo-Pwa")) "有" else "无"}" +
                        " · Origin=${if (has("Origin")) "有" else "无"}" +
                        " · Referer=${if (has("Referer")) "有" else "无"}" +
                        " · Cookie长度=$cookieLen" +
                        " · Xsrf令牌=${if (st.isEmpty()) "无" else "有"}" +
                        " · Xsrf来源=$xsrfSource" +
                        " · Xsrf长度=${st.length}" +
                        " · Xsrf相对上次=${if (VVOWriteRequestSnapshot.stChanged(st)) "已变" else "未变(复用)"}",
                )
            }
        }
    }
