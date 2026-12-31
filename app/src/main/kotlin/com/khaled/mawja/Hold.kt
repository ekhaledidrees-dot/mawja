package com.khaled.mawja

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.telephony.PhoneStateListener
import android.telephony.ServiceState
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** حال الشريحة الآن. inCall: مكالمة على أي شريحة. */
data class Look(val gen: Int, val inService: Boolean = true, val inCall: Boolean = false, /** النت من الواي فاي، فالرفع يقطع الشريحة بلا فائدة. */ val onWifi: Boolean = false)

/** ما جرى من قبل. كل وقت بساعة التشغيل، وnull تعني: لم يحدث. */
data class Past(
    val goodAt: Long? = null,
    val lowAt: Long? = null,
    /** حوسب هذا النزول مرة، فلا يُحسب ثانية. */
    val judged: Boolean = false,
    val inCall: Boolean = false,
    val callAt: Long? = null,
    /** آخر رفع ناجح. */
    val backAt: Long? = null,
    val fails: Int = 0,
    val retryAt: Long = 0,
)

sealed interface HoldMove {
    /** لا شيء حتى يتغير شيء. */
    data object Rest : HoldMove
    data class Wait(val until: Long) : HoldMove
    data object Lift : HoldMove
}

/** سطر واحد تحت الشريحة. */
sealed interface HoldLine {
    data object Now : HoldLine
    data class Back(val minutes: Int) : HoldLine
    data class Retry(val minutes: Int) : HoldLine

    /** غيّر الهاتف الاختيار وحده فأعدناه. */
    data object Kept : HoldLine

    /** يغيّره الهاتف كل مرة، فتوقفنا عن معاندته. */
    data object Refused : HoldLine

    /** التحكم المباشر متوقف، فلا أحد يعيد الهاتف. */
    data class Off(val mode: NetMode) : HoldLine
}

/** متى نعيد الهاتف إلى الجيل الأعلى، بلا أندرويد، ليُختبر. */
object HoldRules {
    fun see(past: Past, look: Look, floor: Int, now: Long): Past {
        var next = past.copy(inCall = look.inCall, callAt = if (look.inCall || past.inCall) now else past.callAt)
        if (!low(look, floor)) {
            val good = look.inService && look.gen >= floor
            return next.copy(goodAt = if (good) past.goodAt ?: now else past.goodAt, lowAt = null, judged = false)
        }
        next = next.copy(lowAt = past.lowAt ?: now)
        // المكالمة نفسها تنزل بالهاتف إلى 3G، ورنينها يأتي بعد النزول بثوانٍ، فلا نحكم قبل أن يتضح السبب.
        if (next.judged || look.inCall || now - next.lowAt!! < SETTLE) return next
        next = next.copy(judged = true, goodAt = null)
        val stayed = next.lowAt!! - (past.goodAt ?: return next)
        val called = next.callAt?.let { it >= next.lowAt } == true
        return when {
            stayed >= STEADY -> next.copy(fails = 0, retryAt = 0)
            // رفعناه فعاد ونزل سريعًا: الإشارة ضعيفة هنا، والتكرار يقطع النت بلا فائدة.
            past.backAt != null && past.goodAt == past.backAt && stayed < SHORT && !called -> fail(next, now)
            else -> next
        }
    }

    fun move(past: Past, look: Look, floor: Int, now: Long): HoldMove {
        if (!low(look, floor) || look.onWifi) return HoldMove.Rest
        if (look.inCall) return HoldMove.Wait(now + CALL)
        val at = maxOf((past.lowAt ?: now) + SETTLE, (past.callAt ?: -AFTER_CALL) + AFTER_CALL, past.retryAt)
        return if (now >= at) HoldMove.Lift else HoldMove.Wait(at)
    }

    /** ok فارغ: قطعته مكالمة أو اختيار جديد، فلا يُحسب فشلًا. */
    fun ended(past: Past, ok: Boolean?, now: Long): Past {
        val clean = past.copy(lowAt = null, judged = false)
        return when (ok) {
            null -> clean
            true -> clean.copy(goodAt = now, backAt = now)
            false -> fail(clean, now)
        }
    }

    fun line(past: Past, look: Look, now: Long, floor: Int): HoldLine? = when {
        look.inCall || (look.onWifi && low(look, floor)) -> null
        low(look, floor) && past.retryAt > now -> HoldLine.Retry(((past.retryAt - now + MINUTE - 1) / MINUTE).toInt())
        low(look, floor) -> HoldLine.Now
        look.inService && past.backAt != null && now - past.backAt < 60 * MINUTE -> HoldLine.Back(((now - past.backAt) / MINUTE).toInt())
        else -> null
    }

