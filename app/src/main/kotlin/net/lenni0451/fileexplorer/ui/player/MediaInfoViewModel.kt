package net.lenni0451.fileexplorer.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.player.PlaybackDetails
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import javax.inject.Inject

@HiltViewModel
class MediaInfoViewModel @Inject constructor(
    private val registry: VfsRegistry,
    val details: PlaybackDetails,
) : ViewModel() {
    private val _entry = MutableStateFlow<FileEntry?>(null)

    /** The file behind the current item; null until read, or if its file system can't tell. */
    val entry: StateFlow<FileEntry?> = _entry.asStateFlow()
    private var job: Job? = null

    fun load(path: VfsPath) {
        if (_entry.value?.path == path) return
        job?.cancel()
        _entry.value = null
        job = viewModelScope.launch(Dispatchers.IO) {
            _entry.value = runCatching { registry.fileSystemFor(path).stat(path) }.getOrNull()
        }
    }
}
