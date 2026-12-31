package com.khaled.mawja.devices

import com.khaled.mawja.devices.DeviceType.*

enum class DeviceType { Phone, Tablet, Computer, Tv, Streamer, Speaker, Printer, Camera, Console, Watch, Router, Smart, Unknown }

/** private: the phone hides its real MAC. sure: two signals agree, or the device named itself. */
data class Guess(val type: DeviceType, val maker: String? = null, val model: String? = null, val private: Boolean = false, val sure: Boolean = false)

data class Hints(
    val name: String? = null,
    /** أسماء خدمات mDNS وUPnP، ومعها [GATEWAY] و[THIS_PHONE] و[THIS_TABLET] من LanScan. */
    val services: Set<String> = emptySet(),
    val model: String? = null,
    val maker: String? = null,
    val ports: Set<Int> = emptySet(),
) {
    companion object {
        const val GATEWAY = "gateway"
        const val THIS_PHONE = "this-phone"
        const val THIS_TABLET = "this-tablet"
    }
}

/** يجمع القرائن ويزنها. قرينتان متعارضتان بالقوة نفسها: لا نعرف. */
object Identify {
    private const val NAMED = 3
    private const val LIKELY = 2
    private const val HINT = 1

    private enum class From { Name, Model, Services, Ports, Vendor }

    /** types مرتبة من الأرجح. */
    private class Clue(val from: From, val weight: Int, val types: List<DeviceType>)

    fun guess(mac: String?, name: String?, hints: Hints, vendor: (String) -> String?): Guess {
        val digits = Mac.digits(mac)
        val private = digits != null && Mac.isPrivate(digits)
        val chip = if (digits == null || private) null else vendor(digits)

        val texts = listOfNotNull(
            clean(name)?.let { From.Name to it },
            clean(hints.name)?.let { From.Name to it },
            clean(hints.model)?.let { From.Model to it },
        ).distinctBy { it.second }
        val matches = texts.mapNotNull { (from, text) -> match(from, text) }

        val named = matches.firstNotNullOfOrNull { it.rule.maker } ?: texts.firstNotNullOfOrNull { knownBrand(it.second) }
        val made = chip?.takeUnless { it in parts }?.let { shown[it] ?: it }
        val declared = brand(hints.maker) ?: "Apple".takeIf { hints.services.any { service -> service in appleOnly } || 62078 in hints.ports }
        val clash = named != null && made != null && !related(named, made)
        val maker = if (clash) null else named ?: declared ?: made
        val model = if (clash) null else clean(hints.model)?.let(::pretty) ?: matches.firstNotNullOfOrNull { it.model }

        val known = hints.services.firstNotNullOfOrNull {
            when (it) {
                Hints.GATEWAY -> Router
                Hints.THIS_PHONE -> Phone
                Hints.THIS_TABLET -> Tablet
                else -> null
            }
        }
        if (known != null) return Guess(known, maker, model, private, sure = true)

        val clues = matches.map { Clue(it.from, it.rule.weight, it.rule.types) }.toMutableList()
        hints.services.mapNotNullTo(clues) { services[it.lowercase()]?.let { (weight, types) -> Clue(From.Services, weight, types) } }
        hints.ports.mapNotNullTo(clues) { port(it, maker)?.let { (weight, types) -> Clue(From.Ports, weight, types) } }
        (kinds[chip.takeUnless { it in anywhere }] ?: kinds[declared] ?: kinds[chip])?.let { types ->
            // بطاقة من مصنع عام قد تكون داخل طابعة أو تلفاز، فهي تؤيد ولا تعارض.
            if (types != kinds[chip] || chip !in anywhere || clues.isEmpty() || clues.any { types[0] in it.types }) clues += Clue(From.Vendor, HINT, types)
        }
        if (clues.isEmpty()) return Guess(if (private) Phone else Unknown, maker, model, private)

        val (type, sure) = weigh(clues)
        return Guess(type, maker, model, private, sure && !clash)
    }

