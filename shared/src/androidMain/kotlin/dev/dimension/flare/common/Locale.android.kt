package dev.dimension.flare.common

import dev.dimension.flare.data.translation.LanguageDetector
import java.util.Locale

public actual object Locale {
    public actual val language: String
        get() = Locale.getDefault().toLanguageTag()

    public actual fun displayLanguageName(languageTag: String): String? {
        val sanitized = LanguageDetector.sanitizeLanguageTag(languageTag) ?: return null
        val bcp47 =
            when (sanitized) {
                "zh-hans" -> "zh-Hans"
                "zh-hant" -> "zh-Hant"
                else -> sanitized
            }
        val displayName = Locale.forLanguageTag(bcp47).getDisplayName(Locale.getDefault())
        return displayName.takeIf { it.isNotBlank() && !it.equals(bcp47, ignoreCase = true) }
    }
}
