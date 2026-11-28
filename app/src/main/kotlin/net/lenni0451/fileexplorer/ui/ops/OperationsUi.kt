package net.lenni0451.fileexplorer.ui.ops

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.ops.ConflictAction
import net.lenni0451.fileexplorer.ops.JobInfo
import net.lenni0451.fileexplorer.ops.JobStatus
import net.lenni0451.fileexplorer.ops.JobText

/**
 * Small progress button for a screen's floating-action-button slot (stays above bottom bars). Shows overall
 * progress while jobs run, then a check (or error) mark until finished jobs are cleared.
 */
@Composable
fun OperationsIndicator(viewModel: OperationsViewModel = hiltViewModel()) {
    val allJobs by viewModel.jobs.collectAsStateWithLifecycle()
    // Instant jobs (trash, quick moves) don't flash the button: it would pop in and out and push snackbars
    // around. Finished jobs only stay visible if they failed or took noticeably long.
    val jobs = allJobs.filter { job ->
        job.isActive || job.errors.isNotEmpty() || (job.finishedAt ?: 0) - job.createdAt >= NOTABLE_JOB_MILLIS
    }
    // Appear only once something has been going on for a moment, so instant jobs never show up at all.
    val hasJobs = jobs.isNotEmpty()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(hasJobs) {
        if (hasJobs) delay(APPEAR_DELAY_MILLIS)
        visible = hasJobs
    }
    AnimatedVisibility(visible = visible && hasJobs, enter = scaleIn(), exit = scaleOut()) {
        val active = jobs.filter { it.isActive }
        val label = stringResource(R.string.ops_indicator)
        FloatingActionButton(onClick = viewModel::showPanel, modifier = Modifier.semantics { contentDescription = label }) {
            Box(contentAlignment = Alignment.Center) {
                when {
                    active.isNotEmpty() -> {
                        val total = active.sumOf { it.bytesTotal }
                        val fraction = if (total > 0) active.sumOf { it.bytesDone }.toFloat() / total else active.map { it.fraction }.average().toFloat()
                        val indeterminate = active.all { it.status == JobStatus.QUEUED || it.status == JobStatus.SCANNING }
                        if (indeterminate) {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                        } else {
                            CircularProgressIndicator(progress = { fraction }, modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                        }
                        Text(active.size.toString(), style = MaterialTheme.typography.labelMedium)
                    }
                    jobs.any { it.errors.isNotEmpty() } ->
                        Icon(Icons.Outlined.ErrorOutline, contentDescription = stringResource(R.string.ops_indicator), tint = MaterialTheme.colorScheme.error)
                    else -> Icon(Icons.Outlined.Done, contentDescription = stringResource(R.string.ops_indicator))
                }
            }
        }
    }
}

/** App-wide pieces: the operations panel, conflict questions and the notification permission request. */
@Composable
fun OperationsHost(viewModel: OperationsViewModel = hiltViewModel()) {
    val jobs by viewModel.jobs.collectAsStateWithLifecycle()
    val panelVisible by viewModel.panelVisible.collectAsStateWithLifecycle()
    val volumeLabels by viewModel.volumeLabels.collectAsStateWithLifecycle()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
        LaunchedEffect(viewModel) {
            viewModel.notificationPermissionRequests.collect { launcher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    if (panelVisible) {
        OperationsPanel(
            jobs = jobs,
            onDismiss = viewModel::hidePanel,
            onPause = viewModel::pause,
            onResume = viewModel::resume,
            onCancel = viewModel::cancel,
            onRemove = viewModel::dismiss,
            onClearFinished = viewModel::clearFinished,
            labelFor = { viewModel.labelFor(it, volumeLabels) },
        )
    }

    jobs.firstOrNull { it.status == JobStatus.WAITING && it.conflict != null }?.let { job ->
        ConflictDialog(
            job = job,
            onResolve = { action, all -> viewModel.resolveConflict(job.id, action, all) },
            onCancelOperation = { viewModel.cancel(job.id) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperationsPanel(
    jobs: List<JobInfo>,
    onDismiss: () -> Unit,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    onClearFinished: () -> Unit,
    labelFor: (VfsPath) -> String?,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.ops_panel_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (jobs.any { !it.isActive }) {
                TextButton(onClick = onClearFinished) { Text(stringResource(R.string.ops_clear_finished)) }
            }
        }
        if (jobs.isEmpty()) {
            Text(
                stringResource(R.string.ops_no_operations),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(jobs.asReversed(), key = { it.id }) { job ->
                JobCard(job, onPause, onResume, onCancel, onRemove, labelFor)
            }
        }
    }
}

@Composable
private fun JobCard(
    job: JobInfo,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onRemove: (Long) -> Unit,
    labelFor: (VfsPath) -> String?,
) {
    val context = LocalContext.current
    var showErrors by rememberSaveable(job.id) { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (job.status == JobStatus.FAILED) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(JobText.title(context, job), style = MaterialTheme.typography.titleSmall)
                    JobText.destination(job, labelFor)?.let {
                        Text(
                            stringResource(R.string.ops_to_folder, it),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                    }
                }
                if (job.isActive) {
                    if (job.status == JobStatus.PAUSED) {
                        IconButton(onClick = { onResume(job.id) }) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = stringResource(R.string.action_resume))
                        }
                    } else if (job.status != JobStatus.WAITING) {
                        IconButton(onClick = { onPause(job.id) }) {
                            Icon(Icons.Outlined.Pause, contentDescription = stringResource(R.string.action_pause))
                        }
                    }
                    IconButton(onClick = { onCancel(job.id) }) {
                        Icon(Icons.Outlined.Stop, contentDescription = stringResource(R.string.action_cancel))
                    }
                } else {
                    IconButton(onClick = { onRemove(job.id) }) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_dismiss))
                    }
                }
            }
            if (job.isActive) {
                Spacer(Modifier.height(8.dp))
                val indeterminate = job.status == JobStatus.QUEUED || job.status == JobStatus.SCANNING
                if (indeterminate) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(end = 12.dp))
                } else {
                    LinearProgressIndicator(progress = { job.fraction }, modifier = Modifier.fillMaxWidth().padding(end = 12.dp), drawStopIndicator = {})
                }
                job.currentName?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                JobText.detail(context, job),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (job.errors.isNotEmpty()) Modifier.clickable { showErrors = !showErrors } else Modifier,
            )
            if (showErrors) {
                job.errors.take(MAX_SHOWN_ERRORS).forEach { error ->
                    Text(
                        JobText.errorText(context, error),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp, end = 12.dp),
                    )
                }
            }
        }
    }
}

