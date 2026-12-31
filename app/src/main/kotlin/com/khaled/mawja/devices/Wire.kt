package com.khaled.mawja.devices

import java.net.InetAddress
import java.net.URI
import java.net.URL

/** ما يصل من الشبكة قد يكتبه جهاز خبيث: كل قراءة هنا محدودة الطول ولا ترمي استثناء. */
internal object Wire {
    const val PTR = 12
    private const val A = 1
    private const val TXT = 16
    private const val SRV = 33
    private const val MAX_RECORDS = 200
    private const val MAX_NAME = 255

    // ---- mDNS ----

    class Record(val name: String, val type: Int, val target: String? = null, val text: Map<String, String> = emptyMap(), val ip: String? = null)

    /** سؤال PTR عن كل خدمة، مثل "_ipp._tcp.local". */
    fun question(services: Collection<String>): ByteArray {
        val body = services.flatMap { name ->
            name.split('.').flatMap { label -> label.toByteArray().let { listOf(it.size.toByte()) + it.toList() } } + byteArrayOf(0, 0, PTR.toByte(), 0, 1).toList()
        }
        return byteArrayOf(0, 0, 0, 0, 0, services.size.toByte(), 0, 0, 0, 0, 0, 0) + body.toByteArray()
    }

    fun records(data: ByteArray, length: Int = data.size): List<Record> {
        val end = length.coerceIn(0, data.size)
        // الجواب وحده: السؤال الذي أرسله جهاز آخر ليس دليلًا على شيء.
        if (end < 12 || data[2].toInt() and 0x80 == 0) return emptyList()
        var at = 12
        repeat(short(data, 4)) { at = (name(data, end, at) ?: return emptyList()).second + 4 }
        val count = (short(data, 6) + short(data, 8) + short(data, 10)).coerceAtMost(MAX_RECORDS)
        return buildList {
            repeat(count) {
                val (owner, next) = name(data, end, at) ?: return@buildList
                if (next + 10 > end) return@buildList
                val from = next + 10
                val to = from + short(data, next + 8)
                if (to > end) return@buildList
                when (val type = short(data, next)) {
                    PTR -> name(data, end, from)?.let { add(Record(owner, type, target = it.first)) }
                    SRV -> name(data, end, from + 6)?.let { add(Record(owner, type, target = it.first)) }
                    TXT -> add(Record(owner, type, text = pairs(data, from, to)))
                    A -> if (to - from == 4) add(Record(owner, type, ip = (from until to).joinToString(".") { "${byte(data, it)}" }))
                }
                at = to
            }
        }
    }

    /** الاسم وموضع ما بعده. المؤشر يرجع إلى الوراء دائمًا، فلا تتكون حلقة. */
    private fun name(data: ByteArray, end: Int, start: Int): Pair<String, Int>? {
        val out = StringBuilder()
        var at = start
        var after = -1
        var floor = start
        while (at in 0 until end) {
            val size = byte(data, at)
            when {
                size == 0 -> return out.toString() to (if (after >= 0) after else at + 1)
                size >= 0xC0 -> {
                    if (at + 1 >= end) return null
                    val target = (size and 0x3F shl 8) or byte(data, at + 1)
                    if (target >= floor) return null
                    if (after < 0) after = at + 2
                    floor = target
                    at = target
                }
                size >= 0x40 || at + 1 + size > end || out.length + size > MAX_NAME -> return null
                else -> {
                    if (out.isNotEmpty()) out.append('.')
                    out.append(String(data, at + 1, size, Charsets.UTF_8))
                    at += 1 + size
                }
            }
        }
        return null
    }

    private fun pairs(data: ByteArray, from: Int, to: Int): Map<String, String> = buildMap {
        var at = from
        while (at < to) {
            val size = byte(data, at)
            if (at + 1 + size > to) break
            val entry = String(data, at + 1, size, Charsets.UTF_8)
            if ('=' in entry) putIfAbsent(entry.substringBefore('=').lowercase(), entry.substringAfter('='))
            at += 1 + size
        }
    }

