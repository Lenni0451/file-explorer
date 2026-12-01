package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.util.concurrent.atomic.AtomicLong

/**
 * Runs file operations as background jobs. Jobs touching the same file system run one after another,
 * jobs on different file systems run in parallel. A job working inside an archive also waits for jobs that touch
 * the archive file itself. The UI only observes [jobs] and calls the control
 * functions; nothing here depends on Android.
 */
class OperationEngine(
    private val registry: VfsRegistry,
    private val trash: TrashStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _jobs = MutableStateFlow<List<JobInfo>>(emptyList())
    val jobs: StateFlow<List<JobInfo>> = _jobs.asStateFlow()

    private val _changes = MutableSharedFlow<Set<net.lenni0451.fileexplorer.vfs.VfsPath>>(extraBufferCapacity = 64)

    /** Folders whose content changed because of a job; browsers showing them should reload. */
    val changes: SharedFlow<Set<net.lenni0451.fileexplorer.vfs.VfsPath>> = _changes.asSharedFlow()

    /** Reports [folders] as changed by something outside of a job (e.g. an editor saved a file in them). */
    fun notifyChanged(folders: Set<net.lenni0451.fileexplorer.vfs.VfsPath>) {
        _changes.tryEmit(folders)
    }

    private val nextId = AtomicLong(1)
    private val controls = mutableMapOf<Long, JobControl>()
    private val fsLocks = mutableMapOf<String, Mutex>()
    private val claims = MutableStateFlow<List<PathClaim>>(emptyList())

    fun enqueue(request: OperationRequest, policy: ConflictPolicy = ConflictPolicy.ASK): Long {
        val id = nextId.getAndIncrement()
        val control = JobControl(id, policy)
        val info = JobInfo(id = id, request = request, createdAt = clock())
        // A collector may cancel as soon as the job is published, before its coroutine gets dispatched.
        val job = scope.launch(start = CoroutineStart.LAZY) { run(control, request) }
        control.job = job
        synchronized(controls) { controls[id] = control }
        _jobs.update { it + info }
        job.invokeOnCompletion { cause ->
            // Cancellation before dispatch never enters run's cancellation handler.
            if (cause is CancellationException) {
                updateJob(id) {
                    if (it.isActive) it.copy(status = JobStatus.CANCELLED, finishedAt = clock(), conflict = null) else it
                }
            }
            synchronized(controls) { controls.remove(id) }
        }
        job.start()
        return id
    }

    fun cancel(id: Long) {
        val control = synchronized(controls) { controls[id] } ?: return
        control.job?.cancel()
        // A job waiting on a conflict or pause must wake up to notice the cancellation.
        control.pendingConflict?.cancel()
    }

    /**
     * Pauses at the next checkpoint (between chunks of at most [Operations.BUFFER_SIZE]). A job that hasn't
     * started yet stays queued without holding up other jobs until it is resumed.
     */
    fun pause(id: Long) {
        val control = synchronized(controls) { controls[id] } ?: return
        control.paused.value = true
        if (!control.started) updateJob(id) { if (it.status == JobStatus.QUEUED) it.copy(status = JobStatus.PAUSED) else it }
    }

    fun resume(id: Long) {
        val control = synchronized(controls) { controls[id] } ?: return
        control.paused.value = false
        if (!control.started) updateJob(id) { if (it.status == JobStatus.PAUSED) it.copy(status = JobStatus.QUEUED) else it }
    }

    fun pauseAll() = _jobs.value.filter { it.isActive }.forEach { pause(it.id) }

    fun resumeAll() = _jobs.value.filter { it.status == JobStatus.PAUSED }.forEach { resume(it.id) }

    fun resolveConflict(id: Long, action: ConflictAction, applyToAll: Boolean) {
        val control = synchronized(controls) { controls[id] } ?: return
        if (applyToAll) control.applyToAll = action
        control.pendingConflict?.complete(action)
    }

    /** Removes a finished job from the list. */
    fun dismiss(id: Long) {
        _jobs.update { list -> list.filterNot { it.id == id && !it.isActive } }
    }

    fun clearFinished() {
        _jobs.update { list -> list.filter { it.isActive } }
    }

    // --- Execution ---

    private suspend fun run(control: JobControl, request: OperationRequest) {
        val ctx = JobContext(control, this::updateJob, clock, registry, trash) { _changes.tryEmit(it) }
        try {
            val keys = lockKeys(request)
            val claim = PathClaim.of(request)
            while (true) {
                // Paused before it started: don't take the file systems away from other jobs meanwhile.
                control.paused.first { !it }
                // The claim comes first: a job waiting for an archive file holds no file system meanwhile.
                val ran = withClaim(claim) {
                    withLocks(keys) {
                        // Paused while it waited: give everything back and wait again.
                        if (control.paused.value) return@withLocks false
                        control.started = true
                        updateJob(control.id) { it.copy(status = JobStatus.SCANNING) }
                        Operations.execute(ctx, request)
                        true
                    }
                }
                if (ran) break
            }
            ctx.flushChanges()
            updateJob(control.id) {
                it.copy(
                    status = if (it.errors.isEmpty()) JobStatus.COMPLETED else JobStatus.FAILED,
                    finishedAt = clock(),
                    conflict = null,
                    currentName = null,
                )
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                ctx.flushChanges()
                updateJob(control.id) { it.copy(status = JobStatus.CANCELLED, finishedAt = clock(), conflict = null) }
            }
        } catch (e: Throwable) {
            ctx.flushChanges()
            updateJob(control.id) {
                it.copy(
                    status = JobStatus.FAILED,
                    finishedAt = clock(),
                    conflict = null,
                    errors = it.errors + when (e) {
                        is VfsException.NotEnoughSpace ->
                            JobError(e.path, e.message.orEmpty(), JobErrorReason.NotEnoughSpace(e.needed, e.available))
                        is VfsException.FileTooLarge ->
                            JobError(e.path, e.message.orEmpty(), JobErrorReason.FileTooLarge(e.size, e.limit))
                        else -> JobError(it.request.firstPath(), e.message ?: e.javaClass.simpleName)
                    },
                )
            }
        }
    }

    private fun lockKeys(request: OperationRequest): List<String> {
        val paths = when (request) {
            is OperationRequest.Copy -> request.sources + request.destination
            is OperationRequest.Move -> request.sources + request.destination
            is OperationRequest.Delete -> request.targets
            is OperationRequest.Trash -> request.targets
            is OperationRequest.Restore -> request.records.flatMap { listOf(it.trashPath, it.originalPath) }
            is OperationRequest.PurgeTrash -> request.records.map { it.trashPath }
            is OperationRequest.Extract -> listOf(request.archive, request.destination)
            is OperationRequest.Compress -> request.sources + request.target
            is OperationRequest.Import -> request.items.map { it.source } + request.destination
        }
        return paths.map { "${it.scheme}://${it.authority}" }.distinct().sorted()
    }

    /**
     * An archive view and the archive file are different file systems with different locks. This keeps a job
     * working inside an archive apart from jobs that move, delete or overwrite that file, and only from those.
     */
    private suspend fun <T> withClaim(claim: PathClaim, block: suspend () -> T): T {
        while (true) {
            val active = claims.value
            if (active.any { it.conflictsWith(claim) }) {
                claims.first { list -> list.none { it.conflictsWith(claim) } }
            } else if (claims.compareAndSet(active, active + claim)) {
                break
            }
        }
        try {
            return block()
        } finally {
            claims.update { it - claim }
        }
    }

    /** Acquires one lock per file system in a fixed order (no deadlocks between jobs). */
    private suspend fun <T> withLocks(keys: List<String>, block: suspend () -> T): T {
        val locks = synchronized(fsLocks) { keys.map { fsLocks.getOrPut(it) { Mutex() } } }
        var acquired = 0
        try {
            for (lock in locks) {
                lock.lock()
                acquired++
            }
            return block()
        } finally {
            for (index in acquired - 1 downTo 0) locks[index].unlock()
        }
    }

    private fun updateJob(id: Long, transform: (JobInfo) -> JobInfo) {
        _jobs.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }
}

