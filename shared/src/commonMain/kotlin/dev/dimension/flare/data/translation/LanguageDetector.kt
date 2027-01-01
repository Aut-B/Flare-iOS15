package dev.dimension.flare.data.translation

import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public enum class TextScript {
    Unknown,
    Latin,
    Han,
    JapaneseKana,
    Hangul,
    Cyrillic,
    Arabic,
    Hebrew,
    Thai,
    Devanagari,
    Greek,
    Other,
}

@HiddenFromObjC
public data class LanguageDetectionResult(
    public val languageCode: String?,
    public val dominantScript: TextScript,
)

internal object LanguageDetector {
    private val INVALID_LANGUAGE_TAGS = setOf("und", "zxx", "mul", "qme", "qht", "qam", "art")

    private val LATIN_LANGUAGES =
        setOf(
            "en",
            "es",
            "fr",
            "de",
            "pt",
            "it",
            "nl",
            "vi",
            "id",
            "tr",
            "pl",
            "sv",
            "no",
            "nb",
            "nn",
            "da",
            "fi",
            "cs",
            "ro",
            "ca",
            "hu",
            "ms",
            "tl",
            "fil",
            "sk",
            "hr",
            "sl",
            "et",
            "lv",
            "lt",
            "is",
            "ga",
            "cy",
            "eu",
            "gl",
            "af",
            "sw",
            "sq",
            "bs",
            "uz",
            "az",
            "la",
            "eo",
        )

    fun detect(text: String): LanguageDetectionResult {
        val cleaned = preprocessForLanguageDetection(text)
        val dominantScript = analyzeDominantScript(cleaned)
        if (dominantScript == TextScript.Unknown) {
            return LanguageDetectionResult(
                languageCode = null,
                dominantScript = TextScript.Unknown,
            )
        }
        val languageCode = sanitizeLanguageTag(detectPlatformLanguage(cleaned, dominantScript))
        return LanguageDetectionResult(
            languageCode = languageCode,
            dominantScript = dominantScript,
        )
    }

    fun sanitizeLanguageTag(tag: String?): String? {
        val canonical = tag?.let(::canonicalTranslationLanguage) ?: return null
        return canonical.takeUnless { it in INVALID_LANGUAGE_TAGS }
    }

    fun primaryScriptForLanguage(languageTag: String): TextScript {
        val canonical = sanitizeLanguageTag(languageTag) ?: return TextScript.Unknown
        return when {
            canonical.startsWith("zh") -> TextScript.Han
            canonical == "ja" -> TextScript.JapaneseKana
            canonical == "ko" -> TextScript.Hangul
            canonical in CYRILLIC_LANGUAGES -> TextScript.Cyrillic
            canonical in ARABIC_LANGUAGES -> TextScript.Arabic
            canonical in HEBREW_LANGUAGES -> TextScript.Hebrew
            canonical == "th" -> TextScript.Thai
            canonical in DEVANAGARI_LANGUAGES -> TextScript.Devanagari
            canonical == "el" -> TextScript.Greek
            canonical in LATIN_LANGUAGES -> TextScript.Latin
            else -> TextScript.Other
        }
    }

    private val CYRILLIC_LANGUAGES = setOf("ru", "uk", "bg", "sr", "be", "mk")
    private val ARABIC_LANGUAGES = setOf("ar", "fa", "ur")
    private val HEBREW_LANGUAGES = setOf("he", "iw", "yi")
    private val DEVANAGARI_LANGUAGES = setOf("hi", "mr", "ne")
}

internal const val MIN_LATIN_LETTERS: Int = 6
internal const val MIN_MULTI_LANGUAGE_LETTERS: Int = 6

internal expect fun detectPlatformLanguage(
    cleanedText: String,
    script: TextScript,
): String?

private val fencedCodeBlockPattern = Regex("```[\\s\\S]*?```")
private val inlineCodeSpanPattern = Regex("`[^`\\r\\n]+`")

