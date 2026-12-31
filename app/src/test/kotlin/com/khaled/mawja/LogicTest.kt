package com.khaled.mawja

import com.khaled.mawja.router.*
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class LogicTest {
    @Test fun improvementsNeedAMeasuredFault() {
        val fine = CheckResult(true, true, quality = Quality.Good, routerMs = 4, internetMs = 60, dnsMs = 40)
        assertFalse(Tuning.needsReconnect(fine))
        assertEquals(Verdict.Good, Diagnosis.verdict(fine.copy(mbps = 4.0)))
        assertEquals(Verdict.Crawl, Diagnosis.verdict(fine.copy(mbps = 0.6)))
        assertTrue(Tuning.needsReconnect(fine.copy(internetMs = null)))
        assertTrue(Tuning.needsReconnect(fine.copy(lossPercent = 25)))
        assertFalse(Tuning.needsReconnect(fine.copy(internetMs = null, portal = true)))
    }

    @Test fun channelMovesOnlyForARealGain() {
        fun ap(name: String, channel: Int, dbm: Int) = AccessPoint(name, name, dbm, 2407 + channel * 5, true)
        val busy = listOf(ap("a", 1, -50), ap("b", 1, -55), ap("c", 6, -80))
        assertEquals(11, Tuning.betterChannel(busy, "mine", 1))
        assertNull("على الأهدأ أصلًا", Tuning.betterChannel(busy, "mine", 11))
        assertNull("التلقائي يختار وحده", Tuning.betterChannel(busy, "mine", 0))
        assertNull("شبكتنا ليست ازدحامًا", Tuning.betterChannel(listOf(ap("mine", 1, -40)), "mine", 1))
        assertNull("فرق صغير لا يستحق قطع البيت", Tuning.betterChannel(listOf(ap("a", 1, -70), ap("b", 6, -71), ap("c", 11, -71)), "mine", 1))
    }

    @Test fun lineFaultsComeBeforeTheProvider() {
        val dead = CheckResult(true, true, quality = Quality.Good, routerMs = 4, internetMs = null, lossPercent = 100)
        val line = com.khaled.mawja.router.Line(up = false)
        assertEquals(Verdict.Provider, Diagnosis.verdict(dead))
        assertEquals(Verdict.LineDown, Diagnosis.verdict(dead.copy(line = line)))
        assertEquals(Verdict.Provider, Diagnosis.verdict(dead.copy(line = line.copy(up = true, downMargin = 12.0))))
        assertEquals(Verdict.LineNoisy, Diagnosis.verdict(dead.copy(internetMs = 90, dnsMs = 30, lossPercent = 40, line = line.copy(up = true, downMargin = 4.5))))
    }

    @Test fun pinIsSaltedAndChecked() {
        val saved = Guard.hash("4821")
        assertTrue(Guard.matches("4821", saved))
        assertFalse(Guard.matches("4822", saved))
        assertFalse(Guard.matches("", ""))
        assertFalse("ملح مختلف كل مرة", saved == Guard.hash("4821"))
        assertFalse("4821" in saved)
    }

    @Test fun pastSpeedsSurviveSaving() {
        val speed = PastSpeed(17, 7.4, null, true)
        assertEquals(speed, PastSpeed.read(speed.write()))
        assertNull(PastSpeed.read("خربان"))
        assertEquals("قياس حفظته نسخة أقدم", speed, PastSpeed.read("17;7.4;;true"))
        assertEquals("MTN 4G+", PastSpeed.read(PastSpeed(17, 7.4, 1.0, false, "MTN; 4G+").write())!!.label.replace("  ", " "))
    }


    // القيمتان من نص المساعدة في TelephonyShellCommand بكود أندرويد.
    @Test fun masksMatchAndroidHelpText() {
        assertEquals("1000001000000000000", Rat.toBinary(NetMode.Only4.mask))
        assertEquals("10000000000000000000", Rat.toBinary(NetMode.Only5.mask))
    }

    @Test fun parsesShellOutput() {
        assertEquals(NetMode.Only4.mask, Rat.parse("LTE|LTE_CA\n"))
        assertEquals(NetMode.Only5, NetMode.of(Rat.parse("NR")!!))
        val full = "GPRS|EDGE|UMTS|HSDPA|HSUPA|HSPA|LTE|HSPA+|GSM|TD_SCDMA|LTE_CA|NR"
        assertEquals(NetMode.Auto.mask, Rat.parse(full))
        assertNull(Rat.parse("cmd: Can't find service: phone"))
        assertNull(Rat.parse(""))
        assertNull(Rat.parse("UNKNOWN"))
    }

    @Test fun modeIsJudgedByWhatThePhoneSupports() {
        val phone4g = Rat.G2 or Rat.G3 or Rat.G4
        assertEquals(NetMode.No5, NetMode.of(phone4g))
        assertEquals(NetMode.Auto, NetMode.of(phone4g, supported = phone4g))
        assertEquals(NetMode.Only4, NetMode.of(Rat.G4, supported = phone4g))
        assertNull(NetMode.of(0))
        assertEquals(listOf(NetMode.Auto, NetMode.Keep4, NetMode.Only4, NetMode.Only3, NetMode.Only2), NetMode.available(phone4g))
        assertEquals(NetMode.Fast, NetMode.of(Rat.G4 or Rat.G5, supported = phone4g or Rat.G5))
    }

    @Test fun legacyTypesRoundTrip() {
        NetMode.entries.filter { it.floor == 0 }.forEach { assertEquals(it, NetMode.ofLegacy(it.legacyType)) }
        assertNull(NetMode.ofLegacy(8))
    }

    @Test fun signalGrades() {
        assertEquals(Quality.Excellent, Signal.cell(4, -80))
        assertEquals(Quality.VeryWeak, Signal.cell(4, -120))
        assertEquals(Quality.None, Signal.cell(4, null))
        assertEquals(Quality.None, Signal.cell(4, Int.MAX_VALUE))
        assertEquals(3, Signal.lteBand(1300))
        assertEquals(20, Signal.lteBand(6200))
        assertNull(Signal.lteBand(99999))
    }

    @Test fun wifiChannels() {
        assertEquals(1, Channels.of(2412)); assertEquals(13, Channels.of(2472)); assertEquals(14, Channels.of(2484))
        assertEquals(36, Channels.of(5180)); assertEquals(165, Channels.of(5825)); assertEquals(1, Channels.of(5955))
    }

    @Test fun quietestChannelAvoidsStrongNeighbours() {
        fun ap(channel: Int, dbm: Int) = AccessPoint("x", "$channel$dbm", dbm, 2407 + channel * 5, true)
        assertEquals(11, Channels.best24(listOf(ap(1, -40), ap(6, -45), ap(11, -85))))
        // قناة 3 تزعج 1 و6 معًا.
        assertEquals(11, Channels.best24(listOf(ap(3, -40))))
        assertNull(Channels.best24(emptyList()))
    }

    @Test fun verdictStopsAtFirstBrokenLink() {
        val ok = CheckResult(true, wifi = true, quality = Quality.Good, routerMs = 4, internetMs = 40, dnsMs = 20)
        assertEquals(Verdict.Good, Diagnosis.verdict(ok))
        assertEquals(Verdict.NoNetwork, Diagnosis.verdict(CheckResult(online = false, wifi = false)))
        assertEquals(Verdict.Portal, Diagnosis.verdict(ok.copy(portal = true, internetMs = null)))
        assertEquals(Verdict.Router, Diagnosis.verdict(ok.copy(routerMs = null, internetMs = null)))
        assertEquals(Verdict.Provider, Diagnosis.verdict(ok.copy(internetMs = null)))
        assertEquals(Verdict.Dns, Diagnosis.verdict(ok.copy(dnsMs = null)))
        assertEquals(Verdict.Unstable, Diagnosis.verdict(ok.copy(lossPercent = 30)))
        assertEquals(Verdict.Slow, Diagnosis.verdict(ok.copy(internetMs = 400)))
        // إشارة ضعيفة والاتصال جيد: لا نلوم الإشارة.
        assertEquals(Verdict.Good, Diagnosis.verdict(ok.copy(quality = Quality.Weak)))
        assertEquals(Verdict.WeakSignal, Diagnosis.verdict(ok.copy(quality = Quality.Weak, internetMs = null)))
        // راوتر لا يجيب ping والإنترنت يعمل: ليس عطلًا.
        assertEquals(Verdict.Good, Diagnosis.verdict(ok.copy(routerMs = null)))
    }

    @Test fun blockedServerIsNotPacketLoss() {
        val none = List<Int?>(6) { null }
        assertEquals(30 to 0, Diagnosis.summarize(listOf(none, listOf(30, 30, 30))))
        assertEquals(null to 100, Diagnosis.summarize(listOf(none, none)))
        assertEquals(50, Diagnosis.summarize(listOf(listOf(20, null))).second)
    }

    @Test fun offlineScreenNamesTheCause() {
        val off = NetState(loaded = true, phoneAllowed = true, sims = emptyList())
        assertEquals(R.string.offline_data, offlineReason(off))
        assertEquals(R.string.offline_airplane, offlineReason(off.copy(airplane = true)))
        assertEquals(R.string.offline, offlineReason(off.copy(wifiOn = true)))
        assertEquals(R.string.no_sim, offlineReason(off.copy(dataOn = true)))
    }

    @Test fun digitsStayLatinOnArabicPhones() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar-SA-u-nu-arab"))
        try {
            assertEquals(ltr("1.50 GB"), Format.bytes(1_500_000_000))
            assertEquals("12.3", Format.mbps(12.34))
        } finally {
            Locale.setDefault(before)
        }
    }
}

