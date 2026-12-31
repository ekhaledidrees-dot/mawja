package com.khaled.mawja.router

/** ‏TD-W8961N الإصدار الخامس: الاسم نفسه وواجهة مختلفة تمامًا، صفحاتها form2*.cgi. */
class Realtek(web: Web) : Router(web) {
    override val family = Family.Realtek
    override val skills = setOf(Skill.Devices, Skill.Name, Skill.Channel, Skill.Limit, Skill.Block, Skill.Reboot, Skill.Line, Skill.Tune, Skill.Settings)
    override val parts = setOf(Part.Channel, Part.Width, Part.Modern)

    override val noLimit = 0

    override fun login(user: String, password: String): Login {
        val reply = web.form("/login.cgi", "usernameEncrypt" to md5(user), "passwordEncrypt" to md5(password), "submit.htm?login.htm" to "Send")
        return if ("index.htm" in reply.text || "index.htm" in reply.url) Login.Ok else Login.Wrong()
    }

    override fun logout() {
        web.form("/logout.cgi", "logout" to "LOGOUT")
    }

    override fun info(): Info {
        val text = Forms.plain(page("/status.htm"))
        return Info("TD-W8961N", text.find1("""Firmware Version\s*:?\s*(\S+)"""))
    }

    override fun devices(): List<Device> {
        val blocked = runCatching { rules() }.getOrDefault(emptyMap()).keys
        // هذه الصفحة وحدها تحتاج قرابة نصف دقيقة على الراوتر الحقيقي.
        val leases = Forms.rows(page("/dhcptbl.htm", 45_000)).mapNotNull { row ->
            val mac = row.firstNotNullOfOrNull { cell -> cell.takeIf { Regex("""[0-9a-fA-F]{2}([:-][0-9a-fA-F]{2}){5}|[0-9a-fA-F]{12}""").matches(it) }?.let(::mac) }
                ?: return@mapNotNull null
            Device(mac, row.firstOrNull { Regex("""\d+(\.\d+){3}""").matches(it) }, row.first().takeIf { mac(it) == null && it.any(Char::isLetter) }, blocked = mac in blocked)
        }
        return leases + blocked.filter { mac -> leases.none { it.mac == mac } }.map { Device(it, online = false, blocked = true) }
    }

    override fun wifi(): List<RouterWifi> {
        val html = page(BASIC)
        val form = Forms.fields(html).toMap()
        val security = Forms.fields(runCatching { page("/wlwpa.htm") }.getOrDefault("")).toMap()
        return listOf(
            RouterWifi(
                "0", form["ssid"] ?: throw RouterException("no wifi form"),
                password = security["pskValue"]?.takeUnless { it.isEmpty() || it.all { c -> c == '*' } },
                channel = form["chan"]?.toIntOrNull(), limit = limit(),
                width = chosen(html, "chanwid")?.let(::width), legacy = chosen(html, "band")?.let(::standards)?.none { it == "N" || it == "AC" || it == "AX" },
            ),
        )
    }

