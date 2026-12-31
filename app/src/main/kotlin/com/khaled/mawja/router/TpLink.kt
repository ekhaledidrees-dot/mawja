package com.khaled.mawja.router

import com.khaled.mawja.router.Cipher as Safety
import java.io.IOException
import java.math.BigInteger
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * راوترات TP-Link بواجهة cgi: ‏TD-W9960 وTD-W9970 وTD-W8968 وArcher VR وTL-WR841N/840N الحديثة.
 * ثلاث طرق دخول للنموذج نفسه بحسب إصدار البرنامج، والبيانات واحدة.
 * أسماء الحقول من مشروع bawaba ‏(MIT، ‏© 2026 Mohamed Gado) ومن وثائق مشاريع عامة أخرى.
 */
class TpLink(web: Web, private val page: String) : Router(web) {
    override val family = Family.TpLink
    private val able = setOf(
        Skill.Devices, Skill.Name, Skill.Channel, Skill.Reserve, Skill.Reboot, Skill.Line, Skill.Traffic, Skill.Names,
        Skill.Tune, Skill.Modulation, Skill.Remote, Skill.Settings, Skill.Block, Skill.Speed,
    )

    /** تغيير كلمة سر اللوحة رأينا صفحته في الواجهة القديمة وحدها، وترميز خاطئ في غيرها يحجب صاحب الراوتر عنه. */
    override val skills get() = if (session == null && NEWER.none { it in page }) able + Skill.Login else able


    /** تغيير التشفير يعيد كلمة السر معه: إن أخفاها الراوتر فلا نعرضه. */
    private var masked = false
    override val parts get() = Part.entries.filterNot { masked && it == Part.Cipher }.toSet()

    private class Act(val type: Int, val oid: String, val attributes: List<String> = emptyList(), val stack: String = ZERO, val parent: String = ZERO)

    /** aes فارغ: الواجهة بلا تشفير. */
    private class Session(val key: String, val iv: String, val hash: String, val n: BigInteger, val e: BigInteger, val seq: Long, val encrypted: Boolean) {
        var token: String? = null
    }

    private var session: Session? = null

