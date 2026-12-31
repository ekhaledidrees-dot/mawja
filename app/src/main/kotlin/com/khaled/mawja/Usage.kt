package com.khaled.mawja

import android.telephony.TelephonyManager
import android.telephony.SubscriptionManager
import android.annotation.SuppressLint
import android.Manifest
import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Process
import java.time.LocalDate
import java.time.ZoneId

enum class Period { Today, Month }

data class AppUsage(val uid: Int, val packageName: String?, val label: String?, val mobile: Long, val wifi: Long) {
    /** قطع النت لتطبيقات المستخدم فقط: قطعه عن خدمات النظام قد يعطّل الهاتف. */
    val blockable get() = packageName != null && uid >= Process.FIRST_APPLICATION_UID
}

/** null: تعذرت القراءة، وليس هذا صفرًا. */
data class UsageReport(val mobile: Long?, val wifi: Long?, val apps: List<AppUsage>)

/**
 * أندرويد 7 و8 لا يعدّان بيانات الهاتف إلا برقم المشترك، و«الكل» (null) يعطي صفرًا. من أندرويد 9 يكفي null.
 * الرقم يُمرَّر إلى عدّاد النظام في لحظته، ولا يُحفظ ولا يُرسل.
 */
@SuppressLint("MissingPermission", "HardwareIds") // بلا إذن الهاتف: null.
object Subscriber {
    /** null: لا نعرف. */
    fun all(context: Context): List<String?>? {
        if (Build.VERSION.SDK_INT >= 28) return listOf(null)
        return runCatching {
            context.getSystemService(SubscriptionManager::class.java).activeSubscriptionInfoList.orEmpty().mapNotNull { of(context, it.subscriptionId) }.distinct()
        }.getOrNull()?.ifEmpty { null }
    }

    fun ofData(context: Context): String? =
        if (Build.VERSION.SDK_INT >= 28) null else runCatching { of(context, SubscriptionManager.getDefaultDataSubscriptionId()) }.getOrNull()

    private fun of(context: Context, subId: Int): String? =
        context.getSystemService(TelephonyManager::class.java).createForSubscriptionId(subId).subscriberId
}

class Usage(private val context: Context) {
    private val stats = context.getSystemService(NetworkStatsManager::class.java)
    private val packages = context.packageManager

    val allowed: Boolean
        get() {
            val ops = context.getSystemService(AppOpsManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            // الوضع الافتراضي يعني «ارجع إلى الإذن نفسه»، وقد يكون ممنوحًا والمفتاح ظاهرًا مفعّلًا.
            return mode == AppOpsManager.MODE_ALLOWED ||
                (mode == AppOpsManager.MODE_DEFAULT && context.has(Manifest.permission.PACKAGE_USAGE_STATS))
        }

    fun report(period: Period, today: LocalDate, zone: ZoneId): UsageReport {
        val start = PlanRules.midnight(if (period == Period.Today) today else today.withDayOfMonth(1), zone)
        val end = System.currentTimeMillis()
        @Suppress("DEPRECATION") val mobile = read(ConnectivityManager.TYPE_MOBILE, start, end)
        @Suppress("DEPRECATION") val wifi = read(ConnectivityManager.TYPE_WIFI, start, end)
        val apps = (mobile?.keys.orEmpty() + wifi?.keys.orEmpty())
            .groupBy { uid -> if (nameOf(uid) == null) OTHER else uid }
            .map { (uid, members) ->
                AppUsage(
                    uid = uid,
                    packageName = if (uid == OTHER) null else packageOf(uid),
                    label = if (uid == OTHER) null else nameOf(uid),
                    mobile = members.sumOf { mobile?.get(it) ?: 0 },
                    wifi = members.sumOf { wifi?.get(it) ?: 0 },
                )
            }
            .filter { it.mobile + it.wifi > 0 }
            .sortedByDescending { it.mobile + it.wifi }
        return UsageReport(mobile?.values?.sum(), wifi?.values?.sum(), apps)
    }

    /** بيانات الهاتف منذ منتصف الليل. null: تعذرت القراءة، وليس هذا صفرًا. */
    fun mobile(today: LocalDate, zone: ZoneId): Long? {
        @Suppress("DEPRECATION") val type = ConnectivityManager.TYPE_MOBILE
        return read(type, PlanRules.midnight(today, zone), System.currentTimeMillis())?.values?.sum()
    }

    /** تطبيق مقطوع لم يستهلك شيئًا: يجب أن يبقى ظاهرًا كي يُعاد وصله. null: حُذف من الهاتف. */
    fun idle(packageName: String): AppUsage? = runCatching {
        val info = packages.getApplicationInfo(packageName, 0)
        AppUsage(info.uid, packageName, packages.getApplicationLabel(info).toString(), 0, 0)
    }.getOrNull()

    private fun read(type: Int, start: Long, end: Long): Map<Int, Long>? {
        val totals = HashMap<Int, Long>()
        @Suppress("DEPRECATION") val lines = if (type == ConnectivityManager.TYPE_MOBILE) Subscriber.all(context) ?: return null else listOf(null)
        lines.forEach { line ->
            val summary = runCatching { stats.querySummary(type, line, start, end) }.getOrNull() ?: return null
            val bucket = NetworkStats.Bucket()
            summary.use {
                while (it.hasNextBucket()) {
                    it.getNextBucket(bucket)
                    totals.merge(bucket.uid, bucket.rxBytes + bucket.txBytes, Long::plus)
                }
            }
        }
        return totals
    }

    /** نرى التطبيقات التي لها أيقونة فقط، فلا نطلب إذن قراءة كل التطبيقات. البقية تُجمع في سطر واحد. */
    private fun packageOf(uid: Int): String? =
        if (uid < 1000) null else runCatching { packages.getPackagesForUid(uid) }.getOrNull()
            ?.firstOrNull { packages.getLaunchIntentForPackage(it) != null }

    private fun nameOf(uid: Int): String? = packageOf(uid)?.let {
        runCatching { packages.getApplicationLabel(packages.getApplicationInfo(it, 0)).toString() }.getOrNull()
    }

    private companion object {
        const val OTHER = -100
    }
}
