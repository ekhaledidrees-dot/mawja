package com.khaled.mawja.wifi

import com.khaled.mawja.AccessPoint
import com.khaled.mawja.Outage
import com.khaled.mawja.R
import com.khaled.mawja.router.Cipher
import com.khaled.mawja.router.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** شبكة سليمة على 5، ثم كل اختبار يعطّل شيئًا واحدًا. */
internal val HEALTHY = WifiFacts(
    samples = List(20) { Sample(-55 - it % 3, 5220, 400, 390, "aa") }, maxTx = 433, maxRx = 433, standard = 5, ssid = "بيت خالد", open = false,
    cipher = Cipher.Aes, wps = false, hidden = false, phone5 = true, points = listOf(AccessPoint("بيت خالد", "aa", -55, 5220, true)), width = 80, airBusy = 20,
    retries = 5, saved = listOf("بيت خالد"), router = pings(4), net = pings(60), routerLoaded = 10, netLoaded = 90, mbps = 9.0, idleKbps = 10, dnsMs = 40, dnsAsked = 6,
    dnsLost = 0, publicDnsMs = 60, privateDns = "", mtu = 1492, six = Six.Absent, doubleNat = false, validated = true, portal = false, vpn = false, metered = false,
    lease = 86_400, dhcp = "192.168.1.1", gateway = "192.168.1.1", drops = 0, uptime = 86_400, line = Line(true, downRate = 10_000, downMargin = 12.0), saver = false, btAudio = false, heat = 0,
)
internal fun pings(ms: Int, sent: Int = 40, back: Int = sent, sway: Int = 0) = Pings(sent, List(back) { ms.toDouble() + if (it % 2 == 0) sway else 0 })

class WifiAuditTest {
    private val on24 = HEALTHY.copy(samples = List(20) { Sample(-55, 2437, 60, 60, "aa") }, maxTx = 72, maxRx = 72, width = 20, points = listOf(AccessPoint("بيت خالد", "aa", -55, 2437, true)))

    private fun WifiFacts.at(item: Item) = WifiAudit.of(this).firstOrNull { it.id == item }
    private fun check(item: Item, vararg cases: Pair<WifiFacts, Status?>) =
        cases.forEachIndexed { index, (facts, status) -> assertEquals("$item case $index", status, facts.at(item)?.status) }

    private fun WifiFacts.level(dbm: Int) = copy(samples = samples.map { it.copy(dbm = dbm) })
    private fun WifiFacts.near(vararg points: Pair<Int, Int>) = copy(points = this.points!! + points.mapIndexed { i, (mhz, dbm) -> AccessPoint("جار$i", "n$i", dbm, mhz, true) })

    @Test fun healthyHasNoProblems() {
        val list = WifiAudit.of(HEALTHY)
        assertEquals(emptyList<Item>(), list.filter { it.status != Status.Good }.map { it.id })
        assertEquals(Overall.Great, WifiAudit.overall(list))
        assertTrue(WifiAudit.of(on24).all { it.status == Status.Good })
        // على 5 لا قنوات متجاورة، وعلى 2.4 لا رادار.
        assertEquals(Item.entries - Item.Overlap, Item.entries.filter { item -> list.any { it.id == item } })
        assertNull(on24.at(Item.Dfs))
        assertTrue(Item.entries.size >= 30)
    }

    /** ما لم يُقس لا يُحسب سليمًا، مهما كان البند. */
    @Test fun nothingKnownMeansNothingHealthy() {
        val list = WifiAudit.of(WifiFacts(located = false, controlled = false))
        assertEquals(emptyList<Item>(), list.filter { it.status != Status.Unknown }.map { it.id })
        assertEquals(Overall.Partial, WifiAudit.overall(list))
        assertTrue(list.all { it.value == null && it.fix == null })
        val need = list.groupBy { it.need }.mapValues { (_, all) -> all.map { it.id }.toSet() }
        assertEquals(setOf(Item.Crowd, Item.AirBusy, Item.Width, Item.Open, Item.Cipher, Item.Wps), need[Need.Location])
        assertEquals(setOf(Item.Retries, Item.Saved), need[Need.Control])
        assertEquals(setOf(Item.Line, Item.Uptime), need[Need.Router])
        assertEquals(setOf(Item.Drops), need[Need.Log])
    }

