package net.lenni0451.fileexplorer.ui.server

import android.Manifest
import android.content.ClipData
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material.icons.outlined.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.ServerSettings
import net.lenni0451.fileexplorer.core.ui.components.SettingsClickItem
import net.lenni0451.fileexplorer.core.ui.components.SettingsSectionHeader
import net.lenni0451.fileexplorer.core.ui.components.SettingsSwitchItem
import net.lenni0451.fileexplorer.network.ServerState
import net.lenni0451.fileexplorer.network.serverUrls
import net.lenni0451.fileexplorer.ui.archive.PasswordField
import net.lenni0451.fileexplorer.ui.connections.rememberLocalNetworkAccess
import net.lenni0451.fileexplorer.vfs.local.VolumeInfo

private enum class ServerDialog { FTP_PORT, HTTP_PORT, USERNAME, PASSWORD, ROOT }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerScreen(onBack: () -> Unit, viewModel: ServerViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val addresses by viewModel.addresses.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val rootLabel by viewModel.rootLabel.collectAsStateWithLifecycle()
    val volumes by viewModel.volumes.collectAsStateWithLifecycle()
    var dialog by rememberSaveable { mutableStateOf<ServerDialog?>(null) }
    LifecycleResumeEffect(Unit) {
        viewModel.refreshAddresses()
        onPauseOrDispose {}
    }

    // Starting asks for notifications (the Stop button lives there) and, on Android 17, local network access.
    val startWithNetwork = rememberLocalNetworkAccess<Unit> { viewModel.start() }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { startWithNetwork(Unit) }
    val context = LocalContext.current
    val start = {
        val ask = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (ask) notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else startWithNetwork(Unit)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.server_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        val settings = config ?: return@Scaffold
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            StatusCard(
                state = state,
                settings = settings,
                rootLabel = rootLabel,
                addresses = addresses,
                onStart = start,
                onStop = viewModel::stop,
                onDismissFailure = viewModel::dismissFailure,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            SettingsSectionHeader(stringResource(R.string.server_section_servers))
            SettingsSwitchItem(
                title = stringResource(R.string.server_ftp),
                summary = stringResource(R.string.server_ftp_summary),
                checked = settings.ftpEnabled,
                onCheckedChange = viewModel::setFtp,
            )
            SettingsClickItem(
                title = stringResource(R.string.server_ftp_port),
                summary = settings.ftpPort.toString(),
                onClick = { dialog = ServerDialog.FTP_PORT },
            )
            SettingsSwitchItem(
                title = stringResource(R.string.server_http),
                summary = stringResource(R.string.server_http_summary),
                checked = settings.httpEnabled,
                onCheckedChange = viewModel::setHttp,
            )
            SettingsClickItem(
                title = stringResource(R.string.server_http_port),
                summary = settings.httpPort.toString(),
                onClick = { dialog = ServerDialog.HTTP_PORT },
            )

            SettingsSectionHeader(stringResource(R.string.server_section_access))
            SettingsClickItem(
                title = stringResource(R.string.server_root),
                summary = rootLabel,
                onClick = { dialog = ServerDialog.ROOT },
            )
            SettingsSwitchItem(
                title = stringResource(R.string.server_read_only),
                summary = stringResource(R.string.server_read_only_summary),
                checked = settings.readOnly,
                onCheckedChange = viewModel::setReadOnly,
            )
            SettingsSwitchItem(
                title = stringResource(R.string.server_show_hidden),
                checked = settings.showHidden,
                onCheckedChange = viewModel::setShowHidden,
            )
            SettingsSwitchItem(
                title = stringResource(R.string.server_follow_links),
                summary = stringResource(R.string.server_follow_links_summary),
                checked = settings.followLinks,
                onCheckedChange = viewModel::setFollowLinks,
            )
            SettingsSwitchItem(
                title = stringResource(R.string.server_anonymous),
                summary = stringResource(R.string.server_anonymous_summary),
                checked = settings.anonymous,
                onCheckedChange = viewModel::setAnonymous,
            )
            if (!settings.anonymous) {
                SettingsClickItem(
                    title = stringResource(R.string.server_username),
                    summary = settings.username,
                    onClick = { dialog = ServerDialog.USERNAME },
                )
                SettingsClickItem(
                    title = stringResource(R.string.server_password),
                    summary = settings.password,
                    onClick = { dialog = ServerDialog.PASSWORD },
                )
            }

            SettingsSectionHeader(stringResource(R.string.server_section_behavior))
            SettingsSwitchItem(
                title = stringResource(R.string.server_recycle_bin),
                summary = stringResource(R.string.server_recycle_bin_summary),
                checked = settings.recycleBin,
                onCheckedChange = viewModel::setRecycleBin,
                enabled = !settings.readOnly,
            )
            SettingsSwitchItem(
                title = stringResource(R.string.server_view_in_browser),
                summary = stringResource(R.string.server_view_in_browser_summary),
                checked = settings.viewInBrowser,
                onCheckedChange = viewModel::setViewInBrowser,
                enabled = settings.httpEnabled,
            )
            SettingsSwitchItem(
                title = stringResource(R.string.server_stay_awake),
                summary = stringResource(R.string.server_stay_awake_summary),
                checked = settings.stayAwake,
                onCheckedChange = viewModel::setStayAwake,
            )
        }

        when (dialog) {
            ServerDialog.FTP_PORT -> PortDialog(
                title = stringResource(R.string.server_ftp_port),
                current = settings.ftpPort,
                taken = settings.httpPort.takeIf { settings.httpEnabled },
                onDismiss = { dialog = null },
                onSave = { viewModel.setFtpPort(it); dialog = null },
            )
            ServerDialog.HTTP_PORT -> PortDialog(
                title = stringResource(R.string.server_http_port),
                current = settings.httpPort,
                taken = settings.ftpPort.takeIf { settings.ftpEnabled },
                onDismiss = { dialog = null },
                onSave = { viewModel.setHttpPort(it); dialog = null },
            )
            ServerDialog.USERNAME -> TextDialog(
                title = stringResource(R.string.server_username),
                current = settings.username,
                onDismiss = { dialog = null },
                onSave = { viewModel.setUsername(it); dialog = null },
            )
            ServerDialog.PASSWORD -> TextDialog(
                title = stringResource(R.string.server_password),
                current = settings.password,
                password = true,
                generate = viewModel::newPassword,
                onDismiss = { dialog = null },
                onSave = { viewModel.setPassword(it); dialog = null },
            )
            ServerDialog.ROOT -> RootDialog(
                current = rootLabel,
                volumes = volumes,
                onDismiss = { dialog = null },
                onSelect = { viewModel.setRoot(it.root); dialog = null },
            )
            null -> Unit
        }
    }
}

