package net.lenni0451.fileexplorer.notifications

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Keeps a foreground service's notification on screen while the service runs.
 *
 * Since Android 14 users can swipe away foreground service notifications even when they are marked as ongoing.
 * The service keeps running, but it can then no longer be seen or stopped from the notification shade. A swipe
 * now sends the notification's delete intent to a receiver that lives exactly as long as the service, and that
 * receiver posts the notification again. After the service stops, the receiver is gone and nothing comes back.
 */
class StickyNotification(private val service: Service, name: String, private val repost: () -> Unit) {
    // Services construct this helper before Android attaches their base context.
    private val action by lazy { "${service.packageName}.action.REPOST_$name" }
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (registered) repost()
        }
    }

    private val deleteIntent: PendingIntent by lazy {
        PendingIntent.getBroadcast(
            service,
            action.hashCode(),
            Intent(action).setPackage(service.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Call when the service starts (several calls are fine). */
    fun register() {
        if (registered) return
        ContextCompat.registerReceiver(service, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
    }

    /** Call from the service's onDestroy. */
    fun unregister() {
        if (!registered) return
        registered = false
        runCatching { service.unregisterReceiver(receiver) }
    }

    /** Applies the sticky parts to a notification that is being built. */
    fun applyTo(builder: NotificationCompat.Builder): NotificationCompat.Builder = builder
        .setOngoing(true)
        .setDeleteIntent(deleteIntent)
}
