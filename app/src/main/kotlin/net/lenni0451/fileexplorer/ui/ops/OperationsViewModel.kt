package net.lenni0451.fileexplorer.ui.ops

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import net.lenni0451.fileexplorer.ops.ConflictAction
import net.lenni0451.fileexplorer.ops.JobInfo
import net.lenni0451.fileexplorer.ops.OperationsController
import javax.inject.Inject

@HiltViewModel
class OperationsViewModel @Inject constructor(
    private val controller: OperationsController,
) : ViewModel() {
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
