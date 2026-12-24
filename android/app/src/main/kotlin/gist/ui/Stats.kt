package gist.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import gist.core.Coverage
import gist.core.Duration
import gist.core.Review
import gist.core.Sheet
import gist.core.Stamp
import gist.core.Stats
import gist.core.Store
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Composable
fun StatsScreen(store: Store) {
    val room = LocalRoom.current; val stats = store.stats; val grid = rememberLazyStaggeredGridState(); val scrolled by remember { derivedStateOf { grid.firstVisibleItemIndex > 0 } }
    LaunchedEffect(Unit) { store.loadStats() }
    LaunchedEffect(store.articles.size, store.words.size) { store.measure() }
    Box(Modifier.fillMaxSize()) {
        Pull(store, { store.loadStats() }) {
            LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(350.dp), Modifier.fillMaxSize().testTag("stats"), grid, PaddingValues(start = 16.dp, end = 16.dp, top = room.top + 66.dp, bottom = room.bottom + 30.dp), verticalItemSpacing = 14.dp, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                item(span = StaggeredGridItemSpan.FullLine) { BigTitle("统计") }
                if (stats == null) { repeat(4) { item { Box(Modifier.fillMaxWidth().height(if (it == 0) 160.dp else 230.dp).background(Ink.tile, RoundedCornerShape(20.dp))) } }; return@LazyVerticalStaggeredGrid }
                item { Tiles(stats) }
                item { ReadingChart(stats) }
                store.coverage?.let { item { CoveragePanel(it) } }
                stats.review?.let { item { ReviewPanel("单词翻卡", it, stats.today, false) } }
                stats.phraseReview?.let { item { ReviewPanel("词组翻卡", it, stats.today, true) } }
                if (stats.topArticles.isNotEmpty()) item { Column(Modifier.panel()) { Heading("读得最久的文章", "最近 30 天"); Spacer(Modifier.height(6.dp)); stats.topArticles.forEachIndexed { i, top -> Row(Modifier.fillMaxWidth().press { if (store.articles.any { it.id == top.id }) store.open(top.id) }.padding(vertical = 9.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Serif("${i + 1}", 17f, 400, Modifier.width(14.dp), Ink.soft); Serif(top.shortTitle.orEmpty().ifEmpty { top.title }, 17f, 500, Modifier.weight(1f), lines = 1); Txt(Duration.text(top.seconds), size = 13f, color = Ink.soft) } } } }
                item { Log(stats) }
            }
        }
        TopFade(room.top + if (scrolled) 74.dp else 62.dp)
        TopBar(title = if (scrolled) "统计" else "") { Capsule { IconButton(Icons.settings, "设置") { store.sheet = Sheet.settings } } }
    }
}

@Composable private fun Tiles(stats: Stats) = Stack(10.dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Big("今天", Duration.short(stats.todaySeconds), Modifier.weight(1f)); Big("最近 7 天", Duration.short(stats.weekSeconds), Modifier.weight(1f)) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Big("连续阅读", "${stats.streak}" to "天", Modifier.weight(1f)); Big("累计 · ${stats.totalDays} 天", Duration.short(stats.totalSeconds), Modifier.weight(1f)) }
}
@Composable private fun Big(label: String, value: Pair<String, String>, modifier: Modifier, note: String? = null, filled: Boolean = false) = Column(modifier.then(if (filled) Modifier.background(Ink.tile, RoundedCornerShape(17.dp)) else Modifier.border(1.dp, Ink.line, RoundedCornerShape(17.dp))).padding(if (filled) 14.dp else 16.dp), Arrangement.spacedBy(5.dp)) {
    Txt(label, size = 12f, color = Ink.soft, lines = 1)
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) { Serif(value.first, if (filled) 29f else 36f, 400, Modifier.alignByBaseline(), leading = 1.1f); Txt(value.second, Modifier.alignByBaseline(), 13f, Ink.soft) }
    if (note != null) Txt(note, size = 12f, color = Ink.soft, lines = 1)
}

@Composable private fun Log(stats: Stats) = Column(Modifier.panel()) {
    Heading("每日记录", "最近 14 天"); Spacer(Modifier.height(10.dp))
    val row = @Composable { cells: List<String>, weekday: String, size: Float, color: Color, weight: Int -> Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Row(Modifier.weight(1.75f), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { Txt(cells[0], size = size, color = color, weight = weight, lines = 1); if (weekday.isNotEmpty()) Txt(weekday, size = 11f, color = Ink.soft, lines = 1) }; cells.drop(1).forEachIndexed { i, it -> Txt(it, Modifier.weight(if (i == 0) 1.25f else 0.8f), size, color, weight, lines = 1) } } }
    row(listOf("日期", "阅读", "文章", "单词", "句子"), "", 12f, Ink.soft, 400)
    stats.days.takeLast(14).reversed().forEach { day -> Box(Modifier.fillMaxWidth().height(1.dp).background(Ink.hair)); val n = { v: Int -> if (v > 0) "$v" else "—" }; row(listOf(Stamp.day(day.day, stats.today), if (day.seconds > 0) Duration.compact(day.seconds) else "—", n(day.articlesRead), n(day.words), n(day.sentences)), Stamp.weekday(day.day), 14f, Ink.text, if (day.day == stats.today) 600 else 400) }
}