    @Test fun withoutLocationTheAirIsUnknownNotClear() {
        val blind = on24.copy(points = null, ssid = null, width = null, airBusy = null, cipher = null, wps = null, open = null, located = false, samples = on24.samples.map { it.copy(bssid = null) })
        for (item in listOf(Item.Crowd, Item.Overlap, Item.Band, Item.Sticky, Item.AirBusy, Item.Width, Item.Open, Item.Cipher, Item.Wps, Item.Saved)) {
            assertEquals("$item", Status.Unknown to Need.Location, blind.at(item)!!.let { it.status to it.need })
        }
        assertEquals(Need.Nothing, blind.copy(located = true).at(Item.Crowd)!!.need)
        assertEquals(Overall.Great, WifiAudit.overall(WifiAudit.of(blind)))
    }

    @Test fun signalAndLink() {
        check(Item.Signal, HEALTHY.level(-67) to Status.Good, HEALTHY.level(-68) to Status.Weak, HEALTHY.level(-70) to Status.Bad, on24.level(-72) to Status.Weak, on24.level(-73) to Status.Bad)
        fun swing(by: Int) = HEALTHY.copy(samples = HEALTHY.samples.mapIndexed { i, one -> one.copy(dbm = if (i == 0) -50 - by else -50) })
        check(Item.Swing, swing(10) to Status.Good, swing(11) to Status.Weak, swing(19) to Status.Bad, HEALTHY.copy(samples = HEALTHY.samples.take(7)) to Status.Unknown)
        fun speed(mbps: Int) = HEALTHY.copy(samples = HEALTHY.samples.map { it.copy(tx = mbps, rx = mbps) }, maxTx = 100, maxRx = 100)
        for (item in listOf(Item.Tx, Item.Rx)) check(item, speed(50) to Status.Good, speed(49) to Status.Weak, speed(19) to Status.Bad, speed(50).copy(maxTx = -1, maxRx = null) to Status.Unknown)
        check(Item.Standard, HEALTHY.copy(standard = 1) to Status.Bad, HEALTHY.copy(standard = 4) to Status.Good, HEALTHY.copy(standard = 8) to Status.Good, HEALTHY.copy(standard = 0) to Status.Unknown)
        val moved = HEALTHY.samples.mapIndexed { i, one -> if (i < 5) one.copy(bssid = "bb") else one }
        check(Item.Hops, HEALTHY.copy(samples = moved) to Status.Weak, HEALTHY.copy(samples = moved, gaps = 1) to Status.Bad, HEALTHY.copy(samples = emptyList()) to Status.Unknown)
        check(Item.Retries, HEALTHY.copy(retries = 15) to Status.Good, HEALTHY.copy(retries = 16) to Status.Weak, HEALTHY.copy(retries = 31) to Status.Bad, HEALTHY.copy(retries = null) to Status.Unknown)
    }

    @Test fun bandAndNearerPoint() {
        val five = on24.copy(points = on24.points!! + AccessPoint("بيت خالد 5G", "bb", -60, 5180, true))
        check(Item.Band, five to Status.Weak, five.copy(phone5 = false) to Status.Good, on24 to Status.Good)
        assertEquals(Fix.Pick, five.at(Item.Band)!!.fix)
        assertEquals(Fix.Rejoin, on24.copy(points = on24.points + AccessPoint("بيت خالد", "bb", -60, 5180, true)).at(Item.Band)!!.fix)
        fun other(dbm: Int) = on24.level(-75).copy(points = on24.points + AccessPoint("بيت خالد", "bb", dbm, 2462, true))
        check(Item.Sticky, other(-65) to Status.Weak, other(-66) to Status.Good, other(-60).level(-60) to Status.Good)
    }

