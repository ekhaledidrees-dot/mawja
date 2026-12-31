package com.khaled.mawja.router

/**
 * راوترات هواوي للألياف وبعض VDSL: ‏HG8145V5 وEG8145V5 وHG8245 وDN8245V.
 * أسماء الصفحات والحقول من مشروع bawaba ‏(MIT، ‏© 2026 Mohamed Gado).
 */
class HuaweiOnt(web: Web) : Router(web) {
    override val family = Family.HuaweiOnt
    /** سقف كل جهاز في صفحة لا توجد على كل إصدار: يظهر بعد قراءة الأجهزة. */
    override val skills get() = setOf(
        Skill.Devices, Skill.Name, Skill.Channel, Skill.Limit, Skill.Block, Skill.Reserve, Skill.Reboot, Skill.Line, Skill.Names, Skill.Tune, Skill.Settings, Skill.Total,
    ) + setOfNotNull(Skill.Speed.takeIf { limits == true })
    /** null: لم نعرف بعد. */
    private var limits: Boolean? = null
    override val parts = setOf(Part.Channel, Part.Width, Part.Cipher, Part.Show, Part.WpsOff)

    override fun login(user: String, password: String): Login {
        web.cookies.clear()
        val before = Js.variables(web.get("/").text)
        before["LockLeftTime"]?.toIntOrNull()?.takeIf { it > 0 }?.let { return Login.Locked(it) }
        val token = web.post("/asp/GetRandCount.asp", "").text.trim('\uFEFF', ' ', '\n', '\r')
        web.cookies.clear()
        web.cookies["Cookie"] = "body:Language:english:id=-1"
        web.form("/login.cgi", "UserName" to user, "PassWord" to base64(password), "Language" to "english", "x.X_HW_Token" to token)
        if ("sid=" in web.cookies["Cookie"].orEmpty() || web.cookies.keys.any { it == "CookieHttps" }) return Login.Ok
        web.cookies.clear()
        val after = Js.variables(web.get("/").text)
        after["LockLeftTime"]?.toIntOrNull()?.takeIf { it > 0 }?.let { return Login.Locked(it) }
        val left = after["LoginTimes"]?.toIntOrNull()?.let { (after["errloginlockNum"]?.toIntOrNull() ?: 3) - it }
        return Login.Wrong(left)
    }

    override fun logout() {
        val token = web.post("/html/ssmp/common/GetRandToken.asp", "").text.trim('\uFEFF', ' ', '\n', '\r')
        web.form("/logout.cgi?RequestFile=html/logout.html", "x.X_HW_Token" to token)
        web.cookies.clear()
    }

    override fun info(): Info {
        val text = page("html/ssmp/deviceinfo/deviceinfo.asp")
        val row = Js.objects(text, "stDeviceInfo").firstOrNull().orEmpty()
        return Info(row.getOrNull(4)?.ifEmpty { null } ?: Js.variables(text)["ProductName"], row.getOrNull(3))
    }

    override fun devices(): List<Device> {
        val blocked = FILTERS.flatMap { filter -> runCatching { state(filter) }.getOrNull()?.takeIf { it.on && !it.allow }?.rules.orEmpty() }
            .associate { it.mac to it.name }
        val caps = if (limits == false) null else runCatching { speeds() }.onSuccess { limits = it.known }.onFailure { if (it is RouterException) limits = false }.getOrNull()
        val live = Js.objects(page(DEVICES, post = true), "USERDevice", "USERDeviceNew").mapNotNull { row ->
            val mac = mac(row.getOrNull(2).orEmpty()) ?: return@mapNotNull null
            val port = row.getOrNull(3).orEmpty()
            Device(
                mac, row.getOrNull(1), row.getOrNull(9)?.takeUnless { it.isBlank() || it == "--" },
                wired = if (port.startsWith("LAN")) true else if (port.startsWith("SSID")) false else null,
                online = row.getOrNull(6).equals("online", ignoreCase = true), blocked = mac in blocked, cap = caps?.rules?.firstOrNull { it.to == mac }?.kbps,
            )
        }.sortedByDescending { it.online }.distinctBy { it.mac }
        return live + blocked.filterKeys { mac -> live.none { it.mac == mac } }.map { Device(it.key, name = it.value, online = false, blocked = true) }
    }

