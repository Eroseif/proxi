package app.proxi.wireless

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.proxi.MainActivity
import app.proxi.R
import app.proxi.data.NotifPrefs

/** Local notifications only; no push server. Sound and vibration are chosen per message by picking a matching channel. */
object Notifier {
    const val CHANNEL_SERVICE = "service"
    private const val CH_BOTH = "msg_both"
    private const val CH_SOUND = "msg_sound"
    private const val CH_VIBRATE = "msg_vibrate"
    private const val CH_SILENT = "msg_silent"

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val pattern = longArrayOf(0, 200, 100, 200)
        nm.createNotificationChannel(
            NotificationChannel(CH_BOTH, "Private messages (sound and vibration)", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true); vibrationPattern = pattern
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SOUND, "Private messages (sound only)", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_VIBRATE, "Private messages (vibration only)", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null); enableVibration(true); vibrationPattern = pattern
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_SILENT, "Private messages (silent)", NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null); enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVICE, "Background listening", NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun canPost(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun notifyMessage(context: Context, peerId: String, title: String, body: String, prefs: NotifPrefs) {
        if (!prefs.enabled || !canPost(context)) return
        ensureChannels(context)
        val channel = when {
            prefs.sound && prefs.vibration -> CH_BOTH
            prefs.sound -> CH_SOUND
            prefs.vibration -> CH_VIBRATE
            else -> CH_SILENT
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("peerId", peerId)
        }
        val pi = PendingIntent.getActivity(
            context, peerId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(peerId.hashCode(), n) }
    }
}
