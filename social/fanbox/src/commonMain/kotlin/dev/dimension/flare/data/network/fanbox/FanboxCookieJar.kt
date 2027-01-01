package dev.dimension.flare.data.network.fanbox

import dev.dimension.flare.data.platform.FANBOX_HOST
import dev.dimension.flare.data.platform.FANBOX_WEB_HOST
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.data.platform.FanboxStoredCookie
import dev.dimension.flare.ui.presenter.login.LoginCookieSnapshot
import dev.dimension.flare.ui.presenter.login.LoginCookieValue
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlin.time.Clock

internal const val FANBOX_SESSION_COOKIE_NAME: String = "FANBOXSESSID"

internal val FANBOX_COOKIE_PROBE_URLS: List<String> =
    listOf(
        "https://$FANBOX_WEB_HOST/",
        "https://api.fanbox.cc/",
    )

private val FANBOX_API_ROOT_URL = Url("https://api.fanbox.cc/")
private val FANBOX_WEB_ROOT_URL = Url("https://$FANBOX_WEB_HOST/")

internal fun isTrustedFanboxCookieDomain(domain: String): Boolean {
    val normalized = domain.trim().trimStart('.').lowercase()
    return normalized == FANBOX_HOST || normalized.endsWith(".$FANBOX_HOST")
}

