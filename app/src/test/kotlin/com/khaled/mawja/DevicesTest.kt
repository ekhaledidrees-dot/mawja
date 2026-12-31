package com.khaled.mawja

import com.khaled.mawja.devices.DeviceType
import com.khaled.mawja.devices.DeviceType.*
import com.khaled.mawja.devices.Guess
import com.khaled.mawja.devices.Hints
import com.khaled.mawja.devices.Identify
import com.khaled.mawja.devices.Vendors
import com.khaled.mawja.devices.Wire
import com.khaled.mawja.devices.clean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class DevicesTest {
    private val asset = File("src/main/assets/vendors.txt")
    private val real = "3C:5A:37:11:22:33"
    private val random = "DA:A1:19:11:22:33"

    private fun guess(name: String? = null, vendor: String? = null, hints: Hints = Hints(), mac: String? = real): Guess =
        Identify.guess(mac, name, hints) { vendor }

    private fun check(type: DeviceType, maker: String?, sure: Boolean, guess: Guess) {
        assertEquals("$guess", type, guess.type)
        assertEquals("$guess", maker, guess.maker)
        assertEquals("$guess", sure, guess.sure)
    }

    // ---- الأسماء ----

    @Test fun devicesThatNameThemselves() {
        for ((name, type, maker) in listOf(
            Triple("Galaxy-A52", Phone, "Samsung"),
            Triple("SM-A525F", Phone, "Samsung"),
            Triple("Galaxy-Tab-S7", Tablet, "Samsung"),
            Triple("SM-T870", Tablet, "Samsung"),
            Triple("Galaxy-Watch4", Watch, "Samsung"),
            Triple("Galaxy-Book2", Computer, "Samsung"),
            Triple("Redmi-Note-10", Phone, "Xiaomi"),
            Triple("POCO-X3-NFC", Phone, "Xiaomi"),
            Triple("iPhone", Phone, "Apple"),
            Triple("Khaleds-iPhone.local", Phone, "Apple"),
            Triple("iPad", Tablet, "Apple"),
            Triple("Khaleds-MacBook-Pro", Computer, "Apple"),
            Triple("DESKTOP-7AB12CD", Computer, null),
            Triple("LAPTOP-9QK2M1XZ", Computer, null),
            Triple("HUAWEI_P30", Phone, "Huawei"),
            Triple("HUAWEI_Mate_20_Pro", Phone, "Huawei"),
            Triple("TECNO-Spark-8C", Phone, "Tecno"),
            Triple("realme-C11", Phone, "Realme"),
            Triple("HP3822E2A1B2C3", Printer, "HP"),
            Triple("NPI1A2B3C", Printer, "HP"),
            Triple("BRN30055C123456", Printer, "Brother"),
            Triple("ESP_1A2B3C", Smart, null),
            Triple("Chromecast", Streamer, "Google"),
            Triple("BRAVIA-4K-GB", Tv, "Sony"),
            Triple("[TV] Samsung 7 Series (50)", Tv, "Samsung"),
            Triple("[LG] webOS TV UK6300", Tv, "LG"),
            Triple("PS5-123", Console, "Sony"),
            Triple("Apple-TV", Streamer, "Apple"),
            Triple("TL-WR840N", Router, null),
        )) check(type, maker, true, guess(name, mac = null))
    }

    @Test fun modelsReadLikeAPersonWritesThem() {
        assertEquals("Galaxy A52", guess("Galaxy-A52").model)
        assertEquals("SM-A525F", guess("SM-A525F").model)
        assertEquals("Redmi Note 10", guess("Redmi-Note-10").model)
        assertEquals("HUAWEI P30", guess("HUAWEI_P30").model)
        assertNull("الأرقام العشوائية ليست طرازًا", guess("DESKTOP-7AB12CD").model)
        assertEquals("iPhone", guess(hints = Hints(model = "iPhone13,2")).model)
        assertEquals("Apple TV", guess(hints = Hints(model = "AppleTV11,1")).model)
    }

    @Test fun ordinaryNamesProveNothing() {
        for (name in listOf("khaled", "خالد", "unknown", "localhost", "Living Room", "michael", "nothing", "", "after", "promise"))
            check(Unknown, null, false, guess(name, mac = null))
    }

    @Test fun androidNameIsAPhoneButNotForSure() {
        check(Phone, null, false, guess("android-4f2a1b9c8d7e6f50", mac = null))
        check(Phone, "Oppo", true, guess("android-4f2a1b9c8d7e6f50", "Oppo"))
        check(Tv, "TCL", true, guess("Android", "TCL"))
    }

    // ---- الصانع وحده ----

    @Test fun makersOfManyThingsProveNothing() {
        for (maker in listOf("Samsung", "LG", "Huawei", "Xiaomi", "Apple", "Sony", "HP", "ZTE", "Asus"))
            check(Unknown, maker, false, guess(vendor = maker))
    }

    @Test fun makersOfOneThingSuggestIt() {
        check(Phone, "Tecno", false, guess(vendor = "Tecno"))
        check(Phone, "Nokia", false, guess(vendor = "HMD"))
        check(Camera, "Hikvision", false, guess(vendor = "Hikvision"))
        check(Console, "Sony", false, guess(vendor = "PlayStation"))
        // إنتل صنعت البطاقة لا الحاسوب.
        check(Computer, null, false, guess(vendor = "Intel"))
        check(Computer, null, false, guess(vendor = "AzureWave"))
    }

    // ---- التعارض ----

    @Test fun contradictionsLowerTheCertainty() {
        val stolen = guess("iPhone", "Samsung")
        check(Phone, null, false, stolen)
        assertNull(stolen.model)
        check(Phone, "Apple", false, guess("iPhone", "Intel"))
        check(Unknown, "Apple", false, guess("iPhone", hints = Hints(model = "HP LaserJet M15w"), mac = null))
        check(Unknown, null, false, guess(hints = Hints(ports = setOf(554, 9100)), mac = null))
        check(Printer, null, false, guess("Epson-L3150", "Tuya"))
    }

    @Test fun relatedMakersDoNotContradict() {
        check(Phone, "Honor", true, guess("HONOR-8X", "Huawei"))
        check(Printer, "Epson", true, guess("EPSON1A2B3C", "Liteon"))
        check(Console, "Sony", true, guess("PS4-123", "Hon Hai"))
    }

    // ---- الخدمات والمنافذ ----

    @Test fun twoSignalsMakeItSure() {
        check(Printer, "HP", true, guess(vendor = "HP", hints = Hints(ports = setOf(9100, 631))))
        check(Printer, null, false, guess(hints = Hints(ports = setOf(9100)), mac = null))
        check(Printer, null, true, guess(hints = Hints(services = setOf("_ipp"), ports = setOf(631)), mac = null))
        check(Camera, "Hikvision", true, guess(vendor = "Hikvision", hints = Hints(ports = setOf(554))))
        check(Tv, "Samsung", true, guess(vendor = "Samsung", hints = Hints(ports = setOf(8001, 8002))))
        check(Unknown, null, false, guess(hints = Hints(ports = setOf(8001, 3000)), mac = null))
        check(Tv, "LG", true, guess(hints = Hints(maker = "LG Electronics", ports = setOf(3000)), mac = null))
        check(Computer, null, true, guess(vendor = "Intel", hints = Hints(ports = setOf(445, 3389))))
        check(Phone, "Apple", false, guess(hints = Hints(ports = setOf(62078)), mac = null))
    }

    @Test fun castAloneMayBeATvOrABoxOrASpeaker() {
        assertFalse(guess(hints = Hints(services = setOf("_googlecast"), ports = setOf(8009)), mac = null).sure)
        check(Speaker, "Google", true, guess(hints = Hints(services = setOf("_googlecast"), model = "Google Home Mini"), mac = null))
        check(Tv, "Samsung", true, guess(hints = Hints(services = setOf("_airplay", "_hap"), model = "UE55NU7100", maker = "Samsung Electronics"), mac = null))
    }

    @Test fun gatewayIsTheRouterWhoeverMadeIt() {
        check(Router, "Huawei", true, guess(vendor = "Huawei", hints = Hints(services = setOf(Hints.GATEWAY))))
        check(Phone, "Xiaomi", true, guess(hints = Hints(model = "22021211RG", maker = "Xiaomi", services = setOf(Hints.THIS_PHONE)), mac = null))
    }

    // ---- العنوان الخاص ----

    @Test fun hiddenMacIsProbablyAPhone() {
        val hidden = Identify.guess(random, null, Hints()) { error("لا يُسأل عن صانع عنوان مخترع") }
        assertEquals(Guess(Phone, private = true, sure = false), hidden)
        val laptop = guess("DESKTOP-7AB12CD", mac = random)
        assertTrue(laptop.private)
        check(Computer, null, true, laptop)
        assertFalse(guess(vendor = "Samsung").private)
        assertEquals("عنوان أندرويد البديل ليس عنوانًا", Guess(Unknown), guess(mac = "02:00:00:00:00:00"))
        assertEquals(Guess(Unknown), guess(mac = "خربان"))
    }

    // ---- قائمة الصانعين ----

    @Test fun vendorsFromTheRealAsset() {
        val vendors = Vendors { asset.inputStream() }
        // من قائمة IEEE نفسها.
        for ((mac, maker) in mapOf(
            "3C:5A:37:00:00:01" to "Samsung", "00:17:F2:00:00:01" to "Apple", "64-B4-73-00-00-01" to "Xiaomi", "a4cf12000001" to "Espressif",
            "BC:AD:28:00:00:01" to "Hikvision", "50:C7:BF:00:00:01" to "TP-Link", "8C:79:67:00:00:01" to "ZTE", "F0:D5:BF:00:00:01" to "Intel",
            // قطعة مقسومة: أول سبعة أرقام فقط لهذا الصانع.
            "E0:B6:F5:D0:00:01" to "itel",
        )) assertEquals(mac, maker, vendors.of(mac))
        for (mac in listOf("E0:B6:F5:00:00:01", random, "AA:BB:CC:00:00:01", "3C:5A", "", "zz:zz:zz:zz:zz:zz")) assertNull(mac, vendors.of(mac))
        assertNull("ملف غائب لا يوقف التطبيق", Vendors { error("missing") }.of(real))
    }

    @Test fun everyMakerInTheCodeIsInTheAsset() {
        val names = asset.readLines().map { it.substringBefore('\t') }
        assertEquals(emptySet<String>(), Identify.kinds.keys - names.toSet())
        assertTrue("${asset.length()}", asset.length() < 250_000)
    }

    // ---- mDNS ----

    private class Packet(answers: Int) {
        private val out = ByteArrayOutputStream().apply { write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, answers.toByte(), 0, 0, 0, 0)) }
        val at get() = out.size()
        val bytes: ByteArray get() = out.toByteArray()
        fun raw(vararg values: Int) = apply { values.forEach(out::write) }
        fun label(text: String) = apply { text.toByteArray().let { out.write(it.size); out.write(it) } }
        fun pointer(to: Int) = raw(0xC0 or (to shr 8), to and 255)
        fun head(type: Int, size: Int) = raw(0, type, 0x80, 1, 0, 0, 0, 120, size shr 8, size and 255)
    }

    /** رد مضغوط كما ترسله الأجهزة: PTR ثم TXT وSRV وA، وأسماؤها مؤشرات. */
    private fun reply(ip: Int): ByteArray = Packet(4).apply {
        val service = at
        label("_airplay").label("_tcp")
        val local = at
        label("local").raw(0)
        head(12, 14)
        val instance = at
        label("غرفة").label("TV").pointer(service)
        pointer(instance).head(16, 17).label("model=AppleTV5,3")
        pointer(instance).head(33, 11).raw(0, 0, 0, 0, 0x1B, 0x58)
        val host = at
        label("ab").pointer(local)
        pointer(host).head(1, 4).raw(192, 168, 1, ip)
    }.bytes

    @Test fun readsCompressedMdnsReplies() {
        val records = Wire.records(reply(7))
        assertEquals(listOf(12, 16, 33, 1), records.map { it.type })
        assertEquals("غرفة.TV._airplay._tcp.local", records[0].target)
        assertEquals("ab.local", records[2].target)
        val hints = Wire.hints(records, "192.168.1.7")!!
        assertEquals(setOf("_airplay"), hints.services)
        assertEquals("غرفة.TV", hints.name)
        assertEquals("AppleTV5,3", hints.model)
        check(Streamer, "Apple", true, guess(hints = hints, mac = null))
        assertNull("جهاز يتكلم باسم غيره", Wire.hints(records, "192.168.1.8"))
    }

    @Test fun hostileMdnsNeverHangsOrThrows() {
        val self = Packet(1).run { pointer(12).head(12, 2).pointer(12) }.bytes
        assertTrue(Wire.records(self).isEmpty())
        val pair = Packet(1).run { pointer(14).pointer(12).head(12, 2).pointer(12) }.bytes
        assertTrue(Wire.records(pair).isEmpty())
        val tail = Packet(1).run { label("a").pointer(12).head(12, 2).pointer(12) }.bytes
        assertTrue("كلمة ثم مؤشر إلى بدايتها", Wire.records(tail).isEmpty())

        val good = reply(7)
        for (length in 0..good.size) Wire.hints(Wire.records(good, length), "192.168.1.7")
        val dice = java.util.Random(7)
        repeat(20_000) {
            val bad = good.copyOf()
            repeat(1 + dice.nextInt(6)) { bad[dice.nextInt(bad.size)] = dice.nextInt(256).toByte() }
            Wire.hints(Wire.records(bad), "192.168.1.7")
            Wire.netbiosName(bad)
        }
    }

    @Test fun ourOwnQuestionIsNotAnAnswer() {
        val question = Wire.question(listOf("_ipp._tcp.local", "_hap._tcp.local"))
        assertEquals(12 + 2 * (5 + 5 + 6 + 1 + 4), question.size)
        assertTrue(Wire.records(question).isEmpty())
    }

    @Test fun printerAndAppleBoxesDescribeThemselves() {
        fun txt(vararg pairs: Pair<String, String>) = listOf(Wire.Record("x._ipp._tcp.local", 16, text = mapOf(*pairs)))
        assertEquals("HP LaserJet M15w", Wire.hints(txt("ty" to "HP LaserJet M15w"), "192.168.1.2")!!.model)
        assertNull("md في raop أرقام", Wire.hints(txt("md" to "0,1,2"), "192.168.1.2")!!.model)
        val raop = listOf(Wire.Record("_raop._tcp.local", 12, target = "A1B2C3D4E5F6@Bedroom._raop._tcp.local"))
        assertEquals("Bedroom", Wire.hints(raop, "192.168.1.2")!!.name)
        val cast = listOf(Wire.Record("_googlecast._tcp.local", 12, target = "0a1b2c3d4e5f60718293a4b5c6d7e8f9._googlecast._tcp.local"))
        assertNull(Wire.hints(cast, "192.168.1.2")!!.name)
    }

    // ---- NetBIOS ----

    private fun netbios(vararg names: Triple<String, Int, Int>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x4D, 0x57, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0))
        out.write(Wire.nameQuestion, 12, 34)
        out.write(byteArrayOf(0, 0x21, 0, 1, 0, 0, 0, 0, 0, (1 + names.size * 18).toByte(), names.size.toByte()))
        for ((name, suffix, flags) in names) {
            out.write(name.padEnd(15).toByteArray())
            out.write(byteArrayOf(suffix.toByte(), flags.toByte(), 0))
        }
        return out.toByteArray()
    }

    @Test fun readsNetbiosNames() {
        assertEquals(50, Wire.nameQuestion.size)
        val reply = netbios(Triple("WORKGROUP", 0, 0x84), Triple("DESKTOP-7AB12CD", 0, 4), Triple("DESKTOP-7AB12CD", 0x20, 4))
        assertEquals("DESKTOP-7AB12CD", Wire.netbiosName(reply))
        assertNull("اسم المجموعة ليس اسم الجهاز", Wire.netbiosName(netbios(Triple("WORKGROUP", 0, 0x84))))
        for (length in reply.indices) Wire.netbiosName(reply, length)
        assertNull("رد مبتور", Wire.netbiosName(reply, 70))
        assertNull(Wire.netbiosName(Wire.nameQuestion))
    }

    // ---- ip neigh ----

    @Test fun readsTheNeighbourTable() {
        val table = Wire.neighbours(
            """
            192.168.1.1 dev wlan0 lladdr 8C:79:67:00:00:01 router REACHABLE
            192.168.1.5 dev wlan0 lladdr aa:bb:cc:dd:ee:ff STALE
            192.168.1.6 dev wlan0  FAILED
            192.168.1.7 dev wlan0  INCOMPLETE
            192.168.1.8 dev wlan0 lladdr aa:bb:cc:dd:ee:01 FAILED
            192.168.1.9 dev wlan0 lladdr 00:00:00:00:00:00 STALE
            fe80::1 dev wlan0 lladdr 8c:79:67:00:00:01 router STALE
            /system/bin/sh: ip: not found
            """.trimIndent(),
        )
        assertEquals(mapOf("192.168.1.1" to "8c:79:67:00:00:01", "192.168.1.5" to "aa:bb:cc:dd:ee:ff"), table)
        assertTrue(Wire.neighbours("").isEmpty())
    }

    // ---- UPnP ----

    @Test fun followsOnlyTheSendersOwnPage() {
        fun at(link: String) = Wire.location("HTTP/1.1 200 OK\r\nLOCATION: $link\r\nST: ssdp:all\r\n\r\n", "192.168.1.9")
        assertEquals("http://192.168.1.9:8080/desc.xml?a=1", at("http://192.168.1.9:8080/desc.xml?a=1").toString())
        for (link in listOf(
            "http://192.168.1.10/desc.xml", "http://evil.example/desc.xml", "http://192.168.1.9@evil.example/", "http://a:b@192.168.1.9/",
            "http://192.168.1.9.evil.example/", "https://192.168.1.9/", "file:///etc/hosts", "http://192.168.1.9:99999/", "http://3232235785/", "", "http://",
        )) assertNull(link, at(link))
        assertNull(Wire.location("HTTP/1.1 200 OK\r\n\r\n", "192.168.1.9"))
    }

    @Test fun readsTheDeviceDescription() {
        val hints = Wire.description(
            """<?xml version="1.0"?><!DOCTYPE r [<!ENTITY x SYSTEM "file:///etc/passwd">]><root><device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>[TV] Mum &amp; Dad</friendlyName><manufacturer>Samsung Electronics</manufacturer><modelName>UE55NU7100</modelName>
            <deviceList><device><friendlyName>inner</friendlyName></device></deviceList></device></root>""",
        )
        assertEquals(Hints("[TV] Mum & Dad", setOf("upnp:mediarenderer"), "UE55NU7100", "Samsung Electronics"), hints)
        check(Tv, "Samsung", true, guess(hints = hints, mac = null))
        assertEquals(Hints(), Wire.description("<friendlyName>" + "<".repeat(60_000)))
    }

    // ---- الأسماء والعناوين ----

    @Test fun namesFromTheNetworkAreCleaned() {
        assertEquals("Galaxy 52", clean("\u202EGalaxy\u0000\u2066\n 52\u200F\u001B"))
        assertEquals("هاتف خالد", clean(" هاتف خالد "))
        assertEquals(40, clean("x".repeat(500))!!.length)
        assertEquals("لا نصف رمز", 39, clean("x".repeat(39) + "😀")!!.length)
        for (nothing in listOf(null, "", "  ", "\u200F\u0007")) assertNull(clean(nothing))
    }

    @Test fun scansOnlyTheHomeNetwork() {
        val home = Wire.hosts("192.168.1.20", 24, "192.168.1.1")
        assertEquals(254, home.size)
        assertEquals("192.168.1.1", home.first())
        assertFalse("192.168.1.0" in home || "192.168.1.255" in home)
        assertEquals(14, Wire.hosts("192.168.1.20", 28, "192.168.1.17").size)
        val wide = Wire.hosts("10.0.5.20", 16, "10.0.0.1")
        assertEquals(254, wide.size)
        assertTrue("10.0.0.1" in wide && wide.all { it == "10.0.0.1" || it.startsWith("10.0.5.") })
        assertFalse("راوتر خارج الشبكة", "192.168.9.1" in Wire.hosts("192.168.1.20", 24, "192.168.9.1"))
        for (ip in listOf("8.8.8.8", "100.64.0.5", "172.32.0.1", "::1", "", "999.1.1.1")) assertEquals(ip, emptyList<String>(), Wire.hosts(ip, 24, ip))
        assertNotNull(Wire.hosts("172.16.0.5", 24, "172.16.0.1").firstOrNull())
        assertEquals(emptyList<String>(), Wire.hosts("192.168.1.20", 32, "192.168.1.1"))
    }
}
