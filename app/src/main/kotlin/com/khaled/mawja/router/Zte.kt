package com.khaled.mawja.router

/**
 * راوترات ZTE ذات الصفحات lua: ‏ZXHN H168N وH188A وH267A وH298A.
 * أسماء الحقول من مشروع bawaba ‏(MIT، ‏© 2026 Mohamed Gado).
 */
class Zte(web: Web) : Router(web) {
    override val family = Family.Zte
    /** العدادات على إصدارات قليلة: تظهر بعد أن نراها في قراءة الأجهزة أو الإعدادات. */
    override val skills get() = setOf(Skill.Devices, Skill.Name, Skill.Channel, Skill.Limit, Skill.Block, Skill.Reboot, Skill.Line, Skill.Names, Skill.Tune, Skill.Settings, Skill.Login) +
        setOfNotNull(Skill.Traffic.takeIf { counted }, Skill.Total.takeIf { metered })
    private var counted = false
    private var metered = false

    /** الاسم والتشفير في نموذج واحد مع كلمة السر: إن أخفاها الراوتر فلا نعرض تغييرهما. */
    private var masked = false
    override val parts get() = if (masked) setOf(Part.Channel, Part.Width) else setOf(Part.Channel, Part.Width, Part.Cipher, Part.Show)

    override fun login(user: String, password: String): Login {
        web.cookies.clear()
        web.cookies["_TESTCOOKIESUPPORT"] = "1"
        val landing = web.get("/").text
        if ("Another user is configuring" in landing) return Login.Busy
        if ("Frm_Username" !in landing) return Login.Failed
        locked(landing)?.let { return it }
        val salt = web.get(SALT, AJAX).text.replace(Regex("<[^>]*>"), "").trim()
        if (!Regex("\\w+").matches(salt)) return Login.Failed
        val token = landing.find1("""addParameter\("_sessionTOKEN",\s*"([^"]+)"\)""") ?: token(landing)
        val answer = web.form(
            "/",
            *listOfNotNull("Username" to user, "Password" to sha256(password + salt), "action" to "login", token?.let { "_sessionTOKEN" to it }).toTypedArray(),
        ).text
        val after = web.get("/").text
        if ("Another user is configuring" in answer + after) return Login.Busy
        if ("Frm_Username" !in after) return Login.Ok
        return locked(answer + after) ?: Login.Wrong()
    }

    private fun locked(html: String) = html.find1("""DiaplayLockTime\s*=\s*"?(\d+)""")?.toIntOrNull()?.takeIf { it > 0 }?.let { Login.Locked(it) }

    override fun logout() {
        val token = token(web.get("/").text) ?: return
        web.form("/", "IF_LogOff" to "1", "sess_token" to token)
        web.cookies.clear()
    }

    override fun info(): Info = read("ManagDiag_StatusManag", "ManagReg").values.firstOrNull()?.firstOrNull()
        .let { Info(it?.get("ModelName"), it?.get("SoftwareVer")) }

    override fun devices(): List<Device> {
        val page = "Localnet_LocalnetStatusAd"
        val seen = (read(page, "Localnet_WLAN_AccessDev").values + read(page, "home_lanDevice").values).flatten()
        val rules = runCatching { rules() }.getOrDefault(emptyList())
        val blocked = rules.filter { it["Enable"] != "0" }.mapNotNull { row -> row["ChildId"]?.let(::mac)?.let { it to row["Name"] } }.toMap()
        val live = seen.mapNotNull { row ->
            val mac = mac(row["MACAddress"].orEmpty()) ?: return@mapNotNull null
            val port = row["AliasName"].orEmpty()
            Device(
                mac, row["IPAddress"], row["HostName"]?.ifBlank { null },
                wired = if (port.startsWith("LAN", true)) true else if (port.startsWith("SSID", true)) false else null,
                bytes = bytes(row), blocked = mac in blocked,
            )
        }.distinctBy { it.mac }
        counted = live.any { it.bytes != null }
        return live + blocked.filterKeys { mac -> live.none { it.mac == mac } }.map { Device(it.key, name = it.value, online = false, blocked = true) }
    }

