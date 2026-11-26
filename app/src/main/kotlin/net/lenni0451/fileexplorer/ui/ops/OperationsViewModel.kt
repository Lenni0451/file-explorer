package net.lenni0451.fileexplorer.ui.ops

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import net.lenni0451.fileexplorer.data.LocationLabels
import net.lenni0451.fileexplorer.ops.ConflictAction
import net.lenni0451.fileexplorer.ops.JobInfo
import net.lenni0451.fileexplorer.ops.OperationsController
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.StorageVolumes
import javax.inject.Inject

@HiltViewModel
class OperationsViewModel @Inject constructor(
    private val controller: OperationsController,
    private val labels: LocationLabels,
    storageVolumes: StorageVolumes,
) : ViewModel() {
    /**
     * Names of every storage volume seen while the app runs, by root. Drives that were unplugged keep their
     * name, so a job that failed because of it still says where it was going.
     */
    val volumeLabels: StateFlow<Map<VfsPath, String>> = storageVolumes.observe()
        .runningFold(emptyMap<VfsPath, String>()) { known, volumes -> known + volumes.associate { it.root to it.label } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** Display name for a job's destination folder, or null if its own name is fine. */
    fun labelFor(path: VfsPath, volumeLabels: Map<VfsPath, String>): String? =
        volumeLabels[path] ?: labels.labelFor(path)

    val jobs: StateFlow<List<JobInfo>> = controller.engine.jobs
    val panelVisible: StateFlow<Boolean> = controller.panelVisible
    val notificationPermissionRequests = controller.notificationPermissionRequests

    fun showPanel() = controller.showPanel()
    fun hidePanel() = controller.hidePanel()
    fun pause(id: Long) = controller.pause(id)
    fun resume(id: Long) = controller.resume(id)
    fun cancel(id: Long) = controller.cancel(id)
    fun dismiss(id: Long) = controller.dismiss(id)
    fun clearFinished() = controller.clearFinished()
    fun resolveConflict(id: Long, action: ConflictAction, applyToAll: Boolean) =
        controller.resolveConflict(id, action, applyToAll)
}
