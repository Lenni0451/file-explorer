package net.lenni0451.fileexplorer.ui.editor

import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.navigation.HexEditorRoute
import net.lenni0451.fileexplorer.ops.HexFiles
import net.lenni0451.fileexplorer.ops.OperationEngine
import net.lenni0451.fileexplorer.ops.PagedBytes
import net.lenni0451.fileexplorer.ops.PatchedBytes
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.toFile
import java.util.TreeMap
import javax.inject.Inject

data class HexUi(
    val loaded: Boolean = false,
    val error: Throwable? = null,
    val name: String = "",
    val size: Long = 0,
    val readOnly: Boolean = true,
    /** Typing changes bytes; off by default so looking around can't change anything by accident. */
    val editing: Boolean = false,
    /** Selected byte (-1: none) and how many bytes from there are highlighted (a search match). */
    val cursor: Long = -1,
    val selectionLength: Int = 1,
    /** The next hex digit typed goes into the low half of the byte at [cursor]. */
    val lowNibble: Boolean = false,
    val modified: Int = 0,
    val canUndo: Boolean = false,
    val saving: Boolean = false,
    val searching: Boolean = false,
)

sealed interface HexMessage {
    data object Saved : HexMessage
    data object NotFound : HexMessage
    data object InvalidHex : HexMessage
    data class Failed(val error: Throwable) : HexMessage
}

