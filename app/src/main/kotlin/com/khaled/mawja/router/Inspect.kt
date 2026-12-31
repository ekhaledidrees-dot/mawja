package com.khaled.mawja.router

import androidx.annotation.StringRes
import com.khaled.mawja.AccessPoint
import com.khaled.mawja.R
import com.khaled.mawja.Speed
import com.khaled.mawja.Tuning
import com.khaled.mawja.WifiLink

/** كل بند يُفحص. text: ما يقال حين يحتاج تحسينًا. fine: اسمه حين يكون سليمًا. */
enum class Kind(@param:StringRes val text: Int, @param:StringRes val fine: Int) {
    Open(R.string.found_open, R.string.fine_open),
    WeakCipher(R.string.found_cipher, R.string.fine_cipher),
    EasyKey(R.string.found_easy, R.string.fine_easy),
    FactoryLogin(R.string.found_factory, R.string.fine_factory),
    Remote(R.string.found_remote, R.string.fine_remote),
    Wps(R.string.found_wps, R.string.fine_wps),
    Crowded(R.string.found_crowded, R.string.fine_crowded),
    Wide(R.string.found_wide, R.string.fine_wide),
    Legacy(R.string.found_legacy, R.string.fine_legacy),
    Hidden(R.string.found_hidden, R.string.fine_hidden),
    Band(R.string.tip_band, R.string.fine_band),
    Far(R.string.tip_closer, R.string.fine_far),
    Noisy(R.string.found_noisy, R.string.fine_noisy),
    Long(R.string.found_long, R.string.fine_long),
    Stable(R.string.found_stable, R.string.fine_mode),
    Faster(R.string.found_faster, R.string.fine_mode),
    Headroom(R.string.found_headroom, R.string.fine_headroom),
    TwoRouters(R.string.found_two, R.string.fine_two),
    Loaded(R.string.tip_loaded, R.string.fine_loaded),
    Full(R.string.found_full, R.string.fine_full),
    Hungry(R.string.found_hungry, R.string.fine_hungry),
}

data class Finding(val kind: Kind, val value: String? = null, val wifi: RouterWifi? = null)

/** findings: ما يستحق التحسين. fine: ما فُحص فعلًا ووُجد سليمًا. ما لم نستطع قراءته لا يظهر في أيهما. */
data class Audit(val findings: List<Finding> = emptyList(), val fine: List<Kind> = emptyList()) {
    val size get() = findings.size + fine.size
}

/** ما يستطيع زر الإصلاح فعله في هذا الراوتر وحده. */
fun fixable(finding: Finding, skills: Set<Skill>, parts: Set<Part> = emptySet()) = finding.wifi?.id != "" && when (finding.kind) {
    Kind.Crowded -> Skill.Channel in skills || Part.Channel in parts
    Kind.Wide -> Part.Width in parts
    // ‏WEP يحتاج كلمة سر من نوع آخر، فتغييره من صفحة الراوتر.
    Kind.WeakCipher -> Part.Cipher in parts && finding.wifi?.cipher != Cipher.Wep
    Kind.Legacy -> Part.Modern in parts
    Kind.Hidden -> Part.Show in parts
    Kind.Wps -> Part.WpsOff in parts
    Kind.Open, Kind.EasyKey -> Skill.Name in skills
    Kind.FactoryLogin -> Skill.Login in skills
    Kind.Stable -> Skill.GDmt in skills
    Kind.Faster -> Skill.Modulation in skills
    else -> false
}

/** ما قاسه الهاتف من مكانه، بلا دخول إلى الراوتر. */
data class Outside(
    val points: List<AccessPoint> = emptyList(),
    val link: WifiLink? = null,
    val speed: Speed? = null,
    val second: String? = null,
)

/** يراجع إعدادات الراوتر وما حوله، ولا يذكر إلا ما قرأه فعلًا. */
object Inspect {
    fun run(state: RouterState, points: List<AccessPoint> = emptyList()): List<Finding> = audit(state, Outside(points)).findings

