package gist.ui

import android.content.res.AssetManager
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** The site's own colours. Everything that reads one follows the theme by itself. */
object Ink {
    var dark by mutableStateOf(false)
    private fun pair(light: Long, night: Long) = Color(0xFF000000 or if (dark) night else light)
    val paper get() = pair(0xF8F6F1, 0x121212)
    val text get() = pair(0x1F1F1D, 0xE8E6E1)
    val soft get() = pair(0x6A6761, 0xA3A19C)
    val tile get() = pair(0xEEEBE4, 0x1B1B1A)
    val raised get() = pair(0xFDFCF9, 0x1E1E1D)
    val line get() = pair(0xDEDAD1, 0x2E2E2C)
    val hair get() = pair(0xEBE8E1, 0x1E1E1D)
    val track get() = pair(0xE6E3DC, 0x262625)
    val bar get() = pair(0x3B3A37, 0xCFCDC8)
    val alarm get() = pair(0xC4262E, 0xFF9298)
    val card get() = pair(0x1F1F1D, 0xF1EFEA)
    val cardEdge get() = pair(0x4A4945, 0xCFCCC4)
    val cardInk get() = pair(0xF1EFEA, 0x121212)
    val cardSoft get() = pair(0xC9C6BF, 0x4A4945)
    val shade get() = if (dark) Color(0x99000000) else Color(0x2E3C321E)
}

/** Newsreader for English with its optical size set, Noto Serif SC behind it for Chinese. */
object Face {
    lateinit var assets: AssetManager
    private val cache = HashMap<String, FontFamily>()
    private val steps = intArrayOf(13, 15, 17, 19, 21, 25, 30, 36, 46, 72)
    private fun make(file: String, axes: String?): FontFamily = cache.getOrPut("$file $axes") {
        FontFamily(if (Build.VERSION.SDK_INT >= 29) {
            val family = { name: String, settings: String? -> android.graphics.fonts.FontFamily.Builder(Font.Builder(assets, name).apply { settings?.let(::setFontVariationSettings) }.build()).build() }
            Typeface.CustomFallbackBuilder(family(file, axes)).apply { if (file != CHINESE) addCustomFallback(family(CHINESE, null)) }.setSystemFallback("serif").build()
        } else Typeface.Builder(assets, file).apply { axes?.let(::setFontVariationSettings) }.build())
    }
    private const val CHINESE = "NotoSerifSC.ttf"
    private fun axes(size: Float, weight: Int) = "'wght' $weight, 'opsz' ${steps.minBy { abs(it - size) }}"
    fun serif(size: Float, weight: Int = 400) = make("Newsreader.ttf", axes(size, weight))
    /** The same letters in a line box tall enough for Chinese, for titles. */
    fun headline(size: Float) = make("GistHeadline.ttf", axes(size, 500))
    val song get() = make(CHINESE, null)

    val names = listOf("Newsreader", "思源宋体", "系统衬线", "无衬线")
    fun reading(index: Int, size: Float, weight: Int = 400): FontFamily = when (index) { 0 -> serif(size, weight); 1 -> song; 2 -> FontFamily.Serif; else -> FontFamily.SansSerif }
}

private val plain = PlatformTextStyle(includeFontPadding = false)
private val centred = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
fun style(size: Float, color: Color = Ink.text, weight: Int = 400, font: FontFamily? = null, leading: Float = 1.35f, align: TextAlign = TextAlign.Start, spacing: Float = 0f) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = if (font == null) FontWeight(weight) else null, fontFamily = font, lineHeight = leading.em, letterSpacing = spacing.sp, textAlign = align, platformStyle = plain, lineHeightStyle = centred)

@Composable fun Txt(text: String, modifier: Modifier = Modifier, size: Float = 15f, color: Color = Ink.text, weight: Int = 400, font: FontFamily? = null, lines: Int = Int.MAX_VALUE, leading: Float = 1.35f, align: TextAlign = TextAlign.Start, spacing: Float = 0f) =
    BasicText(text, modifier, style(size, color, weight, font, leading, align, spacing), maxLines = lines, overflow = TextOverflow.Ellipsis)
@Composable fun Txt(text: AnnotatedString, modifier: Modifier = Modifier, size: Float = 15f, color: Color = Ink.text, font: FontFamily? = null, leading: Float = 1.35f) =
    BasicText(text, modifier, style(size, color, font = font, leading = leading))
