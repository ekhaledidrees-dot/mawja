package com.khaled.mawja

import androidx.compose.ui.test.performImeAction
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.onAllNodesWithText
import com.khaled.mawja.house.House
import com.khaled.mawja.house.HouseActions
import com.khaled.mawja.house.HouseScreen
import com.khaled.mawja.house.Person
import com.khaled.mawja.house.PersonForm
import com.khaled.mawja.house.Every
import com.khaled.mawja.house.Track
import com.khaled.mawja.router.Knob
import com.khaled.mawja.router.Setting
import com.khaled.mawja.router.Change
import com.khaled.mawja.router.Kind
import com.khaled.mawja.router.Finding
import com.khaled.mawja.router.Part
import com.khaled.mawja.router.Audit
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.khaled.mawja.router.Device
import com.khaled.mawja.router.DeviceOptions
import com.khaled.mawja.router.Line
import com.khaled.mawja.router.Login
import com.khaled.mawja.router.Phase
import com.khaled.mawja.router.RouterActions
import com.khaled.mawja.router.RouterScreen
import com.khaled.mawja.router.RouterState
import com.khaled.mawja.router.RouterWifi
import com.khaled.mawja.router.Skill
import com.khaled.mawja.router.canBlock
import com.khaled.mawja.router.validKey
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


