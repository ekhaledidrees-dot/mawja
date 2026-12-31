package com.khaled.mawja.router

import java.io.IOException

enum class Family { HuaweiDsl, HuaweiOnt, Zte, TpLink, Trendchip, Realtek, Unknown }

/** ما يستطيعه هذا الراوتر عبر «موجة». الغائب لا يظهر في الشاشة أصلًا. */
enum class Skill { Devices, Name, Channel, Limit, Block, Reserve, Reboot, Line, Traffic, Names, Tune, Modulation, GDmt, Remote, Settings, Total, Speed, Login }

enum class Width { W20, W40, Auto }

/** Mixed: ‏AES ومعه TKIP القديم. */
enum class Cipher { Aes, Mixed, Tkip, Wep }

enum class Modulation { Auto, Adsl2Plus, Adsl2, GDmt }

/** أجزاء الواي فاي التي يعرف هذا الراوتر تغييرها. */
enum class Part { Channel, Width, Cipher, Modern, Show, WpsOff }

/** كل ما يتغير في الواي فاي دفعة واحدة، كي لا ينقطع إلا مرة. null أو false: يبقى كما هو. */
data class Tune(
    val channel: Int? = null,
    val width: Width? = null,
    val cipher: Cipher? = null,
    /** السماح بـ‏802.11n وما بعده مع إبقاء القديم. */
    val modern: Boolean = false,
    /** إظهار اسم الشبكة. */
    val show: Boolean = false,
    val wpsOff: Boolean = false,
)

data class Info(val model: String? = null, val firmware: String? = null)

data class Device(
    val mac: String,
    val ip: String? = null,
    val name: String? = null,
    val wired: Boolean? = null,
    val online: Boolean = true,
    val bytes: Long? = null,
    val blocked: Boolean = false,
    /** سقف سرعة التنزيل لهذا الجهاز بالكيلوبت. null: بلا سقف أو غير معروف. */
    val cap: Int? = null,
)

data class RouterWifi(
    val id: String,
    val ssid: String,
    val fiveGhz: Boolean = false,
    /** null: الراوتر لا يكشفها. */
    val password: String? = null,
    /** 0: تلقائي. null: غير معروفة. */
    val channel: Int? = null,
    val limit: Int? = null,
    /** ما بعد هذا: null يعني أن الراوتر لا يكشفه. */
    val width: Width? = null,
    val cipher: Cipher? = null,
    /** يعمل بلا 802.11n، فأقصاه 54 ميغابت. */
    val legacy: Boolean? = null,
    val hidden: Boolean? = null,
    val wps: Boolean? = null,
)

/** السرعات بالكيلوبت، والهامش والتوهين بالديسيبل. */
data class Line(
    val up: Boolean,
    val downRate: Int? = null,
    val upRate: Int? = null,
    val downMargin: Double? = null,
    val upMargin: Double? = null,
    val downLoss: Double? = null,
    /** أقصى ما يحتمله الخط. */
    val maxDown: Int? = null,
    val modulation: Modulation? = null,
    /** أخطاء الخط منذ آخر اتصال. */
    val crc: Long? = null,
)

sealed interface Login {
    data object Ok : Login
    data class Wrong(val left: Int? = null) : Login
    data class Locked(val seconds: Int? = null) : Login
    /** شخص آخر داخل صفحة الراوتر الآن. */
    data object Busy : Login
    data object Failed : Login
}

class RouterException(message: String) : IOException(message)

/** جلسة دخول انتهت: يدخل التطبيق من جديد مرة واحدة ثم يعيد القراءة. */
class SessionExpired : IOException("session expired")

/** كل عائلة راوترات تنفّذ ما ثبت كيف تفعله، وتترك الباقي. */
abstract class Router(protected val web: Web) {
    abstract val family: Family
    abstract val skills: Set<Skill>

    /** الرقم الذي يعني «بلا حد» في هذا الراوتر. */
    open val noLimit = 32

    abstract fun login(user: String, password: String): Login
    open fun logout() {}
    open fun info(): Info = Info()
    open fun devices(): List<Device> = no()
    open fun wifi(): List<RouterWifi> = no()

