package com.khaled.mawja

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.IBinder
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** تبقي الاختيار ثابتًا والتطبيق مغلق ما دام غير التلقائي مختارًا، بإشعار صامت واحد. */
class HoldService : Service() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Language.wrap(base))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            Hold.stop()
            return START_NOT_STICKY
        }
        if (running) return START_STICKY
        // بعد أن يعيد النظام الخدمة وحده قد يرفض الإشعار الدائم، فنخرج بهدوء.
        if (runCatching { show(getString(R.string.hold_channel), fix = false) }.isFailure) {
            stopSelf()
            return START_NOT_STICKY
        }
        running = true
        scope.launch { work() }
        return START_STICKY
    }

    private data class Now(val holds: Map<Int, NetMode>, val ready: Boolean, val switching: Boolean)

    private suspend fun work() {
        combine(AppStore(this).holds, Power.state, ModeSwitch.wanted) { holds, power, wanted ->
            Now(holds, power == PowerState.Ready, holds.isEmpty() && wanted.isNotEmpty())
        }.distinctUntilChanged().collectLatest { now ->
            when {
                now.switching -> awaitCancellation()
                now.holds.isEmpty() -> {
                    delay(1_000) // الاختيار يُحفظ مع نهاية التغيير، وقد يصل خبره بعدها بلحظة.
                    stopSelf()
                }
                now.ready -> coroutineScope {
                    show(getString(R.string.hold_title, now.holds.values.distinct().joinToString(" · ") { it.title(this@HoldService) }), fix = false)
                    now.holds.forEach { (subId, mode) -> launch { Hold.watch(subId, mode) } }
                }
                else -> coroutineScope {
                    // بعد إعادة تشغيل الهاتف: يعود التحكم وحده على واي فاي البيت.
                    launch { onWifi { Power.settle() } }
                    delay(20_000)
                    show(getString(R.string.hold_off), fix = true)
                }
            }
        }
    }

    private suspend fun onWifi(block: suspend () -> Unit) {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val joined = Channel<Unit>(Channel.CONFLATED)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                joined.trySend(Unit)
            }
        }
        connectivity.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback)
        try {
            for (event in joined) block()
        } finally {
            connectivity.unregisterNetworkCallback(callback)
        }
    }

    private fun show(title: String, fix: Boolean) {
        val notes = getSystemService(NotificationManager::class.java)
        notes.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.hold_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val open = Intent(this, MainActivity::class.java).putExtra(Hold.FIX, fix).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val stop = PendingIntent.getService(this, 6, Intent(this, HoldService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_tile)
            .setColor(getColor(R.color.brand))
            .setContentTitle(title)
            .setContentText(if (fix) getString(R.string.hold_fix) else null)
            .setContentIntent(PendingIntent.getActivity(this, 6, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), getString(R.string.stop), stop).build())
            .setOngoing(true)
            .build()
        ServiceCompat.startForeground(this, ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
    }

    companion object {
        private const val CHANNEL = "hold"
        private const val STOP = "stop"
        private const val ID = 11

        var running = false
            private set

        /** يرفض أندرويد البدء من الخلفية أحيانًا، وعند فتح التطبيق نعيد المحاولة. */
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, HoldService::class.java)) }
        }
    }
}

/** بعد تشغيل الهاتف، وبعد تحديث التطبيق. */
class HoldReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { if (AppStore(context).holds.first().isNotEmpty()) HoldService.start(context) }
            pending.finish()
        }
    }
}
