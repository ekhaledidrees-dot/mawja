package com.khaled.mawja.router

import kotlin.math.roundToInt

enum class Gain { Speed, Steady, Safe }

/** إعداد وقيمته الأفضل. better فارغة: قيمته مناسبة. */
data class Tip(val setting: Setting, val better: String? = null, val gain: Gain? = null) {
    val change get() = better?.takeIf { setting.writable }?.let { Change(setting.knob, it, setting.wifi) }
}

/** القيمة الأفضل لكل إعداد، أيًا كان نوع الراوتر. ما يعتمد على ذوق صاحبه يُعرض ولا يُقترح له بديل. */
object Advice {
    /** mtu: أكبر حزمة مرّت فعلًا من هذا الخط. null: لم تُقس. */
    fun of(settings: List<Setting>, line: Line? = null, mtu: Int? = null, devices: Int = 0, capped: Boolean = false): List<Tip> = settings.map { one ->
        val (better, gain) = better(one, line, mtu, devices, capped) ?: return@map Tip(one)
        val fit = fit(one, better)
        if (fit == null || fit == one.value) Tip(one) else Tip(one, fit, gain)
    }.sortedBy { it.better == null }

    private fun better(one: Setting, line: Line?, mtu: Int?, devices: Int, capped: Boolean): Pair<String, Gain>? {
        val number = one.value.toIntOrNull()
        return when (one.knob) {
            Knob.Power -> if (number != null && number < 100) "100" to Gain.Speed else null
            // المعيار نفسه يشترط WMM لسرعات 802.11n وما بعدها.
            Knob.Wmm -> on(one, Gain.Speed)
            Knob.ShortGi -> on(one, Gain.Speed)
            Knob.Beacon -> if (number != null && number !in 90..200) "100" to Gain.Speed else null
            Knob.Rts -> if (number != null && number < 2_300) "2346" to Gain.Speed else null
            Knob.Fragment -> if (number != null && number < 2_300) "2346" to Gain.Speed else null
            Knob.Dtim -> if (number != null && number > 3) "3" to Gain.Steady else null
            Knob.Mtu -> when {
                number == null -> null
                // ما قيس من الخط نفسه هو الحكم. وبلا قياس لا نمسّ إلا قيمة صغيرة بوضوح.
                mtu != null && mtu < number -> "$mtu" to Gain.Steady
                number < 1_400 -> "1480" to Gain.Speed
                else -> null
            }
            Knob.Dial -> if (one.value != "always") "always" to Gain.Steady else null
            Knob.Cap -> if (number != null && line?.downRate != null && number < line.downRate * 9 / 10) (if (capped) "${line.downRate}" else "off") to Gain.Speed else null // إطفاؤه يلغي سقوف الأجهزة معه.
            Knob.Bitswap, Knob.Sra -> on(one, Gain.Steady)
            Knob.Pool -> if (number != null && devices > 0 && number < devices + 5) "100" to Gain.Steady else null
            Knob.Lease -> if (number != null && number in 1 until 3_600) "86400" to Gain.Steady else null
            Knob.Firewall -> on(one, Gain.Safe)
            Knob.Dmz -> if (one.value != "off") "off" to Gain.Safe else null
            Knob.Ping -> if (one.value == "on") "off" to Gain.Safe else null
            Knob.Isolation, Knob.Qos, Knob.Upnp, Knob.Uptime, Knob.Statistics -> null
        }
    }

    private fun on(one: Setting, gain: Gain) = if (one.value == "off") "on" to gain else null

