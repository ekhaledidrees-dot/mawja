package com.khaled.mawja

import android.app.NotificationManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.khaled.mawja.share.Host
import com.khaled.mawja.share.Link
import com.khaled.mawja.share.Member
import com.khaled.mawja.share.Notice
import com.khaled.mawja.share.Pake
import com.khaled.mawja.share.Place
import com.khaled.mawja.share.Protocol
import com.khaled.mawja.share.Quota
import com.khaled.mawja.share.Saved
import com.khaled.mawja.share.Share
import com.khaled.mawja.share.ShareActions
import com.khaled.mawja.share.SharePart
import com.khaled.mawja.share.ShareService
import com.khaled.mawja.share.ShareState
import com.khaled.mawja.share.Shared
import com.khaled.mawja.share.Tally
import com.khaled.mawja.share.link
import com.khaled.mawja.share.talk
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.spec.AlgorithmParameterSpec
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

private class FakeHost(override val id: String = "00112233aabbccdd", override val name: String = "هاتف سلمى") : Host {
    var code: String? = "482913"
    var secret: ByteArray? = null
    var owner: String? = null
    var wrongs = 0
    var notice: Notice? = null
    val days = mapOf(20_000L to 5_000_000_000L, 20_001L to 7L)

    override fun code() = code
    override fun wrong() { wrongs++ }
    override fun paired(owner: String, key: ByteArray) { this.owner = owner; secret = key; code = null }
    override fun key() = secret
    override fun answer(notice: Notice?): Shared { this.notice = notice; return Shared(id, name, "", days) }
}

