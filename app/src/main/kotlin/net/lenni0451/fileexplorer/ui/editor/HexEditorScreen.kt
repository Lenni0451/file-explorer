package net.lenni0451.fileexplorer.ui.editor

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditOff
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.vfs.VfsPath
import kotlin.math.roundToInt

private val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)

private enum class HexDialog { NONE, GO_TO, TEXT, UNSAVED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HexEditorScreen(
    onBack: () -> Unit,
    onOpenText: (VfsPath, String?) -> Unit,
    viewModel: HexEditorViewModel = hiltViewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val revision by viewModel.revision.collectAsStateWithLifecycle()
    val resources = androidx.compose.ui.platform.LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    var dialog by rememberSaveable { mutableStateOf(HexDialog.NONE) }
    var finding by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    BackHandler(enabled = ui.modified > 0 || finding) {
        if (finding) finding = false else dialog = HexDialog.UNSAVED
    }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            snackbar.showSnackbar(
                when (message) {
                    HexMessage.Saved -> resources.getString(R.string.editor_saved)
                    HexMessage.NotFound -> resources.getString(R.string.hex_not_found)
                    HexMessage.InvalidHex -> resources.getString(R.string.hex_invalid)
                    is HexMessage.Failed -> resources.getString(R.string.editor_save_failed, message.error.message ?: message.error.javaClass.simpleName)
                },
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text((if (ui.modified > 0) "• " else "") + ui.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (ui.loaded && ui.error == null) {
                            Text(
                                listOfNotNull(
                                    formatSize(ui.size),
                                    stringResource(R.string.editor_read_only).takeIf { ui.readOnly },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (ui.modified > 0) dialog = HexDialog.UNSAVED else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (ui.loaded && ui.error == null) {
                        if (!ui.readOnly) {
                            IconButton(onClick = { viewModel.setEditing(!ui.editing) }) {
                                Icon(
                                    if (ui.editing) Icons.Outlined.EditOff else Icons.Outlined.Edit,
                                    contentDescription = stringResource(if (ui.editing) R.string.hex_stop_editing else R.string.hex_edit),
                                )
                            }
                            if (ui.modified > 0 || ui.canUndo) {
                                IconButton(onClick = viewModel::undo, enabled = ui.canUndo) {
                                    Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = stringResource(R.string.editor_undo))
                                }
                                IconButton(onClick = viewModel::save, enabled = ui.modified > 0 && !ui.saving) {
                                    Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.editor_save))
                                }
                            }
                        }
                        IconButton(onClick = { finding = !finding }) {
                            Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.editor_find))
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.hex_go_to)) },
                                    onClick = { menu = false; dialog = HexDialog.GO_TO },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.hex_open_text)) },
                                    onClick = { menu = false; onOpenText(viewModel.path, viewModel.title) },
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            when {
                !ui.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                ui.error != null -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.editor_load_failed, ui.error!!.message ?: ui.error!!.javaClass.simpleName))
                }
                else -> {
                    if (finding) HexFindBar(ui.searching, viewModel::find) { finding = false }
                    Box(Modifier.weight(1f)) {
                        HexRows(viewModel, ui, revision)
                    }
                    HexBottomBar(ui, viewModel, revision, onText = { dialog = HexDialog.TEXT })
                }
            }
        }
    }

    when (dialog) {
        HexDialog.NONE -> Unit
        HexDialog.GO_TO -> InputDialog(
            title = stringResource(R.string.hex_go_to),
            label = stringResource(R.string.hex_offset_hint),
            onDismiss = { dialog = HexDialog.NONE },
            parse = ::parseOffset,
        ) { offset ->
            dialog = HexDialog.NONE
            viewModel.goTo(offset)
        }
        HexDialog.TEXT -> InputDialog(
            title = stringResource(R.string.hex_type_text),
            label = stringResource(R.string.hex_type_text_hint),
            onDismiss = { dialog = HexDialog.NONE },
            parse = { it.takeIf(String::isNotEmpty) },
        ) { text ->
            dialog = HexDialog.NONE
            viewModel.typeText(text)
        }
        HexDialog.UNSAVED -> AlertDialog(
            onDismissRequest = { dialog = HexDialog.NONE },
            title = { Text(stringResource(R.string.editor_unsaved_title)) },
            text = { Text(stringResource(R.string.editor_unsaved_text, ui.name)) },
            confirmButton = {
                TextButton(onClick = { dialog = HexDialog.NONE; viewModel.save() }) { Text(stringResource(R.string.editor_save)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { dialog = HexDialog.NONE }) { Text(stringResource(R.string.action_cancel)) }
                    TextButton(onClick = { dialog = HexDialog.NONE; onBack() }) { Text(stringResource(R.string.editor_discard)) }
                }
            },
        )
    }
}

