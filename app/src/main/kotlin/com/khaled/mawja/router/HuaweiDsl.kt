package com.khaled.mawja.router

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigInteger
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import javax.crypto.Cipher as Lock

/**
 * راوترات هواوي ADSL وVDSL ذات واجهة JSON: ‏HG630 V2 وHG633 وDG8045 وHG658 وHG659.
 * الإعدادات وسقف كل جهاز وكلمة سر اللوحة كما في برنامج HG659 نفسه (‏V100R001).
 */
class HuaweiDsl(web: Web) : Router(web) {
    override val family = Family.HuaweiDsl
    /** السقف يظهر بعد قراءة الأجهزة، وكلمة سر اللوحة بعد الدخول. */
    override val skills get() = setOf(Skill.Devices, Skill.Name, Skill.Channel, Skill.Block, Skill.Reboot, Skill.Line, Skill.Tune, Skill.Settings, Skill.Total) +
        setOfNotNull(Skill.Speed.takeIf { limits }, Skill.Login.takeIf { key != null })
    private var limits = false

    /** التشفير والإظهار يُحفظان مع كلمات السر كلها: إن أخفاها الراوتر فلا نعرضهما. */
    private var masked = false
    override val parts get() = setOf(Part.Channel, Part.Width, Part.Modern) + if (masked) emptySet() else setOf(Part.Cipher, Part.Show)

    private var param = ""
    private var token = ""
    /** مفتاح الراوتر العام: ‏n ثم e. صفحة الحسابات وحدها تشفّر به ما ترسله. */
    private var key: Pair<String, String>? = null

    override fun login(user: String, password: String): Login {
        val page = web.get("/").text.let { if ("csrf_param" in it) it else web.get("/html/index.html").text }
        if (!tokens(page)) return Login.Failed
        val proof = sha256(user + base64(sha256(password)) + param + token)
        val body = JSONObject()
            .put("csrf", csrf())
            .put("data", JSONObject().put("UserName", user).put("Password", proof))
        val answer = parse(web.post("/api/system/user_login", body.toString(), JSON).text) as? JSONObject ?: return Login.Failed
        renew(answer)
        return when (val kind = answer.optString("errorCategory")) {
            "ok" -> Login.Ok
            "user_pass_err" -> Login.Wrong(answer.optInt("count", -1).takeIf { it >= 0 })
            "Three_time_err" -> Login.Locked(answer.optInt("waitTime", 0).takeIf { it > 0 }?.times(60))
            "Duplicate_login", "Too_Many_user" -> Login.Busy
            else -> if (kind.isEmpty() && answer.optInt("errcode", -1) == 0) Login.Ok else Login.Failed
        }
    }

    override fun logout() {
        web.post("/api/system/user_logout", JSONObject().put("csrf", csrf()).toString(), JSON)
    }

    override fun info(): Info {
        val data = obj("/api/system/deviceinfo")
        return Info(data.text("DeviceName"), data.text("SoftwareVersion"))
    }

    override fun devices(): List<Device> {
        val blocked = runCatching { rules() }.getOrDefault(emptyList()).filter { it.on }.flatMap { it.macs }
        val hosts = list(HOSTS)
        limits = hosts.any { host -> LIMIT.all(host::has) }
        return hosts.mapNotNull { host ->
            val mac = mac(host.optString("MACAddress")) ?: return@mapNotNull null
            Device(
                mac = mac,
                ip = host.text("IPAddress"),
                name = host.text("ActualName") ?: host.text("HostName"),
                wired = host.text("Layer2Interface")?.startsWith("LAN"),
                online = host.opt("Active46")?.let(::yes) ?: host.opt("Active")?.let(::yes) ?: true,
                blocked = mac in blocked, cap = cap(host),
            )
        }
    }

    private fun cap(host: JSONObject) = if (yes(host.opt("DeviceDownRateEnable"))) number(host.text("DeviceMaxDownLoadRate"), 1..FAST) else null

