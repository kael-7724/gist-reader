package gist.ui

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import gist.core.Grade
import gist.core.Memory
import gist.core.Store
import gist.core.Word
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class CardSession(val pool: List<Word>, val wall: List<Word>, val frames: Map<Int, Rect>, val phrases: Boolean)

private const val W = 280f
private const val H = 180f
private const val R = 22f
private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun rand(a: Float, b: Float) = a + Random.nextFloat() * (b - a)
private fun coin() = if (Random.nextBoolean()) 1f else -1f

/** Where a card is and what shape it has, all in dp. */
private data class Pose(val x: Float, val y: Float, val r: Float, val s: Float, val h: Float, val radius: Float, val alpha: Float = 1f) {
    fun mixed(b: Pose, t: Float) = Pose(mix(x, b.x, t), mix(y, b.y, t), mix(r, b.r, t), mix(s, b.s, t), mix(h, b.h, t), mix(radius, b.radius, t), mix(alpha, b.alpha, t))
    fun grown(k: Float) = copy(s = s * k, h = h * k, radius = radius * k)
    companion object { fun table(x: Float, y: Float, r: Float, s: Float, alpha: Float = 1f) = Pose(x, y, r, s, H * s, R * s, alpha); fun wall(f: Rect) = Pose(f.center.x, f.center.y, 0f, f.width / W, f.height, 15f) }
}
private enum class Side { wall, back, front }
private class Token(val word: Word) {
    var pose by mutableStateOf(Pose.table(0f, 0f, 0f, 0.4f)); var home = pose
    var side by mutableStateOf(Side.back); var angle by mutableFloatStateOf(0f); var reveal by mutableFloatStateOf(0f); var level by mutableFloatStateOf(1f); var frame by mutableStateOf<Rect?>(null); var gone by mutableStateOf(false); var label by mutableStateOf("牌")
    var vx = 0f; var vy = 0f; var spin = 0f; var frozen = false
    fun show(side: Side, angle: Float) { this.side = side; this.angle = angle }
    fun touches(p: Offset): Boolean { val a = -pose.r * PI.toFloat() / 180; val dx = p.x - pose.x; val dy = p.y - pose.y; return abs(dx * cos(a) - dy * sin(a)) <= W * pose.s / 2 + 4 && abs(dx * sin(a) + dy * cos(a)) <= pose.h / 2 + 4 }
}

private val linear = { t: Float -> t }
private val easeOut = { t: Float -> 1 - (1 - t).pow(3) }
private val easeIn = { t: Float -> t * t }
private val both = { t: Float -> if (t < 0.5f) 4 * t * t * t else 1 - (-2 * t + 2).pow(3) / 2 }
private val glide = { t: Float -> 1 - (1 - t).pow(4) }

/** The flashcard table: the word wall turns over, wind scatters the cards, and fingers do the rest. Same rules and numbers as the iPhone app. */
private class Table(val session: CardSession, val width: Float, val height: Float, val top: Float, val bottom: Float, scale: Float, val still: Boolean, val onReview: (Int, Grade) -> Unit, val onClosed: () -> Unit) {
    enum class Phase { flying, playing, closing }
    var phase by mutableStateOf(Phase.flying)
    var tokens by mutableStateOf<List<Token>>(emptyList()); var extras by mutableStateOf<List<Token>>(emptyList())
    var passed by mutableIntStateOf(0); var total by mutableIntStateOf(0); var finished by mutableStateOf(false); var hint by mutableStateOf<String?>("点牌翻开")
    var veil by mutableFloatStateOf(0f); var wind by mutableStateOf<Wind?>(null); var now by mutableFloatStateOf(0f)
    data class Wind(val at: Offset, val since: Float)
    private var puff = 0f; private var gust = 0f
    private val frames = session.frames.mapValues { (_, f) -> Rect(f.left / scale, f.top / scale, f.right / scale, f.bottom / scale) }
    private val reviewed = HashSet<Int>(); private var lifted: Token? = null; private var chinese = false; private var busy = false; private var level = 100f

