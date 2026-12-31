package com.khaled.mawja

import androidx.annotation.RequiresApi
import android.annotation.SuppressLint
import android.os.Build
import android.os.IBinder
import java.util.Timer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.schedule

/** العمليات التي تحتاج صلاحية أعلى من صلاحية التطبيق. لا يوجد أمر حر يمرّ من التطبيق. */
interface Shell {
    /** أنواع الشبكة المسموحة لشريحة، أو ‎-1 عند تعذر القراءة. */
    fun getAllowed(slot: Int, subId: Int): Long

    /** عندما undo أكبر من صفر: مؤقت مستقل عن التطبيق يعيدها بعد دقيقة إن كانت الشريحة بلا شبكة. */
    fun setAllowed(slot: Int, subId: Int, mask: Long, undo: Long): Boolean

    /** يسمح بالقناع لحظات، ومؤقت مستقل يعيد full بعد نصف دقيقة مهما حدث، إلا إن سبقه keep. */
    fun lift(slot: Int, subId: Int, mask: Long, full: Long): Boolean

    /** يلغي مؤقت هذه الشريحة بعد التأكد من النتيجة. */
    fun keep(slot: Int)

    /** ما يدعمه المودم، أو 0 عند تعذر القراءة. */
    fun getSupported(slot: Int): Long
    fun setDataSim(subId: Int): Boolean
    fun setWifi(on: Boolean): Boolean
    fun setData(on: Boolean): Boolean
    fun refresh(wifiOn: Boolean, dataOn: Boolean): Boolean
    fun canBlockApps(): Boolean
    fun setAppInternet(packageName: String, allowed: Boolean): Boolean

    /** يمنح التطبيق ما يغنيه عن الإعدادات: قراءة الاستهلاك، وإعادة التفعيل بعد تشغيل الهاتف. */
    fun grant(): Boolean

    /** يعلّق تطبيقًا فلا يُفتح ولا يعمل في الخلفية، أو يعيده. */
    fun setSuspended(packageName: String, suspended: Boolean): Boolean

    /** يمنع تطبيقًا من بدء اتصال VPN. */
    fun setVpnAllowed(packageName: String, allowed: Boolean): Boolean

    /** يطفئ الواي فاي ثم يشغّله في أمر واحد، فلا يبقى مطفأ إن أُغلق التطبيق في المنتصف. */
    fun renewWifi(): Boolean

    /** خادم حجب من القائمة المعروفة، أو فارغ للرجوع إلى التلقائي. */
    fun setFilter(host: String): Boolean

    /** اسم شبكة الواي فاي: أندرويد يخفيه عن التطبيق وهو في الخلفية. */
    fun wifiName(): String

    /** عناوين الأجهزة التي كلّمها الهاتف على شبكته: أندرويد يمنع التطبيقات من قراءتها. */
    fun neighbours(): String

    /** عدّادات حزم الواي فاي، والشبكات المحفوظة: أندرويد يخفيهما عن التطبيقات. */
    fun wifiStats(): String = ""

    /** ينهي عملية التحكم. */
    fun quit()
}

/**
 * التنفيذ الفعلي. يعمل داخل عملية بصلاحية الصدفة (uid 2000)، لا داخل التطبيق.
 * الأوامر ثابتة ومأخوذة من كود أندرويد: TelephonyShellCommand وConnectivityService.
 */
@SuppressLint("PrivateApi")
@RequiresApi(30)
class ShellOps : Shell {
    override fun getAllowed(slot: Int, subId: Int): Long {
        if (Build.VERSION.SDK_INT >= 31) {
            // السؤال المباشر أسرع بكثير من تشغيل أمر، والأمر احتياط.
            attempt { call(phone, "getAllowedNetworkTypesForReason", subId, REASON_USER) as Long }?.takeIf { it > 0 }?.let { return it }
            val out = run("cmd", "phone", "get-allowed-network-types-for-users", "-s", "$slot")
            return if (out.ok) Rat.parse(out.text) ?: -1 else -1
        }
        val type = attempt { call(phone, "getPreferredNetworkType", subId) as Int } ?: return -1
        return NetMode.ofLegacy(type)?.mask ?: -1
    }

    /** مؤقت لكل شريحة. أندرويد 11 بلا أمر للشبكة في الصدفة، فالمؤقت هناك داخل هذه العملية. */
    private val guards = java.util.concurrent.ConcurrentHashMap<Int, () -> Unit>()

