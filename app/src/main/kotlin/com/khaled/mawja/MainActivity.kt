package com.khaled.mawja

import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Color
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.khaled.mawja.house.Linked
import com.khaled.mawja.house.PhonesActions
import com.khaled.mawja.house.PhonesScreen
import com.khaled.mawja.house.PhonesState
import com.khaled.mawja.share.Members
import com.khaled.mawja.share.Share
import com.khaled.mawja.share.ShareActions
import com.khaled.mawja.share.ShareService
import com.khaled.mawja.router.Inspect
import com.khaled.mawja.router.Outside
import com.khaled.mawja.router.Phase
import com.khaled.mawja.router.RouterActions
import com.khaled.mawja.router.RouterModel
import com.khaled.mawja.router.RouterPage
import com.khaled.mawja.router.RouterScreen
import com.khaled.mawja.router.RouterWatch
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import com.khaled.mawja.house.House
import com.khaled.mawja.house.HouseActions
import com.khaled.mawja.house.HouseScreen
import com.khaled.mawja.house.Housekeeper
import com.khaled.mawja.house.Houses
import com.khaled.mawja.house.save
import com.khaled.mawja.house.plan
import com.khaled.mawja.wifi.Fix
import com.khaled.mawja.wifi.WifiCheckActions
import com.khaled.mawja.wifi.WifiCheckModel
import com.khaled.mawja.wifi.WifiCheckPart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    private val model: AppViewModel by viewModels()
    private val router: RouterModel by viewModels()
    private val wifiCheck: WifiCheckModel by viewModels()
    private val speed: SpeedModel by viewModels()

    private var asked by mutableStateOf(false)

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Language.wrap(base))

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(Notes.OPEN_ROUTER, false)) asked = true
        if (intent.getBooleanExtra(Hold.FIX, false)) Hold.ask.value = true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (savedInstanceState == null && intent.getBooleanExtra(Notes.OPEN_ROUTER, false)) asked = true
        if (savedInstanceState == null && intent.getBooleanExtra(Hold.FIX, false)) Hold.ask.value = true
        enableEdgeToEdge()
        // حالة شاشة حفظتها نسخة أقدم قد تحمل أصنافًا لم تعد موجودة.
        val prefs = getSharedPreferences("run", MODE_PRIVATE)
        val same = prefs.getInt("version", 0) == BuildConfig.VERSION_CODE
        if (!same) prefs.edit().putInt("version", BuildConfig.VERSION_CODE).apply()
        super.onCreate(savedInstanceState.takeIf { same })
        setContent {
            // لا نرسم قبل قراءة الإعداد المحفوظ حتى لا يومض المظهر الخطأ.
            val state by model.state.collectAsStateWithLifecycle()
            val ready = state ?: return@setContent
            val dark = when (ready.theme) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                // قبل أندرويد 8 أزرار الشريط السفلي بيضاء دائمًا، فتحتاج خلفية داكنة.
                enableEdgeToEdge(bars, if (Build.VERSION.SDK_INT >= 26) bars else SystemBarStyle.dark(0x801B1B1B.toInt()))
            }
            AppTheme(dark) { App(ready, model, router, wifiCheck, speed, asked) { asked = false } }
        }
    }
}

