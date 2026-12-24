package gist.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import gist.core.ApiError
import gist.core.Article
import gist.core.ArticleText
import gist.core.Kind
import gist.core.Sheet
import gist.core.Stamp
import gist.core.Store
import gist.core.Tab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** What was tapped or selected, and what came back for it. */
data class Look(val paragraph: Int, val range: IntRange, val text: String, val kind: Kind, val context: String, val handles: Boolean, val answer: Answer = Answer.Waiting, val saved: Boolean = false, val saving: Boolean = false, val phrase: Pair<String, String>? = null)
sealed interface Answer { data object Waiting : Answer; data class Done(val text: String) : Answer; data class Failed(val why: String) : Answer }

class ReaderModel(val store: Store) {
    var look by mutableStateOf<Look?>(null)
    /** Words lit on the page without a card: a finger still dragging, a word just marked, a place jumped to. */
    var light by mutableStateOf<Triple<Int, IntRange, Boolean>?>(null)
    val chinese = mutableStateMapOf<String, Answer>()
    /** Scrolls to a word of the open article. */
    var jump: (String) -> Unit = {}
    private var job: Job? = null
    private var last = "" to 0L

    fun close() { job?.cancel(); look = null; light = null }
    fun flash(paragraph: Int, range: IntRange) { val mark = Triple(paragraph, range, false); light = mark; store.scope.launch { delay(1500); if (light == mark) light = null } }

    fun pick(article: Article, paragraph: Int, body: String, range: IntRange, handles: Boolean) {
        val text = ArticleText.collapse(body.substring(range)); if (text.length > 700 || ArticleText.trimToLetters(text).isEmpty()) return
        val now = System.currentTimeMillis(); if (last.first == text && now - last.second < 500) return; last = text to now
        val kind = ArticleText.kind(text); val context = ArticleText.context(range, body).let { if (text.length > it.length) text else it }
        if (store.settings.mark) { look = null; store.mark(text, kind, context, article); Haptic.hold(); val mark = Triple(paragraph, range, false); light = mark; store.scope.launch { delay(500); if (light == mark) light = null }; return }
        light = null; job?.cancel()
        val next = Look(paragraph, range, text, kind, context, handles, saved = store.isSaved(text, kind)); look = next
        job = store.scope.launch {
            var phrase: Pair<String, String>? = null
            val answer = try {
                val found = store.translate(text, kind, context, article.id)
                if (!found.phrase.isNullOrEmpty() && !found.phraseTranslation.isNullOrEmpty()) phrase = found.phrase to found.phraseTranslation
                if (found.translation.isNullOrEmpty()) Answer.Failed("暂时没有获取到翻译") else Answer.Done(found.translation)
            } catch (e: ApiError) { store.known(text)?.let { Answer.Done(it) } ?: Answer.Failed(e.message) }
            look = look?.copy(answer = answer, phrase = phrase)
        }
    }
    fun save(article: Article, stay: Boolean) {
        val now = look ?: return; val answer = now.answer as? Answer.Done ?: return; if (now.saved || now.saving) return
        look = now.copy(saving = true)
        store.scope.launch {
            try {
                store.save(now.text, now.kind, answer.text, now.context, article); Haptic.done()
                if (look?.text == now.text) { look = look?.copy(saving = false, saved = true); delay(900); if (!stay && look?.text == now.text && look?.saved == true) close() }
            } catch (e: ApiError) { look = look?.copy(saving = false); store.say(e.message, "alert") }
        }
    }
    fun openPhrase() { val now = look ?: return; val (text, meaning) = now.phrase ?: return; look = now.copy(text = text, kind = Kind.phrase, answer = Answer.Done(meaning), phrase = null, saved = store.isSaved(text, Kind.phrase)) }