    private class Job(val from: Float, val length: Float, val ease: (Float) -> Float, val step: (Float) -> Unit, val done: () -> Unit)
    private val jobs = ArrayList<Job>()
    private fun tween(length: Float, delay: Float = 0f, ease: (Float) -> Float = easeOut, done: () -> Unit = {}, step: (Float) -> Unit) { jobs += Job(now + if (still) 0f else delay, if (still) 0.001f else length, ease, step, done) }
    private fun after(delay: Float, done: () -> Unit) = tween(delay, ease = linear, done = done) {}
    fun tick(dt: Float) {
        now += dt
        for (job in jobs.toList()) { if (now < job.from || job !in jobs) continue; val t = min(1f, (now - job.from) / job.length); job.step(job.ease(t)); if (t >= 1) { jobs -= job; job.done() } }
        if (phase == Phase.playing) breeze(dt)
    }

    // 1. The wall turns over in a diagonal wave.

    private fun visible(id: Int) = frames[id]?.takeIf { it.bottom > 50 && it.top < height - 40 && it.width > 30 }
    private fun seat() { val deck = Memory.deck(session.pool, { it.id in reviewed }, { it.recall }); tokens = deck.mapIndexed { i, w -> Token(w).apply { level = i + 1f } }; total = deck.size; passed = 0; finished = false }
    fun open() {
        seat(); val chosen = tokens.mapTo(HashSet()) { it.word.id }
        extras = session.wall.filter { it.id !in chosen }.mapNotNull { word -> visible(word.id)?.let { f -> Token(word).apply { frame = f; pose = Pose.wall(f); side = Side.wall; level = 0f } } }
        for (token in extras) tween(0.32f) { token.pose = token.pose.copy(alpha = 1 - it) }
        var latest = 0f
        for (token in tokens) {
            val f = visible(token.word.id); if (f == null) { token.pose = Pose.table(rand(0f, width), -240f, 0f, 0.35f, 0f); continue }
            token.frame = f; token.pose = Pose.wall(f); token.show(Side.wall, 0f)
            val wave = f.center.x / width * 0.17f + f.center.y / height * 0.34f; latest = max(latest, wave + 0.53f)
            tween(0.21f, wave, easeIn, { Haptic.tick(); tween(0.32f) { token.show(Side.back, -90 + it * 90) } }) { token.show(Side.wall, it * 90) }
        }
        after(latest + 0.12f) { scatter() }
    }
    private fun spots(count: Int): List<Pose> {
        val s = if (width < 640) 0.315f else if (width < 1000) 0.42f else 0.48f; val w = W * s; val h = H * s; val aw = max(w, width - 24 - w); val ah = max(h, height - top - bottom - 40 - h)
        val columns = max(1, ceil(sqrt(count * aw / ah)).toInt()); val rows = max(1, ceil(count.toFloat() / columns).toInt()); val cw = aw / columns; val ch = ah / rows
        return (0 until columns * rows).shuffled().take(count).map { Pose.table(12 + w / 2 + (it % columns + 0.5f + rand(-0.4f, 0.4f)) * cw, top + h / 2 + (it / columns + 0.5f + rand(-0.4f, 0.4f)) * ch, rand(-24f, 24f), s) }
    }

    // 2. Two gusts carry the cards past each other and drop them all over the table.