    /** null: يبقى كما هو. */
    open fun setWifi(id: String, ssid: String?, password: String?): Unit = no()
    open fun setChannel(id: String, channel: Int): Unit = no()
    open fun setLimit(id: String, limit: Int): Unit = no()
    open fun setBlocked(device: Device, blocked: Boolean): Unit = no()
    open fun reserve(mac: String, ip: String, name: String): Unit = no()
    open fun reboot(): Unit = no()
    open fun line(): Line = no()

    open val parts: Set<Part> = emptySet()
    open fun tune(id: String, change: Tune): Unit = no()
    /** الإعداد المختار، لا ما اتفق عليه الخط الآن. */
    open fun modulation(): Modulation = no()
    open fun setModulation(mode: Modulation): Unit = no()

    /** ‏Skill.Settings: كل ما نستطيع قراءته من الإعدادات. ما لا نجده أو لا نفهمه يغيب، ولا نخمّن له قيمة. */
    open fun settings(): List<Setting> = no()

    /** يكتب هذه وحدها ويبقي كل حقل آخر كما هو. كل القراءة والفحص قبل أول كتابة، وما ليس writable يرمي RouterException قبل أن يُكتب شيء. */
    open fun set(changes: List<Change>): Unit = no()

    /** ‏Skill.Total: بايتات الإنترنت (تنزيل ورفع) منذ آخر تشغيل. */
    open fun total(): Long = no()

    /** ‏Skill.Speed: سقف سرعة لجهاز واحد بالكيلوبت. null: بلا سقف. */
    open fun setSpeed(device: Device, down: Int?, up: Int?): Unit = no()

    /** ‏Skill.Login: كلمة سر لوحة الراوتر نفسها. old: التي دخلنا بها. */
    open fun setLogin(user: String, old: String, password: String): Unit = no()

    /** هل تُفتح صفحة الراوتر من الإنترنت؟ */
    open fun remote(): Boolean = no()

    /** خوادم الأسماء (DNS) التي يوزعها الراوتر على البيت الآن. فارغة: تلقائي. */
    open fun names(): List<String> = no()

    /** عنوان أو اثنان. فارغة: العودة إلى التلقائي. */
    open fun setNames(servers: List<String>): Unit = no()

    private fun no(): Nothing = throw RouterException("unsupported")

    protected fun check(ok: Boolean, what: String) {
        if (!ok) throw RouterException(what)
    }

    protected fun sane(servers: List<String>) = check(servers.size <= 2 && servers.all { isIp(it) && it != NONE }, "bad name servers")

    /** الخانة الفارغة لا تُحسب، وعنوان الراوتر وحده يعني «تلقائي»: هو من يسأل مزوّد الخدمة. */
    protected fun given(cells: List<String?>, own: String?): List<String> {
        val list = cells.map { it.orEmpty().trim() }.filter { isIp(it) && it != NONE }.distinct()
        return if (list.size == 1 && (list[0] == own || list[0] == web.host.substringBefore(':'))) emptyList() else list
    }

    companion object {
        /** خانة عنوان فارغة كما تكتبها الراوترات. */
        const val NONE = "0.0.0.0"

        fun isIp(text: String?): Boolean =
            text != null && Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(text) && text.split('.').all { it.toInt() <= 255 }

        /** العنوان الموحد: AA:BB:CC:DD:EE:FF. */
        fun mac(text: String): String? {
            val digits = text.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
            return digits.takeIf { it.length == 12 }?.uppercase()?.chunked(2)?.joinToString(":")
        }
    }
}

data class Found(val family: Family, val model: String?, val router: Router?)

/** يتعرف على الراوتر من صفحته الأولى فقط، بلا أي محاولة دخول. */
object Detect {
    fun run(web: Web): Found {
        var page = first(web)
        // بعض راوترات هواوي تعرض صفحة فيها رقم المنفذ المشفّر وحده.
        page.text.find1("""var\s+SSLPort\s*=\s*['"](\d+)""")?.toIntOrNull()?.takeIf { it > 0 && page.text.length < 3_000 }?.let {
            web.secure(it)
            page = web.get("/")
        }
        var html = page.text
        var kind = classify(web, page, html)
        // صفحة أولى فيها تحويل أو إطارات فقط: الدخول في التي بعدها.
        val seen = mutableSetOf("/")
        repeat(3) {
            if (kind.family != Family.Unknown) return@repeat
            for (next in onward(html, page.url, web.host.substringBefore(':')).filter(seen::add).take(4)) {
                val more = runCatching { web.get(next) }.getOrNull()?.takeIf { it.code == 200 || it.code == 401 } ?: continue
                html += "\n" + more.text
                if (more.code == 401) page = more
            }
            kind = classify(web, page, html)
        }
        Trace.add("family ${kind.family} model ${kind.model}")
        first = html
        return kind
    }