    private fun low(look: Look, floor: Int) = look.inService && look.gen in 1 until floor

    private fun fail(past: Past, now: Long) =
        past.copy(fails = past.fails + 1, retryAt = now + BACKOFF[past.fails.coerceAtMost(BACKOFF.lastIndex)] * MINUTE)

    private val BACKOFF = listOf(3, 10, 20, 30, 60)
    private const val MINUTE = 60_000L
    // الهاتف يعود وحده غالبًا خلال ثوانٍ، والرفع المبكر يقطع النت بلا حاجة.
    const val SETTLE = 10_000L
    const val AFTER_CALL = 8_000L
    private const val SHORT = MINUTE
    private const val STEADY = 5 * MINUTE

    /** نهاية المكالمة تصل كحدث، وهذا احتياط إن ضاع. */
    private const val CALL = MINUTE

    /** غيّره الهاتف الآن: نعيده ثلاث مرات في الساعة على الأكثر. من يصرّ أكثر فهو المستخدم نفسه، أو شركة لا تسمح. */
    fun restores(before: List<Long>, now: Long): List<Long>? = before.filter { now - it < 60 * MINUTE }.takeIf { it.size < 3 }?.plus(now)
}

/** الرفع نفسه: يمنع الأجيال الأبطأ حتى يلتقط الهاتف الأعلى، ثم يعيد السماح بها في الحال. */
class Lift(private val modem: Modem) {
    /** pause: ينتظر حدثًا أو لحظة. null: منعته مكالمة أو قطعته. */
    suspend fun run(sim: Sim, mode: NetMode, inCall: suspend () -> Boolean, pause: suspend () -> Unit): Boolean? {
        if (inCall()) return null
        try {
            if (!modem.lift(sim, mode.lift, mode.mask)) return false
            var called = false
            val up = withTimeoutOrNull(LIMIT) {
                do {
                    pause()
                    called = inCall()
                    val now = if (called) null else modem.read(sim.subId)
                } while (!called && !(now?.inService == true && now.gen >= mode.floor))
                !called
            }
            return if (called) null else up == true
        } finally {
            // مهما كان السبب، حتى الإلغاء. وإن لم يُقبل الأمر أعادها مؤقت الصدفة.
            // اختيار جديد لهذه الشريحة يُكتب بعد لحظة، فإعادة القديم قبله تأخير فقط.
            if (ModeSwitch.wanted.value[sim.subId] == null) withContext(NonCancellable) {
                for (attempt in 1..3) {
                    if (modem.allow(sim, mode.mask)) {
                        modem.keep(sim)
                        break
                    }
                    delay(1_000)
                }
            }
        }
    }

    companion object {
        const val LIMIT = 15_000L
    }
}

/**
 * أوضاع «مع المكالمات»: الهاتف حر في النزول إلى 3G لأجل مكالمة، ونعيده بعدها.
 * لا فحص دوري: أندرويد يخبرنا حين تتغير الشبكة أو المكالمة.
 */
@SuppressLint("StaticFieldLeak", "MissingPermission") // سياق التطبيق كله. والشرائح لا تُقرأ بلا إذن الهاتف.
object Hold {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var app: Context
    private val store by lazy { AppStore(app) }
    private val cellular by lazy { Cellular(app) }
    /** يستبدله الاختبار بمودم وهمي. */
    internal lateinit var modem: Modem
    private val audio by lazy { app.getSystemService(AudioManager::class.java) }

    private class Seen(val mode: NetMode, val past: Past, val look: Look)

    private val seen = MutableStateFlow(emptyMap<Int, Seen>())
    private val resets = MutableStateFlow(emptyMap<Int, List<Long>>())
    private val refused = MutableStateFlow(emptySet<Int>())

    /** ضغط المستخدم إشعار «توقف التثبيت»: الشاشة تفتح التفعيل. */
    val ask = MutableStateFlow(false)
    const val FIX = "fix_control"

    fun start(context: Context) {
        app = context.applicationContext
        modem = PhoneModem(cellular)
        scope.launch {
            Power.state.collect { if (it == PowerState.Ready) resume() }
        }
    }

    /** أندرويد يرفض بدء الخدمة والتطبيق في الخلفية، فنعيد المحاولة كلما فُتح. */
    suspend fun resume() {
        if (!HoldService.running && store.holds.first().isNotEmpty()) HoldService.start(app)
    }

