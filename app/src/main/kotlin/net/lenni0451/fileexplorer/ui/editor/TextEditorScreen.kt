package net.lenni0451.fileexplorer.ui.editor

import android.os.Build
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.EditorSettings
import net.lenni0451.fileexplorer.ops.LineEnding
import net.lenni0451.fileexplorer.ops.TextEncoding
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.vfs.VfsPath

private enum class EditorDialog { NONE, UNSAVED, GO_TO_LINE, ENCODING, LINE_ENDING }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextEditorScreen(
    onBack: () -> Unit,
    onOpenHex: (VfsPath, String?) -> Unit,
    viewModel: TextEditorViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val settings by viewModel.editorSettings.collectAsStateWithLifecycle()
    val effectiveReadOnly = ui.readOnly || settings.readOnly
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    var editor by remember { mutableStateOf<CodeEditText?>(null) }
    var dialog by rememberSaveable { mutableStateOf(EditorDialog.NONE) }
    var finding by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    val leave = {
        if (ui.dirty) dialog = EditorDialog.UNSAVED else onBack()
    }
    BackHandler(enabled = ui.dirty || finding) {
        if (finding) finding = false else dialog = EditorDialog.UNSAVED
    }

    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            when (message) {
                EditorMessage.Saved -> snackbar.showSnackbar(resources.getString(R.string.editor_saved))
                is EditorMessage.SaveFailed -> snackbar.showSnackbar(
                    resources.getString(R.string.editor_save_failed, message.error.message ?: message.error.javaClass.simpleName),
                )
                EditorMessage.NotFound -> snackbar.showSnackbar(resources.getString(R.string.hex_not_found))
                is EditorMessage.ReadFailed -> snackbar.showSnackbar(
                    resources.getString(R.string.editor_read_failed, message.error.message ?: message.error.javaClass.simpleName),
                )
                is EditorMessage.Unmappable -> {
                    val result = snackbar.showSnackbar(
                        resources.getString(R.string.editor_unmappable, message.character, encodingLabel(resources, message.encoding)),
                        actionLabel = resources.getString(R.string.editor_use_utf8),
                        withDismissAction = true,
                    )
                    if (result == SnackbarResult.ActionPerformed) viewModel.convert(TextEncoding.UTF_8)
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            (if (ui.dirty) "• " else "") + ui.name,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                        if (ui.load == EditorLoad.Ready || ui.load is EditorLoad.Large) {
                            Text(
                                listOfNotNull(
                                    encodingLabel(resources, ui.encoding),
                                    lineEndingLabel(ui.lineEnding),
                                    stringResource(R.string.editor_read_only).takeIf { effectiveReadOnly },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    val large = ui.load is EditorLoad.Large
                    if (ui.load == EditorLoad.Ready || large) {
                        if (!effectiveReadOnly) {
                            IconButton(onClick = { editor?.undo() }, enabled = ui.canUndo) {
                                Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = stringResource(R.string.editor_undo))
                            }
                            IconButton(onClick = { editor?.redo() }, enabled = ui.canRedo) {
                                Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = stringResource(R.string.editor_redo))
                            }
                            IconButton(onClick = { editor?.let { viewModel.save(it.text.toString()) } }, enabled = ui.dirty && !ui.saving) {
                                Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.editor_save))
                            }
                        } else {
                            IconButton(onClick = { finding = !finding }) {
                                Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.editor_find))
                            }
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                            }
                            EditorMenu(
                                expanded = menu,
                                onDismiss = { menu = false },
                                settings = settings,
                                fileReadOnly = ui.readOnly,
                                readOnly = effectiveReadOnly,
                                large = large,
                                onFind = { finding = true },
                                onGoToLine = { dialog = EditorDialog.GO_TO_LINE },
                                onEncoding = { dialog = EditorDialog.ENCODING },
                                onLineEnding = { dialog = EditorDialog.LINE_ENDING },
                                onHex = { onOpenHex(viewModel.path, viewModel.title) },
                                viewModel = viewModel,
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            when (val load = ui.load) {
                EditorLoad.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                is EditorLoad.Failed -> Notice(
                    stringResource(R.string.editor_load_failed, load.error.message ?: load.error.javaClass.simpleName),
                ) {
                    Button(onClick = { viewModel.load(allowBinary = false) }) { Text(stringResource(R.string.action_retry)) }
                }
                is EditorLoad.TooLarge -> Notice(
                    stringResource(R.string.editor_too_large, formatSize(load.size)),
                ) {
                    Button(onClick = { onOpenHex(viewModel.path, viewModel.title) }) { Text(stringResource(R.string.editor_open_hex)) }
                }
                EditorLoad.Binary -> Notice(stringResource(R.string.editor_binary)) {
                    OutlinedButton(onClick = { viewModel.load(allowBinary = true) }) { Text(stringResource(R.string.editor_open_anyway)) }
                    Button(onClick = { onOpenHex(viewModel.path, viewModel.title) }) { Text(stringResource(R.string.editor_open_hex)) }
                }
                is EditorLoad.Indexing -> Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    androidx.compose.material3.LinearProgressIndicator(progress = { load.fraction }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.editor_indexing, (load.fraction * 100).toInt()))
                }
                is EditorLoad.Large -> {
                    if (finding) LargeFindBar(viewModel::findLarge) { finding = false }
                    LargeTextView(viewModel, load.lineCount, settings)
                }
                EditorLoad.Ready -> {
                    if (ui.malformed) {
                        Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                stringResource(R.string.editor_malformed, encodingLabel(resources, ui.encoding)),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                    if (finding) {
                        editor?.let { FindBar(it, effectiveReadOnly, onClose = { finding = false }) }
                    }
                    EditorView(viewModel, ui, settings, effectiveReadOnly) { editor = it }
                }
            }
        }
    }

    when (dialog) {
        EditorDialog.NONE -> Unit
        EditorDialog.UNSAVED -> AlertDialog(
            onDismissRequest = { dialog = EditorDialog.NONE },
            title = { Text(stringResource(R.string.editor_unsaved_title)) },
            text = { Text(stringResource(R.string.editor_unsaved_text, ui.name)) },
            confirmButton = {
                TextButton(onClick = {
                    dialog = EditorDialog.NONE
                    editor?.let { viewModel.save(it.text.toString(), onSaved = onBack) }
                }) { Text(stringResource(R.string.editor_save)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { dialog = EditorDialog.NONE }) { Text(stringResource(R.string.action_cancel)) }
                    TextButton(onClick = {
                        dialog = EditorDialog.NONE
                        onBack()
                    }) { Text(stringResource(R.string.editor_discard)) }
                }
            },
        )
        EditorDialog.GO_TO_LINE -> GoToLineDialog(
            onDismiss = { dialog = EditorDialog.NONE },
            onGo = { line ->
                dialog = EditorDialog.NONE
                if (ui.load is EditorLoad.Large) viewModel.goToLargeLine(line)
                editor?.let { view ->
                    val text = view.text.toString()
                    var offset = 0
                    var current = 1
                    while (current < line) {
                        val next = text.indexOf('\n', offset)
                        if (next < 0) break
                        offset = next + 1
                        current++
                    }
                    view.requestFocus()
                    view.select(offset)
                }
            },
        )
        EditorDialog.ENCODING -> EncodingDialog(
            current = ui.encoding,
            dirty = ui.dirty,
            readOnly = effectiveReadOnly,
            onDismiss = { dialog = EditorDialog.NONE },
            onReopen = {
                dialog = EditorDialog.NONE
                viewModel.reopen(it)
            },
            onConvert = {
                dialog = EditorDialog.NONE
                viewModel.convert(it)
            },
        )
        EditorDialog.LINE_ENDING -> ChoiceDialog(
            title = stringResource(R.string.editor_line_endings),
            options = LineEnding.entries.map { it to lineEndingLabel(it) },
            selected = ui.lineEnding,
            onDismiss = { dialog = EditorDialog.NONE },
            onSelect = {
                dialog = EditorDialog.NONE
                viewModel.setLineEnding(it)
            },
        )
    }
}

