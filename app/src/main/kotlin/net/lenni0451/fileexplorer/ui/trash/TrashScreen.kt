package net.lenni0451.fileexplorer.ui.trash

import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.filled.Bookmark
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import net.lenni0451.fileexplorer.data.BookmarkRepository
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.TrashRepository
import net.lenni0451.fileexplorer.ops.OperationRequest
import net.lenni0451.fileexplorer.ops.OperationsController
import net.lenni0451.fileexplorer.ops.TrashRecord
import net.lenni0451.fileexplorer.ui.common.FileThumbnail
import net.lenni0451.fileexplorer.ui.common.formatDate
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.ui.ops.OperationsIndicator
import net.lenni0451.fileexplorer.vfs.FileEntry
import javax.inject.Inject

@HiltViewModel
class TrashViewModel @Inject constructor(
    private val trash: TrashRepository,
    private val operations: OperationsController,
    private val bookmarks: BookmarkRepository,
) : ViewModel() {
    val items: StateFlow<List<TrashRecord>?> = trash.items.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The recycle bin can be bookmarked (as its folder on internal storage, shown as the recycle bin). */
    val isBookmarked: StateFlow<Boolean> = bookmarks.bookmarks.map { list -> list.any { TrashRepository.isTrashDir(it.path) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    fun toggleBookmark(label: String) {
        viewModelScope.launch {
            val existing = bookmarks.bookmarks.first().filter { TrashRepository.isTrashDir(it.path) }
            if (existing.isNotEmpty()) existing.forEach { bookmarks.remove(it.path) }
            else trash.primaryTrashDir()?.let { bookmarks.add(it, label) }
        }
    }

    fun restore(records: List<TrashRecord>) {
        if (records.isNotEmpty()) operations.start(OperationRequest.Restore(records))
    }

    fun purge(records: List<TrashRecord>) {
        if (records.isNotEmpty()) operations.start(OperationRequest.PurgeTrash(records))
    }

    /** Whether deleting asks first (the same setting as deleting in the browser). */
    val confirmDelete: Boolean get() = operations.operationSettings.value.confirmDelete
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(onBack: () -> Unit, viewModel: TrashViewModel = hiltViewModel()) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val isBookmarked by viewModel.isBookmarked.collectAsStateWithLifecycle()
    val title = stringResource(R.string.trash_title)
    var confirmEmpty by rememberSaveable { mutableStateOf(false) }
    // A permanent delete is one tap on a small icon: ask first, unless the user turned confirmations off.
    var confirmId by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.trash_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(if (isBookmarked) R.string.action_remove_bookmark else R.string.action_bookmark)) },
                                leadingIcon = { Icon(if (isBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, null) },
                                onClick = { menu = false; viewModel.toggleBookmark(title) },
                            )
                            if (!items.isNullOrEmpty()) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.trash_restore_all)) },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.Undo, null) },
                                    onClick = { menu = false; viewModel.restore(items.orEmpty()) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.trash_empty_action)) },
                                    leadingIcon = { Icon(Icons.Outlined.DeleteForever, null) },
                                    onClick = { menu = false; confirmEmpty = true },
                                )
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = { OperationsIndicator() },
    ) { padding ->
        val list = items
        when {
            list == null -> Unit
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.trash_empty), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(contentPadding = padding) {
                items(list, key = { it.id }) { record ->
                    TrashItem(
                        record = record,
                        onRestore = { viewModel.restore(listOf(record)) },
                        onDelete = { if (viewModel.confirmDelete) confirmId = record.id else viewModel.purge(listOf(record)) },
                    )
                }
            }
        }
    }

    if (confirmEmpty) {
        val count = items.orEmpty().size
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            title = { Text(stringResource(R.string.trash_empty_title)) },
            text = { Text(pluralStringResource(R.plurals.trash_empty_message, count, count)) },
            confirmButton = {
                TextButton(onClick = { viewModel.purge(items.orEmpty()); confirmEmpty = false }) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    items.orEmpty().firstOrNull { it.id == confirmId }?.let { record ->
        AlertDialog(
            onDismissRequest = { confirmId = null },
            title = { Text(stringResource(R.string.browser_delete_title)) },
            text = { Text(stringResource(R.string.trash_delete_message, record.name)) },
            confirmButton = {
                TextButton(onClick = { viewModel.purge(listOf(record)); confirmId = null }) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = { TextButton(onClick = { confirmId = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun TrashItem(record: TrashRecord, onRestore: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    // Type comes from the original name; the content (for thumbnails) lives at the recycle bin location.
    val entry = FileEntry(record.originalPath, isDirectory = record.isDirectory, size = record.size)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileThumbnail(entry, thumbnails = true, size = 40.dp, source = record.trashPath)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(record.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                stringResource(R.string.trash_from, record.originalPath.parent?.path ?: "/"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                listOfNotNull(
                    stringResource(R.string.trash_deleted_at, formatDate(context, record.deletedAt)),
                    record.size.takeIf { it >= 0 }?.let { formatSize(it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRestore) {
            Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = stringResource(R.string.action_restore))
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Outlined.DeleteForever,
                contentDescription = stringResource(R.string.delete_permanently),
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}