    override fun wifi(): List<RouterWifi> {
        val basic = page(WLAN)
        val radio = runCatching { air() }.getOrDefault(emptyList())
        val keys = Js.records(basic, "stPreSharedKey")
        return Js.records(basic, "stWlan").filter { Regex("""\.\d+$""").containsMatchIn(it["domain"].orEmpty()) && it["enable"] != "0" }.map { row ->
            val domain = row.getValue("domain")
            val air = radio.firstOrNull { it["domain"] == domain }
            RouterWifi(
                id = domain, ssid = row["ssid"].orEmpty(), fiveGhz = fast(domain),
                password = keys.firstOrNull { it["domain"] == "$domain.PreSharedKey.1" }?.get("psk")?.takeUnless { it.isEmpty() || it.all { c -> c == '*' } },
                channel = if (air?.get("AutoChannelEnable") == "1") 0 else air?.get("Channel")?.toIntOrNull(),
                limit = row["DeviceNum"]?.toIntOrNull(),
                width = WIDTHS[air?.get("X_HW_HT20")], cipher = cipher(row),
                legacy = air?.get("X_HW_Standard")?.let { if (Regex("11(a|b|g|bg)").matches(it)) true else if (Regex("11.*(n|ac|ax).*").matches(it)) false else null },
                // الاسم wlHide والقيمة معكوسة: الصفر يعني مخفية.
                hidden = when (row["wlHide"]) { "0" -> true; "1" -> false; else -> null },
                wps = wps(basic, domain),
            )
        }
    }

    private fun air() = Js.records(page("html/amp/wlanadv/wlanadvance_com_api.asp"), "stWlanWifi")

    private fun wps(basic: String, domain: String) =
        when (Js.records(basic, "stWpsPin").firstOrNull { it["domain"] == "$domain.WPS" }?.get("Enable")) { "1" -> true; "0" -> false; else -> null }

    private fun cipher(row: Map<String, String>): Cipher? = when (row["BeaconType"]) {
        "Basic" -> cipherOf(row["BasicEncryptionModes"])
        "WPA" -> cipherOf(row["WPAEncryptionModes"])
        "11i" -> cipherOf(row["IEEE11iEncryptionModes"])
        "WPAand11i" -> cipherOf(row["X_HW_WPAand11iEncryptionModes"])
        else -> null
    }

    /** هذا الأمر يغيّر ما يُذكر فيه فقط، فلا كلمة سر تُعاد. البث في صفحة والباقي في أخرى، وكل الفحص قبل أول كتابة. */
    override fun tune(id: String, change: Tune) {
        check(!change.modern && (change.width == null || change.width == Width.W20), "unsupported part")
        val basic = page(WLAN)
        val all = Js.records(basic, "stWlan")
        val row = all.firstOrNull { it["domain"] == id } ?: throw RouterException("no network")
        val targets = ArrayList<Pair<String, String>>()
        val fields = ArrayList<Pair<String, String>>()
        if (change.show) fields += "y.SSIDAdvertisementEnabled" to "1"
        if (change.cipher != null && change.cipher != cipher(row)) {
            val auth = when (row["BeaconType"]) {
                "WPA" -> "WPAAuthenticationMode"
                "11i" -> "IEEE11iAuthenticationMode"
                "WPAand11i" -> "X_HW_WPAand11iAuthenticationMode"
                else -> throw RouterException("no wpa")
            }
            check(change.cipher == Cipher.Aes && cipher(row) != null && row[auth] == PSK, "cipher")
            // ما ترسله صفحة الراوتر حين تختار WPA2.
            fields += listOf("y.BeaconType" to "11i", "y.IEEE11iAuthenticationMode" to PSK, "y.IEEE11iEncryptionModes" to "AESEncryption")
        }
        if (fields.isNotEmpty()) targets += "y" to id
        if (change.wpsOff) {
            check(wps(basic, id) != null, "unreadable wps")
            targets += "z" to "$id.WPS"
            fields += "z.Enable" to "0"
        }
        val radio = ArrayList<Pair<String, String>>()
        change.channel?.let { radio += channel(it) }
        // القناة والعرض ملك التردد كله، والراوتر يحفظهما على شبكته الأولى.
        val main = main(all, id)
        if (change.width != null) {
            check(air().firstOrNull { it["domain"] == main }?.get("X_HW_HT20") in WIDTHS, "unreadable width")
            radio += "y.X_HW_HT20" to "1"
        }
        if (radio.isNotEmpty()) write("set", RADIO, listOf("y" to main), radio)
        if (fields.isNotEmpty()) write("set", WLAN, targets, fields)
    }