    /** الاتجاهان معًا وبأسمائهما الصريحة، وإلا فلا عدّاد. */
    private fun bytes(row: Map<String, String>): Long? = BYTES.firstNotNullOfOrNull { (down, up) -> row[down]?.toLongOrNull()?.let { a -> row[up]?.toLongOrNull()?.let { a + it } } }

    override fun wifi(): List<RouterWifi> {
        val all = read(WLAN, SSID)
        val radios = read(WLAN, RADIO)["OBJ_WLANSETTING_ID"].orEmpty()
        return all["OBJ_WLANAP_ID"].orEmpty().filter { it["Enable"] == "1" }.map { ap ->
            val radio = radios.firstOrNull { it["_InstID"] == ap["WLANViewName"] }.orEmpty()
            RouterWifi(
                id = ap["_InstID"].orEmpty(), ssid = ap["ESSID"].orEmpty(),
                fiveGhz = radio["Band"].orEmpty().startsWith("5"),
                password = key(all, ap["_InstID"].orEmpty())?.get("KeyPassphrase")?.let(::readable),
                channel = if (radio["AutoChannelEnabled"] == "1") 0 else radio["Channel"]?.toIntOrNull(),
                limit = ap["MaxUserNum"]?.toIntOrNull(),
                width = WIDTHS[radio["BandWidth"]], cipher = cipher(ap),
                // مثل ‎b,g,n: وجود n أو ما بعده يعني أنها ليست قديمة.
                legacy = radio["Standard"]?.split(',')?.takeIf { list -> list.all { it in MODES } }?.none { it.length > 1 || it == "n" },
                hidden = when (ap["ESSIDHideEnable"]) { "1" -> true; "0" -> false; else -> null },
            )
        }.also { list -> masked = list.any { it.password == null && it.cipher != null && it.cipher != Cipher.Wep } }
    }

    private fun cipher(ap: Map<String, String>): Cipher? = when (ap["BeaconType"]) {
        "Basic" -> Cipher.Wep
        "WPA" -> cipherOf(ap["WPAEncryptType"])
        "11i" -> cipherOf(ap["11iEncryptType"])
        "WPAand11i" -> cipherOf(ap["WPAEncryptType"], ap["11iEncryptType"])
        else -> null
    }

    /** القناة والعرض في نموذج، والتشفير والإظهار في آخر. كل القراءة والفحص قبل أول كتابة. */
    override fun tune(id: String, change: Tune) {
        check(!change.modern && !change.wpsOff, "unsupported part")
        val all = read(WLAN, SSID)
        val ap = all["OBJ_WLANAP_ID"].orEmpty().firstOrNull { it["_InstID"] == id } ?: throw RouterException("no network")
        val next = LinkedHashMap<String, String>()
        if (change.show && ap["ESSIDHideEnable"] != "0") next["ESSIDHideEnable"] = "0"
        if (change.cipher != null && change.cipher != cipher(ap)) {
            check(change.cipher == Cipher.Aes && cipher(ap) != null && ap["BeaconType"] in WPA, "cipher")
            next += AES
        }
        val network = if (next.isEmpty()) null else {
            check(listOf("Enable", "ESSID", "ESSIDHideEnable", "MaxUserNum").all { !ap[it].isNullOrEmpty() }, "unreadable network")
            // النموذج مكتوب لشبكة مفتوحة أو بكلمة سر، وغيرهما يفسد به.
            check(ap["BeaconType"] == "None" || (ap["BeaconType"] in WPA && ap[if (ap["BeaconType"] == "WPA") "WPAAuthMode" else "11iAuthMode"] == PSK), "security")
            form(all, id, next.toList(), null)
        }
        val air = if (change.channel == null && change.width == null) null else radio(ap["WLANViewName"], change.channel, change.width)
        air?.let { post(WLAN, RADIO, "Apply", it) }
        if (network == null) return
        if (air == null) post(WLAN, SSID, "Apply", network) else patient { post(WLAN, SSID, "Apply", network) }
    }

