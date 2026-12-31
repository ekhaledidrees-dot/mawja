package com.khaled.mawja

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.Settings
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * اتصال التطبيق بخدمة «تصحيح الأخطاء اللاسلكي» في الهاتف نفسه.
 * هكذا يحصل على صلاحية الصدفة بلا روت وبلا تطبيق آخر، وبإذن المستخدم عبر رمز الإقران.
 */
@SuppressLint("NewApi") // المستدعي يفحص أندرويد 11 أولًا.
class Adb(private val context: Context) : AbsAdbConnectionManager() {
    private val key by lazy { AdbKey.load(context) }

    init {
        api = Build.VERSION.SDK_INT
        hostAddress = HOST
        setTimeout(20, TimeUnit.SECONDS)
    }

    override fun getPrivateKey() = key.private
    override fun getCertificate() = key.certificate
    override fun getDeviceName() = "Mawja"

    /** المنفذ المعلن إن عُرف، وإلا كل منفذ محلي مفتوح: بعض الهواتف وبرامج VPN تحجب الإعلان. */
    suspend fun pairWith(code: String, port: Int?): Boolean = withContext(Dispatchers.IO) {
        val ports = listOfNotNull(port).ifEmpty { openPorts() }
        ports.any { runCatching { pair(HOST, it, code) }.onFailure(::log).getOrDefault(false) }
    }

    suspend fun connectLocal(): Boolean = withContext(Dispatchers.IO) {
        val announced = discover(AdbMdns.SERVICE_TYPE_TLS_CONNECT, 12_000)
        if (announced != null && tryConnect(announced)) return@withContext true
        openPorts().any { it != announced && tryConnect(it) }
    }

    private fun tryConnect(port: Int): Boolean {
        runCatching { disconnect() }
        return runCatching { connect(HOST, port) }.onFailure(::log).getOrDefault(false)
    }

    /**
     * يطلق عملية الصدفة ثم يترك الاتصال. القناة exec بلا طرفية: إغلاق الطرفية يرسل إشارة إنهاء
     * تصل قبل أن تنفصل العملية. والانتظار القصير يضمن الانفصال على الهواتف البطيئة.
     */
    fun launch(command: String) {
        openStream("exec:trap '' HUP\n$command\nsleep 1\necho mawja-started").use { stream ->
            val buffer = ByteArray(256)
            val text = StringBuilder()
            while ("mawja-started" !in text) {
                val read = stream.read(buffer, 0, buffer.size)
                if (read < 0) throw IOException("closed: $text")
                text.append(String(buffer, 0, read))
            }
        }
    }

    suspend fun discover(type: String, timeout: Long): Int? {
        val found = Channel<Int>(Channel.CONFLATED)
        val mdns = AdbMdns(context, type) { _, port -> if (port > 0) found.trySend(port) }
        return try {
            mdns.start()
            withTimeoutOrNull(timeout) { found.receive() }
        } finally {
            runCatching { mdns.stop() }
        }
    }

    private suspend fun openPorts(): List<Int> = coroutineScope {
        (30_000..61_000).chunked(4_000).map { range ->
            async(Dispatchers.IO) {
                range.filter { port ->
                    runCatching { Socket().use { it.connect(InetSocketAddress(LOOPBACK, port), 200) } }.isSuccess
                }
            }
        }.awaitAll().flatten()
    }

    private fun log(e: Throwable) {
        android.util.Log.w("MawjaAdb", e.toString())
    }

    private companion object {
        const val HOST = "127.0.0.1"
    }
}

/** ما يخص إعدادات المطوّر في الهاتف. */
class DebugSettings(private val context: Context) {
    private val resolver = context.contentResolver

    val developer get() = Settings.Global.getInt(resolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
    val wireless get() = Settings.Global.getInt(resolver, WIRELESS, 0) == 1

    /** يُمنح مرة عند التفعيل الأول، وبعده يفتح التطبيق الاتصال ويغلقه وحده. */
    val writable get() = context.has(Manifest.permission.WRITE_SECURE_SETTINGS)

    val onWifi: Boolean
        get() {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            return connectivity.allNetworks.any {
                val caps = connectivity.capabilities(it)
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            }
        }

    /**
     * الاتصال اللاسلكي يبقى مفتوحًا لحظات التفعيل فقط. أما تصحيح USB فيبقى مفعّلًا:
     * إن أُغلق الاثنان أوقف أندرويد خدمة التصحيح ومعها عملية الصدفة.
     */
    fun setWireless(on: Boolean) {
        if (!writable) return
        runCatching {
            Settings.Global.putInt(resolver, Settings.Global.ADB_ENABLED, 1)
            Settings.Global.putLong(resolver, "adb_allowed_connection_time", 0)
            Settings.Global.putInt(resolver, WIRELESS, if (on) 1 else 0)
        }
    }

    fun turnOff() {
        if (!writable) return
        runCatching {
            Settings.Global.putInt(resolver, WIRELESS, 0)
            Settings.Global.putInt(resolver, Settings.Global.ADB_ENABLED, 0)
        }
    }

    /** علامة تقريبية لشبكة الواي فاي الحالية بلا إذن موقع: عنوان الراوتر وخوادم الأسماء ونطاقها. */
    fun place(): String? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val network = connectivity.allNetworks.firstOrNull {
            val caps = connectivity.capabilities(it)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } ?: return null
        val link = connectivity.getLinkProperties(network) ?: return null
        return listOf(link.routes.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress, link.dnsServers.map { it.hostAddress }.sortedBy { it.orEmpty() }, link.domains).joinToString("|")
    }

    /** اسم العنصر كما يظهر في إعدادات هذا الهاتف وبلغته، فيجده المستخدم بلا تخمين. */
    fun label(name: String): String? = runCatching {
        val settings = context.packageManager.getResourcesForApplication("com.android.settings")
        val id = settings.getIdentifier(name, "string", "com.android.settings")
        settings.getString(id).takeIf { it.isNotBlank() && '%' !in it }
    }.getOrNull()

    private companion object {
        const val WIRELESS = "adb_wifi_enabled"
    }
}