    private fun main(all: List<Map<String, String>>, id: String) = all.mapNotNull { it["domain"] }.first { Regex("""\.\d+$""").containsMatchIn(it) && fast(it) == fast(id) }

    private fun fast(domain: String) = domain.substringAfterLast('.').toInt() >= 5

    override fun setWifi(id: String, ssid: String?, password: String?) {
        val targets = listOfNotNull(ssid?.let { "y" to id }, password?.let { "k" to "$id.PreSharedKey.1" })
        write("set", WLAN, targets, listOfNotNull(ssid?.let { "y.SSID" to it }, password?.let { "k.PreSharedKey" to it }))
    }

    override fun setLimit(id: String, limit: Int) = write("set", WLAN, listOf("y" to id), listOf("y.X_HW_AssociateNum" to "$limit"))

    override fun setChannel(id: String, channel: Int) =
        write("set", RADIO, listOf("y" to id), channel(channel))

    private fun channel(channel: Int) = listOf("y.Channel" to "$channel", "y.AutoChannelEnable" to if (channel == 0) "1" else "0")

    private class Rule(val path: String, val ssid: String, val name: String, val mac: String)
    private class Filter(val page: String, val wifi: Boolean)
    private class State(val on: Boolean, val allow: Boolean, val known: Boolean, val rules: List<Rule>)

    private fun state(filter: Filter): State {
        val text = page(filter.page)
        val values = Js.variables(text)
        val at = if (filter.wifi) 3 else 1
        return State(
            on = values["enableFilter"] == "1", allow = values["Mode"] == "1",
            known = values["enableFilter"] in BITS && values["Mode"] in BITS,
            rules = Js.objects(text, "stMacFilter").mapNotNull { row ->
                mac(row.getOrNull(at).orEmpty())?.let { Rule(row[0], if (filter.wifi) row[1] else "", row.getOrNull(2).orEmpty(), it) }
            },
        )
    }

    override fun setBlocked(device: Device, blocked: Boolean) {
        if (!blocked) {
            val lists = FILTERS.map { it to runCatching { state(it) } }
            val mine = lists.map { (filter, state) -> filter to state.getOrNull()?.rules.orEmpty().filter { it.mac == device.mac } }.filter { it.second.isNotEmpty() }
            // قائمة لم تُقرأ قد يكون الجهاز فيها: لا نقول إنه عاد.
            if (mine.isEmpty()) lists.firstNotNullOfOrNull { it.second.exceptionOrNull() }?.let { throw it }
            mine.forEach { (filter, rules) -> write("del", filter.page, listOf("x" to target(filter)), rules.map { it.path to "" }) }
            return
        }
        // لا نعرف أسلكي هو أم لا: القائمتان معًا.
        val plan = FILTERS.filter { device.wired == null || it.wifi != device.wired }.map { filter ->
            val now = state(filter)
            check(now.known, "unreadable filter")
            check(!now.allow, "allow list")
            // تشغيل قائمة مطفأة فيها أجهزة أخرى يقطعها هي أيضًا.
            check(now.on || now.rules.all { it.mac == device.mac }, "sleeping list")
            val slots = (if (filter.wifi) listOf("SSID-1", "SSID-5") else listOf("")).filter { slot -> now.rules.none { it.mac == device.mac && it.ssid == slot } }
            check(slots.all { slot -> now.rules.count { it.ssid == slot } < 8 }, "full")
            Triple(filter, now, slots)
        }
        plan.forEach { (filter, now, slots) ->
            slots.forEach { slot ->
                val label = device.name.orEmpty().filter { it.isLetterOrDigit() && it.code < 128 }.take(20).ifEmpty { "Device" }
                write(
                    "add", filter.page, listOf("x" to target(filter)),
                    if (filter.wifi) listOf("x.SourceMACAddress" to device.mac, "x.DeviceName" to label, "x.SSIDName" to slot, "x.Enable" to "1")
                    else listOf("x.SourceMACAddress" to device.mac, "x.DeviceAlias" to label),
                )
            }
            if (!now.on) write("set", filter.page, listOf("x" to SECURITY), listOf((if (filter.wifi) "x.WlanMacFilterRight" else "x.MacFilterRight") to "1"))
            if (slots.isNotEmpty() || !now.on) check(state(filter).let { after -> after.on && after.rules.any { it.mac == device.mac } }, "not saved")
        }
    }

