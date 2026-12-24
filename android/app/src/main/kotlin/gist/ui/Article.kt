package gist.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import gist.core.ArticleText
import gist.core.Reference
import gist.core.meets
import kotlin.math.max
import kotlin.math.min

data class Looks(val size: Float, val leading: Float, val spacing: Float, val face: Int)
/** What is already filed, and whether exam words get their dots. */
class Marks(val saved: Set<String>, val phrases: List<String>, val sentences: List<String>, val exam: Boolean)
class LineBox(val rect: Rect, val baseline: Float)

/** One paragraph, laid out. An opening paragraph is two pieces: two short lines beside a large capital, then the rest. */
class Setting(val text: String, measurer: TextMeasurer, looks: Looks, width: Int, opening: Boolean, heading: Boolean, density: Density) {
    private class Piece(val start: Int, val layout: TextLayoutResult, val at: Offset) { val end get() = start + layout.layoutInput.text.length }
    private val pieces = ArrayList<Piece>()
    private var capital: TextLayoutResult? = null
    private var capitalAt = Offset.Zero
    val unit: Float
    val height: Float

    init {
        val scale = if (heading) 0.92f else 1f
        val style = with(density) { TextStyle(color = Color.Black, fontSize = (looks.size * scale).dp.toSp(), lineHeight = (looks.size * scale * looks.leading).dp.toSp(), letterSpacing = looks.spacing.dp.toSp(), fontFamily = Face.reading(looks.face, looks.size, if (heading) 700 else 400), fontWeight = if (heading && looks.face != 0) FontWeight.Bold else null, platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false), lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center, androidx.compose.ui.text.style.LineHeightStyle.Trim.None)) }
        unit = with(density) { looks.size.dp.toPx() }
        fun measure(part: String, room: Int, with: TextStyle = style) = measurer.measure(part, with, constraints = Constraints(maxWidth = max(1, room)), skipCache = true)
        if (opening && !heading && text.length > 1 && text[0].isLetter()) {
            val step = unit * looks.leading; val size = (step + unit * CAP) / CAP
            val big = measure(text.take(1), width, style.copy(fontSize = with(density) { size.toSp() }, lineHeight = with(density) { (size * 1.2f).toSp() }, letterSpacing = 0.sp, fontFamily = Face.headline(72f), fontWeight = null))
            val side = big.size.width + unit * 0.2f
            var first = measure(text.drop(1), width - side.toInt()); val split = if (first.lineCount > 2) first.getLineEnd(1) else text.length - 1
            if (split < text.length - 1) first = measure(text.substring(1, 1 + split), width - side.toInt())
            pieces += Piece(1, first, Offset(side, 0f))
            val end = if (first.lineCount > 1) first.getLineBottom(1) else step * 2
            if (split < text.length - 1) pieces += Piece(1 + split, measure(text.substring(1 + split), width), Offset(0f, end))
            capital = big; capitalAt = Offset(-size * 0.03f, (if (first.lineCount > 1) first.getLineBaseline(1) else first.getLineBaseline(0) + step) - big.firstBaseline)
            height = max(end, pieces.last().let { it.at.y + it.layout.size.height })
        } else { pieces += Piece(0, measure(text, width), Offset.Zero); height = pieces[0].layout.size.height.toFloat() }
    }

    /** The tight box around the letters of a range, one per line. */
    fun lines(range: IntRange): List<LineBox> = buildList {
        capital?.takeIf { range.first == 0 }?.let { add(LineBox(Rect(capitalAt.x, capitalAt.y + it.firstBaseline - it.size.height * 0.6f, capitalAt.x + it.size.width, capitalAt.y + it.firstBaseline + unit * 0.1f), capitalAt.y + it.firstBaseline)) }
        for (piece in pieces) {
            val a = max(range.first, piece.start) - piece.start; val b = min(range.last + 1, piece.end) - piece.start
            if (a >= b) continue
            val layout = piece.layout
            for (line in layout.getLineForOffset(a)..layout.getLineForOffset(b - 1)) {
                val from = max(a, layout.getLineStart(line)); val to = min(b, layout.getLineEnd(line, true)); if (from >= to) continue
                val left = layout.getBoundingBox(from).left; val right = layout.getBoundingBox(to - 1).right; val base = layout.getLineBaseline(line)
                add(LineBox(Rect(piece.at.x + left, piece.at.y + base - unit * 0.86f, piece.at.x + right, piece.at.y + base + unit * 0.3f), piece.at.y + base))
            }
        }
    }
    fun offset(point: Offset): Int {
        capital?.let { if (point.x < pieces[0].at.x && point.y < pieces[0].layout.size.height) return 0 }
        val piece = pieces.lastOrNull { point.y >= it.at.y } ?: pieces[0]
        return (piece.start + piece.layout.getOffsetForPosition(point - piece.at)).coerceIn(0, text.length)
    }
    fun DrawScope.draw(color: Color) { pieces.forEach { drawText(it.layout, color, it.at) }; capital?.let { drawText(it, color, capitalAt) } }
    private companion object { const val CAP = 0.66f }
}

