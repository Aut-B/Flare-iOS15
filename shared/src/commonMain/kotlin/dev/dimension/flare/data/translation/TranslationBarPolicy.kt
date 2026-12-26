package dev.dimension.flare.data.translation

import dev.dimension.flare.common.Locale
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.TranslationDisplayState
import kotlin.native.HiddenFromObjC

/**
 * Central policy deciding whether [TranslationBarState] is shown and resolving
 * source language metadata and auto-translation skip decisions.
 */
@HiddenFromObjC
public object TranslationBarPolicy {
    public fun resolve(
        sourceLanguages: List<String>,
        sampleText: String,
        hasTranslatableContent: Boolean,
        displayState: TranslationDisplayState,
        detectedSourceLanguage: String?,
        targetLanguage: String,
        canTriggerTranslation: Boolean,
        suppressedAsUnchangedOrSameLanguage: Boolean = false,
        translateClickEvent: ClickEvent = ClickEvent.Noop,
        showOriginalClickEvent: ClickEvent = ClickEvent.Noop,
        retryClickEvent: ClickEvent = ClickEvent.Noop,
        displayLanguageName: (String) -> String? = Locale::displayLanguageName,
    ): TranslationBarState? {
        val validPlatformLanguages = sourceLanguages.mapNotNull(LanguageDetector::sanitizeLanguageTag)
        val sanitizedDetectedSource = LanguageDetector.sanitizeLanguageTag(detectedSourceLanguage)

        return when (displayState) {
            TranslationDisplayState.Translating -> {
                TranslationBarState(
                    status = TranslationBarState.Status.Translating,
                    sourceLanguageCode = validPlatformLanguages.firstOrNull() ?: sanitizedDetectedSource,
                    clickEvent = ClickEvent.Noop,
                )
            }

            TranslationDisplayState.Translated -> {
                val resolvedSourceCode =
                    validPlatformLanguages.firstOrNull()
                        ?: sanitizedDetectedSource
                        ?: LanguageDetector.detect(sampleText).languageCode
                val resolvedDisplayName =
                    resolvedSourceCode
                        ?.let(displayLanguageName)
                        ?.takeIf { it.isNotBlank() }
                TranslationBarState(
                    status = TranslationBarState.Status.Translated,
                    sourceLanguageCode = resolvedSourceCode,
                    sourceLanguageDisplayName = resolvedDisplayName,
                    clickEvent = showOriginalClickEvent,
                )
            }

            TranslationDisplayState.Failed -> {
                TranslationBarState(
                    status = TranslationBarState.Status.Failed,
                    sourceLanguageCode = validPlatformLanguages.firstOrNull() ?: sanitizedDetectedSource,
                    clickEvent = retryClickEvent,
                )
            }

            TranslationDisplayState.Hidden -> {
                resolveIdleState(
                    validPlatformLanguages = validPlatformLanguages,
                    sampleText = sampleText,
                    hasTranslatableContent = hasTranslatableContent,
                    targetLanguage = targetLanguage,
                    canTriggerTranslation = canTriggerTranslation,
                    suppressedAsUnchangedOrSameLanguage = suppressedAsUnchangedOrSameLanguage,
                    translateClickEvent = translateClickEvent,
                )
            }
        }
    }

    internal enum class AutoTranslationSkipReason {
        SameLanguage,
        ExcludedLanguage,
    }

    public fun shouldSkipAutoTranslation(
        sourceLanguages: List<String>,
        sampleText: String,
        targetLanguage: String,
        excludedLanguages: List<String>,
    ): Boolean =
        autoTranslationSkipReason(
            sourceLanguages = sourceLanguages,
            sampleText = sampleText,
            targetLanguage = targetLanguage,
            excludedLanguages = excludedLanguages,
        ) != null

    internal fun autoTranslationSkipReason(
        sourceLanguages: List<String>,
        sampleText: String,
        targetLanguage: String,
        excludedLanguages: List<String>,
    ): AutoTranslationSkipReason? {
        val canonicalTarget = LanguageDetector.sanitizeLanguageTag(targetLanguage)
        val canonicalExcluded = excludedLanguages.mapNotNull(LanguageDetector::sanitizeLanguageTag)
        val validPlatformLanguages = sourceLanguages.mapNotNull(LanguageDetector::sanitizeLanguageTag)
        val candidateLanguages =
            if (validPlatformLanguages.isNotEmpty()) {
                validPlatformLanguages
            } else {
                listOfNotNull(LanguageDetector.detect(sampleText).languageCode)
            }
        if (candidateLanguages.isEmpty()) {
            return null
        }
        return when {
            canonicalTarget != null && candidateLanguages.any { source -> languagesMatch(source, canonicalTarget) } -> {
                AutoTranslationSkipReason.SameLanguage
            }

            candidateLanguages.any { source -> canonicalExcluded.any { excluded -> languagesMatch(source, excluded) } } -> {
                AutoTranslationSkipReason.ExcludedLanguage
            }

            else -> {
                null
            }
        }
    }

    private fun resolveIdleState(
        validPlatformLanguages: List<String>,
        sampleText: String,
        hasTranslatableContent: Boolean,
        targetLanguage: String,
        canTriggerTranslation: Boolean,
        suppressedAsUnchangedOrSameLanguage: Boolean,
        translateClickEvent: ClickEvent,
    ): TranslationBarState? {
        if (!canTriggerTranslation || !hasTranslatableContent || suppressedAsUnchangedOrSameLanguage) {
            return null
        }
        val canonicalTarget = LanguageDetector.sanitizeLanguageTag(targetLanguage)
        if (validPlatformLanguages.isNotEmpty()) {
            if (canonicalTarget != null && validPlatformLanguages.any { languagesMatch(it, canonicalTarget) }) {
                return null
            }
            return TranslationBarState(
                status = TranslationBarState.Status.Idle,
                sourceLanguageCode = validPlatformLanguages.first(),
                clickEvent = translateClickEvent,
            )
        }

        val detection = LanguageDetector.detect(sampleText)
        val detectedCode = detection.languageCode
        if (detectedCode != null) {
            if (canonicalTarget != null && languagesMatch(detectedCode, canonicalTarget)) {
                return null
            }
            return TranslationBarState(
                status = TranslationBarState.Status.Idle,
                sourceLanguageCode = detectedCode,
                clickEvent = translateClickEvent,
            )
        }

        val targetScript = canonicalTarget?.let(LanguageDetector::primaryScriptForLanguage) ?: TextScript.Unknown
        if (
            detection.dominantScript != TextScript.Unknown &&
            targetScript != TextScript.Unknown &&
            detection.dominantScript != targetScript
        ) {
            return TranslationBarState(
                status = TranslationBarState.Status.Idle,
                sourceLanguageCode = null,
                clickEvent = translateClickEvent,
            )
        }
        return null
    }

    private fun languagesMatch(
        source: String,
        target: String,
    ): Boolean {
        if (source == target) {
            return true
        }
        // Generic "zh" (common Han without simplified/traditional markers) matches both
        // "zh-hans" and "zh-hant", while explicit "zh-hans" vs "zh-hant" stay distinct.
        return (source == GENERIC_CHINESE && target in CHINESE_VARIANTS) ||
            (target == GENERIC_CHINESE && source in CHINESE_VARIANTS)
    }

    private const val GENERIC_CHINESE = "zh"
    private val CHINESE_VARIANTS = setOf("zh-hans", "zh-hant")
}