    private fun scatter() {
        val places = spots(tokens.size); if (places.isEmpty()) { onClosed(); return }
        val s = places[0].s; val angle = rand(0.25f, PI.toFloat() - 0.25f); val ax = cos(angle); val ay = sin(angle); val cx = -ay; val cy = ax; val mx = width / 2; val my = (top + height) / 2; val span = hypot(width, height)
        val a = { x: Float, y: Float -> (x - mx) * ax + (y - my) * ay }; val c = { x: Float, y: Float -> (x - mx) * cx + (y - my) * cy }
        val reach = maxOf(abs(a(0f, top)), abs(a(width, top)), abs(a(0f, height)), abs(a(width, height))) + 40
        for (token in tokens) if (token.pose.alpha == 0f) { val side = coin() * (reach + rand(40f, 180f)); val off = rand(-0.35f, 0.35f) * span; token.pose = Pose.table(mx + ax * side + cx * off, my + ay * side + cy * off, rand(-20f, 20f), s) }
        // Band by band across the wind, cards from one side are matched with places on the other.
        val bands = max(1, sqrt(tokens.size / 2f).roundToInt()); val cards = tokens.sortedBy { c(it.pose.x, it.pose.y) }; val seats = places.sortedBy { c(it.x, it.y) }
        for (band in 0 until bands) { val range = band * cards.size / bands until (band + 1) * cards.size / bands; cards.slice(range).sortedBy { a(it.pose.x, it.pose.y) }.zip(seats.slice(range).sortedByDescending { a(it.x, it.y) }).forEach { (token, place) -> token.home = place } }
        Haptic.hold(); var last = 0f
        for (token in tokens) {
            token.level = Random.nextInt(1, max(2, tokens.size) + 1).toFloat()
            val from = token.pose; val kick = coin() * rand(0.04f, 0.11f) * span; val hit = max(0f, reach - abs(a(from.x, from.y))) / 1150 + rand(0f, 0.09f); val rate = rand(3.6f, 4.6f); val size = rand(3f, 8f); val speed = rand(2.2f, 3.4f); val start = rand(0f, 6.28f)
            val home = token.home.copy(r = (token.home.r * 0.5f + (if (kick < 0) -1 else 1) * rand(6f, 24f)).coerceIn(-40f, 40f)); token.home = home; last = max(last, hit + 1.75f)
            tween(1.75f, hit, linear, { token.pose = home }) { t ->
                val u = t * 1.75f; val f = 1 - (1 + rate * u) * exp(-rate * u); val swerve = kick * sin(PI.toFloat() * f); val flutter = size * sin(u * speed * 6.28f + start) * exp(-3.2f * u) * (1 - exp(-10 * u)); val k = min(1f, u / 0.35f); val up = 1 + 0.09f * sin(PI.toFloat() * min(1f, u / 0.8f))
                token.pose = from.mixed(home, k * k * (3 - 2 * k)).grown(up).copy(x = mix(from.x, home.x, f) + cx * (swerve + flutter), y = mix(from.y, home.y, f) + cy * (swerve + flutter), r = mix(from.r, home.r, f) + flutter * 0.3f)
            }
        }
        after(last + 0.05f) { play() }
    }
    private fun play() { phase = Phase.playing; busy = false; hint = "点牌翻开" }

    // 3. Turning, putting back, collecting.

    private val middle get() = Pose.table(width / 2, (height + top - bottom) / 2 - 10, 0f, minOf(if (width < 640) 1.24f else 1.7f, (width - 40) / W, (height - top - bottom - 90) / H))
    private val pile get() = Pose.table(width - 48, top - 34, -12f, 0.06f, 0f)
    private fun flip(token: Token, to: Side, delay: Float = 0f) { val from = token.side; tween(0.17f, delay, easeIn, { tween(0.3f) { token.show(to, -90 + it * 90) } }) { token.show(from, it * 90) } }
    private fun move(token: Token, to: Pose, length: Float, ease: (Float) -> Float = glide, done: () -> Unit = {}) { val from = token.pose; tween(length, 0f, ease, done) { token.pose = from.mixed(to, it) } }
    fun tap(token: Token) {
        if (phase != Phase.playing || busy || token.gone) return
        if (lifted == null) {
            busy = true; lifted = token; chinese = false; token.frozen = true; token.level = 9001f; token.reveal = 0f; Haptic.tap(); hint = "再点看中文"; token.label = token.word.text
            tween(0.35f) { veil = it }; move(token, middle, 0.56f); flip(token, Side.front, 0.06f); after(0.5f) { busy = false }
        } else if (lifted === token) { if (!chinese) { chinese = true; hint = "认识，再点一下　没想起来，点旁边"; Haptic.tick(); token.label = "${token.word.text}，${token.word.translation}"; tween(0.42f, 0f, glide) { token.reveal = it } } else pass(token) }
    }
    private fun pass(token: Token) {
        busy = true; lifted = null; reviewed += token.word.id; onReview(token.word.id, Grade.good); Haptic.done(); hint = null; tween(0.3f) { veil = 1 - it }
        move(token, middle.grown(1.05f), 0.14f) { move(token, pile, 0.42f, { it * it * it }) { token.gone = true; busy = false; passed++; if (tokens.all { it.gone }) finished = true } }
    }
    private fun putBack() {
        val token = lifted ?: return; if (busy) return
        busy = true; lifted = null; hint = null; if (chinese) { onReview(token.word.id, Grade.again); Haptic.no() } else Haptic.tap()
        tween(0.3f) { veil = 1 - it }; flip(token, Side.back); token.label = "牌"
        move(token, token.home, 0.54f) { busy = false; token.frozen = false; token.level = next() }
    }
    private fun next(): Float { level = min(8000f, level + 1); return level }
    fun again() {
        if (!finished) return; phase = Phase.flying; seat(); val places = spots(tokens.size); val from = pile
        tokens.forEachIndexed { i, token -> token.pose = from; token.home = places[i]; tween(0.56f, i * 0.016f) { token.pose = from.mixed(places[i], it) } }
        Haptic.hold(); after(0.62f + tokens.size * 0.016f) { play() }
    }
    /** The cards fly back into the wall and turn face up again. */
    fun collect() {
        if (phase != Phase.playing || busy) return
        phase = Phase.closing; finished = false; wind = null; held = null; jobs.clear(); val shade = veil; tween(0.25f) { veil = shade * (1 - it) }; lifted = null; Haptic.hold(); var last = 0f
        for (token in tokens) {
            val from = if (token.gone) pile else token.pose; val f = visible(token.word.id); token.gone = false; token.pose = from; if (token.side == Side.front) flip(token, Side.back); token.frame = f
            val to = f?.let(Pose::wall) ?: Pose.table(rand(0f, width), height + 180, rand(-20f, 20f), 0.3f, 0f); val delay = f?.let { (1 - it.center.y / height) * 0.3f } ?: 0f; val length = rand(0.54f, 0.66f); last = max(last, delay + length + 0.5f)
            tween(length, delay, both, { if (f != null) flip(token, Side.wall) }) { token.pose = from.mixed(to, it) }
        }
        for (token in extras) tween(0.45f, 0.25f) { token.pose = token.pose.copy(alpha = it) }
        after(last) { onClosed() }
    }

