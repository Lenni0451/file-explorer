package net.lenni0451.fileexplorer.ui.settings

import net.lenni0451.fileexplorer.core.ui.components.SettingsSwitchItem
import net.lenni0451.fileexplorer.core.model.ApkInstallOptions
import android.os.Build
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.ElevatedMode
import net.lenni0451.fileexplorer.core.ui.components.SettingsSectionHeader
import net.lenni0451.fileexplorer.elevated.ElevatedAccessManager
import net.lenni0451.fileexplorer.elevated.ElevatedState
import javax.inject.Inject

@HiltViewModel
class ElevatedAccessViewModel @Inject constructor(
    private val settings: SettingsRepository,
    val manager: ElevatedAccessManager,
) : ViewModel() {
    val mode: StateFlow<ElevatedMode?> = settings.elevatedMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val state: StateFlow<ElevatedState> = manager.state
    val install: StateFlow<ApkInstallOptions> = settings.apkInstall.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ApkInstallOptions())

    fun setInstall(options: ApkInstallOptions) {
        viewModelScope.launch { settings.setApkInstall(options) }
    }

    fun setMode(mode: ElevatedMode) {
        viewModelScope.launch { settings.setElevatedMode(mode) }
    }
}

/** "Extended access": Shizuku or root for other apps' Android/data and Android/obb. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ElevatedAccessScreen(onBack: () -> Unit, viewModel: ElevatedAccessViewModel = hiltViewModel()) {
    val mode by viewModel.mode.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val install by viewModel.install.collectAsStateWithLifecycle()
    // Coming back from the Shizuku app or the root manager: things may have changed.
    LifecycleResumeEffect(Unit) {
        if (viewModel.state.value != ElevatedState.Connected) viewModel.manager.retry()
        onPauseOrDispose {}
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.elevated_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        val current = mode ?: return@Scaffold
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                stringResource(R.string.elevated_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            SettingsSectionHeader(stringResource(R.string.elevated_mode))
            Column(Modifier.selectableGroup()) {
                ModeOption(ElevatedMode.OFF, current, R.string.elevated_mode_off, R.string.elevated_mode_off_summary, viewModel::setMode)
                ModeOption(ElevatedMode.SHIZUKU, current, R.string.elevated_mode_shizuku, R.string.elevated_mode_shizuku_summary, viewModel::setMode)
                ModeOption(ElevatedMode.ROOT, current, R.string.elevated_mode_root, R.string.elevated_mode_root_summary, viewModel::setMode)
            }
            if (current != ElevatedMode.OFF) {
                StatusCard(state, viewModel.manager, Modifier.padding(16.dp))
                SettingsSectionHeader(stringResource(R.string.elevated_install))
                SettingsSwitchItem(
                    title = stringResource(R.string.elevated_install_silent),
                    summary = stringResource(R.string.elevated_install_silent_summary),
                    checked = install.withoutAsking,
                    onCheckedChange = { viewModel.setInstall(install.copy(withoutAsking = it)) },
                )
                // The rest only exists for installs that don't go through Android's installer.
                if (install.withoutAsking) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.elevated_install_downgrade),
                        summary = stringResource(R.string.elevated_install_downgrade_summary),
                        checked = install.allowDowngrade,
                        onCheckedChange = { viewModel.setInstall(install.copy(allowDowngrade = it)) },
                    )
                    SettingsSwitchItem(
                        title = stringResource(R.string.elevated_install_test),
                        summary = stringResource(R.string.elevated_install_test_summary),
                        checked = install.allowTestOnly,
                        onCheckedChange = { viewModel.setInstall(install.copy(allowTestOnly = it)) },
                    )
                    SettingsSwitchItem(
                        title = stringResource(R.string.elevated_install_permissions),
                        summary = stringResource(R.string.elevated_install_permissions_summary),
                        checked = install.grantPermissions,
                        onCheckedChange = { viewModel.setInstall(install.copy(grantPermissions = it)) },
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        SettingsSwitchItem(
                            title = stringResource(R.string.elevated_install_old),
                            summary = stringResource(R.string.elevated_install_old_summary),
                            checked = install.allowOldTarget,
                            onCheckedChange = { viewModel.setInstall(install.copy(allowOldTarget = it)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeOption(mode: ElevatedMode, selected: ElevatedMode, title: Int, summary: Int, onSelect: (ElevatedMode) -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(summary)) },
        leadingContent = { RadioButton(selected = mode == selected, onClick = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.selectable(selected = mode == selected, role = Role.RadioButton) { onSelect(mode) },
    )
}

@Composable
private fun StatusCard(state: ElevatedState, manager: ElevatedAccessManager, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val text = when (state) {
        ElevatedState.Off, ElevatedState.Connecting -> stringResource(R.string.elevated_state_connecting)
        ElevatedState.Connected -> stringResource(R.string.elevated_state_connected)
        ElevatedState.ShizukuNotInstalled -> stringResource(R.string.elevated_state_shizuku_missing)
        ElevatedState.ShizukuNotRunning -> stringResource(R.string.elevated_state_shizuku_stopped)
        ElevatedState.ShizukuPermissionNeeded -> stringResource(R.string.elevated_state_shizuku_permission)
        ElevatedState.ShizukuPermissionDenied -> stringResource(R.string.elevated_state_shizuku_denied)
        ElevatedState.NoRoot -> stringResource(R.string.elevated_state_no_root)
        is ElevatedState.Failed -> stringResource(R.string.elevated_state_failed, state.message)
    }
    val good = state == ElevatedState.Connected
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (good) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            val actions: List<Pair<Int, () -> Unit>> = when (state) {
                ElevatedState.ShizukuNotInstalled -> listOf<Pair<Int, () -> Unit>>(R.string.elevated_get_shizuku to {
                    val market = Intent(Intent.ACTION_VIEW, "market://details?id=moe.shizuku.privileged.api".toUri())
                    try {
                        context.startActivity(market)
                    } catch (_: ActivityNotFoundException) {
                        context.startActivity(Intent(Intent.ACTION_VIEW, "https://shizuku.rikka.app/download/".toUri()))
                    }
                })
                ElevatedState.ShizukuNotRunning -> listOfNotNull<Pair<Int, () -> Unit>>(
                    manager.shizukuLaunchIntent()?.let { intent -> R.string.elevated_open_shizuku to { context.startActivity(intent) } },
                    R.string.action_retry to manager::retry,
                )
                ElevatedState.ShizukuPermissionNeeded, ElevatedState.ShizukuPermissionDenied ->
                    listOf<Pair<Int, () -> Unit>>(R.string.elevated_grant to manager::requestShizukuPermission)
                ElevatedState.NoRoot, is ElevatedState.Failed -> listOf<Pair<Int, () -> Unit>>(R.string.action_retry to manager::retry)
                else -> emptyList()
            }
            if (actions.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.forEachIndexed { i, (label, action) ->
                        if (i == 0) FilledTonalButton(onClick = action) { Text(stringResource(label)) }
                        else OutlinedButton(onClick = action) { Text(stringResource(label)) }
                    }
                }
            }
        }
    }
}
