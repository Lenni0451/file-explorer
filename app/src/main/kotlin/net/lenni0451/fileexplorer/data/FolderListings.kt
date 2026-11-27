package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.core.data.settings.ViewOptionsRepository
import net.lenni0451.fileexplorer.core.data.settings.ViewOptionsSnapshot
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.ops.OperationEngine
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Recently shown folder listings, shared by every browser screen, so a folder that was seen before is drawn
 * complete in the very first frame of the screen opening it.
 *
 * That matters for smoothness, not just speed: rows built in the middle of the slide-in animation take long
 * enough to make it stutter, while the same work done before the first frame only delays its start a little.
 * Browsers still list the folder again right away and quietly update what they show.
 */
@Singleton
class FolderListings @Inject constructor(
    private val registry: VfsRegistry,
    viewOptions: ViewOptionsRepository,
    engine: OperationEngine,
    passwords: ArchivePasswords,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val cache = object : LinkedHashMap<VfsPath, List<FileEntry>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<VfsPath, List<FileEntry>>) = size > MAX_FOLDERS
    }

    /** All view options, kept loaded so that a browser can sort its first frame without waiting for them. */
    val viewOptions: StateFlow<ViewOptionsSnapshot?> = viewOptions.snapshot.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        // Folders changed by a background operation: their cached listings are outdated.
        scope.launch { engine.changes.collect { changed -> synchronized(cache) { changed.forEach(cache::remove) } } }
        // An archive got its password: what was listed before (nothing) is outdated.
        scope.launch {
            passwords.unlocked.collect { archive ->
                removeIf { it.scheme == ArchivePaths.SCHEME && ArchivePaths.archiveOf(it) == archive }
            }
        }
    }

    operator fun get(path: VfsPath): List<FileEntry>? = synchronized(cache) { cache[path] }

    operator fun set(path: VfsPath, entries: List<FileEntry>) {
        synchronized(cache) { cache[path] = entries }
    }

    fun removeIf(predicate: (VfsPath) -> Boolean) {
        synchronized(cache) { cache.keys.removeAll(predicate) }
    }

    /** Lists [paths] in the background (errors are ignored), so they can open complete. */
    fun prefetch(paths: Collection<VfsPath>) {
        if (paths.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            for (path in paths) {
                runCatching { set(path, registry.fileSystemFor(path).list(path)) }
            }
        }
    }

    private companion object {
        const val MAX_FOLDERS = 32
    }
}
