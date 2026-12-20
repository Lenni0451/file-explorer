package net.lenni0451.fileexplorer.ui.connections

import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import net.lenni0451.fileexplorer.network.FoundServer
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.FtpSecurity
import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.core.model.SmbDialect
import net.lenni0451.fileexplorer.core.ui.components.SettingsRadioItem
import net.lenni0451.fileexplorer.core.ui.components.SettingsSwitchItem
import net.lenni0451.fileexplorer.ui.archive.PasswordField
import net.lenni0451.fileexplorer.vfs.VfsException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionEditScreen(onDone: () -> Unit, viewModel: ConnectionEditViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(viewModel) { viewModel.saved.collect { onDone() } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (state.isNew) R.string.connection_new else R.string.connection_edit)) },
                navigationIcon = {
                    IconButton(onClick = onDone) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (!state.isNew) {
                        IconButton(onClick = { confirmDelete = true }) {
                            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_delete))
                        }
                    }
                    TextButton(onClick = viewModel::save, enabled = state.canSave) { Text(stringResource(R.string.action_save)) }
                },
            )
        },
    ) { padding ->
        if (!state.loaded) return@Scaffold
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
        ) {
            ConnectionForm(state, viewModel)
        }
    }

    state.trustPrompt?.let { prompt ->
        TrustDialog(
            host = state.form.host,
            prompt = prompt,
            onTrust = { viewModel.trust(prompt.fingerprint) },
            onDismiss = viewModel::dismissTrust,
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.connection_delete_title, state.form.displayName)) },
            text = { Text(stringResource(R.string.connection_delete_text)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.delete() }) { Text(stringResource(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun ConnectionForm(state: ConnectionEditState, viewModel: ConnectionEditViewModel) {
    val form = state.form
    val edit = viewModel::edit
    val fieldModifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    var advanced by rememberSaveable { mutableStateOf(false) }

    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(16.dp)) {
        RemoteProtocol.entries.forEachIndexed { i, protocol ->
            SegmentedButton(
                selected = form.protocol == protocol,
                onClick = { edit { it.copy(protocol = protocol) } },
                shape = SegmentedButtonDefaults.itemShape(i, RemoteProtocol.entries.size),
            ) { Text(stringResource(protocol.label)) }
        }
    }

    val find = rememberLocalNetworkAccess<Unit> { viewModel.findServers() }
    TextField(form.host, { v -> edit { it.copy(host = v) } }, R.string.connection_host, fieldModifier,
        supporting = stringResource(if (form.protocol == RemoteProtocol.WEBDAV) R.string.connection_host_hint_webdav else R.string.connection_host_hint),
        keyboardType = KeyboardType.Uri,
        trailing = {
            IconButton(onClick = { find(Unit) }) {
                Icon(Icons.Outlined.TravelExplore, contentDescription = stringResource(R.string.connection_find_servers))
            }
        })
    val found by viewModel.found.collectAsStateWithLifecycle()
    found?.let { FoundServersSheet(it, usualPort = form.copy(port = 0).effectivePort, onPick = viewModel::pickServer, onRetry = { find(Unit) }, onDismiss = viewModel::closeFinder) }
    TextField(
        if (form.port == 0) "" else form.port.toString(),
        { v -> edit { it.copy(port = v.filter(Char::isDigit).take(5).toIntOrNull() ?: 0) } },
        R.string.connection_port, fieldModifier,
        placeholder = stringResource(R.string.connection_port_default, form.defaultPort),
        keyboardType = KeyboardType.Number,
    )
    if (form.protocol == RemoteProtocol.FTP) {
        SettingsRadioItem(
            title = stringResource(R.string.connection_ftp_security),
            options = listOf(
                FtpSecurity.NONE to stringResource(R.string.connection_ftp_none),
                FtpSecurity.EXPLICIT to stringResource(R.string.connection_ftp_explicit),
                FtpSecurity.IMPLICIT to stringResource(R.string.connection_ftp_implicit),
            ),
            selected = form.ftpSecurity,
            onSelect = { v -> edit { it.copy(ftpSecurity = v) } },
            dismissLabel = stringResource(R.string.action_cancel),
        )
    }

    if (form.protocol == RemoteProtocol.WEBDAV) {
        SettingsSwitchItem(
            title = stringResource(R.string.connection_webdav_https),
            summary = stringResource(R.string.connection_webdav_https_summary),
            checked = form.webdavHttps,
            onCheckedChange = { v -> edit { it.copy(webdavHttps = v) } },
        )
    }

    if (form.protocol != RemoteProtocol.SFTP) {
        SettingsSwitchItem(
            title = stringResource(if (form.protocol == RemoteProtocol.SMB) R.string.connection_anonymous_smb else R.string.connection_anonymous_ftp),
            checked = form.anonymous,
            onCheckedChange = { v -> edit { it.copy(anonymous = v) } },
        )
    }
    if (!form.anonymous || form.protocol == RemoteProtocol.SFTP) {
        TextField(form.username, { v -> edit { it.copy(username = v) } }, R.string.connection_username, fieldModifier)
        PasswordField(
            value = form.password,
            onValueChange = { v -> edit { it.copy(password = v) } },
            onDone = {},
            label = stringResource(if (form.protocol == RemoteProtocol.SFTP && form.privateKey.isNotBlank()) R.string.connection_password_optional else R.string.connection_password),
            imeAction = ImeAction.Next,
            modifier = fieldModifier,
        )
    }
    if (form.protocol == RemoteProtocol.SFTP) PrivateKeySection(form, state.keyError, viewModel, fieldModifier)

    TextField(form.path, { v -> edit { it.copy(path = v) } }, R.string.connection_path, fieldModifier,
        supporting = stringResource(
            when (form.protocol) {
                RemoteProtocol.SMB -> R.string.connection_path_hint_smb
                RemoteProtocol.WEBDAV -> R.string.connection_path_hint_webdav
                else -> R.string.connection_path_hint
            },
        ))
    TextField(form.label, { v -> edit { it.copy(label = v) } }, R.string.connection_label, fieldModifier,
        supporting = stringResource(R.string.connection_label_hint))

    TestRow(state.test, onTest = viewModel::test, enabled = state.canSave)

    HorizontalDivider(Modifier.padding(top = 8.dp))
    ListItem(
        headlineContent = { Text(stringResource(R.string.connection_advanced)) },
        trailingContent = { Icon(if (advanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { advanced = !advanced },
    )
    AnimatedVisibility(advanced) {
        Column {
            when (form.protocol) {
                RemoteProtocol.SMB -> {
                    TextField(form.domain, { v -> edit { it.copy(domain = v) } }, R.string.connection_domain, fieldModifier,
                        supporting = stringResource(R.string.connection_domain_hint))
                    SettingsRadioItem(
                        title = stringResource(R.string.connection_smb_version),
                        options = listOf(
                            SmbDialect.AUTO to stringResource(R.string.connection_smb_auto),
                            SmbDialect.SMB2 to stringResource(R.string.connection_smb_2),
                            SmbDialect.SMB3 to stringResource(R.string.connection_smb_3),
                        ),
                        selected = form.smbDialect,
                        onSelect = { v -> edit { it.copy(smbDialect = v) } },
                        dismissLabel = stringResource(R.string.action_cancel),
                    )
                }
                RemoteProtocol.FTP -> {
                    SettingsSwitchItem(
                        title = stringResource(R.string.connection_ftp_passive),
                        summary = stringResource(R.string.connection_ftp_passive_summary),
                        checked = form.ftpPassive,
                        onCheckedChange = { v -> edit { it.copy(ftpPassive = v) } },
                    )
                    TextField(form.ftpEncoding, { v -> edit { it.copy(ftpEncoding = v) } }, R.string.connection_ftp_encoding, fieldModifier,
                        placeholder = "UTF-8", supporting = stringResource(R.string.connection_ftp_encoding_hint))
                }
                RemoteProtocol.SFTP, RemoteProtocol.WEBDAV -> Unit
            }
            if (form.trustedFingerprint.isNotEmpty()) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.connection_trusted)) },
                    supportingContent = { Text(form.trustedFingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) },
                    trailingContent = {
                        TextButton(onClick = { edit { it.copy(trustedFingerprint = "") } }) { Text(stringResource(R.string.connection_trusted_forget)) }
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}

@Composable
private fun PrivateKeySection(form: RemoteConnection, keyError: Boolean, viewModel: ConnectionEditViewModel, modifier: Modifier) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::importKey) }
    val hasKey = form.privateKey.isNotBlank()
    ListItem(
        leadingContent = { Icon(Icons.Outlined.Key, contentDescription = null) },
        headlineContent = { Text(stringResource(R.string.connection_private_key)) },
        supportingContent = {
            Text(
                when {
                    keyError -> stringResource(R.string.connection_key_invalid)
                    hasKey -> stringResource(R.string.connection_key_loaded)
                    else -> stringResource(R.string.connection_key_none)
                },
                color = if (keyError) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        },
        trailingContent = {
            if (hasKey) {
                TextButton(onClick = { viewModel.edit { it.copy(privateKey = "", keyPassphrase = "") } }) { Text(stringResource(R.string.connection_key_remove)) }
            } else {
                TextButton(onClick = { picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.connection_key_import)) }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
    if (hasKey) {
        PasswordField(
            value = form.keyPassphrase,
            onValueChange = { v -> viewModel.edit { it.copy(keyPassphrase = v) } },
            onDone = {},
            label = stringResource(R.string.connection_key_passphrase),
            imeAction = ImeAction.Next,
            modifier = modifier,
        )
    }
}

@Composable
private fun TestRow(test: TestState, onTest: () -> Unit, enabled: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = onTest, enabled = enabled && test != TestState.Running) { Text(stringResource(R.string.connection_test)) }
        Spacer(Modifier.width(16.dp))
        when (test) {
            TestState.Idle -> Unit
            TestState.Running -> {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.connection_testing), style = MaterialTheme.typography.bodyMedium)
            }
            TestState.Success -> {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.connection_test_ok), style = MaterialTheme.typography.bodyMedium)
            }
            is TestState.Failed -> {
                Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(8.dp))
                Text(remoteErrorText(test.error), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun TrustDialog(host: String, prompt: VfsException.Untrusted, onTrust: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.connection_trust_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(if (prompt.changed) R.string.connection_trust_changed else R.string.connection_trust_new, host),
                    color = if (prompt.changed) MaterialTheme.colorScheme.error else Color.Unspecified,
                )
                SelectionContainer {
                    Text(prompt.fingerprint, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onTrust) { Text(stringResource(R.string.connection_trust_accept)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Human readable reason for a failed remote operation. */
@Composable
fun remoteErrorText(error: VfsException): String = when (error) {
    is VfsException.AuthFailed -> if (error.detail.isBlank()) stringResource(R.string.error_remote_auth_credentials)
    else stringResource(R.string.error_remote_auth, error.detail)
    is VfsException.ConnectionLost -> stringResource(R.string.error_remote_connection_lost)
    is VfsException.Unreachable -> stringResource(R.string.error_remote_unreachable, error.message.orEmpty())
    is VfsException.Untrusted -> stringResource(R.string.error_remote_untrusted)
    is VfsException.NotFound -> stringResource(R.string.error_not_found)
    is VfsException.AccessDenied -> stringResource(R.string.error_access_denied)
    is VfsException.Unsupported -> error.message.orEmpty()
    else -> error.message.orEmpty()
}

val RemoteProtocol.label: Int
    get() = when (this) {
        RemoteProtocol.SMB -> R.string.connection_protocol_smb
        RemoteProtocol.FTP -> R.string.connection_protocol_ftp
        RemoteProtocol.SFTP -> R.string.connection_protocol_sftp
        RemoteProtocol.WEBDAV -> R.string.connection_protocol_webdav
    }

@Composable
private fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: Int,
    modifier: Modifier,
    supporting: String? = null,
    placeholder: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(stringResource(label)) },
        trailingIcon = trailing,
        supportingText = supporting?.let { { Text(it) } },
        placeholder = placeholder?.let { { Text(it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Next, autoCorrectEnabled = false),
        modifier = modifier,
    )
}

/** SMB servers in the local network, filling in while the search runs; one tap takes it into the form. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FoundServersSheet(found: FoundServers, usualPort: Int, onPick: (FoundServer) -> Unit, onRetry: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.connection_found_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (!found.searching) TextButton(onClick = onRetry) { Text(stringResource(R.string.connection_found_again)) }
            }
            if (found.searching) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp))
            } else {
                Spacer(Modifier.height(8.dp))
            }
            if (found.servers.isEmpty() && !found.searching) {
                Text(
                    stringResource(R.string.connection_found_none),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            }
            found.servers.forEach { server ->
                // Only a port that differs from the protocol's usual one is worth showing.
                val address = if (server.port == usualPort) server.address else "${server.address}:${server.port}"
                ListItem(
                    headlineContent = { Text(server.name ?: address) },
                    supportingContent = server.name?.let { { Text(address) } },
                    leadingContent = { Icon(Icons.Outlined.Dns, contentDescription = null) },
                    modifier = Modifier.clickable { onPick(server) },
                )
            }
        }
    }
}
