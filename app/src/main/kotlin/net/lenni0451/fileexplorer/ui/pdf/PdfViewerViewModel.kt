package net.lenni0451.fileexplorer.ui.pdf

import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import net.lenni0451.fileexplorer.ui.common.localEntries
import android.content.Context
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import net.lenni0451.fileexplorer.vfs.cancellableIo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.db.DocumentPositionDao
import net.lenni0451.fileexplorer.core.data.db.DocumentPositionEntity
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.navigation.PdfViewerRoute
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.toFile
import java.io.FileInputStream
import java.nio.channels.FileChannel
import javax.inject.Inject

sealed interface PdfViewerState {
    data object Loading : PdfViewerState

    /** The document is protected; [wrong] after a password that didn't fit. */
    data class Password(val wrong: Boolean) : PdfViewerState

    /** Protected, and this Android version's renderer can't open protected documents. */
    data object ProtectedUnsupported : PdfViewerState
    data class Failed(val reason: String) : PdfViewerState

    /** The user cancelled fetching the document. */
    data object Cancelled : PdfViewerState
    data class Ready(val document: PdfDocument) : PdfViewerState
}

/** Where the reader is: [page], how far into it ([pageOffset], a fraction), the zoom and sideways position. */
data class ReadingPosition(val page: Int, val pageOffset: Float, val zoom: Float, val offsetX: Float)

/** One search hit: its page and the boxes of its lines there, in PDF points. */
class SearchMatch(val page: Int, val bounds: List<RectF>)

data class SearchState(
    val query: String = "",
    val matches: List<SearchMatch> = emptyList(),
    /** Index into [matches] of the one being shown, -1 before there is one. */
    val current: Int = -1,
    /** Still going through the pages. */
    val running: Boolean = false,
    /** Counts next/previous presses, so the same match is shown again after scrolling away from it. */
    val steps: Int = 0,
)