    private fun target(filter: Filter) = "$SECURITY." + if (filter.wifi) "WLANMacFilter" else "MacFilter"

    override fun reserve(mac: String, ip: String, name: String) = write(
        "add", "html/bbsp/dhcpstatic/dhcpstatic.asp", listOf("x" to "$LAN.LANHostConfigManagement.DHCPStaticAddress"),
        listOf("x.Yiaddr" to ip, "x.Chaddr" to mac, "x.Enable" to "1"),
    )

    /** سطر موزّع العناوين الرئيسي، وسطر عنوان الراوتر نفسه. */
    private fun lan(): Pair<Map<String, String>, Map<String, String>> {
        val text = page(DHCP)
        val row = Js.records(text, "dhcpmainst").firstOrNull { !it["domain"].isNullOrEmpty() }.orEmpty()
        check(isIp(row["startip"]) && isIp(row["endip"]) && ("MainDNS" in row || "DNSServers" in row), "unreadable lan")
        check(row["enable"] == "1", "dhcp off")
        return row to Js.records(text, "stipaddr").firstOrNull { isIp(it["ipaddr"]) }.orEmpty()
    }

    override fun names(): List<String> {
        val (row, own) = lan()
        return given((row["MainDNS"].orEmpty().ifBlank { row["DNSServers"].orEmpty() }).split(','), own["ipaddr"])
    }

    override fun setNames(servers: List<String>) {
        sane(servers)
        lan()
        // هذا الأمر يغيّر ما يُذكر فيه فقط: لا نذكر العنوان ولا المدى فلا يتغيران.
        write("set", DHCP, listOf("z" to "$LAN.LANHostConfigManagement"), listOf("z.X_HW_DNSList" to servers.joinToString(",")))
    }

    // ---- الإعدادات: هذا الراوتر يغيّر ما يُذكر في الطلب وحده.

    override fun settings() = pages().settings(::alive)

    override fun set(changes: List<Change>) = pages().set(changes, ::alive)

    private fun alive() {
        page(DEVICES, post = true)
    }

