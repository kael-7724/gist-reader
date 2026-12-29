package gist.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.LocalLifecycleOwner
import gist.core.ApiError
import gist.core.Ask
import gist.core.Reference
import gist.core.Sheet
import gist.core.Store
import gist.core.Tab
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

class App : Application() {
    val store by lazy { Store(this, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) { Reference { name -> assets.open("$name.txt").bufferedReader().use { it.readText() } } } }
    override fun onCreate() { super.onCreate(); Face.assets = assets }
}

class MainActivity : ComponentActivity() {
    private val store get() = (application as App).store
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.auto(0, 0), SystemBarStyle.auto(0, 0))
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) receive(intent)
        if (store.phase == Store.Phase.starting) store.scope.launch { store.start() }
        setContent { Root(store) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); receive(intent) }
    override fun onStop() { super.onStop(); store.savePlaces() }
    /** Something shared from another app: a link, or a file. */
    private fun receive(intent: Intent?) {
        val link = intent?.getStringExtra(Intent.EXTRA_TEXT)?.let { Regex("https?://\\S+").find(it)?.value }
        @Suppress("DEPRECATION") val file = if (intent?.action == Intent.ACTION_VIEW) intent.data else intent?.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        if (intent?.action != Intent.ACTION_SEND && intent?.action != Intent.ACTION_VIEW || link == null && file == null) return
        store.incoming = Store.Incoming(link, file); store.sheet = Sheet.add
    }
}

/** The new theme spreads out from the finger, like on the site. */
object Reveal {
    var old by mutableStateOf<ImageBitmap?>(null)
    fun change(view: android.view.View, apply: () -> Unit) {
        val window = (view.context as? Activity)?.window; val size = window?.decorView
        if (window == null || size == null || size.width < 1) { apply(); return }
        runCatching {
            val picture = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(window, picture, { result -> if (result == PixelCopy.SUCCESS) old = picture.asImageBitmap(); apply() }, Handler(Looper.getMainLooper()))
        }.onFailure { apply() }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Root(store: Store) {
    val system = isSystemInDarkTheme(); val dark = when (store.settings.look) { 1 -> false; 2 -> true; else -> system }
    if (Ink.dark != dark) Ink.dark = dark
    val view = LocalView.current; Haptic.view = view
    SideEffect { (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view).run { isAppearanceLightStatusBars = !dark; isAppearanceLightNavigationBars = !dark } } }
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(primary = Ink.text, onPrimary = Ink.paper, surface = Ink.raised, onSurface = Ink.text, surfaceContainer = Ink.raised, surfaceContainerHigh = Ink.raised, onSurfaceVariant = Ink.text, background = Ink.paper, outline = Ink.line)
    val density = LocalDensity.current
    // Very large system text would break the page; the reader has its own size setting.
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceIn(0.85f, 1.25f))) {
        MaterialTheme(scheme) {
            BoxWithConstraints(Modifier.fillMaxSize().background(Ink.paper).semantics { testTagsAsResourceId = true }.pointerInput(Unit) { awaitPointerEventScope { while (true) { val e = awaitPointerEvent(PointerEventPass.Initial); e.changes.firstOrNull()?.let { Touch.point = it.position }; Touch.seen() } } }) {
                val bars = WindowInsets.statusBars.union(WindowInsets.displayCutout).asPaddingValues(); val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val wide = maxWidth >= 600.dp
                val room = Room(wide, maxWidth >= 1000.dp, bars.calculateTopPadding(), if (wide) nav + 8.dp else nav + 82.dp)
                CompositionLocalProvider(LocalRoom provides room) {
                    Crossfade(store.phase, animationSpec = tween(320), label = "phase") { phase ->
                        when (phase) {
                            Store.Phase.starting -> Box(Modifier.fillMaxSize(), Alignment.Center) { Glyph(Icons.mark, 64.dp) }
                            Store.Phase.signedOut -> Login(store)
                            Store.Phase.ready -> Main(store)
                        }
                    }
                    WatchKeyboard()
                    Toasts(store)
                }
                Curtain()
            }
        }
    }
}