    /** النموذج الذي ترسله صفحة الجهاز نفسها. الراوتر يحدّ التنزيل وحده. */
    override fun setSpeed(device: Device, down: Int?, up: Int?) {
        check(up == null && (down == null || down in 64..FAST), "speed")
        fun host() = list(HOSTS).firstOrNull { mac(it.optString("MACAddress")) == device.mac } ?: throw RouterException("no device")
        val row = host()
        whole(row, LIMIT)
        if (cap(row) == down) return
        // تحديد سرعة جهاز يشغّل إدارة السرعة كلها، ومعها أي سقف قديم محفوظ لكل البيت.
        if (down != null) runCatching { obj(QOS) }.getOrNull()?.let { check(yes(it.opt("Enable")) || number(it.text("DownBandWidth"), 1 until FAST) == null, "sleeping cap") }
        // الاسم هنا عنوان القاعدة لا اسم الجهاز، والراوتر يرفض اسمًا مكررًا.
        row.put("ActualName", label(device.mac)).put("DeviceDownRateEnable", down != null)
        if (down != null) row.put("DeviceMaxDownLoadRate", down)
        write("/api/app/qosclass_host", "update", row)
        check(cap(host()) == down, "not saved")
    }

    private fun label(mac: String) = "Mawja" + mac.replace(":", "").takeLast(6)

    override fun wifi() = list(WLAN).also { rows -> masked = rows.any(::hides) }.filter { yes(it.opt("WifiSsidEnable")) }.map { ssid ->
        RouterWifi(
            id = ssid.optString("ID"),
            ssid = ssid.optString("WifiSsid"),
            fiveGhz = ssid.optString("FrequencyBand").startsWith("5"),
            password = ssid.text("WpaPreSharedKey")?.takeUnless { it.all { c -> c == '*' } },
            channel = ssid.optString("Channel").toIntOrNull(),
            width = WIDTHS[ssid.text("X_Wlan11NBWControl")], cipher = cipher(ssid),
            legacy = ssid.text("WlanStandard")?.lowercase()?.let { if (it in OLD) true else if (it in NEW) false else null },
            hidden = ssid.text("WifiHideBroadcast")?.let(::yes),
        )
    }

    private fun hides(row: JSONObject) = "**" in row.optString("WpaPreSharedKey")

    private fun cipher(row: JSONObject) = cipherOf(CIPHER[row.optString("BeaconType")]?.let(row::text)?.let { SHORT[it] ?: it })

    /** إعدادات البث في طلب، والتشفير والإظهار في آخر. كل القراءة والفحص قبل أول كتابة. */
    override fun tune(id: String, change: Tune) {
        check(!change.wpsOff, "unsupported part")
        val rows = list(WLAN)
        val row = rows.firstOrNull { it.optString("ID") == id } ?: throw RouterException("no network")
        val air = if (change.channel == null && change.width == null && !change.modern) null else {
            check(!fast(row), "5 GHz")
            check(change.width == null || change.width == Width.W20, "width")
            val mode = row.optString("WlanStandard")
            check(!change.modern || mode in OLD || mode in NEW, "mode $mode")
            val next = if (change.modern && mode in OLD) "b/g/n" else mode
            check(change.width == null || "n" in next, "no 11n")
            // حقل ناقص يصل إلى الراوتر فارغًا فيمسح قيمته.
            complete(row, next)
            check("n" !in next || row.text("X_Wlan11NBWControl") in WIDTHS, "width")
            radio(row, change.channel ?: row.opt("Channel"), next, if (change.width == null) row.opt("X_Wlan11NBWControl") else "20")
        }
        val safer = change.cipher?.takeIf { it != cipher(row) }
        val show = change.show && yes(row.opt("WifiHideBroadcast"))
        val all = if (safer == null && !show) null else {
            check(safer == null || (safer == Cipher.Aes && cipher(row) != null), "cipher")
            check(rows.none(::hides), "masked password")
            rows.forEach { whole(it, listOf("ID", "WifiSsid", "WifiSsidEnable", "X_WlanIsolateControl", "WifiHideBroadcast", "WpaPreSharedKey") + listOfNotNull(CIPHER[it.optString("BeaconType")]?.ifEmpty { null })) }
            networks(rows, id, null, null, show = show, aes = safer != null)
        }
        air?.let { write(WLAN, "SendSettings", it) }
        all?.let { write(WLAN, "AllSsidSettings", it) }
    }