    private fun weigh(clues: List<Clue>): Pair<DeviceType, Boolean> {
        val score = clues.flatMap(Clue::types).distinct().associateWith { type -> clues.filter { type in it.types }.sumOf(Clue::weight) }
        val top = score.values.max()
        val best = score.filterValues { it == top }.keys
        val lead = clues.filter { clue -> clue.types.any(best::contains) }.sortedWith(compareBy({ -it.weight }, { it.types.size })).first()
        val type = lead.types.first(best::contains)
        val (agree, against) = clues.partition { type in it.types }
        if (against.isNotEmpty() && against.maxOf(Clue::weight) >= agree.maxOf(Clue::weight)) return Unknown to false
        // صانع لأكثر من نوع لا يثبت وحده واحدًا منها.
        if (agree.all { it.from == From.Vendor && it.types.size > 1 }) return Unknown to false
        val sure = against.isEmpty() && best.size == 1 && (agree.any { it.weight == NAMED } || agree.distinctBy(Clue::from).size > 1)
        return type to sure
    }

    // ---- الأسماء ----

    private class Rule(val types: List<DeviceType>, val maker: String?, val weight: Int, val shows: Boolean, val pattern: Regex)
    private class Match(val from: From, val rule: Rule, val model: String?)

    private const val TAIL = """(?: (?:5G|4G|NFC|Pro|Plus|Ultra|Lite|Prime|Max|Mini|FE|SE|\d{4}))*"""

    private fun rule(type: DeviceType, maker: String?, pattern: String, shows: Boolean = true) =
        Rule(listOf(type), maker, NAMED, shows, Regex(pattern, RegexOption.IGNORE_CASE))