    private fun guard(slot: Int, script: String): (() -> Unit)? =
        attempt { ProcessBuilder("sh", "-c", "trap '' HUP TERM; $script").start() }?.let { process -> { process.destroyForcibly() } }

    /** المؤقت القديم لا يُلغى إلا بعد أن يُقبل الجديد، وإلا بقي الهاتف على ما كان مؤقتًا. */
    private fun swap(slot: Int, next: (() -> Unit)?, ok: Boolean): Boolean {
        if (ok) (if (next == null) guards.remove(slot) else guards.put(slot, next))?.invoke() else next?.invoke()
        return ok
    }

    /**
     * حارس مستقل: أندرويد قد يجمّد التطبيق بعد خروج المستخدم منه، أما هذه العملية فتكمل.
     * بعد دقيقة وربع، إن كانت الشريحة بلا برج وبلا نوع شبكة معًا، يعيد القناع السابق.
     */
    override fun setAllowed(slot: Int, subId: Int, mask: Long, undo: Long): Boolean {
        val part = "cut -d, -f${slot + 1}"
        val next = if (undo > 0 && Build.VERSION.SDK_INT >= 31) {
            guard(
                slot,
                "sleep 75; [ -z \"$(getprop gsm.operator.numeric | $part)\" ] || exit; " +
                    "case \"$(getprop gsm.network.type | $part)\" in Unknown|IWLAN|'') " +
                    "cmd phone set-allowed-network-types-for-users -s $slot ${Rat.toBinary(undo)};; esac",
            )
        } else {
            null
        }
        return swap(slot, next, write(slot, subId, mask))
    }

    override fun lift(slot: Int, subId: Int, mask: Long, full: Long): Boolean {
        val next = if (Build.VERSION.SDK_INT >= 31) {
            guard(slot, "sleep 22; cmd phone set-allowed-network-types-for-users -s $slot ${Rat.toBinary(full)}") ?: return false
        } else {
            Timer(true).also { it.schedule(22_000) { write(slot, subId, full) } }.let { timer -> { timer.cancel() } }
        }
        return swap(slot, next, write(slot, subId, mask))
    }

    override fun keep(slot: Int) {
        guards.remove(slot)?.invoke()
    }

    private fun write(slot: Int, subId: Int, mask: Long): Boolean {
        if (Build.VERSION.SDK_INT >= 31) {
            if (attempt { call(phone, "setAllowedNetworkTypesForReason", subId, REASON_USER, mask) as Boolean } == true) return true
            val out = run("cmd", "phone", "set-allowed-network-types-for-users", "-s", "$slot", Rat.toBinary(mask))
            return out.ok && "completed" in out.text
        }
        val type = NetMode.entries.firstOrNull { it.mask == mask }?.legacyType?.takeIf { it >= 0 } ?: return false
        return attempt { call(phone, "setPreferredNetworkType", subId, type) as Boolean } ?: false
    }

    override fun getSupported(slot: Int): Long =
        attempt { (call(phone, "getRadioAccessFamily", slot, SHELL) as Int).toLong() } ?: 0

    override fun setDataSim(subId: Int): Boolean = attempt {
        call(service("isub", "com.android.internal.telephony.ISub"), "setDefaultDataSubId", subId)
        true
    } ?: false

    override fun setWifi(on: Boolean) = run("svc", "wifi", if (on) "enable" else "disable").ok

    override fun setData(on: Boolean) = run("svc", "data", if (on) "enable" else "disable").ok

    /** الإطفاء والتشغيل في أمر واحد: إن أُغلق التطبيق في المنتصف لا يبقى الهاتف في وضع الطيران. */
    override fun refresh(wifiOn: Boolean, dataOn: Boolean): Boolean {
        val airplane = "cmd connectivity airplane-mode"
        return run("sh", "-c", "trap '' HUP TERM; $airplane enable; sleep 3; $airplane disable").ok
    }

    override fun canBlockApps() = run("cmd", "connectivity", "get-chain3-enabled").text.startsWith("chain:")

    override fun setAppInternet(packageName: String, allowed: Boolean): Boolean {
        if (!allowed) run("cmd", "connectivity", "set-chain3-enabled", "true")
        return run("cmd", "connectivity", "set-package-networking-enabled", "$allowed", packageName).ok
    }

