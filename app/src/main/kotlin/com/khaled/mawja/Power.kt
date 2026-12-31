package com.khaled.mawja

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.security.SecureRandom

enum class PowerState {
    /** قبل أندرويد 11 لا يوجد تصحيح لاسلكي. */
    Unsupported,
    NeedsDeveloper,
    NeedsWifi,
    NeedsCode,
    Connecting,
    /** أُقرن من قبل وتعذر الاتصال الآن. */
    Failed,
    Ready,
}

/** التحكم المباشر: تفعيله أول مرة، وإعادة وصله وحده بعد ذلك. */
@SuppressLint("StaticFieldLeak") // سياق التطبيق كله، لا سياق شاشة.
object Power {
    private val _state = MutableStateFlow(PowerState.NeedsCode)
    val state: StateFlow<PowerState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private lateinit var app: Context
    private val settings by lazy { DebugSettings(app) }

    // المنفذ والسر يخصان هذا الهاتف، فمكانهما خارج النسخ الاحتياطي.
    private val saved by lazy { File(app.noBackupFilesDir, "shell") }
    private val paired by lazy { File(app.noBackupFilesDir, "paired") }

    private val trusted by lazy { File(app.noBackupFilesDir, "place") }

    @Volatile private var client: ShellClient? = null
    private var failedAt = 0L

    /** أُقرن من قبل: لا يحتاج رمزًا جديدًا. */
    val known get() = paired.exists() && (settings.writable || settings.wireless)

    fun start(context: Context) {
        app = context.applicationContext
        refreshState()
    }

    fun refreshState() {
        if (_state.value == PowerState.Connecting) return
        scope.launch { lock.withLock { evaluate() } }
    }

    /**
     * من مهمة الخلفية. شبكة غريبة تجعل أندرويد يعرض نافذة «السماح بالتصحيح اللاسلكي» فجأة،
     * فلا نعيد التفعيل وحدنا إلا على شبكة نجح عليها من قبل، ومرة كل نصف يوم.
     */
    suspend fun refreshQuietly() {
        lock.withLock {
            if (alive() || resume()) {
                _state.value = PowerState.Ready
                return
            }
            val here = settings.place() ?: return
            if (!paired.exists() || !settings.writable || runCatching { trusted.readText() }.getOrNull() != here) return
            if (failedAt != 0L && System.nanoTime() - failedAt < QUIET) return
            _state.value = PowerState.Connecting
            _state.value = if (activate()) PowerState.Ready else PowerState.Failed
        }
    }

    /** ينهي العملية وينسى الإقران ويطفئ تصحيح USB الذي شغّله التفعيل. */
    fun stop() {
        scope.launch {
            lock.withLock {
                runCatching { client?.quit() }
                drop()
                saved.delete()
                paired.delete()
                trusted.delete()
                settings.turnOff()
                evaluate()
            }
        }
    }

    fun retry() {
        failedAt = 0
        refreshState()
    }

    /** للعمل في الخلفية: ينتظر نهاية إعادة الوصل، ولا ينتظر من لم يفعّل التحكم أصلًا. */
    suspend fun settle(): Boolean {
        if (!paired.exists()) return false
        // في نطاق مستقل: إلغاء من ينتظر لا يترك التفعيل في منتصفه.
        scope.async { refreshQuietly() }.await()
        return client != null
    }

    private suspend fun evaluate() {
        if (alive() || resume()) {
            _state.value = PowerState.Ready
            return
        }
        _state.value = when {
            Build.VERSION.SDK_INT < 30 -> PowerState.Unsupported
            // بعد نجاح الرمز يكفي أن يبقى الاتصال اللاسلكي مفتوحًا، ولا حاجة إلى رمز جديد.
            paired.exists() && (settings.writable || settings.wireless) -> when {
                !settings.onWifi -> PowerState.NeedsWifi
                System.nanoTime() - failedAt < RETRY && failedAt != 0L -> PowerState.Failed
                else -> {
                    _state.value = PowerState.Connecting
                    if (activate()) PowerState.Ready else PowerState.Failed
                }
            }
            !settings.developer -> PowerState.NeedsDeveloper
            !settings.onWifi -> PowerState.NeedsWifi
            else -> PowerState.NeedsCode
        }
    }

