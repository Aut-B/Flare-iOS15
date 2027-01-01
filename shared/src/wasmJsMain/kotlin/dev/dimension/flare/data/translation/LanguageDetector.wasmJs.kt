package dev.dimension.flare.data.translation

internal actual fun detectPlatformLanguage(
    cleanedText: String,
    script: TextScript,
): String? = detectByScript(cleanedText, script)