    /** الصفحة الأولى كما وصلت، للتقرير. */
    @Volatile
    var first = ""
        private set

    private fun onward(html: String, from: String, host: String): List<String> = listOf(
        """http-equiv\s*=\s*["']?refresh["']?[^>]*url\s*=\s*['"]?([^"'>\s]+)""",
        """location(?:\.href)?\s*=\s*["']([^"']+)["']""",
        """location\.(?:replace|assign)\(\s*["']([^"']+)["']""",
        """<i?frame[^>]*\ssrc\s*=\s*["']?([^"'>\s]+)""",
    ).flatMap { Regex(it, RegexOption.IGNORE_CASE).findAll(html).map { match -> match.groupValues[1] } }.mapNotNull { link ->
        runCatching { java.net.URI(from).resolve(link) }.getOrNull()?.takeIf { it.rawPath?.isNotEmpty() == true && (it.host == host || it.host?.any(Char::isLetter) == true) }
            ?.let { it.rawPath + it.rawQuery?.let { query -> "?$query" }.orEmpty() }
    }.filterNot { Regex("reboot|reset|restore|logout", RegexOption.IGNORE_CASE).containsMatchIn(it) }.distinct()

    private fun classify(web: Web, page: Reply, html: String): Found {
        val model = model(html, page)
        fun found(family: Family, router: Router?) = Found(family, model, router)
        return when {
            "name=\"csrf_param\"" in html -> found(Family.HuaweiDsl, HuaweiDsl(web))
            "GetRandCount.asp" in html || "GetRandCnt" in html -> found(Family.HuaweiOnt, HuaweiOnt(web))
            "Frm_Username" in html && zteSalt(web) -> found(Family.Zte, Zte(web))
            "Forms/login_security_1" in html || "uiWebLoginhidden" in html || (page.code == 401 && "RomPager" in page.header("Server").orEmpty()) ->
                found(Family.Trendchip, Trendchip(web, basic = page.code == 401))
            "usernameEncrypt" in html -> found(Family.Realtek, Realtek(web))
            tpLink(web, html) -> found(Family.TpLink, TpLink(web, html))
            else -> found(Family.Unknown, null)
        }
    }

    private fun first(web: Web): Reply = try {
        web.get("/")
    } catch (e: IOException) {
        // بعضها لا يفتح إلا مشفّرًا.
        web.secure()
        runCatching { web.get("/") }.getOrElse { throw e }
    }.let { if ("csrf_param" !in it.text && "/html/index.html" in it.text) web.get("/html/index.html") else it }

    private fun zteSalt(web: Web) =
        "ajax_response_xml_root" in runCatching { web.get(Zte.SALT).text }.getOrDefault("")

    private fun tpLink(web: Web, html: String): Boolean {
        val marks = listOf("cgi/getParm", "cgi/login", "\$.act(", "lib.js", "tpEncrypt")
        if (marks.none { it in html }) return false
        return "/cgi" in html || "/cgi" in runCatching { web.get("/js/lib.js").text }.getOrDefault("")
    }

    private fun model(html: String, page: Reply): String? {
        val text = html + " " + page.header("WWW-Authenticate").orEmpty()
        return listOf(
            """var\s+ProductName\s*=\s*['"]([^'"]+)""",
            """\b((?:TD|TL)-W[A-Z]?\d{3,4}[A-Z]{0,3})\b""",
            """\b(Archer\s+[A-Z]{1,3}\d{1,4}[a-z]?)\b""",
            """\b(ZXHN\s+[A-Z]\d{3,4}[A-Z]?)\b""",
            """\b((?:HG|DG|EG|DN|HS)\d{3,4}[A-Z]?\d?(?:\s?V\d)?)\b""",
        ).firstNotNullOfOrNull { text.find1(it) }?.trim()
            ?: html.find1("<title>([^<]{2,40})</title>")?.trim()?.takeIf { it.any(Char::isLetter) }
    }
}