class PlanTest {
    private val today = 20_812L
    private val plan = Plan(limit = 1_000)

    @Test fun dayStartsAtLocalMidnight() {
        assertEquals(Instant.parse("2026-12-24T21:00:00Z").toEpochMilli(), PlanRules.midnight(LocalDate.of(2026, 12, 25), ZoneId.of("Asia/Riyadh")))
        // دمشق 2022: قفزت الساعة من 12 ليلًا إلى الواحدة، فاليوم بدأ بالواحدة.
        assertEquals(Instant.parse("2022-03-24T22:00:00Z").toEpochMilli(), PlanRules.midnight(LocalDate.of(2022, 3, 25), ZoneId.of("Asia/Damascus")))
    }

    @Test fun warnsOnceThenCuts() {
        assertEquals(Move.None, PlanRules.move(plan, 799, true, today))
        assertEquals(Move.Warn, PlanRules.move(plan, 800, true, today))
        assertEquals(Move.None, PlanRules.move(plan.copy(warned = today), 900, true, today))
        assertEquals("يوم جديد، تنبيه جديد", Move.Warn, PlanRules.move(plan.copy(warned = today - 1), 900, true, today))
        assertEquals(Move.Cut, PlanRules.move(plan, 1_000, true, today))
        assertEquals("مطفأة أصلًا", Move.None, PlanRules.move(plan, 1_000, false, today))
    }