/** A round top for the scale, so the tallest bar nearly fills the chart. */
private fun ceiling(value: Float) = listOf(4, 10, 20, 30, 40, 60, 80, 100, 120, 160, 200, 240, 300).firstOrNull { value <= it }?.toFloat() ?: (ceil(value / 60) * 60)
/** Thirty days of bars, one or two parts each. Touch a day to read it. */
@Composable
private fun Bars(days: List<String>, today: String, parts: List<Pair<Float, Float>>, height: Int, label: String, picked: Int?, pick: (Int?) -> Unit) {
    val top = ceiling(parts.maxOfOrNull { it.first + it.second } ?: 0f); val measurer = rememberTextMeasurer(); val note = style(11f, Ink.soft)
    Canvas(Modifier.fillMaxWidth().height(height.dp).semantics { contentDescription = label }.pointerInput(days) { awaitEachGesture {
        val down = awaitFirstDown(); val at = { x: Float -> ((x - 26.dp.toPx()) / (size.width - 26.dp.toPx()) * days.size).toInt().takeIf { it in days.indices } }; pick(at(down.position.x))
        while (true) { val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break; if (!change.pressed || change.isConsumed) break; pick(at(change.position.x)) }; pick(null)
    } }) {
        val left = 26.dp.toPx(); val base = size.height - 20.dp.toPx(); val head = 7.dp.toPx(); val cell = (size.width - left) / days.size.coerceAtLeast(1); val bar = cell * 0.72f
        for (v in listOf(0f, top / 2, top)) { val y = base - (base - head) * v / top; drawLine(Ink.line, Offset(left, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))); if (v == v.roundToInt().toFloat()) { val t = measurer.measure("${v.toInt()}", note); drawText(t, topLeft = Offset(left - 7.dp.toPx() - t.size.width, y - t.size.height / 2)) } }
        parts.forEachIndexed { i, (a, b) ->
            val x = left + cell * i + (cell - bar) / 2; val ha = (base - head) * a / top; val hb = (base - head) * b / top; val r = min(3.dp.toPx(), bar / 2); val dim = if (picked != null && picked != i) 0.35f else 1f
            val cap = { h: Float, y: Float, round: Boolean -> Path().apply { val c = CornerRadius(if (round) min(r, h) else 0f); addRoundRect(RoundRect(Rect(Offset(x, y), Size(bar, h)), c, c)) } }
            if (ha > 0) drawPath(cap(ha, base - ha, hb <= 0), if (days[i] == today || picked == i) Ink.text else Ink.bar.copy(alpha = 0.85f), dim)
            if (hb > 0) drawPath(cap(hb, base - ha - hb, true), Ink.text.copy(alpha = 0.28f), dim)
        }
        for (i in days.indices step 7) { val k = i + 6; if (k > days.lastIndex) break; val t = measurer.measure(days[k].drop(5).split("-").joinToString("/") { it.trimStart('0') }, note); drawText(t, topLeft = Offset((left + cell * (k + 0.5f) - t.size.width / 2).coerceAtMost(size.width - t.size.width), size.height - t.size.height)) }
    }
}
@Composable private fun ReadingChart(stats: Stats) {
    var picked by remember { mutableStateOf<Int?>(null) }; val day = picked?.let { stats.days.getOrNull(it) }
    Column(Modifier.panel(), Arrangement.spacedBy(14.dp)) {
        Heading("近 30 天", day?.let { "${Stamp.day(it.day, stats.today)} · ${if (it.seconds > 0) Duration.text(it.seconds) else "没有读"}" + if (it.words > 0) " · 收藏 ${it.words} 词" else "" } ?: "分钟")
        Bars(stats.days.map { it.day }, stats.today, stats.days.map { it.seconds / 60f to 0f }, 186, "近 30 天阅读", picked) { picked = it }
    }
}

