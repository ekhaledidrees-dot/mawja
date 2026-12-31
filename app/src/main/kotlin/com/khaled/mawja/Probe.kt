package com.khaled.mawja

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** بعض نسخ أندرويد 11 ترمي SecurityException هنا رغم وجود الإذن. */
fun ConnectivityManager.capabilities(network: Network?): NetworkCapabilities? =
    runCatching { getNetworkCapabilities(network) }.getOrNull()

object Hops {
    fun second(ping: String, gateway: String): String? =
        Regex("""From (192\.168\.\d{1,3}\.\d{1,3})\b""").find(ping)?.groupValues?.get(1)?.takeIf { it != gateway }
}

class Probe(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    suspend fun check(quality: Quality): CheckResult = withContext(Dispatchers.IO) {
        val network = connectivity.activeNetwork ?: return@withContext CheckResult(online = false, wifi = false)
        val caps = connectivity.capabilities(network)
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val portal = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
        val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val gateway = connectivity.getLinkProperties(if (vpn) plainWifi() else network)?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address && !it.gateway!!.isAnyLocalAddress }?.gateway?.hostAddress
        coroutineScope {
            val router = async { if (wifi && gateway != null && !(vpn && Vpn.swallows(connectivity, gateway))) routerMs(gateway) else null }
            val hosts = listOf("1.1.1.1", "8.8.8.8").map { host ->
                async { List(6) { connectMs(host, 443).also { delay(80) } } }
            }
            val second = async { if (wifi && !vpn && gateway != null) secondRouter(gateway) else null }
            val dns = async { dnsMs() }
            val (ms, loss) = Diagnosis.summarize(hosts.awaitAll())
            CheckResult(true, wifi, portal, quality, router.await(), ms, loss, dns.await(), vpn, second = second.await())
        }
    }

    @Suppress("DEPRECATION")
    private fun plainWifi() = connectivity.allNetworks.firstOrNull {
        val caps = connectivity.capabilities(it)
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    /** المحطة الثانية بعنوان 192.168: راوتر خلف راوتر. عناوين 10 و100.64 تستعملها الشركات نفسها، فلا تعني شيئًا. */
    private fun secondRouter(gateway: String): String? = runCatching {
        val process = ProcessBuilder("ping", "-c", "1", "-W", "2", "-t", "2", "1.1.1.1").redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor()
        Hops.second(text, gateway)
    }.getOrNull()

    /** بعض الراوترات لا تجيب ping، لكن رفض الاتصال نفسه جواب. */
    private fun routerMs(host: String): Int? {
        val ping = runCatching {
            val process = ProcessBuilder("ping", "-c", "4", "-i", "0.2", "-W", "1", host).redirectErrorStream(true).start()
            val text = process.inputStream.bufferedReader().readText()
            process.waitFor()
            Regex("time=([0-9.]+)").findAll(text).map { it.groupValues[1].toDouble() }.sorted().toList()
        }.getOrNull().orEmpty()
        if (ping.isNotEmpty()) return ping[ping.size / 2].toInt().coerceAtLeast(1)
        return listOf(80, 443, 53).firstNotNullOfOrNull { connectMs(host, it, refusedCounts = true) }
    }

    private fun connectMs(host: String, port: Int, refusedCounts: Boolean = false): Int? {
        val start = System.nanoTime()
        fun elapsed() = ((System.nanoTime() - start) / 1_000_000).toInt().coerceAtLeast(1)
        return try {
            Socket().use { it.connect(InetSocketAddress(host, port), 1_500) }
            elapsed()
        } catch (e: ConnectException) {
            if (refusedCounts && "ECONNREFUSED" in e.message.orEmpty()) elapsed() else null
        } catch (_: IOException) {
            null
        }
    }

    /** المئة الضائعة بين الهاتف والراوتر وحده. null: راوتر لا يجيب ping. */
    suspend fun routerLoss(): Int? = withContext(Dispatchers.IO) {
        val gateway = connectivity.getLinkProperties(plainWifi())?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress ?: return@withContext null
        val text = runCatching { ProcessBuilder("ping", "-c", "20", "-i", "0.2", "-W", "1", gateway).redirectErrorStream(true).start().inputStream.bufferedReader().readText() }.getOrNull().orEmpty()
        Regex("([0-9.]+)% packet loss").find(text)?.groupValues?.get(1)?.toDouble()?.toInt()?.takeIf { it < 100 }
    }

    val online: Boolean
        get() = connectivity.capabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

    /** الواي فاي متصل وله عنوان، ولو كانت بيانات الهاتف هي الطريق الآن. */
    val onWifi: Boolean
        @Suppress("DEPRECATION")
        get() = connectivity.allNetworks.any { connectivity.capabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    private fun dnsMs(): Int? =
        listOf("google.com", "wikipedia.org").firstNotNullOfOrNull { name ->
            val start = System.nanoTime()
            // استعلام الأسماء لا يقبل الإلغاء، فنتركه خلفنا بعد المهلة بدل أن ننتظره.
            val lookup = CompletableFuture.supplyAsync { runCatching { InetAddress.getAllByName(name).isNotEmpty() }.getOrDefault(false) }
            if (runCatching { lookup.get(3, TimeUnit.SECONDS) }.getOrDefault(false)) {
                ((System.nanoTime() - start) / 1_000_000).toInt().coerceAtLeast(1)
            } else {
                null
            }
        }
}
