package dev.dimension.flare.data.translation

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.autoreleasepool
import platform.Foundation.NSNumber
import platform.NaturalLanguage.NLLanguageRecognizer

private const val MIN_MULTI_LANGUAGE_APPLE_CONFIDENCE = 0.75

@OptIn(BetaInteropApi::class)
internal actual fun detectPlatformLanguage(
    cleanedText: String,
    script: TextScript,
): String? {
    if (script == TextScript.Latin && cleanedText.count(Char::isLetter) < MIN_LATIN_LETTERS) {
        return null
    }
    if (script == TextScript.Hebrew) {
        return detectHebrewScriptLanguage(cleanedText)
    }
    if (script == TextScript.Cyrillic || script == TextScript.Arabic || script == TextScript.Devanagari) {
        return detectMultiLanguageAppleScript(cleanedText, script)
    }
    val recognized =
        autoreleasepool {
            NLLanguageRecognizer.dominantLanguageForString(cleanedText)
        }
    val sanitized = LanguageDetector.sanitizeLanguageTag(recognized)
    if (script == TextScript.Han && (sanitized == null || sanitized.startsWith("zh"))) {
        return detectByScript(cleanedText, TextScript.Han)
    }
    if (sanitized != null) {
        return sanitized
    }
    return if (script != TextScript.Latin) {
        detectByScript(cleanedText, script)
    } else {
        null
    }
}

@OptIn(BetaInteropApi::class)
private fun detectMultiLanguageAppleScript(
    cleanedText: String,
    script: TextScript,
): String? {
    detectByScript(cleanedText, script)?.let { return it }
    if (cleanedText.count(Char::isLetter) < MIN_MULTI_LANGUAGE_LETTERS) {
        return null
    }
    val topHypothesis =
        autoreleasepool {
            val recognizer = NLLanguageRecognizer()
            recognizer.processString(cleanedText)
            val hypotheses = recognizer.languageHypothesesWithMaximum(2uL)
            var bestTag: String? = null
            var bestConfidence = 0.0
            for ((key, value) in hypotheses) {
                val rawTag = key as? String ?: continue
                val confidence = (value as? NSNumber)?.doubleValue ?: continue
                if (confidence > bestConfidence) {
                    bestConfidence = confidence
                    bestTag = rawTag
                }
            }
            if (bestConfidence >= MIN_MULTI_LANGUAGE_APPLE_CONFIDENCE) bestTag else null
        }
    val sanitized = LanguageDetector.sanitizeLanguageTag(topHypothesis) ?: return null
    val incompatible =
        when (script) {
            TextScript.Cyrillic -> hasIncompatibleCyrillicChars(cleanedText, sanitized)
            TextScript.Arabic -> hasIncompatibleArabicChars(cleanedText, sanitized)
            TextScript.Devanagari -> hasIncompatibleDevanagariChars(cleanedText, sanitized)
            else -> false
        }
    return if (incompatible) null else sanitized
}
