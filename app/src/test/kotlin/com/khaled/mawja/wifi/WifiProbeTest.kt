package com.khaled.mawja.wifi

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** واي فاي لا يحمل الإنترنت: لا يُرسل شيء، ولا يتعطل شيء، ولا يُقال «سليم» عن طريق لم يُقس. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35], application = android.app.Application::class)
class WifiProbeTest {
    private val probe = WifiProbe(RuntimeEnvironment.getApplication())

    @Test fun endsWithEveryStepCounted() = runBlocking {
        val seen = ArrayList<Int>()
        val start = System.nanoTime()
        val facts = probe.run(null, null) { done, _ -> synchronized(seen) { seen += done } }
        assertTrue((System.nanoTime() - start) / 1e9 < 35)
        assertEquals(Item.entries.size, seen.max())
        assertNull(facts.router ?: facts.net ?: facts.mbps ?: facts.dnsMs ?: facts.mtu)
        val list = WifiAudit.of(facts)
        // الشبكة هنا ظاهرة ولم يتحقق أندرويد من إنترنتها، فهذا وحده يُقال.
        assertEquals(listOf(Item.Internet), list.filter { it.status == Status.Bad }.map { it.id })
        for (item in listOf(Item.Signal, Item.RouterLoss, Item.NetLoss, Item.Speed, Item.DnsLost)) assertEquals(Status.Unknown, list.first { it.id == item }.status)
    }

    @Test fun stopsAtOnce() = runBlocking {
        val job = launch { probe.run(null, null) { _, _ -> } }
        delay(500)
        val start = System.nanoTime()
        job.cancelAndJoin()
        assertTrue((System.nanoTime() - start) / 1e6 < 2_000)
    }
}