internal fun preprocessForLanguageDetection(text: String): String {
    if (text.isBlank()) {
        return ""
    }
    val withoutCodeBlocks =
        inlineCodeSpanPattern.replace(
            fencedCodeBlockPattern.replace(text, " "),
            " ",
        )
    val withoutProtectedTokens = PreTranslationContentRules.protectedTranslationPattern.replace(withoutCodeBlocks, " ")
    val builder = StringBuilder(withoutProtectedTokens.length)
    var previousWasSpace = true
    var index = 0
    while (index < withoutProtectedTokens.length) {
        val current = withoutProtectedTokens[index]
        if (current.isHighSurrogate() && index + 1 < withoutProtectedTokens.length) {
            val next = withoutProtectedTokens[index + 1]
            if (next.isLowSurrogate()) {
                val codePoint = toCodePoint(current, next)
                if (codePoint in CJK_EXTENSION_RANGE) {
                    builder.append(current)
                    builder.append(next)
                    previousWasSpace = false
                } else if (!previousWasSpace) {
                    builder.append(' ')
                    previousWasSpace = true
                }
                index += 2
                continue
            }
        }
        val keepContractionApostrophe =
            (current == '\'' || current == '’') &&
                index > 0 &&
                index + 1 < withoutProtectedTokens.length &&
                withoutProtectedTokens[index - 1].isLetter() &&
                withoutProtectedTokens[index + 1].isLetter()
        if (current.isLetter() || current.isCombiningMark() || keepContractionApostrophe) {
            builder.append(current)
            previousWasSpace = false
        } else if (!previousWasSpace) {
            builder.append(' ')
            previousWasSpace = true
        }
        index += 1
    }
    return builder.toString().trim()
}

internal fun analyzeDominantScript(cleanedText: String): TextScript {
    if (cleanedText.isBlank()) {
        return TextScript.Unknown
    }
    var latinCount = 0
    var hanCount = 0
    var kanaCount = 0
    var singleKana: Char? = null
    var hangulCount = 0
    var cyrillicCount = 0
    var arabicCount = 0
    var hebrewCount = 0
    var thaiCount = 0
    var devanagariCount = 0
    var greekCount = 0
    var otherCount = 0

    var index = 0
    while (index < cleanedText.length) {
        val current = cleanedText[index]
        if (current.isHighSurrogate() && index + 1 < cleanedText.length) {
            val next = cleanedText[index + 1]
            if (next.isLowSurrogate()) {
                val codePoint = toCodePoint(current, next)
                if (codePoint in CJK_EXTENSION_RANGE) {
                    hanCount += 1
                }
                index += 2
                continue
            }
        }
        if (current.isLetter()) {
            when (classifyBmpLetter(current)) {
                TextScript.Latin -> latinCount += 1
                TextScript.Han -> hanCount += 1
                TextScript.JapaneseKana -> {
                    kanaCount += 1
                    if (kanaCount == 1) singleKana = current
                }
                TextScript.Hangul -> hangulCount += 1
                TextScript.Cyrillic -> cyrillicCount += 1
                TextScript.Arabic -> arabicCount += 1
                TextScript.Hebrew -> hebrewCount += 1
                TextScript.Thai -> thaiCount += 1
                TextScript.Devanagari -> devanagariCount += 1
                TextScript.Greek -> greekCount += 1
                else -> otherCount += 1
            }
        }
        index += 1
    }

    // Japanese frequently contains more Kanji than Kana; fold Han into JapaneseKana
    // for 2+ Kana, any non-'の' Kana, or when a single 'の' is a meaningful share.
    val shouldFoldHanIntoJapanese =
        kanaCount >= 2 ||
            (kanaCount == 1 && (singleKana != 'の' || kanaCount * 6 >= kanaCount + hanCount))
    if (shouldFoldHanIntoJapanese) {
        kanaCount += hanCount
        hanCount = 0
    }

    var dominantScript = TextScript.Unknown
    var maxCount = 0
    fun consider(
        script: TextScript,
        count: Int,
    ) {
        if (count > maxCount) {
            maxCount = count
            dominantScript = script
        }
    }

    consider(TextScript.JapaneseKana, kanaCount)
    consider(TextScript.Han, hanCount)
    consider(TextScript.Hangul, hangulCount)
    consider(TextScript.Latin, latinCount)
    consider(TextScript.Cyrillic, cyrillicCount)
    consider(TextScript.Arabic, arabicCount)
    consider(TextScript.Hebrew, hebrewCount)
    consider(TextScript.Thai, thaiCount)
    consider(TextScript.Devanagari, devanagariCount)
    consider(TextScript.Greek, greekCount)
    consider(TextScript.Other, otherCount)

    return dominantScript
}

internal fun detectByScript(cleanedText: String): String? =
    detectByScript(cleanedText, analyzeDominantScript(cleanedText))

