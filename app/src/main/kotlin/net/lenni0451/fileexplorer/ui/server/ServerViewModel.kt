package net.lenni0451.fileexplorer.ui.server

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.data.settings.randomPassword
import net.lenni0451.fileexplorer.core.model.ServerSettings
import net.lenni0451.fileexplorer.data.LocationLabels
import net.lenni0451.fileexplorer.navigation.ServerRoute
import net.lenni0451.fileexplorer.network.ServerController
import net.lenni0451.fileexplorer.network.ServerState
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.StorageVolumes
import net.lenni0451.fileexplorer.vfs.local.VolumeInfo
import javax.inject.Inject

@HiltViewModel
class ServerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val controller: ServerController,
    private val settings: SettingsRepository,
    private val storageVolumes: StorageVolumes,
    private val labels: LocationLabels,
) : ViewModel() {
    val state: StateFlow<ServerState> = controller.state
    val addresses: StateFlow<List<String>> = controller.addresses
    val config: StateFlow<ServerSettings?> = settings.server.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _volumes = MutableStateFlow<List<VolumeInfo>>(emptyList())
    val volumes: StateFlow<List<VolumeInfo>> = _volumes

    /** The shared folder, readable: "Internal storage / Music". */
    val rootLabel: StateFlow<String> = combine(settings.server, _volumes) { config, volumes -> describe(controller.rootOf(config), volumes) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    init {
        viewModelScope.launch {
            settings.ensureServerPassword()
            // "Share on network" from a folder's menu.
            savedStateHandle.toRoute<ServerRoute>().share?.let { settings.setServerRoot(it) }
        }
        viewModelScope.launch { storageVolumes.observe().collect { _volumes.value = it } }
    }

    fun start() = controller.start()
    fun stop() = controller.stop()
    fun dismissFailure() = controller.dismissFailure()
    fun refreshAddresses() = controller.refreshAddresses()

    fun setFtp(value: Boolean) = edit { settings.setServerFtp(value) }
    fun setHttp(value: Boolean) = edit { settings.setServerHttp(value) }
    fun setFtpPort(value: Int) = edit { settings.setServerFtpPort(value) }
    fun setHttpPort(value: Int) = edit { settings.setServerHttpPort(value) }
    fun setAnonymous(value: Boolean) = edit { settings.setServerAnonymous(value) }
    fun setUsername(value: String) = edit { settings.setServerUsername(value) }
    fun setPassword(value: String) = edit { settings.setServerPassword(value) }
    fun setReadOnly(value: Boolean) = edit { settings.setServerReadOnly(value) }
    fun setShowHidden(value: Boolean) = edit { settings.setServerShowHidden(value) }
    fun setFollowLinks(value: Boolean) = edit { settings.setServerFollowLinks(value) }
    fun setStayAwake(value: Boolean) = edit { settings.setServerStayAwake(value) }
    fun setRecycleBin(value: Boolean) = edit { settings.setServerRecycleBin(value) }
    fun setViewInBrowser(value: Boolean) = edit { settings.setServerViewInBrowser(value) }
    fun setRoot(path: VfsPath) = edit { settings.setServerRoot(path.toString()) }

    fun newPassword(): String = randomPassword()

    private fun edit(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    private fun describe(path: VfsPath, volumes: List<VolumeInfo>): String {
        val volume = storageVolumes.volumeOf(path, volumes)
        val (base, rest) = if (volume != null) {
            volume.label to path.segments.drop(volume.root.segments.size)
        } else {
            val root = path.lineage().first()
            (labels.labelFor(root) ?: "${root.scheme}://") to path.segments
        }
        return (listOf(base) + rest).joinToString(" / ")
    }
}