    fun key(article: Int, text: String) = "$article|$text"
    suspend fun translate(article: Int, paragraphs: List<String>, index: Int) {
        val key = key(article, paragraphs[index]); chinese[key] = Answer.Waiting
        chinese[key] = try { Answer.Done(store.translateParagraph(article, paragraphs[index], paragraphs.getOrElse(index - 1) { "" })) } catch (e: ApiError) { Answer.Failed(e.message) } catch (e: CancellationException) { chinese.remove(key); throw e }
    }
    /** Three at a time, starting from the paragraph on screen. */
    suspend fun translateAll(article: Int, paragraphs: List<String>, first: Int) = coroutineScope {
        val order = paragraphs.indices.sortedBy { if (it >= first) it - first else it + paragraphs.size }.filter { chinese[key(article, paragraphs[it])] !is Answer.Done }
        repeat(3) { lane -> launch { order.filterIndexed { i, _ -> i % 3 == lane }.forEach { translate(article, paragraphs, it) } } }
    }
}

private class Parts(val id: Int, val paragraphs: List<String>, val source: gist.core.ArticleSource?, val count: ArticleText.Count) {
    private val lengths = paragraphs.runningFold(0) { sum, p -> sum + p.length + 40 }
    /** How far through the text a scroll position is, from 0 to 1. */
    fun share(list: LazyListState): Float {
        val info = list.layoutInfo; val seen = info.visibleItemsInfo; if (seen.isEmpty()) return 0f
        if (!list.canScrollForward) return 1f
        fun at(item: Int, part: Float) = if (item <= 0) 0f else lengths[(item - 1).coerceAtMost(paragraphs.size)] + part * (paragraphs.getOrNull(item - 1)?.length ?: 0)
        val first = seen.first(); val last = seen.last()
        val top = at(first.index, -first.offset.toFloat() / first.size.coerceAtLeast(1)); val bottom = at(last.index, (info.viewportEndOffset - last.offset).toFloat() / last.size.coerceAtLeast(1))
        return (top / (lengths.last() - (bottom - top)).coerceAtLeast(1f)).coerceIn(0f, 1f)
    }
}

@Composable
fun ReaderScreen(store: Store, model: ReaderModel) {
    val room = LocalRoom.current; val article = store.article; val settings = store.settings
    val parts by produceState<Parts?>(null, article.id, article.content) { value = withContext(Dispatchers.Default) { val (body, source) = ArticleText.split(article.content); Parts(article.id, ArticleText.paragraphs(body), source, ArticleText.count(body, store.ref.marks, store.ref.lemmas)) } }
    LaunchedEffect(article.id) { model.close() }
    LaunchedEffect(article.id, settings.bilingual, store.ai.connected, parts?.id) { val p = parts; if (settings.bilingual && store.ai.connected && p != null && p.id == article.id && article.id > 0) model.translateAll(article.id, p.paragraphs, (store.place(article.id).item - 1).coerceAtLeast(0)) }
    Row(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val ready = parts?.takeIf { it.id == article.id && (store.loaded || store.phase != Store.Phase.ready) }
            if (!store.loaded && store.offline) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) { Glyph(Icons.offline, 30.dp, Ink.soft); Song("网络连不上", 16f, Modifier.padding(top = 14.dp, bottom = 20.dp), Ink.soft); LineButton("重试", icon = Icons.redo, busy = store.refreshing) { store.pull() } }
            else if (ready == null) Skeleton(room) else key(article.id) { Page(store, model, article, ready, maxWidth, maxHeight) }
            if (!room.panel) Box(Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = room.bottom + 6.dp)) { LookupCard(store, model, article) }
        }
        if (room.panel) SidePanel(store, model, article)
    }
}

@Composable private fun Skeleton(room: Room) = Stack(16.dp, Modifier.padding(start = 24.dp, end = 24.dp, top = room.top + 76.dp).widthIn(max = 680.dp)) {
    Shimmer(Modifier.width(90.dp), 16.dp); Shimmer(Modifier.fillMaxWidth(), 30.dp); Shimmer(Modifier.width(200.dp), 30.dp)
    repeat(9) { Shimmer(if (it % 4 == 3) Modifier.width(190.dp) else Modifier.fillMaxWidth(), 13.dp) }
}

