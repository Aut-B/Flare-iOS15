package dev.dimension.flare.data.translation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class LanguageDetectorTest {
    @Test
    fun detectsScriptsAndCjkVariants() {
        assertEquals("ja", LanguageDetector.detect("これはテストです").languageCode)
        assertEquals("ja", LanguageDetector.detect("進撃の巨人").languageCode)
        assertEquals("ja", LanguageDetector.detect("東京電力福島第一原発が稼働").languageCode)
        assertEquals("ja", LanguageDetector.detect("今日は東京電力福島第一原発の会議").languageCode)
        assertEquals("ko", LanguageDetector.detect("안녕하세요 반갑습니다").languageCode)
        assertEquals("zh-hans", LanguageDetector.detect("今天我们讨论这个项目的发展计划").languageCode)
        assertEquals("zh-hant", LanguageDetector.detect("今天我們討論這個專案的發展計劃").languageCode)
        assertEquals("zh-hant", LanguageDetector.detect("今天我們討論這個專案の發展計劃").languageCode)
        assertEquals("zh", LanguageDetector.detect("今日大吉").languageCode)
        assertEquals("ru", LanguageDetector.detect("Привет, как твои дела сегодня?").languageCode)
        assertEquals("bg", LanguageDetector.detect("Това е нова публикация за проекта").languageCode)
        assertEquals("uk", LanguageDetector.detect("Привіт, як твої справи сьогодні?").languageCode)
        assertEquals("ar", LanguageDetector.detect("مرحبا كيف حالك اليوم").languageCode)
        assertEquals("ur", LanguageDetector.detect("آپ کا دن کیسا گزر رہا ہے").languageCode)
        assertEquals("hi", LanguageDetector.detect("नमस्ते, आप आज कैसे हैं?").languageCode)
        assertEquals("mr", LanguageDetector.detect("नमस्कार, तुम्ही आज कसे आहात?").languageCode)
        assertEquals("he", LanguageDetector.detect("שלום, מה שלומך היום?").languageCode)
        assertEquals("yi", LanguageDetector.detect("איך האב ליב צו לייענען ביכער").languageCode)
        assertEquals("yi", LanguageDetector.detect("אַ גוטן טאָג, ווי גייט עס?").languageCode)
        assertEquals("th", LanguageDetector.detect("สวัสดีครับ วันนี้เป็นอย่างไรบ้าง").languageCode)
    }

    @Test
    fun detectsMajorLatinLanguagesAndStripsProtectedTokens() {
        assertEquals(
            "en",
            LanguageDetector.detect("https://example.com @user #tag This is a quick update about the project").languageCode,
        )
        assertEquals(
            "fr",
            LanguageDetector.detect("Bonjour tout le monde, voici une nouvelle mise à jour pour le projet").languageCode,
        )
        assertEquals(
            "es",
            LanguageDetector.detect("Hola amigos, esta es una nueva actualización para el proyecto").languageCode,
        )
        assertEquals(
            "de",
            LanguageDetector.detect("Hallo zusammen, das ist ein neues Update für das Projekt").languageCode,
        )
    }

    @Test
    fun shortAmbiguousLatinPreservesScriptWithNullLanguageCode() {
        val result = LanguageDetector.detect("WIP")
        assertNull(result.languageCode)
        assertEquals(TextScript.Latin, result.dominantScript)
    }

    @Test
    fun ambiguousCyrillicPreservesScriptAndDoesNotDefaultToRussian() {
        for (sample in listOf("Проект", "Мир")) {
            val result = LanguageDetector.detect(sample)
            assertNull(result.languageCode, "Expected null for ambiguous Cyrillic sample '$sample'")
            assertEquals(TextScript.Cyrillic, result.dominantScript)
        }

        val serbian = LanguageDetector.detect("Здраво, ово је нови пројекат")
        assertEquals(TextScript.Cyrillic, serbian.dominantScript)
        assertNotEquals("ru", serbian.languageCode)
    }

    @Test
    fun ambiguousDevanagariAndArabicPreserveScriptWithoutDefaultFallback() {
        val ambiguousDevanagari = LanguageDetector.detect("प्रोजेक्ट")
        assertNull(ambiguousDevanagari.languageCode)
        assertEquals(TextScript.Devanagari, ambiguousDevanagari.dominantScript)

        for (sample in listOf("سلام", "سلام دوست من")) {
            val ambiguousArabic = LanguageDetector.detect(sample)
            assertNull(ambiguousArabic.languageCode, "Expected null for ambiguous Arabic-script sample '$sample'")
            assertEquals(TextScript.Arabic, ambiguousArabic.dominantScript)
        }

        for (sample in listOf("שלום", "פרויקט")) {
            val ambiguousHebrew = LanguageDetector.detect(sample)
            assertNull(ambiguousHebrew.languageCode, "Expected null for ambiguous Hebrew-script sample '$sample'")
            assertEquals(TextScript.Hebrew, ambiguousHebrew.dominantScript)
        }
    }

    @Test
    fun stripsUrlsMentionsHashtagsAndPlaceholders() {
        assertEquals(TextScript.Unknown, LanguageDetector.detect("https://t.co/abc @alice #art 😂🔥").dominantScript)
        for (tag in listOf("", " ", "und", "zxx", "mul", "qme", "qht", "qam", "art", "UND")) {
            assertNull(LanguageDetector.sanitizeLanguageTag(tag))
        }
        assertEquals("ja", LanguageDetector.sanitizeLanguageTag("JA"))
        assertEquals("zh-hans", LanguageDetector.sanitizeLanguageTag("zh_CN"))
    }

    @Test
    fun stripsFencedAndInlineCodeBlocksBeforeDetection() {
        val fencedChinese = "```kotlin\nfun main() { println(\"Hello world from Kotlin\") }\n```\n今天我们讨论这个项目的发展计划"
        assertEquals("zh-hans", LanguageDetector.detect(fencedChinese).languageCode)

        val inlineChinese = "请运行 `npm run build --configuration=production` 来检查当前状态"
        assertEquals("zh-hans", LanguageDetector.detect(inlineChinese).languageCode)

        val codeOnly = "```kotlin\nfun main() { println(\"Hello world\") }\n```"
        assertEquals(TextScript.Unknown, LanguageDetector.detect(codeOnly).dominantScript)
        assertNull(LanguageDetector.detect(codeOnly).languageCode)
    }

    @Test
    fun mapsPrimaryScriptForLanguageTags() {
        assertEquals(TextScript.Han, LanguageDetector.primaryScriptForLanguage("zh-Hans"))
        assertEquals(TextScript.Han, LanguageDetector.primaryScriptForLanguage("zh_TW"))
        assertEquals(TextScript.JapaneseKana, LanguageDetector.primaryScriptForLanguage("ja"))
        assertEquals(TextScript.Hangul, LanguageDetector.primaryScriptForLanguage("ko"))
        assertEquals(TextScript.Cyrillic, LanguageDetector.primaryScriptForLanguage("uk"))
        assertEquals(TextScript.Arabic, LanguageDetector.primaryScriptForLanguage("fa"))
        assertEquals(TextScript.Hebrew, LanguageDetector.primaryScriptForLanguage("iw"))
        assertEquals(TextScript.Hebrew, LanguageDetector.primaryScriptForLanguage("yi"))
        assertEquals(TextScript.Thai, LanguageDetector.primaryScriptForLanguage("th"))
        assertEquals(TextScript.Devanagari, LanguageDetector.primaryScriptForLanguage("hi"))
        assertEquals(TextScript.Greek, LanguageDetector.primaryScriptForLanguage("el"))
        assertEquals(TextScript.Latin, LanguageDetector.primaryScriptForLanguage("en-US"))
        assertEquals(TextScript.Unknown, LanguageDetector.primaryScriptForLanguage("und"))
    }
}
