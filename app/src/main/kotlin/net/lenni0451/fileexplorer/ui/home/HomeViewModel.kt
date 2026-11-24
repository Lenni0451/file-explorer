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
) : ViewModel() {
    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    val bookmarks: StateFlow<List<Bookmark>> =
        bookmarkRepository.bookmarks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun removeBookmark(bookmark: Bookmark) {
        viewModelScope.launch { bookmarkRepository.remove(bookmark.path) }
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