    private fun pages() = listOf(
        Page(Knob.Power) {
            val all = Js.records(page(WLAN), "stWlan")
            val ids = all.filter { it["enable"] != "0" }.mapNotNull { it["domain"] }.filter { Regex("""\.\d+$""").containsMatchIn(it) }
            val radio = air()
            // القوة ملك التردد كله كالقناة.
            ids.groupBy(::fast).values.map { band ->
                form(RADIO, "y" to main(all, band[0]), band.mapNotNull { id ->
                    number(radio.firstOrNull { it["domain"] == id }?.get("TransmitPower"), 1..100)?.let { Setting(Knob.Power, "$it", id, true, listOf("20", "40", "60", "80", "100")) }
                }) { listOf("y.TransmitPower" to it.value) }
            }
        },
        Page(Knob.Pool, Knob.Lease) {
            val (row, own) = lan()
            listOf(
                form(DHCP, "z" to "$LAN.LANHostConfigManagement", listOf(pool(row["startip"], row["endip"], own["subnetmask"], own["ipaddr"], true), lease(row["leasetime"], true))) {
                    listOf(if (it.knob == Knob.Pool) "z.MaxAddress" to poolEnd(row.getValue("startip"), it.value) else "z.DHCPLeaseTime" to it.value)
                },
            )
        },
        Page(Knob.Upnp) {
            val now = page(UPNP).find1("""enblMainUpnp\s*=\s*['"]([01])['"]""")
            listOf(
                Form(listOfNotNull(now?.let { Setting(Knob.Upnp, onOff(it == "1"), writable = true, choices = SWITCH) })) { changes ->
                    val bit = if (changes.last().value == "on") "1" else "0"
                    val send = { write("set", UPNP, listOf("x" to "$ROOT.X_HW_MainUPnP", "y" to "$ROOT.X_HW_SlvUPnP"), listOf("x.Enable" to bit, "y.Enable" to bit)) }
                    send
                },
            )
        },
        Page(Knob.Firewall) {
            // معنى هذه الأرقام معروف لصفحة هذا الإصدار وحده.
            val now = Js.variables(page(WALL)).takeIf { it["CfgModeWord"] == "DTEDATA2WIFI" }?.get("Tr181FltsecEnable")
            listOf(
                form(WALL, "x" to "$SECURITY.Firewall", listOf(now?.takeIf { it in BITS }?.let { Setting(Knob.Firewall, onOff(it == "1"), writable = true, choices = SWITCH) })) {
                    if (it.value == "on") listOf("x.Enable" to "1", "x.AdvancedLevel" to "$SECURITY.Firewall.Level.1") else listOf("x.Enable" to "0", "x.AdvancedLevel" to "")
                },
            )
        },
        Page(Knob.Dmz) {
            val rows = Js.objects(page(DMZ), "stDMZInfo").filter { it.size > 2 && it[0].startsWith("$ROOT.") && it[1] in BITS }
            val open = rows.filter { it[1] == "1" && isIp(it[2]) }
            val row = open.singleOrNull()
            listOf(
                form(DMZ, "x" to row?.get(0).orEmpty(), listOf(Setting(Knob.Dmz, open.firstOrNull()?.get(2) ?: "off", writable = row?.get(0).orEmpty().endsWith(".X_HW_DMZ"), choices = listOf("off")))) {
                    listOf("x.DMZEnable" to "0", "x.DMZHostIPAddress" to row!![2])
                },
            )
        },
        Page(Knob.Qos, Knob.Cap) {
            val now = speeds()
            val capped = now.on && !now.open && now.down > 0
            if (!now.known) emptyList() else listOf(
                form(QOS, "z" to QUEUE, listOf(Setting(Knob.Qos, onOff(now.on)), Setting(Knob.Cap, if (capped) "${now.down}" else "off", writable = capped && now.up > 0, low = 64, high = 1_000_000))) {
                    listOf("z.X_HW_Bandwidth" to "${now.up}", "z.X_HW_Down_Bandwidth" to it.value)
                },
            )
        },
        // للقراءة فقط: صفحة الاتصال ترسل كل حقوله، ومعها كلمة سر الاشتراك المخفية.
        Page(Knob.Mtu, Knob.Dial) {
            val text = page("html/bbsp/common/getwanlist.asp", post = true) + page("html/bbsp/common/getWanDynamicData.asp")
            fun internet(name: String) = Js.records(text, name).filter { row -> "INTERNET" in (row["ServiceList"] + row["ExServiceList"]).uppercase() }.maxByOrNull { if (it["ConnectionStatus"] == "Connected" || it["Status"] == "Connected") 1 else 0 }
            val ppp = internet("WanPPP")
            // الصفر في صفحته يعني القيمة المعتادة 1492.
            listOf(Form(listOfNotNull(mtu(if (ppp != null) ppp["MaxMRUSize"].let { if (it == "0") "1492" else it } else internet("WanIP")?.get("MaxMTUSize")), dial(ppp?.get("ConnectionTrigger")))))
        },
        Page(Knob.Uptime) {
            listOf(Form(listOfNotNull(number(Js.variables(page("html/ssmp/deviceinfo/deviceinfo.asp"))["dev_uptime"], 1..Int.MAX_VALUE)?.let { Setting(Knob.Uptime, "$it") })))
        },
    )

    private fun form(page: String, target: Pair<String, String>, settings: List<Setting?>, fields: (Change) -> List<Pair<String, String>>) = Form(settings.filterNotNull()) { changes ->
        val all = changes.flatMap(fields).toMap().toList()
        val send = { write("set", page, listOf(target), all) }
        send
    }

    /** صفحة شركات مصر أولًا، ثم القائمة التي تبني منها الصفحة العامة. */
    override fun total(): Long {
        val rows = runCatching { Js.objects(page("html/bbsp/waninfo/waninfo_tedata.asp"), "WANStats").map { listOf(it.getOrNull(2), it.getOrNull(6)) } }.getOrDefault(emptyList()).ifEmpty {
            Js.records(page("html/bbsp/common/wan_list_info.asp") + page("html/bbsp/common/wan_list.asp"), "WaninfoStats").map { listOf(it["BytesSent"], it["BytesReceived"]) }
        }
        check(rows.isNotEmpty(), "no counter")
        return rows.flatten().sumOf { it?.trim()?.toLongOrNull() ?: throw RouterException("no counter") }
    }

