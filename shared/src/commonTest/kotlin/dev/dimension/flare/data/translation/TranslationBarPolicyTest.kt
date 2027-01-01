package dev.dimension.flare.data.translation

import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.TranslationDisplayState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranslationBarPolicyTest {
    private val translateClick = ClickEvent.Deeplink("flare://translate")
    private val showOriginalClick = ClickEvent.Deeplink("flare://show-original")
    private val retryClick = ClickEvent.Deeplink("flare://retry")

    private val fakeDisplayLanguageNames: (String) -> String? = { tag ->
        when (tag) {
            "ja" -> "Japanese"
            "en" -> "English"
            "fr" -> "French"
            "zh-hans" -> "Chinese (Simplified)"
            "zh-hant" -> "Chinese (Traditional)"
            "zh" -> "Chinese"
            else -> null
        }
    }

    @Test
    fun idleHiddenWhenCannotTriggerTranslationOrNoTranslatableContent() {
        assertNull(
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("ja"),
                sampleText = "これはテストです",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = false,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            ),
        )
        assertNull(
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("ja"),
                sampleText = "これはテストです",
                hasTranslatableContent = false,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            ),
        )
    }

    @Test
    fun idleHiddenWhenPlatformSourceMatchesTargetIncludingGenericChinese() {
        assertNull(
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("en-US"),
                sampleText = "Hello world",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "en",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            ),
        )
        assertNull(
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("zh"),
                sampleText = "今日大吉",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            ),
        )
        assertNull(
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("zh"),
                sampleText = "今日大吉",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hant",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            ),
        )

        val traditionalOnSimplified =
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("zh-hant"),
                sampleText = "今天我們討論這個專案的發展計劃",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(traditionalOnSimplified)
        assertEquals(TranslationBarState.Status.Idle, traditionalOnSimplified.status)
        assertEquals("zh-hant", traditionalOnSimplified.sourceLanguageCode)
        assertEquals(translateClick, traditionalOnSimplified.clickEvent)
    }

    @Test
    fun idleStillShownForExcludedLanguagesWhileAutoTranslationSkips() {
        val sample = "これはテストです"
        assertTrue(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = listOf("ja"),
                sampleText = sample,
                targetLanguage = "zh-hans",
                excludedLanguages = listOf("ja"),
            ),
        )
        val idle =
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("ja"),
                sampleText = sample,
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(idle)
        assertEquals(TranslationBarState.Status.Idle, idle.status)
        assertEquals("ja", idle.sourceLanguageCode)
        assertEquals(translateClick, idle.clickEvent)
    }

    @Test
    fun placeholderPlatformTagsIgnoredAndFallBackToLanguageDetector() {
        for (placeholder in listOf("und", "qme", "zxx", "qht", "qam", "art")) {
            val foreign =
                TranslationBarPolicy.resolve(
                    sourceLanguages = listOf(placeholder),
                    sampleText = "これはテストです",
                    hasTranslatableContent = true,
                    displayState = TranslationDisplayState.Hidden,
                    detectedSourceLanguage = null,
                    targetLanguage = "zh-hans",
                    canTriggerTranslation = true,
                    translateClickEvent = translateClick,
                    displayLanguageName = fakeDisplayLanguageNames,
                )
            assertNotNull(foreign, "Expected Idle for placeholder $placeholder with foreign text")
            assertEquals(TranslationBarState.Status.Idle, foreign.status)
            assertEquals("ja", foreign.sourceLanguageCode)

            val sameLanguage =
                TranslationBarPolicy.resolve(
                    sourceLanguages = listOf(placeholder),
                    sampleText = "今天我们讨论这个项目的发展计划",
                    hasTranslatableContent = true,
                    displayState = TranslationDisplayState.Hidden,
                    detectedSourceLanguage = null,
                    targetLanguage = "zh-hans",
                    canTriggerTranslation = true,
                    translateClickEvent = translateClick,
                    displayLanguageName = fakeDisplayLanguageNames,
                )
            assertNull(sameLanguage, "Expected null for placeholder $placeholder with same-language text")
        }

        val genericChineseFallback =
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("und"),
                sampleText = "今日大吉",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNull(genericChineseFallback)
    }

    @Test
    fun shortTextCrossScriptShowsIdleWithNullCodeAndSameScriptHidesIdle() {
        val crossScript =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = "WIP",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(crossScript)
        assertEquals(TranslationBarState.Status.Idle, crossScript.status)
        assertNull(crossScript.sourceLanguageCode)
        assertNull(crossScript.sourceLanguageDisplayName)
        assertEquals(translateClick, crossScript.clickEvent)

        val sameScript =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = "WIP",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "en",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNull(sameScript)
    }

    @Test
    fun suppressedAsUnchangedOrSameLanguageHidesIdle() {
        assertNull(
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = "WIP",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                suppressedAsUnchangedOrSameLanguage = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            ),
        )
    }

    @Test
    fun translatedResolvesSourceLanguageByPriorityAndFallsBackToNullDisplayName() {
        val fromPlatform =
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("ja"),
                sampleText = "Bonjour tout le monde, voici une nouvelle mise à jour pour le projet",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Translated,
                detectedSourceLanguage = "fr",
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                showOriginalClickEvent = showOriginalClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertEquals(
            TranslationBarState(
                status = TranslationBarState.Status.Translated,
                sourceLanguageCode = "ja",
                sourceLanguageDisplayName = "Japanese",
                clickEvent = showOriginalClick,
            ),
            fromPlatform,
        )

        val fromProvider =
            TranslationBarPolicy.resolve(
                sourceLanguages = listOf("und", "qme"),
                sampleText = "これはテストです",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Translated,
                detectedSourceLanguage = "FR",
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                showOriginalClickEvent = showOriginalClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertEquals(
            TranslationBarState(
                status = TranslationBarState.Status.Translated,
                sourceLanguageCode = "fr",
                sourceLanguageDisplayName = "French",
                clickEvent = showOriginalClick,
            ),
            fromProvider,
        )

        val fromLocalDetector =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = "これはテストです",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Translated,
                detectedSourceLanguage = "und",
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                showOriginalClickEvent = showOriginalClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertEquals(
            TranslationBarState(
                status = TranslationBarState.Status.Translated,
                sourceLanguageCode = "ja",
                sourceLanguageDisplayName = "Japanese",
                clickEvent = showOriginalClick,
            ),
            fromLocalDetector,
        )

        val fallbackNull =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = "WIP",
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Translated,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = true,
                showOriginalClickEvent = showOriginalClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertEquals(
            TranslationBarState(
                status = TranslationBarState.Status.Translated,
                sourceLanguageCode = null,
                sourceLanguageDisplayName = null,
                clickEvent = showOriginalClick,
            ),
            fallbackNull,
        )
    }

    @Test
    fun translatingAndFailedAlwaysReturnExpectedStatusAndClickEvent() {
        val translating =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = "",
                hasTranslatableContent = false,
                displayState = TranslationDisplayState.Translating,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = false,
                translateClickEvent = translateClick,
                showOriginalClickEvent = showOriginalClick,
                retryClickEvent = retryClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(translating)
        assertEquals(TranslationBarState.Status.Translating, translating.status)
        assertEquals(ClickEvent.Noop, translating.clickEvent)

        val failed =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = "",
                hasTranslatableContent = false,
                displayState = TranslationDisplayState.Failed,
                detectedSourceLanguage = null,
                targetLanguage = "zh-hans",
                canTriggerTranslation = false,
                translateClickEvent = translateClick,
                showOriginalClickEvent = showOriginalClick,
                retryClickEvent = retryClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(failed)
        assertEquals(TranslationBarState.Status.Failed, failed.status)
        assertEquals(retryClick, failed.clickEvent)
    }

    @Test
    fun shouldSkipAutoTranslationHonorsPlatformThenLocalDetectorAndDoesNotSkipWhenUnknown() {
        assertTrue(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = listOf("zh"),
                sampleText = "今日大吉",
                targetLanguage = "zh-hans",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = listOf("zh-hant"),
                sampleText = "今天我們討論這個專案的發展計劃",
                targetLanguage = "zh-hans",
                excludedLanguages = listOf("zh-hans"),
            ),
        )
        assertTrue(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = listOf("qme", "und"),
                sampleText = "今天我们讨论这个项目的发展计划",
                targetLanguage = "zh-hans",
                excludedLanguages = emptyList(),
            ),
        )
        assertTrue(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = listOf("und"),
                sampleText = "https://example.com @user #tag This is a quick update about the project",
                targetLanguage = "zh-hans",
                excludedLanguages = listOf("en-US"),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = "WIP",
                targetLanguage = "en",
                excludedLanguages = listOf("en"),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = "これはテストです",
                targetLanguage = "zh-hans",
                excludedLanguages = listOf("en", "fr"),
            ),
        )
    }

    @Test
    fun bulgarianAndAmbiguousCyrillicAreNotSuppressedAsRussian() {
        val bulgarian = "Това е нова публикация за проекта"
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = bulgarian,
                targetLanguage = "ru",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = bulgarian,
                targetLanguage = "en",
                excludedLanguages = listOf("ru"),
            ),
        )
        val bulgarianForRussian =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = bulgarian,
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "ru",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(bulgarianForRussian)
        assertEquals(TranslationBarState.Status.Idle, bulgarianForRussian.status)

        val ambiguousCyrillic = "Проект"
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = ambiguousCyrillic,
                targetLanguage = "ru",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = ambiguousCyrillic,
                targetLanguage = "en",
                excludedLanguages = listOf("ru"),
            ),
        )
        val ambiguousForEnglish =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = ambiguousCyrillic,
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "en",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(ambiguousForEnglish)
        assertEquals(TranslationBarState.Status.Idle, ambiguousForEnglish.status)
    }

    @Test
    fun marathiAndAmbiguousDevanagariOrArabicAreNotSuppressedAsHindiOrArabic() {
        val marathi = "नमस्कार, तुम्ही आज कसे आहात?"
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = marathi,
                targetLanguage = "hi",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = marathi,
                targetLanguage = "en",
                excludedLanguages = listOf("hi"),
            ),
        )
        val marathiForHindi =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = marathi,
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "hi",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(marathiForHindi)
        assertEquals(TranslationBarState.Status.Idle, marathiForHindi.status)

        val ambiguousDevanagari = "प्रोजेक्ट"
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = ambiguousDevanagari,
                targetLanguage = "hi",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = ambiguousDevanagari,
                targetLanguage = "en",
                excludedLanguages = listOf("hi"),
            ),
        )
        val devanagariForEnglish =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = ambiguousDevanagari,
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "en",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(devanagariForEnglish)
        assertEquals(TranslationBarState.Status.Idle, devanagariForEnglish.status)

        val ambiguousArabic = "سلام دوست من"
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = ambiguousArabic,
                targetLanguage = "ar",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = ambiguousArabic,
                targetLanguage = "en",
                excludedLanguages = listOf("ar"),
            ),
        )
        val arabicForEnglish =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = ambiguousArabic,
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "en",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(arabicForEnglish)
        assertEquals(TranslationBarState.Status.Idle, arabicForEnglish.status)
    }

    @Test
    fun yiddishAndAmbiguousHebrewScriptAreNotSuppressedAsHebrew() {
        val yiddish = "איך האב ליב צו לייענען ביכער"
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = yiddish,
                targetLanguage = "he",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = yiddish,
                targetLanguage = "en",
                excludedLanguages = listOf("he"),
            ),
        )
        val yiddishForHebrew =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = yiddish,
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "he",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(yiddishForHebrew)
        assertEquals(TranslationBarState.Status.Idle, yiddishForHebrew.status)

        val ambiguousHebrew = "פרויקט"
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = ambiguousHebrew,
                targetLanguage = "he",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = ambiguousHebrew,
                targetLanguage = "en",
                excludedLanguages = listOf("he"),
            ),
        )
        val hebrewScriptForEnglish =
            TranslationBarPolicy.resolve(
                sourceLanguages = emptyList(),
                sampleText = ambiguousHebrew,
                hasTranslatableContent = true,
                displayState = TranslationDisplayState.Hidden,
                detectedSourceLanguage = null,
                targetLanguage = "en",
                canTriggerTranslation = true,
                translateClickEvent = translateClick,
                displayLanguageName = fakeDisplayLanguageNames,
            )
        assertNotNull(hebrewScriptForEnglish)
        assertEquals(TranslationBarState.Status.Idle, hebrewScriptForEnglish.status)
    }
}