    /** المكتوب أمام الخيار المحدد. ‏null: الصفحة تحدده ببرمجتها فلا نعرفه، وإرسال أول خيار بدله يغيّره. */
    private fun chosen(html: String, name: String): String? {
        val list = Regex("""<select\b[^>]*\bname\s*=\s*["']?$name\b[^>]*>(.*?)</select>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(html)
        return list?.let { Regex("""<option\b[^>]*\sselected[^>]*>([^<]*)""", RegexOption.IGNORE_CASE).find(it.groupValues[1]) }?.groupValues?.get(1)?.trim()
    }

    /** أرقام القوائم لا معنى موثّقًا لها، فنأخذ المعنى من الكلام المكتوب أمامها في صفحة الراوتر نفسها. */
    private fun width(label: String): Width? = when {
        Regex("""20\s*M(Hz)?""", RegexOption.IGNORE_CASE).matches(label) -> Width.W20
        Regex("""40\s*M(Hz)?""", RegexOption.IGNORE_CASE).matches(label) -> Width.W40
        Regex("""auto|20\s*(M(Hz)?)?\s*/\s*40\s*M(Hz)?""", RegexOption.IGNORE_CASE).matches(label) -> Width.Auto
        else -> null
    }

    /** مثل ‎2.4 GHz (B+G+N). */
    private fun standards(label: String): Set<String>? =
        label.uppercase().find1("""^(?:2\.4\s*GHZ)?\s*\(?((?:B|G|N|AC|AX)(?:\s*\+\s*(?:B|G|N|AC|AX))*)\)?$""")?.split('+')?.map(String::trim)?.toSet()

    override fun tune(id: String, change: Tune) {
        check(change.cipher == null && !change.show && !change.wpsOff && (change.width == null || change.width == Width.W20), "unsupported part")
        val html = page(BASIC)
        val form = Forms.fields(html).toMap()
        check(clear(html), "unreadable wifi form")
        fun pick(name: String, fits: (String) -> Boolean) =
            Forms.options(html, name).entries.singleOrNull { fits(it.key) }?.value ?: throw RouterException("no such $name")
        val next = LinkedHashMap<String, String>()
        change.channel?.let { next["chan"] = pick("chan") { label -> if (it == 0) label.startsWith("auto", true) else label.toIntOrNull() == it } }
        if (change.width != null) next["chanwid"] = pick("chanwid") { width(it) == Width.W20 }
        if (change.modern) {
            val now = chosen(html, "band")?.let(::standards) ?: throw RouterException("unreadable band")
            if ("N" !in now) next["band"] = pick("band") { standards(it) == setOf("B", "G", "N") }
        }
        if (next.any { form[it.key] != it.value }) basic(*next.toList().toTypedArray())
    }

    /** كل القوائم تصرّح بما اختير فيها، فإعادة النموذج لا تغيّر شيئًا. */
    private fun clear(html: String) = !Forms.fields(html).toMap()["ssid"].isNullOrEmpty() && listOf("band", "chanwid", "ctlband", "domain", "chan", "txpower").all { chosen(html, it) != null }

    private fun limit(): Int? {
        val form = Forms.fields(runCatching { page("/clientlimit.htm") }.getOrDefault("")).toMap()
        return if (form["limitcap"] == "1") form["numtextwindow"]?.toIntOrNull() else null
    }

    override fun setWifi(id: String, ssid: String?, password: String?) {
        if (ssid != null) basic("ssid" to ssid)
        if (password != null) {
            send(
                "/form2WlEncrypt.cgi", "/wlwpa.htm",
                "wlanDisabled" to "OFF", "wpaSSID" to "0", "method" to "4", "wpaAuth" to "2", "pskFormat" to "0",
                "pskValue" to password, "checkWPS2" to "1", "save" to "Apply Changes",
            )
        }
    }

    override fun setChannel(id: String, channel: Int) = basic("chan" to "$channel")

    private fun basic(vararg change: Pair<String, String>) {
        val form = Forms.fields(page(BASIC))
        check(form.any { it.first == "ssid" }, "no wifi form")
        send("/form2WlanSetup.cgi", BASIC, *form.filter { !it.first.startsWith("submit.htm") }.with(*change, "save" to "Apply Changes").toTypedArray())
    }

    override fun setLimit(id: String, limit: Int) =
        send("/form2clientlimit.cgi", "/clientlimit.htm", "limitcap" to if (limit > 0) "1" else "0", "numtextwindow" to "${limit.coerceIn(1, 32)}", "apply" to "Apply Changes")

    /** قواعد المنع وحدها: العنوان، ثم رقم السطر الذي يُحذف به. قاعدة سماح أضافها صاحب الراوتر ليست لنا. */
    private fun rules(): Map<String, String> =
        Regex("""<tr\b.*?(?=<tr\b|</table>|$)""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(page(FILTER)).mapNotNull { row ->
            val box = Regex("""<input[^>]*type=["']?checkbox["']?[^>]*>""", RegexOption.IGNORE_CASE).find(row.value) ?: return@mapNotNull null
            val text = Forms.plain(row.value)
            val mac = Regex("""[0-9a-fA-F]{2}([:-][0-9a-fA-F]{2}){5}|\b[0-9a-fA-F]{12}\b""").find(text)?.value?.let(::mac)
            if (mac == null || Regex("""\b(allow|permit|forward)\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) null
            else (Forms.attribute(box.value, "value") ?: Forms.attribute(box.value, "name"))?.let { mac to it }
        }.toMap()

    /** لا يجيب الراوتر بخطأ إن امتلأت القائمة، فنقرأها بعد كل تغيير. */
    override fun setBlocked(device: Device, blocked: Boolean) {
        if (blocked && device.mac !in rules()) {
            send(
                "/form2filterfwd.cgi", FILTER,
                "dir" to "0", "filterMode" to "0", "srcmacaddr" to device.mac.replace(":", "").lowercase(), "dstmacaddr" to "", "addFilterMac" to "Add ",
            )
        }
        // الجهاز نفسه مرتين في القائمة: الأرقام تتغير بعد كل حذف.
        if (!blocked) for (turn in 1..4) send("/form2filterdel.cgi", FILTER, "selectbox" to (rules()[device.mac] ?: break) + ",", "deleteSelFilterMac" to "Delete")
        check((device.mac in rules()) == blocked, "not saved")
    }

    // ---- الإعدادات

    override fun settings() = pages().settings(::alive)

    override fun set(changes: List<Change>) = pages().set(changes, ::alive)

    private fun alive() {
        page(BASIC)
    }

    private fun pages() = listOf(
        Page(Knob.Power) {
            val html = page(BASIC)
            // المعنى من المكتوب أمام الخيار، مثل ‎100%.
            val offered = Forms.options(html, "txpower").mapKeys { it.key.removeSuffix("%").trim() }.filterKeys { number(it, 1..100) != null }
            val now = chosen(html, "txpower")?.removeSuffix("%")?.trim()?.takeIf { it in offered }
            listOf(
                Form(listOfNotNull(now?.let { Setting(Knob.Power, it, "0", clear(html), offered.keys.toList()) })) { changes ->
                    val send = { basic("txpower" to offered.getValue(changes.last().value)) }
                    send
                },
            )
        },
        // السرعة لكل البيت، لا لجهاز. الصفر: بلا سقف.
        Page(Knob.Cap) {
            val form = Forms.fields(page(TOTAL)).toMap()
            val down = number(form["downtotal"], 0..999_999)
            val up = number(form["total"], 0..999_999)
            listOf(
                Form(listOfNotNull(down?.let { Setting(Knob.Cap, if (it == 0) "off" else "$it", writable = up != null, choices = listOf("off"), low = 64, high = 999_999) })) { changes ->
                    val send = { send("/form2IPQoSTc.cgi", TOTAL, "total" to "$up", "downtotal" to changes.last().value.replace("off", "0"), "applyItflimit" to "Apply") }
                    send
                },
            )
        },
    )

    override fun reboot() = send("/form2Reboot.cgi", "/reboot.htm", "save" to "Reboot")

    override fun line(): Line {
        val rows = Forms.rows(page("/adslconfig.htm"))
        fun value(label: String): String? = rows.firstOrNull { it.size > 1 && it[0].trimEnd(':', ' ').equals(label, ignoreCase = true) }?.get(1)
        fun number(label: String) = value(label)?.let { Regex("""\d+(\.\d+)?""").find(it)?.value?.toDoubleOrNull() }
        val state = value("Adsl Line Status").orEmpty()
        return Line(
            up = state.contains("showtime", true) || state.contains("up", true),
            downRate = number("Down Stream")?.toInt(), upRate = number("Up Stream")?.toInt(),
            downMargin = number("SNR Margin Down Stream"), upMargin = number("SNR Margin Up Stream"),
            downLoss = number("Attenuation Down Stream"),
            modulation = modulationOf(value("Adsl Mode")), crc = value("CRC Errors")?.toLongOrNull(),
        )
    }

    private fun send(path: String, from: String, vararg fields: Pair<String, String>) {
        web.referer = web.base + from
        val reply = web.form(path, *fields, "submit.htm?${from.removePrefix("/")}" to "Send", timeout = 30_000)
        web.referer = null
        if ("login.cgi" in reply.text) throw SessionExpired()
    }

    private fun page(path: String, timeout: Int = 12_000): String {
        val reply = web.get(path, timeout = timeout)
        if ("login.cgi" in reply.text) throw SessionExpired()
        check(reply.code == 200, "HTTP ${reply.code}")
        return reply.text
    }

    private companion object {
        const val BASIC = "/wlbasic.htm"
        const val FILTER = "/fw-macfilter.htm"
        const val TOTAL = "/ipqostc.htm"
    }
}
