package net.lenni0451.fileexplorer.ui.image

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.data.TrashRepository
import net.lenni0451.fileexplorer.navigation.ImageViewerRoute
import net.lenni0451.fileexplorer.ops.OperationRequest
import net.lenni0451.fileexplorer.ops.OperationsController
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.ui.open.FolderContents
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsPath
import javax.inject.Inject

data class ImageViewerState(
    val loaded: Boolean = false,
    val images: List<FileEntry> = emptyList(),
    val startIndex: Int = 0,
    val canTrash: Boolean = false,
    val trashByDefault: Boolean = false,
    val confirmDelete: Boolean = true,
)

@HiltViewModel
class ImageViewerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val contents: FolderContents,
    private val operations: OperationsController,
    private val trash: TrashRepository,
    private val openWithController: OpenWithController,
    private val passwords: ArchivePasswords,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<ImageViewerRoute>()
    private val container = VfsPath.parse(route.container)

    private val _state = MutableStateFlow(ImageViewerState())
    val state: StateFlow<ImageViewerState> = _state.asStateFlow()

    /** Changes when an archive password was entered; images that failed to load then retry. */
    val generation: StateFlow<Int> = passwords.generation

    init {
        if (container.scheme == ArchivePaths.SCHEME) {
            viewModelScope.launch { runCatching { passwords.askIfLocked(ArchivePaths.archiveOf(container)) } }
        }
        viewModelScope.launch {
            // After rotation or process death, continue at the image that was shown last.
            val shown = savedStateHandle.get<String>(KEY_SHOWN)?.let(VfsPath::parse) ?: VfsPath.parse(route.path)
            val listed = contents.list(container).filter { it.kind == FileKind.IMAGE || it.path == shown }
            // Opened "as" an image, or shared by another app (no folder to list): just this one.
            val images = listed.ifEmpty { listOfNotNull(contents.stat(shown)) }
            val settings = operations.operationSettings.value
            val canTrash = trash.supports(shown)
            _state.value = ImageViewerState(
                loaded = true,
                images = images,
                startIndex = images.indexOfFirst { it.path == shown }.coerceAtLeast(0),
                canTrash = canTrash,
                trashByDefault = canTrash && settings.useRecycleBin,
                confirmDelete = settings.confirmDelete,
            )
        }
    }

    fun onPageShown(path: VfsPath) {
        savedStateHandle[KEY_SHOWN] = path.toString()
    }

    fun openWith(entry: FileEntry) {
        viewModelScope.launch { openWithController.open(entry, forceChooser = true) }
    }

    fun delete(entry: FileEntry, permanently: Boolean) {
        val canTrash = trash.supports(entry.path)
        operations.start(if (!permanently && canTrash) OperationRequest.Trash(listOf(entry.path)) else OperationRequest.Delete(listOf(entry.path)))
        _state.update { s -> s.copy(images = s.images - entry) }
    }

    private companion object {
        const val KEY_SHOWN = "shown"
    }
}
