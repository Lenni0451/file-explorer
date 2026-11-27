package net.lenni0451.fileexplorer.ops

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.net.wifi.WifiManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.MainActivity
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.notifications.StickyNotification
import javax.inject.Inject

/**
 * Keeps the process alive while operations run and shows their progress. The work itself happens in
 * [OperationEngine]; this service only mirrors its state into notifications.
 */
@AndroidEntryPoint
class OperationService : LifecycleService() {
    @Inject lateinit var engine: OperationEngine

    private var observing = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val notifiedFinished = mutableSetOf<Long>()
    private val seenActive = mutableSetOf<Long>()
    private val sticky = StickyNotification(this, "OPERATIONS") {
        engine.jobs.value.takeIf { jobs -> jobs.any { it.isActive } }?.let { notify(ONGOING_ID, buildOngoing(it)) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_CANCEL -> intent.getLongExtra(EXTRA_JOB_ID, -1).let { id ->
                if (id >= 0) engine.cancel(id) else engine.jobs.value.filter { it.isActive }.forEach { engine.cancel(it.id) }
            }
            ACTION_PAUSE -> intent.getLongExtra(EXTRA_JOB_ID, -1).let { id -> if (id >= 0) engine.pause(id) else engine.pauseAll() }
            ACTION_RESUME -> intent.getLongExtra(EXTRA_JOB_ID, -1).let { id -> if (id >= 0) engine.resume(id) else engine.resumeAll() }
        }
        ensureChannels(this)
        sticky.register()
        startInForeground(buildOngoing(engine.jobs.value))
        if (!observing) {
            observing = true
            lifecycleScope.launch {
                // StateFlow is conflated: while we sleep below, intermediate updates are dropped (= throttling).
                engine.jobs.collect { jobs ->
                    notifyFinished(jobs)
                    if (jobs.none { it.isActive }) {
                        ServiceCompat.stopForeground(this@OperationService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        // Nothing to do while everything is paused: let the phone sleep until something resumes.
                        holdLocks(jobs.any { it.isActive && it.status != JobStatus.PAUSED })
                        notify(ONGOING_ID, buildOngoing(jobs))
                    }
                    delay(UPDATE_INTERVAL_MS)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startInForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, ONGOING_ID, notification, type)
    }

    /** API 35+: dataSync services get ~6h per day. Pause everything instead of being killed mid-file. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        engine.jobs.value.filter { it.isActive }.forEach { engine.pause(it.id) }
        notify(
            TIMEOUT_ID,
            NotificationCompat.Builder(this, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_stat_file_operation)
                .setContentTitle(getString(R.string.ops_timeout_title))
                .setContentText(getString(R.string.ops_timeout_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(getString(R.string.ops_timeout_text)))
                .setContentIntent(openAppIntent(this))
                .setAutoCancel(true)
                .build(),
        )
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        sticky.unregister()
        holdLocks(false)
        super.onDestroy()
    }

    private fun buildOngoing(jobs: List<JobInfo>): Notification {
        val active = jobs.filter { it.isActive }
        val builder = NotificationCompat.Builder(this, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_file_operation)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openAppIntent(this))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .let(sticky::applyTo)
        val single = active.singleOrNull()
        if (single != null) {
            builder.setContentTitle(JobText.title(this, single))
                .setContentText(listOfNotNull(single.currentName, JobText.detail(this, single)).joinToString(" · "))
                .setProgress(1000, (single.fraction * 1000).toInt(), single.status == JobStatus.SCANNING || single.status == JobStatus.QUEUED)
            if (single.status == JobStatus.PAUSED) {
                builder.addAction(0, getString(R.string.action_resume), controlIntent(ACTION_RESUME, single.id))
            } else if (single.status != JobStatus.WAITING) {
                builder.addAction(0, getString(R.string.action_pause), controlIntent(ACTION_PAUSE, single.id))
            }
            builder.addAction(0, getString(R.string.action_cancel), controlIntent(ACTION_CANCEL, single.id))
        } else {
            val total = active.sumOf { it.bytesTotal }
            val done = active.sumOf { it.bytesDone }
            builder.setContentTitle(resources.getQuantityString(R.plurals.ops_notification_multiple, active.size, active.size))
                .setContentText(active.joinToString(" · ") { JobText.title(this, it) })
                .setProgress(1000, if (total > 0) (done * 1000 / total).toInt() else 0, total <= 0)
            if (active.all { it.status == JobStatus.PAUSED }) {
                builder.addAction(0, getString(R.string.ops_resume_all), controlIntent(ACTION_RESUME, -1))
            } else {
                if (active.any { it.status == JobStatus.PAUSED }) {
                    builder.addAction(0, getString(R.string.ops_resume_all), controlIntent(ACTION_RESUME, -1))
                }
                builder.addAction(0, getString(R.string.ops_pause_all), controlIntent(ACTION_PAUSE, -1))
            }
            builder.addAction(0, getString(R.string.ops_cancel_all), controlIntent(ACTION_CANCEL, -1))
        }
        return builder.build()
    }

    /** Finished jobs get their own notification only while the app is in the background. */
    private fun notifyFinished(jobs: List<JobInfo>) {
        jobs.filter { it.isActive }.forEach { seenActive += it.id }
        val inForeground = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        for (job in jobs) {
            if (job.isActive || job.id !in seenActive || !notifiedFinished.add(job.id)) continue
            if (inForeground || job.status == JobStatus.CANCELLED) continue
            notify(
                (FINISHED_BASE_ID + job.id).toInt(),
                NotificationCompat.Builder(this, CHANNEL_DONE)
                    .setSmallIcon(R.drawable.ic_stat_file_operation)
                    .setContentTitle(JobText.title(this, job))
                    .setContentText(JobText.detail(this, job))
                    .setContentIntent(openAppIntent(this))
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    @SuppressLint("MissingPermission") // Checked via areNotificationsEnabled; posting is best effort.
    private fun notify(id: Int, notification: Notification) {
        val manager = NotificationManagerCompat.from(this)
        if (manager.areNotificationsEnabled()) manager.notify(id, notification)
    }

    /** Each action and job gets its own request code, or the intents would replace each other's extras. */
    private fun controlIntent(action: String, jobId: Long): PendingIntent = PendingIntent.getService(
        this,
        (action.hashCode() * 31 + jobId).toInt(),
        Intent(this, OperationService::class.java).setAction(action).putExtra(EXTRA_JOB_ID, jobId),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Keeps the CPU (and Wi-Fi) running with the screen off while there is work; released when there isn't. */
    private fun holdLocks(hold: Boolean) {
        if (!hold) {
            wakeLock?.takeIf { it.isHeld }?.release()
            wifiLock?.takeIf { it.isHeld }?.release()
            return
        }
        if (wakeLock?.isHeld != true) {
            wakeLock = getSystemService<PowerManager>()?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FileExplorer:operations")
                ?.apply { acquire(WAKE_LOCK_TIMEOUT_MS) }
        }
        if (wifiLock?.isHeld != true) {
            // Transfers from and to network shares must not stall when Wi-Fi would doze with the screen off.
            @Suppress("DEPRECATION") // LOW_LATENCY is meant for foreground apps; HIGH_PERF still works for this.
            wifiLock = applicationContext.getSystemService<WifiManager>()
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "FileExplorer:operations")
                ?.apply { setReferenceCounted(false); acquire() }
        }
    }

    companion object {
        const val CHANNEL_PROGRESS = "operations"
        const val CHANNEL_DONE = "operations_done"
        const val ACTION_CANCEL = "net.lenni0451.fileexplorer.action.CANCEL_OPERATION"
        const val ACTION_PAUSE = "net.lenni0451.fileexplorer.action.PAUSE_OPERATION"
        const val ACTION_RESUME = "net.lenni0451.fileexplorer.action.RESUME_OPERATION"
        const val EXTRA_JOB_ID = "job_id"
        const val EXTRA_SHOW_OPERATIONS = "show_operations"
        private const val ONGOING_ID = 1
        private const val TIMEOUT_ID = 2
        private const val FINISHED_BASE_ID = 1000L
        private const val UPDATE_INTERVAL_MS = 500L
        private const val WAKE_LOCK_TIMEOUT_MS = 6 * 60 * 60 * 1000L

        fun ensureChannels(context: Context) {
            val manager = context.getSystemService<NotificationManager>() ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_PROGRESS, context.getString(R.string.ops_channel_progress), NotificationManager.IMPORTANCE_LOW),
            )
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, context.getString(R.string.ops_channel_done), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }

        fun openAppIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_SHOW_OPERATIONS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
