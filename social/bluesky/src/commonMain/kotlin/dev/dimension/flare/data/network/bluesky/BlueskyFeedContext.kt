package dev.dimension.flare.data.network.bluesky

import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.ProxyNetwork
import dev.dimension.flare.data.network.ktorClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpClientPlugin
import io.ktor.client.request.HttpRequestPipeline
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import io.ktor.util.AttributeKey
import io.ktor.utils.io.cancel
import io.ktor.utils.io.core.remaining
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZoneContext
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import sh.christian.ozone.BlueskyJson
import sh.christian.ozone.api.model.JsonContent
import kotlin.time.Clock

internal const val BLUESKY_GEOLOCATION_ENDPOINT: String = "https://ip.bsky.app/geolocation"
internal const val HEADER_BSKY_PLATFORM: String = "x-atproto-bsky-platform"
internal const val HEADER_BSKY_GEO_COUNTRY: String = "x-atproto-bsky-geo-country"
internal const val HEADER_BSKY_GEO_REGION: String = "x-atproto-bsky-geo-region"
internal const val HEADER_BSKY_GEO_CITY: String = "x-atproto-bsky-geo-city"
internal const val HEADER_BSKY_GEO_IP: String = "x-atproto-bsky-geo-ip"
internal const val HEADER_BSKY_TIMEZONE: String = "x-atproto-bsky-timezone"
internal const val HEADER_BSKY_TOPICS: String = "x-atproto-bsky-topics"

internal val skipBlueskyAuthRefresh: AttributeKey<Boolean> = AttributeKey("bluesky-skip-auth-refresh")

private const val GET_FEED_METHOD = "app.bsky.feed.getFeed"
private const val INTERESTS_PREF_TYPE = "app.bsky.actor.defs#interestsPref"
private const val LOOKUP_TIMEOUT_MILLIS = 3_000L
private const val CACHE_SUCCESS_TTL_MILLIS = 30 * 60 * 1_000L
private const val CACHE_FAILURE_BACKOFF_MILLIS = 60 * 1_000L
private const val MAX_GEOLOCATION_CACHE_ENTRIES = 64
private const val MAX_GEOLOCATION_RESPONSE_BYTES = 64L * 1024L

// Mirrors Bluesky social-app BSKY_FEED_OWNER_DIDS: only disclose geo, timezone, platform, and topics to Bluesky-owned feeds.
private val BSKY_FEED_OWNER_DIDS =
    setOf(
        "did:plc:z72i7hdynmk6r22z27h6tvur",
        "did:plc:vpkhqolt662uhesyj6nxm7ys",
        "did:plc:q6gjnaw2blty4crticxkmujt",
    )

private val BCP47_TAG_REGEX = Regex("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*")
private val IGNORED_LANGUAGE_TAGS = setOf("und", "c", "posix")
private const val HEX_DIGITS = "0123456789ABCDEF"

internal val blueskyGeolocationResolver: BlueskyGeolocationResolver by lazy { BlueskyGeolocationResolver() }

@Serializable
internal data class BlueskyGeolocation(
    val countryCode: String? = null,
    val regionCode: String? = null,
    val city: String? = null,
    val ip: String? = null,
)

internal sealed interface BlueskyTopicsResult {
    data class Success(
        val value: String?,
    ) : BlueskyTopicsResult

    data object Failure : BlueskyTopicsResult

    data object Retryable : BlueskyTopicsResult
}

internal fun isBlueskyOwnedFeed(feedUri: String?): Boolean {
    if (feedUri.isNullOrBlank() || !feedUri.startsWith("at://")) return false
    val authority = feedUri.removePrefix("at://").substringBefore('/')
    return authority in BSKY_FEED_OWNER_DIDS
}

internal fun preferredAppleLanguageTag(preferredLanguages: List<String>): String? =
    preferredLanguages.firstNotNullOfOrNull { tag ->
        val cleaned =
            tag
                .trim()
                .substringBefore('@')
                .substringBefore('.')
                .replace('_', '-')
        cleaned.takeIf { formatBlueskyAcceptLanguage(it) != null }
    }