    override fun login(user: String, password: String): Login {
        web.cookies.clear()
        val name = user.ifEmpty { "admin" }
        val inside = web.post("/cgi/getGDPRParm", "", PLAIN).text
        val keys = if ("nn=" in inside) inside else runCatching { web.post("/cgi/getParm", "", PLAIN).text }.getOrDefault("")
        fun value(name: String) = keys.find1("""\b$name\s*=\s*"([0-9a-fA-F]+)"""")
        val n = value("nn")
        val e = value("ee")
        if (n == null || e == null) return basic(name, password)
        val seq = value("seq")?.toLongOrNull()
        val encrypted = seq != null && ("cgi_gdpr" in page || "getGDPRParm" in page || "nn=" in inside || "tpEncrypt" in page)
        val now = Session(digits(), digits(), md5(name + password), BigInteger(n, 16), BigInteger(e, 16), seq ?: 0, encrypted)
        session = now
        val secret = Base64.getEncoder().encodeToString(password.toByteArray())
        val answer = if (encrypted && "nn=" !in inside && Regex("TD-W\\d").containsMatchIn(page)) {
            // ‏TD-W9960: بيانات الدخول في العنوان نفسه، والجواب بلا تشفير.
            val data = Base64.getEncoder().encodeToString(aes(Cipher.ENCRYPT_MODE, now, "$name\n$password".toByteArray()))
            val sign = sign("key=${now.key}&iv=${now.iv}&h=${now.hash}&s=${now.seq + data.length}", now)
            web.post("/cgi/login?data=${Web.enc(data)}&sign=$sign&Action=1&LoginStatus=0&isMobile=0", "", PLAIN).text
        } else if (!encrypted) {
            val u = pad(name.toByteArray(), now)
            val p = pad(secret.toByteArray(), now)
            web.post("/cgi/login?UserName=$u&Passwd=$p&Action=1&LoginStatus=0", "", PLAIN).text
        } else {
            // عائلة VR ترمّز كلمة السر داخل التشفير، وعائلة WR841N ترسلها كما هي داخله.
            val attributes = if ("nn=" in inside) listOf("UserName=$name", "Passwd=$secret") else listOf("username=$name", "password=$password")
            send(encode(listOf(Act(CGI, "/cgi/login", attributes))), first = true)
        }
        val code = answer.find1("""\$\.ret=(\d+)""")?.toIntOrNull()
        if (code != 0) {
            session = null
            val wait = answer.find1("""currForbidTime=(\d+)""")?.toIntOrNull() ?: 0
            val tries = answer.find1("""currAuthTimes=(\d+)""")?.toIntOrNull() ?: 0
            return when {
                wait > 0 || tries >= 5 -> Login.Locked(wait.takeIf { it > 0 })
                code == null -> Login.Failed
                else -> Login.Wrong((5 - tries).takeIf { tries > 0 })
            }
        }
        now.token = web.get("/").text.find1("""var\s+token\s*=\s*"([^"]+)"""")
        return Login.Ok
    }

    /** البرامج الأقدم: كلمة السر في ملف تعريف الارتباط مع كل طلب. */
    private fun basic(user: String, password: String): Login {
        session = null
        web.cookies["Authorization"] = "Basic " + base64("$user:$password")
        return try {
            acts(listOf(Act(GET, "IGD_DEV_INFO", listOf("modelName"))))
            Login.Ok
        } catch (_: SessionExpired) {
            web.cookies.clear()
            Login.Wrong()
        }
    }

    override fun logout() {
        if (session == null) return
        acts(listOf(Act(CGI, "/cgi/logout")))
        session = null
    }

    override fun info(): Info = one(Act(GET, "IGD_DEV_INFO", listOf("modelName", "softwareVersion"))).firstOrNull()
        .let { Info(it?.get("modelname"), it?.get("softwareversion")) }

    override fun devices(): List<Device> {
        val traffic = runCatching { traffic() }.getOrDefault(emptyMap())
        val blocked = runCatching { wall().blocked() }.getOrDefault(emptySet())
        val caps = runCatching { caps() }.getOrDefault(emptyMap())
        val list = one(Act(LIST, "LAN_HOST_ENTRY", listOf("IPAddress", "MACAddress", "hostName", "X_TP_ConnType", "active"))).mapNotNull { row ->
            val mac = mac(row["macaddress"].orEmpty()) ?: return@mapNotNull null
            Device(
                mac, row["ipaddress"], row["hostname"]?.ifBlank { null },
                wired = row["x_tp_conntype"]?.let { it == "0" }, online = row["active"] != "0", bytes = traffic[mac],
                blocked = mac in blocked, cap = caps[number(row["ipaddress"])],
            )
        }
        // الممنوع الغائب يبقى في القائمة، وإلا لما أمكن السماح له.
        return list + (blocked - list.map { it.mac }.toSet()).map { Device(it, online = false, blocked = true) }
    }

    /** عداد الراوتر نفسه لكل جهاز. يعمل إن كانت «الإحصاءات» مفعّلة فيه، ونفعّلها عند أول طلب. */
    private fun traffic(): Map<String, Long> {
        val config = one(Act(GET, "STAT_CFG")).firstOrNull() ?: return emptyMap()
        if (config["enable"] == "0") acts(listOf(Act(SET, "STAT_CFG", listOf("Enable=1"))))
        return one(Act(LIST, "STAT_ENTRY")).mapNotNull { row ->
            val mac = mac(row["macaddress"].orEmpty()) ?: return@mapNotNull null
            val total = row["totalbytes"]?.toLongOrNull()
                ?: ((row["totalbytesrx"]?.toLongOrNull() ?: return@mapNotNull null) + (row["totalbytestx"]?.toLongOrNull() ?: 0))
            mac to total
        }.toMap()
    }

    private fun networks() = one(
        Act(
            LIST, "LAN_WLAN",
            listOf(
                "SSID", "Enable", "X_TP_Band", "BeaconType", "X_TP_PreSharedKey", "AutoChannelEnable", "Channel", "WPAAuthenticationMode", "WPAEncryptionModes",
                "IEEE11iAuthenticationMode", "IEEE11iEncryptionModes", "WPA3AuthenticationMode", "WPA3EncryptionModes", "X_TP_GroupKeyUpdateInterval",
                "BasicEncryptionModes", "Standard", "X_TP_Bandwidth", "SSIDAdvertisementEnabled",
            ),
        ),
    ).filter { !it["ssid"].isNullOrEmpty() }

    override fun wifi() = networks().filter { it["enable"] != "0" }.map { row ->
        RouterWifi(
            id = row.getValue(STACK), ssid = row.getValue("ssid"),
            fiveGhz = row["x_tp_band"]?.startsWith("5") ?: (row.getValue(STACK).split(",").getOrNull(1) == "2"),
            password = key(row),
            channel = if (row["autochannelenable"] == "1") 0 else row["channel"]?.toIntOrNull(),
            width = WIDTHS[row["x_tp_bandwidth"]], cipher = safety(row),
            legacy = row["standard"].let { if (it in OLD) true else if (it in NEW) false else null },
            hidden = flag(row["ssidadvertisementenabled"])?.not(),
            wps = runCatching { wps(row.getValue(STACK)) }.getOrNull(),
        )
    }.also { list -> masked = list.any { it.password == null && it.cipher != null && it.cipher != Safety.Wep } }

    private fun key(row: Map<String, String>) = row["x_tp_presharedkey"]?.takeUnless { it.isEmpty() || it.all { c -> c == '*' } }

    private fun flag(text: String?) = when (text) { "1" -> true; "0" -> false; else -> null }

    private fun wps(id: String) = flag(one(Act(GET, "LAN_WLAN_WPS", listOf("Enable"), stack = id)).firstOrNull()?.get("enable"))

    private fun safety(row: Map<String, String>): Safety? = when (row["beacontype"]) {
        "Basic" -> cipherOf(row["basicencryptionmodes"])
        "WPA" -> cipherOf(row["wpaencryptionmodes"])
        "11i" -> cipherOf(row["ieee11iencryptionmodes"])
        "WPAand11i" -> cipherOf(row["wpaencryptionmodes"], row["ieee11iencryptionmodes"])
        else -> null
    }

    /** الأسماء والقيم من صفحتي الراوتر wirelessSettings وwps نفسيهما. والراوتر يترك ما لا يُذكر كما هو. */
    override fun tune(id: String, change: Tune) {
        val row = networks().firstOrNull { it[STACK] == id } ?: throw RouterException("no network")
        fun now(name: String) = row[name.lowercase()]?.takeIf(String::isNotEmpty) ?: throw RouterException("unreadable $name")
        val set = ArrayList<String>()
        change.channel?.let { set += channel(it) }
        if (change.width != null || change.modern) {
            check(change.width == null || change.width == Width.W20, "width")
            val mode = now("Standard")
            check(!change.modern || mode in OLD || mode in NEW, "mode $mode")
            val width = now("X_TP_Bandwidth")
            // الصفحة ترسل النمط والعرض معًا. ‏n عندها تعني b/g/n معًا، وan تعني a/n.
            set += "Standard=" + if (change.modern && mode in OLD) (if (mode == "a") "an" else "n") else mode
            set += "X_TP_Bandwidth=" + if (change.width == null) width else "20M"
        }
        if (change.cipher != null && change.cipher != safety(row)) {
            check(change.cipher == Safety.Aes, "cipher")
            val auth = when (now("BeaconType")) {
                "WPA" -> listOf("WPA")
                "11i" -> listOf("IEEE11i")
                "WPAand11i" -> listOf("WPA", "IEEE11i")
                else -> throw RouterException("no wpa")
            }
            check(auth.all { now("${it}AuthenticationMode") == PSK }, "not a password network")
            set += "BeaconType=${now("BeaconType")}"
            listOf("WPA", "IEEE11i").forEach { set += listOf("${it}AuthenticationMode=$PSK", "${it}EncryptionModes=AESEncryption") }
            set += "X_TP_PreSharedKey=" + (key(row) ?: throw RouterException("masked password"))
        }
        if (change.show) set += "SSIDAdvertisementEnabled=1"
        if (change.wpsOff) check(wps(id) != null, "unreadable wps")
        val acts = listOfNotNull(
            if (set.isEmpty()) null else Act(SET, "LAN_WLAN", set, stack = id),
            if (change.wpsOff) Act(SET, "LAN_WLAN_WPS", listOf("Enable=0"), stack = id) else null,
        )
        if (acts.isNotEmpty()) acts(acts)
    }

    override fun setWifi(id: String, ssid: String?, password: String?) {
        val row = networks().firstOrNull { it[STACK] == id } ?: throw RouterException("no network")
        val set = ArrayList<String>()
        if (ssid != null) set += "SSID=$ssid"
        if (password != null) {
            // الراوتر لا يقبل كلمة السر إلا مع نوع الحماية المستعمل الآن.
            val prefixes = when (row["beacontype"]) {
                "WPA" -> listOf("WPA")
                "11i" -> listOf("IEEE11i")
                "WPAand11i" -> listOf("WPA", "IEEE11i")
                "WPA3" -> listOf("WPA3")
                "WPA3and11i" -> listOf("WPA3", "IEEE11i")
                else -> throw RouterException("open network")
            }
            set += "BeaconType=${row["beacontype"]}"
            (prefixes.flatMap { listOf("${it}AuthenticationMode", "${it}EncryptionModes") } + "X_TP_GroupKeyUpdateInterval")
                .forEach { name -> row[name.lowercase()]?.takeIf(String::isNotEmpty)?.let { set += "$name=$it" } }
            set += "X_TP_PreSharedKey=$password"
        }
        acts(listOf(Act(SET, "LAN_WLAN", set, stack = id)))
    }

    override fun setChannel(id: String, channel: Int) {
        acts(listOf(Act(SET, "LAN_WLAN", channel(channel), stack = id)))
    }

    private fun channel(channel: Int) = if (channel == 0) listOf("AutoChannelEnable=1") else listOf("AutoChannelEnable=0", "Channel=$channel")

    override fun reserve(mac: String, ip: String, name: String) {
        val old = one(Act(LIST, "LAN_DHCP_STATIC_ADDR", listOf("chaddr", "yiaddr", "enable"))).filter { mac(it["chaddr"].orEmpty()) == mac || it["yiaddr"] == ip }
        old.forEach { acts(listOf(Act(DELETE, "LAN_DHCP_STATIC_ADDR", stack = it.getValue(STACK)))) }
        acts(listOf(Act(ADD, "LAN_DHCP_STATIC_ADDR", listOf("chaddr=$mac", "yiaddr=$ip", "enable=1"), parent = BRIDGE)))
    }

    private fun lan(): Map<String, String> {
        val row = one(Act(GET, "LAN_HOST_CFG", stack = BRIDGE)).firstOrNull().orEmpty()
        check(
            isIp(row["minaddress"]) && isIp(row["maxaddress"]) && row["dhcpleasetime"]?.toIntOrNull() != null && "iprouters" in row && "dnsservers" in row,
            "unreadable lan",
        )
        check(row["dhcpserverenable"] == "1" && row["dhcprelay"] != "1", "dhcp off")
        return row
    }

    override fun names(): List<String> = lan().let { given(it["dnsservers"].orEmpty().split(','), it["iprouters"]) }

    override fun setNames(servers: List<String>) {
        sane(servers)
        acts(listOf(home(lan(), "DNSServers" to "${servers.getOrNull(0) ?: NONE},${servers.getOrNull(1) ?: NONE}")))
    }

    /** صفحة الراوتر ترسل هذه الحقول معًا، والفارغ منها لا يُذكر فيبقى كما هو. */
    private fun home(row: Map<String, String>, vararg changes: Pair<String, String>): Act {
        val names = listOf("DHCPServerEnable", "DHCPRelay", "minAddress", "maxAddress", "IPRouters", "DHCPLeaseTime", "domainName", "DNSServers")
        return Act(SET, "LAN_HOST_CFG", names.mapNotNull { name -> (changes.toMap()[name] ?: row[name.lowercase()])?.takeIf(String::isNotEmpty)?.let { "$name=$it" } }, stack = BRIDGE)
    }

    override fun reboot() {
        acts(listOf(Act(OPERATION, "ACT_REBOOT")))
    }

    override fun line(): Line {
        val row = one(Act(LIST, "WAN_DSL_INTF_CFG")).firstOrNull() ?: throw RouterException("no line")
        fun db(name: String) = row[name]?.toDoubleOrNull()?.div(10)
        val errors = runCatching { one(Act(LIST, "WAN_DSL_INTF_STATS_TOTAL", listOf("CRCErrors"), stack = row.getValue(STACK))).firstOrNull() }.getOrNull()
        return Line(
            up = row["status"].equals("Up", ignoreCase = true),
            downRate = row["downstreamcurrrate"]?.toIntOrNull(), upRate = row["upstreamcurrrate"]?.toIntOrNull(),
            downMargin = db("downstreamnoisemargin"), upMargin = db("upstreamnoisemargin"), downLoss = db("downstreamattenuation"),
            maxDown = row["downstreammaxrate"]?.toIntOrNull()?.takeIf { it > 0 }, modulation = modulationOf(row["modulationtype"]),
            crc = errors?.get("crcerrors")?.toLongOrNull(),
        )
    }

    /** ‏«تلقائي» و‎+ADSL2 وحدهما: لم نجد كيف يكتب الراوتر الباقي، وقيمة خاطئة تقطع الخط. */
    override fun setModulation(mode: Modulation) {
        val next = when (mode) {
            Modulation.Auto -> "Multimode"
            Modulation.Adsl2Plus -> "ADSL_2plus"
            else -> throw RouterException("unknown modulation")
        }
        val row = one(Act(LIST, "WAN_DSL_INTF_CFG")).firstOrNull() ?: throw RouterException("no line")
        val (on, now, annex) = listOf("enable", "x_tp_adslmodulationcfg", "x_tp_annextype")
            .map { name -> row[name]?.takeIf(String::isNotEmpty) ?: throw RouterException("unreadable $name") }
        // خط VDSL له قيمة وحده، وكل ما نكتبه هنا يقطعه.
        check("VDSL" !in (now + row["modulationtype"]).uppercase(), "vdsl line")
        check(mode == Modulation.Auto || modulationOf(row["modulationtype"]) != null, "unknown line")
        if (now == next) return
        acts(listOf(Act(SET, "WAN_DSL_INTF_CFG", listOf("Enable=$on", "X_TP_AdslModulationCfg=$next", "X_TP_AnnexType=$annex"), stack = row.getValue(STACK))))
    }

    override fun remote(): Boolean {
        val row = one(Act(GET, "HTTP_CFG")).firstOrNull().orEmpty()
        val doors = listOf("httpremoteenabled", "httpsremoteenabled").mapNotNull { flag(row[it]) }
        check(doors.isNotEmpty(), "unreadable remote")
        return true in doors
    }

    // ---- الإعدادات. الأسماء والحدود من صفحات الراوتر نفسه: sysconf وwirelessSettings وethWan وddos وdmz وupnp وstat وdhcpEdit وtrafficCtrl.

    /** كل مجموعة كائن أو كائنان في الراوتر: تعطّل واحدة لا يُضيع غيرها. */
    private val groups: List<Pair<Set<Knob>, () -> List<Setting>>> = listOf(
        AIR.keys to ::airNow,
        setOf(Knob.Power) to ::powerNow,
        setOf(Knob.Mtu, Knob.Dial, Knob.Firewall) to ::wanNow,
        setOf(Knob.Cap) to ::capNow,
        setOf(Knob.Bitswap, Knob.Sra) to ::dslNow,
        setOf(Knob.Pool, Knob.Lease) to ::homeNow,
        setOf(Knob.Upnp) to { switch(Knob.Upnp, "UPNP_CFG") },
        setOf(Knob.Statistics) to { switch(Knob.Statistics, "STAT_CFG") },
        setOf(Knob.Dmz) to ::dmzNow,
        setOf(Knob.Ping) to ::pingNow,
        setOf(Knob.Uptime) to { listOfNotNull(get("IGD_DEV_INFO", "upTime")["uptime"]?.toLongOrNull()?.let { Setting(Knob.Uptime, "$it") }) },
    )

    override fun settings(): List<Setting> {
        var expired: SessionExpired? = null
        val list = groups.flatMap { (_, read) ->
            try {
                read()
            } catch (e: IOException) {
                if (e is SessionExpired) expired = e
                emptyList()
            }
        }
        if (list.isEmpty()) expired?.let { throw it }
        return list
    }

    override fun set(changes: List<Change>) {
        val knobs = changes.map { it.knob }.toSet()
        val now = groups.filter { (mine, _) -> mine.any { it in knobs } }.flatMap { (_, read) -> read() }
        val need = changes.filter { change ->
            val setting = now.firstOrNull { it.knob == change.knob && it.wifi == change.wifi } ?: throw RouterException("no ${change.knob}")
            check(setting.accepts(change.value), "refused ${change.knob}")
            setting.value != change.value
        }
        check(need.distinctBy { it.knob to it.wifi }.size == need.size, "twice")
        fun next(knob: Knob) = need.firstOrNull { it.knob == knob }?.value
        val acts = ArrayList<Act>()
        next(Knob.Statistics)?.let { acts += Act(SET, "STAT_CFG", listOf("Enable=${bit(it)}")) }
        next(Knob.Upnp)?.let { acts += Act(SET, "UPNP_CFG", listOf("Enable=${bit(it)}")) }
        next(Knob.Dmz)?.let { ip ->
            val old = get("DMZ_HOST_CFG")["ipaddress"]?.takeIf(::isIp) ?: NONE
            acts += Act(SET, "DMZ_HOST_CFG", if (ip == OFF) listOf("enable=0", "IPAddress=$old") else listOf("enable=1", "IPAddress=$ip"))
        }
        next(Knob.Ping)?.let { ping ->
            val row = get("DDOS_CFG")
            val same = listOf("enableIcmpFilter", "icmpThreshold", "enableUdpFilter", "udpThreshold", "enableSynFilter", "synThreshold", "forbidLanPing")
                .mapNotNull { name -> row[name.lowercase()]?.takeIf(String::isNotEmpty)?.let { "$name=$it" } }
            acts += Act(SET, "DDOS_CFG", same + "forbidWanPing=${if (ping == OFF) 1 else 0}")
        }
        next(Knob.Cap)?.let { cap ->
            // إطفاء المتحكم يلغي سقوف الأجهزة معه.
            if (cap == OFF) check(rules().none { it["enable"] != "0" }, "device caps")
            acts += if (cap == OFF) Act(SET, "TC", listOf("enable=0")) else control(get("TC"), down = cap.toInt())
        }
        if (Knob.Pool in knobs || Knob.Lease in knobs) {
            val row = lan()
            val fields = listOfNotNull(
                next(Knob.Pool)?.let { "maxAddress" to address(number(row["minaddress"])!! + it.toInt() - 1) },
                next(Knob.Lease)?.let { "DHCPLeaseTime" to it },
            )
            if (fields.isNotEmpty()) acts += home(row, *fields.toTypedArray())
        }
        val wan = ArrayList<String>()
        next(Knob.Firewall)?.let { wan += "X_TP_FirewallEnabled=${bit(it)}" }
        if (wan.isNotEmpty() || Knob.Mtu in knobs || Knob.Dial in knobs) {
            val (oid, row) = wan()
            next(Knob.Dial)?.let { dial ->
                wan += "connectionTrigger=" + DIALS.entries.first { it.value == dial }.key
                // الصفحة ترسل المهلة مع غير الدائم.
                if (dial != "always") wan += "idleDisconnectTime=" + (row["idledisconnecttime"]?.toIntOrNull() ?: throw RouterException("unreadable idle"))
            }
            next(Knob.Mtu)?.let { wan += (if (oid == PPP) "maxMRUSize=" else "maxMTUSize=") + it }
            if (wan.isNotEmpty()) acts += Act(SET, oid, wan, stack = row.getValue(STACK))
        }
        // الواي فاي أخيرًا: قد يقطعنا نحن.
        need.filter { it.wifi != null }.groupBy { it.wifi!! }.forEach { (id, list) -> acts += air(id, list.associate { it.knob to it.value }) }
        if (acts.isNotEmpty()) acts(acts)
    }

    private fun get(oid: String, vararg attributes: String) = one(Act(GET, oid, attributes.toList())).firstOrNull() ?: throw RouterException("no $oid")

    private fun bit(value: String) = if (value == ON) 1 else 0

    private fun word(text: String?) = flag(text)?.let { if (it) ON else OFF }

    private fun switch(knob: Knob, oid: String) = listOfNotNull(word(get(oid)["enable"])?.let { Setting(knob, it, writable = true, choices = SWITCH) })

    private fun radios(vararg attributes: String) = one(Act(LIST, "LAN_WLAN", listOf("SSID", "Enable", *attributes))).filter { !it["ssid"].isNullOrEmpty() && it["enable"] != "0" }

    private fun airNow() = radios("Standard", *AIR.values.toTypedArray()).flatMap { row ->
        val id = row.getValue(STACK)
        AIR.mapNotNull { (knob, name) ->
            val text = row[name.lowercase()]
            RANGES[knob]?.let { range -> return@mapNotNull text?.toIntOrNull()?.let { Setting(knob, "$it", id, writable = true, low = range.first, high = range.last) } }
            val value = word(text) ?: return@mapNotNull null
            // الصفحة تمنع إطفاء WMM مع هذه الأنماط.
            val locked = knob == Knob.Wmm && row["standard"] in setOf("n", "n-only", "ac", "an")
            Setting(knob, value, id, writable = !locked || value == OFF, choices = if (locked) listOf(ON) else SWITCH)
        }
    }

    private fun powerNow() = radios("TransmitPower", "TransmitPowerSupported").mapNotNull { row ->
        val levels = row["transmitpowersupported"].orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..100 }.sorted()
        row["transmitpower"]?.toIntOrNull()?.takeIf { it in 1..100 }?.let { Setting(Knob.Power, "$it", row.getValue(STACK), writable = levels.size > 1, choices = levels.map(Int::toString)) }
    }

    private fun air(id: String, next: Map<Knob, String>): List<Act> {
        val set = ArrayList<String>()
        val acts = ArrayList<Act>()
        if (next.keys.any { it in AIR }) {
            // صفحة «معاملات النظام» ترسل هذه الثمانية معًا.
            val names = AIR.values.toList().let { it.take(4) + "X_TP_GroupKeyUpdateInterval" + it.drop(4) }
            val row = radios(*names.toTypedArray()).firstOrNull { it[STACK] == id } ?: throw RouterException("no network")
            names.forEach { name ->
                val old = row[name.lowercase()]?.takeIf(String::isNotEmpty) ?: throw RouterException("unreadable $name")
                val value = AIR.entries.firstOrNull { it.value == name }?.let { next[it.key] }
                set += "$name=" + (if (value == ON || value == OFF) bit(value) else value ?: old)
            }
            next[Knob.Isolation]?.let { value ->
                // وتنسخ العزل إلى أسماء الشبكة الأخرى عدا شبكة الضيوف.
                val names = runCatching { one(Act(CHILDREN, "LAN_WLAN_MSSIDENTRY", listOf("IsolateClients", "name"), parent = id)) }.getOrDefault(emptyList())
                if (names.isNotEmpty()) {
                    val guest = one(Act(GET, "LAN_WLAN_GUESTNET", listOf("name"), stack = id)).firstOrNull()?.get("name") ?: throw RouterException("unreadable guest")
                    names.filter { it["name"] != guest }.forEach { acts += Act(SET, "LAN_WLAN_MSSIDENTRY", listOf("IsolateClients=${bit(value)}"), stack = it.getValue(STACK)) }
                }
            }
        }
        next[Knob.Power]?.let { set += "transmitPower=$it" }
        return acts + Act(SET, "LAN_WLAN", set, stack = id)
    }

    /** الاتصال الذي يمر منه الإنترنت الآن. لا نطلب كلمة سره. */
    private fun wan(): Pair<String, Map<String, String>> {
        val common = listOf("enable", "name", "connectionStatus", "connectionType", "connectionTrigger", "X_TP_FirewallEnabled")
        val list = listOf(PPP to listOf("transportType", "idleDisconnectTime", "maxMRUSize"), "WAN_IP_CONN" to listOf("maxMTUSize"))
            .flatMap { (oid, more) -> one(Act(LIST, oid, common + more)).map { oid to it } }
            .filter { (_, row) -> row["enable"] == "1" && row["connectionstatus"] == "Connected" && row["connectiontype"] != "IP_Bridged" }
        if (list.size > 1) {
            val main = get("L3_FORWARDING", "__ifAliasName")["__ifaliasname"]
            list.singleOrNull { it.second["name"] == main }?.let { return it }
        }
        return list.singleOrNull() ?: throw RouterException("no connection")
    }

    private fun wanNow(): List<Setting> {
        val (oid, row) = wan()
        val plain = oid != PPP
        val pppoe = row["transporttype"] == "PPPoE"
        val mtu = row[if (plain) "maxmtusize" else "maxmrusize"]?.toIntOrNull()?.takeIf { it > 0 }
        return listOfNotNull(
            mtu?.let { Setting(Knob.Mtu, "$it", writable = plain || pppoe, low = 576, high = if (plain) 1500 else 1492) },
            if (plain) null else DIALS[row["connectiontrigger"]]?.let { Setting(Knob.Dial, it, writable = pppoe, choices = DIALS.values.toList()) },
            word(row["x_tp_firewallenabled"])?.let { Setting(Knob.Firewall, it, writable = true, choices = SWITCH) },
        )
    }

    /** للقراءة: لم نجد الصفحة التي تكتبهما. */
    private fun dslNow(): List<Setting> {
        val row = one(Act(LIST, "WAN_DSL_INTF_CFG")).firstOrNull().orEmpty()
        return listOf(Knob.Bitswap to "x_tp_bitswap", Knob.Sra to "x_tp_sra").mapNotNull { (knob, name) -> row[name]?.lowercase()?.takeIf { it in SWITCH }?.let { Setting(knob, it) } }
    }

    private fun homeNow(): List<Setting> {
        val row = lan()
        val first = number(row["minaddress"])!!
        val count = number(row["maxaddress"])!! - first + 1
        // التوسيع داخل ‎/24 وحده، ودون عنوان الراوتر.
        val own = number(row["iprouters"]) ?: number(web.host.substringBefore(':'))
        val end = if (own != null && own > first && own - first < 254) own - 1 else (first or 255) - 1
        return listOfNotNull(
            if (count in 1..65536) Setting(Knob.Pool, "$count", writable = row["subnetmask"] == "255.255.255.0" && first < end, low = 1, high = (end - first + 1).toInt()) else null,
            // الصفحة تقبل من دقيقة إلى يومين.
            row["dhcpleasetime"]?.toIntOrNull()?.takeIf { it > 0 }?.let { Setting(Knob.Lease, "$it", writable = true, low = 60, high = 172_800) },
        )
    }

    private fun dmzNow(): List<Setting> {
        val row = get("DMZ_HOST_CFG")
        val value = if (flag(row["enable"]) == false) OFF else row["ipaddress"]?.takeIf { row["enable"] == "1" && isIp(it) && it != NONE }
        return listOfNotNull(value?.let { Setting(Knob.Dmz, it, writable = true) })
    }

    private fun pingNow(): List<Setting> {
        val row = get("DDOS_CFG")
        val on = flag(row["enable"])
        // المنع لا يُعرف أثره والحماية كلها مطفأة، فلا نقول شيئًا.
        val value = when (flag(row["forbidwanping"])) { false -> ON; true -> OFF.takeIf { on == true }; null -> null } ?: return emptyList()
        // وقائمة الدخول قد تمنعه وحدها.
        val list = runCatching { one(Act(LIST, "ACL_CFG")) }.getOrDefault(emptyList()).filter { it["service"] == "Ping" }
        val shut = list.isNotEmpty() && list.none { it["enable"] == "1" && it["location"] in setOf("Both", "Remote") }
        return listOf(if (shut) Setting(Knob.Ping, OFF) else Setting(Knob.Ping, value, writable = on == true, choices = SWITCH))
    }

    // ---- سقف السرعة: متحكم السرعة في الراوتر (TC) بعنوان الجهاز، وكله بالكيلوبت.

    private fun rules() = one(Act(LIST, "TC_RULE"))

    private fun capNow(): List<Setting> {
        val row = get("TC")
        val bits = row["enable"]?.toIntOrNull()?.takeIf { it in 0..3 } ?: return emptyList()
        if (bits and 2 == 0) return listOf(Setting(Knob.Cap, OFF))
        val total = row["downtotalbw"]?.toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        // الصفحة ترفض رقمًا فوق سرعة الخط الحالية.
        val rate = runCatching { line().takeIf { it.up }?.downRate }.getOrNull()?.takeIf { it > 0 }
        return listOf(Setting(Knob.Cap, "$total", writable = true, low = 1, high = rate ?: 9_999_999))
    }

    private fun control(row: Map<String, String>, down: Int? = null, up: Int? = null): Act {
        fun total(name: String, next: Int?) = "$name=" + (next ?: row[name.lowercase()]?.toIntOrNull()?.takeIf { it > 0 } ?: throw RouterException("unreadable $name"))
        return Act(SET, "TC", listOf("enable=3", "linkType=" + (row["linktype"] ?: throw RouterException("unreadable link type")), total("upTotalBW", up), total("downTotalBW", down)))
    }

    /** العنوان الوحيد الذي تحكمه هذه القاعدة كله. null: مدى، أو منافذ، أو شبكة الضيوف. */
    private fun Map<String, String>.target(): Long? {
        if (listOf("ruletype", "protocol", "startport", "endport").any { (this[it] ?: "0") != "0" }) return null
        val ends = listOf("startip", "endip").mapNotNull { this[it]?.toLongOrNull()?.and(0xffffffffL) }.filter { it != 0L }.distinct()
        return ends.singleOrNull()
    }

    private fun caps(): Map<Long, Int> {
        val row = get("TC")
        val total = row["downtotalbw"]?.toIntOrNull() ?: return emptyMap()
        if ((row["enable"]?.toIntOrNull() ?: 0) and 2 == 0) return emptyMap()
        return rules().filter { it["enable"] == "1" }.mapNotNull { rule ->
            (rule.target() ?: return@mapNotNull null) to (rule["downmaxbw"]?.toIntOrNull()?.takeIf { it in 1 until total } ?: return@mapNotNull null)
        }.toMap()
    }

    override fun setSpeed(device: Device, down: Int?, up: Int?) {
        val ip = number(device.ip) ?: throw RouterException("no address")
        check(listOfNotNull(down, up).all { it > 0 }, "bad speed")
        val rules = rules()
        val (mine, others) = rules.partition { it.target() == ip }
        if (down == null && up == null) {
            if (mine.isNotEmpty()) acts(mine.map { Act(DELETE, "TC_RULE", stack = it.getValue(STACK)) })
            return
        }
        // القاعدة بالعنوان: إن انتقل العنوان إلى غيره خنقنا جهازًا آخر.
        val owner = one(Act(LIST, "LAN_HOST_ENTRY", listOf("IPAddress", "MACAddress"))).filter { number(it["ipaddress"]) == ip }
        check(owner.any { mac(it["macaddress"].orEmpty()) == device.mac }, "address changed")
        check(mine.isNotEmpty() || rules.size < 16, "full")

        val now = get("TC")
        val bits = now["enable"]?.toIntOrNull() ?: throw RouterException("unreadable control")
        val acts = ArrayList<Act>()
        fun total(name: String) = now[name]?.toIntOrNull() ?: throw RouterException("unreadable $name")
        var downTotal = total("downtotalbw")
        var upTotal = total("uptotalbw")
        if (bits != 3) {
            // برامج فيها QoS مستقل تشغّله بطريقة لم نرها.
            check("uptcenable" !in now, "separate qos")
            // وتشغيله يحيي قواعد قديمة لا نعرفها.
            check(others.none { it["enable"] != "0" }, "old rules")
            val line = line()
            check(line.up && (line.downRate ?: 0) > 0 && (line.upRate ?: 0) > 0, "unknown line rate")
            downTotal = maxOf(downTotal, line.downRate!!)
            upTotal = maxOf(upTotal, line.upRate!!)
            acts += control(now, downTotal, upTotal)
        }
        check(downTotal > 0 && upTotal > 0, "unreadable totals")
        // الاتجاه الحر سقفه سرعة البيت كلها.
        val limits = listOf(
            "upMinBW=0", "upMaxBW=${(up ?: upTotal).coerceAtMost(upTotal)}", "downMinBW=0", "downMaxBW=${(down ?: downTotal).coerceAtMost(downTotal)}",
        )
        if (mine.isEmpty()) {
            acts += Act(ADD, "TC_RULE", listOf("enable=1", "startIP=$ip", "endIP=$ip", "startPort=0", "endPort=0", "protocol=0", "precedence=5") + limits + "flag=1")
        } else {
            mine.forEach { acts += Act(SET, "TC_RULE", listOf("enable=1") + limits, stack = it.getValue(STACK)) }
        }
        acts(acts)
        check(rules().any { it.target() == ip && it["enable"] == "1" }, "not saved")
    }

    // ---- المنع: «التحكم بالوصول» بعنوان MAC. يشمل السلكي، ولا يمس الواي فاي.

    private class Wall(val state: Map<String, String>, val hosts: List<Map<String, String>>, val rules: List<Map<String, String>>) {
        val on = state["enable"] == "1"
        val black = state["firewallmode"] == "1"

        /** قواعد الأهل لها مفتاحها وحدها، وليست منا. */
        val own = rules.filter { (it["isparentctrl"] ?: "0") == "0" }

        fun hosts(mac: String?) = hosts.filter { (it["isparentctrl"] ?: "0") == "0" && !it["mac"].isNullOrEmpty() && (mac == null || mac(it["mac"].orEmpty()) == mac) }

        /** منع كامل: لا جدول ولا موقع بعينه. */
        fun bans(mac: String): List<Map<String, String>> {
            val names = hosts(mac).map { it["entryname"] }
            return own.filter { it["action"] == "1" && it["externalhostref"].isNullOrEmpty() && it["scheduleref"].isNullOrEmpty() && it["internalhostref"] in names }
        }

        fun blocked(): Set<String> = if (!on || !black) emptySet() else
            hosts(null).mapNotNull { mac(it["mac"].orEmpty()) }.filter { mac -> bans(mac).any { it["enable"] == "1" } }.toSet()
    }

    private fun wall() = Wall(get("FIREWALL"), one(Act(LIST, "INTERNAL_HOST")), one(Act(LIST, "RULE")))

    override fun setBlocked(device: Device, blocked: Boolean) {
        val wall = wall()
        val bans = wall.bans(device.mac)
        // قائمة السماح تقطع كل من ليس فيها.
        check(flag(wall.state["enable"]) != null && (!wall.on || wall.black), "allow list")
        if (!blocked) {
            val left = wall.rules - bans.toSet()
            val hosts = wall.hosts(device.mac).filter { host -> bans.any { it["internalhostref"] == host["entryname"] } && left.none { it["internalhostref"] == host["entryname"] } }
            if (bans.isNotEmpty()) acts(bans.map { Act(DELETE, "RULE", stack = it.getValue(STACK)) } + hosts.map { Act(DELETE, "INTERNAL_HOST", stack = it.getValue(STACK)) })
            return
        }
        // برامج أقدم بلا هذا الحقل: لا نعرف معنى قاعدتها. وقواعد مطفأة لصاحب الراوتر قد تمنع أجهزة لا نعرفها حين نشغّلها.
        check("firewallmode" in wall.state, "unknown mode")
        val others = wall.own - bans.toSet()
        check(wall.on || others.none { it["enable"] != "0" }, "old rules")
        check(wall.black || others.isEmpty(), "allow list rules")

        if (bans.isNotEmpty()) {
            val off = bans.filter { it["enable"] != "1" }
            if (off.size == bans.size) acts(off.map { Act(SET, "RULE", listOf("enable=1"), stack = it.getValue(STACK)) })
        } else {
            val name = "mawja-" + device.mac.replace(":", "")
            check(wall.hosts.none { it["entryname"] == name }, "name taken")
            acts(
                listOf(
                    Act(ADD, "INTERNAL_HOST", listOf("type=1", "entryName=$name", "mac=${device.mac}", "isParentCtrl=0")),
                    Act(ADD, "RULE", listOf("isParentCtrl=0", "ruleName=$name", "internalHostRef=$name", "externalHostRef=", "scheduleRef=", "action=1", "enable=1")),
                ),
            )
            // بعض البرامج تميّز به القائمة السوداء في صفحتها، وبعضها لا يعرفه.
            one(Act(LIST, "INTERNAL_HOST")).firstOrNull { it["entryname"] == name }?.takeIf { (it["accessmode"] ?: "1") != "1" }
                ?.let { acts(listOf(Act(SET, "INTERNAL_HOST", listOf("accessMode=1"), stack = it.getValue(STACK)))) }
        }
        // القاعدة أولًا ثم التشغيل.
        if (!wall.on) acts(listOf(Act(SET, "FIREWALL", if (wall.black) listOf("enable=1") else listOf("enable=1", "firewallMode=1"))))
        check(device.mac in wall().blocked(), "not saved")
    }

    /** صفحة manageCtrl: حتى 15 محرفًا لاتينيًا بلا فراغ. */
    override fun setLogin(user: String, old: String, password: String) {
        val name = user.ifEmpty { "admin" }
        check(session == null, "unknown page")
        check(web.cookies["Authorization"] == "Basic " + base64("$name:$old"), "old password")
        check(listOf(name, password).all { text -> text.length in 1..15 && text.all { it in '!'..'~' } }, "bad password")
        val answer = send(encode(listOf(Act(CGI, "/cgi/auth", listOf("oldPwd=$old", "name=$name", "pwd=$password")))), first = false)
        check(listOf("""\$\.ret=(\d+)""", """\[error](\d+)""").all { (answer.find1(it) ?: "0") == "0" }, "refused")
        if (login(name, password) != Login.Ok) {
            login(name, old)
            throw RouterException("not saved")
        }
    }

    private fun one(act: Act) = acts(listOf(act)).firstOrNull().orEmpty()

    private fun acts(list: List<Act>): List<List<Map<String, String>>> {
        // سطر جديد داخل قيمة يبدأ حقلًا آخر عند الراوتر.
        check(list.all { act -> act.attributes.none { '\n' in it || '\r' in it } }, "line break")
        val text = send(encode(list), first = false)
        val error = text.find1("""\[error\](\d+)""")?.toIntOrNull()
        check(error == 0 || (error == null && "\$.ret=0" in text), "tp-link error $error")
        return blocks(text, list.size)
    }

    private fun encode(list: List<Act>) = list.joinToString("&") { "${it.type}" } + "\r\n" + list.withIndex().joinToString("") { (index, act) ->
        "[${act.oid}#${act.stack}#${act.parent}]$index,${act.attributes.size}\r\n" + act.attributes.joinToString("") { "$it\r\n" } + if (act.attributes.isEmpty()) "\r\n" else ""
    }

    private fun send(data: String, first: Boolean): String {
        val now = session
        val headers = PLAIN + (now?.token?.let { mapOf("TokenID" to it) } ?: emptyMap())
        val reply = if (now == null || !now.encrypted) {
            web.post("/cgi?${data.substringBefore("\r\n")}", data.substringAfter("\r\n"), headers)
        } else {
            val body = Base64.getEncoder().encodeToString(aes(Cipher.ENCRYPT_MODE, now, data.toByteArray()))
            val head = if (first) "key=${now.key}&iv=${now.iv}&" else ""
            val sign = sign("${head}h=${now.hash}&s=${now.seq + body.length}", now)
            web.post("/cgi_gdpr", "sign=$sign\r\ndata=$body\r\n", headers)
        }
        if (reply.code == 401 || reply.code == 403) throw SessionExpired()
        check(reply.code == 200, "HTTP ${reply.code}")
        if (now == null || !now.encrypted) return reply.text
        return try {
            String(aes(Cipher.DECRYPT_MODE, now, Base64.getMimeDecoder().decode(reply.text.trim())))
        } catch (e: java.security.GeneralSecurityException) {
            throw SessionExpired() // ليست بمفتاحنا: الجلسة انتهت.
        } catch (e: IllegalArgumentException) {
            throw SessionExpired()
        }
    }

    private fun aes(mode: Int, now: Session, data: ByteArray): ByteArray = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
        init(mode, SecretKeySpec(now.key.toByteArray(), "AES"), IvParameterSpec(now.iv.toByteArray()))
        doFinal(data)
    }