    @Test fun air() {
        fun same(count: Int, dbm: Int = -70) = on24.near(*Array(count) { 2437 to dbm })
        check(Item.Crowd, same(2) to Status.Good, same(3) to Status.Weak, same(6) to Status.Bad, same(6, -82) to Status.Good)
        fun beside(count: Int) = on24.near(*Array(count) { 2427 to -70 })
        check(Item.Overlap, beside(1) to Status.Good, beside(2) to Status.Weak, beside(5) to Status.Bad, on24.copy(points = null) to Status.Unknown)
        val third = on24.copy(samples = on24.samples.map { it.copy(frequency = 2422) })
        assertEquals(Say(R.string.wc_a_channel, 1), third.at(Item.Overlap)!!.advice)
        assertEquals("بعيدًا عن الجار على 1", Say(R.string.wc_a_channel, 6), third.near(2412 to -60).at(Item.Overlap)!!.advice)
        check(Item.AirBusy, HEALTHY.copy(airBusy = 50) to Status.Good, HEALTHY.copy(airBusy = 51) to Status.Weak, HEALTHY.copy(airBusy = 76) to Status.Bad, HEALTHY.copy(airBusy = null) to Status.Unknown)
        check(
            Item.Width, on24.copy(width = 40) to Status.Good, same(2).copy(width = 40) to Status.Weak, same(2) to Status.Good,
            HEALTHY.copy(width = 20) to Status.Weak, HEALTHY.copy(width = 40) to Status.Good, HEALTHY.copy(width = null) to Status.Unknown,
        )
        fun channel(mhz: Int) = HEALTHY.copy(samples = HEALTHY.samples.map { it.copy(frequency = mhz) })
        check(Item.Dfs, channel(5240) to Status.Good, channel(5260) to Status.Weak, channel(5720) to Status.Weak, channel(5745) to Status.Good, channel(6115) to null)
        val rival = on24.near(2412 to -79).copy(saved = listOf("بيت خالد", "جار0"))
        check(Item.Saved, rival to Status.Weak, on24.near(2412 to -80).copy(saved = listOf("جار0")) to Status.Good, HEALTHY.copy(saved = null) to Status.Unknown)
    }

    @Test fun road() {
        check(Item.RouterMs, HEALTHY.copy(router = pings(20)) to Status.Good, HEALTHY.copy(router = pings(21)) to Status.Weak, HEALTHY.copy(router = pings(81)) to Status.Bad)
        check(Item.RouterJitter, HEALTHY.copy(router = pings(4, sway = 20)) to Status.Good, HEALTHY.copy(router = pings(4, sway = 21)) to Status.Weak, HEALTHY.copy(router = pings(4, sway = 51)) to Status.Bad)
        // حزمة واحدة من أربعين مصادفة لا حكم. وراوتر لا يجيب أبدًا غير معروف لا معطّل.
        check(
            Item.RouterLoss, HEALTHY.copy(router = pings(4, back = 39)) to Status.Good, HEALTHY.copy(router = pings(4, back = 38)) to Status.Weak,
            HEALTHY.copy(router = pings(4, back = 35)) to Status.Bad, HEALTHY.copy(router = pings(4, back = 0)) to Status.Unknown,
        )
        check(Item.NetMs, HEALTHY.copy(net = pings(120)) to Status.Good, HEALTHY.copy(net = pings(121)) to Status.Weak, HEALTHY.copy(net = pings(251)) to Status.Bad)
        assertEquals(Fix.Vpn, HEALTHY.copy(net = pings(300), vpn = true).at(Item.NetMs)!!.fix)
        check(Item.NetJitter, HEALTHY.copy(net = pings(60, sway = 21)) to Status.Weak, HEALTHY.copy(net = null) to Status.Unknown)
        check(Item.NetLoss, HEALTHY.copy(net = pings(60, back = 38)) to Status.Weak, HEALTHY.copy(net = pings(60, back = 30)) to Status.Bad)
        // الشركة تمنع ping: يكفي زمن الاتصال العادي.
        val tcp = HEALTHY.copy(net = pings(60, back = 0), tcpMs = 90, tcpLoss = 0)
        check(Item.NetMs, tcp to Status.Good, tcp.copy(tcpMs = null, tcpLoss = 100) to Status.Unknown)
        check(Item.NetLoss, tcp to Status.Good, tcp.copy(tcpMs = null, tcpLoss = 100) to Status.Unknown)
        check(Item.NetLoaded, HEALTHY.copy(netLoaded = 120) to Status.Good, HEALTHY.copy(netLoaded = 121) to Status.Weak, HEALTHY.copy(netLoaded = 260) to Status.Bad, HEALTHY.copy(netLoaded = null) to Status.Unknown)
        check(Item.RouterLoaded, HEALTHY.copy(routerLoaded = 65) to Status.Weak, HEALTHY.copy(routerLoaded = 204) to Status.Bad, HEALTHY.copy(router = null) to Status.Unknown)
        check(Item.Speed, HEALTHY.copy(mbps = 0.9) to Status.Bad, HEALTHY.copy(mbps = 6.4) to Status.Weak, HEALTHY.copy(mbps = 6.6) to Status.Good, HEALTHY.copy(mbps = 2.9, line = null) to Status.Weak, HEALTHY.copy(mbps = null) to Status.Unknown)
        check(Item.Background, HEALTHY.copy(idleKbps = 500) to Status.Good, HEALTHY.copy(idleKbps = 501) to Status.Weak)
    }