class ShareProtocolTest {
    /** محادثة حقيقية على loopback. change يعبث بكل قراءة أو كتابة لصاحب البيت. */
    private fun <T> talk(host: Host, wrap: (Socket) -> Link = Socket::link, ask: (Link) -> T): Result<T> =
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            val phone = thread { runCatching { server.accept().use { it.soTimeout = 3_000; Protocol.serve(it.link(), host) } } }
            Socket(server.inetAddress, server.localPort).use { socket ->
                socket.soTimeout = 3_000
                runCatching { ask(wrap(socket)) }
            }.also { phone.join(4_000) }
        }

    private fun pair(host: Host, code: String, wrap: (Socket) -> Link = Socket::link) = talk(host, wrap) { Protocol.pair(it, host.id, code, "هاتف خالد") }.getOrNull()

    @Test fun rightCode() {
        val host = FakeHost()
        val (name, key) = pair(host, "482913")!!
        assertEquals("هاتف سلمى", name)
        assertEquals("هاتف خالد", host.owner)
        assertArrayEquals(host.secret, key)
        assertEquals(32, key.size)
        assertEquals(0, host.wrongs)
        val shared = talk(host) { Protocol.read(it, host.id, key, Notice(50, 12)) }.getOrThrow()!!
        assertEquals(host.days, shared.days)
        assertEquals(Notice(50, 12), host.notice)
        talk(host) { Protocol.read(it, host.id, key, null) }.getOrThrow()!!
        assertNull(host.notice)
    }

    @Test fun wrongCode() {
        val host = FakeHost()
        assertNull(pair(host, "482914"))
        assertEquals(1, host.wrongs)
        assertNull(host.secret)
        // رمز صحيح لهاتف آخر: رقم الهاتف داخل الحساب.
        assertNull(talk(host) { Protocol.pair(it, "ffffffffffffffff", "482913", "x") }.getOrNull())
        assertEquals(2, host.wrongs)
        host.code = null
        assertNull(pair(host, "482913"))
        assertEquals(2, host.wrongs)
    }

    /** هاتف مزيف لا يعرف الرمز لا يحصل على ما يكفي لإثبات نفسه. */
    @Test fun fakePhone() {
        val fake = FakeHost().apply { code = "000000" }
        assertNull(pair(fake, "482913"))
        assertNull(fake.secret)
    }

    @Test fun parallelGuessesCountOnce() {
        val host = FakeHost()
        // تغيّر الرمز بين بداية المحادثة وإثباتها: لا يُفحص الإثبات القديم أصلًا.
        val result = talk(host) { link ->
            val pake = Pake("482913", host.id)
            link.send("MWJ1".toByteArray() + 1 + pake.message)
            val keys = pake.finish(link.receive(), owner = true)!!
            host.code = "111111"
            link.send(keys("owner proof") + Protocol.seal(keys("owner name"), "x".toByteArray()))
            link.receive().size
        }
        assertEquals(0, result.getOrThrow())
        assertNull(host.secret)
        assertEquals(0, host.wrongs)
    }

    @Test fun trivialGroupElements() {
        val p = Pake.P
        assertTrue(p.isProbablePrime(40) && p.shiftRight(1).isProbablePrime(40))
        fun fixed(value: BigInteger) = value.toByteArray().let { if (it.size > 256) it.copyOfRange(it.size - 256, it.size) else ByteArray(256 - it.size) + it }
        val pake = Pake("482913", "a")
        listOf(BigInteger.ZERO, BigInteger.ONE, p - BigInteger.ONE, p, p + BigInteger.ONE).forEach { assertNull(pake.finish(fixed(it), true)) }
        assertNull(pake.finish(pake.message, true))
        assertNull(pake.finish(ByteArray(10), true))
        assertNotNull(pake.finish(Pake("482913", "a").message, true))
    }

    /** يقلب بتًا واحدًا في الموضع at من مجرى البايتات. */
    private fun flipOut(out: OutputStream, at: Int) = object : FilterOutputStream(out) {
        var count = 0
        override fun write(b: Int) { out.write(if (count++ == at) b xor 1 else b) }
    }

    private fun flipIn(input: InputStream, at: Int) = object : FilterInputStream(input) {
        var count = 0
        override fun read() = super.read().let { if (it >= 0 && count++ == at) it xor 1 else it }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val one = read()
            if (one < 0) return -1
            b[off] = one.toByte()
            return 1
        }
    }

    @Test fun tampered() {
        // كل بايت بعد الترويسة، في رسائل صاحب البيت ثم في رسائل الهاتف.
        val sent = (7..262 step 51) + (265..320 step 11)
        sent.forEach { at ->
            val host = FakeHost()
            assertNull("sent $at", pair(host, "482913") { Link(it.getInputStream(), flipOut(it.getOutputStream(), at)) })
            assertNull(host.secret)
        }
        ((2..257 step 51) + (260..330 step 7)).forEach { at ->
            val host = FakeHost()
            assertNull("got $at", pair(host, "482913") { Link(flipIn(it.getInputStream(), at), it.getOutputStream()) })
            assertNull(host.secret)
        }
        val key = ByteArray(32) { 7 }
        (2..80 step 3).forEach { at ->
            val host = FakeHost().apply { secret = key }
            val shared = talk(host, { Link(flipIn(it.getInputStream(), at), it.getOutputStream()) }) { Protocol.read(it, host.id, key, null) }
            assertNull("read $at", shared.getOrNull())
        }
    }

    @Test fun strangerCannotRead() {
        val host = FakeHost().apply { secret = ByteArray(32) { 7 } }
        assertNull(talk(host) { Protocol.read(it, host.id, ByteArray(32) { 8 }, Notice(1, 1)) }.getOrNull())
        assertNull(host.notice)
        assertNull(talk(FakeHost()) { Protocol.read(it, "x", ByteArray(32), null) }.getOrThrow())
    }

    @Test fun replayed() {
        val key = ByteArray(32) { 7 }
        val host = FakeHost().apply { secret = key }
        val sent = ByteArrayOutputStream()
        val got = ByteArrayOutputStream()
        fun record(socket: Socket) = Link(
            object : FilterInputStream(socket.getInputStream()) {
                override fun read() = super.read().also(got::write)
                override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) got.write(b, off, it) }
            },
            object : FilterOutputStream(socket.getOutputStream()) {
                override fun write(b: Int) { sent.write(b); out.write(b) }
            },
        )
        assertNotNull(talk(host, ::record) { Protocol.read(it, host.id, key, Notice(9, 1)) }.getOrThrow())
        host.notice = null
        // رسائل صاحب البيت القديمة إلى الهاتف.
        val old = sent.toByteArray()
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            val phone = thread { runCatching { server.accept().use { it.soTimeout = 3_000; Protocol.serve(it.link(), host) } } }
            Socket(server.inetAddress, server.localPort).use { socket ->
                socket.getOutputStream().write(old)
                val answer = socket.getInputStream().readBytes()
                assertEquals(18, answer.size) // رقم الهاتف العشوائي وحده.
            }
            phone.join(4_000)
        }
        assertNull(host.notice)
        // أجوبة الهاتف القديمة إلى صاحب البيت.
        val link = Link(ByteArrayInputStream(got.toByteArray()), ByteArrayOutputStream())
        assertTrue(runCatching { Protocol.read(link, host.id, key, null) }.isFailure)
    }

    @Test fun garbageAndHuge() {
        val host = FakeHost().apply { secret = ByteArray(32) }
        val random = SecureRandom()
        repeat(300) {
            val junk = ByteArray(random.nextInt(400)).also(random::nextBytes)
            val frame = byteArrayOf((junk.size shr 8).toByte(), junk.size.toByte()) + if (it % 3 == 0) junk else ("MWJ1".toByteArray() + (it % 3).toByte() + junk).copyOf(junk.size)
            val out = ByteArrayOutputStream()
            runCatching { Protocol.serve(Link(ByteArrayInputStream(frame + junk), out), host) }
            assertTrue(out.size() <= 300)
        }
        assertNull(host.owner)
        assertNull(host.notice)
        val huge = Link(ByteArrayInputStream(byteArrayOf(-1, -1) + ByteArray(70_000)), ByteArrayOutputStream())
        assertTrue(runCatching { huge.receive() }.exceptionOrNull() is IOException)
        assertTrue(runCatching { huge.send(ByteArray(Link.MAX + 1)) }.isFailure)
        // سبعون يومًا وأطول اسم تسعها رسالة واحدة.
        val full = object : Host by host {
            override val name = "س".repeat(200)
            override fun answer(notice: Notice?) = Shared(id, name, "", (0L..200L).associateWith { Long.MAX_VALUE })
        }
        val shared = talk(full) { Protocol.read(it, full.id, ByteArray(32), null) }.getOrThrow()!!
        assertEquals(Tally.KEEP, shared.days.size)
        assertEquals(200L, shared.days.keys.max())
        assertEquals(40, shared.name.length)
    }

    @Test fun silentPeerIsCut() = runBlocking {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            val start = System.nanoTime()
            val result = withContext(Dispatchers.IO) {
                Socket(server.inetAddress, server.localPort).talk(400) { link().receive() }
            }
            assertNull(result)
            assertTrue((System.nanoTime() - start) / 1_000_000 < 3_000)
        }
    }

    @Test fun names() = assertEquals("abهاتف", Protocol.tidy(" a\nb\u202Eهاتف\u2069 "))
}

