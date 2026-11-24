package net.lenni0451.fileexplorer.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.settings.FolderViewOverride
import net.lenni0451.fileexplorer.core.data.settings.ViewOptionsRepository
import net.lenni0451.fileexplorer.core.model.ViewOptions
import net.lenni0451.fileexplorer.ui.viewoptions.label
import net.lenni0451.fileexplorer.vfs.VfsPath
import javax.inject.Inject

@HiltViewModel
class FolderOverridesViewModel @Inject constructor(
    private val repository: ViewOptionsRepository,
) : ViewModel() {
    val overrides: StateFlow<List<FolderViewOverride>?> = repository.overrides
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun reset(path: String) = viewModelScope.launch { repository.resetFolder(path) }
    fun resetAll() = viewModelScope.launch { repository.resetAllFolders() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderOverridesScreen(
    onBack: () -> Unit,
    onOpenFolder: (String) -> Unit,
    viewModel: FolderOverridesViewModel = hiltViewModel(),
) {
    val overrides by viewModel.overrides.collectAsStateWithLifecycle()
    var confirmResetAll by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.overrides_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (!overrides.isNullOrEmpty()) {
                        TextButton(onClick = { confirmResetAll = true }) { Text(stringResource(R.string.overrides_reset_all)) }
                    }
                },
            )
        },
    ) { padding ->
        val list = overrides
        when {
            list == null -> Unit
            list.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.overrides_empty),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> LazyColumn(contentPadding = padding) {
                items(list, key = { it.path }) { override ->
                    ListItem(
                        headlineContent = {
                            Text(displayPath(override.path), maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                        },
                        supportingContent = { Text(summary(override.options)) },
                        trailingContent = {
                            IconButton(onClick = { viewModel.reset(override.path) }) {
                                Icon(Icons.Outlined.RestartAlt, contentDescription = stringResource(R.string.overrides_reset_one))
                            }
                        },
                        modifier = Modifier.clickable { onOpenFolder(override.path) },
                    )
                }
            }
        }
    }

    if (confirmResetAll) {
        AlertDialog(
            onDismissRequest = { confirmResetAll = false },
            title = { Text(stringResource(R.string.overrides_reset_all_title)) },
            text = { Text(stringResource(R.string.overrides_reset_all_message)) },
            confirmButton = {
                TextButton(onClick = { viewModel.resetAll(); confirmResetAll = false }) {
                    Text(stringResource(R.string.action_reset))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmResetAll = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

private fun displayPath(value: String): String =
    runCatching { VfsPath.parse(value) }.getOrNull()
        ?.let { if (it.scheme == VfsPath.SCHEME_FILE) it.path else it.toString() }
        ?: value

@Composable
private fun summary(o: ViewOptions): String {
    val parts = buildList {
        add(stringResource(o.viewMode.label()))
        add(stringResource(o.sortBy.label()) + if (o.ascending) " ↑" else " ↓")
        if (o.showHidden) add(stringResource(R.string.overrides_summary_hidden))
    }
    return parts.joinToString(stringResource(R.string.overrides_summary_separator))
}
