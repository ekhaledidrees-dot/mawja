package com.khaled.mawja

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

/** بطاقات التعريف، وسطر أوضاع «مع المكالمات». */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-w360dp-h780dp-xhdpi", application = android.app.Application::class)
class IntroShotTest {
    @get:Rule val rule = createComposeRule()

    @Before fun still() {
        android.provider.Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, "animator_duration_scale", 0f)
    }

    private fun shot(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        rule.setContent { AppTheme(dark) { content() } }
        save(name)
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val file = File("build/shots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun everyCardThenTheCheck() {
        val done = ArrayList<Boolean>()
        shot("t-intro-1") { IntroScreen { done += it } }
        rule.onNodeWithContentDescription("بطاقة", substring = true).assertIsDisplayed()
        for (page in 2..5) {
            rule.onNodeWithText("التالي").performClick()
            save("t-intro-$page")
        }
        rule.onNodeWithText("احمِ بيتك").assertIsDisplayed()
        rule.onNodeWithText("ابدأ بفحص النت").performClick()
        assertEquals(listOf(true), done)
    }

    @Test fun skipLeavesAtOnce() {
        val done = ArrayList<Boolean>()
        shot("t-intro-dark", dark = true) { IntroScreen(start = 1) { done += it } }
        rule.onNodeWithText("تخطي").performClick()
        assertEquals(listOf(false), done)
    }

    @Test @Config(fontScale = 2f) fun largeText() {
        shot("t-intro-large") { IntroScreen(start = 1) {} }
        rule.onNodeWithText("والمكالمات تصل", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("التالي").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "ar-w780dp-h360dp-land-xhdpi", fontScale = 1.3f) fun landscape() {
        shot("t-intro-land") { IntroScreen(start = 4) {} }
        rule.onNodeWithText("احمِ بيتك").performScrollTo().assertIsDisplayed()
    }

    @Test @Config(qualifiers = "en-w360dp-h640dp-xhdpi", fontScale = 1.3f) fun english() = shot("t-intro-en") { IntroScreen(start = 1) {} }

    private val sims = listOf(
        Sim(1, 0, "سيريتل", 4, "4G+", -93, null, usesData = true, inService = true, mode = NetMode.Keep54, modes = NetMode.entries),
        Sim(2, 1, "MTN", 3, "3G+", -99, null, usesData = false, inService = true, mode = NetMode.Keep4, modes = NetMode.entries),
    )
    private val net = NetState(
        true, true, true, sims, dataOn = true, onCell = true, outcomes = mapOf(1 to SwitchResult.Applied), undo = mapOf(1 to NetMode.Auto),
        hold = mapOf(1 to HoldLine.Back(3), 2 to HoldLine.Retry(5)),
    )

    private fun network(name: String, net: NetState, dark: Boolean = false, actions: NetworkActions = NetworkActions()) =
        shot(name, dark) { AppFrame(Tab.Network, {}, {}) { NetworkScreen(net, actions) } }

    @Test @Config(qualifiers = "ar-w360dp-h1100dp-xhdpi") fun holding() {
        var picked: NetMode? = null
        network("t-hold", net, actions = NetworkActions(mode = { _, mode -> picked = mode }))
        rule.onNodeWithText("قد لا تصلك المكالمات في هذا الوضع").assertDoesNotExist()
        rule.onNodeWithText("تراجع").performScrollTo().performClick()
        assertEquals(NetMode.Auto, picked)
    }

    @Test @Config(qualifiers = "ar-w360dp-h1100dp-xhdpi") fun holdStoppedOffersToResume() {
        var picked: NetMode? = null
        network(
            "t-hold-off", net.copy(sims = sims.map { it.copy(mode = null) }.take(1), outcomes = emptyMap(), undo = emptyMap(), hold = mapOf(1 to HoldLine.Off(NetMode.Keep54))),
            dark = true, NetworkActions(mode = { _, mode -> picked = mode }),
        )
        rule.onNodeWithText("إعادة التشغيل").performScrollTo().performClick()
        assertEquals(NetMode.Keep54, picked)
    }

    @Test @Config(qualifiers = "ar-w360dp-h1500dp-xhdpi", fontScale = 1.6f) fun holdFifth() =
        network("t-hold-5", net.copy(sims = listOf(sims[0].copy(mode = NetMode.Keep53, gen = 3, label = "3G")), hold = mapOf(1 to HoldLine.Retry(20))))
}