@Composable
private fun Curtain() {
    val old = Reveal.old ?: return; val grow = remember(old) { Animatable(0f) }; val from = remember(old) { Touch.point }
    LaunchedEffect(old) { delay(30); grow.animateTo(1f, tween(620, easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f))); Reveal.old = null }
    Canvas(Modifier.fillMaxSize()) {
        val far = hypot(max(from.x, size.width - from.x), max(from.y, size.height - from.y)) * grow.value
        clipPath(Path().apply { addOval(Rect(from, far.coerceAtLeast(1f))) }, ClipOp.Difference) { drawImage(old) }
    }
}

@Composable
private fun Main(store: Store) {
    val room = LocalRoom.current; val model = remember { ReaderModel(store) }; val pages = rememberSaveableStateHolder(); var table by remember { mutableStateOf<CardSession?>(null) }
    val active = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    ReadingClock(store, active)
    LaunchedEffect(active) { if (active && store.loaded) { store.flush(); if (System.currentTimeMillis() - lastSeen > 600_000) store.refresh() }; lastSeen = System.currentTimeMillis() }
    LaunchedEffect(store.tab) { store.word = null; if (store.tab != Tab.read) model.close() }
    BackHandler(store.tab != Tab.read) { store.tab = Tab.read }
    BackHandler(model.look != null) { model.close() }
    Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.Horizontal))) {
        if (room.wide) Rail(store)
        Box(Modifier.weight(1f).fillMaxHeight()) {
            Crossfade(store.tab, animationSpec = tween(170), label = "tab") { tab ->
                pages.SaveableStateProvider(tab) {
                    when (tab) {
                        Tab.read -> ReaderScreen(store, model)
                        Tab.words -> WordBook(store, false) { table = it }
                        Tab.phrases -> WordBook(store, true) { table = it }
                        Tab.sentences -> SentenceBook(store)
                        Tab.stats -> StatsScreen(store)
                    }
                }
            }
            if (!room.wide) { val paper = Ink.paper; Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(room.bottom - 30.dp).background(Brush.verticalGradient(0f to paper.copy(alpha = 0f), 0.75f to paper.copy(alpha = 0.94f), 1f to paper))) }
            if (!room.wide) BottomBar(store, Modifier.align(Alignment.BottomCenter))
        }
    }
    table?.let { session -> androidx.compose.runtime.key(session) { CardTableScreen(store, session) { table = null } } }
    WordSheet(store)
    Sheets(store)
    Question(store)
}
private var lastSeen = System.currentTimeMillis()

private val Tab.icon get() = when (this) { Tab.read -> Icons.book; Tab.words -> Icons.bookmark; Tab.phrases -> Icons.stack; Tab.sentences -> Icons.quote; Tab.stats -> Icons.chart }

