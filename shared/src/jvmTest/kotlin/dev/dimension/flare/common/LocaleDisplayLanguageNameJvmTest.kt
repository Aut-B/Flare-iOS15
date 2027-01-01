package dev.dimension.flare.common

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LocaleDisplayLanguageNameJvmTest {
    @Test
    fun formatsLocalizedDisplayLanguageNamesAndRejectsPlaceholders() {
        assertNotNull(Locale.displayLanguageName("ja"))
        assertNotNull(Locale.displayLanguageName("en"))
        assertNotNull(Locale.displayLanguageName("zh-hans"))
        assertNotNull(Locale.displayLanguageName("zh-hant"))
        assertNull(Locale.displayLanguageName("und"))
        assertNull(Locale.displayLanguageName("qme"))
        assertNull(Locale.displayLanguageName("qqq"))
        assertNull(Locale.displayLanguageName(""))
    }
}