    // 4. Fingers: tap a card, drag a card, or hold the bare table to blow.

    private class Held(val token: Token, val start: Offset, val from: Pose, var moved: Boolean = false)
    private var held: Held? = null
    fun down(p: Offset) {
        if (phase != Phase.playing || busy || finished) return
        lifted?.let { if (it.touches(p)) tap(it) else putBack(); return }
        val token = tokens.filter { !it.gone && !it.frozen && it.touches(p) }.maxByOrNull { it.level }
        if (token != null) { held = Held(token, p, token.pose); token.vx = 0f; token.vy = 0f; token.spin = 0f } else { wind = Wind(p, now); puff = 13_000f; hint = null; Haptic.tick() }
    }
    fun drag(p: Offset) {
        wind?.let { wind = it.copy(at = p); return }; val grip = held ?: return; val dx = p.x - grip.start.x; val dy = p.y - grip.start.y
        if (!grip.moved) { if (hypot(dx, dy) < 7) return; grip.moved = true; grip.token.frozen = true; grip.token.level = next(); Haptic.tick() }
        grip.token.pose = grip.from.copy(x = grip.from.x + dx, y = grip.from.y + dy, r = grip.from.r * 0.5f).grown(1.09f)
    }
    fun up(finishedCleanly: Boolean) {
        wind = null; val grip = held ?: return; held = null
        if (!grip.moved) { if (finishedCleanly) tap(grip.token); return }
        val token = grip.token; val from = token.pose; val (x, y) = inside(from.x, from.y, grip.from.s); val rest = grip.from.copy(x = x, y = y, r = from.r + rand(-6f, 6f)); token.home = rest
        tween(0.34f, 0f, linear, { token.pose = rest; token.frozen = false }) { t -> token.pose = from.mixed(rest, 1 - (1 - t).pow(3) * cos(t * 4)) }
    }
    private fun inside(x: Float, y: Float, s: Float): Pair<Float, Float> { val half = W * s / 2; return max(half, min(width - half, x)) to max(top + 10, min(height - bottom - 34, y)) }
    val reach get() = if (width < 640) 175f else 260f
    /** Holding the bare table blows outward from the finger; cards slide, spin and settle by friction. */
    private fun breeze(dt: Float) {
        val wind = wind; if (wind != null && now - gust > 0.11f) { gust = now; Haptic.tick() }
        for (token in tokens) {
            if (token.gone || token.frozen || held?.token === token) continue
            if (wind != null) { val dx = token.pose.x - wind.at.x; val dy = token.pose.y - wind.at.y; val d = max(1f, hypot(dx, dy)); if (d < reach) { val force = (5000 + puff) * (1 - d / reach).pow(2); val swirl = (abs(token.word.id % 7) / 7f - 0.5f) * 0.9f; token.vx += (dx / d - dy / d * swirl) * force * dt; token.vy += (dy / d + dx / d * swirl) * force * dt } }
            if (hypot(token.vx, token.vy) <= 3 && abs(token.spin) <= 3) { token.vx = 0f; token.vy = 0f; token.spin = 0f; if (token.pose != token.home) token.pose = token.home; continue }
            val slow = exp(-3.4f * dt); token.vx *= slow; token.vy *= slow; token.spin += ((token.vx * 0.55f - token.vy * 0.35f) * 0.3f - token.spin * 3) * dt
            val want = token.home; val nx = want.x + token.vx * dt; val ny = want.y + token.vy * dt; val (x, y) = inside(nx, ny, want.s); if (x != nx) token.vx *= -0.45f; if (y != ny) token.vy *= -0.45f
            token.home = want.copy(x = x, y = y, r = want.r + token.spin * dt); token.pose = token.home.grown(1 + min(0.1f, hypot(token.vx, token.vy) / 8000))
        }
        puff = max(0f, puff - 90_000 * dt)
    }
}

