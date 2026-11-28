package app.proxi.wireless

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.proxi.MainActivity
import app.proxi.R

/** Optional background mode: keeps nearby discovery and receiving alive while the app is closed. */
class NearbyService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifier.ensureChannels(this)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(this, Notifier.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PROXI is listening")
            .setContentText("Looking for nearby messages. Turn off in Settings → Notifications.")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
        startForeground(1001, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        NearbyManager.init(applicationContext)
        NearbyManager.start()
        return START_STICKY
    }

    override fun onDestroy() {
        // If the app is not on screen, nothing else keeps discovery alive.
        if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            NearbyManager.stop()
        }
        super.onDestroy()
    }
}
