package net.lenni0451.fileexplorer.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.ui.components.settingsHighlight
import net.lenni0451.fileexplorer.ui.common.formatSize
import java.math.BigDecimal
import java.math.RoundingMode

/** The size units a size limit can be typed in. */
internal enum class SizeUnit(val bytes: Long) {
    MIB(1024L * 1024),
    GIB(1024L * 1024 * 1024),
}

/** Turns typed text ("1.5", "1,5", "500") in [unit] into bytes; null if it isn't a size above zero. */
internal fun parseSize(text: String, unit: SizeUnit): Long? {
    val number = text.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
    if (number.signum() <= 0) return null
    val bytes = number.multiply(BigDecimal(unit.bytes)).setScale(0, RoundingMode.HALF_UP)
    return if (bytes > BigDecimal(Long.MAX_VALUE)) null else bytes.toLong()
}

/** The unit and text to show for [bytes] in the field: GiB from 1 GiB on, MiB below. */
internal fun sizeForEditing(bytes: Long): Pair<String, SizeUnit> {
    val unit = if (bytes >= SizeUnit.GIB.bytes) SizeUnit.GIB else SizeUnit.MIB
    val text = BigDecimal(bytes).divide(BigDecimal(unit.bytes), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
    return text to unit
}

/** A size limit setting (e.g. "Maximum recycle bin size"): a typed size in MiB or GiB, or no limit (0). */
@Composable
internal fun SizeLimitItem(
    title: String,
    bytes: Long,
    onChange: (Long) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = {
            Text(if (bytes <= 0) stringResource(R.string.settings_size_no_limit) else formatSize(context, bytes, binary = true))
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = modifier
            .settingsHighlight(title)
            .alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled) { open = true },
    )
    if (open) {
        SizeLimitDialog(
            title = title,
            bytes = bytes,
            onDismiss = { open = false },
            onSave = {
                onChange(it)
                open = false
            },
        )
    }
}

@Composable
private fun SizeLimitDialog(title: String, bytes: Long, onDismiss: () -> Unit, onSave: (Long) -> Unit) {
    val initial = if (bytes > 0) sizeForEditing(bytes) else "" to SizeUnit.GIB
    var limited by rememberSaveable { mutableStateOf(bytes > 0) }
    var text by rememberSaveable { mutableStateOf(initial.first) }
    var unit by rememberSaveable { mutableStateOf(initial.second) }
    val parsed = parseSize(text, unit)
    val valid = !limited || parsed != null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { limited = !limited },
                ) {
                    Text(stringResource(R.string.settings_size_limit), Modifier.weight(1f))
                    Switch(checked = limited, onCheckedChange = { limited = it })
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) },
                        enabled = limited,
                        singleLine = true,
                        isError = limited && text.isNotEmpty() && parsed == null,
                        label = { Text(stringResource(R.string.settings_size_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                    )
                    SingleChoiceSegmentedButtonRow(Modifier.width(140.dp)) {
                        SizeUnit.entries.forEachIndexed { index, option ->
                            SegmentedButton(
                                selected = unit == option,
                                onClick = { unit = option },
                                enabled = limited,
                                shape = SegmentedButtonDefaults.itemShape(index, SizeUnit.entries.size),
                                icon = {},
                            ) {
                                Text(stringResource(if (option == SizeUnit.MIB) R.string.unit_mib else R.string.unit_gib))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onSave(if (limited) parsed ?: 0 else 0) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