    /** الراوتر يرفض كل كتابة ثواني وهو يحفظ التي قبلها. */
    private fun patient(write: () -> Unit) = try {
        write()
    } catch (_: RouterException) {
        Thread.sleep(4_000)
        write()
    }

    override fun setWifi(id: String, ssid: String?, password: String?) = network(id, listOfNotNull(ssid?.let { "ESSID" to it }), password)

    override fun setLimit(id: String, limit: Int) = network(id, listOf("MaxUserNum" to "$limit"), null)

    private fun network(id: String, change: List<Pair<String, String>>, password: String?) = post(WLAN, SSID, "Apply", form(read(WLAN, SSID), id, change, password))

    private fun form(all: Map<String, List<Map<String, String>>>, id: String, change: List<Pair<String, String>>, password: String?): List<Pair<String, String>> {
        val ap = all["OBJ_WLANAP_ID"].orEmpty().firstOrNull { it["_InstID"] == id }.orEmpty() + change
        check(ap["_InstID"] == id, "no network")
        val open = ap["BeaconType"] == "None"
        val psk = key(all, id)
        // النموذج يحمل الشبكة كلها: كلمة سر لا نراها ستُمحى إن أرسلناه من دونها.
        val pass = password ?: psk?.get("KeyPassphrase")?.let(::readable)
        check(open || pass != null, "masked password")
        fun keep(name: String) = name to ap[name].orEmpty()
        return listOf(keep("Enable"), "_InstID" to id, "_PSKCONIG" to if (open) "N" else "Y", "_EAPCONIG" to "N") +
            listOf("BeaconType", "WPAAuthMode", "11iAuthMode", "WPAEncryptType", "11iEncryptType", "MasterAuthServerIp").map(::keep) +
            listOf(
                "_InstID_PSK" to (psk?.get("_InstID") ?: "$id.PSK1"), keep("ESSID"), keep("ESSIDHideEnable"), "KeyPassphrase" to pass.orEmpty(),
                "Switch_KeyPassType" to "0", keep("MasterAuthServerPort"), keep("MasterAuthServerSecret"), "Switch_ServerSecret" to "0", keep("MaxUserNum"),
            )
    }

    override fun setChannel(id: String, channel: Int) {
        val view = read(WLAN, SSID)["OBJ_WLANAP_ID"].orEmpty().firstOrNull { it["_InstID"] == id }?.get("WLANViewName")
        post(WLAN, RADIO, "Apply", radio(view, channel, null))
    }

    private fun radio(view: String?, channel: Int?, width: Width?, more: Map<String, String> = emptyMap()): List<Pair<String, String>> {
        val all = read(WLAN, RADIO)
        val radio = all["OBJ_WLANSETTING_ID"].orEmpty().firstOrNull { it["_InstID"] == view } ?: throw RouterException("no radio")
        val next = (radio + more).toMutableMap()
        if (channel != null) next["AutoChannelEnabled"] = if (channel == 0) "1" else "0"
        if (channel != null && channel != 0) next["Channel"] = "$channel"
        if (width != null) {
            // الصفحة نفسها تسرد العروض المتاحة لكل تردد.
            val offered = all["OBJ_CHANNEL_ID"].orEmpty().filter { it["Band"] == radio["Band"] }.map { it["BandWidth"] }
            check(width == Width.W20 && radio["BandWidth"] in WIDTHS.keys + "80MHz" && (offered.isEmpty() || "20MHz" in offered), "width")
            next["BandWidth"] = "20MHz"
        }
        val names = listOf(
            "_InstID", "BasicDataRates", "OpDataRates", "11nMode", "GreenField", "AutoChannelEnabled", "Band", "Channel",
            "SideBand", "Standard", "BandWidth", "CardMode", "PowerEnhance", "BeaconInterval", "TxPower",
        )
        return names.filter { it in next }.map { it to next.getValue(it) }
    }

