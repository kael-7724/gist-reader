package journey

import android.content.Intent
import android.graphics.Point
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

private const val APP = "fun.kkpcenluv.gist"

/** Walks through the whole app against the real website code (see ios/Tests/proxy.mjs) and keeps a picture of every screen. */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class JourneyTest {
    private val kit = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(kit)
    private val density = kit.context.resources.displayMetrics.density
    private val tablet get() = device.displayWidth / density >= 600
    private val shots = File(kit.context.getExternalFilesDir(null), "shots").apply { mkdirs() }

    private fun shot(name: String) { device.takeScreenshot(File(shots, "$name.png")) }
    private fun pause(ms: Long) = SystemClock.sleep(ms)
    /** UiAutomator keeps old answers; setting the service again makes it ask the app afresh. */
    private fun afresh() { kit.uiAutomation.serviceInfo = kit.uiAutomation.serviceInfo }
    private fun until(ms: Long, ok: () -> Boolean): Boolean { val end = SystemClock.uptimeMillis() + ms; while (true) { afresh(); if (ok()) return true; if (SystemClock.uptimeMillis() > end) return false; pause(200) } }
    private fun find(by: BySelector, what: String, ms: Long = 12_000): UiObject2 { var found: UiObject2? = null; until(ms) { found = device.findObject(by); found != null }; if (found == null) { shot("missing-$what"); Log.i("JOURNEY", "missing $what") }; assertNotNull("没有出现：$what", found); return found!! }
    private fun button(name: String) = find(By.desc(name), name)
    private fun tap(name: String, ms: Long = 900) { button(name).click(); pause(ms) }
    private fun has(by: BySelector): Boolean { afresh(); return device.hasObject(by) }
    private fun shell(command: String) = device.executeShellCommand(command)
    private fun type(field: BySelector, text: String) {
        find(field, "输入框").click(); pause(700); shell("input keyevent 123" + " 67".repeat(24))
        text.split("\n").forEachIndexed { i, line -> if (i > 0) shell("input keyevent 66"); if (line.isNotEmpty()) shell("input text ${line.replace(" ", "%s")}") }; pause(400)
    }
    private fun hideKeyboard() { if ("mInputShown=true" in shell("dumpsys input_method")) { device.pressBack(); pause(700) } }
    private fun type(field: String, text: String) = type(By.desc(field), text)
    private fun launch(extra: Intent.() -> Unit = {}) { kit.context.startActivity(Intent().setClassName(APP, "gist.ui.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply(extra)) }
    /** A finger or a pen that goes down, waits, moves and lifts. */
    private fun stroke(from: Point, to: Point, hold: Long, pen: Boolean = false) {
        val start = SystemClock.uptimeMillis(); val who = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = if (pen) MotionEvent.TOOL_TYPE_STYLUS else MotionEvent.TOOL_TYPE_FINGER })
        fun send(action: Int, x: Float, y: Float) { val at = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f }); val e = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 1, who, at, 0, 0, 1f, 1f, 0, 0, if (pen) InputDevice.SOURCE_STYLUS or InputDevice.SOURCE_TOUCHSCREEN else InputDevice.SOURCE_TOUCHSCREEN, 0); kit.uiAutomation.injectInputEvent(e, true); e.recycle() }
        send(MotionEvent.ACTION_DOWN, from.x.toFloat(), from.y.toFloat()); pause(hold)
        for (i in 1..14) { send(MotionEvent.ACTION_MOVE, from.x + (to.x - from.x) * i / 14f, from.y + (to.y - from.y) * i / 14f); pause(22) }
        pause(120); send(MotionEvent.ACTION_UP, to.x.toFloat(), to.y.toFloat())
    }
    private fun paragraph(start: String) = find(By.descStartsWith(start), "段落 $start").visibleBounds
    private fun at(start: String, x: Int, y: Int) = paragraph(start).let { Point(it.left + (x * density).toInt(), it.top + (y * density).toInt()) }
    private fun look() = device.findObject(By.res("lookup"))
    private fun lookSays(text: String) = until(6000) { device.hasObject(By.res("lookup").hasDescendant(By.textContains(text))) }
    private fun signIn(password: String) { type("账号", "kael"); type("密码", password); shell("input keyevent 66"); pause(900) }

    @Test fun a_everything() {
        device.executeShellCommand("pm clear $APP"); pause(800); if (tablet) device.setOrientationLandscape(); launch()
        find(By.desc("账号"), "登录页", 40_000); pause(1200); shot("01-login")
        signIn("wrong-one"); find(By.text("账号或密码不对"), "密码错误提示", 90_000); shot("01-wrong"); signIn("localtest1")
        find(By.descStartsWith("When you pause"), "登录后的文章", 90_000); pause(1500); shot("02-reader")

        // Tap a word, then file it.
        at("When you pause", 111, 17).let { device.click(it.x, it.y) }; find(By.res("translation"), "释义", 9000); pause(700); assertTrue("查的不是 pause", lookSays("pause")); shot("03-lookup")
        tap("收藏", 700); shot("04-saved"); if (tablet) find(By.desc("已收藏"), "已收藏", 8000) else assertTrue("收藏后卡片应该收起", until(8000) { !device.hasObject(By.res("lookup")) }); pause(900)
        // Hold and drag across a few words, then widen it by the handle.
        stroke(at("When you pause", 111, 17), at("When you pause", 230, 17), 700); pause(1600); shot("05-selection"); assertTrue("拖选没有选到多个词", lookSays("pause at an"))
        if (tablet) { device.click(paragraph("Psychologists").right - 4, paragraph("Psychologists").bottom + 4); pause(500); stroke(at("Psychologists", 20, 17), at("Psychologists", 180, 17), 30, pen = true); pause(1600); shot("05-pen"); assertTrue("手写笔划词没有选到", lookSays("Psychologists have")) }
        device.pressBack(); pause(600)
        find(By.text("全文对照"), "全文对照").click(); pause(3500); shot("07-bilingual"); find(By.text("关闭对照"), "关闭对照").click(); pause(700)
        // 标记模式: one tap files the word without showing its meaning.
        tap("查词模式", 2700); at("When you pause", 27, 17).let { device.click(it.x, it.y) }; pause(700); shot("07-marked"); assertFalse("标记模式不该显示释义", has(By.res("translation"))); pause(2500); tap("标记模式", 2600)
        tap("阅读设置"); shot("08-style"); val film = kit.uiAutomation.executeShellCommand("screenrecord --time-limit 5 --bit-rate 8000000 /sdcard/reveal.mp4"); pause(1200); tap("黑夜", 4500); film.close(); shot("08-style-dark"); tap("跟随系统", 1200); device.pressBack(); pause(700)
        tap("文章库"); shot("09-library"); tap("添加文章"); find(By.text("粘贴正文"), "粘贴正文").click(); pause(900)
        type("标题", "A Pasted Story"); shot("10-add-typing"); hideKeyboard(); type(By.res("content"), "The clever fox jumped over a remarkably lazy dog.\n\nNobody argued about it afterwards."); shot("10-add")
        hideKeyboard(); if (!has(By.descStartsWith("开始阅读"))) device.swipe(device.displayWidth / 2, device.displayHeight * 2 / 3, device.displayWidth / 2, device.displayHeight / 4, 20); find(By.descStartsWith("开始阅读"), "开始阅读").click(); paragraph("Nobody argued"); pause(1500); shot("10-added")
        tap("今日精选", 1800); shot("11-picks"); find(By.text("加入文章库"), "加入文章库").click(); find(By.text("阅读").enabled(true), "精选加入文章库"); pause(700); device.pressBack(); pause(800)

        tap("单词"); find(By.descStartsWith("pause"), "刚收藏的词"); shot("12-words"); find(By.descStartsWith("curiosity"), "curiosity").click(); pause(1200); shot("13-word"); device.pressBack(); pause(700)
        tap("隐藏释义"); shot("14-hidden"); tap("显示释义"); cards("15-cards", false)
        tap("词组"); shot("20-phrases"); cards("21-phrase-cards", true)
        tap("句子"); shot("26-sentences"); tap("统计", 3000); shot("27-stats"); for (i in 1..3) { find(By.res("stats"), "统计页").let { it.setGestureMargin(200); device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 5, 30) }; pause(900); shot("27-stats-$i") }
        tap("设置"); shot("32-settings")
        for ((i, name) in listOf("AI 模型", "墨墨背单词", "修改密码", "账号管理").withIndex()) { find(By.text(name), name).click(); pause(1500); shot("32-settings-${i + 1}"); if (name != "账号管理") tap("返回") }
        type("用户名", "lin-${(1000..9999).random()}"); hideKeyboard(); find(By.text("创建"), "创建").click(); find(By.text("账号已创建"), "账号已创建"); pause(600); shot("33-admin"); device.pressBack(); pause(500); device.pressBack(); pause(500)
        if (tablet) { tap("阅读"); device.setOrientationPortrait(); pause(2500); shot("34-upright"); find(By.res("article"), "转屏后的文章"); tap("单词", 1500); shot("34-upright-words"); device.setOrientationLandscape(); pause(2000) }
    }

    /** Lays out the cards, remembers one, forgets one, blows on the table and tidies up. */
    private fun cards(name: String, finish: Boolean) {
        val w = device.displayWidth; val h = device.displayHeight; val middle = { device.click(w / 2, h / 2) }
        tap("翻卡", 250); shot("$name-a-wave"); pause(700); shot("$name-b-wind"); find(By.res("score"), "过关数", 40_000); pause(500); shot("$name-c-table")
        // The emulator draws a tablet slowly, so every touch waits for the table to be ready for it.
        fun press(what: String, done: BySelector, touch: () -> Unit) { repeat(8) { touch(); if (until(1800) { device.hasObject(done) }) return }; shot("missing-$what"); throw AssertionError("翻卡没有反应：$what") }
        val flip = { press("翻开", By.text("再点看中文")) { device.findObject(By.desc("牌"))?.click() }; pause(700) }
        val chinese = { press("看中文", By.textStartsWith("认识，再点一下")) { middle() }; pause(700) }
        fun passed() = device.findObject(By.descStartsWith("已过关"))?.contentDescription?.substringAfter("已过关 ")?.substringBefore("，")?.toIntOrNull() ?: 0
        fun pass() { val before = passed(); repeat(8) { middle(); if (until(2500) { passed() > before || device.hasObject(By.text("全部过关")) }) { pause(500); return } }; shot("missing-过关"); throw AssertionError("过关数没有增加") }
        flip(); shot("$name-d-english"); chinese(); shot("$name-e-chinese"); pass()
        flip(); chinese(); press("放回去", By.desc("牌")) { device.click(w / 2, h - (90 * density).toInt()) }; pause(1500)
        stroke(Point(w / 2, h / 2), Point(w / 2 + 2, h / 2), 1200); pause(300); shot("$name-f-blown"); pause(1500)
        if (!has(By.desc("牌"))) { device.click(w / 2, h - (90 * density).toInt()); pause(1500) } // The hold landed on a card and opened it.
        if (finish) { var turns = 0; while (!has(By.text("全部过关")) && turns++ < 24) { flip(); chinese(); pass() }; find(By.text("全部过关"), "全部过关", 4000); pause(700); shot("$name-g-finished") }
        var tries = 0; while (has(By.res("table")) && tries++ < 6) { device.findObject(By.desc("收起"))?.click() ?: device.findObject(By.text("收起"))?.click(); until(7000) { !device.hasObject(By.res("table")) } }
        assertFalse("没有回到单词墙", has(By.res("table"))); pause(600)
    }

    @Test fun b_restart() {
        device.executeShellCommand("am force-stop $APP"); device.executeShellCommand("cmd uimode night yes"); pause(700); launch()
        find(By.res("article"), "登录状态没有保留", 25_000); pause(2500); shot("40-dark-reader"); tap("单词", 1500); shot("41-dark-words"); tap("翻卡", 1000); find(By.res("score"), "过关数", 40_000); pause(500); shot("42-dark-table"); button("牌").click(); pause(1500); shot("43-dark-card"); device.pressBack(); pause(500)
        device.executeShellCommand("am force-stop $APP"); device.executeShellCommand("svc wifi disable"); device.executeShellCommand("svc data disable"); pause(1500); launch()
        find(By.res("article"), "没有网络时打不开", 25_000); pause(1500); shot("45-offline"); device.executeShellCommand("svc wifi enable"); device.executeShellCommand("svc data enable"); device.executeShellCommand("cmd uimode night no"); pause(3000)
    }
    @Test fun c_share() { // Another app hands over a link; the address does not exist, so the site answers with a reason.
        device.executeShellCommand("am force-stop $APP"); pause(500)
        launch { action = Intent.ACTION_SEND; setType("text/plain"); putExtra(Intent.EXTRA_TEXT, "看看这篇 https://example.invalid/story") }
        find(By.text("https://example.invalid/story"), "分享过来的网址", 25_000); pause(5000); shot("46-shared")
    }
}