    /** أقرب قيمة يقبلها هذا الراوتر، ما دامت أفضل من الحالية فعلًا. */
    private fun fit(one: Setting, better: String): String? {
        if (one.choices.isNotEmpty() && !(one.low != null && better.toIntOrNull() != null)) {
            if (better in one.choices) return better
            val wish = better.toIntOrNull() ?: return null
            val now = one.value.toIntOrNull() ?: return null
            return one.choices.mapNotNull(String::toIntOrNull).minByOrNull { kotlin.math.abs(it - wish) }?.takeIf { kotlin.math.abs(it - wish) < kotlin.math.abs(now - wish) }?.toString()
        }
        val wish = better.toIntOrNull() ?: return better
        return wish.coerceIn(one.low ?: wish, one.high ?: wish).toString()
    }

    /** ما قد يقطع الإنترنت إن كان خطأً: نتأكد بعده أن النت عاد، وإلا نرجعه. */
    val RISKY = setOf(Knob.Mtu, Knob.Dial, Knob.Cap, Knob.Qos, Knob.Bitswap, Knob.Sra, Knob.Firewall)
}

/** ماذا يفعل صاحب البيت لترتفع السرعة، مرتبًا بالأهم. */
enum class Raise { AskPlan, Clean, FastMode, Wifi, Long, Best }

/** reach: ما يحتمله الخط بالكيلوبت. measured: قاله الراوتر، وإلا فتقدير من ضعف السلك. */
data class Ceiling(val now: Int, val reach: Int, val measured: Boolean, val todo: List<Raise>) {
    val room get() = reach > now * 1.15
}

/** «هل يمكن رفع السرعة؟»: سرعة الخط الآن، وما يحتمله، وما الذي يمنعه. */
object Raising {
    /** هامش يبقى معه الخط ثابتًا، وفوقه مجال لسرعة أعلى. */
    const val MARGIN = 6.0
    const val CALM = 10.0
    const val LOSS = 45.0

    /** سرعة ADSL2+ المعتادة لكل ضعف في السلك، بهامش 6 ديسيبل (جدول speedguide.net). */
    private val CURVE = listOf(5 to 24.0, 10 to 23.7, 15 to 22.4, 20 to 20.6, 25 to 18.2, 30 to 15.0, 35 to 12.3, 40 to 9.5, 45 to 7.1, 50 to 5.3, 55 to 3.9, 60 to 2.7, 65 to 1.8, 70 to 1.3)

    fun usual(loss: Double): Int {
        val high = CURVE.firstOrNull { it.first >= loss } ?: return 1_000
        val low = CURVE.lastOrNull { it.first <= loss } ?: return (high.second * 1000).toInt()
        if (low == high) return (low.second * 1000).toInt()
        val part = (loss - low.first) / (high.first - low.first)
        return ((low.second + (high.second - low.second) * part) * 1000).roundToInt()
    }

    /** speed: ما قاسه الهاتف على الواي فاي بالميغابت. */
    fun of(line: Line?, speed: Double? = null): Ceiling? {
        val now = line?.downRate?.takeIf { line.up && it > 0 } ?: return null
        val margin = line.downMargin
        // فوق 24 ميغا ليس ADSL، وجدولنا لا يصفه.
        val usual = line.downLoss?.takeIf { it > 0 && now <= 24_500 }?.let(::usual)
        val reach = line.maxDown?.takeIf { it >= now } ?: usual ?: return null
        val measured = line.maxDown != null && line.maxDown >= now
        val todo = ArrayList<Raise>()
        val room = maxOf(reach, now) > now * 1.15
        if (room && margin != null && margin >= CALM) todo += if (line.modulation == Modulation.GDmt && now > 6_000) Raise.FastMode else Raise.AskPlan
        if (margin != null && margin < CALM && usual != null && usual > now * 1.3) todo += Raise.Clean
        // العناوين الزائدة تأخذ نحو سُبع سرعة الخط، فلا نتهم الواي فاي إلا بفارق أكبر.
        if (speed != null && speed * 1000 < now * 0.65) todo += Raise.Wifi
        if ((line.downLoss ?: 0.0) > LOSS) todo += Raise.Long
        if (todo.isEmpty()) todo += Raise.Best
        return Ceiling(now, maxOf(reach, now), measured, todo)
    }
}
