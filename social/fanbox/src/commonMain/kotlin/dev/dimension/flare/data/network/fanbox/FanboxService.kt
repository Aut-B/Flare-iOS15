package dev.dimension.flare.data.network.fanbox

import com.fleeksoft.ksoup.Ksoup
import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.fanbox.api.FanboxResources
import dev.dimension.flare.data.network.fanbox.api.createFanboxResources
import dev.dimension.flare.data.network.ktorClient
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.platform.FANBOX_PLATFORM_ID
import dev.dimension.flare.data.platform.FANBOX_WEB_HOST
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.data.repository.RequireReLoginException
import dev.dimension.flare.model.MicroBlogKey
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.call.HttpClientCall
import io.ktor.client.call.save
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.plugin
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock
import kotlin.time.TimeSource

internal const val FANBOX_API_URL: String = "https://api.fanbox.cc/"
internal const val FANBOX_WEB_URL: String = "https://www.fanbox.cc/"
internal const val FANBOX_USER_AGENT: String =
    "Mozilla/5.0 (Linux; Android 13; Flare) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"
private const val FANBOX_JSON_ACCEPT = "application/json, text/plain, */*"
private const val FANBOX_HTML_ACCEPT = "text/html,*/*"
private const val FANBOX_CSRF_HEADER = "x-csrf-token"

private class FanboxHeaderConfig {
    lateinit var credentialProvider: suspend () -> FanboxCredential
    lateinit var nowEpochMillis: () -> Long
}

private val FanboxHeaderPlugin =
    createClientPlugin("FanboxHeaderPlugin", ::FanboxHeaderConfig) {
        val credentialProvider = pluginConfig.credentialProvider
        val nowEpochMillis = pluginConfig.nowEpochMillis
        on(SendingRequest) { request, _ ->
            if (!isTrustedFanboxCookieDomain(request.url.host)) return@on
            val credential = credentialProvider()
            val isWebHtml =
                request.url.host.equals(FANBOX_WEB_HOST, ignoreCase = true) &&
                    request.method == HttpMethod.Get
            applyFanboxRequestHeaders(
                request = request,
                credential = credential,
                accept = if (isWebHtml) FANBOX_HTML_ACCEPT else FANBOX_JSON_ACCEPT,
                nowEpochMillis = nowEpochMillis(),
            )
        }
    }

private fun applyFanboxRequestHeaders(
    request: HttpRequestBuilder,
    credential: FanboxCredential,
    accept: String,
    nowEpochMillis: Long,
) {
    val jar = FanboxCookieJar.fromCredential(credential)
    val cookieHeader = jar.cookieHeaderFor(request.url.build(), nowEpochMillis)
    request.headers.remove(HttpHeaders.Cookie)
    if (!cookieHeader.isNullOrBlank()) {
        request.headers.append(HttpHeaders.Cookie, cookieHeader)
    }

    val userAgent = credential.userAgent?.takeIf { it.isNotBlank() } ?: FANBOX_USER_AGENT
    request.headers.remove(HttpHeaders.UserAgent)
    request.headers.append(HttpHeaders.UserAgent, userAgent)

    request.headers.remove("Origin")
    request.headers.append("Origin", "https://$FANBOX_WEB_HOST")

    request.headers.remove("Referer")
    request.headers.append("Referer", FANBOX_WEB_URL)

    request.headers.remove(HttpHeaders.Accept)
    request.headers.append(HttpHeaders.Accept, accept)
}