    // تُقرأ بالترتيب: "Galaxy Tab" قبل "Galaxy". الشرطات والنقاط صارت فراغات قبل المطابقة.
    private val rules = listOf(
        rule(Watch, "Samsung", """\bgalaxy watch ?\w*|\bSM R\d{3}\w*"""),
        rule(Watch, "Apple", """\bapple watch\b|\bwatch\d+,\d+"""),
        rule(Watch, "Amazfit", """\bamazfit\b(?: \w+){0,2}"""),
        rule(Watch, null, """\bwatch\b|\bgarmin\b|\bfitbit\b""", shows = false),

        rule(Tablet, "Apple", """\bipad(?: (?:pro|air|mini)\b)?"""),
        rule(Tablet, "Samsung", """\bgalaxy tab\b(?: \w+){0,2}|\bSM [TXP]\d{3}\w*"""),
        rule(Tablet, "Xiaomi", """\b(?:redmi|xiaomi|mi) pad\b(?: \w+){0,2}"""),
        rule(Tablet, "Huawei", """\b(?:matepad|mediapad)\b(?: \w+){0,2}"""),
        rule(Tablet, "Lenovo", """\blenovo tab\b(?: \w+){0,2}"""),
        rule(Tablet, null, """\btablet\b""", shows = false),

        rule(Console, "Sony", """\bplaystation(?: ?\d)?\b|\bPS[345]\b"""),
        rule(Console, "Microsoft", """\bxbox(?: ?(?:one|series))?(?: [xs])?\b"""),
        rule(Console, "Nintendo", """\bnintendo(?: switch)?"""),

        rule(Streamer, "Google", """\bchromecast\b(?: (?:ultra|audio|hd))?|\bgoogle tv streamer\b"""),
        rule(Streamer, "Apple", """\bapple ?tv(?: 4k)?"""),
        rule(Streamer, "Amazon", """\bfire ?tv\b(?: (?:stick|cube))?"""),
        rule(Streamer, "Xiaomi", """\bmi ?box\w*|\b(?:mi|xiaomi) tv (?:box|stick)\b"""),
        rule(Streamer, "Nvidia", """\bnvidia shield\b|\bshield (?:android )?tv\b""", shows = false),
        rule(Streamer, null, """\btv ?(?:box|stick)\b""", shows = false),

        rule(Tv, "Samsung", """\b[UQ][AENG]\d{2}\w{3,}"""),
        rule(Tv, "Samsung", """\[TV\]""", shows = false),
        rule(Tv, "LG", """\[LG\]|\bLG (?:smart )?tv\b|\bwebos""", shows = false),
        rule(Tv, "Sony", """\bbravia\b(?: \w+){0,2}"""),
        rule(Tv, "Panasonic", """\bviera\b""", shows = false),
        // "تلفاز الصالة" اسم يضعه الناس للتلفاز وللجهاز الموصول به.
        Rule(listOf(Tv, Streamer), null, NAMED, false, Regex("""(?:\b|smart|android|google)tv\b""", RegexOption.IGNORE_CASE)),

        rule(Speaker, "Apple", """\bhomepod(?: mini)?\b|\baudioaccessory\d+,\d+"""),
        rule(Speaker, "Sonos", """\bsonos\b""", shows = false),
        rule(Speaker, "Google", """\bgoogle home(?: mini)?\b|\bnest (?:mini|audio|hub)\b|\bhome mini\b"""),
        rule(Speaker, "Amazon", """\becho (?:dot|show|studio|pop|plus)\b|\bamazon echo\b"""),
        rule(Speaker, null, """\bsoundbar\b|\bbose\b""", shows = false),

        rule(Printer, "HP", """\bNPI[0-9A-F]{6}\b|^HP[0-9A-F]{6,12}$""", shows = false),
        rule(Printer, "HP", """(?:color )?(?:laserjet|officejet|deskjet|photosmart|smart tank)\b(?: \w+){0,3}"""),
        rule(Printer, "Brother", """^BR[NW][0-9A-F]{6,12}$""", shows = false),
        rule(Printer, "Brother", """\b(?:DCP|MFC|HL) [A-Z]?\d{3,}\w*"""),
        rule(Printer, "Epson", """\bepson\w*""", shows = false),
        rule(Printer, "Canon", """\bcanon\w*|\bpixma\b""", shows = false),
        rule(Printer, "Ricoh", """^RNP[0-9A-F]{6,12}$""", shows = false),
        rule(Printer, "Xerox", """^XRX\w{6,}$""", shows = false),
        rule(Printer, null, """\bprinter\b|^KM(?:BT)?[0-9A-F]{6}$|\bpantum\b|\blexmark\b""", shows = false),

        rule(Router, null, """\brouter\w*|\bTL \w+|\barcher\b|\bmikrotik\b|\bopenwrt\b|\brepeater\b|\bextender\b|\bfritz\b|\bH[GS]\d{3,}\w*|\bZXHN\b|\becholife\b""", shows = false),
        rule(Camera, null, """\bipc\w*|\bip ?cam\w*|\bcamera\b|\bdoorbell\b|\bDS 2\w+|\bezviz\b|\bhikvision\b|\bdahua\b|\bimou\b|\btapo c\d+""", shows = false),
        rule(Smart, null, """^ESP ?[0-9A-F]{6}$|\besp(?:32|8266|home)\w*|\bespressif\b|\btasmota\b|\bshelly\w*|\bsonoff\b|\btuya\b|\bbroadlink\b|\byeelink\b|\broborock\b|\bdreame\b|\bvacuum\b|\bphilips hue\b|\bsmart ?plug\b""", shows = false),

        rule(Computer, "Apple", """\bmacbook(?: ?(?:pro|air))?|\bimac\b|\bmac ?(?:mini|pro|studio)\b|\bmac\d+,\d+"""),
        rule(Computer, "Samsung", """\bgalaxy book\w*"""),
        rule(Computer, "Lenovo", """\b(?:thinkpad|ideapad)\b(?: \w+){0,2}"""),
        rule(Computer, "Dell", """\b(?:latitude|inspiron)\b(?: \d+)?"""),
        rule(Computer, "HP", """\b(?:elitebook|probook)\b(?: \w+){0,2}"""),
        rule(Computer, "Asus", """\b(?:zenbook|vivobook)\b"""),
        rule(Computer, "Raspberry Pi", """\braspberry ?pi\b""", shows = false),
        rule(Computer, null, """\b(?:desktop|laptop)\b|^WIN \w{6,}$|\bPC\b|\b(?:matebook|magicbook|redmibook)\b|\bubuntu\b|\bdiskstation\b""", shows = false),

        rule(Phone, "Apple", """\biphone(?: ?(?:1|2)\d\b(?!,))?(?: (?:pro|plus|max|mini)\b)*"""),
        rule(Phone, "Samsung", """\bgalaxy(?: z)?(?: (?:note|fold|flip|[asmjfc]))? ?\d*\w*$TAIL|\bSM [A-Z]\d{3}\w*"""),
        rule(Phone, "Xiaomi", """\b(?:redmi|poco(?:phone)?)\b(?: note)?(?: [a-z]?\d+\w*)?$TAIL|\b(?:xiaomi|mi) (?:note |mix |max )?\d+\w*$TAIL|\bM2\d{3}[A-Z]\w{2,}"""),
        rule(Phone, "Huawei", """\bhuawei (?:[py]\d+\w*|(?:mate|nova|pura|enjoy) ?\w*)$TAIL"""),
        rule(Phone, "Honor", """\bhonor (?:x?\d+\w*|(?:magic|play|view) ?\w*)$TAIL"""),
        rule(Phone, "Oppo", """\boppo\b(?: \w+){0,3}|\bCPH\d{4}\b"""),
        rule(Phone, "Realme", """\brealme\b(?: \w+){0,3}|\bRMX\d{4}\b"""),
        rule(Phone, "OnePlus", """\boneplus\b(?: \w+){0,3}"""),
        rule(Phone, "Vivo", """\bvivo\b(?: \w+){0,2}"""),
        rule(Phone, "Tecno", """\btecno\b(?: \w+){0,3}"""),
        rule(Phone, "Infinix", """\binfinix\b(?: \w+){0,3}"""),
        rule(Phone, "itel", """\bitel\b(?: \w+){0,2}"""),
        rule(Phone, "Motorola", """\bmoto(?:rola)? \w+(?: \w+){0,2}"""),
        rule(Phone, "Nokia", """\bnokia [a-z]?\d+\w*(?: \w+)?"""),
        rule(Phone, "Google", """\bpixel (?:\d\w*|fold)$TAIL"""),
        rule(Phone, "Sony", """\bxperia\b(?: \w+){0,3}"""),
        // الاسم الذي يضعه أندرويد لنفسه، ويضعه لكل ما يعمل به.
        Rule(listOf(Phone, Tablet, Tv, Streamer), null, LIKELY, false, Regex("""^android(?: ?\w{4,})?(?: \d+)?$""", RegexOption.IGNORE_CASE)),
    )

