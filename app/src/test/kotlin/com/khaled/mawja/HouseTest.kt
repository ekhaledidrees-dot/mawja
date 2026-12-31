package com.khaled.mawja

import com.khaled.mawja.house.Every
import com.khaled.mawja.house.House
import com.khaled.mawja.house.Linked
import com.khaled.mawja.house.Person
import com.khaled.mawja.house.Rules
import com.khaled.mawja.house.Track
import com.khaled.mawja.house.Why
import com.khaled.mawja.house.plan
import com.khaled.mawja.house.save
import com.khaled.mawja.router.Advice
import com.khaled.mawja.router.Change
import com.khaled.mawja.router.Knob
import com.khaled.mawja.router.Line
import com.khaled.mawja.router.Modulation
import com.khaled.mawja.router.Mtu
import com.khaled.mawja.router.Raise
import com.khaled.mawja.router.Raising
import com.khaled.mawja.router.Setting
import com.khaled.mawja.router.Undo
import com.khaled.mawja.router.Width
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class HouseTest {
    private val giga = 1_000_000_000L
    private val today = LocalDate.of(2026, 12, 26)
    private val day = today.toEpochDay()
    private val sami = Person("1", "سامي", setOf("A"), limit = 50 * giga)

    @Test fun counting() {
        var house = House().see(mapOf("A" to 900 * giga, Track.HOUSE to 2_000 * giga), day)
        assertEquals("ما قبل التثبيت لا يُحسب", 0, house.used("A", 0))
        house = house.copy(at = 1).see(mapOf("A" to 903 * giga, "B" to 2 * giga, Track.HOUSE to 2_010 * giga), day)
        assertEquals(3 * giga, house.used("A", day))
        assertEquals("جهاز ظهر بعد البداية يُحسب كله", 2 * giga, house.used("B", day))
        house = house.see(mapOf("A" to giga), day + 1)
        assertEquals("أُعيد تشغيل الراوتر", 4 * giga, house.used("A", day))
        assertEquals(giga, house.used("A", day + 1))
        assertEquals("راوتر جديد: بداية جديدة والأيام باقية", 4 * giga, house.copy(at = 0).see(mapOf("A" to 77 * giga), day + 2).used("A", 0))
    }

    private fun state(at: Long, vararg bytes: Pair<String, Long?>) =
        com.khaled.mawja.router.RouterState(devices = bytes.map { (mac, count) -> com.khaled.mawja.router.Device(mac, bytes = count) }, readAt = at)

    private val hour = 3_600_000L

    @Test fun anOldReadingIsNotARestart() {
        fun count(house: House, state: com.khaled.mawja.router.RouterState) = com.khaled.mawja.house.Housekeeper.count(house, state, "r", day)
        var house = count(House(), state(hour, "A" to 50 * giga))
        house = count(house, state(2 * hour, "A" to 51 * giga))
        assertEquals(giga, house.used("A", day))
        assertEquals("شاشة بقيت مفتوحة بأرقام أقدم مما عدّته الخلفية", giga, count(house, state(hour, "A" to 50 * giga)).used("A", day))
        assertEquals(2 * giga, count(count(house, state(hour, "A" to 50 * giga)), state(3 * hour, "A" to 52 * giga)).used("A", day))
    }

    @Test fun anEmptyReadingIsNotTheStart() {
        fun count(house: House, state: com.khaled.mawja.router.RouterState) = com.khaled.mawja.house.Housekeeper.count(house, state, "r", day)
        var house = count(count(House(), state(hour)), state(2 * hour, "A" to null))
        house = count(house, state(3 * hour, "A" to 50 * giga))
        assertEquals("ما قبل البداية لا يُحسب", 0, house.used("A", 0))
        val total = count(House(), state(hour).copy(total = 9 * giga))
        assertEquals("عدّاد البيت وصل قبل عدّادات الأجهزة", 0, count(total, state(2 * hour, "A" to 50 * giga)).used("A", 0))
        val slow = state(4 * hour, "A" to 90 * giga).copy(line = Line(true, 8_000, 1_000))
        assertEquals("خط بسرعة 8 ميغا لا يسحب 40 غيغا في ساعة", 0, count(house, slow).used("A", 0))
    }

    @Test fun heldDevicesKeepTheRoundsAlive() {
        val house = House(held = setOf("A"))
        assertTrue(house.active)
        assertEquals("حُذف صاحبه، فنفتحه", mapOf("A" to false), Rules.moves(house, listOf(Rules.Seen("A", true, false)), today, 600))
        val linked = House(linked = listOf(Linked("p", "A")), people = listOf(sami.copy(devices = setOf("p")))).unlink("p")
        assertEquals("يبقى لصاحبه بعد إلغاء الربط", setOf("A"), linked.people.single().devices)
        assertTrue(linked.linked.isEmpty())
    }

    @Test fun linkedPhoneIsCountedOnce() {
        var house = House(at = 1, linked = listOf(Linked("p1")), people = listOf(sami)).see(mapOf("A" to 5 * giga), day).link("p1", "A")
        house = house.take("p1", mapOf(day to 7 * giga))
        assertEquals(setOf("p1"), house.people.single().devices)
        assertEquals(7 * giga, house.used(house.people.single(), today))
        assertEquals(7 * giga, Rules.known(house, day))
        assertEquals(mapOf("A" to true), Rules.moves(house.copy(people = house.people.map { it.copy(limit = giga) }), listOf(Rules.Seen("A", false, false)), today, 600))
    }

    @Test fun periods() {
        assertEquals(LocalDate.of(2026, 12, 1).toEpochDay(), Rules.start(Every.Month, today, 1))
        assertEquals(LocalDate.of(2026, 11, 28).toEpochDay(), Rules.start(Every.Month, today, 28))
        assertEquals("شباط بلا يوم 31", LocalDate.of(2026, 2, 28).toEpochDay(), Rules.start(Every.Month, LocalDate.of(2026, 3, 5), 31))
        assertEquals(LocalDate.of(2027, 1, 1), Rules.next(today, 1))
        assertEquals(LocalDate.of(2026, 12, 28), Rules.next(today, 28))
        assertEquals("السبت", today.toEpochDay(), Rules.start(Every.Week, today, 1))
        assertEquals(LocalDate.of(2026, 12, 19).toEpochDay(), Rules.start(Every.Week, today.minusDays(1), 1))
    }

    @Test fun reasons() {
        fun why(person: Person, used: Long, minute: Int = 600) = Rules.why(person, used, day, minute)
        assertNull(why(sami, 49 * giga))
        assertEquals(Why.Over, why(sami, 50 * giga))
        assertNull("تنبيه فقط", why(sami.copy(cut = false), 80 * giga))
        assertNull("زيادة", why(sami.copy(extra = 5 * giga, extraFrom = day), 52 * giga))
        assertEquals("زيادة فترة سابقة لا تنفع", Why.Over, why(sami.copy(extra = 5 * giga, extraFrom = day - 30), 52 * giga))
        assertEquals(Why.Paused, why(sami.copy(paused = true), 0))
        val sleeper = sami.copy(sleep = 1_380 to 420)
        assertEquals(Why.Sleep, why(sleeper, 0, 1_400))
        assertEquals(Why.Sleep, why(sleeper, 0, 60))
        assertNull(why(sleeper, 0, 420))
    }

    @Test fun movesNeverTouchTheOwnerNorHisOwnBlocks() {
        val house = House(people = listOf(sami.copy(devices = setOf("A", "ME"), paused = true)), held = setOf("C"))
        val seen = listOf(Rules.Seen("A", false, false), Rules.Seen("ME", false, true), Rules.Seen("C", true, false), Rules.Seen("D", true, false))
        assertEquals("منع A وفتح ما منعناه نحن، وهاتف صاحب البيت وما منعه بيده كما هما", mapOf("A" to true, "C" to false), Rules.moves(house, seen, today, 600))
        assertEquals(emptyMap<String, Boolean>(), Rules.moves(house.copy(held = setOf("A")), listOf(Rules.Seen("A", true, false)), today, 600))
    }

    @Test fun alertsOnce() {
        val house = House(people = listOf(sami), tracks = mapOf("A" to Track(0, mapOf(day to 41 * giga))), plan = 100 * giga)
        val news = Rules.news(house, today)
        assertEquals(listOf("سامي" to 80), news.map { it.name to it.percent })
        assertTrue(Rules.news(house.copy(told = news.map { it.key }.toSet()), today).isEmpty())
        val more = house.copy(told = news.map { it.key }.toSet(), tracks = mapOf("A" to Track(0, mapOf(day to 100 * giga))))
        assertEquals(listOf("سامي" to 100, null to 100), Rules.news(more, today).map { it.name to it.percent })
    }

    @Test fun planPrediction() {
        val days = (0L..9L).associate { day - it to 10 * giga }
        val house = House(plan = 140 * giga, renews = 1, tracks = mapOf(Track.HOUSE to Track(0, days)))
        assertEquals(today.plusDays(4), Rules.runsOut(house, today))
        assertNull("تكفي حتى التجدد", Rules.runsOut(house.copy(plan = 500 * giga), today))
        assertNull("يومان لا يكفيان للحكم", Rules.runsOut(house.copy(tracks = mapOf(Track.HOUSE to Track(0, days.filterKeys { it >= day - 1 }))), today))
        val told = house.plan(140 * giga, 1, 110 * giga, today)
        assertEquals("ما كتبه يشمل ما عددناه", 110 * giga, Rules.whole(told, Rules.start(Every.Month, today, 1)))
        assertEquals(8, Rules.untilNext(House(people = listOf(sami.copy(sleep = 608 to 700))), 600))
        assertEquals(840, Rules.untilNext(House(), 600))
    }

    @Test fun saving() {
        var house = House().save(Person("", "أ", setOf("A", "B")))
        house = house.save(Person("", "ب", setOf("B"), sleep = 1 to 2))
        assertEquals("الجهاز لصاحب واحد", listOf(setOf("A"), setOf("B")), house.people.map { it.devices })
        house = house.copy(plan = 5, linked = listOf(Linked("p", "B"), Linked("q")), tracks = mapOf("A" to Track(4, mapOf(day to 3L))), held = setOf("A"), told = setOf("k"), names = mapOf("A" to "هاتف"), router = "r", at = 9, spent = 1, spentFrom = 2)
        assertEquals(house, House.read(house.write()))
        assertNull(House.read("{"))
    }

    // ---- إعدادات الراوتر ----

    private fun best(knob: Knob, value: String, mtu: Int? = null, line: Line? = null, choices: List<String> = emptyList()) =
        Advice.of(listOf(Setting(knob, value, choices = choices)), line, mtu, 6).single().better

    @Test fun advice() {
        assertEquals("100", best(Knob.Power, "50"))
        assertEquals("الأقرب مما يقبله", "80", best(Knob.Power, "50", choices = listOf("20", "50", "80")))
        assertNull(best(Knob.Power, "100"))
        assertEquals("on", best(Knob.Wmm, "off"))
        assertNull(best(Knob.Wmm, "on"))
        assertEquals("2346", best(Knob.Rts, "512"))
        assertNull(best(Knob.Rts, "2347"))
        assertEquals("1452", best(Knob.Mtu, "1492", mtu = 1452))
        assertNull(best(Knob.Mtu, "1480", mtu = 1480))
        assertNull(best(Knob.Mtu, "1480"))
        assertEquals("always", best(Knob.Dial, "demand"))
        assertEquals("off", best(Knob.Cap, "2000", line = Line(true, downRate = 8_000)))
        assertNull(best(Knob.Cap, "8000", line = Line(true, downRate = 8_000)))
        assertNull("لا نحكم بلا سرعة الخط", best(Knob.Cap, "2000"))
        assertEquals("off", best(Knob.Dmz, "192.168.1.7"))
        assertNull("يُعرض ولا يُقترح", best(Knob.Upnp, "on"))
        assertNull(Advice.of(listOf(Setting(Knob.Wmm, "off"))).single().change)
        assertEquals(Change(Knob.Wmm, "on", "0"), Advice.of(listOf(Setting(Knob.Wmm, "off", "0", writable = true))).single().change)
    }

    @Test fun raising() {
        fun of(rate: Int, margin: Double, loss: Double, max: Int? = null, mode: Modulation = Modulation.Adsl2Plus, speed: Double? = null) = Raising.of(Line(true, rate, 900, margin, 9.0, loss, max, mode), speed)!!
        assertEquals(9_500, Raising.usual(40.0))
        assertEquals(8_300, Raising.usual(42.5))
        assertEquals(1_000, Raising.usual(80.0))
        assertEquals("نقي وبعيد عن حدّه: الشركة تحدد السرعة", listOf(Raise.AskPlan), of(4_096, 18.0, 30.0).todo)
        assertEquals(listOf(Raise.FastMode), of(8_000, 14.0, 20.0, mode = Modulation.GDmt).todo)
        assertEquals("مشوّش", listOf(Raise.Clean), of(3_000, 4.0, 35.0).todo)
        assertEquals(listOf(Raise.Long), of(5_000, 8.0, 52.0).todo)
        assertEquals(listOf(Raise.Wifi), of(9_000, 7.0, 40.0, speed = 3.0).todo)
        of(9_400, 7.0, 40.0, speed = 8.0).let { assertEquals(listOf(Raise.Best), it.todo); assertFalse(it.room) }
        of(8_000, 12.0, 38.0, max = 13_000).let { assertTrue(it.measured && it.room); assertEquals(13_000, it.reach) }
        assertNull(Raising.of(Line(false)))
        assertNull(Raising.of(Line(true, 8_000)))
    }

    @Test fun packetSize() {
        assertEquals(1_492, Mtu.search { it <= 1_492 })
        assertEquals(1_500, Mtu.search { true })
        assertNull(Mtu.search { false })
    }

    @Test fun undoKeepsTheFirstValue() {
        val undo = Undo("r").plus(listOf(Change(Knob.Power, "50", "0")), listOf(Undo.Wifi("0", 3, Width.W40)))
            .plus(listOf(Change(Knob.Power, "100", "0"), Change(Knob.Mtu, "1400")), listOf(Undo.Wifi("0", 11, Width.W20), Undo.Wifi("1", null, null)))
        assertEquals(listOf(Change(Knob.Power, "50", "0"), Change(Knob.Mtu, "1400")), undo.settings)
        assertEquals(listOf(Undo.Wifi("0", 3, Width.W40), Undo.Wifi("1", null, null)), undo.wifi)
        assertEquals(undo, Undo.read(undo.write()))
        assertEquals(Undo(), Undo.read(""))
    }

    @Test fun loginTypedInTheRouterPage() {
        assertEquals("admin" to "a\"b", com.khaled.mawja.router.typed("""["admin","a\"b"]"""))
        assertNull(com.khaled.mawja.router.typed(""))
        assertNull(com.khaled.mawja.router.typed("null"))
        assertNull(com.khaled.mawja.router.typed("""["admin",""]"""))
    }
}