    @Test fun names() {
        check(
            Item.DnsMs, HEALTHY.copy(dnsMs = 100) to Status.Good, HEALTHY.copy(dnsMs = 101) to Status.Weak, HEALTHY.copy(dnsMs = 301) to Status.Bad,
            HEALTHY.copy(dnsMs = 90, publicDnsMs = 40) to Status.Weak, HEALTHY.copy(dnsMs = 60, publicDnsMs = 25) to Status.Good, HEALTHY.copy(dnsMs = null) to Status.Unknown,
        )
        // لا نقترح أبدًا ترك خادم الحجب.
        assertNull(HEALTHY.copy(dnsMs = 400, shielded = true).at(Item.DnsMs)!!.fix)
        check(Item.DnsLost, HEALTHY.copy(dnsLost = 1) to Status.Weak, HEALTHY.copy(dnsLost = 2) to Status.Bad)
        val dead = HEALTHY.copy(dnsMs = null, dnsLost = 6, privateDns = "dns.example")
        check(Item.PrivateDns, dead to Status.Bad, dead.copy(publicDnsMs = null, net = null) to Status.Unknown, HEALTHY.copy(privateDns = null) to Status.Unknown)
        assertEquals(listOf(Fix.Dns, Fix.Dns), listOf(dead.at(Item.PrivateDns)!!.fix, dead.at(Item.DnsLost)!!.fix))
        assertEquals(Status.Unknown, dead.copy(publicDnsMs = null, net = null).at(Item.DnsLost)!!.status)
    }

    @Test fun network() {
        check(
            Item.Internet, HEALTHY.copy(portal = true) to Status.Bad, HEALTHY.copy(validated = false) to Status.Bad, HEALTHY.copy(validated = null) to Status.Unknown,
            // أندرويد يقول «متصل» ولا شيء أجاب.
            HEALTHY.copy(net = pings(1, back = 0), dnsMs = null, mbps = null) to Status.Bad, HEALTHY.copy(net = null, dnsMs = null, mbps = null) to Status.Unknown,
        )
        assertEquals(Fix.Portal, HEALTHY.copy(portal = true).at(Item.Internet)!!.fix)
        check(Item.Mtu, HEALTHY.copy(mtu = 1400) to Status.Good, HEALTHY.copy(mtu = 1399) to Status.Weak, HEALTHY.copy(mtu = null) to Status.Unknown)
        check(Item.Six, HEALTHY.copy(six = Six.Broken) to Status.Weak, HEALTHY.copy(six = Six.Works) to Status.Good, HEALTHY.copy(six = null) to Status.Unknown)
        check(Item.Vpn, HEALTHY.copy(vpn = true) to Status.Weak, HEALTHY.copy(vpn = null) to Status.Unknown)
        check(Item.DoubleNat, HEALTHY.copy(doubleNat = true) to Status.Weak, HEALTHY.copy(doubleNat = null) to Status.Unknown)
        check(Item.Dhcp, HEALTHY.copy(dhcp = "192.168.1.9") to Status.Weak, HEALTHY.copy(gateway = null) to Status.Unknown)
        check(Item.Lease, HEALTHY.copy(lease = 3_599) to Status.Weak, HEALTHY.copy(lease = 3_600) to Status.Good, HEALTHY.copy(lease = -1) to Status.Good, HEALTHY.copy(lease = null) to Status.Unknown)
        check(Item.Metered, HEALTHY.copy(metered = true) to Status.Weak, HEALTHY.copy(metered = null) to Status.Unknown)
        check(Item.Drops, HEALTHY.copy(drops = 1) to Status.Weak, HEALTHY.copy(drops = 3) to Status.Bad, HEALTHY.copy(drops = null) to Status.Unknown)
    }