internal class FanboxCookieJar(
    cookies: List<FanboxStoredCookie> = emptyList(),
) {
    private val entries = mutableListOf<FanboxStoredCookie>()

    init {
        cookies.forEach { cookie ->
            val normalizedDomain =
                cookie.domain
                    .trim()
                    .trimStart('.')
                    .lowercase()
            val normalizedName = cookie.name.trim()
            if (normalizedName.isNotEmpty() && isTrustedFanboxCookieDomain(normalizedDomain)) {
                upsertExact(
                    cookie.copy(
                        name = normalizedName,
                        domain = normalizedDomain,
                        path = normalizeCookiePath(cookie.path),
                    ),
                )
            }
        }
    }

    fun cookieMapFor(
        url: Url,
        nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): Map<String, String> {
        val matched = matchingCookies(url, nowEpochMillis)
        if (matched.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (cookie in matched) {
            if (!result.containsKey(cookie.name)) {
                result[cookie.name] = cookie.value
            }
        }
        return result
    }

    fun cookieHeaderFor(
        url: Url,
        nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): String? {
        val map = cookieMapFor(url, nowEpochMillis)
        if (map.isEmpty()) return null
        return map.entries.joinToString("; ") { (name, value) -> "$name=$value" }
    }

    fun sessionIdFor(nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds()): String? =
        cookieMapFor(FANBOX_API_ROOT_URL, nowEpochMillis)[FANBOX_SESSION_COOKIE_NAME]?.takeIf { it.isNotBlank() }
            ?: cookieMapFor(FANBOX_WEB_ROOT_URL, nowEpochMillis)[FANBOX_SESSION_COOKIE_NAME]?.takeIf { it.isNotBlank() }

    fun applySetCookies(
        requestUrl: Url,
        setCookieHeaders: List<String>,
        nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): Boolean {
        if (setCookieHeaders.isEmpty()) return false
        val requestHost = requestUrl.host.lowercase()
        if (!isTrustedFanboxCookieDomain(requestHost)) return false

        var changed = false
        for (rawHeader in setCookieHeaders) {
            val parsed = parseSetCookieHeader(rawHeader, requestUrl, nowEpochMillis) ?: continue
            if (parsed.expired) {
                changed = entries.removeAll { it.hasSameKeyAs(parsed.cookie) } || changed
            } else {
                changed = upsertExact(parsed.cookie) || changed
            }
        }
        return changed
    }

    fun toStoredCookies(nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds()): List<FanboxStoredCookie> =
        entries.filter { cookie ->
            cookie.expiresAtEpochMillis == null || cookie.expiresAtEpochMillis > nowEpochMillis
        }

    fun applyToCredential(
        base: FanboxCredential,
        userAgent: String? = base.userAgent,
        nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
    ): FanboxCredential {
        val stored = toStoredCookies(nowEpochMillis)
        val resolvedSessionId = sessionIdFor(nowEpochMillis).orEmpty()
        val resolvedUserAgent = userAgent?.trim()?.takeIf { it.isNotBlank() }
        return base.copy(
            sessionId = resolvedSessionId,
            cookies = stored,
            cookiesMigrated = true,
            userAgent = resolvedUserAgent,
        )
    }

    private fun matchingCookies(
        url: Url,
        nowEpochMillis: Long,
    ): List<FanboxStoredCookie> {
        val host = url.host.lowercase()
        val path = url.encodedPath.ifEmpty { "/" }
        val isHttps = url.protocol == URLProtocol.HTTPS
        return entries
            .filter { cookie ->
                (cookie.expiresAtEpochMillis == null || cookie.expiresAtEpochMillis > nowEpochMillis) &&
                    (!cookie.secure || isHttps) &&
                    domainMatches(host, cookie.domain, cookie.hostOnly) &&
                    pathMatches(path, cookie.path)
            }.sortedWith(
                compareByDescending<FanboxStoredCookie> { it.path.length }
                    .thenByDescending { it.hostOnly }
                    .thenByDescending { it.domain.length },
            )
    }

    private fun upsertExact(cookie: FanboxStoredCookie): Boolean {
        val index = entries.indexOfFirst { it.hasSameKeyAs(cookie) }
        return if (index >= 0) {
            val previous = entries[index]
            entries[index] = cookie
            previous != cookie
        } else {
            entries += cookie
            true
        }
    }

    companion object {
        fun fromCredential(credential: FanboxCredential): FanboxCookieJar {
            val jar = FanboxCookieJar(credential.cookies)
            val isMigrated = credential.cookiesMigrated || credential.cookies.isNotEmpty()
            val legacySessionId = credential.sessionId.trim()
            if (!isMigrated && legacySessionId.isNotEmpty()) {
                jar.upsertExact(
                    FanboxStoredCookie(
                        name = FANBOX_SESSION_COOKIE_NAME,
                        value = legacySessionId,
                        domain = FANBOX_HOST,
                        hostOnly = false,
                        path = "/",
                        secure = true,
                        httpOnly = true,
                    ),
                )
            }
            return jar
        }

        fun fromRawCookieHeader(
            rawCookieHeader: String,
            domain: String = FANBOX_HOST,
            hostOnly: Boolean = false,
        ): FanboxCookieJar {
            if (rawCookieHeader.isBlank() || !isTrustedFanboxCookieDomain(domain)) {
                return FanboxCookieJar()
            }
            val normalizedDomain = domain.trim().trimStart('.').lowercase()
            val cookies =
                rawCookieHeader
                    .split(';')
                    .mapNotNull { segment -> segment.toCookieNameValueOrNull() }
                    .map { (name, value) ->
                        FanboxStoredCookie(
                            name = name,
                            value = value,
                            domain = normalizedDomain,
                            hostOnly = hostOnly,
                            path = "/",
                            secure = true,
                            httpOnly = name == FANBOX_SESSION_COOKIE_NAME,
                        )
                    }
            return FanboxCookieJar(cookies)
        }

        fun fromLoginSnapshot(
            snapshot: LoginCookieSnapshot,
            nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds(),
        ): FanboxCookieJar {
            if (snapshot.values.isEmpty()) {
                return fromRawCookieHeader(
                    rawCookieHeader = snapshot.rawHeader.orEmpty(),
                    domain = FANBOX_HOST,
                    hostOnly = false,
                )
            }
            val dedupedValues = deduplicateAttributeLessSnapshotValues(snapshot.values)
            val cookies = dedupedValues.mapNotNull { it.toStoredCookieOrNull(nowEpochMillis) }
            return FanboxCookieJar(promoteSharedRootDomainCookies(cookies))
        }
    }
}

private data class ParsedLoginCookie(
    val stored: FanboxStoredCookie,
    val domainInferred: Boolean,
)

private data class ParsedSetCookie(
    val cookie: FanboxStoredCookie,
    val expired: Boolean,
)

private fun FanboxStoredCookie.hasSameKeyAs(other: FanboxStoredCookie): Boolean =
    name == other.name && domain == other.domain && path == other.path

private fun deduplicateAttributeLessSnapshotValues(values: List<LoginCookieValue>): List<LoginCookieValue> {
    val lastAttrLessIndexByKey = HashMap<Pair<String, String>, Int>()
    values.forEachIndexed { index, item ->
        if (item.attributes == null) {
            lastAttrLessIndexByKey[item.sourceUrl to item.name.trim()] = index
        }
    }
    return values.filterIndexed { index, item ->
        item.attributes != null || lastAttrLessIndexByKey[item.sourceUrl to item.name.trim()] == index
    }
}

private fun promoteSharedRootDomainCookies(items: List<ParsedLoginCookie>): List<FanboxStoredCookie> {
    data class SharedGroupKey(
        val name: String,
        val value: String,
        val path: String,
    )

    val hostCounts = HashMap<SharedGroupKey, MutableSet<String>>()
    for (item in items) {
        if (!item.domainInferred || !item.stored.hostOnly) continue
        val key = SharedGroupKey(item.stored.name, item.stored.value, item.stored.path)
        hostCounts.getOrPut(key) { LinkedHashSet() }.add(item.stored.domain)
    }

    val emittedPromoted = HashSet<SharedGroupKey>()
    val result = ArrayList<FanboxStoredCookie>(items.size)
    for (item in items) {
        val cookie = item.stored
        if (item.domainInferred && cookie.hostOnly) {
            val key = SharedGroupKey(cookie.name, cookie.value, cookie.path)
            if ((hostCounts[key]?.size ?: 0) >= 2) {
                if (emittedPromoted.add(key)) {
                    result += cookie.copy(domain = FANBOX_HOST, hostOnly = false)
                }
                continue
            }
        }
        result += cookie
    }
    return result
}

private fun LoginCookieValue.toStoredCookieOrNull(nowEpochMillis: Long): ParsedLoginCookie? {
    val cleanName = name.trim()
    if (cleanName.isEmpty()) return null
    val attrs = attributes
    val expiresAt = attrs?.expiresAt
    if (expiresAt != null && expiresAt <= nowEpochMillis) return null

    val rawAttrDomain = attrs?.domain?.trim()?.takeIf { it.isNotEmpty() }
    val domain: String
    val hostOnly: Boolean
    if (rawAttrDomain != null) {
        val normalized = rawAttrDomain.trimStart('.').lowercase()
        if (!isTrustedFanboxCookieDomain(normalized)) return null
        domain = normalized
        hostOnly = attrs.hostOnly ?: (!rawAttrDomain.startsWith('.') && normalized != FANBOX_HOST)
    } else if (cleanName == FANBOX_SESSION_COOKIE_NAME) {
        val sourceHost = extractTrustedSourceHost(sourceUrl) ?: return null
        if (!isTrustedFanboxCookieDomain(sourceHost)) return null
        domain = FANBOX_HOST
        hostOnly = false
    } else {
        domain = extractTrustedSourceHost(sourceUrl) ?: return null
        hostOnly = true
    }

    return ParsedLoginCookie(
        stored =
            FanboxStoredCookie(
                name = cleanName,
                value = value,
                domain = domain,
                hostOnly = hostOnly,
                path = normalizeCookiePath(attrs?.path),
                expiresAtEpochMillis = expiresAt,
                secure = attrs?.secure ?: true,
                httpOnly = attrs?.httpOnly ?: (cleanName == FANBOX_SESSION_COOKIE_NAME),
            ),
        domainInferred = rawAttrDomain == null && cleanName != FANBOX_SESSION_COOKIE_NAME,
    )
}

private fun extractTrustedSourceHost(sourceUrl: String): String? {
    val host =
        runCatching { Url(sourceUrl) }
            .getOrNull()
            ?.takeIf {
                it.protocol == URLProtocol.HTTPS &&
                    it.port == URLProtocol.HTTPS.defaultPort &&
                    it.user == null &&
                    it.password == null
            }?.host
            ?.lowercase()
            ?: return null
    return host.takeIf(::isTrustedFanboxCookieDomain)
}

private fun parseSetCookieHeader(
    rawHeader: String,
    requestUrl: Url,
    nowEpochMillis: Long,
): ParsedSetCookie? {
    val parts = rawHeader.split(';')
    val (name, value) = parts.firstOrNull()?.toCookieNameValueOrNull() ?: return null
    val requestHost = requestUrl.host.lowercase()

    var domainAttr: String? = null
    var pathAttr: String? = null
    var maxAgeSeconds: Long? = null
    var expiresEpochSeconds: Long? = null
    var secure = false
    var httpOnly = false

    for (rawAttr in parts.drop(1)) {
        val trimmed = rawAttr.trim()
        if (trimmed.isEmpty()) continue
        val eqIdx = trimmed.indexOf('=')
        val attrName = (if (eqIdx >= 0) trimmed.substring(0, eqIdx) else trimmed).trim().lowercase()
        val attrVal = if (eqIdx >= 0) trimmed.substring(eqIdx + 1).trim() else ""
        when (attrName) {
            "domain" -> if (attrVal.isNotEmpty()) domainAttr = attrVal
            "path" -> if (attrVal.isNotEmpty()) pathAttr = attrVal
            "max-age" -> maxAgeSeconds = attrVal.toLongOrNull()
            "expires" -> expiresEpochSeconds = parseCookieExpiresEpochSeconds(attrVal)
            "secure" -> secure = true
            "httponly" -> httpOnly = true
        }
    }

    val domain: String
    val hostOnly: Boolean
    if (domainAttr != null) {
        val normalized = domainAttr.trimStart('.').lowercase()
        if (!isTrustedFanboxCookieDomain(normalized)) return null
        if (!domainMatches(requestHost, normalized, hostOnly = false)) return null
        domain = normalized
        hostOnly = false
    } else {
        if (!isTrustedFanboxCookieDomain(requestHost)) return null
        domain = requestHost
        hostOnly = true
    }

    val path = normalizeCookiePath(pathAttr ?: defaultCookiePath(requestUrl.encodedPath))
    val expiresAtEpochMillis: Long? =
        when {
            maxAgeSeconds != null -> {
                if (maxAgeSeconds <= 0L) {
                    return ParsedSetCookie(
                        cookie =
                            FanboxStoredCookie(
                                name = name,
                                value = value,
                                domain = domain,
                                hostOnly = hostOnly,
                                path = path,
                                secure = secure,
                                httpOnly = httpOnly,
                            ),
                        expired = true,
                    )
                }
                val maxAllowedSeconds = (Long.MAX_VALUE - nowEpochMillis) / 1_000L
                if (maxAgeSeconds >= maxAllowedSeconds) Long.MAX_VALUE else nowEpochMillis + maxAgeSeconds * 1_000L
            }

            expiresEpochSeconds != null -> {
                val millis =
                    when {
                        expiresEpochSeconds >= Long.MAX_VALUE / 1_000L -> Long.MAX_VALUE
                        expiresEpochSeconds <= Long.MIN_VALUE / 1_000L -> Long.MIN_VALUE
                        else -> expiresEpochSeconds * 1_000L
                    }
                if (millis <= nowEpochMillis) {
                    return ParsedSetCookie(
                        cookie =
                            FanboxStoredCookie(
                                name = name,
                                value = value,
                                domain = domain,
                                hostOnly = hostOnly,
                                path = path,
                                secure = secure,
                                httpOnly = httpOnly,
                            ),
                        expired = true,
                    )
                }
                millis
            }

            else -> {
                null
            }
        }

    return ParsedSetCookie(
        cookie =
            FanboxStoredCookie(
                name = name,
                value = value,
                domain = domain,
                hostOnly = hostOnly,
                path = path,
                expiresAtEpochMillis = expiresAtEpochMillis,
                secure = secure,
                httpOnly = httpOnly,
            ),
        expired = false,
    )
}

private fun String.toCookieNameValueOrNull(): Pair<String, String>? {
    val separator = indexOf('=')
    if (separator <= 0) return null
    val key = substring(0, separator).trim()
    val value = substring(separator + 1).trim()
    return if (key.isEmpty()) null else key to value
}

private fun domainMatches(
    requestHost: String,
    cookieDomain: String,
    hostOnly: Boolean,
): Boolean =
    if (hostOnly) {
        requestHost == cookieDomain
    } else {
        requestHost == cookieDomain || requestHost.endsWith(".$cookieDomain")
    }

private fun pathMatches(
    requestPath: String,
    cookiePath: String,
): Boolean {
    if (requestPath == cookiePath) return true
    if (!requestPath.startsWith(cookiePath)) return false
    return cookiePath.endsWith('/') || requestPath.getOrNull(cookiePath.length) == '/'
}

private fun normalizeCookiePath(path: String?): String {
    val trimmed = path?.trim().orEmpty()
    return if (trimmed.startsWith('/')) trimmed else "/"
}

private fun defaultCookiePath(requestPath: String): String {
    if (requestPath.isEmpty() || !requestPath.startsWith('/')) return "/"
    val lastSlash = requestPath.lastIndexOf('/')
    return if (lastSlash <= 0) "/" else requestPath.substring(0, lastSlash)
}

private fun parseCookieExpiresEpochSeconds(value: String): Long? {
    val match = CookieExpiresRegex.find(value.trim()) ?: return null
    val day = match.groupValues[1].toIntOrNull() ?: return null
    val month = monthNumber(match.groupValues[2]) ?: return null
    val year =
        match.groupValues[3]
            .toIntOrNull()
            ?.let { rawYear ->
                when (rawYear) {
                    in 0..69 -> 2000 + rawYear
                    in 70..99 -> 1900 + rawYear
                    else -> rawYear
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