    /** السطر كما قُرئ، ومعرّفه أولًا. */
    private fun fields(row: Map<String, String>) = listOf("_InstID" to row["_InstID"].orEmpty()) + row.filterKeys { it != "_InstID" }.toList()

    private fun lan(): Map<String, String> {
        val row = read(LAN, DHCP)["OBJ_Br0AndDhcpsHosCfg_ID"].orEmpty().firstOrNull().orEmpty()
        val masks = listOf("SubnetMask", "SubMask").mapNotNull { row[it] }
        check(
            !row["_InstID"].isNullOrEmpty() && listOf("IPAddr", "MinAddress", "MaxAddress").all { isIp(row[it]) } && masks.isNotEmpty() && masks.all { isIp(it) } &&
                row["LeaseTime"]?.toIntOrNull() != null && !row["DnsServerSource"].isNullOrEmpty() && "DNSServer1" in row && "DNSServer2" in row,
            "unreadable lan",
        )
        check(row["ServerEnable"] == "1", "dhcp off")
        return row
    }

    override fun names(): List<String> {
        val row = lan()
        return if (row["DnsServerSource"] == "0") given(SERVERS.map { row[it] }, row["IPAddr"]) else emptyList()
    }

    override fun setNames(servers: List<String>) {
        sane(servers)
        val row = lan()
        // الصفر «يدوي»، وقيمة «من المزوّد» غير مؤكدة على كل إصدار. عنوان الراوتر نفسه يؤدي الغرض، وهكذا يخرج من المصنع.
        val list = servers.ifEmpty { listOf(row.getValue("IPAddr")) }
        val cells = SERVERS.withIndex().filter { it.value in row }.associate { (index, name) -> name to (list.getOrNull(index) ?: NONE) }
        post(LAN, DHCP, "Apply", fields(row + ("DnsServerSource" to "0") + cells))
    }

    /** قاعدة «رقابة الأهل» على مدار الساعة: تعمل على السلك والواي فاي معًا. */
    private fun rules() = read(PARENT, "ParentCtrl").values.flatten().filter { row ->
        row["FilterMode"] == "NotAllowed" && row["Week"] == "127" && listOf("StartHour" to 0, "StartMin" to 0, "EndHour" to 23, "EndMin" to 59).all { (name, value) -> row[name]?.toIntOrNull() == value }
    }

    override fun setBlocked(device: Device, blocked: Boolean) {
        fun mine() = rules().filter { mac(it["ChildId"].orEmpty()) == device.mac }
        val now = mine()
        when {
            !blocked -> now.forEach { patient { post(PARENT, "ParentCtrl", "Delete", fields(it)) } }
            now.any { it["Enable"] != "0" } -> return
            now.isNotEmpty() -> patient { post(PARENT, "ParentCtrl", "Apply", fields(now[0] + ("Enable" to "1"))) }
            else -> patient {
                post(
                    PARENT, "ParentCtrl", "Apply",
                    listOf(
                        "Enable" to "1", "_InstID" to "-1", "ChildId" to device.mac, "Week" to "127", "Name" to "dev_" + device.mac.replace(":", "").takeLast(6),
                        "StartHour" to "0", "StartMin" to "0", "EndHour" to "23", "EndMin" to "59", "FilterMode" to "NotAllowed",
                    ),
                )
            }
        }
        check(mine().any { it["Enable"] != "0" } == blocked, "not saved")
    }

    // ---- الإعدادات

    /** بعض صفحات الحالة تجيب «انتهت الجلسة» وهي قائمة، فالحكم لصفحة الواي فاي. */
    override fun settings() = pages().settings(::alive)

    override fun set(changes: List<Change>) = pages().set(changes, ::alive)

    private fun alive() {
        open(WLAN)
    }