    @Test fun safety() {
        check(Item.Open, HEALTHY.copy(open = true) to Status.Bad, HEALTHY.copy(open = null) to Status.Unknown)
        check(
            Item.Cipher, HEALTHY.copy(cipher = Cipher.Mixed) to Status.Weak, HEALTHY.copy(cipher = Cipher.Tkip) to Status.Bad, HEALTHY.copy(cipher = Cipher.Wep) to Status.Bad,
            HEALTHY.copy(cipher = null) to Status.Unknown, HEALTHY.copy(cipher = null, open = true) to null,
        )
        check(Item.Wps, HEALTHY.copy(wps = true) to Status.Weak, HEALTHY.copy(wps = null) to Status.Unknown)
        check(Item.Hidden, HEALTHY.copy(hidden = true) to Status.Weak, HEALTHY.copy(hidden = null) to Status.Unknown)
    }

    @Test fun phoneAndRouter() {
        fun line(margin: Double?) = HEALTHY.copy(line = Line(true, downMargin = margin))
        check(Item.Line, line(5.9) to Status.Bad, line(6.0) to Status.Weak, line(10.0) to Status.Good, line(null) to Status.Unknown, HEALTHY.copy(line = Line(false)) to Status.Bad)
        check(Item.Uptime, HEALTHY.copy(uptime = 30 * 86_400L) to Status.Weak, HEALTHY.copy(uptime = 29 * 86_400L) to Status.Good, HEALTHY.copy(uptime = null) to Status.Unknown)
        check(Item.Saver, HEALTHY.copy(saver = true) to Status.Weak, HEALTHY.copy(saver = null) to Status.Unknown)
        check(Item.BtAudio, on24.copy(btAudio = true) to Status.Weak, HEALTHY.copy(btAudio = true) to Status.Good, HEALTHY.copy(btAudio = null) to Status.Unknown)
        check(Item.Heat, HEALTHY.copy(heat = 1) to Status.Good, HEALTHY.copy(heat = 2) to Status.Weak, HEALTHY.copy(heat = 3) to Status.Bad, HEALTHY.copy(heat = null) to Status.Unknown)
    }

    @Test fun worstFirstThenByImpact() {
        val list = WifiAudit.of(on24.level(-90).copy(wps = true, vpn = true, open = true, mtu = null, router = pings(300)))
        assertEquals(listOf(Item.Signal, Item.Open, Item.RouterMs, Item.Vpn, Item.Wps, Item.Mtu), list.take(6).map { it.id })
        assertEquals(list.map { it.status }.sorted(), list.map { it.status })
        assertEquals(Overall.Poor, WifiAudit.overall(list))
        assertEquals(Overall.Fine, WifiAudit.overall(WifiAudit.of(HEALTHY.copy(wps = true))))
        assertEquals("كل أثر مختلف، فالترتيب ثابت", Item.entries.size, Item.entries.map { it.impact }.distinct().size)
    }

    @Test fun onlyRealChangesAreShown() {
        val before = WifiAudit.of(HEALTHY.copy(wps = true, vpn = true, mtu = null))
        val after = WifiAudit.of(HEALTHY.copy(wps = true, dnsLost = 3))
        assertEquals(listOf(Item.DnsLost to Status.Bad, Item.Vpn to Status.Good), WifiAudit.changed(before, after).map { it.id to it.now.status })
        assertEquals(emptyList<Changed>(), WifiAudit.changed(after, after))
    }

    @Test fun everyProblemHasAdviceOrAButton() {
        val worst = on24.level(-90).near(*Array(6) { 2437 to -60 }).copy(
            wps = true, vpn = true, open = true, hidden = true, metered = true, lease = 60, dhcp = "1.1.1.1", doubleNat = true, six = Six.Broken, mtu = 1300, saver = true, btAudio = true, heat = 4,
            router = pings(300, back = 20, sway = 90), net = pings(500, back = 20, sway = 90), routerLoaded = 900, netLoaded = 900, mbps = 0.2, idleKbps = 900, dnsMs = 900, dnsLost = 3,
            drops = 9, uptime = 99 * 86_400L, line = Line(false), retries = 60, airBusy = 90, width = 40, standard = 1, saved = listOf("جار1"), samples = on24.samples.mapIndexed { i, one -> Sample(-90 + i, 2437, 1, 1, "$i") },
        )
        val problems = WifiAudit.of(worst).filter { it.status <= Status.Weak }
        assertTrue("${problems.size}", problems.size >= 36)
        assertTrue(problems.all { it.value != null && (it.advice != null || it.fix != null) })
    }

