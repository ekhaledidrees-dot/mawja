package com.khaled.mawja

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom

/** ما اختاره المستخدم للمنع. */
data class Shield(
    val sites: Boolean = false,
    val vpn: Boolean = false,
    val apps: Set<String> = emptySet(),
    /** بصمة الرمز مع ملحها. فارغة: بلا قفل. */
    val pin: String = "",
    /** بدأ انتظار من نسي رمزه، بساعة التشغيل لا بالتاريخ: تقديم التاريخ يومًا يفتح القفل لولا ذلك. */
    val forgotAt: Long = 0,
    /** رقم التشغيلة التي بدأ فيها الانتظار. إعادة تشغيل الهاتف تبدأ العد من جديد. */
    val forgotBoot: Int = 0,
) {
    val on get() = sites || vpn || apps.isNotEmpty()
}

/** suspended: معلّق الآن فعلًا، ولو ضاع اختيارنا بعد حذف التطبيق وإعادته. */
data class AppChoice(val name: String, val label: String, val vpn: Boolean, val suspended: Boolean = false) {
    /** متصفح فيه VPN أو بروكسي داخلي: يسأل خادمه هو عن أسماء المواقع فلا يراه الحجب. */
    val sneaky get() = SNEAKY.any(name::startsWith)

    private companion object {
        val SNEAKY = listOf("com.opera.", "org.torproject.", "com.aloha.", "com.cloudmosa.", "com.UCMobile", "com.uc.browser")
    }
}

/** خادم أسماء يحجب المواقع الإباحية. الأول يمنع أيضًا مواقع البروكسي ويفرض البحث الآمن. */
enum class Filter(val host: String) {
    CleanBrowsing("family-filter-dns.cleanbrowsing.org"),
    Cloudflare("family.cloudflare-dns.com"),
    AdGuard("family.adguard-dns.com"),
}

/**
 * الحجب عبر «‏DNS الخاص» في أندرويد: يعمل في كل التطبيقات والمتصفحات، وعلى الواي فاي وبيانات الهاتف،
 * ولا يحتل مكان VPN. والتطبيقات تُعلَّق بأمر النظام نفسه، فلا تُفتح مهما كان الاتصال.
 */
class Guard(private val context: Context) {
    private val resolver = context.contentResolver
    private val packages = context.packageManager

    val mayFilter get() = DebugSettings(context).writable

    /** خادم الحجب المفعّل الآن فعلًا في الهاتف. */
    fun active(): Filter? {
        if (Settings.Global.getString(resolver, MODE) != "hostname") return null
        val host = Settings.Global.getString(resolver, HOST)
        return Filter.entries.firstOrNull { it.host == host }
    }

    /** يجرّب الخوادم قبل تفعيلها: خادم لا يصل يقطع الإنترنت كله عن الهاتف. */
    suspend fun filter(): Boolean = withContext(Dispatchers.IO) {
        if (active() != null && resolves()) return@withContext true
        for (filter in Filter.entries) {
            if (!reachable(filter.host)) continue
            write(filter.host)
            delay(1_500)
            if (resolves()) return@withContext true
        }
        unfilter()
        false
    }

    /**
     * هل تُفتح المواقع الإباحية الآن؟ نسأل كما يسأل أي متصفح، عبر VPN إن كان يعمل: بعضه يحترم خادم الحجب وبعضه يستبدله بخادمه.
     * null: لا اتصال، فلا حكم.
     */
    suspend fun leaks(): Boolean? = withContext(Dispatchers.IO) {
        if (!resolves()) return@withContext null
        ADULT.any { name -> runCatching { java.net.InetAddress.getAllByName(name).toList() }.getOrDefault(emptyList()).any(::real) }
    }

    /** يعيد «تلقائي» فقط إن كان الخادم الحالي من خوادمنا: لا نمحو خادمًا اختاره المستخدم بنفسه. */
    suspend fun unfilter() {
        if (active() != null) write(null)
    }