@Composable
private fun Page(store: Store, model: ReaderModel, article: Article, parts: Parts, room: Dp, tall: Dp) {
    val settings = store.settings; val frame = LocalRoom.current; val density = LocalDensity.current; val scope = rememberCoroutineScope(); val context = LocalContext.current
    val start = remember { store.place(article.id) }; val list = remember { LazyListState(start.item.coerceAtMost(parts.paragraphs.size), start.offset) }
    val beside = settings.bilingual && room >= 760.dp
    val margin = if (room > 600.dp) 40.dp else 22.dp; val column = minOf(room - margin * 2, if (beside) 1080.dp else 690.dp)
    val gutter = 36.dp; val textWidth = with(density) { (if (beside) (column - gutter) * 0.55f else column).toPx().toInt() }
    val looks = Looks(settings.size, settings.leading, settings.spacing, settings.face)
    val words = store.words; val sentences = store.sentences
    val marks = remember(words, sentences, settings.exam) { Marks(words.filter { !it.isPhrase }.mapTo(HashSet()) { it.text.lowercase() }, words.filter { it.isPhrase }.map { it.text }, sentences.map { it.text }, settings.exam) }
    var progress by remember { mutableFloatStateOf(start.share) }
    val titled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    val settingOf = remember { HashMap<Int, Setting>() }
    LaunchedEffect(parts) { snapshotFlow { Triple(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, parts.share(list)) }.distinctUntilChanged().collect { (item, offset, share) -> progress = share; Touch.seen(); store.setPlace(article.id, Store.Place(item, offset, share)) } }
    // Lift the looked-up line clear of the card.
    LaunchedEffect(model.look?.paragraph, model.look?.range) {
        val look = model.look ?: return@LaunchedEffect; if (frame.panel) return@LaunchedEffect
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == look.paragraph + 1 } ?: return@LaunchedEffect; val bottom = settingOf[look.paragraph]?.lines(look.range)?.lastOrNull()?.rect?.bottom ?: return@LaunchedEffect
        val limit = with(density) { (tall - frame.bottom - if (look.kind == Kind.sentence) 290.dp else 190.dp).toPx() }; val y = item.offset + list.layoutInfo.beforeContentPadding + bottom
        if (y > limit) list.animateScrollBy(y - limit + unit(density), tween(380))
    }
    Box(Modifier.fillMaxSize()) {
        Pull(store, { store.refresh() }) {
            LazyColumn(Modifier.fillMaxSize().testTag("article").pointerInput(Unit) { detectTapGestures { model.close() } }, list, PaddingValues(top = frame.top + 66.dp, bottom = frame.bottom + if (frame.panel) 60.dp else 190.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                item { Header(store, article, parts, Modifier.width(column)) }
                itemsIndexed(parts.paragraphs, key = { i, _ -> i }) { i, text ->
                    val look = model.look?.takeIf { it.paragraph == i }; val light = model.light?.takeIf { it.first == i }; val gap = (settings.size * 0.95f).dp; val heading = i > 0 && ArticleText.isSubheading(text)
                    val english = @Composable { modifier: Modifier ->
                        Paragraph(i, text, looks, textWidth, marks, store.ref, light?.second ?: look?.range, light?.third ?: look?.handles ?: false, modifier, ready = { settingOf[i] = it }, onTap = { range -> if (range == null) model.close() else { Haptic.tap(); model.pick(article, i, text, range, false) } },
                            onSelect = { range, done -> if (done) { model.light = null; model.pick(article, i, text, range, !settings.mark) } else model.light = Triple(i, range, true) })
                    }
                    val answer = if (settings.bilingual && article.id > 0) model.chinese[model.key(article.id, text)] ?: Answer.Waiting else null
                    val chinese = @Composable { modifier: Modifier -> Chinese(answer, settings.size, modifier) { scope.launch { if (!store.hasAI()) store.sheet = Sheet.settings else model.translate(article.id, parts.paragraphs, i) } } }
                    Box(Modifier.width(column).padding(top = if (heading) gap * 0.7f else 0.dp, bottom = gap)) {
                        if (beside && answer != null) Row(horizontalArrangement = Arrangement.spacedBy(gutter)) { Box(Modifier.width(with(density) { textWidth.toDp() })) { english(Modifier) }; Box(Modifier.weight(1f).padding(top = (settings.size * (settings.leading - 1.5f) / 2).coerceAtLeast(0f).dp)) { chinese(Modifier) } }
                        else Column { english(Modifier); if (answer != null) Box(Modifier.padding(top = gap * 0.45f)) { chinese(Modifier.drawBehind { drawRect(Ink.line, Offset(0f, 4.dp.toPx()), Size(2.dp.toPx(), size.height - 8.dp.toPx())) }.padding(start = (settings.size * 0.8f).dp)) } }
                    }
                }
            }
        }
        TopFade(frame.top + 74.dp)
        Canvas(Modifier.align(Alignment.TopStart).fillMaxWidth().height(frame.top + 2.dp)) { val h = 1.6.dp.toPx(); drawRect(Ink.text, Offset(0f, if (frame.top > 1.dp) size.height - h else 0f), Size(size.width * progress, h)) }
        TopBar(leading = { if (!frame.wide || tall < 480.dp) Capsule { IconButton(Icons.library, "文章库") { store.sheet = Sheet.library } } }, title = if (titled) article.label else "") {
            Capsule {
                IconButton(Icons.newspaper, "今日精选") { store.sheet = Sheet.picks }
                IconButton(if (settings.mark) Icons.marker else Icons.lookup, if (settings.mark) "标记模式" else "查词模式") { settings.mark = !settings.mark; Haptic.tap(); model.close(); store.say(if (settings.mark) "标记模式：点一下就收藏" else "查词模式") }
                IconButton(Icons.letters, "阅读设置") { store.sheet = Sheet.style }
            }
        }
    }
    model.jump = { word ->
        val forms = store.ref.lemmas.candidates(word); val phrase = ' ' in word
        parts.paragraphs.withIndex().firstNotNullOfOrNull { (i, text) -> (if (phrase) ArticleText.matches(listOf(word), text, true).firstOrNull() else ArticleText.words(text).firstOrNull { store.ref.lemmas.candidates(text.substring(it)).any(forms::contains) })?.let { i to it } }?.let { (i, range) ->
            scope.launch { val y = settingOf[i]?.lines(range)?.firstOrNull()?.rect?.top?.toInt() ?: 0; list.animateScrollToItem(i + 1, y - with(density) { 180.dp.roundToPx() }); model.flash(i, range) }
        }
    }
}
private fun unit(density: androidx.compose.ui.unit.Density) = with(density) { 14.dp.toPx() }

