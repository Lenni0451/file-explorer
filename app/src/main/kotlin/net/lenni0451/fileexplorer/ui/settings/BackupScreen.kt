package net.lenni0451.fileexplorer.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.ui.components.SettingsClickItem
import net.lenni0451.fileexplorer.data.Backup
import net.lenni0451.fileexplorer.data.BackupException
import net.lenni0451.fileexplorer.data.LoadedBackup
import net.lenni0451.fileexplorer.data.WrongBackupPassword
import net.lenni0451.fileexplorer.ui.archive.PasswordField
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import androidx.compose.foundation.lazy.rememberLazyListState
import net.lenni0451.fileexplorer.core.ui.components.SettingsHighlightScroller

sealed interface BackupMessage {
    data object Saved : BackupMessage
    data object Restored : BackupMessage
    data class Failed(val reason: String) : BackupMessage
}

data class BackupUi(
    val busy: Boolean = false,
    /** A backup file that was opened, waiting for "Restore". */
    val pending: LoadedBackup? = null,
    val wrongPassword: Boolean = false,
)

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val backup: Backup,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _ui = MutableStateFlow(BackupUi())
    val ui: StateFlow<BackupUi> = _ui.asStateFlow()

    private val _messages = Channel<BackupMessage>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    /** Set in the save dialog, used once the file to save to was chosen. */
    var exportPassword: String? = null

    fun save(uri: Uri) {
        val password = exportPassword
        exportPassword = null
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val text = backup.create(password)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                        ?: throw BackupException("Could not write the file")
                }
                _messages.send(BackupMessage.Saved)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _messages.send(BackupMessage.Failed(e.message ?: e.javaClass.simpleName))
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun open(uri: Uri) {
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                } ?: throw BackupException("Could not read the file")
                _ui.update { it.copy(pending = backup.load(text), wrongPassword = false) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _messages.send(BackupMessage.Failed(e.message ?: e.javaClass.simpleName))
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun restore(password: String?) {
        val pending = _ui.value.pending ?: return
        _ui.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                backup.restore(pending, password)
                _ui.update { it.copy(pending = null) }
                _messages.send(BackupMessage.Restored)
            } catch (_: WrongBackupPassword) {
                _ui.update { it.copy(wrongPassword = true) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _ui.update { it.copy(pending = null) }
                _messages.send(BackupMessage.Failed(e.message ?: e.javaClass.simpleName))
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    fun cancelRestore() = _ui.update { it.copy(pending = null, wrongPassword = false) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(onBack: () -> Unit, viewModel: BackupViewModel = hiltViewModel()) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var askPassword by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.save(uri) else viewModel.exportPassword = null
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.open(uri)
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbar.showSnackbar(
                when (message) {
                    BackupMessage.Saved -> resources.getString(R.string.backup_saved)
                    BackupMessage.Restored -> resources.getString(R.string.backup_restored)
                    is BackupMessage.Failed -> resources.getString(R.string.backup_failed, message.reason)
                },
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val listState = rememberLazyListState()
        SettingsHighlightScroller(listState) { listState.layoutInfo.viewportSize.height }
        LazyColumn(state = listState, contentPadding = padding) {
            item {
                Text(
                    stringResource(R.string.backup_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            item {
                SettingsClickItem(
                    title = stringResource(R.string.backup_save),
                    summary = stringResource(R.string.backup_save_summary),
                    icon = Icons.Outlined.SaveAlt,
                    onClick = { if (!ui.busy) askPassword = true },
                )
            }
            item {
                SettingsClickItem(
                    title = stringResource(R.string.backup_restore),
                    summary = stringResource(R.string.backup_restore_summary),
                    icon = Icons.Outlined.Restore,
                    onClick = { if (!ui.busy) openLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
                )
            }
        }
    }

    if (askPassword) {
        SaveDialog(
            onDismiss = { askPassword = false },
            onSave = { password ->
                askPassword = false
                viewModel.exportPassword = password
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
                saveLauncher.launch("file-explorer-backup-$date.json")
            },
        )
    }
    ui.pending?.let { pending ->
        RestoreDialog(
            backup = pending,
            wrongPassword = ui.wrongPassword,
            busy = ui.busy,
            onRestore = viewModel::restore,
            onDismiss = viewModel::cancelRestore,
        )
    }
}

/** Asks for a backup password: with one the passwords go into the backup (encrypted), without they stay out. */
@Composable
private fun SaveDialog(onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var password by rememberSaveable { mutableStateOf("") }
    var repeat by rememberSaveable { mutableStateOf("") }
    val mismatch = password.isNotEmpty() && repeat.isNotEmpty() && password != repeat
    val ready = password.isEmpty() || password == repeat
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_save)) },
        text = {
            Column {
                Text(stringResource(R.string.backup_password_explained), style = MaterialTheme.typography.bodyMedium)
                PasswordField(
                    value = password,
                    onValueChange = { password = it },
                    onDone = {},
                    label = stringResource(R.string.backup_password_optional),
                    imeAction = ImeAction.Next,
                    modifier = Modifier.padding(top = 12.dp),
                )
                if (password.isNotEmpty()) {
                    PasswordField(
                        value = repeat,
                        onValueChange = { repeat = it },
                        onDone = { if (ready) onSave(password) },
                        label = stringResource(R.string.backup_password_repeat),
                        isError = mismatch,
                        supportingText = if (mismatch) stringResource(R.string.backup_password_mismatch) else null,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(password.ifEmpty { null }) }, enabled = ready) {
                Text(stringResource(if (password.isEmpty()) R.string.backup_save_without_passwords else R.string.backup_save_action))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** What the backup holds, and its password if it carries passwords (empty: restore without them). */
@Composable
private fun RestoreDialog(backup: LoadedBackup, wrongPassword: Boolean, busy: Boolean, onRestore: (String?) -> Unit, onDismiss: () -> Unit) {
    val s = backup.summary
    var password by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_restore)) },
        text = {
            Column {
                Text(
                    stringResource(
                        R.string.backup_contents,
                        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.created)),
                        pluralStringResource(R.plurals.backup_settings, s.settings, s.settings),
                        pluralStringResource(R.plurals.backup_connections, s.connections, s.connections),
                        pluralStringResource(R.plurals.backup_bookmarks, s.bookmarks, s.bookmarks),
                        pluralStringResource(R.plurals.backup_folder_views, s.folderViews, s.folderViews),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.backup_restore_explained),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                if (!s.hasConnectionIds) {
                    Text(stringResource(R.string.backup_legacy_connections), modifier = Modifier.padding(top = 8.dp))
                }
                if (s.hasPasswords) {
                    PasswordField(
                        value = password,
                        onValueChange = { password = it },
                        onDone = { onRestore(password.ifEmpty { null }) },
                        label = stringResource(R.string.backup_password_restore),
                        isError = wrongPassword,
                        supportingText = stringResource(if (wrongPassword) R.string.archive_password_wrong else R.string.backup_password_restore_hint),
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onRestore(password.ifEmpty { null }) }, enabled = !busy) {
                Text(stringResource(R.string.backup_restore_action))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