@Composable
private fun BottomBar(store: Store, modifier: Modifier) {
    val room = LocalRoom.current
    BoxWithConstraints(modifier.padding(start = 16.dp, end = 16.dp, bottom = room.bottom - 74.dp).widthIn(max = 460.dp).fillMaxWidth().height(62.dp).floating(CircleShape).padding(5.dp)) {
        val cell = maxWidth / Tab.entries.size; val x by animateDpAsState(cell * store.tab.ordinal, spring(0.78f, Spring.StiffnessMediumLow), label = "tab")
        Box(Modifier.offset { IntOffset(x.roundToPx(), 0) }.width(cell).fillMaxHeight().background(Ink.track, CircleShape))
        Row(Modifier.fillMaxSize()) { Tab.entries.forEach { tab -> TabButton(store, tab, Modifier.weight(1f).fillMaxHeight()) } }
    }
}
@Composable
private fun TabButton(store: Store, tab: Tab, modifier: Modifier) {
    val on = store.tab == tab; val color = if (on) Ink.text else Ink.soft
    Column(modifier.press(scale = 0.9f) { if (!on) Haptic.tap(); store.tab = tab }.semantics { contentDescription = tab.title; selected = on }, Arrangement.spacedBy(3.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Glyph(tab.icon, 21.dp, color); Txt(tab.title, size = 10.5f, weight = if (on) 600 else 500, color = color) }
}
/** The tablet's navigation, always at hand on the left. */
@Composable
private fun Rail(store: Store) {
    val room = LocalRoom.current; val gap = 64.dp
    BoxWithConstraints(Modifier.width(86.dp).fillMaxHeight().padding(top = room.top + 14.dp, bottom = room.bottom + 6.dp)) {
        val low = maxHeight < 480.dp; val cell = if (low) 50.dp else gap
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!low) { Glyph(Icons.mark, 30.dp); Spacer(Modifier.height(26.dp)) }
            Box(Modifier.width(66.dp)) {
                val y by animateDpAsState(cell * store.tab.ordinal, spring(0.78f, Spring.StiffnessMediumLow), label = "tab")
                Box(Modifier.offset { IntOffset(0, y.roundToPx()) }.fillMaxWidth().height(cell - 6.dp).background(Ink.track, RoundedCornerShape(18.dp)))
                Column { Tab.entries.forEach { TabButton(store, it, Modifier.fillMaxWidth().height(cell - 6.dp)); Spacer(Modifier.height(6.dp)) } }
            }
            Spacer(Modifier.weight(1f))
            if (!low) { IconButton(Icons.library, "文章库") { store.sheet = Sheet.library }; IconButton(Icons.settings, "设置") { store.sheet = Sheet.settings } }
        }
    }
}

/** Makes room for the keyboard. Some tablets now and then report one as tall as the window; it never gets more than 60% of it. */
fun Modifier.keyboard() = layout { box, limits -> val keys = keyboardHeight.coerceAtMost((limits.maxHeight * 0.6f).toInt()); val it = box.measure(limits.copy(minHeight = (limits.minHeight - keys).coerceAtLeast(0), maxHeight = limits.maxHeight - keys)); layout(it.width, it.height + keys) { it.place(0, 0) } }
private var keyboardHeight by mutableIntStateOf(0)
@Composable private fun WatchKeyboard() { val ime = WindowInsets.ime; val density = LocalDensity.current; LaunchedEffect(ime, density) { snapshotFlow { ime.getBottom(density) }.collect { keyboardHeight = it } } }

/** Floating buttons over the page. The title fades in once the big one has scrolled away. */
@Composable
fun BoxScope.TopBar(leading: @Composable () -> Unit = {}, title: String = "", trailing: @Composable () -> Unit = {}) {
    val room = LocalRoom.current
    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = room.top + 8.dp, start = 16.dp, end = 16.dp).height(48.dp)) {
        var last by remember { mutableStateOf(title) }; if (title.isNotEmpty()) last = title
        AnimatedVisibility(title.isNotEmpty(), Modifier.align(Alignment.Center).padding(horizontal = 150.dp), enter = fadeIn() + slideInVertically { it / 3 }, exit = fadeOut() + slideOutVertically { it / 3 }) { Txt(last, size = 17f, font = Face.headline(17f), lines = 1, align = TextAlign.Center) }
        Box(Modifier.align(Alignment.CenterStart)) { leading() }; Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
    }
}

// Sheets: from the bottom on phones, from the left for the library on tablets, in the middle for the rest.

