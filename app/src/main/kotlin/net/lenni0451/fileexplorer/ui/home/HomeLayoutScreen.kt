package net.lenni0451.fileexplorer.ui.home

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.lenni0451.fileexplorer.R

/** Order and visibility of the home screen's sections and entries. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeLayoutScreen(onBack: () -> Unit, viewModel: HomeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val connections by viewModel.connections.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val layout by viewModel.layout.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_home_layout)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = { confirmReset = true }) {
                        Icon(Icons.Outlined.RestartAlt, contentDescription = stringResource(R.string.action_reset))
                    }
                },
            )
        },
    ) { padding ->
        val l = layout ?: return@Scaffold
        val items = homeItems(
            state = state,
            connections = connections,
            bookmarks = bookmarks,
            serverRunning = false,
            opening = null,
            external = null,
            canEditConnections = true,
            hasServer = true,
        )
        val sections = l.orderedSections
        LazyColumn(contentPadding = padding) {
            sections.forEachIndexed { sectionIndex, section ->
                val sectionVisible = l.isVisible(section)
                val entries = l.arrange(section, items[section].orEmpty())
                // Action buttons stay last, so only places can be moved.
                val keys = entries.filterNot { it.action }.map { it.key }
                item(key = "section:" + section.name) {
                    if (sectionIndex > 0) HorizontalDivider(Modifier.padding(top = 8.dp))
                    ListItem(
                        headlineContent = {
                            Text(stringResource(section.label), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                MoveButtons(
                                    canMoveUp = sectionIndex > 0,
                                    canMoveDown = sectionIndex < sections.lastIndex,
                                    onMove = { viewModel.moveSection(section, it) },
                                )
                                Switch(
                                    checked = sectionVisible,
                                    onCheckedChange = { viewModel.setSectionVisible(section, it) },
                                    modifier = Modifier.padding(start = 8.dp),
                                )
                            }
                        },
                    )
                }
                if (entries.isEmpty()) {
                    item(key = "empty:" + section.name) {
                        Text(
                            stringResource(R.string.home_layout_section_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).alpha(if (sectionVisible) 1f else 0.5f),
                        )
                    }
                }
                items(entries, key = { it.key }) { entry ->
                    val index = keys.indexOf(entry.key)
                    ListItem(
                        modifier = Modifier.alpha(if (sectionVisible) 1f else 0.5f),
                        colors = ListItemDefaults.colors(),
                        leadingContent = { Icon(entry.icon, contentDescription = null, tint = entry.tint) },
                        headlineContent = { Text(entry.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = entry.subtitle?.takeIf { entry.wide }?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!entry.action) {
                                    MoveButtons(
                                        canMoveUp = index > 0,
                                        canMoveDown = index < keys.lastIndex,
                                        onMove = { viewModel.moveEntry(section, keys, entry.key, it) },
                                    )
                                }
                                Checkbox(
                                    checked = l.isVisible(entry.key),
                                    onCheckedChange = { viewModel.setEntryVisible(entry.key, it) },
                                )
                            }
                        },
                    )
                }
            }
        }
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
}

@Composable
private fun MoveButtons(canMoveUp: Boolean, canMoveDown: Boolean, onMove: (Int) -> Unit) {
    IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
        Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.action_move_up))
    }
    IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.action_move_down))
    }
}
