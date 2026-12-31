package com.khaled.mawja.router

import android.net.Network
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

/** خوادم أسماء تحجب المواقع الإباحية. تُكتب في الراوتر فيأخذها كل جهاز يتصل به. */
object FamilyNames {
    private val PAIRS = listOf(
        listOf("185.228.168.168", "185.228.169.168"), // CleanBrowsing Family
        listOf("1.1.1.3", "1.0.0.3"), // Cloudflare for Families
        listOf("94.140.14.15", "94.140.15.16"), // AdGuard Family
    )

    /** كل الخوادم يجب أن تحجب: خادم عادي بينها يفتح الباب عند أول تأخر. */
    fun covers(servers: List<String>) = servers.isNotEmpty() && servers.all { it in PAIRS.flatten() }

    /** أول خادم يجيب من هذا الخط ويحجب فعلًا. null: لا أحد. */
    fun pick(network: Network?): List<String>? = PAIRS.firstOrNull { pair ->
        ask(pair[0], "wikipedia.org", network) == true && ask(pair[0], "pornhub.com", network) == false
    }

    /** true: أعطى عنوانًا حقيقيًا. false: حجب. null: لم يجب. */
    private fun ask(server: String, name: String, network: Network?): Boolean? {
        repeat(2) {
            runCatching {
                DatagramSocket().use { socket ->
                    network?.bindSocket(socket)
                    socket.soTimeout = 3_000
                    val question = question(name)
                    socket.send(DatagramPacket(question, question.size, InetAddress.getByName(server), 53))
                    val reply = DatagramPacket(ByteArray(1_500), 1_500)
                    socket.receive(reply)
                    if (reply.data[0] == question[0] && reply.data[1] == question[1]) return opens(reply.data, reply.length, question.size)
                }
            }
        }
        return null
    }

    fun question(name: String, id: Int = (1..60_000).random()): ByteArray {
        val labels = name.split('.').flatMap { listOf(it.length.toByte()) + it.toByteArray().toList() }
        return byteArrayOf((id shr 8).toByte(), id.toByte(), 1, 0, 0, 1, 0, 0, 0, 0, 0, 0) + labels.toByteArray() + byteArrayOf(0, 0, 1, 0, 1)
    }

    /** يقرأ أول عنوان في الجواب. رفض الاسم، أو العنوان الفارغ، أو صفحة الحجب: محجوب. */
    fun opens(data: ByteArray, length: Int, start: Int): Boolean {
        val count = (data[6].toInt() and 255 shl 8) or (data[7].toInt() and 255)
        var at = start
        repeat(count) {
            // الاسم: مؤشر من بايتين، أو كلمات تنتهي بصفر.
            while (at < length) {
                val size = data[at].toInt() and 255
                if (size >= 192) { at += 2; break }
                at += size + 1
                if (size == 0) break
            }
            if (at + 10 > length) return false
            val type = (data[at].toInt() and 255 shl 8) or (data[at + 1].toInt() and 255)
            val size = (data[at + 8].toInt() and 255 shl 8) or (data[at + 9].toInt() and 255)
            at += 10
            if (type == 1 && size == 4 && at + 4 <= length) {
                return com.khaled.mawja.Guard.real(InetAddress.getByAddress(data.copyOfRange(at, at + 4)))
            }
            at += size
        }
        return false
    }
}