    fun audit(state: RouterState, out: Outside = Outside()): Audit {
        val findings = ArrayList<Finding>()
        val fine = LinkedHashSet<Kind>()
        /** bad: ‏null تعني لم نستطع القراءة. */
        fun look(kind: Kind, bad: Boolean?, value: Any? = null, wifi: RouterWifi? = null) {
            if (bad == true) findings += Finding(kind, value?.toString(), wifi) else if (bad == false) fine += kind
        }
        val inside = state.phase == Phase.Ready && state.wifi.isNotEmpty()
        val online = state.devices.count { it.online && !it.blocked }
        if (state.phase == Phase.Ready && !state.readOnly) look(Kind.FactoryLogin, state.factoryLogin)
        look(Kind.Remote, state.remote)

        for (wifi in networks(state, out)) {
            val air = out.points.filter { it.ssid == wifi.ssid }
            val around = out.points.count { it.frequency in 2400..2500 && it.ssid != wifi.ssid && it.dbm > -82 }
            val open = if (air.isEmpty()) null else air.none { it.secured }
            look(Kind.Open, open, wifi.ssid, wifi)
            if (open != true) look(Kind.WeakCipher, wifi.cipher?.let { it != Cipher.Aes }, wifi.ssid, wifi)
            look(Kind.EasyKey, wifi.password?.let { easy(it, wifi.ssid) }, wifi.ssid, wifi)
            look(Kind.Wps, wifi.wps, wifi.ssid, wifi)
            look(Kind.Legacy, wifi.legacy, wifi.ssid, wifi)
            look(Kind.Hidden, wifi.hidden, wifi.ssid, wifi)
            if (!wifi.fiveGhz) {
                if (out.points.isNotEmpty() && wifi.channel != null) {
                    val better = Tuning.betterChannel(out.points, wifi.ssid, wifi.channel)
                    look(Kind.Crowded, better != null, better, wifi)
                }
                // القناة العريضة تنفع وحدها في مكان خالٍ، وتتصادم مع الجيران في غيره. «تلقائي» يضيق وحده إن كان الازدحام قليلًا.
                val crowd = when (wifi.width) { Width.W20 -> false; Width.W40 -> around >= 2; Width.Auto -> around >= 4; null -> null }
                if (wifi.width == Width.W20 || out.points.isNotEmpty()) look(Kind.Wide, crowd, null, wifi)
            }
            if (wifi.limit != null) look(Kind.Full, wifi.limit in 1..31 && online >= wifi.limit, wifi.limit, wifi)
        }

        out.link?.let { link ->
            val faster = Tuning.fasterBand(out.points, link)
            if (out.points.isNotEmpty() && link.ssid != null) look(Kind.Band, faster != null, faster?.ssid)
            look(Kind.Far, link.dbm < -70)
        }
        state.line?.takeIf { it.up }?.let { line ->
            val margin = line.downMargin
            look(Kind.Noisy, margin?.let { it < 6 }, margin)
            // حدود TP-Link لراوترات ADSL: فوق 45 خط رديء.
            look(Kind.Long, line.downLoss?.let { it > 45 }, line.downLoss)
            if (margin != null && line.modulation != null) {
                val stable = margin < 6 && line.modulation == Modulation.Adsl2Plus
                val faster = margin >= 12 && line.modulation == Modulation.GDmt && (line.downLoss ?: 99.0) <= 35 && (line.downRate ?: 0) > 6_000
                look(if (faster) Kind.Faster else Kind.Stable, stable || faster)
            }
            if (line.maxDown != null && line.downRate != null && margin != null) {
                look(Kind.Headroom, margin >= 10 && line.maxDown - line.downRate >= 2_000 && line.maxDown >= line.downRate * 1.5, "%.0f".format(java.util.Locale.ROOT, line.maxDown / 1000.0))
            }
        }
        look(Kind.TwoRouters, if (out.link == null) null else out.second != null, out.second)
        if (out.speed?.idleMs != null && out.speed.loadedMs != null) look(Kind.Loaded, out.speed.loadedMs - out.speed.idleMs > 200)
        if (inside && state.devices.any { it.bytes != null }) hungry(state).let { look(Kind.Hungry, it != null, it?.let { device -> state.nameOf(device) ?: device.ip ?: device.mac }) }

        val list = findings.distinctBy { it.kind to it.value }
        return Audit(list, fine.filter { kind -> list.none { it.kind == kind } })
    }