    private fun complete(row: JSONObject, mode: String) =
        whole(row, listOf("ID", "RegulatoryDomain", "TransmitPower", "WMMEnable", "Channel") + if ("n" in mode) N else listOf("MaxBitRate"))

    private fun whole(row: JSONObject, names: List<String>) = names.forEach { check(row.has(it) && !row.isNull(it), "unreadable $it") }

    override fun setWifi(id: String, ssid: String?, password: String?) {
        val rows = list(WLAN)
        // بعض الإصدارات تفهم النجوم على أنها «كما هي» وبعضها يحفظها حرفيًا، ولا نعرف أيها أمامنا.
        check(rows.none { hides(it) && !(password != null && it.optString("ID") == id) && yes(it.opt("WifiSsidEnable")) }, "masked password")
        write(WLAN, "AllSsidSettings", networks(rows, id, ssid, password))
    }

    private fun networks(rows: List<JSONObject>, id: String, ssid: String?, password: String?, show: Boolean = false, aes: Boolean = false): JSONArray {
        val all = JSONArray()
        // الراوتر يحفظ القائمة كاملة: كل شبكة تعود كما قُرئت، والمتغيرة وحدها تتبدل.
        rows.forEach { row ->
            val mine = row.optString("ID") == id
            val beacon = row.optString("BeaconType")
            check(beacon in CIPHER, "beacon $beacon")
            val next = JSONObject()
                .put("ID", row.opt("ID"))
                .put("ssid", if (mine && ssid != null) ssid else row.opt("WifiSsid"))
                .put("ssidenable", row.opt("WifiSsidEnable"))
                .put("isolate", row.opt("X_WlanIsolateControl"))
                .put("advertisement", if (yes(row.opt("WifiHideBroadcast")) && !(mine && show)) 0 else 1)
                .put("beacontype", if (beacon == "None") "Basic" else beacon)
                .put("wpakey", if (mine && password != null) password else row.opt("WpaPreSharedKey"))
            if (beacon == "None") next.put("basicencmode", "None") else row.opt(CIPHER.getValue(beacon)).let { now -> next.put("wpaencmode", if (!mine || !aes) now else if (now in SHORT) "AES" else "AESEncryption") }
            all.put(next)
        }
        return all
    }

    override fun setChannel(id: String, channel: Int) {
        val row = list(WLAN).firstOrNull { it.optString("ID") == id } ?: throw RouterException("no network")
        check(!fast(row), "5 GHz")
        write(WLAN, "SendSettings", radio(row, channel, row.optString("WlanStandard"), row.opt("X_Wlan11NBWControl")))
    }

    private fun fast(row: JSONObject) = row.optString("FrequencyBand").startsWith("5")

    private fun radio(row: JSONObject, channel: Any?, mode: String, width: Any?): JSONObject {
        val country = row.optString("RegulatoryDomain").let { if (it == "Other") "GB" else it }
        val config = JSONObject().put("ID", row.opt("ID")).put("country", country).put("power", row.opt("TransmitPower"))
            .put("mode", mode).put("channel", channel).put("wmm", row.opt("WMMEnable"))
        if ("n" in mode) {
            config.put("nmcs", row.opt("X_Wlan11NHtMcs")).put("nbw", width).put("ngi", row.opt("X_Wlan11NGIControl"))
        } else {
            config.put("rate", row.opt("MaxBitRate"))
        }
        return JSONObject().put(if (fast(row)) "config5g" else "config2g", config)
    }

    private class Rule(val id: String, val name: String, val on: Boolean, val macs: List<String>)

    /** قواعدنا وحدها، فلا نلمس قاعدة أضافها صاحب الراوتر. */
    private fun rules(): List<Rule> = list(FILTER).filter { it.optString("RuleName").startsWith("Mawja") }.map { rule ->
        val devices = rule.optJSONArray("Devices") ?: JSONArray()
        val macs = (0 until devices.length()).mapNotNull { mac(devices.optJSONObject(it)?.optString("MACAddress").orEmpty()) }
        Rule(rule.optString("ID"), rule.optString("RuleName"), yes(rule.opt("Enable")), macs)
    }

