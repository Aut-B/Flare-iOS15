package dev.dimension.flare.data.network.vvo

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.appendMedia
import dev.dimension.flare.data.network.isWeiboDirectMessageAttachment
import dev.dimension.flare.data.network.ktorClient
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.vvo.api.ConfigApi
import dev.dimension.flare.data.network.vvo.api.DirectMessageApi
import dev.dimension.flare.data.network.vvo.api.StatusApi
import dev.dimension.flare.data.network.vvo.api.VVO_MOBILE_UA
import dev.dimension.flare.data.network.vvo.api.TimelineApi
import dev.dimension.flare.data.network.vvo.api.UserApi
import dev.dimension.flare.data.network.vvo.api.createConfigApi
import dev.dimension.flare.data.network.vvo.api.createDirectMessageApi
import dev.dimension.flare.data.network.vvo.api.createStatusApi
import dev.dimension.flare.data.network.vvo.api.createTimelineApi
import dev.dimension.flare.data.network.vvo.api.createUserApi
import dev.dimension.flare.data.network.vvo.model.Config
import dev.dimension.flare.data.network.vvo.model.ContainerInfo
import dev.dimension.flare.data.network.vvo.model.EmojiData
import dev.dimension.flare.data.network.vvo.model.Status
import dev.dimension.flare.data.network.vvo.model.HotflowData
import dev.dimension.flare.data.network.vvo.model.StatusLiker
import dev.dimension.flare.data.network.vvo.model.UploadResponse
import dev.dimension.flare.data.network.vvo.model.VVOResponse
import dev.dimension.flare.data.platform.VVO_PLATFORM_ID
import dev.dimension.flare.data.platform.VVoCredential
import dev.dimension.flare.data.repository.LoginExpiredException
import dev.dimension.flare.data.repository.SilentCookieRenewRequest
import dev.dimension.flare.data.repository.SilentCookieRenewResult
import dev.dimension.flare.data.repository.SilentWebCookieRenewer
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.vvoHost
import dev.dimension.flare.model.vvoHostLong
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.accept
import io.ktor.client.request.forms.append
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.encodedPath
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

private val baseUrl = "https://$vvoHost/"
private val desktopBaseUrl = "https://$vvoHostLong/"
private val mWeiboRootUrl = Url(baseUrl)
private val configUrl = Url("${baseUrl}api/config")
private val webCommentsUrl = Url("https://$vvoHostLong/ajax/statuses/buildComments")
private val statusLikersUrl = Url("${baseUrl}api/attitudes/show")
private val emptyDetailMessages = setOf("暂无数据", "暂无内容", "这里还没有内容", "还没有内容", "没有更多")

internal const val DEFAULT_VVO_USER_AGENT: String =
    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

// SUB rotates well before the ALF session window ends, so refresh proactively
// while the app is in use instead of waiting a full day.
private val chocolateRefreshInterval = 6.hours
private val silentWebViewSkipCooldown = 2.minutes
private val defaultConfigLoginRetryDelay = 500.milliseconds
private const val CONFIG_LOGIN_RETRY_LIMIT = 5
private val silentRenewAllowedHosts = setOf("weibo.cn", "weibo.com", "login.sina.com.cn")
private val silentRenewAllowedSuffixes = setOf("weibo.cn", "weibo.com")

// m.weibo.cn bounces an expired SUB through visitor/passport/sina SSO hops to re-sign it.
private const val REFRESH_REDIRECT_LIMIT = 8

private typealias VVOHttpClientFactory = (HttpClientConfig<*>.() -> Unit) -> HttpClient

private fun vvoKtorfit(
    credentialProvider: suspend () -> VVoCredential?,
    nowEpochMillis: () -> Long,
    httpClientFactory: VVOHttpClientFactory,
) = de.jensklingenberg.ktorfit.ktorfit {
    baseUrl(mWeiboRootUrl.toString())
    httpClient(
        httpClientFactory {
            install(ContentNegotiation) {
                nullableFallbackJson(JSON)
            }
            // 微博风控/频控（如 getIndex 返回 HTTP 432、ContentType null、体非 JSON）时，
            // 在反序列化前拦截并抛可展示的人话错误，避免崩成 `Expected ... 'tjl' but was 's3i'`。
            install(VVOBlockPlugin)
            install(VVOHeaderPlugin) {
                this.credentialProvider = credentialProvider
                this.nowEpochMillis = nowEpochMillis
            }
        },
    )
    converterFactories(
        VVOResponseConverterFactory(),
        ResponseConverterFactory(),
    )
}

private class VVOApis(
    credentialProvider: suspend () -> VVoCredential?,
    nowEpochMillis: () -> Long,
    httpClientFactory: VVOHttpClientFactory,
) {
    private val ktorfit =
        vvoKtorfit(
            credentialProvider = credentialProvider,
            nowEpochMillis = nowEpochMillis,
            httpClientFactory = httpClientFactory,
        )
    val timelineApi: TimelineApi = ktorfit.createTimelineApi()
    val userApi: UserApi = ktorfit.createUserApi()
    val configApi: ConfigApi = ktorfit.createConfigApi()
    val statusApi: StatusApi = ktorfit.createStatusApi()
    val directMessageApi: DirectMessageApi by lazy {
        vvoKtorfit(
            credentialProvider = credentialProvider,
            nowEpochMillis = nowEpochMillis,
        ) { config ->
            httpClientFactory {
                config()
                followRedirects = false
                expectSuccess = true
            }
        }.createDirectMessageApi()
    }
}

