package net.lenni0451.fileexplorer.ui.common

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter

fun formatSize(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes.coerceAtLeast(0))

fun formatDate(context: Context, epochMillis: Long): String =
    if (epochMillis <= 0) "" else DateUtils.formatDateTime(
        context,
        epochMillis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_NUMERIC_DATE,
    )