    /**
     * لا قائمة منع في هذه الراوترات: القاعدة تحدد ساعات السماح، فدقيقة واحدة فجرًا تعني المنع.
     * الراوتر يقبل 8 قواعد فقط، فكل الأجهزة الممنوعة في قاعدة واحدة.
     */
    override fun setBlocked(device: Device, blocked: Boolean) {
        val mine = rules()
        if (blocked) {
            if (mine.any { it.on && device.mac in it.macs }) return
            val home = mine.firstOrNull { it.on }
            if (home == null) rule("create", "", label(device.mac), listOf(device.mac)) else rule("update", home.id, home.name, home.macs + device.mac)
        } else {
            mine.filter { device.mac in it.macs }.forEach { old ->
                val rest = old.macs - device.mac
                if (rest.isEmpty()) write(FILTER, "delete", JSONObject().put("ID", old.id)) else rule("update", old.id, old.name, rest, old.on)
            }
        }
        check(rules().any { it.on && device.mac in it.macs } == blocked, "not saved")
    }

    private fun rule(action: String, id: String, name: String, macs: List<String>, on: Boolean = true) {
        val data = JSONObject().put("ID", id).put("RuleName", name).put("Enable", if (on) 1 else 0)
            .put("TimeMode", "1").put("DailyFrom", "04:00").put("DailyTo", "04:01")
            .put("Devices", JSONArray().also { list -> macs.forEach { list.put(JSONObject().put("MACAddress", it)) } })
        listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
            .forEach { day -> data.put("${day}From", "04:00").put("${day}To", "04:01").put("${day}enable", true) }
        write(FILTER, action, data)
    }

    // ---- الإعدادات

    /** ‏404 تعني صفحة غير موجودة أو جلسة انتهت، وصفحة الأجهزة موجودة دائمًا. */
    override fun settings() = pages().settings(::alive)

    override fun set(changes: List<Change>) = pages().set(changes, ::alive)

    private fun alive() {
        read(HOSTS)
    }

