package com.khaled.mawja

import androidx.annotation.RequiresApi
import androidx.annotation.Keep
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * القناة بين التطبيق وعملية الصدفة: مقبس على العنوان المحلي 127.0.0.1.
 * أي تطبيق على الهاتف يستطيع الاتصال بمقبس محلي، فيثبت كل طرف معرفته بالمفتاح السري دون إرساله.
 */
private object Handshake {
    const val SIZE = 32

    private fun proof(secret: String, side: String, server: ByteArray, client: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
            update(side.toByteArray())
            update(server)
            doFinal(client)
        }

    private fun nonce() = ByteArray(SIZE).also(SecureRandom()::nextBytes)

    fun server(secret: String, input: DataInputStream, output: DataOutputStream): Boolean {
        val mine = nonce()
        output.write(mine)
        output.flush()
        val theirs = ByteArray(SIZE).also(input::readFully)
        val claim = ByteArray(SIZE).also(input::readFully)
        if (!MessageDigest.isEqual(claim, proof(secret, "client", mine, theirs))) return false
        output.write(proof(secret, "server", mine, theirs))
        output.flush()
        return true
    }

    fun client(secret: String, input: DataInputStream, output: DataOutputStream): Boolean {
        val theirs = ByteArray(SIZE).also(input::readFully)
        val mine = nonce()
        output.write(mine)
        output.write(proof(secret, "client", theirs, mine))
        output.flush()
        val claim = ByteArray(SIZE).also(input::readFully)
        return MessageDigest.isEqual(claim, proof(secret, "server", theirs, mine))
    }
}

/** الطرف الذي يعمل بصلاحية الصدفة. */
class ShellServer(private val secret: String, private val version: Int, private val ops: Shell, private val relaunch: (String) -> Boolean) {
    fun serve(socket: ServerSocket) {
        while (true) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                return
            }
            thread(isDaemon = true) { runCatching { client.use(::talk) } }
        }
    }

    private fun talk(socket: Socket) {
        socket.tcpNoDelay = true
        socket.soTimeout = 5_000 // من لا يعرف السر لا يحجز خيطًا.
        val input = DataInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())
        if (!Handshake.server(secret, input, output)) return
        socket.soTimeout = 0
        while (true) {
            val request = input.readUTF().split('\n')
            output.writeUTF(answer(request[0], request.drop(1)))
            output.flush()
        }
    }

    private fun answer(name: String, a: List<String>): String = when (name) {
        "version" -> version
        "relaunch" -> relaunch(a[0])
        "getAllowed" -> ops.getAllowed(a[0].toInt(), a[1].toInt())
        "setAllowed" -> ops.setAllowed(a[0].toInt(), a[1].toInt(), a[2].toLong(), a[3].toLong())
        "lift" -> ops.lift(a[0].toInt(), a[1].toInt(), a[2].toLong(), a[3].toLong())
        "keep" -> ops.keep(a[0].toInt())
        "getSupported" -> ops.getSupported(a[0].toInt())
        "setDataSim" -> ops.setDataSim(a[0].toInt())
        "setWifi" -> ops.setWifi(a[0].toBoolean())
        "setData" -> ops.setData(a[0].toBoolean())
        "refresh" -> ops.refresh(a[0].toBoolean(), a[1].toBoolean())
        "canBlockApps" -> ops.canBlockApps()
        "setAppInternet" -> ops.setAppInternet(a[0], a[1].toBoolean())
        "grant" -> ops.grant()
        "setSuspended" -> ops.setSuspended(a[0], a[1].toBoolean())
        "setVpnAllowed" -> ops.setVpnAllowed(a[0], a[1].toBoolean())
        "renewWifi" -> ops.renewWifi()
        "setFilter" -> ops.setFilter(a.getOrElse(0) { "" })
        "wifiName" -> ops.wifiName()
        "neighbours" -> ops.neighbours()
        "wifiStats" -> ops.wifiStats()
        "quit" -> thread {
            Thread.sleep(300)
            exitProcess(0)
        }.let { true }
        else -> ""
    }.toString()
}