    @Test fun neverCutsOnAGuess() {
        assertEquals(Move.None, PlanRules.move(plan, null, true, today))
        assertEquals(Move.None, PlanRules.move(Plan(), 5_000, true, today))
        assertEquals("لا نعيد البيانات لأن القراءة تعذرت", Move.None, PlanRules.move(plan.copy(cut = today), null, false, today))
    }

    @Test fun userMayGoOnUntilMidnight() {
        assertEquals(Move.None, PlanRules.move(plan.copy(free = today), 5_000, true, today))
        assertEquals(Move.Cut, PlanRules.move(plan.copy(free = today - 1), 5_000, true, today))
        assertEquals("تعذر التشغيل فنعيد المحاولة", Move.Resume, PlanRules.move(plan.copy(cut = today, free = today), 5_000, false, today))
    }

    @Test fun dataReturnsOnlyIfWeStoppedIt() {
        val cut = plan.copy(cut = today)
        assertEquals(Move.None, PlanRules.move(cut, 1_200, false, today))
        assertEquals(Move.Resume, PlanRules.move(cut, 0, false, today + 1))
        assertEquals("رُفع الحد", Move.Resume, PlanRules.move(cut.copy(limit = 2_000), 1_200, false, today))
        assertEquals("أُلغي الحد", Move.Resume, PlanRules.move(cut.copy(limit = 0), null, false, today))
        assertEquals("أطفأها المستخدم", Move.None, PlanRules.move(plan, 0, false, today + 1))
    }

    @Test fun nextMark() {
        assertEquals(700L, PlanRules.left(plan, 100, today))
        assertEquals(150L, PlanRules.left(plan, 850, today))
        assertNull(PlanRules.left(plan, 1_000, today))
        assertNull(PlanRules.left(plan.copy(free = today), 100, today))
    }

    @Test fun limitIsReadFromAnyKeyboard() {
        assertEquals("1.5", PlanRules.tidy("١٫٥ غ"))
        assertEquals(1_500_000_000L, PlanRules.bytes("1.5", giga = true))
        assertEquals(500_000_000L, PlanRules.bytes("500", giga = false))
        listOf("", ".", "0", "1.2.3").forEach { assertNull(PlanRules.bytes(it, giga = true)) }
        assertEquals("1.5" to true, PlanRules.typed(1_500_000_000))
        assertEquals("500" to false, PlanRules.typed(500_000_000))
        assertEquals("" to true, PlanRules.typed(0))
    }

