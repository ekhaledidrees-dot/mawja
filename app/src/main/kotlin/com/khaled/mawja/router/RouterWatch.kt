package com.khaled.mawja.router

import android.app.Application
import android.content.Context
import com.khaled.mawja.AppStore
import com.khaled.mawja.Notes
import com.khaled.mawja.R
import com.khaled.mawja.devices.DeviceType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** ما رأيناه في آخر مراجعة: الأجهزة المعروفة، وما نبّهنا إليه كي لا نكرره. */
data class Seen(val at: Long = 0, val router: String = "", val devices: Set<String> = emptySet(), val told: Set<String> = emptySet()) {
    fun write() = listOf("$at", router, devices.joinToString(","), told.joinToString(",")).joinToString("\n")

    companion object {
        fun read(text: String): Seen {
            val parts = text.split("\n")
            fun set(i: Int) = parts.getOrNull(i).orEmpty().split(',').filter(String::isNotEmpty).toSet()
            return Seen(parts[0].toLongOrNull() ?: 0, parts.getOrNull(1).orEmpty(), set(2), set(3))
        }
    }
}

/** يدخل الراوتر وحده كل بضع ساعات، ولا يتكلم إلا إن وجد جديدًا. */
object RouterWatch {
    private const val EVERY = 6 * 3_600_000L

    /** المستخدم داخل صفحة الراوتر الآن: دخول ثانٍ قد يخرجه منها. */
    @Volatile
    var busy = false

    data class News(val seen: Seen, val strangers: List<Device>, val problems: Set<String>)

    /** قرار بلا أندرويد، ليُختبر. أول مراجعة تحفظ أجهزة البيت ولا تسميها غريبة. */
    fun compare(old: Seen, router: String, state: RouterState, findings: List<Finding>, now: Long): News {
        val macs = state.devices.map { it.mac }.toSet()
        val same = old.router == router
        val strangers = if (!same || old.devices.isEmpty()) emptyList() else state.devices.filter { it.online && it.mac !in old.devices }
        val problems = findings.filter { it.kind in SERIOUS }.map { it.kind.name }.toSet() +
            listOfNotNull("Line".takeIf { state.line?.let { it.up && (it.downMargin ?: 99.0) < 6 } == true })
        val fresh = problems - if (same) old.told else emptySet()
        return News(Seen(now, router, if (same) old.devices + macs else macs, problems), strangers, fresh)
    }

    suspend fun check(context: Context) {
        val store = AppStore(context)
        val now = System.currentTimeMillis()
        val old = store.routerSeen.first()
        if (busy || !store.routerWatch.first() || now - old.at in 0 until EVERY) return
        if (!Vault(context).any()) return
        val model = RouterModel(context.applicationContext as Application)
        try {
            withTimeoutOrNull(60_000) { model.prepare() }
            val state = model.state.value
            if (state.phase != Phase.Ready) return
            val news = compare(old, model.key, state, Inspect.run(state), now)
            store.setRouterSeen(news.seen)
            val lines = news.strangers.map { context.getString(R.string.note_stranger, stranger(context, state, it)) } +
                news.problems.mapNotNull { name -> TEXT[name]?.let { context.getString(it, state.wifi.firstOrNull()?.ssid.orEmpty()) } }
            if (lines.isNotEmpty()) Notes.post(context, Notes.ROUTER, R.string.note_router, lines.joinToString("\n"))
        } finally {
            model.end()
        }
    }

    /** «Redmi-Note-12 (هاتف Xiaomi)» يقول أكثر من رقم. */
    private fun stranger(context: Context, state: RouterState, device: Device): String {
        val guess = state.guessOf(device)?.takeIf { it.type != DeviceType.Unknown || it.maker != null }
        val kind = guess?.let { listOfNotNull(if (it.type == DeviceType.Unknown) null else context.getString(it.type.label), it.maker).joinToString(" ") }
        val name = state.nameOf(device) ?: return kind ?: device.ip ?: device.mac
        return if (kind == null) name else "$name ($kind)"
    }

    /** ما يستحق إشعارًا. ملاحظات السرعة تنتظر حتى يفتح المستخدم الفحص. */
    private val SERIOUS get() = setOf(Kind.Open, Kind.EasyKey, Kind.FactoryLogin, Kind.Remote)

    private val TEXT = mapOf(
        "Line" to R.string.line_noisy,
    ) + SERIOUS.associate { it.name to it.text }
}
