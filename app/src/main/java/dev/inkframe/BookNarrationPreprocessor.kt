package dev.inkframe

/**
 * Specialized audiobook text-intelligence preprocessor.
 *
 * Converts raw book text (EPUB/TXT/HTML/FB2/RTF) into natural spoken prose while
 * preserving exact [rawStart, rawEnd) character spans in the original text for
 * live karaoke highlighting and auto-scroll.
 *
 * Fixes classic TTS book-reading failures:
 * - Roman numerals ("CHAPTER V." -> "Chapter 5.", "Part IV" -> "Part 4", "Henry VIII" -> "Henry the eighth")
 * - ALL-CAPS chapter titles ("CHAPTER V. ADVICE FROM A CATERPILLAR" -> natural sentence case)
 * - Book abbreviations ("Mr.", "Mrs.", "Dr.", "St.", "vs.", "etc.", "No. 4", "pp. 12-15")
 * - Footnote markers ("[1]", "†", "‡") and scene-break dividers ("* * *", "---")
 * - Natural audiobook breathing pauses after headings, paragraphs, and sentences.
 */
internal data class NarrationSegment(
    val rawStart: Int,
    val rawEnd: Int,
    val spokenText: String,
    val pauseAfterMs: Int,
    val isHeading: Boolean,
)

internal object BookNarrationPreprocessor {
    private val structuralKeywords = listOf(
        "chapter", "part", "book", "volume", "vol", "act", "scene", "section",
        "canto", "stanza", "prologue", "epilogue", "appendix", "phase",
        "episode", "lesson", "unit", "table", "figure", "plate", "world war",
    )

    private val regnalNames = setOf(
        "henry", "louis", "edward", "charles", "george", "richard", "william",
        "james", "elizabeth", "mary", "philip", "alexander", "nicholas", "peter",
        "frederick", "francis", "john", "paul", "pius", "benedict", "leo",
        "gregory", "innocent", "clement", "urban", "stephen", "victoria",
        "napoleon", "caesar", "ptolemy", "ramses", "tutankhamun", "ivan",
        "catherine", "gustav", "alfonso", "ferdinand", "carlos", "juan",
    )

    private val keepUppercaseAcronyms = setOf(
        "I", "OK", "TV", "ID", "UK", "US", "USA", "UN", "EU", "FBI", "CIA",
        "NSA", "NASA", "NATO", "BBC", "CNN", "CEO", "CFO", "CTO", "VIP", "DNA",
        "RNA", "HIV", "AI", "ML", "OS", "PC", "UI", "UX", "URL", "HTTP", "HTTPS",
        "PDF", "EPUB", "HTML", "RSS", "DVD", "CD", "MP3", "AM", "PM", "AD", "BC",
        "BCE", "CE", "DIY", "FAQ", "GPS", "ATM", "PIN", "SOS", "RIP", "RSVP",
    )

    private val structuralRomanRegex = Regex(
        """\b(${structuralKeywords.joinToString("|")})\s+([IVXLCDM]{1,7})\b""",
        RegexOption.IGNORE_CASE,
    )

    private val regnalRomanRegex = Regex(
        """\b(${regnalNames.joinToString("|")})\s+([IVXLCDM]{1,6})\b""",
        RegexOption.IGNORE_CASE,
    )

    private val standaloneRomanLineRegex = Regex("""^\s*([IVXLCDM]{2,7}|[VXLCDM])([.:—\-]?)\s*$""")
    private val sceneBreakRegex = Regex("""^[\s*\-_~•·═─✦✧❖❧§#]+$""")
    private val footnoteRegex = Regex("""\[\d{1,3}]|\(\d{1,3}\)|[†‡§]""")
    private val urlRegex = Regex("""https?://\S+|www\.\S+""")

    private val ordinalWords = mapOf(
        1 to "first", 2 to "second", 3 to "third", 4 to "fourth", 5 to "fifth",
        6 to "sixth", 7 to "seventh", 8 to "eighth", 9 to "ninth", 10 to "tenth",
        11 to "eleventh", 12 to "twelfth", 13 to "thirteenth", 14 to "fourteenth",
        15 to "fifteenth", 16 to "sixteenth", 17 to "seventeenth", 18 to "eighteenth",
        19 to "nineteenth", 20 to "twentieth", 21 to "twenty-first",
        22 to "twenty-second", 23 to "twenty-third", 24 to "twenty-fourth",
    )

