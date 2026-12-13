package net.lenni0451.fileexplorer.ui.editor

import net.lenni0451.fileexplorer.vfs.local.toFile
import net.lenni0451.fileexplorer.ops.SafeWrite
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.EditorSettings
import net.lenni0451.fileexplorer.navigation.TextEditorRoute
import net.lenni0451.fileexplorer.ops.HexFiles
import net.lenni0451.fileexplorer.ops.LineEnding
import net.lenni0451.fileexplorer.ops.LineIndex
import net.lenni0451.fileexplorer.ops.PagedBytes
import net.lenni0451.fileexplorer.ops.OperationEngine
import net.lenni0451.fileexplorer.ops.TextEncoding
import net.lenni0451.fileexplorer.ops.TextFiles
import net.lenni0451.fileexplorer.ops.UnmappableTextException
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import javax.inject.Inject

sealed interface EditorLoad {
    data object Loading : EditorLoad
    data class Failed(val error: Throwable) : EditorLoad
    data class TooLarge(val size: Long) : EditorLoad

    /** Reading through a large file to find its lines; [fraction] done. */
    data class Indexing(val fraction: Float) : EditorLoad

    /** A large file, shown read-only line by line ([TextEditorViewModel.lineText]). */
    data class Large(val lineCount: Int) : EditorLoad

    /** Looks like a binary file; shown as text only when asked. */
    data object Binary : EditorLoad
    data object Ready : EditorLoad
}

data class EditorUi(
    val load: EditorLoad = EditorLoad.Loading,
    val name: String = "",
    val readOnly: Boolean = true,
    val encoding: TextEncoding = TextEncoding.UTF_8,
    val bom: Boolean = false,
    val lineEnding: LineEnding = LineEnding.LF,
    /** Some bytes weren't valid in [encoding]: saving would change them. */
    val malformed: Boolean = false,
    val dirty: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val saving: Boolean = false,
    /** Goes up whenever [TextEditorViewModel.text] was replaced and the view has to show it. */
    val textVersion: Int = 0,
)

sealed interface EditorMessage {
    data object Saved : EditorMessage
    data class SaveFailed(val error: Throwable) : EditorMessage
    data class Unmappable(val encoding: TextEncoding, val character: String) : EditorMessage
    data class ReadFailed(val error: Throwable) : EditorMessage
    data object NotFound : EditorMessage
}

/** A place in the text: [line] is 1-based; [find] is selected in it if found. */
data class EditorJump(val line: Int, val find: String?)