private class FanboxServiceCore(
    private val credentialFlow: Flow<FanboxCredential>,
    private val accountKey: MicroBlogKey?,
    private val mutateCredential: (suspend ((FanboxCredential) -> FanboxCredential?) -> FanboxCredential?)?,
    httpClientFactory: (HttpClientConfig<*>.() -> Unit) -> HttpClient,
    popCrypto: FanboxPopCrypto,
    val nowEpochMillis: () -> Long,
    timeSource: TimeSource.WithComparableMarks,
) : AutoCloseable {
    private val credentialMutex = Mutex()
    private var cachedCredential: FanboxCredential? = null

    val popHandler: FanboxPopHandler =
        FanboxPopHandler(
            crypto = popCrypto,
            loadStoredKeyJwk = { currentCredential().popPrivateKeyJwk },
            saveStoredKeyJwk = { jwk ->
                updateCredentialAtomically { current ->
                    if (current.popPrivateKeyJwk == jwk) null else current.copy(popPrivateKeyJwk = jwk)
                }
            },
            getCsrfToken = { currentCredential().csrfToken },
            refreshCsrfToken = { refreshCredential().csrfToken },
            postPopEndpoint = { path, jsonBody, csrfToken ->
                postPop(path = path, jsonBody = jsonBody, csrfToken = csrfToken)
            },
            timeSource = timeSource,
        )

    val httpClient: HttpClient =
        httpClientFactory {
            expectSuccess = true
            install(FanboxHeaderPlugin) {
                this.credentialProvider = ::currentCredential
                this.nowEpochMillis = this@FanboxServiceCore.nowEpochMillis
            }
            HttpResponseValidator {
                handleResponseExceptionWithRequest { exception, _ ->
                    if (exception is ClientRequestException &&
                        exception.response.status == HttpStatusCode.Unauthorized &&
                        accountKey != null &&
                        !popHandler.isInsideProcedure()
                    ) {
                        throw RequireReLoginException(
                            accountKey = accountKey,
                            platformId = FANBOX_PLATFORM_ID,
                        )
                    }
                }
            }
        }.also { client ->
            installInterceptor(client)
        }

    val resources: FanboxResources =
        de.jensklingenberg.ktorfit
            .ktorfit {
                baseUrl(FANBOX_API_URL)
                httpClient(httpClient)
                converterFactories(ResponseConverterFactory())
            }.createFanboxResources()

    suspend fun currentCredential(): FanboxCredential =
        credentialMutex.withLock {
            cachedCredential ?: credentialFlow.first().also { cachedCredential = it }
        }

    suspend fun updateCredentialAtomically(transform: (FanboxCredential) -> FanboxCredential?): FanboxCredential =
        credentialMutex.withLock {
            val updated =
                if (mutateCredential != null) {
                    var observedCurrent: FanboxCredential? = null
                    val persisted =
                        mutateCredential.invoke { current ->
                            observedCurrent = current
                            transform(current)
                        }
                    persisted ?: observedCurrent ?: credentialFlow.first()
                } else {
                    val base = cachedCredential ?: credentialFlow.first()
                    transform(base) ?: base
                }
            cachedCredential = updated
            updated
        }

    private suspend fun fetchMetadataResponse(): Pair<FanboxMetaDataEntity, List<String>> {
        val response = httpClient.get(FANBOX_WEB_URL)
        val metadata = response.bodyAsText().toFanboxMetadata()
        val setCookies = response.headers.getAll(HttpHeaders.SetCookie).orEmpty()
        return metadata to setCookies
    }

    suspend fun metadata(): FanboxMetaDataEntity {
        val (metadata, setCookies) = fetchMetadataResponse()
        if (!metadata.context
                ?.user
                ?.userId
                .isNullOrBlank() && setCookies.isNotEmpty()
        ) {
            applySetCookies(Url(FANBOX_WEB_URL), setCookies)
        }
        return metadata
    }

    suspend fun credentialWithCsrf(forceRefresh: Boolean = false): FanboxCredential {
        val current = currentCredential()
        if (!forceRefresh && !current.csrfToken.isNullOrBlank()) {
            return current
        }
        val (metadata, setCookies) = fetchMetadataResponse()
        val user = metadata.context?.user
        if (accountKey != null && user?.userId.isNullOrBlank()) {
            if (!popHandler.isInsideProcedure()) {
                throw RequireReLoginException(
                    accountKey = accountKey,
                    platformId = FANBOX_PLATFORM_ID,
                )
            }
            throw IllegalStateException("FANBOX session is no longer authenticated")
        }
        return updateCredentialAtomically { latest ->
            val withCookies =
                if (!user?.userId.isNullOrBlank() && setCookies.isNotEmpty()) {
                    latest.withAppliedSetCookies(Url(FANBOX_WEB_URL), setCookies, nowEpochMillis()) ?: latest
                } else {
                    latest
                }
            val updated = withCookies.withMetadata(metadata)
            updated.takeIf { it != latest }
        }
    }

    suspend fun refreshCredential(): FanboxCredential = credentialWithCsrf(forceRefresh = true)

    private suspend fun postPop(
        path: String,
        jsonBody: String?,
        csrfToken: String,
    ): FanboxPopHttpResult {
        val response =
            httpClient.post("$FANBOX_API_URL$path") {
                expectSuccess = false
                header(FANBOX_CSRF_HEADER, csrfToken)
                if (jsonBody != null) {
                    setBody(TextContent(jsonBody, ContentType.Application.Json))
                }
            }
        return FanboxPopHttpResult(
            statusCode = response.status.value,
            body = response.bodyAsText(),
        )
    }

    private fun installInterceptor(client: HttpClient) {
        client.plugin(HttpSend.Plugin).intercept { context ->
            val isWebRequest =
                context.url.host.equals(FANBOX_WEB_HOST, ignoreCase = true) &&
                    context.method == HttpMethod.Get
            val popGeneration = popHandler.generation
            var call = execute(context)
            if (!isWebRequest) {
                captureSetCookiesIfAuthorized(call)
            }

            val insideProcedure = popHandler.isInsideProcedure()
            if (call.response.status == HttpStatusCode.Unauthorized && !insideProcedure && !isWebRequest) {
                call = call.save()
                val body = runCatchingNonCancellable { call.response.bodyAsText() }.getOrNull()
                if (parseFanboxApiError(body).code == "force_refresh") {
                    val refreshed = runCatchingNonCancellable { refreshCredential() }.getOrNull()
                    if (refreshed != null) {
                        updateReplayHeaders(context, refreshed)
                        call = execute(context)
                        captureSetCookiesIfAuthorized(call)
                    }
                }
            }

            if (call.response.status == HttpStatusCode.Forbidden && !insideProcedure && !isWebRequest) {
                call = call.save()
                val body = runCatchingNonCancellable { call.response.bodyAsText() }.getOrNull()
                val popError = popErrorOf(body)
                if (popError != null) {
                    val resolution = popHandler.resolve(popError, popGeneration)
                    if (resolution is FanboxPopResolution.Reused ||
                        (resolution is FanboxPopResolution.Performed && resolution.accepted)
                    ) {
                        updateReplayHeaders(context, currentCredential())
                        call = execute(context)
                        captureSetCookiesIfAuthorized(call)
                    }
                }
            }

            call
        }
    }

    private suspend fun captureSetCookiesIfAuthorized(call: HttpClientCall) {
        if (call.response.status == HttpStatusCode.Unauthorized) return
        val setCookies =
            call.response.headers
                .getAll(HttpHeaders.SetCookie)
                .orEmpty()
        if (setCookies.isEmpty()) return
        applySetCookies(call.request.url, setCookies)
    }

    private suspend fun applySetCookies(
        requestUrl: Url,
        setCookies: List<String>,
    ) {
        val now = nowEpochMillis()
        updateCredentialAtomically { latest ->
            latest.withAppliedSetCookies(requestUrl, setCookies, now)
        }
    }

    private fun updateReplayHeaders(
        request: HttpRequestBuilder,
        credential: FanboxCredential,
    ) {
        if (request.headers.contains(FANBOX_CSRF_HEADER)) {
            credential.csrfToken?.takeIf { it.isNotBlank() }?.let { csrf ->
                request.headers.remove(FANBOX_CSRF_HEADER)
                request.headers.append(FANBOX_CSRF_HEADER, csrf)
            }
        }
    }

    override fun close() {
        httpClient.close()
    }
}

