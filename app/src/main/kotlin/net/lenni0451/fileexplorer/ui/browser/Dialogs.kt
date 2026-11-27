package net.lenni0451.fileexplorer.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.vfs.VfsPath

/** Name input for new files/folders and renaming. For renames, the name without extension is preselected. */
@Composable
fun NameDialog(
    title: String,
    confirmLabel: String,
    initialName: String = "",
    selectExtension: Boolean = true,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectionEnd = initialName.lastIndexOf('.').takeIf { !selectExtension && it > 0 } ?: initialName.length
    var value by remember { mutableStateOf(TextFieldValue(initialName, TextRange(0, selectionEnd))) }
    val name = value.text.trim()
    val valid = VfsPath.isValidName(name)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(stringResource(R.string.browser_name_label)) },
                singleLine = true,
                isError = name.isNotEmpty() && !valid,
                supportingText = if (name.isNotEmpty() && !valid) {
                    { Text(stringResource(R.string.browser_name_invalid)) }
                } else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(name) }),
                modifier = Modifier.focusRequester(focus),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = valid) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * Delete confirmation. Where a recycle bin exists, the user can still choose to delete permanently
 * (preselected according to the "Use recycle bin" setting).
 */
@Composable
fun DeleteDialog(
    count: Int,
    canTrash: Boolean,
    trashByDefault: Boolean,
    onConfirm: (permanently: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var permanently by rememberSaveable { mutableStateOf(!canTrash || !trashByDefault) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (permanently) R.string.browser_delete_title else R.string.delete_trash_title)) },
        text = {
            Column {
                Text(
                    if (permanently) pluralStringResource(R.plurals.browser_delete_message, count, count)
                    else pluralStringResource(R.plurals.delete_trash_message, count, count),
                )
                if (canTrash) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .clickable { permanently = !permanently },
                    ) {
                        Checkbox(checked = permanently, onCheckedChange = { permanently = it })
                        Text(stringResource(R.string.delete_permanently))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(permanently) }) { Text(stringResource(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** "Open as": hand the file to apps for a type the user picks. */
@Composable
fun OpenAsDialog(onChoose: (mime: String) -> Unit, onDismiss: () -> Unit) {
    val options = listOf(
        R.string.open_as_text to "text/plain",
        R.string.open_as_image to "image/*",
        R.string.open_as_audio to "audio/*",
        R.string.open_as_video to "video/*",
        R.string.open_as_other to "*/*",
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.action_open_as)) },
        text = {
            Column {
                options.forEach { (label, mime) ->
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onChoose(mime) }
                            .padding(vertical = 14.dp),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Which dialog the browser shows; saveable so it survives rotation. */
sealed interface BrowserDialog {
    data object NewFolder : BrowserDialog
    data object NewFile : BrowserDialog
    data class Rename(val path: String) : BrowserDialog

    /** Renames the whole selection. */
    data object BatchRename : BrowserDialog
    data class Delete(val count: Int, val canTrash: Boolean, val trashByDefault: Boolean) : BrowserDialog
    data class OpenAs(val path: String) : BrowserDialog

    /** [archive] is the VfsPath string of the archive file. */
    data class Extract(val archive: String) : BrowserDialog
    data object Compress : BrowserDialog
}

@Composable
fun rememberDialogState() = rememberSaveable(stateSaver = BrowserDialogSaver) { mutableStateOf<BrowserDialog?>(null) }

private val BrowserDialogSaver = androidx.compose.runtime.saveable.Saver<BrowserDialog?, String>(
    save = { d ->
        when (d) {
            null -> ""
            BrowserDialog.NewFolder -> "folder"
            BrowserDialog.NewFile -> "file"
            is BrowserDialog.Rename -> "rename:${d.path}"
            BrowserDialog.BatchRename -> "batchrename"
            is BrowserDialog.Delete -> "delete:${d.count}:${d.canTrash}:${d.trashByDefault}"
            is BrowserDialog.OpenAs -> "openas:${d.path}"
            is BrowserDialog.Extract -> "extract:${d.archive}"
            BrowserDialog.Compress -> "compress"
        }
    },
    restore = { s ->
        when {
            s == "folder" -> BrowserDialog.NewFolder
            s == "file" -> BrowserDialog.NewFile
            s.startsWith("rename:") -> BrowserDialog.Rename(s.removePrefix("rename:"))
            s == "batchrename" -> BrowserDialog.BatchRename
            s.startsWith("delete:") -> s.removePrefix("delete:").split(':').let {
                BrowserDialog.Delete(it[0].toInt(), it[1].toBoolean(), it[2].toBoolean())
            }
            s.startsWith("openas:") -> BrowserDialog.OpenAs(s.removePrefix("openas:"))
            s.startsWith("extract:") -> BrowserDialog.Extract(s.removePrefix("extract:"))
            s == "compress" -> BrowserDialog.Compress
            else -> null
        }
    },
)