    @Test fun planSurvivesSaving() {
        val saved = Plan(5, 4, 3, 2, 1)
        assertEquals(saved, Plan.read(saved.write()))
        assertNull(Plan.read("خربان"))
    }
}

class OnlyTest {
    private val apps = mapOf("whatsapp" to 1, "youtube" to 2, "game" to 3, "twin" to 1)

    @Test fun cutsEverythingElseOnce() {
        val on = Only(on = true, allowed = setOf("whatsapp"))
        val first = OnlyRules.change(apps, on, setOf("game"), again = false)
        // twin يشارك واتساب رقمه، وقطعه يقطع واتساب.
        assertEquals(OnlyRules.Change(setOf("youtube"), setOf("youtube"), emptySet()), first)
        val later = on.copy(cut = first.wanted)
        assertEquals("لا أمر زائد", emptySet<String>(), OnlyRules.change(apps, later, setOf("game"), again = false).cut)
        assertEquals("بعد تشغيل الهاتف", setOf("youtube"), OnlyRules.change(apps, later, setOf("game"), again = true).cut)
    }

    @Test fun turningOffLeavesTheUsersOwnCuts() {
        val off = Only(on = false, allowed = setOf("whatsapp"), cut = setOf("youtube", "game", "gone"))
        val change = OnlyRules.change(apps, off, setOf("game"), again = false)
        assertEquals(setOf("youtube", "gone"), change.restore)
        assertEquals(emptySet<String>(), change.wanted)
    }

    @Test fun sharedNumberStaysCut() {
        val off = Only(cut = setOf("twin"))
        assertEquals(emptySet<String>(), OnlyRules.change(apps, off, setOf("whatsapp"), again = false).restore)
    }

    @Test fun allowingOneMoreRestoresIt() {
        val now = Only(on = true, allowed = setOf("whatsapp", "youtube"), cut = setOf("youtube", "game"))
        val change = OnlyRules.change(apps, now, emptySet(), again = false)
        assertEquals(setOf("youtube"), change.restore)
        assertEquals(setOf("game"), change.wanted)
    }
}

class OutageTest {
    private val minute = 60_000L
    private val down = Roads(wifi = true)
    private val up = Roads(wifi = false)
    private val open = OutageRules.observe(emptyList(), down, 0, 30_000)

    @Test fun countsOnlyWhatWeSaw() {
        assertEquals(listOf(Outage(0, 30_000, wifi = true, open = true)), open)
        assertEquals(listOf(Outage(0, 90_000, true)), OutageRules.observe(open, up, 90_000, 90_000))
        // عاد ونحن لا ننظر.
        assertEquals(listOf(Outage(0, 30_000, true)), OutageRules.observe(open, up, 20 * minute, 20 * minute))
        // خرج من البيت والانقطاع قائم.
        assertEquals(listOf(Outage(0, 30_000, true)), OutageRules.observe(open, Roads(), minute, minute))
        assertEquals(emptyList<Outage>(), OutageRules.observe(emptyList(), up, 0, 0))
    }

    @Test fun flickerIsOneOutage() {
        val closed = OutageRules.observe(open, up, minute, minute)
        assertEquals(listOf(Outage(0, 3 * minute, true, open = true)), OutageRules.observe(closed, down, 2 * minute, 3 * minute))
        assertEquals(listOf(10 * minute, 0L), OutageRules.observe(closed, down, 10 * minute, 11 * minute).map { it.start })
    }

    @Test fun longSilenceIsNotOneOutage() {
        assertEquals(1, OutageRules.observe(open, down, 40 * minute, 40 * minute).size)
        assertEquals(listOf(true, false), OutageRules.observe(open, down, 120 * minute, 121 * minute).map { it.open })
    }

    @Test fun mobileAndWifiAreSeparate() {
        val both = OutageRules.observe(open, Roads(wifi = true, mobile = true), minute, minute)
        assertEquals(listOf(false, true), both.map { it.wifi })
        assertEquals(listOf(true, false), OutageRules.observe(both, Roads(wifi = false, mobile = true), 2 * minute, 2 * minute).map { it.open })
    }

