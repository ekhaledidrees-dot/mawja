package com.khaled.mawja

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldTest {
    private var past = Past()
    private val min = 60_000L

    /** يمر بالقواعد كما يفعل التطبيق: يرى ثم يقرر. */
    private fun at(now: Long, gen: Int, inService: Boolean = true, inCall: Boolean = false, floor: Int = 4): HoldMove {
        val look = Look(gen, inService, inCall)
        past = HoldRules.see(past, look, floor, now)
        return HoldRules.move(past, look, floor, now)
    }

    private fun lifted(now: Long, ok: Boolean?) {
        past = HoldRules.ended(past, ok, now)
    }

    @Test fun liftsOnlyAfterTenSecondsBelow() {
        assertEquals(HoldMove.Rest, at(0, 4))
        assertEquals(HoldMove.Wait(20_000), at(10_000, 3))
        assertEquals(HoldMove.Wait(20_000), at(19_999, 2))
        assertEquals(HoldMove.Lift, at(20_000, 3))
    }

    @Test fun shortDipStartsTheCountAgain() {
        at(0, 3)
        assertEquals(HoldMove.Rest, at(3_000, 4))
        assertEquals(HoldMove.Wait(14_000), at(4_000, 3))
    }

    @Test fun fifthFloorTreats4gAsLow() {
        at(0, 4, floor = 5)
        assertEquals(HoldMove.Lift, at(10_000, 4, floor = 5))
        assertEquals(HoldMove.Rest, at(10_000, 5, floor = 5))
    }

    @Test fun noServiceIsLeftToThePhone() {
        at(0, 3)
        assertEquals(HoldMove.Rest, at(60_000, 0, inService = false))
        assertEquals("رقم الجيل غير معروف", HoldMove.Rest, at(60_000, 0))
        assertEquals(HoldMove.Wait(71_000), at(61_000, 3))
    }

    @Test fun neverDuringACallNorRightAfterIt() {
        at(0, 4)
        at(10_000, 3)
        assertTrue(at(12_000, 3, inCall = true) is HoldMove.Wait)
        assertTrue(at(200_000, 3, inCall = true) is HoldMove.Wait)
        assertEquals("ثماني ثوانٍ بعد نهايتها", HoldMove.Wait(218_000), at(210_000, 3))
        assertEquals(HoldMove.Lift, at(218_000, 3))
    }

    @Test fun failuresAreSpacedOut() {
        var now = 0L
        for (wait in listOf(3, 10, 20, 30, 60, 60)) {
            at(now, 3)
            now = maxOf(now + 10_000, past.retryAt)
            assertEquals(HoldMove.Lift, at(now, 3))
            now += 25_000
            lifted(now, false)
            assertEquals(now + wait * min, past.retryAt)
            assertEquals(HoldMove.Wait(now + wait * min), at(now, 3))
        }
    }

    @Test fun fallingBackWithinAMinuteCountsAsFailure() {
        at(0, 3)
        at(6_000, 3)
        lifted(10_000, true)
        at(10_100, 4)
        assertEquals(HoldMove.Wait(50_000), at(40_000, 3))
        assertEquals("يُحسب مرة واحدة", HoldMove.Wait(50_000 + 3 * min), at(50_000, 3))
        assertEquals(HoldMove.Wait(50_000 + 3 * min), at(54_000, 3))
        assertEquals(1, past.fails)
        // ثانية: التباعد يكبر.
        at(50_000 + 3 * min, 3)
        lifted(300_000, true)
        at(300_100, 4)
        at(310_000, 3)
        assertEquals(HoldMove.Wait(320_000 + 10 * min), at(320_000, 3))
    }

    @Test fun aCallThatPullsThePhoneDownIsNotWeakSignal() {
        at(0, 3)
        at(6_000, 3)
        lifted(10_000, true)
        at(10_100, 4)
        at(30_000, 3) // الشبكة تنزل أولًا، ثم يرن الهاتف.
        at(33_000, 3, inCall = true)
        at(90_000, 3)
        assertEquals(HoldMove.Lift, at(98_000, 3))
        assertEquals(0, past.fails)
    }

    @Test fun fiveSteadyMinutesForgiveThePast() {
        at(0, 3)
        lifted(10_000, false)
        lifted(20_000, false)
        assertEquals(2, past.fails)
        at(30_000, 4) // صعد وحده.
        at(30_000 + 5 * min, 3)
        assertEquals("رغم أن موعد المحاولة لم يحن", HoldMove.Lift, at(40_000 + 5 * min, 3))
        assertEquals(0, past.fails)
    }

    @Test fun interruptedLiftIsNotAFailure() {
        at(0, 3)
        at(6_000, 3)
        lifted(8_000, null)
        assertEquals(HoldMove.Wait(18_000), at(8_000, 3))
        assertEquals(0, past.fails)
    }

    @Test fun oneLineSaysWhatHappens() {
        at(0, 3)
        val low = Look(3)
        assertEquals(HoldLine.Now, HoldRules.line(past, low, 1_000, 4))
        lifted(10_000, false)
        assertEquals(HoldLine.Retry(3), HoldRules.line(past, low, 10_000, 4))
        assertEquals(HoldLine.Retry(2), HoldRules.line(past, low, 10_000 + min + 1, 4))
        assertNull("مكالمة جارية", HoldRules.line(past, low.copy(inCall = true), 10_000, 4))
        assertNull("لم نفعل شيئًا بعد", HoldRules.line(Past(goodAt = 0), Look(4), 10_000, 4))
        lifted(200_000, true)
        assertEquals(HoldLine.Back(3), HoldRules.line(past, Look(4), 200_000 + 3 * min, 4))
        assertNull("خبر قديم", HoldRules.line(past, Look(4), 200_000 + 60 * min, 4))
    }

    @Test fun onWifiTheSimIsLeftAlone() {
        val look = Look(3, onWifi = true)
        past = HoldRules.see(past, look, 4, 0)
        assertEquals(HoldMove.Rest, HoldRules.move(past, look, 4, 60_000))
        assertNull(HoldRules.line(past, look, 60_000, 4))
        assertEquals("خرج من البيت", HoldMove.Lift, at(61_000, 3))
    }

    @Test fun thePhoneIsCorrectedThreeTimesAnHour() {
        var times = emptyList<Long>()
        repeat(3) { times = HoldRules.restores(times, it * min)!! }
        assertNull(HoldRules.restores(times, 10 * min))
        assertEquals("مرّت ساعة على الأولى", 3, HoldRules.restores(times, 60 * min)?.size)
        assertNull("بلا 5G ليس 4G وحدها", NetMode.of(Rat.G4, kept = NetMode.No5).takeIf { it == NetMode.No5 })
        assertEquals(NetMode.No5, NetMode.of(NetMode.No5.mask, kept = NetMode.No5))
    }

    @Test fun choiceDecidesNotTheMaskAlone() {
        assertEquals(NetMode.Auto, NetMode.of(NetMode.Keep54.mask))
        assertEquals(NetMode.No5, NetMode.of(NetMode.Keep4.mask))
        assertNull(NetMode.of(NetMode.Keep53.mask))
        assertEquals(NetMode.Keep54, NetMode.of(NetMode.Auto.mask, kept = NetMode.Keep54))
        assertEquals("أثناء الرفع لا يتغير المعروض", NetMode.Keep4, NetMode.of(Rat.G4, kept = NetMode.Keep4))
        assertEquals("غيّره تطبيق آخر", NetMode.Only3, NetMode.of(Rat.G3, kept = NetMode.Keep4))
        assertEquals(Rat.G4 or Rat.G5, NetMode.Keep54.lift)
        assertEquals(Rat.G4, NetMode.Keep4.lift)
        assertEquals(Rat.G5, NetMode.Keep53.lift)
        assertTrue(NetMode.entries.none { it.floor > 0 && it.risksCalls })
        assertEquals(listOf(NetMode.Auto, NetMode.Keep54, NetMode.Keep4, NetMode.Only4), NetMode.entries.filter { it.primary })
        assertFalse(NetMode.Keep4 in NetMode.available(Rat.G4 or Rat.G5))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LiftTest {
    /** مودم وهمي: يصعد بعد up من الرفع. */
    private class Fake(val up: Long?, val clock: () -> Long) : Modem {
        val log = mutableListOf<String>()
        var since = 0L
        var stubborn = 0
        override suspend fun current(sim: Sim) = NetMode.Keep4.mask
        override suspend fun allow(sim: Sim, mask: Long, undo: Long): Boolean {
            if (stubborn-- > 0) return false
            log += "allow $mask ${clock()}"
            return true
        }
        override suspend fun lift(sim: Sim, mask: Long, full: Long): Boolean {
            since = clock()
            log += "lift $mask $full"
            return true
        }
        override suspend fun keep(sim: Sim) { log += "keep" }
        override suspend fun read(subId: Int): Sim {
            val done = up != null && clock() - since >= up
            return SIM.copy(gen = if (done) 4 else 0, inService = done)
        }
    }

    private val full = NetMode.Keep4.mask

    @Test fun restoresAsSoonAs4gIsBack() = runTest {
        val modem = Fake(4_000) { currentTime }
        assertEquals(true, Lift(modem).run(SIM, NetMode.Keep4, { false }, { delay(700) }))
        assertEquals(listOf("lift ${Rat.G4} $full", "allow $full 4200", "keep"), modem.log)
    }

    @Test fun givesUpAndRestoresAfterTheLimit() = runTest {
        val modem = Fake(null) { currentTime }
        assertEquals(false, Lift(modem).run(SIM, NetMode.Keep4, { false }, { delay(700) }))
        assertEquals("allow $full ${Lift.LIMIT}", modem.log[1])
    }

    @Test fun aCallStopsItAtOnce() = runTest {
        val modem = Fake(null) { currentTime }
        // الحدث يوقظ الانتظار، فلا يكمل اللحظة.
        assertNull(Lift(modem).run(SIM, NetMode.Keep4, { currentTime >= 1_000 }, { delay(500) }))
        assertEquals("allow $full 1000", modem.log[1])
    }

    @Test fun neverStartsDuringACall() = runTest {
        val modem = Fake(0) { currentTime }
        assertNull(Lift(modem).run(SIM, NetMode.Keep4, { true }, {}))
        assertTrue(modem.log.isEmpty())
    }

    @Test fun cancellingStillRestores() = runTest {
        val modem = Fake(null) { currentTime }
        val job = launch { Lift(modem).run(SIM, NetMode.Keep4, { false }, { delay(700) }) }
        delay(2_000)
        job.cancel()
        job.join()
        assertEquals(listOf("allow $full 2000", "keep"), modem.log.drop(1))
    }

    @Test fun shellTimerStaysArmedWhenRestoreIsRefused() = runTest {
        val modem = Fake(0) { currentTime }.apply { stubborn = 3 }
        Lift(modem).run(SIM, NetMode.Keep4, { false }, { delay(700) })
        assertFalse("keep" in modem.log)
    }

    @Test fun choosingAModeCutsTheLiftShort() = runTest {
        val modem = Fake(null) { currentTime }
        val job = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            ModeSwitch.turn.lock()
            try {
                Lift(modem).run(SIM, NetMode.Keep4, { false }, { delay(700) })
            } finally {
                ModeSwitch.turn.unlock()
            }
        }
        ModeSwitch.lifting = job
        job.start()
        delay(1_000)
        ModeSwitch.alone { assertEquals("القناع الكامل عاد قبل التغيير الجديد", "keep", modem.log.last()) }
        assertEquals(1_000, currentTime)
        ModeSwitch.lifting = null
    }

    private companion object {
        val SIM = Sim(1, 0, "S", 3, "3G", -90, null, usesData = true, inService = true)
    }
}
