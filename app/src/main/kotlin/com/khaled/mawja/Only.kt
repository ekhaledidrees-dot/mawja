package com.khaled.mawja

import android.content.Context
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** وضع «تطبيقات مختارة فقط». */
data class Only(
    val on: Boolean = false,
    val allowed: Set<String> = emptySet(),
    /** ما قطعه هذا الوضع وحده. ما قطعه المستخدم بنفسه محفوظ في مكان آخر ولا يُمس. */
    val cut: Set<String> = emptySet(),
    /** رقم تشغيل الهاتف الذي طُبّق فيه القطع: مع تشغيل جديد يزول القطع كله. */
    val boot: Int = -1,
)

/** من يُقطع ومن يُعاد وصله، بلا أندرويد، ليُختبر. */
object OnlyRules {
    /** wanted: كل المقطوع بعد التغيير. cut: ما يحتاج أمرًا الآن. restore: ما نعيده. */
    data class Change(val wanted: Set<String>, val cut: Set<String>, val restore: Set<String>)

    /**
     * apps: كل تطبيق ورقمه في النظام. أندرويد يقطع بالرقم لا بالاسم، وقد يشترك تطبيقان في رقم واحد،
     * فلا نقطع شريك تطبيق مسموح، ولا نصل شريك تطبيق قطعه المستخدم.
     * again: زال القطع السابق، فنعيده كله.
     */
    fun change(apps: Map<String, Int>, now: Only, blocked: Set<String>, again: Boolean): Change {
        val spared = now.allowed.mapNotNull(apps::get).toSet()
        val held = blocked.mapNotNull(apps::get).toSet()
        val wanted: Set<String> = if (!now.on) emptySet() else apps.filter { (name, uid) -> name !in now.allowed && name !in blocked && uid !in spared && uid !in held }.keys
        val restore = (now.cut - wanted).filter { it !in blocked && apps[it] !in held }.toSet()
        return Change(wanted, if (again) wanted else wanted - now.cut, restore)
    }
}

class OnlyMode(private val context: Context) {
    private val packages = context.packageManager
    private val guard = Guard(context)
    private val store = AppStore(context)

    /** ما يجوز قطعه: له أيقونة، وليس من خدمات النظام. */
    fun choices(): List<AppChoice> = guard.choices().filter { (uid(it.name) ?: 0) >= Process.FIRST_APPLICATION_UID }

    private fun uid(name: String) = runCatching { packages.getApplicationInfo(name, 0).uid }.getOrNull()

    /** يغيّر الوضع ويطبّقه. false: لم يقبل الهاتف. */
    suspend fun edit(change: (Only) -> Only): Boolean = lock.withLock {
        val before = store.only.first()
        val next = change(before)
        // الاختيار قبل التشغيل حفظ فقط، فلا ينتظر المستخدم شيئًا.
        if (!next.on && next.cut.isEmpty()) {
            store.setOnly(next)
            return@withLock true
        }
        val ok = withContext(Dispatchers.IO) { enact(next) }
        // تشغيل لم ينجح يُلغى، ويبقى ما قُطع محفوظًا ليُعاد وصله.
        if (!ok) store.setOnly(store.only.first().copy(on = before.on && next.on))
        ok
    }

    /** مع كل عودة للتحكم: يعيد القطع بعد تشغيل الهاتف، ويقطع ما ثُبّت حديثًا، ويكمل ما انقطع في منتصفه. */
    suspend fun resume() {
        val saved = store.only.first()
        if (saved.on || saved.cut.isNotEmpty()) edit { it }
    }

    private suspend fun enact(next: Only): Boolean {
        val apps = choices().mapNotNull { app -> uid(app.name)?.let { app.name to it } }.toMap()
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        val change = OnlyRules.change(apps, next, store.state.first().blocked, again = next.boot != boot)
        // نحفظ قبل القطع: إن أُغلق التطبيق في المنتصف نعرف ما نعيده.
        store.setOnly(next.copy(cut = next.cut + change.wanted, boot = UNSURE))
        val (stuck, refused) = Power.use { shell ->
            val stuck = change.restore.filter { !shell.setAppInternet(it, true) && it in apps }
            stuck to change.cut.filterNot { shell.setAppInternet(it, false) }
        } ?: return false
        store.setOnly(next.copy(cut = change.wanted - refused.toSet() + stuck, boot = boot))
        return stuck.isEmpty() && (change.cut.isEmpty() || refused.size < change.cut.size)
    }

    private companion object {
        val lock = Mutex()
        const val UNSURE = -1
    }
}
