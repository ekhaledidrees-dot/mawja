package com.khaled.mawja.router

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.khaled.mawja.AppStore
import com.khaled.mawja.R
import com.khaled.mawja.Power
import com.khaled.mawja.Vpn
import com.khaled.mawja.WatchJob
import com.khaled.mawja.capabilities
import com.khaled.mawja.devices.Found as LanDevice
import com.khaled.mawja.devices.Guess
import com.khaled.mawja.devices.Hints
import com.khaled.mawja.devices.Identify
import com.khaled.mawja.devices.LanScan
import com.khaled.mawja.devices.Vendors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Inet4Address
import java.net.URL
import java.net.URLConnection

enum class Phase { Searching, NoWifi, Vpn, NoRouter, Unknown, NeedsLogin, Entering, Ready }

enum class Reads { No, Now, Nothing, Done }

data class RouterState(
    val phase: Phase = Phase.Searching,
    val address: String? = null,
    val model: String? = null,
    val skills: Set<Skill> = emptySet(),
    val parts: Set<Part> = emptySet(),
    val refused: Login? = null,
    val user: String = "admin",
    val info: Info? = null,
    val wifi: List<RouterWifi> = emptyList(),
    val devices: List<Device> = emptyList(),
    val loadingDevices: Boolean = false,
    val line: Line? = null,
    /** ما وجده الهاتف بنفسه على الشبكة، ولو لم ندخل الراوتر. */
    val around: List<Around> = emptyList(),
    val scanning: Boolean = false,
    /** نوع كل جهاز، بعنوانه. */
    val guesses: Map<String, Guess> = emptyMap(),
    /** أسماء كتبها المستخدم، بعنوان الجهاز. */
    val names: Map<String, String> = emptyMap(),
    val myIp: String? = null,
    val busy: Boolean = false,
    /** دخلنا بكلمة سر المصنع التي يعرفها الجميع. */
    val factoryLogin: Boolean = false,
    /** أسماء المواقع لكل البيت تمر عبر خادم يحجب الإباحية. null: لم يُقرأ. */
    val family: Boolean? = null,
    /** صفحة الراوتر مفتوحة لمن على الإنترنت. null: لم يُعرف. */
    val remote: Boolean? = null,
    val watch: Boolean = true,
    /** كل إعداد قرأناه، بقيمته الآن. */
    val settings: List<Setting> = emptyList(),
    /** أماكن الإعدادات في صفحة راوتر لا نعرف نوعه. */
    val spots: List<Spot> = emptyList(),
    /** ما نقود المستخدم إليه الآن في صفحة الراوتر، واحدًا بعد واحد. */
    val hints: List<Hint> = emptyList(),
    /** أكبر حزمة تمر من هذا الخط، مقيسة من الهاتف. */
    val mtu: Int? = null,
    /** بايتات الإنترنت لكل البيت منذ تشغيل الراوتر. */
    val total: Long? = null,
    /** «إصلاح الكل» يعمل الآن، وقد يأخذ دقائق. */
    val fixing: Boolean = false,
    /** متى قُرئت الأجهزة وعدّاداتها. صفر: لم تُقرأ. */
    val readAt: Long = 0,
    /** القياس قبل آخر إصلاح وبعده. */
    val before: Measure? = null,
    val after: Measure? = null,
    /** توجد قيم سابقة يمكن إرجاعها. */
    val canUndo: Boolean = false,
    /** الدخول يجري الآن من صفحة الراوتر نفسها. */
    val viaPage: Boolean = false,
    val reading: Reads = Reads.No,
    /** نوع لا نعرفه: نقرأ منه ولا نكتب فيه. */
    val readOnly: Boolean = false,
    /** كلمة سر محفوظة لراوتر بهذا النوع والعنوان، ولا نعرف أنه هو نفسه: ندخل بضغطة لا وحدنا. */
    val remembered: Boolean = false,
    /** اسم الشبكة وكلمة سرها بعد تغييرهما، ليعود الهاتف إليها. */
    val rejoin: Pair<String, String>? = null,
    @param:StringRes val note: Int? = null,
) {
    fun nameOf(device: Device): String? = names[device.mac] ?: device.name ?: near(device)?.found?.hints?.name

    /** قائمة الراوتر أصدق. وحين لا يعطيها نعرض ما وجده الهاتف. */
    val everyone: List<Device>
        get() = devices.ifEmpty { around.map { Device(it.found.mac ?: it.found.ip, it.found.ip, it.found.hints.name) } }

    private fun near(device: Device) = around.firstOrNull { it.found.mac == device.mac || (device.ip != null && it.found.ip == device.ip) }

    fun guessOf(device: Device): Guess? = guesses[device.mac] ?: near(device)?.guess
}

data class Around(val found: LanDevice, val guess: Guess)

/** ما يشعر به المستخدم: السرعة بالميغابت، والاستجابة، والفقد. */
data class Measure(val mbps: Double?, val ms: Int?, val loss: Int)

