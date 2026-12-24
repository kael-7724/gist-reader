package gist.ui

import android.content.ClipboardManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import gist.core.ApiError
import gist.core.Article
import gist.core.ArticleText
import gist.core.Ask
import gist.core.Draft
import gist.core.Importer
import gist.core.Pick
import gist.core.Sheet
import gist.core.Stamp
import gist.core.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LibrarySheet(store: Store) {
    var query by remember { mutableStateOf("") }; val room = LocalRoom.current; val context = LocalContext.current
    val shown = remember(store.articles, query) { if (query.isBlank()) store.articles else store.articles.filter { it.title.contains(query.trim(), true) || query.trim() in it.label } }
    SheetPage("文章库", { Capsule { IconButton(Icons.settings, "设置") { store.sheet = Sheet.settings } } }, { Capsule { IconButton(Icons.newspaper, "精选") { store.sheet = Sheet.picks }; IconButton(Icons.plus, "添加文章") { store.sheet = Sheet.add } } }) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = room.top + 66.dp, bottom = room.bottom + 20.dp)) {
            if (store.articles.isNotEmpty()) item { SearchField(query, "搜索文章", Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp)) { query = it } }
            if (shown.isEmpty()) item { Nothing(if (store.articles.isEmpty()) Icons.library else Icons.search, if (store.articles.isEmpty()) "还没有文章\n去今日精选挑一篇，或者自己加一篇" else "没有结果") }
            items(shown, key = { it.id }) { article ->
                var hold by remember { mutableStateOf(false) }; val source = remember(article.content) { ArticleText.split(article.content).second }
                Box(Modifier.animateItem()) {
                    Row(Modifier.fillMaxWidth().press(onHold = { hold = true }) { store.open(article.id) }.drawBehind { drawRect(Ink.hair, Offset(22.dp.toPx(), size.height - 1.dp.toPx()), Size(size.width - 44.dp.toPx(), 1.dp.toPx())) }.padding(horizontal = 22.dp, vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), Arrangement.spacedBy(5.dp)) { Serif(article.title, 18f, 500, lines = 2, even = true); Txt(listOf(article.shortTitle.orEmpty(), source?.publisher.orEmpty(), Stamp.short(article.createdAt)).filter { it.isNotEmpty() }.joinToString(" · "), size = 12f, color = Ink.soft, lines = 1) }
                        ReadDial(store.place(article.id).share, store.article.id == article.id)
                    }
                    Menu(hold, { hold = false }, listOfNotNull(Option("改简称", Icons.pencil) { store.askRename(article) }, source?.url?.let { url -> Option("打开原文", Icons.link) { context.open(url) } }, Option("删除", Icons.trash, danger = true) { store.ask = Ask("删除《${article.label}》？", "收藏的单词和句子会保留", "删除", true) { store.deleteArticle(article.id) } }))
                }
            }
        }
    }
}
/** How far an article has been read. */
@Composable private fun ReadDial(share: Float, current: Boolean) = Canvas(Modifier.size(20.dp).semantics { contentDescription = "读到 ${(share * 100).toInt()}%" }) {
    val w = 2.dp.toPx(); val inset = Offset(w / 2, w / 2); val area = Size(size.width - w, size.height - w)
    drawArc(Ink.line, 0f, 360f, false, inset, area, style = Stroke(w)); drawArc(Ink.text, -90f, 360f * share, false, inset, area, style = Stroke(w, cap = StrokeCap.Round)); if (current) drawCircle(Ink.text, 3.dp.toPx())
}