internal fun formatBlueskyAcceptLanguage(languageTag: String?): String? {
    val raw =
        languageTag
            ?.trim()
            ?.substringBefore('@')
            ?.substringBefore('.')
            ?.replace('_', '-')
            ?.takeIf { it.isNotEmpty() }
            ?: return null
    val rawParts = raw.split('-')
    if (rawParts.any(String::isEmpty)) return null
    // Drop BCP-47 singleton extension and private-use subtags (e.g. -u-fw-mon, -x-lvariant-POSIX).
    val extensionIndex = rawParts.indexOfFirst { it.length == 1 }
    val baseParts =
        (if (extensionIndex >= 0) rawParts.subList(0, extensionIndex) else rawParts)
            .let { parts ->
                if (parts.size > 1 && parts.last().equals("POSIX", ignoreCase = true)) {
                    parts.dropLast(1)
                } else {
                    parts
                }
            }
    if (baseParts.isEmpty()) return null
    val normalized = baseParts.joinToString("-")
    if (!BCP47_TAG_REGEX.matches(normalized)) return null
    val primary = baseParts.first().lowercase()
    if (primary in IGNORED_LANGUAGE_TAGS) return null
    return if (normalized.equals(primary, ignoreCase = true)) {
        primary
    } else {
        "$normalized,$primary;q=0.9"
    }
}

internal fun sanitizeAsciiHeaderValue(value: String?): String? {
    if (value.isNullOrBlank()) return null
    if (value.any { ch -> ch.code !in 0x20..0x7E }) return null
    return value.trim().takeIf { it.isNotEmpty() }
}

internal fun encodeBlueskyGeoCity(city: String): String {
    val bytes = city.encodeToByteArray()
    val encoded = StringBuilder(bytes.size)
    for (byte in bytes) {
        val unsigned = byte.toInt() and 0xFF
        val ch = unsigned.toChar()
        if (unsigned < 0x80 && isUriComponentSafe(ch)) {
            encoded.append(ch)
        } else {
            encoded.append('%')
            encoded.append(HEX_DIGITS[unsigned ushr 4])
            encoded.append(HEX_DIGITS[unsigned and 0x0F])
        }
    }
    return encoded.toString()
}

internal fun extractBlueskyUserInterests(preferences: List<JsonContent>): String? {
    val obj =
        preferences.firstNotNullOfOrNull { pref ->
            val element = runCatching { pref.decodeAs<JsonElement>() }.getOrNull() as? JsonObject ?: return@firstNotNullOfOrNull null
            val type = (element["\$type"] as? JsonPrimitive)?.contentOrNull
            element.takeIf { type == INTERESTS_PREF_TYPE }
        } ?: return null
    val tags =
        (obj["tags"] as? JsonArray)
            ?.mapNotNull { element ->
                val raw = (element as? JsonPrimitive)?.contentOrNull
                sanitizeTopicToken(raw)
            }.orEmpty()
    val updatedAt = sanitizeTopicToken((obj["updatedAt"] as? JsonPrimitive)?.contentOrNull)
    if (tags.isEmpty() && updatedAt == null) return null
    val interests = tags.joinToString(",")
    return if (updatedAt != null) "$interests;$updatedAt" else interests
}

internal fun defaultBlueskyTimeZoneId(): String? =
    runCatching { TimeZoneContext.System.currentTimeZoneId() }
        .getOrNull()
        ?.let(::sanitizeAsciiHeaderValue)

internal suspend fun HttpResponse.readLimitedText(maxBytes: Long): String? {
    val channel = bodyAsChannel()
    val contentLength = headers[HttpHeaders.ContentLength]?.toLongOrNull()
    if (contentLength != null && contentLength > maxBytes) {
        channel.cancel()
        return null
    }
    val source = channel.readBuffer(maxBytes + 1)
    if (source.remaining > maxBytes) {
        channel.cancel()
        return null
    }
    return source.readByteArray().decodeToString()
}

