package net.lenni0451.fileexplorer.network

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.MainActivity
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.notifications.StickyNotification
import javax.inject.Inject

/** Keeps the process in the foreground while [ServerController] runs the servers, and offers a Stop button. */
@AndroidEntryPoint
class ServerService : LifecycleService() {
    @Inject lateinit var controller: ServerController

    private var observing = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val sticky = StickyNotification(this, "SERVER") {
        controller.state.value.takeIf { it is ServerState.Running }?.let { notify(build(it, controller.addresses.value)) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) controller.stop()
        ensureChannel()
        sticky.register()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, build(controller.state.value, controller.addresses.value), type)
        if (!observing) {
            observing = true
            lifecycleScope.launch {
                combine(controller.state, controller.addresses, ::Pair).collect { (state, addresses) ->
                    when (state) {
                        is ServerState.Running -> {
                            setLocks(state.settings.stayAwake)
                            notify(build(state, addresses))
                        }
                        ServerState.Starting -> Unit
                        else -> {
                            ServiceCompat.stopForeground(this@ServerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                    }
                }
            }
        }
        // Not restarted by the system: the servers live in the process that was killed.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        sticky.unregister()
        setLocks(false)
        super.onDestroy()
    }

    private fun build(state: ServerState, addresses: List<String>): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .let(sticky::applyTo)
            .setContentTitle(getString(R.string.server_notification_title))
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java)
                        .putExtra(EXTRA_SHOW_SERVER, true)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .addAction(
                0,
                getString(R.string.server_stop),
                PendingIntent.getService(
                    this,
                    1,
                    Intent(this, ServerService::class.java).setAction(ACTION_STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        val urls = (state as? ServerState.Running)?.let { serverUrls(it, addresses) }.orEmpty()
        val text = when {
            state !is ServerState.Running -> getString(R.string.server_starting)
            urls.isEmpty() -> getString(R.string.server_no_network)
            else -> urls.joinToString("\n")
        }
        return builder.setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text)).build()
    }

    private fun setLocks(enabled: Boolean) {
        if (enabled) {
            if (wakeLock == null) {
                wakeLock = getSystemService<PowerManager>()?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FileExplorer:server")
                    ?.apply { setReferenceCounted(false); acquire(WAKE_LOCK_TIMEOUT_MS) }
            }
            if (wifiLock == null) {
                @Suppress("DEPRECATION") // See OperationService: HIGH_PERF keeps Wi-Fi awake with the screen off.
                wifiLock = applicationContext.getSystemService<WifiManager>()
                    ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "FileExplorer:server")
                    ?.apply { setReferenceCounted(false); acquire() }
            }
        } else {
            wakeLock?.takeIf { it.isHeld }?.release()
            wifiLock?.takeIf { it.isHeld }?.release()
            wakeLock = null
            wifiLock = null
        }
    }

    @SuppressLint("MissingPermission") // Checked via areNotificationsEnabled; posting is best effort.
    private fun notify(notification: Notification) {
        val manager = NotificationManagerCompat.from(this)
        if (manager.areNotificationsEnabled()) manager.notify(NOTIFICATION_ID, notification)
    }

    private fun ensureChannel() {
        getSystemService<NotificationManager>()?.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.server_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        const val EXTRA_SHOW_SERVER = "show_server"
        private const val CHANNEL = "server"
        private const val ACTION_STOP = "net.lenni0451.fileexplorer.action.STOP_SERVER"
        private const val NOTIFICATION_ID = 3
        private const val WAKE_LOCK_TIMEOUT_MS = 24 * 60 * 60 * 1000L
    }
}

/** The addresses to type into a browser or FTP client, for each running server and local address. */
fun serverUrls(state: ServerState.Running, addresses: List<String>): List<String> = addresses.flatMap { ip ->
    listOfNotNull(state.httpPort?.let { "http://$ip:$it" }, state.ftpPort?.let { "ftp://$ip:$it" })
}