    private val service = Regex("""(?:^|\.)(_[A-Za-z0-9-]{1,30})\._(?:tcp|udp)(?:\.|$)""")

    /** "_ipp" من "HP LaserJet._ipp._tcp.local". */
    fun serviceOf(name: String): String? = service.find(name)?.groupValues?.get(1)?.lowercase()

    /** قرائن حزمة واحدة من هذا العنوان. null: الحزمة تتكلم عن جهاز آخر، مثل راوتر يعيد بث غيره. */
    fun hints(records: List<Record>, sender: String): Hints? {
        val addresses = records.mapNotNull(Record::ip)
        if (addresses.isNotEmpty() && sender !in addresses) return null
        val offered = records.mapNotNull { if (it.type == PTR) serviceOf(it.name)?.takeIf { type -> type != "_dns-sd" } ?: it.target?.let(::serviceOf) else serviceOf(it.name) }
        // md في _raop قائمة أرقام لا اسم طراز.
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { key ->
            records.firstNotNullOfOrNull { record -> record.text[key]?.takeIf { value -> value.any(Char::isLetter) }?.let(::clean) }
        }
        val instances = records.filter { it.type == PTR && !it.name.startsWith("_services.") }.mapNotNull { it.target }
            .filter { serviceOf(it) != null }.map { it.substringBefore("._").substringAfter('@').substringBefore(" [") }
        val hosts = records.filter { it.type == SRV }.mapNotNull { it.target?.substringBefore(".local") }
        return Hints(
            name = text("fn") ?: (instances + hosts).firstNotNullOfOrNull { name -> clean(name)?.takeUnless(machine::matches) },
            services = offered.toSet(),
            model = text("model", "am", "ty", "md"),
            maker = text("manufacturer", "usb_mfg"),
        )
    }

    /** معرّف طويل لا يقول للمستخدم شيئًا. */
    private val machine = Regex("[0-9a-fA-F]{8,}(?:-[0-9a-fA-F]{4,})*|[0-9a-fA-F]{12}.*")

    // ---- NetBIOS ----

    /** "أعطني أسماءك": الاسم "*" بترميز NetBIOS. */
    val nameQuestion: ByteArray = byteArrayOf(0x4D, 0x57, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0x20) +
        "CK${"A".repeat(30)}".toByteArray() + byteArrayOf(0, 0, 0x21, 0, 1)

    fun netbiosName(data: ByteArray, length: Int = data.size): String? {
        val end = length.coerceIn(0, data.size)
        if (end < 12 || data[2].toInt() and 0x80 == 0 || short(data, 6) == 0) return null
        var at = 12
        repeat(short(data, 4)) { at = (name(data, end, at) ?: return null).second + 4 }
        val body = (name(data, end, at) ?: return null).second
        if (body + 11 > end || short(data, body) != 0x21) return null
        for (index in 0 until byte(data, body + 10)) {
            val entry = body + 11 + index * 18
            if (entry + 18 > end) return null
            val group = byte(data, entry + 16) and 0x80 != 0
            if (!group && byte(data, entry + 15) == 0) return clean(String(data, entry, 15, Charsets.US_ASCII))
        }
        return null
    }

    // ---- UPnP ----

    /** يُبنى الرابط من عنوان المرسل نفسه: جهاز يدلّنا على خادم آخر لا نتبعه. */
    fun location(reply: String, sender: String): URL? {
        val text = reply.take(4_096).lineSequence().firstOrNull { it.startsWith("location:", ignoreCase = true) }?.substringAfter(':')?.trim() ?: return null
        val uri = runCatching { URI(text) }.getOrNull() ?: return null
        if (!uri.scheme.equals("http", ignoreCase = true) || uri.host != sender || uri.rawUserInfo != null) return null
        if (uri.port != -1 && uri.port !in 1..65_535) return null
        val path = uri.rawPath?.takeIf { it.startsWith("/") } ?: "/"
        return URL("http", sender, uri.port, path + uri.rawQuery?.let { "?$it" }.orEmpty())
    }

