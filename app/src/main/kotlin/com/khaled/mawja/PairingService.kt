package com.khaled.mawja

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.core.app.ServiceCompat
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * إشعار يُكتب فيه الرمز فوق شاشة الإعدادات: الخروج منها يغلق نافذة الرمز ويبطله.
 */
@RequiresApi(30)
class PairingService : Service() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Language.wrap(base))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private var port: Int? = null
    private var search: Job? = null
    private var pairing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        manager.cancel(DONE)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.pair_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                setShowBadge(false)
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            CODE -> {
                val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CODE)?.let(::digits).orEmpty()
                submit(code)
            }
            STOP -> stopSelf()
            else -> {
                show(ask(R.string.pair_waiting))
                watch()
            }
        }
        return START_NOT_STICKY
    }

    private fun show(notification: Notification) =
        ServiceCompat.startForeground(this, ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)

    /** نافذة الرمز تفتح منفذًا جديدًا كل مرة. */
    private fun watch() {
        if (search?.isActive == true) return
        search = scope.launch(Dispatchers.IO) {
            val adb = Adb(this@PairingService)
            var end = System.nanoTime() + LIMIT
            while (System.nanoTime() < end) {
                val found = adb.discover(AdbMdns.SERVICE_TYPE_TLS_PAIRING, 5_000)
                if (found != null && found != port && !pairing) {
                    port = found
                    end = System.nanoTime() + LIMIT
                    // إشعار جديد لا تحديث للقديم: يظهر أعلى الشاشة مفتوحًا وفيه خانة الكتابة.
                    manager.notify(ENTER, ask(R.string.pair_enter))
                }
                delay(500)
            }
            if (!pairing) stopSelf()
        }
    }

    private fun submit(code: String) {
        if (pairing) return
        if (code.length != 6) return show(ask(R.string.pair_wrong))
        pairing = true
        manager.cancel(ENTER)
        show(plain(R.string.pair_working))
        scope.launch {
            val paired = Power.pair(code, port)
            pairing = false
            if (!paired) {
                port = null
                show(ask(R.string.pair_wrong))
                return@launch
            }
            val ready = Power.state.value == PowerState.Ready
            stopForeground(STOP_FOREGROUND_REMOVE)
            manager.notify(DONE, plain(if (ready) R.string.pair_done else R.string.pair_retry))
            stopSelf()
        }
    }

    private fun builder(title: Int) = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_tile)
        .setColor(getColor(R.color.brand))
        .setContentTitle(getString(title))
        .setAutoCancel(true)

    private fun plain(title: Int): Notification = builder(title)
        .setContentIntent(PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .build()

    private fun ask(title: Int): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0 // النظام يكتب الرمز داخل القصد.
        val reply = PendingIntent.getForegroundService(this, 2, intent(this).setAction(CODE), flags)
        val input = RemoteInput.Builder(CODE).setLabel(getString(R.string.pair_hint)).build()
        val action = Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), getString(R.string.pair_action), reply)
            .addRemoteInput(input).build()
        return builder(title).addAction(action).setOngoing(true).build()
    }

    override fun onDestroy() {
        manager.cancel(ENTER)
        scope.cancel()
    }

    companion object {
        private const val CHANNEL = "pairing"
        private const val CODE = "code"
        private const val STOP = "stop"
        private const val ID = 7
        private const val DONE = 8
        private const val ENTER = 9
        private const val LIMIT = 600_000_000_000L

        fun intent(context: Context) = Intent(context, PairingService::class.java)

        /** لوحة المفاتيح العربية تكتب ٠١٢، والمسافات تُنسخ مع الرمز. */
        fun digits(text: CharSequence): String =
            text.mapNotNull { Character.digit(it, 10).takeIf { digit -> digit >= 0 } }.joinToString("")
    }
}
