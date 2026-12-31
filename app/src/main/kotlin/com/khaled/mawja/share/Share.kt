package com.khaled.mawja.share

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.khaled.mawja.Format
import com.khaled.mawja.Notes
import com.khaled.mawja.R
import java.io.File
import java.net.Socket
import java.security.KeyStore
import java.security.SecureRandom
import java.time.LocalDate
import java.time.ZoneId
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ShareState(
    val on: Boolean = false,
    /** إذن قراءة الاستهلاك. */
    val allowed: Boolean = true,
    /** إشعار المشاركة يظهر. بدونه لا نشارك. */
    val visible: Boolean = true,
    val wifi: Boolean = false,
    val code: String? = null,
    /** خمسة رموز خاطئة: رمز جديد بعد دقيقة. */
    val paused: Boolean = false,
    val owner: String? = null,
    val month: Long = 0,
    val quota: Long = 0,
    val left: Long = 0,
)

/** مشاركة عدّاد هذا الهاتف. لا يفتحها إلا صاحبه، ومن هذا الهاتف. */
@SuppressLint("StaticFieldLeak") // سياق التطبيق كله، لا سياق شاشة.
object Share : Host {
    private val states = MutableStateFlow(ShareState())
    val state: StateFlow<ShareState> = states.asStateFlow()

    private lateinit var app: Context
    private val file by lazy { AtomicFile(File(app.noBackupFilesDir, "share")) }
    private val counter by lazy { Counter(app) }
    private var saved = Saved()

    private var place: Place? = null
    private var code: String? = null
    private var until = 0L
    private var pausedTo = 0L
    private var wrongs = 0

    @Synchronized
    fun load(context: Context) {
        if (!::app.isInitialized) {
            app = context.applicationContext
            saved = runCatching { Saved.read(String(file.readFully())) }.getOrNull() ?: Saved()
        }
        show()
    }

    /** يعيد false إن كان الإشعار ممنوعًا: لا مشاركة لا يراها صاحب الهاتف. */
    @Synchronized
    fun set(on: Boolean): Boolean {
        if (on && !visible()) return false.also { show() }
        if (!on) {
            sample(null)
            place = null
        }
        save(saved.copy(on = on, id = saved.id.ifEmpty { hex(Protocol.bytes(8)) }))
        if (on && saved.key.isEmpty()) open() else close()
        return true
    }

    /** نافذة الربط: عشر دقائق ثم تُغلق وحدها. */
    @Synchronized
    fun open() {
        if (saved.key.isNotEmpty()) return
        until = SystemClock.elapsedRealtime() + WINDOW
        tick()
    }

    /** يمحو المفتاح وكل ما عُدّ: صاحب بيت جديد لا يرى ما قبله. */
    @Synchronized
    fun unlink() {
        save(Saved(on = saved.on, id = saved.id, port = saved.port))
        open()
    }

    private fun close() {
        code = null
        until = 0
        show()
    }