/** شاشة السرعة، ولقطات إنجليزية للموقع. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-w360dp-h780dp-xhdpi", application = android.app.Application::class)
class SpeedShotTest {
    @get:Rule val rule = createComposeRule()
    private val modes = NetMode.entries
    private fun sims(a: String) = listOf(
        Sim(1, 0, a, 4, "4G+", -88, "B3 · 1800 MHz", usesData = true, inService = true, mode = NetMode.Auto, modes = modes),
        Sim(2, 1, "MTN", 5, "5G", -93, null, usesData = false, inService = true, mode = NetMode.Only4, modes = modes),
    )
    private fun net(a: String) = NetState(true, true, true, sims(a), wifiOn = true, dataOn = true, onWifi = true, onCell = false)
    private fun past(a: String) = listOf(PastSpeed(1_766_660_000_000, 38.4, 11.2, false, "$a 4G+"), PastSpeed(1_766_560_000_000, 7.4, 0.8, true))
    private fun done(a: String) = SpeedState(Target.OfSim(1), speed = Speed(38.4, 11.2, 18_400_000, 42, 96), past = past(a))
    private val trial = listOf(ModeSpeed(NetMode.Auto, 21.3, 6.4, 48, "5G"), ModeSpeed(NetMode.Only4, 38.4, 11.2, 42, "4G+"), ModeSpeed(NetMode.Only3, 4.1, 1.2, 110, "3G+"), ModeSpeed(NetMode.Only5))

    private fun page(name: String, title: String, dark: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
        rule.setContent { AppTheme(dark) { PageFrame(title, {}, content = content) } }
        save(name)
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val file = File("build/shots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tab(name: String, tab: Tab, content: @Composable ColumnScope.() -> Unit) {
        rule.setContent { AppTheme(false) { AppFrame(tab, {}, {}, content = content) } }
        save(name)
    }

    @Test fun measured() {
        var started: Target? = null
        page("speed-done", "قياس السرعة") { SpeedScreen(done("سيريتل"), net("سيريتل"), SpeedActions(start = { started = it })) }
        rule.onNodeWithText("سيريتل").assertIsDisplayed()
        rule.onAllNodes(androidx.compose.ui.test.hasText("قياس السرعة") and androidx.compose.ui.test.hasClickAction())[0].performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals("الشريحة والواي فاي يعمل", Target.OfSim(1), started)
    }

    @Test @Config(qualifiers = "ar-w360dp-h1300dp-xhdpi") fun compared() {
        var picked: NetMode? = null
        page("speed-compare", "قياس السرعة") { SpeedScreen(SpeedState(Target.OfSim(1), trialOf = 1, trial = trial), net("سيريتل"), SpeedActions(pick = { _, mode -> picked = mode })) }
        rule.onNodeWithText("اعتماد", substring = true).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(NetMode.Only4, picked)
        rule.onNodeWithText("لا شبكة").assertExists()
    }

    @Test fun running() = page("speed-running", "قياس السرعة", dark = true) { SpeedScreen(done("سيريتل").copy(running = true, speed = Speed(24.6, usedBytes = 4_000_000, idleMs = 42)), net("سيريتل"), SpeedActions()) }
    @Test @Config(fontScale = 1.6f) fun large() = page("speed-large", "قياس السرعة") { SpeedScreen(done("سيريتل").copy(failed = R.string.speed_vpn, speed = null), net("سيريتل"), SpeedActions()) }

    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enSpeed() = page("en-speed", "Speed test") { SpeedScreen(done("Syriatel"), net("Syriatel"), SpeedActions()) }
    @Test @Config(qualifiers = "en-w360dp-h1300dp-xhdpi") fun enCompare() = page("en-compare", "Speed test") { SpeedScreen(SpeedState(Target.OfSim(1), trialOf = 1, trial = trial), net("Syriatel"), SpeedActions()) }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enNetwork() = tab("en-network", Tab.Network) { NetworkScreen(net("Syriatel").copy(onWifi = false, wifiOn = false, onCell = true), NetworkActions()) { QuickCheck(CheckState(), false, CheckActions()) } }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enShield() = tab("en-shield", Tab.Shield) {
        ShieldScreen(ShieldState(Shield(sites = true, apps = setOf("a")), true, listOf(AppChoice("a", "TikTok", false), AppChoice("b", "YouTube", false)), filtering = true, leaks = false), 0, ShieldActions())
    }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enRooms() = page("en-rooms", "Rooms") { RoomsScreen(RoomsState(listOf(Room("Living room", -48), Room("Kitchen", -79, 12), Room("Bedroom", -66))), true, {}, {}) }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enUsage() = tab("en-usage", Tab.Usage) {
        UsageScreen(
            UsageState(true, true, Period.Today, UsageReport(1_840_000_000, 6_320_000_000, listOf(AppUsage(1, "a", "YouTube", 900_000_000, 3_900_000_000), AppUsage(2, "b", "WhatsApp", 480_000_000, 1_100_000_000), AppUsage(3, "c", "Telegram", 200_000_000, 420_000_000))), canBlock = true, today = 640_000_000),
            emptySet(), ready = true, mayBlock = true, UsageActions(), plan = Plan(limit = 1_000_000_000),
        )
    }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enHouse() = page("en-house", "Home") {
        HouseScreen(
            House(
                people = listOf(Person("1", "Sami", setOf("A"), 50_000_000_000), Person("2", "Layla", setOf("B"), 30_000_000_000)), plan = 140_000_000_000, names = mapOf("A" to "Galaxy A15", "B" to "iPhone"),
                tracks = mapOf("A" to com.khaled.mawja.house.Track(0, mapOf(20_800L to 21_000_000_000)), "B" to com.khaled.mawja.house.Track(0, mapOf(20_801L to 25_500_000_000)), com.khaled.mawja.house.Track.HOUSE to com.khaled.mawja.house.Track(0, mapOf(20_800L to 48_000_000_000))),
            ),
            RouterState(Phase.Ready, skills = Skill.entries.toSet()), "r", HouseActions(), java.time.LocalDate.ofEpochDay(20_812), 600,
        )
    }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enRouter() = page("en-router", "Router") {
        RouterScreen(
            RouterState(
                Phase.Ready, "192.168.1.1", "TD-W8961N", Skill.entries.toSet(), wifi = listOf(RouterWifi("1", "Home", password = "olive2024", channel = 1, limit = 10)), myIp = "192.168.1.14",
                line = com.khaled.mawja.router.Line(true, 8191, 1023, 5.8, 11.0, 41.0),
                devices = listOf(Device("AA:BB:CC:00:11:01", "192.168.1.14", "SM-A556E", bytes = 2_400_000_000), Device("AA:BB:CC:00:11:02", "192.168.1.15", "Galaxy-A15", bytes = 940_000_000)),
            ),
            RouterActions(),
        )
    }

    @Test fun theFastestIsOnlyNamedWhenItIsReallyFaster() {
        assertEquals(NetMode.Only4, Trials.best(trial)?.mode)
        assertEquals("فرق 5% تذبذب", null, Trials.best(listOf(ModeSpeed(NetMode.Auto, 20.0), ModeSpeed(NetMode.Only4, 21.0))))
        assertEquals(null, Trials.best(listOf(ModeSpeed(NetMode.Only5))))
        assertEquals(listOf(NetMode.Auto, NetMode.Only4), Trials.modes(sims("a")[0].copy(modes = listOf(NetMode.Auto, NetMode.Keep4, NetMode.Only4))))
        assertEquals(Update(10, "1.8.0"), Updates.parse("""{"code":10,"name":"1.8.0"}""", 9))
        assertEquals(null, Updates.parse("""{"code":9,"name":"1.7.0"}""", 9))
        assertEquals(null, Updates.parse("<html>", 9))
    }

    private fun full(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        rule.setContent { AppTheme(dark) { Surface { content() } } }
        save(name)
    }

    @Test fun thirtyCards() {
        var support = 0
        full("o-card-1") { CardsScreen(4, { support++ }) {} }
        rule.onNodeWithText("صفحة الدعم").performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(1, support)
        rule.onNodeWithText("5 / 30", substring = true).assertExists()
    }
    @Test fun ownerCard() = full("o-card-2") { CardsScreen(1, {}) {} }
    @Test @Config(fontScale = 1.6f) fun motherCard() = full("o-card-4", dark = true) { CardsScreen(3, {}) {} }
    @Test fun everyCardOpens() {
        var done = false
        full("o-card-30") { CardsScreen(29, {}) { done = true } }
        rule.onNodeWithText("تم").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertEquals(true, done)
    }
    @Test @Config(qualifiers = "ar-w360dp-h1300dp-xhdpi") fun about() = full("o-about") { OwnerPages(OwnerPage.About) {} }
    @Test @Config(qualifiers = "ar-w360dp-h1500dp-xhdpi") fun support() = full("o-support") { OwnerPages(OwnerPage.Support) {} }
    @Test @Config(qualifiers = "ar-w360dp-h1000dp-xhdpi") fun privacy() = full("o-privacy") { OwnerPages(OwnerPage.Privacy) {} }
    @Test @Config(qualifiers = "en-w360dp-h1500dp-xhdpi") fun enSupport() = full("en-support") { OwnerPages(OwnerPage.Support) {} }

    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enOutage() = page("en-outage", "More") {
        CheckMore(CheckActions(), logging = true, outages = listOf(Outage(1_766_660_000_000, 1_766_660_600_000, wifi = true, open = true), Outage(1_766_560_000_000, 1_766_567_900_000, wifi = true), Outage(1_766_460_000_000, 1_766_460_020_000, wifi = false)))
    }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enOnly() = page("en-only", "Selected apps only") {
        OnlyScreen(Only(allowed = setOf("b")), PickState(listOf(AppChoice("a", "TikTok", false), AppChoice("b", "WhatsApp", false), AppChoice("c", "Facebook", false))), { _, _ -> }, {})
    }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enSetup() = full("en-setup1") { Column { SetupContent(PowerState.NeedsDeveloper, false, SetupLabels("Build number", "Wireless debugging", "Pair device with pairing code", samsung = true), SetupActions()) } }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enSetupCode() = full("en-setup3") { Column { SetupContent(PowerState.NeedsCode, false, SetupLabels("Build number", "Wireless debugging", "Pair device with pairing code", samsung = true), SetupActions()) } }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enHold() = tab("en-hold", Tab.Network) {
        NetworkScreen(net("Syriatel").copy(sims = sims("Syriatel").mapIndexed { i, sim -> if (i == 0) sim.copy(mode = NetMode.Keep4) else sim }, onWifi = false, wifiOn = false, onCell = true), NetworkActions())
    }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enImproved() = tab("en-improved", Tab.Network) {
        val before = CheckResult(true, true, quality = Quality.Good, routerMs = 4, internetMs = 180, lossPercent = 30, dnsMs = null)
        val after = before.copy(internetMs = 74, lossPercent = 0, dnsMs = 38, mbps = 7.4)
        QuickCheck(CheckState(result = after, improvement = Improvement(before, after, listOf(Step(R.string.step_reconnected), Step(R.string.step_dns)))), onWifi = true, CheckActions())
    }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun enCheck() = tab("en-check", Tab.Network) {
        QuickCheck(CheckState(result = CheckResult(true, true, quality = Quality.Good, routerMs = 3, internetMs = null, lossPercent = 100)), true, CheckActions())
    }
}
