package com.khaled.mawja

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.NetworkStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import androidx.annotation.StringRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

/** الحد اليومي لبيانات الهاتف. الأيام أرقام أيام التقويم، والصفر يعني: لم يحدث. */
data class Plan(
    /** بالبايت. صفر: بلا حد. */
    val limit: Long = 0,
    val warned: Long = 0,
    /** يوم أخبرنا فيه بتجاوز الحد دون أن نستطيع الإيقاف. */
    val told: Long = 0,
    /** يوم أطفأنا فيه البيانات نحن. ما أطفأه المستخدم لا نشغّله. */
    val cut: Long = 0,
    /** يوم اختار فيه المستخدم أن يكمل بلا إيقاف. */
    val free: Long = 0,
) {
    fun write() = "$limit;$warned;$told;$cut;$free"

    companion object {
        fun read(line: String): Plan? {
            val parts = line.split(';').map { it.toLongOrNull() ?: return null }
            return if (parts.size == 5) Plan(parts[0], parts[1], parts[2], parts[3], parts[4]) else null
        }
    }
}

enum class Move { None, Warn, Cut, Resume }

/** قرارات الحد وحدها، بلا أندرويد، لتُختبر. */
object PlanRules {
    /** بداية اليوم المحلي. في بعض البلدان تقفز الساعة عند منتصف الليل، فلا نفترض الساعة صفر. */
    fun midnight(day: LocalDate, zone: ZoneId): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()

    /** used فارغ: تعذرت القراءة، فلا نقطع ولا ننبّه بناء على جهل. */
    fun move(plan: Plan, used: Long?, dataOn: Boolean, today: Long): Move = when {
        plan.cut != 0L && !dataOn -> {
            val over = plan.limit > 0 && plan.cut == today && plan.free != today && (used == null || used >= plan.limit)
            if (over) Move.None else Move.Resume
        }
        plan.limit == 0L || used == null || plan.free == today -> Move.None
        used >= plan.limit -> if (dataOn) Move.Cut else Move.None
        used >= warnAt(plan.limit) && plan.warned != today -> Move.Warn
        else -> Move.None
    }

    /** ما بقي حتى التنبيه التالي أو الإيقاف. null: لا شيء ننتظره اليوم. */
    fun left(plan: Plan, used: Long?, today: Long): Long? = when {
        plan.limit == 0L || used == null || plan.free == today || used >= plan.limit -> null
        used < warnAt(plan.limit) -> warnAt(plan.limit) - used
        else -> plan.limit - used
    }

    private fun warnAt(limit: Long) = limit / 10 * 8

    /** لوحة المفاتيح العربية تكتب ٠١٢ وفاصلة عشرية مختلفة. */
    fun tidy(text: String): String = text.mapNotNull { c ->
        val digit = Character.digit(c, 10)
        when {
            digit >= 0 -> '0' + digit
            c in ".,٫،" -> '.'
            else -> null
        }
    }.joinToString("").take(6)

    fun bytes(text: String, giga: Boolean): Long? =
        text.toDoubleOrNull()?.let { (it * if (giga) GB else MB).roundToLong() }?.takeIf { it >= MB }

    /** الحد كما يُكتب في الخانة، ومعه: هل وحدته GB. */
    fun typed(limit: Long): Pair<String, Boolean> {
        if (limit == 0L) return "" to true
        val giga = limit >= GB
        val value = BigDecimal(limit).divide(BigDecimal(if (giga) GB else MB), 2, RoundingMode.HALF_UP)
        return value.stripTrailingZeros().toPlainString() to giga
    }

    private const val MB = 1_000_000L
    private const val GB = 1_000_000_000L
}

