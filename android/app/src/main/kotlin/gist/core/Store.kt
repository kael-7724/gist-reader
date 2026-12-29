package gist.core

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.Network
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.min

enum class Tab(val title: String) { read("阅读"), words("单词"), phrases("词组"), sentences("句子"), stats("统计") }
enum class Sheet { library, add, picks, settings, style }
class Toast(val text: String, val icon: String? = null, val undo: (() -> Unit)? = null)
/** A question laid over everything: confirm something, or type one short line. */
class Ask(val title: String, val note: String = "", val button: String, val danger: Boolean = false, val field: String? = null, val hint: String = "", val act: (String) -> Unit)

/** Reference data that never changes while the app runs. */
class Reference(read: (String) -> String) {
    private val set = { name: String -> read(name).lineSequence().filter { it.isNotEmpty() }.toHashSet() }
    val lemmas = Lemmatizer(read("lexicon"), read("exceptions"))
    val marks: Set<String> = set("exam-marks")
    val cards: Set<String> = set("exam-cards")
    val entries = Coverage.parse(read("exam-entries"))
}

/** Small choices that survive a restart. */
class Settings(val prefs: SharedPreferences) {
    private var _mark by mutableStateOf(prefs.getBoolean("mark", false)); var mark get() = _mark; set(v) { _mark = v; prefs.edit().putBoolean("mark", v).apply() }
    private var _exam by mutableStateOf(prefs.getBoolean("exam", true)); var exam get() = _exam; set(v) { _exam = v; prefs.edit().putBoolean("exam", v).apply() }
    private var _bilingual by mutableStateOf(prefs.getBoolean("bilingual", false)); var bilingual get() = _bilingual; set(v) { _bilingual = v; prefs.edit().putBoolean("bilingual", v).apply() }
    private var _size by mutableFloatStateOf(prefs.getFloat("size", 20f)); var size get() = _size; set(v) { _size = v; prefs.edit().putFloat("size", v).apply() }
    private var _leading by mutableFloatStateOf(prefs.getFloat("leading", 1.75f)); var leading get() = _leading; set(v) { _leading = v; prefs.edit().putFloat("leading", v).apply() }
    private var _spacing by mutableFloatStateOf(prefs.getFloat("spacing", 0f)); var spacing get() = _spacing; set(v) { _spacing = v; prefs.edit().putFloat("spacing", v).apply() }
    private var _face by mutableIntStateOf(prefs.getInt("face", 0)); var face get() = _face; set(v) { _face = v; prefs.edit().putInt("face", v).apply() }
    private var _look by mutableIntStateOf(prefs.getInt("look", 0)); var look get() = _look; set(v) { _look = v; prefs.edit().putInt("look", v).apply() }
}

/** The account's library, kept on the device so it opens at once and can be read offline. */
class Store(private val context: Context, val scope: CoroutineScope, private val load: () -> Reference) {
    enum class Phase { starting, signedOut, ready }
    @Serializable private class Saved(val account: Account, val library: Library)
    @Serializable private class Parcel(val method: String, val path: String, val body: String, val tries: Int = 0)

    private val prefs = context.getSharedPreferences("gist", Context.MODE_PRIVATE)
    private val file = File(context.filesDir, "library.json")
    private val outboxFile = File(context.filesDir, "outbox.json")
    val api = Api(prefs, kkpcenluv.gist.BuildConfig.SITE)
    val settings = Settings(prefs)
    lateinit var ref: Reference private set

    var phase by mutableStateOf(Phase.starting)
    var account by mutableStateOf<Account?>(null)
    var articles by mutableStateOf<List<Article>>(emptyList())
    var words by mutableStateOf<List<Word>>(emptyList())
    var sentences by mutableStateOf<List<Sentence>>(emptyList())
    var ai by mutableStateOf(AI())
    var maimemo by mutableStateOf(false)
    var picks by mutableStateOf<PickList?>(null)
    var stats by mutableStateOf<Stats?>(null)
    var coverage by mutableStateOf<Coverage?>(null)
    var offline by mutableStateOf(false)
    var loaded by mutableStateOf(false)
    var refreshing by mutableStateOf(false)