@Composable
private fun EditorView(
    viewModel: TextEditorViewModel,
    ui: EditorUi,
    settings: EditorSettings,
    readOnly: Boolean,
    onView: (CodeEditText?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var shownVersion by remember { mutableIntStateOf(-1) }
    val holder = remember { arrayOfNulls<CodeEditText>(1) }
    AndroidView(
        factory = { context ->
            CodeEditText(context) { viewModel.onEdited() }.apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                history = viewModel.history
                // No state saving of its own: that would put the whole text into the saved state (too large).
                isSaveEnabled = false
            }.also {
                holder[0] = it
                onView(it)
            }
        },
        update = { view ->
            if (view.currentTextColor != colors.onSurface.toArgb()) view.setTextColor(colors.onSurface.toArgb())
            view.highlightColor = colors.primary.copy(alpha = 0.35f).toArgb()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                view.textCursorDrawable?.setTint(colors.primary.toArgb())
            }
            view.gutterTextColor = colors.onSurfaceVariant.copy(alpha = 0.7f).toArgb()
            view.gutterBackground = colors.surfaceContainerLow.toArgb()
            view.gutterDivider = colors.outlineVariant.toArgb()
            view.setFontSizeSp(settings.fontSize)
            view.setWordWrap(settings.wordWrap)
            view.lockScrollAxis = settings.lockScrollAxis
            view.lineNumbers = settings.lineNumbers
            view.setReadOnly(readOnly)
            if (shownVersion != ui.textVersion) {
                shownVersion = ui.textVersion
                view.load(viewModel.text)
                view.scrollTo(0, 0)
                viewModel.takeJump()?.let { jump -> view.afterLoad { view.jumpTo(jump.line, jump.find) } }
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
    DisposableEffect(Unit) {
        onDispose {
            // Keeps the edited text for the next view (rotation, theme change).
            holder[0]?.let { viewModel.text = it.text.toString() }
            onView(null)
        }
    }
}

/** Find (and replace) in the editor's text. */
@Composable
private fun FindBar(view: CodeEditText, readOnly: Boolean, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var replacement by rememberSaveable { mutableStateOf("") }
    var matchCase by rememberSaveable { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf(false) }
    var count by remember { mutableStateOf<Int?>(null) }
    var revision by remember { mutableIntStateOf(0) }

    LaunchedEffect(query, matchCase, revision) {
        count = null
        if (query.isEmpty()) return@LaunchedEffect
        delay(250)
        val text = view.text.toString()
        count = withContext(Dispatchers.Default) {
            var n = 0
            var i = text.indexOf(query, 0, !matchCase)
            while (i >= 0) {
                n++
                i = text.indexOf(query, i + query.length, !matchCase)
            }
            n
        }
    }

    fun find(forward: Boolean): Boolean {
        if (query.isEmpty()) return false
        val text = view.text.toString()
        var index = if (forward) {
            text.indexOf(query, view.selectionEnd, !matchCase).takeIf { it >= 0 } ?: text.indexOf(query, 0, !matchCase)
        } else {
            (if (view.selectionStart > 0) text.lastIndexOf(query, view.selectionStart - 1, !matchCase) else -1)
                .takeIf { it >= 0 } ?: text.lastIndexOf(query, text.length, !matchCase)
        }
        if (index < 0) return false
        view.requestFocus()
        view.select(index, index + query.length)
        return true
    }

    fun selectionMatches(): Boolean {
        val start = view.selectionStart
        val end = view.selectionEnd
        if (start < 0 || end - start != query.length) return false
        return view.text.substring(start, end).equals(query, ignoreCase = !matchCase)
    }

    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.editor_find)) },
                    suffix = { count?.let { Text(it.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { find(true) }),
                    modifier = Modifier.weight(1f),
                )
                IconToggleButton(checked = matchCase, onCheckedChange = { matchCase = it }) {
                    Icon(
                        Icons.Outlined.TextFields,
                        contentDescription = stringResource(R.string.editor_match_case),
                        tint = if (matchCase) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { find(false) }) {
                    Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.editor_previous))
                }
                IconButton(onClick = { find(true) }) {
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.editor_next))
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
                }
            }
            if (!readOnly) {
                if (replacing) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = replacement,
                            onValueChange = { replacement = it },
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.editor_replace_with)) },
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            if (selectionMatches() || find(true)) {
                                if (selectionMatches()) {
                                    view.text.replace(view.selectionStart, view.selectionEnd, replacement)
                                    revision++
                                }
                                find(true)
                            }
                        }) { Text(stringResource(R.string.editor_replace)) }
                        TextButton(onClick = {
                            if (query.isEmpty()) return@TextButton
                            val text = view.text.toString()
                            val replaced = text.replace(query, replacement, ignoreCase = !matchCase)
                            if (replaced != text) {
                                view.text.replace(0, view.text.length, replaced)
                                revision++
                            }
                        }) { Text(stringResource(R.string.editor_replace_all)) }
                    }
                } else {
                    TextButton(onClick = { replacing = true }) { Text(stringResource(R.string.editor_replace)) }
                }
            }
        }
    }
    HorizontalDivider()
}