    /** كل تغيير يختاره المستخدم يمر من هنا، من الشاشة والبلاطة. */
    suspend fun switch(modem: Modem, sim: Sim, mode: NetMode): SwitchResult? {
        // قبل التحقق لا بعده: قد يخرج المستخدم من التطبيق أثناءه، فلا يُسمح ببدء الخدمة.
        if (mode != NetMode.Auto) HoldService.start(app)
        return ModeSwitch.run(modem, sim, mode) { result ->
            // بعد الرجوع التلقائي يبقى الاختيار السابق كما كان.
            if (result != SwitchResult.Reverted && result != SwitchResult.Failed) {
                seen.update { it - sim.subId }
                resets.update { it - sim.subId }
                refused.update { it - sim.subId }
                store.setHold(sim.subId, mode.takeIf { it != NetMode.Auto })
            }
        }
    }

    /** يعود إلى التلقائي. لا حاجة إلى التحقق: التلقائي يسمح بكل شيء. */
    suspend fun quit() {
        val held = store.holds.first().keys
        held.forEach { store.setHold(it, null) }
        seen.value = emptyMap()
        ModeSwitch.alone { sims().filter { it.subId in held }.forEach { modem.allow(it, NetMode.Auto.mask) } }
    }

    fun stop() {
        scope.launch { quit() }
    }

    suspend fun lines(): Map<Int, HoldLine> {
        val power = Power.state.value
        if (power == PowerState.Connecting) return emptyMap()
        val now = SystemClock.elapsedRealtime()
        return buildMap {
            for ((subId, mode) in store.holds.first()) {
                val line = when {
                    power != PowerState.Ready -> HoldLine.Off(mode)
                    now - (resets.value[subId]?.lastOrNull() ?: Long.MIN_VALUE / 2) < 10 * 60_000L -> HoldLine.Kept
                    else -> seen.value[subId]?.let { HoldRules.line(it.past, it.look, now, mode.floor) }
                }
                if (line != null) put(subId, line)
            }
            refused.value.forEach { put(it, HoldLine.Refused) }
        }
    }

