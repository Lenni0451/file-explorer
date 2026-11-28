package net.lenni0451.fileexplorer.ui.home

import androidx.compose.material.icons.outlined.Language
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.HomeKeys
import net.lenni0451.fileexplorer.core.model.HomeSection
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.data.Bookmark
import net.lenni0451.fileexplorer.data.TrashRepository
import net.lenni0451.fileexplorer.data.label
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.ui.common.icon
import net.lenni0451.fileexplorer.ui.common.tint
import net.lenni0451.fileexplorer.ui.connections.label
import net.lenni0451.fileexplorer.ui.external.ExternalMode
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.VolumeInfo
import net.lenni0451.fileexplorer.vfs.media.LibraryCategory

/** One entry of the home screen: a wide card (volumes, the system root), a tile or an action button. */
internal class HomeItem(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val tint: Color,
    val wide: Boolean = false,
    /** A button rather than a place (e.g. "Add connection"): a round button, always last in its section. */
    val action: Boolean = false,
    val subtitle: String? = null,
    /** Free space bar for storage volumes. */
    val volume: VolumeInfo? = null,
    val busy: Boolean = false,
    val onClick: () -> Unit = {},
    /** Its menu (edit a connection, remove a bookmark): opened by a long press that doesn't drag, or a tap while editing. */
    val onMenu: (() -> Unit)? = null,
)

@get:StringRes
internal val HomeSection.label: Int
    get() = when (this) {
        HomeSection.STORAGE -> R.string.home_section_storage
        HomeSection.FOLDERS -> R.string.home_section_folders
        HomeSection.LIBRARY -> R.string.home_section_library
        HomeSection.NETWORK -> R.string.home_section_network
        HomeSection.BOOKMARKS -> R.string.home_section_bookmarks
    }

/** Everything the home screen can show, by section, in its natural order and before the user's layout. */
@Composable
internal fun homeItems(
    state: HomeUiState,
    connections: List<RemoteConnection>,
    bookmarks: List<Bookmark>,
    serverRunning: Boolean,
    opening: Long?,
    external: ExternalMode?,
    canEditConnections: Boolean,
    hasServer: Boolean,
    onOpenFolder: (VfsPath) -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenStorageTools: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    onOpenServer: () -> Unit = {},
    onOpenConnection: (RemoteConnection) -> Unit = {},
    onConnectionMenu: (RemoteConnection) -> Unit = {},
    onAddConnection: () -> Unit = {},
    onBookmarkMenu: (Bookmark) -> Unit = {},
): Map<HomeSection, List<HomeItem>> {
    val context = LocalContext.current
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val folderTint = FileKind.FOLDER.tint()

    val storage = buildList {
        add(
            HomeItem(
                key = HomeKeys.ROOT,
                label = stringResource(R.string.home_system_root),
                icon = Icons.Outlined.AccountTree,
                tint = primary,
                wide = true,
                subtitle = "/",
                onClick = { onOpenFolder(VfsPath.local("/")) },
            ),
        )
        state.volumes.forEach { volume ->
            val free = stringResource(
                R.string.home_storage_free,
                formatSize(volume.freeBytes),
                formatSize(volume.totalBytes),
            )
            add(
                HomeItem(
                    key = HomeKeys.volume(volume.root.path),
                    label = volume.label,
                    icon = volume.icon,
                    tint = primary,
                    wide = true,
                    // Internal storage's file system is the phone's business; a drive's decides what it can hold.
                    subtitle = volume.fileSystem?.takeIf { !volume.isPrimary }
                        ?.let { stringResource(R.string.home_storage_with_fs, free, it) } ?: free,
                    volume = volume,
                    onClick = { onOpenFolder(volume.root) },
                ),
            )
        }
        if (external == null) {
            add(
                HomeItem(
                    key = HomeKeys.STORAGE_TOOLS,
                    label = stringResource(R.string.storage_tools),
                    icon = Icons.Outlined.DonutLarge,
                    tint = primary,
                    wide = true,
                    subtitle = stringResource(R.string.storage_tools_subtitle),
                    onClick = onOpenStorageTools,
                ),
            )
            add(
                HomeItem(
                    key = HomeKeys.APPS,
                    label = stringResource(R.string.apps_title),
                    icon = Icons.Outlined.Apps,
                    tint = primary,
                    wide = true,
                    subtitle = stringResource(R.string.apps_subtitle),
                    onClick = onOpenApps,
                ),
            )
        }
    }

    val folders = buildList {
        state.folders.forEach { folder ->
            add(HomeItem(folder.key, stringResource(folder.label), Icons.Filled.Folder, folderTint, onClick = { onOpenFolder(folder.path) }))
        }
        if (external == null) {
            add(HomeItem(HomeKeys.TRASH, stringResource(R.string.home_recycle_bin), Icons.Outlined.Delete, muted, onClick = onOpenTrash))
        }
    }

    // The library is read-only: useful for picking, not for saving.
    val library = if (external is ExternalMode.Save) emptyList() else LibraryCategory.entries.map { category ->
        HomeItem(
            key = HomeKeys.library(category.id),
            label = stringResource(category.label),
            icon = category.icon,
            tint = category.kind?.tint() ?: primary,
            onClick = { onOpenFolder(category.path) },
        )
    }

    val network = buildList {
        if (hasServer) {
            add(
                HomeItem(
                    key = HomeKeys.SERVER,
                    label = stringResource(R.string.server_title_short),
                    icon = Icons.Outlined.WifiTethering,
                    tint = if (serverRunning) primary else muted,
                    subtitle = stringResource(if (serverRunning) R.string.server_on else R.string.server_off),
                    onClick = onOpenServer,
                ),
            )
        }
        connections.forEach { connection ->
            add(
                HomeItem(
                    key = HomeKeys.connection(connection.id),
                    label = connection.displayName,
                    icon = connection.protocol.icon,
                    tint = MaterialTheme.colorScheme.tertiary,
                    subtitle = stringResource(connection.protocol.label),
                    busy = opening == connection.id,
                    onClick = { onOpenConnection(connection) },
                    onMenu = if (canEditConnections) { { onConnectionMenu(connection) } } else null,
                ),
            )
        }
        if (canEditConnections) {
            add(HomeItem(HomeKeys.ADD_CONNECTION, stringResource(R.string.home_add_connection), Icons.Outlined.Add, muted, action = true, onClick = onAddConnection))
        }
    }

    val bookmarkItems = bookmarks.mapNotNull { bookmark ->
        // A bookmark of the recycle bin's folder stands for the recycle bin itself (not offered when picking files).
        val trash = TrashRepository.isTrashDir(bookmark.path)
        if (trash && external != null) return@mapNotNull null
        HomeItem(
            key = HomeKeys.bookmark(bookmark.path.toString()),
            label = bookmark.label,
            icon = if (trash) Icons.Outlined.Delete else Icons.Filled.Bookmark,
            tint = if (trash) muted else folderTint,
            onClick = { if (trash) onOpenTrash() else onOpenFolder(bookmark.path) },
            onMenu = { onBookmarkMenu(bookmark) },
        )
    }

    return mapOf(
        HomeSection.STORAGE to storage,
        HomeSection.FOLDERS to folders,
        HomeSection.LIBRARY to library,
        HomeSection.NETWORK to network,
        HomeSection.BOOKMARKS to bookmarkItems,
    )
}