class ShareCounterTest {
    private val zone = ZoneId.of("Asia/Damascus")
    private fun at(text: String, zone: ZoneId = this.zone) = java.time.LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun day(text: String) = LocalDate.parse(text).toEpochDay()

    /** سجل الاستهلاك كما يحفظه أندرويد: وقت وبايتات. */
    private class Meter {
        val log = ArrayList<Pair<Long, Long>>()
        var broken = false
        fun use(at: Long, bytes: Long) { log += at to bytes }
        fun total(start: Long, end: Long): Long? = if (broken) null else log.filter { it.first in start..<end }.sumOf { it.second }
    }

    private val meter = Meter()
    private fun Tally.step(now: Long, home: Boolean = true, live: Boolean = true, zone: ZoneId = this@ShareCounterTest.zone) = step(now, zone, home, live, meter::total)

    @Test fun countsFromPairing() {
        val start = at("2026-12-10T10:30")
        meter.use(start - 1, 900)
        var tally = Tally().step(start)
        assertEquals(0L, tally.sum)
        meter.use(start + 5, 100)
        tally = tally.step(start + 60_000)
        meter.use(start + 70_000, 20)
        tally = tally.step(start + 80_000).step(start + 90_000)
        assertEquals(mapOf(day("2026-12-10") to 120L), tally.days)
    }