    /** توقيع الراوتر: ‏RSA بلا حشو على قطع بطول المفتاح، والناقص أصفار في آخره. */
    private fun sign(text: String, now: Session): String {
        val size = (now.n.bitLength() + 7) / 8
        return text.toByteArray().toList().chunked(size).joinToString("") { part ->
            power(ByteArray(size).also { block -> part.forEachIndexed { i, b -> block[i] = b } }, now, size)
        }
    }

    /** ‏PKCS#1 v1.5. مفتاح الراوتر 512 بتًا، وأندرويد يرفض هذا الطول في مكتبته، فنحسبه مباشرة. */
    private fun pad(data: ByteArray, now: Session): String {
        val size = (now.n.bitLength() + 7) / 8
        check(data.size <= size - 11, "password too long")
        val block = ByteArray(size)
        block[1] = 2
        for (i in 2 until size - data.size - 1) block[i] = (1 + random.nextInt(255)).toByte()
        data.copyInto(block, size - data.size)
        return power(block, now, size)
    }

    private fun power(block: ByteArray, now: Session, size: Int) = BigInteger(1, block).modPow(now.e, now.n).toString(16).padStart(size * 2, '0')

    private fun digits() = (1..16).joinToString("") { "${random.nextInt(10)}" }

    /** الأجوبة كتل ‎[stack]رقم ثم حقل=قيمة. أحرف أسماء الحقول تختلف بين الإصدارات فنوحّدها. */
    private fun blocks(text: String, count: Int): List<List<Map<String, String>>> {
        val out = List(count) { ArrayList<Map<String, String>>() }
        var item: HashMap<String, String>? = null
        for (line in text.lineSequence().map { it.trimEnd('\r') }) {
            if (line.startsWith("[")) {
                val head = Regex("""^\[(\d+(?:,\d+){5})](\d+)""").find(line)
                item = head?.let { hashMapOf(STACK to it.groupValues[1]) }
                item?.let { out.getOrNull(head!!.groupValues[2].toInt())?.add(it) }
            } else if (item != null && '=' in line) {
                item[line.substringBefore('=').lowercase()] = line.substringAfter('=')
            }
        }
        return out
    }