@Composable
private fun StatusCard(
    state: ServerState,
    settings: ServerSettings,
    rootLabel: String,
    addresses: List<String>,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onDismissFailure: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val running = state as? ServerState.Running
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.WifiTethering,
                    contentDescription = null,
                    tint = if (running != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(32.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(if (running != null) R.string.server_status_running else R.string.server_status_stopped),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        stringResource(R.string.server_status_folder, rootLabel),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            when (state) {
                is ServerState.Running -> RunningDetails(state, addresses)
                ServerState.Starting -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                is ServerState.Failure -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when (state) {
                            is ServerState.PortInUse -> stringResource(R.string.server_error_port, state.port)
                            is ServerState.Failed -> stringResource(R.string.server_error, state.message)
                        },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismissFailure) {
                        Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.action_retry))
                    }
                }
                ServerState.Stopped -> Text(
                    stringResource(R.string.server_explanation),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            if (state is ServerState.Running || state == ServerState.Starting) {
                FilledTonalButton(onClick = onStop, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.server_stop)) }
            } else {
                Button(onClick = onStart, enabled = settings.anyEnabled, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.server_start))
                }
                if (!settings.anyEnabled) {
                    Text(stringResource(R.string.server_none_enabled), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.RunningDetails(state: ServerState.Running, addresses: List<String>) {
    val urls = serverUrls(state, addresses)
    if (urls.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.WifiOff, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.server_no_network), style = MaterialTheme.typography.bodyMedium)
        }
        return
    }
    var shown by rememberSaveable(urls) { mutableStateOf(urls.first()) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Column(Modifier.selectableGroup()) {
        for (url in urls) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = url == shown,
                    onClick = { shown = url },
                    label = { Text(url, fontFamily = FontFamily.Monospace) },
                    modifier = Modifier.weight(1f, fill = false),
                )
                IconButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(url, url))) } }) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.server_copy_address))
                }
            }
        }
    }
    QrCode(shown, Modifier.align(Alignment.CenterHorizontally))
    Text(
        if (state.settings.anonymous) stringResource(R.string.server_login_none)
        else stringResource(R.string.server_login, state.settings.username, state.settings.password),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (state.settings.readOnly) Text(stringResource(R.string.server_read_only_active), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix: BitMatrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0))
    }
    // Always dark on white: scanners need the contrast, also in dark mode.
    Canvas(
        modifier
            .size(184.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .padding(12.dp),
    ) {
        val cell = size.width / matrix.width
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
}

@Composable
private fun PortDialog(title: String, current: Int, taken: Int?, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(current.toString()) }
    val port = text.toIntOrNull()
    val error = when {
        port == null || port !in MIN_PORT..MAX_PORT -> stringResource(R.string.server_port_range, MIN_PORT, MAX_PORT)
        port == taken -> stringResource(R.string.server_port_taken)
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { value -> text = value.filter(Char::isDigit).take(5) },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = { TextButton(onClick = { port?.let(onSave) }, enabled = error == null) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun TextDialog(
    title: String,
    current: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    password: Boolean = false,
    generate: (() -> String)? = null,
) {
    var text by rememberSaveable { mutableStateOf(current) }
    // A colon would break the web browser login (user:password).
    val valid = text.isNotBlank() && (password || ':' !in text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                if (password) {
                    PasswordField(value = text, onValueChange = { text = it }, onDone = { if (valid) onSave(text) }, label = title)
                } else {
                    OutlinedTextField(value = text, onValueChange = { text = it.trim() }, singleLine = true, isError = !valid)
                }
                if (generate != null) {
                    TextButton(onClick = { text = generate() }) { Text(stringResource(R.string.server_password_generate)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, enabled = valid) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun RootDialog(current: String, volumes: List<VolumeInfo>, onDismiss: () -> Unit, onSelect: (VolumeInfo) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.server_root)) },
        text = {
            Column {
                Column(Modifier.selectableGroup()) {
                    for (volume in volumes) {
                        val selected = current == volume.label
                        ListItem(
                            headlineContent = { Text(volume.label) },
                            leadingContent = { RadioButton(selected = selected, onClick = null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.selectable(selected = selected, role = Role.RadioButton) { onSelect(volume) },
                        )
                    }
                }
                HorizontalDivider()
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.server_root_hint), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

private const val MIN_PORT = 1024
private const val MAX_PORT = 65535