/** الراوتر الذي يتصل به الهاتف الآن. */
open class RouterModel(application: Application) : AndroidViewModel(application) {
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)
    private val vault by lazy { Vault(application) }
    private val store = AppStore(application)
    private val lock = Mutex()

    private val _state = MutableStateFlow(RouterState())
    val state = _state.asStateFlow()

    private var router: Router? = null
    private var web: Web? = null
    private var pass: Pass? = null

    /** ما كتبه المستخدم الآن ولم يقبله الراوتر بعد: لا يُحفظ على القرص حتى ينجح. */
    private var typed: Pass? = null
    private var pages: Map<String, String> = emptyMap()
    private var id = ""

    /** أُوقف VPN: نكمل وحدنا بدل أن يعود المستخدم ويضغط. */
    private val vpnGone = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) {
            if (_state.value.phase == Phase.Vpn) viewModelScope.launch {
                delay(1_000)
                if (_state.value.phase == Phase.Vpn) find()
            }
        }
    }

    init {
        runCatching {
            connectivity.registerNetworkCallback(
                NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_TRUSTED)
                    .addTransportType(NetworkCapabilities.TRANSPORT_VPN).build(),
                vpnGone,
            )
        }
        viewModelScope.launch { store.names.collect { names -> _state.update { it.copy(names = names) } } }
        viewModelScope.launch { store.routerWatch.collect { on -> _state.update { it.copy(watch = on) } } }
    }

    class Way(val network: Network?, val gateway: String, val ip: String?, val prefix: Int = 24, val open: (URL) -> URLConnection)

    protected open fun way(): Way? {
        @Suppress("DEPRECATION")
        val network = connectivity.allNetworks.firstOrNull {
            val caps = connectivity.capabilities(it)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } ?: return null
        val link = connectivity.getLinkProperties(network) ?: return null
        val gateway = link.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address && !it.gateway!!.isAnyLocalAddress }?.gateway?.hostAddress ?: return null
        val mine = link.linkAddresses.firstOrNull { it.address is Inet4Address }
        return Way(network, gateway, mine?.address?.hostAddress, mine?.prefixLength ?: 24, network::openConnection)
    }

    /** شبكة الواي فاي التي يجب أن تمر عبرها صفحة الراوتر. */
    fun network(): Network? = way()?.network

    fun open() {
        if (_state.value.fixing) return // بحث جديد في منتصف الإصلاح يمنع إرجاع إعداد قطع النت.
        val now = way()
        if (_state.value.phase == Phase.Ready && now?.gateway == _state.value.address) return reload()
        find()
    }

    /** address: عنوان كتبه المستخدم، حين يكون الراوتر الأصلي خلف راوتر ثانٍ. */
    fun find(address: String? = null) {
        if (_state.value.fixing) return
        viewModelScope.launch { search(address) }
    }

    /** كالتالي، لكنه يكمل ولو غادر المستخدم الشاشة: قراءة مقطوعة في منتصفها تعطي قائمة ناقصة. */
    fun ready(): Job = viewModelScope.launch { prepare() }

    fun again(): Job = viewModelScope.launch { refresh() }

    /** قبل الفحص: ندخل وحدنا إن كانت كلمة السر محفوظة، كي يشمل الفحص ما بداخل الراوتر. */
    suspend fun prepare() {
        if (_state.value.phase == Phase.Ready && way()?.gateway == _state.value.address) return
        if (way() != null && withContext(Dispatchers.IO) { vault.any() }) search(null, visible = false)
    }

    private suspend fun search(address: String?, visible: Boolean = true) {
        lock.withLock {
            router = null
            typed = null
            pages = emptyMap()
            val way = way()?.let { if (address == null) it else Way(it.network, address, it.ip, it.prefix, it.open) }
            if (way == null) {
                _state.update { RouterState(Phase.NoWifi, names = it.names, watch = it.watch, rejoin = it.rejoin) }
                return@withLock
            }
            _state.update { RouterState(Phase.Searching, way.gateway, names = it.names, myIp = way.ip, watch = it.watch, around = it.around, guesses = it.guesses, rejoin = it.rejoin) }
            if (visible && address == null) look(way)
            val found = withContext(Dispatchers.IO) { runCatching { detect(way) }.getOrNull() }
            if (found == null) {
                _state.update { it.copy(phase = if (Vpn.running(connectivity)) Phase.Vpn else Phase.NoRouter) }
                return@withLock
            }
            id = listOf(found.family, found.model, way.gateway).joinToString("|")
            val place = withContext(Dispatchers.IO) { where() }
            fun saved(key: String) = vault.load(key)?.takeIf { it.certificate == null || it.certificate == web?.certificate }
            val maybe = place?.let { saved("$id|$it") } ?: saved(id)
            val known = maybe?.takeIf { it.opens(place) }
            pass = maybe
            router = found.router
            pages = mapOf("/" to Detect.first)
            _state.update {
                it.copy(
                    phase = if (found.router == null) Phase.Unknown else if (known == null) Phase.NeedsLogin else Phase.Entering,
                    model = found.model, skills = found.router?.skills.orEmpty(), parts = found.router?.parts.orEmpty(), user = maybe?.user ?: "admin",
                    remembered = maybe != null && known == null,
                    // نوع لا نعرفه وكلمة سره محفوظة لهذه الشبكة: صفحته تدخل وحدها.
                    viaPage = visible && found.router == null && known != null,
                )
            }
            if (found.router != null && known != null) enterNow(known)
        }
    }

    private val vendors by lazy { Vendors(getApplication<Application>()) }
    private var looking: Job? = null

    /** من على الشبكة وما نوعه، بلا دخول إلى الراوتر. */
    private fun look(way: Way) {
        val ip = way.ip ?: return
        if (way.network == null || looking?.isActive == true) return
        _state.update { it.copy(scanning = true) }
        looking = viewModelScope.launch(Dispatchers.IO) {
            try {
                val found = LanScan(getApplication<Application>()).run(way.network, way.gateway, ip, way.prefix) { Power.use { it.neighbours() } }
                val around = found.map { Around(it, Identify.guess(it.mac, it.hints.name, it.hints, vendors::of)) }
                _state.update { it.copy(around = around) }
                guess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Trace.add("scan ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                _state.update { it.copy(scanning = false) }
            }
        }
    }

    /** الاسم من الراوتر، والصانع من العنوان، وما أعلنه الجهاز عن نفسه: معًا تعطي النوع. */
    private suspend fun guess() = withContext(Dispatchers.IO) {
        val state = _state.value
        val guesses = state.devices.associate { device ->
            val hints = state.around.firstOrNull { it.found.mac == device.mac || (device.ip != null && it.found.ip == device.ip) }?.found?.hints ?: Hints()
            device.mac to Identify.guess(device.mac, device.name ?: hints.name, hints, vendors::of)
        }
        _state.update { it.copy(guesses = guesses) }
    }

    /** اسم شبكة الواي فاي إن سمح أندرويد بقراءته. */
    @Suppress("DEPRECATION")
    private fun place(): String? = runCatching {
        getApplication<Application>().getSystemService(WifiManager::class.java).connectionInfo?.ssid?.trim('"')
    }.getOrNull()?.takeUnless { it.isBlank() || it == "<unknown ssid>" }

    /** الاسم نفسه عبر التحكم المباشر: أندرويد يخفيه عن التطبيق في الخلفية أو بلا إذن الموقع. */
    private suspend fun where(): String? = place() ?: Power.use { it.wifiName() }?.takeIf(String::isNotEmpty)

    private fun keep(next: Pass, place: String?) {
        val pass = next.copy(place = place, doubt = false)
        vault.save(id, pass)
        if (place != null) vault.save("$id|$place", pass)
    }

    fun enterRemembered() {
        val saved = pass ?: return
        enter(saved.user, saved.password)
    }

    private suspend fun drop() {
        vault.forget(id)
        where()?.let { vault.forget("$id|$it") }
    }

    /** رُفضت. على شبكتنا يعني أنها تغيّرت فننساها، وإن لم نعرف أين نحن نبقيها ولا نعيد تجربتها وحدنا. ما كتبه المستخدم خطأً لا يمحو المحفوظ. */
    private suspend fun refused(tried: Pass) {
        val here = where()
        val saved = here?.let { vault.load("$id|$it") } ?: vault.load(id) ?: return
        if (saved.user != tried.user || saved.password != tried.password) return
        if (here != null && saved.place == here) drop() else vault.save(id, saved.copy(doubt = true))
    }

    private fun detect(way: Way): Found {
        fun attempt(first: Web) = Detect.run(first).also { web = first }
        return try {
            attempt(Web(way.gateway, way.open))
        } catch (e: IOException) {
            // مع VPN يمنع أندرويد ربط الطلب بالواي فاي. الطريق العادي يصل إن كان VPN يستثني شبكة البيت.
            if (!Vpn.running(connectivity) || Vpn.swallows(connectivity, way.gateway)) throw e
            attempt(Web(way.gateway))
        }
    }

    fun enter(user: String, password: String) {
        if (_state.value.phase == Phase.Entering) return
        typed = Pass(user, password)
        if (router == null) return enterByPage()
        _state.update { it.copy(phase = Phase.Entering, refused = null, user = user) }
        viewModelScope.launch { lock.withLock { enterNow(Pass(user, password)) } }
    }

    /** كتبها المستخدم في صفحة الراوتر نفسها لا عندنا: تُحفظ مثل غيرها بعد أن تنجح. */
    fun typedInPage(user: String, password: String) {
        typed = Pass(user, password)
    }

    /** رفضت صفحة الراوتر المحفوظ: لا نعيد تجربته وحدنا، فالتكرار يقفل الراوتر. */
    fun pageRefused() {
        val tried = saved() ?: return
        typed = null
        pass = null
        _state.update { it.copy(remembered = false) }
        viewModelScope.launch(Dispatchers.IO) { refused(tried) }
    }

    /** صفحة يراها المستخدم الآن كاملة القيم: نتعلم منها أماكن أكثر مما في الصفحة الخام. */
    fun learn(pages: Map<String, String>) {
        val general = router as? General ?: return
        viewModelScope.launch(Dispatchers.Default) {
            runCatching { general.learn(pages) }
            _state.update { it.copy(spots = general.spots, settings = general.settings(), skills = general.skills) }
        }
    }

    /** صفحة الراوتر تعرف كيف تدخل إلى نفسها مهما كان نوعها. */
    fun enterByPage() = _state.update { it.copy(viaPage = true, reading = Reads.No, refused = null, phase = if (router == null) Phase.Unknown else Phase.NeedsLogin) }

    fun pageClosed() = _state.update { it.copy(viaPage = false, reading = Reads.No, hints = emptyList()) }

    /** نفتح صفحة الراوتر على كل إعداد ونضع قيمته، والمستخدم يضغط حفظ. */
    fun guide(hints: List<Hint>) = _state.update { it.copy(hints = hints) }

    /** انتهت الجولة في صفحة الراوتر: نقرأ ما ثبت. */
    fun guided(url: String, cookies: String?, basic: Boolean) {
        _state.update { it.copy(hints = emptyList(), reading = Reads.No) }
        inside(url, cookies, basic)
    }

    /** دخل المستخدم من الصفحة: نقرأ بجلستها نفسها. */
    fun inside(url: String, cookies: String?, basic: Boolean) {
        if (_state.value.reading == Reads.Now) return
        // فتح الصفحة من لوحة راوتر نعرفه: لوحته أغنى من القراءة العامة، فلا نبدّلها.
        if (_state.value.phase == Phase.Ready && !_state.value.readOnly) return _state.update { it.copy(reading = Reads.Done) }
        _state.update { it.copy(reading = Reads.Now) }
        viewModelScope.launch {
            lock.withLock {
                val way = way()
                val saved = saved()
                val general = withContext(Dispatchers.IO) {
                    runCatching {
                        val port = URL(url).port.takeIf { it != -1 }
                        val session = Web(_state.value.address!! + port?.let { ":$it" }.orEmpty(), way?.open ?: { it.openConnection() }, web?.certificate)
                        if (url.startsWith("https")) session.secure(port ?: 443)
                        cookies?.split(';')?.forEach { cookie -> if ('=' in cookie) session.cookies[cookie.substringBefore('=').trim()] = cookie.substringAfter('=').trim() }
                        val headers = if (basic && saved != null) mapOf("Authorization" to "Basic " + base64("${saved.user}:${saved.password}")) else emptyMap()
                        General(session, url, headers).let { it to it.explore() }
                    }.onFailure { Trace.add("read failed ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
                }
                // صفحات قُرئت تعني أن كلمة السر صحيحة.
                if (saved != null && general?.first?.pages?.isNotEmpty() == true) {
                    pass = saved
                    withContext(Dispatchers.IO) { runCatching { keep(saved, where()) } }
                }
                general?.first?.pages?.takeIf { it.isNotEmpty() }?.let { pages = pages + it }
                Trace.add("read ${general?.first?.pages?.size ?: 0} pages, understood ${general?.second}")
                if (general?.second != true) {
                    _state.update { it.copy(reading = Reads.Nothing) }
                    return@withLock
                }
                router = general.first
                _state.update {
                    it.copy(
                        phase = Phase.Ready, viaPage = false, reading = Reads.No, readOnly = true, refused = null, skills = general.first.skills, parts = emptySet(),
                        factoryLogin = saved != null && Inspect.factory(saved.password),
                    )
                }
                load()
            }
        }
    }

    /** نص التقرير بعد محو كلمات السر منه. */
    fun report(version: String): String {
        val now = _state.value
        val secrets = listOfNotNull(typed?.password, pass?.password, typed?.user, pass?.user).filter { it != "admin" } + now.wifi.flatMap { listOfNotNull(it.ssid, it.password) } + now.devices.mapNotNull { it.name }
        return Report.write(version, now, router?.family?.name ?: "none", pages, secrets)
    }

    private suspend fun enterNow(next: Pass) {
        val answer = withContext(Dispatchers.IO) {
            runCatching { router!!.login(next.user, next.password) }.onFailure { Trace.add("login ${it.javaClass.simpleName}: ${it.message}") }.getOrDefault(Login.Failed)
        }
        Trace.add("login $answer")
        // قال الراوتر كلامًا لا نفهمه: لا نقف عند رسالة، بل ندخل من صفحته.
        if (answer == Login.Failed) {
            typed = next
            return enterByPage()
        }
        if (answer != Login.Ok) {
            // انقطع الاتصال ونحن نغيّر كلمة سر الراوتر، فلم نعرف أيهما ثبتت: نجرّب الثانية مرة واحدة، ولا نمحوها قبل أن يُحكم عليها.
            if (answer is Login.Wrong) {
                val other = withContext(Dispatchers.IO) { vault.load("$id$NEXT") }
                if (other != null && other.password != next.password) return enterNow(other)
                withContext(Dispatchers.IO) { vault.forget("$id$NEXT") }
            }
            // كلمة مرفوضة لا تُعاد تلقائيًا أبدًا: خمس محاولات خاطئة تقفل الراوتر.
            if (answer is Login.Wrong) {
                pass = null
                withContext(Dispatchers.IO) { refused(next) }
            }
            _state.update { it.copy(phase = Phase.NeedsLogin, refused = answer, remembered = false) }
            return
        }
        pass = next.copy(certificate = web?.certificate)
        // «نجح الدخول» لا يكفي: راوتر قريب من النوع المعروف قد يقبله ثم لا تُقرأ منه صفحة، فتظهر شاشة فارغة.
        val wifi = read { it.wifi() }
        if (wifi.isNullOrEmpty() && read { it.devices() }.isNullOrEmpty()) {
            Trace.add("login ok but nothing readable")
            if (_state.value.phase == Phase.NeedsLogin) return
            typed = next
            return enterByPage()
        }
        withContext(Dispatchers.IO) { runCatching { keep(pass!!, where()); vault.forget("$id$NEXT") } }
        WatchJob.sync(getApplication(), edge = false)
        _state.update { it.copy(phase = Phase.Ready, refused = null, factoryLogin = Inspect.factory(next.password)) }
        load()
    }

    fun reload() {
        if (_state.value.phase != Phase.Ready) return
        viewModelScope.launch { lock.withLock { load() } }
    }

    /** قراءة جديدة وننتظرها. */
    suspend fun refresh() {
        if (_state.value.phase == Phase.Ready) lock.withLock { load() }
    }

    private suspend fun load() {
        _state.update { it.copy(loadingDevices = true) }
        skills()
        read { it.info() }?.let { info -> _state.update { it.copy(info = info, model = info.model ?: it.model) } }
        val wifi = read { it.wifi() }
        if (wifi != null) _state.update { it.copy(wifi = wifi, parts = router?.parts.orEmpty()) }
        // راوتر ندخله من صفحته وانتهت جلسته: تدخل الصفحة وحدها من جديد بالمحفوظ.
        if (wifi == null && router is General && saved() != null) return _state.update { it.copy(loadingDevices = false, viaPage = true, reading = Reads.No) }
        if (Skill.Line in _state.value.skills) _state.update { it.copy(line = null) }.also { read { it.line() }?.let { line -> _state.update { it.copy(line = line) } } }
        if (Skill.Names in _state.value.skills) readFamily()
        if (Skill.Remote in _state.value.skills) read { it.remote() }.let { remote -> _state.update { it.copy(remote = remote) } }
        (router as? General)?.let { general -> _state.update { it.copy(spots = general.spots) } }
        if (Skill.Settings in _state.value.skills) read { it.settings() }?.let { list -> _state.update { it.copy(settings = list) } }
        skills()
        if (Skill.Total in _state.value.skills) read { it.total() }.let { total -> _state.update { it.copy(total = total) } }
        val devices = read { it.devices() }
        skills()
        _state.update { it.copy(loadingDevices = false, devices = devices ?: it.devices, readAt = if (devices != null) System.currentTimeMillis() else it.readAt, canUndo = store.undo.first().router == id) }
        runCatching { guess() }
        if (_state.value.mtu == null && _state.value.settings.any { it.knob == Knob.Mtu } && wifiCarries()) {
            withContext(Dispatchers.IO) { Mtu.measure() }?.let { mtu -> _state.update { it.copy(mtu = mtu) } }
        }
    }

    /** النت يمر الآن من الواي فاي نفسه، فما نقيسه يخص هذا الراوتر. */
    private fun wifiCarries(): Boolean = connectivity.capabilities(connectivity.activeNetwork)?.let {
        it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } == true

    /** بعض الأنواع لا تُعرف قدرتها إلا بعد قراءة صفحاتها. */
    private fun skills() = _state.update { it.copy(skills = router?.skills ?: it.skills) }

    /** null: لم يعطِ الراوتر جوابًا نفهمه، فيختفي القسم بدل أن يعرض رقمًا خاطئًا. */
    private suspend fun <T> read(block: (Router) -> T): T? = withContext(Dispatchers.IO) {
        val now = router ?: return@withContext null
        repeat(2) { attempt ->
            try {
                return@withContext block(now)
            } catch (_: SessionExpired) {
                if (attempt == 1 || !again(now)) return@withContext null
            } catch (e: Exception) {
                Trace.add("read ${e.javaClass.simpleName}: ${e.message}")
                return@withContext null // صفحة غير متوقعة من راوتر مختلف قليلًا لا تُسقط التطبيق.
            }
        }
        null
    }

    private suspend fun again(now: Router): Boolean {
        val saved = pass ?: return false
        val answer = runCatching { now.login(saved.user, saved.password) }.getOrDefault(Login.Failed)
        if (answer is Login.Wrong || answer is Login.Locked) {
            // تغيّرت كلمة سر الراوتر من مكان آخر: محاولة ثانية وثالثة تقفله على البيت كله.
            pass = null
            if (answer is Login.Wrong) refused(saved)
            _state.update { it.copy(phase = Phase.NeedsLogin, refused = answer, remembered = false) }
        }
        return answer == Login.Ok
    }

    /**
     * كل تغيير: اكتب، ثم اقرأ من الراوتر، ولا نقول «تم» إلا إن ظهر التغيير فيه.
     * confirmed: ‏null تعني أن الاتصال انقطع ولا نعرف.
     */
    private fun change(
        done: Int, write: (Router) -> Unit, check: Boolean = true,
        waits: List<Long> = listOf(1_000L, 3_000L, 6_000L, 10_000L), failed: Int = R.string.router_not_kept, undo: ((Router) -> Unit)? = null,
        confirmed: suspend () -> Boolean? = { null },
    ) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, note = null) }
        viewModelScope.launch {
            val note = lock.withLock {
                val sent = withContext(Dispatchers.IO) {
                    val now = router ?: return@withContext false
                    try {
                        write(now)
                        true
                    } catch (_: SessionExpired) {
                        // الجلسة انتهت قبل أن يأخذ الراوتر التغيير، فالإعادة آمنة.
                        try {
                            again(now) && true.also { write(now) }
                        } catch (_: RouterException) {
                            false
                        } catch (e: IOException) {
                            e !is SessionExpired
                        }
                    } catch (e: RouterException) {
                        false
                    } catch (_: java.net.ConnectException) {
                        false // لم يصل الطلب أصلًا.
                    } catch (_: IOException) {
                        true // الواي فاي ينقطع لحظة تغييره، والقراءة بعده هي الحكم.
                    } catch (_: Exception) {
                        false
                    }
                }
                if (!sent) {
                    seen() // بعض الراوترات تأخذ التغيير على دفعتين، فقد تكون الأولى ثبتت.
                    R.string.router_refused
                } else {
                    var result: Boolean? = null
                    if (!check) return@withLock done
                    for (wait in waits) {
                        delay(wait)
                        result = confirmed()
                        if (result == true) break
                    }
                    when (result) {
                        true -> done
                        false -> {
                            if (undo != null) read(undo)
                            failed
                        }
                        null -> R.string.router_unsure
                    }
                }
            }
            // رفضه الراوتر: كلمة السر القديمة هي الصحيحة، فلا نعرض الاتصال بالجديدة.
            val kept = note != R.string.router_refused && note != R.string.router_not_kept
            val offline = note == R.string.router_unsure && _state.value.rejoin != null
            _state.update { it.copy(busy = false, note = if (offline) R.string.router_rejoin else note, rejoin = it.rejoin.takeIf { kept }) }
        }
    }

    private suspend fun seen(): List<RouterWifi>? = read { it.wifi() }?.also { wifi -> _state.update { it.copy(wifi = wifi) } }

    /** الهاتف يخرج من الشبكة حين يتغيّر اسمها أو كلمة سرها، فنحفظ الجديد ليعود بضغطة. */
    fun setWifi(network: RouterWifi, ssid: String?, password: String?) {
        // الاسم الجديد شبكة جديدة في نظر أندرويد، فنحفظ دخول الراوتر تحته أيضًا.
        if (ssid != null) pass?.let { saved -> viewModelScope.launch(Dispatchers.IO) { runCatching { keep(saved, ssid) } } }
        val key = password ?: network.password
        _state.update { it.copy(rejoin = if (key != null) (ssid ?: network.ssid) to key else null) }
        applyWifi(network, ssid, password)
    }

    private fun applyWifi(network: RouterWifi, ssid: String?, password: String?) = change(
        R.string.router_wifi_done,
        write = { it.setWifi(network.id, ssid, password) },
        confirmed = {
            seen()?.firstOrNull { it.id == network.id }?.let { now ->
                (ssid == null || now.ssid == ssid) && (password == null || now.password == null || now.password == password)
            }
        },
    )

    fun setChannel(network: RouterWifi, channel: Int) = change(
        R.string.router_channel_done,
        write = { it.setChannel(network.id, channel) },
        confirmed = { seen()?.firstOrNull { it.id == network.id }?.let { it.channel == channel } },
    )

    /** limit: ‏null تعني بلا حد. */
    fun setLimit(network: RouterWifi, limit: Int?) {
        val number = limit ?: router?.noLimit ?: return
        change(
            R.string.router_limit_done,
            write = { it.setLimit(network.id, number) },
            confirmed = { seen()?.firstOrNull { it.id == network.id }?.let { (it.limit ?: 0) == number } },
        )
    }

    fun setBlocked(device: Device, blocked: Boolean) = change(
        if (blocked) R.string.router_block_done else R.string.router_unblock_done,
        write = { it.setBlocked(device, blocked) },
        confirmed = {
            read { it.devices() }?.let { devices ->
                _state.update { it.copy(devices = devices) }
                devices.any { it.mac == device.mac && it.blocked } == blocked
            }
        },
    )

    fun reserve(device: Device) = change(
        R.string.router_reserve_done,
        write = { it.reserve(device.mac, device.ip!!, device.name.orEmpty()) },
        check = false,
    )

    fun reboot() = change(R.string.router_reboot_done, write = { it.reboot() }, check = false)

    fun rename(device: Device, name: String) {
        viewModelScope.launch { store.setName(device.mac, name.trim()) }
    }

    fun saved(): Pass? = typed ?: pass

    fun forget() {
        pass = null
        typed = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { router?.logout() }
            if (router is General) router = null
            drop()
        }
        _state.update { it.copy(phase = if (router == null || it.readOnly) Phase.Unknown else Phase.NeedsLogin, readOnly = false, remembered = false, refused = null, wifi = emptyList(), devices = emptyList(), line = null) }
    }

    fun noteShown() = _state.update { it.copy(note = null) }

    /** لخطوات الفحص والتحسين: حالة الخط والشبكة إن كنا داخل الراوتر، بلا أي انتظار إن لم نكن. */
    suspend fun lineNow(): Line? = if (_state.value.phase == Phase.Ready && Skill.Line in _state.value.skills) lock.withLock { read { it.line() } } else null

    suspend fun names(): Map<String, String> = store.names.first()

    /** ما يميّز هذا الراوتر في سجل المراقبة. */
    val key get() = id

    /**
     * إصلاح ما وجده الفحص بضغطة واحدة: الواي فاي، ثم الإعدادات، ثم وضع الخط، ثم كلمتا السر آخرًا لأن كلمة الواي فاي تخرج كل الأجهزة، ومنها هذا الهاتف.
     * كل خطوة تُقرأ من الراوتر بعدها، والقياس قبلها وبعدها يقول هل نفعت.
     */
    fun fix(findings: List<Finding>, changes: List<Change>, password: String?, gate: String?) {
        if (_state.value.busy || _state.value.fixing) return
        _state.update { it.copy(fixing = true, before = null, after = null) }
        viewModelScope.launch {
            try {
                val mode = findings.firstOrNull { it.kind == Kind.Stable || it.kind == Kind.Faster }?.takeIf { fixable(it, _state.value.skills) }
                val tunes = findings.any { it.kind in TUNED && fixable(it, _state.value.skills, _state.value.parts) }
                val felt = tunes || changes.isNotEmpty() || mode != null
                if (felt) {
                    remember(findings, changes)
                    val before = measure()
                    _state.update { it.copy(before = before) }
                }
                val wifiOk = tuneAll(findings)
                if (changes.isNotEmpty()) put(changes)
                if (mode != null) {
                    tryModulation(if (mode.kind == Kind.Stable) Modulation.GDmt else Modulation.Adsl2Plus)
                    settled()
                }
                if (felt) {
                    online(90)
                    val after = measure()
                    _state.update { it.copy(after = after) }
                }
                if (gate != null) {
                    changeGate(gate)
                    settled()
                }
                if (password == null || !wifiOk) return@launch
                val here = where()
                findings.filter { it.kind == Kind.EasyKey || it.kind == Kind.Open }.mapNotNull { it.wifi }.distinctBy { it.id }.sortedBy { it.ssid == here }.forEach {
                    setWifi(it, null, password)
                    settled()
                }
            } finally {
                _state.update { it.copy(fixing = false) }
            }
        }
    }

    /** إعداد واحد من القائمة، بقيمة يختارها المستخدم. */
    fun set(change: Change) {
        if (_state.value.busy || _state.value.fixing) return
        _state.update { it.copy(fixing = true) }
        viewModelScope.launch {
            try {
                remember(emptyList(), listOf(change))
                put(listOf(change))
            } finally {
                _state.update { it.copy(fixing = false) }
            }
        }
    }

    /** نحفظ القيم الأولى قبل أي تغيير. ما حُفظ من قبل أقدم، فيبقى. */
    private suspend fun remember(findings: List<Finding>, changes: List<Change>) {
        val now = _state.value
        val settings = changes.mapNotNull { change -> now.settings.firstOrNull { it.knob == change.knob && it.wifi == change.wifi }?.let { Change(it.knob, it.value, it.wifi) } }
        val wifi = findings.filter { it.kind == Kind.Crowded || it.kind == Kind.Wide }.mapNotNull { it.wifi?.id }.distinct()
            .mapNotNull { wanted -> now.wifi.firstOrNull { it.id == wanted } }.map { Undo.Wifi(it.id, it.channel, it.width) }
        store.setUndo(store.undo.first().let { if (it.router == id) it else Undo(id) }.plus(settings, wifi))
        _state.update { it.copy(canUndo = true) }
    }

    /** يعيد كل ما غيّرناه إلى قيمته الأولى. */
    fun undo() {
        if (_state.value.busy || _state.value.fixing) return
        _state.update { it.copy(fixing = true, before = null, after = null) }
        viewModelScope.launch {
            try {
                val old = store.undo.first().takeIf { it.router == id } ?: return@launch
                var ok = true
                for (one in old.wifi) {
                    val wifi = _state.value.wifi.firstOrNull { it.id == one.id } ?: continue
                    val tune = Tune(channel = one.channel?.takeIf { it != wifi.channel && Part.Channel in _state.value.parts }, width = one.width?.takeIf { it != wifi.width && Part.Width in _state.value.parts })
                    if (tune != Tune()) ok = step(R.string.undo_done, { it.tune(wifi.id, tune) }) { seen()?.firstOrNull { it.id == wifi.id }?.let { Inspect.took(it, tune) } } && ok
                }
                ok = put(old.settings) && ok
                if (ok) store.setUndo(Undo())
                _state.update { it.copy(canUndo = !ok, note = if (ok) R.string.undo_done else it.note) }
            } finally {
                _state.update { it.copy(fixing = false) }
            }
        }
    }

    private suspend fun step(done: Int, write: (Router) -> Unit, confirmed: suspend () -> Boolean?): Boolean {
        change(done, write, waits = listOf(1_500L, 4_000L, 10_000L, 15_000L), confirmed = confirmed)
        settled()
        return _state.value.note != R.string.router_refused && _state.value.note != R.string.router_not_kept
    }

    /** مجموعات: الواي فاي معًا كي ينقطع مرة، ثم الإنترنت، ثم الباقي. إن رُفضت مجموعة جرّبنا إعداداتها واحدًا واحدًا. */
    private suspend fun put(changes: List<Change>): Boolean {
        val news = changes.filter { change -> _state.value.settings.none { it.knob == change.knob && it.wifi == change.wifi && it.value == change.value } }
        val groups = news.groupBy { if (it.wifi != null) 0 else if (it.knob in Advice.RISKY) 1 else 2 }.toSortedMap().values
        var ok = true
        for (group in groups) {
            if (putGroup(group)) continue
            if (group.size == 1) ok = false else for (one in group) if (!putGroup(listOf(one))) ok = false
        }
        return ok
    }

    private suspend fun putGroup(group: List<Change>): Boolean {
        val old = group.mapNotNull { change -> _state.value.settings.firstOrNull { it.knob == change.knob && it.wifi == change.wifi }?.let { Change(it.knob, it.value, it.wifi) } }
        val risky = group.any { it.knob in Advice.RISKY } && online(1)
        val ok = step(R.string.set_done, { it.set(group) }) { took(group) }
        // إعداد إنترنت خاطئ يقطع البيت كله: ننتظر عودة النت، وإلا نعيد القيمة السابقة وحدنا.
        if (ok && risky && !online(90)) {
            val back = step(R.string.set_back, { it.set(old) }) { took(old) }
            _state.update { it.copy(note = if (back) R.string.set_back else R.string.set_stuck) }
            return false
        }
        return ok
    }

    private suspend fun took(changes: List<Change>): Boolean? = read { it.settings() }?.let { now ->
        _state.update { it.copy(settings = now) }
        changes.all { change -> now.none { it.knob == change.knob && it.wifi == change.wifi && it.value != change.value } }
    }

    /** هل يصل الإنترنت عبر واي فاي البيت خلال هذه الثواني؟ */
    private suspend fun online(seconds: Int): Boolean = withContext(Dispatchers.IO) {
        val end = System.currentTimeMillis() + seconds * 1_000L
        do {
            val network = way()?.network
            if (network != null && listOf("1.1.1.1", "8.8.8.8").any { host ->
                    runCatching { network.socketFactory.createSocket().use { it.connect(java.net.InetSocketAddress(host, 443), 3_000) } }.isSuccess
                }
            ) return@withContext true
            delay(2_000)
        } while (System.currentTimeMillis() < end)
        false
    }

    private suspend fun measure(): Measure? {
        val probe = com.khaled.mawja.Probe(getApplication())
        if (!probe.onWifi) return null
        val result = probe.check(com.khaled.mawja.Quality.None)
        if (!result.wifi || result.internetMs == null) return null
        return Measure(com.khaled.mawja.SpeedTest(8_000_000, duration = 6_000).glance(), result.internetMs, result.lossPercent)
    }

    /** كلمة سر لوحة الراوتر نفسها. بعد نجاحها ندخل بها ونحفظها، فلا يكتبها المستخدم. */
    fun setGate(password: String) {
        if (_state.value.busy || _state.value.fixing) return
        changeGate(password)
    }

    private fun changeGate(password: String) {
        val old = pass ?: return
        val next = old.copy(password = password)
        change(
            R.string.gate_done, waits = listOf(1_500L, 5_000L),
            write = {
                vault.save("$id$NEXT", next)
                it.setLogin(old.user, old.password, password)
            },
            confirmed = {
                // راوتر يقبل جلسة واحدة يقول «مشغول» لو بقيت القديمة.
                when (withContext(Dispatchers.IO) { runCatching { router!!.logout() }; runCatching { router!!.login(next.user, next.password) }.getOrDefault(Login.Failed) }) {
                    Login.Ok -> {
                        pass = next
                        withContext(Dispatchers.IO) { runCatching { keep(next, where()); vault.forget("$id$NEXT") } }
                        _state.update { it.copy(factoryLogin = Inspect.factory(password)) }
                        true
                    }
                    is Login.Wrong -> {
                        withContext(Dispatchers.IO) { vault.forget("$id$NEXT"); runCatching { router!!.login(old.user, old.password) } }
                        false
                    }
                    else -> null
                }
            },
        )
    }

    /** للحصص: يمنع أو يسمح لعدة أجهزة في الخلفية، ويعيد الممنوع منها كما يقوله الراوتر بعدها. null: لم نستطع القراءة. */
    suspend fun block(wanted: Map<Device, Boolean>): Set<String>? = lock.withLock {
        for ((device, blocked) in wanted) read { it.setBlocked(device, blocked) }
        val now = read { it.devices() } ?: return@withLock null
        _state.update { it.copy(devices = now) }
        now.filter { it.blocked }.map { it.mac }.toSet()
    }

    fun setSpeed(device: Device, down: Int?) = change(
        R.string.speed_cap_done,
        write = {
            // السقف يتبع العنوان، فنثبّته للجهاز أولًا كي لا ينتقل السقف إلى غيره.
            if (down != null && it.family == Family.TpLink) runCatching { it.reserve(device.mac, device.ip!!, device.name.orEmpty()) }
            it.setSpeed(device, down, null)
        },
        confirmed = { read { it.devices() }?.let { devices -> _state.update { it.copy(devices = devices) }; devices.firstOrNull { it.mac == device.mac }?.let { it.cap == down } } },
    )


    /** إعدادات الواي فاي وحدها. true: ثبتت كلها، أو لا شيء منها ليُغيَّر. */
    suspend fun tuneAll(findings: List<Finding>): Boolean {
        val state = _state.value
        val parts = if (Skill.Tune in state.skills) state.parts else emptySet()
        for ((wifi, tune) in Inspect.tunes(findings, parts)) {
            change(
                R.string.tune_done,
                write = { it.tune(wifi.id, tune) },
                confirmed = { seen()?.firstOrNull { it.id == wifi.id }?.let { Inspect.took(it, tune) } },
            )
            if (!settled() || _state.value.note == R.string.router_refused || _state.value.note == R.string.router_not_kept) return false
        }
        // راوتر يغيّر القناة وحدها.
        if (Part.Channel !in parts && Skill.Channel in state.skills) findings.firstOrNull { it.kind == Kind.Crowded && it.wifi?.id?.isNotEmpty() == true }?.let {
            setChannel(it.wifi!!, it.value!!.toInt())
            if (!settled()) return false
        }
        return true
    }

    /** بعض الشركات لا تقبل كل وضع، فلا يعود الخط. ننتظره دقيقتين ونصفًا، وإلا نعيد الوضع السابق وحدنا. */
    private fun tryModulation(mode: Modulation) {
        var before = Modulation.Auto
        change(
            R.string.mode_done, waits = List(15) { 10_000L }, failed = R.string.mode_back,
            write = {
                before = runCatching { it.modulation() }.getOrDefault(Modulation.Auto)
                it.setModulation(mode)
            },
            confirmed = {
                val line = read { it.line() }
                if (line != null) _state.update { it.copy(line = line) }
                line?.up == true && line.modulation == mode
            },
            undo = { it.setModulation(before) },
        )
    }

    private suspend fun settled(): Boolean = withTimeoutOrNull(240_000) { _state.first { !it.busy } } != null

    /** يجرّب خوادم الحجب من هذا الخط قبل كتابتها: خادم لا يصل يقطع المواقع عن البيت كله. */
    fun setFamily(on: Boolean) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val servers = if (!on) emptyList() else withContext(Dispatchers.IO) { FamilyNames.pick(way()?.network) }
            _state.update { it.copy(busy = false) }
            if (servers == null) return@launch _state.update { it.copy(note = R.string.family_unreachable) }
            change(
                if (on) R.string.family_done else R.string.family_off,
                write = { it.setNames(servers) },
                confirmed = { readFamily()?.let { it == on } },
            )
        }
    }

    private suspend fun readFamily(): Boolean? =
        read { it.names() }?.let(FamilyNames::covers)?.also { now -> _state.update { it.copy(family = now) } }

    fun setWatch(on: Boolean) {
        viewModelScope.launch {
            store.setRouterWatch(on)
            WatchJob.sync(getApplication())
        }
    }

    override fun onCleared() = close()

    /** لنموذج صنعته الخلفية: لا أحد غيرها ينهيه. */
    fun end() {
        close()
        viewModelScope.cancel()
    }

    /** يترك جلسة المدير لغيره: أغلب الراوترات تقبل مديرًا واحدًا. */
    fun close() {
        runCatching { connectivity.unregisterNetworkCallback(vpnGone) }
        val now = router ?: return
        router = null
        kotlin.concurrent.thread { if (lock.tryLock()) runCatching { now.logout() } }
    }

    private companion object {
        /** مفتاح كلمة سر جديدة لم نتأكد بعد أن الراوتر قبلها. */
        const val NEXT = "#next"
        val TUNED = setOf(Kind.Crowded, Kind.Wide, Kind.WeakCipher, Kind.Legacy, Kind.Hidden, Kind.Wps)
    }
}
