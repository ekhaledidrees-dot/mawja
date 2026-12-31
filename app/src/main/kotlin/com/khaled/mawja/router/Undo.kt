package com.khaled.mawja.router

import org.json.JSONArray
import org.json.JSONObject

/** أول قيمة لكل إعداد قبل أن نلمسه، لنعيد الراوتر كما كان بضغطة. */
data class Undo(val router: String = "", val settings: List<Change> = emptyList(), val wifi: List<Wifi> = emptyList()) {
    data class Wifi(val id: String, val channel: Int?, val width: Width?)

    fun plus(more: List<Change>, air: List<Wifi>) = copy(
        settings = settings + more.filter { new -> settings.none { it.knob == new.knob && it.wifi == new.wifi } },
        wifi = wifi + air.filter { new -> wifi.none { it.id == new.id } },
    )

    fun write(): String = JSONObject().put("router", router)
        .put("settings", JSONArray(settings.map { JSONObject().put("knob", it.knob.name).put("value", it.value).put("wifi", it.wifi) }))
        .put("wifi", JSONArray(wifi.map { JSONObject().put("id", it.id).put("channel", it.channel).put("width", it.width?.name) })).toString()

    companion object {
        fun read(text: String): Undo = runCatching {
            val all = JSONObject(text)
            Undo(
                all.getString("router"),
                all.getJSONArray("settings").list().map { Change(Knob.valueOf(it.getString("knob")), it.getString("value"), it.text("wifi")) },
                all.getJSONArray("wifi").list().map { one -> Wifi(one.getString("id"), one.text("channel")?.toInt(), one.text("width")?.let(Width::valueOf)) },
            )
        }.getOrDefault(Undo())

        private fun JSONArray.list() = List(length(), ::getJSONObject)
        private fun JSONObject.text(key: String) = if (has(key) && !isNull(key)) get(key).toString() else null
    }
}

/** إعداد في صفحة راوتر لا نعرف نوعه، والقيمة التي نضعها فيه. */
data class Hint(val spot: Spot, val value: String)

/** ما وجده الفحص، مترجمًا إلى أماكنه في صفحة الراوتر. ما لا نعرف مكانه أو لا يقبل القيمة يغيب. */
fun hints(state: RouterState, findings: List<Finding>, tips: List<Tip>): List<Hint> {
    fun at(what: Enum<*>, value: String?) = state.spots.firstOrNull { it.what == what }?.takeIf { value != null && it.accepts(value) }?.let { Hint(it, value!!) }
    return findings.mapNotNull { found ->
        when (found.kind) {
            Kind.Crowded -> at(Extra.Channel, found.value)
            Kind.Wide -> at(Extra.Width, Width.W20.name)
            Kind.WeakCipher -> at(Extra.Cipher, Cipher.Aes.name)
            Kind.Legacy -> at(Extra.Mode, "mixed")
            Kind.Hidden -> at(Extra.Hidden, "off")
            Kind.Wps -> at(Extra.Wps, "off")
            Kind.Stable -> at(Extra.Modulation, Modulation.GDmt.name)
            Kind.Faster -> at(Extra.Modulation, Modulation.Adsl2Plus.name)
            else -> null
        }
    } + tips.mapNotNull { tip -> at(tip.setting.knob, tip.better) }
}

/** أكبر حزمة تمر من الخط بلا تقطيع: نرسل حزمًا ممنوعة التقطيع ونضيّق بينها. */
object Mtu {
    /** passes: هل مرّت حزمة بهذا الحجم الكامل؟ null: لا جواب أصلًا، فلا نحكم. */
    fun search(passes: (Int) -> Boolean): Int? {
        var low = 1_280
        var high = 1_500
        if (!passes(low)) return null
        if (passes(high)) return high
        while (high - low > 1) {
            val middle = (low + high) / 2
            if (passes(middle)) low = middle else high = middle
        }
        return low
    }

    /** 28 بايتًا رؤوس IP وICMP. */
    fun measure(): Int? = search { size ->
        repeat(2) {
            val ok = runCatching {
                ProcessBuilder("ping", "-M", "do", "-c", "1", "-W", "2", "-s", "${size - 28}", "1.1.1.1").redirectErrorStream(true).start().let { process ->
                    process.inputStream.bufferedReader().readText()
                    process.waitFor() == 0
                }
            }.getOrDefault(false)
            if (ok) return@search true
        }
        false
    }
}
