package com.khaled.mawja

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

class SpeedTestTest {
    private fun <T> server(status: Int, bytesPerSecond: Int, bursts: Boolean = false, block: (String, AtomicLong) -> T): T {
        val served = AtomicLong()
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.executor = Executors.newCachedThreadPool()
        val line = Any() // خط واحد يتقاسمه كل الاتصالات، كالخط الحقيقي.
        fun pass(bytes: Int) {
            synchronized(line) { while (bursts && System.currentTimeMillis() % 1_000 > 250) Thread.sleep(5); Thread.sleep(bytes * 1_000L / bytesPerSecond, ((bytes * 1_000_000_000L / bytesPerSecond) % 1_000_000).toInt()) }
            served.addAndGet(bytes.toLong())
        }
        http.createContext("/__down") { call ->
            val wanted = call.requestURI.query.substringAfter("bytes=").toLong()
            call.sendResponseHeaders(status, if (wanted == 0L || status != 200) -1 else wanted)
            if (status == 200) runCatching {
                var left = wanted
                while (left > 0) {
                    val part = ByteArray(minOf(left, 16_384).toInt())
                    pass(part.size)
                    call.responseBody.write(part); call.responseBody.flush()
                    left -= part.size
                }
            }
            call.close()
        }
        http.createContext("/__up") { call ->
            runCatching {
                val buffer = ByteArray(16_384)
                while (true) { val read = call.requestBody.read(buffer); if (read < 0) break; pass(read) }
                call.sendResponseHeaders(200, -1)
            }
            call.close()
        }
        http.start()
        return try { block("http://127.0.0.1:${http.address.port}", served) } finally { http.stop(0) }
    }

    @Test fun measuresASlowLine() = server(200, 250_000) { url, _ ->
        val speed = runBlocking { SpeedTest(100_000_000, listOf(Server.cloudflare(url)), duration = 6_000).measure {} }!!
        assertEquals("2 Mbps متوقعة", 2.0, speed.down!!, 0.4)
        // العدّ عند التسليم للهاتف كان يعطي أضعاف هذا الرقم.
        assertEquals("رفع بلا تضخيم", 2.0, speed.up!!, 0.8)
        assertFalse(speed.atLeast)
    }

    @Test fun measuresAFastLine() = server(200, 12_500_000) { url, _ ->
        val speed = runBlocking { SpeedTest(400_000_000, listOf(Server.cloudflare(url)), duration = 6_000).measure {} }!!
        assertEquals("100 Mbps متوقعة", 100.0, speed.down!!, 20.0)
        assertTrue(speed.idleMs != null)
    }

    @Test fun stopsAtTheDataLimitAndSaysSo() = server(200, 12_500_000) { url, _ ->
        val speed = runBlocking { SpeedTest(10_000_000, listOf(Server.cloudflare(url)), duration = 10_000).measure {} }!!
        // الاتجاهان معًا، مع هامش لما كان في الطريق.
        assertTrue("${speed.usedBytes}", speed.usedBytes < 40_000_000)
        assertTrue(speed.atLeast)
    }

    @Test fun refusedServerIsAFailureNotZero() = server(503, 1) { url, _ ->
        assertNull(runBlocking { SpeedTest(100_000_000, listOf(Server.cloudflare(url)), duration = 1_000).measure {} })
    }

    @Test fun aClosedServerIsReplacedByTheNext() = server(403, 1) { closed, _ ->
        server(200, 2_000_000) { open, _ ->
            val speed = runBlocking { SpeedTest(4_000_000, listOf(Server.cloudflare(closed), Server.cloudflare(open)), duration = 3_000).measure {} }
            assertTrue("${speed?.down}", speed!!.down!! > 5)
        }
    }

    /** بيانات الهاتف بعد تبديل الوضع تصل دفعات. الوسيط وحده كان يقول 0.0 والتنزيل ماشٍ. */
    @Test fun aLineThatComesInBurstsIsNotZero() = server(200, 4_000_000, bursts = true) { url, _ ->
        val speed = runBlocking { SpeedTest(40_000_000, listOf(Server.cloudflare(url)), duration = 6_000).measure {} }
        assertTrue("${speed?.down}", speed!!.down!! in 4.0..16.0)
    }
}