enum class Tab(@StringRes val label: Int, @DrawableRes val icon: Int) {
    Network(R.string.tab_network, R.drawable.ic_cell_tower),
    Wifi(R.string.tab_wifi, R.drawable.ic_wifi),
    Router(R.string.router, R.drawable.ic_router),
    Usage(R.string.tab_usage, R.drawable.ic_bar_chart),
    Shield(R.string.tab_shield, R.drawable.ic_shield),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App(state: AppState, model: AppViewModel, router: RouterModel, wifiCheck: WifiCheckModel, speedModel: SpeedModel, asked: Boolean, onAsked: () -> Unit) {
    // الاسم لا الصنف: ما يحفظه أندرويد يعيش بعد التحديث، وأسماء الأصناف تتغير فيه.
    var place by rememberSaveable { mutableStateOf(Tab.Network.name) }
    var tab by remember { object : androidx.compose.runtime.MutableState<Tab> {
        override var value: Tab
            get() = Tab.entries.firstOrNull { it.name == place } ?: Tab.Network
            set(next) { place = next.name }
        override fun component1() = value
        override fun component2(): (Tab) -> Unit = { value = it }
    } }
    var tour by rememberSaveable { mutableStateOf(!state.toured) }
    var ownerPage by rememberSaveable { mutableStateOf<OwnerPage?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var setup by rememberSaveable { mutableStateOf(false) }
    /** صفحة الراوتر الأصلية مفتوحة فوق لوحته. */
    var page by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    var phones by rememberSaveable { mutableStateOf(false) }
    var walking by rememberSaveable { mutableStateOf(false) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    val rooms by model.rooms.collectAsStateWithLifecycle()
    val home = tab == Tab.Router
    val house by Houses.state.collectAsStateWithLifecycle()
    var picking by rememberSaveable { mutableStateOf(false) }
    val routerState by router.state.collectAsStateWithLifecycle()
    val shield by model.shieldState.collectAsStateWithLifecycle()
    val power by model.power.collectAsStateWithLifecycle()
    val net by model.net.collectAsStateWithLifecycle()
    val wifi by model.wifiState.collectAsStateWithLifecycle()
    val check by model.check.collectAsStateWithLifecycle()
    val wifiChecked by wifiCheck.state.collectAsStateWithLifecycle()
    val speed by speedModel.state.collectAsStateWithLifecycle()
    var speeding by rememberSaveable { mutableStateOf(false) }
    var update by remember { mutableStateOf<Update?>(null) }
    val audit = remember(routerState, wifi.points, net.link, speed.wifi, check.result) {
        Inspect.audit(routerState, Outside(wifi.points, net.link, speed.wifi, check.result?.second))
    }
    val usage by model.usageState.collectAsStateWithLifecycle()
    val pick by model.pickState.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    LaunchedEffect(Unit) { update = Updates.weekly(context) }
    val owner = LocalLifecycleOwner.current

    // إذن مرفوض نهائيًا لا يُظهر النظام نافذته، فنفتح صفحة التطبيق.
    fun afterAsk(granted: Boolean, permission: String) {
        val activity = context as? ComponentActivity ?: return
        if (!granted && !activity.shouldShowRequestPermissionRationale(permission)) {
            context.openAppPage()
        }
    }
    val askPhone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        afterAsk(it, Manifest.permission.READ_PHONE_STATE)
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // الموقع التقريبي وحده لا يكفي النظام لإظهار أسماء الشبكات.
        afterAsk(it[Manifest.permission.ACCESS_FINE_LOCATION] == true, Manifest.permission.ACCESS_FINE_LOCATION)
    }

    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) context.startPairing() else if (Build.VERSION.SDK_INT >= 33) afterAsk(false, Manifest.permission.POST_NOTIFICATIONS)
    }