@Composable private fun ReviewPanel(title: String, review: Review, today: String, phrases: Boolean) = Column(Modifier.panel().testTag(if (phrases) "phrase-review" else "word-review"), Arrangement.spacedBy(18.dp)) {
    Heading(title, if (review.cards > 0) "${review.cards} 张卡" else "")
    if (review.cards == 0) { Txt(if (phrases) "收藏词组之后就能翻卡，这里会记录复习情况" else "收藏考研词之后就能翻卡，这里会记录复习情况", size = 14f, color = Ink.soft); return@Column }
    val turns = review.today.good + review.today.again; var picked by remember { mutableStateOf<Int?>(null) }; val day = picked?.let { review.days.getOrNull(it) }
    Stack(8.dp) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Big("今天翻了", "$turns" to "张", Modifier.weight(1f), if (turns > 0) "记得 ${review.today.good} · 忘了 ${review.today.again}" else "今天还没翻", true); Big("近 7 天记住率", review.weekRecall?.let { "${(it * 100).roundToInt()}" to "%" } ?: ("—" to ""), Modifier.weight(1f), if (review.weekTotal > 0) "共 ${review.weekTotal} 次" else "最近没有翻卡", true) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Big("该复习了", "${review.due}" to "个", Modifier.weight(1f), "把握低于 90%", true); Big("连续翻卡", "${review.streak}" to "天", Modifier.weight(1f), "累计 ${review.totalTurns} 次", true) }
    }
    val stages = listOf(Triple("没翻过", review.memory.fresh, 0.16f), Triple("学习中", review.memory.learning, 0.38f), Triple("熟悉", review.memory.familiar, 0.62f), Triple("已掌握", review.memory.mastered, 1f))
    Stack(10.dp) {
        Heading("记忆分布")
        Row(Modifier.fillMaxWidth().height(13.dp).clip(CircleShape), Arrangement.spacedBy(3.dp)) { stages.filter { it.second > 0 }.forEach { Box(Modifier.weight(it.second.toFloat()).height(13.dp).background(Ink.text.copy(alpha = it.third))) } }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { stages.forEach { (name, n, a) -> Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(9.dp).background(Ink.text.copy(alpha = a), RoundedCornerShape(3.dp))); Txt(name, size = 12f, color = Ink.soft); Txt("$n", size = 12f, weight = 600) } } }
    }
    if (review.days.any { it.good + it.again > 0 }) Stack(12.dp) { Heading("近 30 天", day?.let { "${Stamp.day(it.day, today)} · 记得 ${it.good} · 忘了 ${it.again}" } ?: "记得 / 忘了"); Bars(review.days.map { it.day }, "", review.days.map { it.good.toFloat() to it.again.toFloat() }, 156, "近 30 天翻卡", picked) { picked = it } }
    if (review.hardest.isNotEmpty()) Stack(11.dp) {
        Heading(if (phrases) "最常忘的词组" else "最常忘的词", "忘的次数")
        review.hardest.forEach { word -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { Serif(word.text, 17f, 600, Modifier.alignByBaseline(), lines = 1); Song(word.translation, 13f, Modifier.weight(1f).alignByBaseline(), Ink.soft, 1); Row(Modifier.align(Alignment.CenterVertically), Arrangement.spacedBy(3.dp)) { repeat(min(word.lapses, 6)) { Box(Modifier.size(4.dp).background(Ink.text.copy(alpha = 0.5f), CircleShape)) } }; Txt("${word.lapses}", Modifier.alignByBaseline(), 13f, weight = 600) } }
    }
}

@Composable private fun CoveragePanel(coverage: Coverage) = Column(Modifier.panel(), Arrangement.spacedBy(18.dp)) {
    val meter = @Composable { name: String, m: Coverage.Meter -> val share = m.value / max(1, m.total).toFloat(); Stack(7.dp) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Txt(name, Modifier.weight(1f), 13f, Ink.soft); Txt("%,d".format(m.value), size = 13f, weight = 600); Txt(if (share < 0.1f) "%.1f%%".format(share * 100) else "${(share * 100).roundToInt()}%", size = 13f, color = Ink.soft) }; Meter(share) } }
    val chip = @Composable { word: String, note: String, filled: Boolean -> Row(Modifier.then(if (filled) Modifier.background(Ink.text, CircleShape) else Modifier.border(1.dp, Ink.line, CircleShape)).padding(horizontal = 11.dp, vertical = 4.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) { Serif(word, 15f, 500, color = if (filled) Ink.paper else Ink.text); if (note.isNotEmpty()) Txt(note, size = 11f, color = Ink.soft) } }
    Heading("考研词覆盖", "%,d".format(coverage.met.total))
    Stack(14.dp) { meter("遇到过", coverage.met); meter("已收藏", coverage.saved); meter("必考词 · 遇到", coverage.metCore); meter("基础词 · 遇到", coverage.metBasic) }
    coverage.latest?.let { latest -> Stack(10.dp) { Txt("《${latest.title}》新遇到 ${latest.fresh.size} 个", size = 13f, weight = 600, lines = 1); if (latest.fresh.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) { latest.fresh.take(24).forEach { chip(it.word, "", it.saved) }; if (latest.fresh.size > 24) Txt("+${latest.fresh.size - 24}", Modifier.padding(vertical = 6.dp), 12f, Ink.soft) } } }
    if (coverage.unseen.isNotEmpty()) Stack(10.dp) { Txt("常考但还没遇到", size = 13f, weight = 600); FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) { coverage.unseen.forEach { (word, exams) -> chip(word, "$exams", false) } } }
}
