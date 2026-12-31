package com.khaled.mawja

import android.os.Build
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** انقطاع واحد. end: لحظة عودته إن شهدناها، وإلا فآخر لحظة رأيناه فيها مقطوعًا. */
data class Outage(val start: Long, val end: Long, val wifi: Boolean, val open: Boolean = false) {
    val length get() = end - start
    fun write() = "$start;$end;$wifi;$open"

    companion object {
        fun read(line: String): Outage? = line.split(';').takeIf { it.size == 4 }?.let {
            Outage(it[0].toLongOrNull() ?: return null, it[1].toLongOrNull() ?: return null, it[2] == "true", it[3] == "true")
        }
    }
}

/** حال كل طريق: true مقطوع، وfalse يعمل، وnull لسنا متصلين به فلا نعرف. */
data class Roads(val wifi: Boolean? = null, val mobile: Boolean? = null) {
    val down get() = wifi == true || mobile == true
}

/** نصوص التقرير، تأتي من ملف النصوص. */
class OutageWords(
    val title: String, val wifi: String, val mobile: String, val line: String, val open: String, val total: String,
    val hours: String, val minutes: String, val less: String,
)

/** منطق السجل وحده، بلا أندرويد، ليُختبر. الأحدث أولًا. */
object OutageRules {
    fun observe(log: List<Outage>, roads: Roads, since: Long, now: Long): List<Outage> =
        step(step(log, true, roads.wifi, since, now), false, roads.mobile, since, now)

    private fun step(log: List<Outage>, wifi: Boolean, down: Boolean?, since: Long, now: Long): List<Outage> {
        val last = log.firstOrNull { it.wifi == wifi }
        fun swap(next: Outage) = log.map { if (it === last) next else it }
        if (down != true) {
            if (last == null || !last.open) return log
            // عاد بعد غياب طويل عن المراقبة: لا نعرف متى، فلا نحسب على الشركة إلا ما رأيناه.
            val witnessed = down == false && now - last.end <= NEAR
            return swap(last.copy(end = if (witnessed) maxOf(last.end, now) else last.end, open = false))
        }
        // عودة لحظات ثم انقطاع هما انقطاع واحد.
        if (last != null && since - last.end <= (if (last.open) BLIND else MERGE)) {
            return swap(last.copy(end = maxOf(last.end, now), open = true))
        }
        val closed = if (last != null && last.open) swap(last.copy(open = false)) else log
        return (listOf(Outage(since, now, wifi, open = true)) + closed).take(KEEP)
    }

    /** ساعات ودقائق. */
    fun split(length: Long): Pair<Long, Long> = (length / 60_000).let { it / 60 to it % 60 }

    /** الواي فاي وبيانات الهاتف من شركتين غالبًا، فلكل منهما قسم ومجموع. */
    fun report(log: List<Outage>, words: OutageWords, zone: ZoneId): String = buildString {
        val clock = DateTimeFormatter.ofPattern("yyyy/M/d HH:mm", Locale.ROOT).withZone(zone)
        fun time(at: Long) = clock.format(Instant.ofEpochMilli(at))
        fun line(it: Outage) =
            if (it.open) fill(words.open, time(it.start), lasted(it.length, words)) else fill(words.line, time(it.start), time(it.end), lasted(it.length, words))
        append(words.title)
        for (wifi in listOf(true, false)) {
            val part = log.filter { it.wifi == wifi }.sortedBy { it.start }
            if (part.isEmpty()) continue
            append("\n\n").append(if (wifi) words.wifi else words.mobile)
            part.forEach { append("\n").append(line(it)) }
            append("\n").append(fill(words.total, "${part.size}", lasted(part.sumOf { it.length }, words)))
        }
    }

    private fun lasted(length: Long, words: OutageWords): String {
        val (hours, minutes) = split(length)
        return when {
            hours > 0 -> fill(words.hours, "$hours", "$minutes")
            minutes > 0 -> fill(words.minutes, "$minutes")
            else -> words.less
        }
    }

    private fun fill(text: String, vararg values: String) = String.format(Locale.ROOT, text, *values)

    const val KEEP = 100
    private const val MERGE = 2 * 60_000L
    private const val NEAR = 3 * 60_000L

    /** ثلاث جولات فائتة. بعدها لا ندّعي أنه الانقطاع نفسه. */
    private const val BLIND = 45 * 60_000L
}

