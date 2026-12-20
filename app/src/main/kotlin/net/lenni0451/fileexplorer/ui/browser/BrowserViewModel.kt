package net.lenni0451.fileexplorer.ui.browser

import net.lenni0451.fileexplorer.ui.common.localEntries
import androidx.lifecycle.SavedStateHandle
import net.lenni0451.fileexplorer.elevated.ElevatedAccessManager
import net.lenni0451.fileexplorer.elevated.ElevatedState
import kotlinx.coroutines.flow.drop
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import net.lenni0451.fileexplorer.player.PlayerController
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.data.settings.ViewOptionsRepository
import net.lenni0451.fileexplorer.core.data.settings.ViewOptionsSnapshot
import net.lenni0451.fileexplorer.core.model.BackBehavior
import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.core.model.ResolvedViewOptions
import net.lenni0451.fileexplorer.core.model.ViewOptions
import net.lenni0451.fileexplorer.core.model.ViewSheetTab
import net.lenni0451.fileexplorer.data.BookmarkRepository
import net.lenni0451.fileexplorer.data.ClipboardContent
import net.lenni0451.fileexplorer.data.FileClipboard
import net.lenni0451.fileexplorer.data.LocationLabels
import net.lenni0451.fileexplorer.data.TrashRepository
import net.lenni0451.fileexplorer.navigation.BrowserRoute
import net.lenni0451.fileexplorer.ops.BatchRename
import net.lenni0451.fileexplorer.ops.OperationRequest
import net.lenni0451.fileexplorer.ops.RenamePreview
import net.lenni0451.fileexplorer.ops.RenameRule
import net.lenni0451.fileexplorer.ops.OperationsController
import net.lenni0451.fileexplorer.data.FolderListings
import net.lenni0451.fileexplorer.ui.open.FileOpener
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.FileListing
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.StorageVolumes
import net.lenni0451.fileexplorer.vfs.local.VolumeInfo
import net.lenni0451.fileexplorer.vfs.media.LibraryFileSystem
import net.lenni0451.fileexplorer.vfs.media.MediaIndex
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.vfs.archive.ArchiveFileSystem
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import javax.inject.Inject
import net.lenni0451.fileexplorer.data.ConnectionRepository
import net.lenni0451.fileexplorer.data.RemoteProviders
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.vfs.remote.RemotePaths

data class Crumb(val label: String, val path: VfsPath)

sealed interface BrowserError {
    data object NotFound : BrowserError

    /** The folder was on a USB drive or SD card that isn't mounted (anymore). */
    data object VolumeRemoved : BrowserError
    /** [local]: a folder on the device, which Shizuku or root may open. */
    data class AccessDenied(val restrictedByAndroid: Boolean, val local: Boolean) : BrowserError

    /** An encrypted archive; [archive] is the archive file. */
    data class PasswordRequired(val archive: VfsPath, val wrong: Boolean) : BrowserError
    data object Unsupported : BrowserError
    data class Other(val message: String) : BrowserError

    /** Login, server identity or connectivity problem of a remote connection. */
    data class Remote(val error: VfsException, val connectionId: Long?) : BrowserError
}

sealed interface BrowserEvent {
    data class AlreadyExists(val name: String) : BrowserEvent
    data class Failed(val reason: String) : BrowserEvent
    data class RenameFailed(val count: Int, val firstReason: String) : BrowserEvent

    /** Items went to the recycle bin; offers undo. */
    data class Trashed(val paths: List<VfsPath>) : BrowserEvent
    data class BookmarkChanged(val added: Boolean) : BrowserEvent
    data class Queued(val count: Int) : BrowserEvent
}

data class BrowserUiState(
    val path: VfsPath,
    val title: String,
    val crumbs: List<Crumb>,
    /** Visible entries after filtering and sorting; null while the first listing of [path] loads. */
    val entries: List<FileEntry>?,
    val isRefreshing: Boolean,
    val error: BrowserError?,
    val viewOptions: ResolvedViewOptions,
    val selection: Set<VfsPath>,
    /** Whether the selected items can be moved, renamed and deleted (not inside archives). */
    val selectionWritable: Boolean = true,
    /** False for read-only locations like library categories: no new files, no pasting. */
    val canWrite: Boolean = true,
    /** Item to scroll into view once it appears (e.g. right after creating or renaming it). */
    val reveal: VfsPath? = null,
    /** Folder of entries that need it to be told apart: same-named files in a library category. */
    val locations: Map<VfsPath, String> = emptyMap(),
    /** A drag selection is in progress: selection mode stays, also with nothing selected (see [selectionMode]). */
    val dragging: Boolean = false,
) {
    // Leaving selection mode mid-drag would hide the action bar, shift the list under the finger and select again.
    val selectionMode: Boolean get() = selection.isNotEmpty() || dragging
    val selectedEntries: List<FileEntry> get() = entries.orEmpty().filter { it.path in selection }
}

