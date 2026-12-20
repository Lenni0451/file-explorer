package net.lenni0451.fileexplorer.ui.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ops.RenamePreview
import net.lenni0451.fileexplorer.ops.RenameRule
import net.lenni0451.fileexplorer.vfs.VfsPath

/**
 * Name input for new files/folders and renaming. For renames, the name without extension is preselected.
 * [onAdvanced] offers the rename screen.
 */
@Composable
fun NameDialog(
    title: String,
    confirmLabel: String,
    initialName: String = "",
    selectExtension: Boolean = true,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    onAdvanced: (() -> Unit)? = null,
) {
    val selectionEnd = initialName.lastIndexOf('.').takeIf { !selectExtension && it > 0 } ?: initialName.length
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(initialName, TextRange(0, selectionEnd))) }
    val name = value.text.trim()
    val valid = VfsPath.isValidName(name)
    val invalid = name.isNotEmpty() && !valid
    InputDialog(
        title = title,
        value = value,
        onValueChange = { value = it },
        isError = invalid,
        supportingText = if (invalid) stringResource(R.string.browser_name_invalid) else null,
        confirmLabel = confirmLabel,
        confirmEnabled = valid,
        onConfirm = { onConfirm(name) },
        onDismiss = onDismiss,
        onAdvanced = onAdvanced,
    )
}

/** Renames several items to one name with a number each; anything else is on the rename screen ([onAdvanced]). */
@Composable
fun NumberedRenameDialog(
    count: Int,
    preview: (RenameRule) -> Result<List<RenamePreview>>,
    onConfirm: (RenameRule) -> Unit,
    onAdvanced: (replace: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val rule = RenameRule.numbered(value.text)
    val blank = value.text.isBlank()
    val items = remember(rule) { preview(rule).getOrNull().orEmpty() }
    val problem = if (blank) null else items.firstNotNullOfOrNull { it.problem }
    InputDialog(
        title = pluralStringResource(R.plurals.batch_rename_title, count, count),
        value = value,
        onValueChange = { value = it },
        isError = problem != null,
        supportingText = when {
            blank -> stringResource(R.string.batch_rename_replace_hint)
            problem != null -> stringResource(problem.label)
            else -> items.take(2).joinToString { it.newName } + if (items.size > 2) ", …" else ""
        },
        confirmLabel = stringResource(R.string.action_rename),
        confirmEnabled = !blank && problem == null && items.any { it.changed },
        onConfirm = { onConfirm(rule) },
        onDismiss = onDismiss,
        onAdvanced = { onAdvanced(if (blank) "" else rule.replace) },
    )
}

/**
 * A dialog with one focused text field. On a phone in landscape the keyboard leaves room for little more than the
 * field, so there everything goes into a single row, with the title as the field's label.
 */
@Composable
private fun InputDialog(
    title: String,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    isError: Boolean,
    supportingText: String?,
    confirmLabel: String,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onAdvanced: (() -> Unit)?,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val field = @Composable { label: String, modifier: Modifier ->
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            isError = isError,
            supportingText = supportingText?.let { { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (confirmEnabled) onConfirm() }),
            modifier = modifier.focusRequester(focus),
        )
    }
    val advanced = @Composable {
        if (onAdvanced != null) TextButton(onClick = onAdvanced) { Text(stringResource(R.string.action_advanced)) }
    }
    val cancel = @Composable { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    val confirm = @Composable { TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(confirmLabel) } }

    if (isShortWindow()) {
        // Not BasicAlertDialog: it is never wider than 560 dp, which leaves little of the field beside the buttons.
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(
                shape = AlertDialogDefaults.shape,
                color = AlertDialogDefaults.containerColor,
                tonalElevation = AlertDialogDefaults.TonalElevation,
                modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 760.dp),
            ) {
                Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    field(title, Modifier.weight(1f).padding(end = 8.dp))
                    advanced()
                    cancel()
                    confirm()
                }
            }
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = {
                Column {
                    field(stringResource(R.string.browser_name_label), Modifier.fillMaxWidth())
                    // Its text, not its invisible edge, lines up with the field.
                    Box(Modifier.offset(x = (-12).dp)) { advanced() }
                }
            },
            confirmButton = confirm,
            dismissButton = cancel,
        )
    }
}

/** Whether the window is as low as a phone in landscape, where the keyboard takes most of the height. */
@Composable
internal fun isShortWindow(): Boolean =
    with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < 480.dp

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

    /** Renames the whole selection to one name with numbers. */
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
