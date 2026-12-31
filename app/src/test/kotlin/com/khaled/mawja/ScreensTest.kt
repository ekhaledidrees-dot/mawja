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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-w360dp-h780dp-xhdpi", application = android.app.Application::class)
class ScreensTest {
    @get:Rule val rule = createComposeRule()

    @Before fun still() {
        android.provider.Settings.Global.putFloat(
            RuntimeEnvironment.getApplication().contentResolver, "animator_duration_scale", 0f,
        )
        rule.mainClock.autoAdvance = true
    }

    private val modes = NetMode.entries
    private val sims = listOf(
        Sim(1, 0, "سيريتل", 4, "4G+", -93, "B3 · 1800 MHz", usesData = true, inService = true, mode = NetMode.Only4, modes = modes),
        Sim(2, 1, "MTN", 3, "3G+", -99, null, usesData = false, inService = true, mode = NetMode.Auto, modes = modes),
    )
    private val link = WifiLink("بيت خالد", -52, 5220, 433, "192.168.1.14")
    private val cell = NetState(true, true, true, sims, wifiOn = false, dataOn = true, onCell = true, outcomes = mapOf(1 to SwitchResult.Applied), undo = mapOf(1 to NetMode.No5))
    private val home = cell.copy(wifiOn = true, onWifi = true, onCell = false, link = link)
    private val points = listOf(
        AccessPoint("بيت خالد", "a", -52, 5220, true),
        AccessPoint("TP-Link_4F2A", "b", -61, 2412, true),
        AccessPoint("مقهى الياسمين", "c", -70, 2437, false),
        AccessPoint("", "d", -84, 2437, true),
    )
    private val report = UsageReport(
        1_840_000_000, 6_320_000_000,
        listOf(
            AppUsage(10101, "a", "يوتيوب", 900_000_000, 3_900_000_000),
            AppUsage(10102, "b", "واتساب", 480_000_000, 1_100_000_000),
            AppUsage(-100, null, null, 260_000_000, 900_000_000),
            AppUsage(10103, "c", "تلغرام", 200_000_000, 420_000_000),
        ),
    )