@Composable
private fun Header(store: Store, article: Article, parts: Parts, modifier: Modifier) {
    val settings = store.settings; val context = LocalContext.current; val wide = LocalRoom.current.wide
    Stack(12.dp, modifier.padding(bottom = 26.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (article.id > 0) { Txt(Stamp.short(article.createdAt), size = 12f, weight = 600); Tag(article.shortTitle.orEmpty().ifEmpty { "添加简称" }) { store.askRename(article) } } else Txt("示例文章", size = 12f, weight = 600)
        }
        Serif(article.title, if (wide) 40f else 33f, 500, leading = 1.14f, spacing = -0.4f, even = true)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
                Txt("${"%,d".format(parts.count.words)} 词 · 约 ${parts.count.minutes} 分钟" + if (settings.exam && parts.count.exam > 0) " · 考研词 ${parts.count.exam}" else "", size = 13f, color = Ink.soft)
                parts.source?.let { source ->
                    Row { Txt("${source.publisher} · ${source.date}", size = 13f, color = Ink.soft); if (source.url != null) { Txt(" · ", size = 13f, color = Ink.soft); androidx.compose.foundation.text.BasicText("原文", Modifier.press { context.open(source.url) }, style(13f).copy(textDecoration = TextDecoration.Underline)) } }
                }
            }
            LineButton(if (settings.bilingual) "关闭对照" else "全文对照", icon = Icons.languages, height = 36.dp, strong = settings.bilingual) { Haptic.tap(); store.toggleBilingual() }
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).height(1.dp).background(Ink.hair))
    }
}
fun android.content.Context.open(url: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

@Composable private fun Chinese(answer: Answer?, size: Float, modifier: Modifier, retry: () -> Unit) = when (answer) {
    is Answer.Done -> Song(answer.text.replace('\n', ' '), size * 0.82f, modifier.fillMaxWidth(), Ink.soft, leading = 1.72f)
    is Answer.Failed -> Txt("${answer.why}，点这里重试", modifier.press(onClick = retry), 13f, Ink.soft)
    else -> Stack(9.dp, modifier.padding(vertical = 6.dp)) { Shimmer(Modifier.fillMaxWidth(0.9f)); Shimmer(Modifier.fillMaxWidth(0.55f)) }
}

@Composable
fun Pull(store: Store, work: suspend () -> Unit, content: @Composable () -> Unit) {
    val state = rememberPullToRefreshState(); val top = LocalRoom.current.top
    PullToRefreshBox(store.refreshing, { store.pull(work) }, state = state, indicator = { PullToRefreshDefaults.Indicator(state, store.refreshing, Modifier.align(Alignment.TopCenter).padding(top = top), containerColor = Ink.raised, color = Ink.text) }) { content() }
}

// The meaning of what was tapped: a card over the page on phones, a column beside it on wide tablets.

@Composable
private fun LookupCard(store: Store, model: ReaderModel, article: Article) {
    val look = model.look; var shown by remember { mutableStateOf<Look?>(null) }; if (look != null) shown = look
    var drag by remember { mutableFloatStateOf(0f) }
    AnimatedVisibility(look != null, enter = slideInVertically(spring(0.78f, Spring.StiffnessMediumLow)) { it + 80 } + fadeIn(), exit = slideOutVertically(tween(230)) { it + 80 } + fadeOut(tween(200))) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().offset { IntOffset(0, (if (drag > 0) drag else drag * 0.15f).roundToInt()) }.floating(RoundedCornerShape(28.dp))
            .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (drag > 56.dp.toPx()) model.close(); drag = 0f }, onDragCancel = { drag = 0f }) { change, y -> change.consume(); drag += y } }.testTag("lookup").padding(horizontal = 18.dp).padding(bottom = 6.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 9.dp, bottom = 9.dp).size(34.dp, 4.dp).background(Ink.text.copy(alpha = 0.2f), CircleShape))
            shown?.let { Meaning(store, model, article, it, false) }
        }
    }
}

