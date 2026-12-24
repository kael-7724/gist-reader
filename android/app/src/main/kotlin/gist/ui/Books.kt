package gist.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import gist.core.ArticleText
import gist.core.Ask
import gist.core.Memory
import gist.core.Related
import gist.core.Sentence
import gist.core.Store
import gist.core.Word
import gist.core.meets
import kotlinx.coroutines.launch

class Option(val name: String, val icon: ImageVector, val on: Boolean = true, val danger: Boolean = false, val act: () -> Unit)
@Composable
fun Menu(open: Boolean, onClose: () -> Unit, options: List<Option>) = DropdownMenu(open, onClose, shape = RoundedCornerShape(18.dp), containerColor = Ink.raised, tonalElevation = 0.dp, shadowElevation = 10.dp, border = androidx.compose.foundation.BorderStroke(0.7.dp, Ink.line)) {
    options.forEach { option -> val color = if (option.danger) Ink.alarm else Ink.text; DropdownMenuItem({ Txt(option.name, size = 15f, color = color) }, { onClose(); option.act() }, Modifier.alpha(if (option.on) 1f else 0.4f), { Glyph(option.icon, 18.dp, color) }, enabled = option.on, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) }
}
@Composable fun BigTitle(text: String, note: String = "") = Column(Modifier.padding(start = 4.dp, bottom = 12.dp), Arrangement.spacedBy(3.dp)) { Txt(text, size = 34f, font = Face.headline(34f)); if (note.isNotEmpty()) Txt(note, size = 13f, color = Ink.soft) }
@Composable fun SearchField(value: String, hint: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) = Field(value, onChange, hint, modifier.widthIn(max = 460.dp).fillMaxWidth().background(Ink.tile, CircleShape).padding(horizontal = 16.dp), KeyboardOptions(autoCorrectEnabled = false), bare = true, minHeight = 46.dp, icon = Icons.search, trailing = if (value.isEmpty()) null else ({ Glyph(Icons.close, 17.dp, Ink.soft, Modifier.press { onChange("") }) }))