/** يراقب الحد: عند 80% ينبّه، وعنده يطفئ بيانات الهاتف، ومع اليوم الجديد يعيدها. */
@SuppressLint("StaticFieldLeak") // سياق التطبيق كله، لا سياق شاشة.
object Planner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private lateinit var app: Context
    private val store by lazy { AppStore(app) }
    private val usage by lazy { Usage(app) }
    private val cellular by lazy { Cellular(app) }
    private val stats by lazy { app.getSystemService(NetworkStatsManager::class.java) }
    private val notes by lazy { app.getSystemService(NotificationManager::class.java) }
    private var callback: NetworkStatsManager.UsageCallback? = null

    fun start(context: Context) {
        app = context.applicationContext
        scope.launch {
            WatchJob.sync(app)
            check()
        }
    }

    suspend fun check() = lock.withLock { withContext(Dispatchers.IO) { round() } }

    /** حد جديد يبدأ من جديد: تنبيه جديد، وإيقاف جديد. */
    suspend fun limit(bytes: Long) {
        store.editPlan { Plan(limit = bytes, cut = it.cut) }
        WatchJob.sync(app)
        check()
    }

    /** يشغّل البيانات ولا يطفئها حتى منتصف الليل. */
    suspend fun allow(): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            val today = LocalDate.now().toEpochDay()
            // نحفظ القرار أولًا: إن تعذر التشغيل الآن أعاد الفحص التالي المحاولة.
            store.editPlan { it.copy(free = today) }
            notes.cancel(NOTE)
            listen(null)
            val ok = cellular.dataOn || turn(true)
            if (ok) store.editPlan { it.copy(cut = 0) }
            ok
        }
    }

    private suspend fun round() {
        val today = LocalDate.now().toEpochDay()
        val on = cellular.dataOn
        // شغّلها المستخدم بنفسه: لم يعد إيقافها إيقافنا.
        val plan = store.editPlan { if (on) it.copy(cut = 0) else it }
        if (plan.limit == 0L && plan.cut == 0L) return listen(null)
        val used = if (usage.allowed) usage.mobile(LocalDate.now(), ZoneId.systemDefault()) else null
        when (PlanRules.move(plan, used, on, today)) {
            Move.None -> Unit
            Move.Warn -> {
                store.editPlan { it.copy(warned = today) }
                post(R.string.plan_warn, plan, used)
            }
            Move.Cut -> {
                // نسجّل قبل الإطفاء: إن أُغلق التطبيق في المنتصف نعرف أننا من أطفأها.
                store.editPlan { it.copy(cut = today) }
                if (turn(false)) {
                    post(R.string.plan_cut, plan, used, action = true)
                } else {
                    store.editPlan { it.copy(cut = if (cellular.dataOn) 0 else today, told = today) }
                    if (plan.told != today) post(R.string.plan_over, plan, used)
                }
            }
            Move.Resume -> if (turn(true)) {
                store.editPlan { it.copy(cut = 0) }
                notes.cancel(NOTE)
            }
        }
        listen(PlanRules.left(plan, used, today))
    }

    /** النتيجة هي حال البيانات بعد الأمر، لا نجاح الأمر. */
    private suspend fun turn(on: Boolean): Boolean {
        if (!Power.settle() || Power.use { it.setData(on) } != true) return false
        repeat(10) {
            if (cellular.dataOn == on) return true
            delay(500)
        }
        return cellular.dataOn == on
    }

    /** ما دامت العملية حية يخبرنا أندرويد عند بلوغ العلامة، فلا ننتظر ربع الساعة. */
    private fun listen(left: Long?) {
        callback?.let { old -> runCatching { stats.unregisterUsageCallback(old) } }
        callback = null
        if (left == null) return
        val next = object : NetworkStatsManager.UsageCallback() {
            override fun onThresholdReached(networkType: Int, subscriberId: String?) {
                scope.launch { check() }
            }
        }
        @Suppress("DEPRECATION") val mobile = ConnectivityManager.TYPE_MOBILE
        val added = runCatching {
            stats.registerUsageCallback(mobile, null, left.coerceAtLeast(SMALLEST), next, Handler(Looper.getMainLooper()))
        }
        if (added.isSuccess) callback = next
    }

    fun failed() = post(R.string.plan_failed, null, null)

    private fun post(@StringRes title: Int, plan: Plan?, used: Long?, action: Boolean = false) {
        notes.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.plan_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val builder = Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setColor(app.getColor(R.color.brand))
            .setContentTitle(app.getString(title))
            .setContentIntent(PendingIntent.getActivity(app, 3, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
        if (plan != null && used != null) builder.setContentText(app.getString(R.string.plan_used, Format.bytes(used), Format.bytes(plan.limit)))
        if (action) {
            val tap = PendingIntent.getBroadcast(app, 4, Intent(app, PlanReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(app, R.drawable.ic_tile), app.getString(R.string.plan_data_on), tap).build())
        }
        notes.notify(NOTE, builder.build())
    }

    private const val CHANNEL = "plan"
    private const val NOTE = 10

    /** أصغر علامة يقبلها أندرويد. */
    private const val SMALLEST = 2_000_000L
}

/** زر «تشغيل البيانات» في الإشعار. */
class PlanReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // أندرويد يوقف المستقبل إن طال، فنخبر المستخدم قبل ذلك.
                if (withTimeoutOrNull(9_000) { Planner.allow() } != true) Planner.failed()
            } finally {
                pending.finish()
            }
        }
    }
}