@Composable
private fun Meaning(store: Store, model: ReaderModel, article: Article, look: Look, tall: Boolean) {
    val long = look.kind == Kind.sentence || look.text.length > 60
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f).animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)).then(if (long) Modifier.heightIn(max = if (tall) 520.dp else 220.dp).verticalScroll(rememberScrollState()) else Modifier), Arrangement.spacedBy(7.dp)) {
            Serif(look.text, if (long) 16f else if (tall) 30f else 25f, if (long) 400 else 600, color = if (long) Ink.soft else Ink.text, leading = if (long) 1.5f else 1.2f)
            when (val answer = look.answer) {
                Answer.Waiting -> Stack(9.dp, Modifier.padding(vertical = 7.dp)) { Shimmer(Modifier.width(if (long) 270.dp else 120.dp)); if (long) Shimmer(Modifier.width(190.dp)) }
                is Answer.Done -> Song(answer.text, if (long) 17f else 18f, Modifier.testTag("translation"), leading = 1.55f)
                is Answer.Failed -> Txt(answer.why, size = 14f, color = Ink.soft)
            }
            look.phrase?.let { (text, meaning) ->
                Row(Modifier.press { model.openPhrase() }.padding(vertical = 3.dp), Arrangement.spacedBy(8.dp)) { Txt("搭配", Modifier.alignByBaseline().border(1.dp, Ink.line, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp), 11f, weight = 600); Serif(text, 16f, 600, Modifier.alignByBaseline()); Song(meaning, 14f, Modifier.alignByBaseline(), Ink.soft, 1) }
            }
        }
        val ready = look.answer is Answer.Done && !look.saved
        Box(Modifier.size(46.dp).press(ready && !look.saving, scale = 0.88f) { model.save(article, tall) }.then(if (look.saved) Modifier.background(Ink.text, RoundedCornerShape(15.dp)) else Modifier.border(1.dp, Ink.line, RoundedCornerShape(15.dp))).semantics { contentDescription = if (look.saved) "已收藏" else "收藏" }, Alignment.Center) {
            if (look.saving) Spinner() else Glyph(Icons.bookmark, 20.dp, (if (look.saved) Ink.paper else Ink.text).copy(alpha = if (ready || look.saved) 1f else 0.35f))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        Txt(when (look.kind) { Kind.word -> "单词"; Kind.phrase -> "词组"; Kind.sentence -> "句子" }, size = 13f, color = Ink.soft); Spacer(Modifier.weight(1f))
        if (!look.saved && look.kind == Kind.phrase) Txt("改存句子本", Modifier.press { model.look = look.copy(kind = Kind.sentence, saved = store.isSaved(look.text, Kind.sentence)) }.padding(10.dp), 13f, Ink.soft)
        if (!look.saved && look.kind == Kind.sentence && look.text.split(" ").size <= 8) Txt("改存词组本", Modifier.press { model.look = look.copy(kind = Kind.phrase, saved = store.isSaved(look.text, Kind.phrase)) }.padding(10.dp), 13f, Ink.soft)
        val context = LocalContext.current
        IconButton(Icons.copy, "复制", size = 40.dp, glyph = 17.dp, color = Ink.soft) { context.copy(look.text); store.say("已复制") }
        IconButton(Icons.speaker, "朗读", size = 40.dp, glyph = 18.dp, color = Ink.soft) { store.speak(look.text) }
    }
}
fun android.content.Context.copy(text: String) { getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("Gist", text)); Haptic.tap() }

