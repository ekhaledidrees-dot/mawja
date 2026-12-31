package com.khaled.mawja

import com.khaled.mawja.router.Change
import com.khaled.mawja.router.Cipher as Safety
import com.khaled.mawja.router.Detect
import com.khaled.mawja.router.Device
import com.khaled.mawja.router.Family
import com.khaled.mawja.router.Forms
import com.khaled.mawja.router.Knob
import com.khaled.mawja.router.Login
import com.khaled.mawja.router.Modulation
import com.khaled.mawja.router.Part
import com.khaled.mawja.router.Router
import com.khaled.mawja.router.RouterException
import com.khaled.mawja.router.RouterWifi
import com.khaled.mawja.router.Setting
import com.khaled.mawja.router.Skill
import com.khaled.mawja.router.Tune
import com.khaled.mawja.router.Web
import com.khaled.mawja.router.Width
import com.khaled.mawja.router.base64
import com.khaled.mawja.router.md5
import com.khaled.mawja.router.sha256
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** راوترات مقلّدة مكتوبة من وثائق كل واجهة. تثبت أن طلباتنا صحيحة الشكل، ولا تغني عن راوتر حقيقي. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class RouterTest {
    private class Request(val method: String, val path: String, val query: String, val body: String, private val call: HttpExchange) {
        val form = pairs(body)
        fun cookie() = call.requestHeaders.getFirst("Cookie").orEmpty()
        fun header(name: String): String? = call.requestHeaders.getFirst(name)

        companion object {
            fun pairs(text: String) = text.split('&').filter { '=' in it }.map { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        }
        fun one(name: String) = form.firstOrNull { it.first == name }?.second
    }

    private class Answer(val text: String, val code: Int = 200, val headers: Map<String, String> = emptyMap())

    private val servers = ArrayList<HttpServer>()

    private fun serve(handle: (Request) -> Answer): Web {
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/") { call ->
            val request = Request(call.requestMethod, call.requestURI.path, call.requestURI.rawQuery.orEmpty(), call.requestBody.readBytes().decodeToString(), call)
            val answer = runCatching { handle(request) }.getOrElse { it.printStackTrace(); Answer("$it", 500) }
            answer.headers.forEach { (name, value) -> call.responseHeaders.add(name, value) }
            val bytes = answer.text.toByteArray()
            call.sendResponseHeaders(answer.code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) call.responseBody.write(bytes)
            call.close()
        }
        http.start()
        servers += http
        return Web("127.0.0.1:${http.address.port}")
    }

    @After fun stop() = servers.forEach { it.stop(0) }

    private fun open(web: Web, family: Family, password: String = "secret12"): Router {
        val found = Detect.run(web)
        assertEquals(family, found.family)
        assertTrue(found.router!!.login("admin", "wrong") is Login.Wrong)
        assertEquals(Login.Ok, found.router!!.login("admin", password))
        return found.router!!
    }

    private val phone = Device("AA:BB:CC:00:11:22", "192.168.1.5", "Ali")
    private val clean = listOf("1.1.1.3", "1.0.0.3")
    private val all = Tune(channel = 11, width = Width.W20, cipher = Safety.Aes, modern = true, show = true, wpsOff = true)

    private fun state(wifi: RouterWifi) = listOf(wifi.channel, wifi.width, wifi.cipher, wifi.legacy, wifi.hidden, wifi.wps)

    // ---- الأمان

    @Test fun onlyHomeAddressesAreAccepted() {
        listOf("8.8.8.8", "example.com", "192.168.1.1.evil.com", "").forEach { assertThrows(IOException::class.java) { Web(it) } }
        listOf("192.168.1.1", "10.0.0.138", "172.16.0.1").forEach { Web(it) }
        assertFalse(Web.isHome("172.32.0.1"))
    }

    @Test fun redirectOutsideTheRouterIsRefused() {
        val web = serve { Answer("", 302, mapOf("Location" to "http://example.com/login")) }
        assertThrows(IOException::class.java) { web.get("/") }
    }

    @Test fun unknownPageHasNoDriver() {
        val found = Detect.run(serve { Answer("<html><title>My Router X200</title></html>") })
        assertEquals(Family.Unknown, found.family)
        assertEquals("My Router X200", found.model)
        assertNull(found.router)
    }

    // ---- النماذج

    @Test fun formsAreReadAsABrowserWouldSendThem() {
        val html = """<form><input type=hidden name=a value="1"><INPUT TYPE="radio" NAME="r" VALUE="x"><input type="radio" name="r" value="y" checked>
            <select name="ch"><option value="0">Auto</option><option value="6" selected>6</option></select><!-- <input name=dead value=1> -->
            <input type="submit" name="go" value="Save"><input name="t" value="a&amp;b"><input type="checkbox" name="c"><input name=d disabled value=1></form>"""
        assertEquals(listOf("a" to "1", "r" to "y", "ch" to "6", "t" to "a&b"), Forms.fields(html))
    }

    // ---- ‏TP-Link القديم

    private class Old {
        var ssid = "Home"
        var key = "oldpass99"
        var channel = "00000001"
        var active = "0"
        var action = "00000000"
        var macs = List(8) { "00:00:00:00:00:00" }
        var rebooted = 0
        var resets = 0
        var signed = false
        var dhcp = "Enabled"
        var start = "192.168.1.100"
        var relay = "Use Auto Discovered DNS Server Only"
        var marks = "N/A" to "N/A"
        val saved = ArrayList<List<Pair<String, String>>>()

        /** مختصرة من صفحة TD-8951ND الحقيقية. */
        fun lan() = """<FORM METHOD="POST" ACTION="/Forms/home_lan_1" name="uiViewLanForm"><INPUT TYPE="TEXT" NAME="uiViewIPAddr" MAXLENGTH="15" VALUE="192.168.1.1"><INPUT TYPE="HIDDEN" NAME="dhcpFlag" VALUE="0">
            <INPUT TYPE="TEXT" NAME="uiViewNetMask" VALUE="255.255.255.0"><SELECT NAME="lan_RIPVersion" SIZE="1"><OPTION>RIP1
            <OPTION SELECTED>RIP2-B
            <OPTION>RIP2-M
            </SELECT><INPUT TYPE="RADIO" NAME="dhcpTypeRadio" VALUE="0"><INPUT TYPE="RADIO" NAME="dhcpTypeRadio" VALUE="1" CHECKED>
            <INPUT TYPE="TEXT" NAME="dhcp_StartIP" VALUE="$start"><INPUT TYPE="TEXT" NAME="sysPoolCount" VALUE="101"><INPUT TYPE="TEXT" NAME="dhcp_LeaseTime" VALUE="259200">
            <INPUT TYPE="CHECKBOX" NAME="VlanDHCP_Ethernet_Port_1" CHECKED><INPUT TYPE="CHECKBOX" NAME="VlanDHCP_Ethernet_Port_2">
            <SELECT NAME="uiViewDNSRelay" SIZE="1" onChange="doDNSType(this.selectedIndex)">${listOf("Use Auto Discovered DNS Server Only", "Use User Discovered DNS Server Only").joinToString("") { "<OPTION${if (it == relay) " SELECTED" else ""}>$it\n" }}</SELECT>
            <INPUT TYPE="TEXT" NAME="uiViewDns1Mark" VALUE="${marks.first}"><INPUT TYPE="TEXT" NAME="uiViewDns2Mark" VALUE="${marks.second}"><INPUT TYPE="BUTTON" NAME="SaveBtn" VALUE="SAVE"></FORM>"""

        fun wlan() = """<html><form action="/Forms/home_wlan_1" method="post"><input type=hidden name="wlanWEBFlag" value="1">
            <input type="radio" name="wlan_APenable" value="1" checked><input type="radio" name="wlan_APenable" value="0">
            <select name="Channel_ID"><option value="00000000">AUTO<option value="00000001" ${if (channel == "00000001") "selected" else ""}>1<option value="0000000b" ${if (channel == "0000000b") "selected" else ""}>11</select>
            <input name="ESSID" value="$ssid"><input name="PreSharedKey" value="$key">
            <input type=radio name="WLAN_FltActive" value="1" ${if (active == "1") "checked" else ""}><input type=radio name="WLAN_FltActive" value="0" ${if (active == "0") "checked" else ""}>
            <select name="WLAN_FltAction"><option value="00000000" ${if (action == "00000000") "selected" else ""}>Allow</option><option value="00000001" ${if (action == "00000001") "selected" else ""}>Deny</option></select>
            ${macs.joinToString("") { "<input name=\"WLANFLT_MAC\" value=\"$it\">" }}<input type="submit" value="SAVE"></form></html>"""
    }

    private fun trendchip(old: Old) = serve { r ->
        val login = """<form action="/Forms/login_security_1" method="post">TD-W8961ND</form>"""
        when {
            r.path == "/Forms/login_security_1" -> {
                old.signed = r.one("uiWebLoginhiddenUsername") == md5("admin") && r.one("uiWebLoginhiddenPassword") == md5("secret12")
                assertFalse("كلمة السر لا تُرسل مكشوفة", "secret12" in r.body)
                Answer("", headers = mapOf("Set-Cookie" to if (old.signed) "C1=ok; path=/" else "C1=%00; path=/"))
            }
            r.path == "/" || !old.signed -> Answer(login)
            r.path == "/status/status_deviceinfo.htm" -> Answer(
                """<table><tr><td>Firmware Version</td><td>:</td><td>6.0.0 Build 141027</td></tr><tr><td>DHCP Server</td><td>:</td><td>
                ${old.dhcp}</td></tr></table>Wireless Clients number is 1
                <table><tr><td>1</td><td>aa:bb:cc:00:11:22</td></tr></table>
                <table><tr><td>Line State</td><td>:</td><td>Showtime</td></tr><tr><td></td><td>Downstream</td><td>Upstream</td></tr>
                <tr><td>SNR Margin</td><td>:</td><td>5.8</td><td>11.0</td><td>db</td></tr><tr><td>Line Attenuation</td><td>:</td><td>41.0</td><td>22.1</td><td>db</td></tr>
                <tr><td>Data Rate</td><td>:</td><td>4095</td><td>511</td><td>kbps</td></tr></table>""",
            )
            r.path == "/basic/home_dhcplist.htm" -> Answer(
                """<table><tr><td>Host Name</td><td>IP Address</td><td>MAC Address</td><td>Expire Time</td></tr>
                <tr><td>Ali-Phone</td><td>192.168.1.5</td><td>aa:bb:cc:00:11:22</td><td>1days</td></tr>
                <tr><td>PC</td><td>192.168.1.6</td><td>aa:bb:cc:00:11:33</td><td>1days</td></tr></table>""",
            )
            r.path == "/basic/home_wlan.htm" -> Answer(old.wlan())
            r.path == "/Forms/home_wlan_1" -> {
                assertEquals("0", r.one("wlanWEBFlag"))
                assertEquals("1", r.one("wlan_APenable"))
                old.ssid = r.one("ESSID")!!; old.key = r.one("PreSharedKey")!!; old.channel = r.one("Channel_ID")!!
                old.active = r.one("WLAN_FltActive")!!; old.action = r.one("WLAN_FltAction")!!
                old.macs = r.form.filter { it.first == "WLANFLT_MAC" }.map { it.second }
                Answer("")
            }
            r.path == "/basic/home_lan.htm" -> Answer(old.lan())
            r.path == "/Forms/home_lan_1" -> {
                old.saved += r.form
                old.relay = r.one("uiViewDNSRelay")!!
                old.marks = (r.one("uiViewDns1Mark") ?: "N/A") to (r.one("uiViewDns2Mark") ?: "N/A")
                Answer("")
            }
            r.path == "/Forms/tools_system_1" -> { if (r.one("restoreFlag") == "0") old.rebooted++ else old.resets++; Answer("") }
            else -> Answer("", 404)
        }
    }

    @Test fun trendchip() {
        val old = Old()
        val router = open(trendchip(old), Family.Trendchip)
        val devices = router.devices()
        assertEquals(listOf("Ali-Phone" to false, "PC" to true), devices.map { it.name to it.wired })
        assertEquals("oldpass99", router.wifi().single().password)
        router.line().let { assertTrue(it.up); assertEquals(4095, it.downRate); assertEquals(511, it.upRate); assertEquals(5.8, it.downMargin!!, 0.01) }

        router.setWifi("0", null, "newpass77")
        assertEquals("Home" to "newpass77", old.ssid to old.key)
        router.setChannel("0", 11)
        assertEquals(11, router.wifi().single().channel)
        router.setBlocked(phone, true)
        assertEquals("1" to "00000001", old.active to old.action)
        assertEquals(8, old.macs.size)
        assertTrue(router.devices().first { it.mac == phone.mac }.blocked)
        assertEquals("تغيير لا يمس غيره", "newpass77", old.key)
        router.setBlocked(phone, false)
        assertEquals("0", old.active)
        router.reboot()
        assertEquals(1 to 0, old.rebooted to old.resets)
    }

    @Test fun trendchipNeverTouchesAnAllowListOrAMaskedPassword() {
        val old = Old().apply { active = "1"; action = "00000000"; macs = listOf("AA:AA:AA:AA:AA:AA") + List(7) { "00:00:00:00:00:00" } }
        val router = open(trendchip(old), Family.Trendchip)
        assertThrows(RouterException::class.java) { router.setBlocked(phone, true) }
        old.key = "********"
        assertThrows(RouterException::class.java) { router.setChannel("0", 11) }
        assertEquals("00000001", old.channel)
        assertNull(router.wifi().single().password)
    }

    /** صفحات TD-8951ND الحقيقية إن وُجدت على هذا الجهاز: ما نرسله يجب أن يطابق ما يرسله المتصفح إلا في الحقول المقصودة. */
    @Test fun trendchipTunesTheRealPages() {
        val root = java.io.File("/home/claude/routers-src/omererdem_honeything/src/www/TD-8951ND")
        if (!root.exists()) return
        val posts = ArrayList<Pair<String, List<Pair<String, String>>>>()
        val pages = HashMap<String, String>()
        fun file(path: String) = pages.getOrPut(path) { root.resolve(path.removePrefix("/").replace("home_wlan.htm", "home_wlan_11bgn.htm")).readText(Charsets.ISO_8859_1) }
        val web = serve { r ->
            when {
                r.method == "POST" -> Answer("").also { if ("login" !in r.path) posts += r.path to r.form }
                r.path == "/" -> Answer("<form action='/Forms/login_security_1'>")
                else -> Answer(file(r.path))
            }
        }
        val router = Detect.run(web).router!!
        assertEquals(Login.Ok, router.login("admin", "x"))
        val wifi = router.wifi().single()
        assertEquals(listOf(Width.Auto, Safety.Aes, false, false, true), listOf(wifi.width, wifi.cipher, wifi.legacy, wifi.hidden, wifi.wps))
        assertFalse(router.remote())
        assertEquals(Modulation.Auto, router.modulation())

        router.tune("0", Tune(channel = 11, width = Width.W20))
        val (path, sent) = posts.single()
        assertEquals("/Forms/home_wlan_1", path)
        val before = Forms.fields(file("/basic/home_wlan.htm"))
        assertEquals(setOf("Channel_ID", "WLANChannelBandwidth"), before.zip(sent).filter { (a, b) -> a != b }.map { it.first.first }.toSet() - "wlanWEBFlag")
        assertEquals("20 MHz", sent.toMap()["WLANChannelBandwidth"])
        assertEquals("0000000b", sent.toMap()["Channel_ID"])

        posts.clear()
        router.tune("0", Tune(wpsOff = true, width = Width.W20))
        assertEquals("1", posts.single().second.toMap()["UseWPS_Selection"])
        assertEquals("20 MHz", posts.single().second.toMap()["WLANChannelBandwidth"])
        assertEquals(before.toMap()["PreSharedKey"], posts.single().second.toMap()["PreSharedKey"])

        // صفحة WPS بقيم غير قيم الشبكة الحالية لا تُحفظ أبدًا.
        posts.clear()
        pages["/basic/home_wlan_wps_disable.htm"] = file("/basic/home_wlan_wps_disable.htm").replace("10660836", "factory00")
        assertThrows(RouterException::class.java) { router.tune("0", Tune(wpsOff = true)) }
        assertTrue(posts.isEmpty())

        router.setModulation(Modulation.GDmt)
        assertEquals("/Forms/adv_adsl_1", posts.single().first)
        assertEquals("G.DMT", posts.single().second.toMap()["ModulationType"])
        assertEquals("ANNEX A/I/L/M", posts.single().second.toMap()["AnnexTypeA"])

        pages["/access/access_acl.htm"] = file("/access/access_acl.htm").replace(">LAN</td>", ">Both</td>")
        assertTrue(router.remote())
    }

    @Test fun trendchipNames() {
        val old = Old()
        val router = open(trendchip(old), Family.Trendchip)
        val same = listOf(
            "uiViewIPAddr" to "192.168.1.1", "dhcpFlag" to "0", "uiViewNetMask" to "255.255.255.0", "lan_RIPVersion" to "RIP2-B", "dhcpTypeRadio" to "1",
            "dhcp_StartIP" to "192.168.1.100", "sysPoolCount" to "101", "dhcp_LeaseTime" to "259200", "VlanDHCP_Ethernet_Port_1" to "on",
        )
        assertEquals(emptyList<String>(), router.names())
        router.setNames(clean)
        assertEquals(clean, router.names())
        assertEquals(same + listOf("uiViewDNSRelay" to "Use User Discovered DNS Server Only", "uiViewDns1Mark" to clean[0], "uiViewDns2Mark" to clean[1]), old.saved.last())
        router.setNames(emptyList())
        assertEquals(emptyList<String>(), router.names())
        assertEquals(same + ("uiViewDNSRelay" to "Use Auto Discovered DNS Server Only"), old.saved.last())

        old.start = ""
        assertThrows(RouterException::class.java) { router.setNames(clean) }
        old.start = "192.168.1.100"; old.dhcp = "Disabled"
        assertThrows(RouterException::class.java) { router.setNames(clean) }
        old.dhcp = "Enabled"
        assertThrows(RouterException::class.java) { router.setNames(listOf("1.1.1.3", "dns.example")) }
        assertEquals("لا كتابة مع قيمة ناقصة", 2, old.saved.size)
    }

    // ---- ‏TD-W8961N v5

    @Test fun realtek() {
        var signed = false
        var ssid = "Home"; var chan = "1"; var key = ""; var limit = "0" to "10"
        var wide = "1"; var band = "2"; var marked = "selected"
        val saved = ArrayList<List<Pair<String, String>>>()
        fun select(name: String, now: String, vararg options: Pair<String, String>) =
            "<select name=$name>" + options.joinToString("") { (value, label) -> "<option value=$value ${if (value == now) marked else ""}>$label" } + "</select>"
        val blocked = LinkedHashMap<String, String>()
        val web = serve { r ->
            val login = """<form action=login.cgi><input name=usernameEncrypt></form>TD-W8961N"""
            when {
                r.path == "/login.cgi" -> {
                    signed = r.one("usernameEncrypt") == md5("admin") && r.one("passwordEncrypt") == md5("secret12")
                    Answer(if (signed) "<script>location='index.htm'</script>" else login)
                }
                !signed || r.path == "/" -> Answer(login)
                r.path == "/wlbasic.htm" -> Answer(
                    "<form>" + select("band", band, "0" to "2.4 GHz (B)", "2" to "2.4 GHz (B+G)", "10" to "2.4 GHz (B+G+N)") + "<input name=ssid value=\"$ssid\">" +
                        select("chanwid", wide, "0" to "20MHz", "1" to "40MHz", "2" to "20/40MHz") + select("ctlband", "1", "0" to "Lower", "1" to "Upper") +
                        select("domain", "3", "1" to "FCC(1)", "3" to "ETSI(3)") + select("chan", chan, "0" to "Auto", "1" to "1", "6" to "6", "11" to "11") +
                        select("txpower", "0", "0" to "100%", "1" to "80%") + """<input type=hidden name="submit.htm?wlbasic.htm" value=Send></form>""",
                )
                r.path == "/form2WlanSetup.cgi" -> { saved += r.form; ssid = r.one("ssid")!!; chan = r.one("chan")!!; wide = r.one("chanwid")!!; band = r.one("band")!!; assertEquals("Send", r.one("submit.htm?wlbasic.htm")); Answer("") }
                r.path == "/form2WlEncrypt.cgi" -> { key = r.one("pskValue")!!; Answer("") }
                r.path == "/clientlimit.htm" -> Answer("""<input type=radio name=limitcap value=1 ${if (limit.first == "1") "checked" else ""}><input type=radio name=limitcap value=0 ${if (limit.first == "0") "checked" else ""}><input name=numtextwindow value=${limit.second}>""")
                r.path == "/form2clientlimit.cgi" -> { limit = r.one("limitcap")!! to r.one("numtextwindow")!!; Answer("") }
                r.path == "/dhcptbl.htm" -> Answer("<table><tr><td>Name</td><td>IP</td><td>MAC</td></tr><tr><td>Ali</td><td>192.168.1.5</td><td>aabbcc001122</td><td>100</td></tr></table>")
                r.path == "/fw-macfilter.htm" -> Answer("<table>" + blocked.entries.joinToString("") { "<tr><td>Deny</td><td>${it.value}</td><td><input type=checkbox name=x value=${it.key}></td></tr>" } + "</table>")
                r.path == "/form2filterfwd.cgi" -> { blocked["7"] = r.one("srcmacaddr")!!; Answer("") }
                r.path == "/form2filterdel.cgi" -> { blocked.remove(r.one("selectbox")!!.trimEnd(',')); Answer("") }
                r.path == "/adslconfig.htm" -> Answer("<table><tr><td>Adsl Line Status:</td><td>SHOWTIME</td></tr><tr><td>SNR Margin Down Stream</td><td>9.5 dB</td></tr><tr><td>Down Stream</td><td>8191 kbps</td></tr><tr><td>Up Stream</td><td>1023 kbps</td></tr><tr><th>Adsl Mode</th><td>G.DMT</td></tr><tr><th>CRC Errors</th><td>42</td></tr></table>")
                else -> Answer("", 404)
            }
        }
        val router = open(web, Family.Realtek)
        assertEquals("Ali" to "192.168.1.5", router.devices().single().let { it.name to it.ip })
        router.setWifi("0", "Beit", "newpass77")
        assertEquals("Beit" to "newpass77", ssid to key)
        router.setChannel("0", 6)
        assertEquals(6, router.wifi().single().channel)
        assertEquals("1", wide)
        assertEquals(listOf(6, Width.W40, null, true, null, null), state(router.wifi().single()))
        assertEquals(setOf(Part.Channel, Part.Width, Part.Modern), router.parts)
        val count = saved.size
        router.tune("0", Tune(channel = 11, width = Width.W20, modern = true))
        assertEquals("حفظ واحد", count + 1, saved.size)
        assertEquals(
            listOf("band" to "10", "ssid" to "Beit", "chanwid" to "0", "ctlband" to "1", "domain" to "3", "chan" to "11", "txpower" to "0", "save" to "Apply Changes", "submit.htm?wlbasic.htm" to "Send"),
            saved.last(),
        )
        assertEquals(listOf(11, Width.W20, null, false, null, null), state(router.wifi().single()))
        assertThrows(RouterException::class.java) { router.tune("0", all) }
        // صفحة لا تصرّح بالخيار المحدد: أول خيار ليس هو المستعمل.
        marked = ""
        assertThrows(RouterException::class.java) { router.tune("0", Tune(channel = 1)) }
        assertEquals(count + 1, saved.size)
        router.setLimit("0", 5)
        assertEquals(5, router.wifi().single().limit)
        router.setBlocked(phone, true)
        assertEquals("aabbcc001122", blocked["7"])
        assertTrue(router.devices().single().blocked)
        router.setBlocked(phone, false)
        assertTrue(blocked.isEmpty())
        router.line().let { assertEquals(9.5, it.downMargin!!, 0.01); assertEquals(Modulation.GDmt, it.modulation); assertEquals(42L, it.crc); assertNull(it.maxDown) }
    }

    // ---- هواوي ADSL

    @Test fun huaweiDsl() {
        var number = 0
        var param = "p0"; var token = "t0"
        var signed = false
        val wlan = JSONArray("""[{"ID":"wlan.1","WifiSsid":"Home","WifiSsidEnable":true,"WpaPreSharedKey":"********","BeaconType":"11i","IEEEiEncryptionMode":"AESEncryption","Channel":1,"FrequencyBand":"2.4GHz","WlanStandard":"b/g/n","X_Wlan11NBWControl":"20","RegulatoryDomain":"EG","TransmitPower":100,
            "WMMEnable":true,"X_Wlan11NHtMcs":"33","X_Wlan11NGIControl":"short","MaxBitRate":"Auto","X_WlanIsolateControl":false,"WifiHideBroadcast":true},
            {"ID":"wlan.2","WifiSsid":"Guest","WifiSsidEnable":false,"WpaPreSharedKey":"********","BeaconType":"None","Channel":1,"FrequencyBand":"2.4GHz","X_WlanIsolateControl":true,"WifiHideBroadcast":false}]""")
        val sent = ArrayList<Any>()
        val rules = ArrayList<JSONObject>()
        fun renew() { number++; param = "p$number"; token = "t$number" }
        fun html() = """<meta name="csrf_param" content="$param"/><meta name="csrf_token" content="$token"/><title>HG630 V2</title>"""
        fun wrap(data: Any) = Answer("while(1); /*$data*/")
        val web = serve { r ->
            if (r.method == "POST") {
                val body = JSONObject(r.body)
                val csrf = body.getJSONObject("csrf")
                val fresh = csrf.getString("csrf_param") == param && csrf.getString("csrf_token") == token
                val used = param to token
                renew()
                val next = JSONObject().put("csrf_param", param).put("csrf_token", token)
                if (!fresh) return@serve wrap(next.put("errcode", 1))
                when (r.path) {
                    "/api/system/user_login" -> {
                        val data = body.getJSONObject("data")
                        signed = data.getString("Password") == sha256("admin" + base64(sha256("secret12")) + used.first + used.second)
                        wrap(next.put("errorCategory", if (signed) "ok" else "user_pass_err"))
                    }
                    "/api/ntwk/WlanBasic" -> {
                        if (body.getString("action") == "AllSsidSettings") {
                            val all = body.getJSONArray("data")
                            sent += all
                            assertEquals("كل الشبكات تعود معًا", 2, all.length())
                            assertEquals("Basic", all.getJSONObject(1).getString("beacontype"))
                            wlan.getJSONObject(0).put("WifiHideBroadcast", all.getJSONObject(0).getInt("advertisement") == 0).put("IEEEiEncryptionMode", all.getJSONObject(0).get("wpaencmode"))
                            repeat(2) { i ->
                                wlan.getJSONObject(i).put("WifiSsid", all.getJSONObject(i).get("ssid"))
                                all.getJSONObject(i).getString("wpakey").takeIf { "*" !in it }?.let { wlan.getJSONObject(i).put("real", it) }
                            }
                        } else {
                            val config = body.getJSONObject("data").getJSONObject("config2g")
                            sent += config
                            assertEquals("20", config.getString("nbw"))
                            wlan.getJSONObject(0).put("Channel", config.get("channel")).put("WlanStandard", config.get("mode")).put("X_Wlan11NBWControl", config.get("nbw"))
                        }
                        wrap(next.put("errcode", 0))
                    }
                    "/api/ntwk/macfilter" -> {
                        val data = body.getJSONObject("data")
                        if (body.getString("action") == "create") rules += data.put("ID", "r1") else rules.removeAll { it.getString("ID") == data.getString("ID") }
                        wrap(next.put("errcode", 0))
                    }
                    else -> Answer("", 404)
                }
            } else when {
                r.path == "/" || r.path == "/html/advance.html" -> Answer(html())
                !signed -> Answer("", 404)
                r.path == "/api/system/deviceinfo" -> wrap(JSONObject("""{"DeviceName":"HG630 V2","SoftwareVersion":"V100"}"""))
                r.path == "/api/system/HostInfo" -> wrap(JSONArray("""[{"MACAddress":"aa:bb:cc:00:11:22","IPAddress":"192.168.1.5","HostName":"Ali","Layer2Interface":"SSID1","Active":true},{"MACAddress":"aa:bb:cc:00:11:33","IPAddress":"192.168.1.6","HostName":"PC","Layer2Interface":"LAN2","Active":false}]"""))
                r.path == "/api/ntwk/WlanBasic" -> wrap(wlan)
                r.path == "/api/ntwk/macfilter" -> wrap(JSONArray(rules))
                r.path == "/api/ntwk/dslinfo" -> wrap(JSONObject("""{"Status":"Up","DownCurrRate":"8190","UpCurrRate":"1020","DownMargin":"7.5","UpMargin":"9","DownAttenuation":"33","DownstreamMaxBitRate":"9100","Modulation":"ADSL2+"}"""))
                else -> Answer("", 404)
            }
        }
        val router = open(web, Family.HuaweiDsl)
        assertEquals("HG630 V2", router.info().model)
        assertEquals(listOf(true, false), router.devices().map { it.online })
        assertEquals(1, router.wifi().size)
        assertNull(router.wifi().single().password)
        // تغيير الاسم وحده يعيد كلمة سر لا نراها، فيُرفض قبل الإرسال.
        assertThrows(RouterException::class.java) { router.setWifi("wlan.1", "Beit", null) }
        assertEquals("Home", router.wifi().single().ssid)
        router.setWifi("wlan.1", "Beit", "newpass77")
        assertEquals("Beit", router.wifi().single().ssid)
        assertEquals("newpass77", wlan.getJSONObject(0).getString("real"))
        assertEquals("Guest", wlan.getJSONObject(1).getString("WifiSsid"))
        router.setChannel("wlan.1", 11)
        assertEquals(11, router.wifi().single().channel)
        router.setBlocked(phone, true)
        assertTrue(router.devices().first().blocked)
        router.setBlocked(phone, false)
        assertTrue(rules.isEmpty())
        router.line().let { assertEquals(7.5, it.downMargin!!, 0.01); assertEquals(9100, it.maxDown); assertEquals(Modulation.Adsl2Plus, it.modulation) }

        val main = wlan.getJSONObject(0)
        main.put("WlanStandard", "b/g").put("X_Wlan11NBWControl", "20_40").put("IEEEiEncryptionMode", "TKIPandAESEncryption").put("WifiHideBroadcast", true)
        assertEquals(listOf(11, Width.Auto, Safety.Mixed, true, true, null), state(router.wifi().single()))
        // كلمات السر مخفية: ما يُحفظ معها لا يُعرض ولا يُرسل.
        assertEquals(setOf(Part.Channel, Part.Width, Part.Modern), router.parts)
        sent.clear()
        assertThrows(RouterException::class.java) { router.tune("wlan.1", all.copy(wpsOff = false)) }
        assertTrue(sent.isEmpty())
        router.tune("wlan.1", Tune(channel = 6, width = Width.W20, modern = true))
        assertEquals(
            mapOf("ID" to "wlan.1", "country" to "EG", "power" to "100", "mode" to "b/g/n", "channel" to "6", "wmm" to "true", "nmcs" to "33", "nbw" to "20", "ngi" to "short"),
            (sent.single() as JSONObject).let { config -> config.keys().asSequence().associateWith { config.get(it).toString() } },
        )
        main.put("WpaPreSharedKey", "newpass77")
        wlan.getJSONObject(1).put("WpaPreSharedKey", "guest1234")
        router.wifi()
        assertTrue(Part.Cipher in router.parts)
        sent.clear()
        router.tune("wlan.1", Tune(cipher = Safety.Aes, show = true))
        assertEquals(listOf(6, Width.W20, Safety.Aes, false, false, null), state(router.wifi().single()))
        (sent.single() as JSONArray).let {
            assertEquals("newpass77" to "guest1234", it.getJSONObject(0).getString("wpakey") to it.getJSONObject(1).getString("wpakey"))
            assertEquals("Beit" to "Guest", it.getJSONObject(0).getString("ssid") to it.getJSONObject(1).getString("ssid"))
            assertEquals("11i" to "AESEncryption", it.getJSONObject(0).getString("beacontype") to it.getJSONObject(0).getString("wpaencmode"))
            assertEquals(listOf(false, true), listOf(it.getJSONObject(1).getBoolean("ssidenable"), it.getJSONObject(1).getBoolean("isolate")))
        }
        main.remove("WMMEnable")
        assertThrows(RouterException::class.java) { router.tune("wlan.1", Tune(channel = 1)) }
        assertEquals("لا كتابة مع قيمة ناقصة", 1, sent.size)
        signed = false
        assertThrows(com.khaled.mawja.router.SessionExpired::class.java) { router.devices() }
    }

    // ---- ‏ZTE

    @Test fun zte() {
        var signed = false
        val ap = linkedMapOf("_InstID" to "DEV.WIFI.AP1", "WLANViewName" to "DEV.WIFI.RD1", "Enable" to "1", "ESSID" to "Home", "ESSIDHideEnable" to "0", "BeaconType" to "11i", "WPAAuthMode" to "PSKAuthentication", "11iAuthMode" to "PSKAuthentication", "WPAEncryptType" to "TKIPandAESEncryption", "11iEncryptType" to "AESEncryption", "MaxUserNum" to "32")
        val psk = linkedMapOf("_InstID" to "DEV.WIFI.AP1.PSK1", "KeyPassphrase" to "old&pass1")
        val radio = linkedMapOf("_InstID" to "DEV.WIFI.RD1", "Band" to "2.4GHz", "AutoChannelEnabled" to "1", "Channel" to "6", "BandWidth" to "Auto", "Standard" to "b,g,n", "SideBand" to "0", "TxPower" to "100%")
        val sent = ArrayList<Map<String, String>>()
        var encoded = false
        val rules = ArrayList<Map<String, String>>()
        val lan = linkedMapOf(
            "_InstID" to "IGD", "IPAddr" to "192.168.1.1", "SubMask" to "255.255.255.0", "SubnetMask" to "255.255.255.0", "MinAddress" to "192.168.1.3", "MaxAddress" to "192.168.1.254",
            "IPRouters" to "192.168.1.1", "ServerEnable" to "1", "DnsServerSource" to "1", "DNSServer1" to "0.0.0.0", "DNSServer2" to "0.0.0.0", "LeaseTime" to "-1",
        )
        var saves = 0
        var opened = ""
        fun esc(text: String) = text.replace("&", "&amp;")
        fun xml(vararg blocks: Pair<String, List<Map<String, String>>>) = Answer(
            "<ajax_response_xml_root><IF_ERRORSTR>SUCC</IF_ERRORSTR>" + blocks.joinToString("") { (name, rows) ->
                "<$name>" + rows.joinToString("") { row -> "<Instance>" + row.entries.joinToString("") { "<ParaName>${it.key}</ParaName><ParaValue>${esc(it.value)}</ParaValue>" } + "</Instance>" } + "</$name>"
            } + "</ajax_response_xml_root>",
        )
        val web = serve { r ->
            val login = """<html>ZXHN H168N<input id="Frm_Username"><script>_sessionTmpToken = "\x61\x62";</script></html>"""
            when {
                r.path.endsWith("logintoken_lua.lua") -> Answer("<ajax_response_xml_root>98765</ajax_response_xml_root>")
                r.path == "/" && r.method == "POST" -> {
                    assertEquals("ab", r.one("_sessionTOKEN"))
                    signed = r.one("Password") == sha256("secret12" + "98765")
                    Answer("", headers = if (signed) mapOf("Set-Cookie" to "SID=1") else emptyMap())
                }
                r.path == "/" -> Answer(if (signed) "<html>home</html>" else login)
                !signed -> Answer(login)
                r.path == "/getpage.lua" -> { opened = Request.pairs(r.query).toMap().getValue("nextpage"); Answer("""<script>_sessionTmpToken = "";_sessionTmpToken = "\x74\x6b";</script>""") }
                r.method == "POST" -> {
                    assertEquals(sha256(r.body), r.header("Check"))
                    assertEquals("tk", r.one("_sessionTOKEN"))
                    when {
                        "EncryOption" in r.path -> { sent += r.form.toMap(); (ap.keys - "WLANViewName").forEach { ap[it] = r.one(it)!! }; psk["KeyPassphrase"] = r.one("KeyPassphrase")!! }
                        "BasicAdConf" in r.path -> { sent += r.form.toMap(); radio.keys.toList().forEach { radio[it] = r.one(it)!! } }
                        "DHCPBasicCfg" in r.path -> { saves++; lan.keys.toList().forEach { lan[it] = r.one(it).orEmpty() } }
                        "ParentCtrl" in r.path -> if (r.one("IF_ACTION") == "Delete") rules.clear() else rules += r.form.toMap() + ("_InstID" to "R1")
                    }
                    xml()
                }
                "EncryOption" in r.path -> { assertEquals("Localnet_WlanBasicAd_t.lp", opened); xml("OBJ_WLANAP_ID" to listOf(ap), "OBJ_WLANPSK_ID" to listOf(psk)).let { if (encoded) Answer(it.text.replace("</ajax", "<encode>KeyPassphrase</encode></ajax")) else it } }
                "BasicAdConf" in r.path -> xml("OBJ_WLANSETTING_ID" to listOf(radio), "OBJ_CHANNEL_ID" to listOf("20MHz", "40MHz", "Auto").map { mapOf("Band" to "2.4GHz", "BandWidth" to it, "ChannelList" to "1,6,11") })
                "DHCPBasicCfg" in r.path -> { assertEquals("Localnet_LanMgrIpv4_t.lp", opened); xml("OBJ_Br0AndDhcpsHosCfg_ID" to listOf(lan)) }
                "ParentCtrl" in r.path -> xml("OBJ_PARENTCTRL_ID" to rules)
                "WLAN_AccessDev" in r.path -> xml("OBJ_ACCESSDEV_ID" to listOf(mapOf("MACAddress" to "aa:bb:cc:00:11:22", "IPAddress" to "192.168.1.5", "HostName" to "Ali", "AliasName" to "SSID1")))
                "home_lanDevice" in r.path -> xml("OBJ_ACCESSDEV_ID" to emptyList())
                "internet_dsl_interface" in r.path -> xml("OBJ_DSLINTERFACE_ID" to listOf(mapOf("Status" to "Up", "Downstream_current_rate" to "16000", "Upstream_current_rate" to "1000", "Downstream_noise_margin" to "85", "Downstream_attenuation" to "300", "Downstream_max_rate" to "17000", "Module_type" to "ADSL_2plus", "DownCrc_errors" to "7")))
                else -> Answer("", 404)
            }
        }
        val router = open(web, Family.Zte)
        router.wifi().single().let { assertEquals("old&pass1", it.password); assertEquals(0, it.channel); assertEquals(32, it.limit) }
        router.setLimit("DEV.WIFI.AP1", 6)
        assertEquals("6" to "old&pass1", ap["MaxUserNum"] to psk["KeyPassphrase"])
        router.setWifi("DEV.WIFI.AP1", "بيتنا", "newpass77")
        assertEquals("بيتنا" to "newpass77", ap["ESSID"] to psk["KeyPassphrase"])
        router.setChannel("DEV.WIFI.AP1", 11)
        assertEquals(11, router.wifi().single().channel)
        router.setBlocked(phone, true)
        assertTrue(router.devices().single().blocked)
        router.setBlocked(phone, false)
        assertFalse(router.devices().single().blocked)
        router.line().let {
            assertEquals("8.5 لا 85", 8.5, it.downMargin!!, 0.01)
            assertEquals(Triple(17000, Modulation.Adsl2Plus, 7L), Triple(it.maxDown, it.modulation, it.crc))
        }

        ap += mapOf("BeaconType" to "WPAand11i", "11iEncryptType" to "TKIPandAESEncryption", "ESSIDHideEnable" to "1")
        assertEquals(listOf(11, Width.Auto, Safety.Mixed, false, true, null), state(router.wifi().single()))
        assertEquals(setOf(Part.Channel, Part.Width, Part.Cipher, Part.Show), router.parts)
        val old = ap.toMap() to radio.toMap()
        sent.clear()
        assertThrows(RouterException::class.java) { router.tune("DEV.WIFI.AP1", all) }
        assertTrue(sent.isEmpty())
        router.tune("DEV.WIFI.AP1", Tune(channel = 1, width = Width.W20, cipher = Safety.Aes, show = true))
        assertEquals(listOf(1, Width.W20, Safety.Aes, false, false, null), state(router.wifi().single()))
        assertEquals("نموذجان، وكل منهما مرة", 2, sent.size)
        assertEquals("newpass77", psk["KeyPassphrase"])
        val changed = setOf("BeaconType", "11iEncryptType", "WPAEncryptType", "ESSIDHideEnable")
        assertEquals(old.first - changed, ap - changed)
        assertEquals(old.second - setOf("Channel", "BandWidth"), radio - setOf("Channel", "BandWidth"))
        router.tune("DEV.WIFI.AP1", Tune(channel = 6))
        assertEquals("القناة وحدها لا تلمس كلمة السر", 3, sent.size)
        assertFalse("KeyPassphrase" in sent.last())

        val dns = setOf("DnsServerSource", "DNSServer1", "DNSServer2")
        val before = lan - dns
        assertEquals(emptyList<String>(), router.names())
        router.setNames(clean)
        assertEquals(clean, router.names())
        assertEquals("0", lan["DnsServerSource"])
        assertEquals("ما لم يُرسل يُمحى، فلا بد أنه أُرسل كله", before, lan - dns)
        router.setNames(emptyList())
        assertEquals(emptyList<String>(), router.names())
        assertEquals("192.168.1.1" to "0.0.0.0", lan["DNSServer1"] to lan["DNSServer2"])
        assertEquals(before, lan - dns)
        lan["MinAddress"] = ""
        assertThrows(RouterException::class.java) { router.setNames(clean) }
        assertEquals(2, saves)

        ap += mapOf("11iEncryptType" to "TKIPEncryption")
        encoded = true
        assertNull("المشفّرة ليست كلمة السر", router.wifi().single().password)
        assertThrows(RouterException::class.java) { router.setLimit("DEV.WIFI.AP1", 4) }
        encoded = false
        psk["KeyPassphrase"] = "******"
        assertThrows(RouterException::class.java) { router.setLimit("DEV.WIFI.AP1", 4) }
        assertThrows(RouterException::class.java) { router.tune("DEV.WIFI.AP1", Tune(channel = 11, cipher = Safety.Aes)) }
        assertEquals("لا نصف كتابة", 3, sent.size)
        router.wifi()
        assertEquals(setOf(Part.Channel, Part.Width), router.parts)
    }

    // ---- ‏TP-Link الحديث

    private class Modern {
        var ssid = "Home"; var key = "oldpass99"; var channel = "6"; var auto = "1"

        /** ما تضبطه صفحة الواي فاي الحقيقية غير الاسم وكلمة السر. */
        val air = linkedMapOf(
            "BeaconType" to "11i", "WPAAuthenticationMode" to "PSKAuthentication", "WPAEncryptionModes" to "TKIPEncryption", "IEEE11iAuthenticationMode" to "PSKAuthentication",
            "IEEE11iEncryptionModes" to "AESEncryption", "BasicEncryptionModes" to "None", "Standard" to "n", "X_TP_Bandwidth" to "Auto", "SSIDAdvertisementEnabled" to "1",
        )
        val dsl = linkedMapOf("enable" to "1", "modulationType" to "ADSL_G.dmt", "X_TP_AdslModulationCfg" to "ADSL_G.dmt", "X_TP_AnnexType" to "Annex A/L")
        var wps = "1"
        val doors = linkedMapOf("httpRemoteEnabled" to "0", "httpsRemoteEnabled" to "0")

        /** طلبات التغيير كما وصلت: الاسم وحقوله. */
        val changes = ArrayList<List<Pair<String, Map<String, String>>>>()
        val reserved = LinkedHashMap<String, Pair<String, String>>()
        var next = 1
        val lan = linkedMapOf(
            "DHCPServerEnable" to "1", "DHCPRelay" to "0", "minAddress" to "192.168.1.100", "maxAddress" to "192.168.1.199", "DHCPLeaseTime" to "86400",
            "IPRouters" to "192.168.1.1", "domainName" to "", "DNSServers" to "192.168.1.1,0.0.0.0",
        )
        var saves = 0

        /** يقرأ قائمة الأوامر كما يقرؤها الراوتر. */
        fun acts(text: String): String {
            val lines = text.split("\r\n")
            val types = lines[0].split('&').map(String::toInt)
            var at = 1
            val out = StringBuilder()
            val sets = ArrayList<Pair<String, Map<String, String>>>()
            types.forEachIndexed { index, type ->
                val head = Regex("""^\[([^#]+)#([\d,]+)#([\d,]+)](\d+),(\d+)$""").find(lines[at]) ?: error("bad head ${lines[at]}")
                val (oid, stack, _, number, count) = head.destructured
                assertEquals(index, number.toInt())
                val attributes = lines.subList(at + 1, at + 1 + count.toInt()).associate { it.substringBefore('=') to it.substringAfter('=', "") }
                at += 1 + count.toInt()
                if (type == 2) sets += oid to attributes
                fun row(stack: String, vararg fields: Pair<String, String>) = out.append("[$stack]$index\n" + fields.joinToString("") { "${it.first}=${it.second}\n" })
                when {
                    type == 1 && oid == "IGD_DEV_INFO" -> row("0,0,0,0,0,0", "modelName" to "TD-W9960", "softwareVersion" to "1.2.0")
                    type == 1 && oid == "STAT_CFG" -> row("0,0,0,0,0,0", "enable" to "1")
                    type == 5 && oid == "STAT_ENTRY" -> row("1,0,0,0,0,0", "macAddress" to "AA:BB:CC:00:11:22", "totalBytes" to "5000000000")
                    type == 5 && oid == "LAN_HOST_ENTRY" -> row("1,0,0,0,0,0", "IPAddress" to "192.168.1.5", "MACAddress" to "AA:BB:CC:00:11:22", "hostName" to "Ali", "X_TP_ConnType" to "1", "active" to "1")
                    type == 5 && oid == "LAN_WLAN" -> row("1,1,0,0,0,0", "SSID" to ssid, "enable" to "1", "X_TP_PreSharedKey" to key, "autoChannelEnable" to auto, "channel" to channel, *air.toList().toTypedArray())
                    type == 2 && oid == "LAN_WLAN" -> {
                        assertEquals("1,1,0,0,0,0", stack)
                        attributes["SSID"]?.let { ssid = it }; attributes["Channel"]?.let { channel = it }; attributes["AutoChannelEnable"]?.let { auto = it }
                        attributes["X_TP_PreSharedKey"]?.let { assertEquals(air["BeaconType"], attributes["BeaconType"]); assertEquals("AESEncryption", attributes["IEEE11iEncryptionModes"]); key = it }
                        air += attributes.filterKeys { it in air }
                    }
                    type == 1 && oid == "LAN_WLAN_WPS" -> { assertEquals("1,1,0,0,0,0", stack); row(stack, "enable" to wps) }
                    type == 2 && oid == "LAN_WLAN_WPS" -> { assertEquals("1,1,0,0,0,0", stack); wps = attributes.getValue("Enable") }
                    type == 1 && oid == "HTTP_CFG" -> row(stack, *doors.toList().toTypedArray())
                    type == 5 && oid == "WAN_DSL_INTF_STATS_TOTAL" -> row("1,0,0,0,0,0", "CRCErrors" to "153")
                    type == 2 && oid == "WAN_DSL_INTF_CFG" -> { assertEquals("1,0,0,0,0,0", stack); dsl += attributes.mapKeys { it.key.replaceFirst("Enable", "enable") } }
                    type == 5 && oid == "LAN_DHCP_STATIC_ADDR" -> reserved.forEach { (id, value) -> row(id, "chaddr" to value.first, "yiaddr" to value.second, "enable" to "1") }
                    type == 1 && oid == "LAN_HOST_CFG" -> { assertEquals("1,0,0,0,0,0", stack); row(stack, *lan.toList().toTypedArray()) }
                    type == 2 && oid == "LAN_HOST_CFG" -> {
                        assertEquals("1,0,0,0,0,0", stack)
                        assertEquals(lan.keys - "domainName", attributes.keys)
                        lan += attributes; saves++
                    }
                    type == 4 -> reserved.remove(stack)
                    type == 3 -> reserved["1,${next++},0,0,0,0"] = attributes.getValue("chaddr") to attributes.getValue("yiaddr")
                    type == 5 && oid == "WAN_DSL_INTF_CFG" -> row("1,0,0,0,0,0", "status" to "Up", "downstreamCurrRate" to "10240", "upstreamCurrRate" to "1024", "downstreamNoiseMargin" to "61", "downstreamAttenuation" to "250", "downstreamMaxRate" to "19484", *dsl.toList().toTypedArray())
                }
            }
            if (sets.isNotEmpty()) changes += sets
            return "$out[error]0"
        }
    }

    private fun checkModern(router: Router, modern: Modern) {
        assertEquals("TD-W9960", router.info().model)
        router.devices().single().let { assertEquals(5_000_000_000, it.bytes); assertEquals(false, it.wired) }
        router.setWifi("1,1,0,0,0,0", null, "newpass77")
        assertEquals("newpass77", modern.key)
        router.setWifi("1,1,0,0,0,0", "Beit", null)
        assertEquals("Beit" to "newpass77", modern.ssid to modern.key)
        assertThrows(RouterException::class.java) { router.setWifi("1,1,0,0,0,0", "a\r\nX=1", null) }
        router.setChannel("1,1,0,0,0,0", 11)
        assertEquals(11, router.wifi().single().channel)
        router.reserve(phone.mac, "192.168.1.5", "Ali")
        router.reserve(phone.mac, "192.168.1.9", "Ali")
        assertEquals("حجز واحد لكل جهاز", listOf(phone.mac to "192.168.1.9"), modern.reserved.values.toList())
        assertEquals(6.1, router.line().downMargin!!, 0.01)

        val before = modern.lan - "DNSServers"
        assertEquals("عنوان الراوتر نفسه يعني تلقائي", emptyList<String>(), router.names())
        router.setNames(clean)
        assertEquals(clean, router.names())
        router.setNames(clean.take(1))
        assertEquals("1.1.1.3,0.0.0.0" to clean.take(1), modern.lan["DNSServers"] to router.names())
        router.setNames(emptyList())
        assertEquals("0.0.0.0,0.0.0.0" to emptyList<String>(), modern.lan["DNSServers"] to router.names())
        assertEquals(before, modern.lan - "DNSServers")
        modern.lan.remove("minAddress")
        assertThrows(RouterException::class.java) { router.setNames(clean) }
        assertEquals(3, modern.saves)
    }

    private fun cookie(modern: Modern) = serve { r ->
        val ok = r.cookie() == "Authorization=Basic " + base64("admin:secret12")
        when {
            r.path == "/" -> Answer("""<title>TD-W8968</title><script src="/js/lib.js"></script>""")
            r.path == "/js/lib.js" -> Answer("""url="/cgi?"+x""")
            r.path == "/cgi" && !ok -> Answer("", 401)
            r.path == "/cgi" -> { assertTrue(r.header("Referer")!!.startsWith("http://127.0.0.1")); Answer(modern.acts(r.query + "\r\n" + r.body)) }
            else -> Answer("", 404)
        }
    }

    @Test fun tpLinkWithCookie() {
        val modern = Modern()
        checkModern(open(cookie(modern), Family.TpLink), modern)
    }

    @Test fun tpLinkTunes() {
        val modern = Modern()
        val mixed = "TKIPandAESEncryption"
        modern.air += mapOf("Standard" to "g", "BeaconType" to "WPAand11i", "WPAEncryptionModes" to mixed, "IEEE11iEncryptionModes" to mixed, "SSIDAdvertisementEnabled" to "0")
        val router = open(cookie(modern), Family.TpLink)
        val id = "1,1,0,0,0,0"
        assertEquals(listOf(0, Width.Auto, Safety.Mixed, true, true, true), state(router.wifi().single()))
        assertEquals(Part.entries.toSet(), router.parts)
        router.tune(id, all)
        assertEquals(
            "طلب واحد فيه كل شيء",
            listOf(
                listOf(
                    "LAN_WLAN" to mapOf(
                        "AutoChannelEnable" to "0", "Channel" to "11", "Standard" to "n", "X_TP_Bandwidth" to "20M", "BeaconType" to "WPAand11i",
                        "WPAAuthenticationMode" to "PSKAuthentication", "WPAEncryptionModes" to "AESEncryption",
                        "IEEE11iAuthenticationMode" to "PSKAuthentication", "IEEE11iEncryptionModes" to "AESEncryption",
                        "X_TP_PreSharedKey" to "oldpass99", "SSIDAdvertisementEnabled" to "1",
                    ),
                    "LAN_WLAN_WPS" to mapOf("Enable" to "0"),
                ),
            ),
            modern.changes,
        )
        assertEquals(listOf(11, Width.W20, Safety.Aes, false, false, false), state(router.wifi().single()))
        assertEquals("Home" to "oldpass99", modern.ssid to modern.key)
        router.tune(id, Tune(width = Width.W20))
        assertEquals(listOf("LAN_WLAN" to mapOf("Standard" to "n", "X_TP_Bandwidth" to "20M")), modern.changes.last())

        // كلمة سر مخفية، أو WEP، أو نمط لا نعرفه: لا كتابة.
        modern.key = "********"
        modern.air += mapOf("IEEE11iEncryptionModes" to mixed)
        router.wifi()
        assertEquals(Part.entries.toSet() - Part.Cipher, router.parts)
        assertThrows(RouterException::class.java) { router.tune(id, all) }
        modern.key = "oldpass99"
        modern.air += mapOf("BeaconType" to "Basic", "BasicEncryptionModes" to "WEPEncryption")
        assertEquals(Safety.Wep, router.wifi().single().cipher)
        assertThrows(RouterException::class.java) { router.tune(id, Tune(cipher = Safety.Aes)) }
        modern.air += mapOf("Standard" to "zz")
        assertNull(router.wifi().single().legacy)
        assertThrows(RouterException::class.java) { router.tune(id, Tune(modern = true)) }
        assertEquals(2, modern.changes.size)
    }

    @Test fun tpLinkLineAndRemote() {
        val modern = Modern()
        val router = open(cookie(modern), Family.TpLink)
        router.line().let { assertEquals(Triple(19484, Modulation.GDmt, 153L), Triple(it.maxDown, it.modulation, it.crc)) }
        router.setModulation(Modulation.Auto)
        assertEquals(listOf("WAN_DSL_INTF_CFG" to mapOf("Enable" to "1", "X_TP_AdslModulationCfg" to "Multimode", "X_TP_AnnexType" to "Annex A/L")), modern.changes.single())
        assertThrows(RouterException::class.java) { router.setModulation(Modulation.GDmt) }
        modern.dsl += mapOf("modulationType" to "VDSL2", "X_TP_AdslModulationCfg" to "VDSL2")
        assertNull(router.line().modulation)
        assertThrows(RouterException::class.java) { router.setModulation(Modulation.Auto) }
        assertEquals("خط VDSL لا يُلمس", 1, modern.changes.size)

        assertFalse(router.remote())
        modern.doors["httpsRemoteEnabled"] = "1"
        assertTrue(router.remote())
        modern.doors.clear()
        assertThrows(RouterException::class.java) { router.remote() }
    }

    @Test fun tpLinkEncrypted() = encrypted("TL-WR841N", inside = false)

    @Test fun tpLinkEncryptedArcherVr() = encrypted("Archer VR400", inside = true)

    @Test fun tpLinkEncryptedW9960() = encrypted("TD-W9960", inside = false)

    private fun encrypted(model: String, inside: Boolean) {
        val modern = Modern()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(512) }.generateKeyPair()
        val public = pair.public as RSAPublicKey
        val private = pair.private as RSAPrivateKey
        var aes: Pair<String, String>? = null
        var token: String? = null
        val seq = 123456L
        fun cipher(mode: Int, data: ByteArray): ByteArray = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(mode, SecretKeySpec(aes!!.first.toByteArray(), "AES"), IvParameterSpec(aes!!.second.toByteArray())); doFinal(data)
        }
        val web = serve { r ->
            when {
                r.path == "/" -> Answer("""<title>$model</title><script src="/js/lib.js"></script><script src="/js/tpEncrypt.js"></script>""" + token?.let { """<script>var token="$it";</script>""" }.orEmpty())
                r.path == "/js/lib.js" -> Answer("/cgi_gdpr")
                r.path == (if (inside) "/cgi/getGDPRParm" else "/cgi/getParm") -> Answer("[cgi]0\nvar ee=\"${public.publicExponent.toString(16).padStart(6, '0')}\";\nvar nn=\"${public.modulus.toString(16).padStart(128, '0')}\";\nvar seq=\"$seq\";\n$.ret=0;\n[error]0")
                r.path == "/cgi/login" -> {
                    assertEquals("TD-W9960", model)
                    val query = Request.pairs(r.query).toMap()
                    val head = query.getValue("sign").chunked(128).joinToString("") { part ->
                        BigInteger(part, 16).modPow(private.privateExponent, private.modulus).toString(16).padStart(128, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString()
                    }.trimEnd('\u0000')
                    val fields = Request.pairs(head).toMap()
                    aes = fields.getValue("key") to fields.getValue("iv")
                    assertEquals(seq + query.getValue("data").length, fields.getValue("s").toLong())
                    val right = cipher(Cipher.DECRYPT_MODE, Base64.getDecoder().decode(query.getValue("data"))).decodeToString() == "admin\nsecret12" && fields["h"] == md5("adminsecret12")
                    if (right) token = "tok1"
                    Answer(if (right) "[cgi]0\n$.ret=0;\n[error]0" else "[cgi]0\n$.ret=71233;\nvar currAuthTimes=1;\nvar currForbidTime=0;\n[error]0")
                }
                r.path == "/cgi_gdpr" -> {
                    val sign = r.body.substringAfter("sign=").substringBefore("\r\n")
                    val data = r.body.substringAfter("data=").substringBefore("\r\n")
                    val text = sign.chunked(128).joinToString("") { part ->
                        BigInteger(part, 16).modPow(private.privateExponent, private.modulus).toString(16).padStart(128, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString()
                    }.trimEnd('\u0000')
                    val fields = Request.pairs(text).toMap()
                    fields["key"]?.let { aes = it to fields.getValue("iv") }
                    assertEquals("الرقم التسلسلي", seq + data.length, fields.getValue("s").toLong())
                    val plain = cipher(Cipher.DECRYPT_MODE, Base64.getDecoder().decode(data)).decodeToString()
                    val good = fields["h"] == md5("adminsecret12")
                    val answer = if ("/cgi/login" in plain) {
                        val right = good && if (inside) "UserName=admin\r\nPasswd=${base64("secret12")}" in plain else "username=admin\r\npassword=secret12" in plain
                        if (right) { token = "tok1"; "[cgi]0\n$.ret=0;\n[error]0" } else "[cgi]0\n$.ret=71233;\nvar currAuthTimes=1;\nvar currForbidTime=0;\n[error]0"
                    } else {
                        assertEquals("tok1", r.header("TokenID"))
                        modern.acts(plain)
                    }
                    Answer(Base64.getEncoder().encodeToString(cipher(Cipher.ENCRYPT_MODE, answer.toByteArray())))
                }
                else -> Answer("", 404)
            }
        }
        val found = Detect.run(web)
        assertEquals(Family.TpLink, found.family)
        assertEquals(model, found.model)
        assertEquals(Login.Wrong(4), found.router!!.login("admin", "wrong"))
        assertEquals(Login.Ok, found.router!!.login("admin", "secret12"))
        checkModern(found.router!!, modern)
    }

    // ---- هواوي ألياف

    @Test fun huaweiOnt() {
        var signed = false
        var misses = 0
        val lan = "InternetGatewayDevice.LANDevice.1"
        var ssid = "Home"; var key = "oldpass99"; var limit = "32"; var channel = "1" to "0"
        var on = "0"
        var start = "192.168.1.2"; var dns = ""; var saves = 0
        val rules = ArrayList<List<String>>()
        val air = linkedMapOf("standard" to "11bgn", "width" to "0", "beacon" to "WPAand11i", "mixed" to "TKIPandAESEncryption", "aes" to "AESEncryption", "shown" to "0", "wps" to "1")
        val sent = ArrayList<Pair<String, List<Pair<String, String>>>>()
        fun esc(text: String) = text.toByteArray().joinToString("") { "\\x%02x".format(it) }
        val web = serve { r ->
            val login = """<script>function GetRandCnt(){ url='/asp/GetRandCount.asp' } var ProductName = 'HG8145V5'; var LoginTimes = '$misses'; var errloginlockNum = '3'; var LockLeftTime = '0';</script>"""
            val hidden = """<input type="hidden" id="hwonttoken" value="0123456789abcdef0123">"""
            when {
                r.path == "/asp/GetRandCount.asp" -> Answer("\uFEFFtok")
                r.path == "/login.cgi" -> {
                    assertEquals("tok", r.one("x.X_HW_Token"))
                    signed = r.one("PassWord") == base64("secret12")
                    if (signed) Answer("", headers = mapOf("Set-Cookie" to "Cookie=sid=77:Language:english:id=1;path=/")) else { misses++; Answer("") }
                }
                r.path == "/" -> Answer(login)
                !signed -> Answer(login)
                r.path.endsWith("/deviceinfo.asp") -> Answer("""new stDeviceInfo("d","sn","hw","V5R019","HG8145V5")""")
                r.path.endsWith("/GetLanUserDevInfo.asp") -> Answer("""new Array(new USERDevice("d","192.168.1.5","aa:bb:cc:00:11:22","SSID1","x","x","Online","x","x","${esc("علي")}"),null)""")
                r.path.endsWith("/WlanBasic.asp") -> Answer(
                    hidden + """function stWlan(domain,name,enable,ssid,wlHide,DeviceNum,BeaconType,BasicEncryptionModes,IEEE11iAuthenticationMode,IEEE11iEncryptionModes,X_HW_WPAand11iAuthenticationMode,X_HW_WPAand11iEncryptionModes){}
                    function stPreSharedKey(domain,psk){} function stWpsPin(domain, X_HW_ConfigMethod, Enable){} new stWpsPin("$lan.WLANConfiguration.1.WPS","PushButton","${air["wps"]}");
                    new stWlan("$lan.WLANConfiguration.1","ath0","1","${esc(ssid)}","${air["shown"]}","$limit","${air["beacon"]}","None","PSKAuthentication","${air["aes"]}","PSKAuthentication","${air["mixed"]}"); new stPreSharedKey("$lan.WLANConfiguration.1.PreSharedKey.1","$key");""",
                )
                r.path.endsWith("/wlanadvance_com_api.asp") -> Answer("""function stWlanWifi(domain,X_HW_Standard,AutoChannelEnable,Channel,X_HW_HT20){} new stWlanWifi("$lan.WLANConfiguration.1","${air["standard"]}","${channel.first}","${channel.second}","${air["width"]}")""")
                r.path.endsWith("/WlanAdvance.asp") -> Answer(hidden)
                r.path.endsWith("/dhcp2.asp") -> Answer(
                    hidden + """function dhcpmainst(domain,enable,startip,endip,leasetime,MainDNS,DNSServers){} function stipaddr(domain,enable,ipaddr,subnetmask){}
                    new dhcpmainst("$lan.LANHostConfigManagement","1","$start","192.168.1.254","86400","$dns",""); new stipaddr("$lan.IPInterface.1","1","192.168.1.1","255.255.255.0");""",
                )
                r.path.endsWith("/wlanmacfilter.asp") -> Answer(hidden + "var enableFilter = '$on'; var Mode = '0';" + rules.joinToString("") { row -> "new stMacFilter(${row.joinToString(",") { "\"$it\"" }})," })
                r.path.endsWith("/macfilter.asp") -> Answer("$hidden var enableFilter = '0'; var Mode = '0';")
                r.path.endsWith("/add.cgi") -> { rules += listOf("p${rules.size}", r.one("x.SSIDName")!!, r.one("x.DeviceName")!!, r.one("x.SourceMACAddress")!!); Answer("") }
                r.path.endsWith("/del.cgi") -> { rules.removeAll { row -> r.form.any { it.first == row[0] } }; Answer("") }
                r.path.endsWith("/set.cgi") -> {
                    assertEquals("0123456789abcdef0123", r.one("x.X_HW_Token"))
                    sent += r.query to r.form.filter { it.first != "x.X_HW_Token" }
                    mapOf("width" to "y.X_HW_HT20", "beacon" to "y.BeaconType", "aes" to "y.IEEE11iEncryptionModes", "shown" to "y.SSIDAdvertisementEnabled", "wps" to "z.Enable")
                        .forEach { (name, field) -> r.one(field)?.let { air[name] = it } }
                    r.one("y.SSID")?.let { ssid = it }; r.one("k.PreSharedKey")?.let { key = it; assertTrue("k=$lan.WLANConfiguration.1.PreSharedKey.1" in r.query) }
                    r.one("y.X_HW_AssociateNum")?.let { limit = it }; r.one("y.Channel")?.let { channel = r.one("y.AutoChannelEnable")!! to it }
                    r.one("x.WlanMacFilterRight")?.let { on = it }
                    r.one("z.X_HW_DNSList")?.let {
                        dns = it; saves++
                        assertTrue("z=$lan.LANHostConfigManagement&" in r.query)
                        assertEquals("لا يُذكر غير خوادم الأسماء", listOf("z.X_HW_DNSList", "x.X_HW_Token"), r.form.map { field -> field.first })
                    }
                    Answer("")
                }
                else -> Answer("", 404)
            }
        }
        val found = Detect.run(web)
        assertEquals(Family.HuaweiOnt to "HG8145V5", found.family to found.model)
        assertEquals(Login.Wrong(2), found.router!!.login("admin", "wrong"))
        assertEquals(Login.Ok, found.router!!.login("admin", "secret12"))
        val router = found.router!!
        assertEquals("علي", router.devices().single().name)
        val id = router.wifi().single().id
        router.setWifi(id, "بيتنا", "newpass77")
        router.wifi().single().let { assertEquals("بيتنا" to "newpass77", it.ssid to it.password) }
        router.setLimit(id, 4)
        assertEquals(4, router.wifi().single().limit)
        router.setChannel(id, 11)
        assertEquals(11, router.wifi().single().channel)
        assertEquals(listOf(11, Width.Auto, Safety.Mixed, false, true, true), state(router.wifi().single()))
        sent.clear()
        assertThrows(RouterException::class.java) { router.tune(id, all) }
        assertTrue(sent.isEmpty())
        router.tune(id, all.copy(channel = 6, modern = false))
        assertEquals(
            listOf(
                "y=$id&RequestFile=html/amp/wlanadv/WlanAdvance.asp" to listOf("y.Channel" to "6", "y.AutoChannelEnable" to "0", "y.X_HW_HT20" to "1"),
                "y=$id&z=$id.WPS&RequestFile=html/amp/wlanbasic/WlanBasic.asp" to listOf(
                    "y.SSIDAdvertisementEnabled" to "1", "y.BeaconType" to "11i", "y.IEEE11iAuthenticationMode" to "PSKAuthentication", "y.IEEE11iEncryptionModes" to "AESEncryption", "z.Enable" to "0",
                ),
            ),
            sent,
        )
        assertEquals(listOf(6, Width.W20, Safety.Aes, false, false, false), state(router.wifi().single()))
        assertEquals("newpass77" to 4, router.wifi().single().let { it.password to it.limit })
        air["beacon"] = "Basic"
        assertThrows(RouterException::class.java) { router.tune(id, Tune(channel = 1, cipher = Safety.Aes)) }
        assertEquals("لا نصف كتابة", 2, sent.size)
        router.setBlocked(phone.copy(wired = false), true)
        assertEquals("1" to 2, on to rules.size)
        assertTrue(router.devices().single().blocked)
        router.setBlocked(phone, false)
        assertTrue(rules.isEmpty())

        assertEquals(emptyList<String>(), router.names())
        router.setNames(clean)
        assertEquals("1.1.1.3,1.0.0.3" to clean, dns to router.names())
        router.setNames(emptyList())
        assertEquals("" to emptyList<String>(), dns to router.names())
        start = ""
        assertThrows(RouterException::class.java) { router.setNames(clean) }
        assertEquals(2, saves)

        // قائمة مطفأة فيها جهاز آخر: تشغيلها يقطعه، فلا نلمسها.
        on = "0"; rules += listOf("p9", "SSID-1", "Old", "AA:AA:AA:AA:AA:AA")
        assertThrows(RouterException::class.java) { router.setBlocked(phone, true) }
        assertEquals("0" to 1, on to rules.size)
    }

    @Test fun lineModesAreReadByTheirStandardNames() {
        val names = mapOf(
            "ADSL_2plus" to Modulation.Adsl2Plus, "ADSL2+" to Modulation.Adsl2Plus, "G.992.5_Annex_A" to Modulation.Adsl2Plus, "ADSL_G.dmt.bis" to Modulation.Adsl2, "ADSL2" to Modulation.Adsl2,
            "ADSL_G.dmt" to Modulation.GDmt, "G.DMT" to Modulation.GDmt, "Multimode" to Modulation.Auto, "VDSL2" to null, "T1.413" to null, "" to null, null to null,
        )
        names.forEach { (text, mode) -> assertEquals(text, mode, com.khaled.mawja.router.modulationOf(text)) }
    }

    // ---- أي راوتر

    @Test fun firstPageThatOnlyPointsElsewhereIsFollowed() {
        val real = "<form action=\"/Forms/login_security_1\"><input name=Login_Name></form>"
        for (first in listOf(
            "<html><head><meta http-equiv=\"refresh\" content=\"0; url=/login.html\"></head></html>",
            "<script>window.location.href='/login.html';</script>",
            "<script>top.location.replace(\"login.html\")</script>",
            "<frameset><frame src=\"login.html\" name=main></frameset>",
        )) {
            val web = serve { if (it.path == "/login.html") Answer(real) else Answer(first) }
            assertEquals(first, Family.Trendchip, Detect.run(web).family)
        }
    }

    @Test fun redirectToARouterNameStaysOnItsAddress() {
        val web = serve { if (it.path == "/in/login.htm") Answer("<input name=usernameEncrypt>") else Answer("", 302, mapOf("Location" to "http://tplinkwifi.net/in/login.htm")) }
        assertEquals(Family.Realtek, Detect.run(web).family)
    }

    @Test fun unknownRouterIsReadWithoutTouchingAnythingThatActs() {
        val asked = ArrayList<String>()
        val web = serve { call ->
            asked += call.path + call.query.let { if (it.isEmpty()) "" else "?$it" }
            if ("SID=7" !in call.cookie()) return@serve Answer("<input type=password name=p>", 401)
            when (call.path) {
                "/", "/main.html" -> Answer("""<frameset><frame src="menu.html"><frame src="info.html"></frameset>""")
                "/menu.html" -> Answer("""<script>var m=["wlsec.html","dhcpinfo.html","reboot.html","logout.html","resetrouter.html","wl.cmd?action=save","stats/adsl.html"];</script><a href="http://evil.example/x.html">x</a>""")
                "/wlsec.html" -> Answer("""<script>var wlSsid = 'Beit Khaled'; var bssid='x'; var wpaPskKey = '0944123456';</script><input name="wlSsidHide" value="0">""")
                "/dhcpinfo.html" -> Answer("<table><tr><td>Hostname</td><td>MAC Address</td><td>IP Address</td></tr><tr><td>Ali</td><td>aa:bb:cc:00:11:22</td><td>192.168.1.5</td><td>23 hours, 1 minutes</td></tr></table>")
                "/stats/adsl.html" -> Answer("<table><tr><td></td><td>Downstream</td><td>Upstream</td></tr><tr><td>SNR Margin (0.1 dB):</td><td>58</td><td>120</td></tr><tr><td>Rate (Kbps):</td><td>4096</td><td>512</td></tr></table>")
                else -> Answer("no", 404)
            }
        }
        web.cookies["SID"] = "7"
        val general = com.khaled.mawja.router.General(web, "${web.base}/main.html")
        assertTrue(general.explore())
        assertEquals(listOf("Beit Khaled" to "0944123456"), general.wifi().map { it.ssid to it.password })
        assertEquals(listOf(Triple("AA:BB:CC:00:11:22", "192.168.1.5", "Ali")), general.devices().map { Triple(it.mac, it.ip, it.name) })
        assertEquals(5.8, general.line().downMargin!!, 0.01)
        assertEquals(4096, general.line().downRate)
        assertTrue("$asked", asked.none { path -> listOf("reboot", "logout", "reset", "cmd").any { it in path } })
    }

    @Test fun reportHidesSecrets() {
        val text = """<input type="password" name="x" value="hunter22"> <input name="wlSsid" value="Beit"> var wpaPskKey = '0944123456'; var pppUser='kh@isp';
            <input name="channel" value="6"> aa:bb:cc:00:11:22 192.168.1.5 185.10.20.30 ${md5("mysecret")} ${base64("mysecret")} mysecret"""
        val out = com.khaled.mawja.router.Report.clean(text, listOf("mysecret"))
        for (bad in listOf("hunter22", "Beit", "0944123456", "kh@isp", "00:11:22", "185.10", "mysecret", md5("mysecret"), base64("mysecret"))) assertFalse("$bad in $out", bad in out)
        for (good in listOf("192.168.1.5", "value=\"6\"", "aa:bb:cc", "wpaPskKey")) assertTrue("$good missing in $out", good in out)
    }

    /** جولة على صفحات حقيقية محفوظة إن وُجدت على هذا الجهاز: تكشف القراءة الخاطئة. */
    @Test fun readingRealPages() {
        val root = java.io.File("/home/claude/routers-src")
        if (!root.exists()) return
        root.walk().filter { it.isDirectory }.forEach { dir ->
            val pages = dir.listFiles().orEmpty().filter { it.extension.lowercase() in setOf("htm", "html", "asp") && it.length() < 300_000 }.map { it.readText(Charsets.ISO_8859_1) }
            if (pages.size < 4) return@forEach
            val wifi = com.khaled.mawja.router.Reading.wifi(pages).map { it.ssid + "|" + it.password }
            val devices = com.khaled.mawja.router.Reading.devices(pages, "192.168.1.1").map { "${it.name}/${it.ip}" }
            val line = com.khaled.mawja.router.Reading.line(pages)
            if (wifi.isNotEmpty() || devices.isNotEmpty() || line != null) println("REAL ${dir.relativeTo(root)}: wifi=$wifi devices=${devices.take(5)} line=${line?.downMargin}/${line?.downRate}")
        }
    }

    // ---- ‏TP-Link: الإعدادات والمنع والسقف

    /** راوتر cgi يحفظ كائناته كما هي: ما يُكتب يُقرأ بعده، وما لا يعرفه يرد عليه بخطأ. */
    private class Box {
        val none = "0,0,0,0,0,0"
        val wifi = "1,1,0,0,0,0"
        var password = "secret12"
        val broken = HashSet<String>()
        val writes = ArrayList<Triple<Int, String, Map<String, String>>>()
        private var next = 5
        val data = linkedMapOf(
            "IGD_DEV_INFO" to rows(none to "modelName=Archer D5;softwareVersion=0.9.1;upTime=122324"),
            "STAT_CFG" to rows(none to "enable=0"),
            "STAT_ENTRY" to rows(),
            "UPNP_CFG" to rows(none to "enable=1"),
            "DMZ_HOST_CFG" to rows(none to "enable=1;IPAddress=192.168.1.50"),
            "DDOS_CFG" to rows(none to "enable=1;enableIcmpFilter=1;icmpThreshold=50;enableUdpFilter=0;udpThreshold=500;enableSynFilter=0;synThreshold=50;forbidLanPing=0;forbidWanPing=0"),
            "FIREWALL" to rows(none to "enable=0;firewallMode=1;defaultAction=0"),
            "INTERNAL_HOST" to rows(), "RULE" to rows(),
            "TC" to rows(none to "enable=0;linkType=1;upTotalBW=0;downTotalBW=0;iptvEnable=0"),
            "TC_RULE" to rows(),
            "L3_FORWARDING" to rows(none to "__ifAliasName=pppoe_8_35_1_d"),
            "LAN_HOST_ENTRY" to rows("1,0,0,0,0,0" to "IPAddress=192.168.1.5;MACAddress=AA:BB:CC:00:11:22;hostName=Ali;X_TP_ConnType=0;active=1", "2,0,0,0,0,0" to "IPAddress=192.168.1.6;MACAddress=AA:BB:CC:00:11:33;hostName=PC;X_TP_ConnType=1;active=1"),
            "LAN_HOST_CFG" to rows("1,0,0,0,0,0" to "DHCPServerEnable=1;DHCPRelay=0;minAddress=192.168.1.100;maxAddress=192.168.1.109;subnetMask=255.255.255.0;DNSServers=0.0.0.0,0.0.0.0;domainName=;IPRouters=192.168.1.1;DHCPLeaseTime=3600"),
            "LAN_WLAN" to rows(
                wifi to "SSID=Home;Enable=1;Standard=n;TransmitPower=50;TransmitPowerSupported=20,50,100;X_TP_BeaconInterval=400;X_TP_RTSThreshold=2346;" +
                    "X_TP_FragmentThreshold=2346;X_TP_DTIMFrequency=1;X_TP_GroupKeyUpdateInterval=0;WMMEnable=0;X_TP_ShortGIEnable=0;X_TP_IsolateClients=1",
            ),
            "LAN_WLAN_MSSIDENTRY" to rows("1,1,1,0,0,0" to "IsolateClients=1;name=wlan0", "1,1,2,0,0,0" to "IsolateClients=1;name=wlan0_1"),
            "LAN_WLAN_GUESTNET" to rows(wifi to "name=wlan0_1"),
            // من جواب Archer D5 حقيقي: جسر متصل، وPPPoE متصل، وثالث مطفأ.
            "WAN_IP_CONN" to rows("1,1,1,0,0,0" to "enable=1;name=br_8_35_0;connectionStatus=Connected;connectionType=IP_Bridged;connectionTrigger=OnDemand;X_TP_FirewallEnabled=0;maxMTUSize=1500"),
            "WAN_PPP_CONN" to rows(
                "1,1,1,0,0,0" to "enable=1;name=pppoe_8_35_1_d;connectionStatus=Connected;connectionType=IP_Routed;connectionTrigger=OnDemand;X_TP_FirewallEnabled=0;transportType=PPPoE;idleDisconnectTime=15;maxMRUSize=1400;password=hidden",
                "2,1,1,0,0,0" to "enable=0;name=ewan_pppoe;connectionStatus=Unconfigured;connectionType=IP_Routed;connectionTrigger=AlwaysOn;X_TP_FirewallEnabled=0;transportType=PPPoE;idleDisconnectTime=15;maxMRUSize=1480;password=",
            ),
            "WAN_DSL_INTF_CFG" to rows("1,0,0,0,0,0" to "enable=1;status=Up;downstreamCurrRate=4095;upstreamCurrRate=511;X_TP_Bitswap=On;X_TP_SRA=Off"),
        )

        fun row(oid: String, index: Int = 0) = data.getValue(oid)[index].second
        fun last() = writes.last()

        private fun rows(vararg list: Pair<String, String>) = list.map { (stack, text) ->
            stack to java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).apply { text.split(';').forEach { put(it.substringBefore('='), it.substringAfter('=')) } }
        }.toMutableList()

        fun acts(types: List<Int>, body: String): String {
            val lines = body.split("\r\n")
            val out = StringBuilder()
            var at = 0
            types.forEachIndexed { index, type ->
                val (oid, stack, parent, count) = Regex("""^\[([^#]+)#([\d,]+)#([\d,]+)]\d+,(\d+)$""").find(lines[at])!!.destructured
                val given = lines.subList(at + 1, at + 1 + count.toInt())
                val fields = given.associate { it.substringBefore('=') to it.substringAfter('=', "") }
                at += 1 + maxOf(count.toInt(), if (count == "0") 1 else 0)
                val list = data[oid]
                if (oid == "/cgi/auth") {
                    if (fields["oldPwd"] != password) return "[cgi]0\n\$.ret=71233;\n[error]0"
                    password = fields.getValue("pwd")
                    writes += Triple(type, oid, fields)
                    out.append("[cgi]0\n\$.ret=0;\n")
                    return@forEachIndexed
                }
                if (list == null || oid in broken) return "$out[error]9005"
                val mine = list.filter { stack == none || it.first == stack }
                when (type) {
                    1, 5, 6 -> mine.filter { type != 6 || it.first.startsWith(parent.trimEnd('0', ',')) }.take(if (type == 1) 1 else 99).forEach { (id, row) ->
                        if (given.any { it.isNotEmpty() && it !in row }) return "$out[error]9004"
                        out.append("[$id]$index\n")
                        row.filterKeys { name -> given.isEmpty() || given.any { it.equals(name, true) } }.forEach { (name, value) -> out.append("$name=$value\n") }
                    }
                    2 -> { val row = mine.single().second; assertTrue("$fields", fields.keys.all { it in row }); row.putAll(fields); writes += Triple(type, oid, fields) }
                    3 -> { list += rows("${next++},0,0,0,0,0" to given.joinToString(";")); writes += Triple(type, oid, fields) }
                    4 -> { assertTrue(stack != none); list.removeAll(mine); writes += Triple(type, oid, mapOf("stack" to stack)) }
                }
            }
            return "$out[error]0"
        }
    }

    private fun box(box: Box) = serve { r ->
        when {
            r.path == "/" -> Answer("""<title>TD-W8968</title><script src="/js/lib.js"></script>""")
            r.path == "/js/lib.js" -> Answer("""url="/cgi?"+x""")
            r.path == "/cgi" && r.cookie() != "Authorization=Basic " + base64("admin:${box.password}") -> Answer("", 401)
            r.path == "/cgi" -> Answer(box.acts(r.query.split('&').map(String::toInt), r.body))
            else -> Answer("", 404)
        }
    }

    private fun List<Setting>.of(knob: Knob) = firstOrNull { it.knob == knob }?.value

    @Test fun tpLinkSettings() {
        val box = Box()
        val router = open(box(box), Family.TpLink)
        val all = router.settings()
        assertEquals(
            mapOf(
                Knob.Power to "50", Knob.Beacon to "400", Knob.Rts to "2346", Knob.Fragment to "2346", Knob.Dtim to "1", Knob.Wmm to "off", Knob.ShortGi to "off", Knob.Isolation to "on",
                Knob.Mtu to "1400", Knob.Dial to "demand", Knob.Firewall to "off", Knob.Cap to "off", Knob.Bitswap to "on", Knob.Sra to "off", Knob.Pool to "10", Knob.Lease to "3600",
                Knob.Upnp to "on", Knob.Statistics to "off", Knob.Dmz to "192.168.1.50", Knob.Ping to "on", Knob.Uptime to "122324",
            ),
            all.associate { it.knob to it.value },
        )
        assertEquals(setOf(Knob.Bitswap, Knob.Sra, Knob.Uptime, Knob.Cap), all.filterNot { it.writable }.map { it.knob }.toSet())
        assertEquals(setOf(box.wifi), all.mapNotNull { it.wifi }.toSet())
        assertTrue("القراءة لا تكتب", box.writes.isEmpty())

        box.broken += listOf("LAN_WLAN", "DMZ_HOST_CFG")
        assertEquals("كائن معطّل لا يُضيع غيره", all.map { it.knob } - all.filter { it.wifi != null || it.knob == Knob.Dmz }.map { it.knob }.toSet(), router.settings().map { it.knob })
        box.broken.clear()

        router.set(
            listOf(
                Change(Knob.Beacon, "100", box.wifi), Change(Knob.Wmm, "on", box.wifi), Change(Knob.Power, "100", box.wifi), Change(Knob.Isolation, "off", box.wifi),
                Change(Knob.Mtu, "1480"), Change(Knob.Dial, "always"), Change(Knob.Pool, "100"), Change(Knob.Lease, "86400"), Change(Knob.Dmz, "off"), Change(Knob.Ping, "off"), Change(Knob.Upnp, "on"),
            ),
        )
        assertEquals(
            listOf(
                "DMZ_HOST_CFG" to mapOf("enable" to "0", "IPAddress" to "192.168.1.50"),
                "DDOS_CFG" to mapOf("enableIcmpFilter" to "1", "icmpThreshold" to "50", "enableUdpFilter" to "0", "udpThreshold" to "500", "enableSynFilter" to "0", "synThreshold" to "50", "forbidLanPing" to "0", "forbidWanPing" to "1"),
                "LAN_HOST_CFG" to mapOf(
                    "DHCPServerEnable" to "1", "DHCPRelay" to "0", "minAddress" to "192.168.1.100", "maxAddress" to "192.168.1.199", "IPRouters" to "192.168.1.1",
                    "DHCPLeaseTime" to "86400", "DNSServers" to "0.0.0.0,0.0.0.0",
                ),
                "WAN_PPP_CONN" to mapOf("connectionTrigger" to "AlwaysOn", "maxMRUSize" to "1480"),
                "LAN_WLAN_MSSIDENTRY" to mapOf("IsolateClients" to "0"),
                "LAN_WLAN" to mapOf(
                    "X_TP_BeaconInterval" to "100", "X_TP_RTSThreshold" to "2346", "X_TP_FragmentThreshold" to "2346", "X_TP_DTIMFrequency" to "1", "X_TP_GroupKeyUpdateInterval" to "0",
                    "WMMEnable" to "1", "X_TP_ShortGIEnable" to "0", "X_TP_IsolateClients" to "0", "transmitPower" to "100",
                ),
            ),
            box.writes.map { it.second to it.third },
        )
        assertEquals("شبكة الضيوف تبقى معزولة", "0" to "1", box.row("LAN_WLAN_MSSIDENTRY")["IsolateClients"] to box.row("LAN_WLAN_MSSIDENTRY", 1)["IsolateClients"])
        assertEquals("الاتصال المطفأ لا يُمس", "1480" to "", box.row("WAN_PPP_CONN", 1)["maxMRUSize"] to box.row("WAN_PPP_CONN", 1)["password"])

        // واحد لا يصح يوقف الكل.
        box.writes.clear()
        listOf(
            Change(Knob.Mtu, "1500"), Change(Knob.Bitswap, "off"), Change(Knob.Beacon, "5", box.wifi), Change(Knob.Beacon, "100"), Change(Knob.Wmm, "off", box.wifi),
            Change(Knob.Power, "70", box.wifi), Change(Knob.Pool, "200"), Change(Knob.Lease, "90"), Change(Knob.Dmz, "8.8.8"), Change(Knob.Qos, "on"), Change(Knob.Cap, "4000"),
        ).forEach { bad -> assertThrows("$bad", RouterException::class.java) { router.set(listOf(Change(Knob.Upnp, "off"), bad)) } }
        assertTrue(box.writes.isEmpty())
        box.row("LAN_WLAN").remove("X_TP_GroupKeyUpdateInterval")
        assertThrows(RouterException::class.java) { router.set(listOf(Change(Knob.Upnp, "off"), Change(Knob.Beacon, "200", box.wifi))) }
        assertTrue("حقل لا يُقرأ يمنع كل كتابة", box.writes.isEmpty())

        // المنع بلا حماية مفعّلة لا يُعرف أثره.
        box.row("DDOS_CFG")["enable"] = "0"
        assertNull(router.settings().of(Knob.Ping))
        // اتصالان عاملان ولا يُعرف الرئيسي.
        box.row("WAN_PPP_CONN", 1).putAll(mapOf("enable" to "1", "connectionStatus" to "Connected"))
        assertEquals("1480", router.settings().of(Knob.Mtu))
        box.row("L3_FORWARDING")["__ifAliasName"] = ""
        assertNull(router.settings().of(Knob.Mtu))
    }

    @Test fun tpLinkBlocks() {
        val box = Box()
        val router = open(box(box), Family.TpLink)
        fun blocked() = router.devices().filter { it.blocked }.map { it.mac }
        assertEquals(emptyList<String>(), blocked())
        box.writes.clear()
        router.setBlocked(phone, true)
        val name = "mawja-AABBCC001122"
        assertEquals(
            listOf(
                Triple(3, "INTERNAL_HOST", mapOf("type" to "1", "entryName" to name, "mac" to phone.mac, "isParentCtrl" to "0")),
                Triple(3, "RULE", mapOf("isParentCtrl" to "0", "ruleName" to name, "internalHostRef" to name, "externalHostRef" to "", "scheduleRef" to "", "action" to "1", "enable" to "1")),
                Triple(2, "FIREWALL", mapOf("enable" to "1")),
            ),
            box.writes,
        )
        assertEquals(listOf(phone.mac), blocked())
        box.data.getValue("LAN_HOST_ENTRY").removeAt(0)
        assertEquals("الممنوع الغائب يبقى ليُسمح له", listOf(phone.mac), blocked())

        // قاعدة لصاحب الراوتر على جهاز آخر، ومنع بجدول، وقاعدة للأهل على جهازنا نفسه.
        val host = box.data.getValue("INTERNAL_HOST")
        val rule = box.data.getValue("RULE")
        fun add(list: MutableList<Pair<String, java.util.TreeMap<String, String>>>, id: String, vararg fields: Pair<String, String>) {
            list += id to java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).apply { putAll(fields.toMap()) }
        }
        add(host, "20,0,0,0,0,0", "type" to "1", "entryName" to "TV", "mac" to "AA:BB:CC:00:11:44", "isParentCtrl" to "0")
        add(rule, "20,0,0,0,0,0", "ruleName" to "TV", "internalHostRef" to "TV", "externalHostRef" to "", "scheduleRef" to "night", "action" to "1", "enable" to "1", "isParentCtrl" to "0")
        add(host, "21,0,0,0,0,0", "type" to "1", "entryName" to "kid", "mac" to phone.mac, "isParentCtrl" to "1")
        add(rule, "21,0,0,0,0,0", "ruleName" to "kid", "internalHostRef" to "kid", "externalHostRef" to "", "scheduleRef" to "", "action" to "1", "enable" to "1", "isParentCtrl" to "1")
        assertEquals("منع في وقت معين ليس منعًا كاملًا", listOf(phone.mac), blocked())
        router.setBlocked(phone, false)
        assertEquals(listOf("TV", "kid"), host.map { it.second["entryName"] })
        assertEquals(listOf("TV", "kid"), rule.map { it.second["ruleName"] })
        assertEquals(emptyList<String>(), blocked())

        // قائمة سماح تعمل، أو قواعد قديمة نائمة، أو برنامج بلا نمط: لا كتابة.
        box.writes.clear()
        box.row("FIREWALL")["firewallMode"] = "0"
        assertThrows(RouterException::class.java) { router.setBlocked(phone, true) }
        assertThrows(RouterException::class.java) { router.setBlocked(phone, false) }
        box.row("FIREWALL").putAll(mapOf("enable" to "0", "firewallMode" to "1"))
        assertThrows(RouterException::class.java) { router.setBlocked(phone, true) }
        rule[0].second["enable"] = "0"
        box.row("FIREWALL")["firewallMode"] = "0"
        assertThrows(RouterException::class.java) { router.setBlocked(phone, true) }
        box.row("FIREWALL").remove("firewallMode")
        assertThrows(RouterException::class.java) { router.setBlocked(phone, true) }
        assertTrue(box.writes.isEmpty())
        // نمط لم يُختر بعد، ولا قواعد: نختار المنع.
        rule.removeAt(0)
        box.row("FIREWALL")["firewallMode"] = "2"
        router.setBlocked(phone, true)
        assertEquals(mapOf("enable" to "1", "firewallMode" to "1"), box.last().third)
        assertEquals(listOf(phone.mac), blocked())
    }

    @Test fun tpLinkCapsOneDevice() {
        val box = Box()
        val router = open(box(box), Family.TpLink)
        fun cap() = router.devices().first { it.mac == phone.mac }.cap
        assertNull(cap())
        box.writes.clear()
        // خط لا نعرف سرعته، وعنوان انتقل إلى جهاز آخر، وقاعدة نائمة: لا كتابة.
        box.row("WAN_DSL_INTF_CFG")["status"] = "Disabled"
        assertThrows(RouterException::class.java) { router.setSpeed(phone, 1024, null) }
        box.row("WAN_DSL_INTF_CFG")["status"] = "Up"
        assertThrows(RouterException::class.java) { router.setSpeed(phone.copy(ip = "192.168.1.6"), 1024, null) }
        assertThrows(RouterException::class.java) { router.setSpeed(phone, 0, null) }
        val old = java.util.TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).apply { putAll(mapOf("enable" to "1", "startIP" to "3232235777", "endIP" to "3232236030", "startPort" to "0", "endPort" to "0", "protocol" to "0", "downMaxBW" to "100", "ruleType" to "0")) }
        box.data.getValue("TC_RULE") += "3,0,0,0,0,0" to old
        assertThrows(RouterException::class.java) { router.setSpeed(phone, 1024, null) }
        assertTrue(box.writes.isEmpty())

        old["enable"] = "0"
        router.setSpeed(phone, 1024, null)
        assertEquals(
            listOf(
                Triple(2, "TC", mapOf("enable" to "3", "linkType" to "1", "upTotalBW" to "511", "downTotalBW" to "4095")),
                Triple(
                    3, "TC_RULE",
                    mapOf(
                        "enable" to "1", "startIP" to "3232235781", "endIP" to "3232235781", "startPort" to "0", "endPort" to "0", "protocol" to "0", "precedence" to "5",
                        "upMinBW" to "0", "upMaxBW" to "511", "downMinBW" to "0", "downMaxBW" to "1024", "flag" to "1",
                    ),
                ),
            ),
            box.writes,
        )
        assertEquals(1024, cap())
        assertNull(router.devices().first { it.mac != phone.mac }.cap)
        assertEquals("4095", router.settings().of(Knob.Cap))
        assertThrows("إطفاؤه يلغي سقف الجهاز", RouterException::class.java) { router.set(listOf(Change(Knob.Cap, "off"))) }

        // يعمل أصلًا بسقف وضعه صاحب الراوتر: لا نغيّره.
        box.row("TC")["downTotalBW"] = "3000"
        box.writes.clear()
        router.setSpeed(phone, 9000, 128)
        assertEquals(listOf(Triple(2, "TC_RULE", mapOf("enable" to "1", "upMinBW" to "0", "upMaxBW" to "128", "downMinBW" to "0", "downMaxBW" to "3000"))), box.writes)
        assertNull("بسرعة البيت كلها ليس سقفًا", cap())
        router.set(listOf(Change(Knob.Cap, "4000")))
        assertEquals(mapOf("enable" to "3", "linkType" to "1", "upTotalBW" to "511", "downTotalBW" to "4000"), box.last().third)
        // بعض الواجهات تحفظ العنوان بإشارة سالبة.
        box.row("TC_RULE", 1).putAll(mapOf("startIP" to "-1062731515", "endIP" to "-1062731515"))
        assertEquals(3000, cap())

        box.writes.clear()
        router.setSpeed(phone, null, null)
        router.setSpeed(phone, null, null)
        assertEquals("قاعدتنا وحدها، والمتحكم يبقى", listOf(4 to "TC_RULE"), box.writes.map { it.first to it.second })
        assertEquals(listOf(old), box.data.getValue("TC_RULE").map { it.second })
        assertEquals("3", box.row("TC")["enable"])
        router.set(listOf(Change(Knob.Cap, "off")))
        assertEquals(Triple(2, "TC", mapOf("enable" to "0")), box.last())
    }

    @Test fun tpLinkChangesItsOwnPassword() {
        val box = Box()
        val web = box(box)
        val router = open(web, Family.TpLink)
        assertTrue(Skill.Login in router.skills)
        // واجهة تشفّر الدخول: لم نرَ صفحتها.
        assertFalse(Skill.Login in com.khaled.mawja.router.TpLink(web, "cgi/getParm").skills)
        listOf("", "with space", "كلمة", "1234567890123456").forEach { assertThrows(it, RouterException::class.java) { router.setLogin("admin", "secret12", it) } }
        assertThrows(RouterException::class.java) { router.setLogin("admin", "wrong", "New&pass=1") }
        assertTrue(box.writes.isEmpty())
        router.setLogin("admin", "secret12", "New&pass=1")
        assertEquals(Triple(8, "/cgi/auth", mapOf("oldPwd" to "secret12", "name" to "admin", "pwd" to "New&pass=1")), box.writes.single())
        assertEquals("الجلسة نفسها تكمل", "Archer D5", router.info().model)
        assertTrue(Detect.run(web).router!!.login("admin", "secret12") is Login.Wrong)
        assertEquals(Login.Ok, Detect.run(web).router!!.login("admin", "New&pass=1"))
    }

    /** كل اسم نكتبه يجب أن يكون في نموذج بيانات الراوتر الحقيقي وقابلًا للكتابة، إن وُجد هنا. */
    @Test fun tpLinkWritesOnlyNamesTheRealRouterHas() {
        val root = java.io.File("/home/claude/routers-src/DaH4uk_emulators/public/routers/tp-link/archer/AC3200V1")
        if (!root.exists()) return
        val writable = HashMap<String, MutableSet<String>>()
        val path = ArrayList<String>()
        root.resolve("config/setreduced_data_model.xml").forEachLine { line ->
            Regex("""s="(\w+)_OBJ"""").find(line)?.let { path += it.groupValues[1]; return@forEachLine }
            if ("</" in line && path.isNotEmpty()) path.removeAt(path.lastIndex)
            Regex("""^\s*<(\w+) .*r="W"""").find(line)?.let { writable.getOrPut(path.lastOrNull().orEmpty()) { HashSet() } += it.groupValues[1].lowercase() }
        }
        val box = Box()
        val router = open(box(box), Family.TpLink)
        router.set(
            router.settings().filter { it.writable }.mapNotNull { now ->
                val next = now.choices.firstOrNull { it != now.value } ?: when (now.knob) { Knob.Dmz -> "off"; Knob.Lease -> "7200"; else -> "${now.low!! + 1}" }
                Change(now.knob, next, now.wifi)
            },
        )
        router.setBlocked(phone, true)
        router.setSpeed(phone, 512, 64)
        assertTrue(box.writes.size > 12)
        box.writes.forEach { (_, oid, fields) -> assertEquals(oid, emptyList<String>(), fields.keys.filter { it.lowercase() !in writable.getValue(oid) }) }
        val page = root.resolve("main/manageCtrl.htm").readText()
        listOf("/cgi/auth", "userCfg.oldPwd", "userCfg.name", "userCfg.pwd").forEach { assertTrue(it, it in page) }
    }

    // ---- ‏TP-Link القديم: الإعدادات وكلمة سر اللوحة

    /** صفحات حقيقية تُعدّل كما يعدّلها الراوتر. */
    private class Real(val root: java.io.File) {
        val posts = ArrayList<Pair<String, List<Pair<String, String>>>>()
        val pages = HashMap<String, String>()
        var password = "secret12"
        var signed = false

        fun page(path: String) = pages.getOrPut(path) { root.resolve(path.removePrefix("/").replace("home_wlan.htm", "home_wlan_11bgn.htm")).readText(Charsets.ISO_8859_1) }
        fun edit(path: String, old: String, new: String) { assertTrue(old, old in page(path)); pages[path] = page(path).replace(old, new) }

        /** ما يختلف عن نموذج الصفحة كما هو. */
        fun changed(path: String): Pair<String, Map<String, String?>> {
            val (to, sent) = posts.single()
            val before = Forms.fields(page(path)).toMap()
            val now = sent.toMap()
            return to to (before.keys + now.keys).filter { before[it] != now[it] }.associateWith { now[it] }
        }
    }

    private fun real(): Pair<Real, Web>? {
        val root = java.io.File("/home/claude/routers-src/omererdem_honeything/src/www/TD-8951ND")
        if (!root.exists()) return null
        val real = Real(root)
        return real to serve { r ->
            when {
                r.path == "/Forms/login_security_1" -> {
                    real.signed = r.one("uiWebLoginhiddenPassword") == md5(real.password)
                    Answer("", headers = mapOf("Set-Cookie" to if (real.signed) "C1=ok; path=/" else "C1=%00; path=/"))
                }
                r.path == "/" || !real.signed -> Answer("<form action='/Forms/login_security_1'>")
                r.method == "POST" -> { real.posts += r.path to r.form; if (r.path == "/Forms/tools_admin_1") real.password = r.one("uiViewTools_Password")!!; Answer("") }
                else -> runCatching { Answer(real.page(r.path)) }.getOrElse { Answer("", 404) }
            }
        }
    }

    @Test fun trendchipSettings() {
        val (real, web) = real() ?: return
        val router = open(web, Family.Trendchip)
        val expected = mapOf(
            Knob.Power to "100", Knob.ShortGi to "on", Knob.Beacon to "100", Knob.Rts to "2347", Knob.Fragment to "2346", Knob.Dtim to "1", Knob.Bitswap to "on", Knob.Sra to "on",
            Knob.Pool to "101", Knob.Lease to "259200", Knob.Upnp to "on", Knob.Firewall to "on", Knob.Qos to "off", Knob.Ping to "off",
        )
        assertEquals("الخط مقطوع في هذه الصفحات، فلا نقول شيئًا عن الاتصال", expected, router.settings().associate { it.knob to it.value })
        assertEquals(setOf(Knob.Qos, Knob.Ping), router.settings().filterNot { it.writable }.map { it.knob }.toSet())

        val status = "/status/status_deviceinfo.htm"
        val row = Regex("<TR><TD[^>]*>PVC0</TD>.*?</TR>").find(real.page(status))!!.value
        real.edit(status, row, row.replace(">Down<", ">Up<"))
        real.edit("/navigation-basic.html", "home_wan_bridge.htm", "home_wan_PPP.htm")
        router.settings().let { assertEquals("1480" to "always", it.of(Knob.Mtu) to it.of(Knob.Dial)) }
        assertThrows("كلمة سر الاشتراك ليست في النموذج", RouterException::class.java) { router.set(listOf(Change(Knob.Mtu, "1492"))) }

        fun write(vararg changes: Change) { real.posts.clear(); router.set(changes.toList()) }
        write(Change(Knob.Beacon, "200", "0"), Change(Knob.ShortGi, "off", "0"), Change(Knob.Dtim, "3", "0"))
        assertEquals("/Forms/home_wlan_1" to mapOf("BeaconInterval" to "200", "DTIM" to "3", "WLANGuardInterval" to "800 nsec"), real.changed("/basic/home_wlan.htm"))
        write(Change(Knob.Sra, "off"))
        assertEquals("/Forms/adv_adsl_1" to mapOf("adslcfgSRAEnableCheck" to null), real.changed("/advanced/adv_adsl.htm"))
        write(Change(Knob.Pool, "150"), Change(Knob.Lease, "86400"))
        assertEquals("/Forms/home_lan_1" to mapOf("sysPoolCount" to "150", "dhcp_LeaseTime" to "86400", "uiViewDns1Mark" to null, "uiViewDns2Mark" to null), real.changed("/basic/home_lan.htm"))
        write(Change(Knob.Upnp, "off"))
        assertEquals("/Forms/rpUPNP_1" to mapOf("UPnP_active" to "0"), real.changed("/access/access_upnp.htm"))
        write(Change(Knob.Firewall, "off"))
        assertEquals("/Forms/adv_firewall_1" to mapOf("firewallTypeRadio" to "0"), real.changed("/advanced/adv_firewall.htm"))
        write(Change(Knob.Upnp, "on"))
        assertTrue("كما هو: لا كتابة", real.posts.isEmpty())

        listOf(Change(Knob.Fragment, "1001", "0"), Change(Knob.Rts, "1000", "0"), Change(Knob.Pool, "200"), Change(Knob.Qos, "on"), Change(Knob.Wmm, "on", "0"), Change(Knob.Power, "50", "0"))
            .forEach { bad -> assertThrows("$bad", RouterException::class.java) { router.set(listOf(Change(Knob.Upnp, "off"), bad)) } }
        real.edit("/basic/home_wlan.htm", "10660836", "********")
        assertThrows("كلمة سر محجوبة", RouterException::class.java) { router.set(listOf(Change(Knob.Upnp, "off"), Change(Knob.Beacon, "150", "0"))) }
        assertTrue(real.posts.isEmpty())

        // صفحة تغيب، ومربع مطفأ، وطاقة لا نعرف كم بالمئة هي.
        real.pages["/access/access_upnp.htm"] = ""
        real.edit("/advanced/adv_adsl.htm", "adslcfgBitswapEnableCheck\" CHECKED", "adslcfgBitswapEnableCheck\"")
        real.edit("/basic/home_wlan.htm", "<OPTION SELECTED>High", "<OPTION>High")
        real.edit("/basic/home_wlan.htm", "<OPTION>Low", "<OPTION SELECTED>Low")
        router.settings().let { assertEquals(listOf(null, "off", null, "101"), listOf(it.of(Knob.Upnp), it.of(Knob.Bitswap), it.of(Knob.Power), it.of(Knob.Pool))) }
        write(Change(Knob.Bitswap, "on"))
        assertEquals("/Forms/adv_adsl_1" to mapOf("adslcfgBitswapEnableCheck" to "on"), real.changed("/advanced/adv_adsl.htm"))
    }

    @Test fun trendchipChangesItsOwnPassword() {
        val (real, web) = real() ?: return
        val router = open(web, Family.Trendchip)
        listOf("", "with space", "كلمة", "x".repeat(31)).forEach { assertThrows(it, RouterException::class.java) { router.setLogin("admin", "secret12", it) } }
        assertThrows(RouterException::class.java) { router.setLogin("admin", "wrong", "New&pass=1") }
        assertTrue(real.posts.isEmpty())
        router.setLogin("admin", "secret12", "New&pass=1")
        assertEquals(listOf("/Forms/tools_admin_1" to listOf("uiViewTools_Password" to "New&pass=1", "uiViewTools_PasswordConfirm" to "New&pass=1")), real.posts)
        assertTrue(Detect.run(web).router!!.login("admin", "secret12") is Login.Wrong)
        assertEquals(Login.Ok, Detect.run(web).router!!.login("admin", "New&pass=1"))
    // ---- الإعدادات كلها، وسقف الجهاز، وكلمة سر اللوحة

    }

    private val tv = Device("AA:BB:CC:00:11:33", "192.168.1.6", "TV")

    private fun values(list: List<Setting>) = list.associate { (it.wifi?.let { id -> "$id/" }.orEmpty() + it.knob) to it.value }
    private fun writable(list: List<Setting>) = list.filter { it.writable }.map { it.knob }.toSet()
    private fun refused(router: Router, vararg changes: Change) { assertThrows(RouterException::class.java) { router.set(changes.toList()) } }

    /** مقلّد من ملفات lua في برنامج HG659 نفسه. */
    @Test fun huaweiDslSettings() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val open = pair.public as RSAPublicKey
        var secret = "secret12"
        var number = 0
        var signed = false
        var lost = setOf<String>()
        fun air(id: String, band: String, mode: String, width: String) = """{"ID":"$id","WifiSsid":"Home$id","WifiSsidEnable":true,"WpaPreSharedKey":"********","BeaconType":"11i","IEEEiEncryptionMode":"AES","Channel":0,"FrequencyBand":"$band","WlanStandard":"$mode",
            "X_Wlan11NBWControl":"$width","RegulatoryDomain":"EG","TransmitPower":50,"WMMEnable":false,"X_Wlan11NHtMcs":"auto","X_Wlan11NGIControl":"long","MaxBitRate":"0","X_WlanIsolateControl":true,"WifiHideBroadcast":false}"""
        fun host(mac: String, name: String) = """{"ID":"h.$name.","MACAddress":"$mac","IPAddress":"192.168.1.5","HostName":"$name","ActualName":"$name","Layer2Interface":"SSID1","Active46":true,
            "DeviceMaxDownLoadRate":0,"DeviceDownRateEnable":false,"QosclassID":"","PolicerID":"","ClassQueue":-1}"""
        val pages = linkedMapOf<String, Any>(
            "/api/ntwk/WlanBasic" to JSONArray("[${air("w1.", "2.4GHz", "b/g/n", "20")},${air("w5.", "5GHz", "a/n/ac", "80")}]"),
            "/api/app/qos" to JSONObject("""{"Enable":true,"UpBandWidth":900,"DownBandWidth":2048,"WmmEnable":true}"""),
            "/api/ntwk/lan_upnp" to JSONObject("""{"enable":true}"""),
            "/api/ntwk/firewall" to JSONObject("""{"CurrentLevel":"Disable","SetLevel":"Disable","IcmpFlooding":true,"SynFlooding":false,"ArpAttack":true}"""),
            "/api/ntwk/dmz" to JSONObject("""{"HostIPAddress":"AA:BB:CC:00:11:22","Enable":true}"""),
            "/api/ntwk/lan_server" to JSONObject("""{"ID":"l.","ServerEnable":true,"MinIP":"192.168.1.2","MaxIP":"192.168.1.11","DNSServerone":"","DNSServertwo":"","DHCPLeaseTime":60,"UseAllocatedWAN":"Normal","dnsmode":"true","Option66Value":"eA=="}"""),
            "/api/ntwk/lan_host" to JSONObject("""{"FristIP":"192.168.1.1","FirstMac":"255.255.255.0"}"""),
            "/api/ntwk/wan" to JSONArray("""[{"ID":"a","ConnectionType":"Bridged","ConnectionStatus":"Connected","ServiceList":"OTHER","MTU":1500},{"ID":"b","ConnectionType":"PPP_Routed","ConnectionStatus":"Connected","ServiceList":"TR069_INTERNET","MRU":1492,"MTU":1500,"PPPTrigger":"OnDemand"}]"""),
            "/api/ntwk/acl" to JSONArray("""[{"ServiceType":"ICMP","AccessDirection":"WAN"}]"""),
            "/api/system/deviceinfo" to JSONObject("""{"DeviceName":"HG659","UpTime":90061}"""),
            "/api/ntwk/wan_st" to JSONArray("""[{"ID":"a","sendbytes":1000,"receivebytes":"5000000000"},{"ID":"b","sendbytes":24,"receivebytes":0}]"""),
            "/api/system/HostInfo" to JSONArray("[${host("AA:BB:CC:00:11:22", "Ali")},${host("AA:BB:CC:00:11:33", "TV")}]"),
            "/api/ntwk/macfilter" to JSONArray("""[{"ID":"u1","RuleName":"Kids","Enable":true,"Devices":[{"MACAddress":"AA:BB:CC:00:11:22"}]}]"""),
            "/api/system/useraccount" to JSONArray("""[{"username":"admin","userlevel":2,"enableprompt":false,"promptinfo":"","ID":"u.1."}]"""),
        )
        val sent = ArrayList<Triple<String, String?, Any>>()
        val web = serve { r ->
            fun wrap(data: Any) = Answer("while(1); /*$data*/")
            fun html() = """<meta name="csrf_param" content="p$number"/><meta name="csrf_token" content="t$number"/><meta name="n" content="${open.modulus.toString(16)}"/><meta name="e" content="${open.publicExponent.toString(16)}"/><title>HG659</title>"""
            if (r.method != "POST") return@serve when {
                r.path == "/" || r.path == "/html/advance.html" -> { number++; Answer(html()) }
                !signed || r.path in lost || r.path !in pages -> Answer("", 404)
                else -> wrap(pages.getValue(r.path))
            }
            val text = if ("enc" !in r.header("Content-Type").orEmpty()) r.body else {
                val lock = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, pair.private as RSAPrivateKey) }
                String(Base64.getDecoder().decode(r.body.chunked(512).joinToString("") { part -> String(lock.doFinal(BigInteger(part, 16).toByteArray().let { bytes -> ByteArray(256).also { out -> bytes.takeLast(256).toByteArray().let { it.copyInto(out, 256 - it.size) } } })) }))
            }
            val body = JSONObject(text)
            val used = body.getJSONObject("csrf")
            val fresh = used.getString("csrf_param") == "p$number" && used.getString("csrf_token") == "t$number"
            number++
            val next = JSONObject().put("csrf_param", "p$number").put("csrf_token", "t$number").put("errcode", if (fresh) 0 else 1)
            if (!fresh) return@serve wrap(next)
            val data = body.opt("data")
            val action = body.optString("action").ifEmpty { null }
            if (r.path == "/api/system/user_login") {
                signed = (data as JSONObject).getString("Password") == sha256("admin" + base64(sha256(secret)) + used.getString("csrf_param") + used.getString("csrf_token"))
                return@serve wrap(next.put("errorCategory", if (signed) "ok" else "user_pass_err"))
            }
            if (r.path == "/api/system/user_logout") { signed = false; return@serve wrap(next) }
            sent += Triple(r.path, action, data!!)
            when (r.path) {
                "/api/ntwk/WlanBasic" -> (data as JSONObject).keys().forEach { band ->
                    val config = data.getJSONObject(band)
                    val row = (pages[r.path] as JSONArray).getJSONObject(if (band == "config5g") 1 else 0)
                    assertEquals(row.get("ID"), config.get("ID"))
                    row.put("TransmitPower", config.get("power")).put("WMMEnable", config.get("wmm")).put("X_Wlan11NGIControl", config.get("ngi"))
                }
                "/api/ntwk/firewall" -> pages[r.path] = JSONObject("$data").put("CurrentLevel", (data as JSONObject).get("SetLevel"))
                "/api/app/qosclass_host" -> (pages["/api/system/HostInfo"] as JSONArray).let { hosts -> (0 until 2).map(hosts::getJSONObject).first { it.get("ID") == (data as JSONObject).get("ID") } }
                    .put("DeviceDownRateEnable", (data as JSONObject).get("DeviceDownRateEnable")).put("DeviceMaxDownLoadRate", data.get("DeviceMaxDownLoadRate")).put("QosclassID", "q").put("PolicerID", "p")
                "/api/ntwk/macfilter" -> {
                    val rules = pages.getValue(r.path) as JSONArray
                    val at = (0 until rules.length()).firstOrNull { rules.getJSONObject(it).get("ID") == (data as JSONObject).get("ID") }
                    if (action == "delete") rules.remove(at!!) else if (action == "update") rules.put(at!!, data) else if (rules.length() >= 8) next.put("errcode", 9004) else rules.put((data as JSONObject).put("ID", "n${rules.length()}"))
                }
                "/api/system/useraccount" -> if ((data as JSONObject).getString("curpwd") == sha256(secret)) secret = data.getString("newpwd") else next.put("curpwd", "useraccount.errpwd")
                else -> pages[r.path] = data
            }
            wrap(next)
        }
        val router = open(web, Family.HuaweiDsl)
        val list = router.settings()
        assertEquals(
            mapOf(
                "w1./Power" to "50", "w1./Wmm" to "off", "w1./ShortGi" to "off", "w1./Isolation" to "on", "w5./Power" to "50", "w5./Wmm" to "off", "w5./ShortGi" to "off", "w5./Isolation" to "on",
                "Qos" to "on", "Cap" to "2048", "Upnp" to "on", "Firewall" to "off", "Dmz" to "AA:BB:CC:00:11:22", "Pool" to "10", "Lease" to "60", "Mtu" to "1492", "Dial" to "demand", "Ping" to "on", "Uptime" to "90061",
            ),
            values(list),
        )
        assertEquals(setOf(Knob.Power, Knob.Wmm, Knob.ShortGi, Knob.Qos, Knob.Cap, Knob.Upnp, Knob.Firewall, Knob.Dmz, Knob.Pool, Knob.Lease), writable(list))
        assertEquals(5_000_001_024, router.total())
        assertEquals(listOf(Safety.Aes, Safety.Aes), router.wifi().map { it.cipher })

        // ما لا نعرف كتابته يوقف الطلب كله قبل أول كتابة.
        refused(router, Change(Knob.Upnp, "off"), Change(Knob.Mtu, "1400"))
        refused(router, Change(Knob.Power, "100", "w1."), Change(Knob.Power, "33", "w5."))
        refused(router, Change(Knob.Upnp, "off"), Change(Knob.Pool, "300"))
        refused(router, Change(Knob.Isolation, "off", "w1."))
        assertTrue(sent.isEmpty())

        val server = JSONObject("${pages["/api/ntwk/lan_server"]}")
        router.set(
            listOf(
                Change(Knob.Power, "100", "w1."), Change(Knob.Wmm, "on", "w1."), Change(Knob.ShortGi, "on", "w5."), Change(Knob.Qos, "on"), Change(Knob.Cap, "off"),
                Change(Knob.Upnp, "off"), Change(Knob.Firewall, "on"), Change(Knob.Dmz, "off"), Change(Knob.Pool, "200"), Change(Knob.Lease, "86400"),
            ),
        )
        fun flat(data: Any) = (data as JSONObject).let { row -> row.keys().asSequence().associateWith { row.get(it).toString() } }
        assertEquals(listOf("WlanBasic", "WlanBasic", "qos", "lan_upnp", "firewall", "dmz", "lan_server"), sent.map { it.first.substringAfterLast('/') })
        assertEquals("صفحات الكائن الواحد بلا action", listOf("SendSettings", "SendSettings", null, null, null, null, null), sent.map { it.second })
        assertEquals(
            mapOf("ID" to "w1.", "country" to "EG", "power" to "100", "mode" to "b/g/n", "channel" to "0", "wmm" to "true", "nmcs" to "auto", "nbw" to "20", "ngi" to "long"),
            flat((sent[0].third as JSONObject).getJSONObject("config2g")),
        )
        assertEquals("80" to "short", (sent[1].third as JSONObject).getJSONObject("config5g").let { it.getString("nbw") to it.getString("ngi") })
        assertEquals(mapOf("Enable" to "true", "UpBandWidth" to "900", "DownBandWidth" to "1000000", "WmmEnable" to "true"), flat(sent[2].third))
        assertEquals(mapOf("HostIPAddress" to "AA:BB:CC:00:11:22", "Enable" to "false"), flat(sent[5].third))
        assertEquals(flat(server) + mapOf("MaxIP" to "192.168.1.201", "DHCPLeaseTime" to "86400"), flat(sent[6].third))
        values(router.settings()).let { now ->
            assertEquals(listOf("100", "on", "on", "off", "off", "on", "off", "200", "86400"), listOf("w1./Power", "w1./Wmm", "w5./ShortGi", "Cap", "Upnp", "Firewall", "Dmz", "Pool", "Lease").map { now[it] })
            assertEquals("50" to "off", now["w5./Power"] to now["w5./Wmm"])
        }
        sent.clear()
        router.set(listOf(Change(Knob.Upnp, "off")))
        assertTrue("القيمة نفسها لا تُكتب", sent.isEmpty())

        // سقف لجهاز واحد.
        router.devices()
        assertTrue(Skill.Speed in router.skills)
        router.setSpeed(phone, 1500, null)
        assertEquals(listOf(1500, null), router.devices().map { it.cap })
        flat(sent.single().third).let { assertEquals(listOf("h.Ali.", "true", "1500", "-1", "Mawja001122"), listOf("ID", "DeviceDownRateEnable", "DeviceMaxDownLoadRate", "ClassQueue", "ActualName").map(it::get)) }
        router.setSpeed(phone, null, null)
        assertNull(router.devices().first().cap)
        assertThrows(RouterException::class.java) { router.setSpeed(phone, 1500, 300) }
        pages["/api/app/qos"] = JSONObject("""{"Enable":false,"UpBandWidth":256,"DownBandWidth":512,"WmmEnable":true}""")
        sent.clear()
        assertThrows("سقف قديم نائم", RouterException::class.java) { router.setSpeed(tv, 1500, null) }
        assertTrue(sent.isEmpty())

        // أجهزة كثيرة في قاعدة واحدة، وقاعدة صاحب الراوتر كما هي.
        val rules = pages.getValue("/api/ntwk/macfilter") as JSONArray
        val kids = "${rules.get(0)}"
        val crowd = (10..21).map { Device("AA:BB:CC:00:22:$it") }
        (crowd + phone + phone).forEach { router.setBlocked(it, true) }
        assertEquals(2, rules.length())
        assertEquals(13, rules.getJSONObject(1).getJSONArray("Devices").length())
        crowd.drop(1).forEach { router.setBlocked(it, false) }
        assertEquals(listOf(true, false), router.devices().map { it.blocked })
        router.setBlocked(crowd[0], false)
        router.setBlocked(phone, false)
        assertEquals(1 to kids, rules.length() to "${rules.get(0)}")

        // كلمة سر اللوحة.
        assertTrue(Skill.Login in router.skills)
        sent.clear()
        for (bad in listOf("Short1", "onlyletters", "nimda", "secret12", "طويلة جدا 123")) assertThrows(bad, RouterException::class.java) { router.setLogin("admin", "secret12", bad) }
        assertTrue(sent.isEmpty())
        assertThrows("القديمة خطأ", RouterException::class.java) { router.setLogin("admin", "wrong", "New&Pass \"9") }
        assertEquals("secret12", secret)
        router.setLogin("admin", "secret12", "New&Pass \"9")
        router.logout()
        assertTrue(router.login("admin", "secret12") is Login.Wrong)
        assertEquals(Login.Ok, router.login("admin", "New&Pass \"9"))

        // صفحات غائبة لا تضيّع غيرها، وجلسة انتهت تُقال كما هي.
        lost = setOf("/api/ntwk/WlanBasic", "/api/app/qos", "/api/ntwk/lan_host", "/api/ntwk/wan_st")
        assertEquals(setOf("Upnp", "Firewall", "Dmz", "Pool", "Lease", "Mtu", "Dial", "Ping", "Uptime"), values(router.settings()).keys)
        assertFalse("بلا قناع الشبكة لا نوسّع", Knob.Pool in writable(router.settings()))
        refused(router, Change(Knob.Upnp, "on"), Change(Knob.Qos, "off"))
        signed = false
        assertThrows(com.khaled.mawja.router.SessionExpired::class.java) { router.settings() }
    }

    @Test fun huaweiOntSettings() {
        val root = "InternetGatewayDevice"
        val lan = "$root.LANDevice.1"
        val wan = "$root.WANDevice.2.WANConnectionDevice.1.WANPPPConnection.1"
        var signed = false
        var missing = setOf<String>()
        val now = linkedMapOf("p1" to "60", "p5" to "100", "to" to "192.168.1.50", "lease" to "3600", "upnp" to "1", "wall" to "0", "dmz" to "1", "qos" to "1", "up" to "900", "down" to "4000", "wifi" to "0", "lan" to "0", "mode" to "0", "free" to "0")
        val policers = LinkedHashMap<String, String>()
        val limits = LinkedHashMap<String, List<String>>()
        val rules = ArrayList<List<String>>()
        val sent = ArrayList<Triple<String, String, List<Pair<String, String>>>>()
        var next = 1
        val web = serve { r ->
            val hidden = """<input type="hidden" id="hwonttoken" value="0123456789abcdef0123">"""
            fun row(name: String, vararg cells: String?) = "new $name(${cells.joinToString(",") { "\"${it.orEmpty()}\"" }});"
            val page = r.path.substringAfterLast('/')
            when {
                r.path == "/asp/GetRandCount.asp" -> Answer("tok")
                r.path == "/login.cgi" -> { signed = r.one("PassWord") == base64("secret12"); Answer("", headers = if (signed) mapOf("Set-Cookie" to "Cookie=sid=77:Language:english:id=1;path=/") else emptyMap()) }
                r.path == "/" || !signed -> Answer("<script>function GetRandCnt(){ url='/asp/GetRandCount.asp' } var ProductName = 'DN8245V-56';</script>")
                page in missing -> Answer("", 404)
                r.path.endsWith(".cgi") -> {
                    val fields = r.form.filter { it.first != "x.X_HW_Token" }
                    val form = fields.toMap()
                    sent += Triple(page.removeSuffix(".cgi"), r.query, fields)
                    fun put(field: String, name: String) { form[field]?.let { now[name] = it } }
                    if ("macfilter.asp" in r.query || "wlanmacfilter.asp" in r.query) {
                        if (page == "add.cgi") rules += listOf("r${next++}", form["x.SSIDName"].orEmpty(), form["x.DeviceName"] ?: form["x.DeviceAlias"].orEmpty(), form.getValue("x.SourceMACAddress"))
                        if (page == "del.cgi") rules.removeAll { it[0] in form }
                        put("x.WlanMacFilterRight", "wifi"); put("x.MacFilterRight", "lan")
                    } else if ("qosconfig" in r.query) {
                        form["y.PeakRate"]?.let { policers["${next++}"] = it }
                        form["x.ClassPolicer"]?.let { limits["$root.QueueManagement.Classification.${next++}"] = listOf(it, form.getValue("x.SourceMACAddress"), form.getValue("x.DestMACAddress")) }
                        if (page == "del.cgi") limits.keys.removeAll(form.keys)
                        form["z.X_HW_Bandwidth"]?.let { now["qos"] = "1" }
                        put("z.X_HW_Bandwidth", "up"); put("z.X_HW_Down_Bandwidth", "down")
                    } else {
                        put("y.TransmitPower", if ("WLANConfiguration.5&" in r.query) "p5" else "p1"); put("z.MaxAddress", "to"); put("z.DHCPLeaseTime", "lease"); put("x.DMZEnable", "dmz")
                        if ("upnp.asp" in r.query) put("x.Enable", "upnp")
                        if ("firewalllevel.asp" in r.query) put("x.Enable", "wall")
                    }
                    Answer("")
                }
                page == "GetLanUserDevInfo.asp" -> Answer(row("USERDevice", "d", "192.168.1.5", "aa:bb:cc:00:11:22", "SSID1", "", "", "Online", "", "", "Ali") + row("USERDevice", "d", "192.168.1.6", "aa:bb:cc:00:11:33", "LAN1", "", "", "Online", "", "", "TV"))
                page == "WlanBasic.asp" -> Answer(hidden + "function stWlan(domain,name,enable,ssid){}" + listOf(1, 2, 5).joinToString("") { row("stWlan", "$lan.WLANConfiguration.$it", "ath", if (it == 2) "0" else "1", "Home") })
                page == "wlanadvance_com_api.asp" -> Answer("function stWlanWifi(domain,X_HW_Standard,Channel,TransmitPower){}" + listOf("1" to "p1", "5" to "p5").joinToString("") { (id, power) -> row("stWlanWifi", "$lan.WLANConfiguration.$id", "11ac", "1", now[power]) })
                page == "WlanAdvance.asp" -> Answer(hidden)
                page == "dhcp2.asp" -> Answer(
                    hidden + "function dhcpmainst(domain,enable,startip,endip,leasetime,MainDNS,DNSServers){} function stipaddr(domain,enable,ipaddr,subnetmask){}" +
                        row("dhcpmainst", "d", "1", "192.168.1.2", now["to"], now["lease"], "", "") + row("stipaddr", "i", "1", "192.168.1.1", "255.255.255.0"),
                )
                page == "upnp.asp" -> Answer("$hidden var enblMainUpnp = '${now["upnp"]}';")
                page == "firewalllevel.asp" -> Answer("$hidden var CfgModeWord ='DTEDATA2WIFI'; var Tr181FltsecEnable = '${now["wall"]}';")
                page == "dmz_dtedata.asp" -> Answer(hidden + row("stDMZInfo", "$wan.X_HW_DMZ", now["dmz"], "192.168.1.5"))
                page == "qosconfig.asp" -> Answer(
                    "$hidden var QosBandLimitFlag = '${now["free"]}';" + row("QosSmartEnableInfo", "q", now["qos"], now["up"], now["down"]) +
                        policers.entries.joinToString("") { row("QosSmartRateItem", "$root.QueueManagement.Policer.${it.key}", "", it.value, "1") } +
                        row("QosSmartItem", "$root.QueueManagement.Classification.900", *Array(15) { "" }, "-1", "", "") +
                        limits.entries.joinToString("") { row("QosSmartItem", it.key, *Array(15) { "" }, *it.value.toTypedArray()) },
                )
                page == "getwanlist.asp" -> Answer(row("WanIP", "a", "AlwaysOn", "Connected", "OTHER", "1500") + row("WanPPP", wan, "OnDemand", "Connected", "TR069_INTERNET", "0"))
                page == "getWanDynamicData.asp" -> Answer("function WanIP(domain,ConnectionTrigger,ConnectionStatus,ServiceList,MaxMTUSize){} function WanPPP(domain,ConnectionTrigger,ConnectionStatus,ServiceList,MaxMRUSize){}")
                page == "deviceinfo.asp" -> Answer(row("stDeviceInfo", "i", "sn", "hw", "V5", "DN8245V-56") + "var dev_uptime = '3600';")
                page == "dslinfo.asp" -> Answer("function DSLInfo(domain,Status,UpstreamCurrRate,DownstreamCurrRate,UpstreamMaxRate,DownstreamMaxRate){}" + row("DSLInfo", "d", "Up", "900", "9000", "1200", "8000"))
                page == "waninfo_tedata.asp" -> Answer(row("WANStats", "w", "", "1000", "", "", "", "9000000000"))
                page == "wan_list_info.asp" -> Answer("function WaninfoStats(domain, BytesSent, BytesReceived, PacketsSent)\n{}")
                page == "wan_list.asp" -> Answer(row("WaninfoStats", "w", "817818", "57330", "1"))
                page == "wlanmacfilter.asp" -> Answer("$hidden var enableFilter = '${now["wifi"]}'; var Mode = '${now["mode"]}';" + rules.filter { it[1].isNotEmpty() }.joinToString("") { row("stMacFilter", *it.toTypedArray()) })
                page == "macfilter.asp" -> Answer("$hidden var enableFilter = '${now["lan"]}'; var Mode = '0';" + rules.filter { it[1].isEmpty() }.joinToString("") { row("stMacFilter", it[0], it[3], it[2]) })
                else -> Answer("", 404)
            }
        }
        val router = open(web, Family.HuaweiOnt)
        val (low, high) = "$lan.WLANConfiguration.1" to "$lan.WLANConfiguration.5"
        val list = router.settings()
        assertEquals(
            mapOf(
                "$low/Power" to "60", "$high/Power" to "100", "Pool" to "49", "Lease" to "3600", "Upnp" to "on", "Firewall" to "off", "Dmz" to "192.168.1.5",
                "Qos" to "on", "Cap" to "4000", "Mtu" to "1492", "Dial" to "demand", "Uptime" to "3600",
            ),
            values(list),
        )
        assertEquals(setOf(Knob.Power, Knob.Pool, Knob.Lease, Knob.Upnp, Knob.Firewall, Knob.Dmz, Knob.Cap), writable(list))
        assertEquals(9_000_001_000, router.total())
        missing = setOf("waninfo_tedata.asp", "firewalllevel.asp", "dmz_dtedata.asp")
        assertEquals(875_148L, router.total())
        assertEquals(setOf("Pool", "Lease", "Upnp", "Qos", "Cap", "Mtu", "Dial", "Uptime", "$low/Power", "$high/Power"), values(router.settings()).keys)
        missing = emptySet()

        refused(router, Change(Knob.Upnp, "off"), Change(Knob.Dial, "always"))
        refused(router, Change(Knob.Upnp, "off"), Change(Knob.Power, "61", low))
        assertTrue(sent.isEmpty())
        router.set(listOf(Change(Knob.Power, "100", low), Change(Knob.Power, "100", high), Change(Knob.Pool, "253"), Change(Knob.Lease, "86400"), Change(Knob.Upnp, "off"), Change(Knob.Firewall, "on"), Change(Knob.Dmz, "off"), Change(Knob.Cap, "8000")))
        assertEquals(
            listOf(
                "y=$low&RequestFile=html/amp/wlanadv/WlanAdvance.asp" to listOf("y.TransmitPower" to "100"),
                "z=$lan.LANHostConfigManagement&RequestFile=html/bbsp/dhcpservercfg/dhcp2.asp" to listOf("z.MaxAddress" to "192.168.1.254", "z.DHCPLeaseTime" to "86400"),
                "x=$root.X_HW_MainUPnP&y=$root.X_HW_SlvUPnP&RequestFile=html/bbsp/upnp/upnp.asp" to listOf("x.Enable" to "0", "y.Enable" to "0"),
                "x=$root.X_HW_Security.Firewall&RequestFile=html/bbsp/firewalllevel/firewalllevel.asp" to listOf("x.Enable" to "1", "x.AdvancedLevel" to "$root.X_HW_Security.Firewall.Level.1"),
                "x=$wan.X_HW_DMZ&RequestFile=html/bbsp/dmz/dmz_dtedata.asp" to listOf("x.DMZEnable" to "0", "x.DMZHostIPAddress" to "192.168.1.5"),
                "z=$root.QueueManagement&RequestFile=html/bbsp/qosconfig/qosconfig.asp" to listOf("z.X_HW_Bandwidth" to "900", "z.X_HW_Down_Bandwidth" to "8000"),
            ),
            sent.map { it.second to it.third },
        )

        // سقف كل جهاز على سرعة خاصة به.
        router.devices()
        assertTrue(Skill.Speed in router.skills)
        router.setSpeed(phone, 1000, 1000)
        router.setSpeed(tv, 1000, null)
        assertEquals(3, limits.values.map { it[0] }.toSet().size)
        assertEquals(listOf(1000, 1000), router.devices().map { it.cap })
        router.setSpeed(phone, null, null)
        assertEquals(listOf(null, 1000), router.devices().map { it.cap })
        now += mapOf("qos" to "0", "up" to "0", "down" to "0")
        sent.clear()
        assertThrows("قاعدة نائمة لجهاز آخر", RouterException::class.java) { router.setSpeed(phone, 1000, null) }
        assertTrue(sent.isEmpty())
        limits.clear()
        router.setSpeed(phone, 2000, null)
        assertEquals("سقف البيت أقصى ما يبلغه الخط", "1200" to "9000", now["up"] to now["down"])

        // المنع: القائمة تتسع لثمانية، وكل الفحص قبل الكتابة.
        val crowd = (10..17).map { Device("AA:BB:CC:00:22:$it", wired = false) }
        crowd.forEach { router.setBlocked(it, true) }
        router.setBlocked(crowd[0], true)
        assertEquals(16, rules.size)
        sent.clear()
        assertThrows(RouterException::class.java) { router.setBlocked(phone, true) }
        assertTrue(sent.isEmpty())
        router.setBlocked(crowd[0], false)
        router.setBlocked(phone, true)
        assertEquals("لا نعرف أسلكي هو: القائمتان", setOf("SSID-1", "SSID-5", ""), rules.filter { it[3] == phone.mac }.map { it[1] }.toSet())
        router.setBlocked(phone, false)
        assertTrue(rules.none { it[3] == phone.mac })
        now["mode"] = "1"
        sent.clear()
        assertThrows("قائمة سماح", RouterException::class.java) { router.setBlocked(phone, true) }
        assertTrue(sent.isEmpty())
        signed = false
        assertThrows(com.khaled.mawja.router.SessionExpired::class.java) { router.settings() }
    }

    @Test fun zteSettings() {
        var signed = false
        var secret = "secret12"
        val tables = linkedMapOf(
            "Localnet_WlanBasicAd_WLANSSIDConf_EncryOption" to arrayListOf("OBJ_WLANAP_ID" to linkedMapOf("_InstID" to "AP1", "WLANViewName" to "RD1", "Enable" to "1", "ESSID" to "Home", "VapIsolationEnable" to "1"), "OBJ_WLANAP_ID" to linkedMapOf("_InstID" to "AP2", "WLANViewName" to "RD1", "Enable" to "0")),
            "Localnet_WlanBasicAd_WlanBasicAdConf" to arrayListOf("OBJ_WLANSETTING_ID" to linkedMapOf("_InstID" to "RD1", "Band" to "2.4GHz", "AutoChannelEnabled" to "1", "Channel" to "6", "BandWidth" to "Auto", "Standard" to "b,g,n", "BeaconInterval" to "400", "TxPower" to "40%", "SGIEnabled" to "0", "RtsCts" to "2347")),
            "Localnet_LanMgrIpv4_DHCPBasicCfg" to arrayListOf("OBJ_Br0AndDhcpsHosCfg_ID" to linkedMapOf("_InstID" to "IGD", "IPAddr" to "192.168.1.1", "SubnetMask" to "255.255.255.0", "MinAddress" to "192.168.1.3", "MaxAddress" to "192.168.1.32", "ServerEnable" to "1", "DnsServerSource" to "1", "DNSServer1" to "0.0.0.0", "DNSServer2" to "0.0.0.0", "LeaseTime" to "86400")),
            "Ipv4Dmz" to arrayListOf("OBJ_DMZ_ID" to linkedMapOf("_InstID" to "IGD", "Enable" to "1", "InternalClient" to "192.168.1.5", "Name" to "x&y")),
            "Internet_Internet" to arrayListOf("ID_WAN_COMFIG" to linkedMapOf("WANCName" to "omci", "ConnStatus" to "Connected", "IPAddress" to "10.1.2.3", "MTU" to "1492", "RxBytes" to "7000000000", "TxBytes" to "5")),
            "ManagReg" to arrayListOf("OBJ_POWERONTIME_ID" to linkedMapOf("PowerOnTime" to "777")),
            "Localnet_WLAN_AccessDev" to arrayListOf("OBJ_ACCESSDEV_ID" to linkedMapOf("MACAddress" to "aa:bb:cc:00:11:22", "IPAddress" to "192.168.1.5", "AliasName" to "SSID1", "RxRate" to "99", "RXBytes" to "10", "TXBytes" to "32")),
            "home_lanDevice" to arrayListOf(),
            "ParentCtrl" to arrayListOf("OBJ_PARENT_ID" to linkedMapOf("_InstID" to "R0", "ChildId" to "AA:BB:CC:00:11:22", "Name" to "sleep", "Enable" to "1", "Week" to "127", "StartHour" to "0", "StartMin" to "30", "EndHour" to "23", "EndMin" to "59", "FilterMode" to "NotAllowed")),
            "accountManag" to arrayListOf("OBJ_USERINFO_ID" to linkedMapOf("_InstID" to "IGD.AU1", "Right" to "1", "Enable" to "1", "Username" to "admin")),
        )
        val sent = ArrayList<Pair<String, Map<String, String>>>()
        var next = 1
        var full = false
        val web = serve { r ->
            val data = r.path.substringAfterLast('/').removeSuffix("_lua.lua")
            fun xml(rows: List<Pair<String, Map<String, String>>>, state: String = "SUCC") = Answer("<ajax_response_xml_root><IF_ERRORSTR>$state</IF_ERRORSTR>" + rows.groupBy({ it.first }, { it.second }).entries.joinToString("") { (name, list) ->
                "<$name>" + list.joinToString("") { row -> "<Instance>" + row.entries.joinToString("") { "<ParaName>${it.key}</ParaName><ParaValue>${it.value.replace("&", "&amp;")}</ParaValue>" } + "</Instance>" } + "</$name>"
            } + "</ajax_response_xml_root>")
            when {
                r.path.endsWith("logintoken_lua.lua") -> Answer("<ajax_response_xml_root>98765</ajax_response_xml_root>")
                r.path == "/" && r.method == "POST" -> { signed = r.one("Password") == sha256(secret + "98765"); Answer("") }
                !signed || (r.path == "/" && !signed) -> Answer("""<html>ZXHN H168N<input id="Frm_Username"><script>_sessionTmpToken = "\x61";</script></html>""")
                r.path == "/" -> Answer("<html>home<script>_sessionTmpToken = '61';</script></html>")
                r.path == "/getpage.lua" -> Answer("""<script>_sessionTmpToken = "\x74\x6b";</script>""")
                data !in tables -> Answer("404", 404)
                r.method != "POST" -> xml(tables.getValue(data).also { if (data == "Internet_Internet") assertEquals("TypeUplink=1&pageType=1", r.query) })
                else -> {
                    val fields = r.form.toMap() - "_sessionTOKEN"
                    sent += data to fields
                    val row = fields - "IF_ACTION"
                    val rows = tables.getValue(data)
                    when {
                        data == "accountManag" -> if (row["Password"] == secret) secret = row.getValue("NewPassword") else return@serve xml(emptyList(), "PasswordError")
                        fields["IF_ACTION"] == "Delete" -> rows.removeAll { it.second["_InstID"] == row["_InstID"] }
                        row["_InstID"] == "-1" -> if (full) return@serve xml(emptyList(), "NumberError") else rows += "OBJ_PARENT_ID" to LinkedHashMap(row + ("_InstID" to "R${next++}"))
                        else -> rows.first { it.second["_InstID"] == row["_InstID"] }.second.putAll(row)
                    }
                    xml(emptyList())
                }
            }
        }
        val router = open(web, Family.Zte)
        val list = router.settings()
        assertEquals(
            mapOf("AP1/Power" to "40", "AP1/Beacon" to "400", "AP1/ShortGi" to "off", "AP1/Rts" to "2347", "AP1/Isolation" to "on", "Pool" to "30", "Lease" to "86400", "Dmz" to "192.168.1.5", "Mtu" to "1492", "Uptime" to "777"),
            values(list),
        )
        assertEquals(setOf(Knob.Power, Knob.Beacon, Knob.Pool, Knob.Lease, Knob.Dmz), writable(list))
        assertTrue(Skill.Total in router.skills)
        assertEquals(7_000_000_005, router.total())
        assertEquals("العدّاد بالبايت، لا السرعة", 42L, router.devices().single().bytes)
        assertTrue(Skill.Traffic in router.skills)

        refused(router, Change(Knob.Dmz, "off"), Change(Knob.ShortGi, "on", "AP1"))
        refused(router, Change(Knob.Dmz, "off"), Change(Knob.Pool, "10"))
        assertTrue(sent.isEmpty())
        val before = tables.mapValues { (_, rows) -> rows.map { it.second.toMap() } }
        router.set(listOf(Change(Knob.Power, "100", "AP1"), Change(Knob.Beacon, "100", "AP1"), Change(Knob.Pool, "250"), Change(Knob.Dmz, "off")))
        assertEquals(listOf("Localnet_WlanBasicAd_WlanBasicAdConf", "Localnet_LanMgrIpv4_DHCPBasicCfg", "Ipv4Dmz"), sent.map { it.first })
        fun changed(name: String) = tables.getValue(name)[0].second.filter { (key, value) -> before.getValue(name)[0][key] != value }
        assertEquals(mapOf("BeaconInterval" to "100", "TxPower" to "100%"), changed("Localnet_WlanBasicAd_WlanBasicAdConf"))
        assertEquals(mapOf("MaxAddress" to "192.168.1.252"), changed("Localnet_LanMgrIpv4_DHCPBasicCfg"))
        assertEquals(mapOf("Enable" to "0"), changed("Ipv4Dmz"))
        assertFalse("ما لا يحمله النموذج لا نرسله", "SGIEnabled" in sent[0].second)
        assertEquals("السطر كله عاد", before.getValue("Ipv4Dmz")[0].keys, (sent[2].second - "IF_ACTION").keys)

        // أجهزة متتالية، وموعد نوم وضعه صاحب البيت يبقى.
        val rules = tables.getValue("ParentCtrl")
        (1..5).map { Device("AA:BB:CC:00:22:0$it") }.also { crowd -> (crowd + phone + phone).forEach { router.setBlocked(it, true) } }
        assertEquals(7, rules.size)
        router.setBlocked(phone, false)
        assertEquals(6 to "sleep", rules.size to rules[0].second["Name"])
        full = true
        assertThrows(RouterException::class.java) { router.setBlocked(phone, true) }
        assertEquals(6, rules.size)

        sent.clear()
        for (bad in listOf("short1", "with space 1", "كلمةطويلة1", "myadmin99", "secret12")) assertThrows(bad, RouterException::class.java) { router.setLogin("admin", "secret12", bad) }
        assertThrows(RouterException::class.java) { router.setLogin("user", "secret12", "New&Pass=9") }
        assertTrue(sent.isEmpty())
        assertThrows("القديمة خطأ", RouterException::class.java) { router.setLogin("admin", "wrong", "New&Pass=9") }
        router.setLogin("admin", "secret12", "New&Pass=9")
        assertEquals(mapOf("IF_ACTION" to "Apply", "_InstID" to "IGD.AU1", "Right" to "1", "Username" to "admin", "Password" to "secret12", "NewPassword" to "New&Pass=9"), sent.last().second)
        router.logout()
        assertTrue(router.login("admin", "secret12") is Login.Wrong)
        assertEquals(Login.Ok, router.login("admin", "New&Pass=9"))
        signed = false
        assertThrows(com.khaled.mawja.router.SessionExpired::class.java) { router.settings() }
    }

    @Test fun realtekSettings() {
        var signed = false
        var power = "2"; var marked = "selected"; var speed = "300" to "2000"; var room = 32
        val sent = ArrayList<List<Pair<String, String>>>()
        val rules = arrayListOf(Triple("1", "aabbcc001133", "Allow"))
        val web = serve { r ->
            val login = """<form action=login.cgi><input name=usernameEncrypt></form>TD-W8961N"""
            fun select(name: String, now: String, vararg options: Pair<String, String>) =
                "<select name=$name>" + options.joinToString("") { (value, label) -> "<option value=$value ${if (value == now) marked else ""}>$label" } + "</select>"
            if (r.method == "POST" && signed) sent += r.form
            when {
                r.path == "/login.cgi" -> { signed = r.one("passwordEncrypt") == md5("secret12"); Answer(if (signed) "index.htm" else login) }
                !signed || r.path == "/" -> Answer(login)
                r.path == "/wlbasic.htm" -> Answer("<input name=ssid value=Home>" + select("band", "10", "10" to "2.4 GHz (B+G+N)") + select("chanwid", "0", "0" to "20MHz") + select("ctlband", "1", "1" to "Upper") + select("domain", "3", "3" to "ETSI(3)") + select("chan", "6", "6" to "6") + select("txpower", power, "0" to "100%", "1" to "80%", "2" to "50%"))
                r.path == "/form2WlanSetup.cgi" -> { power = r.one("txpower")!!; Answer("") }
                r.path == "/ipqostc.htm" -> Answer("<input type=text name=total value=${speed.first}> <input type=text name=downtotal value=${speed.second}><input type=submit name=applyItflimit value=Apply>")
                r.path == "/form2IPQoSTc.cgi" -> { speed = r.one("total")!! to r.one("downtotal")!!; Answer("") }
                r.path == "/fw-macfilter.htm" -> Answer("<table><tr><td>Select</td><td>Direction</td></tr>" + rules.joinToString("") { "<tr><td><input type=checkbox name=argm value=${it.first}></td><td>Outgoing</td><td>${it.second}</td><td></td><td>${it.third}</td></tr>" } + "</table><input type=checkbox name=all value=x>")
                r.path == "/form2filterfwd.cgi" -> { if (rules.size < room) rules += Triple("${rules.size + 1}", r.one("srcmacaddr")!!, "Deny"); Answer("") }
                // الأرقام تتغير بعد كل حذف.
                r.path == "/form2filterdel.cgi" -> { rules.removeAll { "${it.first}," == r.one("selectbox") }; rules.indices.forEach { rules[it] = rules[it].copy(first = "${it + 1}") }; Answer("") }
                else -> Answer("", 404)
            }
        }
        val router = open(web, Family.Realtek)
        assertEquals(mapOf("0/Power" to "50", "Cap" to "2000"), values(router.settings()))
        refused(router, Change(Knob.Cap, "off"), Change(Knob.Power, "90", "0"))
        refused(router, Change(Knob.Upnp, "off"))
        assertTrue(sent.isEmpty())
        router.set(listOf(Change(Knob.Power, "100", "0"), Change(Knob.Cap, "off")))
        assertEquals(mapOf("0/Power" to "100", "Cap" to "off"), values(router.settings()))
        assertEquals(listOf("total" to "300", "downtotal" to "0", "applyItflimit" to "Apply", "submit.htm?ipqostc.htm" to "Send"), sent[1])
        assertEquals("10" to "6", sent[0].toMap().let { it["band"] to it["chan"] })
        marked = ""
        assertEquals("خيار غير معلن لا نقرأه", setOf("Cap"), values(router.settings()).keys)

        val crowd = (10..14).map { Device("AA:BB:CC:00:22:$it") }
        (crowd + crowd).forEach { router.setBlocked(it, true) }
        assertEquals(6, rules.size)
        router.setBlocked(crowd[1], false)
        assertEquals(listOf("aabbcc001133", "aabbcc002210", "aabbcc002212", "aabbcc002213", "aabbcc002214"), rules.map { it.second })
        room = rules.size
        assertThrows("امتلأت القائمة", RouterException::class.java) { router.setBlocked(phone, true) }
        router.setBlocked(tv, false)
        assertEquals("قاعدة سماح ليست لنا", "Allow", rules[0].third)
    }
}