    /** أول ورود لكل حقل يخص الجهاز نفسه، وما بعده أجزاؤه. لا محلّل XML، فلا كيانات خارجية. */
    fun description(xml: String): Hints {
        fun field(tag: String) = Regex("<$tag>([^<]{1,200})</$tag>").find(xml)?.groupValues?.get(1)?.let { clean(entities(it)) }
        val kind = Regex("""<deviceType>[^<]{0,80}:device:(\w{1,40})\b""").find(xml)?.groupValues?.get(1)
        return Hints(field("friendlyName"), setOfNotNull(kind?.let { "upnp:${it.lowercase()}" }), field("modelName"), field("manufacturer"))
    }

    private fun entities(text: String) = text.replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    // ---- جدول الجيران ----

    private val neighbour = Regex("""(\d{1,3}(?:\.\d{1,3}){3}) dev \S+ lladdr ([0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5})\b(.*)""")

    /** ناتج `ip neigh show`: من لم يجب يبقى سطره بحالة FAILED أو INCOMPLETE. */
    fun neighbours(text: String): Map<String, String> = text.lineSequence().take(2_000).mapNotNull { line ->
        val (ip, mac, state) = neighbour.matchEntire(line.trim().take(300))?.destructured ?: return@mapNotNull null
        if ("FAILED" in state || "INCOMPLETE" in state || Mac.digits(mac) == null) null else ip to mac.lowercase()
    }.toMap()

    // ---- العناوين ----

    /** جيران هذا الهاتف: عناوين منزلية فقط، داخل شبكته، و254 على الأكثر. الشبكة الأوسع نأخذ منها ما حول الهاتف. */
    fun hosts(myIp: String, prefix: Int, gateway: String): List<String> {
        val mine = number(myIp)?.takeIf(::home) ?: return emptyList()
        if (prefix !in 8..30) return emptyList()
        fun mask(bits: Int) = (0xFFFFFFFFL shl (32 - bits)) and 0xFFFFFFFFL
        val bits = prefix.coerceAtLeast(24)
        val first = mine and mask(bits)
        val near = (first + 1 until first + (1L shl (32 - bits)) - 1).filter(::home)
        val router = number(gateway)?.takeIf { home(it) && it and mask(prefix) == mine and mask(prefix) }
        return (listOfNotNull(router) + near).distinct().take(254).map(::dotted)
    }

    fun number(ip: String): Long? {
        val parts = ip.split('.')
        if (parts.size != 4 || parts.any { it.length !in 1..3 || !it.all { digit -> digit in '0'..'9' } || it.toInt() > 255 }) return null
        return parts.fold(0L) { sum, part -> sum * 256 + part.toLong() }
    }

    fun address(ip: String): InetAddress = InetAddress.getByAddress(ip.split('.').map { it.toInt().toByte() }.toByteArray())

    private fun dotted(number: Long) = listOf(24, 16, 8, 0).joinToString(".") { "${number shr it and 255L}" }

    private fun home(ip: Long) = ip shr 24 == 10L || ip shr 20 == 0xAC1L || ip shr 16 == 0xC0A8L

    private fun byte(data: ByteArray, at: Int) = data[at].toInt() and 255
    private fun short(data: ByteArray, at: Int) = (byte(data, at) shl 8) or byte(data, at + 1)
}

/** اسم يصلح للعرض: بلا رموز تحكم ولا رموز اتجاه تقلب السطر العربي، وأربعون حرفًا على الأكثر. */
internal fun clean(text: String?): String? {
    val shown = text.orEmpty().take(400).filter { char ->
        when (Character.getType(char).toByte()) {
            Character.FORMAT, Character.PRIVATE_USE, Character.UNASSIGNED -> false
            Character.CONTROL, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> char == '\t' || char == '\n'
            else -> char != '\uFFFD'
        }
    }.replace(Regex("\\s+"), " ").trim().take(40)
    // لا نقطع رمزًا تعبيريًا من نصفه.
    return (if (shown.lastOrNull()?.isHighSurrogate() == true) shown.dropLast(1) else shown).trim().ifEmpty { null }
}
