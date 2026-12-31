package com.khaled.mawja.router

import java.io.IOException

/**
 * واجهة ‏TP-Link القديمة: ‏TD-W8961N/ND وTD-W8951ND وTD-W8901G وTD-W8151N، ومعها راوترات كثيرة بالمعالج نفسه.
 * الصفحات نماذج HTML: نقرأ النموذج كاملًا ونغيّر حقلًا ونعيده.
 */
class Trendchip(web: Web, private val basic: Boolean) : Router(web) {
    override val family = Family.Trendchip
    override val skills = setOf(
        Skill.Devices, Skill.Name, Skill.Channel, Skill.Block, Skill.Reboot, Skill.Line, Skill.Names, Skill.Tune, Skill.Modulation, Skill.GDmt, Skill.Remote,
        Skill.Settings, Skill.Login,
    )
    override val parts = setOf(Part.Channel, Part.Width, Part.Cipher, Part.Modern, Part.Show, Part.WpsOff)

    private var authorization = emptyMap<String, String>()

    override fun login(user: String, password: String): Login {
        if (basic) {
            authorization = mapOf("Authorization" to "Basic " + base64("$user:$password"))
            val reply = web.get(STATUS, authorization)
            return if (reply.code == 401) Login.Wrong() else if (reply.code == 200) Login.Ok else Login.Failed
        }
        web.referer = "${web.base}/login_security.html"
        // حقل Login_Pwd لا يحمل كلمة السر الحقيقية: الراوتر يقرأ البصمتين فقط.
        web.form(
            "/Forms/login_security_1",
            "tipsFlag" to "0", "timevalue" to "0", "Login_Name" to user, "Login_Pwd" to "0",
            "uiWebLoginhiddenUsername" to md5(user), "uiWebLoginhiddenPassword" to md5(password),
        )
        web.referer = null
        if (web.cookies["C1"] == "%00") return Login.Wrong()
        val status = web.get(STATUS)
        return if (expired(status)) Login.Wrong() else if (status.code == 200) Login.Ok else Login.Failed
    }

    override fun info(): Info = Info(firmware = Forms.plain(page(STATUS)).find1("""Firmware Version\s*:?\s*(\S+(?:\s+Build\s*\S+)?)"""))

    override fun devices(): List<Device> {
        val status = page(STATUS)
        val wireless = Forms.rows(status).filter { it.size == 2 && it[0].toIntOrNull() != null }.mapNotNull { mac(it[1]) }.toSet()
        val leases = Forms.rows(runCatching { page("/basic/home_dhcplist.htm") }.getOrDefault("")).mapNotNull { row ->
            val mac = row.firstNotNullOfOrNull { cell -> cell.takeIf { it.count { c -> c == ':' || c == '-' } == 5 }?.let(::mac) } ?: return@mapNotNull null
            val ip = row.firstOrNull { Regex("""\d+(\.\d+){3}""").matches(it) }
            Device(mac, ip, row.first().takeIf { it != ip && mac(it) == null && it.any(Char::isLetter) }, wired = mac !in wireless)
        }
        val blocked = blockedNow()
        val known = leases.map { it.mac }.toSet()
        val others = (wireless + blocked).filter { it !in known }.map { Device(it, wired = if (it in wireless) false else null, online = it in wireless) }
        return (leases + others).map { it.copy(blocked = it.mac in blocked) }
    }

    override fun wifi(): List<RouterWifi> {
        val form = Forms.fields(page(WLAN)).toMap()
        val ssid = form["ESSID"] ?: throw RouterException("no wifi form")
        return listOf(
            RouterWifi("0", ssid, password = form["PreSharedKey"]?.takeUnless { it.isEmpty() || it.all { c -> c == '*' } }, channel = form["Channel_ID"]?.toIntOrNull(16),
                width = when (form["WLANChannelBandwidth"]) { "20 MHz" -> Width.W20; "40 MHz" -> Width.W40; "Auto" -> Width.Auto; else -> null },
                cipher = when {
                    form["WEP_Selection"]?.startsWith("WEP") == true -> Cipher.Wep
                    form["WEP_Selection"]?.contains("WPA") != true -> null
                    form["TKIP_Selection"] == "TKIP" -> Cipher.Tkip
                    form["TKIP_Selection"] == "TKIP/AES" -> Cipher.Mixed
                    form["TKIP_Selection"] == "AES" -> Cipher.Aes
                    else -> null
                },
                legacy = form["WirelessMode"]?.let { !it.endsWith("n") },
                hidden = form["ESSID_HIDE_Selection"]?.let { it == "1" },
                wps = form["UseWPS_Selection"]?.let { it == "0" },
            ),
        )
    }