    // رفضه لا يعطّل الحد، فلا نفتح الإعدادات بعده.
    val askAlerts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    routerState.note?.let { note ->
        val text = stringResource(note)
        LaunchedEffect(note) {
            snackbar.showSnackbar(text)
            router.noteShown()
        }
    }
    // بعد أن يستعيد أندرويد التطبيق على صفحة الراوتر لا أحد غيرنا يبدأ البحث.
    LaunchedEffect(home) { if (home) router.open() }
    // تنبيه المراقبة يفتح صفحة الراوتر نفسها.
    LaunchedEffect(asked) { if (asked) { tab = Tab.Router; settings = false; speeding = false; more = false; phones = false; walking = false; sharing = false; picking = false; onAsked() } }
    // المستخدم داخل الراوتر الآن: المراقبة في الخلفية تنتظر، والتنبيه يحتاج إذنًا لا يُطلب إلا هنا.
    LifecycleStartEffect(home) {
        RouterWatch.busy = home
        onStopOrDispose { RouterWatch.busy = false }
    }
    var askedAlerts by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(routerState.phase) {
        if (home && routerState.phase == Phase.Ready && routerState.watch && !askedAlerts && Build.VERSION.SDK_INT >= 33 && !context.has(Manifest.permission.POST_NOTIFICATIONS)) {
            askedAlerts = true
            askAlerts.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // نوع لا نعرفه، أو لم نفهم جوابه: الدخول من صفحته، ثم نعود وحدنا إلى اللوحة حين تُقرأ.
    var viaPage by remember { mutableStateOf(false) }
    LaunchedEffect(routerState.viaPage, home) {
        if (routerState.viaPage && home) page = true
        if (viaPage && !routerState.viaPage) page = false
        viaPage = routerState.viaPage
    }
    LaunchedEffect(routerState.phase) { if (routerState.phase == Phase.Ready && routerState.readOnly) page = false }
    // كلمة السر محفوظة: ندخل وحدنا قبل أن يصل المستخدم إلى الراوتر أو حصص البيت.
    LaunchedEffect(tab, net.onWifi) { if (net.onWifi && (tab == Tab.Network || tab == Tab.Usage)) router.ready() }
    // ما دامت الشاشة مفتوحة تتحرك العدّادات كل دقيقة.
    var ofHouse by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(tab, ofHouse, owner) {
        Houses.load(context)
        if (tab == Tab.Usage && ofHouse) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            router.ready().join()
            while (true) {
                Housekeeper.now(context, router).join()
                delay(60_000)
                router.again().join()
            }
        }
    }
    fun openRouter() {
        tab = Tab.Router
    }

    // البحث عن الشبكات يُخرج الهاتف من قناته لحظات فيفسد القياس، والفحص يبحث بنفسه.
    LaunchedEffect(tab, owner, wifiChecked.running) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.watch(wifiTab = tab == Tab.Wifi && !wifiChecked.running) }
    }
    LifecycleResumeEffect(tab, power) {
        if (tab == Tab.Usage) model.loadUsage()
        if (tab == Tab.Shield) model.loadShield()
        // ترك الشاشة يقفلها من جديد.
        onPauseOrDispose { model.lockShield() }
    }
    message?.let { current ->
        val text = stringResource(current.text)
        LaunchedEffect(current) {
            snackbar.showSnackbar(text)
            model.messageShown(current)
        }
    }

    // ما ضغطه المستخدم قبل التفعيل يُنفّذ بعده، فلا يعود ليبحث عنه.
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun controlled(action: () -> Unit) {
        if (power == PowerState.Ready) {
            action()
        } else {
            pending = action
            setup = true
        }
    }
    LaunchedEffect(power) {
        if (power == PowerState.Ready) {
            setup = false
            pending?.invoke()
            pending = null
        }
    }

    val scope = rememberCoroutineScope()
    val store = remember { AppStore(context) }
    val members = remember { Members(context) }
    var near by remember { mutableStateOf(PhonesState()) }
    fun keep(change: (House) -> House) {
        scope.launch {
            Houses.edit(context, change)
            WatchJob.sync(context)
            Housekeeper.now(context, router)
        }
        if (Build.VERSION.SDK_INT >= 33 && !context.has(Manifest.permission.POST_NOTIFICATIONS)) askAlerts.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    val houseActions = HouseActions(
        router = ::openRouter,
        save = { person -> keep { it.save(person) } },
        remove = { person -> keep { it.copy(people = it.people.filter { one -> one.id != person.id }) } },
        plan = { size, day, spent -> keep { it.plan(size, day, spent, LocalDate.now()) } },
        adopt = { keep { it.copy(router = "", at = 0) } },
        phones = { phones = true },
    )
    val checking = CheckActions(
        improve = { model.improve(router) },
        more = { more = true },
        router = { more = false; openRouter() },
        vpn = { context.openVpn() },
        speed = { speeding = true },
        refresh = { controlled(model::refresh) },
        networks = { context.openInternetPanel() },
        portal = { context.open(Intent(Intent.ACTION_VIEW, "http://connectivitycheck.gstatic.com/generate_204".toUri())) },
        dns = { context.open(Intent(Settings.ACTION_WIRELESS_SETTINGS)) },
        log = model::setOutageLog,
        share = { context.share(OutageRules.report(state.outages, context.outageWords(), ZoneId.systemDefault())) },
    )

    // إشعار «توقف التثبيت» يفتح التفعيل مباشرة.
    val fix by Hold.ask.collectAsStateWithLifecycle()
    LaunchedEffect(fix) {
        if (!fix) return@LaunchedEffect
        Hold.ask.value = false
        controlled {}
    }

    if (tour) {
        IntroScreen { check ->
            tour = false
            model.toured()
            if (check) {
                settings = false
                tab = Tab.Network
                model.improve(router)
            }
        }
    } else if (settings && ownerPage != null) {
        OwnerPages(ownerPage!!) { ownerPage = it }
    } else if (settings) {
        BackHandler { settings = false }
        SettingsScreen(state.theme, power, model::setTheme, onControl = { setup = true }, onStop = model::stopControl, onBack = { settings = false }, onOwner = { ownerPage = it },
            onUpdate = {
                scope.launch {
                    val text = Updates.read()
                    update = text?.let { Updates.parse(it, BuildConfig.VERSION_CODE) }
                    if (update != null) context.open(Intent(Intent.ACTION_VIEW, Updates.PAGE.toUri())) else model.say(if (text != null) R.string.update_none else if (Probe(context).online) R.string.update_failed else R.string.v_no_network)
                }
            },
            onSite = { context.open(Intent(Intent.ACTION_VIEW, "https://mawja.khaledidrees.com/".toUri())) },
            language = Language.current(context), onLanguage = { if (Language.set(context, it)) (context as? android.app.Activity)?.recreate() },
            snackbar = { SnackbarHost(snackbar) },
        )
    } else if (home && page && routerState.address != null) {
        RouterPage(
            routerState.address!!, remember { router.network() }, routerState.reading, router::saved, router::typedInPage, router::pageRefused, router::inside,
            onReport = { context.shareReport(router.report(BuildConfig.VERSION_NAME)) }, hints = routerState.hints, onLook = router::learn, onGuided = router::guided,
        ) {
            page = false
            router.pageClosed()
        }
    } else if (phones) {
        BackHandler { phones = false }
        LaunchedEffect(Unit) { Share.load(context) }
        LifecycleResumeEffect(Unit) {
            ShareService.sync(context)
            onPauseOrDispose {}
        }
        val share by Share.state.collectAsStateWithLifecycle()
        PageFrame(stringResource(R.string.house_phones), onBack = { phones = false }, snackbar = { SnackbarHost(snackbar) }) {
            PhonesScreen(
                house ?: House(), near, share,
                PhonesActions(
                    search = {
                        near = near.copy(searching = true)
                        scope.launch { near = near.copy(near = members.find(), searching = false) }
                    },
                    pair = { phone, code ->
                        near = near.copy(pairing = true)
                        scope.launch {
                            val member = members.pair(phone, code)
                            near = near.copy(pairing = false)
                            if (member == null) return@launch model.say(R.string.phones_wrong)
                            store.editMembers { all -> all.filter { it.id != member.id } + member }
                            keep { it.copy(linked = it.linked.filter { one -> one.id != member.id } + Linked(member.id), names = it.names + (member.id to member.name)) }
                        }
                    },
                    remove = { id ->
                        scope.launch { store.editMembers { all -> all.filter { it.id != id } } }
                        keep { it.unlink(id) }
                    },
                ),
                ShareActions(
                    share = { on -> if (!ShareService.turn(context, on)) askAlerts.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    allow = { context.openUsageAccess() }, notify = { context.openAppPage() }, code = { Share.open(); ShareService.sync(context) }, unlink = Share::unlink,
                ),
            )
        }
    } else if (walking) {
        BackHandler { walking = false }
        PageFrame(stringResource(R.string.rooms), onBack = { walking = false }, snackbar = { SnackbarHost(snackbar) }) { RoomsScreen(rooms, net.link != null, model::measureRoom, model::clearRooms) }
    } else if (sharing) {
        BackHandler { sharing = false }
        val network = routerState.wifi.firstOrNull { it.ssid == net.link?.ssid } ?: routerState.wifi.firstOrNull().takeIf { net.link?.ssid == null }
        PageFrame(stringResource(R.string.wifi_share), onBack = { sharing = false }) { ShareWifi(net.link?.ssid ?: network?.ssid, network?.password) }
    } else if (speeding) {
        BackHandler { speeding = false }
        PageFrame(stringResource(R.string.start_speed), onBack = { speeding = false }, snackbar = { SnackbarHost(snackbar) }) {
            SpeedScreen(
                speed, net,
                SpeedActions(
                    choose = speedModel::choose, stop = speedModel::stop, effort = speedModel::setEffort,
                    start = { line ->
                        // شريحة لا تُستعمل للإنترنت، أو بيانات مطفأة: يلزم التحكم المباشر.
                        val free = line == Target.Wifi || (net.dataOn && net.sims.any { it.usesData && line == Target.OfSim(it.subId) })
                        if (free) speedModel.start(line) else controlled { speedModel.start(line) }
                    },
                    compare = { sim -> controlled { speedModel.compare(sim) } },
                    pick = { sim, mode -> controlled { model.setMode(sim, mode) }; speeding = false },
                ),
            )
        }
    } else if (more) {
        BackHandler { more = false }
        PageFrame(stringResource(R.string.check_more), onBack = { more = false }, snackbar = { SnackbarHost(snackbar) }) {
            CheckMore(checking, state.logging, state.outages)
        }
    } else if (picking) {
        LaunchedEffect(Unit) { model.loadChoices() }
        BackHandler { picking = false }
        PageFrame(stringResource(R.string.only_title), onBack = { picking = false }, snackbar = { SnackbarHost(snackbar) }) {
            OnlyScreen(
                state.only, pick,
                app = { name, on -> if (state.only.on) controlled { model.pick(name, on) } else model.pick(name, on) },
                start = {
                    picking = false
                    controlled { model.setOnly(true) }
                },
            )
        }
    } else {
        BackHandler(enabled = tab != Tab.Network) { tab = Tab.Network }
        AppFrame(tab, { tab = it }, { settings = true }, { SnackbarHost(snackbar) }) {
            when (tab) {
                Tab.Network -> {
                    update?.let { new -> UpdateLine(new, { context.open(Intent(Intent.ACTION_VIEW, Updates.PAGE.toUri())) }) { update = null } }
                    NetworkScreen(
                    net,
                    NetworkActions(
                        // دون التحكم المباشر يبقى الزر نافعًا: لوحة النظام تفتح فوق التطبيق.
                        wifi = { if (power == PowerState.Ready) model.toggleWifi() else context.openWifiPanel() },
                        data = { if (power == PowerState.Ready) model.toggleData() else context.openInternetPanel() },
                        refresh = { controlled(model::refresh) },
                        mode = { sim, mode ->
                            controlled { model.setMode(sim, mode) }
                        },
                        speed = { sim -> speedModel.choose(Target.OfSim(sim.subId)); speeding = true },
                        dataSim = { sim -> controlled { model.setDataSim(sim) } },
                        allowPhone = { askPhone.launch(Manifest.permission.READ_PHONE_STATE) },
                    ),
                    ) { QuickCheck(check, net.onWifi, checking, audit, inside = routerState.phase == Phase.Ready) }
                }
                Tab.Wifi -> WifiScreen(
                    net, wifi, check = {
                        val reading = { router.state.value }
                        WifiCheckPart(
                            wifiChecked,
                            WifiCheckActions(
                                run = { wifiCheck.run(reading) }, stop = wifiCheck::stop, log = if (state.logging) null else ({ model.setOutageLog(true) }),
                                locate = {
                                    if (wifi.allowed) context.open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                                    else askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                },
                                fix = { fix ->
                                    if (fix != Fix.Rejoin && fix != Fix.Dns) wifiCheck.touched()
                                    when (fix) {
                                        Fix.Rejoin -> controlled { wifiCheck.fix(fix, reading) }
                                        Fix.Dns -> if (DebugSettings(context).writable) wifiCheck.fix(fix, reading) else controlled { wifiCheck.fix(fix, reading) }
                                        Fix.Pick -> context.openWifiPanel()
                                        Fix.Router -> openRouter()
                                        Fix.Rooms -> walking = true
                                        Fix.Vpn -> checking.vpn()
                                        Fix.Portal -> checking.portal()
                                        Fix.Wifi -> context.open(Intent(Settings.ACTION_WIFI_SETTINGS))
                                        Fix.Battery -> context.open(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
                                        Fix.Bluetooth -> context.open(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                                        Fix.Usage -> { ofHouse = false; tab = Tab.Usage }
                                    }
                                },
                            ),
                        )
                    },
                    actions = WifiActions(
                        turnOn = { if (power == PowerState.Ready) model.toggleWifi() else context.openWifiPanel() },
                        settings = { context.open(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                        pick = { context.openWifiPanel() },
                        allowLocation = {
                            askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        },
                        openLocation = { context.open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                        router = ::openRouter, rooms = { walking = true }, share = { sharing = true },
                    ),
                )
                Tab.Router -> {
                    routerState.rejoin?.let { (ssid, key) ->
                        MainButton(stringResource(R.string.rejoin, ssid), Modifier.padding(bottom = 20.dp)) { context.joinWifi(ssid, key) }
                    }
                    RouterScreen(
                        routerState,
                        RouterActions(
                            enter = router::enter, remembered = router::enterRemembered, retry = router::find, wifiPanel = { context.openWifiPanel() }, page = { page = true },
                            byPage = router::enterByPage, report = { context.shareReport(router.report(BuildConfig.VERSION_NAME)) },
                            wifi = router::setWifi, limit = router::setLimit, rename = router::rename, block = { device, blocked ->
                                // قرار بيده: لم يعد من منعنا، فلا نفتحه ولا نغلقه بدلًا منه.
                                scope.launch { Houses.edit(context) { it.copy(held = it.held - device.mac) } }
                                router.setBlocked(device, blocked)
                            },
                            vpn = { context.openVpn() }, channel = router::setChannel,
                            fix = router::fix, family = router::setFamily, watch = router::setWatch,
                            set = router::set, undo = router::undo, guide = { hints -> router.guide(hints); page = true }, gate = router::setGate, speed = router::setSpeed,
                            reserve = router::reserve, reboot = router::reboot, forget = { Housekeeper.release(context, router, router::forget) },
                        ),
                        audit, speed.wifi?.down.takeIf { net.onWifi },
                    )
                }
                Tab.Shield -> ShieldScreen(
                    shield, remember(shield) { SystemClock.elapsedRealtime() },
                    ShieldActions(
                        // الإطفاء لا يحتاج التحكم أبدًا، والتشغيل يكفيه الإذن الممنوح من قبل.
                        sites = { on -> if (!on || DebugSettings(context).writable) model.setSites(on) else controlled { model.setSites(true) } },
                        vpn = { on -> controlled { model.setVpn(on) } },
                        app = { name, on -> controlled { model.setApp(name, on) } },
                        pin = model::setPin, unlock = model::unlock, forgot = model::forgotPin,
                    ),
                )
                Tab.Usage -> {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                        listOf(R.string.this_phone, R.string.house).forEachIndexed { index, name ->
                            SegmentedButton(ofHouse == (index == 1), { ofHouse = index == 1 }, SegmentedButtonDefaults.itemShape(index, 2), Modifier.heightIn(min = 48.dp)) { Text(stringResource(name)) }
                        }
                    }
                    if (ofHouse) house?.let { now ->
                        HouseScreen(now, routerState, router.key, houseActions)
                    } else UsageScreen(
                        usage, state.blocked, ready = power == PowerState.Ready, mayBlock = Build.VERSION.SDK_INT >= 34,
                        UsageActions(
                            period = model::loadUsage,
                            allow = { context.openUsageAccess() },
                            appPage = { context.openAppPage() },
                            internet = { name, allowed -> controlled { model.setInternet(name, allowed) } },
                            limit = { bytes ->
                                model.setLimit(bytes)
                                if (bytes > 0 && Build.VERSION.SDK_INT >= 33 && !context.has(Manifest.permission.POST_NOTIFICATIONS)) {
                                    askAlerts.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            data = { controlled(model::allowData) },
                            only = { on -> controlled { model.setOnly(on) } },
                            pick = { picking = true },
                        ),
                        unblockLabel = remember { context.unblockLabel() },
                        plan = state.plan, dataOn = net.dataOn, only = state.only, busy = pick.busy,
                    )
                }
            }
        }
    }

    if (setup) {
        val cancel = {
            setup = false
            // ضغط خيارًا ثم تراجع: نطمئنه أن الهاتف كما هو.
            if (pending != null) model.say(R.string.msg_nothing_changed)
            pending = null
        }
        ModalBottomSheet(onDismissRequest = cancel, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            val debug = remember { DebugSettings(context) }
            SetupContent(
                power, Power.known,
                remember {
                    SetupLabels(
                        debug.label("build_number"), debug.label("enable_adb_wireless"), debug.label("adb_pair_method_code_title"),
                        samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true),
                    )
                },
                SetupActions(
                    developer = { context.open(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)) },
                    wifi = { context.openWifiPanel() },
                    code = { if (Build.VERSION.SDK_INT >= 33) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS) else context.startPairing() },
                    retry = Power::retry,
                    menu = {
                        setup = false
                        pending = null
                        if (!context.openHiddenMenu()) model.say(R.string.msg_no_menu)
                    },
                    cancel = cancel,
                ),
            )
        }
    }
}

/** صفحة داخل تبويب: عنوان وزر رجوع. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageFrame(title: String, onBack: () -> Unit, snackbar: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onBack) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) } },
            )
        },
        snackbarHost = snackbar,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 640.dp),
            content = content,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppFrame(
    tab: Tab,
    onTab: (Tab) -> Unit,
    onSettings: () -> Unit,
    snackbar: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (tab == Tab.Network) R.string.app_name else tab.label)) },
                actions = {
                    IconButton(onSettings) { Icon(painterResource(R.drawable.ic_settings), stringResource(R.string.settings)) }
                },
            )
        },
        snackbarHost = snackbar,
        bottomBar = {
            // أسماء التبويبات محدودة التكبير كي لا تنكسر الكلمة، والمحتوى يكبر بلا حد.
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == tab,
                        onClick = { onTab(item) },
                        icon = { Icon(painterResource(item.icon), null) },
                        label = { Text(stringResource(item.label)) },
                    )
                }
            }
            }
        },
    ) { padding ->
        key(tab) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)
                    .padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 640.dp),
                content = content,
            )
        }
    }
}

private fun Context.open(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

private fun Context.share(text: String) =
    open(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

/** النظام يعرض الشبكة ويحفظها بموافقة المستخدم. قبل أندرويد 11 يكتب كلمة السر بنفسه. */
private fun Context.joinWifi(ssid: String, key: String) {
    if (Build.VERSION.SDK_INT >= 30) {
        val network = WifiNetworkSuggestion.Builder().setSsid(ssid).setWpa2Passphrase(key).build()
        if (open(Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(network)))) return
    }
    openWifiPanel()
}

private fun Context.openWifiPanel() {
    if (Build.VERSION.SDK_INT < 29 || !open(Intent(Settings.Panel.ACTION_WIFI))) open(Intent(Settings.ACTION_WIFI_SETTINGS))
}

private fun Context.openInternetPanel() {
    if (Build.VERSION.SDK_INT < 29 || !open(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))) {
        open(Intent(Settings.ACTION_WIRELESS_SETTINGS))
    }
}

/** بعض الهواتف بلا صفحة VPN مستقلة. */
private fun Context.openVpn() {
    listOf(Settings.ACTION_VPN_SETTINGS, Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS).any { open(Intent(it)) }
}

private fun Context.openUsageAccess() {
    val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.fromParts("package", packageName, null))
    if (!open(direct)) open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
}

private fun Context.openAppPage() =
    open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

/** المتجر لا يُحظر. وفي غيره نعرض الاسم من إعدادات الهاتف نفسه. */
private fun Context.unblockLabel(): String? {
    if (Build.VERSION.SDK_INT < 33) return null
    val source = runCatching { packageManager.getInstallSourceInfo(packageName).packageSource }.getOrNull()
    if (source == PackageInstaller.PACKAGE_SOURCE_STORE) return null
    return DebugSettings(this).label("app_restricted_settings_lockscreen_title") ?: getString(R.string.label_unblock)
}

/** يفتح خيارات المطوّر على عنصر التصحيح اللاسلكي مباشرة، وفوقها إشعار ينتظر الرمز. */
private fun Context.startPairing() {
    if (Build.VERSION.SDK_INT < 30) return
    startForegroundService(PairingService.intent(this))
    // الضغط المطوّل على بلاطة «التصحيح اللاسلكي» يفتح صفحتها نفسها، فنسلك الطريق نفسه بدل البحث في قائمة طويلة.
    val page = Intent("android.service.quicksettings.action.QS_TILE_PREFERENCES")
        .setPackage(SETTINGS)
        .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(SETTINGS, "$SETTINGS.development.qstile.DevelopmentTiles\$WirelessDebugging"))
    if (runCatching { startActivity(page) }.isSuccess) return
    val key = "toggle_adb_wireless"
    open(
        Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            .putExtra(":settings:fragment_args_key", key)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", key) }),
    )
}

private const val SETTINGS = "com.android.settings"

/** القائمة التي تفتحها تطبيقات Force LTE. مكانها تغيّر في أندرويد 11، وبعض الشركات أزالتها. */
private fun Context.openHiddenMenu(): Boolean = listOf(
    ComponentName("com.android.phone", "com.android.phone.settings.RadioInfo"),
    ComponentName("com.android.settings", "com.android.settings.RadioInfo"),
    ComponentName("com.samsung.android.app.telephonyui", "com.samsung.android.app.telephonyui.hiddennetworksetting.MainActivity"),
).any { open(Intent(Intent.ACTION_MAIN).setComponent(it)) }

/** ملف نصي يختار المستخدم لمن يرسله. لا يخرج من الهاتف وحده. */
private fun Context.shareReport(text: String) {
    val file = java.io.File(cacheDir, "reports").apply { mkdirs() }.resolve("mawja-router.txt")
    file.writeText(text)
    val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(null, uri)
    open(Intent.createChooser(send, null))
}