    private val separators = Regex("[_.-]")
    private val code = Regex("[A-Z]{2,4}-\\w+")

    private fun match(from: From, text: String): Match? {
        // الطول لا يتغير، فمواضع المطابقة صالحة في النص الأصلي.
        val flat = text.replace(separators, " ")
        val (rule, found) = rules.firstNotNullOfOrNull { rule -> rule.pattern.find(flat)?.let { rule to it } } ?: return null
        return Match(from, rule, if (rule.shows) pretty(text.substring(found.range)) else null)
    }

    private val appleCode = Regex("""([A-Za-z]+)\d+,\d+""")
    private val appleNames = mapOf(
        "AppleTV" to "Apple TV", "AudioAccessory" to "HomePod", "MacBookPro" to "MacBook Pro", "MacBookAir" to "MacBook Air",
        "Macmini" to "Mac mini", "MacPro" to "Mac Pro", "Watch" to "Apple Watch", "iMacPro" to "iMac Pro",
    )
    private val board = Regex("""[A-Z]\d+[A-Za-z]{0,2}AP""")

    /** "iPhone13,2" رقم داخلي وليس iPhone 13، فنعرض النوع وحده. */
    private fun pretty(model: String): String? {
        if (board.matches(model)) return null
        appleCode.matchEntire(model)?.let { return appleNames[it.groupValues[1]] ?: it.groupValues[1] }
        return (if (code.matches(model)) model else model.replace('_', ' ').replace('-', ' ')).trim().ifEmpty { null }
    }

