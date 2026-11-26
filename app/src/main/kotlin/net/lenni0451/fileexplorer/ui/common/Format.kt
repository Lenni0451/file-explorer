package net.lenni0451.fileexplorer.ui.common

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.ui.theme.DisplayFormat
import net.lenni0451.fileexplorer.core.ui.theme.LocalDisplaySettings
import java.text.NumberFormat
import kotlin.math.abs

/** "9.9 GiB" or "10 GB", as the user chose. */
fun formatSize(context: Context, bytes: Long, binary: Boolean = DisplayFormat.current.binarySizes): String {
    val value = bytes.coerceAtLeast(0)
    if (!binary) return Formatter.formatShortFileSize(context, value)
    if (value < 1024) return context.getString(R.string.size_bytes, NumberFormat.getIntegerInstance().format(value))
    var scaled = value.toDouble()
    var unit = 0
    while (abs(scaled) >= 1024 && unit < BINARY_UNITS.lastIndex) {
        scaled /= 1024
        unit++
    }
    // Like the system's short format: one decimal for small numbers, none from 10 on.
    val number = NumberFormat.getNumberInstance().apply { maximumFractionDigits = if (scaled < 10) 1 else 0 }.format(scaled)
    return context.getString(BINARY_UNITS[unit], number)
}

/** [formatSize] that redraws when the unit setting changes. */
@Composable
fun formatSize(bytes: Long): String = formatSize(LocalContext.current, bytes, LocalDisplaySettings.current.binarySizes)

private val BINARY_UNITS = intArrayOf(R.string.size_bytes, R.string.size_kib, R.string.size_mib, R.string.size_gib, R.string.size_tib, R.string.size_pib)

fun formatDate(context: Context, epochMillis: Long): String =
    if (epochMillis <= 0) "" else DateUtils.formatDateTime(
        context,
        epochMillis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_NUMERIC_DATE,
    )
