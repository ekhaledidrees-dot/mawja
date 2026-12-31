package com.khaled.mawja.share

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** ما يرسله صاحب البيت ليعرف صاحب الهاتف كم بقي له. بالبايت. */
data class Notice(val limit: Long, val used: Long)

/** كل ما يخرج من الهاتف: اسمه ومجموع كل يوم. days: رقم يوم التقويم ثم البايتات. */
data class Shared(
    val id: String, val name: String, val ip: String, val days: Map<Long, Long>,
    /** false: سُحب إذن قراءة الاستهلاك من ذلك الهاتف، فعدّاده واقف. */
    val counting: Boolean = true,
    val port: Int = 0,
)

/** رسائل قصيرة بطول معلن، والأطول من الحد تُرفض قبل حجز ذاكرة لها. */
class Link(input: InputStream, output: OutputStream) {
    private val input = DataInputStream(input)
    private val output = DataOutputStream(output)

    fun send(message: ByteArray) {
        require(message.size <= MAX)
        // دفعة واحدة، فلا ينتظر الطرف الآخر حزمة ثانية.
        output.write(byteArrayOf((message.size shr 8).toByte(), message.size.toByte()) + message)
        output.flush()
    }

    fun receive(): ByteArray {
        val size = input.readUnsignedShort()
        if (size > MAX) throw IOException("too long")
        return ByteArray(size).also(input::readFully)
    }

    companion object {
        const val MAX = 4096
    }
}

/** الهاتف الذي يشارك عدّاده، كما يراه البروتوكول. */
interface Host {
    val id: String
    val name: String

    /** null: الربط مغلق الآن. */
    fun code(): String?
    fun wrong()
    fun paired(owner: String, key: ByteArray)
    fun key(): ByteArray?
    fun answer(notice: Notice?): Shared
}

/**
 * الربط: SPEKE، أي Diffie-Hellman أساسه مشتق من الرمز، فلا يفيد التنصت ولا انتحال الهاتف إلا بتخمين واحد لكل محاولة.
 * لم نستعمل مكتبة SPAKE2 الموجودة: مفاتيحها من rand() بلا بذرة، فتتكرر في كل تشغيل ويُستخرج الرمز بلا اتصال.
 */
object Protocol {
    private val MAGIC = "MWJ1".toByteArray()
    private const val PAIR: Byte = 1
    private const val READ: Byte = 2
    private val REFUSED = ByteArray(0)
    private val random = SecureRandom()

    /** طرف الهاتف المشارك: محادثة واحدة. */
    fun serve(link: Link, host: Host) {
        val hello = link.receive()
        if (hello.size <= MAGIC.size || !hello.copyOf(MAGIC.size).contentEquals(MAGIC)) return
        val body = hello.copyOfRange(MAGIC.size + 1, hello.size)
        when (hello[MAGIC.size]) {
            PAIR -> accept(link, host, body)
            READ -> report(link, host, body)
        }
    }

    private fun accept(link: Link, host: Host, theirs: ByteArray) {
        val code = host.code() ?: return link.send(REFUSED)
        val pake = Pake(code, host.id)
        val keys = pake.finish(theirs, owner = false) ?: return link.send(REFUSED)
        link.send(pake.message)
        val proof = link.receive()
        val key = bytes(32)
        // القفل يمنع محاولات متوازية تخمّن الرمز نفسه قبل أن تُحسب الخاطئة.
        synchronized(host) {
            if (host.code() != code) return link.send(REFUSED)
            if (proof.size < 32 || !MessageDigest.isEqual(proof.copyOf(32), keys("owner proof"))) {
                host.wrong()
                return link.send(REFUSED)
            }
        }
        val owner = tidy(String(open(keys("owner name"), proof.copyOfRange(32, proof.size))))
        link.send(keys("phone proof") + seal(keys("phone key"), key + tidy(host.name).toByteArray()))
        if (!MessageDigest.isEqual(link.receive(), keys("done"))) return
        synchronized(host) { if (host.code() == code) host.paired(owner, key) }
    }

    /** طرف صاحب البيت. null: رمز خاطئ أو الربط مغلق. الناتج: اسم الهاتف والمفتاح. */
    fun pair(link: Link, id: String, code: String, myName: String): Pair<String, ByteArray>? {
        val pake = Pake(code, id)
        link.send(MAGIC + PAIR + pake.message)
        val keys = pake.finish(link.receive(), owner = true) ?: return null
        link.send(keys("owner proof") + seal(keys("owner name"), tidy(myName).toByteArray()))
        val answer = link.receive()
        if (answer.size < 32 || !MessageDigest.isEqual(answer.copyOf(32), keys("phone proof"))) return null
        val secret = open(keys("phone key"), answer.copyOfRange(32, answer.size))
        link.send(keys("done"))
        return tidy(String(secret, 32, secret.size - 32)) to secret.copyOf(32)
    }

    private fun report(link: Link, host: Host, theirs: ByteArray) {
        val key = host.key()
        if (key == null || theirs.size != NONCE) return link.send(REFUSED)
        val mine = bytes(NONCE)
        link.send(mine)
        // فك التشفير نفسه هو إثبات الهوية: المفتاح مشتق من سر الربط ومن رقمي هذه المحادثة، فلا تنفع إعادة رسالة قديمة.
        val notice = readNotice(open(mac(key, "owner", theirs, mine), link.receive()))
        link.send(seal(mac(key, "phone", theirs, mine), write(host.answer(notice))))
    }

