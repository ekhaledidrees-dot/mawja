package com.khaled.mawja

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TelephonyNetworkSpecifier
import android.os.Build
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** ما الذي يُقاس: الواي فاي أو شريحة بعينها. */
sealed interface Target {
    data object Wifi : Target
    data class OfSim(val subId: Int) : Target
}

/** نتيجة وضع واحد في المقارنة. down فارغة: لا شبكة بهذا الوضع هنا. */
data class ModeSpeed(val mode: NetMode, val down: Double? = null, val up: Double? = null, val ms: Int? = null, val label: String = "")

data class SpeedState(
    val line: Target? = null,
    val running: Boolean = false,
    val speed: Speed? = null,
    @param:StringRes val failed: Int? = null,
    val effort: Effort? = null,
    /** المقارنة: الشريحة التي تخصها، والوضع الجاري، وما انتهى. */
    val trialOf: Int? = null,
    val trying: NetMode? = null,
    val trial: List<ModeSpeed> = emptyList(),
    val past: List<PastSpeed> = emptyList(),
    /** آخر قياس اكتمل على الواي فاي، لفحص الراوتر. */
    val wifi: Speed? = null,
)

object Trials {
    /** الأوضاع التي يفيد تجريبها، بلا مكررات: أوضاع «مع المكالمات» سرعتها سرعة ما تمسكه. */
    fun modes(sim: Sim): List<NetMode> = listOf(NetMode.Auto, NetMode.Only4, NetMode.Only3, NetMode.Only5).filter { it in sim.modes.ifEmpty { NetMode.entries } }

    /** الأسرع، إن كان الفرق حقيقيًا: القياس نفسه يتذبذب نحو 10%. null: متقاربة. */
    fun best(trial: List<ModeSpeed>): ModeSpeed? {
        val done = trial.filter { it.down != null }.sortedByDescending { it.down }
        val first = done.firstOrNull() ?: return null
        val second = done.getOrNull(1) ?: return first
        return first.takeIf { it.down!! > second.down!! * 1.1 }
    }

    /** سقف كل وضع في المقارنة، تنزيلًا ثم رفعًا. */
    const val LIMIT = 6_000_000L
}

/** يفتح طريقًا عبر الشريحة ولو كان الواي فاي هو المستعمل. يبقى مفتوحًا ما دام القياس يعمل. */
class SimRoute(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    suspend fun <T> use(subId: Int, block: suspend (Network) -> T): T? {
        val found = CompletableDeferred<Network?>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { found.complete(network) }
            override fun onUnavailable() { found.complete(null) }
        }
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        // بلا تحديد قد يعطينا أندرويد الشريحة الأخرى أثناء التبديل.
        if (Build.VERSION.SDK_INT >= 30) request.setNetworkSpecifier(TelephonyNetworkSpecifier.Builder().setSubscriptionId(subId).build())
        return try {
            if (Build.VERSION.SDK_INT >= 26) connectivity.requestNetwork(request.build(), callback, 20_000) else connectivity.requestNetwork(request.build(), callback)
            withTimeoutOrNull(21_000) { found.await() }?.let { block(it) }
        } finally {
            runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
    }
}