    @Test fun otherNetworks() {
        val start = at("2026-12-10T10:30")
        var tally = Tally().step(start)
        meter.use(start + 10, 100)
        tally = tally.step(start + 20, home = false) // غادر البيت الآن.
        meter.use(start + 30, 5_000)
        tally = tally.step(start + 40, home = false)
        meter.use(start + 50, 5_000)
        tally = tally.step(start + 60, home = true) // عاد.
        meter.use(start + 70, 3)
        tally = tally.step(start + 80)
        assertEquals(103L, tally.sum)
    }

    @Test fun reboot() {
        val start = at("2026-12-10T10:30")
        var tally = Tally().step(start)
        meter.use(start + 10, 100)
        tally = Tally.read(tally.write())!!
        // عاد التطبيق والهاتف في البيت: ما فات محسوب.
        assertEquals(100L, tally.step(start + 20, home = true, live = false).sum)
        // عاد على شبكة أخرى: لا نعرف أين استُهلك، فلا نحسبه على صاحبه.
        tally = tally.step(start + 20, home = false, live = false)
        meter.use(start + 30, 50)
        assertEquals(0L, tally.step(start + 40, home = true).sum)
    }

    @Test fun counterGoesBack() {
        val start = at("2026-12-10T10:30")
        var tally = Tally().step(start)
        meter.use(start + 10, 1_000)
        tally = tally.step(start + 20)
        val old = meter.log.toList()
        meter.log.clear()
        tally = tally.step(start + 30)
        assertEquals(1_000L, tally.sum)
        meter.use(start + 40, 7)
        tally = tally.step(start + 50)
        assertEquals(1_007L, tally.sum)
        // غاب السجل ساعات ثم عاد كاملًا: القديم لا يُعد مرتين.
        meter.log.clear()
        tally = tally.step(start + 4 * 3_600_000)
        meter.log += old
        assertEquals(1_007L, tally.step(start + 5 * 3_600_000).sum)
    }

    @Test fun clockChanges() {
        val start = at("2026-12-10T10:30")
        var tally = Tally().step(start)
        meter.use(start + 10, 100)
        tally = tally.step(start + 20)
        val year = 365 * 86_400_000L
        tally = tally.step(start + year)
        meter.use(start + year + 5, 11)
        tally = tally.step(start + year + 10)
        tally = tally.step(start + 60)
        meter.use(start + 70, 5)
        tally = tally.step(start + 80)
        assertTrue(tally.sum <= 116)
        assertTrue(tally.sum >= 105)
        assertEquals(setOf(day("2026-12-10")), tally.days.keys)
    }

    @Test fun cannotRead() {
        val start = at("2026-12-10T10:30")
        meter.broken = true
        var tally = Tally().step(start)
        meter.broken = false
        meter.use(start + 5, 800)
        tally = tally.step(start + 10)
        assertEquals(0L, tally.sum)
        meter.broken = true
        meter.use(start + 20, 9)
        tally = tally.step(start + 30)
        meter.broken = false
        assertEquals(9L, tally.step(start + 40).sum)
        // خرج من البيت والقراءة متعذرة: لا نعرف كم كان منها في البيت.
        meter.broken = true
        tally = tally.step(start + 50, home = false).step(start + 60, home = true)
        meter.broken = false
        assertEquals(0L, tally.step(start + 70).sum)
    }

