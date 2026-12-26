package dev.dimension.flare.feature.plugin.wire

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
@Serializable
public data class HttpRequestV1(
    val method: String = "GET",
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val authorization: HttpAuthorizationV1? = null,
    val cookies: List<HttpCookieV1> = emptyList(),
    val body: HttpBodyV1? = null,
    val timeoutMillis: Long? = null,
    val redirect: HttpRedirectV1? = null,
)

@HiddenFromObjC
@Serializable
public enum class HttpRedirectV1 {
    @SerialName("follow")
    Follow,

    @SerialName("manual")
    Manual,
}

@HiddenFromObjC
@Serializable
public sealed interface HttpAuthorizationV1 {
    @Serializable
    @SerialName("bearer")
    public data class Bearer(
        val token: String,
    ) : HttpAuthorizationV1

    @Serializable
    @SerialName("basic")
    public data class Basic(
        val username: String,
        val password: String,
    ) : HttpAuthorizationV1
}

@HiddenFromObjC
@Serializable
public data class HttpCookieV1(
    val name: String,
    val value: String,
)

@HiddenFromObjC
@Serializable
public sealed interface HttpBodyV1 {
    @Serializable
    @SerialName("json")
    public data class Json(
        val value: JsonElement,
    ) : HttpBodyV1

    @Serializable
    @SerialName("text")
    public data class Text(
        val value: String,
        val contentType: String = "text/plain; charset=utf-8",
    ) : HttpBodyV1

    @Serializable
    @SerialName("form")
    public data class Form(
        val values: Map<String, String>,
    ) : HttpBodyV1

    @Serializable
    @SerialName("multipart")
    public data class Multipart(
        val parts: List<HttpMultipartPartV1>,
    ) : HttpBodyV1
}

@HiddenFromObjC
@Serializable
public sealed interface HttpMultipartPartV1 {
    public val name: String

    @Serializable
    @SerialName("text")
    public data class Text(
        override val name: String,
        val value: String,
        val contentType: String? = null,
    ) : HttpMultipartPartV1

    @Serializable
    @SerialName("asset")
    public data class Asset(
        override val name: String,
        val handle: String,
        val fileName: String? = null,
        val contentType: String? = null,
    ) : HttpMultipartPartV1
}

@HiddenFromObjC
@Serializable
public data class HttpResponseV1(
    val status: Int,
    val headers: Map<String, List<String>> = emptyMap(),
    val body: String,
    val url: String? = null,
    val redirectUrl: String? = null,
)

@HiddenFromObjC
@Serializable
public enum class PluginErrorCodeV1 {
    AuthenticationRequired,
    ChallengeRequired,
    NotFound,
    Validation,
    RateLimited,
    Network,
    Remote,
    Unsupported,
    InvalidResponse,
    Cancelled,
}

@HiddenFromObjC
@Serializable
public data class PluginChallengeV1(
    val url: String,
    val seedCookies: List<HttpCookieV1> = emptyList(),
)

@HiddenFromObjC
@Serializable
public data class PluginErrorV1(
    val code: PluginErrorCodeV1,
    val message: WireTextV1,
    val retryAfterSeconds: Long? = null,
    val remoteCode: String? = null,
    val challenge: PluginChallengeV1? = null,
)