@Composable
private fun Sheets(store: Store) {
    var last by remember { mutableStateOf(Sheet.library) }; store.sheet?.let { last = it }
    val place = if (!LocalRoom.current.wide) Place.bottom else if (last == Sheet.library) Place.side else Place.middle
    Panel(store.sheet != null, place, { store.sheet = null }, full = last != Sheet.style, width = if (last == Sheet.picks) 760.dp else 600.dp) {
        Crossfade(last, animationSpec = tween(180), label = "sheet") { when (it) { Sheet.library -> LibrarySheet(store); Sheet.add -> AddArticle(store); Sheet.picks -> PicksSheet(store); Sheet.settings -> SettingsSheet(store); Sheet.style -> StyleSheet(store) } }
    }
}
enum class Place { bottom, side, middle }
@Composable
fun Panel(open: Boolean, place: Place, onClose: () -> Unit, full: Boolean = true, width: Dp = 600.dp, content: @Composable () -> Unit) {
    val room = LocalRoom.current; val keyboard = LocalSoftwareKeyboardController.current; var drag by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) { if (!open) keyboard?.hide() else drag = 0f }
    BackHandler(open, onClose)
    AnimatedVisibility(open, enter = fadeIn(tween(220)), exit = fadeOut(tween(220))) { Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = if (Ink.dark) 0.55f else 0.24f)).pointerInput(Unit) { detectTapGestures { onClose() } }) }
    val move = spring<IntOffset>(0.86f, 420f)
    Box(Modifier.fillMaxSize().keyboard(), if (place == Place.bottom) Alignment.BottomCenter else if (place == Place.side) Alignment.CenterStart else Alignment.Center) {
        AnimatedVisibility(open, enter = when (place) { Place.bottom -> slideInVertically(move) { it }; Place.side -> slideInHorizontally(move) { -it }; Place.middle -> fadeIn(tween(200)) + scaleIn(spring(0.8f, 500f), 0.93f) },
            exit = when (place) { Place.bottom -> slideOutVertically(tween(240)) { it }; Place.side -> slideOutHorizontally(tween(240)) { -it }; Place.middle -> fadeOut(tween(160)) + scaleOut(tween(160), 0.96f) }) {
            val shape = when (place) { Place.bottom -> RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp); Place.side -> RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp); Place.middle -> RoundedCornerShape(28.dp) }
            BoxWithConstraints {
                val limit = maxHeight - when (place) { Place.bottom -> room.top + 12.dp; Place.side -> 0.dp; Place.middle -> 48.dp }
                val size = when (place) { Place.bottom -> Modifier.fillMaxWidth().then(if (full) Modifier.height(limit) else Modifier.heightIn(max = limit)); Place.side -> Modifier.width(400.dp).height(limit); Place.middle -> Modifier.width(width).then(if (full) Modifier.height(minOf(limit, 780.dp)) else Modifier.heightIn(max = limit)) }
                Box(size.offset { IntOffset(0, drag.roundToInt()) }.clip(shape).background(Ink.paper).then(if (Ink.dark) Modifier.border(0.7.dp, Ink.line, shape) else Modifier).pointerInput(Unit) { detectTapGestures { keyboard?.hide() } }) {
                    CompositionLocalProvider(LocalRoom provides Room(room.wide, room.panel, if (place == Place.side) room.top + 4.dp else if (place == Place.bottom) 14.dp else 8.dp, if (place == Place.bottom) room.bottom - 66.dp else 16.dp)) { content() }
                    if (place == Place.bottom) Box(Modifier.align(Alignment.TopCenter).fillMaxWidth(0.4f).height(30.dp).pointerInput(Unit) { detectVerticalDragGestures(onDragEnd = { if (drag > 90.dp.toPx()) onClose() else drag = 0f }, onDragCancel = { drag = 0f }) { change, y -> change.consume(); drag = max(0f, drag + y) } }.semantics { contentDescription = "向下拖关闭" }) { Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(36.dp, 4.dp).background(Ink.text.copy(alpha = 0.18f), CircleShape)) }
                }
            }
        }
    }
}
/** A sheet's own bar: title in the middle, buttons either side, and a page under it. */
@Composable
fun SheetPage(title: String, leading: @Composable () -> Unit = {}, trailing: @Composable () -> Unit = {}, content: @Composable BoxScope.() -> Unit) = Box(Modifier.fillMaxSize()) {
    val room = LocalRoom.current; content(); TopFade(room.top + 72.dp)
    Box(Modifier.fillMaxWidth().padding(top = room.top + 6.dp, start = 14.dp, end = 14.dp).height(48.dp)) { Txt(title, Modifier.align(Alignment.Center), 18f, font = Face.headline(18f), lines = 1); Box(Modifier.align(Alignment.CenterStart)) { leading() }; Box(Modifier.align(Alignment.CenterEnd)) { trailing() } }
}