    /** true: نافذة الربط ما زالت مفتوحة. */
    @Synchronized
    fun tick(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now >= until) close() else if (code == null && now >= pausedTo) {
            code = String.format(Locale.ROOT, "%06d", SecureRandom().nextInt(1_000_000))
            wrongs = 0
        }
        show()
        return now < until
    }

    // ما يراه البروتوكول.

    override val id get() = saved.id
    override val name: String
        get() = Protocol.tidy(Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME).orEmpty()).ifEmpty { Build.MODEL }

    @Synchronized
    override fun code(): String? = code.takeIf { serves() && SystemClock.elapsedRealtime() < until }

    @Synchronized
    override fun wrong() {
        if (++wrongs < 5) return
        code = null
        pausedTo = SystemClock.elapsedRealtime() + PAUSE
        show()
    }

    @Synchronized
    override fun paired(owner: String, key: ByteArray) {
        val tally = Tally().step(System.currentTimeMillis(), ZoneId.systemDefault(), true, total = counter::total)
        save(saved.copy(home = place, owner = owner, key = Wrap.close(key), tally = tally, quota = null))
        close()
    }

    @Synchronized
    override fun key(): ByteArray? = if (saved.key.isNotEmpty() && serves()) Wrap.open(saved.key) else null

    /** من عرف المفتاح هو صاحب البيت، فهذه الشبكة هي البيت ولو تغيّر الـDNS في الراوتر. */
    @Synchronized
    override fun answer(notice: Notice?): Shared {
        sample(place)
        saved = saved.copy(home = place ?: saved.home, quota = Quota.of(notice, saved.quota, saved.tally.sum))
        save(saved.copy(tally = saved.tally.copy(clean = counter.allowed)))
        warn()
        show()
        return Shared(id, name, "", saved.tally.days, counter.allowed)
    }

    // ما تراه الخدمة.

    val port get() = saved.port

    @Synchronized
    fun keep(port: Int) {
        if (port != saved.port) save(saved.copy(port = port))
    }

    /** هل نجيب على هذه الشبكة؟ */
    @Synchronized
    fun serves(): Boolean {
        val here = place ?: return false
        return saved.on && visible() && (if (saved.key.isEmpty()) until > 0 else saved.home?.near(here) == true)
    }

    /** الهاتف انتقل إلى شبكة أخرى، أو فقد الواي فاي. */
    @Synchronized
    fun move(next: Place?, live: Boolean) {
        sample(next, live)
        place = next
        show()
    }

    @Synchronized
    fun sample() {
        sample(place)
        warn()
        show()
    }

    private fun sample(next: Place?, live: Boolean = true) {
        val home = saved.home ?: return
        val tally = saved.tally.step(System.currentTimeMillis(), ZoneId.systemDefault(), next?.same(home) == true, live, counter::total)
        save(saved.copy(tally = tally))
    }

    private fun warn() {
        val quota = saved.quota ?: return
        val next = quota.told(saved.tally.sum)
        if (next == quota) return
        save(saved.copy(quota = next))
        if (next.told <= quota.told) return
        val used = app.getString(R.string.plan_used, Format.bytes(next.now(saved.tally.sum)), Format.bytes(next.limit))
        if (next.told == 2) Notes.clear(app, WARN)
        Notes.post(app, if (next.told == 2) OVER else WARN, if (next.told == 2) R.string.share_over else R.string.share_warn, used)
    }

    private fun save(next: Saved) {
        saved = next
        runCatching {
            val out = file.startWrite()
            runCatching { out.write(next.write().toByteArray()) }.onSuccess { file.finishWrite(out) }.onFailure { file.failWrite(out) }
        }
    }

    private fun show() {
        val month = LocalDate.now().withDayOfMonth(1).toEpochDay()
        states.value = ShareState(
            saved.on, counter.allowed, visible(), place != null, code, code == null && until > 0,
            saved.owner.takeIf { saved.key.isNotEmpty() },
            saved.tally.days.filterKeys { it >= month }.values.sum(),
            saved.quota?.limit ?: 0, saved.quota?.left(saved.tally.sum) ?: 0,
        )
    }

    private fun visible(): Boolean {
        val notes = app.getSystemService(NotificationManager::class.java)
        return notes.areNotificationsEnabled() && (Build.VERSION.SDK_INT < 26 || notes.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)
    }

    const val CHANNEL = "share"
    private const val WARN = 25
    private const val OVER = 26
    private const val WINDOW = 600_000L
    private const val PAUSE = 60_000L

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
}

/** اسم قد يكون عربيًا أو لاتينيًا داخل جملة: كلٌّ باتجاهه. */
internal fun isolate(name: String) = "\u2068$name\u2069"

/** أسرار الربط مشفّرة بمفتاح لا يغادر الهاتف. */
object Wrap {
    fun close(secret: ByteArray): String {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return listOf(cipher.iv, cipher.doFinal(secret)).joinToString(".", transform = Base64.getEncoder()::encodeToString)
    }

    fun open(text: String): ByteArray? = runCatching {
        val (iv, sealed) = text.split('.').map(Base64.getDecoder()::decode)
        Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }.doFinal(sealed)
    }.getOrNull()

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
        }.generateKey()
    }

    private const val ALIAS = "share"
    private const val MODE = "AES/GCM/NoPadding"
}

/** محادثة لها نهاية: من يفتح اتصالًا ويسكت، أو يرسل حرفًا كل ثانية، يُقطع. */
internal suspend fun <T> Socket.talk(limit: Long, block: Socket.() -> T): T? = coroutineScope {
    val guard = launch {
        try {
            delay(limit)
        } finally {
            runCatching { close() }
        }
    }
    try {
        runCatching {
            soTimeout = limit.toInt()
            tcpNoDelay = true
            block()
        }.getOrNull()
    } finally {
        guard.cancel()
        runCatching { close() }
    }
}

internal fun Socket.link() = Link(getInputStream(), getOutputStream())
