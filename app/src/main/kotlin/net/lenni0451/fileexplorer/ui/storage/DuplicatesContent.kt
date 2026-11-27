package net.lenni0451.fileexplorer.ui.storage

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.DuplicateState
import net.lenni0451.fileexplorer.data.ScanState
import net.lenni0451.fileexplorer.ops.SizeNode
import net.lenni0451.fileexplorer.ui.common.FileThumbnail
import net.lenni0451.fileexplorer.ui.common.formatDate
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.text.NumberFormat

@Composable
internal fun DuplicatesContent(
    scan: ScanState.Done,
    state: DuplicateState,
    root: VfsPath,
    selection: Set<String>,
    padding: PaddingValues,
    onRescan: () -> Unit,
    onToggle: (SizeNode) -> Unit,
    onLongClick: (SizeNode) -> Unit,
) {
    LazyColumn(contentPadding = padding) {
        item(key = "info") { ScanInfo(scan, onRescan) }
        when (state) {
            DuplicateState.Waiting -> item(key = "progress") { ComparingProgress(DuplicateState.Comparing()) }
            is DuplicateState.Comparing -> item(key = "progress") { ComparingProgress(state) }
            is DuplicateState.Done -> {
                val groups = state.groups
                item(key = "summary") {
                    Text(
                        if (groups.isEmpty()) {
                            stringResource(R.string.storage_dup_none)
                        } else {
                            stringResource(
                                R.string.storage_scan_progress,
                                pluralStringResource(R.plurals.storage_dup_groups, groups.size, groups.size),
                                stringResource(R.string.storage_dup_freeable, formatSize(groups.sumOf { it.wasted })),
                            )
                        },
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = if (groups.isEmpty()) TextAlign.Center else TextAlign.Start,
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                    )
                }
                val prefix = root.path.trimEnd('/') + "/"
                groups.forEachIndexed { index, group ->
                    item(key = "g:${state.version}:$index") {
                        Text(
                            pluralStringResource(R.plurals.storage_dup_copies, group.files.size, group.files.size, formatSize(group.size)),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(group.files, key = { "d:${state.version}:${it.path}" }) { node ->
                        DuplicateRow(node, prefix, node.path.toString() in selection, { onToggle(node) }, { onLongClick(node) })
                    }
                }
            }
        }
    }
}

@Composable
private fun ComparingProgress(state: DuplicateState.Comparing) {
    val number = NumberFormat.getIntegerInstance()
    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(if (state.fullPass) R.string.storage_dup_comparing else R.string.storage_dup_candidates),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(12.dp))
        if (state.fullPass && state.bytes > 0) {
            LinearProgressIndicator(progress = { (state.bytesDone.toDouble() / state.bytes).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(8.dp))
        if (state.files > 0) {
            Text(
                stringResource(
                    R.string.storage_dup_progress,
                    number.format(state.filesDone), number.format(state.files),
                    formatSize(state.bytesDone), formatSize(state.bytes),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        state.current?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DuplicateRow(node: SizeNode, prefix: String, selected: Boolean, onToggle: () -> Unit, onLongClick: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onToggle, onLongClick = onLongClick)
            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = selected, onCheckedChange = { onToggle() })
        FileThumbnail(
            FileEntry(node.path, isDirectory = false, size = node.size, lastModified = node.lastModified),
            thumbnails = true,
            size = 40.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(node.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val folder = node.path.parent?.path?.let { "$it/".removePrefix(prefix).trimEnd('/') }?.ifEmpty { "/" }.orEmpty()
            Text(
                listOf(folder, formatDate(context, node.lastModified)).filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}