internal class FanboxService private constructor(
    private val core: FanboxServiceCore,
) : FanboxResources by core.resources,
    AutoCloseable {
    constructor(
        credentialFlow: Flow<FanboxCredential>,
        accountKey: MicroBlogKey? = null,
        mutateCredential: (suspend ((FanboxCredential) -> FanboxCredential?) -> FanboxCredential?)? = null,
        proxy: ProxyRef = ProxyRef.Global,
        httpClientFactory: (HttpClientConfig<*>.() -> Unit) -> HttpClient = { config ->
            ktorClient(proxy) {
                install(ContentNegotiation) {
                    nullableFallbackJson(JSON)
                }
                config()
            }
        },
        popCrypto: FanboxPopCrypto = DefaultFanboxPopCrypto,
        nowEpochMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
        timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    ) : this(
        FanboxServiceCore(
            credentialFlow = credentialFlow,
            accountKey = accountKey,
            mutateCredential = mutateCredential,
            httpClientFactory = httpClientFactory,
            popCrypto = popCrypto,
            nowEpochMillis = nowEpochMillis,
            timeSource = timeSource,
        ),
    )

    suspend fun metadata(): FanboxMetaDataEntity = core.metadata()

    suspend fun credentialWithCsrf(): FanboxCredential = core.credentialWithCsrf(forceRefresh = false)

    suspend fun refreshCredential(): FanboxCredential = core.refreshCredential()

    suspend fun currentCredential(): FanboxCredential = core.currentCredential()

    suspend fun likePostWithCsrf(postId: String) {
        withCsrfRetry { csrfToken ->
            likePost(csrfToken = csrfToken, request = FanboxPostIdRequest(postId))
        }
    }

    suspend fun followCreatorWithCsrf(creatorUserId: String) {
        executeFollowMutation(
            block = { csrfToken -> followCreator(csrfToken = csrfToken, request = FanboxFollowRequest(creatorUserId)) },
            isIdempotent = { it.isIdempotentFollowFailure() },
        )
    }

    suspend fun unfollowCreatorWithCsrf(creatorUserId: String) {
        executeFollowMutation(
            block = { csrfToken -> unfollowCreator(csrfToken = csrfToken, request = FanboxFollowRequest(creatorUserId)) },
            isIdempotent = { it.isIdempotentUnfollowFailure() },
        )
    }

    private suspend fun executeFollowMutation(
        block: suspend (csrfToken: String) -> Unit,
        isIdempotent: (FanboxApiError) -> Boolean,
    ) {
        try {
            withCsrfRetry(block)
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.BadRequest) {
                val body = runCatchingNonCancellable { error.response.bodyAsText() }.getOrNull()
                if (isIdempotent(parseFanboxApiError(body))) {
                    return
                }
            }
            throw error
        }
    }

    private suspend fun <T> withCsrfRetry(block: suspend (csrfToken: String) -> T): T {
        val credential = credentialWithCsrf()
        return try {
            block(credential.requireCsrfToken())
        } catch (error: ClientRequestException) {
            val status = error.response.status
            if (status != HttpStatusCode.BadRequest && status != HttpStatusCode.Forbidden) {
                throw error
            }
            val body = runCatchingNonCancellable { error.response.bodyAsText() }.getOrNull()
            val apiError = parseFanboxApiError(body)
            if (popErrorOf(body) != null ||
                apiError.code == "follow_failure" ||
                apiError.isIdempotentFollowFailure() ||
                apiError.isIdempotentUnfollowFailure()
            ) {
                throw error
            }
            val refreshed = refreshCredential()
            block(refreshed.requireCsrfToken())
        }
    }

    override fun close() {
        core.close()
    }
}

