package gist.core

import java.text.Normalizer

/** English lemmas, a port of wink-lemmatizer (WordNet's Morphy), so the app marks and files words exactly as the website does. */
class Lemmatizer(lexicon: String, exceptions: String) {
    private val kinds = HashMap<String, Int>(110_000)
    private val odd = mapOf('a' to HashMap<String, String>(), 'v' to HashMap(), 'n' to HashMap())
    private val cache = HashMap<String, List<String>>()

    init {
        lexicon.lineSequence().forEach { line -> if (line.isNotEmpty() && line.last().isDigit()) kinds[line.dropLast(1)] = line.last().digitToInt() }
        exceptions.lineSequence().forEach { line -> val parts = line.split(" ", limit = 3); if (parts.size == 3) odd[parts[0].firstOrNull()]?.put(parts[1], parts[2]) }
    }

    private fun has(word: String, kind: Int) = (kinds[word] ?: 0) and kind != 0
    private fun String.cut(suffix: String) = if (endsWith(suffix)) dropLast(suffix.length) else null

    private fun adjective(word: String): String {
        odd['a']!![word]?.let { return it }
        val stem = word.cut("est") ?: word.cut("er") ?: return word
        return if (has(stem, ADJECTIVE)) stem else if (has(stem + "e", ADJECTIVE)) stem + "e" else word
    }
    private fun verb(word: String): String {
        odd['v']!![word]?.let { return it }
        word.cut("s")?.let { if (has(it, VERB)) return it }
        word.cut("ies")?.let { if (has(it + "y", VERB)) return it + "y" }
        (word.cut("es") ?: word.cut("ed") ?: word.cut("ing"))?.let { if (has(it, VERB)) return it; if (has(it + "e", VERB)) return it + "e" }
        return word
    }
    private fun noun(word: String): String {
        odd['n']!![word]?.let { return it }
        for ((ending, replacement) in NOUN_ENDINGS) {
            // The original skips replacements that keep the length, such as "women" → "woman".
            if (ending.length == replacement.length) continue
            val stem = word.cut(ending) ?: continue
            if (has(stem + replacement, NOUN)) return stem + replacement
        }
        return word
    }

    /** Possible base forms, best guess first; the word itself comes last. */
    @Synchronized fun candidates(value: String): List<String> = cache.getOrPut(value) {
        val word = normalize(value)
        if (word.isEmpty()) emptyList() else (listOf(verb(word), noun(word), adjective(word)).map(::normalize).filter { it.isNotEmpty() && it != word } + word).distinct()
    }
    fun isKnown(word: String, set: Set<String>) = candidates(word).any(set::contains)

    companion object {
        private const val ADJECTIVE = 1
        private const val VERB = 2
        private const val NOUN = 4
        private val NOUN_ENDINGS = listOf("s" to "", "ses" to "s", "xes" to "x", "zes" to "s", "ves" to "f", "ches" to "ch", "shes" to "sh", "men" to "man", "ies" to "y")
        fun normalize(value: String): String {
            val lower = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase().replace('’', '\'')
            val start = lower.indexOfFirst { it in 'a'..'z' }
            val end = lower.indexOfLast { it in 'a'..'z' || it == '\'' }
            return if (start < 0 || end < start) "" else lower.substring(start, end + 1)
        }
    }
}
