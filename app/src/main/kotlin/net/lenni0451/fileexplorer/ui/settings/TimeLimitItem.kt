package net.lenni0451.fileexplorer.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.ui.components.settingsHighlight
import java.math.BigDecimal

/** Typed milliseconds; null unless a whole number within [range]. */
internal fun parseMillis(text: String, range: LongRange): Long? = text.trim().toLongOrNull()?.takeIf { it in range }

/** "500 ms" below a second, "1.5 s" from there on, "2 min" for whole minutes. */
@Composable
internal fun formatMillis(millis: Long): String = when {
    millis < 1000 -> stringResource(R.string.unit_milliseconds, millis.toString())
    millis >= 60_000 && millis % 60_000 == 0L -> stringResource(R.string.unit_minutes_short, (millis / 60_000).toString())
    else -> stringResource(R.string.unit_seconds_short, secondsText(millis))
}

/** Seconds without trailing zeros: 1000 -> "1", 1500 -> "1.5", 1250 -> "1.25". */
internal fun secondsText(millis: Long): String = BigDecimal(millis).movePointLeft(3).stripTrailingZeros().toPlainString()

/** A time limit setting: a choice of [presets] or any number of milliseconds within [range]. [summary] explains it. */
@Composable
internal fun TimeLimitItem(
    title: String,
    millis: Long,
    presets: List<Long>,
    range: LongRange,
    onChange: (Long) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            val value = formatMillis(millis)
            Text(if (summary == null) value else stringResource(R.string.settings_time_limit_value_summary, value, summary))
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier
            .settingsHighlight(title)
            .clickable { open = true },
    )
    if (open) {
        TimeLimitDialog(
            title = title,
            millis = millis,
            presets = presets,
            range = range,
            onDismiss = { open = false },
            onSave = {
                onChange(it)
                open = false
            },
        )
    }
}

@Composable
private fun TimeLimitDialog(
    title: String,
    millis: Long,
    presets: List<Long>,
    range: LongRange,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(millis.toString()) }
    val parsed = parseMillis(text, range)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    presets.forEach { preset ->
                        FilterChip(
                            selected = parsed == preset,
                            onClick = { text = preset.toString() },
                            label = { Text(formatMillis(preset)) },
                        )
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(9) },
                    singleLine = true,
                    isError = parsed == null,
                    label = { Text(stringResource(R.string.settings_time_limit_millis)) },
                    supportingText = {
                        Text(stringResource(R.string.settings_time_limit_range, formatMillis(range.first), formatMillis(range.last)))
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = parsed != null, onClick = { parsed?.let(onSave) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
