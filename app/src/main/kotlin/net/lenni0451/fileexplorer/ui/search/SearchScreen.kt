package net.lenni0451.fileexplorer.ui.search

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.automirrored.outlined.ManageSearch
import net.lenni0451.fileexplorer.ui.open.OpenActions
import net.lenni0451.fileexplorer.ui.open.OpenAction
import net.lenni0451.fileexplorer.ops.ContentSearch
import net.lenni0451.fileexplorer.ops.ContentMatch
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.navigation.SearchRoute
import net.lenni0451.fileexplorer.ui.browser.ItemCallbacks
import net.lenni0451.fileexplorer.ui.browser.ListFileItem
import net.lenni0451.fileexplorer.ui.open.FileOpener
import net.lenni0451.fileexplorer.ui.external.ExternalMode
import net.lenni0451.fileexplorer.ui.external.LocalExternalMode
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.NaturalOrder
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.util.ArrayDeque
import javax.inject.Inject

enum class SearchFilter(val label: Int, val matches: (FileEntry) -> Boolean) {
    ALL(R.string.search_filter_all, { true }),
    FOLDERS(R.string.search_filter_folders, { it.isDirectory }),
    IMAGES(R.string.search_filter_images, { it.kind == FileKind.IMAGE }),
    VIDEOS(R.string.search_filter_videos, { it.kind == FileKind.VIDEO }),
    AUDIO(R.string.search_filter_audio, { it.kind == FileKind.AUDIO }),
    DOCUMENTS(R.string.search_filter_documents, {
        it.kind in setOf(FileKind.PDF, FileKind.DOCUMENT, FileKind.SPREADSHEET, FileKind.PRESENTATION, FileKind.TEXT)
    }),
    ARCHIVES(R.string.search_filter_archives, { it.kind == FileKind.ARCHIVE }),
    APKS(R.string.search_filter_apks, { it.kind == FileKind.APK }),
}

data class SearchState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val results: List<FileEntry> = emptyList(),
    val searching: Boolean = false,
    /** Searching inside files instead of their names. */
    val contents: Boolean = false,
    /** For a search inside files: where each result matched. */
    val matches: Map<VfsPath, ContentMatch> = emptyMap(),
)