    private fun shot(name: String, tab: Tab? = null, dark: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
        rule.setContent {
            AppTheme(dark) { if (tab == null) Surface { Column(content = content) } else AppFrame(tab, {}, {}, content = content) }
        }
        save(name)
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val file = File("build/shots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun network() = shot("1-network", Tab.Network) { NetworkScreen(cell, NetworkActions()) }
    @Test fun homeWithCheck() = shot("1-home", Tab.Network) {
        NetworkScreen(home, NetworkActions()) { QuickCheck(CheckState(), true, CheckActions()) }
    }
    @Test fun networkDark() = shot("1-network-dark", Tab.Network, dark = true) { NetworkScreen(cell, NetworkActions()) }
    @Test fun networkWifi() = shot("1-network-wifi", Tab.Network) {
        NetworkScreen(home.copy(sims = sims.map { it.copy(mode = null) }, wanted = mapOf(1 to NetMode.Only4)), NetworkActions())
    }
    @Test fun first() = shot("0-first", Tab.Network) { NetworkScreen(home.copy(phoneAllowed = false, sims = emptyList()), NetworkActions()) }
    @Test fun wifi() = shot("2-wifi", Tab.Wifi) { WifiScreen(home, WifiState(true, true, points), WifiActions()) }
    @Test fun wifiAsk() = shot("2-wifi-ask", Tab.Wifi) { WifiScreen(home, WifiState(), WifiActions()) }
    @Test fun check() = shot("3-check", Tab.Network) {
        val result = CheckResult(true, true, quality = Quality.Good, routerMs = 3, internetMs = null, lossPercent = 100)
        QuickCheck(CheckState(result = result), true, CheckActions())
    }
    @Test fun checkIdle() = shot("3-check-idle", Tab.Network, dark = true) { QuickCheck(CheckState(), false, CheckActions()) }
    @Test fun usage() = shot("4-usage", Tab.Usage) {
        UsageScreen(UsageState(true, true, Period.Month, report, canBlock = true), setOf("c"), ready = true, mayBlock = true, UsageActions())
    }
    private val labels = SetupLabels("رقم الإصدار", "تصحيح الأخطاء اللاسلكي", "إقران الجهاز باستخدام رمز الإقران", samsung = true)
    @Test fun setupDeveloper() = shot("5-setup-1") { SetupContent(PowerState.NeedsDeveloper, false, labels, SetupActions()) }
    @Test fun setupWifi() = shot("5-setup-2") { SetupContent(PowerState.NeedsWifi, false, labels, SetupActions()) }
    @Test fun setupCode() = shot("5-setup-3") { SetupContent(PowerState.NeedsCode, false, labels, SetupActions()) }
    @Test fun setupAfterReboot() = shot("5-setup-reboot") { SetupContent(PowerState.NeedsWifi, true, labels, SetupActions()) }
    @Test fun setupFailed() = shot("5-setup-failed") { SetupContent(PowerState.Failed, true, labels, SetupActions()) }
    @Test fun usageRestricted() = shot("4-usage-ask", Tab.Usage) {
        UsageScreen(UsageState(true, false), emptySet(), ready = false, mayBlock = true, UsageActions(), "السماح بالإعدادات المحظورة")
    }
    @Test @Config(fontScale = 1.6f) fun setupLargeText() = shot("5-setup-large") { SetupContent(PowerState.NeedsCode, false, labels, SetupActions()) }
    @Test fun offline() = shot("1-network-offline", Tab.Network) { NetworkScreen(cell.copy(onCell = false, dataOn = false, outcomes = emptyMap()), NetworkActions()) }
    @Test fun settings() = shot("6-settings") { SettingsScreen(ThemeMode.System, PowerState.Ready, {}, {}, {}, {}) }

    @Test @Config(fontScale = 2f) fun networkLargeText() = shot("7-network-large", Tab.Network) { NetworkScreen(cell, NetworkActions()) }
    @Test @Config(qualifiers = "en-w360dp-h780dp-xhdpi") fun networkEnglish() =
        shot("8-network-en", Tab.Network) { NetworkScreen(cell, NetworkActions()) }

    @Test fun tappingModeReportsTheRightSim() {
        var picked: Pair<Int, NetMode>? = null
        shot("9-tap", Tab.Network) { NetworkScreen(cell.copy(sims = sims.take(1)), NetworkActions(mode = { s, m -> picked = s.subId to m })) }
        rule.onNodeWithText("تلقائي").performScrollTo().performClick()
        assertEquals(1 to NetMode.Auto, picked)
        rule.onNodeWithText("المزيد").performScrollTo().performClick()
        rule.onNodeWithText("فقط ${ltr("3G")}").performScrollTo().performClick()
        assertEquals(1 to NetMode.Only3, picked)
        rule.onNodeWithText("فقط ${ltr("2G")}").performScrollTo().assertIsDisplayed()
    }

    @Test fun undoReturnsToThePreviousMode() {
        var picked: NetMode? = null
        shot("9-undo", Tab.Network) { NetworkScreen(cell, NetworkActions(mode = { _, mode -> picked = mode })) }
        rule.onNodeWithText("تراجع").performScrollTo().performClick()
        assertEquals(NetMode.No5, picked)
    }

    @Test fun cutAppStaysReachableEvenWithNoUsage() {
        var asked: Pair<String, Boolean>? = null
        val idle = listOf(AppUsage(10200, "z", "تيك توك", 0, 0))
        shot("9-usage", Tab.Usage) {
            UsageScreen(
                UsageState(true, true, Period.Today, report, idle), setOf("z"), ready = false, mayBlock = true,
                UsageActions(internet = { name, allowed -> asked = name to allowed }),
            )
        }
        // القطع ضاع بعد إعادة التشغيل: لا نقول «مقطوع».
        rule.onNodeWithText("مقطوع").assertDoesNotExist()
        rule.onNodeWithText("إعادة القطع").performScrollTo().performClick()
        assertEquals("z" to false, asked)
    }

    // ---- الحد اليومي والتطبيقات المختارة

    private val plan = Plan(limit = 1_000_000_000)

    @Test fun usagePlan() = shot("4-usage-plan", Tab.Usage) {
        UsageScreen(
            UsageState(true, true, Period.Today, report, canBlock = true, today = 640_000_000), emptySet(), ready = true, mayBlock = true, UsageActions(),
            plan = plan, only = Only(on = true, allowed = setOf("b"), cut = setOf("a", "c")),
        )
    }

    @Test fun usageStoppedOffersDataBack() {
        var asked = 0
        shot("4-usage-stopped", Tab.Usage, dark = true) {
            UsageScreen(
                UsageState(true, true, Period.Today, report, canBlock = true, today = 1_020_000_000), emptySet(), ready = true, mayBlock = true,
                UsageActions(data = { asked++ }), plan = plan.copy(cut = 5), dataOn = false,
            )
        }
        rule.onNodeWithText("تشغيل البيانات").performScrollTo().performClick()
        assertEquals(1, asked)
    }

    @Test fun limitAcceptsArabicDigits() {
        var typed = ""
        page("4-limit") { LimitForm("", giga = true, ready = true, { typed = it }, {}) }
        rule.onNodeWithText("بيانات الهاتف في اليوم").performTextInput("٢")
        assertEquals("2", typed)
    }

    @Test fun selectedAppsAreChosenBeforeTheyCut() {
        val asked = ArrayList<String>()
        shot("4-usage-only-off", Tab.Usage) {
            UsageScreen(
                UsageState(true, true, Period.Today, report, canBlock = true), emptySet(), ready = true, mayBlock = true,
                UsageActions(only = { asked += "on" }, pick = { asked += "pick" }),
            )
        }
        rule.onNodeWithText("تطبيقات مختارة فقط").performScrollTo().performClick()
        assertEquals(listOf("pick"), asked)
    }

    @Test fun onlyPicker() {
        var picked: Pair<String, Boolean>? = null
        page("4-only") { OnlyScreen(Only(allowed = setOf("b")), PickState(choices), { name, on -> picked = name to on }, {}) }
        rule.onNodeWithText("تيك توك").performScrollTo().performClick()
        assertEquals("a" to true, picked)
    }

    @Test fun outages() {
        var shared = 0
        page("3-outages") {
            CheckMore(
                CheckActions(share = { shared++ }), logging = true,
                outages = listOf(
                    Outage(1_766_660_000_000, 1_766_660_600_000, wifi = true, open = true),
                    Outage(1_766_560_000_000, 1_766_567_900_000, wifi = true),
                    Outage(1_766_460_000_000, 1_766_460_020_000, wifi = false),
                ),
            )
        }
        rule.onNodeWithText("ما زال مقطوعًا").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("مشاركة السجل").performScrollTo().performClick()
        assertEquals(1, shared)
    }

    // ---- الراوتر

    private val network = RouterWifi("1", "بيت خالد", password = "zaytoun2024", channel = 1, limit = 10)
    private val panel = RouterState(
        Phase.Ready, "192.168.1.1", "TD-W8961N", Skill.entries.toSet(), wifi = listOf(network), myIp = "192.168.1.14",
        line = Line(true, 8191, 1023, 5.8, 11.0, 41.0),
        devices = listOf(
            Device("AA:BB:CC:00:11:01", "192.168.1.14", "SM-A556E", bytes = 2_400_000_000),
            Device("AA:BB:CC:00:11:02", "192.168.1.15", "android-8f2", bytes = 940_000_000),
            Device("AA:BB:CC:00:11:03", "192.168.1.16", null, online = false),
            Device("AA:BB:CC:00:11:04", "192.168.1.17", "Redmi", blocked = true, online = false),
        ),
        names = mapOf("AA:BB:CC:00:11:02" to "هاتف رفاه"),
    )

    private fun page(name: String, dark: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
        rule.setContent { AppTheme(dark) { PageFrame("الراوتر", {}, content = content) } }
        save(name)
    }

    @Test fun routerPanel() {
        page("6-router") { RouterScreen(panel, RouterActions()) }
        rule.onNodeWithText("الشبكة والأجهزة").performScrollTo().performClick()
        rule.onNodeWithText("هاتف رفاه").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("إعادة تشغيل الراوتر").performScrollTo().assertIsDisplayed()
    }

    // نافذة فيها حقل كتابة لا تهدأ في هذه المحاكاة، فنختبر محتواها خارجها، والنافذة نفسها على الهاتف.
    @Test fun blockingADevice() {
        val blocked = ArrayList<String>()
        rule.setContent { AppTheme(false) { Column { DeviceOptions(panel.devices[1], panel, RouterActions(block = { device, on -> blocked += "${device.mac} $on" })) {} } } }
        rule.onNodeWithText("منع الجهاز").performClick()
        assertEquals(listOf("AA:BB:CC:00:11:02 true"), blocked)
    }

    @Test fun thisPhoneCannotBlockItself() {
        rule.setContent { AppTheme(false) { Column { DeviceOptions(panel.devices[0], panel, RouterActions()) {} } } }
        rule.onNodeWithText("تثبيت عنوان IP").assertIsDisplayed()
        rule.onNodeWithText("منع الجهاز").assertDoesNotExist()
    }

    @Test fun blockingNeedsToKnowWhichRowIsThisPhone() {
        val lost = panel.copy(myIp = "192.168.1.99")
        assertEquals(listOf(false, true, true, true), panel.devices.map { canBlock(it, panel) })
        assertEquals("الممنوع وحده يُسمح له", listOf(false, false, false, true), lost.devices.map { canBlock(it, lost) })
    }

    @Test fun crawlingInternetIsNotCalledFine() = shot("3-crawl", Tab.Network) {
        QuickCheck(CheckState(result = CheckResult(true, true, quality = Quality.Good, routerMs = 4, internetMs = 80, dnsMs = 40, mbps = 0.6)), true, CheckActions())
    }

    @Test fun routerRemembered() = page("6-router-remembered") {
        RouterScreen(panel.copy(phase = Phase.NeedsLogin, remembered = true), RouterActions())
    }

    @Test fun wifiKeyRules() {
        assertEquals(listOf(true, false, false, false), listOf("newpass77", "short", "كلمةسرعربية", "x".repeat(64)).map(::validKey))
    }

    @Test fun routerLogin() = page("6-router-login") {
        RouterScreen(panel.copy(phase = Phase.NeedsLogin, refused = Login.Wrong(3)), RouterActions())
    }
    @Test fun routerBehindVpn() {
        var opened = false
        page("6-router-vpn") { RouterScreen(RouterState(Phase.Vpn, "192.168.1.1"), RouterActions(vpn = { opened = true })) }
        rule.onNodeWithText("إيقاف VPN").performClick()
        assertTrue(opened)
    }

    @Test fun routerSilent() {
        var tried: String? = null
        page("6-router-silent") { RouterScreen(RouterState(Phase.NoRouter, "192.168.1.1"), RouterActions(retry = { tried = it })) }
        rule.onNodeWithText("إعادة المحاولة").performClick()
        assertEquals("192.168.1.1", tried)
    }

    private val findings = listOf(Finding(Kind.FactoryLogin), Finding(Kind.EasyKey, "بيت خالد", network), Finding(Kind.Crowded, "11", network), Finding(Kind.Wide, null, network), Finding(Kind.Wps, "بيت خالد", network), Finding(Kind.Stable), Finding(Kind.Hungry, "هاتف سامر"))
    private val audit = Audit(findings, listOf(Kind.Open, Kind.WeakCipher, Kind.Remote, Kind.Legacy, Kind.Hidden, Kind.Far, Kind.TwoRouters))

    @Test fun routerFindings() {
        var family = false
        page("6-router-findings") { RouterScreen(panel.copy(family = false, parts = Part.entries.toSet()), RouterActions(family = { family = it }), audit) }
        rule.onNodeWithText("إصلاح الكل").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("الشبكة والأجهزة").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        rule.onNodeWithText("حجب الإباحية عن كل البيت").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        assertTrue(family)
    }

    private val tuned = panel.copy(
        skills = Skill.entries.toSet(), parts = Part.entries.toSet(), mtu = 1452, canUndo = true,
        before = com.khaled.mawja.router.Measure(3.1, 92, 4), after = com.khaled.mawja.router.Measure(6.8, 61, 0),
        settings = listOf(
            Setting(Knob.Power, "50", network.id, true), Setting(Knob.Wmm, "on", network.id, true), Setting(Knob.Rts, "512", network.id, true), Setting(Knob.Mtu, "1492", writable = true),
            Setting(Knob.Dial, "demand", writable = true), Setting(Knob.Firewall, "on"), Setting(Knob.Dmz, "192.168.1.9"), Setting(Knob.Upnp, "on"), Setting(Knob.Uptime, "950400"), Setting(Knob.Lease, "86400"),
        ),
    )

    @Test fun routerTuning() {
        var set: Change? = null
        page("6-router-tune") { RouterScreen(tuned, RouterActions(set = { set = it }), audit, 3.0) }
        rule.onNodeWithText("إعدادات الراوتر").performScrollTo()
        save("6-router-settings")
        rule.onAllNodesWithText("تبديل")[0].performScrollTo().performClick()
        assertEquals(Change(Knob.Power, "100", network.id), set)
        assertTrue(com.khaled.mawja.router.validGate(com.khaled.mawja.router.Inspect.freshGate()))
    }

    @Test fun fixPlanWithSettings() {
        val changes = com.khaled.mawja.router.tips(tuned).filter { it.change != null }
        assertEquals("ما يُكتب فقط", 4, changes.size)
        page("6-router-fix-all") { com.khaled.mawja.router.FixPlan(findings, "tark-4829-miwe", changes, listOf(network), "tark4829miwe") {} }
    }

    @Test fun routerNetworkPart() {
        page("6-router-network") { RouterScreen(tuned, RouterActions(), audit) }
        rule.onNodeWithText("الشبكة والأجهزة").performScrollTo().performClick()
        save("6-router-network")
    }

    private val people = House(
        people = listOf(
            Person("1", "سامي", setOf("A"), 50_000_000_000), Person("2", "ليلى", setOf("B"), 30_000_000_000, sleep = 1_380 to 420),
            Person("3", "الوالد", setOf("C")), Person("4", "يزن", setOf("D"), 5_000_000_000, Every.Week, paused = true),
        ),
        plan = 140_000_000_000, names = mapOf("A" to "Galaxy A15", "B" to "iPhone", "C" to "Redmi", "D" to "Tab", "E" to "تلفاز الصالة"),
        tracks = mapOf(
            "A" to Track(0, mapOf(20_812L to 51_000_000_000)), "B" to Track(0, mapOf(20_812L to 25_500_000_000)), "C" to Track(0, mapOf(20_812L to 3_200_000_000)),
            "D" to Track(0, mapOf(20_812L to 1_000_000_000)), "E" to Track(0, mapOf(20_812L to 12_000_000_000)), Track.HOUSE to Track(0, (20_800L..20_812L).associateWith { 8_000_000_000L }),
        ),
        router = "r", at = 1,
    )
    private val friday = java.time.LocalDate.ofEpochDay(20_812)

    @Test fun rooms() {
        page("2-rooms") { RoomsScreen(RoomsState(listOf(Room("الصالة", -48), Room("المطبخ", -79, 12), Room("غرفة النوم", -66))), true, {}, {}) }
        assertEquals(Room("أ;ب", -48, 3), Room.read(Room("أ;ب", -48, 3).write()))
    }

    @Test fun shareByCode() {
        page("2-share") { ShareWifi("بيت خالد", "tark-4829") }
        val image = WifiCode.draw(WifiCode.text("a;b", "x\"y:12345"))
        val pixels = IntArray(image.width * image.height).also { image.getPixels(it, 0, image.width, 0, 0, image.width, image.height) }
        val read = com.google.zxing.qrcode.QRCodeReader().decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(com.google.zxing.RGBLuminanceSource(image.width, image.height, pixels))), mapOf(com.google.zxing.DecodeHintType.PURE_BARCODE to true))
        assertEquals("WIFI:T:WPA;S:a\\;b;P:x\\\"y\\:12345;;", read.text)
    }