    /** يحرس شريحة واحدة حتى يُلغى. */
    suspend fun watch(subId: Int, mode: NetMode) {
        val events = Channel<Unit>(Channel.CONFLATED)
        // حدث الرنين يسبق أحيانًا ما يجيب به النظام حين نسأله، فنصدّق الأسبق.
        var ringing = false
        suspend fun busy() = ringing || inCall()
        val stopListening = listen(subId, { ringing = it; events.trySend(Unit) }) { events.trySend(Unit) }
        // تبديل شريحة الإنترنت يعيد نوع الشبكة إلى أصله في هواتف سامسونج.
        val moved = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                events.trySend(Unit)
            }
        }
        ContextCompat.registerReceiver(app, moved, IntentFilter("android.intent.action.ACTION_DEFAULT_DATA_SUBSCRIPTION_CHANGED"), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            var checkedAt = 0L
            while (true) {
                ModeSwitch.wanted.first { subId !in it }
                ModeSwitch.paused.first { subId !in it }
                val sim = sims().firstOrNull { it.subId == subId }
                val now = SystemClock.elapsedRealtime()
                // عند البدء ومع كل تغيّر في الشبكة: هل ما زال الهاتف على الاختيار؟
                if (sim != null && !busy() && (checkedAt == 0L || now - checkedAt > 3_000)) {
                    checkedAt = now
                    if (!ModeSwitch.turn.withLock { subId in ModeSwitch.wanted.value || subId in ModeSwitch.paused.value || ours(sim, mode) }) delay(3_000)
                }
                if (mode.floor == 0) {
                    events.receive()
                    delay(3_000) // تبديل الشريحة عدة أحداث متتالية، والإعداد يتغير في آخرها.
                    continue
                }
                val look = Look(sim?.gen ?: 0, sim?.inService == true && !airplane(), busy(), onWifi())
                val past = HoldRules.see(seen.value[subId]?.takeIf { it.mode == mode }?.past ?: Past(), look, mode.floor, now)
                seen.update { it + (subId to Seen(mode, past, look)) }
                when (val move = HoldRules.move(past, look, mode.floor, now)) {
                    HoldMove.Rest -> events.receive()
                    is HoldMove.Wait -> withTimeoutOrNull((move.until - now).coerceAtLeast(1)) { events.receive() }
                    HoldMove.Lift -> {
                        val ok = lift(sim ?: continue, mode, ::busy) { withTimeoutOrNull(700) { events.receive() } }
                        val ended = HoldRules.ended(past, ok, SystemClock.elapsedRealtime())
                        seen.update { it + (subId to Seen(mode, ended, look)) }
                    }
                }
            }
        } finally {
            stopListening()
            app.unregisterReceiver(moved)
        }
    }

    private suspend fun lift(sim: Sim, mode: NetMode, busy: suspend () -> Boolean, pause: suspend () -> Unit): Boolean? = supervisorScope {
        val job = async(start = CoroutineStart.LAZY) {
            if (!ModeSwitch.turn.tryLock()) return@async null
            // النوم في منتصف الرفع يترك الهاتف بلا مكالمات حتى يستيقظ.
            val awake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mawja:lift")
            try {
                if (sim.subId in ModeSwitch.wanted.value || sim.subId in ModeSwitch.paused.value || !ours(sim, mode)) return@async null
                awake.acquire(Lift.LIMIT + 10_000)
                Lift(modem).run(sim, mode, busy, pause)
            } finally {
                if (awake.isHeld) awake.release()
                ModeSwitch.turn.unlock()
            }
        }
        ModeSwitch.lifting = job
        try {
            job.await()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    /** هل الهاتف ما زال على اختيار المستخدم؟ هواتف كثيرة تعيده إلى التلقائي وحدها، فنعيده ونقول ذلك. */
    private suspend fun ours(sim: Sim, mode: NetMode): Boolean {
        val mask = modem.current(sim) ?: return false
        // تعذرت القراءة: نثق باختيارنا، وفشل الرفع يباعد المحاولات.
        if (mask <= 0) return true
        val supported = Power.use { it.getSupported(sim.slot) } ?: 0
        if (NetMode.same(mask, mode.mask, supported)) return true
        if (mode.floor > 0 && NetMode.same(mask, mode.lift, supported)) return modem.allow(sim, mode.mask)
        if (store.holds.first()[sim.subId] != mode) return false
        val times = HoldRules.restores(resets.value[sim.subId].orEmpty(), SystemClock.elapsedRealtime())
        if (times == null) {
            store.setHold(sim.subId, null)
            refused.update { it + sim.subId }
            return false
        }
        return modem.allow(sim, mode.mask).also { ok -> if (ok) resets.update { it + (sim.subId to times) } }
    }

    private suspend fun sims() = withContext(Dispatchers.IO) { cellular.sims() }

    /** مكالمات واتساب ومثله لا تظهر في حال الهاتف، والرفع يقطعها. */
    private suspend fun inCall() = withContext(Dispatchers.IO) { cellular.inCall() || audio.mode == AudioManager.MODE_IN_COMMUNICATION }

    private fun onWifi() = app.getSystemService(ConnectivityManager::class.java).let { it.capabilities(it.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    private fun airplane() = Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1

    /** يعيد ما يوقف الاستماع. */
    private fun listen(subId: Int, onCall: (Boolean) -> Unit, onChange: () -> Unit): () -> Unit {
        val phone = app.getSystemService(TelephonyManager::class.java).createForSubscriptionId(subId)
        if (Build.VERSION.SDK_INT >= 31) {
            val callback = Changes(onCall, onChange)
            runCatching { phone.registerTelephonyCallback(app.mainExecutor, callback) }
            return { phone.unregisterTelephonyCallback(callback) }
        }
        @Suppress("DEPRECATION")
        val listener = object : PhoneStateListener() {
            @Deprecated("") override fun onServiceStateChanged(state: ServiceState?) = onChange()
            @Deprecated("") override fun onCallStateChanged(state: Int, number: String?) = onCall(state != TelephonyManager.CALL_STATE_IDLE)
            @Deprecated("") override fun onDataConnectionStateChanged(state: Int, type: Int) = onChange()
        }
        @Suppress("DEPRECATION")
        runCatching {
            phone.listen(listener, PhoneStateListener.LISTEN_SERVICE_STATE or PhoneStateListener.LISTEN_CALL_STATE or PhoneStateListener.LISTEN_DATA_CONNECTION_STATE)
        }
        @Suppress("DEPRECATION")
        return { phone.listen(listener, PhoneStateListener.LISTEN_NONE) }
    }

    @RequiresApi(31)
    private class Changes(private val onCall: (Boolean) -> Unit, private val onChange: () -> Unit) :
        TelephonyCallback(), TelephonyCallback.ServiceStateListener, TelephonyCallback.CallStateListener, TelephonyCallback.DataConnectionStateListener {
        override fun onServiceStateChanged(state: ServiceState) = onChange()
        override fun onCallStateChanged(state: Int) = onCall(state != TelephonyManager.CALL_STATE_IDLE)
        override fun onDataConnectionStateChanged(state: Int, type: Int) = onChange()
    }
}