internal fun detectByScript(
    cleanedText: String,
    script: TextScript,
): String? =
    when (script) {
        TextScript.JapaneseKana -> "ja"
        TextScript.Hangul -> "ko"
        TextScript.Han -> detectChineseVariant(cleanedText)
        TextScript.Cyrillic -> detectCyrillicLanguage(cleanedText)
        TextScript.Arabic -> detectArabicLanguage(cleanedText)
        TextScript.Hebrew -> detectHebrewUniqueLanguage(cleanedText)
        TextScript.Thai -> "th"
        TextScript.Devanagari -> null
        TextScript.Greek -> "el"
        TextScript.Latin, TextScript.Unknown, TextScript.Other -> null
    }

private fun detectChineseVariant(text: String): String {
    var simplifiedScore = 0
    var traditionalScore = 0
    for (ch in text) {
        when (ch) {
            in SIMPLIFIED_ONLY_HAN -> simplifiedScore += 1
            in TRADITIONAL_ONLY_HAN -> traditionalScore += 1
        }
    }
    return when {
        simplifiedScore > traditionalScore -> "zh-hans"
        traditionalScore > simplifiedScore -> "zh-hant"
        else -> "zh"
    }
}

private fun detectCyrillicLanguage(text: String): String? {
    var detected: String? = null
    for (ch in text) {
        val candidate =
            when (ch.lowercaseChar()) {
                'ї', 'є', 'ґ' -> "uk"
                'ђ', 'ћ' -> "sr"
                'ѓ', 'ќ', 'ѕ' -> "mk"
                'ў' -> "be"
                else -> null
            } ?: continue
        if (detected != null && detected != candidate) {
            return null
        }
        detected = candidate
    }
    return detected
}

internal fun hasIncompatibleCyrillicChars(
    text: String,
    languageCode: String,
): Boolean {
    val forbidden =
        when (languageCode) {
            "ru" -> RU_FORBIDDEN_CYRILLIC_CHARS
            "bg" -> BG_FORBIDDEN_CYRILLIC_CHARS
            "uk" -> UK_FORBIDDEN_CYRILLIC_CHARS
            "sr" -> SR_FORBIDDEN_CYRILLIC_CHARS
            "be" -> BE_FORBIDDEN_CYRILLIC_CHARS
            else -> return false
        }
    return text.any { it.lowercaseChar() in forbidden }
}

private val RU_FORBIDDEN_CYRILLIC_CHARS = setOf('і', 'ї', 'є', 'ґ', 'ў', 'ђ', 'ћ', 'ј', 'љ', 'њ', 'џ', 'ѓ', 'ќ', 'ѕ')
private val BG_FORBIDDEN_CYRILLIC_CHARS = setOf('ы', 'э', 'ё', 'і', 'ї', 'є', 'ґ', 'ў', 'ђ', 'ћ', 'ј', 'љ', 'њ', 'џ', 'ѓ', 'ќ', 'ѕ')
private val UK_FORBIDDEN_CYRILLIC_CHARS = setOf('ы', 'э', 'ё', 'ъ', 'ў', 'ђ', 'ћ', 'ј', 'љ', 'њ', 'џ', 'ѓ', 'ќ', 'ѕ')
private val SR_FORBIDDEN_CYRILLIC_CHARS = setOf('ы', 'э', 'ё', 'ъ', 'ь', 'й', 'щ', 'ю', 'я', 'і', 'ї', 'є', 'ґ', 'ў', 'ѓ', 'ќ', 'ѕ')
private val BE_FORBIDDEN_CYRILLIC_CHARS = setOf('ъ', 'щ', 'ї', 'є', 'ґ', 'ђ', 'ћ', 'ј', 'љ', 'њ', 'џ', 'ѓ', 'ќ', 'ѕ')

private fun detectArabicLanguage(text: String): String? {
    for (ch in text) {
        if (ch in URDU_EXCLUSIVE_CHARS) {
            return "ur"
        }
    }
    return null
}

internal fun hasIncompatibleArabicChars(
    text: String,
    languageCode: String,
): Boolean {
    val forbidden =
        when (languageCode) {
            "ar" -> AR_FORBIDDEN_CHARS
            "fa" -> FA_FORBIDDEN_CHARS
            "ur" -> UR_FORBIDDEN_CHARS
            else -> return false
        }
    return text.any { it in forbidden }
}

internal fun hasIncompatibleDevanagariChars(
    text: String,
    languageCode: String,
): Boolean =
    when (languageCode) {
        "hi", "ne" -> text.any { it == '\u0933' }
        else -> false
    }