    @Test fun house() {
        val saved = ArrayList<Person>()
        page("8-house") { HouseScreen(people, RouterState(Phase.Ready, skills = Skill.entries.toSet()), "r", HouseActions(save = { saved += it }), friday, 600) }
        rule.onNodeWithText("زيادة", substring = true).performScrollTo().performClick()
        assertEquals(5_000_000_000, saved.single().extra)
    }

    @Test fun houseEmpty() = page("8-house-empty") { HouseScreen(House(), RouterState(Phase.NoWifi), "", HouseActions(), friday, 600) }

    @Test fun houseNoCounter() = page("8-house-nocounter", dark = true) {
        HouseScreen(House(), panel.copy(devices = panel.devices.map { it.copy(bytes = null) }), "", HouseActions(), friday, 600)
    }

    @Test fun housePerson() = page("8-house-person") {
        PersonForm(people.people[1], "30", listOf(Triple("B", "iPhone", R.drawable.ic_smartphone), Triple("E", "تلفاز الصالة", R.drawable.ic_tv)), true, {}) {}
    }

    private fun around(ip: String, mac: String?, name: String?, guess: com.khaled.mawja.devices.Guess) =
        com.khaled.mawja.router.Around(com.khaled.mawja.devices.Found(ip, mac, com.khaled.mawja.devices.Hints(name = name)), guess)

