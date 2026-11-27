package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.ops.DuplicateFinder
import net.lenni0451.fileexplorer.ops.DuplicateGroup
import net.lenni0451.fileexplorer.ops.DuplicateProgress
import net.lenni0451.fileexplorer.ops.OperationEngine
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

    /**
     * [version] goes up whenever the tree changes (something in it was deleted). [outdated] once the app changed
     * something in the location some other way (copied, moved, deleted in the browser): the tree no longer
     * matches. Changes by other apps can't be seen, which is why the age of the scan is always shown too.
     */
    data class Done(val tree: SizeTree, val version: Int = 0, val outdated: Boolean = false) : ScanState
    data class Failed(val error: Throwable) : ScanState
}

sealed interface DuplicateState {
    /** The scan isn't finished yet. */
    data object Waiting : DuplicateState

    data class Comparing(
        val fullPass: Boolean = false,
        val files: Int = 0,
        val filesDone: Int = 0,
        val bytes: Long = 0,
        val bytesDone: Long = 0,
        val current: String? = null,
    ) : DuplicateState

    /** [version] goes up whenever copies were deleted. */
    data class Done(val groups: List<DuplicateGroup>, val version: Int = 0) : DuplicateState
}

/**
 * Scans of folders, shared by all storage tools: the analysis, the largest files and the duplicates work on the
 * same [SizeTree], so switching between them (or coming back to one) doesn't walk the storage again. The last few
 * finished scans are kept; a scan nobody looks at any more is stopped. Further passes over a scan (comparing the
 * content of files for duplicates) are kept with it.
 */
