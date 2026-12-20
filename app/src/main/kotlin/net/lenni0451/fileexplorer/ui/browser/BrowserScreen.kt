package net.lenni0451.fileexplorer.ui.browser

import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.gestures.awaitFirstDown

import androidx.compose.foundation.gestures.awaitEachGesture

import androidx.compose.ui.input.pointer.PointerEventPass

import androidx.compose.ui.input.pointer.pointerInput

import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import net.lenni0451.fileexplorer.ui.connections.TrustDialog
import net.lenni0451.fileexplorer.ui.connections.remoteErrorText
import net.lenni0451.fileexplorer.vfs.VfsException
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Row

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.rememberCoroutineScope
import net.lenni0451.fileexplorer.data.ClipboardContent
import net.lenni0451.fileexplorer.ui.common.FileShare
import net.lenni0451.fileexplorer.ui.common.Shortcuts
import net.lenni0451.fileexplorer.ui.ops.OperationsIndicator
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import net.lenni0451.fileexplorer.ui.properties.PropertiesSheet
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.UsbOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Deselect
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import net.lenni0451.fileexplorer.ui.common.LocalThumbnailGeneration
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.ViewMode
import net.lenni0451.fileexplorer.ui.viewoptions.ViewOptionsSheet
import net.lenni0451.fileexplorer.ui.viewoptions.icon
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import net.lenni0451.fileexplorer.ui.archive.CompressDialog
import net.lenni0451.fileexplorer.ui.external.ExternalMode
import net.lenni0451.fileexplorer.ui.external.LocalExternalMode
import androidx.compose.material.icons.outlined.SaveAlt
import net.lenni0451.fileexplorer.ui.archive.ExtractDialog
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material.icons.outlined.DonutLarge

/**
 * How a browser shown as one of two panes side by side behaves. [active] is the pane that back presses go to;
 * touching a pane makes it the active one. [other] is the folder of the other pane, when files can go there.
 */