    /** خادم أسماء ثابت لا يجيب على هذه الشبكة: كل المواقع تتوقف والاتصال ظاهره سليم. */
    suspend fun repairNames(): Boolean = withContext(Dispatchers.IO) {
        if (Settings.Global.getString(resolver, MODE) != "hostname" || resolves()) return@withContext false
        write(null)
        delay(1_500)
        resolves()
    }

    /** بعض الشركات ترفض منح الإذن للتطبيق، فتكتب عنه عملية التحكم. */
    private suspend fun write(host: String?) {
        val direct = runCatching {
            if (host != null) Settings.Global.putString(resolver, HOST, host)
            Settings.Global.putString(resolver, MODE, if (host == null) "opportunistic" else "hostname")
        }
        if (direct.isFailure) Power.use { it.setFilter(host.orEmpty()) }
    }

    /**
     * عند كل اتصال جديد: إن منعت الشبكة خادم الحجب نفتح الإنترنت بلا حجب ونقول ذلك، بدل هاتف مقطوع تمامًا.
     * ثم يعود الحجب وحده على أول شبكة تسمح به.
     */
    suspend fun onNetwork() = lock.withLock {
        if (!AppStore(context).shield.first().sites) return@withLock
        withContext(Dispatchers.IO) {
            if (!vpnRunning()) {
                if (active() == null) filter() else if (!resolves()) filter()
                return@withContext
            }
            // مع VPN لا نفتح الباب: اختار المستخدم الحجب ولو كان VPN يعمل، فيبقى خادم الحجب ونقول ما يحدث.
            if (active() == null) write(Filter.entries.first().host).also { delay(1_500) }
            if (!resolves()) for (filter in Filter.entries) {
                write(filter.host)
                delay(1_500)
                if (resolves()) break
            }
            when (leaks()) {
                null -> Notes.post(context, Notes.SHIELD, R.string.note_vpn_stuck)
                true -> Notes.post(context, Notes.SHIELD, R.string.note_vpn_leaks)
                false -> Notes.clear(context, Notes.SHIELD)
            }
        }
    }

    private fun reachable(host: String) = runCatching { Socket().use { it.connect(InetSocketAddress(host, 853), 4_000) } }.isSuccess

    private suspend fun resolves(): Boolean {
        repeat(4) {
            // اسم جديد كل مرة كي لا يأتي الجواب من الذاكرة.
            if (runCatching { java.net.InetAddress.getByName(listOf("example.com", "wikipedia.org", "iana.org", "ietf.org")[it]) }.isSuccess) return true
            delay(1_000)
        }
        return false
    }

    /** تطبيقات لها أيقونة، ما عدا موجة والشاشة الرئيسية والإعدادات والهاتف: تعليقها يعطّل الجهاز. */
    fun choices(): List<AppChoice> {
        val vpn = vpnApps()
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packages.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.distinct()
            .filter { it != context.packageName && it !in essential() }
            .map { AppChoice(it, label(it), it in vpn, suspended(it)) }
            .sortedBy { it.label.lowercase() }
    }

    private fun suspended(name: String) =
        runCatching { packages.getApplicationInfo(name, 0).flags and ApplicationInfo.FLAG_SUSPENDED != 0 }.getOrDefault(false)

    private fun label(name: String) = runCatching { packages.getApplicationLabel(packages.getApplicationInfo(name, 0)).toString() }.getOrDefault(name)

    /** كل تطبيق يصرّح بأنه VPN، معروفًا كان أو لا. */
    fun vpnApps(): Set<String> = packages.queryIntentServices(Intent(VpnService.SERVICE_INTERFACE), PackageManager.MATCH_DISABLED_COMPONENTS)
        .map { it.serviceInfo.packageName }.filter { it != context.packageName }.toSet()

