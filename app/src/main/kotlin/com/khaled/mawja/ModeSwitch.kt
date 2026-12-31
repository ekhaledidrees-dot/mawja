package com.khaled.mawja

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class SwitchResult {
    Applied,
    /** قُبل الأمر، لكن الشريحة كانت بلا شبكة أصلًا فلا شيء نتحقق منه. */
    Unverified,
    Reverted,
    /** ضاعت الشبكة ولم ينجح الرجوع. */
    Stuck,
    NotChanged,
    Failed,
}

/** ما يحتاجه تغيير نوع الشبكة من العالم الخارجي، كي يُختبر المنطق بلا هاتف. */
interface Modem {
    /** القناع الخام قبل التغيير، لا أقرب وضع نعرفه. null: تعذرت القراءة. */
    suspend fun current(sim: Sim): Long?
    suspend fun allow(sim: Sim, mask: Long, undo: Long = 0): Boolean
    /** ثبت الاختيار: يلغي مؤقت الرجوع. */
    suspend fun keep(sim: Sim)
    suspend fun read(subId: Int): Sim?

    /** يسمح بالقناع لحظات فقط: الصدفة تعيد full وحدها إن لم يعد التطبيق. */
    suspend fun lift(sim: Sim, mask: Long, full: Long): Boolean = allow(sim, mask, full)
}

/** ما كان عليه الهاتف قبل أول ضغطة. ضغطات متتالية تتشارك بداية واحدة، فالرجوع يكون إليها لا إلى خيار لم يُجرَّب. */
class Start(val mask: Long?, val served: Boolean)

/**
 * يكتب الاختيار في الحال، ثم يراقب بلا أن يحبس الشاشة: إن كانت الشريحة متصلة قبله وفقدت الشبكة بعده يعيد ما كان قبله بالضبط.
 */
class ModeSwitch(private val modem: Modem) {
    suspend fun apply(sim: Sim, mode: NetMode): SwitchResult {
        val from = Start(modem.current(sim), sim.inService)
        return write(sim, mode, from) ?: verify(sim, mode, from)
    }

    /** null: كُتب، والباقي للتحقق. */
    suspend fun write(sim: Sim, mode: NetMode, from: Start): SwitchResult? {
        // أوضاع «مع المكالمات» قد لا تغيّر شيئًا في المودم، فلا شيء ننتظره.
        if (mode.floor > 0 && sim.inService && modem.current(sim) == mode.mask) return SwitchResult.Applied
        if (!modem.allow(sim, mode.mask, undo = if (from.served) before(from, mode) else 0)) return SwitchResult.Failed
        return if (from.served) null else SwitchResult.Unverified
    }

    suspend fun verify(sim: Sim, mode: NetMode, from: Start): SwitchResult {
        var good = 0
        var moved = false
        var last: Sim? = null
        repeat(CHECKS) {
            delay(STEP)
            last = modem.read(sim.subId)
            if (last?.inService != true || last?.gen != sim.gen) moved = true
            good = if (last?.let { fits(it, mode) } == true) good + 1 else 0
            if (good >= if (moved) SETTLED else STABLE) {
                modem.keep(sim)
                return SwitchResult.Applied
            }
        }
        if (last?.inService == true) {
            modem.keep(sim)
            return SwitchResult.NotChanged
        }
        val back = turn.withLock { modem.allow(sim, before(from, mode)) }
        // عند الفشل يبقى مؤقت الصدفة يعمل: هو الفرصة الأخيرة.
        if (back) modem.keep(sim)
        return if (back) SwitchResult.Reverted else SwitchResult.Stuck
    }

    private fun before(from: Start, mode: NetMode) = from.mask?.takeIf { it > 0 && it != mode.mask } ?: NetMode.Auto.mask

    private fun fits(sim: Sim, mode: NetMode): Boolean {
        if (!sim.inService) return false
        // شبكة 5G المعتمدة على 4G تسقط عند قفل 5G وحدها، فلا تُحسب نجاحًا.
        if (mode == NetMode.Only5) return sim.gen == 5 && sim.standalone
        val gen = when (sim.gen) {
            2 -> Rat.G2
            3 -> Rat.G3
            4 -> Rat.G4
            5 -> if (sim.standalone) Rat.G5 else Rat.G4
            else -> return false
        }
        return mode.mask and gen != 0L
    }

    companion object {
        const val STEP = 1_000L
        const val CHECKS = 45 // البحث عن الشبكة بعد التبديل قد يأخذ أكثر من نصف دقيقة في إشارة ضعيفة.
        const val SETTLED = 3
        const val STABLE = 10 // لم يتحرك المودم بعد: قد يبقى على الشبكة القديمة ثوانيَ قبل أن يتركها.

        /** ما اختاره المستخدم ولم ننته من التحقق منه. واحد للتطبيق والبلاطة معًا. */
        val wanted = MutableStateFlow<Map<Int, NetMode>>(emptyMap())
        /** شرائح تُجرَّب أوضاعها الآن: حارس الاختيار لا يعيدها حتى تنتهي المقارنة. */
        val paused = MutableStateFlow<Set<Int>>(emptySet())
        private val jobs = ConcurrentHashMap<Int, Job>()
        private val starts = ConcurrentHashMap<Int, Start>()

        /** من يكتب في مودم الهاتف الآن. واحد في كل لحظة. */
        val turn = Mutex()

        /** الرفع الجاري في الخلفية. اختيار المستخدم يقطعه ولا ينتظره. */
        @Volatile var lifting: Job? = null

        suspend fun <T> alone(block: suspend () -> T): T {
            lifting?.cancel()
            return turn.withLock { block() }
        }

        /** آخر ضغطة هي التي تُنفَّذ: تلغي ما قبلها على الشريحة نفسها ولا تنتظره. null: ألغتها ضغطة أحدث. */
        suspend fun run(modem: Modem, sim: Sim, mode: NetMode, done: suspend (SwitchResult) -> Unit = {}): SwitchResult? = supervisorScope {
            val switch = ModeSwitch(modem)
            val job = async(start = CoroutineStart.LAZY) {
                val early = alone {
                    val from = starts.getOrPut(sim.subId) { Start(modem.current(sim), sim.inService) }
                    switch.write(sim, mode, from)
                }
                (early ?: switch.verify(sim, mode, starts.getValue(sim.subId))).also { done(it) }
            }
            wanted.update { it + (sim.subId to mode) }
            jobs.put(sim.subId, job)?.cancel()
            try {
                job.await()
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            } finally {
                if (jobs.remove(sim.subId, job)) {
                    starts.remove(sim.subId)
                    wanted.update { it - sim.subId }
                }
            }
        }
    }
}

class PhoneModem(private val cellular: Cellular) : Modem {
    override suspend fun current(sim: Sim) = Power.use { it.getAllowed(sim.slot, sim.subId) }
    override suspend fun allow(sim: Sim, mask: Long, undo: Long) =
        Power.use { it.setAllowed(sim.slot, sim.subId, mask, undo) } == true
    override suspend fun keep(sim: Sim) {
        Power.use { it.keep(sim.slot) }
    }
    override suspend fun read(subId: Int) =
        withContext(Dispatchers.IO) { cellular.sims().firstOrNull { it.subId == subId } }
    override suspend fun lift(sim: Sim, mask: Long, full: Long) = Power.use { it.lift(sim.slot, sim.subId, mask, full) } == true
}