private data class Listing(
    val path: VfsPath,
    val entries: List<FileEntry>?,
    val refreshing: Boolean,
    val error: BrowserError?,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BrowserViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val registry: VfsRegistry,
    private val viewOptionsRepository: ViewOptionsRepository,
    private val settings: SettingsRepository,
    private val storageVolumes: StorageVolumes,
    private val operations: OperationsController,
    private val clipboard: FileClipboard,
    private val trash: TrashRepository,
    private val bookmarks: BookmarkRepository,
    private val openWith: OpenWithController,
    private val opener: FileOpener,
    private val labels: LocationLabels,
    private val mediaIndex: MediaIndex,
    private val passwords: ArchivePasswords,
    private val archives: ArchiveFileSystem,
    private val player: PlayerController,
    private val connections: ConnectionRepository,
    private val copies: LocalCopies,
    private val elevated: ElevatedAccessManager,
    private val listingCache: FolderListings,
    private val remoteProviders: RemoteProviders,
) : ViewModel() {
    private var startPath = VfsPath.parse(savedStateHandle.toRoute<BrowserRoute>().path)

    /**
     * A server's start folder (e.g. the SFTP login folder) is asked for before the browser opens. When the server
     * couldn't be asked (not trusted yet, login failed), it opens at the root with the problem; once that is solved,
     * the start folder is looked up after all.
     */
    private var startFolderPending = false

    private val history = MutableStateFlow(
        savedStateHandle.get<ArrayList<String>>(KEY_HISTORY)?.map(VfsPath::parse)?.ifEmpty { null } ?: listOf(startPath),
    )
    private val current: StateFlow<VfsPath> = history.map { it.last() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, history.value.last())

    // A folder seen before starts with its last listing, so the screen opens complete (see FolderListings).
    private val listing = MutableStateFlow(Listing(current.value, entries = listingCache[current.value], refreshing = false, error = null))
    private val reloadRequests = MutableSharedFlow<Boolean>(extraBufferCapacity = 1) // value = user-initiated
    private val selection = MutableStateFlow<Set<VfsPath>>(emptySet())
    /** A drag selection is in progress (see [BrowserUiState.dragging]). */
    private val dragging = MutableStateFlow(false)
    private val reveal = MutableStateFlow<VfsPath?>(null)
    private val volumes = MutableStateFlow(storageVolumes.lastKnown)
    private val scrollPositions = mutableMapOf<VfsPath, Pair<Int, Int>>()

    private var resumedOnce = false

    private val _events = Channel<BrowserEvent>(Channel.BUFFERED)
    val events: Flow<BrowserEvent> = _events.receiveAsFlow()

    val backBehavior: StateFlow<BackBehavior> =
        settings.backBehavior.stateIn(viewModelScope, SharingStarted.Eagerly, BackBehavior.HISTORY)
    val viewSheetTab: StateFlow<ViewSheetTab> =
        settings.viewSheetTab.stateIn(viewModelScope, SharingStarted.Eagerly, ViewSheetTab.FOLDER)
    val globalViewOptions: StateFlow<ViewOptions> =
        viewOptionsRepository.global.stateIn(viewModelScope, SharingStarted.Eagerly, ViewOptions())

    val clipboardContent: StateFlow<ClipboardContent?> = clipboard.content

    /** Whether previews may load in the current folder (network shares can turn them off). */
    val thumbnailsAllowed: StateFlow<Boolean> = combine(current, settings.viewers) { path, viewers ->
        viewers.networkThumbnails || !RemotePaths.isRemote(path)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Changes when an archive password was entered, so previews that failed reload. */
    val contentGeneration: StateFlow<Int> = passwords.generation
    val operationSettings: StateFlow<OperationSettings> = operations.operationSettings

    val isBookmarked: StateFlow<Boolean> = combine(current, bookmarks.bookmarks) { path, list -> list.any { it.path == path } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Whether the selected items can go to the recycle bin. */
    val canTrashSelection: Boolean get() = selection.value.let { sel -> sel.isNotEmpty() && sel.all(trash::supports) }

    /** Null until loaded; entries are never shown with options that weren't resolved for their folder. */
    private val optionsSnapshot: StateFlow<ViewOptionsSnapshot?> = listingCache.viewOptions

    val uiState: StateFlow<BrowserUiState> = combine(
        combine(history, listing, reveal, ::Triple),
        optionsSnapshot,
        combine(selection, dragging, ::Pair),
        volumes,
    ) { (hist, list, revealPath), snapshot, (selected, drag), vols ->
        buildState(hist, list, revealPath, snapshot, selected, vols).copy(dragging = drag)
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialState())

    /**
     * Built right here (on the main thread) when everything is already known, so the first frame shows the
     * folder's content instead of a loading screen that is replaced in the middle of the opening animation.
     */
    private fun initialState(): BrowserUiState {
        val snapshot = optionsSnapshot.value
        val vols = volumes.value
        if (listing.value.entries != null && snapshot != null && (vols.isNotEmpty() || current.value.scheme != VfsPath.SCHEME_FILE)) {
            return buildState(history.value, listing.value, null, snapshot, emptySet(), vols)
        }
        return BrowserUiState(
            path = current.value, title = current.value.name, crumbs = emptyList(), entries = null,
            isRefreshing = false, error = null, viewOptions = DEFAULT_RESOLVED, selection = emptySet(),
        )
    }

    /**
     * Whether the browser handles a back press itself (instead of leaving the screen). Kept apart from
     * [uiState], which is built off the main thread: it must be current the moment a back press arrives.
     */
    val canHandleBack: StateFlow<Boolean> = combine(history, selection, backBehavior, volumes) { hist, selected, back, vols ->
        selected.isNotEmpty() || when (back) {
            BackBehavior.HISTORY -> hist.size > 1
            BackBehavior.PARENT -> parentWithinVolume(hist.last(), vols) != null
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The second of two panes side by side: it opens where it was last, and remembers that. */
    val isSecondPane: Boolean = savedStateHandle.get<Boolean>(KEY_SECOND_PANE) == true

    init {
        if (isSecondPane) {
            viewModelScope.launch {
                // Only when starting fresh: after rotation or process death the pane's own history is back.
                if (savedStateHandle.get<ArrayList<String>>(KEY_HISTORY) == null) {
                    settings.secondPanePath.first()?.let { runCatching { VfsPath.parse(it) }.getOrNull() }?.let { last ->
                        if (last != current.value) history.value = listOf(last)
                    }
                }
                current.collect { settings.setSecondPanePath(it.toString()) }
            }
        }
        viewModelScope.launch {
            history.collect { savedStateHandle[KEY_HISTORY] = ArrayList(it.map(VfsPath::toString)) }
        }
        // Extended access (Shizuku/root) connected: folders that were closed to the app may open now.
        viewModelScope.launch {
            elevated.state.drop(1).collect { state ->
                if (state == ElevatedState.Connected && current.value.scheme == VfsPath.SCHEME_FILE) reloadRequests.emit(false)
            }
        }
        // USB drives and SD cards come and go while the app is open.
        viewModelScope.launch {
            var first = true
            storageVolumes.observe().collect { vols ->
                volumes.value = vols
                if (!first && current.value.scheme == VfsPath.SCHEME_FILE) reloadRequests.emit(false)
                first = false
            }
        }
        viewModelScope.launch {
            combine(current, reloadRequests.onStart { emit(false) }, ::Pair).collectLatest { (path, userInitiated) ->
                load(path, userInitiated)
            }
        }
        // Reload when a background operation changed the folder on screen (FolderListings drops what it cached).
        viewModelScope.launch {
            operations.engine.changes.collect { changed ->
                // Library categories gather files from everywhere, so any change may affect them.
                if (current.value in changed || isLibrary(current.value)) reloadRequests.emit(false)
            }
        }
        // An archive got its password: show its content now.
        viewModelScope.launch {
            passwords.unlocked.collect { archive ->
                val path = current.value
                if (path.scheme == ArchivePaths.SCHEME && ArchivePaths.archiveOf(path) == archive) reloadRequests.emit(false)
            }
        }
        viewModelScope.launch {
            mediaIndex.updates.collect { if (isLibrary(current.value)) reloadRequests.emit(false) }
        }
    }

    // Navigating away cancels this (collectLatest), also while a slow share or a big archive is still opening.
    private suspend fun load(path: VfsPath, userInitiated: Boolean) = coroutineScope {
        listing.update {
            if (it.path == path) it.copy(refreshing = userInitiated)
            else Listing(path, entries = listingCache[path], refreshing = false, error = null)
        }
        val started = System.currentTimeMillis()
        if (path.scheme == ArchivePaths.SCHEME) launch { runCatching { passwords.askIfLocked(ArchivePaths.archiveOf(path)) } }
        val opensServerRoot = path == startPath && path.isRoot && history.value.size == 1 && RemotePaths.isRemote(path)
        val result = try {
            if (startFolderPending && opensServerRoot) {
                val start = startFolderOf(path)
                startFolderPending = false
                if (start != path) {
                    // Replaces the root, which loads the start folder instead.
                    history.value = listOf(start)
                    return@coroutineScope
                }
            }
            // Shown from the cache (or still on screen) until now; see withKnownCounts.
            val previous = listing.value.entries?.takeIf { listing.value.path == path && countsFolders(path) }
            val entries = registry.fileSystemFor(path).list(path).let { if (previous != null) withKnownCounts(it, previous) else it }
            listingCache[path] = entries
            Listing(path, entries, refreshing = false, error = null)
        } catch (e: VfsException) {
            Listing(path, entries = null, refreshing = false, error = e.toBrowserError(path))
        }
        if (opensServerRoot && result.error is BrowserError.Remote) startFolderPending = true
        // Local listings finish in milliseconds; keep the pull-to-refresh indicator long enough to read as feedback.
        if (userInitiated) delay(MIN_REFRESH_MILLIS - (System.currentTimeMillis() - started))
        listing.value = result
        // Drop selections of files that vanished.
        val present = result.entries.orEmpty().mapTo(HashSet()) { it.path }
        selection.update { sel -> sel.filterTo(HashSet()) { it in present } }
        if (result.entries != null && countsFolders(path)) countFolders(path, result.entries)
    }

    private suspend fun countsFolders(path: VfsPath): Boolean =
        RemotePaths.isRemote(path) && settings.viewers.first().networkFolderCounts

    /**
     * Fills in how many items the folders in [entries] hold, which remote listings don't tell, one folder at a
     * time in the order shown. Runs as part of [load], so opening another folder, going back or refreshing
     * cancels it; each folder gets a time limit, so one huge or stuck folder doesn't hold up the rest.
     */
    private suspend fun countFolders(path: VfsPath, entries: List<FileEntry>) {
        val viewers = settings.viewers.first()
        val fs = registry.fileSystemFor(path)
        val options = optionsSnapshot.value?.resolve(path.toString())?.options
        val folders = (if (options != null) FileListing.apply(entries, options) else entries).filter { it.isDirectory }
        val limit = viewers.networkFolderCountMillis
        for (folder in folders) {
            val count = withTimeoutOrNull(limit) {
                try {
                    fs.list(folder.path).size
                } catch (_: VfsException) {
                    null
                }
            } ?: continue
            if (count == folder.childCount) continue
            listing.update { current ->
                if (current.path != path) return@update current
                current.copy(entries = current.entries?.map { if (it.path == folder.path) it.copy(childCount = count) else it })
            }
            listing.value.takeIf { it.path == path }?.entries?.let { listingCache[path] = it }
        }
    }

    /** Remote folders don't come with item counts: keep the ones counted before until they are counted again. */
    private fun withKnownCounts(entries: List<FileEntry>, previous: List<FileEntry>): List<FileEntry> {
        val known = previous.mapNotNull { e -> e.childCount?.let { e.path to it } }.toMap()
        if (known.isEmpty()) return entries
        return entries.map { entry ->
            if (entry.isDirectory && entry.childCount == null) known[entry.path]?.let { entry.copy(childCount = it) } ?: entry else entry
        }
    }

    /** Where the connection of the server root [root] starts; [root] itself if the connection is gone. */
    private suspend fun startFolderOf(root: VfsPath): VfsPath {
        // From the database: right after trusting the server, the cached connections don't know that yet.
        val connection = RemotePaths.connectionId(root)?.let { connections.connection(it) } ?: return root
        return remoteProviders.startPath(connection)
    }

    private fun buildState(
        hist: List<VfsPath>,
        list: Listing,
        revealPath: VfsPath?,
        snapshot: ViewOptionsSnapshot?,
        selected: Set<VfsPath>,
        vols: List<VolumeInfo>,
    ): BrowserUiState {
        val path = hist.last()
        val crumbs = crumbsFor(path, vols)
        val sameFolder = list.path == path
        val options = snapshot?.resolve(path.toString()) ?: DEFAULT_RESOLVED
        val entries = if (sameFolder && snapshot != null) list.entries?.let { FileListing.apply(it, options.options) } else null
        return BrowserUiState(
            path = path,
            title = crumbs.last().label,
            crumbs = crumbs,
            entries = entries,
            isRefreshing = sameFolder && list.refreshing,
            error = if (sameFolder) list.error else null,
            viewOptions = options,
            selection = selected,
            selectionWritable = selected.all { writable(it) },
            canWrite = runCatching { Capability.WRITE in registry.fileSystemFor(path).capabilities }.getOrDefault(false),
            reveal = revealPath,
            locations = if (isLibrary(path) && entries != null) duplicateLocations(entries, vols) else emptyMap(),
        )
    }

    /** Library categories gather files from everywhere: same-named ones get their folder shown. */
    private fun duplicateLocations(entries: List<FileEntry>, vols: List<VolumeInfo>): Map<VfsPath, String> {
        val counts = entries.groupingBy { it.name }.eachCount()
        return entries.filter { (counts[it.name] ?: 0) > 1 }.associate { entry ->
            val folder = entry.path.parent ?: entry.path
            val volume = storageVolumes.volumeOf(folder, vols)
            val label = if (volume == null) folder.path
            else folder.segments.drop(volume.root.segments.size).joinToString("/").ifEmpty { volume.label }
            entry.path to label
        }
    }

    private fun VfsException.toBrowserError(path: VfsPath): BrowserError = when (this) {
        is VfsException.NotFound -> if (isOnRemovedVolume(path)) BrowserError.VolumeRemoved else BrowserError.NotFound
        is VfsException.AccessDenied -> BrowserError.AccessDenied(
            restrictedByAndroid = isAndroidRestricted(path),
            local = path.scheme == VfsPath.SCHEME_FILE,
        )
        is VfsException.PasswordRequired -> BrowserError.PasswordRequired(this.path, wrong)
        is VfsException.AuthFailed, is VfsException.Untrusted, is VfsException.Unreachable ->
            BrowserError.Remote(this, RemotePaths.connectionId(path))
        is VfsException.Unsupported -> if (RemotePaths.isRemote(path)) BrowserError.Other(message.orEmpty()) else BrowserError.Unsupported
        else -> if (RemotePaths.isRemote(path)) BrowserError.Remote(this, RemotePaths.connectionId(path))
        else BrowserError.Other(message ?: javaClass.simpleName)
    }

    // Removable volumes are mounted at /storage/<id>, or at /mnt/media_rw/<id> when Android doesn't mark them
    // visible (some USB drives); internal storage is /storage/emulated/<user>.
    private fun isOnRemovedVolume(path: VfsPath): Boolean {
        if (path.scheme != VfsPath.SCHEME_FILE) return false
        val s = path.segments
        val removable = (s.size >= 2 && s[0] == "storage" && s[1] != "emulated" && s[1] != "self") ||
            (s.size >= 3 && s[0] == "mnt" && s[1] == "media_rw")
        return removable && storageVolumes.volumeOf(path, volumes.value) == null
    }

    private fun isAndroidRestricted(path: VfsPath): Boolean {
        val segments = path.segments
        val idx = segments.indexOf("Android")
        return idx >= 0 && segments.getOrNull(idx + 1) in setOf("data", "obb")
    }

    private fun isLibrary(path: VfsPath) = path.scheme == LibraryFileSystem.SCHEME

    private fun writable(path: VfsPath) =
        runCatching { Capability.WRITE in registry.fileSystemFor(path).capabilities }.getOrDefault(false)

    private fun crumbsFor(path: VfsPath, vols: List<VolumeInfo>): List<Crumb> {
        if (path.scheme == ArchivePaths.SCHEME) {
            // The archive's own location, then the archive (standing for its root), then the folders inside.
            val archive = ArchivePaths.archiveOf(path)
            val outside = crumbsFor(archive, vols).dropLast(1)
            val inside = path.lineage().map { Crumb(if (it.isRoot) archive.name else it.name, it) }
            return outside + inside
        }
        connections.cached(path)?.let { connection ->
            return path.lineage().map { Crumb(if (it.isRoot) connection.displayName else it.name, it) }
        }
        labels.labelFor(path)?.let { label ->
            // Virtual locations: their own label, below the (unlisted) root.
            return path.lineage().drop(1).map { Crumb(labels.labelFor(it) ?: it.name, it) }.ifEmpty { listOf(Crumb(label, path)) }
        }
        val volume = storageVolumes.volumeOf(path, vols)
        val lineage = path.lineage()
        if (volume == null) return lineage.map { Crumb(if (it.isRoot) "/" else it.name, it) }
        return lineage.drop(volume.root.segments.size).mapIndexed { i, p ->
            Crumb(if (i == 0) volume.label else p.name, p)
        }
    }

    /** Parent folder, unless we are at a volume root (going up from there leaves the browser). */
    private fun parentWithinVolume(path: VfsPath, vols: List<VolumeInfo>): VfsPath? {
        val volume = storageVolumes.volumeOf(path, vols)
        if (volume != null && volume.root == path) return null
        // Up from an archive's top level is the folder that holds the archive.
        if (path.scheme == ArchivePaths.SCHEME && path.isRoot) return ArchivePaths.archiveOf(path).parent
        // Library categories have no folder above them (their common root isn't a place to show).
        if (isLibrary(path)) return path.parent?.takeUnless { it.isRoot }
        return path.parent
    }

    // --- Navigation ---

    fun open(entry: FileEntry) {
        if (uiState.value.selectionMode) {
            toggleSelection(entry.path)
        } else if (entry.isDirectory) {
            navigateTo(entry.path)
        } else {
            openFile(entry)
        }
    }

    fun navigateTo(path: VfsPath) {
        if (path == current.value) return
        selection.value = emptySet()
        history.update { it + path }
    }

    /** Starts over at [path] as if the browser had been opened there (the second pane, from its home screen). */
    fun openRoot(path: VfsPath) {
        startPath = path
        startFolderPending = false
        selection.value = emptySet()
        history.value = listOf(path)
    }

    /** The folder a back press would show, or null if back does something else (e.g. clears the selection). */
    fun backDestination(): VfsPath? {
        if (selection.value.isNotEmpty()) return null
        return when (backBehavior.value) {
            BackBehavior.HISTORY -> history.value.let { if (it.size > 1) it[it.size - 2] else null }
            BackBehavior.PARENT -> parentWithinVolume(current.value, volumes.value)
        }
    }

    /** Full state of [path] as it would look after navigating there, used to draw it under a back gesture. */
    suspend fun previewState(path: VfsPath): BrowserUiState {
        val list = listingCache[path]?.let { Listing(path, it, refreshing = false, error = null) } ?: try {
            val entries = registry.fileSystemFor(path).list(path)
            listingCache[path] = entries
            Listing(path, entries, refreshing = false, error = null)
        } catch (e: VfsException) {
            Listing(path, entries = null, refreshing = false, error = e.toBrowserError(path))
        }
        val snapshot = optionsSnapshot.filterNotNull().first()
        return withContext(Dispatchers.Default) {
            buildState(listOf(path), list, null, snapshot, emptySet(), volumes.value)
        }
    }

    /** Returns true if the back press was consumed inside the browser. */
    fun onBack(): Boolean {
        if (selection.value.isNotEmpty()) {
            selection.value = emptySet()
            return true
        }
        return when (backBehavior.value) {
            BackBehavior.HISTORY -> {
                if (history.value.size <= 1) return false
                history.update { it.dropLast(1) }
                true
            }
            BackBehavior.PARENT -> {
                val parent = parentWithinVolume(current.value, volumes.value) ?: return false
                history.update { it + parent }
                true
            }
        }
    }

    fun refresh() {
        reloadRequests.tryEmit(true)
    }

    /** Silent reload when coming back to the app; skips the very first resume (initial load runs anyway). */
    fun onResume() {
        if (resumedOnce) reloadRequests.tryEmit(false)
        resumedOnce = true
    }

    fun scrollPositionFor(path: VfsPath): Pair<Int, Int> = scrollPositions[path] ?: (0 to 0)
    fun saveScrollPosition(path: VfsPath, index: Int, offset: Int) {
        scrollPositions[path] = index to offset
    }

    // --- Selection ---

    /** The item tapped or long-pressed last: a long press on another item selects the range from it. */
    private var lastTouched: VfsPath? = null
    private var drag: DragSelection<VfsPath>? = null

    fun toggleSelection(path: VfsPath) {
        selection.update { if (path in it) it - path else it + path }
        lastTouched = path
    }

    /** Everything, or nothing if everything is selected already. */
    fun toggleSelectAll() {
        val all = uiState.value.entries.orEmpty().mapTo(HashSet()) { it.path }
        selection.value = if (selection.value.containsAll(all)) emptySet() else all
    }

    fun invertSelection() {
        val all = uiState.value.entries.orEmpty().map { it.path }
        selection.update { sel -> all.filterNotTo(HashSet()) { it in sel } }
    }

    /** A long press on [entry] of the shown [entries]; see [DragSelection]. */
    fun beginDragSelection(entries: List<FileEntry>, entry: FileEntry) {
        val paths = entries.map(FileEntry::path)
        val started = DragSelection.begin(paths, selection.value, paths.indexOf(entry.path), lastTouched)
        if (started == null) return toggleSelection(entry.path)
        drag = started
        dragging.value = true
        selection.value = started.selectionTo(paths.indexOf(entry.path))
        lastTouched = entry.path
    }

    /** Moves the end of the drag selection to the item at [index]; true if the selection changed. */
    fun dragSelectionTo(index: Int): Boolean {
        val d = drag ?: return false
        if (index == d.end) return false
        val before = selection.value
        selection.value = d.selectionTo(index)
        lastTouched = d.endItem
        return selection.value != before
    }

    fun endDragSelection() {
        val finished = drag?.finish()
        drag = null
        dragging.value = false
        if (finished != null) selection.value = finished
    }

    fun clearSelection() {
        drag = null
        dragging.value = false
        selection.value = emptySet()
        lastTouched = null
    }

    // --- Simple file operations (long-running ones move to the background ops engine) ---

    fun createFolder(name: String) = mutate(name) { fs, dir -> fs.createDirectory(dir.child(name)); dir.child(name) }
    fun createFile(name: String) = mutate(name) { fs, dir -> fs.createFile(dir.child(name)); dir.child(name) }

    fun rename(entry: FileEntry, newName: String) {
        if (newName == entry.name) return
        // The entry's own file system: in a library category the folder shown is not where the file lives.
        mutate(newName, scan = listOfNotNull(entry.path)) { _, _ -> registry.fileSystemFor(entry.path).rename(entry.path, newName) }
        selection.value = emptySet()
    }

    /**
     * What [rule] would do to the selected items, in the order they are shown. Clashes with other files are
     * checked against the full listing (hidden files too) when the items are in the folder shown.
     */
    fun previewBatchRename(rule: RenameRule): Result<List<RenamePreview>> {
        val selected = uiState.value.selectedEntries.map { it.path }
        val dir = current.value
        val names = listing.value.entries?.takeIf { listing.value.path == dir }?.mapTo(HashSet()) { it.name }
        return BatchRename.preview(selected, rule) { path -> names.takeIf { path.parent == dir } }
    }

    /** [rememberOptions] keeps the options of [rule] as the ones the advanced screen starts with. */
    fun batchRename(rule: RenameRule, rememberOptions: Boolean) {
        val previews = previewBatchRename(rule).getOrNull() ?: return
        selection.value = emptySet()
        viewModelScope.launch {
            if (rememberOptions) settings.setRenameOptions(rule.regex, rule.matchCase, rule.includeExtension)
            val failed = withContext(Dispatchers.IO) { BatchRename.apply(registry, previews) }
            val renamed = previews.filter { it.changed && it.problem == null }
            mediaIndex.scan(renamed.map { it.path } + renamed.mapNotNull { p -> p.path.parent?.child(p.newName) })
            if (failed.isNotEmpty()) _events.send(BrowserEvent.RenameFailed(failed.size, failed.first().second))
            reloadRequests.emit(false)
        }
    }

    fun onRevealed() {
        reveal.value = null
    }

    /** Deletes the selection: to the recycle bin unless [permanently] (or the location has none). */
    fun deleteSelected(permanently: Boolean) {
        val targets = selection.value.toList()
        if (targets.isEmpty()) return
        selection.value = emptySet()
        if (!permanently && targets.all(trash::supports)) {
            operations.start(OperationRequest.Trash(targets))
            _events.trySend(BrowserEvent.Trashed(targets))
        } else {
            operations.start(OperationRequest.Delete(targets))
        }
    }

    /** Restores what a previous [deleteSelected] moved to the recycle bin. */
    fun undoTrash(paths: List<VfsPath>) {
        viewModelScope.launch {
            // The trash job may still be running; wait until its records exist.
            val wanted = paths.toSet()
            val records = withTimeoutOrNull(UNDO_WAIT_MILLIS) {
                trash.items.first { items -> wanted.all { p -> items.any { it.originalPath == p } } }
            } ?: trash.items.first()
            val latest = records.filter { it.originalPath in wanted }
                .groupBy { it.originalPath }.values.map { group -> group.maxBy { it.deletedAt } }
            if (latest.isNotEmpty()) operations.start(OperationRequest.Restore(latest))
        }
    }

    // --- Clipboard ---

    fun copySelection() {
        clipboard.copy(selection.value.toList())
        selection.value = emptySet()
    }

    fun cutSelection() {
        clipboard.cut(selection.value.toList())
        selection.value = emptySet()
    }

    fun paste() {
        val content = clipboard.content.value ?: return
        val destination = current.value
        operations.start(
            if (content.cut) OperationRequest.Move(content.paths, destination)
            else OperationRequest.Copy(content.paths, destination),
        )
        clipboard.clear()
    }

    fun clearClipboard() = clipboard.clear()

    /** Copies (or moves) the selection straight into [destination]: the folder of the other pane. */
    fun transferSelection(destination: VfsPath, move: Boolean) {
        val sources = selection.value.toList()
        if (sources.isEmpty() || destination == current.value) return
        operations.start(if (move) OperationRequest.Move(sources, destination) else OperationRequest.Copy(sources, destination))
        selection.value = emptySet()
    }

    // --- Opening & bookmarks ---

    /** Tap on a file: built-in viewer or default app. */
    fun openFile(entry: FileEntry) {
        viewModelScope.launch { opener.open(entry, current.value, uiState.value.entries, browse = ::navigateTo) }
    }

    /** Whether something is queued in the player, so selected media can be added to it. */
    val playerActive: StateFlow<Boolean> = player.nowPlaying.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Replaces the player queue with the selected audio and video files, in display order, and plays it. */
    fun playSelection() {
        val files = uiState.value.selectedEntries.filter { isQueueable(it) }
        val siblings = listing.value.entries.orEmpty()
        clearSelection()
        if (files.isEmpty()) return
        viewModelScope.launch { player.playAll(files, siblings) }
    }

    /** Adds the selected local audio and video files to the player queue, after the current item or at the end. */
    fun enqueueSelection(next: Boolean) {
        val files = uiState.value.selectedEntries.filter { isQueueable(it) }
        val siblings = listing.value.entries.orEmpty()
        clearSelection()
        viewModelScope.launch {
            player.enqueue(files, siblings, next)
            _events.send(BrowserEvent.Queued(files.size))
        }
    }

    /** "Open with" from the menu: always asks which app. */
    fun openWithChooser(entry: FileEntry) {
        viewModelScope.launch { openWith.open(entry, forceChooser = true) }
    }

    // --- Archives ---

    /** The archive whose content is shown, if the current folder is inside one. */
    val currentArchive: VfsPath? get() = current.value.takeIf { it.scheme == ArchivePaths.SCHEME }?.let(ArchivePaths::archiveOf)

    /** Extracts [archive] next to itself (into a new folder named after it if [intoFolder]), asking for a password first if needed. */
    fun extract(archive: VfsPath, intoFolder: Boolean) {
        val destination = archive.parent ?: return
        selection.value = emptySet()
        viewModelScope.launch {
            val start: () -> Unit = { operations.start(OperationRequest.Extract(archive, destination, intoFolder)) }
            if (archives.needsPassword(archive)) passwords.ask(archive, then = start) else start()
        }
    }

    fun askArchivePassword(archive: VfsPath, wrong: Boolean) = passwords.ask(archive, wrong)

    /** Shares files; those on network shares (or in archives) are fetched to local copies first. */
    fun share(entries: List<FileEntry>, launch: (List<FileEntry>) -> Unit) {
        viewModelScope.launch {
            val local = copies.localEntries(
                entries.filter { !it.isDirectory }, passwords,
                retry = { share(entries, launch) },
                failed = { _events.send(BrowserEvent.Failed(it)) },
            )
            if (!local.isNullOrEmpty()) launch(local)
        }
    }

    /** Accepts the identity a server presented and loads the folder again. */
    fun trustServer(connectionId: Long, fingerprint: String) {
        viewModelScope.launch {
            connections.trust(connectionId, fingerprint)
            reloadRequests.emit(true)
        }
    }

    fun hostOf(connectionId: Long): String = connections.byId.value[connectionId]?.host.orEmpty()

    /** Shows the content of a zip-based file that doesn't open as an archive on tap (e.g. an APK). */
    fun browseArchive(entry: FileEntry) = navigateTo(ArchivePaths.root(entry.path))

    /** Packs the selection into [name] (a zip) in the current folder. */
    fun compressSelection(name: String, password: String?, format: CompressFormat, level: CompressLevel) {
        val sources = selection.value.toList()
        if (sources.isEmpty()) return
        selection.value = emptySet()
        operations.start(OperationRequest.Compress(sources, current.value.child(name), password?.takeIf { format.supportsPassword }, format, format.levelFor(level)))
    }

    /** Suggested zip name: the single selected item's name, or the current folder's. */
    fun suggestedArchiveName(): String {
        val single = selection.value.singleOrNull()
        val base = single?.let { if (uiState.value.entries?.firstOrNull { e -> e.path == it }?.isDirectory == true) it.name else it.name.substringBeforeLast('.') }
        return base ?: labelFor(current.value)
    }

    fun openAs(entry: FileEntry, mime: String) {
        viewModelScope.launch { openWith.openAs(entry, mime) }
    }

    fun toggleBookmark(path: VfsPath = current.value) {
        viewModelScope.launch {
            val exists = bookmarks.bookmarks.first().any { it.path == path }
            if (exists) bookmarks.remove(path) else bookmarks.add(path, labels.bookmarkLabelFor(path) ?: labelFor(path))
            _events.send(BrowserEvent.BookmarkChanged(added = !exists))
        }
    }

    /** Folder name, or the volume label for a volume root, or the name of a virtual location. */
    fun labelFor(path: VfsPath): String = labels.labelFor(path)
        ?: storageVolumes.volumeOf(path, volumes.value)?.takeIf { it.root == path }?.label ?: path.name.ifEmpty { "/" }

    /** Runs a quick change in the current folder, reloads it and reveals the returned path. */
    private fun mutate(name: String, scan: List<VfsPath> = emptyList(), block: suspend (FileSystem, VfsPath) -> VfsPath) {
        val dir = current.value
        viewModelScope.launch {
            try {
                val result = block(registry.fileSystemFor(dir), dir)
                reveal.value = result
                mediaIndex.scan(scan + result)
            } catch (_: VfsException.AlreadyExists) {
                _events.send(BrowserEvent.AlreadyExists(name))
            } catch (e: VfsException) {
                _events.send(BrowserEvent.Failed(e.message ?: name))
            }
            reloadRequests.emit(false)
        }
    }

    // --- View options ---

    fun updateFolderOptions(transform: (ViewOptions) -> ViewOptions) {
        val path = current.value.toString()
        viewModelScope.launch { viewOptionsRepository.updateFolder(path, transform) }
    }

    fun updateGlobalOptions(transform: (ViewOptions) -> ViewOptions) {
        viewModelScope.launch { viewOptionsRepository.updateGlobal(transform) }
    }

    fun resetFolderOptions() {
        val path = current.value.toString()
        viewModelScope.launch { viewOptionsRepository.resetFolder(path) }
    }

    private companion object {
        const val KEY_HISTORY = "history"
        const val MIN_REFRESH_MILLIS = 600L
        const val UNDO_WAIT_MILLIS = 5_000L
        val DEFAULT_RESOLVED = ResolvedViewOptions(ViewOptions(), isFolderOverride = false)
    }
}

/** Set in a browser's arguments: it is the second of two panes (see [BrowserViewModel.isSecondPane]). */
internal const val KEY_SECOND_PANE = "secondPane"

/** Audio and video files the player can queue (streaming from other locations isn't supported yet). */
fun isQueueable(entry: FileEntry): Boolean =
    !entry.isDirectory && (entry.kind == FileKind.AUDIO || entry.kind == FileKind.VIDEO) &&
        (entry.path.scheme == VfsPath.SCHEME_FILE || RemotePaths.isRemote(entry.path))
