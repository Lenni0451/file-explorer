package net.lenni0451.fileexplorer.ops

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.ConflictDefault
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.core.model.ProgressDisplay
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.vfs.media.MediaIndex
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App-side entry point for file operations: applies the user's settings, keeps the foreground service
 * running while jobs are active and controls the operations panel.
 */
@Singleton
class OperationsController @Inject constructor(
    @ApplicationContext private val context: Context,
    val engine: OperationEngine,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
    private val mediaIndex: MediaIndex,
) {
    private val _panelVisible = MutableStateFlow(false)
    val panelVisible: StateFlow<Boolean> = _panelVisible.asStateFlow()

    private val _notificationPermissionRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val notificationPermissionRequests: SharedFlow<Unit> = _notificationPermissionRequests.asSharedFlow()
    private var askedForNotifications = false

    val operationSettings: StateFlow<OperationSettings> =
        settings.operations.stateIn(scope, SharingStarted.Eagerly, OperationSettings())

    /** Starts watching jobs; called once from the Application. */
    fun attach() {
        // Keep MediaStore (and with it the library and other apps' galleries) in sync with what jobs changed.
        scope.launch { engine.changes.collect(mediaIndex::scan) }
        scope.launch {
            engine.jobs.map { jobs -> jobs.any { it.isActive } }.distinctUntilChanged().collect { active ->
                if (active) ensureService()
            }
        }
        // Successful jobs clear themselves shortly after finishing (unless the panel is open); failed ones stay
        // until they were seen.
        scope.launch {
            val scheduled = mutableSetOf<Long>()
            engine.jobs.collect { jobs ->
                for (job in jobs) {
                    if (job.status == JobStatus.COMPLETED && job.errors.isEmpty() && scheduled.add(job.id)) {
                        scope.launch {
                            kotlinx.coroutines.delay(AUTO_CLEAR_DELAY_MS)
                            panelVisible.first { !it }
                            engine.dismiss(job.id)
                        }
                    }
                }
            }
        }
    }

    fun pause(id: Long) = engine.pause(id)
    fun cancel(id: Long) = engine.cancel(id)
    fun dismiss(id: Long) {
        engine.dismiss(id)
        hidePanelIfEmpty()
    }

    fun clearFinished() {
        engine.clearFinished()
        hidePanelIfEmpty()
    }

    /** An empty panel has nothing left to show, so removing the last job closes it. */
    private fun hidePanelIfEmpty() {
        if (engine.jobs.value.isEmpty()) hidePanel()
    }
    fun resolveConflict(id: Long, action: ConflictAction, applyToAll: Boolean) = engine.resolveConflict(id, action, applyToAll)

    /** Also restarts the foreground service, which Android may have stopped (background time limit). */
    fun resume(id: Long) {
        engine.resume(id)
        ensureService()
    }

    private fun ensureService() {
        if (engine.jobs.value.any { it.isActive }) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, OperationService::class.java)) }
        }
    }

    fun start(request: OperationRequest): Long {
        val current = operationSettings.value
        val id = engine.enqueue(request, current.conflictDefault.toPolicy())
        if (current.progressDisplay == ProgressDisplay.DIALOG) showPanel()
        maybeAskForNotifications()
        return id
    }

    /** Uses the stored settings even if they haven't been loaded into [operationSettings] yet. */
    suspend fun settingsNow(): OperationSettings = settings.operations.first()

    fun showPanel() {
        _panelVisible.value = true
    }

    fun hidePanel() {
        _panelVisible.value = false
    }

    private fun maybeAskForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || askedForNotifications) return
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            askedForNotifications = true
            _notificationPermissionRequests.tryEmit(Unit)
        }
    }

    private companion object {
        const val AUTO_CLEAR_DELAY_MS = 3_000L
    }

    private fun ConflictDefault.toPolicy() = when (this) {
        ConflictDefault.ASK -> ConflictPolicy.ASK
        ConflictDefault.SKIP -> ConflictPolicy.SKIP
        ConflictDefault.OVERWRITE -> ConflictPolicy.OVERWRITE
        ConflictDefault.KEEP_BOTH -> ConflictPolicy.KEEP_BOTH
    }
}