private fun detectHebrewUniqueLanguage(text: String): String? =
    if (text.any { it in YIDDISH_LIGATURE_CHARS }) "yi" else null

internal fun detectHebrewScriptLanguage(cleanedText: String): String? {
    detectHebrewUniqueLanguage(cleanedText)?.let { return it }
    if (cleanedText.count(Char::isLetter) < MIN_MULTI_LANGUAGE_LETTERS) {
        return null
    }
    val stripped =
        buildString(cleanedText.length) {
            for (ch in cleanedText) {
                if (ch !in HEBREW_DIACRITIC_RANGE) {
                    append(ch)
                }
            }
        }
    val wordCounts = mutableMapOf<String, Int>()
    for (token in stripped.split(' ')) {
        if (token.isNotEmpty()) {
            wordCounts[token] = (wordCounts[token] ?: 0) + 1
        }
    }
    var heScore = 0.0
    var yiScore = 0.0
    for ((word, rawCount) in wordCounts) {
        val effectiveCount = rawCount.coerceAtMost(2)
        val inHe = word in HEBREW_STOPWORDS
        val inYi = word in YIDDISH_STOPWORDS
        when {
            inHe && inYi -> {
                heScore += 1.77 * effectiveCount
                yiScore += 1.77 * effectiveCount
            }

            inHe -> {
                heScore += 2.5 * effectiveCount
            }

            inYi -> {
                yiScore += 2.5 * effectiveCount
            }
        }
    }
    val padded = " $stripped "
    val seenTrigrams = mutableMapOf<String, Int>()
    for (i in 0..padded.length - 3) {
        val trigram = padded.substring(i, i + 3)
        if (trigram in HEBREW_TRIGRAMS || trigram in YIDDISH_TRIGRAMS) {
            seenTrigrams[trigram] = (seenTrigrams[trigram] ?: 0) + 1
        }
    }
    for ((trigram, rawCount) in seenTrigrams) {
        val effectiveCount = rawCount.coerceAtMost(2)
        val inHe = trigram in HEBREW_TRIGRAMS
        val inYi = trigram in YIDDISH_TRIGRAMS
        when {
            inHe && inYi -> {
                heScore += 0.32 * effectiveCount
                yiScore += 0.32 * effectiveCount
            }

            inHe -> {
                heScore += 0.45 * effectiveCount
            }

            inYi -> {
                yiScore += 0.45 * effectiveCount
            }
        }
    }
    return when {
        heScore >= 3.0 && heScore - yiScore >= 1.2 -> "he"
        yiScore >= 3.0 && yiScore - heScore >= 1.2 -> "yi"
        else -> null
    }
}

private val YIDDISH_LIGATURE_CHARS = setOf('\u05F0', '\u05F1', '\u05F2')
private val HEBREW_DIACRITIC_RANGE = '\u0591'..'\u05C7'

private val HEBREW_STOPWORDS =
    setOf(
        "זה", "זאת", "זהו", "הוא", "היא", "הם", "הן", "אני", "אתה", "את", "אנחנו", "אתם",
        "של", "שלי", "שלך", "שלנו", "שלהם", "על", "אל", "עם", "לא", "כן", "גם", "אבל", "או",
        "כי", "אם", "מה", "מי", "איך", "למה", "איפה", "מתי", "שלומך", "היום", "מחר", "חדש",
        "חדשה", "חדשים", "תודה", "בבקשה", "מאוד", "רק", "עוד", "כבר", "כאן", "שם", "היה",
        "היתה", "היו", "יהיה", "יש", "אין", "אפשר", "צריך", "כל", "בין", "אחרי", "לפני",
        "כדי", "אשר", "עדכון", "הפרויקט",
    )

private val YIDDISH_STOPWORDS =
    setOf(
        "איך", "האב", "האט", "האבן", "ליב", "צו", "לייענען", "ביכער", "און", "איז", "די",
        "דער", "דאס", "נישט", "ניט", "וואס", "מיט", "אין", "אויף", "פאר", "פון", "וועגן",
        "אבער", "אדער", "אויך", "זיין", "זענען", "וועט", "קען", "עס", "ער", "זי", "מיר",
        "איר", "זיי", "גוטן", "טאג", "ווי", "גייט", "מענטשן", "נייע", "א", "דא", "דארט",
        "וועלן", "געווען", "אלע", "זייער", "נאר", "נאך", "שוין", "ווען", "ווו",
    )