    private fun pages() = listOf(
        Page(Knob.Power, Knob.Wmm, Knob.ShortGi, Knob.Isolation) { list(WLAN).filter { yes(it.opt("WifiSsidEnable")) }.map(::air) },
        page(QOS, listOf("Enable", "UpBandWidth", "DownBandWidth", "WmmEnable"), Knob.Qos, Knob.Cap, settings = { row ->
            val on = yes(row.opt("Enable"))
            val down = number(row.text("DownBandWidth"), 0..FAST)
            val up = number(row.text("UpBandWidth"), 0..FAST)
            listOf(
                Setting(Knob.Qos, onOff(on), writable = on || ((down ?: 0) > 0 && (up ?: 0) > 0), choices = SWITCH),
                down?.let { Setting(Knob.Cap, if (on && it in 1 until FAST) "$it" else "off", writable = on, choices = listOf("off"), low = 64, high = FAST) },
            )
        }) { row, change ->
            // السقف لا يُطفأ وحده، فالأعلى الذي يقبله الراوتر يعني بلا سقف.
            if (change.knob == Knob.Qos) row.flip("Enable", change.value) else row.fill("DownBandWidth", change.value.toIntOrNull() ?: FAST)
        },
        page("/api/ntwk/lan_upnp", listOf("enable"), Knob.Upnp, settings = { listOf(Setting(Knob.Upnp, onOff(yes(it.opt("enable"))), writable = true, choices = SWITCH)) }) { row, change ->
            row.flip("enable", change.value)
        },
        page("/api/ntwk/firewall", listOf("CurrentLevel", "SetLevel", "IcmpFlooding", "SynFlooding", "ArpAttack"), Knob.Firewall, settings = {
            listOf(Setting(Knob.Firewall, onOff(it.optString("CurrentLevel") != "Disable"), writable = true, choices = SWITCH))
        }) { row, change -> row.put("SetLevel", if (change.value == "on") "Low" else "Disable") },
        page("/api/ntwk/dmz", listOf("Enable", "HostIPAddress"), Knob.Dmz, settings = { row ->
            val shown = if (yes(row.opt("Enable"))) row.text("HostIPAddress") else "off"
            listOf(shown?.let { Setting(Knob.Dmz, it, writable = true, choices = listOf("off")) })
        }) { row, _ -> row.flip("Enable", "off") },
        page(SERVER, listOf("ServerEnable", "MinIP", "MaxIP", "DNSServerone", "DNSServertwo", "DHCPLeaseTime", "UseAllocatedWAN", "dnsmode"), Knob.Pool, Knob.Lease, settings = { row ->
            val host = runCatching { obj("/api/ntwk/lan_host") }.getOrNull()
            val mine = row.optString("UseAllocatedWAN") != "Passthrough"
            if (!yes(row.opt("ServerEnable"))) emptyList() else listOf(
                pool(row.text("MinIP"), row.text("MaxIP"), host?.text("FirstMac"), host?.text("FristIP"), mine), // هكذا اسماهما في الراوتر.
                lease(row.text("DHCPLeaseTime"), mine, listOf("60", "3600", "86400", "604800")),
            )
        }) { row, change ->
            if (change.knob == Knob.Pool) row.put("MaxIP", poolEnd(row.optString("MinIP"), change.value)) else row.fill("DHCPLeaseTime", change.value.toInt())
        },
        // للقراءة فقط: حفظ الاتصال يعيد كلمة سر الاشتراك مشفّرة، وخطأ فيها يقطع البيت.
        Page(Knob.Mtu, Knob.Dial) {
            val wan = list("/api/ntwk/wan").maxByOrNull { (if (it.optString("ConnectionStatus") == "Connected") 4 else 0) + (if ("INTERNET" in it.optString("ServiceList")) 2 else 0) + if (yes(it.opt("IsDefault"))) 1 else 0 }
            val ppp = wan?.optString("ConnectionType").orEmpty().startsWith("PPP")
            listOf(Form(listOfNotNull(mtu(wan?.text(if (ppp) "MRU" else "MTU")), if (ppp) dial(wan?.text("PPPTrigger")) else null)))
        },
        Page(Knob.Ping) {
            val open = list("/api/ntwk/acl").any { it.optString("ServiceType") == "ICMP" && it.optString("AccessDirection") == "WAN" }
            listOf(Form(listOfNotNull(Setting(Knob.Ping, "on").takeIf { open })))
        },
        Page(Knob.Uptime) { listOf(Form(listOfNotNull(number(obj("/api/system/deviceinfo").text("UpTime"), 1..Int.MAX_VALUE)?.let { Setting(Knob.Uptime, "$it") }))) },
    )

    /** صفحة تعيد حفظ كل ما قرأته. حقل ناقص يصل إلى الراوتر فارغًا، فلا نعرضها أصلًا. */
    private fun page(path: String, needed: List<String>, vararg knobs: Knob, settings: (JSONObject) -> List<Setting?>, change: (JSONObject, Change) -> Unit) = Page(*knobs) {
        val row = obj(path)
        if (needed.any { !row.has(it) || row.isNull(it) }) emptyList() else listOf(
            Form(settings(row).filterNotNull()) { changes ->
                val next = JSONObject(row.toString())
                changes.forEach { change(next, it) }
                val send = { write(path, null, next) }
                send
            },
        )
    }

    private fun air(row: JSONObject): Form {
        val id = row.optString("ID")
        val mode = row.optString("WlanStandard")
        val ready = runCatching { complete(row, mode) }.isSuccess
        val gap = row.text("X_Wlan11NGIControl")
        return Form(
            listOfNotNull(
                number(row.text("TransmitPower"), 1..100)?.let { Setting(Knob.Power, "$it", id, ready, listOf("25", "50", "75", "100")) },
                if (row.has("WMMEnable")) Setting(Knob.Wmm, onOff(yes(row.opt("WMMEnable"))), id, ready, SWITCH) else null,
                if ("n" in mode && gap in setOf("short", "long")) Setting(Knob.ShortGi, onOff(gap == "short"), id, ready, SWITCH) else null,
                if (row.has("X_WlanIsolateControl")) Setting(Knob.Isolation, onOff(yes(row.opt("X_WlanIsolateControl"))), id) else null,
            ),
        ) { changes ->
            val next = JSONObject(row.toString())
            changes.forEach {
                when (it.knob) {
                    Knob.Power -> next.fill("TransmitPower", it.value.toInt())
                    Knob.Wmm -> next.flip("WMMEnable", it.value)
                    else -> next.put("X_Wlan11NGIControl", if (it.value == "on") "short" else "long")
                }
            }
            val data = radio(next, next.opt("Channel"), mode, next.opt("X_Wlan11NBWControl"))
            val send = { write(WLAN, "SendSettings", data) }
            send
        }
    }

