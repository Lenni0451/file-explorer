package net.lenni0451.fileexplorer.ui.storage

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.core.model.StorageToolSettings
import net.lenni0451.fileexplorer.data.DuplicateState
import net.lenni0451.fileexplorer.data.ScanState
import net.lenni0451.fileexplorer.data.StorageScans
import net.lenni0451.fileexplorer.data.TrashRepository
import net.lenni0451.fileexplorer.navigation.StorageToolRoute
import net.lenni0451.fileexplorer.ops.KindTotal
import net.lenni0451.fileexplorer.ops.OperationRequest
import net.lenni0451.fileexplorer.ops.OperationsController
import net.lenni0451.fileexplorer.ops.SizeNode
import net.lenni0451.fileexplorer.ops.SizeTree
import net.lenni0451.fileexplorer.ui.browser.DeleteDialog
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.ui.common.icon
import net.lenni0451.fileexplorer.ui.common.tint
import net.lenni0451.fileexplorer.ui.open.FileOpener
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.StorageVolumes
import net.lenni0451.fileexplorer.vfs.local.VolumeInfo
import java.text.NumberFormat
import javax.inject.Inject

/** File kinds "Largest files" can be narrowed to. */
enum class FileFilter(@StringRes val label: Int, val kinds: Set<FileKind>?) {
    ALL(R.string.search_filter_all, null),
    VIDEOS(R.string.search_filter_videos, setOf(FileKind.VIDEO)),
    IMAGES(R.string.search_filter_images, setOf(FileKind.IMAGE)),
    AUDIO(R.string.search_filter_audio, setOf(FileKind.AUDIO)),
    ARCHIVES(R.string.search_filter_archives, setOf(FileKind.ARCHIVE)),
    APKS(R.string.search_filter_apks, setOf(FileKind.APK)),
    DOCUMENTS(
        R.string.search_filter_documents,
        setOf(FileKind.PDF, FileKind.TEXT, FileKind.DOCUMENT, FileKind.SPREADSHEET, FileKind.PRESENTATION, FileKind.CODE),
    ),
    OTHER(R.string.storage_filter_other, setOf(FileKind.OTHER)),
}

/** What the analysis shows of one folder. Values are copied out of the (mutable) tree for each [version]. */
data class FolderView(
    val tree: SizeTree,
    val version: Int,
    val folder: SizeNode,
    val size: Long,
    val files: Int,
    val folders: Int,
    val unreadable: Int,
    val children: List<SizeNode>,
    val kinds: List<KindTotal>,
)