internal class VVOService private constructor(
    private val credentialFlow: Flow<VVoCredential>,
    private val accountKey: MicroBlogKey?,
    private val proxy: ProxyRef,
    private val silentCookieRenewer: SilentWebCookieRenewer?,
    private val nowEpochMillis: () -> Long,
    private val refreshCookieWhenStale: Boolean,
    private val configLoginRetryDelay: Duration,
    private val replaceCredential: suspend (VVoCredential, VVoCredential) -> Boolean,
    private val httpClientFactory: VVOHttpClientFactory,
    private val apis: VVOApis,
) : TimelineApi by apis.timelineApi,
    UserApi by apis.userApi,
    ConfigApi by apis.configApi,
    StatusApi by apis.statusApi {
    constructor(
        credentialFlow: Flow<VVoCredential>,
        accountKey: MicroBlogKey? = null,
        silentCookieRenewer: SilentWebCookieRenewer? = null,
        nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        refreshCookieWhenStale: Boolean = false,
        configLoginRetryDelay: Duration = defaultConfigLoginRetryDelay,
        replaceCredential: suspend (VVoCredential, VVoCredential) -> Boolean = { _, _ -> false },
        proxy: ProxyRef = ProxyRef.Global,
        httpClientFactory: (HttpClientConfig<*>.() -> Unit) -> HttpClient = { ktorClient(proxy, config = it) },
    ) : this(
        credentialFlow = credentialFlow,
        accountKey = accountKey,
        proxy = proxy,
        silentCookieRenewer = silentCookieRenewer,
        nowEpochMillis = nowEpochMillis,
        refreshCookieWhenStale = refreshCookieWhenStale,
        configLoginRetryDelay = configLoginRetryDelay,
        replaceCredential = replaceCredential,
        httpClientFactory = httpClientFactory,
        apis =
            VVOApis(
                credentialProvider = { credentialFlow.firstOrNull() },
                nowEpochMillis = nowEpochMillis,
                httpClientFactory = httpClientFactory,
            ),
    )

    private val refreshMutex = Mutex()
    private var terminalExpiredCredential: VVoCredential? = null
    private var nextWebViewAttemptEpochMillis: Long = 0L
    private var desktopWebViewCooldown: Pair<VVoCredential, Long>? = null
    private var lastProactiveAttempt: Pair<VVoCredential, Long>? = null
    private val webClient by lazy {
        httpClientFactory {
            followRedirects = false
            expectSuccess = false
            install(ContentNegotiation) { nullableFallbackJson(JSON) }
        }
    }

    fun directMessageApi(): DirectMessageApi = apis.directMessageApi

    suspend fun directMessageImageHeaders(url: String): Map<String, String> {
        require(Url(url).isWeiboDirectMessageAttachment())
        val cookie = activeCredential()?.chocolate
        return if (cookie.isNullOrBlank()) emptyMap() else mapOf(HttpHeaders.Cookie to cookie)
    }

    suspend fun extensionAuthHeaders(url: String): Map<String, String> {
        val target = Url(url)
        require(target.protocol == URLProtocol.HTTPS && target.port == 443 && target.host in setOf("m.weibo.cn", "weibo.com")) {
            "Unsupported Weibo authentication origin"
        }
        require(target.user.isNullOrEmpty() && target.password.isNullOrEmpty()) { "URL credentials are not allowed" }
        val credential = activeCredential() ?: error("Weibo login is required")
        check(credential.hasCookies()) { "Weibo login is required" }
        return authHeaders(target, credential)
    }

    private fun authHeaders(
        target: Url,
        credential: VVoCredential?,
    ): Map<String, String> {
        val cookie = credential?.cookieHeaderFor(target)
        val xsrfToken =
            cookie
                ?.split(';')
                ?.mapNotNull { it.toCookieNameValueOrNull() }
                ?.firstOrNull { it.first == "XSRF-TOKEN" }
                ?.second
        return buildMap {
            cookie?.let { put(HttpHeaders.Cookie, it) }
            put(HttpHeaders.Referrer, "https://${target.host}/")
            put(HttpHeaders.UserAgent, effectiveUserAgent(credential))
            xsrfToken?.let { put("X-XSRF-TOKEN", it) }
        }
    }

    companion object {
        fun checkChocolates(chocolate: String): Boolean =
            chocolate
                .split(';')
                .mapNotNull { it.toCookieNameValueOrNull() }
                .toMap()
                .let(::hasValidMWeiboLoginCookies)
    }

    internal suspend fun activeCredential(): VVoCredential? {
        refreshProactivelyIfStale()
        return currentCredential()
    }

    suspend fun config(): VVOResponse<Config> {
        refreshProactivelyIfStale()?.let { return it }
        val attempted = currentCredential()
        val initial = readAndSaveConfig(attempted)
        if (initial.isLoggedInForExpectedAccount() || attempted == null || !attempted.hasCookies()) {
            return initial.sanitizedForExpectedAccount()
        }

        return refreshMutex.withLock {
            val latest = currentCredential() ?: return@withLock initial
            val response =
                if (latest.hasSameSessionMaterialAs(attempted)) initial else readAndSaveConfig(latest)
            if (response.isVerifiedRenewalForExpectedAccount()) return@withLock response
            renewSessionLocked(latest, response)
        }
    }

    private suspend fun renewSessionLocked(
        baseline: VVoCredential,
        initialResponse: VVOResponse<Config>,
        expectedUid: String? = accountKey?.id,
        desktopRecovery: Boolean = false,
        acceptsCredential: (VVoCredential) -> Boolean = { true },
    ): VVOResponse<Config> {
        if (!baseline.hasCookies() || baseline.hasSameSessionMaterialAs(terminalExpiredCredential)) {
            return initialResponse.sanitizedAfterRenewalCheck(expectedUid)
        }
        terminalExpiredCredential = null
        var terminalResponse = initialResponse
        var stageBaseline = baseline
        var workingCredential = stageBaseline
        val startUrl = if (desktopRecovery) desktopBaseUrl else baseUrl
        for (attempt in 0 until CONFIG_LOGIN_RETRY_LIMIT) {
            val candidate = attemptStage1HttpRefresh(workingCredential, nowEpochMillis(), startUrl) ?: break
            if (candidate.chocolate.isBlank() || candidate.hasSameSessionMaterialAs(workingCredential)) {
                break
            }
            workingCredential = candidate
            delayConfigLoginRetry()
            val reply = fetchConfig(candidate)
            terminalResponse = reply.response
            if (reply.response.isVerifiedRenewalForExpectedAccount(expectedUid)) {
                val renewed = reply.mergeCookiesInto(candidate)
                terminalResponse = acceptRenewal(stageBaseline, renewed, reply.response, expectedUid, recordAttempt = !desktopRecovery)
                if (acceptsCredential(renewed)) return terminalResponse
                stageBaseline = currentCredential() ?: return terminalResponse
                if (acceptsCredential(stageBaseline)) return terminalResponse
                break
            }
        }

        val renewer = silentCookieRenewer
        val stage2Now = nowEpochMillis()
        val desktopCooldown = desktopWebViewCooldown
        val desktopThrottled =
            desktopRecovery && desktopCooldown != null && stage2Now < desktopCooldown.second &&
                stageBaseline.hasSameSessionMaterialAs(desktopCooldown.first)
        if (renewer != null && stage2Now >= nextWebViewAttemptEpochMillis && !desktopThrottled) {
            val baseJar = VVoCookieJar.fromCredential(stageBaseline)
            val previousSub = baseJar.cookieMapFor(mWeiboRootUrl, stage2Now)["SUB"]
            val renewRequest =
                SilentCookieRenewRequest(
                    accountKey = accountKey ?: MicroBlogKey(id = "unknown", host = vvoHost),
                    proxyRef = proxy,
                    startUrl = baseUrl,
                    probeUrls = VVO_COOKIE_PROBE_URLS,
                    allowedHosts = silentRenewAllowedHosts,
                    allowedHostSuffixes = silentRenewAllowedSuffixes,
                    seedCookies = baseJar.toSilentSeedCookies(stage2Now),
                    userAgent = stageBaseline.userAgent,
                    previousSubCookie = previousSub,
                )
            val renewResult =
                try {
                    renewer.renew(renewRequest)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    SilentCookieRenewResult.Skipped("renewer-exception")
                }
            val completedNow = nowEpochMillis()
            when (renewResult) {
                is SilentCookieRenewResult.Renewed -> {
                    val mergedJar = baseJar.copy()
                    mergedJar.mergeSilentSeedCookies(renewResult.cookies, completedNow, previousSub, renewResult.domainsInferred)
                    val candidate =
                        mergedJar.toCredential(
                            base = stageBaseline,
                            userAgent = renewResult.userAgent ?: stageBaseline.userAgent,
                            nowEpochMillis = completedNow,
                        )
                    if (candidate.chocolate.isNotBlank()) {
                        delayConfigLoginRetry()
                        val reply = fetchConfig(candidate)
                        terminalResponse = reply.response
                        if (reply.response.isVerifiedRenewalForExpectedAccount(expectedUid)) {
                            val renewed = reply.mergeCookiesInto(candidate)
                            val response = acceptRenewal(stageBaseline, renewed, reply.response, expectedUid)
                            val active = currentCredential()
                            if (desktopRecovery && active != null && !acceptsCredential(active)) {
                                desktopWebViewCooldown = active to (completedNow + silentWebViewSkipCooldown.inWholeMilliseconds)
                            }
                            return response
                        }
                    }
                    recordWebViewFailure(stageBaseline, desktopRecovery, completedNow)
                }

                SilentCookieRenewResult.InteractiveLoginRequired -> {
                    recordWebViewFailure(stageBaseline, desktopRecovery, completedNow)
                }

                is SilentCookieRenewResult.Skipped -> {
                    nextWebViewAttemptEpochMillis = completedNow + silentWebViewSkipCooldown.inWholeMilliseconds
                }
            }
        }
        return terminalResponse.sanitizedAfterRenewalCheck(expectedUid)
    }

    private fun recordWebViewFailure(
        credential: VVoCredential,
        desktopRecovery: Boolean,
        now: Long,
    ) {
        if (desktopRecovery) {
            desktopWebViewCooldown = credential to (now + silentWebViewSkipCooldown.inWholeMilliseconds)
        } else {
            terminalExpiredCredential = credential
        }
    }

    internal suspend fun recoverSession(
        expectedAccountKey: MicroBlogKey? = accountKey,
        failedCredential: VVoCredential? = null,
        failedUrl: Url? = null,
    ): Boolean {
        val baseline = failedCredential ?: currentCredential() ?: return false
        val expectedUid = expectedAccountKey?.id ?: accountKey?.id
        if (accountKey != null && expectedUid != accountKey.id) return false

        fun changedForRequest(credential: VVoCredential): Boolean =
            if (failedUrl == null) {
                !credential.hasSameSessionMaterialAs(baseline)
            } else {
                val headers = credential.cookieHeaderFor(failedUrl)
                headers != null && headers != baseline.cookieHeaderFor(failedUrl)
            }
        return tryRenew {
            refreshMutex.withLock {
                val latest = currentCredential() ?: return@withLock false
                val response =
                    if (changedForRequest(latest)) {
                        fetchConfig(latest).response
                    } else {
                        renewSessionLocked(
                            latest,
                            VVOResponse(data = Config(login = false)),
                            expectedUid,
                            desktopRecovery = failedUrl?.host == vvoHostLong,
                            acceptsCredential = ::changedForRequest,
                        )
                    }
                response.isVerifiedRenewalForExpectedAccount(expectedUid) &&
                    currentCredential()?.let(::changedForRequest) == true
            }
        } ?: false
    }

    suspend fun getContainerIndexRecovering(
        accountKey: MicroBlogKey,
        containerId: String,
        sinceId: String? = null,
        page: Int? = null,
    ): VVOResponse<ContainerInfo> {
        val attemptedCredential = currentCredential()
        val firstResponse =
            try {
                getContainerIndex(containerId = containerId, sinceId = sinceId, page = page)
            } catch (error: ClientRequestException) {
                if (error.response.status == HttpStatusCode.Unauthorized) {
                    if (recoverSession(accountKey, attemptedCredential)) {
                        return retryContainerIndexAfterRecovery(
                            accountKey = accountKey,
                            containerId = containerId,
                            sinceId = sinceId,
                            page = page,
                        )
                    }
                    throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
                }
                throw error
            }
        if (firstResponse.ok == -100L || firstResponse.httpCode == 401L) {
            if (recoverSession(accountKey, attemptedCredential)) {
                return retryContainerIndexAfterRecovery(
                    accountKey = accountKey,
                    containerId = containerId,
                    sinceId = sinceId,
                    page = page,
                )
            }
            throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
        }
        return firstResponse
    }

    private suspend fun retryContainerIndexAfterRecovery(
        accountKey: MicroBlogKey,
        containerId: String,
        sinceId: String?,
        page: Int?,
    ): VVOResponse<ContainerInfo> {
        val retried =
            try {
                getContainerIndex(containerId = containerId, sinceId = sinceId, page = page)
            } catch (error: ClientRequestException) {
                if (error.response.status == HttpStatusCode.Unauthorized) {
                    throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
                }
                throw error
            }
        if (retried.ok == -100L || retried.httpCode == 401L) {
            throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
        }
        return retried
    }

    private suspend inline fun <T> withLoginExpiredRecovery(
        accountKey: MicroBlogKey,
        url: Url,
        block: (VVoCredential?) -> T,
    ): T {
        val attemptedCredential = activeCredential()
        return try {
            block(attemptedCredential)
        } catch (expired: LoginExpiredException) {
            if (recoverSession(accountKey, attemptedCredential, url)) {
                block(currentCredential())
            } else {
                throw expired
            }
        }
    }

    suspend fun getWebComments(
        id: String,
        flow: Int,
        maxId: Long?,
        accountKey: MicroBlogKey,
    ): HotflowData =
        withLoginExpiredRecovery(accountKey, webCommentsUrl) { credential ->
            executeGetWebComments(id = id, flow = flow, maxId = maxId, accountKey = accountKey, credential = credential)
        }

    private suspend fun executeGetWebComments(
        id: String,
        flow: Int,
        maxId: Long?,
        accountKey: MicroBlogKey,
        credential: VVoCredential?,
    ): HotflowData {
        val authHeaders = authHeaders(webCommentsUrl, credential)
        if (HttpHeaders.Cookie !in authHeaders) throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
        val response =
            webClient.get(webCommentsUrl) {
                authHeaders.forEach { (name, value) -> header(name, value) }
                headers[HttpHeaders.Referrer] = "https://$vvoHostLong/detail/${id.encodeURLPathPart()}"
                header("X-Requested-With", "XMLHttpRequest")
                accept(ContentType.Application.Json)
                parameter("id", id)
                parameter("is_reload", 1)
                parameter("is_show_bulletin", 2)
                parameter("is_mix", 0)
                parameter("fetch_level", 0)
                parameter("flow", flow)
                parameter("count", 20)
                maxId?.let { parameter("max_id", it) }
            }
        if (response.status == HttpStatusCode.Unauthorized) {
            throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
        }
        check(response.status.isSuccess()) { "Could not load Weibo comments (HTTP ${response.status.value})" }

        val envelope = response.bodyAsText().decodeJson<JsonObject>()
        val page = (envelope["data"] as? JsonObject) ?: envelope
        if ((envelope["http_code"] as? JsonPrimitive)?.longOrNull == 401L) throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
        val errorCode =
            (envelope["ok"] as? JsonPrimitive)?.longOrNull?.takeUnless { it == 1L }
                ?: (page["ok"] as? JsonPrimitive)?.longOrNull?.takeUnless { it == 1L }
        if (errorCode != null) {
            val message = ((envelope["msg"] ?: page["msg"]) as? JsonPrimitive)?.contentOrNull?.trim()
            if (errorCode == -100L) throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
            if (errorCode == 0L && message in emptyDetailMessages) return HotflowData()
            error(message ?: "Could not load Weibo comments")
        }
        check(page["data"] is JsonArray) { "Weibo comments response is missing its comments array" }
        return JSON.decodeFromJsonElement<HotflowData>(page)
    }

    suspend fun getStatusLikers(
        id: String,
        page: Int,
        accountKey: MicroBlogKey,
    ): List<StatusLiker> =
        withLoginExpiredRecovery(accountKey, statusLikersUrl) { credential ->
            executeGetStatusLikers(id = id, page = page, accountKey = accountKey, credential = credential)
        }

    private suspend fun executeGetStatusLikers(
        id: String,
        page: Int,
        accountKey: MicroBlogKey,
        credential: VVoCredential?,
    ): List<StatusLiker> {
        val authHeaders = authHeaders(statusLikersUrl, credential)
        if (HttpHeaders.Cookie !in authHeaders) throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
        val response =
            webClient.get(statusLikersUrl) {
                authHeaders.forEach { (name, value) -> header(name, value) }
                headers[HttpHeaders.Referrer] = "https://$vvoHost/detail/${id.encodeURLPathPart()}"
                header("X-Requested-With", "XMLHttpRequest")
                header("MWeibo-Pwa", "1")
                accept(ContentType.Application.Json)
                parameter("id", id)
                parameter("page", page)
            }
        if (response.status == HttpStatusCode.Unauthorized) {
            throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
        }
        check(response.status.isSuccess()) { "Could not load Weibo likes (HTTP ${response.status.value})" }
        val body = response.bodyAsText()
        if (body.trimStart().startsWith("<") && body.isVvoNoDataHtml()) return emptyList()

        val envelope = body.decodeJson<JsonObject>()
        val code = (envelope["ok"] as? JsonPrimitive)?.longOrNull
        val message = (envelope["msg"] as? JsonPrimitive)?.contentOrNull?.trim()
        if (code == -100L || (envelope["http_code"] as? JsonPrimitive)?.longOrNull == 401L) {
            throw LoginExpiredException(accountKey, VVO_PLATFORM_ID)
        }
        if (code == 0L && message in emptyDetailMessages) return emptyList()
        check(code == 1L) { message ?: "Could not load Weibo likes" }
        val rows = (envelope["data"] as? JsonObject)?.get("data")
        check(rows is JsonArray) { "Weibo likes response is missing its user list" }
        return JSON.decodeFromJsonElement<List<StatusLiker>>(rows)
    }

    suspend fun getUid(screenName: String): String? {
        val response =
            httpClientFactory {
                followRedirects = false
                install(VVOHeaderPlugin) {
                    credentialProvider = ::currentCredential
                    nowEpochMillis = this@VVOService.nowEpochMillis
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
                    credentialProvider = ::currentCredential
                    nowEpochMillis = this@VVOService.nowEpochMillis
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

    private fun VVOResponse<Config>.isLoggedInForExpectedAccount(): Boolean {
        val configData = data ?: return false
        if (configData.login != true) return false
        val expectedUid = accountKey?.id
        val actualUid = configData.uid
        return expectedUid == null || actualUid == null || actualUid == expectedUid
    }

    private fun VVOResponse<Config>.isVerifiedRenewalForExpectedAccount(expectedUid: String? = accountKey?.id): Boolean {
        val configData = data ?: return false
        if (configData.login != true || configData.uid.isNullOrBlank()) return false
        return expectedUid == null || configData.uid == expectedUid
    }

    private fun VVOResponse<Config>.sanitizedForExpectedAccount(): VVOResponse<Config> {
        val configData = data ?: return this
        if (configData.login == true && !isLoggedInForExpectedAccount()) {
            return copy(data = configData.copy(login = false, st = null))
        }
        return this
    }

    private fun VVOResponse<Config>.sanitizedAfterRenewalCheck(expectedUid: String?): VVOResponse<Config> {
        val configData = data ?: return this
        if (configData.login == true && !isVerifiedRenewalForExpectedAccount(expectedUid)) {
            return copy(data = configData.copy(login = false, st = null))
        }
        return this
    }

    private fun VVoCredential.hasSameSessionMaterialAs(other: VVoCredential?): Boolean =
        other != null &&
            chocolate == other.chocolate &&
            VVoCookieJar.fromCredential(this).toStoredCookies(0L) ==
            VVoCookieJar.fromCredential(other).toStoredCookies(0L)

    private fun VVoCredential.hasCookies(): Boolean = chocolate.isNotBlank() || cookies.isNotEmpty()

    private fun VVoCredential.cookieHeaderFor(target: Url): String? = cookieHeaderFor(target, nowEpochMillis())

    private suspend fun delayConfigLoginRetry() {
        if (configLoginRetryDelay > Duration.ZERO) {
            delay(configLoginRetryDelay)
        }
    }

    private data class ConfigReply(
        val response: VVOResponse<Config>,
        val setCookies: List<String> = emptyList(),
    )

    private suspend fun fetchConfig(credential: VVoCredential?): ConfigReply {
        val response = getSessionPage(configUrl, credential?.cookieHeaderFor(configUrl), effectiveUserAgent(credential))
        if (response.status == HttpStatusCode.Unauthorized || response.status.value in 300..399) {
            return ConfigReply(VVOResponse(data = Config(login = false), httpCode = response.status.value.toLong()))
        }
        check(response.status.isSuccess()) { "Weibo config request failed (HTTP ${response.status.value})" }
        val body = response.decodeVvoBodyOrEmpty({ VVOResponse<Config>() }) { response.body<VVOResponse<Config>>() }
        if (body.ok == -100L || body.httpCode == 401L) {
            return ConfigReply(body.copy(data = body.data?.copy(login = false, st = null)))
        }
        return ConfigReply(body, response.headers.getAll(HttpHeaders.SetCookie).orEmpty())
    }

    private suspend fun readAndSaveConfig(credential: VVoCredential?): VVOResponse<Config> {
        val reply = fetchConfig(credential)
        if (credential == null || !reply.response.isVerifiedRenewalForExpectedAccount()) return reply.response
        val updated = reply.mergeCookiesInto(credential)
        if (updated != credential && !replaceCredential(credential, updated.withRenewalTimeFrom(credential, nowEpochMillis()))) {
            return fetchConfig(currentCredential()).response
        }
        return reply.response
    }

    private fun ConfigReply.mergeCookiesInto(credential: VVoCredential): VVoCredential {
        if (setCookies.isEmpty()) return credential
        val now = nowEpochMillis()
        val jar = VVoCookieJar.fromCredential(credential)
        if (!jar.applySetCookies(configUrl, setCookies, now) || !hasValidMWeiboLoginCookies(jar.cookieMapFor(configUrl, now))) {
            return credential
        }
        return jar.toCredential(base = credential, nowEpochMillis = now)
    }

    private suspend fun acceptRenewal(
        baseline: VVoCredential,
        candidate: VVoCredential,
        response: VVOResponse<Config>,
        expectedUid: String?,
        recordAttempt: Boolean = true,
    ): VVOResponse<Config> {
        val now = nowEpochMillis()
        val updated =
            candidate
                .withRenewalTimeFrom(baseline, now)
                .copy(lastCookieRefreshAttemptEpochMillis = if (recordAttempt) now else baseline.lastCookieRefreshAttemptEpochMillis)
        if (!replaceCredential(baseline, updated)) {
            return fetchConfig(currentCredential()).response.sanitizedAfterRenewalCheck(expectedUid)
        }
        terminalExpiredCredential = null
        nextWebViewAttemptEpochMillis = 0L
        return response
    }

    private fun VVoCredential.withRenewalTimeFrom(
        previous: VVoCredential,
        now: Long,
    ): VVoCredential {
        val sub = VVoCookieJar.fromCredential(this).cookieMapFor(configUrl, now)["SUB"]
        val oldSub = VVoCookieJar.fromCredential(previous).cookieMapFor(configUrl, now)["SUB"]
        val expiry = cookieHeaderFor(configUrl, now)?.let(::vvoSessionExpiryEpochMillis)
        val oldExpiry = previous.cookieHeaderFor(configUrl, now)?.let(::vvoSessionExpiryEpochMillis)
        val renewed = !sub.isNullOrBlank() && (sub != oldSub || (expiry != null && expiry > maxOf(oldExpiry ?: now, now)))
        return copy(lastCookieRefreshEpochMillis = if (renewed) now else previous.lastCookieRefreshEpochMillis)
    }

    private fun VVoCredential.isDueForRefresh(now: Long): Boolean =
        shouldRefreshVvoCookie(listOfNotNull(lastCookieRefreshEpochMillis, lastCookieRefreshAttemptEpochMillis).maxOrNull(), now)

    private suspend fun refreshProactivelyIfStale(): VVOResponse<Config>? {
        if (!refreshCookieWhenStale || currentCredential()?.isDueForRefresh(nowEpochMillis()) != true) return null
        return tryRenew {
            refreshMutex.withLock {
                val current = currentCredential() ?: return@withLock null
                val now = nowEpochMillis()
                if (!current.isDueForRefresh(now) || current.hasSameSessionMaterialAs(terminalExpiredCredential)) return@withLock null
                val lastAttempt = lastProactiveAttempt
                if (lastAttempt?.first == current && now - lastAttempt.second < silentWebViewSkipCooldown.inWholeMilliseconds) {
                    return@withLock null
                }
                lastProactiveAttempt = current to now
                val candidate = attemptStage1HttpRefresh(current, now) ?: return@withLock null
                val mobileCookies = VVoCookieJar.fromCredential(candidate).cookieMapFor(configUrl, now)
                if (!hasValidMWeiboLoginCookies(mobileCookies)) return@withLock null
                val checked = if (candidate.hasSameSessionMaterialAs(current)) current else candidate
                val reply = fetchConfig(checked)
                if (!reply.response.isVerifiedRenewalForExpectedAccount()) return@withLock null
                val renewed = reply.mergeCookiesInto(checked)
                acceptRenewal(current, renewed, reply.response, accountKey?.id).takeIf { it.isVerifiedRenewalForExpectedAccount() }
            }
        }
    }

    private suspend fun attemptStage1HttpRefresh(
        credential: VVoCredential,
        refreshedAtEpochMillis: Long,
        startUrl: String = baseUrl,
    ): VVoCredential? {
        if (credential.chocolate.isBlank() && credential.cookies.isEmpty()) {
            return null
        }
        val jar = VVoCookieJar.fromCredential(credential)
        // Only short-circuit on m.weibo.cn ALF if neither cross-domain SSO cookies nor Stage 2 renewer exist.
        if (startUrl == baseUrl && silentCookieRenewer == null &&
            !jar.hasLongLivedSsoCookies(refreshedAtEpochMillis) &&
            isVvoSessionExpired(credential.chocolate, refreshedAtEpochMillis)
        ) {
            return null
        }

        val updatedJar =
            followRefreshRedirects(
                startUrl = startUrl,
                initialJar = jar,
                userAgent = effectiveUserAgent(credential),
                nowEpochMillis = refreshedAtEpochMillis,
            )

        return updatedJar.toCredential(
            base = credential,
            userAgent = credential.userAgent,
            nowEpochMillis = refreshedAtEpochMillis,
        )
    }

    private suspend fun followRefreshRedirects(
        startUrl: String,
        initialJar: VVoCookieJar,
        userAgent: String,
        nowEpochMillis: Long,
    ): VVoCookieJar {
        val jar = initialJar.copy()
        val pendingUrls = ArrayDeque<String>()
        pendingUrls.addLast(startUrl)
        var visitorRestoreAttempted = false
        var hops = 0

        while (pendingUrls.isNotEmpty() && hops <= REFRESH_REDIRECT_LIMIT) {
            val currentUrl = pendingUrls.removeFirst()
            val parsedUrl = runCatching { Url(currentUrl) }.getOrNull() ?: continue
            hops++

            val hopCookieHeader = jar.cookieHeaderFor(parsedUrl, nowEpochMillis)
            val response = getSessionPage(parsedUrl, hopCookieHeader, userAgent)

            jar.applySetCookies(
                requestUrl = parsedUrl,
                setCookieHeaders = response.headers.getAll(HttpHeaders.SetCookie).orEmpty(),
                nowEpochMillis = nowEpochMillis,
            )

            val location = response.headers[HttpHeaders.Location]
            if (isRefreshRedirect(response.status.value, location)) {
                val resolved = resolveRefreshRedirectUrl(current = currentUrl, location = location!!)
                if (resolved != null) {
                    pendingUrls.addFirst(resolved)
                }
                continue
            }

            if (response.status.isSuccess()) {
                val host = parsedUrl.host.lowercase()
                if (!visitorRestoreAttempted &&
                    host == "visitor.passport.weibo.cn" &&
                    parsedUrl.encodedPath.startsWith("/visitor/visitor") &&
                    parsedUrl.parameters["a"] != "restore"
                ) {
                    val visitorCookies = jar.cookieMapFor(parsedUrl, nowEpochMillis)
                    if (!visitorCookies["SRF"].isNullOrBlank()) {
                        visitorRestoreAttempted = true
                        val restoreUrl =
                            "https://visitor.passport.weibo.cn/visitor/visitor?a=restore&cb=restore_back&from=weibo&_rand=$nowEpochMillis"
                        val restoreParsedUrl = Url(restoreUrl)
                        val restoreCookieHeader = jar.cookieHeaderFor(restoreParsedUrl, nowEpochMillis)
                        val restoreResponse = getSessionPage(restoreParsedUrl, restoreCookieHeader, userAgent, referrer = currentUrl)
                        jar.applySetCookies(
                            requestUrl = restoreParsedUrl,
                            setCookieHeaders = restoreResponse.headers.getAll(HttpHeaders.SetCookie).orEmpty(),
                            nowEpochMillis = nowEpochMillis,
                        )
                        val payload = parseVisitorRestoreJsonp(restoreResponse.bodyAsText())
                        if (payload?.retcode == 20_000_000L && !payload.alt.isNullOrBlank()) {
                            val ssoV2Url =
                                "https://passport.weibo.com/sso/v2/login?entry=sso&source=visitor_restore&type=3" +
                                    "&alt=${payload.alt.encodeURLParameter()}&url=${baseUrl.encodeURLParameter()}"
                            pendingUrls.addFirst(ssoV2Url)
                        }
                    }
                } else if (host == "passport.weibo.com" && parsedUrl.encodedPath == "/sso/v2/login") {
                    val bodyText = tryRenew { response.bodyAsText() }.orEmpty()
                    val ssoTargets = extractTrustedSsoLocations(body = bodyText, baseUrl = currentUrl)
                    ssoTargets.asReversed().forEach { pendingUrls.addFirst(it) }
                }
            }
        }
        return jar
    }

    private suspend fun getSessionPage(
        url: Url,
        cookie: String?,
        userAgent: String,
        referrer: String = baseUrl,
    ): HttpResponse =
        webClient.get(url) {
            cookie?.let { header(HttpHeaders.Cookie, it) }
            header(HttpHeaders.UserAgent, userAgent)
            header(HttpHeaders.Referrer, referrer)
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
                ?.mapNotNull { it.toCookieNameValueOrNull() }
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
                        if (hops > 0) header("Referer", "https://weibo.com/")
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
                    replaceCredential(cred, cred.copy(chocolate = m))
                }
            }
            // 响应没给就用 cookie 里现有的（可能是 6 位短值）：照样发送并在诊断里标长度。
            val resolved =
                token
                    ?: pickWebXsrfToken(cookie.split(';').mapNotNull { it.toCookieNameValueOrNull() })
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
                pickWebXsrfToken(cred.chocolate.split(';').mapNotNull { it.toCookieNameValueOrNull() })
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

private fun effectiveUserAgent(credential: VVoCredential?): String =
    credential?.userAgent?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_VVO_USER_AGENT

private fun VVoCredential.cookieHeaderFor(
    target: Url,
    now: Long,
): String? {
    if (cookies.isEmpty()) return chocolate.takeIf { it.isNotBlank() }
    val scoped = VVoCookieJar.fromCredential(this).cookieMapFor(target, now)
    if (legacyDesktopCookieFallback && target.host == vvoHostLong && scoped["SUB"].isNullOrBlank()) {
        return chocolate.takeIf { it.isNotBlank() }
    }
    return scoped.entries.takeIf { it.isNotEmpty() }?.joinToString("; ") { (name, value) -> "$name=$value" }
}

private inline fun <T> tryRenew(block: () -> T): T? =
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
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
    runCatching {
        URLBuilder()
            .takeFrom(current)
            .apply {
                parameters.clear()
                takeFrom(location)
            }.build()
    }.getOrNull()
        ?.takeIf {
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
        .mapNotNull { it.toCookieNameValueOrNull() }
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
        .mapNotNull { it.toCookieNameValueOrNull() }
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

private fun String.toSetCookiePairOrNull(): Pair<String, String>? {
    val cookie = substringBefore(';').toCookieNameValueOrNull() ?: return null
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
                    parseVvoCookieExpiresEpochSeconds(attribute.substringAfter("="))
                        ?.let { it <= Clock.System.now().epochSeconds } == true
                }

                else -> {
                    false
                }
            }
        }

private class VVOHeaderConfig {
    var credentialProvider: (suspend () -> VVoCredential?)? = null
    var nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() }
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
        val credentialProvider = pluginConfig.credentialProvider
        val nowEpochMillis = pluginConfig.nowEpochMillis
        onRequest { request, _ ->
            // 网页版转发走 weibo.com（@Url 绝对地址），其余写操作走 m.weibo.cn。
            val isWebRepost =
                request.url.host == "weibo.com" &&
                    request.url.encodedPath.contains("normal_repost")
            val credential = credentialProvider?.invoke()
            val target = request.url.build()
            if (target.protocol == URLProtocol.HTTPS && target.host == vvoHost && target.port == 443 &&
                request.headers[HttpHeaders.Cookie] == null
            ) {
                credential?.cookieHeaderFor(target, nowEpochMillis())?.let {
                    request.headers.append(HttpHeaders.Cookie, it)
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
            if (request.headers[HttpHeaders.UserAgent] == null) {
                request.headers.append(
                    HttpHeaders.UserAgent,
                    if (isWrite) VVO_MOBILE_UA else effectiveUserAgent(credential),
                )
            }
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