    private fun pages() = listOf(
        Page(Knob.Power, Knob.Beacon, Knob.ShortGi, Knob.Rts, Knob.Fragment, Knob.Dtim, Knob.Isolation) {
            val nets = read(WLAN, SSID)["OBJ_WLANAP_ID"].orEmpty().filter { it["Enable"] == "1" }
            // الواي فاي كله في إعداد واحد لكل تردد.
            read(WLAN, RADIO)["OBJ_WLANSETTING_ID"].orEmpty().map { radio -> air(radio, nets.filter { it["WLANViewName"] == radio["_InstID"] }) }
        },
        Page(Knob.Pool, Knob.Lease) {
            val row = lan()
            listOf(
                form(LAN, DHCP, row, listOf(pool(row["MinAddress"], row["MaxAddress"], row["SubnetMask"] ?: row["SubMask"], row["IPAddr"], true), lease(row["LeaseTime"], true))) {
                    if (it.knob == Knob.Pool) "MaxAddress" to poolEnd(row.getValue("MinAddress"), it.value) else "LeaseTime" to it.value
                },
            )
        },
        Page(Knob.Dmz) {
            val row = read("Internet_Dmz", "Ipv4Dmz").values.flatten().firstOrNull().orEmpty()
            val shown = when (row["Enable"]) { "0" -> "off"; "1" -> row["InternalClient"]?.takeIf(Router::isIp); else -> null }
            listOf(form("Internet_Dmz", "Ipv4Dmz", row, listOf(shown?.let { Setting(Knob.Dmz, it, writable = "_InstID" in row, choices = listOf("off")) })) { "Enable" to "0" })
        },
        // للقراءة فقط: لم نرَ ما ترسله صفحة الاتصال، وفيها كلمة سر الاشتراك.
        Page(Knob.Mtu, Knob.Dial) {
            val row = wan().maxByOrNull { (if (it["ConnStatus"] == "Connected") 2 else 0) + if (isIp(it["IPAddress"]) && it["IPAddress"] != NONE) 1 else 0 }
            listOf(Form(listOfNotNull(mtu(row?.get("MTU")), dial(row?.get("ConnTrigger")))))
        },
        Page(Knob.Uptime) {
            val row = read("ManagDiag_StatusManag", "ManagReg")["OBJ_POWERONTIME_ID"].orEmpty().firstOrNull()
            listOf(Form(listOfNotNull(number(row?.get("PowerOnTime"), 1..Int.MAX_VALUE)?.let { Setting(Knob.Uptime, "$it") })))
        },
    )

    private fun air(radio: Map<String, String>, nets: List<Map<String, String>>) = Form(
        nets.flatMap { ap ->
            val id = ap["_InstID"].orEmpty()
            fun plain(knob: Knob, value: String?, range: IntRange) = number(value, range)?.let { Setting(knob, "$it", id) }
            fun switch(knob: Knob, value: String?) = when (value) { "1" -> Setting(knob, "on", id); "0" -> Setting(knob, "off", id); else -> null }
            listOfNotNull(
                number(radio["TxPower"]?.removeSuffix("%"), 1..100)?.let { Setting(Knob.Power, "$it", id, true, listOf("20", "40", "60", "80", "100")) },
                // نموذج الصفحة يحمل هذا الرقم، والعودة إلى المعتاد وحدها مؤكدة القبول.
                number(radio["BeaconInterval"], 1..10_000)?.let { Setting(Knob.Beacon, "$it", id, true, listOf("100")) },
                // ما بعده للقراءة إن كشفه الإصدار: نموذج الصفحة لا يحمله.
                switch(Knob.ShortGi, radio["SGIEnabled"]), plain(Knob.Rts, radio["RtsCts"], 1..2347), plain(Knob.Fragment, radio["Fragment"], 1..2346),
                plain(Knob.Dtim, radio["DTIM"], 1..255), switch(Knob.Isolation, ap["VapIsolationEnable"]),
            )
        },
    ) { changes ->
        val fields = radio(radio["_InstID"], null, null, changes.associate { if (it.knob == Knob.Power) "TxPower" to "${it.value}%" else "BeaconInterval" to it.value })
        val send = { patient { post(WLAN, RADIO, "Apply", fields) } }
        send
    }