@Composable
private fun EditorMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    settings: EditorSettings,
    fileReadOnly: Boolean,
    readOnly: Boolean,
    large: Boolean,
    onFind: () -> Unit,
    onGoToLine: () -> Unit,
    onEncoding: () -> Unit,
    onLineEnding: () -> Unit,
    onHex: () -> Unit,
    viewModel: TextEditorViewModel,
) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (!readOnly) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.editor_find_replace)) },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                onClick = { onDismiss(); onFind() },
            )
        }
        DropdownMenuItem(text = { Text(stringResource(R.string.editor_go_to_line)) }, onClick = { onDismiss(); onGoToLine() })
        HorizontalDivider()
        if (!fileReadOnly && !large) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.editor_read_only_mode)) },
                trailingIcon = { Checkbox(checked = settings.readOnly, onCheckedChange = null) },
                onClick = { viewModel.setReadOnly(!settings.readOnly) },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.editor_word_wrap)) },
            trailingIcon = { Checkbox(checked = settings.wordWrap, onCheckedChange = null) },
            onClick = { viewModel.setWordWrap(!settings.wordWrap) },
        )
        if (!large) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.editor_lock_scroll_axis)) },
                trailingIcon = { Checkbox(checked = settings.lockScrollAxis, onCheckedChange = null) },
                onClick = { viewModel.setLockScrollAxis(!settings.lockScrollAxis) },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.editor_line_numbers)) },
            trailingIcon = { Checkbox(checked = settings.lineNumbers, onCheckedChange = null) },
            onClick = { viewModel.setLineNumbers(!settings.lineNumbers) },
        )
        DropdownMenuItem(
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.editor_font_size, settings.fontSize), modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = { viewModel.setFontSize(settings.fontSize - 1) },
                        enabled = settings.fontSize > EditorSettings.MIN_FONT_SIZE,
                    ) { Text("A−") }
                    TextButton(
                        onClick = { viewModel.setFontSize(settings.fontSize + 1) },
                        enabled = settings.fontSize < EditorSettings.MAX_FONT_SIZE,
                    ) { Text("A+") }
                }
            },
            onClick = {},
        )
        HorizontalDivider()
        if (!large) DropdownMenuItem(text = { Text(stringResource(R.string.editor_encoding)) }, onClick = { onDismiss(); onEncoding() })
        if (!readOnly) {
            DropdownMenuItem(text = { Text(stringResource(R.string.editor_line_endings)) }, onClick = { onDismiss(); onLineEnding() })
        }
        DropdownMenuItem(text = { Text(stringResource(R.string.editor_open_hex)) }, onClick = { onDismiss(); onHex() })
    }
}