private val HEBREW_TRIGRAMS =
    setOf(
        " של", "של ", " על", "על ", " את", "את ", " לא", "לא ", " זה", "זה ", " הוא", "הוא",
        " היא", "היא", " גם", "גם ", " מה", "מה ", "יום", "ים ", "ות ", "חדש", "שלו", "לומ",
        "עדכ", "כון", "לנו", "אבל", "אפש", "צרי",
    )

private val YIDDISH_TRIGRAMS =
    setOf(
        " או", "און", "ון ", " אי", "איז", "יז ", " די", "די ", " דע", "דער", "ער ", " דא",
        "דאס", "אס ", " ני", "ניש", "ישט", " וו", "ווא", "אס ", " מי", "מיט", " צו", "צו ",
        " פו", "פון", "האב", "ייע", "נען", "ען ", "גוט", "גיי", "ייט", "ויף", "ויך",
    )

private val URDU_EXCLUSIVE_CHARS = setOf('ٹ', 'ڈ', 'ڑ', 'ں', 'ے', 'ھ', 'ہ')
private val PERSIAN_URDU_SHARED_CHARS = setOf('پ', 'چ', 'ژ', 'گ', '\u06CC', '\u06A9')
private val ARABIC_EXCLUSIVE_CHARS = setOf('ة', '\u064A', '\u0643')
private val AR_FORBIDDEN_CHARS = PERSIAN_URDU_SHARED_CHARS + URDU_EXCLUSIVE_CHARS
private val FA_FORBIDDEN_CHARS = URDU_EXCLUSIVE_CHARS + ARABIC_EXCLUSIVE_CHARS
private val UR_FORBIDDEN_CHARS = ARABIC_EXCLUSIVE_CHARS

private fun classifyBmpLetter(ch: Char): TextScript =
    when {
        ch in 'A'..'Z' ||
            ch in 'a'..'z' ||
            ch in '\u00C0'..'\u024F' ||
            ch in '\u1E00'..'\u1EFF' -> TextScript.Latin

        ch in '\u3040'..'\u309F' ||
            ch in '\u30A0'..'\u30FF' ||
            ch in '\u31F0'..'\u31FF' ||
            ch in '\uFF66'..'\uFF9F' -> TextScript.JapaneseKana

        ch in '\u4E00'..'\u9FFF' ||
            ch in '\u3400'..'\u4DBF' ||
            ch in '\uF900'..'\uFAFF' -> TextScript.Han

        ch in '\uAC00'..'\uD7AF' ||
            ch in '\u1100'..'\u11FF' ||
            ch in '\u3130'..'\u318F' -> TextScript.Hangul

        ch in '\u0400'..'\u052F' -> TextScript.Cyrillic

        ch in '\u0600'..'\u06FF' ||
            ch in '\u0750'..'\u077F' ||
            ch in '\u08A0'..'\u08FF' ||
            ch in '\uFB50'..'\uFDFF' ||
            ch in '\uFE70'..'\uFEFF' -> TextScript.Arabic

        ch in '\u0590'..'\u05FF' -> TextScript.Hebrew

        ch in '\u0E00'..'\u0E7F' -> TextScript.Thai

        ch in '\u0900'..'\u097F' -> TextScript.Devanagari

        ch in '\u0370'..'\u03FF' ||
            ch in '\u1F00'..'\u1FFF' -> TextScript.Greek

        else -> TextScript.Other
    }

private fun Char.isCombiningMark(): Boolean =
    category == CharCategory.NON_SPACING_MARK ||
        category == CharCategory.COMBINING_SPACING_MARK

private fun toCodePoint(
    high: Char,
    low: Char,
): Int = ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000

private val CJK_EXTENSION_RANGE = 0x20000..0x2FA1F

