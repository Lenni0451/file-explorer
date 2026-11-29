package net.lenni0451.fileexplorer.ui.properties

import androidx.compose.ui.text.style.TextDecoration
import androidx.core.net.toUri
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ui.common.formatDate
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.security.MessageDigest
import java.text.NumberFormat
import net.lenni0451.fileexplorer.vfs.local.FileSystemTypes
import javax.inject.Inject

data class PropertiesState(
    val entries: List<FileEntry> = emptyList(),
    /** Total size, file and folder counts below the selection; null while calculating. */
    val totalBytes: Long? = null,
    val files: Int = 0,
    val folders: Int = 0,
    val checksums: Map<String, String>? = null,
    val checksumsRunning: Boolean = false,
    /** "FAT32", "exFAT", ... for a single local item. */
    val fileSystem: String? = null,
    /** Where a single symbolic link points; empty if that can't be told, null for anything else. */
    val linkTarget: String? = null,
    /** Metadata of a single picture (size in pixels, camera, place, ...); empty for anything else. */
    val photo: List<PhotoDetail> = emptyList(),
)

@HiltViewModel
class PropertiesViewModel @Inject constructor(
    private val registry: VfsRegistry,
) : ViewModel() {
    private val _state = MutableStateFlow(PropertiesState())
    val state: StateFlow<PropertiesState> = _state.asStateFlow()
    private var job: Job? = null

    fun load(paths: List<VfsPath>) {
        job?.cancel()
        _state.value = PropertiesState()
        job = viewModelScope.launch(Dispatchers.IO) {
            val entries = paths.mapNotNull { p -> runCatching { registry.fileSystemFor(p).stat(p) }.getOrNull() }
            val fileSystem = entries.singleOrNull()?.path?.takeIf { it.scheme == VfsPath.SCHEME_FILE }
                ?.let { FileSystemTypes.displayName(it.path) }
            _state.update { it.copy(entries = entries, fileSystem = fileSystem) }
            entries.singleOrNull()?.takeIf { it.isSymlink }?.let { link ->
                val target = runCatching { registry.fileSystemFor(link.path).linkTarget(link.path) }.getOrNull()
                _state.update { it.copy(linkTarget = target.orEmpty()) }
            }
            entries.singleOrNull()?.let { entry ->
                val photo = runCatching { PhotoDetails.read(registry, entry) }.getOrDefault(emptyList())
                if (photo.isNotEmpty()) _state.update { it.copy(photo = photo) }
            }
            var bytes = 0L
            var files = 0
            var folders = 0
            suspend fun walk(entry: FileEntry, selected: Boolean) {
                ensureActive()
                // Links inside the selection aren't followed (their target is elsewhere, and one pointing back up
                // would never end); a selected link shows what it leads to.
                if (entry.isDirectory && (selected || !entry.isSymlink)) {
                    folders++
                    val children = try {
                        registry.fileSystemFor(entry.path).list(entry.path)
                    } catch (_: VfsException) {
                        emptyList()
                    }
                    children.forEach { walk(it, selected = false) }
                } else {
                    files++
                    bytes += entry.size.coerceAtLeast(0)
                }
            }
            entries.forEach { walk(it, selected = true) }
            // The selected folders themselves aren't "contents".
            val ownFolders = entries.count { it.isDirectory }
            _state.update { it.copy(totalBytes = bytes, files = files, folders = folders - ownFolders) }
        }
    }

    fun calculateChecksums() {
        val entry = _state.value.entries.singleOrNull()?.takeIf { !it.isDirectory } ?: return
        _state.update { it.copy(checksumsRunning = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val digests = listOf("MD5", "SHA-1", "SHA-256").associateWith { MessageDigest.getInstance(it) }
                    registry.fileSystemFor(entry.path).openRead(entry.path).use { input ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            digests.values.forEach { it.update(buffer, 0, read) }
                        }
                    }
                    digests.mapValues { (_, d) -> d.digest().joinToString("") { "%02x".format(it) } }
                }.getOrNull()
            }
            _state.update { it.copy(checksums = result, checksumsRunning = false) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PropertiesSheet(
    paths: List<VfsPath>,
    onDismiss: () -> Unit,
    viewModel: PropertiesViewModel = hiltViewModel(key = paths.joinToString("|")),
) {
    LaunchedEffect(paths) { viewModel.load(paths) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val single = state.entries.singleOrNull()

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            Text(
                single?.name?.ifEmpty { single.path.path } ?: pluralStringResource(R.plurals.props_selected, paths.size, paths.size),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            if (single != null) {
                PropRow(R.string.props_location, single.path.parent?.path ?: "/")
                PropRow(R.string.props_type, if (single.isDirectory) stringResource(R.string.props_type_folder) else single.mimeType)
                state.linkTarget?.let { target ->
                    PropRow(R.string.props_link_target, target.ifEmpty { stringResource(R.string.props_link_target_unknown) })
                }
            }
            val total = state.totalBytes
            PropRow(
                R.string.props_size,
                if (total == null) stringResource(R.string.props_calculating)
                else stringResource(R.string.props_size_exact, formatSize(total), NumberFormat.getIntegerInstance().format(total)),
            )
            if (state.entries.any { it.isDirectory } || state.entries.size > 1) {
                PropRow(
                    R.string.props_contents,
                    if (total == null) stringResource(R.string.props_calculating)
                    else stringResource(
                        R.string.props_contents_value,
                        pluralStringResource(R.plurals.props_files, state.files, state.files),
                        pluralStringResource(R.plurals.props_folders, state.folders, state.folders),
                    ),
                )
            }
            if (single != null) {
                PropRow(R.string.props_modified, formatDate(context, single.lastModified))
                PropRow(R.string.props_access, stringResource(if (single.canWrite) R.string.props_access_rw else R.string.props_access_ro))
                state.fileSystem?.let { PropRow(R.string.props_file_system, it) }
            }
            if (state.photo.isNotEmpty()) {
                Text(
                    stringResource(R.string.photo_details),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
                state.photo.forEach { detail ->
                    val geo = detail.geo
                    if (geo == null) {
                        PropRow(detail.label, detail.value)
                    } else {
                        // The place opens in a maps app.
                        PropRow(detail.label, detail.value, onClick = {
                            val uri = "geo:${geo.first},${geo.second}?q=${geo.first},${geo.second}".toUri()
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                        })
                    }
                }
            }
            if (single != null && !single.isDirectory) {
                Text(
                    stringResource(R.string.props_checksums),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
                val sums = state.checksums
                when {
                    state.checksumsRunning -> CircularProgressIndicator(Modifier.size(24.dp))
                    sums != null -> sums.forEach { (name, value) ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText(name, value))
                                    Toast.makeText(context, R.string.props_copied, Toast.LENGTH_SHORT).show()
                                }
                                .padding(vertical = 6.dp),
                        ) {
                            Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(value, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                    else -> FilledTonalButton(onClick = viewModel::calculateChecksums) { Text(stringResource(R.string.props_calculate)) }
                }
            }
        }
    }
}

@Composable
private fun PropRow(label: Int, value: String, onClick: (() -> Unit)? = null) = PropRow(stringResource(label), value, onClick)

/** A label and its value side by side; also used by the player's info panel. */
@Composable
internal fun PropRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.35f).padding(end = 8.dp),
        )
        if (onClick != null) {
            // A link: underlined in the accent color.
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(0.65f).clickable(onClick = onClick),
            )
        } else {
            SelectionContainer(Modifier.weight(0.65f)) {
                Text(value, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