@Composable fun Serif(text: String, size: Float, weight: Int = 500, modifier: Modifier = Modifier, color: Color = Ink.text, lines: Int = Int.MAX_VALUE, leading: Float = 1.25f, spacing: Float = 0f, even: Boolean = false) =
    BasicText(text, modifier, style(size, color, font = Face.serif(size, weight), leading = leading, spacing = spacing).let { if (even) it.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading) else it }, maxLines = lines, overflow = TextOverflow.Ellipsis)
@Composable fun Song(text: String, size: Float, modifier: Modifier = Modifier, color: Color = Ink.text, lines: Int = Int.MAX_VALUE, leading: Float = 1.5f) = Txt(text, modifier, size, color, font = Face.song, lines = lines, leading = leading)

@Composable fun Glyph(icon: ImageVector, size: Dp = 20.dp, color: Color = Ink.text, modifier: Modifier = Modifier, label: String? = null) =
    Image(icon, label, modifier.size(size), colorFilter = ColorFilter.tint(color))

object Haptic {
    var view: View? = null
    private fun play(kind: Int) { view?.performHapticFeedback(kind) }
    fun tick() = play(HapticFeedbackConstants.CLOCK_TICK)
    fun tap() = play(HapticFeedbackConstants.KEYBOARD_TAP)
    fun hold() = play(HapticFeedbackConstants.LONG_PRESS)
    fun done() = play(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY)
    fun no() = play(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
}

/** How the window is divided. Phones get a bar at the bottom; tablets a rail, and when there is room a panel beside the page. */
class Room(val wide: Boolean, val panel: Boolean, val top: Dp, val bottom: Dp)
val LocalRoom = staticCompositionLocalOf { Room(false, false, 0.dp, 0.dp) }

fun Modifier.press(enabled: Boolean = true, label: String? = null, onHold: (() -> Unit)? = null, scale: Float = 0.965f, onClick: () -> Unit) = composed {
    val source = remember { MutableInteractionSource() }; val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed && enabled) scale else 1f, spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = 0.7f), label = "press")
    this.graphicsLayer { scaleX = s; scaleY = s }
        .then(if (onHold == null) Modifier.clickable(source, null, enabled, label, Role.Button, onClick) else Modifier.combinedClickable(source, null, enabled, label, Role.Button, onLongClick = { Haptic.hold(); onHold() }, onClick = onClick))
}
fun Modifier.floating(shape: Shape) = composed { dropShadow(shape, Shadow(radius = 22.dp, color = Ink.shade, offset = DpOffset(0.dp, 8.dp))).background(Ink.raised, shape).border(0.7.dp, Ink.line, shape) }
fun Modifier.panel(padding: Dp = 18.dp) = composed { fillMaxWidth().border(1.dp, Ink.line, RoundedCornerShape(20.dp)).padding(padding) }

@Composable fun IconButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, size: Dp = 44.dp, glyph: Dp = 20.dp, color: Color = Ink.text, onClick: () -> Unit) =
    Box(modifier.size(size).alpha(if (enabled) 1f else 0.35f).press(enabled, scale = 0.86f, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) { Glyph(icon, glyph, color) }
/** A floating capsule that holds the buttons of a page. */
@Composable fun Capsule(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(modifier.floating(CircleShape).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, content = content)

@Composable fun SolidButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) =
    Box(modifier.height(50.dp).alpha(if (enabled || busy) 1f else 0.35f).press(enabled && !busy, onClick = onClick).background(Ink.text, RoundedCornerShape(14.dp)).semantics { contentDescription = text }, Alignment.Center) { if (busy) Spinner(Ink.paper) else Txt(text, size = 16f, weight = 600, color = Ink.paper) }
@Composable fun LineButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, busy: Boolean = false, filled: Boolean = false, strong: Boolean = false, height: Dp = 40.dp, onClick: () -> Unit) {
    val ink = if (filled) Ink.paper else Ink.text
    Row(modifier.height(height).alpha(if (enabled) 1f else 0.4f).press(enabled && !busy, onClick = onClick).then(if (filled) Modifier.background(Ink.text, CircleShape) else Modifier.border(1.dp, if (strong) Ink.text else Ink.line, CircleShape)).padding(horizontal = 14.dp), Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        if (busy) Spinner(ink, 15.dp) else if (icon != null) Glyph(icon, 16.dp, ink)
        Txt(text, size = 14f, weight = 500, color = ink, lines = 1)
    }
}
@Composable fun Spinner(color: Color = Ink.text, size: Dp = 19.dp) {
    val turn by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(850, easing = androidx.compose.animation.core.LinearEasing)), label = "spin")
    Canvas(Modifier.size(size).graphicsLayer { rotationZ = turn }) { drawArc(color, 0f, 270f, false, style = Stroke(this.size.width * 0.11f, cap = StrokeCap.Round)) }
}
@Composable fun Shimmer(modifier: Modifier = Modifier, height: Dp = 11.dp) {
    val a by rememberInfiniteTransition(label = "wait").animateFloat(0.07f, 0.2f, infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "wait")
    Box(modifier.height(height).graphicsLayer { alpha = a }.background(Ink.text, CircleShape))
}
@Composable fun Nothing(icon: ImageVector, text: String, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 100.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) { Glyph(icon, 30.dp, Ink.soft); Txt(text, size = 16f, color = Ink.soft, font = Face.song, leading = 1.6f, align = TextAlign.Center) }