    override fun setWifi(id: String, ssid: String?, password: String?) = save { form ->
        form.with(*listOfNotNull(ssid?.let { "ESSID" to it }, password?.let { "PreSharedKey" to it }).toTypedArray())
    }

    override fun setChannel(id: String, channel: Int) = save { form ->
        form.with("Channel_ID" to "%08x".format(channel))
    }

    override fun tune(id: String, change: Tune) {
        val plain = change.copy(modern = false, wpsOff = false)
        // المتصفح ينتقل إلى صفحة أخرى حين يتغير الوضع أو WPS، فحقولها هي التي تُحفظ.
        if (change.modern) save(WLAN_N) { form -> form.with("WirelessMode" to "802.11b+g+n", "WirelessModeNogn" to "802.11b+g+n").tuned(plain) }
        if (change.wpsOff) save(WLAN_NO_WPS) { form ->
            check(form.toMap()["UseWPS_Selection"] == "1", "wps page")
            if (change.modern) form else form.tuned(plain)
        }
        if (!change.modern && !change.wpsOff) save { it.tuned(plain) }
    }

    private fun List<Pair<String, String>>.tuned(change: Tune): List<Pair<String, String>> {
        val now = toMap()
        val next = buildList {
            change.channel?.let { add("Channel_ID" to "%08x".format(it)) }
            if (change.width != null) {
                check(change.width == Width.W20 && now["WLANChannelBandwidth"] != null, "width")
                add("WLANChannelBandwidth" to "20 MHz")
            }
            if (change.cipher != null) {
                check(change.cipher == Cipher.Aes && now["TKIP_Selection"] != null && now["WEP_Selection"]?.contains("WPA") == true, "cipher")
                add("TKIP_Selection" to "AES")
                if (now["WEP_Selection"] == "WPA-PSK") add("WEP_Selection" to "WPA2-PSK")
            }
            if (change.show) add("ESSID_HIDE_Selection" to "0")
        }
        return with(*next.toTypedArray())
    }

    override fun modulation(): Modulation = MODES.entries.firstOrNull { it.value == Forms.fields(page(ADSL)).toMap()["ModulationType"] }?.key ?: throw RouterException("no adsl form")

    override fun setModulation(mode: Modulation) {
        val html = page(ADSL)
        val name = MODES.getValue(mode)
        check(name in Forms.options(html, "ModulationType"), "no such mode")
        send("/Forms/adv_adsl_1", Forms.fields(html).with("ModulationType" to name), ADSL)
    }

    /** قائمة الدخول معطلة تعني أن الكل يدخل، ومنهم من على الإنترنت. */
    override fun remote(): Boolean = reachable("Web")

    private fun reachable(service: String): Boolean {
        val html = page(ACL)
        return when (Forms.fields(html).toMap()["ACL_active"]) {
            "0" -> true
            "1" -> Forms.rows(html).any { row ->
                row.size == 5 && row[0].toIntOrNull() != null && row[1] == "Yes" && row[2].startsWith(NONE) && row[3] in setOf("ALL", service) && row[4] in setOf("WAN", "Both")
            }
            else -> throw RouterException("no acl form")
        }
    }

    private fun blockedNow(): Set<String> {
        val form = runCatching { Forms.fields(page(WLAN)) }.getOrDefault(emptyList())
        val on = form.any { it == "WLAN_FltActive" to "1" } && form.any { it.first == "WLAN_FltAction" && it.second.endsWith("1") }
        return if (on) filters(form).filter { it != EMPTY }.toSet() else emptySet()
    }

    private fun filters(form: List<Pair<String, String>>) = form.filter { it.first == "WLANFLT_MAC" }.map { mac(it.second) ?: EMPTY }