    @Test fun midnight() {
        val start = at("2026-12-10T23:50")
        var tally = Tally().step(start)
        meter.use(at("2026-12-10T23:55"), 100)
        meter.use(at("2026-12-11T12:00"), 30)
        meter.use(at("2026-12-13T07:00"), 4)
        tally = tally.step(at("2026-12-13T08:00"))
        assertEquals(mapOf(day("2026-12-10") to 100L, day("2026-12-11") to 30L, day("2026-12-13") to 4L), tally.days)
        assertEquals(134L, tally.sum)
    }

    @Test fun timeZone() {
        val start = at("2026-12-10T23:50")
        var tally = Tally().step(start)
        meter.use(start + 10, 100)
        // سافر غربًا: عاد التاريخ يومًا إلى الوراء، والمجموع لا يتغير.
        tally = tally.step(start + 86_400_000, zone = ZoneId.of("America/Los_Angeles"))
        assertEquals(100L, tally.sum)
        assertEquals(100L, tally.days.values.sum())
        meter.use(start + 86_400_010, 5)
        tally = tally.step(start + 86_400_020, zone = ZoneId.of("Asia/Tokyo"))
        assertEquals(105L, tally.days.values.sum())
    }

    @Test fun longRun() {
        var now = at("2026-01-01T00:07")
        var tally = Tally().step(now)
        repeat(100 * 24 + 1) {
            meter.use(now + 1_000, 10)
            now += 3_600_000
            tally = Tally.read(tally.write())!!.step(now)
        }
        assertEquals(24_010L, tally.sum)
        assertEquals(Tally.KEEP, tally.days.size)
        assertTrue(tally.days.values.drop(1).dropLast(1).all { it == 240L })
        assertTrue(now - tally.anchor < 4 * 86_400_000L)
    }

    @Test fun places() {
        val home = Place("192.168.1.1", "192.168.1.0/24", "192.168.1.1", "", "fe80::1")
        assertEquals("192.168.1.0/24", Place.mask("192.168.1.77", 24))
        assertEquals("10.0.4.0/22", Place.mask("10.0.7.9", 22))
        assertNull(Place.mask("fe80::1", 64))
        assertTrue(home.holds("192.168.1.9") && !home.holds("192.168.2.9") && !home.holds("8.8.8.8") && !home.holds("x"))
        assertTrue(home.same(home.copy(gateway6 = "")))
        assertFalse(home.same(home.copy(gateway6 = "fe80::2")))
        assertTrue(home.near(home.copy(dns = "1.1.1.1")) && !home.same(home.copy(dns = "1.1.1.1")))
        assertFalse(home.near(home.copy(prefix = "192.168.0.0/16")))
        assertEquals(home, Place.read(home.write()))
        assertNull(Place.read("x"))
    }

    @Test fun quotas() {
        var quota = Quota.of(Notice(1_000, 700), null, 50)!!
        assertEquals(0, quota.told(50).told)
        quota = quota.told(150)
        assertEquals(1, quota.told)
        assertEquals(quota, quota.told(160))
        assertEquals(2, quota.told(400).told)
        assertEquals(0L, quota.left(400))
        // الحد نفسه يصل من جديد: لا تنبيه ثان. حد أكبر: من جديد. شهر جديد: من جديد.
        assertEquals(1, Quota.of(Notice(1_000, 790), quota, 160)!!.told(160).told)
        assertEquals(0, Quota.of(Notice(2_000, 850), quota, 160)!!.told(160).told)
        assertEquals(0, Quota.of(Notice(1_000, 0), quota, 160)!!.told(160).told)
        assertNull(Quota.of(null, quota, 0))
        assertEquals(quota, Quota.read(quota.write()))
    }