@Composable
fun WordBook(store: Store, phrases: Boolean, deal: (CardSession) -> Unit) {
    val room = LocalRoom.current; val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }; var hidden by rememberSaveable { mutableStateOf(false) }; var revealed by remember { mutableStateOf(emptySet<Int>()) }
    var chosen by remember { mutableStateOf<Set<Int>?>(null) }; var menu by remember { mutableStateOf(false) }
    val frames = remember { HashMap<Int, Rect>() }; val grid = rememberLazyGridState(); val unit = if (phrases) "词组" else "单词"
    val book = remember(store.words) { if (phrases) store.phrases else store.singles }
    val shown = remember(book, query) { if (query.isBlank()) book else book.filter { it.text.contains(query.trim(), true) || query.trim() in it.translation } }
    val cards = remember(shown) { shown.filter(store::isCard) }; val due = remember(cards) { cards.count { (it.recall ?: 1.0) < Memory.TARGET } }
    val title = chosen?.let { "已选 ${it.size}" } ?: "${unit}本"; val scrolled by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 } }
    androidx.activity.compose.BackHandler(chosen != null) { chosen = null }
    if (store.word != null && store.words.none { it.id == store.word }) store.word = null
    androidx.activity.compose.BackHandler(store.word != null && room.panel) { store.word = null }

    Box(Modifier.fillMaxSize()) {
        // The wall takes its new width at once, so the tiles glide to their places a single time.
        Box(Modifier.fillMaxSize().padding(end = if (room.panel && store.word != null) 380.dp else 0.dp)) {
            Pull(store, { store.refresh() }) {
                LazyVerticalGrid(GridCells.Adaptive(if (room.wide) 178.dp else 150.dp), Modifier.fillMaxSize().testTag("book"), grid, PaddingValues(start = 16.dp, end = 16.dp, top = room.top + 66.dp, bottom = room.bottom + 30.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column { BigTitle(title, if (book.isEmpty()) "" else "${book.size} 个" + if (due > 0) " · $due 个该复习" else "")
                            if (book.isNotEmpty()) SearchField(query, "搜索${unit}或释义", Modifier.padding(bottom = 8.dp)) { query = it }
                            store.retranslation?.let { (done, total) -> Stack(8.dp, Modifier.padding(vertical = 8.dp)) { Meter(done / total.coerceAtLeast(1).toFloat()); Txt("正在重新翻译 $done / $total", size = 12f, color = Ink.soft) } } }
                    }
                    if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Nothing(if (phrases) Icons.stack else Icons.bookmark, if (book.isEmpty()) "还没有$unit\n读文章时点一下词就能收藏" else "没有结果") }
                    items(shown, key = { it.id }) { word ->
                        val covered = hidden && word.id !in revealed; val picked = chosen?.contains(word.id) == true; var hold by remember { mutableStateOf(false) }
                        Box(Modifier.animateItem()) {
                            WordTile(word, covered, picked || room.panel && store.word == word.id, Modifier.onGloballyPositioned { frames[word.id] = it.boundsInRoot() }.press(onHold = { if (chosen == null) hold = true }) {
                                when { chosen != null -> { chosen = chosen!!.let { if (picked) it - word.id else it + word.id }; Haptic.tap() }; hidden -> { revealed = if (covered) revealed + word.id else revealed - word.id; Haptic.tick() }; else -> store.word = word.id }
                            })
                            Menu(hold, { hold = false }, listOfNotNull(Option("朗读", Icons.speaker) { store.speak(word.text) }, Option("置顶", Icons.top) { store.moveFirst(word.id) }, if (phrases || word.isSynced) null else Option("同步到墨墨", Icons.upload) { scope.launch { store.sync(listOf(word.id)) } }, Option("删除", Icons.trash, danger = true) { store.ask = Ask("删除 ${word.text}？", button = "删除", danger = true) { store.remove(word.id, false) } }))
                        }
                    }
                }
            }
            TopFade(room.top + 74.dp)
            TopBar(leading = { if (chosen != null) Capsule { TextButton("取消") { chosen = null } } }, title = if (scrolled) title else "") {
                Capsule {
                    val picked = chosen
                    if (picked != null) {
                        TextButton(if (picked.size == shown.size) "全不选" else "全选") { chosen = if (picked.size == shown.size) emptySet() else shown.mapTo(HashSet()) { it.id } }
                        IconButton(Icons.trash, "删除", enabled = picked.isNotEmpty()) { store.ask = Ask("删除选中的 ${picked.size} 个$unit？", "删除后不能恢复", "删除", true) { scope.launch { if (store.removeWords(picked)) chosen = null } } }
                    } else {
                        IconButton(Icons.cards, "翻卡", enabled = cards.isNotEmpty()) { Haptic.tap(); val seen = grid.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.key }; deal(CardSession(cards, shown, frames.filterKeys { it in seen }, phrases)) }
                        IconButton(if (hidden) Icons.eyeOff else Icons.eye, if (hidden) "显示释义" else "隐藏释义") { hidden = !hidden; revealed = emptySet(); Haptic.tap() }
                        Box { IconButton(Icons.more, "更多") { menu = true }
                            Menu(menu, { menu = false }, listOfNotNull(
                                Option("生成联想", Icons.sparkles, book.any { it.similarJson == null } && store.enriching.isEmpty()) { scope.launch { store.enrichMissing(book) } },
                                Option("重新翻译", Icons.redo, store.retranslation == null && store.words.isNotEmpty()) { store.ask = Ask("重新翻译全部 ${store.words.size} 条？", "单词和词组都按收藏时的那句话再翻一次。已经同步到墨墨的不会跟着改。", "开始") { store.scope.launch { store.retranslateAll() } } },
                                if (phrases) null else Option("同步到墨墨", Icons.upload, book.any { !it.isSynced } && store.syncing.isEmpty()) { scope.launch { store.sync(book.filter { !it.isSynced }.map { it.id }) } },
                                Option("批量删除", Icons.choose, book.isNotEmpty()) { store.word = null; chosen = emptySet() })) }
                    }
                }
            }
        }
        // On a wide tablet the word opens beside the wall instead of over it.
        AnimatedVisibility(room.panel && store.word != null, Modifier.align(Alignment.CenterEnd), enter = slideInHorizontally(spring(0.9f, 420f)) { it / 2 } + fadeIn(), exit = slideOutHorizontally(tween(220)) { it / 2 } + fadeOut(tween(150))) {
            var last by remember { mutableStateOf(store.word) }; if (store.word != null) last = store.word
            Box(Modifier.width(380.dp).fillMaxHeight().background(Ink.paper).drawBehind { drawRect(Ink.hair, size = Size(1.dp.toPx(), size.height)) }) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(top = room.top + 66.dp, start = 28.dp, end = 26.dp, bottom = 28.dp)) { last?.let { WordCard(store, it) { store.word = null } } }
                IconButton(Icons.close, "关闭", Modifier.align(Alignment.TopEnd).padding(top = room.top + 10.dp, end = 12.dp), color = Ink.soft) { store.word = null }
            }
        }
    }
}
/** On phones and small tablets a word opens over everything. */
@Composable
fun WordSheet(store: Store) {
    val room = LocalRoom.current; var last by remember { mutableStateOf(store.word) }; if (store.word != null) last = store.word
    Panel(store.word != null && !room.panel, if (room.wide) Place.middle else Place.bottom, { store.word = null }, full = false, width = 520.dp) { Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 38.dp, bottom = LocalRoom.current.bottom + 10.dp)) { last?.let { WordCard(store, it) { store.word = null } } } }
}
@Composable fun TextButton(text: String, enabled: Boolean = true, onClick: () -> Unit) = Box(Modifier.height(44.dp).alpha(if (enabled) 1f else 0.4f).press(enabled, onClick = onClick).padding(horizontal = 14.dp), Alignment.Center) { Txt(text, size = 15f, weight = 500) }

