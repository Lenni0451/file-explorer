package net.lenni0451.fileexplorer.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.lenni0451.fileexplorer.R

/** File types that open with a remembered app, each resettable. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DefaultAppsScreen(onBack: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val defaults by viewModel.defaultApps.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_default_apps)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        if (defaults.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.default_apps_empty), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(contentPadding = padding) {
                items(defaults, key = { it.key }) { default ->
                    ListItem(
                        headlineContent = { Text(if ('/' in default.key) default.key else ".${default.key}") },
                        supportingContent = { Text(default.label) },
                        trailingContent = {
                            IconButton(onClick = { viewModel.clearDefaultApp(default.key) }) {
                                Icon(Icons.Outlined.RestartAlt, contentDescription = stringResource(R.string.action_reset))
                            }
                        },
                    )
                }
            }
        }
    }
}