/**
 * بلا خدمة دائمة ولا إشعار ثابت: نداء من أندرويد ما دامت العملية حية، وفحص كل ربع ساعة حين تموت.
 * الثمن: انقطاع أقصر من ربع ساعة قد يفوتنا، والمدة المسجلة أقصر من الحقيقة غالبًا.
 * نراقب كل الشبكات لا الشبكة المستعملة وحدها: أندرويد ينتقل إلى بيانات الهاتف فيختفي انقطاع البيت.
 */
@SuppressLint("StaticFieldLeak") // سياق التطبيق كله، لا سياق شاشة.
object Outages {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private lateinit var app: Context
    private val store by lazy { AppStore(app) }
    private val connectivity by lazy { app.getSystemService(ConnectivityManager::class.java) }

    fun start(context: Context) {
        app = context.applicationContext
        scope.launch { store.logging.distinctUntilChanged().collectLatest { on -> if (on) watch() } }
    }

    suspend fun log(on: Boolean) {
        store.setLogging(on)
        val now = System.currentTimeMillis()
        // لا نترك انقطاعًا مفتوحًا لا يراقبه أحد.
        if (!on) lock.withLock { store.editOutages { OutageRules.observe(it, Roads(), now, now) } }
        WatchJob.sync(app)
    }

    private suspend fun watch() {
        val valid = MutableStateFlow(emptyMap<Network, Boolean>())
        val callback = object : ConnectivityManager.NetworkCallback() {
            /** قبل أندرويد 8 لا يصل عند التسجيل غير هذا النداء. */
            override fun onAvailable(network: Network) {
                if (Build.VERSION.SDK_INT < 26) connectivity.capabilities(network)?.let { onCapabilitiesChanged(network, it) }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                valid.update { it + (network to networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) }
            }

            override fun onLost(network: Network) {
                valid.update { it - network }
            }
        }
        val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
        if (runCatching { connectivity.registerNetworkCallback(request, callback) }.isFailure) return
        try {
            // ما دام مقطوعًا نسأل كل دقيقة لنعرف لحظة العودة، ثم ننتظر التغيير التالي.
            valid.collectLatest { while (sample()) delay(ROUND) }
        } finally {
            runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
    }

    /** ينظر ويسجّل. true: يوجد انقطاع الآن. */
    suspend fun sample(): Boolean = lock.withLock {
        if (!store.logging.first()) return@withLock false
        withContext(Dispatchers.IO) {
            val since = System.currentTimeMillis()
            var roads = look(sure = false)
            // كل اتصال جديد يبدو مقطوعًا ثوانيَ، فلا نسجّل قبل نظرة ثانية.
            if (roads.down) {
                delay(CONFIRM)
                roads = look(sure = true)
            }
            store.editOutages { OutageRules.observe(it, roads, since, System.currentTimeMillis()) }
            roads.down
        }
    }

    /** في النظرة الثانية يلزم أن يتفق أندرويد معنا: قد يُمنع التطبيق وحده من الشبكة في وضع التوفير. */
    private fun look(sure: Boolean): Roads {
        var roads = Roads()
        @Suppress("DEPRECATION") val networks = connectivity.allNetworks
        for (network in networks) {
            val caps = connectivity.capabilities(network) ?: continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            // شبكة تطلب تسجيل دخول ليست انقطاعًا.
            if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) continue
            val works = reachable(network) || (sure && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
            // أندرويد لا يعيد فحص شبكة سبق أن نجحت إلا إن أخبرناه.
            if (!works && !sure) runCatching { connectivity.reportNetworkConnectivity(network, false) }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                roads = roads.copy(wifi = !works && roads.wifi != false)
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                roads = roads.copy(mobile = !works && roads.mobile != false)
            }
        }
        return roads
    }

    private fun reachable(network: Network) = HOSTS.any { host ->
        runCatching { network.socketFactory.createSocket().use { it.connect(InetSocketAddress(host, 443), 4_000) } }.isSuccess
    }

    private val HOSTS = listOf("1.1.1.1", "8.8.8.8")
    private const val CONFIRM = 30_000L
    private const val ROUND = 60_000L
}

/** التقرير بالعربية دائمًا، ولو كان الهاتف بالإنجليزية: يقرؤه موظف الشركة. */
fun Context.outageWords(): OutageWords {
    val arabic = createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag("ar")) })
    return OutageWords(
        title = arabic.getString(R.string.report_title), wifi = arabic.getString(R.string.report_wifi), mobile = arabic.getString(R.string.report_mobile),
        line = arabic.getString(R.string.report_line), open = arabic.getString(R.string.report_open), total = arabic.getString(R.string.report_total),
        hours = arabic.getString(R.string.time_hours), minutes = arabic.getString(R.string.time_minutes), less = arabic.getString(R.string.time_less),
    )
}
