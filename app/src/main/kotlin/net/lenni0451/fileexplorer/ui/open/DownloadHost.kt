package net.lenni0451.fileexplorer.ui.open

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.ui.common.formatSize
import javax.inject.Inject

@HiltViewModel
class DownloadViewModel @Inject constructor(val copies: LocalCopies) : ViewModel()

/** Progress of files fetched for opening (from network shares), and results of uploading edits back. */
@Composable
fun DownloadHost(viewModel: DownloadViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val download by viewModel.copies.download.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {
        viewModel.copies.uploads.collect { event ->
            val text = when (event) {
                is LocalCopies.UploadEvent.Uploaded -> resources.getString(R.string.remote_upload_done, event.name)
                is LocalCopies.UploadEvent.Failed -> resources.getString(R.string.remote_upload_failed, event.name, event.reason)
            }
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }
    val current = download ?: return
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.remote_downloading)) },
        text = {
            Column {
                Text(current.name, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                if (current.total > 0) {
                    LinearProgressIndicator(progress = { (current.done.toFloat() / current.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    if (current.total > 0) "${formatSize(context, current.done)} / ${formatSize(context, current.total)}"
                    else formatSize(context, current.done),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = current.cancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}