@Composable
fun CardTableScreen(store: Store, session: CardSession, onClose: () -> Unit) {
    val room = LocalRoom.current; val density = LocalDensity.current.density; val context = LocalContext.current; var fading by remember { mutableStateOf(false) }
    val fade by animateFloatAsState(if (fading) 0f else 1f, tween(230), finishedListener = { if (fading) onClose() }, label = "fade")
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = fade }.background(Ink.paper)) {
        val table = remember { Table(session, maxWidth.value, maxHeight.value, room.top.value + 62, if (room.wide) room.bottom.value else room.bottom.value - 74, density, Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f, store::review) { fading = true } }
        LaunchedEffect(table) { table.open(); var last = withFrameNanos { it }; while (true) withFrameNanos { table.tick(((it - last) / 1e9f).coerceIn(0.001f, 0.05f)); last = it } }
        BackHandler { table.collect() }
        Canvas(Modifier.fillMaxSize().testTag("table").pointerInput(table) { awaitEachGesture {
            val down = awaitFirstDown(); table.down(down.position / density)
            while (true) { val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }; if (change == null) { table.up(false); break }; if (!change.pressed) { table.up(true); break }; table.drag(change.position / density) }
        } }) {
            table.wind?.let { wind -> for (i in 0..2) if (table.now - wind.since > i * 0.3f) { val p = ((table.now - wind.since) * 0.95f + i / 3f) % 1f; drawCircle(Ink.soft, (28 + p * (table.reach - 28)) * density, wind.at * density, (1 - p).pow(1.6f) * 0.6f, Stroke(1.dp.toPx())) } }
        }
        Box(Modifier.fillMaxSize()) {
            table.extras.forEach { key(it) { Card(it, density, table) } }; table.tokens.forEach { key(it) { Card(it, density, table) } }
            Box(Modifier.fillMaxSize().zIndex(9000f).graphicsLayer { alpha = table.veil }.background(Ink.paper.copy(alpha = 0.8f)))
        }
        AnimatedVisibility(table.phase == Table.Phase.playing, enter = fadeIn(tween(350)), exit = fadeOut(tween(200))) {
            Box(Modifier.fillMaxSize().padding(top = room.top + 8.dp, start = 18.dp, end = 18.dp, bottom = if (room.wide) room.bottom + 10.dp else room.bottom - 60.dp)) {
                Capsule { IconButton(Icons.close, "收起") { table.collect() } }
                Row(Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 6.dp).testTag("score").clearAndSetSemantics { contentDescription = "已过关 ${table.passed}，共 ${table.total}" }, Arrangement.spacedBy(5.dp), Alignment.Bottom) {
                    AnimatedContent(table.passed, transitionSpec = { (slideInVertically(spring(0.6f, 500f)) { it } + fadeIn()) togetherWith (slideOutVertically { -it } + fadeOut()) }, label = "score") { Serif("$it", 27f, 600) }; Serif("/ ${table.total}", 17f, 400, Modifier.padding(bottom = 3.dp), Ink.soft)
                }
                table.hint?.let { Txt(it, Modifier.align(Alignment.BottomCenter), 13f, Ink.soft) }
            }
        }
        AnimatedVisibility(table.finished, Modifier.align(Alignment.Center), enter = fadeIn() + scaleIn(spring(0.7f, 300f), 0.92f), exit = fadeOut(tween(150))) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(26.dp)) {
                Txt("全部过关", size = 42f, font = Face.headline(42f))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { SolidButton(if (session.pool.size > table.total) "下一组" else "再来一次", Modifier.width(132.dp)) { table.again() }; Box(Modifier.size(112.dp, 50.dp).press { table.collect() }.drawBehind { drawRoundRect(Ink.line, cornerRadius = CornerRadius(14.dp.toPx()), style = Stroke(1.dp.toPx())) }, Alignment.Center) { Txt("收起", size = 16f, weight = 600) } }
            }
        }
    }
}