/** Offsets are hex ("1F" or "0x1F"); with a trailing dot decimal ("31."). */
private fun parseOffset(text: String): Long? {
    val t = text.trim().lowercase()
    return when {
        t.startsWith("0x") -> t.drop(2).toLongOrNull(16)
        t.endsWith(".") -> t.dropLast(1).toLongOrNull()
        else -> t.toLongOrNull(16)
    }?.takeIf { it >= 0 }
}

@Composable
private fun HexRows(viewModel: HexEditorViewModel, ui: HexUi, revision: Int) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    // Measured over many characters: one alone rounds to whole pixels, which adds up over a row.
    val charWidth = remember(measurer) { measurer.measure("0".repeat(100), Mono).size.width / 100f }
    // As many digits as the last offset needs (at least 4), so the column is never wider than its numbers.
    val offsetWidth = ((64 - java.lang.Long.numberOfLeadingZeros((ui.size - 1).coerceAtLeast(0)) + 3) / 4).coerceAtLeast(4)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = with(density) { (maxWidth - 24.dp).toPx() }
        // Offset, two spaces, "HH " per byte, a space, one character per byte. With the offset sized to the file,
        // the bytes per row depend on the window alone (a file over 4 GB needed 12 digits and lost half its columns).
        val perRow = listOf(32, 16, 8, 4).firstOrNull { n -> (offsetWidth + 2 + 4 * n + 1) * charWidth <= available } ?: 4
        val rows = ((ui.size + perRow - 1) / perRow).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val list = rememberLazyListState()
        val scope = rememberCoroutineScope()
        LaunchedEffect(viewModel, perRow) {
            viewModel.scrollTo.collect { offset ->
                val row = (offset / perRow).toInt()
                val visible = list.layoutInfo.visibleItemsInfo
                if (visible.none { it.index == row } || row == visible.first().index || row == visible.last().index) {
                    list.scrollToItem((row - 3).coerceAtLeast(0))
                }
            }
        }
        val colors = MaterialTheme.colorScheme
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().padding(start = 8.dp, end = 16.dp)) {
            items(rows) { row ->
                HexRow(viewModel, ui, row.toLong() * perRow, perRow, offsetWidth, revision, colors)
            }
        }
        if (rows > 200) FastScroller(rows, { list.firstVisibleItemIndex }) { target -> scope.launch { list.scrollToItem(target) } }
    }
}

@Composable
private fun HexRow(
    viewModel: HexEditorViewModel,
    ui: HexUi,
    start: Long,
    perRow: Int,
    offsetDigits: Int,
    revision: Int,
    colors: androidx.compose.material3.ColorScheme,
) {
    val end = minOf(start + perRow, ui.size)
    val text: AnnotatedString = remember(start, perRow, revision, ui.cursor, ui.selectionLength, ui.lowNibble, ui.editing, colors) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = colors.onSurfaceVariant.copy(alpha = 0.7f))) {
                append(start.toString(16).uppercase().padStart(offsetDigits, '0'))
            }
            append("  ")
            val values = IntArray(perRow) { i -> if (start + i < end) viewModel.byteAt(start + i) ?: -1 else -2 }
            for (i in 0 until perRow) {
                val offset = start + i
                val value = values[i]
                val style = byteStyle(viewModel, ui, offset, colors)
                when (value) {
                    -2 -> append("   ")
                    -1 -> {
                        withStyle(SpanStyle(color = colors.outline)) { append("··") }
                        append(' ')
                    }
                    else -> {
                        val hex = value.toString(16).uppercase().padStart(2, '0')
                        if (style != null) withStyle(style) { append(hex) } else append(hex)
                        append(' ')
                    }
                }
            }
            append(' ')
            for (i in 0 until perRow) {
                val offset = start + i
                val value = values[i]
                if (value == -2) break
                val c = if (value in 0x20..0x7E) value.toChar() else '.'
                val style = byteStyle(viewModel, ui, offset, colors) ?: if (value !in 0x20..0x7E) SpanStyle(color = colors.outline) else null
                if (style != null) withStyle(style) { append(c) } else append(c)
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        style = Mono,
        softWrap = false,
        maxLines = 1,
        onTextLayout = { layout = it },
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .pointerInput(start, perRow) {
                detectTapGestures { position ->
                    val index = layout?.getOffsetForPosition(position) ?: return@detectTapGestures
                    val hexStart = offsetDigits + 2
                    val asciiStart = hexStart + 3 * perRow + 1
                    val byte = when (index) {
                        in hexStart until asciiStart - 1 -> (index - hexStart) / 3
                        in asciiStart until asciiStart + perRow -> index - asciiStart
                        else -> return@detectTapGestures
                    }
                    viewModel.select(start + byte)
                }
            },
    )
}

