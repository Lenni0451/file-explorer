package net.lenni0451.fileexplorer.ui.image

import net.lenni0451.fileexplorer.R
import androidx.annotation.StringRes
import net.lenni0451.fileexplorer.ui.common.localEntries
import coil3.imageLoader
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import dagger.hilt.android.qualifiers.ApplicationContext
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import java.io.ByteArrayOutputStream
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
    /** Bumped for a picture each time it was changed (rotated), so it is drawn anew. */
    val revisions: Map<VfsPath, Int> = emptyMap(),
    /** A picture being rotated right now. */
    val rotating: VfsPath? = null,
)

@HiltViewModel
class ImageViewerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val contents: FolderContents,
    private val operations: OperationsController,
    private val trash: TrashRepository,
    private val openWithController: OpenWithController,
    private val passwords: ArchivePasswords,
    private val registry: VfsRegistry,
    private val copies: LocalCopies,
    private val settings: SettingsRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<ImageViewerRoute>()
    private val container = VfsPath.parse(route.container)

    private val _state = MutableStateFlow(ImageViewerState())
    val state: StateFlow<ImageViewerState> = _state.asStateFlow()

    /** Changes when an archive password was entered; images that failed to load then retry. */
    val generation: StateFlow<Int> = passwords.generation

    /** Whether animated GIFs use the seekable player with timeline and skip controls. */
    val gifControls: StateFlow<Boolean> = settings.viewers
        .map { it.gifControls }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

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

    /** Something that didn't work: [message] is the text for it, with a place for the [reason]. */
    data class Failure(@StringRes val message: Int, val reason: String)

    private val _failures = Channel<Failure>(Channel.BUFFERED)

    /** Why a rotation or fetching a file failed, for a message. */
    val failures = _failures.receiveAsFlow()

    fun canRotate(entry: FileEntry): Boolean = ImageRotation.canRotate(registry, entry)

    /** Turns [entry] by 90° ([clockwise] or not) and saves it. */
    fun rotate(entry: FileEntry, clockwise: Boolean) {
        if (_state.value.rotating != null) return
        _state.update { it.copy(rotating = entry.path) }
        viewModelScope.launch {
            try {
                ImageRotation.rotate(registry, entry, if (clockwise) 90 else -90, context.cacheDir)
                forgetCached(entry.path)
                entry.path.parent?.let { operations.engine.notifyChanged(setOf(it)) }
                _state.update { s -> s.copy(revisions = s.revisions + (entry.path to (s.revisions[entry.path] ?: 0) + 1)) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _failures.send(Failure(R.string.image_rotate_failed, e.message ?: e.javaClass.simpleName))
            } catch (_: OutOfMemoryError) {
                _failures.send(Failure(R.string.image_rotate_failed, "Out of memory"))
            } finally {
                _state.update { it.copy(rotating = null) }
            }
        }
    }

    /** The picture (and its previews) as images were cached before it changed: keyed by path for remote files. */
    private fun forgetCached(path: VfsPath) {
        val cache = context.imageLoader.memoryCache ?: return
        val prefixes = listOf(path.toString(), (if (path.scheme == VfsPath.SCHEME_FILE) path.path else null))
        cache.keys.filter { key -> prefixes.any { it != null && key.key.startsWith(it) } }.forEach { cache.remove(it) }
    }

    /** Hands [entry] to [launch] as a local file (a copy for pictures on shares or in archives): sharing, "Set as". */
    fun withLocalCopy(entry: FileEntry, launch: (FileEntry) -> Unit) {
        viewModelScope.launch {
            copies.localEntries(
                listOf(entry), passwords,
                retry = { withLocalCopy(entry, launch) },
                failed = { _failures.send(Failure(R.string.fetch_failed, it)) },
            )?.let { launch(it.single()) }
        }
    }

    /** Loads and indexes an animated GIF for scrubbing; returns null for static, oversized, or unreadable files. */
    suspend fun loadGif(path: VfsPath): SeekableGif? = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = registry.fileSystemFor(path).openRead(path).use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_GIF_BYTES) return@runCatching null
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            SeekableGif.parse(bytes)
        }.getOrNull()
    }

    private companion object {
        const val KEY_SHOWN = "shown"
        const val MAX_GIF_BYTES = 64L * 1024L * 1024L
    }
}