    @Test fun keepsTheLastHundred() {
        var log = emptyList<Outage>()
        repeat(130) { log = OutageRules.observe(log, down, it * 60 * minute, it * 60 * minute) }
        assertEquals(100, log.size)
        assertEquals(129 * 60 * minute, log.first().start)
        assertEquals(log, log.map { Outage.read(it.write()) })
        assertNull(Outage.read("خربان"))
    }

    @Test fun reportIsPlainText() {
        val words = OutageWords("سجل", "البيت", "الهاتف", "من %1\$s إلى %2\$s، %3\$s", "من %1\$s مستمر، %2\$s", "العدد %1\$s، %2\$s", "%1\$s س %2\$s د", "%1\$s د", "لحظات")
        val log = listOf(
            Outage(120 * minute, 125 * minute, wifi = true, open = true), Outage(70 * minute, 70 * minute, wifi = false), Outage(0, 65 * minute, wifi = true),
        )
        assertEquals(
            """
            سجل

            البيت
            من 1970/1/1 00:00 إلى 1970/1/1 01:05، 1 س 5 د
            من 1970/1/1 02:00 مستمر، 5 د
            العدد 2، 1 س 10 د

            الهاتف
            من 1970/1/1 01:10 إلى 1970/1/1 01:10، لحظات
            العدد 1، لحظات
            """.trimIndent(),
            OutageRules.report(log, words, ZoneId.of("UTC")),
        )
    }
}

class ModeSwitchTest {
    private class FakeModem(var accepts: Boolean = true, val answer: (mask: Long, reads: Int) -> Sim?) : Modem {
        val masks = mutableListOf<Long>()
        var reads = 0
        var before: Long? = NetMode.Auto.mask
        var kept = 0
        val undos = mutableListOf<Long>()
        override suspend fun current(sim: Sim) = before
        override suspend fun keep(sim: Sim) { kept++ }
        override suspend fun allow(sim: Sim, mask: Long, undo: Long): Boolean {
            undos += undo
            if (accepts) masks += mask
            return accepts
        }
        override suspend fun read(subId: Int) = answer(masks.last(), reads++)
    }

    private fun sim(gen: Int, inService: Boolean = true, standalone: Boolean = false) =
        Sim(1, 0, "S", gen, "", -90, null, true, inService, standalone)

    // الانتظار الحقيقي 35 ثانية، فنشغّل الاختبار بساعة وهمية.
    private fun run(modem: Modem, from: Sim, to: NetMode): SwitchResult {
        var result: SwitchResult? = null
        kotlinx.coroutines.test.runTest { result = ModeSwitch(modem).apply(from, to) }
        return result!!
    }

    @Test fun appliesWhenNetworkComesBack() {
        val modem = FakeModem { _, reads -> if (reads < 3) sim(0, inService = false) else sim(4) }
        assertEquals(SwitchResult.Applied, run(modem, sim(4), NetMode.Only4))
        assertEquals(listOf(NetMode.Only4.mask), modem.masks)
    }

    @Test fun revertsWhenNetworkIsLost() {
        val modem = FakeModem { mask, _ -> if (mask == NetMode.Only5.mask) sim(0, inService = false) else sim(4) }
        assertEquals(SwitchResult.Reverted, run(modem, sim(4), NetMode.Only5))
        assertEquals(listOf(NetMode.Only5.mask, NetMode.Auto.mask), modem.masks)
    }

    @Test fun revertsToTheExactPreviousMask() {
        // قناع لا يطابق أي وضع نعرفه، كما قد تضبطه الشركة.
        val odd = Rat.G4 or Rat.G2
        val modem = FakeModem { _, _ -> sim(0, inService = false) }.apply { before = odd }
        assertEquals(SwitchResult.Reverted, run(modem, sim(4), NetMode.Only3))
        assertEquals(odd, modem.masks.last())
        assertEquals("مؤقت الصدفة يحمل القناع نفسه", odd, modem.undos.first())
    }

    @Test fun nsaIconIsNotProofOf5gOnly() {
        // المودم يبقى على 4G مع أيقونة 5G ثواني ثم يسقط.
        val modem = FakeModem { mask, reads ->
            if (mask != NetMode.Only5.mask) sim(4) else if (reads < 6) sim(5, standalone = false) else sim(0, inService = false)
        }
        assertEquals(SwitchResult.Reverted, run(modem, sim(5), NetMode.Only5))
    }