/** Mutable per-job control state shared between the engine API and the running job. */
internal class JobControl(val id: Long, val policy: ConflictPolicy) {
    var job: Job? = null
    val paused = MutableStateFlow(false)
    @Volatile var started = false
    @Volatile var applyToAll: ConflictAction? = null
    @Volatile var pendingConflict: CompletableDeferred<ConflictAction>? = null
}

/** What a running operation can do: report progress, ask about conflicts, honour pause/cancel. */
internal class JobContext(
    private val control: JobControl,
    private val update: (Long, (JobInfo) -> JobInfo) -> Unit,
    private val clock: () -> Long,
    val registry: VfsRegistry,
    val trash: TrashStore,
    private val emitChanges: (Set<net.lenni0451.fileexplorer.vfs.VfsPath>) -> Unit,
) {
    private var bytesDone = 0L
    private var filesDone = 0
    private var skipped = 0
    private var lastPublish = 0L
    private var speedWindowStart = clock()
    private var speedWindowBytes = 0L
    private var bytesPerSecond = 0L
    // Kept across pauses and conflict questions (they reset only the window): the speed is the same afterwards.
    private val averageRate = RateEstimator()
    private val pendingChanges = mutableSetOf<net.lenni0451.fileexplorer.vfs.VfsPath>()

    fun setTotals(files: Int, bytes: Long) = update(control.id) {
        it.copy(status = JobStatus.RUNNING, filesTotal = files, bytesTotal = bytes)
    }

    fun current(name: String?) = update(control.id) { it.copy(currentName = name) }

    fun addBytes(count: Long) {
        bytesDone += count
        speedWindowBytes += count
        publish(force = false)
    }

    /** Takes back progress of a file that failed, without it counting as negative speed. */
    fun discardBytes(count: Long) {
        bytesDone -= count
        speedWindowBytes = (speedWindowBytes - count).coerceAtLeast(0)
    }

    /** One file (or folder) finished; [bytes] that were not reported via [addBytes] (e.g. instant moves). */
    fun fileDone(bytes: Long = 0) {
        filesDone++
        bytesDone += bytes
        publish(force = false)
    }

    /** [count] items finished in one step (e.g. a whole folder deleted at once). */
    fun filesDone(count: Int) {
        filesDone += count
        publish(force = false)
    }

    fun skip(files: Int, bytes: Long) {
        skipped += files
        filesDone += files
        bytesDone += bytes
        publish(force = true)
    }

    fun error(path: net.lenni0451.fileexplorer.vfs.VfsPath, message: String) {
        publish(force = true)
        update(control.id) { it.copy(errors = it.errors + JobError(path, message)) }
    }

    fun changed(vararg folders: net.lenni0451.fileexplorer.vfs.VfsPath?) {
        folders.filterNotNullTo(pendingChanges)
    }

    fun flushChanges() {
        if (pendingChanges.isNotEmpty()) {
            emitChanges(pendingChanges.toSet())
            pendingChanges.clear()
        }
    }

    /** Called between chunks: suspends while paused and throws if cancelled. */
    suspend fun checkpoint() {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (control.paused.value) {
            publish(force = true)
            var before = JobStatus.RUNNING
            update(control.id) {
                before = it.status.takeIf { s -> s == JobStatus.SCANNING } ?: JobStatus.RUNNING
                it.copy(status = JobStatus.PAUSED, bytesPerSecond = 0)
            }
            control.paused.first { !it }
            speedWindowStart = clock()
            speedWindowBytes = 0
            update(control.id) { it.copy(status = before) }
        }
    }

    suspend fun resolve(conflict: Conflict): ConflictAction {
        when (control.policy) {
            ConflictPolicy.SKIP -> return ConflictAction.SKIP
            ConflictPolicy.OVERWRITE -> return ConflictAction.OVERWRITE
            ConflictPolicy.KEEP_BOTH -> return ConflictAction.KEEP_BOTH
            ConflictPolicy.ASK -> Unit
        }
        control.applyToAll?.let { return it }
        val deferred = CompletableDeferred<ConflictAction>()
        control.pendingConflict = deferred
        publish(force = true)
        update(control.id) { it.copy(status = JobStatus.WAITING, conflict = conflict, bytesPerSecond = 0) }
        try {
            return deferred.await()
        } finally {
            control.pendingConflict = null
            speedWindowStart = clock()
            speedWindowBytes = 0
            update(control.id) { it.copy(status = JobStatus.RUNNING, conflict = null) }
        }
    }

    private fun publish(force: Boolean) {
        val now = clock()
        if (!force && now - lastPublish < PUBLISH_INTERVAL_MS) return
        lastPublish = now
        val window = now - speedWindowStart
        if (window >= SPEED_WINDOW_MS) {
            bytesPerSecond = speedWindowBytes * 1000 / window
            averageRate.add(speedWindowBytes, window)
            speedWindowStart = now
            speedWindowBytes = 0
        }
        val bytes = bytesDone
        val files = filesDone
        val skip = skipped
        val speed = bytesPerSecond
        val average = averageRate.bytesPerSecond.toLong()
        update(control.id) {
            it.copy(bytesDone = bytes, filesDone = files, skipped = skip, bytesPerSecond = speed, averageBytesPerSecond = average)
        }
    }

    fun finishProgress() = publish(force = true)

    private companion object {
        const val PUBLISH_INTERVAL_MS = 100L
        const val SPEED_WINDOW_MS = 1000L
    }
}

private fun OperationRequest.firstPath() = when (this) {
    is OperationRequest.Copy -> sources.first()
    is OperationRequest.Move -> sources.first()
    is OperationRequest.Delete -> targets.first()
    is OperationRequest.Trash -> targets.first()
    is OperationRequest.Restore -> records.first().originalPath
    is OperationRequest.PurgeTrash -> records.first().trashPath
    is OperationRequest.Extract -> archive
    is OperationRequest.Compress -> sources.first()
    is OperationRequest.Import -> items.first().source
}