/** الطرف الذي في التطبيق. */
class ShellClient private constructor(
    private val socket: Socket,
    private val input: DataInputStream,
    private val output: DataOutputStream,
) : Shell, Closeable {
    val version get() = ask("version").toInt()
    fun relaunch(apk: String) = ask("relaunch", apk).toBoolean()

    override fun getAllowed(slot: Int, subId: Int) = ask("getAllowed", slot, subId).toLong()
    override fun setAllowed(slot: Int, subId: Int, mask: Long, undo: Long) = ask("setAllowed", slot, subId, mask, undo).toBoolean()
    override fun lift(slot: Int, subId: Int, mask: Long, full: Long) = ask("lift", slot, subId, mask, full).toBoolean()
    override fun keep(slot: Int) {
        ask("keep", slot)
    }
    override fun getSupported(slot: Int) = ask("getSupported", slot).toLong()
    override fun setDataSim(subId: Int) = ask("setDataSim", subId).toBoolean()
    override fun setWifi(on: Boolean) = ask("setWifi", on).toBoolean()
    override fun setData(on: Boolean) = ask("setData", on).toBoolean()
    override fun refresh(wifiOn: Boolean, dataOn: Boolean) = ask("refresh", wifiOn, dataOn).toBoolean()
    override fun canBlockApps() = ask("canBlockApps").toBoolean()
    override fun setAppInternet(packageName: String, allowed: Boolean) = ask("setAppInternet", packageName, allowed).toBoolean()
    override fun grant() = ask("grant").toBoolean()
    override fun setSuspended(packageName: String, suspended: Boolean) = ask("setSuspended", packageName, suspended).toBoolean()
    override fun renewWifi() = ask("renewWifi").toBoolean()
    override fun setFilter(host: String) = ask("setFilter", host).toBoolean()
    override fun wifiName() = ask("wifiName")
    override fun neighbours() = ask("neighbours")
    override fun wifiStats() = ask("wifiStats")
    override fun quit() {
        ask("quit")
    }
    override fun setVpnAllowed(packageName: String, allowed: Boolean) = ask("setVpnAllowed", packageName, allowed).toBoolean()

    @Synchronized
    private fun ask(vararg parts: Any): String {
        output.writeUTF(parts.joinToString("\n"))
        output.flush()
        return input.readUTF()
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        fun connect(port: Int, secret: String): ShellClient? {
            val socket = Socket()
            return try {
                socket.connect(InetSocketAddress(LOOPBACK, port), 1_000)
                socket.tcpNoDelay = true
                socket.soTimeout = 40_000
                val input = DataInputStream(socket.getInputStream())
                val output = DataOutputStream(socket.getOutputStream())
                if (Handshake.client(secret, input, output)) ShellClient(socket, input, output) else null.also { socket.close() }
            } catch (_: IOException) {
                socket.close()
                null
            }
        }
    }
}

val LOOPBACK: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

/** نقطة بدء عملية الصدفة. يشغّلها app_process من ملف التطبيق نفسه. */
@Keep
object ShellMain {
    fun command(apk: String, port: Int, secret: String): String =
        "CLASSPATH=$apk setsid app_process /system/bin --nice-name=mawja_shell ${ShellMain::class.java.name} " +
            "$port $secret $apk </dev/null >/dev/null 2>&1 &"

    @RequiresApi(30) // لا تُشغَّل إلا بعد التفعيل.
    @JvmStatic
    fun main(args: Array<String>) {
        val port = args[0].toInt()
        val secret = args[1]
        val apk = args[2]
        val socket = ServerSocket()
        socket.reuseAddress = true
        // بعد التحديث تنتظر العملية الجديدة أن تترك القديمة المنفذ.
        for (attempt in 1..20) {
            try {
                socket.bind(InetSocketAddress(LOOPBACK, port), 8)
                break
            } catch (_: IOException) {
                Thread.sleep(250)
            }
        }
        if (!socket.isBound) exitProcess(1)
        val ops = ShellOps()
        val server = ShellServer(secret, BuildConfig.VERSION_CODE, ops) { newApk ->
            if (!newApk.startsWith("/data/app/") || !File(newApk).exists() || newApk.any { it in " ;&|'\"$`\n" }) return@ShellServer false
            ProcessBuilder("sh", "-c", command(newApk, port, secret)).start()
            thread {
                Thread.sleep(200)
                exitProcess(0)
            }
            true
        }
        thread { watchUninstall(apk, ops) }
        server.serve(socket)
        exitProcess(0)
    }

    /** إن حُذف التطبيق لا تبقى خلفه عملية بصلاحية عالية. التحديث يغيّر المسار ولا يحذف الحزمة. */
    @RequiresApi(30)
    private fun watchUninstall(apk: String, ops: ShellOps) {
        while (true) {
            Thread.sleep(60_000)
            if (File(apk).exists()) continue
            val installed = runCatching {
                ProcessBuilder("pm", "path", BuildConfig.APPLICATION_ID).start().inputStream.bufferedReader().readText().isNotBlank()
            }.getOrDefault(true)
            if (!installed) {
                // تطبيقات علّقناها لا يستطيع صاحبها إعادتها بعد حذف موجة، فنعيدها قبل الخروج.
                ops.release()
                exitProcess(0)
            }
        }
    }
}