private fun byteStyle(viewModel: HexEditorViewModel, ui: HexUi, offset: Long, colors: androidx.compose.material3.ColorScheme): SpanStyle? {
    val selected = ui.cursor >= 0 && offset >= ui.cursor && offset < ui.cursor + ui.selectionLength
    val modified = viewModel.isModified(offset)
    return when {
        selected && ui.editing && offset == ui.cursor -> SpanStyle(background = colors.primary, color = colors.onPrimary)
        selected -> SpanStyle(background = colors.primaryContainer, color = colors.onPrimaryContainer)
        modified -> SpanStyle(color = colors.tertiary)
        else -> null
    }
}

/** A thumb on the right edge to drag through big files. */
@Composable
private fun FastScroller(rows: Int, first: () -> Int, onScroll: (Int) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
        val density = LocalDensity.current
        val thumbHeight = 48.dp
        val track = with(density) { (maxHeight - thumbHeight).toPx() }
        var dragging by remember { mutableStateOf(false) }
        var dragY by remember { mutableStateOf(0f) }
        val position = { if (dragging) dragY else track * first() / (rows - 1).coerceAtLeast(1) }
        Box(
            Modifier
                .offset { IntOffset(0, position().roundToInt()) }
                .width(16.dp)
                .height(thumbHeight)
                .pointerInput(rows, track) {
                    detectVerticalDragGestures(
                        onDragStart = { dragY = position(); dragging = true },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, amount ->
                        change.consume()
                        dragY = (dragY + amount).coerceIn(0f, track)
                        onScroll(((dragY / track) * (rows - 1)).roundToInt())
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .width(if (dragging) 8.dp else 5.dp)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = if (dragging) 0.9f else 0.5f), RoundedCornerShape(4.dp)),
            )
        }
    }
}

@Composable
private fun HexBottomBar(ui: HexUi, viewModel: HexEditorViewModel, revision: Int, onText: () -> Unit) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            val value = if (ui.cursor >= 0) remember(ui.cursor, revision) { viewModel.byteAt(ui.cursor) } else null
            Text(
                if (ui.cursor < 0) {
                    stringResource(R.string.hex_tap_byte)
                } else {
                    buildString {
                        append("0x").append(ui.cursor.toString(16).uppercase()).append(" (").append(ui.cursor).append(")")
                        if (value != null) {
                            append("  ·  0x").append(value.toString(16).uppercase().padStart(2, '0'))
                            append("  ").append(value)
                            append("  ").append(value.toString(2).padStart(8, '0'))
                            if (value in 0x20..0x7E) append("  '").append(value.toChar()).append("'")
                        }
                    }
                },
                style = Mono.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (ui.editing) {
                for (row in 0 until 2) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (d in row * 8 until row * 8 + 8) {
                            FilledTonalButton(
                                onClick = { viewModel.typeDigit(d) },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f).height(40.dp),
                            ) { Text(d.toString(16).uppercase(), style = Mono.copy(fontSize = 16.sp)) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { viewModel.move(-1) }) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, contentDescription = stringResource(R.string.editor_previous))
                    }
                    IconButton(onClick = { viewModel.move(1) }) {
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = stringResource(R.string.editor_next))
                    }
                    Box(Modifier.weight(1f))
                    TextButton(onClick = onText) { Text(stringResource(R.string.hex_type_text)) }
                }
            }
        }
    }
}

@Composable
private fun HexFindBar(searching: Boolean, onFind: (String, Boolean, Boolean) -> Unit, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var hex by rememberSaveable { mutableStateOf(false) }
    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(if (hex) R.string.hex_find_hex_hint else R.string.hex_find_text_hint)) },
                    trailingIcon = { if (searching) CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onFind(query, hex, true) }),
                    textStyle = if (hex) Mono else androidx.compose.material3.LocalTextStyle.current,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onFind(query, hex, false) }, enabled = query.isNotEmpty()) {
                    Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.editor_previous))
                }
                IconButton(onClick = { onFind(query, hex, true) }, enabled = query.isNotEmpty()) {
                    Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.editor_next))
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !hex, onClick = { hex = false }, label = { Text(stringResource(R.string.hex_find_text)) })
                FilterChip(selected = hex, onClick = { hex = true }, label = { Text(stringResource(R.string.hex_find_hex)) })
            }
        }
    }
    HorizontalDivider(color = Color.Transparent)
}

@Composable
private fun <T> InputDialog(title: String, label: String, onDismiss: () -> Unit, parse: (String) -> T?, onDone: (T) -> Unit) {
    var value by rememberSaveable { mutableStateOf("") }
    val parsed = parse(value)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                label = { Text(label) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { parsed?.let(onDone) }),
            )
        },
        confirmButton = { TextButton(onClick = { parsed?.let(onDone) }, enabled = parsed != null) { Text(stringResource(R.string.action_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
