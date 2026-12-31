package com.khaled.mawja

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import kotlin.concurrent.thread

class ShellLinkTest {
    private val calls = mutableListOf<String>()
    private val fake = object : Shell {
        override fun wifiName() = "بيت خالد"
        override fun wifiStats() = "successfulTxPackets: 10\nretriedTxPackets: 2"
        override fun neighbours() = "192.168.1.5 dev wlan0 lladdr aa:bb:cc:00:11:22 REACHABLE"
        override fun getAllowed(slot: Int, subId: Int) = NetMode.Only4.mask + slot
        override fun setAllowed(slot: Int, subId: Int, mask: Long, undo: Long) = calls.add("set $slot $subId $mask $undo")
        override fun lift(slot: Int, subId: Int, mask: Long, full: Long) = calls.add("lift $slot $subId $mask $full")
        override fun keep(slot: Int) {
            calls += "keep $slot"
        }
        override fun getSupported(slot: Int) = 5L
        override fun setDataSim(subId: Int) = subId == 2
        override fun setWifi(on: Boolean) = calls.add("wifi $on")
        override fun setData(on: Boolean) = calls.add("data $on")
        override fun refresh(wifiOn: Boolean, dataOn: Boolean) = wifiOn && !dataOn
        override fun canBlockApps() = true
        override fun setAppInternet(packageName: String, allowed: Boolean) = calls.add("$packageName $allowed")
        override fun grant() = true
        override fun setSuspended(packageName: String, suspended: Boolean) = packageName == "a.b" && suspended
        override fun setVpnAllowed(packageName: String, allowed: Boolean) = !allowed
        override fun renewWifi() = true
        override fun setFilter(host: String) = host.isEmpty() || host == Filter.Cloudflare.host
        override fun quit() = Unit
    }
    private val socket = ServerSocket(0, 8, LOOPBACK)
    init {
        thread(isDaemon = true) { ShellServer("right", 9, fake) { it == "/new.apk" }.serve(socket) }
    }

    @After fun close() = socket.close()

    @Test fun everyCallArrivesWithItsValues() {
        val shell = ShellClient.connect(socket.localPort, "right")
        assertNotNull(shell)
        shell!!.use {
            assertEquals(9, it.version)
            assertEquals(2, it.wifiStats().lines().size)
            assertTrue(it.setFilter("") && it.setFilter(Filter.Cloudflare.host) && !it.setFilter("evil.example"))
            assertEquals(NetMode.Only4.mask + 1, it.getAllowed(1, 7))
            assertTrue(it.setAllowed(1, 7, NetMode.Auto.mask, Rat.G4))
            assertTrue(it.lift(1, 7, NetMode.Keep4.lift, NetMode.Keep4.mask))
            it.keep(1)
            assertEquals(5L, it.getSupported(0))
            assertEquals(false, it.setDataSim(1))
            assertTrue(it.setWifi(true) && it.setData(false) && it.refresh(true, false) && it.canBlockApps() && it.grant())
            assertTrue(it.setAppInternet("com.a.b", false))
            assertTrue(it.relaunch("/new.apk"))
        }
        assertEquals(listOf("set 1 7 ${NetMode.Auto.mask} ${Rat.G4}", "lift 1 7 ${Rat.G4} ${NetMode.Keep4.mask}", "keep 1", "wifi true", "data false", "com.a.b false"), calls)
    }

    @Test fun strangerIsTurnedAway() {
        assertNull(ShellClient.connect(socket.localPort, "wrong"))
        // تطبيق آخر يرسل أمرًا بلا مصافحة: لا جواب ولا تنفيذ.
        Socket(LOOPBACK, socket.localPort).use {
            it.getOutputStream().write(ByteArray(64) { 1 })
            it.soTimeout = 3_000
            it.getInputStream().readNBytes(32)
            assertEquals(-1, it.getInputStream().read())
        }
        assertTrue(calls.isEmpty())
    }

    @Test fun impostorServerIsRejected() {
        ServerSocket(0, 1, LOOPBACK).use { impostor ->
            thread(isDaemon = true) { ShellServer("guess", 9, fake) { true }.serve(impostor) }
            assertNull(ShellClient.connect(impostor.localPort, "right"))
        }
    }

    @Test fun certificateIsValidAndCarriesTheKey() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val bytes = AdbKey.selfSigned(pair.private, pair.public)
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes))
        certificate.verify(pair.public)
        assertArrayEquals(pair.public.encoded, certificate.publicKey.encoded)
    }

    @Test fun codeIsReadFromAnyKeyboard() {
        assertEquals("123456", PairingService.digits("١٢٣ ٤٥٦"))
        assertEquals("123456", PairingService.digits(" 123456 "))
    }
}