    private fun alive(): Boolean {
        val ok = runCatching { client?.version == BuildConfig.VERSION_CODE }.getOrDefault(false)
        if (!ok) drop()
        return ok
    }

    private fun drop() {
        client?.close()
        client = null
    }

    /** العملية قد تكون حية من فتح سابق. وإن كانت من إصدار أقدم فإنها تعيد تشغيل نفسها من الملف الجديد. */
    private suspend fun resume(): Boolean {
        val (port, secret) = runCatching { saved.readText().split(' ') }.getOrNull()?.takeIf { it.size == 2 } ?: return false
        val number = port.toIntOrNull() ?: return false
        val found = ShellClient.connect(number, secret) ?: return false
        if (runCatching { found.version }.getOrNull() == BuildConfig.VERSION_CODE) {
            client = found
            return true
        }
        val restarted = runCatching { found.relaunch(app.applicationInfo.sourceDir) }.getOrDefault(false)
        found.close()
        return restarted && await(number, secret)
    }

    private suspend fun await(port: Int, secret: String): Boolean {
        repeat(80) {
            delay(500)
            val found = ShellClient.connect(port, secret) ?: return@repeat
            if (runCatching { found.version }.getOrNull() == BuildConfig.VERSION_CODE) {
                client = found
                return true
            }
            found.close()
        }
        return false
    }

    /** يقترن بالرمز ثم يفعّل. يستدعى من إشعار الرمز. */
    suspend fun pair(code: String, port: Int?): Boolean = withContext(Dispatchers.IO) { lock.withLock { pairNow(code, port) } }

    private suspend fun pairNow(code: String, port: Int?): Boolean {
        _state.value = PowerState.Connecting
        val ok = Adb(app).pairWith(code, port)
        if (ok) paired.createNewFile()
        val ready = ok && activate()
        _state.value = when {
            ready -> PowerState.Ready
            ok -> PowerState.Failed
            else -> PowerState.NeedsCode
        }
        return ok
    }

    private suspend fun activate(): Boolean {
        settings.setWireless(true)
        val adb = Adb(app)
        // في نطاق مستقل: قراءة معلقة من خدمة التصحيح لا تنتبه للإلغاء، فنتركها خلفنا ونغلق اتصالها.
        val work = scope.async { runCatching { launch(adb) }.onFailure { android.util.Log.w("MawjaAdb", "activate", it) }.getOrDefault(false) }
        val done = withTimeoutOrNull(LIMIT) { work.await() } ?: false
        runCatching { adb.close() }
        // نغلق الباب بعد الدخول: لا حاجة إلى الاتصال اللاسلكي بعد أن بدأت العملية.
        settings.setWireless(false)
        failedAt = if (done) 0 else System.nanoTime()
        return done
    }

    private suspend fun launch(adb: Adb): Boolean {
        if (settings.writable) {
            // أندرويد يعيد الإعداد إلى الصفر إن لم تكن هذه الشبكة مسموحة دائمًا، فلا ننتظر ما لن يأتي.
            delay(1_500)
            if (!settings.wireless) return false
        }
        if (!adb.connectLocal()) return false
        val port = (20_000..29_000).random()
        val secret = ByteArray(24).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        saved.writeText("$port $secret")
        adb.launch(ShellMain.command(app.applicationInfo.sourceDir, port, secret))
        return await(port, secret).also {
            if (it) {
                runCatching { client?.grant() }
                settings.place()?.let(trusted::writeText)
            }
        }
    }

    /** ينفذ عملية، أو يعيد null إن لم يكن التحكم مفعّلًا. */
    suspend fun <T> use(block: (Shell) -> T): T? = withContext(Dispatchers.IO) {
        val shell = client ?: return@withContext null
        runCatching { block(shell) }.getOrElse {
            // انقطع المقبس وحده غالبًا والعملية حية: نصل من جديد ونعيد الطلب، بدل أن يفشل اختيار المستخدم.
            val again = lock.withLock { if (alive() || resume()) client else null }
            runCatching { again?.let(block) }.getOrNull().also { result -> if (result == null) refreshState() }
        }
    }

    private const val RETRY = 60_000_000_000L
    private const val LIMIT = 90_000L
    private const val QUIET = 12 * 3_600_000_000_000L
}