@Composable
private fun Question(store: Store) {
    val ask = store.ask; var last by remember { mutableStateOf<Ask?>(null) }; if (ask != null) last = ask
    BackHandler(ask != null) { store.ask = null }
    AnimatedVisibility(ask != null, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) { Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = if (Ink.dark) 0.6f else 0.3f)).pointerInput(Unit) { detectTapGestures { store.ask = null } }) }
    Box(Modifier.fillMaxSize().keyboard(), Alignment.Center) {
        AnimatedVisibility(ask != null, enter = fadeIn(tween(140)) + scaleIn(spring(0.72f, 600f), 0.9f), exit = fadeOut(tween(130)) + scaleOut(tween(130), 0.95f)) {
            val now = last ?: return@AnimatedVisibility; var text by remember(now) { mutableStateOf(now.field.orEmpty()) }; val focus = remember { FocusRequester() }
            Column(Modifier.padding(28.dp).widthIn(max = 380.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Ink.raised).border(0.7.dp, Ink.line, RoundedCornerShape(26.dp)).pointerInput(Unit) { detectTapGestures { } }.padding(22.dp), Arrangement.spacedBy(10.dp)) {
                Txt(now.title, size = 19f, font = Face.headline(19f)); if (now.note.isNotEmpty()) Txt(now.note, size = 14f, color = Ink.soft, leading = 1.5f)
                val go = { store.ask = null; now.act(text) }
                if (now.field != null) { Field(text, { text = it }, now.hint, Modifier.fillMaxWidth().focusRequester(focus), KeyboardOptions(imeAction = ImeAction.Done), KeyboardActions(onDone = { go() })); LaunchedEffect(Unit) { delay(120); runCatching { focus.requestFocus() } } }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f).height(46.dp).press { store.ask = null }.border(1.dp, Ink.line, RoundedCornerShape(14.dp)), Alignment.Center) { Txt("取消", size = 15f, weight = 500) }
                    Box(Modifier.weight(1f).height(46.dp).press { go() }.background(if (now.danger) Ink.alarm else Ink.text, RoundedCornerShape(14.dp)), Alignment.Center) { Txt(now.button, size = 15f, weight = 600, color = if (now.danger && !Ink.dark) androidx.compose.ui.graphics.Color.White else Ink.paper) }
                }
            }
        }
    }
}

@Composable
private fun Toasts(store: Store) {
    val room = LocalRoom.current; val toast = store.toast; var last by remember { mutableStateOf(toast) }; if (toast != null) last = toast
    LaunchedEffect(toast) { if (toast != null) { delay(if (toast.undo == null) 2300 else 3400); if (store.toast === toast) store.toast = null } }
    Box(Modifier.fillMaxSize().padding(top = room.top + if (room.wide) 10.dp else 64.dp, start = 24.dp, end = 24.dp), Alignment.TopCenter) {
        AnimatedVisibility(toast != null, enter = slideInVertically(spring(0.7f, 500f)) { -it * 2 } + fadeIn(), exit = slideOutVertically(tween(200)) { -it } + fadeOut(tween(200))) {
            val now = last ?: return@AnimatedVisibility
            Row(Modifier.floating(RoundedCornerShape(24.dp)).padding(horizontal = 17.dp, vertical = 12.dp).testTag("toast"), Arrangement.spacedBy(9.dp), Alignment.CenterVertically) {
                when (now.icon) { "check" -> Glyph(Icons.check, 16.dp); "alert" -> Glyph(Icons.alert, 16.dp); "bookmark" -> Glyph(Icons.bookmark, 15.dp) }
                Txt(now.text, Modifier.weight(1f, fill = false), 14f, weight = 500, lines = 3)
                now.undo?.let { undo -> Txt("撤销", Modifier.press { undo(); store.toast = null }.padding(start = 6.dp), 14f, weight = 700) }
            }
        }
    }
}