@OptIn(FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val registry: VfsRegistry,
    private val opener: FileOpener,
    private val settings: SettingsRepository,
    private val openActions: OpenActions,
) : ViewModel() {
    val root: VfsPath = VfsPath.parse(savedStateHandle.toRoute<SearchRoute>().root)

    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(SearchFilter.ALL)
    private val _state = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            combine(query, filter, settings.searchContents, ::Triple).collectLatest { (q, f, contents) ->
                _state.update { it.copy(query = q, filter = f, contents = contents) }
                // Inside files only the text matters (and searching for nothing would read every file).
                val needle = if (contents) q else q.trim()
                if (needle.isEmpty() && (f == SearchFilter.ALL || contents)) {
                    _state.update { it.copy(results = emptyList(), matches = emptyMap(), searching = false) }
                    return@collectLatest
                }
                delay(if (contents) CONTENT_DEBOUNCE_MILLIS else DEBOUNCE_MILLIS)
                search(needle, f, contents)
            }
        }
    }

    fun setQuery(value: String) {
        // Shown right away, not only once the flow above gets to it: the text field reads it, and a late update
        // loses keystrokes and jumps the cursor while typing fast.
        _state.update { it.copy(query = value) }
        query.value = value
    }

    fun setFilter(value: SearchFilter) {
        filter.value = value
    }

    fun setContents(value: Boolean) {
        viewModelScope.launch { settings.setSearchContents(value) }
    }

    fun open(entry: FileEntry) {
        val state = _state.value
        val match = state.matches[entry.path]
        viewModelScope.launch {
            if (state.contents && match != null) {
                // Found inside: the text editor, at the match.
                openActions.emit(OpenAction.EditText(entry.path, match.line, state.query))
            } else {
                // Viewers page through the file's own folder.
                val folder = entry.path.parent ?: return@launch
                opener.open(entry, folder)
            }
        }
    }

    /** Breadth-first walk below [root]; results are published in batches so the list fills while searching. */
    private suspend fun search(needle: String, filter: SearchFilter, contents: Boolean) {
        _state.update { it.copy(results = emptyList(), matches = emptyMap(), searching = true) }
        val found = ArrayList<FileEntry>()
        val matches = HashMap<VfsPath, ContentMatch>()
        withContext(Dispatchers.IO) {
            val queue = ArrayDeque<VfsPath>().apply { add(root) }
            var lastPublish = System.currentTimeMillis()
            while (queue.isNotEmpty() && found.size < MAX_RESULTS) {
                ensureActive()
                val dir = queue.removeFirst()
                val children = try {
                    registry.fileSystemFor(dir).list(dir)
                } catch (_: VfsException) {
                    continue
                }
                for (child in children) {
                    if (child.isDirectory && !child.isSymlink) queue.add(child.path)
                    if (!filter.matches(child)) continue
                    if (contents) {
                        if (!ContentSearch.candidate(child)) continue
                        val match = try {
                            ContentSearch.firstMatch(registry.fileSystemFor(child.path), child, needle)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null // unreadable: not a result
                        }
                        if (match != null) {
                            found += child
                            matches[child.path] = match
                        }
                    } else if (child.name.contains(needle, ignoreCase = true)) {
                        found += child
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastPublish > PUBLISH_INTERVAL_MS) {
                        lastPublish = now
                        val snapshot = found.sortedWith(compareBy<FileEntry> { !it.isDirectory }.thenComparator { a, b -> NaturalOrder.compare(a.name, b.name) })
                        _state.update { it.copy(results = snapshot, matches = HashMap(matches)) }
                    }
                    if (found.size >= MAX_RESULTS) break
                }
            }
        }
        val sorted = found.sortedWith(compareBy<FileEntry> { !it.isDirectory }.thenComparator { a, b -> NaturalOrder.compare(a.name, b.name) })
        _state.update { it.copy(results = sorted, matches = matches, searching = false) }
    }

    private companion object {
        const val DEBOUNCE_MILLIS = 300L
        const val CONTENT_DEBOUNCE_MILLIS = 600L
        const val PUBLISH_INTERVAL_MS = 250L
        const val MAX_RESULTS = 2000
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onOpenFolder: (VfsPath) -> Unit,
    viewModel: SearchViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                title = {
                    TextField(
                        value = state.query,
                        onValueChange = viewModel::setQuery,
                        placeholder = {
                            Text(stringResource(if (state.contents) R.string.search_hint_contents else R.string.search_hint, viewModel.root.name.ifEmpty { "/" }))
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        trailingIcon = {
                            if (state.query.isNotEmpty()) {
                                IconButton(onClick = { viewModel.setQuery("") }) {
                                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_cancel))
                                }
                            }
                        },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus),
                    )
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(top = padding.calculateTopPadding()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).fillMaxSize()) {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Names or contents: a switch of its own, ahead of the type filters.
                FilterChip(
                    selected = state.contents,
                    onClick = { viewModel.setContents(!state.contents) },
                    label = { Text(stringResource(R.string.search_in_contents)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.ManageSearch, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
                SearchFilter.entries.forEach { filter ->
                    FilterChip(
                        selected = state.filter == filter,
                        onClick = { viewModel.setFilter(filter) },
                        label = { Text(stringResource(filter.label)) },
                    )
                }
            }
            if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth()) else Box(Modifier.padding(top = 4.dp))
            val external = LocalExternalMode.current
            val shown = when (external) {
                is ExternalMode.Pick -> state.results.filter { external.accepts(it) }
                is ExternalMode.Save -> state.results.filter { it.isDirectory }
                null -> state.results
            }
            val hasQuery = state.query.isNotBlank() || state.filter != SearchFilter.ALL
            if (hasQuery) {
                Text(
                    when {
                        shown.isNotEmpty() -> pluralStringResource(R.plurals.search_results, shown.size, shown.size)
                        state.searching -> stringResource(R.string.search_searching)
                        else -> stringResource(R.string.search_no_results)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            val callbacks = remember(viewModel, external) {
                ItemCallbacks(
                    onClick = {
                        when {
                            it.isDirectory -> onOpenFolder(it.path)
                            // Picking for another app: a found file is the answer.
                            external is ExternalMode.Pick -> external.onPick(listOf(it))
                            external is ExternalMode.Save -> Unit
                            else -> viewModel.open(it)
                        }
                    },
                    // Long press: show the item in its folder.
                    onLongClick = { entry -> entry.path.parent?.let(onOpenFolder) },
                )
            }
            LazyColumn(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = padding.calculateBottomPadding() + 8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(shown, key = { it.path.toString() }) { entry ->
                    ListFileItem(
                        entry = entry,
                        thumbnails = true,
                        selected = false,
                        selectionMode = false,
                        callbacks = callbacks,
                        subtitleOverride = state.matches[entry.path]?.let { stringResource(R.string.search_match_line, it.line, it.snippet) }
                            ?: entry.path.parent?.let { relativePath(viewModel.root, it) },
                        // With a match shown, the folder moves to a line of its own.
                        location = if (state.matches[entry.path] != null) entry.path.parent?.let { relativePath(viewModel.root, it) } else null,
                    )
                }
            }
        }
    }
}

/** Location of a result relative to the search root, e.g. "DCIM/Camera". */
private fun relativePath(root: VfsPath, folder: VfsPath): String =
    folder.segments.drop(root.segments.size).joinToString("/").ifEmpty { root.name.ifEmpty { "/" } }