    // ---- الخدمات والمنافذ ----

    private val appleOnly = setOf("_companion-link", "_apple-mobdev2")

    private val services: Map<String, Pair<Int, List<DeviceType>>> = mapOf(
        "_ipp" to (LIKELY to listOf(Printer)),
        "_ipps" to (LIKELY to listOf(Printer)),
        "_printer" to (LIKELY to listOf(Printer)),
        "_pdl-datastream" to (LIKELY to listOf(Printer)),
        "_googlecast" to (LIKELY to listOf(Streamer, Tv, Speaker)),
        "_androidtvremote2" to (LIKELY to listOf(Tv, Streamer)),
        "_amzn-wplay" to (LIKELY to listOf(Streamer, Tv)),
        "_apple-mobdev2" to (LIKELY to listOf(Phone, Tablet)),
        "_sonos" to (NAMED to listOf(Speaker)),
        "_airplay" to (HINT to listOf(Tv, Streamer, Speaker, Computer)),
        "_raop" to (HINT to listOf(Speaker, Streamer, Tv, Computer)),
        "_spotify-connect" to (HINT to listOf(Speaker, Tv, Streamer, Console, Computer)),
        "_hap" to (HINT to listOf(Smart, Camera, Tv, Speaker, Streamer)),
        "_workstation" to (HINT to listOf(Computer)),
        "_smb" to (HINT to listOf(Computer, Printer, Router)),
        "upnp:mediarenderer" to (HINT to listOf(Tv, Speaker, Streamer, Console, Computer)),
        "upnp:internetgatewaydevice" to (LIKELY to listOf(Router)),
        "upnp:wfadevice" to (HINT to listOf(Router)),
        "upnp:printer" to (LIKELY to listOf(Printer)),
        "upnp:zoneplayer" to (NAMED to listOf(Speaker)),
    )

    private fun port(number: Int, maker: String?): Pair<Int, List<DeviceType>>? = when (number) {
        62078 -> LIKELY to listOf(Phone, Tablet)
        8008, 8009 -> HINT to listOf(Streamer, Tv, Speaker)
        9100 -> LIKELY to listOf(Printer)
        631 -> HINT to listOf(Printer, Computer)
        554 -> LIKELY to listOf(Camera)
        445 -> HINT to listOf(Computer, Printer, Router)
        3389 -> LIKELY to listOf(Computer)
        7000 -> HINT to listOf(Tv, Streamer, Speaker, Computer)
        // منافذ يستعملها أي برنامج، ولا تدل على تلفاز إلا عند صانعه.
        8001, 8002 -> (NAMED to listOf(Tv)).takeIf { maker == "Samsung" }
        3000, 3001 -> (NAMED to listOf(Tv)).takeIf { maker == "LG" }
        else -> null
    }

    // ---- الصانعون ----

