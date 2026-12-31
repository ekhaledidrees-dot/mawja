package com.khaled.mawja

import android.os.Build
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes

/** تنبيهات لا تأتي إلا عند مشكلة تحتاج صاحب الهاتف. */
object Notes {
    const val SHIELD = 20
    const val ROUTER = 21
    const val HOUSE = 22

    /** المفتاح الذي يفتح صفحة الراوتر مباشرة من التنبيه. */
    const val OPEN_ROUTER = "router"

    fun post(context: Context, id: Int, @StringRes title: Int, text: String? = null) {
        val notes = context.getSystemService(NotificationManager::class.java)
        channel(context, CHANNEL, R.string.notes_channel)
        val open = Intent(context, MainActivity::class.java).putExtra(OPEN_ROUTER, id == ROUTER).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        notes.notify(
            id,
            builder(context, CHANNEL).setSmallIcon(R.drawable.ic_tile).setColor(context.getColor(R.color.brand))
                .setContentTitle(context.getString(title)).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                .setOnlyAlertOnce(true).setAutoCancel(true).build(),
        )
    }

    fun clear(context: Context, id: Int) = context.getSystemService(NotificationManager::class.java).cancel(id)

    /** القنوات من أندرويد 8. وقبله يحمل الإشعار نفسه أولويته وصوته. */
    fun channel(context: Context, id: String, @StringRes name: Int, quiet: Boolean = false) {
        if (Build.VERSION.SDK_INT < 26) return
        val channel = NotificationChannel(id, context.getString(name), if (quiet) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT)
        if (quiet) channel.setShowBadge(false)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    @Suppress("DEPRECATION")
    fun builder(context: Context, channel: String, quiet: Boolean = false): Notification.Builder = when {
        Build.VERSION.SDK_INT >= 26 -> Notification.Builder(context, channel)
        quiet -> Notification.Builder(context).setPriority(Notification.PRIORITY_LOW)
        else -> Notification.Builder(context).setDefaults(Notification.DEFAULT_SOUND)
    }

    private const val CHANNEL = "notes"
}