    fun romanToInt(roman: String): Int? {
        val s = roman.trim().uppercase()
        if (s.isEmpty() || !s.all { it in "IVXLCDM" }) return null
        val values = mapOf('I' to 1, 'V' to 5, 'X' to 10, 'L' to 50, 'C' to 100, 'D' to 500, 'M' to 1000)
        var total = 0
        var prev = 0
        for (i in s.length - 1 downTo 0) {
            val v = values[s[i]] ?: return null
            if (v < prev) total -= v else total += v
            prev = v
        }
        if (total <= 0 || total > 3999) return null
        // Validate canonical form so random letter strings like "IM" or "VX" aren't misread
        if (intToRoman(total) != s) return null
        return total
    }

    private fun intToRoman(num: Int): String {
        val table = listOf(
            1000 to "M", 900 to "CM", 500 to "D", 400 to "CD",
            100 to "C", 90 to "XC", 50 to "L", 40 to "XL",
            10 to "X", 9 to "IX", 5 to "V", 4 to "IV", 1 to "I",
        )
        var rem = num
        val sb = StringBuilder()
        for ((v, sym) in table) {
            while (rem >= v) {
                sb.append(sym)
                rem -= v
            }
        }
        return sb.toString()
    }

    /**
     * Normalizes a single line or sentence for natural audiobook narration.
     */
    fun normalizeForSpeech(raw: String, isStandaloneLine: Boolean = false): String {
        var text = raw
            .replace("\u00AD", "") // soft hyphen
            .replace("\u200B", "") // zero-width space
            .replace('\u2018', '\'')
            .replace('\u2019', '\'')
            .replace('\u201C', '"')
            .replace('\u201D', '"')
            .replace("…", "...")
            .trim()

        if (text.isEmpty() || sceneBreakRegex.matches(text)) return ""

        // Strip inline footnotes & URLs that break immersion
        text = footnoteRegex.replace(text, "")
        text = urlRegex.replace(text, "a web link")

        // 1. Standalone Roman numeral chapter headers (e.g. "V." or "XII" on its own line)
        if (isStandaloneLine) {
            standaloneRomanLineRegex.matchEntire(text)?.let { m ->
                val num = romanToInt(m.groupValues[1])
                if (num != null) {
                    return "Chapter $num."
                }
            }
        }

        // 2. Structural Roman numerals: "CHAPTER V." -> "Chapter 5."
        text = structuralRomanRegex.replace(text) { m ->
            val keyword = m.groupValues[1]
            val roman = m.groupValues[2]
            val num = romanToInt(roman)
            if (num != null) {
                val niceKeyword = keyword.lowercase().split(" ")
                    .joinToString(" ") { it.replaceFirstChar { ch -> ch.uppercaseChar() } }
                "$niceKeyword $num"
            } else {
                m.value
            }
        }

        // 3. Regnal Roman numerals: "Henry VIII" -> "Henry the eighth"
        text = regnalRomanRegex.replace(text) { m ->
            val name = m.groupValues[1]
            val roman = m.groupValues[2]
            val num = romanToInt(roman)
            if (num != null) {
                val ordinal = ordinalWords[num] ?: num.toString()
                "$name the $ordinal"
            } else {
                m.value
            }
        }

        // 4. Convert ALL-CAPS headings/shouting into natural sentence case so TTS doesn't spell letters
        text = normalizeAllCaps(text)

        // 5. Literary & book abbreviations
        text = expandAbbreviations(text)

        // 6. Clean em-dashes & double-hyphens into natural breath commas
        text = text
            .replace(Regex("""\s*[—–]\s*"""), ", ")
            .replace(Regex("""\s*--\s*"""), ", ")
            .replace(Regex("""\s+([,.;:!?])"""), "$1")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

        return text
    }

