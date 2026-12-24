package gist.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ArticleSource(val publisher: String, val date: String, val url: String?)
enum class Kind { word, phrase, sentence }

/** Everything that reads the plain text of an article: its source line, paragraphs, words and marks. */
object ArticleText {
    private val footer = Regex("""\n+\s*(?:Daily reading \| \d{4}-\d{2}-\d{2}\s*\n\s*)?([^\n|]{1,80}?) \| (\d{4}-\d{2}-\d{2})(?:\s*\n\s*(https?://\S+))?\s*$""")
    private val wordPattern = Regex("""[A-Za-z]+(?:['’-][A-Za-z]+)*""")
    private val gap = Regex("""\n{2,}""")
    private val space = Regex("""\s+""")
    private fun Char.isLatin() = this in 'a'..'z' || this in 'A'..'Z'

    /** Articles can end with "publisher | date" and the source link; that is shown under the title, not as text to read. */
    fun split(content: String): Pair<String, ArticleSource?> {
        val match = footer.find(content) ?: return content to null
        val (publisher, date, url) = match.destructured
        return content.substring(0, match.range.first).trimEnd() to ArticleSource(publisher.trim(), date, url.ifEmpty { null })
    }
    fun paragraphs(body: String) = body.split(gap).filter { it.isNotBlank() }
    fun words(text: String): List<IntRange> = wordPattern.findAll(text).map { it.range }.toList()

    class Count(val words: Int, val minutes: Int, val exam: Int)
    fun count(body: String, exam: Set<String>, lemmas: Lemmatizer): Count {
        var total = 0; val seen = HashSet<String>(); var found = 0
        for (match in wordPattern.findAll(body)) { total++; val word = match.value.lowercase(); if (seen.add(word) && lemmas.isKnown(word, exam)) found++ }
        return Count(total, max(1, (total / 180.0).roundToInt()), found)
    }

    /** A short line with no closing punctuation, such as "Outsourcing cognition", is a subheading. */
    fun isSubheading(text: String): Boolean {
        val line = text.trim()
        if (line.isEmpty() || '\n' in line || line.length > 70 || line.split(space).size > 10) return false
        return (line.first() in 'A'..'Z' || line.first() in "“\"‘'") && line.last() !in ".,;:!?…”\"’)"
    }

    /** Longest first and never overlapping, like the site. */
    fun matches(needles: List<String>, text: String, wholeWords: Boolean): List<IntRange> {
        val found = ArrayList<IntRange>(); val lower = text.lowercase()
        for (needle in needles.sortedByDescending { it.length }) {
            val parts = needle.trim().split(space)
            if (parts[0].isEmpty() || needle.length > 1200) continue
            // A quick look before building a pattern: most saved phrases are not in this paragraph.
            if (parts[0].none { it == '\'' || it == '’' } && parts[0].lowercase() !in lower) continue
            val body = parts.joinToString("\\s+") { part -> part.split('\'', '’').joinToString("['’]") { if (it.isEmpty()) "" else Regex.escape(it) } }
            val pattern = Regex(if (wholeWords) "(?<![A-Za-z])$body(?![A-Za-z])" else body, RegexOption.IGNORE_CASE)
            for (match in pattern.findAll(text)) if (found.none { it.meets(match.range) }) found += match.range
        }
        return found.sortedBy { it.first }
    }

    fun trimToLetters(text: String): String { val a = text.indexOfFirst { it.isLatin() }; return if (a < 0) "" else text.substring(a, text.indexOfLast { it.isLatin() } + 1) }

    /** One word goes to the word book, 2–4 plain words to the phrase book, anything longer to the sentence book. */
    fun kind(selected: String): Kind {
        if (wordPattern.matches(selected)) return Kind.word
        val core = trimToLetters(selected)
        return if (core.split(" ").count { it.isNotEmpty() } in 2..4 && core.all { it.isLatin() || it in "'’ -" }) Kind.phrase else Kind.sentence
    }
    fun collapse(text: String) = text.trim().replace(space, " ")

    /** About 90 characters either side, so a word is translated in the sentence it came from. */
    fun context(range: IntRange, body: String): String {
        var start = max(0, range.first - 90); var end = min(body.length, range.last + 91)
        if (start > 0 && body[start].isLowSurrogate()) start--
        if (end < body.length && body[end].isLowSurrogate()) end++
        return collapse(body.substring(start, end))
    }
    fun normalizePhrase(text: String) = trimToLetters(collapse(text.replace('’', '\''))).lowercase()
}

fun IntRange.meets(other: IntRange) = first <= other.last && other.first <= last