// High-frequency characters unique to Simplified vs Traditional Chinese (disjoint sets).
private val SIMPLIFIED_ONLY_HAN: Set<Char> =
    (
        "们这个为发来时过还对说没动进现问长开经产见体点无学实关总从将结计议设讨" +
            "论专转传东乐书习买乱亲亿仅价众优会伤伦伟伪侠侣侧儿党兴养兽军农净创" +
            "别刚剂剑剧劝办务势协华单卫厂厅历压变叠叶叹号吗听启员响哑唤图团园围国" +
            "圆圣场坏块坚坛声处备复头夸夹夺奋奖妇妈孙宁宝审宪宫宽宾导尔尘尝层岁岂" +
            "岗岛币师帅带帮广庄庆库应废异弃张弯弹强归彻径忆忧怀态恋恳恶恼惊惨惯战" +
            "户执扩扫扬扰抢护报担拟拥拨择挂挥损换据摆摇摊撑敌数断旧显晋晓暂术" +
            "机杀杂权条极构标栋栏树样档桥桨梦检楼横樱欢欧残毕气汉汤沟沧泽洁洒济浑" +
            "浓涌渐渔渗温湾灭灯灵灾炉烂烦烧烫热爱爷牵牺状独狭狮猪猫献环电画" +
            "畅疗疯监盖睁瞒矫砖矿码确礼离种积称稳穷窃竞筑筹签简粮紧红约级纪纬纯纳" +
            "纸纹纺纽线练组细织终绑绕绘给绝统继绩绪续维综罗罚罢义翘联聪肤肾肿胆胜" +
            "脑脸腾与艺节芦苍苏药获营蓝虽虫装观规视览觉订认让训讯记讲许访证评识" +
            "诉词译试诗诚话诞该详语误请诸读课谁调谅谈谋谓谢谣谨赞贝负贡财责贤败货" +
            "质贩贪购贯贴贵贷贸费贺贼贾资赋赏赔赖赛赚赢赶赵趋跃迹车轨轮软轰轻较载" +
            "辅辆辉辈输辑边达迁迈运违连迟适选逊递远邻郑邮针钓钟钢钱铁铅银锁锅锋" +
            "错锡键镜闭闲间闻阁阅队阳阴阵阶际陆陈险随隐难雾韵页顶项顺须顽顾顿预领" +
            "颇颈频颗题颜额风飘飞饭饮饰饱饼馆马驰驱驻驾验骑骗鱼鲁鲜鸟鸣鸡鸭鹅黄齐" +
            "齿龄龙龟"
    ).toSet()

private val TRADITIONAL_ONLY_HAN: Set<Char> =
    (
        "們這個為發來時過還對說沒動進現問長開經產見體點無學實關總從將結計議設討" +
            "論專轉傳東樂書習買亂親億僅價眾優會傷倫偉偽俠侶側兒黨興養獸軍農淨準創" +
            "別剛劑劍劇勸辦務勢協華單衛廠廳歷壓變疊葉嘆號嗎聽啟員響啞喚圖團園圍國" +
            "圓聖場壞塊堅壇聲處備復頭誇夾奪奮獎婦媽孫寧寶審憲宮寬賓導爾塵嘗層歲豈" +
            "崗島幣師帥帶幫廣莊慶庫應廢異棄張彎彈強歸徹徑憶憂懷態戀懇惡惱驚慘慣戰" +
            "戶執擴掃揚擾搶護報擔擬擁撥擇掛揮損換據擺搖攤撐敵數斷舊顯晉曉暫術機" +
            "殺雜權條極構標棟欄樹樣檔橋槳夢檢樓橫櫻歡歐殘畢氣漢湯溝滄澤潔灑濟渾濃" +
            "湧漸漁滲溫灣滅燈靈災爐爛煩燒燙熱愛爺牽犧狀獨狹獅豬貓獻環電畫暢療瘋" +
            "監蓋睜瞞矯磚礦碼確禮離種積稱穩窮竊競築籌簽簡糧緊紅約級紀緯純納紙紋紡" +
            "紐線練組細織終綁繞繪給絕統繼績緒續維綜羅罰罷義翹聯聰膚腎腫膽勝腦臉騰" +
            "與藝節蘆蒼蘇藥獲營藍雖蟲裝觀規視覽覺訂認讓訓訊記講許訪證評識訴詞譯試" +
            "詩誠話誕該詳語誤請諸讀課誰調諒談謀謂謝謠謹贊貝負貢財責賢敗貨質販貪購" +
            "貫貼貴貸貿費賀賊賈資賦賞賠賴賽賺贏趕趙趨躍跡車軌輪軟轟輕較載輔輛輝輩" +
            "輸輯邊達遷邁運違連遲適選遜遞遠鄰鄭郵裏針釣鐘鋼錢鐵鉛銀鎖鍋鋒錯錫鍵鏡" +
            "閉閒間聞閣閱隊陽陰陣階際陸陳險隨隱難霧韻頁頂項順須頑顧頓預領頗頸頻顆" +
            "題顏額風飄飛飯飲飾飽餅館馬馳驅駐駕驗騎騙魚魯鮮鳥鳴雞鴨鵝黃齊齒齡龍龜"
    ).toSet()
