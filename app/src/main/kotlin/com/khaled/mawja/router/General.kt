package com.khaled.mawja.router

import java.io.IOException
import java.net.URI

/**
 * راوتر لا نعرف نوعه: دخل المستخدم من صفحته الأصلية، فنقرأ الصفحات نفسها التي يراها ونبحث فيها عن الشبكة والمتصلين والخط.
 * قراءة فقط: لا نكتب في راوتر لا نعرف ماذا يعني كل حقل فيه.
 */
class General(web: Web, private val start: String, private val headers: Map<String, String> = emptyMap()) : Router(web) {
    override val family = Family.Unknown
    override var skills = emptySet<Skill>()
        private set

    var pages: Map<String, String> = emptyMap()
        private set
    private var fresh = false

    /** ملفات جافاسكربت دلّتنا على الصفحات، وفيها عبارات واجهة تشبه الأسماء، فلا نقرأ منها. */
    private val texts get() = pages.filterKeys { !it.substringBefore('?').endsWith(".js", true) }.values

    /** كل إعداد فهمناه ومكانه، ليُقاد المستخدم إليه في صفحة راوتره. */
    var spots: List<Spot> = emptyList()
        private set

    override fun login(user: String, password: String): Login = Login.Failed

    /** false: لم نجد شيئًا نفهمه. */
    fun explore(): Boolean {
        pages = Explore.walk(web, start, headers)
        fresh = true
        spots = Anywhere.read(pages)
        skills = setOfNotNull(
            Skill.Settings.takeIf { spots.any { it.setting != null } },
            Skill.Devices.takeIf { Reading.devices(texts, web.host.substringBefore(':')).isNotEmpty() },
            Skill.Line.takeIf { Reading.line(texts) != null },
        )
        return skills.isNotEmpty() || spots.isNotEmpty() || Reading.wifi(texts).isNotEmpty()
    }

    /** أول قراءة من الجولة نفسها، وما بعدها جولة جديدة. تبدأ القراءة دائمًا بالشبكة. */
    override fun wifi(): List<RouterWifi> {
        if (!fresh) Explore.walk(web, start, headers).let { if (it.size > 1) pages = it else throw IOException("session ended") }
        if (!fresh) spots = Anywhere.read(pages)
        fresh = false
        return Reading.wifi(texts).map { net -> if (single) net.known() else net }
    }

    /** صفحات فتحناها في WebView وفيها القيم بعد أن وضعتها جافاسكربت: أصدق مما قرأناه خامًا. */
    fun learn(live: Map<String, String>) {
        val seen = Anywhere.read(live)
        spots = seen + spots.filter { old -> seen.none { it.what == old.what && it.five == old.five } }
        if (spots.any { it.setting != null }) skills = skills + Skill.Settings
    }

    /** شبكة واحدة: كل إعداد واي فاي يخصها. شبكتان: لا نعرف أيها لمن. */
    private val single get() = Reading.wifi(texts).size == 1 && spots.none { it.five }

    private fun RouterWifi.known(): RouterWifi {
        fun of(what: Extra) = spots.firstOrNull { it.what == what }?.value
        return copy(
            channel = of(Extra.Channel)?.toInt(), width = of(Extra.Width)?.let(Width::valueOf), cipher = of(Extra.Cipher)?.let(Cipher::valueOf),
            legacy = of(Extra.Mode)?.let { it == "legacy" }, hidden = of(Extra.Hidden)?.let { it == "on" }, wps = of(Extra.Wps)?.let { it == "on" },
        )
    }

    override fun settings(): List<Setting> = spots.mapNotNull { spot -> spot.setting?.let { if (single && it.knob <= Knob.Isolation) it.copy(wifi = "0") else it } }

    override fun devices() = Reading.devices(texts, web.host.substringBefore(':'))

    override fun line(): Line = Reading.line(texts)?.copy(modulation = spots.firstOrNull { it.what == Extra.Modulation }?.let { Modulation.valueOf(it.value) }) ?: throw RouterException("no line")
}

/** يمشي في صفحات الراوتر كما يمشي المستخدم في القائمة، ويتجنب كل ما قد يغيّر شيئًا. */
object Explore {
    private const val MOST = 90
    private const val TIME = 45_000L

    private val link = Regex("""["'(=\s]((?:https?://[^/"'\s]+)?[\w./~;=-]*\.(?:html?|asp|htm|stm|php|gch|lua|xml|js)(?:\?[\w=&.;%-]*)?)(?=["')\s>])""", RegexOption.IGNORE_CASE)
    private val danger = Regex("reboot|restart|reset|restore|default|factory|log_?out|log_?off|signout|upgrade|upload|firmware|delete|remove|clear|disconnect|erase|backup|romfile|save|apply|help", RegexOption.IGNORE_CASE)
    private val library = Regex("jquery|lang|language|help|css|chart|bootstrap|angular|vue|crypt|md5|sha|base64|aes|rsa", RegexOption.IGNORE_CASE)