@HiltViewModel
class HexEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val registry: VfsRegistry,
    private val engine: OperationEngine,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<HexEditorRoute>()
    val path: VfsPath = VfsPath.parse(route.path)
    val title: String? = route.title

    private val _ui = MutableStateFlow(HexUi(name = route.title ?: path.name))
    val ui: StateFlow<HexUi> = _ui.asStateFlow()

    /** Goes up when bytes became available or changed: rows read them again. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private val _messages = MutableSharedFlow<HexMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<HexMessage> = _messages.asSharedFlow()

    /** Offsets the list should scroll to. */
    private val _scrollTo = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val scrollTo: SharedFlow<Long> = _scrollTo.asSharedFlow()

    private var fs: FileSystem? = null
    private var bytes: PagedBytes? = null
    private val edits = TreeMap<Long, Byte>()

    /** Undo steps: offset and what it was before (null: unchanged until then). */
    private val undoStack = ArrayDeque<Pair<Long, Byte?>>()
    private val loading = HashSet<Long>()
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                val fs = registry.fileSystemFor(path)
                val entry = fs.stat(path) ?: throw VfsException.NotFound(path)
                this@HexEditorViewModel.fs = fs
                bytes = PagedBytes(fs, path, entry.size.coerceAtLeast(0))
                _ui.update {
                    it.copy(
                        loaded = true,
                        size = entry.size.coerceAtLeast(0),
                        readOnly = Capability.WRITE !in fs.capabilities || !entry.canWrite,
                    )
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.update { it.copy(loaded = true, error = e) }
            }
        }
    }

    /** The byte at [offset] (0..255), or null while it is being read. */
    fun byteAt(offset: Long): Int? {
        synchronized(edits) { edits[offset] }?.let { return it.toInt() and 0xFF }
        val source = bytes ?: return null
        source.cached(offset)?.let { return it.toInt() and 0xFF }
        val page = offset / source.pageSize
        if (synchronized(loading) { loading.add(page) }) {
            viewModelScope.launch {
                try {
                    source.page(page)
                    _revision.update { it + 1 }
                } catch (e: VfsException) {
                    _messages.tryEmit(HexMessage.Failed(e))
                } finally {
                    synchronized(loading) { loading.remove(page) }
                }
            }
        }
        return null
    }

    fun isModified(offset: Long): Boolean = synchronized(edits) { edits.containsKey(offset) }

    fun select(offset: Long) {
        if (offset !in 0 until _ui.value.size) return
        _ui.update { it.copy(cursor = offset, selectionLength = 1, lowNibble = false) }
    }

    fun setEditing(value: Boolean) {
        _ui.update { it.copy(editing = value && !it.readOnly, cursor = if (it.cursor < 0 && value) 0 else it.cursor, lowNibble = false) }
    }

    /** Types one hex digit into the selected byte; after the second digit the next byte is selected. */
    fun typeDigit(digit: Int) {
        val ui = _ui.value
        if (!ui.editing || ui.cursor !in 0 until ui.size) return
        val current = byteAt(ui.cursor) ?: return
        val value = if (ui.lowNibble) (current and 0xF0) or digit else (digit shl 4) or (current and 0x0F)
        set(ui.cursor, value.toByte())
        if (ui.lowNibble) {
            val next = (ui.cursor + 1).coerceAtMost(ui.size - 1)
            _ui.update { it.copy(cursor = next, selectionLength = 1, lowNibble = false) }
            _scrollTo.tryEmit(next)
        } else {
            _ui.update { it.copy(lowNibble = true) }
        }
    }

    /** Overwrites the bytes from the selected one on with [text] (UTF-8); stops at the end of the file. */
    fun typeText(text: String) {
        val ui = _ui.value
        if (!ui.editing || ui.cursor !in 0 until ui.size) return
        val data = text.toByteArray()
        var offset = ui.cursor
        for (b in data) {
            if (offset >= ui.size) break
            set(offset++, b)
        }
        val next = offset.coerceAtMost(ui.size - 1)
        _ui.update { it.copy(cursor = next, selectionLength = 1, lowNibble = false) }
        _scrollTo.tryEmit(next)
    }

    fun move(delta: Long) {
        val ui = _ui.value
        if (ui.cursor < 0) return
        val next = (ui.cursor + delta).coerceIn(0, (ui.size - 1).coerceAtLeast(0))
        _ui.update { it.copy(cursor = next, selectionLength = 1, lowNibble = false) }
        _scrollTo.tryEmit(next)
    }

    private fun set(offset: Long, value: Byte) {
        synchronized(edits) {
            val before = edits[offset]
            val original = bytes?.cached(offset)
            undoStack.addLast(offset to before)
            if (value == original) edits.remove(offset) else edits[offset] = value
        }
        changed()
    }

    fun undo() {
        val offset = synchronized(edits) {
            val (offset, before) = undoStack.removeLastOrNull() ?: return
            if (before == null) edits.remove(offset) else edits[offset] = before
            offset
        }
        _ui.update { it.copy(cursor = offset, selectionLength = 1, lowNibble = false) }
        _scrollTo.tryEmit(offset)
        changed()
    }

    private fun changed() {
        _ui.update { it.copy(modified = synchronized(edits) { edits.size }, canUndo = undoStack.isNotEmpty()) }
        _revision.update { it + 1 }
    }

    fun goTo(offset: Long) {
        val size = _ui.value.size
        if (size == 0L) return
        val target = offset.coerceIn(0, size - 1)
        _ui.update { it.copy(cursor = target, selectionLength = 1, lowNibble = false) }
        _scrollTo.tryEmit(target)
    }

    /** Finds [query] (text as UTF-8, or hex digits if [hex]) after or before the selected byte, wrapping around. */
    fun find(query: String, hex: Boolean, forward: Boolean) {
        val pattern = if (hex) HexFiles.parseHex(query) else query.toByteArray().takeIf { it.isNotEmpty() }
        if (pattern == null) {
            _messages.tryEmit(HexMessage.InvalidHex)
            return
        }
        val source = bytes ?: return
        searchJob?.cancel()
        _ui.update { it.copy(searching = true) }
        searchJob = viewModelScope.launch {
            try {
                val patched = PatchedBytes(source) { synchronized(edits) { TreeMap(edits) } }
                val cursor = _ui.value.cursor
                val size = _ui.value.size
                var found = HexFiles.find(patched, pattern, if (forward) cursor + 1 else cursor - 1, forward)
                if (found < 0) found = HexFiles.find(patched, pattern, if (forward) 0 else size - 1, forward)
                if (found < 0) {
                    _messages.tryEmit(HexMessage.NotFound)
                } else {
                    _ui.update { it.copy(cursor = found, selectionLength = pattern.size, lowNibble = false) }
                    _scrollTo.tryEmit(found)
                }
            } catch (e: VfsException) {
                _messages.tryEmit(HexMessage.Failed(e))
            } finally {
                _ui.update { it.copy(searching = false) }
            }
        }
    }

    /** A file shared by another app has no folder for a temporary copy: its bytes are changed in place. */
    private suspend fun patchShared(edits: java.util.SortedMap<Long, Byte>) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val descriptor = try {
            context.contentResolver.openFileDescriptor(path.toString().toUri(), "rw")
        } catch (_: Exception) {
            null
        } ?: throw VfsException.AccessDenied(path)
        descriptor.use { pfd ->
            java.io.FileOutputStream(pfd.fileDescriptor).channel.use { channel ->
                for ((offset, value) in edits) channel.write(java.nio.ByteBuffer.wrap(byteArrayOf(value)), offset)
            }
        }
    }

    fun save() {
        val fs = fs ?: return
        if (_ui.value.saving || _ui.value.readOnly) return
        val snapshot = synchronized(edits) { TreeMap(edits) }
        if (snapshot.isEmpty()) return
        _ui.update { it.copy(saving = true) }
        viewModelScope.launch {
            try {
                if (path.scheme == "content") {
                    patchShared(snapshot)
                } else {
                    val local = if (path.scheme == VfsPath.SCHEME_FILE) path.toFile() else null
                    HexFiles.save(fs, path, snapshot, local)
                }
                synchronized(edits) {
                    snapshot.forEach { (offset, value) -> if (edits[offset] == value) edits.remove(offset) }
                    undoStack.clear()
                }
                bytes?.clear()
                path.parent?.let { engine.notifyChanged(setOf(it)) }
                _messages.tryEmit(HexMessage.Saved)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _messages.tryEmit(HexMessage.Failed(e))
            } finally {
                _ui.update { it.copy(saving = false) }
                changed()
            }
        }
    }
}