    /** تبديل سريع بين الخيارات: آخر ضغطة تُكتب بلا انتظار التحقق، والرجوع يكون إلى ما قبل الأولى. */
    @Test fun lastTapWinsAtOnce() = kotlinx.coroutines.test.runTest {
        val written = mutableListOf<Pair<Long, Long>>()
        val modem = object : Modem {
            override suspend fun current(sim: Sim) = written.lastOrNull()?.first ?: NetMode.Auto.mask
            override suspend fun keep(sim: Sim) = Unit
            override suspend fun allow(sim: Sim, mask: Long, undo: Long): Boolean {
                kotlinx.coroutines.delay(1_000)
                written += mask to undo
                return true
            }
            override suspend fun read(subId: Int) = sim(0, inService = false)
        }
        val results = mutableListOf<SwitchResult?>()
        fun tap(mode: NetMode, from: Sim) = launch { results += ModeSwitch.run(modem, from, mode) }
        tap(NetMode.Only4, sim(4))
        kotlinx.coroutines.delay(3_000)
        assertEquals(mapOf(1 to NetMode.Only4), ModeSwitch.wanted.value)
        tap(NetMode.Only5, sim(0, inService = false))
        kotlinx.coroutines.delay(10)
        assertEquals("تظهر مختارة في الحال", mapOf(1 to NetMode.Only5), ModeSwitch.wanted.value)
        val last = tap(NetMode.Only3, sim(0, inService = false))
        kotlinx.coroutines.delay(2_500)
        assertEquals(NetMode.Only3.mask to NetMode.Auto.mask, written.last())
        last.join()
        assertEquals(listOf(null, null, SwitchResult.Reverted), results.sortedBy { it != null })
        assertEquals("إلى ما قبل الضغطة الأولى", NetMode.Auto.mask, written.last().first)
        assertTrue(ModeSwitch.wanted.value.isEmpty())
    }

    @Test fun shellGuardStaysArmedWhenRevertFails() {
        val modem = FakeModem { _, _ -> sim(0, inService = false) }
        val failing = object : Modem by modem {
            override suspend fun allow(sim: Sim, mask: Long, undo: Long) = undo > 0 && modem.allow(sim, mask, undo)
        }
        assertEquals(SwitchResult.Stuck, run(failing, sim(4), NetMode.Only3))
        assertEquals(0, modem.kept)
    }

    @Test fun tellsWhenPhoneStaysOnOldNetwork() {
        assertEquals(SwitchResult.NotChanged, run(FakeModem { _, _ -> sim(3) }, sim(3), NetMode.Only4))
    }

    @Test fun rejectedCommandIsFailure() {
        assertEquals(SwitchResult.Failed, run(FakeModem(accepts = false) { _, _ -> null }, sim(4), NetMode.Only4))
    }

    @Test fun simWithoutServiceIsNotReverted() {
        val modem = FakeModem { _, _ -> sim(0, inService = false) }
        assertEquals(SwitchResult.Unverified, run(modem, sim(0, inService = false), NetMode.Only3))
        assertEquals(1, modem.masks.size)
    }

    @Test fun vpnIsBlamedOnlyWhenSomethingIsWrong() {
        val r = CheckResult(true, true, quality = Quality.Good, vpn = true)
        assertEquals(Verdict.Vpn, Diagnosis.verdict(r))
        assertEquals(Verdict.Router, Diagnosis.verdict(r.copy(vpn = false)))
        assertEquals(Verdict.Good, Diagnosis.verdict(r.copy(internetMs = 90, dnsMs = 40, mbps = 5.0)))
        assertEquals(false, Tuning.needsReconnect(r))
    }

    @Test fun inspectionNamesOnlyWhatItRead() {
        val wifi = com.khaled.mawja.router.RouterWifi("0", "Home", password = "0944123456", channel = 6, limit = 2)
        fun device(n: Int, bytes: Long) = com.khaled.mawja.router.Device("AA:$n", "192.168.1.$n", bytes = bytes)
        val state = com.khaled.mawja.router.RouterState(
            phase = com.khaled.mawja.router.Phase.Ready, skills = setOf(com.khaled.mawja.router.Skill.Channel), wifi = listOf(wifi), factoryLogin = true, myIp = "192.168.1.9",
            devices = listOf(device(2, 3_000_000_000), device(3, 100_000_000), device(4, 100_000_000)),
        )
        fun kinds(s: com.khaled.mawja.router.RouterState) = com.khaled.mawja.router.Inspect.run(s).map { it.kind.name }
        assertEquals(listOf("FactoryLogin", "EasyKey", "Full", "Hungry"), kinds(state))
        assertEquals(emptyList<String>(), kinds(state.copy(factoryLogin = false, devices = emptyList(), wifi = listOf(wifi.copy(password = "zaytoun-2024x")))))
        assertEquals("كلمة لا يكشفها الراوتر لا يُحكم عليها", emptyList<String>(), kinds(state.copy(factoryLogin = false, devices = emptyList(), wifi = listOf(wifi.copy(password = null)))))
    }

