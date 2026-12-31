package com.khaled.mawja.devices

import android.content.Context
import android.net.Network
import android.os.Build
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class Found(val ip: String, val mac: String?, val hints: Hints)

/** يسأل أجهزة البيت عن نفسها داخل الشبكة وحدها، ويضم هذا الهاتف إلى القائمة. لا يخرج شيء إلى الإنترنت. */
class LanScan(context: Context) {
    private val app = context.applicationContext

    /** neighbours: ناتج `ip neigh show` حين يملك التطبيق صلاحية الأوامر، وبدونه لا يعطي أندرويد عنوان MAC. */
    suspend fun run(network: Network?, gateway: String, myIp: String, prefix: Int, neighbours: suspend () -> String?): List<Found> {
        val hosts = Wire.hosts(myIp, prefix, gateway) - myIp
        if (hosts.isEmpty()) return emptyList()
        val others = withContext(Dispatchers.IO.limitedParallelism(80)) { Sweep(network, hosts.toSet(), gateway).run(neighbours) }
        return (others + Found(myIp, null, me())).sortedBy { Wire.number(it.ip) }
    }

    private fun me() = Hints(
        name = clean(runCatching { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()),
        services = setOf(if (app.resources.configuration.smallestScreenWidthDp >= 600) Hints.THIS_TABLET else Hints.THIS_PHONE),
        model = Build.MODEL,
        maker = Build.MANUFACTURER.replaceFirstChar(Char::uppercase),
    )
}

private class Sweep(private val network: Network?, private val targets: Set<String>, private val gateway: String) {
    private val deadline = now() + 7_000
    private val alive = ConcurrentHashMap.newKeySet<String>()
    private val pages = ConcurrentHashMap.newKeySet<URL>()

    private class Note(val rank: Int, val hints: Hints)
    private val notes = ConcurrentHashMap<String, ConcurrentLinkedQueue<Note>>()

    suspend fun run(neighbours: suspend () -> String?): List<Found> {
        coroutineScope {
            launch { quiet { ping() } }
            launch { quiet { netbios() } }
            launch { quiet { mdns() } }
            launch { quiet { ssdp() } }
            // الآيفون يفتح هذا المنفذ حتى وهو نائم ولا يجيب غيره أحيانًا.
            targets.forEach { ip -> launch { knock(ip, 62078) } }
        }
        // تطبيق VPN قد يجيب بنفسه عن كل عنوان، فيبدو البيت ممتلئًا بأجهزة وهمية.
        val ghosts = targets.size > 30 && alive.size > targets.size / 2
        if (ghosts) {
            alive.clear()
            notes.clear()
            pages.clear()
        }
        // بعد الإيقاظ لا قبله: عندها يعرف النظام من أجاب ومن غاب.
        val macs = try {
            withTimeoutOrNull(1_500) { neighbours() }?.let(Wire::neighbours).orEmpty().filterKeys { it in targets }
        } catch (_: Exception) {
            // مهلة الأمر نفسه إلغاء أيضًا، فلا نوقف الفحص إلا إن أُلغي هو.
            currentCoroutineContext().ensureActive()
            emptyMap()
        }
        val found = alive + notes.keys + macs.keys + targets.filter { it == gateway }
        coroutineScope {
            pages.take(64).forEach { page -> launch { quiet { note(page.host, 1, Wire.description(fetch(page))) } } }
            if (!ghosts) PORTS.forEach { port -> found.forEach { ip -> launch { knock(ip, port) } } }
        }
        return found.map { ip ->
            val hints = notes[ip].orEmpty().sortedBy(Note::rank).fold(Hints()) { all, note -> all + note.hints }
            Found(ip, macs[ip], if (ip == gateway) hints.copy(services = hints.services + Hints.GATEWAY) else hints)
        }
    }

    private operator fun Hints.plus(more: Hints) = Hints(
        name ?: more.name, services + more.services.take(40), model ?: more.model, maker ?: more.maker, ports + more.ports,
    )

    private fun note(ip: String, rank: Int, hints: Hints) {
        // السقف لكل جهاز وحده: من يغرقنا بالأجوبة لا يحجب غيره.
        val mine = notes.getOrPut(ip) { ConcurrentLinkedQueue() }
        if (mine.size < 100) mine += Note(rank, hints)
    }

    /** مقبس ICMP واحد لكل البيت. أندرويد يسمح به بلا إذن، وهو ما يستعمله isReachable. */
    private fun ping() {
        val socket = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP)
        try {
            quiet { network?.bindSocket(socket) }
            val echo = byteArrayOf(8, 0, 0, 0, 0, 0, 0, 1) + ByteArray(24)
            val reply = ByteArray(256)
            repeat(2) {
                each(targets - alive) { Os.sendto(socket, echo, 0, echo.size, 0, Wire.address(it), 0) }
                val until = now() + ROUND
                while (now() < until) {
                    val waiting = StructPollfd().apply { fd = socket; events = OsConstants.POLLIN.toShort() }
                    if (Os.poll(arrayOf(waiting), (until - now()).toInt().coerceAtLeast(1)) == 0) break
                    val from = InetSocketAddress(0)
                    if (Os.recvfrom(socket, reply, 0, reply.size, 0, from) < 8 || reply[0].toInt() != 0) continue
                    from.address?.hostAddress?.takeIf(targets::contains)?.let(alive::add)
                }
            }
        } finally {
            Os.close(socket)
        }
    }

    /** سؤال الاسم لكل عنوان: يعطي اسم أجهزة ويندوز، وهو نفسه الحزمة التي توقظ الباقين. */
    private fun netbios() = udp { socket ->
        val named = mutableSetOf<String>()
        repeat(2) {
            each(targets - named) { socket.send(Wire.nameQuestion, it, 137) }
            socket.listen { ip, data ->
                named += ip
                note(ip, 2, Hints(name = Wire.netbiosName(data)))
            }
        }
    }