private const val MAX_SHOWN_ERRORS = 20
private const val NOTABLE_JOB_MILLIS = 2_000L
private const val APPEAR_DELAY_MILLIS = 400L

@Composable
private fun ConflictDialog(
    job: JobInfo,
    onResolve: (ConflictAction, Boolean) -> Unit,
    onCancelOperation: () -> Unit,
) {
    val conflict = job.conflict ?: return
    var applyToAll by rememberSaveable(job.id) { mutableStateOf(false) }
    val folder = conflict.target.parent?.name?.ifEmpty { "/" } ?: "/"
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.conflict_title)) },
        text = {
            Column {
                Text(
                    stringResource(
                        if (conflict.targetIsDirectory) R.string.conflict_folder_message else R.string.conflict_message,
                        conflict.target.name,
                        folder,
                    ),
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { applyToAll = !applyToAll },
                ) {
                    Checkbox(checked = applyToAll, onCheckedChange = { applyToAll = it })
                    Text(stringResource(R.string.conflict_apply_all))
                }
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(onClick = { onResolve(ConflictAction.OVERWRITE, applyToAll) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.conflict_replace))
                    }
                    FilledTonalButton(onClick = { onResolve(ConflictAction.KEEP_BOTH, applyToAll) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.conflict_keep_both))
                    }
                    OutlinedButton(onClick = { onResolve(ConflictAction.SKIP, applyToAll) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.conflict_skip))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onCancelOperation) { Text(stringResource(R.string.conflict_cancel_operation)) }
        },
    )
}