    private fun essential(): Set<String> {
        fun holder(intent: Intent) = packages.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        return setOfNotNull(
            holder(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)),
            holder(Intent(Settings.ACTION_SETTINGS)),
            holder(Intent(Intent.ACTION_DIAL)),
            "com.android.settings", "com.android.systemui", "com.android.phone",
        )
    }

    fun vpnRunning(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return connectivity.allNetworks.any { connectivity.capabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
    }

    /** يعيد كل ما اختاره المستخدم إن تغيّر: بعد تشغيل الهاتف، أو تعديل الإعداد يدويًا، أو تثبيت VPN جديد. */
    suspend fun enforce() = lock.withLock {
        // يُقرأ الاختيار داخل القفل: قائمة قديمة تعيد تعليق تطبيق سمح به المستخدم للتو.
        val shield = AppStore(context).shield.first()
        if (shield.sites && active() == null) filter()
        val vpn = if (shield.vpn) vpnApps() else emptySet()
        val wanted = shield.apps + vpn
        if (wanted.isNotEmpty()) Power.use { shell ->
            wanted.forEach { shell.setSuspended(it, true) }
            vpn.forEach { shell.setVpnAllowed(it, false) }
        }
    }

    companion object {
        /** كل تغيير في المنع يمر من هنا واحدًا بعد واحد. */
        val lock = Mutex()

        private const val MODE = "private_dns_mode"
        private const val HOST = "private_dns_specifier"

        private val ADULT = listOf("pornhub.com", "xvideos.com", "xnxx.com")

        /** خادم الحجب يجيب بلا عنوان، أو بعنوان فارغ، أو بصفحة الحجب عند AdGuard. */
        fun real(address: java.net.InetAddress): Boolean =
            !address.isAnyLocalAddress && !address.isLoopbackAddress && !address.hostAddress.orEmpty().let { it.startsWith("94.140.") || it.startsWith("2a10:50c0:") }

        /** بطيئة عمدًا كي لا تُجرَّب عشرة آلاف احتمال في لحظة. */
        fun hash(pin: String, salt: String = hex(ByteArray(8).also(SecureRandom()::nextBytes))): String {
            var data = (salt + pin).toByteArray()
            repeat(50_000) { data = MessageDigest.getInstance("SHA-256").digest(data) }
            return "$salt:${hex(data)}"
        }

        fun matches(pin: String, saved: String) = saved.isNotEmpty() && hash(pin, saved.substringBefore(':')) == saved

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    }
}

/** يفحص كل ربع ساعة وبعد كل تشغيل للهاتف أن المنع ما زال كما اختاره صاحبه. لا يعمل إن لم يُفعّل شيء. */
class GuardJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(parameters: JobParameters): Boolean {
        scope.launch {
            runCatching {
                GuardReceiver.register(applicationContext)
                Power.refreshQuietly()
                Guard(applicationContext).enforce()
            }
            jobFinished(parameters, false)
        }
        return true
    }

    override fun onStopJob(parameters: JobParameters): Boolean {
        scope.cancel()
        return true
    }

    companion object {
        fun schedule(context: Context, on: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            GuardReceiver.register(context, on)
            if (!on) return jobs.cancel(ID)
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, GuardJob::class.java))
                    .setPeriodic(15 * 60_000L).setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build(),
            )
        }

        private const val ID = 1
    }
}

/** أندرويد يوقظه عند كل اتصال جديد ولو كان التطبيق مغلقًا. */
class GuardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                withTimeoutOrNull(25_000) {
                    delay(2_000)
                    Guard(context.applicationContext).onNetwork()
                }
            }
            pending.finish()
        }
    }

    companion object {
        fun register(context: Context, on: Boolean = true) {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            // النظام يكتب الشبكة داخل القصد، فيلزم أن يكون قابلًا للتعديل. وهو موجه لهذا الصنف وحده.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val intent = PendingIntent.getBroadcast(context, 5, Intent(context, GuardReceiver::class.java), flags)
            runCatching { connectivity.unregisterNetworkCallback(intent) }
            if (!on) return
            val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            runCatching { connectivity.registerNetworkCallback(request, intent) }
        }
    }
}