class BrowserPane(
    val active: Boolean,
    val onActivate: () -> Unit,
    val other: VfsPath?,
    /** Replaces the screen's exit (back arrow, back at the first folder): the second pane goes to its home screen. */
    val onExit: (() -> Unit)?,
    /** Running operations are shown once, not in both panes. */
    val showOperations: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    onExit: () -> Unit,
    onSearch: (VfsPath) -> Unit,
    onEditConnection: ((Long) -> Unit)? = null,
    /** Opens the network access screen sharing the given folder; null hides the menu entry. */
    onShareOnNetwork: ((VfsPath) -> Unit)? = null,
    /** Opens the "Extended access" settings (Shizuku/root); null hides the button on Android/data. */
    onSetUpElevatedAccess: (() -> Unit)? = null,
    /** Opens the storage tools for the given folder; null hides the menu entry. */
    onStorageTools: ((VfsPath) -> Unit)? = null,
    /** Opens the rename screen for the selection, its replacement preset to the given text. */
    onAdvancedRename: (replace: String) -> Unit = {},
    pane: BrowserPane? = null,
    viewModel: BrowserViewModel = hiltViewModel(),
) {
    val exit = pane?.onExit ?: onExit
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val globalOptions by viewModel.globalViewOptions.collectAsStateWithLifecycle()
    val clipboard by viewModel.clipboardContent.collectAsStateWithLifecycle()
    val isBookmarked by viewModel.isBookmarked.collectAsStateWithLifecycle()
    val contentGeneration by viewModel.contentGeneration.collectAsStateWithLifecycle()
    val external = LocalExternalMode.current
    var propertiesFor by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var dialog by rememberDialogState()
    var showViewSheet by rememberSaveable { mutableStateOf(false) }

    // Folder transitions run on a seekable transition (like Navigation does for screens): normal navigation
    // animates it, a predictive back gesture scrubs it with the destination folder already drawn underneath.
    val folders = remember { mutableStateMapOf<VfsPath, BrowserUiState>() }
    SideEffect {
        val known = folders[state.path]
        // Never replace a folder that has content with a still-loading version of itself.
        if (known != state && (state.entries != null || state.error != null || known == null)) folders[state.path] = state
    }
    val folderTransition = remember { SeekableTransitionState(state.path) }
    val transition = rememberTransition(folderTransition, label = "folder")
    val zIndices = remember { mutableMapOf<VfsPath, Float>() }
    var backGestureActive by remember { mutableStateOf(false) }
    val canHandleBack by viewModel.canHandleBack.collectAsStateWithLifecycle()
    val playerActive by viewModel.playerActive.collectAsStateWithLifecycle()

    fun pruneFolders() {
        val keep = setOf(folderTransition.currentState, state.path)
        folders.keys.retainAll(keep)
        zIndices.keys.retainAll(keep)
    }

    // The animation that finishes (or reverts) a back gesture. It runs outside the gesture handler: a new
    // gesture cancels the handler of the previous one, and that must not undo a back that already happened.
    var settle by remember { mutableStateOf<Job?>(null) }
    var settleTarget by remember { mutableStateOf<VfsPath?>(null) }
    val settleScope = rememberCoroutineScope()

    LaunchedEffect(state.path) {
        val target = state.path
        if (backGestureActive || folderTransition.targetState == target && (folderTransition.currentState == target || settle?.isActive == true)) {
            return@LaunchedEffect
        }
        // Give a not-yet-loaded folder a moment, so the slide moves real content instead of an empty list.
        withTimeoutOrNull(FOLDER_LOAD_GRACE_MILLIS) {
            snapshotFlow { folders[target]?.let { it.entries != null || it.error != null } == true }.first { it }
        }
        folderTransition.animateTo(target)
        pruneFolders()
    }

    PredictiveBackHandler(enabled = canHandleBack && pane?.active != false) { events ->
        // A new gesture while the previous one is still settling: jump to where that one was going.
        // (Not the transition's targetState: while reverting a cancelled gesture that still names the folder
        // the gesture previewed.)
        val previous = settle
        val previousTarget = settleTarget
        if (previous != null && previous.isActive && previousTarget != null) {
            previous.cancel()
            folderTransition.snapTo(previousTarget)
            pruneFolders()
        }
        val destination = viewModel.backDestination()
        if (destination == null) {
            // Back clears the selection; nothing to preview.
            events.collect {}
            viewModel.onBack()
            return@PredictiveBackHandler
        }
        val origin = folderTransition.currentState
        backGestureActive = true
        var committed = false
        var gestured = false
        try {
            folders[destination] = viewModel.previewState(destination)
            // Same model as Navigation's predictive back between screens: follow the system's progress, then
            // finish from exactly where the gesture left off with one decelerating motion (no restart, no stall).
            events.collect {
                if (it.progress > 0f) gestured = true
                folderTransition.seekTo(it.progress, targetState = destination)
            }
            viewModel.onBack()
            committed = true
        } finally {
            backGestureActive = false
            val target = if (committed) destination else origin
            val remaining = if (committed) 1f - folderTransition.fraction else folderTransition.fraction
            settleTarget = target
            settle = settleScope.launch {
                try {
                    // A back press without a gesture (a button, a key) has nothing to finish: the decelerating
                    // finish would start at full speed and jump. It plays the normal slide instead.
                    folderTransition.animateTo(target, if (gestured) finishSpec(remaining) else fullSpec())
                } finally {
                    pruneFolders()
                }
            }
        }
    }
    // Title and breadcrumbs follow a back gesture too: past half-way they show the folder it leads to (the
    // content underneath already does), crossfading only then; normal navigation switches them at once.
    val seekingBack = backGestureActive && folderTransition.targetState != folderTransition.currentState
    val header = if (seekingBack && folderTransition.fraction >= 0.5f) folders[folderTransition.targetState] ?: state else state
    val headerSpec = if (backGestureActive) tween<Float>(HEADER_FADE_MILLIS) else snap()

    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose {}
    }

    // Event texts are resolved here so the ViewModel stays free of Android resources.
    val msgAlreadyExists = stringResource(R.string.browser_msg_already_exists)
    val msgFailed = stringResource(R.string.browser_msg_failed)
    val msgUndo = stringResource(R.string.action_undo)
    val msgBookmarkAdded = stringResource(R.string.msg_bookmark_added)
    val msgBookmarkRemoved = stringResource(R.string.msg_bookmark_removed)
    val msgShortcutUnsupported = stringResource(R.string.msg_shortcut_unsupported)
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is BrowserEvent.AlreadyExists -> snackbar.showSnackbar(msgAlreadyExists.format(event.name))
                is BrowserEvent.Failed -> snackbar.showSnackbar(msgFailed.format(event.reason))
                is BrowserEvent.RenameFailed -> snackbar.showSnackbar(
                    resources.getQuantityString(R.plurals.msg_rename_failed, event.count, event.count, event.firstReason),
                )
                is BrowserEvent.BookmarkChanged -> snackbar.showSnackbar(if (event.added) msgBookmarkAdded else msgBookmarkRemoved)
                is BrowserEvent.Queued -> snackbar.showSnackbar(resources.getQuantityString(R.plurals.msg_queued, event.count, event.count))
                is BrowserEvent.Trashed -> {
                    val text = resources.getQuantityString(R.plurals.msg_trashed, event.paths.size, event.paths.size)
                    if (snackbar.showSnackbar(text, actionLabel = msgUndo, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                        viewModel.undoTrash(event.paths)
                    }
                }
            }
        }
    }

    fun requestDelete() {
        val settings = viewModel.operationSettings.value
        val canTrash = viewModel.canTrashSelection
        val trashAvailable = canTrash && settings.useRecycleBin
        if (!settings.confirmDelete) {
            viewModel.deleteSelected(permanently = !trashAvailable)
        } else {
            dialog = BrowserDialog.Delete(state.selection.size, canTrash = canTrash, trashByDefault = trashAvailable)
        }
    }

    Scaffold(
        topBar = {
            if (state.selectionMode) {
                SelectionTopBar(
                    count = state.selection.size,
                    onClose = viewModel::clearSelection,
                    allSelected = state.selectedEntries.size == state.entries?.size,
                    onSelectAll = viewModel::toggleSelectAll,
                    onInvert = viewModel::invertSelection,
                )
            } else {
                BrowserTopBar(
                    title = header.title,
                    titleSpec = headerSpec,
                    viewMode = state.viewOptions.options.viewMode,
                    isBookmarked = isBookmarked,
                    canWrite = state.canWrite,
                    onExtractAll = viewModel.currentArchive?.let { archive -> { dialog = BrowserDialog.Extract(archive.toString()) } },
                    onBack = exit,
                    onViewOptions = { showViewSheet = true },
                    onNewFolder = { dialog = BrowserDialog.NewFolder },
                    onNewFile = { dialog = BrowserDialog.NewFile },
                    onSearch = { onSearch(state.path) },
                    onToggleBookmark = { viewModel.toggleBookmark() },
                    onProperties = { propertiesFor = listOf(state.path.toString()) },
                    onRefresh = viewModel::refresh,
                    onShareOnNetwork = onShareOnNetwork?.let { share -> { share(state.path) } },
                    onStorageTools = onStorageTools?.let { open -> { open(state.path) } },
                )
            }
        },
        bottomBar = {
            val selected = state.selectedEntries
            if (external != null) {
                ExternalBar(external, state, selected)
            } else if (state.selectionMode) {
                val single = selected.singleOrNull()
                SelectionActionBar(
                    canModify = state.selectionWritable,
                    canRename = selected.isNotEmpty() && state.selectionWritable,
                    onCopy = viewModel::copySelection,
                    onMove = viewModel::cutSelection,
                    onRename = { dialog = single?.let { BrowserDialog.Rename(it.path.toString()) } ?: BrowserDialog.BatchRename },
                    onDelete = ::requestDelete,
                    more = {
                        SelectionMoreMenu(
                            selected = selected,
                            canPlay = selected.isNotEmpty() && selected.all(::isQueueable),
                            canQueue = playerActive && selected.isNotEmpty() && selected.all(::isQueueable),
                            onPlay = viewModel::playSelection,
                            onPlayNext = { viewModel.enqueueSelection(next = true) },
                            onAddToQueue = { viewModel.enqueueSelection(next = false) },
                            canCompress = state.canWrite,
                            onExtract = { single?.let { dialog = BrowserDialog.Extract(it.path.toString()) } },
                            onBrowseArchive = { single?.let { viewModel.browseArchive(it) }; viewModel.clearSelection() },
                            onCompress = { dialog = BrowserDialog.Compress },
                            onShare = { viewModel.share(selected) { FileShare.share(context, it) }; viewModel.clearSelection() },
                            onOpenWith = { single?.let { viewModel.openWithChooser(it) }; viewModel.clearSelection() },
                            onOpenAs = { single?.let { dialog = BrowserDialog.OpenAs(it.path.toString()) } },
                            onProperties = { propertiesFor = selected.map { it.path.toString() } },
                            onCopyToOther = pane?.other?.let { other -> { viewModel.transferSelection(other, move = false) } },
                            onMoveToOther = pane?.other?.takeIf { state.selectionWritable }?.let { other -> { viewModel.transferSelection(other, move = true) } },
                            onBookmark = { single?.let { viewModel.toggleBookmark(it.path) }; viewModel.clearSelection() },
                            onAddToHome = {
                                single?.let {
                                    if (!Shortcuts.pinFolder(context, it.path, it.name)) {
                                        scope.launch { snackbar.showSnackbar(msgShortcutUnsupported) }
                                    }
                                }
                                viewModel.clearSelection()
                            },
                        )
                    },
                )
            } else {
                clipboard?.takeIf { state.canWrite }?.let { content ->
                    PasteBar(content = content, onPaste = viewModel::paste, onCancel = viewModel::clearClipboard)
                }
            }
        },
        floatingActionButton = { if (pane?.showOperations != false) OperationsIndicator() },
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = if (pane == null) Modifier else Modifier.pointerInput(pane.onActivate) {
            // Seen before anything inside handles it, and left for them: any touch makes this pane the active one.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pane.onActivate()
            }
        },
    ) { padding ->
        // Landscape: the navigation bar (or a display cutout) sits at the side.
        Column(Modifier.padding(top = padding.calculateTopPadding()).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).fillMaxSize()) {
            Crossfade(header.crumbs, animationSpec = headerSpec, label = "crumbs") { crumbs ->
                Breadcrumbs(crumbs, onClick = viewModel::navigateTo)
            }
            // Of two panes, the active one is marked by a line in the accent color.
            if (pane?.active == true) HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary) else HorizontalDivider()
            transition.AnimatedContent(
                transitionSpec = {
                    // Same full slide as screen navigation. The folder being left always stays on top when going
                    // back, so z-order is tracked per folder relative to the one it replaces.
                    val deeper = initialState in locationChain(targetState)
                    val z = (zIndices[initialState] ?: 0f) + if (deeper) 1f else -1f
                    zIndices[targetState] = z
                    // A gesture scrubs the slide itself, so it must start moving with the finger right away.
                    val hold = if (backGestureActive) 0 else FOLDER_HOLD_MILLIS
                    val spec = tween<IntOffset>(FOLDER_ANIM_MILLIS, delayMillis = hold, easing = FastOutSlowInEasing)
                    if (deeper) {
                        slideInHorizontally(spec) { it } togetherWith slideOutHorizontally(spec) { -it / 4 }
                    } else {
                        slideInHorizontally(spec) { -it / 4 } togetherWith slideOutHorizontally(spec) { it }
                    }.apply { targetContentZIndex = z }
                },
                modifier = Modifier.fillMaxSize(),
            ) { path ->
                // The map is filled after composing (SideEffect); the current folder doesn't wait for that, so a
                // folder that is known right away is drawn complete in the screen's first frame.
                val folderState = folders[path] ?: state.takeIf { it.path == path }
                PullToRefreshBox(
                    isRefreshing = folderState?.isRefreshing == true,
                    onRefresh = viewModel::refresh,
                    modifier = Modifier
                        .fillMaxSize()
                        // Opaque, because folders slide over each other.
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    // When picking for another app, only folders and matching files are shown.
                    val entries = folderState?.entries?.let { all ->
                        if (external is ExternalMode.Pick) all.filter { external.accepts(it) } else all
                    }
                    val bottomPadding = padding.calculateBottomPadding()
                    when {
                        folderState?.error != null -> ErrorState(
                            folderState.error,
                            onEnterPassword = { viewModel.askArchivePassword(it.archive, it.wrong) },
                            onRetry = viewModel::refresh,
                            onEditConnection = onEditConnection,
                            onTrust = { id, fingerprint -> viewModel.trustServer(id, fingerprint) },
                            hostOf = viewModel::hostOf,
                            onSetUpElevatedAccess = onSetUpElevatedAccess,
                        )
                        folderState == null || entries == null -> DelayedProgress(
                            // Leaving the folder cancels its loading, e.g. a share that waits for its timeout.
                            onCancel = { if (!viewModel.onBack()) exit() },
                        )
                        entries.isEmpty() -> CenterMessage(
                            stringResource(if (folderState.entries.isNullOrEmpty()) R.string.browser_empty else R.string.external_no_matching),
                        )
                        else -> CompositionLocalProvider(LocalThumbnailGeneration provides contentGeneration) {
                            FileList(
                                path = path,
                                entries = entries,
                                state = folderState,
                                bottomPadding = bottomPadding,
                                viewModel = viewModel,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showViewSheet) {
        val sheetTab by viewModel.viewSheetTab.collectAsStateWithLifecycle()
        ViewOptionsSheet(
            folder = state.viewOptions,
            global = globalOptions,
            initialTab = sheetTab,
            onChangeFolder = viewModel::updateFolderOptions,
            onChangeGlobal = viewModel::updateGlobalOptions,
            onResetFolder = viewModel::resetFolderOptions,
            onDismiss = { showViewSheet = false },
        )
    }

    when (val d = dialog) {
        null -> Unit
        BrowserDialog.NewFolder -> NameDialog(
            title = stringResource(R.string.browser_new_folder),
            confirmLabel = stringResource(R.string.action_create),
            onConfirm = { viewModel.createFolder(it); dialog = null },
            onDismiss = { dialog = null },
        )
        BrowserDialog.NewFile -> NameDialog(
            title = stringResource(R.string.browser_new_file),
            confirmLabel = stringResource(R.string.action_create),
            onConfirm = { viewModel.createFile(it); dialog = null },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Rename -> {
            val entry = state.entries?.firstOrNull { it.path.toString() == d.path }
            if (entry == null) {
                dialog = null
            } else {
                NameDialog(
                    title = stringResource(R.string.action_rename),
                    confirmLabel = stringResource(R.string.action_rename),
                    initialName = entry.name,
                    selectExtension = entry.isDirectory,
                    onConfirm = { viewModel.rename(entry, it); dialog = null },
                    onDismiss = { dialog = null },
                    onAdvanced = { dialog = null; onAdvancedRename("") },
                )
            }
        }
        BrowserDialog.BatchRename -> if (state.selectedEntries.size < 2) {
            dialog = null
        } else {
            NumberedRenameDialog(
                count = state.selectedEntries.size,
                preview = viewModel::previewBatchRename,
                onConfirm = { viewModel.batchRename(it, rememberOptions = false); dialog = null },
                onAdvanced = { dialog = null; onAdvancedRename(it) },
                onDismiss = { dialog = null },
            )
        }
        is BrowserDialog.Delete -> DeleteDialog(
            count = d.count,
            canTrash = d.canTrash,
            trashByDefault = d.trashByDefault,
            onConfirm = { permanently -> viewModel.deleteSelected(permanently); dialog = null },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.Extract -> {
            val archive = VfsPath.parse(d.archive)
            ExtractDialog(
                folderName = ArchivePaths.baseName(archive.name),
                destination = archive.parent?.let(viewModel::labelFor).orEmpty(),
                onConfirm = { intoFolder -> viewModel.extract(archive, intoFolder); dialog = null },
                onDismiss = { dialog = null },
            )
        }
        BrowserDialog.Compress -> CompressDialog(
            defaultName = remember { viewModel.suggestedArchiveName() },
            settings = viewModel.operationSettings.collectAsStateWithLifecycle().value,
            onConfirm = { name, password, format, level -> viewModel.compressSelection(name, password, format, level); dialog = null },
            onDismiss = { dialog = null },
        )
        is BrowserDialog.OpenAs -> {
            val entry = state.entries?.firstOrNull { it.path.toString() == d.path }
            if (entry == null) {
                dialog = null
            } else {
                OpenAsDialog(
                    onChoose = { mime -> viewModel.openAs(entry, mime); viewModel.clearSelection(); dialog = null },
                    onDismiss = { dialog = null },
                )
            }
        }
    }

    propertiesFor?.let { paths ->
        PropertiesSheet(paths = paths.map(VfsPath::parse), onDismiss = { propertiesFor = null })
    }
}

@Composable
private fun FileList(
    path: VfsPath,
    entries: List<FileEntry>,
    state: BrowserUiState,
    bottomPadding: androidx.compose.ui.unit.Dp,
    viewModel: BrowserViewModel,
) {
    val options = state.viewOptions.options
    val thumbnailsAllowed by viewModel.thumbnailsAllowed.collectAsStateWithLifecycle()
    val external = LocalExternalMode.current
    val dragState = rememberDragSelectState()
    val haptics = LocalHapticFeedback.current
    val currentEntries by rememberUpdatedState(entries)
    val callbacks = remember(viewModel, external) {
        when (external) {
            // A long press selects (or selects a range) and keeps selecting while the finger drags over the list.
            null -> ItemCallbacks(onClick = viewModel::open, onLongClick = {
                viewModel.beginDragSelection(currentEntries, it)
                // Without a finger down (accessibility, keyboard) no drag follows that would end it.
                if (!dragState.start()) viewModel.endDragSelection()
            })
            // Picking: a tap picks (or selects, when several files may be picked); folders open as usual.
            is ExternalMode.Pick -> ItemCallbacks(
                onClick = { entry ->
                    when {
                        entry.isDirectory -> viewModel.navigateTo(entry.path)
                        external.multiple -> viewModel.toggleSelection(entry.path)
                        else -> external.onPick(listOf(entry))
                    }
                },
                onLongClick = { if (!it.isDirectory && external.multiple) viewModel.toggleSelection(it.path) },
            )
            // Saving: only folders matter.
            is ExternalMode.Save -> ItemCallbacks(
                onClick = { if (it.isDirectory) viewModel.navigateTo(it.path) },
                onLongClick = {},
            )
        }
    }
    val contentPadding = PaddingValues(bottom = bottomPadding + 8.dp)
    val onDragTo: (Int) -> Unit = { index ->
        if (viewModel.dragSelectionTo(index)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    // Each folder gets its own scroll state, restored when navigating back to it.
    key(path, options.viewMode == ViewMode.GRID) {
        val (index, offset) = remember { viewModel.scrollPositionFor(path) }
        if (options.viewMode == ViewMode.GRID) {
            val gridState = rememberLazyGridState(index, offset)
            KeepTopAndReveal(entries, state.reveal, viewModel::onRevealed,
                isAtTop = { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 },
                requestTop = { gridState.requestScrollToItem(0) },
                isVisible = { i -> gridState.layoutInfo.visibleItemsInfo.any { it.index == i } },
                scrollTo = { gridState.animateScrollToItem(it) },
            )
            DisposableEffect(Unit) {
                onDispose { viewModel.saveScrollPosition(path, gridState.firstVisibleItemIndex, gridState.firstVisibleItemScrollOffset) }
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 104.dp),
                state = gridState,
                contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = bottomPadding + 8.dp),
                modifier = Modifier.fillMaxSize().dragSelect(dragState, gridState, bottomPadding, gridState::itemAt, onDragTo, viewModel::endDragSelection),
            ) {
                items(entries, key = { it.path.toString() }) { entry ->
                    GridFileItem(entry, (options.showThumbnails && thumbnailsAllowed), entry.path in state.selection, callbacks)
                }
            }
        } else {
            val listState = rememberLazyListState(index, offset)
            KeepTopAndReveal(entries, state.reveal, viewModel::onRevealed,
                isAtTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
                requestTop = { listState.requestScrollToItem(0) },
                isVisible = { i -> listState.layoutInfo.visibleItemsInfo.any { it.index == i } },
                scrollTo = { listState.animateScrollToItem(it) },
            )
            DisposableEffect(Unit) {
                onDispose { viewModel.saveScrollPosition(path, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
            }
            LazyColumn(
                state = listState,
                contentPadding = contentPadding,
                modifier = Modifier.fillMaxSize().dragSelect(dragState, listState, bottomPadding, listState::itemAt, onDragTo, viewModel::endDragSelection),
            ) {
                items(entries, key = { it.path.toString() }) { entry ->
                    val selected = entry.path in state.selection
                    if (options.viewMode == ViewMode.DETAILED) {
                        DetailedFileItem(entry, (options.showThumbnails && thumbnailsAllowed), selected, state.selectionMode, callbacks, location = state.locations[entry.path])
                    } else {
                        ListFileItem(entry, (options.showThumbnails && thumbnailsAllowed), selected, state.selectionMode, callbacks, location = state.locations[entry.path])
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserTopBar(
    title: String,
    titleSpec: FiniteAnimationSpec<Float>,
    viewMode: ViewMode,
    isBookmarked: Boolean,
    canWrite: Boolean,
    onExtractAll: (() -> Unit)?,
    onBack: (() -> Unit)?,
    onViewOptions: () -> Unit,
    onNewFolder: () -> Unit,
    onNewFile: () -> Unit,
    onSearch: () -> Unit,
    onToggleBookmark: () -> Unit,
    onProperties: () -> Unit,
    onRefresh: () -> Unit,
    onShareOnNetwork: (() -> Unit)?,
    onStorageTools: (() -> Unit)?,
) {
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Crossfade(title, animationSpec = titleSpec, label = "title") { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        navigationIcon = {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                }
            }
        },
        actions = {
            IconButton(onClick = onSearch) {
                Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.action_search))
            }
            IconButton(onClick = onViewOptions) {
                Icon(viewMode.icon(), contentDescription = stringResource(R.string.browser_view_options))
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (onExtractAll != null) {
                        MenuItem(R.string.action_extract_all, Icons.Outlined.Unarchive) { menu = false; onExtractAll() }
                    }
                    if (canWrite) {
                        MenuItem(R.string.browser_new_folder, Icons.Outlined.CreateNewFolder) { menu = false; onNewFolder() }
                        MenuItem(R.string.browser_new_file, Icons.AutoMirrored.Outlined.NoteAdd) { menu = false; onNewFile() }
                    }
                    if (isBookmarked) {
                        MenuItem(R.string.action_remove_bookmark, Icons.Filled.Bookmark) { menu = false; onToggleBookmark() }
                    } else {
                        MenuItem(R.string.action_bookmark, Icons.Outlined.BookmarkBorder) { menu = false; onToggleBookmark() }
                    }
                    if (onShareOnNetwork != null) {
                        MenuItem(R.string.server_share_folder, Icons.Outlined.WifiTethering) { menu = false; onShareOnNetwork() }
                    }
                    if (onStorageTools != null) {
                        MenuItem(R.string.storage_tools, Icons.Outlined.DonutLarge) { menu = false; onStorageTools() }
                    }
                    MenuItem(R.string.action_properties, Icons.Outlined.Info) { menu = false; onProperties() }
                    MenuItem(R.string.action_refresh, Icons.Outlined.Refresh) { menu = false; onRefresh() }
                }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    count: Int,
    allSelected: Boolean,
    onClose: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
) {
    TopAppBar(
        title = { Text(pluralStringResource(R.plurals.browser_selected_count, count, count)) },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.browser_clear_selection))
            }
        },
        actions = {
            IconButton(onClick = onSelectAll) {
                if (allSelected) {
                    Icon(Icons.Outlined.Deselect, contentDescription = stringResource(R.string.browser_deselect_all))
                } else {
                    Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
                }
            }
            IconButton(onClick = onInvert) {
                Icon(Icons.Outlined.FlipToBack, contentDescription = stringResource(R.string.browser_select_invert))
            }
        },
    )
}

@Composable
private fun SelectionActionBar(
    canModify: Boolean,
    canRename: Boolean,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    more: @Composable () -> Unit,
) {
    BottomAppBar {
        ActionButton(R.string.action_copy, Icons.Outlined.ContentCopy, onClick = onCopy, modifier = Modifier.weight(1f))
        ActionButton(R.string.action_move, Icons.Outlined.DriveFileMove, enabled = canModify, onClick = onMove, modifier = Modifier.weight(1f))
        ActionButton(R.string.action_rename, Icons.Outlined.DriveFileRenameOutline, enabled = canRename, onClick = onRename, modifier = Modifier.weight(1f))
        ActionButton(R.string.action_delete, Icons.Outlined.Delete, enabled = canModify, onClick = onDelete, modifier = Modifier.weight(1f))
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { more() }
    }
}

@Composable
private fun SelectionMoreMenu(
    selected: List<FileEntry>,
    canPlay: Boolean,
    canQueue: Boolean,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    canCompress: Boolean,
    onExtract: () -> Unit,
    onBrowseArchive: () -> Unit,
    onCompress: () -> Unit,
    onShare: () -> Unit,
    onOpenWith: () -> Unit,
    onOpenAs: () -> Unit,
    onProperties: () -> Unit,
    onCopyToOther: (() -> Unit)?,
    onMoveToOther: (() -> Unit)?,
    onBookmark: () -> Unit,
    onAddToHome: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val single = selected.singleOrNull()
    val onlyFiles = selected.isNotEmpty() && selected.none { it.isDirectory }
    Box {
        ActionButton(R.string.action_more_short, Icons.Outlined.MoreHoriz, onClick = { menu = true })
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (onCopyToOther != null) MenuItem(R.string.action_copy_to_other_pane, Icons.Outlined.ContentCopy) { menu = false; onCopyToOther() }
            if (onMoveToOther != null) MenuItem(R.string.action_move_to_other_pane, Icons.Outlined.DriveFileMove) { menu = false; onMoveToOther() }
            if (canPlay) MenuItem(R.string.action_play, Icons.Outlined.PlayArrow) { menu = false; onPlay() }
            if (canQueue) {
                MenuItem(R.string.action_play_next, Icons.AutoMirrored.Outlined.PlaylistPlay) { menu = false; onPlayNext() }
                MenuItem(R.string.action_add_to_queue, Icons.AutoMirrored.Outlined.PlaylistAdd) { menu = false; onAddToQueue() }
            }
            if (onlyFiles) MenuItem(R.string.action_share, Icons.Outlined.Share) { menu = false; onShare() }
            if (single != null && !single.isDirectory) {
                MenuItem(R.string.action_open_with, Icons.AutoMirrored.Outlined.OpenInNew) { menu = false; onOpenWith() }
                MenuItem(R.string.action_open_as, Icons.Outlined.FileOpen) { menu = false; onOpenAs() }
                if (ArchivePaths.isArchive(single.name)) {
                    MenuItem(R.string.action_extract_dots, Icons.Outlined.Unarchive) { menu = false; onExtract() }
                    // Archives open on tap anyway; this is for zip-based files like APKs.
                    if (single.kind != FileKind.ARCHIVE) {
                        MenuItem(R.string.action_browse_archive, Icons.Outlined.FolderZip) { menu = false; onBrowseArchive() }
                    }
                }
            }
            if (canCompress) MenuItem(R.string.action_compress_dots, Icons.Outlined.Archive) { menu = false; onCompress() }
            MenuItem(R.string.action_properties, Icons.Outlined.Info) { menu = false; onProperties() }
            if (single != null && single.isDirectory) {
                MenuItem(R.string.action_bookmark, Icons.Outlined.BookmarkBorder) { menu = false; onBookmark() }
                MenuItem(R.string.action_add_to_home, Icons.Outlined.AddToHomeScreen) { menu = false; onAddToHome() }
            }
        }
    }
}

/** Bottom bar while picking files for, or saving files from, another app. */
@Composable
private fun ExternalBar(mode: ExternalMode, state: BrowserUiState, selected: List<FileEntry>) {
    when (mode) {
        is ExternalMode.Pick -> {
            val files = selected.filterNot { it.isDirectory }
            if (files.isEmpty()) return
            BottomAppBar {
                Text(
                    pluralStringResource(R.plurals.browser_selected_count, files.size, files.size),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(start = 16.dp),
                )
                FilledTonalButton(onClick = { mode.onPick(files) }, modifier = Modifier.padding(end = 8.dp)) {
                    Text(stringResource(R.string.external_select))
                }
            }
        }
        is ExternalMode.Save -> BottomAppBar {
            Text(
                if (state.canWrite) pluralStringResource(R.plurals.external_save_count, mode.count, mode.count)
                else stringResource(R.string.external_save_read_only),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(start = 16.dp),
            )
            FilledTonalButton(onClick = { mode.onSave(state.path) }, enabled = state.canWrite, modifier = Modifier.padding(end = 8.dp)) {
                Icon(Icons.Outlined.SaveAlt, contentDescription = null)
                Text(stringResource(R.string.external_save_here), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
private fun PasteBar(content: ClipboardContent, onPaste: () -> Unit, onCancel: () -> Unit) {
    val count = content.paths.size
    BottomAppBar {
        Text(
            pluralStringResource(if (content.cut) R.plurals.clipboard_move else R.plurals.clipboard_copy, count, count),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp),
        )
        TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        FilledTonalButton(onClick = onPaste, modifier = Modifier.padding(end = 8.dp)) {
            Icon(Icons.Outlined.ContentPaste, contentDescription = null)
            Text(stringResource(R.string.action_paste), modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun ActionButton(label: Int, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    // Five of these share the screen width, and some languages have long words for them ("Verschieben",
    // "Переименовать"): little padding, and a label that gets smaller rather than cut off.
    TextButton(onClick = onClick, enabled = enabled, modifier = modifier, contentPadding = PaddingValues(horizontal = 2.dp, vertical = 8.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null)
            val style = MaterialTheme.typography.labelSmall
            Text(
                stringResource(label),
                style = style,
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
            )
        }
    }
}

@Composable
private fun MenuItem(label: Int, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        onClick = onClick,
    )
}

@Composable
private fun ErrorState(
    error: BrowserError,
    onEnterPassword: (BrowserError.PasswordRequired) -> Unit,
    onRetry: () -> Unit,
    onEditConnection: ((Long) -> Unit)?,
    onTrust: (Long, String) -> Unit,
    hostOf: (Long) -> String,
    onSetUpElevatedAccess: (() -> Unit)?,
) {
    if (error is BrowserError.Remote) {
        RemoteErrorState(error, onRetry, onEditConnection, onTrust, hostOf)
        return
    }
    val text = when (error) {
        BrowserError.NotFound -> stringResource(R.string.browser_error_not_found)
        BrowserError.VolumeRemoved -> stringResource(R.string.browser_error_volume_removed)
        is BrowserError.AccessDenied -> stringResource(R.string.browser_error_access_denied) +
            if (error.restrictedByAndroid) "\n\n" + stringResource(R.string.browser_error_restricted_hint) else ""
        is BrowserError.PasswordRequired -> stringResource(if (error.wrong) R.string.archive_password_wrong else R.string.archive_locked)
        BrowserError.Unsupported -> stringResource(R.string.archive_unsupported)
        is BrowserError.Other -> stringResource(R.string.browser_error_generic, error.message)
        is BrowserError.Remote -> ""
    }
    if (error is BrowserError.PasswordRequired) {
        CenterMessage(text, icon = Icons.Outlined.Lock) {
            FilledTonalButton(onClick = { onEnterPassword(error) }) { Text(stringResource(R.string.archive_enter_password)) }
        }
    } else if (error is BrowserError.AccessDenied && error.local && onSetUpElevatedAccess != null) {
        CenterMessage(text, icon = Icons.Outlined.FolderOff) {
            FilledTonalButton(onClick = onSetUpElevatedAccess) { Text(stringResource(R.string.elevated_set_up)) }
        }
    } else {
        CenterMessage(text, icon = if (error == BrowserError.VolumeRemoved) Icons.Outlined.UsbOff else Icons.Outlined.FolderOff)
    }
}

@Composable
private fun RemoteErrorState(
    error: BrowserError.Remote,
    onRetry: () -> Unit,
    onEditConnection: ((Long) -> Unit)?,
    onTrust: (Long, String) -> Unit,
    hostOf: (Long) -> String,
) {
    val e = error.error
    val id = error.connectionId
    var showTrust by rememberSaveable(e) { mutableStateOf(e is VfsException.Untrusted) }
    CenterMessage(remoteErrorText(e), icon = if (e is VfsException.Unreachable) Icons.Outlined.CloudOff else Icons.Outlined.Lock) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                e is VfsException.Untrusted && id != null ->
                    FilledTonalButton(onClick = { showTrust = true }) { Text(stringResource(R.string.connection_trust_accept)) }
                else -> FilledTonalButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            }
            if (id != null && onEditConnection != null && e !is VfsException.Untrusted) {
                OutlinedButton(onClick = { onEditConnection(id) }) { Text(stringResource(R.string.connection_edit)) }
            }
        }
    }
    if (showTrust && e is VfsException.Untrusted && id != null) {
        TrustDialog(
            host = hostOf(id),
            prompt = e,
            onTrust = { showTrust = false; onTrust(id, e.fingerprint) },
            onDismiss = { showTrust = false },
        )
    }
}

@Composable
private fun CenterMessage(text: String, icon: ImageVector? = null, action: (@Composable () -> Unit)? = null) {
    // Scrollable so pull-to-refresh also works on empty/error states.
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
                    Spacer(Modifier.height(16.dp))
                }
                Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (action != null) {
                    Spacer(Modifier.height(16.dp))
                    action()
                }
            }
        }
    }
}

/**
 * Lazy lists keep the first visible item anchored when items are inserted above it. When the user is at
 * the very top, stay there instead, so new entries sorted to the top don't end up hidden above the fold.
 * Also scrolls a freshly created/renamed item into view.
 */
@Composable
private fun KeepTopAndReveal(
    entries: List<FileEntry>,
    reveal: VfsPath?,
    onRevealed: () -> Unit,
    isAtTop: () -> Boolean,
    requestTop: () -> Unit,
    isVisible: (Int) -> Boolean,
    scrollTo: suspend (Int) -> Unit,
) {
    // requestScrollToItem is meant to be called during composition, right before the new items are laid out.
    val previous = remember { PreviousEntries() }
    if (previous.value !== entries) {
        if (previous.value != null && Snapshot.withoutReadObservation(isAtTop)) requestTop()
        previous.value = entries
    }
    LaunchedEffect(entries, reveal) {
        if (reveal == null) return@LaunchedEffect
        val index = entries.indexOfFirst { it.path == reveal }
        if (index >= 0) {
            withFrameNanos { } // let the list lay out the new entries first
            if (!isVisible(index)) scrollTo(index)
            onRevealed()
        }
    }
}

private class PreviousEntries(var value: List<FileEntry>? = null)

private const val FOLDER_ANIM_MILLIS = 320
private const val HEADER_FADE_MILLIS = 150
private const val FOLDER_LOAD_GRACE_MILLIS = 250L

/**
 * How long a folder holds still before it slides in: drawing a folder's rows for the first time takes a few
 * frames' worth of time, which the slide's clock would otherwise skip over in one visible jump.
 */
private const val FOLDER_HOLD_MILLIS = 50

/**
 * [path] and every location above it. Inside an archive that continues outside: the archive file and its
 * folders, so opening an archive counts as going deeper.
 */
private fun locationChain(path: VfsPath): List<VfsPath> =
    if (path.scheme == ArchivePaths.SCHEME) locationChain(ArchivePaths.archiveOf(path)) + path.lineage() else path.lineage()

/** The whole folder slide, as when navigating normally (the slides themselves bring the easing). */
private fun fullSpec() = tween<Float>(FOLDER_ANIM_MILLIS, delayMillis = FOLDER_HOLD_MILLIS, easing = LinearEasing)

/** Finishing (or cancelling) a predictive back from mid-way: only the remaining distance, decelerating. */
private fun finishSpec(remaining: Float) =
    tween<Float>((FOLDER_ANIM_MILLIS * remaining.coerceIn(0f, 1f)).toInt(), easing = LinearOutSlowInEasing)

/** Avoids a spinner flash for fast local listings; offers to give up when loading takes long. */
@Composable
private fun DelayedProgress(onCancel: () -> Unit) {
    var visible by remember { mutableStateOf(false) }
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(250)
        visible = true
        delay(SLOW_LOAD_MILLIS - 250)
        slow = true
    }
    if (visible) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
            if (slow) {
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
            } else {
                // Keeps the spinner in place when the button appears.
                Spacer(Modifier.height(16.dp + ButtonDefaults.MinHeight))
            }
        }
    }
}

private const val SLOW_LOAD_MILLIS = 1500L