@Composable
private fun SidePanel(store: Store, model: ReaderModel, article: Article) {
    val room = LocalRoom.current; val look = model.look
    val mine = remember(store.words, article.id) { store.words.filter { it.articleId == article.id && article.id > 0 } }
    Column(Modifier.width(340.dp).fillMaxHeight().drawBehind { drawRect(Ink.hair, size = Size(1.dp.toPx(), size.height)) }.padding(top = room.top + 18.dp)) {
        AnimatedContent(look != null, Modifier.testTag("lookup"), transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) }, label = "look") { open ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).heightIn(min = 128.dp)) {
                val now = remember { mutableStateOf(look) }; if (look != null) now.value = look
                if (open) now.value?.let { Meaning(store, model, article, it, true) }
                else { Txt(if (store.settings.mark) "点一个词就收藏" else "点一个词，意思显示在这里", Modifier.padding(top = 12.dp), 15f, Ink.soft); Txt("长按或用手写笔划过，可以选词组和句子", Modifier.padding(top = 6.dp), 13f, Ink.soft.copy(alpha = 0.75f)) }
            }
        }
        Box(Modifier.padding(horizontal = 24.dp, vertical = 12.dp).fillMaxWidth().height(1.dp).background(Ink.hair))
        if (mine.isNotEmpty()) {
            Box(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) { Heading("这篇收藏", "${mine.size} 个") }
            val list = rememberLazyListState(); LaunchedEffect(mine.first().id) { list.animateScrollToItem(0) } // A new word shows itself.
            LazyColumn(Modifier.weight(1f), list, PaddingValues(bottom = 24.dp)) {
                items(mine, key = { it.id }) { word -> Row(Modifier.animateItem().fillMaxWidth().press { model.jump(word.text) }.padding(horizontal = 24.dp, vertical = 9.dp), Arrangement.spacedBy(12.dp)) { Serif(word.text, 17f, 600, Modifier.alignByBaseline(), lines = 1); if (word.translation.isEmpty()) Shimmer(Modifier.align(Alignment.CenterVertically).width(50.dp), 8.dp) else Song(word.translation, 14f, Modifier.weight(1f).alignByBaseline(), Ink.soft, 1) } }
            }
        }
    }
}

/** Counts reading time only while the article is on screen and the reader has touched or scrolled in the last three minutes. */
object Touch { var point = Offset.Zero; var at = System.currentTimeMillis(); fun seen() { at = System.currentTimeMillis() } }
@Composable
fun ReadingClock(store: Store, active: Boolean) {
    val reading = active && store.tab == Tab.read && store.sheet == null && store.phase == Store.Phase.ready
    LaunchedEffect(reading, store.article.id) {
        if (!reading) return@LaunchedEffect
        val id = store.article.id; var pending = 0
        try { while (true) { delay(5000); if (System.currentTimeMillis() - Touch.at < 180_000) pending += 5; if (pending >= 30) { store.addReading(pending, id); pending = 0 } } } finally { store.addReading(pending, id); store.savePlaces() }
    }
}
