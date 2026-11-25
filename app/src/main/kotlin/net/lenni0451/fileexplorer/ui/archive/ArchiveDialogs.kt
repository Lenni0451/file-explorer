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
import androidx.compose.material3.AlertDialog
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
fun CompressDialog(defaultName: String, onConfirm: (name: String, password: String?) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(TextFieldValue(defaultName, TextRange(0, defaultName.length))) }
    var encrypt by rememberSaveable { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    val fileName = name.text.trim().let { if (it.endsWith(".zip", ignoreCase = true)) it else "$it.zip" }
    val valid = name.text.isNotBlank() && VfsPath.isValidName(fileName) && (!encrypt || password.isNotEmpty())
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.archive_compress_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.browser_name_label)) },
                    suffix = if (name.text.endsWith(".zip", ignoreCase = true)) null else { { Text(".zip") } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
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
                        onDone = { if (valid) onConfirm(fileName, password) },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(fileName, password.takeIf { encrypt }) }, enabled = valid) {
                Text(stringResource(R.string.action_compress))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
