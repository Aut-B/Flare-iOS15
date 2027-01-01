package dev.dimension.flare.data.translation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LanguageDetectorJvmTest {
    @Test
    fun detectsNepaliAndPersianDistinctFromHindiAndArabicOnAndroidJvm() {
        val nepali = "नमस्ते, तपाईं आज कस्तो हुनुहुन्छ?"
        assertEquals("ne", LanguageDetector.detect(nepali).languageCode)
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = nepali,
                targetLanguage = "hi",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = nepali,
                targetLanguage = "en",
                excludedLanguages = listOf("hi"),
            ),
        )

        val persian = "سلام حال شما چطور است امروز"
        assertEquals("fa", LanguageDetector.detect(persian).languageCode)
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = persian,
                targetLanguage = "ar",
                excludedLanguages = emptyList(),
            ),
        )
        assertFalse(
            TranslationBarPolicy.shouldSkipAutoTranslation(
                sourceLanguages = emptyList(),
                sampleText = persian,
                targetLanguage = "en",
                excludedLanguages = listOf("ar"),
            ),
        )
    }
}