    @Test fun encoding() {
        val tally = Tally(1, 2, 3, true, 4, mapOf(20_000L to 5L, 20_001L to 6L))
        val saved = Saved(true, "00aa", 41_000, Place("a", "b|c", "d", "", ""), "هاتف خالد", "aa.bb", tally, Quota(1, 2, 3, 1))
        assertEquals(saved.copy(home = Place("a", "b c", "d", "", "")), Saved.read(saved.write()))
        assertEquals(Saved(), Saved.read(Saved().write()))
        listOf("", "1", "x\n".repeat(8), "1\n".repeat(9)).forEach { assertNull(Saved.read(it)) }
        assertNull(Tally.read("1;2;3;true;5"))
        val members = listOf(Member("a1", "سلمى; \"أم\"\nأحمد", "k==", "192.168.1.5", 40_000), Member("b2", "", "k"))
        assertEquals(members, Member.readAll(Member.write(members)))
        assertEquals(emptyList<Member>(), Member.readAll("\nx;y\n;;;;"))
    }
}

/** عدّاد أندرويد بأرقام نختارها. */
@Implements(NetworkStatsManager::class)
class FakeStats {
    @Implementation fun querySummaryForDevice(type: Int, subscriber: String?, start: Long, end: Long): NetworkStats.Bucket =
        ReflectionHelpers.callConstructor(NetworkStats.Bucket::class.java).also { ReflectionHelpers.setField(it, "mRxBytes", bytes) }

    companion object { var bytes = 0L }
}

/** مخزن مفاتيح في الذاكرة: Robolectric لا يملك مخزن أندرويد. */
class MemoryStore : KeyStoreSpi() {
    override fun engineGetKey(alias: String, password: CharArray?): Key? = keys[alias]
    override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
    override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
    override fun engineGetCertificateChain(alias: String?) = null
    override fun engineGetCertificate(alias: String?) = null
    override fun engineGetCreationDate(alias: String?): Date? = null
    override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out java.security.cert.Certificate>?) = Unit
    override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out java.security.cert.Certificate>?) = Unit
    override fun engineSetCertificateEntry(alias: String?, cert: java.security.cert.Certificate?) = Unit
    override fun engineDeleteEntry(alias: String?) = Unit
    override fun engineAliases(): Enumeration<String> = Collections.enumeration(keys.keys)
    override fun engineContainsAlias(alias: String?) = alias in keys
    override fun engineSize() = keys.size
    override fun engineIsKeyEntry(alias: String?) = alias in keys
    override fun engineIsCertificateEntry(alias: String?) = false
    override fun engineGetCertificateAlias(cert: java.security.cert.Certificate?) = null

    companion object { val keys = HashMap<String?, SecretKey>() }
}

class MemoryKeys : KeyGeneratorSpi() {
    override fun engineInit(random: SecureRandom?) = Unit
    override fun engineInit(spec: AlgorithmParameterSpec?, random: SecureRandom?) = Unit
    override fun engineInit(size: Int, random: SecureRandom?) = Unit
    override fun engineGenerateKey(): SecretKey = SecretKeySpec(ByteArray(32) { 3 }, "AES").also { MemoryStore.keys["share"] = it }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "ar-w360dp-h780dp-xhdpi", application = android.app.Application::class, shadows = [FakeStats::class])
class ShareTest {
    @get:Rule val rule = createComposeRule()
    private val app = RuntimeEnvironment.getApplication()
    private val home = Place("192.168.1.1", "192.168.1.0/24", "192.168.1.1", "", "")
    private val today get() = Instant.ofEpochMilli(System.currentTimeMillis()).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

