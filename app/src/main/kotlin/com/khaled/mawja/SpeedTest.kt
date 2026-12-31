package com.khaled.mawja

import android.net.Network
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class Speed(
    val down: Double? = null,
    val up: Double? = null,
    val usedBytes: Long = 0,
    /** زمن الاستجابة قبل القياس، ثم والخط ممتلئ: الفرق هو ما يقطّع المكالمات. */
    val idleMs: Int? = null,
    val loadedMs: Int? = null,
    /** بلغ سقف البيانات قبل أن يستقر الرقم: السرعة الحقيقية أعلى. */
    val atLeast: Boolean = false,
)

/** خادم قياس: رابط تنزيل بحجم مطلوب، ورابط رفع يتجاهل ما يصله، ورابط جواب فارغ. */
class Server(val ping: String, val up: String, val down: (Int) -> String) {
    companion object {
        fun cloudflare(host: String = "https://speed.cloudflare.com") = Server("$host/__down?bytes=0", "$host/__up") { "$host/__down?bytes=$it" }

        /** خوادم LibreSpeed العامة تحسب الحجم بالميغابايت، ونقطع القراءة متى اكتفينا. */
        fun libre(base: String) = Server("$base/empty.php", "$base/empty.php") { "$base/garbage.php?ckSize=${(it / 1_000_000).coerceIn(1, 25)}" }

        val known = listOf(cloudflare(), libre("https://fra.speedtest.clouvider.net/backend"), libre("https://ams.speedtest.clouvider.net/backend"))
    }
}

/** سقف البيانات لكل اتجاه. يختاره المستخدم، والخفيف هو الأصل على باقة الهاتف. */
enum class Effort(val limit: Long) { Light(10_000_000), Precise(400_000_000) }

/**
 * يبدأ باتصال واحد وقطع صغيرة ثم يزيد مع سرعة الخط: قطعة كبيرة على خط بطيء لا تكتمل، وصغيرة على خط سريع تُبطئه.
 * يتوقف عند ثبات الرقم أو الزمن أو السقف، أيها أسبق.
 */