@Composable
fun Paragraph(index: Int, text: String, looks: Looks, width: Int, marks: Marks, ref: Reference, light: IntRange?, handles: Boolean, modifier: Modifier = Modifier, ready: (Setting) -> Unit = {}, onTap: (IntRange?) -> Unit, onSelect: (IntRange, Boolean) -> Unit) {
    val measurer = rememberTextMeasurer(0); val density = LocalDensity.current
    val heading = remember(text) { ArticleText.isSubheading(text) }; val words = remember(text) { ArticleText.words(text) }
    val setting = remember(text, looks, width, density) { Setting(text, measurer, looks, width, index == 0, heading, density) }
    class Drawn(val saved: List<LineBox>, val exam: List<LineBox>, val sentences: List<LineBox>)
    val drawn = remember(setting, marks) {
        val phrases = ArticleText.matches(marks.phrases, text, true)
        val saved = ArrayList<IntRange>(phrases); val exam = ArrayList<IntRange>()
        for (word in words) {
            val forms = ref.lemmas.candidates(text.substring(word))
            if (marks.exam && forms.any(ref.marks::contains)) exam += word
            if (forms.any(marks.saved::contains) && phrases.none { it.meets(word) }) saved += word
        }
        Drawn(saved.flatMap(setting::lines), exam.flatMap(setting::lines), ArticleText.matches(marks.sentences, text, false).flatMap(setting::lines))
    }
    ready(setting)
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(light, handles) { if (light != null && !handles) { sweep.snapTo(0f); sweep.animateTo(1f, tween(380, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))) } else sweep.snapTo(1f) }
    val lit = remember(setting, light) { light?.let(setting::lines) ?: emptyList() }
    val tap by rememberUpdatedState(onTap); val select by rememberUpdatedState(onSelect); val chosen by rememberUpdatedState(light.takeIf { handles })
    Canvas(modifier.fillMaxWidth().height(with(density) { setting.height.toDp() }).semantics { contentDescription = text }.pointerInput(setting) {
        val near = 26.dp.toPx()
        fun word(point: Offset, strict: Boolean): IntRange? {
            val at = setting.offset(point); val hit = words.firstOrNull { at in it.first..it.last + 1 }
            if (strict) return hit?.takeIf { range -> setting.lines(range).any { it.rect.inflate(9.dp.toPx()).contains(point) } }
            return hit ?: words.minByOrNull { max(it.first - at, at - it.last) }
        }
        suspend fun AwaitPointerEventScope.drag(id: PointerId, anchor: IntRange, start: IntRange) {
            var range = start
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: break
                change.consume(); if (!change.pressed) break
                val over = word(change.position, false) ?: continue; val next = min(anchor.first, over.first)..max(anchor.last, over.last)
                if (next != range) { range = next; Haptic.tick(); select(range, false) }
            }
            select(range, true)
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false); val point = down.position
            chosen?.let { range ->
                val boxes = setting.lines(range); val a = boxes.first().rect.topLeft; val b = boxes.last().rect.bottomRight
                val front = (point - a).getDistance() < near; val back = (point - b).getDistance() < near
                if (front || back) {
                    down.consume(); val ends = words.filter { it.meets(range) }.ifEmpty { listOf(range) }
                    drag(down.id, if (back && (!front || (point - b).getDistance() < (point - a).getDistance())) ends.first() else ends.last(), range); return@awaitEachGesture
                }
            }
            if (down.type == PointerType.Stylus || down.type == PointerType.Mouse) { // A pen or a mouse selects at once; fingers scroll, so they hold first.
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) { if (!change.isConsumed) { change.consume(); tap(word(point, true)) }; break }
                    if ((change.position - point).getDistance() > viewConfiguration.touchSlop * 0.6f) { change.consume(); word(point, false)?.let { select(it, false); drag(down.id, it, it) }; break }
                }
                return@awaitEachGesture
            }
            val up = try { withTimeout(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() } } catch (_: PointerEventTimeoutCancellationException) {
                word(point, false)?.let { Haptic.hold(); select(it, false); drag(down.id, it, it) }; return@awaitEachGesture
            }
            // Taken here, or the page behind would see the same tap as one on empty space and close the card.
            if (up != null) { up.consume(); tap(word(point, true)) }
        }
    }) {
        val ink = Ink.text; val unit = setting.unit
        for (box in drawn.saved) drawRoundRect(ink.copy(alpha = 0.11f), Offset(box.rect.left - unit * 0.08f, box.rect.top), androidx.compose.ui.geometry.Size(box.rect.width + unit * 0.16f, box.rect.height), CornerRadius(unit * 0.2f))
        lit.forEachIndexed { i, box ->
            val t = (sweep.value * (1 + 0.25f * (lit.size - 1)) - 0.25f * i).coerceIn(0f, 1f)
            if (t > 0) drawRoundRect(ink.copy(alpha = 0.2f), Offset(box.rect.left - unit * 0.1f, box.rect.top - 1.dp.toPx()), androidx.compose.ui.geometry.Size((box.rect.width + unit * 0.2f) * t, box.rect.height + 2.dp.toPx()), CornerRadius(unit * 0.22f))
        }
        with(setting) { draw(ink) }
        val stroke = 1.5.dp.toPx()
        for (box in drawn.sentences) (box.baseline + unit * 0.24f).let { drawLine(ink.copy(alpha = 0.35f), Offset(box.rect.left, it), Offset(box.rect.right, it), stroke) }
        val dots = PathEffect.dashPathEffect(floatArrayOf(0.01f, 3.6.dp.toPx()))
        for (box in drawn.exam) (box.baseline + unit * 0.24f).let { drawLine(ink.copy(alpha = 0.5f), Offset(box.rect.left + stroke / 2, it), Offset(box.rect.right - stroke / 2, it), stroke, StrokeCap.Round, dots) }
        if (handles && lit.isNotEmpty()) {
            val a = lit.first().rect; val b = lit.last().rect; val r = 6.5.dp.toPx(); val w = 2.dp.toPx()
            drawLine(ink, a.topLeft, a.bottomLeft, w); drawCircle(ink, r, a.topLeft)
            drawLine(ink, b.topRight, b.bottomRight, w); drawCircle(ink, r, b.bottomRight)
        }
    }
}
