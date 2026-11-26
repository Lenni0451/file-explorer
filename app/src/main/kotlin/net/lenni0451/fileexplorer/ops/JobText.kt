package net.lenni0451.fileexplorer.ops

import android.content.Context
import android.text.format.DateUtils
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.vfs.VfsPath

/** Human readable texts for a job, shared by the operations panel and the notifications. */
object JobText {
    fun itemCount(request: OperationRequest): Int = when (request) {
        is OperationRequest.Copy -> request.sources.size
        is OperationRequest.Move -> request.sources.size
        is OperationRequest.Delete -> request.targets.size
        is OperationRequest.Trash -> request.targets.size
        is OperationRequest.Restore -> request.records.size
        is OperationRequest.PurgeTrash -> request.records.size
        is OperationRequest.Extract -> 1
        is OperationRequest.Compress -> request.sources.size
        is OperationRequest.Import -> request.items.size
    }

    /** "Copying 3 items" while running, "Copied 3 items" when done. */
    fun title(context: Context, job: JobInfo): String {
        val n = itemCount(job.request)
        val done = job.status == JobStatus.COMPLETED
        (job.request as? OperationRequest.Extract)?.let {
            return context.getString(if (done) R.string.ops_extract_done else R.string.ops_extract, it.archive.name)
        }
        val res = when (job.request) {
            is OperationRequest.Copy -> if (done) R.plurals.ops_copy_done else R.plurals.ops_copy
            is OperationRequest.Move -> if (done) R.plurals.ops_move_done else R.plurals.ops_move
            is OperationRequest.Delete -> if (done) R.plurals.ops_delete_done else R.plurals.ops_delete
            is OperationRequest.Trash -> if (done) R.plurals.ops_trash_done else R.plurals.ops_trash
            is OperationRequest.Restore -> if (done) R.plurals.ops_restore_done else R.plurals.ops_restore
            is OperationRequest.PurgeTrash -> if (done) R.plurals.ops_purge_done else R.plurals.ops_purge
            is OperationRequest.Compress -> if (done) R.plurals.ops_compress_done else R.plurals.ops_compress
            is OperationRequest.Import -> if (done) R.plurals.ops_import_done else R.plurals.ops_import
            is OperationRequest.Extract -> error("handled above")
        }
        return context.resources.getQuantityString(res, n, n)
    }

    /**
     * Destination folder name for copy/move, else null. [labelFor] names folders whose own name isn't meant to be
     * shown, like a USB drive's root ("7180-AB37").
     */
    fun destination(job: JobInfo, labelFor: (VfsPath) -> String? = { null }): String? {
        val folder = when (val r = job.request) {
            is OperationRequest.Copy -> r.destination
            is OperationRequest.Move -> r.destination
            is OperationRequest.Extract -> r.destination
            is OperationRequest.Import -> r.destination
            is OperationRequest.Compress -> return r.target.name
            else -> return null
        }
        return labelFor(folder) ?: folder.name.ifEmpty { folder.path }
    }

    /** One line of a job's error list. */
    fun errorText(context: Context, error: JobError): String = when (val reason = error.reason) {
        is JobErrorReason.NotEnoughSpace ->
            context.getString(R.string.ops_error_no_space, formatSize(context, reason.needed), formatSize(context, reason.available))
        is JobErrorReason.FileTooLarge ->
            context.getString(R.string.ops_error_file_too_large, error.path.name)
        null -> "${error.path.name}: ${error.message}"
    }

    /** Status/progress line: "12 MB of 40 MB · 3.2 MB/s · 00:10 left", "Paused", "3 errors", ... */
    fun detail(context: Context, job: JobInfo): String {
        val res = context.resources
        return when (job.status) {
            JobStatus.QUEUED -> context.getString(R.string.ops_status_queued)
            JobStatus.SCANNING -> context.getString(R.string.ops_status_scanning)
            JobStatus.PAUSED -> context.getString(R.string.ops_status_paused) + progress(context, job)?.let { " · $it" }.orEmpty()
            JobStatus.WAITING -> context.getString(R.string.ops_status_waiting)
            JobStatus.CANCELLED -> context.getString(R.string.ops_status_cancelled)
            JobStatus.FAILED -> job.errors.firstOrNull { it.reason != null }?.let { errorText(context, it) }
                ?: res.getQuantityString(R.plurals.ops_status_errors, job.errors.size, job.errors.size)
            JobStatus.COMPLETED -> if (job.skipped > 0) {
                res.getQuantityString(R.plurals.ops_status_skipped, job.skipped, job.skipped)
            } else {
                context.getString(R.string.ops_status_done)
            }
            JobStatus.RUNNING -> listOfNotNull(
                progress(context, job),
                job.bytesPerSecond.takeIf { it > 0 && job.bytesTotal > 0 }
                    ?.let { context.getString(R.string.ops_speed, formatSize(context, it)) },
                job.etaSeconds?.takeIf { job.bytesPerSecond > 0 }
                    ?.let { context.getString(R.string.ops_eta, DateUtils.formatElapsedTime(it)) },
            ).joinToString(" · ")
        }
    }

    private fun progress(context: Context, job: JobInfo): String? = when {
        job.bytesTotal > 0 -> context.getString(
            R.string.ops_progress_bytes,
            formatSize(context, job.bytesDone),
            formatSize(context, job.bytesTotal),
        )
        job.filesTotal > 0 -> context.resources.getQuantityString(
            R.plurals.ops_progress_items,
            job.filesTotal,
            job.filesDone.coerceAtMost(job.filesTotal),
            job.filesTotal,
        )
        else -> null
    }
}