@Composable
private fun Notice(text: String, buttons: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
    }
}

@Composable
private fun GoToLineDialog(onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var value by rememberSaveable { mutableStateOf("") }
    val line = value.toIntOrNull()?.takeIf { it > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_go_to_line)) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it.filter(Char::isDigit).take(9) },
                singleLine = true,
                label = { Text(stringResource(R.string.editor_line)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { line?.let(onGo) }),
            )
        },
        confirmButton = { TextButton(onClick = { line?.let(onGo) }, enabled = line != null) { Text(stringResource(R.string.editor_go)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun EncodingDialog(
    current: TextEncoding,
    dirty: Boolean,
    readOnly: Boolean,
    onDismiss: () -> Unit,
    onReopen: (TextEncoding) -> Unit,
    onConvert: (TextEncoding) -> Unit,
) {
    val resources = androidx.compose.ui.platform.LocalResources.current
    var selected by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.editor_encoding)) },
        text = {
            Column {
                TextEncoding.entries.forEach { encoding ->
                    RadioRow(encodingLabel(resources, encoding), selected == encoding) { selected = encoding }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(if (dirty) R.string.editor_encoding_help_dirty else R.string.editor_encoding_help),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onReopen(selected) }) { Text(stringResource(R.string.editor_reopen)) }
                if (!readOnly) TextButton(onClick = { onConvert(selected) }) { Text(stringResource(R.string.editor_convert)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun <T> ChoiceDialog(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onSelect: (T) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column { options.forEach { (value, label) -> RadioRow(label, value == selected) { onSelect(value) } } } },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.size(32.dp))
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}

private fun encodingLabel(resources: android.content.res.Resources, encoding: TextEncoding): String = when (encoding) {
    TextEncoding.UTF_8 -> "UTF-8"
    TextEncoding.UTF_16LE -> "UTF-16 LE"
    TextEncoding.UTF_16BE -> "UTF-16 BE"
    TextEncoding.ISO_8859_1 -> "ISO-8859-1"
    TextEncoding.WINDOWS_1252 -> resources.getString(R.string.editor_encoding_windows)
}

private fun lineEndingLabel(lineEnding: LineEnding): String = when (lineEnding) {
    LineEnding.LF -> "LF"
    LineEnding.CRLF -> "CRLF"
    LineEnding.CR -> "CR"
}

/** A large file, read-only: only the lines on screen are read. */
@Composable
private fun LargeTextView(viewModel: TextEditorViewModel, lineCount: Int, settings: EditorSettings) {
    val revision by viewModel.lineRevision.collectAsStateWithLifecycle()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    var highlight by remember { mutableStateOf<Pair<Int, Pair<Int, Int>>?>(null) }
    LaunchedEffect(viewModel) {
        viewModel.scrollToLine.collect { (line, range) ->
            highlight = range?.let { line to it }
            list.scrollToItem((line - 3).coerceAtLeast(0))
        }
    }
    // Started after the collector above, so a jump from a content search isn't emitted before it listens.
    LaunchedEffect(viewModel) { viewModel.jumpInLarge() }
    val style = androidx.compose.ui.text.TextStyle(
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        fontSize = androidx.compose.ui.unit.TextUnit(settings.fontSize.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp),
    )
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val charWidth = remember(style) { measurer.measure("0", style).size.width }
    val digits = maxOf(3, lineCount.toString().length)
    val colors = MaterialTheme.colorScheme
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Without word wrap the list is as wide as the longest line seen so far, and scrolls sideways.
    var widest by remember(settings.wordWrap) { mutableIntStateOf(0) }
    val horizontal = androidx.compose.foundation.rememberScrollState()
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val gutter = if (settings.lineNumbers) with(density) { (charWidth * digits).toDp() + 16.dp } else 0.dp
        val listModifier = if (settings.wordWrap) {
            Modifier.fillMaxSize()
        } else {
            val content = with(density) { (charWidth * widest).toDp() } + gutter + 24.dp
            Modifier.horizontalScroll(horizontal).width(maxOf(maxWidth, content)).fillMaxHeight()
        }
        androidx.compose.foundation.text.selection.SelectionContainer {
            androidx.compose.foundation.lazy.LazyColumn(state = list, modifier = listModifier) {
                items(lineCount) { line ->
                    val text = remember(line, revision) { viewModel.lineText(line) }
                    if (text != null && !settings.wordWrap && text.length > widest) {
                        LaunchedEffect(text) { widest = maxOf(widest, text.length) }
                    }
                    Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                        if (settings.lineNumbers) {
                            androidx.compose.foundation.text.selection.DisableSelection {
                                Text(
                                    (line + 1).toString(),
                                    style = style.copy(color = colors.onSurfaceVariant.copy(alpha = 0.7f), textAlign = TextAlign.End),
                                    modifier = Modifier
                                        .width(gutter)
                                        .fillMaxHeight()
                                        .background(colors.surfaceContainerLow)
                                        .padding(end = 8.dp),
                                )
                            }
                        }
                        val shown = text ?: ""
                        val range = highlight?.takeIf { it.first == line }?.second
                        Text(
                            if (range != null && range.second <= shown.length) {
                                androidx.compose.ui.text.buildAnnotatedString {
                                    append(shown)
                                    addStyle(
                                        androidx.compose.ui.text.SpanStyle(background = colors.primaryContainer, color = colors.onPrimaryContainer),
                                        range.first,
                                        range.second,
                                    )
                                }
                            } else {
                                androidx.compose.ui.text.AnnotatedString(shown)
                            },
                            style = style.copy(color = colors.onSurface),
                            softWrap = settings.wordWrap,
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp).weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LargeFindBar(onFind: (String, Boolean) -> Unit, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.editor_find_exact)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onFind(query, true) }),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onFind(query, false) }, enabled = query.isNotEmpty()) {
                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.editor_previous))
            }
            IconButton(onClick = { onFind(query, true) }, enabled = query.isNotEmpty()) {
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.editor_next))
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
            }
        }
    }
    HorizontalDivider()
}
