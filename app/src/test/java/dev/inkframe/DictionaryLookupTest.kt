package dev.inkframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DictionaryLookupTest {
    @Test fun cleansSelectedWordsStrippingPunctuationAndExtraTokens() {
        assertEquals("ephemeral", DictionaryLookup.cleanWord("  “Ephemeral,” she whispered "))
        assertEquals("well-known", DictionaryLookup.cleanWord("well-known!"))
        assertEquals("", DictionaryLookup.cleanWord("12345 !!!"))
    }

    @Test fun parsesDictionaryApiJsonWithPhoneticsAndExamples() {
        val json = """
            [{
              "word": "ephemeral",
              "phonetic": "/ɪˈfɛm.ə.ɹəl/",
              "meanings": [{
                "partOfSpeech": "adjective",
                "definitions": [{
                  "definition": "Lasting for a very short time.",
                  "example": "Fashions are ephemeral."
                }]
              }]
            }]
        """.trimIndent()
        val entry = DictionaryLookup.parseApiJson("ephemeral", json)
        assertNotNull(entry)
        assertEquals("ephemeral", entry!!.word)
        assertEquals("/ɪˈfɛm.ə.ɹəl/", entry.phonetic)
        assertEquals(1, entry.definitions.size)
        assertEquals("adjective", entry.definitions[0].partOfSpeech)
        assertEquals("Lasting for a very short time.", entry.definitions[0].meaning)
        assertEquals("Fashions are ephemeral.", entry.definitions[0].example)
    }

    @Test fun returnsNullForErrorOrMalformedPayloads() {
        assertNull(DictionaryLookup.parseApiJson("foo", """{"title":"No Definitions Found"}"""))
        assertNull(DictionaryLookup.parseApiJson("foo", ""))
    }
}
