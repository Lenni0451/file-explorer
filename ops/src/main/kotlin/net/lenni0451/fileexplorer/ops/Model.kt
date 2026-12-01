package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.core.model.CompressFormat
import net.lenni0451.fileexplorer.core.model.CompressLevel
import net.lenni0451.fileexplorer.vfs.VfsPath

/** What the user asked for. Each request becomes one job. */
sealed interface OperationRequest {
    data class Copy(val sources: List<VfsPath>, val destination: VfsPath) : OperationRequest
    data class Move(val sources: List<VfsPath>, val destination: VfsPath) : OperationRequest
    data class Delete(val targets: List<VfsPath>) : OperationRequest

    /** Move to the recycle bin of the item's volume. */
    data class Trash(val targets: List<VfsPath>) : OperationRequest
    data class Restore(val records: List<TrashRecord>) : OperationRequest

    /** Permanently delete items from the recycle bin. */
    data class PurgeTrash(val records: List<TrashRecord>) : OperationRequest

    /** Extracts all of [archive] into [destination], inside a new folder named after the archive if [intoFolder]. */
    data class Extract(val archive: VfsPath, val destination: VfsPath, val intoFolder: Boolean) : OperationRequest

    /** Copies files shared from other apps into [destination], under the names they were shared with. */
    data class Import(val items: List<ImportItem>, val destination: VfsPath) : OperationRequest

    /** Packs [sources] into the archive [target]; zip files are AES-256 encrypted if a [password] is given. */
    class Compress(
        val sources: List<VfsPath>,
        val target: VfsPath,
        val password: String? = null,
        val format: CompressFormat = CompressFormat.ZIP,
        val level: CompressLevel = CompressLevel.NORMAL,
    ) : OperationRequest {
        init {
            require(password == null || format.supportsPassword) { "$format archives can't have a password" }
        }

        // Not a data class: the password must never show up in toString() (logs, crash reports).
        override fun toString(): String =
            "Compress(sources=$sources, target=$target, format=$format, level=$level, encrypted=${password != null})"
    }
}

/** A file from outside (e.g. a content:// URI) and the name it gets in the destination. */
data class ImportItem(val source: VfsPath, val name: String)

enum class JobStatus {
    QUEUED,
    SCANNING,
    RUNNING,
    PAUSED,

    /** Waiting for the user to resolve a [Conflict]. */
    WAITING,
    COMPLETED,
    FAILED,
    CANCELLED,
    ;

    val isActive: Boolean get() = this != COMPLETED && this != FAILED && this != CANCELLED
}

enum class ConflictAction { SKIP, OVERWRITE, KEEP_BOTH }

/** What happens when a target already exists; [ASK] asks the user per conflict (with "apply to all"). */
enum class ConflictPolicy { ASK, SKIP, OVERWRITE, KEEP_BOTH }

data class Conflict(val source: VfsPath, val target: VfsPath, val targetIsDirectory: Boolean)

data class JobError(val path: VfsPath, val message: String, val reason: JobErrorReason? = null)

/** Errors the UI explains in its own words; the job stopped before writing anything. */
sealed interface JobErrorReason {
    data class NotEnoughSpace(val needed: Long, val available: Long) : JobErrorReason

    /** [JobError.path] is bigger than the destination can store per file (FAT32). */
    data class FileTooLarge(val size: Long, val limit: Long) : JobErrorReason
}

/** Immutable snapshot of one job, published through [OperationEngine.jobs]. */
data class JobInfo(
    val id: Long,
    val request: OperationRequest,
    val status: JobStatus = JobStatus.QUEUED,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val filesDone: Int = 0,
    val filesTotal: Int = 0,
    val currentName: String? = null,
    /** The speed of the last second, as shown. */
    val bytesPerSecond: Long = 0,
    /** The speed over the last several seconds (see [RateEstimator]), for [etaSeconds]. */
    val averageBytesPerSecond: Long = 0,
    val createdAt: Long,
    val finishedAt: Long? = null,
    val skipped: Int = 0,
    val errors: List<JobError> = emptyList(),
    val conflict: Conflict? = null,
) {
    val isActive: Boolean get() = status.isActive

    /** Overall progress in 0..1, by bytes when sizes are known, otherwise by file count. */
    val fraction: Float
        get() = when {
            status == JobStatus.COMPLETED -> 1f
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            filesTotal > 0 -> (filesDone.toFloat() / filesTotal).coerceIn(0f, 1f)
            else -> 0f
        }

    /** Estimated remaining time in seconds, or null if unknown. */
    val etaSeconds: Long?
        get() = if (averageBytesPerSecond > 0 && bytesTotal > bytesDone) (bytesTotal - bytesDone) / averageBytesPerSecond else null
}

/** An item in the recycle bin. */
data class TrashRecord(
    val id: String,
    val originalPath: VfsPath,
    val trashPath: VfsPath,
    val isDirectory: Boolean,
    val size: Long,
    val deletedAt: Long,
    /** The durable move intent exists, but its payload has not been confirmed yet. */
    val pending: Boolean = false,
) {
    val name: String get() = originalPath.name
}

/** Storage for recycle bin metadata, plus where trashed items of a location go. */
interface TrashStore {
    /** The recycle bin folder for items at [path], or null if that location has no recycle bin (e.g. remote). */
    suspend fun trashDirFor(path: VfsPath): VfsPath?
    suspend fun add(record: TrashRecord)
    suspend fun remove(ids: Collection<String>)
    /** Durable intents to reconcile after an interrupted move. */
    suspend fun pending(): List<TrashRecord>

    /** Updates an existing finalized record; never recreates one removed by restore or cleanup. */
    suspend fun updateSize(id: String, size: Long)
}