    private companion object {
        const val GET = 1
        const val SET = 2
        const val ADD = 3
        const val DELETE = 4
        const val LIST = 5
        const val CHILDREN = 6
        const val OPERATION = 7
        const val CGI = 8
        const val ZERO = "0,0,0,0,0,0"
        /** الشبكة المنزلية الأساسية. */
        const val BRIDGE = "1,0,0,0,0,0"
        const val STACK = "#stack"
        const val PSK = "PSKAuthentication"
        /** قائمتا strMode وstrBandWidth في صفحة الراوتر. */
        val OLD = setOf("a", "b", "g", "g-only")
        val NEW = setOf("n", "n-only", "gn", "an", "nac", "ac", "ac-only")
        /** علامات الواجهة التي تشفّر الدخول. */
        val NEWER = listOf("getParm", "getGDPRParm", "cgi_gdpr", "tpEncrypt")
        val WIDTHS = mapOf("20M" to Width.W20, "40M" to Width.W40, "Auto" to Width.Auto)
        const val PPP = "WAN_PPP_CONN"
        const val ON = "on"
        const val OFF = "off"
        val SWITCH = listOf(ON, OFF)
        val DIALS = mapOf("AlwaysOn" to "always", "OnDemand" to "demand", "Manual" to "manual")
        /** بترتيب صفحة الراوتر. */
        val AIR = linkedMapOf(
            Knob.Beacon to "X_TP_BeaconInterval", Knob.Rts to "X_TP_RTSThreshold", Knob.Fragment to "X_TP_FragmentThreshold", Knob.Dtim to "X_TP_DTIMFrequency",
            Knob.Wmm to "WMMEnable", Knob.ShortGi to "X_TP_ShortGIEnable", Knob.Isolation to "X_TP_IsolateClients",
        )
        val RANGES = mapOf(Knob.Beacon to 25..1000, Knob.Rts to 1..2346, Knob.Fragment to 256..2346, Knob.Dtim to 1..255)

        fun Setting.accepts(value: String): Boolean = writable && when {
            value == this.value -> true
            choices.isNotEmpty() -> value in choices
            value == OFF -> knob == Knob.Dmz || knob == Knob.Cap
            knob == Knob.Dmz -> isIp(value) && value != NONE
            // الراوتر يعدّ المدة بالدقائق.
            knob == Knob.Lease && (value.toIntOrNull() ?: 1) % 60 != 0 -> false
            else -> value.toIntOrNull()?.let { "$it" == value && it in low!!..high!! } == true
        }

        /** العنوان رقمًا بلا إشارة كما يحفظه الراوتر. */
        fun number(ip: String?): Long? = if (isIp(ip)) ip!!.split('.').fold(0L) { sum, part -> sum * 256 + part.toLong() } else null

        fun address(number: Long) = listOf(24, 16, 8, 0).joinToString(".") { "${number shr it and 255}" }

        val PLAIN = mapOf("Content-Type" to "text/plain")
        val random = SecureRandom()
    }
}
