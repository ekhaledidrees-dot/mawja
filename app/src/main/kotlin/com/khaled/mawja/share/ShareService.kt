package com.khaled.mawja.share

import androidx.core.content.ContextCompat
import com.khaled.mawja.Notes
import com.khaled.mawja.Language
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.khaled.mawja.Format
import com.khaled.mawja.MainActivity
import com.khaled.mawja.R
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/** يعدّ واي فاي هذا الهاتف ويجيب صاحب البيت عنه، وإشعاره ظاهر ما دام يعمل. */
class ShareService : Service() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(Language.wrap(base))

    // خيط واحد لكل تغيير في الشبكة والمنفذ، والمحادثات وحدها على غيره.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private val nsd by lazy { getSystemService(NsdManager::class.java) }
    private val notes by lazy { getSystemService(NotificationManager::class.java) }
    private val slots = Semaphore(4)

    private var network: Network? = null
    private var place: Place? = null
    private var ip: InetAddress? = null
    private var watched = false
    private var server: ServerSocket? = null
    private var advertised: Any? = null
    private var listener: NsdManager.RegistrationListener? = null
    private var window: Job? = null
    private var shown: String? = null

    private val callback = object : ConnectivityManager.NetworkCallback() {
        /** قبل أندرويد 8 لا يصل عند التسجيل غير هذا النداء، فنسأل عن العنوان بأنفسنا. */
        override fun onAvailable(network: Network) {
            if (Build.VERSION.SDK_INT < 26) connectivity.getLinkProperties(network)?.let { onLinkPropertiesChanged(network, it) }
        }

        override fun onLinkPropertiesChanged(changed: Network, link: LinkProperties) {
            scope.launch {
                network = changed
                move(Place.of(link), Place.address(link)?.address)
            }
        }

        override fun onLost(lost: Network) {
            scope.launch { if (lost == network) move(null, null) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        Share.load(this)
        Notes.channel(this, Share.CHANNEL, R.string.share_channel, quiet = true)
        connectivity.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback)
        scope.launch { Share.state.collect { refresh(it) } }
        scope.launch {
            while (true) {
                delay(15 * 60_000L)
                Share.sample()
                refresh(Share.state.value)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // أندرويد يمنع البدء من الخلفية أحيانًا، وعندها نعود مع فتح التطبيق أو تشغيل الهاتف.
        val started = runCatching {
            ServiceCompat.startForeground(this, ID, notification(Share.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }.isSuccess
        if (intent?.action == STOP) Share.set(false)
        if (started && Share.state.value.on) {
            // أُطفئت المشاركة ثم أُعيدت قبل أن تتوقف الخدمة: نذكّرها بالشبكة.
            scope.launch { if (watched) move(place, ip) }
            return START_STICKY
        }
        stopSelf()
        return START_NOT_STICKY
    }

    private fun move(next: Place?, address: InetAddress?) {
        Share.move(next, live = watched)
        watched = true
        place = next
        ip = address
        refresh(Share.state.value)
    }

    private fun refresh(state: ShareState) {
        if (!state.on) return stopSelf()
        val text = "$state"
        if (text != shown) {
            shown = text
            notes.notify(ID, notification(state))
        }
        if ((state.code != null || state.paused) && window?.isActive != true) {
            window = scope.launch { while (Share.tick()) delay(1_000) }
        }
        val address = ip.takeIf { Share.serves() }
        if (address != server?.takeIf { !it.isClosed }?.inetAddress) {
            server?.close()
            server = address?.let(::listen)
        }
        advertise(address, state)
    }

    private fun listen(address: InetAddress): ServerSocket? {
        val socket = listOf(Share.port, 0).firstNotNullOfOrNull { port ->
            runCatching { ServerSocket().apply { bind(InetSocketAddress(address, port), 8) } }.getOrNull()
        } ?: return null
        // المنفذ نفسه كل مرة: هاتف نائم لا يعلن عن نفسه، لكنه قد يجيب من يعرف عنوانه.
        Share.keep(socket.localPort)
        val near = place
        scope.launch(Dispatchers.IO) {
            while (isActive && !socket.isClosed) {
                val peer = runCatching { socket.accept() }.getOrNull()
                if (peer == null) {
                    delay(500)
                    continue
                }
                val local = peer.inetAddress.hostAddress?.let { near?.holds(it) } == true
                if (!local || !slots.tryAcquire()) {
                    runCatching { peer.close() }
                    continue
                }
                launch {
                    try {
                        serve(peer)
                    } finally {
                        slots.release()
                    }
                }
            }
        }
        return socket
    }

    private suspend fun serve(peer: Socket) {
        peer.talk(10_000) { Protocol.serve(link(), Share) }
    }

    /** الاسم يُعلن ما دام الربط مفتوحًا فقط. بعده رقم عشوائي لا يعرف معناه إلا صاحب البيت. */
    private fun advertise(address: InetAddress?, state: ShareState) {
        val socket = server
        val next = if (address == null || socket == null) null else listOf(address.hostAddress, "${socket.localPort}", if (state.owner == null) Share.name else "")
        if (next == advertised) return
        advertised = next
        listener?.let { runCatching { nsd.unregisterService(it) } }
        listener = null
        if (next == null) return
        val info = NsdServiceInfo().apply {
            serviceName = "mawja-${Share.id}"
            serviceType = TYPE
            port = socket!!.localPort
            setAttribute("id", Share.id)
            setAttribute("ip", next[0])
            setAttribute("name", next[2])
            if (Build.VERSION.SDK_INT >= 33) network = this@ShareService.network
        }
        val made = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) {
                // نعيد المحاولة مع أول تغيير أو بعد ربع ساعة.
                scope.launch { advertised = null }
            }
        }
        if (runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, made) }.isSuccess) listener = made
    }

    private fun notification(state: ShareState): Notification {
        val open = PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, ID, intent(this).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        // أندرويد 14 فأحدث يسمح بإزاحته، فيعود ما دامت المشاركة تعمل.
        val again = if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(this, ID + 1, intent(this), PendingIntent.FLAG_IMMUTABLE) else null
        return Notes.builder(this, Share.CHANNEL, quiet = true)
            .setSmallIcon(R.drawable.ic_tile)
            .setColor(getColor(R.color.brand))
            .setContentTitle(state.owner?.let { getString(R.string.share_note, isolate(it)) } ?: getString(R.string.share_note_waiting))
            .setContentText(if (state.quota > 0) getString(R.string.share_left, Format.bytes(state.left), Format.bytes(state.quota)) else null)
            .setContentIntent(open)
            .setDeleteIntent(again)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), getString(R.string.share_stop), stop).build())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    override fun onDestroy() {
        runCatching { connectivity.unregisterNetworkCallback(callback) }
        listener?.let { runCatching { nsd.unregisterService(it) } }
        runCatching { server?.close() }
        scope.cancel()
    }

    companion object {
        const val TYPE = "_mawja._tcp"
        private const val STOP = "stop"
        private const val ID = 24

        private fun intent(context: Context) = Intent(context, ShareService::class.java)

        /** المفتاح في الواجهة. false: الإشعار ممنوع، فاطلب إذنه أولًا. */
        fun turn(context: Context, on: Boolean): Boolean {
            Share.load(context)
            return Share.set(on).also { sync(context) }
        }

        /** يبدأ الخدمة إن كان صاحب الهاتف قد شغّل المشاركة. */
        fun sync(context: Context) {
            Share.load(context)
            if (Share.state.value.on) runCatching { ContextCompat.startForegroundService(context, intent(context)) }
        }
    }
}

/** بعد تشغيل الهاتف أو تحديث التطبيق. */
class ShareReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) ShareService.sync(context)
    }
}