@Composable
fun WordTile(word: Word, covered: Boolean, picked: Boolean, modifier: Modifier = Modifier) {
    val veil by animateFloatAsState(if (covered) 1f else 0f, tween(240), label = "veil"); val shape = RoundedCornerShape(15.dp)
    Column(modifier.fillMaxWidth().defaultMinSize(minHeight = 60.dp).background(Ink.tile, shape).then(if (picked) Modifier.border(1.5.dp, Ink.text, shape) else Modifier).padding(horizontal = 13.dp, vertical = 10.dp).clearAndSetSemantics { contentDescription = if (covered) word.text else "${word.text}，${word.translation}" }, Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Serif(word.text, 18f, 600, lines = 2)
        if (word.translation.isEmpty()) Shimmer(Modifier.padding(vertical = 5.dp).width(50.dp), 8.dp)
        else Box { Song(word.translation, 13f, Modifier.alpha(1 - veil), Ink.soft, 1); if (veil > 0) Box(Modifier.matchParentSize().padding(vertical = 5.dp).alpha(veil).background(Ink.track, CircleShape)) }
    }
}
@Composable fun Meter(share: Float, modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(Ink.track)) { val s by animateFloatAsState(share.coerceIn(0f, 1f), tween(600), label = "meter"); Box(Modifier.fillMaxWidth(s).fillMaxHeight().background(Ink.text, CircleShape)) }