    override fun setBlocked(device: Device, blocked: Boolean) = save { form ->
        val now = form.toMap()
        val active = now["WLAN_FltActive"] == "1"
        val list = filters(form).filter { it != EMPTY }
        // قائمة سماح تعني أن الإضافة تسمح بدل أن تمنع. وقائمة قديمة مطفأة قد تمنع أجهزة لا نعرفها.
        if (active) check(now["WLAN_FltAction"]?.endsWith("1") == true, "allow list")
        val next = when {
            !blocked -> list - device.mac
            active -> (list + device.mac).distinct()
            else -> listOf(device.mac)
        }
        check(next.size <= SLOTS, "full")
        val cells = (next + List(SLOTS) { EMPTY }).take(SLOTS)
        form.filter { it.first != "WLANFLT_MAC" }
            .with("WLAN_FltActive" to if (next.isEmpty()) "0" else "1", "WLAN_FltAction" to "00000001") + cells.map { "WLANFLT_MAC" to it }
    }

    override fun reboot() {
        // القيمة 1 تعيد ضبط المصنع: لا تُكتب هنا أبدًا.
        send("/Forms/tools_system_1", listOf("restoreFlag" to "0"), "/maintenance/tools_system.htm")
    }

    override fun line(): Line {
        val status = page(STATUS)
        val rows = Forms.rows(status)
        fun pair(label: String): List<Double> = rows.firstOrNull { row -> row.any { it.contains(label, ignoreCase = true) } && row.count { it.toDoubleOrNull() != null } >= 1 }
            ?.mapNotNull(String::toDoubleOrNull).orEmpty()
        val state = Forms.plain(status).find1("""Line State\s*:?\s*(\w+)""").orEmpty()
        val rate = pair("Data Rate")
        val margin = pair("SNR Margin")
        return Line(
            up = state.equals("Showtime", true) || state.equals("Up", true) || (rate.firstOrNull() ?: 0.0) > 0,
            downRate = rate.getOrNull(0)?.toInt(), upRate = rate.getOrNull(1)?.toInt(),
            downMargin = margin.getOrNull(0), upMargin = margin.getOrNull(1),
            downLoss = pair("Line Attenuation").getOrNull(0),
            maxDown = pair("Max Rate").getOrNull(0)?.toInt(),
            modulation = Forms.plain(status).find1("""Modulation\s*:?\s*(\S+)""")?.uppercase()?.let { name ->
                when { "ADSL2+" in name || "2PLUS" in name -> Modulation.Adsl2Plus; "ADSL2" in name -> Modulation.Adsl2; "DMT" in name -> Modulation.GDmt; else -> null }
            },
            crc = pair("CRC").getOrNull(0)?.toLong(),
        )
    }

    /** نموذج الشبكة المنزلية كاملًا، وخيارات مصدر الأسماء فيه. */
    private fun lan(): Pair<List<Pair<String, String>>, Map<String, String>> {
        // هذه الصفحة قد تعرض توزيع العناوين مفعّلًا وهو مطفأ، فيشغّله حفظها. لذلك نسأل صفحة الحالة أولًا.
        check(Forms.plain(page(STATUS)).find1("""DHCP Server\s*:?\s*(\w+)""").equals("Enabled", ignoreCase = true), "dhcp off")
        val html = page(LAN)
        val form = Forms.fields(html)
        val now = form.toMap()
        check(
            listOf("uiViewIPAddr", "uiViewNetMask", "dhcp_StartIP").all { isIp(now[it]) } &&
                listOf("sysPoolCount", "dhcp_LeaseTime").all { now[it]?.toIntOrNull() != null } && now["dhcpTypeRadio"] == "1" &&
                listOf("uiViewDNSRelay", MARK1, MARK2).all { it in html },
            "unreadable lan",
        )
        return form to Forms.options(html, "uiViewDNSRelay")
    }

    private fun source(options: Map<String, String>, label: String) =
        options.entries.singleOrNull { it.key.contains(label, ignoreCase = true) }?.value ?: throw RouterException("unknown dns relay")

    override fun names(): List<String> {
        val (form, options) = lan()
        val now = form.toMap()
        return when (now["uiViewDNSRelay"]) {
            source(options, AUTO) -> emptyList()
            source(options, USER) -> given(listOf(now[MARK1], now[MARK2]), now["uiViewIPAddr"])
            else -> throw RouterException("unknown dns relay")
        }
    }

    override fun setNames(servers: List<String>) {
        sane(servers)
        val (form, options) = lan()
        val next = if (servers.isEmpty()) {
            form.with("uiViewDNSRelay" to source(options, AUTO)).asSent(options)
        } else {
            form.with("uiViewDNSRelay" to source(options, USER), MARK1 to servers[0], MARK2 to (servers.getOrNull(1) ?: NONE))
        }
        send("/Forms/home_lan_1", next, LAN)
    }

