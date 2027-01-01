package dev.dimension.flare.feature.plugin.marketplace

import dev.dimension.flare.feature.plugin.installer.FppLimits
import dev.dimension.flare.feature.plugin.manifest.isValidLocaleTag
import dev.dimension.flare.feature.plugin.manifest.normalizeLocaleTagOrNull

internal fun sanitizeMarketplaceLocaleTag(value: String?): String? = value?.trim()?.takeIf(::isValidLocaleTag)

internal fun sanitizeMarketplaceLocalizations(
    raw: Map<String, PluginMarketplaceLocalizationV1>,
): Map<String, PluginMarketplaceLocalizationV1> {
    val result = linkedMapOf<String, PluginMarketplaceLocalizationV1>()
    val seen = hashSetOf<String>()
    for ((key, value) in raw) {
        if (!isValidLocaleTag(key)) continue
        if (!seen.add(key.lowercase())) continue
        val sanitizedName =
            value.name?.takeIf {
                it.isNotBlank() && it.length <= MAX_LOCALIZED_NAME_LENGTH && it.none(Char::isISOControl)
            }
        val sanitizedDescription =
            value.description?.takeIf {
                it.isNotBlank() && it.length <= MAX_LOCALIZED_DESCRIPTION_LENGTH
            }
        if (sanitizedName == null && sanitizedDescription == null) continue
        result[key] = PluginMarketplaceLocalizationV1(name = sanitizedName, description = sanitizedDescription)
        if (result.size >= FppLimits.MAX_CATALOG_COUNT) break
    }
    return result
}

internal fun normalizeMarketplaceInputLocale(locale: String): String? = normalizeLocaleTagOrNull(locale)?.lowercase()

internal fun resolveMarketplaceLocalizedText(
    locale: String,
    defaultLocale: String?,
    localizations: Map<String, PluginMarketplaceLocalizationV1>,
    fallback: String,
    selector: (PluginMarketplaceLocalizationV1) -> String?,
): String {
    val normalized =
        buildMap {
            for ((key, value) in localizations) {
                val text = selector(value)?.takeIf(String::isNotBlank) ?: continue
                val normalizedKey = key.lowercase()
                if (normalizedKey !in this) {
                    put(normalizedKey, text)
                }
            }
        }
    if (normalized.isEmpty()) return fallback
    val candidates =
        buildList {
            normalizeMarketplaceInputLocale(locale)?.let(::add)
            add("en")
            defaultLocale?.let(::normalizeMarketplaceInputLocale)?.let(::add)
        }.distinct()
    return candidates.firstNotNullOfOrNull { tag -> resolveForTag(tag, normalized) } ?: fallback
}

private fun resolveForTag(
    tag: String,
    normalized: Map<String, String>,
): String? {
    val parts = tag.split('-')
    val language = parts[0]
    val script = parts.scriptSubtag()
    val region = parts.regionSubtag()
    return if (language == "zh") {
        val inferredScript = inferredZhScript(parts)
        if (inferredScript != null) {
            normalized[tag]
                ?: normalized["zh-$inferredScript"]
                ?: region
                    ?.takeIf { script != null && inferredZhScript(listOf("zh", it)) == inferredScript }
                    ?.let { normalized["zh-$it"] }
                ?: findMatchingZhKey(normalized, inferredScript)
                ?: normalized["zh"]
        } else {
            normalized[tag]
                ?: normalized["zh"]
                ?: normalized["zh-hans"]
                ?: findMatchingZhKey(normalized, "hans")
        }
    } else {
        normalized[tag]
            ?: script?.let { normalized["$language-$it"] }
            ?: normalized[language]
            ?: normalized.keys
                .filter { key -> key.startsWith("$language-") }
                .sortedWith(
                    compareBy(
                        { if (script != null && it.split('-').scriptSubtag() == script) 0 else 1 },
                        { it },
                    ),
                ).firstNotNullOfOrNull(normalized::get)
    }
}

private fun findMatchingZhKey(
    normalized: Map<String, String>,
    targetScript: String,
): String? {
    val preferredRegionKey = if (targetScript == "hans") "zh-cn" else "zh-tw"
    return normalized.keys
        .filter { key -> key.startsWith("zh-") && inferredZhScript(key.split('-')) == targetScript }
        .sortedWith(compareBy({ if (it == preferredRegionKey) 0 else 1 }, { it }))
        .firstNotNullOfOrNull(normalized::get)
}

private fun inferredZhScript(parts: List<String>): String? {
    val script = parts.scriptSubtag()
    if (script == "hans" || script == "hant") return script
    return when (parts.regionSubtag()) {
        "cn", "sg" -> "hans"
        "tw", "hk", "mo" -> "hant"
        else -> null
    }
}

private fun List<String>.scriptSubtag(): String? =
    drop(1)
        .takeWhile { it.length > 1 }
        .firstOrNull { it.length == 4 && it.all(Char::isLetter) }

private fun List<String>.regionSubtag(): String? =
    drop(1)
        .takeWhile { it.length > 1 }
        .firstOrNull { (it.length == 2 && it.all(Char::isLetter)) || (it.length == 3 && it.all(Char::isDigit)) }

private const val MAX_LOCALIZED_NAME_LENGTH = 128
private const val MAX_LOCALIZED_DESCRIPTION_LENGTH = 4096