@Composable
private fun Card(token: Token, density: Float, table: Table) {
    if (token.gone) return
    val shape = RoundedCornerShape(R.dp)
    // Height, corner and outline in the card's own scale. They stay the same while a card only moves, so moving it draws nothing anew.
    val form by remember(token) { derivedStateOf { val p = token.pose; Triple((p.h / p.s * 4).roundToInt() / 4f, (p.radius / p.s * 4).roundToInt() / 4f, (0.8f / p.s.coerceAtLeast(0.2f) * 5).roundToInt() / 5f) } }
    Box(Modifier.zIndex(token.level).size(W.dp, H.dp).graphicsLayer { val p = token.pose; translationX = (p.x - W / 2) * density; translationY = (p.y - H / 2) * density; rotationZ = p.r; scaleX = p.s; scaleY = p.s; alpha = p.alpha }
        .then(if (token.level > 0) Modifier.clearAndSetSemantics { contentDescription = token.label; onClick { table.tap(token); true } } else Modifier), Alignment.Center) {
        // A tile of the wall is not the shape of a card; the shadow only shows once it is.
        if (token.side != Side.wall) Box(Modifier.fillMaxSize().graphicsLayer { rotationY = token.angle; cameraDistance = 9f * density; alpha = (1 - abs(token.pose.h / token.pose.s - H) / 30).coerceIn(0f, 1f) }.dropShadow(shape, Shadow(18.dp, Color.Black.copy(alpha = 0.3f), offset = DpOffset(0.dp, 5.dp))))
        when (token.side) {
            Side.wall -> token.frame?.let { f -> Box(Modifier.requiredSize(f.width.dp, f.height.dp).graphicsLayer { val s = 1 / token.pose.s; scaleX = s; scaleY = s; rotationY = token.angle; cameraDistance = 9f * density }) { WordTile(token.word, false, false, Modifier.fillMaxSize()) } }
            else -> Box(Modifier.fillMaxSize().graphicsLayer { rotationY = token.angle; cameraDistance = 9f * density }.drawBehind {
                val (high, round, edge) = form; val h = high * density; val r = CornerRadius(round * density); val y = (size.height - h) / 2
                drawRoundRect(Ink.card, Offset(0f, y), Size(size.width, h), r); drawRoundRect(Ink.cardEdge, Offset(0f, y), Size(size.width, h), r, Stroke(edge * density))
            }, Alignment.Center) { if (token.side == Side.front) Front(token) }
        }
    }
}
@Composable
private fun Front(token: Token) {
    var a by remember { mutableIntStateOf(0) }; var b by remember { mutableIntStateOf(0) }; val gap = px(12.dp); val length = token.word.text.length; val size = if (length > 24) 24f else if (length > 13) 29f else 36f
    Txt(token.word.text, Modifier.fillMaxWidth().padding(horizontal = 22.dp).graphicsLayer { translationY = -(b + gap) / 2 * token.reveal }.onSizeChanged { a = it.height }, size, Ink.cardInk, font = Face.serif(size, 700), lines = 3, leading = 1.12f, align = TextAlign.Center)
    Txt(token.word.translation, Modifier.fillMaxWidth().padding(horizontal = 22.dp).graphicsLayer { alpha = token.reveal; translationY = a / 2f - (b + gap) / 2 * token.reveal + gap + b / 2f + (1 - token.reveal) * gap * 0.7f }.onSizeChanged { b = it.height }, 18f, Ink.cardSoft, font = Face.song, lines = 2, leading = 1.35f, align = TextAlign.Center)
}
