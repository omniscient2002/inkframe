package dev.inkframe

import java.text.Normalizer
import java.util.Locale

/** Title matching shared by the shelf and the collection editor. */
internal object ShelfSearch {
    private val latinAccents = Regex("(\\p{IsLatin})\\p{M}+")
    private val words = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private val recentTitles = object : LinkedHashMap<String, List<String>>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?) = size > 1024
    }

    fun query(text: String, matchPrefix: Boolean = false): (String) -> Boolean {
        val terms = tokens(text)
        if (terms.isEmpty()) return { true }
        return { title ->
            val candidates = synchronized(recentTitles) { recentTitles.getOrPut(title) { tokens(title) } }
            terms.all { term ->
                if (term.all { it in '0'..'9' }) {
                    candidates.any { candidate ->
                        candidate.all { it in '0'..'9' } && number(candidate) == number(term)
                    }
                } else candidates.any { if (matchPrefix) it.startsWith(term) else it.contains(term) }
            }
        }
    }

    private fun tokens(text: String): List<String> {
        val folded = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        val unaccented = latinAccents.replace(folded, "$1").replace("ß", "ss")
        return words.findAll(unaccented).map { it.value }.toList()
    }

    private fun number(token: String) = token.trimStart('0').ifEmpty { "0" }
}
