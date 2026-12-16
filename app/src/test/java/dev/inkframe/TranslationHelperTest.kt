package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TranslationHelperTest {
    @Test fun parsesMyMemoryTranslatedTextAndDecodesEntities() {
        val json = """{"responseData":{"translatedText":"El libro &amp; la tinta","match":1}}"""
        assertEquals("El libro & la tinta", TranslationHelper.parseMyMemoryJson(json))
        assertNull(TranslationHelper.parseMyMemoryJson("""{"responseData":{"translatedText":"PLEASE SELECT TWO DISTINCT LANGUAGES"}}"""))
        assertNull(TranslationHelper.parseMyMemoryJson(""))
    }

    @Test fun formatsLanguagePairsCleanly() {
        assertEquals("en|ja", TranslationHelper.langPair("EN", "ja"))
        assertEquals("autodetect|en", TranslationHelper.langPair("", ""))
    }
}