internal class BlueskyGeolocationResolver(
    private val client: HttpClient? = null,
    private val endpoint: String = BLUESKY_GEOLOCATION_ENDPOINT,
    private val proxyRevisionProvider: () -> Long = { ProxyNetwork.changes.value },
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val stateMutex = Mutex()
    private val cache = linkedMapOf<ProxyRef, CachedGeolocation>()
    private val activeLocks = mutableMapOf<ProxyRef, LockEntry>()

    suspend fun resolve(proxy: ProxyRef): BlueskyGeolocation? {
        val revision = proxyRevisionProvider()
        val now = nowMillis()
        val lockEntry =
            stateMutex.withLock {
                cache[proxy]
                    ?.takeIf { it.proxyRevision == revision && it.expiresAt > now }
                    ?.let { return it.value }
                activeLocks.getOrPut(proxy) { LockEntry() }.also { it.waiters++ }
            }

        try {
            return lockEntry.mutex.withLock {
                val currentRevision = proxyRevisionProvider()
                val currentNow = nowMillis()
                val cached =
                    stateMutex.withLock {
                        cache[proxy]?.takeIf { it.proxyRevision == currentRevision && it.expiresAt > currentNow }
                    }
                if (cached != null) return@withLock cached.value

                val resolved = fetchGeolocation(proxy)
                // If proxy settings changed while fetching, do not leak or cache the previous route's geolocation.
                if (proxyRevisionProvider() != currentRevision) {
                    return@withLock null
                }
                val completedAt = nowMillis()
                val ttl = if (resolved != null) CACHE_SUCCESS_TTL_MILLIS else CACHE_FAILURE_BACKOFF_MILLIS
                stateMutex.withLock {
                    cache.remove(proxy)
                    cache[proxy] =
                        CachedGeolocation(
                            value = resolved,
                            expiresAt = completedAt + ttl,
                            proxyRevision = currentRevision,
                        )
                    if (cache.size > MAX_GEOLOCATION_CACHE_ENTRIES) {
                        cache.remove(cache.keys.first())
                    }
                }
                resolved
            }
        } finally {
            stateMutex.withLock {
                lockEntry.waiters--
                if (lockEntry.waiters == 0 && activeLocks[proxy] === lockEntry) {
                    activeLocks.remove(proxy)
                }
            }
        }
    }

    private suspend fun fetchGeolocation(proxy: ProxyRef): BlueskyGeolocation? {
        val requestClient =
            client ?: ktorClient(proxy, protectRequestHeaders = true) {
                followRedirects = false
            }
        return try {
            withTimeoutOrNull(LOOKUP_TIMEOUT_MILLIS) {
                val response = requestClient.get(endpoint)
                if (!response.status.isSuccess()) {
                    response.bodyAsChannel().cancel()
                    return@withTimeoutOrNull null
                }
                val body = response.readLimitedText(MAX_GEOLOCATION_RESPONSE_BYTES) ?: return@withTimeoutOrNull null
                BlueskyJson.decodeFromString<BlueskyGeolocation>(body)
            }
        } catch (cause: CancellationException) {
            if (!currentCoroutineContext().isActive) throw cause
            null
        } catch (_: Throwable) {
            null
        } finally {
            if (client == null) {
                requestClient.close()
                requestClient.engine.close()
            }
        }
    }

    private class LockEntry {
        val mutex = Mutex()
        var waiters = 0
    }

    private data class CachedGeolocation(
        val value: BlueskyGeolocation?,
        val expiresAt: Long,
        val proxyRevision: Long,
    )
}

internal class BlueskyUserInterestsCache(
    private val nowMillis: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val mutex = Mutex()
    private var cached: CachedTopics? = null

    suspend fun resolve(fetch: suspend () -> BlueskyTopicsResult): String? =
        mutex.withLock {
            cached?.takeIf { it.expiresAt > nowMillis() }?.let { return@withLock it.value }
            val result =
                try {
                    withTimeoutOrNull(LOOKUP_TIMEOUT_MILLIS) { fetch() } ?: BlueskyTopicsResult.Failure
                } catch (cause: CancellationException) {
                    if (!currentCoroutineContext().isActive) throw cause
                    BlueskyTopicsResult.Failure
                } catch (_: Throwable) {
                    BlueskyTopicsResult.Failure
                }
            when (result) {
                is BlueskyTopicsResult.Success -> {
                    cached = CachedTopics(value = result.value, expiresAt = nowMillis() + CACHE_SUCCESS_TTL_MILLIS)
                    result.value
                }

                BlueskyTopicsResult.Failure -> {
                    cached = CachedTopics(value = null, expiresAt = nowMillis() + CACHE_FAILURE_BACKOFF_MILLIS)
                    null
                }

                BlueskyTopicsResult.Retryable -> {
                    null
                }
            }
        }

    private data class CachedTopics(
        val value: String?,
        val expiresAt: Long,
    )
}

