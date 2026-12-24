package gist

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasContentDescription
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureScreenRoboImage
import gist.core.Sheet
import gist.core.Tab
import gist.ui.App
import gist.ui.MainActivity
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws every screen on this computer from the real site running on localhost:8800, for looking at. Skipped without GIST_SCREENS. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = App::class)
class ScreensTest {
    private val device = System.getenv("GIST_DEVICE") ?: "phone"
    private val quality = mapOf("phone" to "w393dp-h852dp-xxhdpi", "tablet" to "w1280dp-h800dp-land-xhdpi", "upright" to "w800dp-h1280dp-port-xhdpi")
    private val app get() = ApplicationProvider.getApplicationContext<App>()
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: TestRule = RuleChain.outerRule { base, _ -> object : Statement() { override fun evaluate() {
        assumeTrue(System.getenv("GIST_SCREENS") != null)
        RuntimeEnvironment.setQualifiers("+zh-rCN-" + quality[device])
        app.store.api.base = "http://localhost:8800"; base.evaluate()
    } } }.around(compose)

    private fun settle(ms: Long = 900) { val until = System.currentTimeMillis() + ms; compose.mainClock.autoAdvance = false; while (System.currentTimeMillis() < until) { shadowOf(Looper.getMainLooper()).idle(); compose.mainClock.advanceTimeBy(32); Thread.sleep(6) } }
    private fun shot(name: String) = captureScreenRoboImage("build/shots/$device${if (System.getenv("GIST_DARK") != null) "-dark" else ""}-$name.png")

    @Test fun screens() {
        val store = app.store; if (System.getenv("GIST_DARK") != null) store.settings.look = 2; settle(1500); shot("01-login")
        store.run { store.signIn("kael", "localtest1") }; settle(5000); shot("02-reader")
        app.store.settings.bilingual = true; settle(6000); shot("03-bilingual"); app.store.settings.bilingual = false; settle(500)
        for ((i, sheet) in Sheet.entries.withIndex()) { store.sheet = sheet; settle(2500); shot("1$i-$sheet") }; store.sheet = null; settle(700)
        for ((i, tab) in Tab.entries.withIndex()) if (tab != Tab.read) { store.tab = tab; settle(2500); shot("2$i-$tab")
            if (tab == Tab.words) { compose.onNodeWithContentDescription("argue", substring = true).performClick(); settle(1500); shot("21-word"); if (device == "tablet") compose.onNodeWithContentDescription("关闭").performClick() else compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }; settle(800)
                compose.onNodeWithContentDescription("翻卡").performClick(); settle(900); shot("30-wave"); settle(900); shot("31-wind"); settle(6000); shot("32-table"); compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("牌"))[0].performClick(); settle(2500); shot("33-card"); compose.onNodeWithContentDescription("收起").performClick(); settle(3500) } }
    }
}