    private fun normalizeAllCaps(text: String): String {
        val letters = text.filter { it.isLetter() }
        val upperCount = letters.count { it.isUpperCase() }
        if (letters.length >= 4 && upperCount * 100 / letters.length >= 75) {
            // Line/sentence is predominantly ALL CAPS (e.g. "Chapter 4. THE RABBIT SENDS IN A LITTLE BILL")
            val words = text.split(Regex("\\s+"))
            var capitalizeNext = true
            return words.joinToString(" ") { token ->
                val bare = token.trim { !it.isLetterOrDigit() }
                val out = if (bare in keepUppercaseAcronyms) {
                    token
                } else {
                    val lower = token.lowercase()
                    if (capitalizeNext) lower.replaceFirstChar { it.uppercaseChar() } else lower
                }
                capitalizeNext = token.endsWith(".") || token.endsWith("!") || token.endsWith("?") || token.endsWith(":")
                out
            }
        }
        return text
    }

    private fun expandAbbreviations(input: String): String {
        var s = input
        val replacements = listOf(
            Regex("""\bMr\.""") to "Mister",
            Regex("""\bMrs\.""") to "Missus",
            Regex("""\bMs\.""") to "Miz",
            Regex("""\bDr\.""") to "Doctor",
            Regex("""\bProf\.""") to "Professor",
            Regex("""\bRev\.""") to "Reverend",
            Regex("""\bSt\.(?=\s+[A-Z])""") to "Saint",
            Regex("""\bGen\.""") to "General",
            Regex("""\bCol\.""") to "Colonel",
            Regex("""\bLt\.""") to "Lieutenant",
            Regex("""\bCapt\.""") to "Captain",
            Regex("""\bSgt\.""") to "Sergeant",
            Regex("""\bMaj\.""") to "Major",
            Regex("""\bEsq\.""") to "Esquire",
            Regex("""\bJr\.""") to "Junior",
            Regex("""\bSr\.""") to "Senior",
            Regex("""\bvs\.""", RegexOption.IGNORE_CASE) to "versus",
            Regex("""\betc\.""", RegexOption.IGNORE_CASE) to "et cetera",
            Regex("""\be\.g\.""", RegexOption.IGNORE_CASE) to "for example",
            Regex("""\bi\.e\.""", RegexOption.IGNORE_CASE) to "that is",
            Regex("""\bNo\.\s*(\d+)""") to "Number $1",
            Regex("""\bVol\.\s*(\d+)""", RegexOption.IGNORE_CASE) to "Volume $1",
            Regex("""\bCh\.\s*(\d+)""", RegexOption.IGNORE_CASE) to "Chapter $1",
            Regex("""\bpp\.\s*(\d+)\s*[-–]\s*(\d+)""", RegexOption.IGNORE_CASE) to "pages $1 to $2",
            Regex("""\bp\.\s*(\d+)""", RegexOption.IGNORE_CASE) to "page $1",
        )
        for ((regex, rep) in replacements) {
            s = regex.replace(s, rep)
        }
        return s
    }

    /**
     * Splits a chapter into speakable sentences with exact [rawStart, rawEnd) offsets
     * in [chapterText] and audiobook-style breathing pauses.
     */
    fun segmentChapter(chapterText: String): List<NarrationSegment> {
        val segments = mutableListOf<NarrationSegment>()
        val len = chapterText.length
        var lineStart = 0

        while (lineStart < len) {
            val nl = chapterText.indexOf('\n', lineStart)
            val lineEnd = if (nl == -1) len else nl
            val rawLine = chapterText.substring(lineStart, lineEnd)
            val trimmed = rawLine.trim()

            if (trimmed.isNotEmpty() && !sceneBreakRegex.matches(trimmed)) {
                val leadTrim = rawLine.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                val absLineStart = lineStart + leadTrim
                val isHeading = looksLikeHeading(trimmed)

                if (isHeading) {
                    val spoken = normalizeForSpeech(trimmed, isStandaloneLine = true)
                    if (spoken.isNotEmpty()) {
                        segments += NarrationSegment(
                            rawStart = absLineStart,
                            rawEnd = absLineStart + trimmed.length,
                            spokenText = spoken,
                            pauseAfterMs = 550,
                            isHeading = true,
                        )
                    }
                } else {
                    val sentenceSpans = splitSentences(rawLine)
                    sentenceSpans.forEachIndexed { idx, (sStart, sEnd) ->
                        val rawSent = rawLine.substring(sStart, sEnd).trim()
                        val spoken = normalizeForSpeech(rawSent, isStandaloneLine = false)
                        if (spoken.isNotEmpty()) {
                            val isParagraphEnd = idx == sentenceSpans.lastIndex
                            segments += NarrationSegment(
                                rawStart = lineStart + sStart,
                                rawEnd = lineStart + sEnd,
                                spokenText = spoken,
                                pauseAfterMs = if (isParagraphEnd) 320 else 110,
                                isHeading = false,
                            )
                        }
                    }
                }
            }
            lineStart = if (nl == -1) len else nl + 1
        }
        return segments
    }