data class LargeFilesView(val version: Int, val files: List<SizeNode>)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StorageToolViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val scans: StorageScans,
    private val settings: SettingsRepository,
    private val opener: FileOpener,
    private val operations: OperationsController,
    private val trash: TrashRepository,
    volumes: StorageVolumes,
) : ViewModel() {
    private val route = savedStateHandle.toRoute<StorageToolRoute>()
    val tool: StorageTool = StorageTool.valueOf(route.tool)
    val root: VfsPath = VfsPath.parse(route.root)

    val scan: StateFlow<ScanState> = scans.acquire(root)
    private val folderPath = savedStateHandle.getStateFlow(KEY_FOLDER, root.toString())
    private val filterName = savedStateHandle.getStateFlow(KEY_FILTER, FileFilter.ALL.name)
    val filter: StateFlow<FileFilter> = filterName.map { FileFilter.valueOf(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, FileFilter.ALL)

    /** Files in the recycle bin are stored under ids: their real names, by where they are stored. */
    val trashNames: StateFlow<Map<VfsPath, String>> = trash.items.map { list -> list.associate { it.trashPath to it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val toolSettings: StateFlow<StorageToolSettings> = settings.storageTools.stateIn(viewModelScope, SharingStarted.Eagerly, StorageToolSettings())
    val operationSettings: StateFlow<OperationSettings> = operations.operationSettings

    /** The volume [root] is the top of, for the space the scan can't see (system, apps, free). */
    val volume: StateFlow<VolumeInfo?> = volumes.observe().map { list -> list.firstOrNull { it.root == root } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), volumes.lastKnown.firstOrNull { it.root == root })

    val folderView: StateFlow<FolderView?> = combine(scan, folderPath) { state, path -> state to path }
        .map { (state, path) ->
            val done = state as? ScanState.Done ?: return@map null
            val folder = done.tree.find(VfsPath.parse(path)) ?: done.tree.root
            FolderView(
                tree = done.tree,
                version = done.version,
                folder = folder,
                size = folder.size,
                files = folder.files,
                folders = folder.folders,
                unreadable = folder.unreadable,
                children = folder.children.toList(),
                kinds = if (tool == StorageTool.ANALYSIS) SizeTree.byKind(folder) else emptyList(),
            )
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val largeFiles: StateFlow<LargeFilesView?> = combine(scan, filter, toolSettings, trashNames) { state, filter, options, names ->
        val done = state as? ScanState.Done ?: return@combine null
        if (tool != StorageTool.LARGE_FILES) return@combine null
        val kinds = filter.kinds
        // Recycle bin items count as what they were (their stored names have no extension).
        fun kindOf(node: SizeNode) = names[node.path]?.let { FileKind.forExtension(it.substringAfterLast('.', "")) } ?: node.kind
        LargeFilesView(done.version, SizeTree.largestFiles(done.tree.root, options.largeFilesCount) { kinds == null || kindOf(it) in kinds })
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Compared once the scan is done; again when the size limit changes (the stored one, not a default first). */
    val duplicates: StateFlow<DuplicateState> =
        if (tool != StorageTool.DUPLICATES) {
            MutableStateFlow(DuplicateState.Waiting)
        } else {
            settings.storageTools.map { it.duplicatesMinSize }.distinctUntilChanged()
                .flatMapLatest { scans.duplicates(root, it) }
                .stateIn(viewModelScope, SharingStarted.Eagerly, DuplicateState.Waiting)
        }

    private val selected = savedStateHandle.getStateFlow(KEY_SELECTED, ArrayList<String>())

    /** Copies picked for deleting (VfsPath strings). */
    val selection: StateFlow<Set<String>> = selected.map { it.toSet() }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val _messages = Channel<Int>(Channel.BUFFERED)
    val messages: Flow<Int> = _messages.receiveAsFlow()

    fun enter(node: SizeNode) {
        if (node.isDirectory) savedStateHandle[KEY_FOLDER] = node.path.toString()
    }

    /** Goes to the parent folder; false at the top of the scan. */
    fun up(): Boolean {
        val current = folderView.value?.folder ?: return false
        val parent = current.parent ?: return false
        savedStateHandle[KEY_FOLDER] = parent.path.toString()
        return true
    }

    fun setFilter(filter: FileFilter) {
        savedStateHandle[KEY_FILTER] = filter.name
    }

    fun rescan() = scans.rescan(root)

    fun setShowChart(value: Boolean) {
        viewModelScope.launch { settings.setStorageShowChart(value) }
    }

    fun setDuplicatesMinSize(value: Long) {
        savedStateHandle[KEY_SELECTED] = ArrayList<String>()
        viewModelScope.launch { settings.setStorageDuplicatesMinSize(value) }
    }

    /** Picks or unpicks [node]; refuses to pick the last copy left of a file. */
    fun toggle(node: SizeNode) {
        val key = node.path.toString()
        val current = selection.value
        if (key in current) {
            savedStateHandle[KEY_SELECTED] = ArrayList(current - key)
            return
        }
        val group = (duplicates.value as? DuplicateState.Done)?.groups?.firstOrNull { node in it.files } ?: return
        if (group.files.count { it.path.toString() !in current } <= 1) {
            _messages.trySend(R.string.storage_dup_keep_one)
            return
        }
        savedStateHandle[KEY_SELECTED] = ArrayList(current + key)
    }

    /** Picks every copy but the oldest (or newest) of each file. */
    fun selectAllBut(keepNewest: Boolean) {
        val groups = (duplicates.value as? DuplicateState.Done)?.groups ?: return
        // Files are sorted oldest first.
        savedStateHandle[KEY_SELECTED] = ArrayList(groups.flatMap { g -> (if (keepNewest) g.files.dropLast(1) else g.files.drop(1)).map { it.path.toString() } })
    }

    fun clearSelection() {
        savedStateHandle[KEY_SELECTED] = ArrayList<String>()
    }

    /** The picked copies, still part of the result. */
    fun selectedNodes(): List<SizeNode> {
        val keys = selection.value
        return (duplicates.value as? DuplicateState.Done)?.groups.orEmpty().flatMap { it.files }.filter { it.path.toString() in keys }
    }

    fun deleteSelected(permanently: Boolean) {
        val nodes = selectedNodes()
        clearSelection()
        delete(nodes.map { it.path }, permanently)
    }

    fun setLargeFilesCount(value: Int) {
        viewModelScope.launch { settings.setStorageLargeFilesCount(value) }
    }

    fun open(node: SizeNode) {
        val parent = node.path.parent ?: return
        viewModelScope.launch { opener.open(FileEntry(node.path, isDirectory = false, size = node.size, lastModified = node.lastModified), parent) }
    }

    fun canTrash(nodes: List<SizeNode>) = nodes.isNotEmpty() && nodes.all { trash.supports(it.path) }

    fun delete(node: SizeNode, permanently: Boolean) = delete(listOf(node.path), permanently)

    private fun delete(paths: List<VfsPath>, permanently: Boolean) {
        if (paths.isEmpty()) return
        if (!permanently && paths.all(trash::supports)) {
            operations.start(OperationRequest.Trash(paths))
            _messages.trySend(R.string.storage_moved_to_trash)
        } else {
            operations.start(OperationRequest.Delete(paths))
        }
        paths.forEach(scans::removed)
    }

    override fun onCleared() {
        scans.release(root)
    }

    private companion object {
        const val KEY_FOLDER = "folder"
        const val KEY_FILTER = "filter"
        const val KEY_SELECTED = "selected"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageToolScreen(
    onBack: () -> Unit,
    onOpenFolder: (VfsPath) -> Unit,
    viewModel: StorageToolViewModel = hiltViewModel(),
) {
    val scan by viewModel.scan.collectAsStateWithLifecycle()
    val folderView by viewModel.folderView.collectAsStateWithLifecycle()
    val options by viewModel.toolSettings.collectAsStateWithLifecycle()
    val operationSettings by viewModel.operationSettings.collectAsStateWithLifecycle()
    val trashNames by viewModel.trashNames.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    var actionsFor by remember { mutableStateOf<SizeNode?>(null) }
    var deleteFor by remember { mutableStateOf<List<SizeNode>?>(null) }
    val duplicates by viewModel.duplicates.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.messages.collect { snackbar.showSnackbar(resources.getString(it)) } }

    val atTop = folderView?.let { it.folder === it.tree.root } ?: true
    BackHandler(enabled = viewModel.tool == StorageTool.ANALYSIS && !atTop) { viewModel.up() }

    fun requestDelete(nodes: List<SizeNode>) {
        if (nodes.isEmpty()) return
        val trashAvailable = viewModel.canTrash(nodes) && operationSettings.useRecycleBin
        when {
            operationSettings.confirmDelete -> deleteFor = nodes
            else -> deleteNodes(viewModel, nodes, permanently = !trashAvailable)
        }
    }

    CompositionLocalProvider(LocalTrashNames provides trashNames) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (viewModel.tool == StorageTool.DUPLICATES && selection.isNotEmpty()) {
                    SelectionBar(
                        count = selection.size,
                        bytes = (duplicates as? DuplicateState.Done)?.groups.orEmpty()
                            .sumOf { g -> g.size * g.files.count { it.path.toString() in selection } },
                        onDelete = { requestDelete(viewModel.selectedNodes()) },
                    )
                }
            },
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text(stringResource(viewModel.tool.title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val shown = if (viewModel.tool == StorageTool.ANALYSIS) folderView?.folder?.path ?: viewModel.root else viewModel.root
                            Text(
                                shown.path,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { if (viewModel.tool != StorageTool.ANALYSIS || !viewModel.up()) onBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    actions = {
                        if (scan is ScanState.Done) {
                            IconButton(onClick = viewModel::rescan) {
                                Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.storage_rescan))
                            }
                        }
                        ToolMenu(
                            tool = viewModel.tool,
                            options = options,
                            onShowChart = viewModel::setShowChart,
                            onCount = viewModel::setLargeFilesCount,
                            onMinSize = viewModel::setDuplicatesMinSize,
                            onSelectAllBut = viewModel::selectAllBut,
                            onClearSelection = viewModel::clearSelection,
                            onOpenInBrowser = { onOpenFolder(folderView?.folder?.path ?: viewModel.root) },
                        )
                    },
                )
            },
        ) { padding ->
            val contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp)
            Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                when (val state = scan) {
                    is ScanState.Scanning -> ScanningState(state, Modifier.padding(contentPadding))
                    is ScanState.Failed -> FailedState(state.error, onRetry = viewModel::rescan, Modifier.padding(contentPadding))
                    is ScanState.Done -> when (viewModel.tool) {
                        StorageTool.ANALYSIS -> folderView?.let { view ->
                            val volume by viewModel.volume.collectAsStateWithLifecycle()
                            AnalysisContent(
                                scan = state,
                                onRescan = viewModel::rescan,
                                view = view,
                                volume = volume.takeIf { view.folder === view.tree.root },
                                showChart = options.showChart,
                                padding = contentPadding,
                                onEnter = viewModel::enter,
                                onUp = { viewModel.up() },
                                onClick = { if (it.isDirectory) viewModel.enter(it) else viewModel.open(it) },
                                onLongClick = { actionsFor = it },
                            )
                        }
                        StorageTool.LARGE_FILES -> {
                            val files by viewModel.largeFiles.collectAsStateWithLifecycle()
                            val filter by viewModel.filter.collectAsStateWithLifecycle()
                            LargeFilesContent(
                                scan = state,
                                onRescan = viewModel::rescan,
                                root = viewModel.root,
                                files = files,
                                filter = filter,
                                padding = contentPadding,
                                onFilter = viewModel::setFilter,
                                onClick = viewModel::open,
                                onLongClick = { actionsFor = it },
                            )
                        }
                        StorageTool.DUPLICATES -> DuplicatesContent(
                            scan = state,
                            state = duplicates,
                            root = viewModel.root,
                            selection = selection,
                            padding = contentPadding,
                            onRescan = viewModel::rescan,
                            onToggle = viewModel::toggle,
                            onLongClick = { actionsFor = it },
                        )
                    }
                }
            }
        }

        actionsFor?.let { node ->
            AlertDialog(
                onDismissRequest = { actionsFor = null },
                title = { Text(node.displayName(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                text = {
                    Column {
                        if (node.isDirectory) {
                            if (viewModel.tool == StorageTool.ANALYSIS) {
                                ActionRow(R.string.storage_analyze_folder, Icons.Outlined.DonutLarge) { actionsFor = null; viewModel.enter(node) }
                            }
                            ActionRow(R.string.storage_open_in_browser, Icons.AutoMirrored.Outlined.OpenInNew) { actionsFor = null; onOpenFolder(node.path) }
                        } else {
                            ActionRow(R.string.action_open, Icons.AutoMirrored.Outlined.OpenInNew) { actionsFor = null; viewModel.open(node) }
                            node.path.parent?.let { parent ->
                                ActionRow(R.string.storage_show_in_folder, Icons.Outlined.FolderOpen) { actionsFor = null; onOpenFolder(parent) }
                            }
                        }
                        // Duplicates are deleted by picking them, which keeps at least one copy.
                        if (node.parent != null && viewModel.tool != StorageTool.DUPLICATES) {
                            ActionRow(R.string.action_delete, Icons.Outlined.Delete) { actionsFor = null; requestDelete(listOf(node)) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { actionsFor = null }) { Text(stringResource(R.string.action_cancel)) } },
            )
        }
        deleteFor?.let { nodes ->
            val canTrash = viewModel.canTrash(nodes)
            DeleteDialog(
                count = nodes.size,
                canTrash = canTrash,
                trashByDefault = canTrash && operationSettings.useRecycleBin,
                onConfirm = { permanently -> deleteNodes(viewModel, nodes, permanently); deleteFor = null },
                onDismiss = { deleteFor = null },
            )
        }
    }
}

@Composable
private fun ToolMenu(
    tool: StorageTool,
    options: StorageToolSettings,
    onShowChart: (Boolean) -> Unit,
    onCount: (Int) -> Unit,
    onMinSize: (Long) -> Unit,
    onSelectAllBut: (keepNewest: Boolean) -> Unit,
    onClearSelection: () -> Unit,
    onOpenInBrowser: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            when (tool) {
                StorageTool.ANALYSIS -> {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.storage_show_chart)) },
                        trailingIcon = { Switch(checked = options.showChart, onCheckedChange = null) },
                        onClick = { onShowChart(!options.showChart) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.storage_open_in_browser)) },
                        onClick = { menu = false; onOpenInBrowser() },
                    )
                }
                StorageTool.LARGE_FILES -> StorageToolSettings.LARGE_FILES_COUNTS.forEach { count ->
                    DropdownMenuItem(
                        text = { Text(pluralStringResource(R.plurals.storage_show_count, count, count)) },
                        leadingIcon = { RadioButton(selected = options.largeFilesCount == count, onClick = null) },
                        onClick = { menu = false; onCount(count) },
                    )
                }
                StorageTool.DUPLICATES -> {
                    DropdownMenuItem(text = { Text(stringResource(R.string.storage_dup_keep_oldest)) }, onClick = { menu = false; onSelectAllBut(false) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.storage_dup_keep_newest)) }, onClick = { menu = false; onSelectAllBut(true) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.storage_dup_clear)) }, onClick = { menu = false; onClearSelection() })
                    HorizontalDivider()
                    StorageToolSettings.DUPLICATES_MIN_SIZES.forEach { size ->
                        DropdownMenuItem(
                            text = {
                                Text(if (size == 0L) stringResource(R.string.storage_dup_all_sizes) else stringResource(R.string.storage_dup_min_size, formatSize(size)))
                            },
                            leadingIcon = { RadioButton(selected = options.duplicatesMinSize == size, onClick = null) },
                            onClick = { menu = false; onMinSize(size) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanningState(state: ScanState.Scanning, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.storage_scanning), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.storage_scan_progress, pluralStringResource(R.plurals.storage_files, state.files, count(state.files)), formatSize(state.bytes)),
            style = MaterialTheme.typography.bodyMedium,
        )
        state.current?.let {
            Spacer(Modifier.height(4.dp))
            Text(
                it.path,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}

@Composable
private fun FailedState(error: Throwable, onRetry: () -> Unit, modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.storage_scan_failed), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(error.message.orEmpty(), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

@Composable
private fun AnalysisContent(
    scan: ScanState.Done,
    onRescan: () -> Unit,
    view: FolderView,
    volume: VolumeInfo?,
    showChart: Boolean,
    padding: PaddingValues,
    onEnter: (SizeNode) -> Unit,
    onUp: () -> Unit,
    onClick: (SizeNode) -> Unit,
    onLongClick: (SizeNode) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LazyColumn(contentPadding = padding) {
        item(key = "info") { ScanInfo(scan, onRescan) }
        item(key = "summary") { Summary(view, volume) }
        if (showChart && view.size > 0) {
            item(key = "chart") {
                SizeRings(
                    folder = view.folder,
                    label = volume?.label,
                    version = view.version,
                    onOpen = onEnter,
                    onFile = onLongClick,
                    onUp = onUp,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
                )
            }
        }
        item(key = "tabs") {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.storage_tab_contents)) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.storage_tab_types)) })
            }
        }
        if (tab == 0) {
            if (view.children.isEmpty()) item(key = "empty") { EmptyText(R.string.storage_folder_empty) }
            items(view.children, key = { "c:${view.version}:${it.name}" }) { node ->
                SizeRow(
                    icon = node.displayKind().icon(),
                    tint = node.displayKind().tint(),
                    name = node.displayName(),
                    detail = if (node.isDirectory) pluralStringResource(R.plurals.storage_files, node.files, count(node.files)) else null,
                    size = node.size,
                    total = view.size,
                    onClick = { onClick(node) },
                    onLongClick = { onLongClick(node) },
                )
            }
        } else {
            if (view.kinds.isEmpty()) item(key = "empty") { EmptyText(R.string.storage_folder_empty) }
            items(view.kinds, key = { "k:${it.kind}" }) { total ->
                SizeRow(
                    icon = total.kind.icon(),
                    tint = total.kind.tint(),
                    name = stringResource(total.kind.label),
                    detail = pluralStringResource(R.plurals.storage_files, total.count, count(total.count)),
                    size = total.bytes,
                    total = view.size,
                )
            }
        }
    }
}