    // ---- قراءة النصوص

    @Test fun pingText() {
        val text = """
            PING 1.1.1.1 (1.1.1.1) 56(84) bytes of data.
            64 bytes from 1.1.1.1: icmp_seq=1 ttl=57 time=60.0 ms
            64 bytes from 1.1.1.1: icmp_seq=2 ttl=57 time=80.0 ms
            64 bytes from 1.1.1.1: icmp_seq=2 ttl=57 time=81.0 ms (DUP!)
            64 bytes from 1.1.1.1: icmp_seq=4 ttl=57 time=60.0 ms
            --- 1.1.1.1 ping statistics ---
            4 packets transmitted, 3 received, +1 duplicates, 25% packet loss, time 602ms
        """.trimIndent()
        val pings = Pings.parse(text)!!
        assertEquals(listOf(60, 25, 4), listOf(pings.median, pings.loss, pings.sent))
        assertNull("ثلاثة أجوبة لا تكفي للتذبذب", pings.jitter)
        assertEquals(Pings(2, listOf(60.0, 80.0)), Pings.parse(text, until = 2))
        assertNull(Pings.parse("connect: Network is unreachable"))
        assertNull(Pings.parse(null))
        assertNull(Pings(4, emptyList()).median)
    }

    @Test fun radioText() {
        val from = Radio.parse("successfulTxPackets: 1000\nretriedTxPackets: 100\nlostTxPackets: 2\n0            بيت خالد                         wpa2-psk\n12           Cafe One                         open^/owe^")!!
        assertEquals(listOf("بيت خالد", "Cafe One"), from.saved)
        assertEquals(20, Radio.retries(from, Radio(1400, 200, 2, emptyList())))
        assertNull("عيّنة صغيرة", Radio.retries(from, Radio(1050, 110, 2, emptyList())))
        assertNull("بدأ العدّ من جديد", Radio.retries(from, Radio(900, 20, 0, emptyList())))
        assertNull(Radio.parse(""))
        assertNull(Radio.parse(null))
    }

    @Test fun dnsBytes() {
        val query = Dns.query("a.bc", 0x1234)
        assertEquals("12340100000100000000000001610262630000010001", query.joinToString("") { "%02x".format(it) })
        val reply = query.clone().also { it[2] = 0x81.toByte() }
        assertTrue(Dns.answers(reply, reply.size, 0x1234))
        assertFalse(Dns.answers(reply, reply.size, 0x1235) || Dns.answers(query, query.size, 0x1234) || Dns.answers(reply, 5, 0x1234))
        val load = ByteBuffer.wrap(byteArrayOf(7, 0, 128.toByte(), 0, 0)).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(50, Dns.airBusy(load))
        assertNull(Dns.airBusy(ByteBuffer.wrap(byteArrayOf(1))))
    }

    @Test fun dropsOfTheLastDay() {
        val day = 86_400_000L
        assertEquals(1, WifiCheckModel.drops(listOf(Outage(day, day + 1, true), Outage(day, day + 1, false), Outage(0, 1, true)), day + 5))
    }

    // ---- النصوص

    private fun strings(folder: String) = Regex("""<string name="(wc_\w+)">(.*?)</string>""").findAll(File("src/main/res/$folder/strings.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun arabicLinesStartInArabic() {
        val arabic = strings("values")
        assertTrue(arabic.size > 120)
        for ((name, text) in arabic) {
            assertTrue("$name: $text", text.first() in 'ء'..'ي' || text.startsWith("%1\$s"))
            assertFalse(name, "Wi-Fi" in text)
            assertTrue("$name طويل", text.length <= 60)
        }
        val english = strings("values-en")
        assertEquals(arabic.keys, english.keys)
        fun holes(text: String) = Regex("""%\d\\?\$""").findAll(text).map { it.value }.toSet()
        for (name in arabic.keys) assertEquals(name, holes(arabic[name]!!), holes(english[name]!!))
    }
}
