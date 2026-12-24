package gist.core

/** How much of the exam word list the reader has met and saved. */
class Coverage(entries: List<Entry>, articles: List<Pair<String, String>>, savedWords: List<String>, lemmas: Lemmatizer) {
    class Entry(val spellings: List<String>, val core: Boolean, val exams: Int)
    data class Meter(val value: Int, val total: Int)
    data class Fresh(val word: String, val saved: Boolean)
    class Latest(val title: String, val fresh: List<Fresh>)
    val met: Meter; val saved: Meter; val metCore: Meter; val metBasic: Meter
    val latest: Latest?
    val unseen: List<Pair<String, Int>>

    /** `articles` run oldest first, so each word is credited to the article where it first appeared. */
    init {
        val index = HashMap<String, Int>()
        entries.forEachIndexed { i, entry -> entry.spellings.forEach { index[it] = i } }
        val memo = HashMap<String, Set<Int>>()
        val lookup = { word: String -> memo.getOrPut(word.lowercase()) { lemmas.candidates(word.lowercase()).mapNotNull(index::get).toSet() } }
        val metSet = HashSet<Int>(); var fresh = ArrayList<Int>()
        for ((_, content) in articles) {
            fresh = ArrayList(); val body = ArticleText.split(content).first
            for (range in ArticleText.words(body)) for (i in lookup(body.substring(range))) if (metSet.add(i)) fresh.add(i)
        }
        val savedSet = savedWords.filter { ' ' !in it }.flatMapTo(HashSet()) { lookup(it) }
        val core = entries.count { it.core }; val metCoreCount = metSet.count { entries[it].core }
        met = Meter(metSet.size, entries.size); saved = Meter(savedSet.size, entries.size)
        metCore = Meter(metCoreCount, core); metBasic = Meter(metSet.size - metCoreCount, entries.size - core)
        latest = articles.lastOrNull()?.let { (title, _) -> Latest(title, fresh.sortedWith(compareByDescending<Int> { entries[it].exams }.thenBy { it }).map { Fresh(entries[it].spellings[0], it in savedSet) }) }
        unseen = entries.indices.asSequence().filter { it !in metSet }.take(14).map { entries[it].spellings[0] to entries[it].exams }.toList()
    }

    companion object {
        fun parse(text: String) = text.lineSequence().mapNotNull { line ->
            val parts = line.split(" ").filter { it.isNotEmpty() }
            if (parts.size < 3) null else parts[1].toIntOrNull()?.let { Entry(parts.drop(2), parts[0] == "1", it) }
        }.toList()
    }
}