    /** الصفحة تُطلب بلا أوامر: الأسئلة بعد «؟» تنفّذ أحيانًا، إلا قوالب ZTE التي تختار الصفحة بها. */
    fun safe(path: String): Boolean {
        val file = path.substringBefore('?')
        if (danger.containsMatchIn(path)) return false
        if (file.endsWith(".js", true)) return !library.containsMatchIn(file.substringAfterLast('/'))
        return '?' !in path || Regex("nextpage=|_type=menuView|_type=menuData|_tag=", RegexOption.IGNORE_CASE).containsMatchIn(path)
    }

    fun links(html: String, from: String, host: String): List<String> = link.findAll(html).mapNotNull { match ->
        runCatching {
            val url = URI(from).resolve(match.groupValues[1].trim())
            if (url.host != host) return@mapNotNull null
            url.rawPath + url.rawQuery?.let { "?$it" }.orEmpty()
        }.getOrNull()
    }.filter(::safe).distinct().toList()

    fun walk(web: Web, start: String, headers: Map<String, String>): Map<String, String> {
        val host = web.host.substringBefore(':')
        val end = System.currentTimeMillis() + TIME
        val pages = LinkedHashMap<String, String>()
        val first = ArrayDeque(listOf(start.takeIf { it.startsWith(web.base) }?.removePrefix(web.base)?.substringBefore('#')?.takeIf(::safe) ?: "/", "/").distinct())
        val known = first.toMutableSet()
        // صفحات الواي فاي والمتصلين والخط أولًا، ثم الإعدادات، ثم الباقي، قبل أن ينتهي الوقت.
        val second = ArrayDeque<String>()
        val third = ArrayDeque<String>()
        while (pages.size < MOST && System.currentTimeMillis() < end) {
            val path = first.removeFirstOrNull() ?: second.removeFirstOrNull() ?: third.removeFirstOrNull() ?: break
            val reply = try {
                web.get(path, headers, 6_000)
            } catch (_: IOException) {
                continue
            }
            if (reply.code != 200 || reply.text.isBlank()) continue
            pages[path] = reply.text
            val next = links(reply.text, reply.url, host).filter(known::add)
            next.forEach { (if (WANTED.containsMatchIn(it)) first else if (TUNABLE.containsMatchIn(it)) second else third).add(it) }
        }
        return pages
    }

    private val WANTED = Regex("wlan|wireless|wifi|wl[_-]?(?:sec|bas|cfg)|ssid|dhcp|lease|client|host|station|assoc|adsl|dsl|status|deviceinfo", RegexOption.IGNORE_CASE)
    private val TUNABLE = Regex("adv|wan|internet|ppp|mtu|lan|qos|bandw|bwm|traffic|upnp|firewall|(?:^|[/_])fw|dmz|ddos|dos|ping|secur|wmm|wps|perform|setup|home|network|menu|nav|frame|index", RegexOption.IGNORE_CASE)
}

/** يستخرج من أي صفحة ما لا يحتمل معنى آخر، ويسكت عن الباقي. */
object Reading {
    private const val MAC = """[0-9A-Fa-f]{2}(?:[:-][0-9A-Fa-f]{2}){5}"""
    private const val IP = """\d{1,3}(?:\.\d{1,3}){3}"""
    private val name = Regex("""^(?:.*[^a-z])?(?:wl|wlan|wifi|e|cur|main)?[_.]?ssid(?:[_.]?name)?[_\[\].]?\d*$""", RegexOption.IGNORE_CASE)
    /** عبارات واجهة، أو الاسم مرمّزًا أرقامًا. */
    private val label = Regex("""ssid|please|enter |input|[!?:]$|^[0-9a-f]{16,}$""", RegexOption.IGNORE_CASE)
    private val secret = Regex("""preshared|psk(?!mode|opt|type|cipher)|passphrase|wpa\w*(?:key|pass|pwd)|wl(?:an)?(?:key|pwd|pass)""", RegexOption.IGNORE_CASE)
    private val assigned = Regex("""([\w.\[\]]{2,40})\s*[=:]\s*(?:"([^"\n]{1,64})"|'([^'\n]{1,64})')""")
    private val transfer = Regex("""Transfer_meaning\(\s*'(\w+)'\s*,\s*'([^']*)'""")

    /** كل اسم وقيمة في الصفحة: حقول النماذج، ومتغيرات جافاسكربت، وقوالب ZTE القديمة. */
    private fun values(html: String): List<Pair<String, String>> =
        Forms.fields(html) +
            transfer.findAll(html).map { it.groupValues[1] to unescape(it.groupValues[2]) } +
            assigned.findAll(html.replace(Regex("<(?!/?script)[^>]+>", RegexOption.IGNORE_CASE), " ")).map { it.groupValues[1] to unescape(it.groupValues[2] + it.groupValues[3]) }

