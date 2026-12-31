package com.khaled.mawja

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khaled.mawja.router.RouterModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

data class NetState(
    val loaded: Boolean = false,
    val hasPhone: Boolean = true,
    val phoneAllowed: Boolean = false,
    val sims: List<Sim> = emptyList(),
    val wifiOn: Boolean = false,
    val dataOn: Boolean = false,
    val airplane: Boolean = false,
    /** الطريق المستعمل الآن للإنترنت. */
    val onWifi: Boolean = false,
    val onCell: Boolean = false,
    val link: WifiLink? = null,
    /** ما اختاره المستخدم ويجري التحقق منه. يظهر مختارًا فورًا. */
    val wanted: Map<Int, NetMode> = emptyMap(),
    /** نتيجة آخر تغيير لكل شريحة، تبقى ظاهرة تحتها. */
    val outcomes: Map<Int, SwitchResult> = emptyMap(),
    /** الوضع السابق لكل شريحة تغيّرت في هذه الجلسة. */
    val undo: Map<Int, NetMode> = emptyMap(),
    val refreshing: Boolean = false,
    /** سطر أوضاع «مع المكالمات» تحت كل شريحة. */
    val hold: Map<Int, HoldLine> = emptyMap(),
)

data class WifiState(
    val allowed: Boolean = false,
    val locationOn: Boolean = false,
    val points: List<AccessPoint> = emptyList(),
)

data class CheckState(
    val checking: Boolean = false,
    val result: CheckResult? = null,
    /** المرحلة الجارية من التحسين. */
    @param:StringRes val stage: Int? = null,
    val improvement: Improvement? = null,
)

data class ShieldState(
    val shield: Shield = Shield(),
    val loaded: Boolean = false,
    val choices: List<AppChoice> = emptyList(),
    /** ما يعمل فعلًا الآن، لا ما حُفظ. */
    val filtering: Boolean = false,
    val vpnRunning: Boolean = false,
    /** جُرّب فتح مواقع إباحية الآن: true فُتحت، null لم يُعرف بعد. */
    val leaks: Boolean? = null,
    val vpnApps: Int = 0,
    /** لماذا لم يعمل الحجب حين طُلب. يبقى مكتوبًا تحت المفتاح: رسالة عابرة لا يراها من نظر بعيدًا. */
    @param:StringRes val failed: Int? = null,
    val busy: Boolean = false,
    /** فُتح القفل في هذه الزيارة. */
    val unlocked: Boolean = false,
)

data class UsageState(
    val loaded: Boolean = false,
    val allowed: Boolean = false,
    val period: Period = Period.Today,
    val report: UsageReport? = null,
    /** تطبيقات مقطوعة، منها ما لم يستهلك شيئًا في الفترة. */
    val blocked: List<AppUsage> = emptyList(),
    val canBlock: Boolean = false,
    /** بيانات الهاتف اليوم، مهما كانت الفترة المعروضة. */
    val today: Long? = null,
    /** رقم اليوم الذي قُرئ فيه الاستهلاك. */
    val day: Long = 0,
)

/** اختيار «تطبيقات مختارة فقط». choices فارغة القيمة: لم تُقرأ بعد. */
data class PickState(val choices: List<AppChoice>? = null, val busy: Boolean = false)

