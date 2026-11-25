package net.lenni0451.fileexplorer.ui.home

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.Delete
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenFolder: (VfsPath) -> Unit,
    onOpenTrash: () -> Unit,
    /** Set when running for another app (picker, "Save to"): shows a close button instead of settings. */
    onClose: (() -> Unit)? = null,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val external = LocalExternalMode.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    var removeBookmark by remember { mutableStateOf<Bookmark?>(null) }
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    Scaffold(
        floatingActionButton = { OperationsIndicator() },
        topBar = {
            TopAppBar(
                title = { Text(externalTitle(external) ?: stringResource(R.string.app_name)) },
                navigationIcon = {
                    if (onClose != null) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_cancel))
                        }
                    }
                },
                actions = {
                    if (external == null) {
                        IconButton(onClick = onOpenSettings) {
                            Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.action_settings))
                        }
                    }
                },
            )
        },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 104.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!state.hasStorageAccess) {
                item(span = { GridItemSpan(maxLineSpan) }) { PermissionCard() }
            }

            item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle(stringResource(R.string.home_section_storage)) }
            items(state.volumes, key = { it.root.toString() }, span = { GridItemSpan(maxLineSpan) }) { volume ->
                VolumeCard(volume, onClick = { onOpenFolder(volume.root) })
            }

            item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle(stringResource(R.string.home_section_folders)) }
            items(state.folders, key = { it.path.toString() }) { folder ->
                FolderTile(stringResource(folder.label), onClick = { onOpenFolder(folder.path) })
            }
            if (external == null) item(key = "trash") {
                FolderTile(
                    stringResource(R.string.home_recycle_bin),
                    icon = Icons.Outlined.Delete,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = onOpenTrash,
                )
            }

            // The library is read-only: useful for picking, not for saving.
            if (external !is ExternalMode.Save) item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle(stringResource(R.string.home_section_library)) }
            if (external !is ExternalMode.Save) items(LibraryCategory.entries, key = { "lib:" + it.id }) { category ->
                val kind = category.kind
                FolderTile(
                    stringResource(category.label),
                    icon = category.icon,
                    tint = kind?.tint() ?: MaterialTheme.colorScheme.primary,
                    onClick = { onOpenFolder(category.path) },
                )
            }

            if (bookmarks.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle(stringResource(R.string.home_section_bookmarks)) }
                items(bookmarks, key = { "bm:" + it.path }) { bookmark ->
                    FolderTile(
                        bookmark.label,
                        icon = Icons.Filled.Bookmark,
                        onClick = { onOpenFolder(bookmark.path) },
                        onLongClick = { removeBookmark = bookmark },
                    )
                }
            }
        }
    }

    removeBookmark?.let { bookmark ->
        AlertDialog(
            onDismissRequest = { removeBookmark = null },
            title = { Text(bookmark.label) },
            text = { Text(bookmark.path.path) },
            confirmButton = {
                TextButton(onClick = { viewModel.removeBookmark(bookmark); removeBookmark = null }) {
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

private val LibraryCategory.kind: FileKind?
    get() = when (this) {
        LibraryCategory.IMAGES -> FileKind.IMAGE
        LibraryCategory.AUDIO -> FileKind.AUDIO
        LibraryCategory.VIDEOS -> FileKind.VIDEO
        LibraryCategory.DOCUMENTS -> FileKind.DOCUMENT
        LibraryCategory.APKS -> FileKind.APK
        LibraryCategory.ARCHIVES -> FileKind.ARCHIVE
        LibraryCategory.RECENT -> null
    }

private val LibraryCategory.icon: ImageVector
    get() = kind?.icon() ?: Icons.Outlined.History

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp),
    )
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
private fun VolumeCard(volume: VolumeInfo, onClick: () -> Unit) {
    val context = LocalContext.current
    ElevatedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = when {
                    volume.isPrimary -> Icons.Outlined.PhoneAndroid
                    volume.label.contains("usb", ignoreCase = true) -> Icons.Outlined.Usb
                    else -> Icons.Outlined.SdCard
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(volume.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { volume.usedFraction },
                    modifier = Modifier.fillMaxWidth(),
                    drawStopIndicator = {},
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(
                        R.string.home_storage_free,
                        formatSize(context, volume.freeBytes),
                        formatSize(context, volume.totalBytes),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderTile(
    label: String,
    onClick: () -> Unit,
    icon: ImageVector = Icons.Filled.Folder,
    tint: Color = FileKind.FOLDER.tint(),
    onLongClick: (() -> Unit)? = null,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(36.dp))
            Spacer(Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
