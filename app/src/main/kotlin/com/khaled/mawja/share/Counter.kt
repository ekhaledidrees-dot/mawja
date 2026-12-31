package com.khaled.mawja.share

import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import com.khaled.mawja.PlanRules
import com.khaled.mawja.Usage
import java.net.Inet4Address
import java.net.Inet6Address
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * بصمة الشبكة بلا إذن الموقع. راوتران من الطراز نفسه بإعدادات المصنع يتشابهان في العنوان والـDNS،
 * ولا يفرّق بينهما إلا عنوان IPv6 المحلي للراوتر إن وُجد.
 */
data class Place(val gateway: String, val prefix: String, val dns: String, val domain: String, val gateway6: String) {
    /** يكفي لنجيب صاحب البيت: غيره لا يملك المفتاح. */
    fun near(other: Place) = gateway == other.gateway && prefix == other.prefix

    /** يلزم للعد. */
    fun same(other: Place) = near(other) && dns == other.dns && domain == other.domain &&
        (gateway6.isEmpty() || other.gateway6.isEmpty() || gateway6 == other.gateway6)

    /** هل العنوان داخل هذه الشبكة؟ */
    fun holds(ip: String): Boolean {
        val length = prefix.substringAfter('/').toInt()
        return mask(ip, length) == prefix
    }

    fun write() = listOf(gateway, prefix, dns, domain, gateway6).joinToString("|") { it.replace('|', ' ').replace('\n', ' ') }

    companion object {
        fun read(line: String): Place? = line.split('|').takeIf { it.size == 5 }?.let { Place(it[0], it[1], it[2], it[3], it[4]) }

        fun of(link: LinkProperties): Place? {
            val address = address(link) ?: return null
            val routes = link.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway }
            val gateway = routes.firstOrNull { it is Inet4Address && !it.isAnyLocalAddress }?.hostAddress ?: return null
            return Place(
                gateway,
                mask(address.address.hostAddress.orEmpty(), address.prefixLength) ?: return null,
                link.dnsServers.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }.sorted().joinToString(","),
                link.domains.orEmpty(),
                routes.firstOrNull { it is Inet6Address }?.hostAddress?.substringBefore('%').orEmpty(),
            )
        }

        fun address(link: LinkProperties) = link.linkAddresses.firstOrNull { it.address is Inet4Address }

        /** "192.168.1.14" و24 تصبح "192.168.1.0/24". */
        fun mask(ip: String, length: Int): String? {
            val parts = ip.split('.').map { it.toIntOrNull()?.takeIf { part -> part in 0..255 } ?: return null }
            if (parts.size != 4 || length !in 1..32) return null
            val number = parts.fold(0L) { all, part -> all shl 8 or part.toLong() } and (0xFFFFFFFFL shl (32 - length))
            return (3 downTo 0).joinToString(".", postfix = "/$length") { "${number shr (it * 8) and 255}" }
        }
    }
}

