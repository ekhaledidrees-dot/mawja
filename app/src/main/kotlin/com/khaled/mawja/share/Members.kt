package com.khaled.mawja.share

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.time.LocalDate
import java.util.Base64
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** هاتف قريب يشغّل المشاركة. name فارغ: مرتبط سلفًا، ونعرفه من id. */
data class Nearby(val ip: String, val port: Int, val name: String, val id: String)

/** key سرّ: يُحفظ في blockStore أو أي مكان لا يدخل النسخ الاحتياطي. ip وport آخر عنوان معروف. */
data class Member(val id: String, val name: String, val key: String, val ip: String = "", val port: Int = 0) {
    fun at(shared: Shared) = copy(ip = shared.ip, port = shared.port)

    fun write() = listOf(id, Base64.getEncoder().encodeToString(name.toByteArray()), key, ip, "$port").joinToString(";")

    companion object {
        fun read(line: String): Member? = line.split(';').takeIf { it.size == 5 }?.let {
            runCatching { Member(it[0], String(Base64.getDecoder().decode(it[1])), it[2], it[3], it[4].toInt()) }.getOrNull()
        }

        fun write(all: List<Member>) = all.joinToString("\n", transform = Member::write)

        fun readAll(text: String) = text.lines().mapNotNull(::read)
    }
}

/** طرف صاحب البيت: يجد هواتف العائلة على الواي فاي ويقرأ عدّاداتها. */
class Members(context: Context) {
    private val app = context.applicationContext
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val nsd = app.getSystemService(NsdManager::class.java)
    private val lock = Mutex()
    private var seen = emptyList<Nearby>()
    private var seenAt = 0L

    suspend fun find(network: Network? = null): List<Nearby> = withContext(Dispatchers.IO) { lock.withLock { search(network ?: wifi()) } }

    private suspend fun search(network: Network?): List<Nearby> {
        val place = network?.let(connectivity::getLinkProperties)?.let(Place::of) ?: return emptyList()
        val services = Channel<NsdServiceInfo>(64)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) { services.trySend(info) }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) { services.close() }
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        Share.load(app)
        val all = LinkedHashMap<String, Nearby>()
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                nsd.discoverServices(ShareService.TYPE, NsdManager.PROTOCOL_DNS_SD, network, direct, listener)
            } else {
                nsd.discoverServices(ShareService.TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            }
            withTimeoutOrNull(4_000) {
                // أندرويد القديم يسأل عن خدمة واحدة في الوقت نفسه.
                for (service in services) {
                    val found = withTimeoutOrNull(1_500) { resolve(service) } ?: continue
                    if (found.id != Share.id && place.holds(found.ip) && all.size < 32) all[found.id] = found
                }
            }
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
        seen = all.values.toList()
        seenAt = SystemClock.elapsedRealtime()
        return seen
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(service: NsdServiceInfo): Nearby? = suspendCancellableCoroutine { next ->
        nsd.resolveService(service, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) = next.resume(null)
            override fun onServiceResolved(info: NsdServiceInfo) {
                fun text(key: String) = info.attributes[key]?.let(::String).orEmpty()
                val ip = text("ip").ifEmpty { (info.host as? Inet4Address)?.hostAddress.orEmpty() }
                next.resume(Nearby(ip, info.port, Protocol.tidy(text("name")), text("id")).takeIf { ID.matches(it.id) && it.port > 0 })
            }
        })
    }

    /** null: رمز خاطئ، أو أُغلق الربط على ذلك الهاتف، أو لم يجب. */
    suspend fun pair(nearby: Nearby, code: String, network: Network? = null): Member? = withContext(Dispatchers.IO) {
        Share.load(app)
        talk(nearby.ip, nearby.port, network ?: wifi()) { Protocol.pair(it, nearby.id, code, Share.name) }?.let { (name, key) ->
            Member(nearby.id, name.ifEmpty { nearby.name }, Base64.getEncoder().encodeToString(key), nearby.ip, nearby.port)
        }
    }

    /** null: الهاتف خارج البيت أو نائم أو أُوقفت المشاركة عليه. القراءة التالية تلحق بكل ما فات. */
    suspend fun read(member: Member, notice: Notice?, network: Network? = null): Shared? = withContext(Dispatchers.IO) {
        val wifi = network ?: wifi() ?: return@withContext null
        val key = runCatching { Base64.getDecoder().decode(member.key) }.getOrNull() ?: return@withContext null
        suspend fun ask(ip: String, port: Int) = talk(ip, port, wifi) { Protocol.read(it, member.id, key, notice) }?.let { shared ->
            // ساعة ذلك الهاتف قد تكون في المستقبل: أيام لم تأتِ تمحو عند صاحب البيت ما قبلها.
            shared.copy(ip = ip, port = port, days = shared.days.filterKeys { it <= LocalDate.now().toEpochDay() + 1 })
        }
        val last = member.takeIf { it.ip.isNotEmpty() }?.let { ask(it.ip, it.port) }
        if (last != null) return@withContext last
        // عدة هواتف تُقرأ تباعًا: بحث واحد يكفيها.
        val near = lock.withLock { if (seenAt != 0L && SystemClock.elapsedRealtime() - seenAt < 20_000) seen else search(wifi) }
        near.firstOrNull { it.id == member.id && (it.ip != member.ip || it.port != member.port) }?.let { ask(it.ip, it.port) }
    }

    private suspend fun <T> talk(ip: String, port: Int, network: Network?, block: (Link) -> T): T? {
        val socket = runCatching { network?.socketFactory?.createSocket() }.getOrNull() ?: return null
        return socket.talk(12_000) {
            // الهاتف النائم يحتاج أكثر من محاولة ليستيقظ على الواي فاي، وأندرويد يعيدها وحده خلال هذه المدة.
            connect(InetSocketAddress(ip, port), 7_000)
            block(link())
        }
    }

    @Suppress("DEPRECATION")
    private fun wifi(): Network? = connectivity.allNetworks.firstOrNull {
        val caps = connectivity.getNetworkCapabilities(it)
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private companion object {
        val ID = Regex("[0-9a-f]{16}")
        val direct = Executor { it.run() }
    }
}
