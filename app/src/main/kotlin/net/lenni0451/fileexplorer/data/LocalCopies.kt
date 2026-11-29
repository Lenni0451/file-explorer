package net.lenni0451.fileexplorer.data

import android.content.Context
import android.os.FileObserver
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.db.ExternalEditDao
import net.lenni0451.fileexplorer.core.data.db.ExternalEditEntity
import net.lenni0451.fileexplorer.core.model.CacheSettings
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.toFile
import net.lenni0451.fileexplorer.vfs.remote.RemotePaths
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Local files for things that only exist inside other file systems (archive entries, files on network
 * shares): other apps and some viewers can only open real files. Copies of remote files are watched, and
 * changes other apps save into them are uploaded back.
 */
@Singleton
class LocalCopies @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registry: Provider<VfsRegistry>,
    @ApplicationScope private val scope: CoroutineScope,
    private val dao: ExternalEditDao,
) {
    /** A copy in progress; [cancel] stops it. */
    data class Download(val name: String, val done: Long, val total: Long, val cancel: () -> Unit)

    sealed interface UploadEvent {
        val name: String
        data class Uploaded(override val name: String) : UploadEvent
        data class Failed(override val name: String, val reason: String) : UploadEvent
    }

    private val dir = File(context.cacheDir, "copies")

    /**
     * Copies other apps may save into, apart from the ones that are only read. They can hold the only copy of an
     * edit, so the system must not clear them like a cache; and as they are other people's files from a server,
     * they stay out of the device's backups.
     */
    private val editDir = File(context.noBackupFilesDir, "external-edits")

    private val _download = MutableStateFlow<Download?>(null)
    val download: StateFlow<Download?> = _download.asStateFlow()

    private val _changes = MutableStateFlow(0L)

    /** Changes whenever a copy was made or used, so the cache cleanup can run. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    /** An edited copy whose original was changed or deleted on the server in the meantime. */
    data class Conflict(val copy: File, val source: VfsPath)

    enum class Resolution { KEEP_BOTH, OVERWRITE, DISCARD }

    private val _conflicts = MutableStateFlow<List<Conflict>>(emptyList())

    /** Conflicts the user has still to decide about. */
    val conflicts: StateFlow<List<Conflict>> = _conflicts.asStateFlow()

    private val _uploads = MutableSharedFlow<UploadEvent>(extraBufferCapacity = 8)
    val uploads: SharedFlow<UploadEvent> = _uploads.asSharedFlow()

    /** Per copy folder; kept referenced, observers stop when garbage collected. */
    private val watchers = HashMap<File, FileObserver>()

    /** What is known about an editable copy: where it belongs and what it held when the two last matched. */
    private data class Edit(val source: VfsPath, val baseline: ExternalEdits.Baseline)

    private val edits = ConcurrentHashMap<File, Edit>()

    /**
     * One lock per copy, for its content and its entry in [edits]. Never one for all of them: reading an archive
     * on a share needs a copy of the archive while the copy of the entry is being made.
     */
    private val locks = ConcurrentHashMap<File, Mutex>()

    /** One upload at a time per copy; separate from [locks], so that opening a file doesn't wait for its upload. */
    private val uploadLocks = ConcurrentHashMap<File, Mutex>()

    private fun lockFor(copy: File) = locks.getOrPut(copy) { Mutex() }

    /** The file itself for local paths, otherwise a cached copy (refreshed when the source changed). */
    suspend fun fileFor(path: VfsPath): File = copyOf(path, forEditing = false)

    private suspend fun copyOf(path: VfsPath, forEditing: Boolean): File {
        if (path.scheme == VfsPath.SCHEME_FILE) return path.toFile()
        return withContext(Dispatchers.IO) {
            if (forEditing) restored.await()
            val fs = registry.get().fileSystemFor(path)
            val entry = fs.stat(path)
            // One folder per source keeps the original file name, which matters to the apps opening it.
            val target = File(File(if (forEditing) editDir else dir, hash(path.toString())), path.name)
            var pending = false
            lockFor(target).withLock {
                val edit = edits[target]
                // An edit that hasn't reached the server yet must not be overwritten by a download.
                pending = edit != null && ExternalEdits.isEdited(target, edit.baseline)
                // After "keep both" the copy belongs to the second file, until the original is opened again.
                val fresh = target.isFile && (edit == null || edit.source == path) && entry != null && target.length() == entry.size &&
                    (entry.lastModified == 0L || target.lastModified() >= entry.lastModified)
                if (!fresh && !pending) download(fs, path, entry, target)
                if (forEditing) {
                    if (!pending && (!fresh || edit == null)) remember(target, path, ExternalEdits.baseline(target))
                    watch(target)
                }
                // The folder's time is when the copy was last used: the cache cleanup goes by it.
                target.parentFile?.setLastModified(System.currentTimeMillis())
            }
            if (pending) scheduleUpload(target)
            _changes.value++
            target
        }
    }

    private suspend fun download(fs: FileSystem, path: VfsPath, entry: FileEntry?, target: File) {
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, ".${target.name}.part")
        val job = currentCoroutineContext()[Job]
        val total = entry?.size ?: -1
        val cancel: () -> Unit = { job?.cancel() }
        try {
            fs.openRead(path).use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var done = 0L
                    var published = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (done - published >= PROGRESS_STEP) {
                            published = done
                            _download.value = Download(path.name, done, total, cancel)
                        }
                    }
                }
            }
            if (!temp.renameTo(target)) throw java.io.IOException("Could not cache ${path.name}")
            // Equal to the source's time, so the copy counts as fresh next time.
            if (entry != null && entry.lastModified > 0) target.setLastModified(entry.lastModified)
        } finally {
            temp.delete()
            // Another download may be the one shown by now.
            _download.update { if (it?.cancel === cancel) null else it }
        }
    }

    /** [entry], or an entry for its local copy. */
    suspend fun localEntry(entry: FileEntry): FileEntry {
        if (entry.path.scheme == VfsPath.SCHEME_FILE) return entry
        return entryFor(entry, fileFor(entry.path))
    }

    /** Like [localEntry], for an app that may save into the file: changes to a file on a share are uploaded. */
    suspend fun editableEntry(entry: FileEntry): FileEntry {
        if (!RemotePaths.isRemote(entry.path)) return localEntry(entry)
        return entryFor(entry, copyOf(entry.path, forEditing = true))
    }

    private fun entryFor(entry: FileEntry, file: File) =
        entry.copy(path = VfsPath.local(file.absolutePath), size = file.length(), lastModified = file.lastModified())

    /**
     * Uploads the copy whenever an app finishes writing to it. The folder is watched, not the file: replacing
     * the copy (after the source changed) would end a watch on the file itself.
     */
    private fun watch(copy: File) = synchronized(watchers) {
        val folder = copy.parentFile ?: return
        if (folder in watchers) return
        @Suppress("DEPRECATION") // The File constructor needs API 29.
        // MOVED_TO: some editors save into a temporary file and rename it over the original.
        val observer = object : FileObserver(folder.absolutePath, CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path != copy.name) return // e.g. our own download into the .part file
                scheduleUpload(copy)
            }
        }
        observer.startWatching()
        watchers[folder] = observer
    }

    private val pendingUploads = HashMap<File, Job>()

    private fun scheduleUpload(copy: File) = synchronized(pendingUploads) {
        pendingUploads[copy]?.cancel()
        pendingUploads[copy] = scope.launch { upload(copy) }
    }

    private suspend fun upload(copy: File) {
        // Editors often write in several steps; wait until it settles.
        delay(UPLOAD_DELAY_MILLIS)
        val job = currentCoroutineContext()[Job]
        synchronized(pendingUploads) {
            if (pendingUploads[copy] === job) pendingUploads.remove(copy)
        }
        // Later saves may cancel a debounce, but never an upload already using a stable snapshot.
        uploadLocks.getOrPut(copy) { Mutex() }.withLock {
            // Waits for a download into the copy, whose rename looks like a save to the watcher.
            val edit = lockFor(copy).withLock { edits[copy] } ?: return
            try {
                withContext(Dispatchers.IO) {
                    if (!copy.isFile || ExternalEdits.fingerprint(copy) == edit.baseline.fingerprint) return@withContext
                    val fs = registry.get().fileSystemFor(edit.source)
                    val version = ExternalEdits.upload(fs, edit.source, copy, edit.baseline.fingerprint)
                    uploaded(fs, copy, edit.source, version)
                    _uploads.tryEmit(UploadEvent.Uploaded(edit.source.name))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: ExternalEditConflict) {
                ask(Conflict(copy, edit.source))
            } catch (e: Exception) {
                _uploads.tryEmit(UploadEvent.Failed(edit.source.name, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun ask(conflict: Conflict) = _conflicts.update { open ->
        if (open.any { it.copy == conflict.copy }) open else open + conflict
    }

    /** Leaves [conflict] undecided; it comes up again with the next save or the next opening of the file. */
    fun postpone(conflict: Conflict) = _conflicts.update { it - conflict }

    fun resolve(conflict: Conflict, resolution: Resolution) {
        postpone(conflict)
        scope.launch(Dispatchers.IO) {
            val (copy, source) = conflict
            uploadLocks.getOrPut(copy) { Mutex() }.withLock {
                if (edits[copy] == null || !copy.isFile) return@withLock
                try {
                    val fs = registry.get().fileSystemFor(source)
                    when (resolution) {
                        Resolution.OVERWRITE -> {
                            uploaded(fs, copy, source, ExternalEdits.upload(fs, source, copy, expected = null))
                            _uploads.tryEmit(UploadEvent.Uploaded(source.name))
                        }

                        Resolution.KEEP_BOTH -> {
                            // The app still has the copy open, so further saves go to the second file.
                            val (second, version) = ExternalEdits.saveBeside(fs, source, copy) { editedName(source.name, it) }
                            uploaded(fs, copy, second, version)
                            _uploads.tryEmit(UploadEvent.Uploaded(second.name))
                        }

                        Resolution.DISCARD -> lockFor(copy).withLock {
                            val entry = fs.stat(source)
                            if (entry == null) {
                                copy.delete()
                                forget(copy)
                            } else {
                                download(fs, source, entry, copy)
                                remember(copy, source, ExternalEdits.baseline(copy))
                            }
                        }
                    }
                    _changes.value++
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uploads.tryEmit(UploadEvent.Failed(source.name, e.message ?: e.javaClass.simpleName))
                    ask(conflict)
                }
            }
        }
    }

    /** "notes.txt" -> "notes (edited).txt", then "notes (edited 2).txt". */
    private fun editedName(name: String, number: Int): String {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val renamed = if (number == 1) {
            context.getString(R.string.external_edited_name, base)
        } else {
            context.getString(R.string.external_edited_name_numbered, base, number)
        }
        return renamed + name.substring(dot)
    }

    /** Records that [source] now holds [version] of the copy. */
    private suspend fun uploaded(fs: FileSystem, copy: File, source: VfsPath, version: String) {
        val time = fs.stat(source)?.lastModified ?: 0L
        lockFor(copy).withLock {
            // The app may have saved again during the upload: then the copy stays different from the baseline.
            val baseline = if (ExternalEdits.fingerprint(copy) == version) {
                if (time > 0) copy.setLastModified(time)
                ExternalEdits.baseline(copy)
            } else {
                ExternalEdits.Baseline(version)
            }
            remember(copy, source, baseline)
        }
    }

    private suspend fun remember(copy: File, source: VfsPath, baseline: ExternalEdits.Baseline) {
        edits[copy] = Edit(source, baseline)
        dao.upsert(ExternalEditEntity(copy.absolutePath, source.toString(), baseline.fingerprint, baseline.size, baseline.modified))
    }

    private suspend fun forget(copy: File) {
        edits.remove(copy)
        dao.delete(copy.absolutePath)
    }

    /** Bytes the copies take up. */
    suspend fun usage(): Long = withContext(Dispatchers.IO) {
        restored.await()
        cached().sumOf { it.size }
    }

    /** Deletes the copies [CachePolicy] picks for [limits]. */
    suspend fun prune(limits: CacheSettings) = withContext(Dispatchers.IO) {
        restored.await()
        delete(CachePolicy.toDelete(cached(), limits, System.currentTimeMillis()))
    }

    /** Number of copies holding edits that haven't reached their server. */
    suspend fun unsavedEdits(): Int = withContext(Dispatchers.IO) {
        restored.await()
        cached().count { it.unsaved }
    }

    /**
     * Deletes every copy that isn't being transferred. Copies with edits that haven't been uploaded only go with
     * [includeUnsaved].
     */
    suspend fun clear(includeUnsaved: Boolean = false) = withContext(Dispatchers.IO) {
        restored.await()
        delete(cached().filterNot { it.busy || (it.unsaved && !includeUnsaved) })
    }

    private suspend fun cached(): List<CachedCopy> = listOf(dir, editDir)
        .flatMap { it.listFiles()?.toList().orEmpty() }
        .filter { it.isDirectory }
        .map { folder ->
            val files = folder.walkBottomUp().filter { it.isFile }.toList()
            // By the locks, not by what is on disk: a download the app died in leaves its .part file behind, and the
            // file a first download is going to create doesn't exist yet.
            val busy = isLocked(locks, folder) || isLocked(uploadLocks, folder)
            val unsaved = files.any { file ->
                edits[file]?.let { runCatching { ExternalEdits.isEdited(file, it.baseline) }.getOrDefault(true) } == true
            }
            CachedCopy(folder, folder.lastModified(), files.sumOf { it.length() }, busy, unsaved)
        }

    private fun isLocked(locks: Map<File, Mutex>, folder: File) = locks.any { (file, lock) -> file.parentFile == folder && lock.isLocked }

    private suspend fun delete(copies: List<CachedCopy>) {
        if (copies.isEmpty()) return
        for (copy in copies) {
            synchronized(watchers) { watchers.remove(copy.folder)?.stopWatching() }
            edits.keys.filter { it.parentFile == copy.folder }.forEach { forget(it) }
            _conflicts.update { open -> open.filterNot { it.copy.parentFile == copy.folder } }
            copy.folder.deleteRecursively()
        }
        _changes.value++
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    // Declared last: it starts right away and uses the fields above.
    /** Watches the editable copies of earlier runs again, and uploads what was saved into them meanwhile. */
    private val restored = scope.async(Dispatchers.IO) {
        for (record in dao.all()) {
            try {
                val copy = File(record.localPath)
                if (!copy.isFile) {
                    dao.delete(record.localPath)
                    continue
                }
                val baseline = ExternalEdits.Baseline(record.fingerprint, record.size, record.modified)
                edits[copy] = Edit(VfsPath.parse(record.source), baseline)
                watch(copy)
                if (ExternalEdits.isEdited(copy, baseline)) scheduleUpload(copy)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LocalCopies", "Could not restore an external edit", e)
            }
        }
    }

    private companion object {
        const val PROGRESS_STEP = 256 * 1024L
        const val UPLOAD_DELAY_MILLIS = 1_000L
    }
}

/**
 * One cached copy: its folder, when it was last used, its size, whether it is being transferred and whether it
 * holds an edit that hasn't been uploaded.
 */
data class CachedCopy(val folder: File, val lastUsed: Long, val size: Long, val busy: Boolean, val unsaved: Boolean = false)

object CachePolicy {
    /** Copies used this recently stay, so the file another app just got doesn't vanish under it. */
    const val IN_USE_MS = 10 * 60 * 1000L
    private const val HOUR_MS = 60 * 60 * 1000L

    /**
     * The copies to delete: everything unused for longer than the age limit, then the least recently used of the
     * rest until the cache fits the size limit. Copies being transferred, with unsaved edits or used in the last [IN_USE_MS] stay.
     */
    fun toDelete(copies: List<CachedCopy>, limits: CacheSettings, now: Long): List<CachedCopy> {
        val candidates = copies.filter { !it.busy && !it.unsaved && now - it.lastUsed >= IN_USE_MS }
        val cutoff = if (limits.maxAgeHours > 0) now - limits.maxAgeHours * HOUR_MS else Long.MIN_VALUE
        val old = candidates.filter { it.lastUsed < cutoff }
        if (limits.maxSizeBytes <= 0) return old
        var total = copies.sumOf { it.size } - old.sumOf { it.size }
        val lru = (candidates - old.toSet()).sortedBy { it.lastUsed }.takeWhile { copy ->
            (total > limits.maxSizeBytes).also { if (it) total -= copy.size }
        }
        return old + lru
    }
}
