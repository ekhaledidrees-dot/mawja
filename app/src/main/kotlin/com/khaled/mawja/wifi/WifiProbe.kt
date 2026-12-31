package com.khaled.mawja.wifi

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.ScanResult
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.CancellationSignal
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import com.khaled.mawja.Air
import com.khaled.mawja.Guard
import com.khaled.mawja.Hops
import com.khaled.mawja.Power
import com.khaled.mawja.Probe
import com.khaled.mawja.Quality
import com.khaled.mawja.SpeedTest
import com.khaled.mawja.Vpn
import com.khaled.mawja.WifiReader
import com.khaled.mawja.capabilities
import com.khaled.mawja.router.Knob
import com.khaled.mawja.router.Mtu
import com.khaled.mawja.router.Phase
import com.khaled.mawja.router.RouterState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** استعلام أسماء خام، لنسأل خادمًا بعينه. */
object Dns {
    fun query(name: String, id: Int): ByteArray = ByteArrayOutputStream().apply {
        write(byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0))
        name.split('.').forEach { write(it.length); write(it.toByteArray(Charsets.US_ASCII)) }
        write(byteArrayOf(0, 0, 1, 0, 1))
    }.toByteArray()

    fun answers(reply: ByteArray, size: Int, id: Int) =
        size >= 12 && reply[0] == (id shr 8).toByte() && reply[1] == id.toByte() && reply[2].toInt() and 0x80 != 0

    /** العنصر 11 في إعلان الراوتر (BSS Load): عدد الأجهزة في بايتين، ثم انشغال القناة من 255. */
    fun airBusy(load: ByteBuffer): Int? = if (load.remaining() < 3) null else (load.get(load.position() + 2).toInt() and 0xFF) * 100 / 255
}

/**
 * يقيس على أربع مراحل، وما يشوّش بعضه بعضًا لا يجتمع في مرحلة: البحث عن الشبكات يُخرج الهاتف من قناته لحظات،
 * والتنزيل يملأ الخط. كل خطوة لها مهلة، وما فشل منها يبقى null.
 */