data class Message(@StringRes val text: Int, val id: Long = System.nanoTime())

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val store = AppStore(application)
    private val cellular = Cellular(application)
    private val wifi = WifiReader(application)
    private val probe = Probe(application)
    private val usage = Usage(application)
    private val guard = Guard(application)
    private val onlyMode = OnlyMode(application)
    private val improver = Improver(probe, guard)
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)

    /** تبقى null حتى تكتمل أول قراءة من القرص. */
    val state: StateFlow<AppState?> = store.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val power = Power.state

    private val _net = MutableStateFlow(NetState())
    val net = _net.asStateFlow()
    private val _wifi = MutableStateFlow(WifiState())
    val wifiState = _wifi.asStateFlow()
    private val _check = MutableStateFlow(CheckState())
    val check = _check.asStateFlow()
    private val _usage = MutableStateFlow(UsageState())
    val usageState = _usage.asStateFlow()
    private val _shield = MutableStateFlow(ShieldState())
    val shieldState = _shield.asStateFlow()
    private val _pick = MutableStateFlow(PickState())
    val pickState = _pick.asStateFlow()
    private val _rooms = MutableStateFlow(RoomsState())
    val rooms = _rooms.asStateFlow()
    private val _message = MutableStateFlow<Message?>(null)
    val message = _message.asStateFlow()

    private var modes = mapOf<Int, NetMode?>()
    private var supported = mapOf<Int, Long>()
    /** ما كان قبل أول ضغطة، لزر التراجع. */
    private val origin = mutableMapOf<Int, NetMode>()

    init {
        viewModelScope.launch { store.rooms.collect { rooms -> _rooms.update { it.copy(rooms = rooms) } } }
        viewModelScope.launch { ModeSwitch.wanted.collect { now -> _net.update { it.copy(wanted = now) } } }
        viewModelScope.launch {
            power.collect {
                if (it == PowerState.Ready) {
                    restoreBlocks()
                    // على حدة: قد يحتاج عشرات الأوامر، فلا يؤخر قراءة الشرائح.
                    background.launch { onlyMode.resume() }
                    if (store.shield.first().on) guard.enforce()
                    readModes()
                }
                readNetwork()
            }
        }
    }

    /** يعمل ما دامت الشاشة ظاهرة فقط، فلا قراءة ولا بطارية في الخلفية. */
    suspend fun watch(wifiTab: Boolean) {
        var round = 0
        Hold.resume()
        while (true) {
            // يلتقط ما تغيّر في إعدادات الهاتف أثناء التفعيل، ويكتشف توقف عملية التحكم.
            Power.refreshState()
            if (round++ % 5 == 0) readModes()
            readNetwork()
            if (wifiTab) readWifi()
            delay(2_000)
        }
    }

    private suspend fun readNetwork() = withContext(Dispatchers.IO) {
        val caps = connectivity.capabilities(connectivity.activeNetwork)
        // التحكم متوقف: لا نقرأ المودم، لكن اختيار المستخدم معروف.
        val known = if (power.value == PowerState.Ready) modes else store.holds.first()
        val sims = cellular.sims().map {
            it.copy(
                mode = known[it.subId],
                modes = NetMode.available(supported[it.subId] ?: 0).filter { mode -> mode.legacyType >= 0 || Build.VERSION.SDK_INT >= 31 },
            )
        }
        val wifiOn = wifi.enabled
        val link = if (wifiOn) wifi.link() else null
        val dataOn = cellular.dataOn
        val airplane = Settings.Global.getInt(getApplication<Application>().contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val hold = Hold.lines()
        _net.update {
            it.copy(
                loaded = true,
                hold = hold,
                hasPhone = cellular.present,
                phoneAllowed = cellular.allowed,
                sims = sims,
                wifiOn = wifiOn,
                dataOn = dataOn,
                airplane = airplane,
                onWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
                onCell = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
                link = link,
            )
        }
    }

    private suspend fun readModes() {
        if (power.value != PowerState.Ready) return
        val sims = withContext(Dispatchers.IO) { cellular.sims() }
        val kept = store.holds.first()
        for (sim in sims) {
            if (sim.subId !in supported) Power.use { it.getSupported(sim.slot) }?.let { supported = supported + (sim.subId to it) }
            if (sim.subId in ModeSwitch.wanted.value) continue
            val mask = Power.use { it.getAllowed(sim.slot, sim.subId) } ?: continue
            modes = modes + (sim.subId to if (mask > 0) NetMode.of(mask, supported[sim.subId] ?: 0, kept[sim.subId]) else null)
        }
    }

    private suspend fun readWifi() = withContext(Dispatchers.IO) {
        _wifi.value = WifiState(wifi.allowed, wifi.locationOn, wifi.nearby(SystemClock.elapsedRealtime()))
    }

    fun setMode(sim: Sim, mode: NetMode) {
        val now = ModeSwitch.wanted.value[sim.subId]
        if (now == mode || (now == null && sim.mode == mode && sim.inService)) return
        if (cellular.inCall()) return say(R.string.msg_in_call)
        _net.update { it.copy(outcomes = it.outcomes - sim.subId, undo = it.undo - sim.subId) }
        if (now == null) origin[sim.subId] = sim.mode ?: NetMode.Auto
        // خارج عمر الشاشة: الرجوع التلقائي يكتمل حتى لو خرج المستخدم من التطبيق.
        background.launch {
            val result = Hold.switch(PhoneModem(cellular), sim, mode) ?: return@launch
            readModes()
            readNetwork()
            // ضغط غيره ونحن نقرأ: السطر القديم لا يخصه.
            if (sim.subId in ModeSwitch.wanted.value) return@launch
            if (result == SwitchResult.Failed) say(R.string.msg_failed)
            else _net.update {
                it.copy(
                    outcomes = it.outcomes + (sim.subId to result),
                    // بعد الرجوع التلقائي لا شيء يُتراجع عنه.
                    undo = if (result == SwitchResult.Reverted) it.undo else it.undo + (sim.subId to (origin[sim.subId] ?: NetMode.Auto)),
                )
            }
        }
    }

    fun setDataSim(sim: Sim) = act {
        val wasOn = _net.value.dataOn
        val ok = Power.use { it.setDataSim(sim.subId) } == true
        if (ok && wasOn) {
            delay(1_000)
            Power.use { it.setData(true) }
        }
        ok
    }

    fun toggleWifi() = act { Power.use { it.setWifi(!_net.value.wifiOn) } == true }

    fun toggleData() = act {
        val on = !_net.value.dataOn
        // أوقفها الحد اليومي: تشغيلها من هنا قرار بالإكمال، فلا نطفئها بعد دقيقة.
        if (on && store.plan.first().cut != 0L) Planner.allow() else Power.use { it.setData(on) } == true
    }

    fun setLimit(bytes: Long) {
        background.launch {
            Planner.limit(bytes)
            readNetwork()
            loadUsage()
        }
    }

    fun allowData() = act { Planner.allow() }

    fun setOutageLog(on: Boolean) {
        background.launch { Outages.log(on) }
    }

    fun refresh() {
        if (_net.value.refreshing) return
        // وضع الطيران يقطع المكالمة الجارية.
        if (cellular.inCall()) return say(R.string.msg_in_call)
        val (wifiOn, dataOn) = _net.value.let { it.wifiOn to it.dataOn }
        // لا شيء يعمل ليُجدَّد: الجواب المفيد هو ما يجب تشغيله.
        if (!wifiOn && !dataOn && !_net.value.airplane) return say(R.string.msg_nothing_on)
        _net.update { it.copy(refreshing = true) }
        background.launch {
            val ok = ModeSwitch.alone { Power.use { it.refresh(wifiOn, dataOn) } } == true
            // النتيجة هي عودة الاتصال، لا نجاح الأمر.
            var online = false
            if (ok) {
                for (wait in 1..RECONNECT_SECONDS) {
                    delay(1_000)
                    online = connectivity.capabilities(connectivity.activeNetwork)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                    if (online) break
                }
            }
            readNetwork()
            _net.update { it.copy(refreshing = false) }
            say(
                when {
                    !ok -> R.string.msg_failed
                    online -> R.string.msg_refreshed
                    else -> R.string.msg_still_offline
                },
            )
        }
    }

    private fun act(block: suspend () -> Boolean) {
        viewModelScope.launch {
            if (!block()) say(R.string.msg_failed)
            delay(600)
            readNetwork()
        }
    }

    private fun quality(): Quality {
        val now = _net.value
        return (if (now.onWifi) now.link?.quality else now.sims.firstOrNull(Sim::usesData)?.quality) ?: Quality.None
    }

    /** زر واحد يكمل حتى لو خرج المستخدم من الشاشة: لا نترك الواي فاي مطفأ في المنتصف. */
    fun improve(router: RouterModel?) {
        if (_check.value.checking) return
        _check.update { it.copy(checking = true, result = null, improvement = null) }
        background.launch {
            try {
                readNetwork()
                readWifi()
                _check.update { it.copy(stage = R.string.stage_check) }
                router?.prepare()
                val improvement = improver.run(
                    quality = ::quality, net = { _net.value }, points = { _wifi.value.points }, router = router, busy = cellular.inCall(),
                ) { stage -> _check.update { it.copy(stage = stage) } }
                var result = improvement.after.copy(line = router?.lineNow())
                if (result.wifi && result.internetMs != null) {
                    _check.update { it.copy(stage = R.string.stage_speed) }
                    result = result.copy(mbps = SpeedTest(GLANCE_BYTES, duration = 5_000).glance())
                }
                _check.update { it.copy(result = result, improvement = improvement) }
            } finally {
                _check.update { it.copy(checking = false, stage = null) }
            }
        }
    }

    fun loadShield() {
        viewModelScope.launch {
            val shield = store.shield.first()
            val (choices, vpn) = withContext(Dispatchers.IO) { guard.choices() to guard.vpnApps().size }
            _shield.update {
                it.copy(
                    shield = shield, loaded = true, choices = choices, vpnApps = vpn,
                    filtering = guard.active() != null, vpnRunning = guard.vpnRunning(),
                )
            }
            if (shield.sites) viewModelScope.launch { guard.leaks().let { leaks -> _shield.update { it.copy(leaks = leaks) } } }
            if (shield.on) GuardJob.schedule(getApplication(), true) // إيقاف التطبيق قسرًا يمحو المهمة.
            if (shield.forgotAt == 0L) return@launch
            when {
                shield.forgotBoot != boot() -> save(shield.copy(forgotAt = SystemClock.elapsedRealtime(), forgotBoot = boot()))
                SystemClock.elapsedRealtime() - shield.forgotAt > FORGOT_WAIT -> save(shield.copy(pin = "", forgotAt = 0))
            }
        }
    }

    private fun boot() = Settings.Global.getInt(getApplication<Application>().contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** لا يمس برامج VPN: الحجب يعمل من داخل أغلبها، والشاشة تجرّب وتقول إن تجاوزه أحدها. */
    fun setSites(on: Boolean) = shield { now ->
        if (on && !guard.filter()) return@shield null.also { _shield.update { old -> old.copy(failed = if (guard.vpnRunning()) R.string.shield_no_dns_vpn else R.string.shield_no_dns) } }
        if (!on) guard.unfilter()
        now.copy(sites = on)
    }

    fun setVpn(on: Boolean) = shield { now -> applyVpn(now, on) }

    private suspend fun applyVpn(now: Shield, on: Boolean): Shield? {
        val ok = Power.use { shell ->
            guard.vpnApps().map { name ->
                shell.setVpnAllowed(name, !on)
                // تطبيق منعه المستخدم وحده يبقى ممنوعًا.
                if (on || name !in now.apps) shell.setSuspended(name, on) else true
            }.all { it }
        }
        return if (ok == true) now.copy(vpn = on) else null
    }

    fun setApp(name: String, blocked: Boolean) = shield { now ->
        if (Power.use { it.setSuspended(name, blocked) } != true) null else now.copy(apps = if (blocked) now.apps + name else now.apps - name)
    }

    private fun shield(change: suspend (Shield) -> Shield?) {
        if (_shield.value.busy) return
        _shield.update { it.copy(busy = true, failed = null) }
        background.launch {
            val done = withContext(Dispatchers.IO) {
                Guard.lock.withLock { runCatching { change(store.shield.first())?.also { save(it) } }.getOrNull() }
            }
            if (done == null && _shield.value.failed == null) _shield.update { it.copy(failed = R.string.msg_failed) }
            _shield.update { it.copy(busy = false) }
            loadShield()
        }
    }

    private suspend fun save(next: Shield) {
        store.setShield(next)
        GuardJob.schedule(getApplication(), next.on)
        _shield.update { it.copy(shield = next) }
    }

    fun setPin(pin: String) {
        viewModelScope.launch {
            val hash = if (pin.isEmpty()) "" else withContext(Dispatchers.Default) { Guard.hash(pin) }
            save(store.shield.first().copy(pin = hash, forgotAt = 0))
            _shield.update { it.copy(unlocked = false) }
            say(if (pin.isEmpty()) R.string.pin_removed else R.string.pin_saved)
        }
    }

    fun unlock(pin: String) {
        viewModelScope.launch {
            delay(600)
            val ok = withContext(Dispatchers.Default) { Guard.matches(pin, _shield.value.shield.pin) }
            if (!ok) return@launch say(R.string.pin_wrong)
            _shield.update { it.copy(unlocked = true) }
            // من عرف الرمز لم ينسه: الطلب القديم لا يرفع القفل لاحقًا.
            store.shield.first().takeIf { it.forgotAt > 0 }?.let { save(it.copy(forgotAt = 0)) }
        }
    }

    fun forgotPin() {
        viewModelScope.launch {
            val now = store.shield.first()
            if (now.forgotAt == 0L) save(now.copy(forgotAt = SystemClock.elapsedRealtime(), forgotBoot = boot()))
        }
    }

    fun lockShield() = _shield.update { it.copy(unlocked = false) }

    fun loadUsage(period: Period = _usage.value.period) {
        _usage.update { it.copy(period = period) }
        viewModelScope.launch {
            val allowed = usage.allowed
            val report = if (allowed) {
                withContext(Dispatchers.IO) { usage.report(period, LocalDate.now(), ZoneId.systemDefault()) }
            } else {
                null
            }
            val canBlock = Power.use { it.canBlockApps() } == true
            val blocked = withContext(Dispatchers.IO) { store.state.first().blocked.mapNotNull(usage::idle) }
            val day = LocalDate.now()
            val today = if (allowed) withContext(Dispatchers.IO) { usage.mobile(day, ZoneId.systemDefault()) } else null
            _usage.update { if (it.period == period) UsageState(true, allowed, period, report, blocked, canBlock, today, day.toEpochDay()) else it }
        }
    }

    fun setInternet(packageName: String, allowed: Boolean) = act {
        val ok = Power.use { it.setAppInternet(packageName, allowed) } == true
        if (ok) {
            store.setBlocked(packageName, !allowed)
            val only = store.only.first()
            // في وضع «تطبيقات مختارة» الوصل يعني ضم التطبيق إليها، وإلا قُطع من جديد.
            if (allowed && (only.on || packageName in only.cut)) onlyMode.edit { if (it.on) it.copy(allowed = it.allowed + packageName) else it }
            loadUsage()
        }
        ok
    }

    /** بعد إيقاف التحكم لا يبقى من يعيد الإنترنت إلى التطبيقات، فنعيده قبله. */
    fun stopControl() {
        background.launch {
            if (store.only.first().on) onlyMode.edit { it.copy(on = false) }
            Hold.quit()
            Power.stop()
        }
    }

    fun loadChoices() {
        viewModelScope.launch {
            val choices = withContext(Dispatchers.IO) { onlyMode.choices() }
            _pick.update { it.copy(choices = choices) }
        }
    }

    fun setOnly(on: Boolean) = changeOnly { it.copy(on = on) }

    fun pick(packageName: String, allowed: Boolean) =
        changeOnly { it.copy(allowed = if (allowed) it.allowed + packageName else it.allowed - packageName) }

    /** يكمل حتى لو خرج المستخدم من الشاشة: لا نترك نصف التطبيقات مقطوعًا. */
    private fun changeOnly(change: (Only) -> Only) {
        if (_pick.value.busy) return
        _pick.update { it.copy(busy = true) }
        background.launch {
            if (!onlyMode.edit(change)) say(R.string.msg_failed)
            _pick.update { it.copy(busy = false) }
        }
    }

    /** القطع لا يبقى بعد إعادة تشغيل الهاتف، فنعيده عند أول فتح والتحكم مفعّل. */
    private suspend fun restoreBlocks() {
        val blocked = store.state.first().blocked
        if (blocked.isNotEmpty()) Power.use { shell -> blocked.forEach { shell.setAppInternet(it, false) } }
    }

    /** أوسط عشر قراءات: الرقم يقفز كثيرًا والهاتف في اليد. */
    fun measureRoom(name: String) {
        if (_rooms.value.measuring) return
        _rooms.update { it.copy(measuring = true) }
        viewModelScope.launch {
            try {
                val seen = List(10) { withContext(Dispatchers.IO) { wifi.link()?.dbm }.also { delay(500) } }.filterNotNull().sorted()
                val lost = probe.routerLoss()
                if (seen.isEmpty()) say(R.string.router_no_wifi) else store.addRoom(Room(name, seen[seen.size / 2], lost ?: 0))
            } finally {
                _rooms.update { it.copy(measuring = false) }
            }
        }
    }

    fun clearRooms() {
        viewModelScope.launch { store.clearRooms() }
    }

    fun toured() {
        viewModelScope.launch { store.setToured() }
    }

    fun setTheme(theme: ThemeMode) {
        viewModelScope.launch { store.setTheme(theme) }
    }

    fun say(@StringRes text: Int) {
        _message.value = Message(text)
    }

    fun messageShown(message: Message) {
        _message.compareAndSet(message, null)
    }

    private companion object {
        const val RECONNECT_SECONDS = 25
        const val GLANCE_BYTES = 4_000_000L
        const val FORGOT_WAIT = 24 * 60 * 60_000L
        val background = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    }
}