@Composable
fun PicksSheet(store: Store) {
    val room = LocalRoom.current; val scope = rememberCoroutineScope(); var loaded by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf<Int?>(null) }; val list = store.picks
    LaunchedEffect(Unit) { store.loadPicks(); loaded = true }
    SheetPage("今日精选" + (list?.date?.let { " · " + Stamp.day(it) } ?: ""), trailing = { if (list?.canManage == true && list.picks.isNotEmpty()) Capsule { IconButton(Icons.trash, "清空今日精选") { store.ask = Ask("清空今日精选？", "大家都看不到了；已经加进文章库的不受影响", "清空", true) { store.deletePicks(list.picks.map { it.id }) } } } }) {
        LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(310.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = room.top + 68.dp, bottom = room.bottom + 20.dp), verticalItemSpacing = 12.dp, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (list != null && list.picks.isNotEmpty()) items(list.picks, key = { it.id }) { pick -> PickCard(store, pick, list.canManage, busy == pick.id, Modifier.animateItem()) { busy = pick.id; Haptic.tap(); scope.launch { store.addPick(pick); busy = null } } }
            else if (loaded) item(span = StaggeredGridItemSpan.FullLine) { Nothing(Icons.newspaper, "今天的还没到") }
            else items(listOf(1, 2, 3, 4)) { Box(Modifier.fillMaxWidth().height(150.dp).background(Ink.tile, RoundedCornerShape(20.dp))) }
        }
    }
}
@Composable
private fun PickCard(store: Store, pick: Pick, manage: Boolean, busy: Boolean, modifier: Modifier, add: () -> Unit) {
    val owned = pick.articleId != null
    Column(modifier.panel(), Arrangement.spacedBy(9.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { if (pick.shortTitle.isNotEmpty()) Tag(pick.shortTitle); Txt("${if (pick.publisher.isEmpty()) "" else pick.publisher + " · "}${"%,d".format(pick.words)} 词 · 考研词 ${pick.kaoyan}", Modifier.weight(1f), 12f, Ink.soft, lines = 1) }
        Serif(pick.title, 21f, 600, leading = 1.2f, even = true); Serif(pick.excerpt, 15f, 400, color = Ink.soft, lines = 3, leading = 1.42f)
        Row(Modifier.fillMaxWidth().padding(top = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            LineButton(if (owned) "阅读" else "加入文章库", icon = if (owned) Icons.book else Icons.plus, busy = busy, filled = owned, height = 38.dp, onClick = add)
            if (manage) IconButton(Icons.trash, "从今日精选删除", size = 38.dp, glyph = 17.dp, color = Ink.soft) { store.ask = Ask("从今日精选删除《${pick.shortTitle.ifEmpty { pick.title }}》？", "大家都看不到了；已经加进文章库的不受影响", "删除", true) { store.deletePicks(listOf(pick.id)) } }
        }
    }
}

@Composable
fun AddArticle(store: Store) {
    val room = LocalRoom.current; val scope = rememberCoroutineScope(); val context = LocalContext.current
    var url by remember { mutableStateOf("") }; var draft by remember { mutableStateOf(Draft()) }; var manual by remember { mutableStateOf(false) }; var busy by remember { mutableStateOf(false) }; var error by remember { mutableStateOf("") }
    val words = remember(draft.content) { ArticleText.words(draft.content).size }
    val work = { job: suspend () -> Unit -> if (!busy) { busy = true; error = ""; scope.launch { try { job() } catch (e: ApiError) { error = e.message } finally { busy = false } } } }
    val fetch = { if (url.isNotBlank()) work { store.importURL(url.trim()) } }
    val read = { file: Uri -> work { draft = withContext(Dispatchers.IO) { Importer.read(context, file) }; manual = true } }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(read) }
    LaunchedEffect(store.incoming, store.phase) { val given = store.incoming; if (given != null && store.phase == Store.Phase.ready) { store.incoming = null; if (given.file != null) read(given.file) else { url = given.url.orEmpty(); fetch() } } }
    SheetPage("添加文章") {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = room.top + 74.dp, bottom = room.bottom + 20.dp), Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(url, { url = it }, "粘贴文章网址", Modifier.weight(1f), KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), KeyboardActions(onGo = { fetch() }))
                Box(Modifier.size(48.dp).press(!busy, scale = 0.9f) { if (url.isBlank()) url = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty(); fetch() }.background(Ink.text, RoundedCornerShape(14.dp)).semantics { contentDescription = if (url.isBlank()) "粘贴并导入" else "导入" }, Alignment.Center) { if (busy && !manual) Spinner(Ink.paper) else Glyph(if (url.isBlank()) Icons.paste else Icons.go, 20.dp, Ink.paper) }
            }
            Txt(error.ifEmpty { "自动提取标题、正文和出处，去掉广告。在浏览器里点分享，也能直接发到 Gist" }, size = 13f, color = if (error.isEmpty()) Ink.soft else Ink.alarm, leading = 1.5f)
            Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) { Tile("PDF / DOCX / TXT", Icons.file, Modifier.weight(1f)) { choose.launch(arrayOf("application/pdf", "text/plain", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")) }; Tile("粘贴正文", Icons.type, Modifier.weight(1f)) { manual = true } }
            AnimatedVisibility(manual, enter = fadeIn() + expandVertically()) {
                Column(Modifier.padding(top = 6.dp), Arrangement.spacedBy(10.dp)) {
                    Field(draft.title, { draft = draft.copy(title = it) }, "标题", Modifier.fillMaxWidth(), single = false)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Field(draft.shortTitle, { draft = draft.copy(shortTitle = it) }, "简称，留空自动起", Modifier.weight(1f)); Field(draft.publisher, { draft = draft.copy(publisher = it) }, "出处", Modifier.weight(1f)) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Field(draft.date, { draft = draft.copy(date = it) }, "日期 2026-12-01", Modifier.weight(1f)); Field(draft.url, { draft = draft.copy(url = it) }, "原文链接", Modifier.weight(1f), KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri)) }
                    Field(draft.content, { draft = draft.copy(content = it) }, "正文，段落之间空一行", Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("content"), single = false, minHeight = 220.dp, text = style(16f, font = Face.serif(16f), leading = 1.55f))
                    SolidButton(if (words > 0) "开始阅读 · ${"%,d".format(words)} 词" else "开始阅读", Modifier.fillMaxWidth(), draft.title.isNotBlank() && words > 0, busy) { work { store.create(draft) } }
                }
            }
        }
    }
}
@Composable private fun Tile(name: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, act: () -> Unit) = Column(modifier.height(92.dp).press(onClick = act).drawBehind { drawRoundRect(Ink.line, style = Stroke(1.3.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))), cornerRadius = CornerRadius(18.dp.toPx())) }, Arrangement.spacedBy(9.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Glyph(icon, 22.dp); Txt(name, size = 13f, weight = 500) }
