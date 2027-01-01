package dev.dimension.flare.common

import dev.dimension.flare.data.translation.LanguageDetector

public actual object Locale {
    public actual val language: String = "en"

    public actual fun displayLanguageName(languageTag: String): String? {
        val sanitized = LanguageDetector.sanitizeLanguageTag(languageTag) ?: return null
        return when (sanitized) {
            "zh-hans" -> "zh-Hans"
            "zh-hant" -> "zh-Hant"
            else -> sanitized
        }
    }
}
