package net.lenni0451.fileexplorer.ui.home

import android.content.Context
import android.os.Environment
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import net.lenni0451.fileexplorer.data.Bookmark
import net.lenni0451.fileexplorer.data.BookmarkRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.data.ConnectionRepository
import net.lenni0451.fileexplorer.data.RemoteProviders
import net.lenni0451.fileexplorer.network.ServerController
import net.lenni0451.fileexplorer.network.ServerState
import kotlinx.coroutines.flow.map
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.remote.RemotePaths
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.StorageAccess
import net.lenni0451.fileexplorer.vfs.local.StorageVolumes
import net.lenni0451.fileexplorer.vfs.local.VolumeInfo
import java.io.File
import javax.inject.Inject

data class FolderShortcut(@StringRes val label: Int, val path: VfsPath)

data class HomeUiState(
    val hasStorageAccess: Boolean = true,
    val volumes: List<VolumeInfo> = emptyList(),
    val folders: List<FolderShortcut> = emptyList(),
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageVolumes: StorageVolumes,
    private val bookmarkRepository: BookmarkRepository,
    private val connectionRepository: ConnectionRepository,
    private val remoteProviders: RemoteProviders,
    serverController: ServerController,
) : ViewModel() {
    val serverRunning: StateFlow<Boolean> = serverController.state
        .map { it is ServerState.Running || it == ServerState.Starting }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val connections: StateFlow<List<RemoteConnection>> =
        connectionRepository.connections.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _openFolder = Channel<VfsPath>(Channel.BUFFERED)
    val openFolder = _openFolder.receiveAsFlow()

    /** Connections whose start folder is being looked up (needs the server for "the login folder"). */
    private val _opening = MutableStateFlow<Long?>(null)
    val opening: StateFlow<Long?> = _opening.asStateFlow()

    fun openConnection(connection: RemoteConnection) {
        if (_opening.value != null) return
        _opening.value = connection.id
        viewModelScope.launch {
            // If the server can't be asked, the browser opens the root and shows the problem (login, trust...).
            val start = try {
                remoteProviders.startPath(connection)
            } catch (_: VfsException) {
                RemotePaths.root(connection)
            }
            _opening.value = null
            _openFolder.send(start)
        }
    }

    fun duplicateConnection(connection: RemoteConnection) {
        viewModelScope.launch { connectionRepository.duplicate(connection) }
    }

    fun deleteConnection(connection: RemoteConnection) {
        viewModelScope.launch { connectionRepository.delete(connection.id) }
    }

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    val bookmarks: StateFlow<List<Bookmark>> =
        bookmarkRepository.bookmarks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun removeBookmark(bookmark: Bookmark) {
        viewModelScope.launch { bookmarkRepository.remove(bookmark.path) }
    }

    init {
        // USB drives and SD cards plugged in or removed while the home screen is showing.
        viewModelScope.launch { storageVolumes.observe().collect { vols -> _state.update { it.copy(volumes = vols) } } }
    }

    /** Called on every resume: permission, mounted volumes and free space may have changed. */
    fun refresh() {
        viewModelScope.launch {
            val volumes = storageVolumes.mounted()
            _state.update {
                it.copy(
                    hasStorageAccess = StorageAccess.isGranted(context),
                    volumes = volumes,
                    folders = standardFolders(),
                )
            }
        }
    }

    private fun standardFolders(): List<FolderShortcut> = listOf(
        R.string.home_folder_download to Environment.DIRECTORY_DOWNLOADS,
        R.string.home_folder_dcim to Environment.DIRECTORY_DCIM,
        R.string.home_folder_pictures to Environment.DIRECTORY_PICTURES,
        R.string.home_folder_music to Environment.DIRECTORY_MUSIC,
        R.string.home_folder_movies to Environment.DIRECTORY_MOVIES,
        R.string.home_folder_documents to Environment.DIRECTORY_DOCUMENTS,
    ).mapNotNull { (label, dirName) ->
        @Suppress("DEPRECATION") // Public directories are exactly what a file manager wants to show.
        val dir: File = Environment.getExternalStoragePublicDirectory(dirName)
        if (dir.isDirectory) FolderShortcut(label, VfsPath.local(dir.absolutePath)) else null
    }
}
