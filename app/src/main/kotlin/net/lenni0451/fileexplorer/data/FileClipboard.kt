package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.lenni0451.fileexplorer.vfs.VfsPath
import javax.inject.Inject
import javax.inject.Singleton

data class ClipboardContent(val paths: List<VfsPath>, val cut: Boolean)

/** Files marked for copy/move. Survives navigating between folders and file systems. */
@Singleton
class FileClipboard @Inject constructor() {
    private val _content = MutableStateFlow<ClipboardContent?>(null)
    val content: StateFlow<ClipboardContent?> = _content.asStateFlow()

    fun copy(paths: List<VfsPath>) {
        _content.value = ClipboardContent(paths, cut = false)
    }

    fun cut(paths: List<VfsPath>) {
        _content.value = ClipboardContent(paths, cut = true)
    }

    fun clear() {
        _content.value = null
    }
}