    var tab by mutableStateOf(Tab.read)
    var sheet by mutableStateOf<Sheet?>(null)
    var toast by mutableStateOf<Toast?>(null)
    var ask by mutableStateOf<Ask?>(null)
    /** The saved word whose card is open. */
    var word by mutableStateOf<Int?>(null)
    private var _articleID by mutableIntStateOf(prefs.getInt("article", 0))
    var articleID get() = _articleID; set(v) { _articleID = v; prefs.edit().putInt("article", v).apply() }
    var enriching by mutableStateOf<Set<Int>>(emptySet())
    var syncing by mutableStateOf<Set<Int>>(emptySet())
    var retranslation by mutableStateOf<Pair<Int, Int>?>(null)
    /** An address or a file handed over by another app. */
    var incoming by mutableStateOf<Incoming?>(null)
    class Incoming(val url: String? = null, val file: android.net.Uri? = null)

    private var outbox: List<Parcel> = emptyList()
    private var temporary = -1
    private var voice: TextToSpeech? = null
    private var voiceReady: Boolean? = null

    val article get() = articles.firstOrNull { it.id == articleID } ?: articles.firstOrNull() ?: Article.sample
    val singles get() = words.filter { !it.isPhrase }
    val phrases get() = words.filter { it.isPhrase }