    // ---- سقف كل جهاز. الترتيب من صفحة DN8245V.

    /** from: ما يرفعه الجهاز. to: ما ينزّله. */
    private class Limit(val path: String, val policer: String, val from: String?, val to: String?, val kbps: Int?)
    /** open: إصدار بلا سقف لكل البيت. */
    private class Speeds(val known: Boolean, val open: Boolean, val on: Boolean, val up: Int, val down: Int, val policers: Map<String, Int>, val rules: List<Limit>)

    private fun speeds(): Speeds {
        val text = page(QOS)
        val main = Js.objects(text, "QosSmartEnableInfo").firstOrNull().orEmpty()
        val policers = Js.objects(text, "QosSmartRateItem").filter { it.size > 3 && it[0].isNotEmpty() && it[3] == "1" }
            .mapNotNull { row -> row[2].toLongOrNull()?.let { row[0].substringAfterLast('.') to (it / 1000).toInt() } }.toMap()
        return Speeds(
            known = main.getOrNull(1) in BITS, open = Js.variables(text)["QosBandLimitFlag"] == "1", on = main.getOrNull(1) == "1",
            up = main.getOrNull(2)?.toIntOrNull() ?: 0, down = main.getOrNull(3)?.toIntOrNull() ?: 0, policers = policers,
            rules = Js.objects(text, "QosSmartItem").filter { it.size > 18 && it[0].isNotEmpty() }.map { Limit(it[0], it[16], mac(it[17]), mac(it[18]), policers[it[16]]) },
        )
    }

    override fun setSpeed(device: Device, down: Int?, up: Int?) {
        check(listOfNotNull(down, up).all { it in 64..1_000_000 }, "speed")
        val now = speeds()
        fun mine(rule: Limit) = rule.from == device.mac || rule.to == device.mac
        val old = now.rules.filter(::mine)
        val wanted = listOfNotNull(down?.let { "DestMACAddress" to it }, up?.let { "SourceMACAddress" to it })
        if (wanted.isNotEmpty()) {
            check(now.known, "unreadable speeds")
            if (!now.on || (!now.open && (now.up <= 0 || now.down <= 0))) {
                // تشغيل إدارة السرعة يوقظ قواعد قديمة لأجهزة أخرى.
                check(now.on || now.rules.all { mine(it) || (it.policer.toIntOrNull() ?: -1) < 0 }, "sleeping limit")
                val line = Js.records(page("html/ssmp/deviceinfo/dslinfo.asp"), "DSLInfo").firstOrNull().orEmpty()
                // سقف البيت كله: أقصى ما قد يبلغه الخط، لا سرعته اليوم.
                val (top, bottom) = listOf("Upstream", "Downstream").map { way -> listOf("CurrRate", "MaxRate").maxOf { line[way + it]?.toIntOrNull() ?: 0 } }
                check(top > 0 && bottom > 0, "no line speed")
                write("set", QOS, listOf("z" to QUEUE), listOf("z.X_HW_Bandwidth" to "$top", "z.X_HW_Down_Bandwidth" to "$bottom"))
            }
        }
        // السرعات الجديدة قبل حذف القديمة: رفضها يترك الجهاز كما كان.
        val rates = LinkedHashMap<String, String>()
        wanted.forEach { (field, kbps) -> rates[field] = policer(kbps, rates.values) }
        if (old.isNotEmpty()) write("del", QOS, emptyList(), old.map { it.path to "" })
        rates.forEach { (field, policer) ->
            write("add", QOS, listOf("x" to "$QUEUE.Classification"), RULE + ("x.ClassPolicer" to policer) + listOf("x.SourceMACAddress", "x.DestMACAddress").map { it to if (it == "x.$field") device.mac else "" })
        }
        check(speeds().rules.count(::mine) == wanted.size, "not saved")
    }

    /** سرعة لا يستعملها أحد: جهازان على سرعة واحدة يتقاسمانها. */
    private fun policer(kbps: Int, taken: Collection<String>): String {
        fun free() = speeds().let { now -> now.policers.entries.firstOrNull { (id, rate) -> rate == kbps && id !in taken && now.rules.none { it.policer == id } }?.key }
        free()?.let { return it }
        val rate = "${kbps}000"
        write("add", QOS, listOf("y" to "$QUEUE.Policer"), listOf("y.CommittedRate", "y.CommittedBurstSize", "y.PeakRate", "y.PeakBurstSize").map { it to rate } + ("y.PolicerEnable" to "1"))
        return free() ?: throw RouterException("not saved")
    }