    @Test fun routerWatchTellsOnlyWhatIsNew() {
        fun device(mac: String) = com.khaled.mawja.router.Device(mac, "192.168.1.5")
        val easy = com.khaled.mawja.router.Finding(com.khaled.mawja.router.Kind.EasyKey, "Home")
        val home = com.khaled.mawja.router.RouterState(devices = listOf(device("A"), device("B")))
        val watch = com.khaled.mawja.router.RouterWatch
        val first = watch.compare(com.khaled.mawja.router.Seen(), "r1", home, listOf(easy), 1)
        assertEquals("أجهزة البيت ليست غريبة في أول مرة", 0, first.strangers.size)
        assertEquals(setOf("EasyKey"), first.problems)
        val saved = com.khaled.mawja.router.Seen.read(first.seen.write())
        assertEquals(first.seen, saved)
        val second = watch.compare(saved, "r1", home.copy(devices = home.devices + device("C")), listOf(easy), 2)
        assertEquals(listOf("C"), second.strangers.map { it.mac })
        assertEquals("لا نكرر التنبيه نفسه", emptySet<String>(), second.problems)
        assertEquals("راوتر آخر: كل أجهزته جديدة علينا فلا تُسمى غريبة", 0, watch.compare(saved, "r2", home, emptyList(), 3).strangers.size)
    }

    @Test fun familyAnswersAreRead() {
        val names = com.khaled.mawja.router.FamilyNames
        val question = names.question("pornhub.com", 7)
        fun answer(vararg ip: Int) = question.copyOf().also { it[7] = 1 } + byteArrayOf(0xC0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 30, 0, 4) + ip.map { it.toByte() }.toByteArray()
        fun opens(data: ByteArray) = names.opens(data, data.size, question.size)
        assertEquals(true, opens(answer(66, 254, 114, 41)))
        assertEquals("عنوان فارغ يعني محجوب", false, opens(answer(0, 0, 0, 0)))
        assertEquals("صفحة الحجب", false, opens(answer(94, 140, 14, 35)))
        assertEquals("الاسم مرفوض", false, opens(question))
        assertEquals(false, names.covers(emptyList()))
        assertEquals(true, names.covers(listOf("1.1.1.3", "1.0.0.3")))
        assertEquals("خادم عادي بينها يفتح الباب", false, names.covers(listOf("1.1.1.3", "8.8.8.8")))
    }

    @Test fun freshKeysAreAccepted() = repeat(50) {
        val key = com.khaled.mawja.router.Inspect.freshKey()
        assertEquals(true, com.khaled.mawja.router.validKey(key))
        assertEquals(false, com.khaled.mawja.router.Inspect.easy(key, "Home"))
    }

    @Test fun wideInspectionCoversLineAirAndSettings() {
        val wifi = RouterWifi("0", "Home", password = "zaytoun-2024x", channel = 1, width = Width.W40, cipher = Cipher.Mixed, legacy = false, hidden = true, wps = true)
        val state = RouterState(
            phase = Phase.Ready, skills = Skill.entries.toSet(), parts = Part.entries.toSet(), wifi = listOf(wifi), remote = false,
            line = Line(true, 8000, 900, downMargin = 4.5, downLoss = 48.0, maxDown = 8200, modulation = Modulation.Adsl2Plus),
        )
        fun ap(name: String, channel: Int, dbm: Int) = AccessPoint(name, name, dbm, 2407 + channel * 5, true)
        val points = listOf(ap("Home", 1, -45), ap("a", 1, -50), ap("b", 2, -60))
        val link = WifiLink("Home", -48, 2412, 72, "192.168.1.5")
        val audit = Inspect.audit(state, Outside(points, link, Speed(idleMs = 40, loadedMs = 900), "192.168.0.1"))
        assertEquals(
            setOf(Kind.WeakCipher, Kind.Wps, Kind.Hidden, Kind.Crowded, Kind.Wide, Kind.Noisy, Kind.Long, Kind.Stable, Kind.TwoRouters, Kind.Loaded),
            audit.findings.map { it.kind }.toSet(),
        )
        assertTrue(audit.fine.containsAll(listOf(Kind.Open, Kind.EasyKey, Kind.FactoryLogin, Kind.Remote, Kind.Legacy, Kind.Band, Kind.Far, Kind.Headroom)))
        assertTrue("لا بند في القائمتين معًا", audit.fine.none { kind -> audit.findings.any { it.kind == kind } })
        val tune = Inspect.tunes(audit.findings, state.parts).values.single()
        assertEquals(Tune(channel = 11, width = Width.W20, cipher = Cipher.Aes, show = true, wpsOff = true), tune)
        assertFalse(Inspect.took(wifi, tune))
        assertTrue(Inspect.took(wifi.copy(channel = 11, width = Width.W20, cipher = Cipher.Aes, hidden = false, wps = false), tune))
    }