@Composable fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, keyboard: KeyboardOptions = KeyboardOptions.Default, actions: KeyboardActions = KeyboardActions.Default, hidden: VisualTransformation = VisualTransformation.None, single: Boolean = true, minHeight: Dp = 48.dp, bare: Boolean = false, text: TextStyle = style(16f), icon: ImageVector? = null, trailing: (@Composable () -> Unit)? = null) {
    val source = remember { MutableInteractionSource() }; val focused by source.collectIsFocusedAsState(); val shape = RoundedCornerShape(14.dp)
    BasicTextField(value, onChange, modifier.semantics { contentDescription = hint }, textStyle = text, singleLine = single, keyboardOptions = keyboard, keyboardActions = actions, visualTransformation = hidden, interactionSource = source, cursorBrush = SolidColor(Ink.text)) { inner ->
        Row((if (bare) Modifier else Modifier.border(1.dp, if (focused) Ink.text else Ink.line, shape)).defaultMinSize(minHeight = minHeight).padding(horizontal = if (bare) 0.dp else 14.dp, vertical = if (single) 0.dp else 13.dp), Arrangement.spacedBy(9.dp), if (single) Alignment.CenterVertically else Alignment.Top) {
            if (icon != null) Glyph(icon, 18.dp, Ink.soft)
            Box(Modifier.weight(1f)) { if (value.isEmpty()) BasicText(hint, style = text.copy(color = Ink.soft.copy(alpha = 0.6f)), maxLines = 1); inner() }
            trailing?.invoke()
        }
    }
}
@Composable fun Toggle(on: Boolean, label: String, onChange: (Boolean) -> Unit) = Switch(on, { Haptic.tap(); onChange(it) }, Modifier.semantics { contentDescription = label }, colors = SwitchDefaults.colors(checkedThumbColor = Ink.paper, checkedTrackColor = Ink.text, checkedBorderColor = Ink.text, uncheckedThumbColor = Ink.soft, uncheckedTrackColor = Ink.track, uncheckedBorderColor = Ink.line))
@Composable fun Dial(name: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, text: String, onChange: (Float) -> Unit) = Row(Modifier.fillMaxWidth().height(40.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
    Txt(name, size = 14f, color = Ink.soft)
    Slider(value, onChange, Modifier.weight(1f).semantics { contentDescription = name }, valueRange = range, steps = steps, colors = SliderDefaults.colors(activeTrackColor = Ink.text, inactiveTrackColor = Ink.track, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
        thumb = { Box(Modifier.size(22.dp).dropShadow(CircleShape, Shadow(6.dp, Ink.shade, offset = DpOffset(0.dp, 2.dp))).background(if (Ink.dark) Ink.text else Ink.raised, CircleShape).border(1.dp, Ink.line, CircleShape)) },
        track = { state -> val share = (state.value - range.start) / (range.endInclusive - range.start); Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Ink.track)) { Box(Modifier.fillMaxWidth(share).height(4.dp).background(Ink.text)) } })
    Txt(text, Modifier.width(36.dp), size = 14f, align = TextAlign.End)
}
@Composable fun Heading(title: String, note: String = "") = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { Txt(title, size = 15f, weight = 700); Txt(note, size = 12f, color = Ink.soft) }
@Composable fun Tag(text: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) = Txt(text, (if (onClick != null) modifier.press(onClick = onClick) else modifier).border(1.dp, Ink.line, CircleShape).padding(horizontal = 10.dp, vertical = 3.dp), size = 12f, lines = 1)

/** Content slides under the buttons at the top and fades out there. */
@Composable fun BoxScope.TopFade(height: Dp) { val paper = Ink.paper; Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(height).background(Brush.verticalGradient(0f to paper, 0.74f to paper.copy(alpha = 0.97f), 1f to paper.copy(alpha = 0f)))) }
@Composable fun px(dp: Dp) = with(LocalDensity.current) { dp.toPx() }
@Composable fun Stack(gap: Dp = 12.dp, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(modifier, Arrangement.spacedBy(gap), content = content)