@Suppress("DEPRECATION") // البديل يتطلب مستمعًا، وهذه القراءة ما زالت تعمل لكل الإصدارات المدعومة.
@SuppressLint("MissingPermission")
class WifiProbe(private val context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val reader = WifiReader(context)

    /** router: ما قرأه تبويب الراوتر. drops: انقطاعات آخر يوم، أو null إن كان السجل مطفأ. */
    suspend fun run(router: RouterState?, drops: Int?, onProgress: (Int, Item) -> Unit): WifiFacts = withContext(Dispatchers.IO) {
        // القراءة المعلقة لا تنتبه للإلغاء، فمكانها نطاق نتركه خلفنا.
        val loose = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var facts = WifiFacts()
        val lock = Any()
        var done = 0
        fun note(change: (WifiFacts) -> WifiFacts) = synchronized(lock) { facts = change(facts) }
        suspend fun step(limit: Long, vararg items: Item, block: suspend () -> Unit) {
            onProgress(synchronized(lock) { done }, items.first())
            val job = loose.async { runCatching { block() } }
            try {
                withTimeoutOrNull(limit) { job.await() }
            } finally {
                job.cancel()
            }
            onProgress(synchronized(lock) { done += items.size; done }, items.first())
        }

        // توفير طاقة الواي فاي بين الحزم يرفع زمن الراوتر، فنوقفه لنقيس الهواء لا نوم الهاتف.
        val awake = runCatching {
            wifi.createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "mawja:check").apply { setReferenceCounted(false) }
        }.getOrNull()
        val samples = Collections.synchronizedList(ArrayList<Sample>())
        var gaps = 0
        val sampler = loose.launch {
            var lost = false
            while (isActive) {
                val now = sample()
                if (now != null) samples += now else if (!lost) gaps++
                lost = now == null
                delay(1_000)
            }
        }
        try {
            val network = network()
            val link = network?.let(connectivity::getLinkProperties)
            val gateway = link?.gateway()
            val vpn = Vpn.running(connectivity)
            val before = stats()

            withTimeoutOrNull(TOTAL) {
                coroutineScope {
                    launch { step(3_000, Item.Standard, Item.Internet, Item.Vpn, Item.Metered, Item.Dhcp, Item.Lease, Item.Hidden, Item.Saver, Item.Heat, Item.BtAudio, Item.PrivateDns) { note(still(network, link, vpn)) } }
                    launch { step(500, Item.Line, Item.Uptime, Item.Drops) { note { it.inside(router, drops) } } }
                    launch { step(7_000, Item.Crowd, Item.Overlap, Item.Band, Item.Sticky, Item.AirBusy, Item.Width, Item.Dfs, Item.Open, Item.Cipher, Item.Wps) { note(air()) } }
                    launch { step(4_000, Item.DoubleNat) { if (carries() && !vpn && gateway != null) secondRouter(gateway).let { two -> note { it.copy(doubleNat = two) } } } }
                    launch { step(4_000, Item.Six) { if (network != null && link != null) six(network, link).let { six -> note { it.copy(six = six) } } } }
                    launch { step(7_000, Item.Mtu) { (router?.mtu ?: if (carries() && !vpn) Mtu.measure() else null)?.let { mtu -> note { it.copy(mtu = mtu) } } } }
                }
                runCatching { awake?.acquire() } // بعد البحث: قد يمنعه.
                coroutineScope {
                    launch {
                        step(10_000, Item.RouterLoss, Item.RouterMs, Item.RouterJitter) {
                            if (gateway != null && !(vpn && Vpn.swallows(connectivity, gateway))) ping(gateway, COUNT)?.let { pings -> note { it.copy(router = pings) } }
                        }
                    }
                    launch { step(10_000, Item.NetLoss, Item.NetMs, Item.NetJitter) { if (carries()) net()?.let(::note) } }
                    launch { step(7_000, Item.Background) { idle()?.let { kbps -> note { it.copy(idleKbps = kbps) } } } }
                }
                step(7_000, Item.DnsLost, Item.DnsMs) { if (carries()) note(names(link)) }
                step(10_000, Item.Speed, Item.NetLoaded, Item.RouterLoaded) { if (carries()) load(gateway, vpn, ::note) }
                step(3_000, Item.Signal, Item.Swing, Item.Tx, Item.Rx, Item.Hops, Item.Retries, Item.Saved) {
                    val after = stats()
                    note { it.copy(retries = Radio.retries(before, after), saved = after?.saved) }
                }
            }
        } finally {
            sampler.cancel()
            runCatching { if (awake?.isHeld == true) awake.release() }
        }
        synchronized(lock) {
            facts.copy(
                samples = synchronized(samples) { samples.toList() }, gaps = gaps,
                located = reader.allowed && reader.locationOn, controlled = Power.state.value == com.khaled.mawja.PowerState.Ready,
            )
        }
    }

    /** بعد إعادة الاتصال: حتى يتحقق أندرويد من الشبكة تبقى بيانات الهاتف هي الطريق، فلا نقيسها بدلًا منها. */
    suspend fun settle() {
        withTimeoutOrNull(25_000) { while (!carries()) delay(1_000) }
    }

    // ---- قراءة بلا إرسال

    private fun network(): Network? = connectivity.allNetworks.firstOrNull {
        val caps = connectivity.capabilities(it)
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    /** الإنترنت يمر عبر الواي فاي الآن. وإلا فالقياس لبيانات الهاتف، ومن باقتها. */
    private fun carries() = connectivity.capabilities(connectivity.activeNetwork)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } == true

    private fun LinkProperties.gateway() = routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address && !it.gateway!!.isAnyLocalAddress }?.gateway?.hostAddress

    private fun info(): WifiInfo? = runCatching { wifi.connectionInfo }.getOrNull()?.takeIf { it.rssi in -126..-1 }

    private fun WifiInfo.where() = bssid?.takeUnless { it == "02:00:00:00:00:00" || it == "00:00:00:00:00:00" }

    private fun sample(): Sample? = info()?.let {
        Sample(it.rssi, it.frequency, it.linkSpeed.takeIf { speed -> speed > 0 }, if (Build.VERSION.SDK_INT >= 29) it.rxLinkSpeedMbps.takeIf { speed -> speed > 0 } else null, it.where())
    }

    private suspend fun stats(): Radio? = withTimeoutOrNull(4_000) { Radio.parse(Power.use { it.wifiStats() }) }

    private fun WifiFacts.inside(router: RouterState?, drops: Int?): WifiFacts {
        val ready = router?.takeIf { it.phase == Phase.Ready }
        return copy(line = ready?.line, uptime = ready?.settings?.firstOrNull { it.knob == Knob.Uptime }?.value?.toLongOrNull(), drops = drops)
    }

    private fun still(network: Network?, link: LinkProperties?, vpn: Boolean): (WifiFacts) -> WifiFacts {
        val info = info()
        val caps = connectivity.capabilities(network)
        val dhcp = runCatching { wifi.dhcpInfo }.getOrNull()
        val resolver = context.contentResolver
        fun <T> read(block: () -> T?): T? = runCatching(block).getOrNull()
        val secret = if (link != null && Build.VERSION.SDK_INT >= 28) read { if (Settings.Global.getString(resolver, "private_dns_mode") == "hostname") Settings.Global.getString(resolver, "private_dns_specifier") else link.privateDnsServerName.orEmpty() } else null
        return { old ->
            old.copy(
                standard = if (Build.VERSION.SDK_INT >= 30) info?.wifiStandard else null,
                maxTx = if (Build.VERSION.SDK_INT >= 30) info?.maxSupportedTxLinkSpeedMbps else null,
                maxRx = if (Build.VERSION.SDK_INT >= 30) info?.maxSupportedRxLinkSpeedMbps else null,
                hidden = info?.hiddenSSID,
                ssid = info?.ssid?.trim('"')?.takeUnless { it.isBlank() || it == "<unknown ssid>" },
                // نوع الحماية يُعرف هنا بلا إذن موقع.
                open = old.open ?: if (Build.VERSION.SDK_INT >= 31) info?.currentSecurityType?.takeIf { it != WifiInfo.SECURITY_TYPE_UNKNOWN }?.let { it == WifiInfo.SECURITY_TYPE_OPEN } else null,
                phone5 = read { wifi.is5GHzBandSupported },
                validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                portal = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL),
                metered = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)?.not(),
                vpn = vpn,
                gateway = link?.gateway(),
                dhcp = dhcp?.serverAddress?.takeIf { it != 0 }?.let(::address),
                lease = dhcp?.leaseDuration?.takeIf { it != 0 },
                privateDns = secret, shielded = read { Guard(context).active() } != null,
                saver = read { power.isPowerSaveMode },
                heat = if (Build.VERSION.SDK_INT >= 29) read { power.currentThermalStatus } else null,
                btAudio = read {
                    context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                        .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) }
                },
            )
        }
    }

    private fun address(number: Int) = listOf(0, 8, 16, 24).joinToString(".") { "${number shr it and 0xFF}" }

    /** ينتظر نتيجة بحث جديدة. وإن حدّ أندرويد البحث (أربعة كل دقيقتين) فآخر نتيجة لديه. */
    private suspend fun air(): (WifiFacts) -> WifiFacts {
        if (!reader.allowed || !reader.locationOn) return { it }
        fun newest() = runCatching { wifi.scanResults.maxOfOrNull { it.timestamp } }.getOrNull() ?: 0
        val before = newest()
        val now = SystemClock.elapsedRealtime()
        reader.nearby(now)
        withTimeoutOrNull(5_000) { while (newest() == before) delay(250) }
        val points = reader.nearby(now)
        // قائمة فارغة ونحن متصلون: لم يصل البحث، لا أن الهواء خالٍ.
        if (points.isEmpty()) return { it }
        val here = info()?.where()
        val mine = runCatching { wifi.scanResults }.getOrNull().orEmpty().firstOrNull { it.BSSID == here }
        val point = points.firstOrNull { it.bssid == here }
        val load = if (mine != null && Build.VERSION.SDK_INT >= 30) mine.informationElements.firstOrNull { it.id == 11 }?.bytes?.let(Dns::airBusy) else null
        return { old ->
            old.copy(
                points = points, airBusy = load, open = point?.secured?.not() ?: old.open,
                cipher = mine?.capabilities?.let(Air::cipher), wps = point?.wps,
                width = when (mine?.channelWidth) {
                    ScanResult.CHANNEL_WIDTH_20MHZ -> 20
                    ScanResult.CHANNEL_WIDTH_40MHZ -> 40
                    ScanResult.CHANNEL_WIDTH_80MHZ -> 80
                    ScanResult.CHANNEL_WIDTH_160MHZ, ScanResult.CHANNEL_WIDTH_80MHZ_PLUS_MHZ -> 160
                    ScanResult.CHANNEL_WIDTH_320MHZ -> 320
                    else -> null
                },
            )
        }
    }

    // ---- قياس بحزم صغيرة

    /** ينتهي وحده بمهلة -w، ولا يُترك خلفنا إن أُلغي الفحص. */
    private suspend fun shoot(vararg command: String): String? = coroutineScope {
        val process = runCatching { ProcessBuilder("ping", *command).redirectErrorStream(true).start() }.getOrNull() ?: return@coroutineScope null
        val guard = launch { try { awaitCancellation() } finally { process.destroy() } }
        try {
            runCatching { process.inputStream.bufferedReader().readText() }.getOrNull()
        } finally {
            guard.cancel()
        }
    }

    private suspend fun ping(host: String, count: Int): Pings? = Pings.parse(pingText(host, count))

    private suspend fun pingText(host: String, count: Int) = shoot("-c", "$count", "-i", "0.2", "-W", "1", "-w", "${count / 5 + 1}", host)

    /** بعض الشركات تمنع ping، فعندها زمن اتصال عادي. */
    private suspend fun net(): (WifiFacts) -> WifiFacts {
        val pings = ping("1.1.1.1", COUNT)
        if (pings?.times?.isNotEmpty() == true) return { it.copy(net = pings) }
        val check = Probe(context).check(Quality.None)
        return { it.copy(net = pings, tcpMs = check.internetMs, tcpLoss = check.lossPercent) }
    }

    private suspend fun secondRouter(gateway: String): Boolean? {
        val text = shoot("-c", "1", "-W", "2", "-t", "2", "1.1.1.1") ?: return null
        return if (Hops.second(text, gateway) != null) true else if (Regex("""From \d""").containsMatchIn(text)) false else null
    }

    private fun six(network: Network, link: LinkProperties): Six {
        val address = link.linkAddresses.any { it.address is Inet6Address && !it.address.isLinkLocalAddress && it.address.address[0].toInt() and 0xE0 == 0x20 }
        if (!address || link.routes.none { it.isDefaultRoute && it.gateway is Inet6Address }) return Six.Absent
        val works = listOf("2606:4700:4700::1111", "2001:4860:4860::8888").any { host ->
            runCatching { Socket().use { network.bindSocket(it); it.connect(InetSocketAddress(InetAddress.getByName(host), 443), 1_500) } }.isSuccess
        }
        return if (works) Six.Works else Six.Broken
    }

    /** ما يحمّله الهاتف ونحن لا نحمّل شيئًا. */
    private suspend fun idle(): Int? {
        fun total() = TrafficStats.getTotalRxBytes()
        val from = total()
        if (from < 0) return null
        delay(WATCH)
        return ((total() - from).coerceAtLeast(0) * 8 / WATCH).toInt()
    }

    private suspend fun names(link: LinkProperties?): (WifiFacts) -> WifiFacts = coroutineScope {
        val own = link?.dnsServers?.firstOrNull()
        val mine = SITES.chunked(2).map { part -> async { part.map { if (Build.VERSION.SDK_INT >= 29) system(it) else own?.let { server -> ask(server, it) } } } }.flatMap { it.await() }
        val open = listOf("1.1.1.1", "8.8.8.8").map { server -> async { SITES.take(3).mapNotNull { ask(InetAddress.getByName(server), it) }.sorted().let { it.getOrNull(it.size / 2) } } }.mapNotNull { it.await() }.minOrNull()
        val times = mine.filterNotNull().sorted();
        { facts -> facts.copy(dnsMs = times.getOrNull(times.size / 2), dnsAsked = mine.size, dnsLost = mine.count { it == null }, publicDnsMs = open) }
    }

    /** كما يسأل أي تطبيق، لكن بلا الذاكرة المؤقتة التي تجيب في لحظة وتخفي البطء. */
    @androidx.annotation.RequiresApi(29)
    private fun system(name: String): Int? {
        val reply = CompletableFuture<Boolean>()
        val cancel = CancellationSignal()
        val start = System.nanoTime()
        DnsResolver.getInstance().rawQuery(null, name, DnsResolver.CLASS_IN, DnsResolver.TYPE_A, DnsResolver.FLAG_NO_CACHE_LOOKUP, { it.run() }, cancel, object : DnsResolver.Callback<ByteArray> {
            override fun onAnswer(answer: ByteArray, rcode: Int) { reply.complete(true) }
            override fun onError(error: DnsResolver.DnsException) { reply.complete(false) }
        })
        val ok = runCatching { reply.get(2, TimeUnit.SECONDS) }.getOrDefault(false)
        cancel.cancel()
        return if (ok) since(start) else null
    }

    private fun ask(server: InetAddress, name: String): Int? = runCatching {
        DatagramSocket().use { socket ->
            socket.soTimeout = 1_500
            val id = (1..65_000).random()
            val query = Dns.query(name, id)
            val start = System.nanoTime()
            socket.send(DatagramPacket(query, query.size, server, 53))
            val packet = DatagramPacket(ByteArray(1_500), 1_500)
            socket.receive(packet)
            if (Dns.answers(packet.data, packet.length, id)) since(start) else null
        }
    }.getOrNull()

    private fun since(start: Long) = ((System.nanoTime() - start) / 1_000_000).toInt().coerceAtLeast(1)

    // ---- قياس والخط ممتلئ

    private suspend fun load(gateway: String?, vpn: Boolean, note: ((WifiFacts) -> WifiFacts) -> Unit) = coroutineScope {
        // انتقل الهاتف إلى بيانات الشريحة أثناء التنزيل: نقف فورًا.
        val job = async { SpeedTest(BYTES, duration = 7_000).glance() }
        val watch = launch { while (isActive) { delay(200); if (!carries()) job.cancel() } }
        val outside = async { delay(LEAD); pingText("1.1.1.1", 24) }
        val inside = async { delay(LEAD); if (gateway != null && !vpn) pingText(gateway, 24) else null }
        val start = SystemClock.elapsedRealtime()
        val speed = runCatching { job.await() }.getOrNull()
        val busy = SystemClock.elapsedRealtime() - start - LEAD
        watch.cancelAndJoin()
        note { it.copy(mbps = speed) }
        // خط سريع ينهي التنزيل قبل أن تكفي العيّنة: لا حكم. والمحسوب ما أُرسل أثناء التنزيل وحده.
        val counted = (busy / 200).toInt()
        fun loaded(text: String?) = Pings.parse(text, counted)?.takeIf { it.times.size >= 5 }?.median
        if (counted < 5) {
            outside.cancel()
            inside.cancel()
            return@coroutineScope
        }
        val far = loaded(outside.await())
        val near = loaded(inside.await())
        note { it.copy(netLoaded = far, routerLoaded = near) }
    }

    private companion object {
        const val TOTAL = 34_000L
        const val COUNT = 40
        const val WATCH = 5_000L
        /** ينتظر امتلاء الخط. */
        const val LEAD = 800L
        /** أقل من 8 ميغابايت مع ما يبقى في الطريق عند الإيقاف. */
        const val BYTES = 6_000_000L
        val SITES = listOf("google.com", "wikipedia.org", "youtube.com", "whatsapp.com", "facebook.com", "android.com")
    }
}