@Composable
private fun Login(store: Store) {
    var name by remember { mutableStateOf("") }; var password by remember { mutableStateOf("") }; var error by remember { mutableStateOf("") }; var busy by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }; var again by remember { mutableStateOf("") }; var code by remember { mutableStateOf("") }
    val ready = name.isNotBlank() && password.isNotEmpty() && (!joining || again.isNotEmpty() && code.isNotBlank())
    val scope = rememberCoroutineScope(); val shake = remember { Animatable(0f) }; val shown = remember { Animatable(0f) }; val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { shown.animateTo(1f, spring(0.75f, 90f)) }
    val go = {
        if (joining && ready && password.length < 8) error = "密码至少 8 位"
        else if (joining && ready && password != again) error = "两次密码不一样"
        else if (ready && !busy) { busy = true; error = ""; keyboard?.hide()
            scope.launch { try { store.signIn(name.trim().lowercase(), password, if (joining) code.trim() else null); Haptic.done() } catch (e: ApiError) { error = e.message; Haptic.no(); launch { shake.snapTo(0f); shake.animateTo(1f, tween(400, easing = LinearEasing)) } }; busy = false } }
    }
    Box(Modifier.fillMaxSize().background(Ink.paper).keyboard().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
        BoxWithConstraints { Column(Modifier.widthIn(max = 372.dp).padding(horizontal = 28.dp).padding(top = LocalRoom.current.top + if (LocalRoom.current.wide) 120.dp else 88.dp, bottom = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Glyph(Icons.mark, 76.dp, modifier = Modifier.graphicsLayer { val s = 1.5f - 0.5f * shown.value; scaleX = s; scaleY = s; alpha = shown.value.coerceIn(0f, 1f) })
            Serif("Gist", 34f, 500, Modifier.padding(top = 14.dp, bottom = 40.dp))
            Column(Modifier.graphicsLayer { translationX = 9.dp.toPx() * sin(shake.value * Math.PI.toFloat() * 6); translationY = 18.dp.toPx() * (1 - shown.value); alpha = shown.value.coerceIn(0f, 1f) }, Arrangement.spacedBy(12.dp)) {
                Field(name, { name = it }, if (joining) "给自己起个账号名" else "账号", Modifier.fillMaxWidth().semantics { contentType = ContentType.Username }, KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Text, ImeAction.Next))
                Field(password, { password = it }, if (joining) "密码，至少 8 位" else "密码", Modifier.fillMaxWidth().semantics { contentType = ContentType.Password }, KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Password, if (joining) ImeAction.Next else ImeAction.Go), KeyboardActions(onGo = { go() }), PasswordVisualTransformation())
                if (joining) {
                    Field(again, { again = it }, "再输一遍密码", Modifier.fillMaxWidth(), KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Password, ImeAction.Next), KeyboardActions.Default, PasswordVisualTransformation())
                    Field(code, { code = it }, "邀请码", Modifier.fillMaxWidth(), KeyboardOptions(KeyboardCapitalization.None, false, KeyboardType.Text, ImeAction.Go), KeyboardActions(onGo = { go() }))
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 20.dp), Alignment.Center) { Txt(error, size = 13f, color = Ink.alarm) }
                SolidButton(if (joining) "注册" else "登录", Modifier.fillMaxWidth(), ready, busy) { go() }
            }
            Txt(if (joining) "已有账号？去登录" else "没有账号？用邀请码注册", Modifier.padding(top = 10.dp).press { joining = !joining; error = "" }.padding(12.dp), 15f, Ink.soft)
            Txt("手迹、Gist、词典是同一个账号", Modifier.padding(top = 10.dp), 12f, Ink.soft)
        } }
    }
}
