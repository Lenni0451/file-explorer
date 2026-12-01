package net.lenni0451.fileexplorer.ui.home

import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.RestartAlt
import net.lenni0451.fileexplorer.core.model.HomeLayout
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import net.lenni0451.fileexplorer.data.Bookmark
import net.lenni0451.fileexplorer.ui.ops.OperationsIndicator
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.StorageAccess
import net.lenni0451.fileexplorer.vfs.local.VolumeInfo
import net.lenni0451.fileexplorer.ui.common.tint
import net.lenni0451.fileexplorer.ui.common.icon
import net.lenni0451.fileexplorer.data.label
import net.lenni0451.fileexplorer.vfs.media.LibraryCategory
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Close
import net.lenni0451.fileexplorer.ui.external.ExternalMode
import net.lenni0451.fileexplorer.ui.external.LocalExternalMode
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.ui.connections.label
import net.lenni0451.fileexplorer.ui.connections.rememberLocalNetworkAccess

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenFolder: (VfsPath) -> Unit,
    onOpenTrash: () -> Unit,
    /** Opens the storage tools (analysis, largest files). */
    onOpenStorageTools: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    /** Set when running for another app (picker, "Save to"): shows a close button instead of settings. */
    onClose: (() -> Unit)? = null,
    /** Opens the connection editor (0 for a new connection); null hides adding and editing. */
    onEditConnection: ((Long) -> Unit)? = null,
    /** Opens "Access from network"; null hides it. */
    onOpenServer: (() -> Unit)? = null,
    /** Shows a back arrow (the home screen of the second pane, back to its folder). */
    onBack: (() -> Unit)? = null,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val connections by viewModel.connections.collectAsStateWithLifecycle()
    val opening by viewModel.opening.collectAsStateWithLifecycle()
    val serverRunning by viewModel.serverRunning.collectAsStateWithLifecycle()
    var connectionMenu by remember { mutableStateOf<RemoteConnection?>(null) }
    var deleteConnection by remember { mutableStateOf<RemoteConnection?>(null) }
    LaunchedEffect(viewModel) { viewModel.openFolder.collect(onOpenFolder) }
    val openConnection = rememberLocalNetworkAccess(viewModel::openConnection)
    val external = LocalExternalMode.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    var removeBookmark by remember { mutableStateOf<Bookmark?>(null) }
    val editing by viewModel.editing.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    val editable = external == null
    BackHandler(enabled = editing) { viewModel.setEditing(false) }
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    Scaffold(
        floatingActionButton = { OperationsIndicator() },
        topBar = {
            if (editing) {
                TopAppBar(
                    title = { Text(stringResource(R.string.home_edit_layout)) },
                    navigationIcon = {
                        IconButton(onClick = { viewModel.setEditing(false) }) {
                            Icon(Icons.Outlined.Check, contentDescription = stringResource(R.string.action_done))
                        }
                    },
                    actions = {
                        IconButton(onClick = { confirmReset = true }) {
                            Icon(Icons.Outlined.RestartAlt, contentDescription = stringResource(R.string.action_reset))
                        }
                    },
                )
                return@Scaffold
            }
            TopAppBar(
                title = { Text(externalTitle(external) ?: stringResource(R.string.app_name)) },
                navigationIcon = {
                    if (onClose != null) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_cancel))
                        }
                    } else if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back))
                        }
                    }
                },
                actions = {
                    if (editable) {
                        IconButton(onClick = { viewModel.setEditing(true) }) {
                            Icon(Icons.Outlined.DashboardCustomize, contentDescription = stringResource(R.string.home_edit_layout))
                        }
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.action_settings))
                        }
                    }
                },
            )
        },
    ) { padding ->
        val items = homeItems(
            state = state,
            connections = connections.orEmpty(),
            bookmarks = bookmarks.orEmpty(),
            serverRunning = serverRunning,
            opening = opening,
            external = external,
            canEditConnections = onEditConnection != null,
            hasServer = onOpenServer != null,
            onOpenFolder = onOpenFolder,
            onOpenTrash = onOpenTrash,
            onOpenStorageTools = onOpenStorageTools,
            onOpenApps = onOpenApps,
            onOpenServer = { onOpenServer?.invoke() },
            onOpenConnection = { openConnection(it) },
            onConnectionMenu = { connectionMenu = it },
            onAddConnection = { onEditConnection?.invoke(0) },
            onBookmarkMenu = { removeBookmark = it },
        )
        // Nothing until the layout and everything in it is read (a moment): otherwise the default order would
        // flash first, and categories and entries would pop in one after another.
        val l = layout?.takeIf { state.loaded && connections != null && bookmarks != null }
        HomeGrid(
            layout = l ?: HomeLayout(categories = emptyList()),
            items = items,
            editable = editable && l != null,
            editing = editing,
            viewModel = viewModel,
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                // Minus the spacing after the invisible "top" item.
                top = (padding.calculateTopPadding() - 12.dp).coerceAtLeast(0.dp),
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
        ) {
            // The grid keeps its first visible item in place when items appear above it. Volumes and the layout
            // arrive a moment after the rest, so without a fixed first item the screen would open scrolled down.
            item(key = "top", span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(0.dp)) }
            if (!state.hasStorageAccess) {
                item(key = "permission", span = { GridItemSpan(maxLineSpan) }) { PermissionCard() }
            }
        }
    }

    connectionMenu?.let { connection ->
        // The long press that opened the menu also started editing the layout: an action ends it again.
        fun choose(action: () -> Unit) {
            connectionMenu = null
            viewModel.setEditing(false)
            action()
        }
        AlertDialog(
            onDismissRequest = { connectionMenu = null },
            title = { Text(connection.displayName) },
            text = {
                Column {
                    MenuRow(stringResource(R.string.action_edit), Icons.Outlined.Edit) { choose { onEditConnection?.invoke(connection.id) } }
                    MenuRow(stringResource(R.string.action_duplicate), Icons.Outlined.ContentCopy) { choose { viewModel.duplicateConnection(connection) } }
                    MenuRow(stringResource(R.string.action_delete), Icons.Outlined.Delete) { choose { deleteConnection = connection } }
                }
            },
            confirmButton = { TextButton(onClick = { connectionMenu = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    deleteConnection?.let { connection ->
        AlertDialog(
            onDismissRequest = { deleteConnection = null },
            title = { Text(stringResource(R.string.connection_delete_title, connection.displayName)) },
            text = { Text(stringResource(R.string.connection_delete_text)) },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteConnection(connection); deleteConnection = null }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleteConnection = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.home_layout_reset_title)) },
            text = { Text(stringResource(R.string.home_layout_reset_text)) },
            confirmButton = {
                TextButton(onClick = { viewModel.resetLayout(); confirmReset = false }) { Text(stringResource(R.string.action_reset)) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    removeBookmark?.let { bookmark ->
        AlertDialog(
            onDismissRequest = { removeBookmark = null },
            title = { Text(bookmark.label) },
            text = { Text(bookmark.path.path) },
            confirmButton = {
                TextButton(onClick = { viewModel.removeBookmark(bookmark); removeBookmark = null; viewModel.setEditing(false) }) {
                    Text(stringResource(R.string.action_remove_bookmark))
                }
            },
            dismissButton = { TextButton(onClick = { removeBookmark = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
fun externalTitle(mode: ExternalMode?): String? = when (mode) {
    null -> null
    is ExternalMode.Pick -> stringResource(if (mode.multiple) R.string.external_pick_files else R.string.external_pick_file)
    is ExternalMode.Save -> stringResource(R.string.external_save_to)
}

@Composable
private fun PermissionCard() {
    val context = LocalContext.current
    val legacyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.home_permission_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.home_permission_text), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                if (StorageAccess.usesAllFilesAccess) {
                    try {
                        context.startActivity(StorageAccess.allFilesAccessIntent(context))
                    } catch (_: ActivityNotFoundException) {
                        context.startActivity(StorageAccess.allFilesAccessFallbackIntent())
                    }
                } else {
                    legacyLauncher.launch(StorageAccess.legacyPermissions)
                }
            }) {
                Text(stringResource(R.string.home_permission_grant))
            }
        }
    }
}

@Composable
private fun MenuRow(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