/** مجموع كل يوم من عدّاد تراكمي، بلا أندرويد، ليُختبر. القراءة المتأخرة لا تضيّع شيئًا: يلحق بها الفرق كله. */
data class Tally(
    /** بداية العد عند أندرويد، ثابتة بين القراءات كي يكون الفرق بينها صحيحًا. */
    val anchor: Long = 0,
    val last: Long = 0,
    val at: Long = 0,
    /** لم يغادر الهاتف البيت منذ آخر قراءة، بقدر ما نعلم. */
    val clean: Boolean = false,
    /** كل ما عُدّ منذ الربط، ولو حُذفت أيامه القديمة. */
    val sum: Long = 0,
    val days: Map<Long, Long> = emptyMap(),
) {
    /**
     * home: هل الشبكة التالية هي البيت. live: كنا نراقب الشبكة منذ آخر قراءة، فإن كانت غير حية نشترط أن نكون في البيت الآن أيضًا.
     * total: البايتات بين وقتين، وnull إن تعذرت القراءة.
     */
    fun step(now: Long, zone: ZoneId, home: Boolean, live: Boolean = true, total: (Long, Long) -> Long?): Tally {
        if (anchor == 0L || now < anchor) return restart(now, home, total)
        val all = total(anchor, now) ?: return copy(clean = clean && home)
        // رجع العدّاد إلى الوراء: ساعة تغيّرت أو سجل مُسح. نبدأ من هنا ولا نضيف شيئًا.
        if (all < last) return restart(now, home, total)
        val next = copy(last = all, at = now, clean = home)
        val counted = if (clean && (live || home)) next.add(all - last, split(now, zone, all, total), day(now, zone)) else next
        return if (now - anchor < REST) counted else counted.restart(now, home, total)
    }

    private fun add(bytes: Long, parts: Map<Long, Long>, today: Long): Tally {
        val merged = (days.keys + parts.keys).associateWith { (days[it] ?: 0) + (parts[it] ?: 0) }
        return copy(sum = sum + bytes, days = merged.filter { it.key > today - KEEP && it.key <= today + 1 && it.value > 0 })
    }

    /** هاتف نام قبل منتصف الليل واستيقظ بعده: لكل يوم حصته. */
    private fun split(now: Long, zone: ZoneId, all: Long, total: (Long, Long) -> Long?): Map<Long, Long> {
        val today = day(now, zone)
        val parts = HashMap<Long, Long>()
        var from = last
        for (date in maxOf(day(at, zone), today - KEEP)..<today) {
            val upTo = (total(anchor, PlanRules.midnight(LocalDate.ofEpochDay(date + 1), zone)) ?: from).coerceIn(from, all)
            parts[date] = upTo - from
            from = upTo
        }
        parts[today] = all - from
        return parts
    }

    private fun restart(now: Long, home: Boolean, total: (Long, Long) -> Long?): Tally {
        // على رأس ساعتين: أندرويد يجمع في خانات، وبداية في وسط خانة تعطي مجموعًا يتغير وحده.
        val start = now - now % STEP
        val base = total(start, now) ?: return copy(anchor = 0, clean = false)
        return copy(anchor = start, last = base, at = now, clean = home)
    }

    fun write() = "$anchor;$last;$at;$clean;$sum;" + days.entries.joinToString(",") { "${it.key}:${it.value}" }

    companion object {
        const val KEEP = 70
        private const val STEP = 7_200_000L
        private const val REST = 3 * 86_400_000L

        private fun day(at: Long, zone: ZoneId) = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toEpochDay()

        fun read(line: String): Tally? = runCatching {
            val parts = line.split(';')
            val days = parts[5].split(',').filter(String::isNotEmpty).associate { it.substringBefore(':').toLong() to it.substringAfter(':').toLong() }
            Tally(parts[0].toLong(), parts[1].toLong(), parts[2].toLong(), parts[3] == "true", parts[4].toLong(), days)
        }.getOrNull()
    }
}

/** الحد كما وصل من صاحب البيت. mark: مجموعنا لحظة وصوله، فنكمل العد وحدنا بعدها. */
data class Quota(val limit: Long, val used: Long, val mark: Long, val told: Int = 0) {
    fun now(sum: Long) = used + (sum - mark).coerceAtLeast(0)

    fun left(sum: Long) = (limit - now(sum)).coerceAtLeast(0)

    /** 0: لا شيء. 1: بلغ 80%. 2: انتهى. */
    fun level(sum: Long) = when {
        now(sum) >= limit -> 2
        now(sum) >= limit / 10 * 8 -> 1
        else -> 0
    }

    /** ينبّه مرة لكل درجة، ومن جديد مع حد جديد أو شهر جديد. */
    fun told(sum: Long) = copy(told = if (now(sum) < limit / 2) 0 else maxOf(told, level(sum)))

    fun write() = "$limit;$used;$mark;$told"

    companion object {
        fun of(notice: Notice?, old: Quota?, sum: Long): Quota? =
            notice?.let { Quota(it.limit, it.used, sum, if (old?.limit == it.limit) old.told else 0) }

        fun read(line: String): Quota? {
            val parts = line.split(';').map { it.toLongOrNull() ?: return null }
            return if (parts.size == 4) Quota(parts[0], parts[1], parts[2], parts[3].toInt()) else null
        }
    }
}

/** كل ما يتذكره الهاتف المشارك. key: مشفّر بمفتاح هذا الهاتف. */
data class Saved(
    val on: Boolean = false,
    val id: String = "",
    val port: Int = 0,
    val home: Place? = null,
    val owner: String = "",
    val key: String = "",
    val tally: Tally = Tally(),
    val quota: Quota? = null,
) {
    fun write() = listOf("1", "$on", id, "$port", home?.write().orEmpty(), owner, key, tally.write(), quota?.write().orEmpty()).joinToString("\n")

    companion object {
        fun read(text: String): Saved? = text.split('\n').takeIf { it.size == 9 && it[0] == "1" }?.let {
            Saved(it[1] == "true", it[2], it[3].toIntOrNull() ?: 0, Place.read(it[4]), it[5], it[6], Tally.read(it[7]) ?: Tally(), Quota.read(it[8]))
        }
    }
}

/** عدّاد الواي فاي عند أندرويد نفسه: للجهاز كله، بلا أسماء تطبيقات. */
class Counter(context: Context) {
    private val stats = context.getSystemService(NetworkStatsManager::class.java)
    private val usage = Usage(context)

    val allowed get() = usage.allowed

    fun total(start: Long, end: Long): Long? {
        if (end <= start) return 0
        @Suppress("DEPRECATION") val type = ConnectivityManager.TYPE_WIFI
        return runCatching { stats.querySummaryForDevice(type, null, start, end) }.getOrNull()?.let { it.rxBytes + it.txBytes }
    }
}