@Singleton
class StorageScans @Inject constructor(
    private val registry: VfsRegistry,
    engine: OperationEngine,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private class Entry(val root: VfsPath) {
        val state = MutableStateFlow<ScanState>(ScanState.Scanning())
        var job: Job? = null
        var users = 0

        /** Folders the tools deleted something in: their changes are already part of the tree. */
        val ownChanges = HashSet<VfsPath>()

        val duplicates = MutableStateFlow<DuplicateState>(DuplicateState.Waiting)
        var duplicatesJob: Job? = null
        var duplicatesMinSize = -1L
    }

    private val entries = LinkedHashMap<VfsPath, Entry>()

    private val _scannedAt = MutableStateFlow<Map<VfsPath, Long>>(emptyMap())

    /** When each kept scan finished, for showing that its results will be reused. */
    val scannedAt: StateFlow<Map<VfsPath, Long>> = _scannedAt.asStateFlow()

    init {
        scope.launch { engine.changes.collect(::onChanged) }
    }

    /** The scan of [root], started if there is none yet. Pair with [release]. */
    fun acquire(root: VfsPath): StateFlow<ScanState> = synchronized(entries) {
        val entry = entries.remove(root) ?: Entry(root).also(::start)
        entries[root] = entry // Most recently used last.
        entry.users++
        trim()
        entry.state.asStateFlow()
    }

    fun release(root: VfsPath) = synchronized(entries) {
        val entry = entries[root] ?: return
        entry.users--
        if (entry.users > 0) return
        if (entry.state.value !is ScanState.Done) {
            entry.job?.cancel()
            entries.remove(root)
            publishTimes()
        } else if (entry.duplicates.value !is DuplicateState.Done) {
            // Half-compared files are of no use: start over next time.
            entry.duplicatesJob?.cancel()
            entry.duplicates.value = DuplicateState.Waiting
            entry.duplicatesMinSize = -1
        }
    }

    /** Walks [root] again. */
    fun rescan(root: VfsPath) = synchronized(entries) {
        entries[root]?.let(::start)
    }

    /**
     * Files with equal content in the scan of [root] (which must be [acquire]d), ignoring files smaller than
     * [minSize]. Compared once per scan and size limit.
     */
    fun duplicates(root: VfsPath, minSize: Long): StateFlow<DuplicateState> = synchronized(entries) {
        val entry = entries.getValue(root)
        if (entry.duplicatesMinSize != minSize) startDuplicates(entry, minSize)
        entry.duplicates.asStateFlow()
    }

    /** [path] was deleted by a storage tool: takes it out of every finished scan that contains it. */
    fun removed(path: VfsPath) = synchronized(entries) {
        for (entry in entries.values) {
            val done = entry.state.value as? ScanState.Done ?: continue
            val node = done.tree.find(path) ?: continue
            done.tree.remove(node)
            path.parent?.let(entry.ownChanges::add)
            entry.state.value = done.copy(version = done.version + 1)
            val duplicates = entry.duplicates.value as? DuplicateState.Done ?: continue
            val groups = duplicates.groups.mapNotNull { group ->
                val left = group.files.filter { !it.path.isWithin(path) }
                if (left.size > 1) group.copy(files = left) else null
            }
            entry.duplicates.value = DuplicateState.Done(groups, duplicates.version + 1)
        }
    }

    private fun onChanged(folders: Set<VfsPath>) = synchronized(entries) {
        for (entry in entries.values) {
            val done = entry.state.value as? ScanState.Done ?: continue
            if (done.outdated) continue
            if (folders.any { it.isWithin(entry.root) && it !in entry.ownChanges }) entry.state.value = done.copy(outdated = true)
        }
    }

    private fun start(entry: Entry) {
        entry.job?.cancel()
        entry.duplicatesJob?.cancel()
        entry.ownChanges.clear()
        entry.state.value = ScanState.Scanning()
        // The comparison (if one is wanted) runs again once the new scan is done.
        if (entry.duplicatesMinSize >= 0) startDuplicates(entry, entry.duplicatesMinSize)
        val root = entry.root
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
            synchronized(entries) {
                entry.state.value = result
                publishTimes()
            }
        }
    }

    private fun startDuplicates(entry: Entry, minSize: Long) {
        entry.duplicatesJob?.cancel()
        entry.duplicatesMinSize = minSize
        entry.duplicates.value = DuplicateState.Waiting
        val parallelism = if (entry.root.scheme == VfsPath.SCHEME_FILE) LOCAL_HASHERS else 1
        entry.duplicatesJob = scope.launch(Dispatchers.IO) {
            val tree = (entry.state.first { it !is ScanState.Scanning } as? ScanState.Done)?.tree ?: return@launch
            val progress = DuplicateProgress()
            val ticker = launch {
                while (isActive) {
                    entry.duplicates.value = DuplicateState.Comparing(
                        progress.fullPass, progress.files.get(), progress.filesDone.get(),
                        progress.bytes.get(), progress.bytesDone.get(), progress.current,
                    )
                    delay(PROGRESS_INTERVAL_MS)
                }
            }
            val groups = DuplicateFinder(registry, parallelism).find(tree.root, minSize, progress)
            ticker.cancel()
            entry.duplicates.value = DuplicateState.Done(groups)
        }
    }

    /** Drops the oldest finished scans nobody uses (a big tree takes some memory). */
    private fun trim() {
        val idle = entries.filterValues { it.users <= 0 }.keys
        idle.take((entries.size - MAX_KEPT).coerceAtLeast(0)).forEach { entries.remove(it)?.duplicatesJob?.cancel() }
        publishTimes()
    }

    private fun publishTimes() {
        _scannedAt.value = entries.values.mapNotNull { e -> (e.state.value as? ScanState.Done)?.let { e.root to it.tree.scannedAt } }.toMap()
    }

    private fun VfsPath.isWithin(ancestor: VfsPath): Boolean =
        this == ancestor || (scheme == ancestor.scheme && authority == ancestor.authority &&
            path.startsWith(ancestor.path.trimEnd('/') + "/"))

    private companion object {
        const val MAX_KEPT = 3
        const val LOCAL_PARALLELISM = 6
        const val LOCAL_HASHERS = 2
        const val PROGRESS_INTERVAL_MS = 200L
    }
}
