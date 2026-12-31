package com.khaled.mawja.wifi

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.khaled.mawja.AccessPoint
import com.khaled.mawja.AppFrame
import com.khaled.mawja.AppTheme
import com.khaled.mawja.NetState
import com.khaled.mawja.Tab
import com.khaled.mawja.WifiActions
import com.khaled.mawja.WifiLink
import com.khaled.mawja.WifiScreen
import com.khaled.mawja.WifiState
import com.khaled.mawja.router.Cipher
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-w360dp-h1500dp-xhdpi", application = android.app.Application::class)
class WifiCheckShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun still() {
        android.provider.Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, "animator_duration_scale", 0f)
    }

    private val link = WifiLink("بيت خالد", -71, 2422, 39, "192.168.1.14")
    private val points = listOf(AccessPoint("بيت خالد", "aa", -71, 2422, true), AccessPoint("بيت خالد", "bb", -64, 5180, true), AccessPoint("TP-Link_4F2A", "c", -61, 2412, true))
    private val troubled = HEALTHY.copy(
        samples = List(20) { Sample(-71, 2422, 39, 30, "aa") }, maxTx = 144, maxRx = 144, points = points, width = 20, cipher = Cipher.Mixed, wps = true,
        router = pings(12, back = 36), netLoaded = 640, dnsMs = 210, publicDnsMs = 48, line = null, uptime = null, drops = null, saved = null, retries = null, airBusy = null, controlled = false,
    )

    private fun shot(name: String, state: WifiCheckState, dark: Boolean = false, actions: WifiCheckActions = WifiCheckActions()) {
        rule.setContent {
            AppTheme(dark) { AppFrame(Tab.Wifi, {}, {}) { WifiScreen(NetState(loaded = true, wifiOn = true, onWifi = true, link = link), WifiState(true, true, points), WifiActions()) { WifiCheckPart(state, actions) } } }
        }
        save(name)
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val file = File("build/shots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun state(facts: WifiFacts, before: WifiFacts? = null) =
        WifiAudit.of(facts).let { WifiCheckState(findings = it, changed = before?.let { old -> WifiAudit.changed(WifiAudit.of(old), it) }) }

    @Test @Config(qualifiers = "ar-w360dp-h780dp-xhdpi") fun idle() {
        var runs = 0
        shot("w-idle", WifiCheckState(), actions = WifiCheckActions(run = { runs++ }))
        rule.onNodeWithText("فحص الواي فاي").performClick()
        assertEquals(1, runs)
    }

    @Test @Config(qualifiers = "ar-w360dp-h780dp-xhdpi") fun running() {
        var stopped = 0
        shot("w-running", WifiCheckState(running = true, done = 24, current = Item.RouterLoss), actions = WifiCheckActions(stop = { stopped++ }))
        rule.onNodeWithText("إيقاف").performClick()
        assertEquals(1, stopped)
    }

    @Test fun problems() {
        val asked = ArrayList<Fix>()
        shot("w-problems", state(troubled), actions = WifiCheckActions(fix = { asked += it }))
        rule.onNodeWithText("إعادة الاتصال").performScrollTo().performClick()
        assertEquals(listOf(Fix.Rejoin), asked)
        rule.onNodeWithText("بقية الملاحظات", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("لم يُعرف:", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("سجل الانقطاع لم يجمع شيئًا بعد").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("سليم:", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        save("w-problems-open")
    }

    @Test fun afterFix() = shot("w-after", state(HEALTHY.copy(wps = true, routerLoaded = 80), before = troubled), dark = true)

    @Test @Config(qualifiers = "ar-w360dp-h780dp-xhdpi") fun nothingChanged() {
        shot("w-same", state(HEALTHY, HEALTHY))
        rule.onNodeWithText("ما فُحص كله سليم").assertIsDisplayed()
        rule.onNodeWithText("لم يتغيّر شيء بعد الإصلاح").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "ar-w360dp-h1000dp-xhdpi") fun noLocation() {
        var asked = 0
        shot("w-location", state(HEALTHY.copy(points = null, ssid = null, width = null, airBusy = null, cipher = null, wps = null, located = false)), actions = WifiCheckActions(locate = { asked++ }))
        rule.onNodeWithText("السماح بالموقع لإكمال", substring = true).performScrollTo().performClick()
        assertEquals(1, asked)
    }

    @Test @Config(qualifiers = "ar-w360dp-h2000dp-xhdpi", fontScale = 1.5f) fun largeText() = shot("w-large", state(troubled, HEALTHY))

    @Test @Config(qualifiers = "ar-w360dp-h780dp-xhdpi", fontScale = 1.5f) fun largeRunning() = shot("w-large-running", WifiCheckState(running = true, done = 30, current = Item.RouterLoaded), dark = true)

    @Test @Config(qualifiers = "en-w360dp-h1500dp-xhdpi") fun english() = shot("w-en", state(troubled))
}