    /** نموذج يعيد السطر كما قُرئ مع ما تغيّر. */
    private fun form(page: String, data: String, row: Map<String, String>, settings: List<Setting?>, field: (Change) -> Pair<String, String>) = Form(settings.filterNotNull()) { changes ->
        val send = { patient { post(page, data, "Apply", fields(row + changes.map(field))) } }
        send
    }

    private fun wan() = read("Internet_AdminInternetStatus_DSL", "Internet_Internet?TypeUplink=1&pageType=1")["ID_WAN_COMFIG"].orEmpty().also { rows -> metered = rows.any { bytes(it) != null } }

    override fun total(): Long = wan().mapNotNull(::bytes).ifEmpty { throw RouterException("no counter") }.sum()

    /** الصفحة تطلب القديمة والجديدة كما هما، وكلمة السر هنا حروف لاتينية بلا فراغ. */
    override fun setLogin(user: String, old: String, password: String) {
        check(password.length in 8..64 && password.all { it in '!'..'~' } && password != old && user !in password, "password")
        val row = read(ACCOUNT, "accountManag").values.flatten().firstOrNull { it["Username"] == user } ?: throw RouterException("no account")
        check(!row["_InstID"].isNullOrEmpty() && !row["Right"].isNullOrEmpty(), "unreadable account")
        post(ACCOUNT, "accountManag", "Apply", listOf("_InstID", "Right", "Username").map { it to row.getValue(it) } + listOf("Password" to old, "NewPassword" to password))
    }

    override fun reboot() = post("ManagDiag_DeviceManag", "deviceManag", "Restart", emptyList())

    override fun line(): Line {
        val row = read("Internet_AdminInternetStatus_DSL", "internet_dsl_interface").values.flatten().firstOrNull() ?: throw RouterException("no line")
        // بعض الإصدارات تعطي الهامش بأعشار الديسيبل. هامش حقيقي فوق 60 غير موجود.
        val scale = if ((row["Downstream_noise_margin"]?.toDoubleOrNull() ?: 0.0) > 60) 10 else 1
        fun db(name: String) = row[name]?.toDoubleOrNull()?.div(scale)
        val rate = row["Downstream_current_rate"]?.toIntOrNull()
        return Line(
            up = Regex("up|showtime", RegexOption.IGNORE_CASE).containsMatchIn(row["Status"].orEmpty()) || (row["Status"].isNullOrEmpty() && (rate ?: 0) > 0),
            downRate = rate, upRate = row["Upstream_current_rate"]?.toIntOrNull(),
            downMargin = db("Downstream_noise_margin"), upMargin = db("Upstream_noise_margin"), downLoss = db("Downstream_attenuation"),
            maxDown = row["Downstream_max_rate"]?.toIntOrNull()?.takeIf { it > 0 }, modulation = modulationOf(row["Module_type"]), crc = row["DownCrc_errors"]?.toLongOrNull(),
        )
    }

    private fun key(all: Map<String, List<Map<String, String>>>, id: String) =
        all["OBJ_WLANPSK_ID"].orEmpty().firstOrNull { it["_InstID"].orEmpty().startsWith("$id.") }

    private fun readable(text: String) = text.takeUnless { it.isBlank() || it.all { c -> c == '*' } }

    /** فتح الصفحة أولًا شرط لقراءة بياناتها، ومنها رمز الكتابة. */
    private fun open(page: String): String {
        val html = web.get("/getpage.lua?pid=123&nextpage=${page}_t.lp&Menu3Location=0", AJAX).text
        if ("Frm_Username" in html || "SessionTimeout" in html) throw SessionExpired()
        return html
    }

