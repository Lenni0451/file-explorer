package net.lenni0451.fileexplorer.ui.archive

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.vfs.VfsPath
import javax.inject.Inject

@HiltViewModel
class ArchivePasswordViewModel @Inject constructor(val passwords: ArchivePasswords) : ViewModel()

/** Shows the password dialog whenever something asked [ArchivePasswords] for one. */
@Composable
fun ArchivePasswordHost(viewModel: ArchivePasswordViewModel = hiltViewModel()) {
    val request by viewModel.passwords.request.collectAsStateWithLifecycle()
    val current = request ?: return
    PasswordDialog(
        archiveName = current.archive.name,
        wrong = current.wrong,
        onConfirm = viewModel.passwords::submit,
        onDismiss = viewModel.passwords::dismiss,
    )
}

@Composable
private fun PasswordDialog(archiveName: String, wrong: Boolean, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var password by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_password_title)) },
        text = {
            Column {
                Text(archiveName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 12.dp))
                PasswordField(
                    value = password,
                    onValueChange = { password = it },
                    isError = wrong,
                    supportingText = if (wrong) stringResource(R.string.archive_password_wrong) else null,
                    onDone = { if (password.isNotEmpty()) onConfirm(password) },
                    modifier = Modifier.focusRequester(focus),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(password) }, enabled = password.isNotEmpty()) {
                Text(stringResource(R.string.archive_unlock))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    supportingText: String? = null,
    label: String = stringResource(R.string.archive_password),
    imeAction: ImeAction = ImeAction.Done,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        supportingText = supportingText?.let { { Text(it) } },
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        trailingIcon = {
            IconButton(onClick = { visible = !visible }) {
                Icon(
                    if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                    contentDescription = stringResource(if (visible) R.string.archive_password_hide else R.string.archive_password_show),
                )
            }
        },
        modifier = modifier.fillMaxWidth(),
    )
}

/** Where to extract: into a new folder named after the archive (default) or straight into [destination]. */
@Composable
fun ExtractDialog(folderName: String, destination: String, onConfirm: (intoFolder: Boolean) -> Unit, onDismiss: () -> Unit) {
    var intoFolder by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_extract_title)) },
        text = {
            Column(Modifier.selectableGroup()) {
                Text(
                    stringResource(R.string.archive_extract_destination, destination),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                RadioRow(stringResource(R.string.archive_extract_into_folder, folderName), intoFolder) { intoFolder = true }
                RadioRow(stringResource(R.string.archive_extract_here), !intoFolder) { intoFolder = false }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(intoFolder) }) { Text(stringResource(R.string.action_extract)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(start = 12.dp))
    }
}

/** Name of the new zip (".zip" is added if missing) and an optional password. */
@Composable
fun CompressDialog(
    defaultName: String,
    settings: OperationSettings,
    onConfirm: (name: String, password: String?, format: CompressFormat, level: CompressLevel) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(TextFieldValue(defaultName, TextRange(0, defaultName.length))) }
    var format by rememberSaveable { mutableStateOf(settings.compressFormat) }
    var level by rememberSaveable { mutableStateOf(settings.compressLevel) }
    var encrypt by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val hasExtension = name.text.trim().endsWith(format.extension, ignoreCase = true)
    val fileName = name.text.trim().let { if (hasExtension) it else it + format.extension }
    val encrypted = encrypt && format.supportsPassword
    val valid = name.text.isNotBlank() && VfsPath.isValidName(fileName) && (!encrypted || password.isNotEmpty())
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val confirm = { onConfirm(fileName, password.takeIf { encrypted }, format, format.levelFor(level)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_compress_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.browser_name_label)) },
                    suffix = if (hasExtension) null else { { Text(format.extension) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                Spacer(Modifier.height(8.dp))
                ChoiceField(
                    label = stringResource(R.string.archive_compress_format),
                    options = CompressFormat.entries.map { it to compressFormatLabel(it) },
                    selected = format,
                    onSelect = { format = it },
                )
                if (format.levels.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    ChoiceField(
                        label = stringResource(R.string.archive_compress_level),
                        options = format.levels.map { it to compressLevelLabel(it) },
                        selected = format.levelFor(level),
                        onSelect = { level = it },
                    )
                }
                if (format.supportsPassword) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(value = encrypt, role = Role.Checkbox, onValueChange = { encrypt = it })
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = encrypt, onCheckedChange = null)
                        Text(stringResource(R.string.archive_compress_encrypt), modifier = Modifier.padding(start = 12.dp))
                    }
                    if (encrypt) {
                        PasswordField(
                            value = password,
                            onValueChange = { password = it },
                            supportingText = stringResource(R.string.archive_compress_encrypt_hint),
                            onDone = { if (valid) confirm() },
                        )
                    }
                } else {
                    Text(
                        stringResource(R.string.archive_compress_no_password),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = confirm, enabled = valid) {
                Text(stringResource(R.string.action_compress))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun compressFormatLabel(format: CompressFormat): String = when (format) {
    CompressFormat.ZIP -> stringResource(R.string.archive_format_zip)
    CompressFormat.SEVEN_Z -> stringResource(R.string.archive_format_7z)
    CompressFormat.TAR -> stringResource(R.string.archive_format_tar)
    CompressFormat.TAR_GZ -> stringResource(R.string.archive_format_tar_gz)
    CompressFormat.TAR_BZ2 -> stringResource(R.string.archive_format_tar_bz2)
    CompressFormat.TAR_XZ -> stringResource(R.string.archive_format_tar_xz)
}

@Composable
fun compressLevelLabel(level: CompressLevel): String = stringResource(
    when (level) {
        CompressLevel.STORE -> R.string.archive_level_store
        CompressLevel.FASTEST -> R.string.archive_level_fastest
        CompressLevel.FAST -> R.string.archive_level_fast
        CompressLevel.NORMAL -> R.string.archive_level_normal
        CompressLevel.MAXIMUM -> R.string.archive_level_maximum
    },
)

/** A read-only field that opens a menu of [options]. */
@Composable
private fun <T> ChoiceField(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedTextField(
            value = options.firstOrNull { it.first == selected }?.second.orEmpty(),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(label) },
            trailingIcon = { Icon(Icons.Outlined.ArrowDropDown, contentDescription = null) },
            modifier = Modifier.fillMaxWidth(),
        )
        // The text field would take the taps for itself; this opens the menu instead.
        Box(
            Modifier
                .matchParentSize()
                .padding(top = 8.dp)
                .clickable(role = Role.DropdownList, onClickLabel = label) { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        onSelect(value)
                        expanded = false
                    },
                )
            }
        }
    }
}