    @Test fun inspectionWithoutEnteringTheRouter() {
        val points = listOf(AccessPoint("Home", "h", -50, 2412, true, Width.W20, Cipher.Tkip, legacy = true, wps = true))
        val audit = Inspect.audit(RouterState(), Outside(points, WifiLink("Home", -50, 2412, 54, null)))
        assertEquals(setOf(Kind.WeakCipher, Kind.Wps, Kind.Legacy), audit.findings.map { it.kind }.toSet())
        assertFalse("راوتر لا يكتب G.DMT لا نعرض له الوضع الأثبت", fixable(com.khaled.mawja.router.Finding(Kind.Stable), setOf(Skill.Modulation)))
        assertTrue(fixable(com.khaled.mawja.router.Finding(Kind.Faster), setOf(Skill.Modulation)))
        assertTrue("لا إصلاح بلا دخول", audit.findings.none { fixable(it, Skill.entries.toSet(), Part.entries.toSet()) })
        assertEquals("بلا أي قراءة لا نقول شيئًا", 0, Inspect.audit(RouterState()).size)
    }

    @Test fun quietLineIsOfferedMore() {
        val line = Line(true, 7600, 800, downMargin = 22.0, downLoss = 18.0, maxDown = 7700, modulation = Modulation.GDmt)
        val state = RouterState(phase = Phase.Ready, line = line)
        assertEquals(listOf(Kind.Faster), Inspect.audit(state).findings.map { it.kind }.filter { it != Kind.FactoryLogin })
        val capped = state.copy(line = line.copy(downRate = 2_000, maxDown = 19_000, modulation = Modulation.Adsl2Plus))
        assertEquals(listOf(Finding(Kind.Headroom, "19")), Inspect.audit(capped).findings)
    }

    @Test fun airAndHopsAreRead() {
        assertEquals(Cipher.Mixed, Air.cipher("[WPA-PSK-TKIP+CCMP][RSN-PSK-CCMP][ESS][WPS]"))
        assertEquals(Cipher.Aes, Air.cipher("[RSN-PSK-CCMP][ESS]"))
        assertEquals(Cipher.Tkip, Air.cipher("[WPA-PSK-TKIP][ESS]"))
        assertEquals(Cipher.Wep, Air.cipher("[WEP][ESS]"))
        assertNull(Air.cipher("[ESS]"))
        val reply = "PING 1.1.1.1 (1.1.1.1) 56(84) bytes of data.\nFrom %s icmp_seq=1 Time to live exceeded"
        assertEquals("192.168.0.1", Hops.second(reply.format("192.168.0.1"), "192.168.1.1"))
        assertNull("عنوان الشركة", Hops.second(reply.format("10.20.0.1"), "192.168.1.1"))
        assertNull(Hops.second(reply.format("192.168.1.1"), "192.168.1.1"))
        assertNull(Hops.second("", "192.168.1.1"))
    }

    @Test fun savedLoginOpensByItself() {
        val pass = com.khaled.mawja.router.Pass("admin", "x", place = "بيتنا")
        assertTrue(pass.opens("بيتنا"))
        assertTrue("بلا إذن الموقع لا نعرف اسم الشبكة، وندخل", pass.opens(null))
        assertFalse("راوتر الجيران", pass.opens("الجيران"))
        assertTrue(pass.copy(place = null).opens("بيتنا"))
        assertFalse("رُفضت من قبل: بضغطة لا وحدنا", pass.copy(doubt = true).opens(null))
    }
}
