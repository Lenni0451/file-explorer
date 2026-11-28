package net.lenni0451.fileexplorer.ui.storage

import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.StorageScans
import net.lenni0451.fileexplorer.navigation.StorageToolsRoute
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.StorageVolumes
import net.lenni0451.fileexplorer.vfs.local.VolumeInfo
import javax.inject.Inject

/**
 * The storage tools. All of them work on the same scan of a location ([net.lenni0451.fileexplorer.data.StorageScans]),
 * so a new tool (e.g. duplicate files) only needs an entry here and its content in [StorageToolScreen].
 */
enum class StorageTool(@StringRes val title: Int, @StringRes val description: Int, val icon: ImageVector) {
    ANALYSIS(R.string.storage_analysis, R.string.storage_analysis_desc, Icons.Outlined.DonutLarge),
    LARGE_FILES(R.string.storage_large_files, R.string.storage_large_files_desc, Icons.AutoMirrored.Outlined.Sort),
    DUPLICATES(R.string.storage_duplicates, R.string.storage_duplicates_desc, Icons.Outlined.FileCopy),
}

/** A place the tools can look at: a storage volume, or the folder the tools were opened for. */
data class ToolLocation(val path: VfsPath, val label: String, val volume: VolumeInfo?)

@HiltViewModel
class StorageToolsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    volumes: StorageVolumes,
    scans: StorageScans,
) : ViewModel() {
    /** Locations with a kept scan: the tools will show its results instead of scanning again. */
    val scannedAt: StateFlow<Map<VfsPath, Long>> = scans.scannedAt

    private val folder: VfsPath? = savedStateHandle.toRoute<StorageToolsRoute>().root?.let(VfsPath::parse)
    private val selected = savedStateHandle.getStateFlow<String?>(KEY_SELECTED, folder?.toString())
    private val handle = savedStateHandle

    val locations: StateFlow<List<ToolLocation>> = volumes.observe().combine(selected) { mounted, _ ->
        val list = mounted.map { ToolLocation(it.root, it.label, it) }
        if (folder == null || list.any { it.path == folder }) list else list + ToolLocation(folder, folder.name.ifEmpty { folder.path }, null)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialLocations(volumes))

    val selection: StateFlow<String?> = selected

    private fun initialLocations(volumes: StorageVolumes): List<ToolLocation> {
        val list = volumes.lastKnown.map { ToolLocation(it.root, it.label, it) }
        return if (folder == null || list.any { it.path == folder }) list else list + ToolLocation(folder, folder.name.ifEmpty { folder.path }, null)
    }

    fun select(path: VfsPath) {
        handle[KEY_SELECTED] = path.toString()
    }

    private companion object {
        const val KEY_SELECTED = "selected"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageToolsScreen(
    onBack: () -> Unit,
    onOpenTool: (StorageTool, VfsPath) -> Unit,
    viewModel: StorageToolsViewModel = hiltViewModel(),
) {
    val locations by viewModel.locations.collectAsStateWithLifecycle()
    val selection by viewModel.selection.collectAsStateWithLifecycle()
    val scannedAt by viewModel.scannedAt.collectAsStateWithLifecycle()
    // Without a choice yet: the folder the tools were opened for, else the internal storage.
    val chosen = locations.firstOrNull { it.path.toString() == selection } ?: locations.firstOrNull()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.storage_tools)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { SectionTitle(stringResource(R.string.storage_tools_location)) }
            items(locations, key = { "loc:" + it.path }) { location ->
                LocationRow(location, scannedAt[location.path], selected = location == chosen) { viewModel.select(location.path) }
            }
            item { SectionTitle(stringResource(R.string.storage_tools_tools)) }
            items(StorageTool.entries, key = { "tool:" + it.name }) { tool ->
                ToolCard(tool, enabled = chosen != null) { chosen?.let { onOpenTool(tool, it.path) } }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun LocationRow(location: ToolLocation, scannedAt: Long?, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        val volume = location.volume
        Icon(
            when {
                volume == null -> Icons.Filled.Folder
                volume.isPrimary -> Icons.Outlined.PhoneAndroid
                else -> Icons.Outlined.SdCard
            },
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(location.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (volume != null) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = { volume.usedFraction }, modifier = Modifier.fillMaxWidth(), drawStopIndicator = {})
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.home_storage_free, formatSize(volume.freeBytes), formatSize(volume.totalBytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    location.path.path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
            if (scannedAt != null) {
                Text(
                    stringResource(R.string.storage_scan_kept, scanAge(scannedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                )
            }
        }
    }
}

@Composable
private fun ToolCard(tool: StorageTool, enabled: Boolean, onClick: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, onClick = onClick)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(tool.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(16.dp))
            Column {
                Text(stringResource(tool.title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(tool.description), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