    init {
        api.onSignedOut = { scope.launch { if (phase == Phase.ready) { forget(); say("请重新登录") } } }
        // Back online: fetch what is missing and send what was queued.
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() { override fun onAvailable(network: Network) { scope.launch { if (phase == Phase.ready && offline) { delay(800); refresh() } } } }) }
    }

    // Session

    suspend fun start() {
        val saved = withContext(Dispatchers.IO) { ref = load(); outbox = readFile(outboxFile) ?: emptyList(); readFile<Saved>(file) }
        if (!api.hasSession) { phase = Phase.signedOut; return }
        saved?.let { account = it.account; apply(it.library); phase = Phase.ready }
        refresh()
        if (phase == Phase.starting) phase = if (account == null) Phase.signedOut else Phase.ready
    }
    /** With an invite code this makes the account first. */
    suspend fun signIn(username: String, password: String, code: String? = null) {
        if (code != null) api.register(username, password, code) else api.login(username, password)
        account = api.get("/account"); phase = Phase.ready
        refresh()
    }
    fun signOut() { api.forget(); forget() }
    private fun forget() {
        write(file, null); outbox = emptyList(); write(outboxFile, null)
        account = null; articles = emptyList(); words = emptyList(); sentences = emptyList(); picks = null; stats = null; coverage = null
        ai = AI(); maimemo = false; loaded = false; sheet = null; ask = null; word = null; tab = Tab.read; articleID = 0
        phase = Phase.signedOut
    }

    @Serializable private class Link(val connected: Boolean = false)
    suspend fun refresh() {
        flush()
        try {
            supervisorScope {
                val me = async { api.get<Account>("/account") }; val library = async { api.get<Library>("/api/library") }
                val data = library.await(); account = me.await()
                apply(data); offline = false; phase = Phase.ready; persist()
            }
        } catch (e: ApiError) { offline = e.isOffline; if (e.status != 401 && (phase == Phase.starting || !e.isOffline)) say(e.message) }
        if (phase != Phase.ready || offline) return
        supervisorScope {
            val a = async { quiet { api.get<AI>("/api/ai/connection") } }; val b = async { quiet { api.get<Link>("/api/maimemo/connection") } }; val c = async { quiet { api.get<PickList>("/api/picks") } }
            a.await()?.let { ai = it }; b.await()?.let { maimemo = it.connected }; c.await()?.let { picks = it }
        }
    }
    fun pull(work: suspend () -> Unit = { refresh() }) = scope.launch { refreshing = true; try { work() } finally { refreshing = false } }
    /** Tries twice: one lost answer must not make the app think there is no AI model. */
    private suspend fun <T> quiet(work: suspend () -> T): T? { repeat(2) { try { return work() } catch (e: ApiError) { if (e.status in 400..499) return null; delay(700) } }; return null }
    /** Looks again before sending anyone to the settings. */
    suspend fun hasAI(): Boolean { if (!ai.connected) quiet { api.get<AI>("/api/ai/connection") }?.let { ai = it }; return ai.connected }
    private fun apply(library: Library) {
        articles = library.articles; words = library.words; sentences = library.sentences; loaded = true
        if (articles.none { it.id == articleID }) articleID = articles.firstOrNull()?.id ?: 0
    }
    private fun persist() { account?.let { val saved = Saved(it, Library(articles, words.filter { w -> w.id > 0 }, sentences.filter { s -> s.id > 0 })); write(file) { json.encodeToString(saved) } } }

    private val disk = Dispatchers.IO.limitedParallelism(1)
    private fun write(file: File, text: (() -> String)?) { scope.launch(disk) { runCatching { if (text == null) file.delete() else { val part = File(file.path + ".part"); part.writeText(text()); part.renameTo(file) } } } }
    private inline fun <reified T> readFile(file: File): T? = runCatching { json.decodeFromString<T>(file.readText()) }.getOrNull()

    fun say(text: String, icon: String? = null, undo: (() -> Unit)? = null) { toast = Toast(text, icon, undo) }
    fun report(error: Throwable) {
        if (error is CancellationException) throw error
        if (error !is ApiError || error.status == 401) return
        say(error.message, "alert"); if (error.needsAI) sheet = Sheet.settings
    }
    fun run(work: suspend () -> Unit) = scope.launch { try { work() } catch (e: ApiError) { report(e) } }

    // Articles

    fun open(id: Int) { articleID = id; tab = Tab.read; sheet = null }

    @Serializable private class Imported(val article: Article, val duplicate: Boolean = false, val words: Int = 0)
    suspend fun importURL(url: String) {
        val answer: Imported = api.send("POST", "/api/import-url", mapOf("url" to url))
        add(answer.article); say(if (answer.duplicate) "这篇已经在文章库里了" else "已导入 · ${"%,d".format(answer.words)} 词", "check")
    }
    @Serializable private class NewArticle(val title: String, val shortTitle: String, val content: String, val publisher: String, val publishedDate: String, val sourceUrl: String, val action: String = "create-article")
    suspend fun create(draft: Draft) {
        val answer: Imported = api.send("POST", "/api/library", NewArticle(draft.title.trim(), draft.shortTitle, draft.content, draft.publisher, draft.date, draft.url))
        add(answer.article); say("已加入文章库", "check")
    }
    private fun add(article: Article) { articles = listOf(article) + articles.filter { it.id != article.id }; open(article.id); persist() }

    @Serializable private class Rename(val id: Int, val shortTitle: String, val action: String = "short-title")
    @Serializable private class Renamed(val shortTitle: String = "")
    fun rename(id: Int, short: String) = run {
        val answer: Renamed = api.send("PATCH", "/api/library", Rename(id, short.filterNot { it.isWhitespace() }.take(5)))
        articles = articles.map { if (it.id == id) it.copy(shortTitle = answer.shortTitle) else it }; persist()
    }
    fun askRename(article: Article) { ask = Ask("文章简称", button = "保存", field = article.shortTitle.orEmpty(), hint = "最多 5 个字") { rename(article.id, it) } }
    fun deleteArticle(id: Int) = run {
        api.request("DELETE", "/api/library?kind=article&id=$id")
        articles = articles.filter { it.id != id }; if (articleID == id) articleID = articles.firstOrNull()?.id ?: 0; persist()
    }
    suspend fun addPick(pick: Pick) {
        if (pick.articleId != null) { if (articles.none { it.id == pick.articleId }) refresh(); if (articles.any { it.id == pick.articleId }) { open(pick.articleId); return } }
        try {
            val answer: Imported = api.send("POST", "/api/picks", mapOf("id" to pick.id))
            picks = picks?.let { list -> list.copy(picks = list.picks.map { if (it.id == pick.id) it.copy(articleId = answer.article.id) else it }) }
            if (articles.none { it.id == answer.article.id }) { articles = listOf(answer.article) + articles; persist() }
            say("已加入文章库", "check")
        } catch (e: ApiError) { report(e) }
    }
    fun deletePicks(ids: List<Int>) = run { api.request("DELETE", "/api/picks", json.encodeToString(mapOf("ids" to ids))); picks = picks?.let { it.copy(picks = it.picks.filter { p -> p.id !in ids }) } }
    suspend fun loadPicks() { quiet { api.get<PickList>("/api/picks") }?.let { picks = it } }

    // Translating and saving

    @Serializable class Lookup(val translation: String? = null, val phrase: String? = null, val phraseTranslation: String? = null)
    @Serializable private class Question(val text: String, val type: Kind, val context: String, val articleId: Int, val mode: String = "realtime")
    suspend fun translate(text: String, kind: Kind, context: String, article: Int): Lookup {
        if (article <= 0) throw ApiError("请先添加自己的文章", 400)
        return api.send("POST", "/api/translate", Question(text, kind, context, article))
    }
    @Serializable private class ParagraphQuestion(val articleId: Int, val text: String, val previous: String)
    suspend fun translateParagraph(article: Int, text: String, previous: String): String = api.send<_, Lookup>("POST", "/api/translate/paragraph", ParagraphQuestion(article, text, previous)).translation ?: throw ApiError("暂时没有获取到翻译", 200)

    suspend fun define(word: String): String {
        val clean = Lemmatizer.normalize(word)
        words.firstOrNull { it.text == clean && it.translation.isNotEmpty() }?.let { return it.translation }
        return api.get<Lookup>("/api/define?mode=realtime&word=${URLEncoder.encode(clean, "UTF-8")}").translation ?: ""
    }
    fun toggleBilingual() = run { if (settings.bilingual) settings.bilingual = false else if (hasAI()) settings.bilingual = true else { say("先在设置里连接 AI 模型"); sheet = Sheet.settings } }
    /** A meaning already on the device, for when there is no connection. */
    fun known(text: String): String? { val forms = ref.lemmas.candidates(text); val phrase = ArticleText.normalizePhrase(text); return words.firstOrNull { (it.text in forms || it.text == phrase) && it.translation.isNotEmpty() }?.translation }

    fun isSaved(text: String, kind: Kind) = when (kind) {
        Kind.sentence -> sentences.any { ArticleText.collapse(it.text) == text }
        Kind.phrase -> ArticleText.normalizePhrase(text).let { t -> words.any { it.text.lowercase() == t } }
        Kind.word -> ref.lemmas.candidates(text).let { f -> words.any { it.text.lowercase() in f } }
    }

    @Serializable private class SaveOrder(val type: Kind, val text: String, val translation: String, val context: String, val articleId: Int, val articleTitle: String, val action: String = "save-selection")
    @Serializable private class SavedWord(val item: Word)
    @Serializable private class SavedSentence(val item: Sentence)
    suspend fun save(text: String, kind: Kind, translation: String, context: String, article: Article): Int {
        val order = SaveOrder(kind, text, translation, context, article.id, article.title)
        if (kind == Kind.sentence) {
            val item = api.send<_, SavedSentence>("POST", "/api/library", order).item
            sentences = listOf(item) + sentences.filter { it.id != item.id }; persist(); return item.id
        }
        var item = api.send<_, SavedWord>("POST", "/api/library", order).item
        // Saved before: keep what the answer leaves out.
        words.firstOrNull { it.id == item.id }?.let { item = it.copy(translation = item.translation, articleId = article.id, articleTitle = article.title) }
        words = listOf(item) + words.filter { it.id != item.id }; persist()
        if (kind == Kind.word && item.text != text.lowercase()) say("已还原为 ${item.text}")
        if (ai.connected) scope.launch { enrich(item.id, quietly = true) }
        return item.id
    }

    /** 标记模式: the word is marked on the page at once, then translated and filed in the background. */
    fun mark(text: String, kind: Kind, context: String, article: Article) {
        if (article.id <= 0) { say("请先添加自己的文章"); return }
        if (isSaved(text, kind)) { say(if (kind == Kind.sentence) "句子本里已经有了" else "已经收藏过了"); return }
        val id = temporary--
        if (kind == Kind.sentence) sentences = listOf(Sentence(id, article.id, text)) + sentences
        else words = listOf(Word(id, article.id, if (kind == Kind.phrase) ArticleText.normalizePhrase(text) else text.lowercase())) + words
        val drop = { words = words.filter { it.id != id }; sentences = sentences.filter { it.id != id } }
        val job = scope.launch {
            var filed: Int? = null
            try {
                val translation = translate(text, kind, context, article.id).translation
                if (translation.isNullOrEmpty()) throw ApiError("暂时没有获取到翻译", 200)
                ensureActive()
                filed = save(text, kind, translation, context, article); drop()
                ensureActive()
            } catch (e: CancellationException) { drop(); filed?.let { remove(it, kind == Kind.sentence) } } catch (e: ApiError) { drop(); report(e) }
        }
        say("已标记 ${if (text.length > 18) text.take(16) + "…" else text}", "bookmark") { job.cancel(); drop() }
    }

    fun remove(id: Int, sentence: Boolean) = run {
        api.request("DELETE", "/api/library?kind=${if (sentence) "sentence" else "word"}&id=$id")
        if (sentence) sentences = sentences.filter { it.id != id } else words = words.filter { it.id != id }
        persist()
    }
    suspend fun removeWords(ids: Set<Int>): Boolean = try {
        api.request("DELETE", "/api/library?kind=words", json.encodeToString(mapOf("ids" to ids.toList())))
        words = words.filter { it.id !in ids }; persist(); say("已删除 ${ids.size} 个"); true
    } catch (e: ApiError) { report(e); false }
    fun moveFirst(id: Int) {
        val word = words.firstOrNull { it.id == id } ?: return
        val before = words; words = listOf(word) + words.filter { it.id != id }
        run { try { api.request("PATCH", "/api/library", json.encodeToString(mapOf("id" to id))); persist() } catch (e: ApiError) { words = before; throw e } }
    }
    private fun change(id: Int, edit: (Word) -> Word) { words = words.map { if (it.id == id) edit(it) else it } }

    // Word tools

    @Serializable private class EnrichOrder(val id: Int, val refresh: Boolean)
    @Serializable private class Enriched(val similar: List<Related> = emptyList(), val lookalike: List<Related> = emptyList())
    suspend fun enrich(id: Int, refresh: Boolean = false, quietly: Boolean = false): Boolean {
        if (!hasAI()) { if (!quietly) { say("先在设置里连接 AI 模型"); sheet = Sheet.settings }; return false }
        enriching = enriching + id
        return try {
            val answer: Enriched = api.send("POST", "/api/ai/enrich", EnrichOrder(id, refresh))
            change(id) { it.copy(similarJson = json.encodeToString(answer.similar), lookalikeJson = json.encodeToString(answer.lookalike)) }; persist(); true
        } catch (e: ApiError) { if (!quietly) report(e); false } finally { enriching = enriching - id }
    }
    suspend fun enrichMissing(book: List<Word>) {
        var done = 0
        for (word in book.filter { it.similarJson == null }.take(10)) if (enrich(word.id)) done++ else break
        if (done > 0) say("已生成 $done 个联想", "check")
    }
    @Serializable private class SyncAnswer(val results: List<SyncResult> = emptyList(), val synced: Int = 0, val failed: Int = 0)
    @Serializable private class SyncResult(val id: Int, val status: String, val error: String? = null)
    suspend fun sync(ids: List<Int>) {
        if (!maimemo) { say("先在设置里连接墨墨背单词"); sheet = Sheet.settings; return }
        val batch = ids.filter { it !in syncing }.take(30); if (batch.isEmpty()) return
        syncing = syncing + batch
        try {
            val answer: SyncAnswer = api.send("POST", "/api/maimemo/sync", mapOf("ids" to batch))
            answer.results.forEach { r -> change(r.id) { it.copy(syncStatus = r.status, syncError = r.error) } }; persist()
            say("已同步 ${answer.synced} 个到墨墨" + if (answer.failed > 0) "，${answer.failed} 个失败" else "", if (answer.failed > 0) "alert" else "check")
        } catch (e: ApiError) { report(e) } finally { syncing = syncing - batch.toSet() }
    }
    @Serializable private class Batch(val action: String, val ids: List<Int>)
    @Serializable private class Updated(val updated: List<Item> = emptyList()) { @Serializable class Item(val id: Int, val translation: String) }
    /** Every saved word again, each in its own sentence: single words 20 at a time, phrases 4 at a time. */
    suspend fun retranslateAll() {
        val chunks = singles.map { it.id }.chunked(20).map { Batch("retranslate-words", it) } + phrases.map { it.id }.chunked(4).map { Batch("retranslate-phrases", it) }
        val total = words.size; var done = 0; var failed = 0
        retranslation = 0 to total
        for (chunk in chunks) {
            for (attempt in 0..1) try {
                val answer: Updated = api.send("POST", "/api/library", chunk); val fresh = answer.updated.associate { it.id to it.translation }
                words = words.map { w -> fresh[w.id]?.let { w.copy(translation = it) } ?: w }; failed += chunk.ids.size - answer.updated.size; break
            } catch (e: ApiError) { if (e.needsAI || e.status == 401) { retranslation = null; report(e); return }; if (attempt == 1) failed += chunk.ids.size }
            done += chunk.ids.size; retranslation = done to total
        }
        persist(); retranslation = null
        say(if (failed > 0) "已更新 ${total - failed} 条，$failed 条失败" else "已更新 $total 条", "check")
    }

    // Flashcards

    fun isCard(word: Word) = word.id > 0 && (word.isPhrase || ref.lemmas.isKnown(word.text, ref.cards))
    @Serializable private class ReviewOrder(val id: Int, val grade: Grade, val action: String = "review")
    fun review(id: Int, grade: Grade) {
        change(id) { val (s, d) = Memory.next(it.srsStability, it.srsDifficulty, Stamp.parse(it.reviewedAt), grade); it.copy(srsStability = s, srsDifficulty = d, reviewedAt = Stamp.now(), reviewCount = (it.reviewCount ?: 0) + 1) }
        post("PATCH", "/api/library", json.encodeToString(ReviewOrder(id, grade))); persist()
    }
    fun addReading(seconds: Int, article: Int) { if (seconds > 0 && article > 0) post("POST", "/api/stats", json.encodeToString(mapOf("articleId" to article, "seconds" to min(120, seconds)))) }

    /** Turns and reading time are queued on the device, so nothing is lost without a connection. */
    private fun post(method: String, path: String, body: String) { queue((outbox + Parcel(method, path, body)).takeLast(2000)); scope.launch { flush() } }
    private fun queue(next: List<Parcel>) { outbox = next; write(outboxFile) { json.encodeToString(next) } }
    private var flushing = false
    suspend fun flush() {
        if (flushing || !api.hasSession) return
        flushing = true
        try {
            while (true) {
                val item = outbox.firstOrNull() ?: break
                try { api.request(item.method, item.path, item.body) } catch (e: ApiError) {
                    if (e.isOffline || e.status == 401) return
                    if (e.status >= 500 && item.tries < 5) { queue(listOf(Parcel(item.method, item.path, item.body, item.tries + 1)) + outbox.drop(1)); return }
                    // Otherwise the server refused it for good, for example because the word is gone.
                }
                queue(outbox.drop(1))
            }
        } finally { flushing = false }
    }

    suspend fun loadStats() { flush(); try { stats = api.get("/api/stats") } catch (e: ApiError) { if (stats == null) report(e) } }
    suspend fun measure() {
        val list = articles.sortedWith(compareBy({ it.createdAt }, { it.id })).map { it.label to it.content }; val saved = words.map { it.text }
        coverage = withContext(Dispatchers.Default) { Coverage(ref.entries, list, saved, ref.lemmas) }
    }

    fun speak(text: String) {
        val talk = { engine: TextToSpeech ->
            if (voiceReady == true) { engine.setSpeechRate(0.9f); engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "gist") } else say("这台设备没有英文朗读，可以在系统设置里装一个")
        }
        voice?.let { if (voiceReady != null) talk(it); return }
        voice = TextToSpeech(context) { status -> scope.launch { voice?.let { voiceReady = status == TextToSpeech.SUCCESS && it.setLanguage(Locale.US) >= TextToSpeech.LANG_AVAILABLE; talk(it); if (voiceReady != true) { it.shutdown(); voice = null; voiceReady = null } } } }
    }

    // Where each article was left off: item, offset in it, and how far through as a share.

    private val places = HashMap<Int, Place>().apply { prefs.getString("places", null)?.let { runCatching { putAll(json.decodeFromString<Map<Int, Place>>(it)) } } }
    @Serializable data class Place(val item: Int = 0, val offset: Int = 0, val share: Float = 0f)
    fun place(id: Int) = places[id] ?: Place()
    fun setPlace(id: Int, place: Place) { places[id] = place }
    fun savePlaces() { prefs.edit().putString("places", json.encodeToString<Map<Int, Place>>(places)).apply() }
}
