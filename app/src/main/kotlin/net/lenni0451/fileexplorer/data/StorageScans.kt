package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.ops.ScanProgress
import net.lenni0451.fileexplorer.ops.SizeTree
import net.lenni0451.fileexplorer.ops.StorageScan
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ScanState {
    data class Scanning(val bytes: Long = 0, val files: Int = 0, val folders: Int = 0, val current: VfsPath? = null) : ScanState

    /** [version] goes up whenever the tree changes (something in it was deleted). */
    data class Done(val tree: SizeTree, val version: Int = 0) : ScanState
    data class Failed(val error: Throwable) : ScanState
}

/**
 * Scans of folders, shared by all storage tools: the analysis, the largest files and whatever comes later work
 * on the same [SizeTree], so switching between them (or coming back to one) doesn't walk the storage again.
 * The last few finished scans are kept; a scan nobody looks at any more is stopped.
 */
@Singleton
class StorageScans @Inject constructor(
    private val registry: VfsRegistry,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private class Entry(val state: MutableStateFlow<ScanState>) {
        var job: Job? = null
        var users = 0
    }

    private val entries = LinkedHashMap<VfsPath, Entry>()

    /** The scan of [root], started if there is none yet. Pair with [release]. */
    fun acquire(root: VfsPath): StateFlow<ScanState> = synchronized(entries) {
        val entry = entries.remove(root) ?: Entry(MutableStateFlow(ScanState.Scanning())).also { start(root, it) }
        entries[root] = entry // Most recently used last.
        entry.users++
        trim()
        entry.state.asStateFlow()
    }

    fun release(root: VfsPath) = synchronized(entries) {
        val entry = entries[root] ?: return
        entry.users--
        if (entry.users <= 0 && entry.state.value !is ScanState.Done) {
            entry.job?.cancel()
            entries.remove(root)
        }
    }

    /** Walks [root] again. */
    fun rescan(root: VfsPath) = synchronized(entries) {
        val entry = entries[root] ?: return
        entry.job?.cancel()
        start(root, entry)
    }

    /** [path] was deleted: takes it out of every finished scan that contains it. */
    fun removed(path: VfsPath) = synchronized(entries) {
        for (entry in entries.values) {
            val done = entry.state.value as? ScanState.Done ?: continue
            val node = done.tree.find(path) ?: continue
            done.tree.remove(node)
            entry.state.value = done.copy(version = done.version + 1)
        }
    }

    private fun start(root: VfsPath, entry: Entry) {
        entry.state.value = ScanState.Scanning()
        val progress = ScanProgress()
        // Local storage answers many listings at once (and is faster for it); servers get one at a time.
        val parallelism = if (root.scheme == VfsPath.SCHEME_FILE) LOCAL_PARALLELISM else 1
        entry.job = scope.launch(Dispatchers.IO) {
            val ticker = launch {
                while (isActive) {
                    entry.state.value = ScanState.Scanning(progress.bytes.get(), progress.files.get(), progress.folders.get(), progress.current)
                    delay(PROGRESS_INTERVAL_MS)
                }
            }
            val result = try {
                ScanState.Done(StorageScan(registry, parallelism).scan(root, progress))
            } catch (e: VfsException) {
                ScanState.Failed(e)
            }
            ticker.cancel()
            entry.state.value = result
        }
    }

    /** Drops the oldest finished scans nobody uses (a big tree takes some memory). */
    private fun trim() {
        val idle = entries.filterValues { it.users <= 0 }.keys
        idle.take((entries.size - MAX_KEPT).coerceAtLeast(0)).forEach(entries::remove)
    }

    private companion object {
        const val MAX_KEPT = 3
        const val LOCAL_PARALLELISM = 6
        const val PROGRESS_INTERVAL_MS = 200L
    }
}