    /** null: الهاتف لم يعد مرتبطًا. */
    fun read(link: Link, id: String, key: ByteArray, notice: Notice?): Shared? {
        val mine = bytes(NONCE)
        link.send(MAGIC + READ + mine)
        val theirs = link.receive()
        if (theirs.size != NONCE) return null
        link.send(seal(mac(key, "owner", mine, theirs), write(notice)))
        return readShared(id, open(mac(key, "phone", mine, theirs), link.receive()))
    }

    private fun write(notice: Notice?) = pack { if (notice != null) { writeLong(notice.limit); writeLong(notice.used) } }

    private fun readNotice(data: ByteArray): Notice? = if (data.isEmpty()) null else unpack(data) {
        Notice(readLong(), readLong()).takeIf { it.limit > 0 && it.used >= 0 }
    }

    private fun write(shared: Shared) = pack {
        writeUTF(tidy(shared.name))
        writeBoolean(shared.counting)
        val days = shared.days.entries.sortedByDescending { it.key }.take(Tally.KEEP)
        writeShort(days.size)
        days.forEach { writeInt(it.key.toInt()); writeLong(it.value) }
    }

    private fun readShared(id: String, data: ByteArray) = unpack(data) {
        val name = tidy(readUTF())
        val counting = readBoolean()
        val days = List(readUnsignedShort()) { readInt().toLong() to readLong() }.filter { it.second >= 0 }.toMap()
        Shared(id, name, "", days, counting)
    }

    private fun pack(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun <T> unpack(data: ByteArray, read: DataInputStream.() -> T) = DataInputStream(ByteArrayInputStream(data)).run(read)

    /** اسم من جهاز آخر سيُعرض عندنا: بلا أسطر ولا محارف تقلب الاتجاه. */
    fun tidy(name: String): String = name.filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim().take(40)

    internal fun bytes(size: Int) = ByteArray(size).also(random::nextBytes)

    internal fun mac(key: ByteArray, label: String, vararg data: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        update(label.toByteArray())
        update(0)
        data.forEach(::update)
        doFinal()
    }

    /** كل مفتاح يشفّر رسالة واحدة في عمره، لذلك يكفي رقم ثابت هنا. */
    internal fun seal(key: ByteArray, text: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE, key).doFinal(text)

    internal fun open(key: ByteArray, sealed: ByteArray): ByteArray = cipher(Cipher.DECRYPT_MODE, key).doFinal(sealed)

    private fun cipher(mode: Int, key: ByteArray) =
        Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteArray(12))) }

    private const val NONCE = 16
}

internal class Pake(code: String, private val id: String) {
    private val base = base(code)
    private val secret = BigInteger(1, Protocol.bytes(32)).setBit(255)
    val message: ByteArray = fixed(base.modPow(secret, P))

    /** المفاتيح بأسمائها. null: قيمة تجعل السر معروفًا سلفًا. */
    fun finish(theirs: ByteArray, owner: Boolean): ((String) -> ByteArray)? {
        val value = BigInteger(1, theirs)
        if (theirs.size != SIZE || value <= BigInteger.ONE || value >= P - BigInteger.ONE || theirs.contentEquals(message)) return null
        val shared = fixed(value.modPow(secret, P))
        val (first, second) = if (owner) message to theirs else theirs to message
        val key = Protocol.mac(shared, "mawja pair 1", id.toByteArray(), first, second)
        return { label -> Protocol.mac(key, label) }
    }

    /** التربيع يضعه في الزمرة الكبيرة الأولية، فلا تتسرب عن الرمز أي معلومة. */
    private fun base(code: String): BigInteger {
        val wide = (0..8).fold(ByteArray(0)) { all, part -> all + Protocol.mac(code.toByteArray(), "mawja base $part", id.toByteArray()) }
        return BigInteger(1, wide).mod(P).pow(2).mod(P)
    }

    companion object {
        private const val SIZE = 256

        /** RFC 3526 المجموعة 14. */
        internal val P = BigInteger(
            "FFFFFFFFFFFFFFFFC90FDAA22168C234C4C6628B80DC1CD129024E088A67CC74020BBEA63B139B22514A08798E3404DD" +
                "EF9519B3CD3A431B302B0A6DF25F14374FE1356D6D51C245E485B576625E7EC6F44C42E9A637ED6B0BFF5CB6F406B7ED" +
                "EE386BFB5A899FA5AE9F24117C4B1FE649286651ECE45B3DC2007CB8A163BF0598DA48361C55D39A69163FA8FD24CF5F" +
                "83655D23DCA3AD961C62F356208552BB9ED529077096966D670C354E4ABC9804F1746C08CA18217C32905E462E36CE3B" +
                "E39E772C180E86039B2783A2EC07A28FB5C55DF06F4C52C9DE2BCBF6955817183995497CEA956AE515D2261898FA0510" +
                "15728E5A8AACAA68FFFFFFFFFFFFFFFF",
            16,
        )

        private fun fixed(value: BigInteger): ByteArray {
            val raw = value.toByteArray()
            return if (raw.size >= SIZE) raw.copyOfRange(raw.size - SIZE, raw.size) else ByteArray(SIZE - raw.size) + raw
        }
    }
}
