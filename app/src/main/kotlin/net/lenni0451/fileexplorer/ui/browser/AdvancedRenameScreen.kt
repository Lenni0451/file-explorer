package net.lenni0451.fileexplorer.ui.browser

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ops.RenamePreview
import net.lenni0451.fileexplorer.ops.RenameProblem
import net.lenni0451.fileexplorer.ops.RenameRule

/**
 * Renames the selected items by find and replace (plain text or regex), with a live preview of every new name.
 * The checkboxes start as they were last used.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdvancedRenameScreen(initialReplace: String, onBack: () -> Unit, viewModel: BrowserViewModel) {
    val count = remember { viewModel.uiState.value.selectedEntries.size }
    if (count == 0) {
        // The selection isn't kept when the system ends the app in the background.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    val settings = remember { viewModel.operationSettings.value }
    var find by rememberSaveable { mutableStateOf("") }
    var replace by rememberSaveable { mutableStateOf(initialReplace) }
    var regex by rememberSaveable { mutableStateOf(settings.renameRegex) }
    var matchCase by rememberSaveable { mutableStateOf(settings.renameMatchCase) }
    var includeExtension by rememberSaveable { mutableStateOf(settings.renameIncludeExtension) }
    val rule = RenameRule(find, replace, regex, matchCase, includeExtension)
    val result = remember(rule) { viewModel.previewBatchRename(rule) }
    val items = result.getOrNull().orEmpty()
    // Nothing typed yet: an empty "find" means the whole name, so every name would come out empty. That isn't a
    // problem to report before the user even started.
    val untouched = find.isEmpty() && replace.isEmpty()
    val changes = if (untouched) 0 else items.count { it.changed && it.problem == null }
    val problems = if (untouched) 0 else items.count { it.problem != null }
    val short = isShortWindow()
    val focus = remember { FocusRequester() }
    // In landscape the keyboard would cover most of the screen before the user has seen it.
    LaunchedEffect(Unit) { if (!short) focus.requestFocus() }

    val form = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = find,
                onValueChange = { find = it },
                label = { Text(stringResource(R.string.batch_rename_find)) },
                placeholder = { Text(stringResource(R.string.batch_rename_find_hint)) },
                singleLine = true,
                isError = result.isFailure,
                supportingText = if (result.isFailure) {
                    { Text(stringResource(R.string.batch_rename_bad_pattern)) }
                } else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            OutlinedTextField(
                value = replace,
                onValueChange = { replace = it },
                label = { Text(stringResource(R.string.batch_rename_replace)) },
                supportingText = {
                    Text(stringResource(if (regex) R.string.batch_rename_replace_hint_regex else R.string.batch_rename_replace_hint))
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth(),
            )
            CheckRow(stringResource(R.string.batch_rename_regex), regex) { regex = it }
            CheckRow(stringResource(R.string.batch_rename_match_case), matchCase) { matchCase = it }
            CheckRow(stringResource(R.string.batch_rename_include_extension), includeExtension) { includeExtension = it }
        }
    }
    val previewItems: LazyListScope.() -> Unit = {
        item {
            when {
                untouched -> Text(
                    stringResource(R.string.batch_rename_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                result.isSuccess -> Text(
                    if (problems > 0) pluralStringResource(R.plurals.batch_rename_problems, problems, problems)
                    else pluralStringResource(R.plurals.batch_rename_changes, changes, changes),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (problems > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!untouched) items(items, key = { it.path.toString() }) { PreviewRow(it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(pluralStringResource(R.plurals.batch_rename_title, count, count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                // Up here the keyboard never covers it.
                actions = {
                    TextButton(
                        onClick = { viewModel.batchRename(rule, rememberOptions = true); onBack() },
                        enabled = result.isSuccess && changes > 0 && problems == 0,
                    ) { Text(stringResource(R.string.action_rename)) }
                },
                expandedHeight = if (short) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        val area = Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize()
        val content = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        if (short) {
            Row(area) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(content)) { form() }
                VerticalDivider()
                LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = content, content = previewItems)
            }
        } else {
            LazyColumn(area, contentPadding = content) {
                item { form() }
                item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                previewItems()
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun PreviewRow(item: RenamePreview) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(
            item.path.name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        val problem = item.problem
        Text(
            if (item.changed) "→ ${item.newName}" else stringResource(R.string.batch_rename_unchanged),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (item.changed) FontWeight.Medium else null,
            color = when {
                problem != null -> MaterialTheme.colorScheme.error
                item.changed -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        if (problem != null) {
            Text(
                stringResource(problem.label),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@get:StringRes
internal val RenameProblem.label: Int
    get() = when (this) {
        RenameProblem.INVALID -> R.string.batch_rename_problem_invalid
        RenameProblem.DUPLICATE -> R.string.batch_rename_problem_duplicate
        RenameProblem.EXISTS -> R.string.batch_rename_problem_exists
    }
