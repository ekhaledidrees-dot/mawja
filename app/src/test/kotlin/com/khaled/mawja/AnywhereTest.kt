package com.khaled.mawja

import com.khaled.mawja.router.Anywhere
import com.khaled.mawja.router.Extra
import com.khaled.mawja.router.Knob
import com.khaled.mawja.router.Spot
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class AnywhereTest {
    private fun read(html: String, path: String = "/page.htm") = Anywhere.read(mapOf(path to html))
    private fun values(html: String, path: String = "/page.htm") = read(html, path).associate { it.what to it.value }

    @Test
    fun `label in a cell, with its unit and limits`() {
        val spots = read(
            """<table><tr><td>Beacon Interval :</td><td><input name="bi" type="text" value="100"> (40-1000)</td></tr>
            <tr><td>RTS/CTS Threshold</td><td>:</td><td><INPUT NAME=RTSThreshold VALUE="2347"></td></tr>
            <tr><td>DHCP Lease Time :&nbsp;</td><td><input name=lt value="1440">&nbsp;(minutes)</td></tr>
            <tr><td>Transmit Power</td><td><select name=tp><option value=0>100%<option value=1 selected>50%<option value=2>25%</select></td></tr></table>""",
        ).associateBy { it.what }
        assertEquals("100", spots[Knob.Beacon]!!.value)
        assertEquals(40 to 1000, spots[Knob.Beacon]!!.low to spots[Knob.Beacon]!!.high)
        assertEquals("2347", spots[Knob.Rts]!!.value)
        assertEquals("86400", spots[Knob.Lease]!!.value)
        assertEquals("720", spots[Knob.Lease]!!.raw["43200"])
        assertEquals("50", spots[Knob.Power]!!.value)
        assertEquals("0", spots[Knob.Power]!!.raw["100"])
    }

    @Test
    fun `value written by javascript after loading`() {
        val page = """<script>var adv = new Array(1, 200, "2346", 0); var g_b = adv[1]; var ch = "6";</script>
            <form><tr><td>Beacon Interval:</td><td><input name=beaconPeriod value=100></td></tr>
            <tr><td>Channel:</td><td><select name=channel><option value=0>Auto<option value=1>1<option value=6>6<option value=11>11<option value=13>13<option value=3>3</select></td></tr>
            <tr><td>RTS Threshold:</td><td><input name=rts value=2347></td></tr></form>
            <script>var f = document.forms[0]; if (g_b >= 40) { f.beaconPeriod.value = g_b; } else { f.beaconPeriod.value = 100; } f.channel.value = ch; f.rts.value = parent.read(7);</script>"""
        // ما لا يمكن حسابه يغيب، ولو كانت له قيمة مكتوبة.
        assertEquals(mapOf(Knob.Beacon to "200", Extra.Channel to "6"), values(page))
        // دالة لا تعمل إلا بضغطة لا تمس القيمة الأولى.
        assertEquals("1480", values("""<script>function def() { document.f.mtu.value = 1400; }</script><tr><td>MTU</td><td><input name=mtu value=1480><input type=button onclick="def()"></td></tr>""")[Knob.Mtu])
        assertTrue(values("""<script>function load() { document.f.mtu.value = parent.mtu; }</script><body onload="load()"><tr><td>MTU</td><td><input name=mtu value=1480></td></tr>""").isEmpty())
    }

    @Test
    fun `checkbox and radio, straight and reversed`() {
        val page = """<table><tr><td>&nbsp;</td><td><input type=checkbox name=wmm value=2 checked>&nbsp;<span>Enable WMM</span></td></tr>
            <tr><td><input type="checkbox" name="disable_spi" checked>Disable SPI Firewall</td></tr>
            <tr><td><input type="checkbox" name="p" checked> Ignore Ping Packet From WAN Port</td></tr>
            <tr><td>Broadcast SSID :</td><td><input type=radio name=HIDE value=0 checked>Yes <input type=radio name=HIDE value=1>No</td></tr>
            <tr><td>UPnP</td><td>On <input type=radio name=u value=5> Off <input type=radio name=u value=9 checked></td></tr>
            <tr><td>Wireless Mode</td><td><select name=m><option value=1>802.11b/g<option value=2 selected>802.11b/g/n<option value=3>802.11n only</select></td></tr></table>"""
        val spots = read(page).associateBy { it.what }
        assertEquals(mapOf(Knob.Wmm to "on", Knob.Firewall to "off", Knob.Ping to "off", Extra.Hidden to "off", Knob.Upnp to "off", Extra.Mode to "mixed"), spots.mapValues { it.value.value })
        assertEquals("off", spots[Knob.Firewall]!!.raw["on"])
        assertEquals("5", spots[Knob.Upnp]!!.raw["on"])
        assertEquals("1", spots[Extra.Hidden]!!.raw["on"])
    }

    @Test
    fun `width, cipher, modulation and the pool`() {
        val page = """<table><tr><td>Channel Bandwidth</td><td><select name=bw><option value=0>20 MHz<option value=1 selected>20/40 MHz</select></td></tr>
            <tr><td>Encryption :</td><td><select name=enc><option>TKIP<option selected>AES<option>TKIP/AES</select></td></tr>
            <tr><td>ADSL Mode</td><td><select name=mod><option selected>Auto Sync-Up<option>ADSL2+<option>ADSL2<option>G.DMT<option>T1.413</select></td></tr></table>
            <form><tr><td>IP Pool Starting Address</td><td><input name=dhcp_start value=192.168.1.100></td></tr><tr><td>IP Pool Ending Address</td><td><input name=dhcp_end value=192.168.1.199></td></tr></form>"""
        val spots = read(page).associateBy { it.what }
        assertEquals(mapOf(Extra.Width to "Auto", Extra.Cipher to "Aes", Extra.Modulation to "Auto", Knob.Pool to "100"), spots.mapValues { it.value.value })
        assertEquals("G.DMT", spots[Extra.Modulation]!!.raw["GDmt"])
        assertEquals("192.168.1.149", spots[Knob.Pool]!!.raw["50"])
    }

    @Test
    fun `look-alikes stay out`() {
        assertTrue(values("""<table><tr><td>Start Port</td><td><input name=starts value=100></td></tr><tr><td>RTSP Passthrough</td><td><input type=checkbox name=rtsp checked></td></tr>
            <tr><td>LAN MTU</td><td><input name=lan_mtu value=1500></td></tr><tr><td>Tunnel MTU</td><td><input name=ipv6_tun_mtu value=1480></td></tr>
            <tr><td>Beacon Interval</td><td><input name=beacon value=5></td></tr><tr><td>ATM QoS</td><td><select name=q><option selected value=1>Enable<option value=0>Disable</select></td></tr>
            <tr><td>UPnP</td><td><input type=checkbox name=log_upnp checked></td></tr>
            <tr><td>Extension Channel</td><td><select name=ext><option selected>1<option>2<option>3<option>4<option>5<option>6</select></td></tr></table>""").isEmpty())
        assertTrue(values("""<tr><td>AP Isolation</td><td><input type=checkbox name=iso checked></td></tr>""", "/Guest_network.htm").isEmpty())
        // صفحتان لنوعي اتصال: لا نعرف أيهما يعمل.
        assertTrue(Anywhere.read(mapOf("/pppoe.htm" to "<tr><td>MTU<td><input name=mtu value=1492></tr>", "/dhcp.htm" to "<tr><td>MTU<td><input name=mtu value=1500></tr>")).isEmpty())
    }

    @Test
    fun `pointing never lets page text out of its quotes`() {
        val spot = Spot(Knob.Mtu, "1500", "/a.htm?x='", "m');alert(1)//</script>", Spot.Kind.Input, low = 576, high = 1500)
        val script = Anywhere.point(spot, "1492")
        assertFalse("alert(1)" in script)
        assertFalse("</" in script)
        assertEquals("'missing'", Anywhere.point(spot, "1492;x()"))
        assertEquals("'missing'", Anywhere.point(spot, "9000"))
        assertEquals("http://192.168.1.1/a.htm", Anywhere.open(spot.copy(path = "//a.htm"), "http://192.168.1.1/"))
    }

    /** الصفحات الأصلية المحفوظة إن كانت على هذا الجهاز: لا قيمة مستحيلة، وبسرعة معقولة. */
    @Test
    fun `real saved routers`() {
        val root = File("/home/claude/routers-src/DaH4uk_emulators/public/routers")
        assumeTrue(root.exists())
        fun brand(name: String) = Anywhere.read(File(root, name).walk().filter { it.isFile && it.name.substringAfterLast('.') in setOf("htm", "html", "asp") }.associate { "/" + it.relativeTo(root).path to it.readText() }).associate { it.what to it.value }
        val upvel = brand("upvel/UR-314AWN")
        assertEquals("100", upvel[Knob.Beacon])
        assertEquals("259200", upvel[Knob.Lease])
        assertEquals("3", upvel[Extra.Channel])
        assertEquals("Auto", upvel[Extra.Modulation])
        val asus = brand("asus/rt-n16")
        assertEquals("1492", asus[Knob.Mtu])
        assertEquals("off", asus[Knob.Ping])
        val zyxel = brand("zyxel/nbg334w360ams2")
        assertEquals("100", zyxel[Knob.Power])
        assertEquals("on", zyxel[Extra.Wps])
    }
}