    /** شبكات الراوتر ومعها ما يعلنه في الهواء. خارج الراوتر: الشبكة التي نتصل بها وحدها. */
    private fun networks(state: RouterState, out: Outside): List<RouterWifi> {
        fun air(ssid: String, five: Boolean) = out.points.filter { it.ssid == ssid && (it.frequency > 3000) == five }.maxByOrNull { it.dbm }
        if (state.phase == Phase.Ready && state.wifi.isNotEmpty()) return state.wifi.map { wifi ->
            val seen = air(wifi.ssid, wifi.fiveGhz)
            // ما قرأناه من الراوتر أصدق، والهواء يكمل الناقص.
            wifi.copy(width = wifi.width ?: seen?.width, cipher = wifi.cipher ?: seen?.cipher, legacy = wifi.legacy ?: seen?.legacy, wps = wifi.wps ?: seen?.wps)
        }
        val ssid = out.link?.ssid ?: return emptyList()
        val seen = air(ssid, out.link.frequency > 3000) ?: return emptyList()
        return listOf(RouterWifi("", ssid, seen.frequency > 3000, channel = seen.channel, width = seen.width, cipher = seen.cipher, legacy = seen.legacy, wps = seen.wps))
    }

    /** أرقام وحدها، ومنها رقم الجوال، تُخمَّن آليًا في ساعات. */
    fun easy(key: String, ssid: String): Boolean =
        (key.length <= 10 && key.all(Char::isDigit)) || key.toSet().size <= 2 || key.equals(ssid, true) || key.lowercase() in COMMON

    /** سهلة القراءة والإملاء على الضيف، وبلا أحرف تتشابه. */
    fun freshKey(random: java.util.Random = java.security.SecureRandom()): String {
        fun pick(from: String, count: Int) = String(CharArray(count) { from[random.nextInt(from.length)] })
        return pick("abcdefghjkmnpqrstuvwxyz", 4) + "-" + pick("23456789", 4) + "-" + pick("abcdefghjkmnpqrstuvwxyz", 4)
    }

    /** بلا شرطة: صفحات بعض الراوترات ترفض الرموز. */
    fun freshGate() = freshKey().replace("-", "")

    fun factory(password: String) = password.lowercase() in FACTORY

    /** جهاز واحد يأخذ أكثر من نصف استهلاك البيت. */
    private fun hungry(state: RouterState): Device? {
        val total = state.devices.sumOf { it.bytes ?: 0 }
        if (state.devices.count { (it.bytes ?: 0) > 0 } < 3 || total < 1_000_000_000) return null
        return state.devices.maxBy { it.bytes ?: 0 }.takeIf { (it.bytes ?: 0) * 2 > total && !it.blocked && it.ip != state.myIp }
    }

    /** ما يُصلح في الواي فاي دفعة واحدة لكل شبكة. */
    fun tunes(findings: List<Finding>, parts: Set<Part>): Map<RouterWifi, Tune> =
        findings.filter { it.wifi != null && it.wifi.id != "" }.groupBy { it.wifi!!.id }.values.mapNotNull { group ->
            fun has(kind: Kind, part: Part) = part in parts && group.any { it.kind == kind }
            val tune = Tune(
                channel = group.firstOrNull { it.kind == Kind.Crowded && Part.Channel in parts }?.value?.toInt(),
                width = Width.W20.takeIf { has(Kind.Wide, Part.Width) },
                cipher = Cipher.Aes.takeIf { has(Kind.WeakCipher, Part.Cipher) },
                modern = has(Kind.Legacy, Part.Modern), show = has(Kind.Hidden, Part.Show), wpsOff = has(Kind.Wps, Part.WpsOff),
            )
            if (tune == Tune()) null else group.first().wifi!! to tune
        }.toMap()

    /** هل ظهر التغيير في الراوتر؟ ما لا يكشفه لا يُحسب ضده. */
    fun took(now: RouterWifi, tune: Tune): Boolean =
        (tune.channel == null || now.channel == tune.channel) && (tune.width == null || now.width == null || now.width == tune.width) &&
            (tune.cipher == null || now.cipher == null || now.cipher == tune.cipher) && (!tune.modern || now.legacy != true) &&
            (!tune.show || now.hidden != true) && (!tune.wpsOff || now.wps != true)

    private val COMMON = setOf("password", "qwertyui", "qwerty123", "admin123", "adminadmin", "abcd1234", "a1234567", "iloveyou")
    private val FACTORY = setOf("admin", "1234", "12345", "123456", "password", "user", "root", "telecomadmin", "admintelecom")
}