    private fun looksLikeHeading(line: String): Boolean {
        if (line.length > 95) return false
        if (standaloneRomanLineRegex.matches(line)) return true
        if (structuralRomanRegex.containsMatchIn(line) && line.length <= 70) return true
        if (Regex("""^(chapter|part|book|prologue|epilogue|act|scene)\b""", RegexOption.IGNORE_CASE).containsMatchIn(line) && line.length <= 75) return true
        val letters = line.filter { it.isLetter() }
        if (letters.length in 4..60 && letters.all { it.isUpperCase() }) return true
        return false
    }

    private fun splitSentences(paragraph: String): List<Pair<Int, Int>> {
        val spans = mutableListOf<Pair<Int, Int>>()
        val n = paragraph.length
        var start = 0
        while (start < n && paragraph[start].isWhitespace()) start++

        var i = start
        while (i < n) {
            val ch = paragraph[i]
            val isTerminal = ch == '.' || ch == '!' || ch == '?'
            if (isTerminal) {
                var end = i + 1
                // Consume closing quotes/brackets after punctuation: `."` or `?”`
                while (end < n && paragraph[end] in "\"'”’)]") end++

                val atEnd = end >= n
                val followedBySpace = !atEnd && paragraph[end].isWhitespace()
                val nextNonSpaceIdx = if (followedBySpace) {
                    var k = end
                    while (k < n && paragraph[k].isWhitespace()) k++
                    k
                } else n
                // Keep dialogue tags attached: `"Who are you?" said the Caterpillar.` stays one fluent sentence
                val isDialogueContinuation = nextNonSpaceIdx < n && paragraph[nextNonSpaceIdx].isLowerCase()
                val isAbbrev = ch == '.' && isKnownAbbreviationBefore(paragraph, i)
                val isEllipsis = ch == '.' && (i + 1 < n && paragraph[i + 1] == '.')

                if ((atEnd || followedBySpace) && !isDialogueContinuation && !isAbbrev && !isEllipsis && (end - start) >= 12) {
                    spans += start to end
                    start = end
                    while (start < n && paragraph[start].isWhitespace()) start++
                    i = start
                    continue
                }
            }
            // Safety cap for very long run-on sentences (~260 chars): split cleanly on comma/semicolon
            if (i - start >= 240 && (ch == ',' || ch == ';' || ch == '—')) {
                val end = i + 1
                spans += start to end
                start = end
                while (start < n && paragraph[start].isWhitespace()) start++
                i = start
                continue
            }
            i++
        }
        if (start < n) {
            var end = n
            while (end > start && paragraph[end - 1].isWhitespace()) end--
            if (end > start) spans += start to end
        }
        return spans
    }

    private fun isKnownAbbreviationBefore(text: String, dotIndex: Int): Boolean {
        var s = dotIndex - 1
        while (s >= 0 && text[s].isLetter()) s--
        val word = text.substring(s + 1, dotIndex).lowercase()
        return word in setOf("mr", "mrs", "ms", "dr", "prof", "st", "rev", "gen", "col", "lt", "capt", "sgt", "maj", "jr", "sr", "vs", "etc", "no", "vol", "ch", "p", "pp")
    }
}