    /** ما يصنعه كل اسم في vendors.txt. الغائب عنها يصنع كل شيء، مثل سامسونج وهواوي وشاومي. */
    internal val kinds: Map<String, List<DeviceType>> = listOf(
        listOf(Phone) to "Honor,Oppo,Realme,OnePlus,Vivo,Tecno,Infinix,itel,HMD,Motorola,HTC,Meizu,Nothing,Fairphone,Doogee,Alcatel,Nubia",
        listOf(Router, Phone) to "ZTE,Nokia",
        listOf(Computer) to "Intel,AzureWave,Liteon,Hon Hai,Realtek,Dell,Acer,MSI,Gigabyte,ASRock,Compal,Quanta,Wistron,Pegatron,LCFC,ECS,Clevo,Fujitsu,Raspberry Pi,Synology,QNAP",
        listOf(Computer, Printer) to "HP",
        listOf(Computer, Router) to "Asus",
        listOf(Computer, Console) to "Microsoft",
        listOf(Computer, Tv) to "Toshiba",
        listOf(Streamer, Computer) to "Nvidia",
        listOf(Tv) to "TCL,Hisense,Skyworth,Changhong,Konka,Vizio,Vestel,Philips TV",
        listOf(Streamer, Tv) to "Roku,Humax",
        listOf(Speaker, Streamer, Tablet) to "Amazon",
        listOf(Speaker) to "Sonos,Bose",
        listOf(Console) to "PlayStation,Nintendo",
        listOf(Watch) to "Garmin,Fitbit,Amazfit",
        listOf(Printer) to "Brother,Canon,Epson,Lexmark,Kyocera,Ricoh,Xerox,Konica Minolta,Pantum",
        listOf(Camera) to "Hikvision,Ezviz,Dahua,Uniview,Reolink,Wyze,Arlo,Ring,Blink,Axis,Tiandy,Jovision",
        listOf(Smart) to "Tuya,Espressif,Shelly,BroadLink,Meross,Philips Hue,WiZ,Aqara,Midea,Gree,Haier,Roborock,Dreame,iRobot,Dyson",
        listOf(Router) to "TP-Link,Tenda,D-Link,MikroTik,Ubiquiti,Netgear,Linksys,Belkin,Mercusys,Fast,Totolink,Zyxel,Arcadyan,Sagemcom,Technicolor,Fritz,DrayTek,Cudy,Netis,Ruijie,H3C,FiberHome,Buffalo,Edimax,Sercomm,Gongjin,Askey,Eero",
    ).flatMap { (types, names) -> names.split(',').map { it to types } }.toMap()

    /** يصنعون القطعة لا الجهاز، فذكرهم للمستخدم يضلّله. */
    private val parts = setOf("Intel", "AzureWave", "Liteon", "Hon Hai", "Realtek", "Compal", "Quanta", "Wistron", "Pegatron", "LCFC", "ECS", "Espressif", "Sercomm", "Gongjin", "Askey")
    private val anywhere = setOf("AzureWave", "Liteon", "Hon Hai", "Realtek", "Compal", "Quanta", "Wistron", "Pegatron")

    private val shown = mapOf("PlayStation" to "Sony", "HMD" to "Nokia", "Philips TV" to "Philips", "Philips Hue" to "Philips")

    private val families = listOf(
        setOf("Huawei", "Honor"), setOf("Oppo", "OnePlus", "Realme"), setOf("Tecno", "Infinix", "itel"),
        setOf("Lenovo", "Motorola"), setOf("Nokia", "Microsoft"), setOf("ZTE", "Nubia"), setOf("TCL", "Alcatel"),
    )

    private fun related(one: String, other: String) = one == other || families.any { one in it && other in it }

    /** أسماء هي كلمات عادية أيضًا، فلا تُستنتج من اسم كتبه الناس. */
    private val words = setOf("Fast", "Ring", "Nothing", "Blink", "Axis", "ECS")

    private val brands by lazy {
        (listOf("Samsung", "Apple", "Xiaomi", "Huawei", "Google", "LG", "Sony", "Sharp", "Panasonic", "Lenovo", "Philips") + (kinds.keys - parts - words - shown.keys))
            .map { it to Regex("\\b${Regex.escape(it)}\\b", RegexOption.IGNORE_CASE) }
    }

    private fun knownBrand(text: String): String? = brands.firstOrNull { it.second.containsMatchIn(text.replace('_', ' ')) }?.first

    /** "Samsung Electronics Co., Ltd." تصبح Samsung، وما لا نعرفه يبقى كما كتبه الجهاز. */
    private fun brand(maker: String?): String? =
        clean(maker)?.let { text -> if (text.startsWith("Hewlett", ignoreCase = true)) "HP" else knownBrand(text) ?: text }
}