class SpeedTest(
    private val limit: Long,
    private val servers: List<Server> = Server.known,
    /** null: الطريق الذي يستعمله الهاتف الآن. */
    private val network: Network? = null,
    private val duration: Long = 10_000,
    /** بطء البداية طبيعي في كل اتصال، فلا يدخل في النتيجة. */
    private val warmUp: Long = 1_500,
) {
    private var server = servers.first()
    private val open = ConcurrentHashMap.newKeySet<HttpURLConnection>()

    suspend fun measure(onProgress: (Speed) -> Unit): Speed? = withContext(Dispatchers.IO) {
        choose()
        val idle = List(5) { ping() }.filterNotNull().sorted().let { it.getOrNull(it.size / 2) }
        var now = Speed(idleMs = idle)
        onProgress(now)
        val down = phase(false, { rate, bytes -> onProgress(now.copy(down = rate, usedBytes = bytes)) }, ::download) ?: return@withContext null
        now = now.copy(down = down.rate, usedBytes = down.bytes, loadedMs = down.ms, atLeast = down.cut)
        onProgress(now)
        val up = phase(true, { rate, bytes -> onProgress(now.copy(up = rate, usedBytes = now.usedBytes + bytes)) }, ::upload)
        now.copy(up = up?.rate, usedBytes = now.usedBytes + (up?.bytes ?: 0), loadedMs = listOfNotNull(down.ms, up?.ms).maxOrNull())
    }

    /** تنزيل قصير للفحص: رقم تقريبي يكشف النت البطيء، لا قياس كامل. */
    suspend fun glance(): Double? = withContext(Dispatchers.IO) {
        choose()
        phase(false, { _, _ -> }, ::download)?.rate
    }

    /** أول خادم يسمح بالقياس. الخادم الواحد قد يُغلق بابه يومًا، فلا يتوقف القياس معه. */
    private fun choose() {
        server = servers.firstOrNull { one ->
            runCatching {
                val http = connect(one.down(1_000))
                http.connectTimeout = 5_000
                http.readTimeout = 5_000
                try {
                    http.responseCode == 200 && http.inputStream.read() >= 0
                } finally {
                    http.disconnect()
                }
            }.getOrDefault(false)
        } ?: servers.first()
    }

    private fun connect(url: String) = (network?.openConnection(URL(url)) ?: URL(url).openConnection()) as HttpURLConnection

    private class Phase(val rate: Double, val bytes: Long, val ms: Int?, val cut: Boolean)

    /**
     * confirmed: العدّاد يقفز عند تأكيد كل قطعة (الرفع)، فالنوافذ القصيرة أغلبها أصفار. السرعة هنا ميل الخط بين أول تأكيد وآخر تأكيد.
     */
    private suspend fun phase(confirmed: Boolean, progress: (Double, Long) -> Unit, transfer: suspend (AtomicLong, Int) -> Unit): Phase? = coroutineScope {
        val bytes = AtomicLong()
        val size = AtomicInteger(if (confirmed) 32_000 else 100_000)
        val delays = java.util.Collections.synchronizedList(ArrayList<Int>())
        fun worker() = launch {
            while (isActive && bytes.get() < limit) {
                try {
                    transfer(bytes, size.get())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    delay(300) // إغلاق الاتصال من خيط آخر قد يرمي غير IOException
                }
            }
        }
        val workers = arrayListOf(worker())
        val pings = launch { while (isActive) { ping()?.let(delays::add); delay(400) } }
        val rates = ArrayList<Double>()
        val start = System.nanoTime()
        fun elapsed() = (System.nanoTime() - start) / 1_000_000
        var stable = false
        val marks = ArrayList<Pair<Long, Long>>()
        try {
            var before = 0L
            var at = System.nanoTime()
            val window = ArrayDeque<Double>()
            fun slope() = (marks.last().second - marks.first().second) * 8_000.0 / (marks.last().first - marks.first().first)
            while (elapsed() < duration && bytes.get() < limit && !stable) {
                delay(200)
                ensureActive()
                val time = System.nanoTime()
                val total = bytes.get()
                // بايت في النانوثانية × 8000 = ميغابت في الثانية.
                val rate = (total - before) * 8_000.0 / (time - at)
                before = total
                at = time
                window.addLast(rate)
                if (window.size > 5) window.removeFirst()
                if (total != (marks.lastOrNull()?.second ?: 0L) && (elapsed() > warmUp / 2 || marks.isEmpty())) marks += time to total
                val live = if (confirmed && marks.size > 1) slope() else window.average()
                val wanted = if (live < 5) 2 else if (live < 50) 4 else 8
                while (workers.size < wanted && elapsed() > 400) workers += worker()
                // قطعة تكفي نحو نصف ثانية لكل اتصال.
                size.set((live / 8 * 1_000_000 / workers.size / 2).toInt().coerceIn(if (confirmed) 32_000 else 100_000, 25_000_000))
                if (elapsed() > warmUp) rates += rate
                progress(if (rates.isEmpty() || confirmed) live else settled(rates), total)
                stable = !confirmed && rates.size >= 16 && steady(rates)
            }
        } finally {
            workers.forEach { it.cancel() }
            pings.cancel()
            // القراءة المعلقة لا تنتبه للإلغاء، فنغلق الاتصال ليستجيب زر الإيقاف فورًا.
            open.forEach { it.disconnect() }
        }
        val total = bytes.get()
        if (total == 0L) return@coroutineScope null
        val rate = when {
            confirmed && marks.size > 2 -> (marks.last().second - marks.first().second) * 8_000.0 / (marks.last().first - marks.first().first)
            !confirmed && rates.size >= 3 -> settled(rates)
            else -> total * 8_000.0 / (System.nanoTime() - start)
        }
        val busy = delays.sorted()
        Phase(rate, total, busy.getOrNull(busy.size / 2), cut = total >= limit && !stable)
    }

    /** أربع نوافذ متتالية لا يبتعد وسيطها أكثر من 5%. */
    private fun steady(rates: List<Double>): Boolean {
        val medians = rates.takeLast(16).chunked(4).map(::median)
        val top = medians.max()
        return top > 0 && (top - medians.min()) / top < 0.05
    }

    private fun median(values: List<Double>) = values.sorted().let { it[it.size / 2] }

    /** خط يصل دفعات (بيانات الهاتف بعد التبديل): أغلب نوافذه أصفار، فالوسيط صفر والتنزيل ماشٍ. عندها المتوسط هو الصادق. */
    private fun settled(rates: List<Double>) = median(rates).let { if (it < rates.average() / 2) rates.average() else it }

    private fun ping(): Int? = runCatching {
        val http = connect(server.ping)
        http.connectTimeout = 3_000
        http.readTimeout = 3_000
        try {
            // أول طلب يفتح الاتصال، والمقاس هو زمن الجواب وحده.
            http.connect()
            val start = System.nanoTime()
            http.responseCode
            ((System.nanoTime() - start) / 1_000_000).toInt().coerceAtLeast(1).also { http.inputStream.use { body -> body.readBytes() } }
        } finally {
            if (http.errorStream != null) http.disconnect()
        }
    }.getOrNull()

    private suspend fun download(bytes: AtomicLong, size: Int) = transfer(server.down(size)) { http ->
        if (http.responseCode != 200) throw IOException("HTTP ${http.responseCode}")
        val buffer = ByteArray(32 * 1024)
        http.inputStream.use { input ->
            while (bytes.get() < limit) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                bytes.addAndGet(read.toLong())
            }
        }
    }

    /** يُحسب ما أكّد الخادم وصوله فقط: ما سُلّم للهاتف قد يكون في ذاكرته ولم يخرج بعد، فيبدو الرفع أسرع من الحقيقة. */
    private suspend fun upload(bytes: AtomicLong, size: Int) = transfer(server.up) { http ->
        val chunk = size.coerceAtMost(2_000_000)
        http.requestMethod = "POST"
        http.doOutput = true
        http.setFixedLengthStreamingMode(chunk)
        http.outputStream.use { out ->
            var left = chunk
            while (left > 0) {
                currentCoroutineContext().ensureActive()
                val part = left.coerceAtMost(NOISE.size)
                out.write(NOISE, 0, part)
                left -= part
            }
        }
        if (http.responseCode != 200) throw IOException("HTTP ${http.responseCode}")
        http.inputStream.use { it.readBytes() }
        bytes.addAndGet(chunk.toLong())
    }

    private suspend fun transfer(url: String, block: suspend (HttpURLConnection) -> Unit) {
        val http = connect(url)
        open += http
        http.connectTimeout = 5_000
        http.readTimeout = 8_000
        http.useCaches = false
        try {
            block(http) // بلا قطع عند النجاح: الاتصال نفسه يُستعمل للقطعة التالية.
        } catch (e: Exception) {
            http.disconnect()
            throw e
        } finally {
            open -= http
        }
    }

    private companion object {
        val NOISE = ByteArray(16 * 1024).also { java.util.Random(7).nextBytes(it) }
    }
}