    override fun grant(): Boolean {
        val app = BuildConfig.APPLICATION_ID
        run("cmd", "appops", "set", app, "GET_USAGE_STATS", "allow")
        return run("pm", "grant", app, "android.permission.WRITE_SECURE_SETTINGS").ok
    }

    override fun renewWifi() = run("sh", "-c", "trap '' HUP TERM; svc wifi disable; sleep 2; svc wifi enable").ok

    override fun setFilter(host: String): Boolean {
        if (host.isEmpty()) return run("settings", "put", "global", "private_dns_mode", "opportunistic").ok
        if (Filter.entries.none { it.host == host }) return false
        return run("settings", "put", "global", "private_dns_specifier", host).ok && run("settings", "put", "global", "private_dns_mode", "hostname").ok
    }

    override fun quit() = Unit // ينفذه الخادم: يجيب أولًا ثم يخرج.

    private val suspended = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** عند حذف التطبيق: يعيد التطبيقات المعلّقة، والإنترنت المقطوع، وإعداد الأسماء إن كان خادم حجب. */
    fun release() {
        suspended.toList().forEach {
            setSuspended(it, false)
            run("cmd", "appops", "set", it, "ACTIVATE_VPN", "default")
        }
        run("cmd", "connectivity", "set-chain3-enabled", "false")
        val host = run("settings", "get", "global", "private_dns_specifier").text
        if (Filter.entries.any { it.host == host }) run("settings", "put", "global", "private_dns_mode", "opportunistic")
    }

    override fun setSuspended(packageName: String, suspended: Boolean): Boolean {
        if (suspended) this.suspended += packageName else this.suspended -= packageName
        val out = run("cmd", "package", if (suspended) "suspend" else "unsuspend", "--user", "current", packageName)
        return out.ok && "state: $suspended" in out.text
    }

    override fun wifiName(): String =
        Regex("""(?m)^Wifi is connected to "(.*)"\s*$""").find(run("cmd", "wifi", "status").text)?.groupValues?.get(1).orEmpty()

    override fun neighbours(): String = run("ip", "-4", "neigh", "show").text.take(40_000)

    /** العدّادات وأسماء الشبكات وحدها: عنوان الهاتف وبقية التفاصيل لا تخرج من هنا. */
    override fun wifiStats(): String =
        (run("cmd", "wifi", "status").text.lines() + run("cmd", "wifi", "list-networks").text.lines())
            .filter { Regex("""(successfulTx|retriedTx|lostTx)Packets: \d+|\d+\s.*""").matches(it) }.joinToString("\n").take(20_000)

    override fun setVpnAllowed(packageName: String, allowed: Boolean): Boolean {
        val ok = run("cmd", "appops", "set", packageName, "ACTIVATE_VPN", if (allowed) "default" else "ignore").ok
        // الإذن يمنع البدء من جديد، أما الاتصال القائم فينتهي مع إيقاف التطبيق.
        if (!allowed) run("cmd", "activity", "force-stop", packageName)
        return ok
    }

    private class Output(val ok: Boolean, val text: String)

    private fun run(vararg command: String): Output = attempt {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        process.outputStream.close()
        // القراءة في خيط آخر: أمر معلّق لا يغلق مخرجه، فلا يصل دور المهلة أبدًا.
        val text = CompletableFuture.supplyAsync { process.inputStream.bufferedReader().readText().trim() }
        if (process.waitFor(20, TimeUnit.SECONDS)) {
            Output(process.exitValue() == 0, text.get(2, TimeUnit.SECONDS))
        } else {
            process.destroyForcibly()
            Output(false, "")
        }
    } ?: Output(false, "")

    private val phone by lazy { service("phone", "com.android.internal.telephony.ITelephony") }

    private fun service(name: String, type: String): Any {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name)
        return Class.forName("$type\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    private fun call(target: Any, name: String, vararg args: Any): Any? {
        val method = target.javaClass.methods.first { it.name == name && it.parameterCount == args.size }
        method.isAccessible = true // الصنف الوكيل خاص، والدالة عامة
        return method.invoke(target, *args)
    }

    private fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        android.util.Log.w("MawjaShell", "failed", e)
        null
    }

    private companion object {
        const val REASON_USER = 0
        const val SHELL = "com.android.shell"
    }
}