internal class BlueskyFeedHeadersPlugin(
    private val localeProvider: () -> String?,
    private val platformProvider: () -> String?,
    private val timeZoneProvider: () -> String?,
    private val resolveGeolocation: suspend () -> BlueskyGeolocation?,
    private val resolveTopics: (suspend (HttpClient) -> String?)?,
) {
    class Config {
        var localeProvider: () -> String? = ::defaultBlueskyLocaleTag
        var platformProvider: () -> String? = { blueskyClientPlatform }
        var timeZoneProvider: () -> String? = ::defaultBlueskyTimeZoneId
        var resolveGeolocation: suspend () -> BlueskyGeolocation? = { null }
        var resolveTopics: (suspend (HttpClient) -> String?)? = null
    }

    companion object : HttpClientPlugin<Config, BlueskyFeedHeadersPlugin> {
        override val key = AttributeKey<BlueskyFeedHeadersPlugin>("BlueskyFeedHeadersPlugin")

        override fun prepare(block: Config.() -> Unit): BlueskyFeedHeadersPlugin {
            val config = Config().apply(block)
            return BlueskyFeedHeadersPlugin(
                localeProvider = config.localeProvider,
                platformProvider = config.platformProvider,
                timeZoneProvider = config.timeZoneProvider,
                resolveGeolocation = config.resolveGeolocation,
                resolveTopics = config.resolveTopics,
            )
        }

        override fun install(
            plugin: BlueskyFeedHeadersPlugin,
            scope: HttpClient,
        ) {
            scope.requestPipeline.intercept(HttpRequestPipeline.State) {
                val method = context.url.pathSegments.lastOrNull() ?: return@intercept
                if (!method.startsWith("app.bsky.")) return@intercept

                if (!context.headers.contains(HttpHeaders.AcceptLanguage)) {
                    formatBlueskyAcceptLanguage(plugin.localeProvider())?.let { acceptLanguage ->
                        context.headers[HttpHeaders.AcceptLanguage] = acceptLanguage
                    }
                }

                if (method != GET_FEED_METHOD) return@intercept
                val feedUri =
                    context.url.parameters
                        .getAll("feed")
                        ?.singleOrNull()
                if (!isBlueskyOwnedFeed(feedUri)) return@intercept

                sanitizeAsciiHeaderValue(plugin.platformProvider())?.let { platform ->
                    context.headers[HEADER_BSKY_PLATFORM] = platform
                }
                sanitizeAsciiHeaderValue(plugin.timeZoneProvider())?.let { timeZone ->
                    context.headers[HEADER_BSKY_TIMEZONE] = timeZone
                }

                val (geo, topics) =
                    coroutineScope {
                        val geoDeferred = async { runBestEffort { plugin.resolveGeolocation() } }
                        val topicsDeferred = plugin.resolveTopics?.let { resolver -> async { runBestEffort { resolver(scope) } } }
                        geoDeferred.await() to topicsDeferred?.await()
                    }

                sanitizeAsciiHeaderValue(geo?.countryCode)?.let { country ->
                    context.headers[HEADER_BSKY_GEO_COUNTRY] = country
                }
                sanitizeAsciiHeaderValue(geo?.regionCode)?.let { region ->
                    context.headers[HEADER_BSKY_GEO_REGION] = region
                }
                geo?.city?.trim()?.takeIf { it.isNotEmpty() }?.let { city ->
                    context.headers[HEADER_BSKY_GEO_CITY] = encodeBlueskyGeoCity(city)
                }
                sanitizeAsciiHeaderValue(geo?.ip)?.let { ip ->
                    context.headers[HEADER_BSKY_GEO_IP] = ip
                }
                sanitizeAsciiHeaderValue(topics)?.let { value ->
                    context.headers[HEADER_BSKY_TOPICS] = value
                }
            }
        }
    }
}

private fun sanitizeTopicToken(value: String?): String? =
    sanitizeAsciiHeaderValue(value)?.takeIf { token -> ',' !in token && ';' !in token }

private fun isUriComponentSafe(ch: Char): Boolean =
    ch in 'A'..'Z' ||
        ch in 'a'..'z' ||
        ch in '0'..'9' ||
        ch == '-' ||
        ch == '_' ||
        ch == '.' ||
        ch == '!' ||
        ch == '~' ||
        ch == '*' ||
        ch == '\'' ||
        ch == '(' ||
        ch == ')'

private suspend fun <T> runBestEffort(block: suspend () -> T): T? =
    try {
        block()
    } catch (cause: CancellationException) {
        if (!currentCoroutineContext().isActive) throw cause
        null
    } catch (_: Throwable) {
        null
    }