@Composable
fun WordCard(store: Store, id: Int, onClose: () -> Unit) {
    val word = store.words.firstOrNull { it.id == id } ?: return; val scope = rememberCoroutineScope()
    Stack(22.dp, Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) { Serif(word.text, 32f, 600, leading = 1.15f); Song(word.translation, 18f) }
            Box(Modifier.size(46.dp).press(scale = 0.88f) { store.speak(word.text) }.background(Ink.tile, CircleShape).semantics { contentDescription = "朗读" }, Alignment.Center) { Glyph(Icons.speaker, 20.dp) }
        }
        if (!word.context.isNullOrEmpty()) Txt(remember(word.context, word.text, Ink.dark) { emphasise(store, word.context, word.text) }, size = 17f, color = Ink.soft, font = Face.serif(17f), leading = 1.6f)
        val similar = word.similar; val lookalike = word.lookalike
        if (similar != null && lookalike != null) { Family("近义", similar, store); Family("形近", lookalike, store) }
        else LineButton("生成近义和形近", icon = Icons.sparkles, busy = id in store.enriching) { scope.launch { store.enrich(id) } }
        word.recall?.let { recall -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { Txt("记住的把握", size = 13f, color = Ink.soft); Meter(recall.toFloat(), Modifier.weight(1f)); Txt("${(recall * 100).toInt()}%", size = 13f, color = Ink.soft) } }
        if (word.syncStatus == "failed" && word.syncError != null) Txt("同步失败：${word.syncError}", size = 13f, color = Ink.alarm)
        Row(Modifier.fillMaxWidth()) {
            Tool("置顶", Icons.top) { store.moveFirst(id); onClose() }
            if (word.similarJson != null) Tool("重新联想", Icons.sparkles, id in store.enriching) { scope.launch { store.enrich(id, true) } }
            if (!word.isPhrase) Tool(if (word.isSynced) "已同步" else "墨墨", if (word.isSynced) Icons.synced else Icons.upload, id in store.syncing, word.isSynced) { scope.launch { store.sync(listOf(id)) } }
            if (word.articleId != null && store.articles.any { it.id == word.articleId }) Tool("原文", Icons.book) { onClose(); store.open(word.articleId) }
            Tool("删除", Icons.trash) { store.ask = Ask("删除 ${word.text}？", button = "删除", danger = true) { onClose(); store.remove(id, false) } }
        }
    }
}
@Composable private fun androidx.compose.foundation.layout.RowScope.Tool(name: String, icon: ImageVector, busy: Boolean = false, off: Boolean = false, act: () -> Unit) =
    Column(Modifier.weight(1f).defaultMinSize(minHeight = 58.dp).alpha(if (off) 0.45f else 1f).press(!busy && !off, onClick = act), Arrangement.spacedBy(7.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { if (busy) Spinner(Ink.soft, 20.dp) else Glyph(icon, 20.dp, Ink.soft); Txt(name, size = 11f, color = Ink.soft, lines = 1) }
@Composable private fun Family(title: String, items: List<Related>, store: Store) { if (items.isNotEmpty()) Stack(9.dp) { Txt(title, size = 13f, color = Ink.soft); FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) { items.forEach { item -> Row(Modifier.press { store.speak(item.word) }.border(1.dp, Ink.line, RoundedCornerShape(11.dp)).padding(horizontal = 11.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) { Serif(item.word, 16f, 600, Modifier.alignByBaseline()); Song(item.translation, 13f, Modifier.alignByBaseline(), Ink.soft) } } } } }
private fun emphasise(store: Store, context: String, word: String) = buildAnnotatedString {
    val ranges = if (' ' in word) ArticleText.matches(listOf(word), context, true) else ArticleText.words(context).filter { word in store.ref.lemmas.candidates(context.substring(it)) }; var at = 0
    for (range in ranges) { append(context.substring(at, range.first)); withStyle(SpanStyle(Ink.text, fontFamily = Face.serif(17f, 700))) { append(context.substring(range)) }; at = range.last + 1 }
    append(context.substring(at))
}

@Composable
fun SentenceBook(store: Store) {
    val room = LocalRoom.current; val scope = rememberCoroutineScope(); var query by rememberSaveable { mutableStateOf("") }; val list = rememberLazyStaggeredGridState(); val context = LocalContext.current
    val shown = remember(store.sentences, query) { if (query.isBlank()) store.sentences else store.sentences.filter { it.text.contains(query.trim(), true) || query.trim() in it.translation } }
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Box(Modifier.fillMaxSize()) {
        Pull(store, { store.refresh() }) {
            LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(if (room.wide) 330.dp else 300.dp), Modifier.fillMaxSize().testTag("book"), list, PaddingValues(start = 16.dp, end = 16.dp, top = room.top + 66.dp, bottom = room.bottom + 30.dp), verticalItemSpacing = 10.dp, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item(span = StaggeredGridItemSpan.FullLine) { Column { BigTitle("句子本", if (store.sentences.isEmpty()) "" else "${store.sentences.size} 句"); if (store.sentences.isNotEmpty()) SearchField(query, "搜索句子", Modifier.padding(bottom = 6.dp)) { query = it } } }
                if (shown.isEmpty()) item(span = StaggeredGridItemSpan.FullLine) { Nothing(Icons.quote, if (store.sentences.isEmpty()) "还没有句子\n读文章时长按拖选一整句" else "没有结果") }
                items(shown, key = { it.id }) { sentence ->
                    var hold by remember { mutableStateOf(false) }; val source = store.articles.firstOrNull { it.id == sentence.articleId }
                    Box(Modifier.animateItem()) {
                        Column(Modifier.fillMaxWidth().background(Ink.tile, RoundedCornerShape(20.dp)).padding(start = 18.dp, end = 8.dp, top = 18.dp, bottom = 8.dp), Arrangement.spacedBy(10.dp)) {
                            Txt(tappable(sentence.text) { word -> Haptic.tap(); scope.launch { try { store.say("$word  ${store.define(word)}") } catch (e: gist.core.ApiError) { store.report(e) } } }, Modifier.padding(end = 10.dp), 18f, font = Face.serif(18f), leading = 1.5f)
                            if (sentence.translation.isEmpty()) Shimmer(Modifier.width(200.dp)) else Song(sentence.translation, 15f, Modifier.padding(end = 10.dp), Ink.soft, leading = 1.65f)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Txt(source?.label ?: sentence.articleTitle ?: "", Modifier.weight(1f), 12f, Ink.soft, lines = 1)
                                IconButton(Icons.speaker, "朗读", size = 38.dp, glyph = 17.dp, color = Ink.soft) { store.speak(sentence.text) }
                                Box { IconButton(Icons.more, "更多", size = 38.dp, glyph = 18.dp, color = Ink.soft) { hold = true }
                                    Menu(hold, { hold = false }, listOfNotNull(Option("复制", Icons.copy) { context.copy(sentence.text + "\n" + sentence.translation); store.say("已复制") }, source?.let { Option("打开原文", Icons.book) { store.open(it.id) } }, Option("删除", Icons.trash, danger = true) { store.ask = Ask("删除这一句？", button = "删除", danger = true) { store.remove(sentence.id, true) } })) }
                            }
                        }
                    }
                }
            }
        }
        TopFade(room.top + if (scrolled) 74.dp else 30.dp); TopBar(title = if (scrolled) "句子本" else "")
    }
}
/** Tap any word for its meaning. */
@Composable private fun tappable(text: String, onWord: (String) -> Unit) = remember(text) { buildAnnotatedString {
    var at = 0
    for (range in ArticleText.words(text)) { append(text.substring(at, range.first)); val word = text.substring(range); withLink(LinkAnnotation.Clickable(word, TextLinkStyles()) { onWord(gist.core.Lemmatizer.normalize(word)) }) { append(word) }; at = range.last + 1 }
    append(text.substring(at))
} }