    fun wifi(pages: Collection<String>): List<RouterWifi> {
        val found = LinkedHashMap<String, String?>()
        for (page in pages) {
            val all = values(page)
            val names = all.filter { (key, value) -> name.matches(key) && "bssid" !in key.lowercase() && value.isNotBlank() && value.toByteArray().size <= 32 && !value.all(Char::isDigit) && '<' !in value && '%' !in value && !label.containsMatchIn(value) }
                .map { it.second }.distinct()
            val keys = all.filter { (key, value) -> secret.containsMatchIn(key) && value.length in 8..63 && value.toSet() != setOf('*') && ' ' !in value && '(' !in value }
                .map { it.second }.distinct()
            for (ssid in names) {
                // كلمة السر تُنسب إلى الشبكة فقط إن كانتا وحدهما في الصفحة.
                val key = keys.singleOrNull().takeIf { names.size == 1 }
                if (found[ssid] == null) found[ssid] = key ?: found[ssid]
            }
        }
        // اسم الشبكة وكلمة سرها في صفحتين: ننسبها حين لا يوجد غيرهما في الراوتر كله.
        if (found.size == 1 && found.values.single() == null) {
            val keys = pages.flatMap(::values).filter { (key, value) -> secret.containsMatchIn(key) && value.length in 8..63 && value.toSet() != setOf('*') && ' ' !in value && '(' !in value }.map { it.second }.distinct()
            found[found.keys.single()] = keys.singleOrNull()
        }
        return if (found.size > 6) emptyList() else found.entries.mapIndexed { index, (ssid, key) -> RouterWifi("$index", ssid, password = key) }
    }

    fun devices(pages: Collection<String>, router: String): List<Device> {
        val found = LinkedHashMap<String, Device>()
        fun add(cells: List<String>) {
            val mac = cells.firstOrNull { Regex(MAC).matches(it) }?.let(Router::mac) ?: return
            val ip = cells.firstOrNull { Regex(IP).matches(it) && it != router && Router.isIp(it) } ?: return
            if (mac == "00:00:00:00:00:00" || mac == "FF:FF:FF:FF:FF:FF" || ip.startsWith("0.") || ip.startsWith("255.") || !Web.isHome(ip) || cells.contains(router)) return
            val label = cells.firstOrNull { cell -> cell.any(Char::isLetter) && !Regex(MAC).matches(cell) && cell.length in 2..40 && !Regex("(?i)0x\\w+|host|end user|modify.*|edit.*|delete.*|.*byte.*|unknown|n/a|none|dhcp|manual|auto|dynamic|static|enabled?|disabled?|yes|no|up|down|br0|ethernet|wireless|wlan\\d*|lan\\d*|eth\\d*|online|active|.*\\b(day|hour|min|sec)\\w*\\b.*").matches(cell) }
            found[mac] = found[mac].let { old -> if (old?.name != null) old else Device(mac, ip, label) }
        }
        for (page in pages) {
            Forms.rows(page).forEach(::add)
            // قوائم جافاسكربت: كل سطر أو كل وحدة بين قوسين جهاز واحد.
            Regex("""["']$MAC["']""").findAll(page).forEach { match ->
                val before = page.substring((match.range.first - 160).coerceAtLeast(0), match.range.first).let { it.substring(maxOf(it.lastIndexOf('\n'), it.lastIndexOf('('), it.lastIndexOf('['), it.lastIndexOf('{')) + 1) }
                val after = page.substring(match.range.first, (match.range.last + 200).coerceAtMost(page.length)).let { text -> text.substring(0, text.indexOfFirst { it == ')' || it == ']' || it == '}' || it == '\n' }.takeIf { it > 0 } ?: text.length) }
                add(Regex("""["']([^"']*)["']""").findAll(before + after).map { it.groupValues[1].trim() }.toList())
            }
        }
        return found.values.toList()
    }

    /** هامش الضجيج والسرعة من جدول فيه عمودان: تنزيل ثم رفع. */
    fun line(pages: Collection<String>): Line? = pages.firstNotNullOfOrNull { page ->
        val rows = Forms.rows(page)
        fun pair(label: Regex): Pair<String, List<Double>>? = rows.firstOrNull { row -> label.containsMatchIn(row[0]) && row.drop(1).count { number(it) != null } == 2 }
            ?.let { row -> row[0] to row.drop(1).mapNotNull(::number) }
        val margin = pair(Regex("SNR Margin|Noise Margin", RegexOption.IGNORE_CASE)) ?: return@firstNotNullOfOrNull null
        val rate = pair(Regex("^(?:Data |Actual |Current |Line )?Rate\\b", RegexOption.IGNORE_CASE))
        val scale = if ("0.1" in margin.first) 10.0 else 1.0
        Line(
            up = (rate?.second?.get(0) ?: 0.0) > 0, downRate = rate?.second?.get(0)?.toInt(), upRate = rate?.second?.get(1)?.toInt(),
            downMargin = margin.second[0] / scale, upMargin = margin.second[1] / scale,
        ).takeIf { it.up }
    }

    private fun number(cell: String) = cell.replace(Regex("(?i)\\s*(dB|kbps|kb/s)$"), "").trim().toDoubleOrNull()
}