@Composable
private fun Summary(view: FolderView, volume: VolumeInfo?) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(formatSize(view.size), style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(
                R.string.storage_scan_progress,
                pluralStringResource(R.plurals.storage_files, view.files, count(view.files)),
                pluralStringResource(R.plurals.storage_folders, view.folders, count(view.folders)),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (volume != null && volume.totalBytes > 0) {
            Spacer(Modifier.height(12.dp))
            VolumeBar(volume, view.size)
        }
        if (view.unreadable > 0) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    pluralStringResource(R.plurals.storage_unreadable, view.unreadable, view.unreadable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** The volume split into what the scan found, what it can't see (system, apps, protected folders) and free space. */
@Composable
private fun VolumeBar(volume: VolumeInfo, scanned: Long) {
    val files = scanned.coerceAtMost(volume.usedBytes)
    val other = (volume.usedBytes - files).coerceAtLeast(0)
    val parts = listOf(
        Triple(MaterialTheme.colorScheme.primary, R.string.storage_part_files, files),
        Triple(MaterialTheme.colorScheme.tertiary, R.string.storage_part_other, other),
        Triple(MaterialTheme.colorScheme.surfaceVariant, R.string.storage_part_free, volume.freeBytes),
    )
    Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
        for ((color, _, bytes) in parts) {
            val weight = bytes.toFloat() / volume.totalBytes
            if (weight > 0.001f) Box(Modifier.weight(weight).fillMaxSize().background(color))
        }
    }
    Spacer(Modifier.height(8.dp))
    for ((color, label, bytes) in parts) {
        Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(label), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            Text(formatSize(bytes), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun LargeFilesContent(
    scan: ScanState.Done,
    onRescan: () -> Unit,
    root: VfsPath,
    files: LargeFilesView?,
    filter: FileFilter,
    padding: PaddingValues,
    onFilter: (FileFilter) -> Unit,
    onClick: (SizeNode) -> Unit,
    onLongClick: (SizeNode) -> Unit,
) {
    LazyColumn(contentPadding = padding) {
        item(key = "info") { ScanInfo(scan, onRescan) }
        item(key = "filters") {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FileFilter.entries.forEach {
                    FilterChip(selected = filter == it, onClick = { onFilter(it) }, label = { Text(stringResource(it.label)) })
                }
            }
        }
        if (files == null) {
            item(key = "loading") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
            return@LazyColumn
        }
        if (files.files.isEmpty()) item(key = "empty") { EmptyText(R.string.storage_no_files) }
        val largest = files.files.firstOrNull()?.size ?: 0
        val prefix = root.path.trimEnd('/') + "/"
        items(files.files, key = { "f:${files.version}:${it.path}" }) { node ->
            SizeRow(
                icon = node.displayKind().icon(),
                tint = node.displayKind().tint(),
                name = node.displayName(),
                detail = folderLabel(node.path.parent, prefix),
                size = node.size,
                total = largest,
                showPercent = false,
                onClick = { onClick(node) },
                onLongClick = { onLongClick(node) },
            )
        }
    }
}

@Composable
private fun EmptyText(@StringRes text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        textAlign = TextAlign.Center,
    )
}

/** One line with a bar showing [size] as part of [total]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SizeRow(
    icon: ImageVector,
    tint: Color,
    name: String,
    detail: String?,
    size: Long,
    total: Long,
    showPercent: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val fraction = if (total > 0) (size.toDouble() / total).toFloat().coerceIn(0f, 1f) else 0f
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(32.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(formatSize(size), style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(4.dp),
                drawStopIndicator = {},
                gapSize = 0.dp,
            )
            if (detail != null || showPercent) {
                Spacer(Modifier.height(2.dp))
                Row {
                    Text(
                        detail.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.MiddleEllipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (showPercent) {
                        Text(
                            NumberFormat.getPercentInstance().apply { maximumFractionDigits = if (fraction < 0.1f) 1 else 0 }.format(fraction),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionRow(@StringRes label: Int, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(16.dp))
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
    }
}

private fun deleteNodes(viewModel: StorageToolViewModel, nodes: List<SizeNode>, permanently: Boolean) {
    if (viewModel.tool == StorageTool.DUPLICATES) viewModel.deleteSelected(permanently) else nodes.forEach { viewModel.delete(it, permanently) }
}

@Composable
private fun SelectionBar(count: Int, bytes: Long, onDelete: () -> Unit) {
    BottomAppBar {
        Text(
            stringResource(R.string.storage_scan_progress, pluralStringResource(R.plurals.storage_dup_selected, count, count), formatSize(bytes)),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f).padding(start = 16.dp),
        )
        Button(onClick = onDelete, modifier = Modifier.padding(end = 16.dp)) {
            Icon(Icons.Outlined.Delete, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.action_delete))
        }
    }
}

private fun count(n: Int): String = NumberFormat.getIntegerInstance().format(n)

@get:StringRes
private val FileKind.label: Int
    get() = when (this) {
        FileKind.FOLDER -> R.string.search_filter_folders
        FileKind.IMAGE -> R.string.search_filter_images
        FileKind.VIDEO -> R.string.search_filter_videos
        FileKind.AUDIO -> R.string.search_filter_audio
        FileKind.ARCHIVE -> R.string.search_filter_archives
        FileKind.APK -> R.string.search_filter_apks
        FileKind.PDF -> R.string.storage_kind_pdf
        FileKind.TEXT -> R.string.storage_kind_text
        FileKind.DOCUMENT -> R.string.storage_kind_document
        FileKind.SPREADSHEET -> R.string.storage_kind_spreadsheet
        FileKind.PRESENTATION -> R.string.storage_kind_presentation
        FileKind.CODE -> R.string.storage_kind_code
        FileKind.OTHER -> R.string.storage_filter_other
    }

/** Files in the recycle bin are stored under ids; their real names come from its records (see [displayName]). */
internal val LocalTrashNames = staticCompositionLocalOf<Map<VfsPath, String>> { emptyMap() }

/** The name to show: a recycle bin item's original name, "Recycle bin" for its folder, else the node's own. */
@Composable
internal fun SizeNode.displayName(): String = LocalTrashNames.current[path]
    ?: if (TrashRepository.isTrashDir(path)) stringResource(R.string.trash_title) else name

/** The kind by the shown name, so a recycle bin item gets the icon of what it was. */
@Composable
internal fun SizeNode.displayKind(): FileKind {
    if (isDirectory) return kind
    val original = LocalTrashNames.current[path] ?: return kind
    return FileKind.forExtension(original.substringAfterLast('.', ""))
}

/** Where a file lies, relative to the scanned location ([prefix]); the recycle bin by its name. */
@Composable
internal fun folderLabel(folder: VfsPath?, prefix: String): String? {
    folder ?: return null
    if (TrashRepository.isTrashDir(folder)) return stringResource(R.string.trash_title)
    return "${folder.path}/".removePrefix(prefix).trimEnd('/').ifEmpty { "/" }
}
