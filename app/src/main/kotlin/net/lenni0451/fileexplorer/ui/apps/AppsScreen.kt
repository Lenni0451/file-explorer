package net.lenni0451.fileexplorer.ui.apps

import net.lenni0451.fileexplorer.data.RemovedApp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.AppFilter
import net.lenni0451.fileexplorer.core.model.AppSort
import net.lenni0451.fileexplorer.data.AppBackups
import net.lenni0451.fileexplorer.data.AppInfo
import net.lenni0451.fileexplorer.ui.common.AppIcon
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.ui.ops.OperationsIndicator
import net.lenni0451.fileexplorer.vfs.VfsPath

/** The installed apps: search, filter, sort; select some to save their APKs or uninstall them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppsScreen(
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit,
    onOpenFolder: (VfsPath) -> Unit,
    viewModel: AppsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val hasExtendedAccess by viewModel.hasExtendedAccess.collectAsStateWithLifecycle()
    val removed by viewModel.removed.collectAsStateWithLifecycle()
    removed?.let { apps -> RemovedAppsSheet(apps, onRestore = viewModel::restore, onDismiss = viewModel::hideRemoved) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    var searching by rememberSaveable { mutableStateOf(false) }
    var folderDialog by rememberSaveable { mutableStateOf(false) }
    val showLabel = stringResource(R.string.action_show)

    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose {}
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is AppsEvent.Saving -> {
                    val text = resources.getQuantityString(R.plurals.apps_saving, event.count, event.count, AppBackups.describe(event.folder))
                    if (snackbar.showSnackbar(text, actionLabel = showLabel, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) onOpenFolder(event.folder)
                }
                // One confirmation after the other: the system shows them stacked.
                is AppsEvent.Uninstall -> event.packages.forEach { AppIntents.uninstall(context, it) }
            }
        }
    }
    BackHandler(enabled = state.selectionMode || searching) {
        if (state.selectionMode) viewModel.clearSelection() else { searching = false; viewModel.setQuery("") }
    }

    Scaffold(
        topBar = {
            when {
                state.selectionMode -> TopAppBar(
                    title = { Text(pluralStringResource(R.plurals.browser_selected_count, state.selection.size, state.selection.size)) },
                    navigationIcon = {
                        IconButton(onClick = viewModel::clearSelection) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.browser_clear_selection))
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::selectAll) {
                            Icon(Icons.Outlined.SelectAll, contentDescription = stringResource(R.string.browser_select_all))
                        }
                    },
                )
                searching -> SearchBar(state.query, viewModel::setQuery, onClose = { searching = false; viewModel.setQuery("") })
                else -> TopAppBar(
                    title = { Text(stringResource(R.string.apps_title)) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    },
                    actions = {
                        IconButton(onClick = { searching = true }) {
                            Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.action_search))
                        }
                        SortMenu(state.settings.sort, state.settings.descending, viewModel::setSort)
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.apps_save_folder)) },
                                    leadingIcon = { Icon(Icons.Outlined.FolderOpen, contentDescription = null) },
                                    onClick = { menu = false; folderDialog = true },
                                )
                                if (hasExtendedAccess) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.apps_removed_title)) },
                                        leadingIcon = { Icon(Icons.Outlined.RestoreFromTrash, contentDescription = null) },
                                        onClick = { menu = false; viewModel.showRemoved() },
                                    )
                                }
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            if (state.selectionMode) {
                val selected = state.selectedApps
                BottomAppBar {
                    TextButton(onClick = viewModel::saveSelected, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.SaveAlt, contentDescription = null)
                        Text(stringResource(R.string.apps_save_apk), modifier = Modifier.padding(start = 8.dp))
                    }
                    TextButton(onClick = viewModel::uninstallSelected, enabled = selected.any { it.canUninstall }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Outlined.Delete, contentDescription = null)
                        Text(stringResource(R.string.apps_uninstall), modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        floatingActionButton = { OperationsIndicator() },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .fillMaxSize(),
        ) {
            FilterRow(state.settings.filter, viewModel::setFilter)
            HorizontalDivider()
            val apps = state.apps
            when {
                apps == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                apps.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.apps_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 8.dp),
                ) {
                    if (!state.hasUsageAccess && state.settings.sort == AppSort.SIZE) {
                        item(key = "usage") { UsageAccessCard { AppIntents.usageAccessSettings(context) } }
                    }
                    items(apps, key = { it.packageName }) { app ->
                        AppRow(
                            app = app,
                            size = state.sizeOf(app),
                            selected = app.packageName in state.selection,
                            selectionMode = state.selectionMode,
                            onClick = { if (state.selectionMode) viewModel.toggle(app.packageName) else onOpenApp(app.packageName) },
                            onLongClick = { viewModel.toggle(app.packageName) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
        }
    }

    if (folderDialog) {
        SaveFolderDialog(
            current = state.settings.saveFolder,
            onSave = { viewModel.setSaveFolder(it); folderDialog = false },
            onDismiss = { folderDialog = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchBar(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // The text lives here: [query] comes back through the list state only after the list is filtered, and a field
    // fed from that loses keystrokes and jumps its cursor while typing fast.
    var text by rememberSaveable { mutableStateOf(query) }
    TopAppBar(
        title = {
            TextField(
                value = text,
                onValueChange = { text = it; onQuery(it) },
                placeholder = { Text(stringResource(R.string.apps_search_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
            }
        },
    )
}

@Composable
private fun SortMenu(sort: AppSort, descending: Boolean, onChange: (AppSort, Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.AutoMirrored.Filled.Sort, contentDescription = stringResource(R.string.apps_sort))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AppSort.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.label)) },
                    leadingIcon = { RadioButton(selected = option == sort, onClick = null) },
                    // Picking the sort that is already on flips the direction, like a table header.
                    onClick = { onChange(option, if (option == sort) !descending else option != AppSort.NAME) },
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.view_order_descending)) },
                leadingIcon = { Checkbox(checked = descending, onCheckedChange = null) },
                onClick = { onChange(sort, !descending) },
            )
        }
    }
}

private val AppSort.label: Int
    get() = when (this) {
        AppSort.NAME -> R.string.apps_sort_name
        AppSort.SIZE -> R.string.apps_sort_size
        AppSort.INSTALLED -> R.string.apps_sort_installed
        AppSort.UPDATED -> R.string.apps_sort_updated
    }

@Composable
private fun FilterRow(filter: AppFilter, onChange: (AppFilter) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(
            AppFilter.USER to R.string.apps_filter_user,
            AppFilter.SYSTEM to R.string.apps_filter_system,
            AppFilter.ALL to R.string.apps_filter_all,
        ).forEach { (value, label) ->
            FilterChip(selected = filter == value, onClick = { onChange(value) }, label = { Text(stringResource(label)) })
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppRow(
    app: AppInfo,
    size: Long,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val version = app.versionName?.takeIf { it.isNotBlank() }
    ListItem(
        headlineContent = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                listOfNotNull(version, formatSize(size), stringResource(R.string.apps_disabled).takeIf { !app.enabled }).joinToString(" · "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        leadingContent = {
            AsyncImage(model = AppIcon(app.packageName, app.updated), contentDescription = null, modifier = Modifier.size(40.dp))
        },
        trailingContent = if (selectionMode) ({ Checkbox(checked = selected, onCheckedChange = null) }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

@Composable
internal fun UsageAccessCard(onAllow: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.apps_usage_access_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(R.string.apps_usage_access_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            TextButton(onClick = onAllow, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.apps_usage_access_allow)) }
        }
    }
}

@Composable
private fun SaveFolderDialog(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.apps_save_folder)) },
        text = {
            Column {
                Text(stringResource(R.string.apps_save_folder_hint), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** The system apps that were removed, to bring them back. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemovedAppsSheet(apps: List<RemovedApp>, onRestore: (RemovedApp) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(R.string.apps_removed_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        Text(
            stringResource(if (apps.isEmpty()) R.string.apps_removed_none else R.string.apps_removed_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            items(apps, key = { it.packageName }) { app ->
                // Android has no icon left for an app that a module took out of the system.
                val fallback = rememberVectorPainter(Icons.Outlined.Android)
                ListItem(
                    leadingContent = {
                        AsyncImage(model = AppIcon(app.packageName, 0), contentDescription = null, error = fallback, modifier = Modifier.size(40.dp))
                    },
                    headlineContent = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        Column {
                            Text(app.packageName, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            if (app.fromSystem) Text(stringResource(R.string.apps_removed_from_system), color = MaterialTheme.colorScheme.primary)
                        }
                    },
                    trailingContent = { FilledTonalButton(onClick = { onRestore(app) }) { Text(stringResource(R.string.apps_restore)) } },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}