    override fun reboot() = write(
        "set", "html/ssmp/devicemanagement/devicemanagement.asp", listOf("x" to "InternetGatewayDevice.X_HW_DEBUG.SMP.DM.ResetBoard"), emptyList(),
    )

    override fun line(): Line {
        val text = page("html/ssmp/deviceinfo/dslinfo.asp")
        val row = Js.objects(text, "DSLInfo").firstOrNull() ?: throw RouterException("no line")
        val named = Js.records(text, "DSLInfo").firstOrNull().orEmpty()
        fun db(pattern: String) = named.entries.firstOrNull { Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(it.key) }?.value?.toDoubleOrNull()?.div(10)
        return Line(
            up = Regex("up|showtime", RegexOption.IGNORE_CASE).containsMatchIn(row.getOrNull(1).orEmpty()) || (row.getOrNull(3)?.toIntOrNull() ?: 0) > 0,
            downRate = row.getOrNull(3)?.toIntOrNull(), upRate = row.getOrNull(2)?.toIntOrNull(),
            downMargin = db("down.*(snr|noise|margin)"), upMargin = db("up.*(snr|noise|margin)"), downLoss = db("down.*atten"),
            maxDown = named.entries.firstOrNull { Regex("down.*max", RegexOption.IGNORE_CASE).containsMatchIn(it.key) }?.value?.toIntOrNull()?.takeIf { it > 0 }, modulation = modulationOf(named["ModulationType"]),
        )
    }

    private fun page(path: String, post: Boolean = false): String {
        val reply = if (post) web.post("/$path", "") else web.get("/$path")
        if (reply.code == 403 || Regex("function GetRandCnt|/login\\.asp").containsMatchIn(reply.text.take(6_000))) throw SessionExpired()
        check(reply.code == 200, "HTTP ${reply.code}")
        return reply.text
    }