    /** من على الشبكة وما نوعه قبل الدخول إلى الراوتر. */
    @Test fun peopleBeforeLogin() {
        val types = com.khaled.mawja.devices.DeviceType.entries
        fun guess(type: String, maker: String?, sure: Boolean = true, private: Boolean = false) = com.khaled.mawja.devices.Guess(types.first { it.name == type }, maker, null, private, sure)
        page("6-router-people") {
            RouterScreen(
                RouterState(
                    Phase.NeedsLogin, "192.168.1.1", "TD-W8961N", myIp = "192.168.1.14",
                    around = listOf(
                        around("192.168.1.1", null, null, guess("Router", "TP-Link")),
                        around("192.168.1.14", null, "Galaxy A55", guess("Phone", "Samsung")),
                        around("192.168.1.20", "AA:BB:CC:00:11:09", "Redmi-Note-12", guess("Phone", "Xiaomi")),
                        around("192.168.1.21", null, null, guess("Tv", "LG")),
                        around("192.168.1.22", null, null, guess("Phone", null, sure = false, private = true)),
                        around("192.168.1.23", null, "HP-LaserJet", guess("Printer", "HP")),
                        around("192.168.1.24", null, null, guess("Unknown", null)),
                    ),
                ),
                RouterActions(),
            )
        }
        rule.onNodeWithText("Redmi", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun fixShowsWhatItWillDo() = page("6-router-fix") {
        com.khaled.mawja.router.FixPlan(findings.filter { com.khaled.mawja.router.fixable(it, panel.skills, Part.entries.toSet()) }, "tark-4829-miwe") {}
    }

    @Test fun vpnIsNamedAsTheCause() = shot("3-vpn", Tab.Network) {
        QuickCheck(CheckState(result = CheckResult(true, true, quality = Quality.Good, lossPercent = 100, vpn = true)), true, CheckActions())
    }

    @Test fun goodCheckOffersTheRouter() = shot("3-good-inside", Tab.Network) {
        QuickCheck(CheckState(result = CheckResult(true, true, quality = Quality.Good, routerMs = 3, internetMs = 70, dnsMs = 30, mbps = 6.0)), true, CheckActions(), audit = Audit(findings.filter { it.kind == Kind.Wps || it.kind == Kind.Wide }, audit.fine))
    }

    @Test fun keyboardButtonSignsInAndArabicDigitsAreRead() {
        var sent: Pair<String, String>? = null
        page("6-router-digits") { RouterScreen(panel.copy(phase = Phase.NeedsLogin), RouterActions(enter = { user, key -> sent = user to key })) }
        val field = rule.onNodeWithText("كلمة سر الراوتر")
        field.performTextInput("١٢٣٤ab")
        field.performImeAction()
        assertEquals("admin" to "1234ab", sent)
    }

    @Test fun routerWrongOffersItsOwnPage() {
        var page = false
        page("6-router-wrong") { RouterScreen(panel.copy(phase = Phase.NeedsLogin, refused = Login.Wrong(2)), RouterActions(byPage = { page = true })) }
        rule.onNodeWithText("جرّب من صفحة الراوتر").performScrollTo().performClick()
        assertTrue(page)
    }

    @Test fun routerUnknown() = page("6-router-unknown", dark = true) {
        RouterScreen(RouterState(Phase.Unknown, "192.168.1.1", "HG531s V1"), RouterActions())
    }

    // ---- المنع

    private val choices = listOf(AppChoice("a", "تيك توك", false), AppChoice("b", "يوتيوب", false), AppChoice("c", "Turbo VPN", true))

    @Test fun shield() = shot("7-shield", Tab.Shield) {
        ShieldScreen(ShieldState(Shield(sites = true, apps = setOf("a")), true, choices, filtering = true, vpnRunning = true, leaks = false, vpnApps = 1), 0, ShieldActions())
    }

    @Test fun shieldLockedShowsNothingToSwitch() {
        val tried = ArrayList<String>()
        shot("7-shield-locked", Tab.Shield) {
            ShieldScreen(ShieldState(Shield(sites = true, pin = "x:y"), true, choices), 0, ShieldActions(unlock = { tried += it }))
        }
        rule.onNodeWithText("حجب المواقع الإباحية في هاتفك").assertDoesNotExist()
        rule.onNodeWithText("رمز من 4 أرقام أو أكثر").performTextInput("١٢٣٤")
        rule.onNodeWithText("فتح").performClick()
        assertEquals(listOf("1234"), tried)
    }

    @Test fun improved() = shot("3-improved", Tab.Network) {
        val before = CheckResult(true, true, quality = Quality.Good, routerMs = 4, internetMs = 180, lossPercent = 30, dnsMs = null)
        val after = before.copy(internetMs = 74, lossPercent = 0, dnsMs = 38, mbps = 7.4)
        QuickCheck(
            CheckState(
                result = after, improvement = Improvement(before, after, listOf(Step(R.string.step_reconnected), Step(R.string.step_dns), Step(R.string.step_channel, "11"), Step(R.string.tip_closer, done = false))),
            ),
            onWifi = true, CheckActions(),
        )
    }
}