    /** المتصفح لا يرسل الخانتين مع «تلقائي» لأن الصفحة تعطّلهما. */
    private fun List<Pair<String, String>>.asSent(options: Map<String, String>) =
        if (toMap()["uiViewDNSRelay"] == source(options, AUTO)) filter { it.first != MARK1 && it.first != MARK2 } else this

    // ---- الإعدادات. الأسماء والحدود من فحوص الصفحات نفسها.

    /** كل مجموعة صفحة: تعطّل واحدة لا يُضيع غيرها. */
    private val groups: List<Pair<Set<Knob>, () -> List<Setting>>> = listOf(
        setOf(Knob.Power, Knob.ShortGi) + RANGES.keys to ::airNow,
        setOf(Knob.Bitswap, Knob.Sra) to ::dslNow,
        setOf(Knob.Pool, Knob.Lease) to ::homeNow,
        setOf(Knob.Upnp) to { listOfNotNull(word(field(UPNP, "UPnP_active"))?.let { Setting(Knob.Upnp, it, writable = true, choices = SWITCH) }) },
        setOf(Knob.Firewall) to { listOfNotNull(word(field(FIREWALL, "firewallTypeRadio"))?.let { Setting(Knob.Firewall, it, writable = true, choices = SWITCH) }) },
        // زر هذه الصفحة «أضف قاعدة»: لا نعرف كيف تحفظ المفتاح وحده.
        setOf(Knob.Qos) to { listOfNotNull(word(field(QOS, "Qos_active"))?.let { Setting(Knob.Qos, it) }) },
        // ‏SPI يرد كل ما يبدأ من الإنترنت مهما قالت قائمة الدخول.
        setOf(Knob.Ping) to { listOf(Setting(Knob.Ping, if (field(FIREWALL, "spiTypeRadio") != "1" && reachable("Ping")) ON else OFF)) },
        setOf(Knob.Mtu, Knob.Dial) to ::wanNow,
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
        }.associate { it.knob to it.value }
        // نجهّز كل النماذج قبل أن نرسل أولها.
        val sends = ArrayList<() -> Unit>()
        fun form(from: String, path: String, mark: String, change: (List<Pair<String, String>>) -> List<Pair<String, String>>) {
            val form = Forms.fields(page(from))
            check(form.any { it.first == mark }, "no form")
            val next = change(form)
            sends += { send(path, next, from) }
        }
        need[Knob.Upnp]?.let { value -> form(UPNP, "/Forms/rpUPNP_1", "UPnP_active") { it.with("UPnP_active" to bit(value)) } }
        need[Knob.Firewall]?.let { value -> form(FIREWALL, "/Forms/adv_firewall_1", "firewallTypeRadio") { it.with("firewallTypeRadio" to bit(value)) } }
        if (Knob.Pool in need || Knob.Lease in need) {
            val (form, options) = lan()
            val fields = listOfNotNull(need[Knob.Pool]?.let { "sysPoolCount" to it }, need[Knob.Lease]?.let { "dhcp_LeaseTime" to it })
            val next = form.with(*fields.toTypedArray()).asSent(options)
            sends += { send("/Forms/home_lan_1", next, LAN) }
        }
        val checks = CHECKS.filterKeys { it in need }
        if (checks.isNotEmpty()) {
            form(ADSL, "/Forms/adv_adsl_1", "ModulationType") { form ->
                // المربع المطفأ لا يرسله المتصفح أصلًا.
                form.filter { it.first !in checks.values } + checks.filterKeys { need[it] == ON }.map { it.value to "on" }
            }
        }
        val air = listOfNotNull(
            need[Knob.Power]?.let { value -> "AdvWlan_slPower" to POWERS.entries.first { it.value == value }.key },
            need[Knob.ShortGi]?.let { "WLANGuardInterval" to if (it == ON) SHORT else LONG },
        ) + RANGES.mapNotNull { (knob, range) -> need[knob]?.let { range.first to it } }
        // الواي فاي أخيرًا: قد يقطعنا نحن.
        if (air.isNotEmpty()) sends += ready { it.with(*air.toTypedArray()) }
        sends.forEach { it() }
    }

    private fun field(path: String, name: String) = Forms.fields(page(path)).toMap()[name]

    private fun bit(value: String) = if (value == ON) "1" else "0"

    private fun word(text: String?) = when (text) { "1" -> ON; "0" -> OFF; else -> null }

    private fun airNow(): List<Setting> {
        val form = Forms.fields(page(WLAN)).toMap()
        if (form["wlan_APenable"] == "0") return emptyList()
        return listOfNotNull(
            POWERS[form["AdvWlan_slPower"]]?.let { Setting(Knob.Power, it, "0", writable = true, choices = POWERS.values.toList()) },
            when (form["WLANGuardInterval"]) { SHORT -> ON; LONG -> OFF; else -> null }?.let { Setting(Knob.ShortGi, it, "0", writable = true, choices = SWITCH) },
        ) + RANGES.mapNotNull { (knob, range) ->
            form[range.first]?.toIntOrNull()?.let { Setting(knob, "$it", "0", writable = true, low = range.second.first, high = range.second.last) }
        }
    }

    private fun dslNow(): List<Setting> {
        val html = page(ADSL)
        val now = Forms.fields(html).toMap()
        return CHECKS.filterValues { "\"$it\"" in html }.map { (knob, name) -> Setting(knob, if (name in now) ON else OFF, writable = true, choices = SWITCH) }
    }

    private fun homeNow(): List<Setting> {
        val now = lan().first.toMap()
        val start = now.getValue("dhcp_StartIP")
        val first = start.substringAfterLast('.').toInt()
        val own = now.getValue("uiViewIPAddr").takeIf { it.substringBeforeLast('.') == start.substringBeforeLast('.') }?.substringAfterLast('.')?.toInt()
        // الصفحة لا تقبل ما يخرج عن الشبكة، ونقف قبل عنوان الراوتر.
        val high = (if (own != null && own > first) own else 255) - first
        // صفر عندها يعني المدة المعتادة.
        val lease = now.getValue("dhcp_LeaseTime").let { if (it == "0") "259200" else it }
        return listOf(
            Setting(Knob.Pool, now.getValue("sysPoolCount"), writable = own != null && high > 0 && now["uiViewNetMask"] == "255.255.255.0", low = 1, high = high),
            Setting(Knob.Lease, lease, writable = true, low = 60, high = 999_999),
        )
    }

    /** للقراءة: الصفحة تملأ كلمة سر الاشتراك بعد فتحها، فإعادة نموذجها كما نقرؤه يمسحها ويقطع الإنترنت. */
    private fun wanNow(): List<Setting> {
        // قائمة الراوتر تشير إلى صفحة نوع الاتصال الحالي، وغيرها يعرض قيم المصنع.
        val path = "/" + (page(MENU).find1("""href\s*=\s*["']?/?(basic/home_wan_\w+\.htm)""") ?: throw RouterException("no wan page"))
        val now = Forms.fields(page(path)).toMap()
        // الصفحة تعرض خطًا واحدًا من ثمانية: نصدّقها إن كان هو العامل.
        val up = Forms.rows(page(STATUS)).filter { it.firstOrNull()?.startsWith("PVC") == true && it.last().equals("Up", ignoreCase = true) }.map { it[0] }
        check(up.singleOrNull() == "PVC${now["wan_VC"]}" && now["wan_VCStatus"] == "1", "other circuit")
        return listOfNotNull(
            now["wan_TCPMTU"]?.toIntOrNull()?.takeIf { it > 0 }?.let { Setting(Knob.Mtu, "$it") },
            if (now["wanTypeRadio"] == "Two") DIALS[now["wan_ConnectSelect"]]?.let { Setting(Knob.Dial, it) } else null,
        )
    }

    /** الصفحة تعرض المستخدم admin ثابتًا، وتقبل من 1 إلى 30 محرفًا لاتينيًا بلا فراغ. */
    override fun setLogin(user: String, old: String, password: String) {
        check(password.length in 1..30 && password.all { it in '!'..'~' }, "bad password")
        check(login(user, old) == Login.Ok, "old password")
        val form = Forms.fields(page(ADMIN))
        val names = listOf("uiViewTools_Password", "uiViewTools_PasswordConfirm")
        check(names.all { name -> form.any { it.first == name } }, "no form")
        send("/Forms/tools_admin_1", form.with(*names.map { it to password }.toTypedArray()), ADMIN)
        if (login(user, password) != Login.Ok) {
            login(user, old)
            throw RouterException("not saved")
        }
    }

    /** from: صفحة غير الأساسية تُقبل فقط إن حملت الشبكة الحالية نفسها، لا قيم المصنع. */
    private fun save(from: String = WLAN, change: (List<Pair<String, String>>) -> List<Pair<String, String>>) = ready(from, change)()

    /** يقرأ ويفحص، ويعيد الإرسال ليُنفّذ لاحقًا. */
    private fun ready(from: String = WLAN, change: (List<Pair<String, String>>) -> List<Pair<String, String>>): () -> Unit {
        val form = Forms.fields(page(from))
        check(form.any { it.first == "ESSID" }, "no wifi form")
        if (from != WLAN) {
            val now = Forms.fields(page(WLAN)).toMap()
            check(listOf("ESSID", "PreSharedKey", "WEP_Selection").all { form.toMap()[it] == now[it] }, "other page")
        }
        val next = change(form)
        // كلمة سر محجوبة تعود نجومًا: إرسالها يجعل النجوم هي كلمة السر الجديدة.
        check(next.toMap()["PreSharedKey"]?.contains("**") != true, "masked password")
        return { send("/Forms/home_wlan_1", next.with("wlanWEBFlag" to "0"), from) }
    }

    private fun send(path: String, fields: List<Pair<String, String>>, from: String) {
        web.referer = web.base + from
        try {
            web.post(path, Web.encode(fields), authorization, timeout = 20_000)
        } finally {
            web.referer = null
        }
    }

    private fun page(path: String): String {
        val reply = web.get(path, authorization)
        if (expired(reply)) throw SessionExpired()
        // نسخ أحدث تحمل صفحة الواي فاي باسم آخر.
        if (path == WLAN && (reply.code == 404 || "<form" !in reply.text.lowercase())) return page(WLAN_N)
        return reply.text
    }

    private fun expired(reply: Reply) = reply.code == 401 || "login_security" in reply.url || "rpAuth" in reply.url || "Forms/rpAuth_1" in reply.text || "Forms/login_security_1" in reply.text

    private companion object {
        const val STATUS = "/status/status_deviceinfo.htm"
        const val WLAN = "/basic/home_wlan.htm"
        const val WLAN_N = "/basic/home_wlan_11bgn.htm"
        const val WLAN_NO_WPS = "/basic/home_wlan_wps_disable.htm"
        const val ADSL = "/advanced/adv_adsl.htm"
        const val ACL = "/access/access_acl.htm"
        const val UPNP = "/access/access_upnp.htm"
        const val FIREWALL = "/advanced/adv_firewall.htm"
        const val QOS = "/advanced/adv_qos.htm"
        const val ADMIN = "/maintenance/tools_admin.htm"
        const val MENU = "/navigation-basic.html"
        const val ON = "on"
        const val OFF = "off"
        const val SHORT = "AUTO"
        const val LONG = "800 nsec"
        val SWITCH = listOf(ON, OFF)
        /** الراوتر لا يذكر كم بالمئة تعني Medium وLow، فلا نخترع لهما رقمًا. */
        val POWERS = mapOf("High" to "100")
        val CHECKS = mapOf(Knob.Bitswap to "adslcfgBitswapEnableCheck", Knob.Sra to "adslcfgSRAEnableCheck")
        val DIALS = mapOf("Connect_Keep_Alive" to "always", "Connect_on_Demand" to "demand", "ConnectManually" to "manual")
        val RANGES = mapOf(
            Knob.Beacon to ("BeaconInterval" to 20..1000), Knob.Rts to ("RTSThreshold" to 1500..2347),
            Knob.Fragment to ("FragmentThreshold" to 256..2346), Knob.Dtim to ("DTIM" to 1..255),
        )

        fun Setting.accepts(value: String): Boolean = writable && when {
            value == this.value -> true
            choices.isNotEmpty() -> value in choices
            // الصفحة لا تقبل حجم تجزئة فرديًا.
            knob == Knob.Fragment && (value.toIntOrNull() ?: 1) % 2 != 0 -> false
            else -> value.toIntOrNull()?.let { "$it" == value && it in low!!..high!! } == true
        }

        val MODES = mapOf(Modulation.Auto to "Auto Sync-Up", Modulation.Adsl2Plus to "ADSL2+", Modulation.Adsl2 to "ADSL2", Modulation.GDmt to "G.DMT")
        const val LAN = "/basic/home_lan.htm"
        const val MARK1 = "uiViewDns1Mark"
        const val MARK2 = "uiViewDns2Mark"
        const val AUTO = "Auto Discovered"
        const val USER = "User Discovered"
        const val EMPTY = "00:00:00:00:00:00"
        const val SLOTS = 8
    }
}
