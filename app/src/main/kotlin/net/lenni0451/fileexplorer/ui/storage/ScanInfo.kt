package net.lenni0451.fileexplorer.ui.storage

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.ScanState

/** "just now", "5 minutes ago", ...; refreshed while shown. */
@Composable
internal fun scanAge(at: Long): String {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(15_000)
            value = System.currentTimeMillis()
        }
    }
    // The app's own strings: the system's relative times follow the phone's language, not the app's.
    val age = (now - at).coerceAtLeast(0)
    return when {
        age < DateUtils.MINUTE_IN_MILLIS -> stringResource(R.string.storage_just_now)
        age < DateUtils.HOUR_IN_MILLIS -> (age / DateUtils.MINUTE_IN_MILLIS).toInt().let { pluralStringResource(R.plurals.storage_minutes_ago, it, it) }
        age < DateUtils.DAY_IN_MILLIS -> (age / DateUtils.HOUR_IN_MILLIS).toInt().let { pluralStringResource(R.plurals.storage_hours_ago, it, it) }
        else -> (age / DateUtils.DAY_IN_MILLIS).toInt().let { pluralStringResource(R.plurals.storage_days_ago, it, it) }
    }
}

/**
 * When the shown results were scanned, since a kept scan is reused: whatever changed afterwards is missing. If
 * the app itself changed something in the location since then, a clear warning with a way to scan again.
 */
@Composable
internal fun ScanInfo(scan: ScanState.Done, onRescan: () -> Unit) {
    if (scan.outdated) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.WarningAmber, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.storage_outdated, scanAge(scan.tree.scannedAt)), style = MaterialTheme.typography.bodyMedium)
                }
                TextButton(
                    onClick = onRescan,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer),
                    modifier = Modifier.align(Alignment.End),
                ) { Text(stringResource(R.string.storage_rescan)) }
            }
        }
    } else {
        // Scanning again is in the top bar; only the warning above repeats it, as its way out.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.History, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.storage_scanned_at, scanAge(scan.tree.scannedAt)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
