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
import kotlinx.coroutines.flow.first
import net.lenni0451.fileexplorer.data.Bookmark
import net.lenni0451.fileexplorer.data.BookmarkRepository
import net.lenni0451.fileexplorer.data.FolderListings
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.HomeKeys
import net.lenni0451.fileexplorer.core.model.HomeLayout
import net.lenni0451.fileexplorer.core.model.HomeSection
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

data class FolderShortcut(@StringRes val label: Int, val path: VfsPath) {
    val key: String get() = HomeKeys.folder(path.name)
}

data class HomeUiState(
    val hasStorageAccess: Boolean = true,
    val volumes: List<VolumeInfo> = emptyList(),
    val folders: List<FolderShortcut> = emptyList(),
    /** The first [HomeViewModel.refresh] is done (volumes and folders are known). */
    val loaded: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageVolumes: StorageVolumes,
    private val bookmarkRepository: BookmarkRepository,
    private val connectionRepository: ConnectionRepository,
    private val remoteProviders: RemoteProviders,
    private val settings: SettingsRepository,
    private val listings: FolderListings,
    serverController: ServerController,
) : ViewModel() {
    val layout: StateFlow<HomeLayout?> =
        settings.homeLayout.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Whether the home screen is being edited (moving, removing and adding entries and categories). */
    private val _editing = MutableStateFlow(false)
    val editing: StateFlow<Boolean> = _editing.asStateFlow()

    fun setEditing(editing: Boolean) {
        _editing.value = editing
    }

    /**
     * Applies [transform] to the stored layout, spelled out for what is [available] first (so the edit works on what
     * the screen shows). Entries of deleted bookmarks and connections are forgotten on the way.
     */
    private fun editLayout(available: Map<HomeSection, List<String>>, transform: (HomeLayout) -> HomeLayout) {
        viewModelScope.launch {
            settings.updateHomeLayout { transform(it.materialize(available, HomeKeys::isDeletable)) }
        }
    }

    /** The categories' entries in a new order (after a drag), as category id to entry keys. */
    fun arrange(available: Map<HomeSection, List<String>>, order: List<Pair<String, List<String>>>) =
        editLayout(available) { it.arrange(order) }

    fun removeEntry(available: Map<HomeSection, List<String>>, key: String) = editLayout(available) { it.remove(key) }

    fun addEntry(available: Map<HomeSection, List<String>>, key: String, categoryId: String) =
        editLayout(available) { it.add(key, categoryId) }

    fun addCategory(available: Map<HomeSection, List<String>>, title: String) =
        editLayout(available) { it.addCategory("c" + System.currentTimeMillis(), title) }

    /** A blank [title] gives a built-in category its default name back. */
    fun renameCategory(available: Map<HomeSection, List<String>>, id: String, title: String) =
        editLayout(available) { it.renameCategory(id, title.trim().ifEmpty { null }) }

    fun deleteCategory(available: Map<HomeSection, List<String>>, id: String) = editLayout(available) { it.deleteCategory(id) }

    fun resetLayout() {
        viewModelScope.launch { settings.resetHomeLayout() }
    }

    val serverRunning: StateFlow<Boolean> = serverController.state
        .map { it is ServerState.Running || it == ServerState.Starting }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Null until read, like [bookmarks]: the screen waits for everything so entries don't pop in one by one. */
    val connections: StateFlow<List<RemoteConnection>?> =
        connectionRepository.connections.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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

    val bookmarks: StateFlow<List<Bookmark>?> =
        bookmarkRepository.bookmarks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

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
            val folders = standardFolders()
            val hasAccess = StorageAccess.isGranted(context)
            _state.update { it.copy(hasStorageAccess = hasAccess, volumes = volumes, folders = folders, loaded = true) }
            // Local places on this screen open complete in their first frame (see FolderListings). Listing a
            // few folders on this device takes milliseconds; network shares are left alone.
            if (hasAccess) {
                val local = bookmarkRepository.bookmarks.first().map { it.path }.filter { it.scheme == VfsPath.SCHEME_FILE }
                listings.prefetch((volumes.map { it.root } + folders.map { it.path } + local).distinct())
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