class SpeedModel(application: Application) : AndroidViewModel(application) {
    private val store = AppStore(application)
    private val cellular = Cellular(application)
    private val route = SimRoute(application)
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)

    /** أطول من الشاشة: ما غيّرناه في الهاتف للقياس يُعاد ولو أُغلقت. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val _state = MutableStateFlow(SpeedState())
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch { store.speeds.collect { past -> _state.update { it.copy(past = past) } } }
        scope.launch { recover() }
    }

    fun choose(line: Target) {
        if (!_state.value.running) _state.update { it.copy(line = line, speed = null, failed = null, trial = if (line == Target.OfSim(it.trialOf ?: -1)) it.trial else emptyList()) }
    }

    fun setEffort(effort: Effort) = _state.update { it.copy(effort = effort) }

    fun stop() {
        job?.cancel()
    }

    fun start(line: Target) = work(line) { sim, network ->
        val effort = _state.value.effort ?: if (sim == null) Effort.Precise else Effort.Light
        val result = SpeedTest(effort.limit, network = network).measure { live -> _state.update { it.copy(speed = live) } }
        _state.update { it.copy(speed = result, failed = if (result != null) null else if (sim != null && Vpn.running(connectivity)) R.string.speed_vpn else R.string.speed_failed, wifi = if (sim == null) result else it.wifi) }
        result?.down?.let {
            val label = sim?.let { now -> cellular.sims().firstOrNull { one -> one.subId == now.subId } ?: now }?.let { now -> listOf(now.name, now.label).filter(String::isNotEmpty).joinToString(" ") }.orEmpty()
            store.addSpeed(PastSpeed(System.currentTimeMillis(), it, result.up, sim == null, label))
        }
    }

    /** يجرّب الأوضاع واحدًا واحدًا ثم يعيد الهاتف إلى ما كان، مهما حدث. */
    fun compare(sim: Sim) = work(Target.OfSim(sim.subId)) { _, _ ->
        val before = sim.mode ?: NetMode.Auto
        _state.update { it.copy(trialOf = sim.subId, trial = emptyList()) }
        ModeSwitch.paused.update { it + sim.subId }
        store.setTrial(sim.subId, before)
        try {
            for (mode in Trials.modes(sim)) {
                _state.update { it.copy(trying = mode, speed = null) }
                val now = cellular.sims().firstOrNull { it.subId == sim.subId } ?: break
                val result = ModeSwitch.run(Hold.modem, now, mode)
                val row = if (result == SwitchResult.Applied || result == SwitchResult.Unverified) {
                    delay(1_500) // أول ثانية بعد التبديل ما زالت تُنشئ الاتصال.
                    val speed = route.use(sim.subId) { SpeedTest(Trials.LIMIT, network = it, duration = 6_000).measure { live -> _state.update { old -> old.copy(speed = live) } } }
                    ModeSpeed(mode, speed?.down, speed?.up, speed?.idleMs, cellular.sims().firstOrNull { it.subId == sim.subId }?.label.orEmpty())
                } else {
                    ModeSpeed(mode)
                }
                _state.update { it.copy(trial = it.trial + row) }
            }
        } finally {
            _state.update { it.copy(trying = null, speed = null) }
            withContext(NonCancellable) { back(sim.subId, before) }
        }
    }

    private suspend fun back(subId: Int, mode: NetMode) {
        val sim = cellular.sims().firstOrNull { it.subId == subId }
        for (attempt in 1..3) {
            if (sim == null || Hold.modem.allow(sim, mode.mask)) {
                store.setTrial(null, mode)
                break
            }
            delay(2_000)
        }
        ModeSwitch.paused.update { it - subId }
    }

    /** أُغلق التطبيق في منتصف مقارنة سابقة. */
    private suspend fun recover() {
        val (subId, mode) = store.trial() ?: return
        if (withTimeoutOrNull(60_000) { while (Power.state.value != PowerState.Ready) delay(500) } != null) back(subId, mode)
    }

    private fun work(line: Target, block: suspend (Sim?, Network?) -> Unit) {
        if (job?.isActive == true) return
        _state.update { it.copy(line = line, running = true, speed = Speed(), failed = null) }
        job = scope.launch {
            try {
                if (line is Target.OfSim) onSim(line.subId, block) else block(null, wifi())
            } finally {
                _state.update { it.copy(running = false, speed = it.speed?.takeIf { speed -> speed.down != null && speed.up != null }) }
            }
        }
    }

    /** الواي فاي نفسه، لا بيانات الهاتف إن سبقته إلى الإنترنت. مع VPN نترك الطريق الطبيعي. */
    @Suppress("DEPRECATION")
    private fun wifi(): Network? = if (Vpn.running(connectivity)) null else connectivity.allNetworks.firstOrNull { connectivity.capabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    /** شريحة لا تُستعمل للإنترنت تُجعل له ثوانيَ ثم تعود الأخرى. وبيانات مطفأة تُشغّل ثم تُطفأ. */
    private suspend fun onSim(subId: Int, block: suspend (Sim?, Network?) -> Unit) {
        val sims = cellular.sims()
        val sim = sims.firstOrNull { it.subId == subId } ?: return fail(R.string.speed_no_sim)
        if (cellular.inCall()) return fail(R.string.msg_in_call)
        val other = sims.firstOrNull { it.usesData && it.subId != subId }
        if ((other != null || !cellular.dataOn) && !Power.settle()) return fail(if (other == null) R.string.speed_data_off else R.string.speed_need_control)
        var turned = false
        try {
            if (other != null) {
                if (Power.use { it.setDataSim(subId) } != true) return fail(R.string.msg_failed)
                delay(1_500)
            }
            // لكل شريحة مفتاح بيانات خاص بها.
            if (!cellular.dataOn) {
                turned = true
                Power.use { it.setData(true) }
                delay(1_500)
            }
            route.use(subId) { network -> block(sim, network) } ?: fail(R.string.speed_no_route)
        } finally {
            withContext(NonCancellable) {
                if (turned) Power.use { it.setData(false) }
                if (other != null) Power.use { it.setDataSim(other.subId) }
            }
        }
    }

    private fun fail(@StringRes why: Int) = _state.update { it.copy(failed = why, speed = null) }

    override fun onCleared() {
        job?.cancel()
    }
}