    /** بالنوع نفسه الذي أرسله الراوتر: ‎true أو 1 أو "1". */
    private fun JSONObject.flip(name: String, value: String) {
        val on = value == "on"
        put(name, when (val old = opt(name)) { is Boolean -> on; is Number -> if (on) 1 else 0; else -> if ("$old" in setOf("true", "false")) "$on" else if (on) "1" else "0" })
    }

    private fun JSONObject.fill(name: String, value: Int) {
        put(name, if (opt(name) is Number) value else "$value")
    }

    override fun total(): Long {
        val rows = list("/api/ntwk/wan_st")
        check(rows.isNotEmpty(), "no counter")
        return rows.sumOf { row -> listOf("receivebytes", "sendbytes").sumOf { row.text(it)?.toLongOrNull() ?: throw RouterException("no counter") } }
    }

    /** كما ترسلها صفحة الحسابات: الطلب كله مشفّر بمفتاح الراوتر، والقديمة ببصمتها. */
    override fun setLogin(user: String, old: String, password: String) {
        val me = list("/api/system/useraccount").firstOrNull { it.optString("username") == user } ?: throw RouterException("no account")
        whole(me, listOf("ID", "userlevel"))
        val kinds = listOf("[a-z]", "[A-Z]", "[0-9]", "[^A-Za-z0-9]").count { Regex(it).containsMatchIn(password) }
        check(password.length in (if (me.optString("userlevel") == "1") 6 else 8)..32 && password.all { it in ' '..'~' } && kinds > 1, "password")
        check(password != old && password != user && password.reversed() != user, "password")
        refresh()
        val (n, e) = key ?: throw RouterException("no key")
        check(n.length == 512, "key")
        val lock = Lock.getInstance("RSA/ECB/PKCS1Padding")
        lock.init(Lock.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(BigInteger(n, 16), BigInteger(e, 16))))
        me.put("curpwd", sha256(old)).put("newpwd", password).put("confirmpwd", password)
        val body = base64(JSONObject().put("csrf", csrf()).put("action", "update").put("data", me).toString()).chunked(245).joinToString("") { hex(lock.doFinal(it.toByteArray())) }
        val answer = parse(web.post("/api/system/useraccount", body, JSON + ("Content-Type" to "application/json;charset=UTF-8;enc")).text) as? JSONObject ?: throw RouterException("no answer")
        renew(answer)
        // كلمة قديمة خاطئة تعود مع errcode صفر، والخطأ مذكور باسم الحقل.
        check(answer.optInt("errcode", -1) == 0 && !answer.has("curpwd") && !answer.has("newpwd"), "not changed")
    }

    override fun reboot() {
        refresh()
        web.post("/api/service/reboot.cgi", JSONObject().put("csrf", csrf()).toString()) // هذا الطلب وحده بنوع محتوى النماذج.
    }

    override fun line(): Line {
        val data = obj("/api/ntwk/dslinfo")
        return Line(
            up = data.optString("Status").equals("Up", ignoreCase = true),
            downRate = data.number("DownCurrRate")?.toInt(),
            upRate = data.number("UpCurrRate")?.toInt(),
            downMargin = data.number("DownMargin"),
            upMargin = data.number("UpMargin"),
            downLoss = data.number("DownAttenuation"),
            maxDown = data.number("DownstreamMaxBitRate")?.toInt()?.takeIf { it > 0 },
            modulation = modulationOf(data.text("Modulation")),
        )
    }

    /** action: صفحات الكائن الواحد لا ترسله. */
    private fun write(path: String, action: String?, data: Any) {
        refresh()
        val body = JSONObject().put("csrf", csrf()).put("action", action).put("data", data)
        val answer = parse(web.post(path, body.toString(), JSON).text) as? JSONObject ?: throw RouterException("no answer")
        renew(answer)
        check(answer.optInt("errcode", -1) == 0, "errcode ${answer.opt("errcode")}")
    }

    private fun refresh() {
        tokens(web.get("/html/advance.html").text)
    }

    private fun csrf() = JSONObject().put("csrf_param", param).put("csrf_token", token)

    private fun tokens(html: String): Boolean {
        param = html.find1("""name="csrf_param"\s+content="([^"]+)""") ?: return false
        token = html.find1("""name="csrf_token"\s+content="([^"]+)""") ?: return false
        key = html.find1("""name="n"\s+content="([0-9a-fA-F]+)""")?.let { n -> html.find1("""name="e"\s+content="([0-9a-fA-F]+)""")?.let { n to it } }
        return true
    }

    /** كل طلب يستهلك رمزه، والجواب يحمل التالي. */
    private fun renew(answer: JSONObject) {
        answer.text("csrf_param")?.let { param = it }
        answer.text("csrf_token")?.let { token = it }
    }

    private fun read(path: String): Any {
        val reply = web.get(path)
        if (reply.code == 404 || reply.code == 401) throw SessionExpired()
        return parse(reply.text) ?: throw SessionExpired()
    }

    private fun obj(path: String): JSONObject = read(path).let { it as? JSONObject ?: (it as JSONArray).optJSONObject(0) ?: JSONObject() }

    private fun list(path: String): List<JSONObject> = when (val data = read(path)) {
        is JSONArray -> (0 until data.length()).mapNotNull(data::optJSONObject)
        is JSONObject -> listOf(data)
        else -> emptyList()
    }

    private companion object {
        const val WLAN = "/api/ntwk/WlanBasic"
        const val FILTER = "/api/ntwk/macfilter"
        const val HOSTS = "/api/system/HostInfo"
        const val QOS = "/api/app/qos"
        const val SERVER = "/api/ntwk/lan_server"
        /** أعلى سرعة تقبلها صفحة إدارة السرعة، كيلوبت. */
        const val FAST = 1_000_000
        val LIMIT = listOf("QosclassID", "PolicerID", "ClassQueue", "DeviceDownRateEnable", "DeviceMaxDownLoadRate", "HostName")
        val CIPHER = mapOf("None" to "", "WPA" to "WpaEncryptionMode", "11i" to "IEEEiEncryptionMode", "WPAand11i" to "MixedEncryptionModes")
        /** أسماء مختصرة في إصدارات، وكاملة في أخرى. */
        val SHORT = mapOf("AES" to "AESEncryption", "TKIP" to "TKIPEncryption", "TKIP+AES" to "TKIPandAESEncryption")
        val WIDTHS = mapOf("20" to Width.W20, "40" to Width.W40, "20_40" to Width.Auto, "20/40" to Width.Auto)
        val OLD = setOf("b", "g", "b/g")
        val NEW = setOf("b/g/n", "g/n", "n")
        val N = listOf("X_Wlan11NHtMcs", "X_Wlan11NBWControl", "X_Wlan11NGIControl")
        val JSON = mapOf("Content-Type" to "application/json;charset=UTF-8", "X-Requested-With" to "XMLHttpRequest")

        fun parse(text: String): Any? {
            val clean = text.trim().removePrefix("while(1);").trim().removePrefix("/*").removeSuffix("*/").trim()
            return runCatching { JSONTokener(clean).nextValue() }.getOrNull()?.takeIf { it is JSONObject || it is JSONArray }
        }

        fun yes(value: Any?) = value == true || value.toString() == "1" || value.toString().equals("true", ignoreCase = true)
    }
}

internal fun JSONObject.text(name: String): String? = optString(name).takeIf { it.isNotBlank() && it != "null" }
internal fun JSONObject.number(name: String): Double? = optString(name).toDoubleOrNull()