@HiltViewModel
class PdfViewerViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val copies: LocalCopies,
    private val passwords: ArchivePasswords,
    private val openWithController: OpenWithController,
    private val settings: SettingsRepository,
    private val positions: DocumentPositionDao,
    @ApplicationScope private val appScope: CoroutineScope,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<PdfViewerRoute>()
    val path: VfsPath = VfsPath.parse(route.path)
    val title: String = route.title ?: path.name
    val entry = FileEntry(path, isDirectory = false)

    private val _state = MutableStateFlow<PdfViewerState>(PdfViewerState.Loading)
    val state: StateFlow<PdfViewerState> = _state.asStateFlow()

    private val _outline = MutableStateFlow<List<OutlineItem>>(emptyList())

    /** The document's table of contents; empty when it has none. */
    val outline: StateFlow<List<OutlineItem>> = _outline.asStateFlow()

    private val _search = MutableStateFlow(SearchState())
    val search: StateFlow<SearchState> = _search.asStateFlow()

    val lockScrollAxis: StateFlow<Boolean> = settings.viewers
        .map { it.pdfLockScrollAxis }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setLockScrollAxis(value: Boolean) = viewModelScope.launch { settings.setPdfLockScrollAxis(value) }

    /** The page shown at the top, kept across rotation and process death. */
    var page: Int
        get() = savedStateHandle[KEY_PAGE] ?: 0
        set(value) {
            savedStateHandle[KEY_PAGE] = value
        }

    private var loading: Job? = null
    private var structure: Deferred<PdfStructure?>? = null

    /** The structure isn't thread-safe: one call at a time. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val structureDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var searching: Job? = null
    private var saving: Job? = null

    /** The stored position, handed out once to the freshly opened document. */
    private var restore: ReadingPosition? = null
    private var position: ReadingPosition? = null
    private var remember = false
    private var unsaved = false

    init {
        load(null)
    }

    fun submitPassword(password: String) = load(password)

    fun retry() = load(null)

    private fun load(password: String?) {
        loading?.cancel()
        (_state.value as? PdfViewerState.Ready)?.document?.close()
        _state.value = PdfViewerState.Loading
        loading = viewModelScope.launch {
            var ownedDocument: PdfDocument? = null
            var ownedOutline: ParcelFileDescriptor? = null
            try {
                _state.value = try {
                    val fd = open()
                    // The outline is read from a second descriptor: the renderer owns the first one.
                    ownedOutline = runCatching { fd.dup() }.getOrNull()
                    val document = PdfDocument.open(fd, password)
                    ownedDocument = document
                    remember = settings.viewers.first().pdfRememberPosition
                    // Only a fresh open: after rotation or process death the screen keeps its own position.
                    if (remember && savedStateHandle.get<Boolean>(KEY_RESTORED) != true) {
                        restore = withContext(Dispatchers.IO) { positions.get(path.toString()) }?.let {
                            ReadingPosition(it.page, it.pageOffset, it.zoom, it.offsetX)
                        }
                    }
                    savedStateHandle[KEY_RESTORED] = true
                    coroutineContext.ensureActive()
                    ownedOutline?.let(::loadOutline)
                    ownedOutline = null
                    PdfViewerState.Ready(document).also { ownedDocument = null }
                } catch (e: PdfPasswordException) {
                    PdfViewerState.Password(e.wrong)
                } catch (_: PdfProtectedException) {
                    PdfViewerState.ProtectedUnsupported
                } catch (e: VfsException.PasswordRequired) {
                    // A PDF in an encrypted archive: the archive's password first, then this again.
                    passwords.ask(e.path, e.wrong) { retry() }
                    PdfViewerState.Failed(e.message ?: "")
                } catch (_: kotlinx.coroutines.CancellationException) {
                    ensureActive() // Unless only the download was cancelled, this load is over.
                    PdfViewerState.Cancelled
                } catch (e: Exception) {
                    PdfViewerState.Failed(e.message ?: e.javaClass.simpleName)
                }
            } finally {
                ownedDocument?.close()
                runCatching { ownedOutline?.close() }
            }
        }
    }

    /** Reads the outline and keeps the structure for links; the mapping outlives the descriptor. */
    private fun loadOutline(fd: ParcelFileDescriptor) {
        structure = viewModelScope.async(structureDispatcher) {
            val structure = fd.use {
                runCatching {
                    FileInputStream(it.fileDescriptor).channel.use { channel ->
                        val size = channel.size()
                        if (size <= 0 || size > Int.MAX_VALUE) null else PdfStructure(channel.map(FileChannel.MapMode.READ_ONLY, 0, size))
                    }
                }.getOrNull()
            }
            _outline.value = structure?.outline().orEmpty()
            structure
        }.also { task ->
            // A cancelled scope may never enter the async body and its use block.
            task.invokeOnCompletion { runCatching { fd.close() } }
        }
    }

    /**
     * The links on [page] of [document]: the annotations read here (the platform's renderer misses links within
     * the document on some versions, and has no links at all before Android 15), plus any other ones it finds.
     */
    suspend fun links(document: PdfDocument, page: Int): List<PdfLink> {
        val own = structure?.await()?.let { s -> withContext(structureDispatcher) { s.links(page) } }.orEmpty().map { link ->
            PdfLink(listOf(RectF(link.rect.left, link.rect.top, link.rect.right, link.rect.bottom)), link.page, link.top, link.uri)
        }
        if (!pdfTextSupported()) return own
        val platform = document.links(page).filter { other ->
            own.none { mine -> mine.bounds.any { a -> other.bounds.any { b -> RectF.intersects(a, b) } } }
        }
        return own + platform
    }

    /** The stored position to start at, once; null afterwards or when there is none. */
    fun takeRestore(): ReadingPosition? = restore.also { restore = null }

    /** Remembers where the reader is (written shortly after it stops changing, and when leaving). */
    fun updatePosition(value: ReadingPosition) {
        if (!remember || value == position) return
        position = value
        unsaved = true
        saving?.cancel()
        saving = viewModelScope.launch {
            delay(SAVE_DELAY_MILLIS)
            savePosition()
        }
    }

    private fun savePosition() {
        val value = position ?: return
        unsaved = false
        val key = path.toString()
        // On the app's scope: also when leaving, after this view model's scope is gone.
        appScope.launch(Dispatchers.IO) {
            positions.upsert(DocumentPositionEntity(key, value.page, value.pageOffset, value.zoom, value.offsetX, System.currentTimeMillis()))
            positions.trim(KEEP_POSITIONS)
        }
    }

    // --- Search ---

    /** Searches all pages for [query], starting the results at the match nearest after [fromPage]. */
    fun search(query: String, fromPage: Int) {
        searching?.cancel()
        val document = (_state.value as? PdfViewerState.Ready)?.document
        if (query.isBlank() || document == null || !pdfTextSupported()) {
            _search.value = SearchState(query)
            return
        }
        _search.value = SearchState(query, running = true)
        searching = viewModelScope.launch {
            delay(SEARCH_DELAY_MILLIS) // typing: only once it pauses
            val matches = ArrayList<SearchMatch>()
            for (index in document.pages.indices) {
                val found = document.search(index, query)
                if (found.isEmpty()) continue
                found.forEach { matches += SearchMatch(index, it) }
                val list = matches.toList()
                _search.update { s ->
                    // The first match at or after the page being read is shown as soon as it's found.
                    val current = if (s.current < 0 && index >= fromPage) list.indexOfFirst { it.page >= fromPage } else s.current
                    s.copy(matches = list, current = current)
                }
            }
            _search.update { s -> s.copy(running = false, current = if (s.current < 0 && s.matches.isNotEmpty()) 0 else s.current) }
        }
    }

    /** Shows the next ([step] 1) or previous (-1) match, wrapping around. */
    fun stepMatch(step: Int) {
        _search.update { s ->
            if (s.matches.isEmpty()) s else s.copy(current = Math.floorMod(s.current + step, s.matches.size), steps = s.steps + 1)
        }
    }

    fun closeSearch() {
        searching?.cancel()
        _search.value = SearchState()
    }

    fun openWith() {
        viewModelScope.launch { openWithController.open(entry, forceChooser = true) }
    }

    private val _failures = Channel<String>(Channel.BUFFERED)

    /** Why the document couldn't be fetched for another app, for a message. */
    val failures = _failures.receiveAsFlow()

    /** Hands the document to [launch] as a local file (a copy for ones on shares or in archives). */
    fun withLocalCopy(launch: (FileEntry) -> Unit) {
        viewModelScope.launch {
            copies.localEntries(
                listOf(entry), passwords,
                retry = { withLocalCopy(launch) },
                failed = { _failures.send(it) },
            )?.let { launch(it.single()) }
        }
    }

    /** A descriptor the renderer can seek in: the file itself, the providing app's, or a cached copy. */
    private suspend fun open(): ParcelFileDescriptor = cancellableIo {
        when (path.scheme) {
            VfsPath.SCHEME_FILE -> ParcelFileDescriptor.open(path.toFile(), ParcelFileDescriptor.MODE_READ_ONLY)
            "content" -> {
                val fd = context.contentResolver.openFileDescriptor(path.toString().toUri(), "r")
                // Not every provider hands out seekable descriptors (a pipe has no size); a copy always is one.
                if (fd != null && fd.statSize >= 0) {
                    fd
                } else {
                    fd?.close()
                    ParcelFileDescriptor.open(copies.fileFor(path), ParcelFileDescriptor.MODE_READ_ONLY)
                }
            }
            else -> ParcelFileDescriptor.open(copies.fileFor(path), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    override fun onCleared() {
        // The view model's scope is already cancelled here, so a pending delayed save never ran.
        if (unsaved) savePosition()
        (_state.value as? PdfViewerState.Ready)?.document?.close()
    }

    private companion object {
        const val KEY_PAGE = "page"
        const val KEY_RESTORED = "restored"
        const val SAVE_DELAY_MILLIS = 800L
        const val SEARCH_DELAY_MILLIS = 250L
        const val KEEP_POSITIONS = 500
    }
}