private fun FanboxCredential.withAppliedSetCookies(
    requestUrl: Url,
    setCookies: List<String>,
    nowEpochMillis: Long,
): FanboxCredential? {
    val jar = FanboxCookieJar.fromCredential(this)
    return if (jar.applySetCookies(requestUrl, setCookies, nowEpochMillis)) {
        jar.applyToCredential(base = this, nowEpochMillis = nowEpochMillis)
    } else {
        null
    }
}

internal fun FanboxCredential.withMetadata(metadata: FanboxMetaDataEntity): FanboxCredential {
    val user = metadata.context?.user
    return copy(
        csrfToken = metadata.csrfToken,
        userId = user?.userId ?: userId,
        creatorId = user?.creatorId ?: creatorId,
        name = user?.name ?: name,
        iconUrl = user?.iconUrl ?: iconUrl,
        showAdultContent = user?.showAdultContent ?: showAdultContent,
        isSupporter = user?.isSupporter ?: isSupporter,
        isCreator = user?.isCreator ?: isCreator,
    )
}

internal fun FanboxCredential.requireCsrfToken(): String =
    csrfToken?.takeIf { it.isNotBlank() }
        ?: error("FANBOX CSRF token is missing")

internal data class FanboxApiError(
    val code: String? = null,
    val type: String? = null,
)

private fun FanboxApiError.isIdempotentFollowFailure(): Boolean =
    type == "follow_already_created" ||
        type == "already_followed" ||
        code == "follow_already_created" ||
        code == "already_followed"

private fun FanboxApiError.isIdempotentUnfollowFailure(): Boolean =
    type == "follow_already_deleted" ||
        code == "follow_already_deleted"

internal fun parseFanboxApiError(rawBody: String?): FanboxApiError {
    if (rawBody.isNullOrBlank()) return FanboxApiError()
    val root =
        try {
            JSON.parseToJsonElement(rawBody) as? JsonObject
        } catch (_: SerializationException) {
            null
        } ?: return FanboxApiError()
    val errorCode = (root["error"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    val bodyObj = root["body"] as? JsonObject
    val failureType = (bodyObj?.get("type") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    return FanboxApiError(code = errorCode, type = failureType)
}

internal inline fun <T> runCatchingNonCancellable(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: Exception) {
        Result.failure(failure)
    }

private fun String.toFanboxMetadata(): FanboxMetaDataEntity {
    val content =
        Ksoup
            .parse(this)
            .selectFirst("meta[name=metadata]")
            ?.attr("content")
            ?.takeIf { it.isNotBlank() }
            ?: error("FANBOX metadata is missing")
    return JSON.decodeFromString(FanboxMetaDataEntity.serializer(), content)
}
