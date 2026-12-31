package com.khaled.mawja.wifi

import com.khaled.mawja.AccessPoint
import com.khaled.mawja.router.Cipher
import com.khaled.mawja.router.Line
import kotlin.math.abs

/** جواب ping: كم أُرسل، وزمن كل ما عاد. */
data class Pings(val sent: Int, val times: List<Double>) {
    val median get() = times.sorted().getOrNull(times.size / 2)?.toInt()?.coerceAtLeast(1)
    val loss get() = if (sent == 0) null else (sent - times.size).coerceAtLeast(0) * 100 / sent

    /** متوسط الفرق بين كل جواب والذي بعده. */
    val jitter get() = if (times.size < 5) null else times.zipWithNext { a, b -> abs(a - b) }.average().toInt()

    companion object {
        /** until: آخر حزمة تدخل في الحساب. */
        fun parse(text: String?, until: Int = Int.MAX_VALUE): Pings? {
            val sent = Regex("""(\d+) packets transmitted""").find(text ?: return null)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            // جواب مكرر لا يُحسب مرتين.
            val times = Regex("""icmp_seq=(\d+).*? time=([0-9.]+)""").findAll(text).map { it.groupValues[1].toInt() to it.groupValues[2].toDouble() }.distinctBy { it.first }.filter { it.first <= until }.map { it.second }.toList()
            return Pings(minOf(sent, until), times)
        }
    }
}

/** قراءة واحدة للاتصال. الهاتف نفسه يحدّثها كل بضع ثوانٍ. */
data class Sample(val dbm: Int, val frequency: Int, val tx: Int? = null, val rx: Int? = null, val bssid: String? = null)

enum class Six { Absent, Works, Broken }

/** عدّادات الهاتف للحزم المرسلة، من أمر النظام. */
data class Radio(val sent: Long, val retried: Long, val lost: Long, val saved: List<String>) {
    companion object {
        fun parse(text: String?): Radio? {
            fun count(name: String) = Regex("(?m)^$name: (\\d+)").find(text.orEmpty())?.groupValues?.get(1)?.toLongOrNull()
            val saved = Regex("""(?m)^\d+\s+(.+?)\s+\S+\s*$""").findAll(text.orEmpty()).map { it.groupValues[1] }.distinct().toList()
            return Radio(count("successfulTxPackets") ?: return null, count("retriedTxPackets") ?: return null, count("lostTxPackets") ?: 0, saved)
        }

        /** نسبة ما أُعيد إرساله بين قراءتين. عيّنة صغيرة لا تقول شيئًا، والعدّاد يعود إلى الصفر مع كل اتصال. */
        fun retries(from: Radio?, to: Radio?): Int? {
            if (from == null || to == null) return null
            val retried = to.retried - from.retried
            val all = to.sent - from.sent + retried
            return if (retried < 0 || to.sent < from.sent || all < 100) null else (retried * 100 / all).toInt()
        }
    }
}

/** كل ما قيس أو قُرئ. ‏null: لم نستطع معرفته، ولا يُحسب سليمًا أبدًا. */
data class WifiFacts(
    // ---- الاتصال
    val samples: List<Sample> = emptyList(),
    /** لحظات اختفى فيها الاتصال أثناء الفحص. */
    val gaps: Int = 0,
    val maxTx: Int? = null,
    val maxRx: Int? = null,
    /** ثوابت ScanResult.WIFI_STANDARD_*. */
    val standard: Int? = null,
    val ssid: String? = null,
    val open: Boolean? = null,
    val cipher: Cipher? = null,
    val wps: Boolean? = null,
    val hidden: Boolean? = null,
    val phone5: Boolean? = null,
    // ---- الهواء
    val points: List<AccessPoint>? = null,
    val width: Int? = null,
    /** كم من وقت القناة مشغول، كما يعلنه الراوتر. */
    val airBusy: Int? = null,
    val retries: Int? = null,
    val saved: List<String>? = null,
    // ---- الطريق
    val router: Pings? = null,
    val net: Pings? = null,
    /** اتصال TCP، لشبكة تمنع ping. */
    val tcpMs: Int? = null,
    val tcpLoss: Int? = null,
    val routerLoaded: Int? = null,
    val netLoaded: Int? = null,
    val mbps: Double? = null,
    val idleKbps: Int? = null,
    val dnsMs: Int? = null,
    val dnsAsked: Int? = null,
    val dnsLost: Int? = null,
    val publicDnsMs: Int? = null,
    /** اسم خادم DNS الخاص، أو فارغ إن كان تلقائيًا. */
    val privateDns: String? = null,
    /** خادم الأسماء من خوادم الحجب التي اختارها صاحب الهاتف. */
    val shielded: Boolean = false,
    val mtu: Int? = null,
    val six: Six? = null,
    val doubleNat: Boolean? = null,
    val validated: Boolean? = null,
    val portal: Boolean? = null,
    val vpn: Boolean? = null,
    val metered: Boolean? = null,
    /** بالثواني. ‏‎-1: بلا نهاية. */
    val lease: Int? = null,
    val dhcp: String? = null,
    val gateway: String? = null,
    // ---- الهاتف والراوتر
    val drops: Int? = null,
    val uptime: Long? = null,
    val line: Line? = null,
    val saver: Boolean? = null,
    val btAudio: Boolean? = null,
    /** ثوابت PowerManager.THERMAL_STATUS_*. */
    val heat: Int? = null,
    /** إذن الموقع ممنوح والموقع مفتوح. */
    val located: Boolean = true,
    val controlled: Boolean = true,
) {
    val dbm get() = samples.map { it.dbm }.sorted().let { it.getOrNull(it.size / 2) }
    val frequency get() = samples.lastOrNull()?.frequency?.takeIf { it > 0 }
    val five get() = frequency?.let { it > 4_900 }
    val channel get() = frequency?.let(com.khaled.mawja.Channels::of)

    /** آخر سرعة وصل تنخفض والهاتف ساكن، فالحكم على أعلى ما بلغته أثناء القياس. */
    val tx get() = samples.mapNotNull { it.tx }.maxOrNull()
    val rx get() = samples.mapNotNull { it.rx }.maxOrNull()
    val swing get() = if (samples.size < ENOUGH) null else samples.maxOf { it.dbm } - samples.minOf { it.dbm }
    val hops get() = if (samples.size < ENOUGH) null else gaps + samples.zipWithNext().count { (a, b) -> a.frequency != b.frequency || (a.bssid != null && b.bssid != null && a.bssid != b.bssid) }
    val netMs get() = net?.median ?: tcpMs
    val netLoss get() = net?.takeIf { it.times.isNotEmpty() }?.loss ?: tcpLoss?.takeIf { tcpMs != null }

    companion object {
        const val ENOUGH = 8
    }
}