    /** رمز الكتابة يُستعمل مرة واحدة، فيُقرأ جديدًا قبل كل طلب. */
    private fun write(verb: String, page: String, targets: List<Pair<String, String>>, fields: List<Pair<String, String>>) {
        val token = page(page).let { it.find1("""id="hwonttoken"[^>]*value="([0-9a-f]+)"""") ?: it.find1("""value="([0-9a-f]+)"[^>]*id="hwonttoken"""") }
            ?: page("html/ssmp/common/GetRandToken.asp", post = true).trim('\uFEFF', ' ', '\n', '\r')
        check(Regex("[0-9a-fA-F]{16,}").matches(token), "no token")
        val query = (targets.map { "${it.first}=${it.second}" } + "RequestFile=$page").joinToString("&")
        val reply = web.form(
            "/${page.substringBeforeLast('/')}/$verb.cgi?$query", *(fields + ("x.X_HW_Token" to token)).toTypedArray(),
            headers = mapOf("Referer" to "${web.base}/$page"), timeout = 35_000,
        )
        if ("function GetRandCnt" in reply.text.take(6_000)) throw SessionExpired()
        val error = reply.text.find1("""err(?:or)?Code\s*=\s*['"]?(0x[0-9a-f]+|\d+)""")
        check(reply.code < 400 && (error == null || error.removePrefix("0x").trimStart('0').isEmpty()), "ont error ${reply.code} $error")
    }

    private companion object {
        const val DEVICES = "html/bbsp/common/GetLanUserDevInfo.asp"
        const val WLAN = "html/amp/wlanbasic/WlanBasic.asp"
        const val RADIO = "html/amp/wlanadv/WlanAdvance.asp"
        const val PSK = "PSKAuthentication"
        /** كما ترقّمها صفحته: ‏20/40 و20 و40 و20/40/80. */
        val WIDTHS = mapOf("0" to Width.Auto, "1" to Width.W20, "2" to Width.W40, "3" to Width.Auto)
        const val DHCP = "html/bbsp/dhcpservercfg/dhcp2.asp"
        const val ROOT = "InternetGatewayDevice"
        const val SECURITY = "$ROOT.X_HW_Security"
        const val UPNP = "html/bbsp/upnp/upnp.asp"
        const val WALL = "html/bbsp/firewalllevel/firewalllevel.asp"
        const val DMZ = "html/bbsp/dmz/dmz_dtedata.asp"
        const val QOS = "html/bbsp/qosconfig/qosconfig.asp"
        const val QUEUE = "$ROOT.QueueManagement"
        /** ما ترسله الصفحة لقاعدة جهاز واحد. الخطأ الإملائي في الاسم الأول من الراوتر نفسه. */
        val RULE = listOf("x.X_HW_Dircetion" to "inbound", "x.ClassInterface" to "ALLLAN", "x.X_HW_OutHardwareQueue" to "0") +
            listOf("DestIP", "DestMask", "SourceIP", "SourceMask").map { "x.$it" to "" } +
            listOf("Protocol", "DestPort", "DestPortRangeMax", "SourcePort", "SourcePortRangeMax", "DSCPMark", "EthernetPriorityMark").map { "x.$it" to "-1" }
        const val LAN = "InternetGatewayDevice.LANDevice.1"
        val BITS = setOf("0", "1")
        val FILTERS = listOf(Filter("html/bbsp/wlanmacfilter/wlanmacfilter.asp", true), Filter("html/bbsp/macfilter/macfilter.asp", false))
    }
}

/** بيانات صفحات هواوي مكتوبة ‎new Name("a","b")‎ وvar x='..'. تُقرأ نصًا ولا تُنفّذ. */
internal object Js {
    fun objects(text: String, vararg names: String): List<List<String>> = Regex("""new\s+(\w+)\s*\(""").findAll(text)
        .filter { it.groupValues[1] in names }.mapNotNull { arguments(text, it.range.last + 1) }.toList()

    fun variables(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        Regex("""var\s+(\w+)\s*=\s*(?:'((?:[^'\\\n]|\\.)*)'|"((?:[^"\\\n]|\\.)*)"|(-?\d+))\s*;""").findAll(text).forEach { m ->
            val value = m.groupValues[4].ifEmpty { decode(m.groupValues[2].ifEmpty { m.groupValues[3] }) }
            if (out[m.groupValues[1]].isNullOrEmpty()) out[m.groupValues[1]] = value
        }
        return out
    }

    /** ترتيب الأعمدة يختلف بين الإصدارات، والصفحة تصرّح به في تعريف الدالة نفسها. */
    fun records(text: String, name: String): List<Map<String, String>> {
        val fields = Regex("""function\s+$name\s*\(([^)]*)\)""").find(text)?.groupValues?.get(1)?.split(',')?.map(String::trim).orEmpty()
        return objects(text, name).map { row -> fields.mapIndexed { i, field -> field to row.getOrElse(i) { "" } }.toMap() }
    }

    private fun arguments(text: String, from: Int): List<String>? {
        val out = ArrayList<String>()
        var i = from
        while (i < text.length) {
            val c = text[i]
            when {
                c.isWhitespace() || c == ',' -> i++
                c == ')' -> return out
                c == '"' || c == '\'' -> {
                    var j = i + 1
                    while (j < text.length && text[j] != c) j += if (text[j] == '\\') 2 else 1
                    if (j > text.length) return null
                    out += decode(text.substring(i + 1, j.coerceAtMost(text.length)))
                    i = j + 1
                }
                else -> {
                    var j = i
                    while (j < text.length && text[j] != ',' && text[j] != ')') j++
                    out += text.substring(i, j).trim()
                    i = j
                }
            }
        }
        return null
    }

    /** الأسماء العربية تصل بايتًا بايتًا بصيغة ‎\xNN. */
    private fun decode(text: String): String {
        if ('\\' !in text) return text
        val plain = Regex("""\\(x[0-9a-fA-F]{2}|u[0-9a-fA-F]{4}|.)""").replace(text) { m ->
            val body = m.groupValues[1]
            val char = if (body.length > 1) body.drop(1).toInt(16).toChar() else when (body[0]) { 'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; else -> body[0] }
            "$char"
        }
        if (plain.any { it.code > 0xFF } || plain.none { it.code in 0x80..0xFF }) return plain
        val utf8 = String(plain.toByteArray(Charsets.ISO_8859_1))
        return if ('\uFFFD' in utf8) plain else utf8
    }
}