    private fun read(page: String, data: String): Map<String, List<Map<String, String>>> {
        open(page)
        val xml = web.get("/common_page/${data.substringBefore('?')}_lua.lua" + data.substring(data.substringBefore('?').length), AJAX).text
        if ("SessionTimeout" in xml) throw SessionExpired()
        val all = parse(xml)
        // ‏encode تعني أن الراوتر أرسل كلمة السر مشفّرة: ليست هي، ولو أعدناها كما وصلت لتغيّرت على البيت كله.
        if (!Regex("<encode>[^<]*KeyPassphrase").containsMatchIn(xml)) return all
        return all.mapValues { (_, rows) -> rows.map { it - "KeyPassphrase" } }
    }

    private fun post(page: String, data: String, action: String, fields: List<Pair<String, String>>) {
        val token = token(open(page)) ?: throw RouterException("no token")
        val body = Web.encode(listOf("IF_ACTION" to action) + fields + ("_sessionTOKEN" to token)).replace("+", "%20")
        val answer = web.post("/common_page/${data}_lua.lua", body, AJAX + ("Check" to sha256(body)), timeout = 35_000).text
        val error = answer.find1("<IF_ERRORSTR>([^<]*)<")?.trim()
        check(error == "SUCC", "zte: $error")
    }

    companion object {
        const val SALT = "/function_module/login_module/login_page/logintoken_lua.lua"
        private const val WLAN = "Localnet_WlanBasicAd"
        private const val SSID = "Localnet_WlanBasicAd_WLANSSIDConf_EncryOption"
        private const val RADIO = "Localnet_WlanBasicAd_WlanBasicAdConf"
        private const val LAN = "Localnet_LanMgrIpv4"
        private const val DHCP = "Localnet_LanMgrIpv4_DHCPBasicCfg"
        private val SERVERS = listOf("DNSServer1", "DNSServer2", "DNSServer3")
        private const val ACCOUNT = "ManagDiag_AccountManag"
        private val BYTES = listOf("BytesReceived" to "BytesSent", "RxBytes" to "TxBytes", "RXBytes" to "TXBytes", "TotalBytesReceived" to "TotalBytesSent")
        private const val PARENT = "Internet_Parent_Ctrl"
        private const val PSK = "PSKAuthentication"
        private val WPA = setOf("WPA", "11i", "WPAand11i")
        private val WIDTHS = mapOf("20MHz" to Width.W20, "40MHz" to Width.W40, "Auto" to Width.Auto)
        private val MODES = setOf("a", "b", "g", "n", "ac", "ax")

        /** ما ترسله صفحة الراوتر حين تختار WPA2-PSK-AES. */
        private val AES = mapOf(
            "BeaconType" to "11i", "WPAAuthMode" to PSK, "11iAuthMode" to PSK, "WPAEncryptType" to "AESEncryption", "11iEncryptType" to "AESEncryption",
        )
        private val AJAX = mapOf("X-Requested-With" to "XMLHttpRequest")

        /** الصفحة تكتب الرمز مرات عدة، والأخيرة هي المستعملة. */
        fun token(html: String): String? =
            Regex("""_sessionTmpToken\s*=\s*["']([^"']*)["']""").findAll(html).lastOrNull()?.groupValues?.get(1)?.let(::unescape)?.ifEmpty { null }

        fun parse(xml: String): Map<String, List<Map<String, String>>> =
            Regex("<(OBJ_\\w+|ID_\\w+)>(.*?)</\\1>", RegexOption.DOT_MATCHES_ALL).findAll(xml).associate { block ->
                block.groupValues[1] to Regex("<Instance>(.*?)</Instance>", RegexOption.DOT_MATCHES_ALL).findAll(block.groupValues[2]).map { row ->
                    Regex("<ParaName>([^<]*)</ParaName>\\s*<ParaValue(?:/>|>([^<]*)</ParaValue>)").findAll(row.groupValues[1])
                        .associate { it.groupValues[1] to decode(it.groupValues[2]) }
                }.toList()
            }

        private fun decode(text: String) = Regex("&#(x?)([0-9a-fA-F]+);").replace(text) {
            String(Character.toChars(it.groupValues[2].toInt(if (it.groupValues[1].isEmpty()) 10 else 16)))
        }.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    }
}