/**
 * [item] as a card, tile or button. [modifier] goes on the clickable surface (the drag handle while editing);
 * [onRemove] shows a remove badge.
 */
@Composable
internal fun HomeItemView(
    item: HomeItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = item.onClick,
    onLongClick: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    if (item.action) {
        ActionButton(item, modifier, onClick, onRemove)
        return
    }
    Box {
        if (item.wide) WideCard(item, modifier, onClick, onLongClick) else Tile(item, modifier, onClick, onLongClick)
        onRemove?.let { RemoveBadge(item, it) }
    }
}

@Composable
private fun BoxScope.RemoveBadge(item: HomeItem, onRemove: () -> Unit) {
    FilledTonalIconButton(
        onClick = onRemove,
        modifier = Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp).size(28.dp),
        colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.home_remove_entry, item.label), modifier = Modifier.size(16.dp))
    }
}

/** Whether the item takes a whole row of the grid. */
internal val HomeItem.fullRow: Boolean get() = wide

@Composable
private fun ActionButton(item: HomeItem, modifier: Modifier, onClick: () -> Unit, onRemove: (() -> Unit)?) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // An invisible tile (with a subtitle line, like the connections next to it) gives the cell the same
        // height as its neighbours, so the button sits in the middle of the row.
        Column(
            Modifier
                .fillMaxWidth()
                .alpha(0f)
                .padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.size(36.dp))
            Spacer(Modifier.height(8.dp))
            Text(" ", style = MaterialTheme.typography.labelLarge)
            Text(" ", style = MaterialTheme.typography.labelSmall)
        }
        Box {
            FilledTonalIconButton(onClick = onClick, modifier = modifier.size(56.dp)) {
                Icon(item.icon, contentDescription = item.label)
            }
            onRemove?.let { RemoveBadge(item, it) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WideCard(item: HomeItem, modifier: Modifier, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(item.icon, contentDescription = null, tint = item.tint, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(item.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.volume?.let { volume ->
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { volume.usedFraction },
                        modifier = Modifier.fillMaxWidth(),
                        drawStopIndicator = {},
                    )
                    Spacer(Modifier.height(6.dp))
                }
                item.subtitle?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(item: HomeItem, modifier: Modifier, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (item.busy) {
                CircularProgressIndicator(Modifier.size(36.dp).padding(4.dp), strokeWidth = 3.dp)
            } else {
                Icon(item.icon, contentDescription = null, tint = item.tint, modifier = Modifier.size(36.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(item.label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.subtitle != null) {
                Text(item.subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

private val VolumeInfo.icon: ImageVector
    get() = when {
        isPrimary -> Icons.Outlined.PhoneAndroid
        label.contains("usb", ignoreCase = true) -> Icons.Outlined.Usb
        else -> Icons.Outlined.SdCard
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

private val RemoteProtocol.icon: ImageVector
    get() = when (this) {
        RemoteProtocol.SMB -> Icons.Outlined.Lan
        RemoteProtocol.FTP -> Icons.Outlined.Dns
        RemoteProtocol.SFTP -> Icons.Outlined.Terminal
        RemoteProtocol.WEBDAV -> Icons.Outlined.Language
    }