    private fun ask(block: (Link) -> Any?): Any? = ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
        val phone = thread { runCatching { server.accept().use { it.soTimeout = 3_000; Protocol.serve(it.link(), Share) } } }
        Socket(server.inetAddress, server.localPort).use { it.soTimeout = 3_000; runCatching { block(it.link()) }.getOrNull() }.also { phone.join(4_000) }
    }

    /** حياة كاملة على الهاتف المشارك نفسه، بمخزن مفاتيح وعدّاد زائفين. اختبار واحد لأن Share كائن وحيد. */
    @Test fun phone() {
        Security.addProvider(
            object : Provider("Memory", 1.0, "") {
                init {
                    putService(object : Service(this, "KeyStore", "AndroidKeyStore", MemoryStore::class.java.name, null, null) {
                        override fun newInstance(parameter: Any?) = MemoryStore()
                    })
                }
            },
        )
        Security.addProvider(
            object : Provider("AndroidKeyStore", 1.0, "") {
                init {
                    putService(object : Service(this, "KeyGenerator", "AES", MemoryKeys::class.java.name, null, null) {
                        override fun newInstance(parameter: Any?) = MemoryKeys()
                    })
                }
            },
        )
        val notes = app.getSystemService(NotificationManager::class.java)
        shadowOf(app).setSystemService(Context.NETWORK_STATS_SERVICE, Shadow.newInstanceOf(NetworkStatsManager::class.java))
        SystemClock.setCurrentTimeMillis(Instant.now().toEpochMilli()) // ساعة Robolectric تبدأ من 1970.
        Share.load(app)
        assertFalse(Share.state.value.on)
        shadowOf(notes).setNotificationsEnabled(false)
        assertFalse(Share.set(true))
        assertFalse(Share.state.value.on)
        shadowOf(notes).setNotificationsEnabled(true)
        assertTrue(Share.set(true))
        assertNull(Share.code()) // لا واي فاي بعد.
        Share.move(home, live = false)
        val first = Share.code()!!
        assertTrue(first.matches(Regex("[0-9]{6}")))

        // خمسة رموز خاطئة: الرمز يموت، ولا جديد قبل دقيقة.
        val bad = if (first == "000000") "000001" else "000000"
        repeat(5) { assertNull(ask { Protocol.pair(it, Share.id, bad, "x") }) }
        assertNull(Share.code())
        assertTrue(Share.state.value.paused)
        assertNull(ask { Protocol.pair(it, Share.id, first, "x") })
        Share.tick()
        assertNull(Share.code())
        ShadowSystemClock.advanceBy(Duration.ofSeconds(61))
        Share.tick()
        assertNotNull(Share.code())
        // والنافذة كلها تُغلق بعد عشر دقائق.
        ShadowSystemClock.advanceBy(Duration.ofMinutes(10))
        assertNull(Share.code())
        assertFalse(Share.tick())
        assertFalse(Share.serves())

        Share.open()
        FakeStats.bytes = 1_000
        val (_, key) = ask { Protocol.pair(it, Share.id, Share.code()!!, "Galaxy S23") } as Pair<*, *>
        key as ByteArray
        assertEquals("Galaxy S23", Share.state.value.owner)
        assertNull(Share.code())
        val stored = File(app.noBackupFilesDir, "share").readText()
        assertFalse(java.util.Base64.getEncoder().encodeToString(key) in stored)

        fun read(notice: Notice?) = ask { Protocol.read(it, Share.id, key, notice) } as Shared?
        FakeStats.bytes = 1_700
        assertEquals(mapOf(today to 700L), read(Notice(1_000, 700))!!.days)
        assertEquals(300L, Share.state.value.left)
        assertEquals(0, shadowOf(notes).size())
        FakeStats.bytes = 1_850 // بلغ 80% بلا أن يسأله أحد.
        Share.sample()
        Share.sample()
        assertEquals(1, shadowOf(notes).size())
        FakeStats.bytes = 2_100
        Share.sample()
        assertEquals("انتهت حصتك", shadowOf(shadowOf(notes).allNotifications.single()).contentTitle)

        // شبكة أخرى: لا جواب ولا عدّ.
        Share.move(home.copy(gateway = "10.0.0.1", prefix = "10.0.0.0/24"), live = true)
        FakeStats.bytes = 9_000
        assertNull(read(null))
        Share.move(home, live = true)
        assertEquals(mapOf(today to 1_100L), read(null)!!.days)
        // تغيّر DNS الراوتر: يجيب، وبعد قراءة صاحب البيت يعود العدّ.
        val moved = home.copy(dns = "8.8.8.8")
        Share.move(moved, live = true)
        read(null)
        FakeStats.bytes = 9_050
        assertEquals(mapOf(today to 1_150L), read(null)!!.days)

        // ما في الملف هو ما في الذاكرة: موت العملية لا يضيّع شيئًا.
        val saved = Saved.read(File(app.noBackupFilesDir, "share").readText())!!
        assertEquals(mapOf(today to 1_150L), saved.tally.days)
        assertEquals(moved, saved.home)

        Share.set(false)
        assertNull(read(null))
        Share.set(true)
        assertNull(read(null)) // حتى تخبره الخدمة بالشبكة.
        Share.move(home, live = false)
        assertNull(Share.code())
        assertNotNull(read(null))
        Share.unlink()
        assertNull(read(null))
        assertNotNull(Share.code())
        assertEquals(0L, Share.state.value.month)

        // الخدمة: إشعار ظاهر فيه زر الإيقاف، والزر يوقف فعلًا.
        val service = Robolectric.buildService(ShareService::class.java, Intent()).create().startCommand(0, 1)
        val shown = shadowOf(service.get()).lastForegroundNotification
        assertEquals("عدّاد هذا الهاتف بانتظار الربط", shadowOf(shown).contentTitle)
        assertEquals("إيقاف المشاركة", shown.actions.single().title)
        service.get().onStartCommand(shadowOf(shown.actions.single().actionIntent).savedIntent, 0, 2)
        assertFalse(Share.state.value.on)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
        service.destroy()
    }

    private fun save(name: String) {
        rule.waitForIdle()
        val file = File("build/shots/share-$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun part() {
        var state by mutableStateOf(ShareState())
        val done = ArrayList<String>()
        rule.setContent {
            AppTheme(false) {
                Surface(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        SharePart(state, ShareActions({ done += "share $it" }, { done += "allow" }, { done += "notify" }, { done += "code" }, { done += "unlink" }))
                    }
                }
            }
        }
        rule.onNodeWithText("مشاركة عدّاد هذا الهاتف").performClick()
        save("off")
        state = ShareState(on = true, wifi = true, code = "482913")
        rule.onNodeWithText(ltr("482 913")).assertExists()
        save("code")
        state = ShareState(on = true, wifi = true, paused = true)
        rule.onNodeWithText("رموز خاطئة كثيرة. يظهر رمز جديد بعد دقيقة").assertExists()
        state = ShareState(on = true, wifi = true)
        rule.onNodeWithText("إظهار رمز الربط").performClick()
        state = ShareState(on = true, allowed = false, owner = "x")
        rule.onNodeWithText("السماح بقراءة الاستهلاك").performClick()
        state = ShareState(on = true, visible = false)
        rule.onNodeWithText("السماح بإشعار المشاركة").performClick()
        state = ShareState(on = true, wifi = true, owner = "Galaxy S23", month = 31_400_000_000, quota = 50_000_000_000, left = 18_600_000_000)
        save("linked")
        rule.onNodeWithText("فك الربط").performClick()
        rule.onNodeWithText("فك الربط ومحو العدّاد؟").assertExists()
        rule.onNodeWithText("إلغاء").performClick()
        rule.onNodeWithText("فك الربط").performClick()
        rule.onAllNodesWithText("فك الربط")[1].performClick()
        assertEquals(listOf("share true", "code", "allow", "notify", "unlink"), done)
    }
}