    /** نسأل من منفذ عادي فيعود الجواب إلينا وحدنا (RFC 6762 §6.7)، فلا حاجة إلى قفل البث المتعدد ولا إذنه. */
    private fun mdns() = udp { socket ->
        val types = LinkedHashSet(SERVICES)
        fun answer(ip: String, data: ByteArray) {
            val records = Wire.records(data)
            records.filter { it.name.startsWith("_services.") }.mapNotNullTo(types) { it.target?.takeIf(TYPE::matches) }
            Wire.hints(records, ip)?.let { note(ip, 0, it) }
        }
        socket.send(Wire.question(listOf("_services._dns-sd._udp.local") + SERVICES), MDNS, 5353)
        socket.listen(::answer)
        // بعض الأجهزة الصغيرة تقرأ أول سؤال في الحزمة فقط، فنسأل ثانية كل خدمة وحدها.
        types.take(40).forEach { quiet { socket.send(Wire.question(listOf(it)), MDNS, 5353) } }
        socket.listen(::answer)
    }

    private fun ssdp() = udp { socket ->
        val search = "M-SEARCH * HTTP/1.1\r\nHOST: $SSDP:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 1\r\nST: ssdp:all\r\n\r\n".toByteArray()
        repeat(2) {
            quiet { socket.send(search, SSDP, 1900) }
            socket.listen { ip, data ->
                alive += ip
                Wire.location(String(data, Charsets.UTF_8), ip)?.takeIf { page -> pages.count { it.host == ip } < 2 }?.let(pages::add)
            }
        }
    }

    /** رفض الاتصال جواب أيضًا: الجهاز موجود والمنفذ مغلق. */
    private fun knock(ip: String, port: Int) {
        if (now() > deadline) return
        try {
            tcp(ip, port, 300).close()
            alive += ip
            note(ip, 3, Hints(ports = setOf(port)))
        } catch (e: ConnectException) {
            if (e.message.orEmpty().contains("refused", ignoreCase = true)) alive += ip
        } catch (_: Exception) {
        }
    }

    /** طلب بسيط على مقبس نملكه: لا تحويل إلى خادم آخر، ولا وسيط، والمهلة للصفحة كلها. */
    private fun fetch(page: URL): String {
        val until = minOf(deadline, now() + 1_500)
        return tcp(page.host, if (page.port == -1) 80 else page.port, 800).use { socket ->
            socket.getOutputStream().write("GET ${page.file} HTTP/1.1\r\nHost: ${page.authority}\r\nConnection: close\r\n\r\n".toByteArray())
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            try {
                while (out.size() < PAGE && now() < until) {
                    socket.soTimeout = (until - now()).toInt().coerceAtLeast(1)
                    val count = socket.getInputStream().read(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, minOf(count, PAGE - out.size()))
                }
            } catch (_: IOException) {
                // ما وصل قبل الانقطاع يكفي.
            }
            out.toString("UTF-8")
        }
    }

    // ---- المقابس: على شبكة الواي فاي نفسها، فإن رفض النظام الربط فبدونه ----

    private fun tcp(ip: String, port: Int, timeout: Int): Socket {
        val socket = Socket()
        try {
            quiet { network?.bindSocket(socket) }
            socket.connect(InetSocketAddress(Wire.address(ip), port), timeout)
            return socket
        } catch (e: Exception) {
            quiet { socket.close() }
            throw e
        }
    }

    private fun udp(block: (DatagramSocket) -> Unit) = DatagramSocket().use { socket ->
        quiet { network?.bindSocket(socket) }
        block(socket)
    }

    private fun DatagramSocket.send(data: ByteArray, ip: String, port: Int) = send(DatagramPacket(data, data.size, Wire.address(ip), port))

    private fun DatagramSocket.listen(each: (ip: String, data: ByteArray) -> Unit) {
        val until = now() + ROUND
        val buffer = ByteArray(9_000)
        while (true) {
            val left = until - now()
            if (left <= 0) return
            soTimeout = left.toInt()
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                receive(packet)
            } catch (_: IOException) {
                return
            }
            val ip = packet.address?.hostAddress ?: continue
            if (ip in targets) quiet { each(ip, buffer.copyOf(packet.length)) }
        }
    }

    /** دفعات صغيرة: إرسال مئات الحزم معًا يُسقط بعضها قبل أن تخرج من الهاتف. */
    private fun each(hosts: Collection<String>, send: (String) -> Unit) = hosts.chunked(32).forEach { some ->
        some.forEach { quiet { send(it) } }
        Thread.sleep(10)
    }

    private inline fun quiet(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
        }
    }

    private fun now() = System.nanoTime() / 1_000_000

    private companion object {
        const val MDNS = "224.0.0.251"
        const val SSDP = "239.255.255.250"
        const val ROUND = 1_200
        const val PAGE = 64 * 1024
        val PORTS = listOf(8009, 8008, 9100, 631, 554, 445, 3389, 7000, 8001, 8002, 3000, 3001)
        val TYPE = Regex("""_[A-Za-z0-9-]{1,30}\._(?:tcp|udp)\.local""")
        val SERVICES = listOf(
            "_airplay", "_raop", "_googlecast", "_androidtvremote2", "_amzn-wplay", "_companion-link", "_apple-mobdev2", "_ipp", "_printer",
            "_pdl-datastream", "_smb", "_workstation", "_hap", "_spotify-connect", "_sonos",
        ).map { "$it._tcp.local" }
    }
}