@HiltViewModel
class TextEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val registry: VfsRegistry,
    private val settings: SettingsRepository,
    private val engine: OperationEngine,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<TextEditorRoute>()
    val path: VfsPath = VfsPath.parse(route.path)

    /** For handing the file to the hex editor. */
    val title: String? = route.title

    /** Where to go once the text is shown (opened from a content search); taken once. */
    private var jump: EditorJump? = route.line.takeIf { it > 0 }?.let { EditorJump(it, route.find?.takeIf { f -> f.isNotEmpty() }) }

    fun takeJump(): EditorJump? = jump.also { jump = null }

    /** A large file's pending jump: scrolls there with the searched text highlighted. */
    fun jumpInLarge() {
        val target = takeJump() ?: return
        val index = large ?: return
        if (index.lineCount == 0) return
        val line = (target.line - 1).coerceIn(0, index.lineCount - 1)
        viewModelScope.launch {
            val text = runCatching { String(index.line(line).first, largeCharset.charset) }.getOrDefault("")
            val at = target.find?.let { text.indexOf(it, ignoreCase = true) } ?: -1
            _scrollToLine.tryEmit(line to if (at >= 0) at to at + target.find!!.length else null)
        }
    }

    private val _ui = MutableStateFlow(EditorUi(name = route.title ?: path.name))
    val ui: StateFlow<EditorUi> = _ui.asStateFlow()

    private val _messages = MutableSharedFlow<EditorMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<EditorMessage> = _messages.asSharedFlow()

    val editorSettings: StateFlow<EditorSettings> = settings.editor.stateIn(viewModelScope, SharingStarted.Eagerly, EditorSettings())

    /** The text as last loaded or as the view left it (rotation); the view holds the live one. */
    var text: CharSequence = ""

    val history = EditHistory()

    /** The file's bytes, for showing it again in another encoding. */
    private var bytes: ByteArray? = null

    /** Line ending changed since the last save: the file changes even without edits. */
    private var formatChanged = false

    init {
        load(allowBinary = false)
    }

    fun load(allowBinary: Boolean) {
        _ui.update { it.copy(load = EditorLoad.Loading) }
        viewModelScope.launch {
            try {
                val fs = registry.fileSystemFor(path)
                val entry = fs.stat(path) ?: throw VfsException.NotFound(path)
                if (entry.size > MAX_SIZE) {
                    openLarge(fs, entry.size, allowBinary)
                    return@launch
                }
                val data = withContext(Dispatchers.IO) { fs.openRead(path).use { it.readBytes() } }
                if (!allowBinary && TextFiles.looksBinary(data)) {
                    _ui.update { it.copy(load = EditorLoad.Binary) }
                    return@launch
                }
                bytes = data
                val writable = Capability.WRITE in fs.capabilities && entry.canWrite
                show(withContext(Dispatchers.Default) { TextFiles.decode(data) }, readOnly = !writable)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.update { it.copy(load = EditorLoad.Failed(e)) }
            }
        }
    }

    private var large: LineIndex? = null
    private var largeCharset: TextEncoding = TextEncoding.UTF_8
    private val lines = object : LinkedHashMap<Int, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, String>) = size > LINE_CACHE
    }
    private val loadingLines = HashSet<Int>()

    /** Goes up when lines of a large file were read: rows show them then. */
    private val _lineRevision = MutableStateFlow(0)
    val lineRevision: StateFlow<Int> = _lineRevision.asStateFlow()

    /** Lines a large file's list should scroll to, with the found text to highlight (or null). */
    private val _scrollToLine = MutableSharedFlow<Pair<Int, Pair<Int, Int>?>>(extraBufferCapacity = 1)
    val scrollToLine: SharedFlow<Pair<Int, Pair<Int, Int>?>> = _scrollToLine.asSharedFlow()

    /** Byte offset the next search in a large file starts after. */
    private var searchFrom = -1L
    private var searchJob: kotlinx.coroutines.Job? = null

    private suspend fun openLarge(fs: net.lenni0451.fileexplorer.vfs.FileSystem, size: Long, allowBinary: Boolean) {
        val bytes = PagedBytes(fs, path, size)
        // The encoding from the start of the file (up to its last complete line there).
        val probe = bytes.read(0, PROBE).let { p -> p.lastIndexOf('\n'.code.toByte()).let { if (it > 0) p.copyOf(it + 1) else p } }
        if (!allowBinary && TextFiles.looksBinary(probe)) {
            _ui.update { it.copy(load = EditorLoad.Binary) }
            return
        }
        val probed = TextFiles.decode(probe)
        if (probed.encoding == TextEncoding.UTF_16LE || probed.encoding == TextEncoding.UTF_16BE) {
            _ui.update { it.copy(load = EditorLoad.TooLarge(size)) }
            return
        }
        largeCharset = probed.encoding
        _ui.update { it.copy(load = EditorLoad.Indexing(0f), encoding = probed.encoding, bom = probed.bom, lineEnding = probed.lineEnding) }
        val index = LineIndex.build(fs, path, bytes) { read ->
            _ui.update { it.copy(load = EditorLoad.Indexing((read.toDouble() / size).toFloat().coerceIn(0f, 1f))) }
        }
        large = index
        _ui.update { it.copy(load = EditorLoad.Large(index.lineCount), readOnly = true) }
    }

    /** Line [line] of a large file, or null while it is read. */
    fun lineText(line: Int): String? {
        synchronized(lines) { lines[line] }?.let { return it }
        val index = large ?: return null
        if (synchronized(loadingLines) { loadingLines.add(line) }) {
            viewModelScope.launch {
                try {
                    val (data, cut) = index.line(line)
                    var text = String(data, largeCharset.charset)
                    if (line == 0 && _ui.value.bom) text = text.removePrefix("\uFEFF")
                    synchronized(lines) { lines[line] = if (cut) "$text …" else text }
                    _lineRevision.update { it + 1 }
                } catch (e: VfsException) {
                    synchronized(lines) { lines[line] = "" }
                } finally {
                    synchronized(loadingLines) { loadingLines.remove(line) }
                }
            }
        }
        return null
    }

    /**
     * Finds [query] (exact case) in a large file after or before the last match, wrapping around. The list
     * scrolls to the line and highlights it.
     */
    fun findLarge(query: String, forward: Boolean) {
        val index = large ?: return
        if (query.isEmpty()) return
        val pattern = query.toByteArray(largeCharset.charset)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            try {
                val source = index.bytes
                var found = HexFiles.find(source, pattern, if (forward) searchFrom + 1 else searchFrom - 1, forward)
                if (found < 0) found = HexFiles.find(source, pattern, if (forward) 0 else source.size - 1, forward)
                if (found < 0) {
                    _messages.tryEmit(EditorMessage.NotFound)
                    return@launch
                }
                searchFrom = found
                val line = index.lineAt(found)
                // Characters before the match in its line (bytes may be more than one character each).
                val before = String(source.read(index.lineStart(line), (found - index.lineStart(line)).toInt()), largeCharset.charset).length
                _scrollToLine.tryEmit(line to (before to before + query.length))
            } catch (e: VfsException) {
                _messages.tryEmit(EditorMessage.ReadFailed(e))
            }
        }
    }

    fun goToLargeLine(line: Int) {
        val count = large?.lineCount ?: return
        _scrollToLine.tryEmit((line - 1).coerceIn(0, (count - 1).coerceAtLeast(0)) to null)
    }

    /** Shows the file's bytes decoded as [encoding]; edits so far are dropped. */
    fun reopen(encoding: TextEncoding) {
        val data = bytes ?: return
        viewModelScope.launch {
            show(withContext(Dispatchers.Default) { TextFiles.decode(data, encoding) }, readOnly = _ui.value.readOnly)
        }
    }

    private fun show(content: net.lenni0451.fileexplorer.ops.TextContent, readOnly: Boolean) {
        text = content.text
        history.clear()
        formatChanged = false
        _ui.update {
            it.copy(
                load = EditorLoad.Ready,
                readOnly = readOnly,
                encoding = content.encoding,
                bom = content.bom,
                lineEnding = content.lineEnding,
                malformed = content.malformed,
                dirty = false,
                canUndo = false,
                canRedo = false,
                textVersion = it.textVersion + 1,
            )
        }
    }

    /** Keeps the text and saves it in [encoding] from now on. */
    fun convert(encoding: TextEncoding) {
        if (encoding == _ui.value.encoding) return
        formatChanged = true
        // A byte order mark only exists for the Unicode encodings; UTF-16 can't be read back without one.
        _ui.update { it.copy(encoding = encoding, bom = encoding.bom != null && (it.bom || encoding != TextEncoding.UTF_8)) }
        onEdited()
    }

    fun setLineEnding(lineEnding: LineEnding) {
        if (lineEnding == _ui.value.lineEnding) return
        formatChanged = true
        _ui.update { it.copy(lineEnding = lineEnding) }
        onEdited()
    }

    /** The view changed the text (or undid/redid something). */
    fun onEdited() {
        _ui.update { it.copy(dirty = history.isDirty || formatChanged, canUndo = history.canUndo, canRedo = history.canRedo) }
    }

    /** Writes [current] to the file. [onSaved] runs once it was written (e.g. to leave the editor). */
    fun save(current: String, onSaved: () -> Unit = {}) {
        val ui = _ui.value
        if (ui.saving || ui.readOnly) return
        _ui.update { it.copy(saving = true) }
        val revision = history.revision
        viewModelScope.launch {
            try {
                val data = withContext(Dispatchers.Default) { TextFiles.encode(current, ui.encoding, ui.bom, ui.lineEnding) }
                val fs = registry.fileSystemFor(path)
                // Through a temporary file: a save that fails halfway (e.g. a share that drops) doesn't cut the file off.
                SafeWrite.replace(fs, path, data, if (path.scheme == VfsPath.SCHEME_FILE) path.toFile() else null)
                bytes = data
                text = current
                history.markSaved(revision)
                formatChanged = false
                _ui.update { it.copy(saving = false, malformed = false) }
                onEdited()
                path.parent?.let { engine.notifyChanged(setOf(it)) }
                _messages.tryEmit(EditorMessage.Saved)
                onSaved()
            } catch (e: UnmappableTextException) {
                _ui.update { it.copy(saving = false) }
                _messages.tryEmit(EditorMessage.Unmappable(e.encoding, e.character))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.update { it.copy(saving = false) }
                _messages.tryEmit(EditorMessage.SaveFailed(e))
            }
        }
    }

    fun setWordWrap(value: Boolean) = viewModelScope.launch { settings.setEditorWordWrap(value) }
    fun setLineNumbers(value: Boolean) = viewModelScope.launch { settings.setEditorLineNumbers(value) }
    fun setFontSize(value: Int) = viewModelScope.launch { settings.setEditorFontSize(value) }
    fun setLockScrollAxis(value: Boolean) = viewModelScope.launch { settings.setEditorLockScrollAxis(value) }
    fun setReadOnly(value: Boolean) = viewModelScope.launch { settings.setEditorReadOnly(value) }

    companion object {
        /** Larger files can't be edited as one text (too slow, too much memory); they are shown read-only line by line. */
        const val MAX_SIZE = 1L * 1024 * 1024
        private const val PROBE = 64 * 1024
        private const val LINE_CACHE = 2000
    }
}
