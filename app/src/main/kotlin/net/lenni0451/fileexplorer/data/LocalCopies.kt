package net.lenni0451.fileexplorer.data

import android.content.Context
import android.os.FileObserver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.toFile
import net.lenni0451.fileexplorer.vfs.remote.RemotePaths
import java.io.File
import java.security.MessageDigest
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
) {
    /** A copy in progress; [cancel] stops it. */
    data class Download(val name: String, val done: Long, val total: Long, val cancel: () -> Unit)

    sealed interface UploadEvent {
        val name: String
        data class Uploaded(override val name: String) : UploadEvent
        data class Failed(override val name: String, val reason: String) : UploadEvent
    }

    private val dir = File(context.cacheDir, "copies")

    private val _download = MutableStateFlow<Download?>(null)
    val download: StateFlow<Download?> = _download.asStateFlow()

    private val _uploads = MutableSharedFlow<UploadEvent>(extraBufferCapacity = 8)
    val uploads: SharedFlow<UploadEvent> = _uploads.asSharedFlow()

    /** Per copy folder; kept referenced, observers stop when garbage collected. */
    private val watchers = HashMap<File, FileObserver>()

    /** The file itself for local paths, otherwise a cached copy (refreshed when the source changed). */
    suspend fun fileFor(path: VfsPath): File {
        if (path.scheme == VfsPath.SCHEME_FILE) return path.toFile()
        return withContext(Dispatchers.IO) {
            val fs = registry.get().fileSystemFor(path)
            val entry = fs.stat(path)
            // One folder per source keeps the original file name, which matters to the apps opening it.
            val target = File(File(dir, hash(path.toString())), path.name)
            val fresh = target.isFile && entry != null && target.length() == entry.size &&
                (entry.lastModified == 0L || target.lastModified() >= entry.lastModified)
            if (!fresh) {
                target.parentFile?.mkdirs()
                val temp = File(target.parentFile, ".${target.name}.part")
                val job = currentCoroutineContext()[Job]
                val total = entry?.size ?: -1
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
                                    _download.value = Download(path.name, done, total) { job?.cancel() }
                                }
                            }
                        }
                    }
                    if (!temp.renameTo(target)) throw java.io.IOException("Could not cache ${path.name}")
                    // Equal to the source's time, so the copy counts as fresh next time.
                    if (entry != null && entry.lastModified > 0) target.setLastModified(entry.lastModified)
                } finally {
                    temp.delete()
                    _download.value = null
                }
            }
            if (RemotePaths.isRemote(path)) watch(target, path)
            target
        }
    }

    /** [entry], or an entry for its local copy. */
    suspend fun localEntry(entry: FileEntry): FileEntry {
        if (entry.path.scheme == VfsPath.SCHEME_FILE) return entry
        val file = fileFor(entry.path)
        return entry.copy(path = VfsPath.local(file.absolutePath), size = file.length(), lastModified = file.lastModified())
    }

    /**
     * Uploads the copy whenever an app finishes writing to it. The folder is watched, not the file: replacing
     * the copy (after the source changed) would end a watch on the file itself.
     */
    private fun watch(copy: File, source: VfsPath) = synchronized(watchers) {
        val folder = copy.parentFile ?: return
        if (folder in watchers) return
        @Suppress("DEPRECATION") // The File constructor needs API 29.
        val observer = object : FileObserver(folder.absolutePath, CLOSE_WRITE) {
            override fun onEvent(event: Int, path: String?) {
                if (path != copy.name) return // e.g. our own download into the .part file
                synchronized(pendingUploads) {
                    pendingUploads[copy]?.cancel()
                    pendingUploads[copy] = scope.launch { upload(copy, source) }
                }
            }
        }
        observer.startWatching()
        watchers[folder] = observer
    }

    private val pendingUploads = HashMap<File, Job>()
    private val uploadLock = kotlinx.coroutines.sync.Mutex()

    private suspend fun upload(copy: File, source: VfsPath) {
        // Editors often write in several steps; wait until it settles.
        delay(UPLOAD_DELAY_MILLIS)
        uploadLock.lock()
        try {
            withContext(Dispatchers.IO) {
                val fs = registry.get().fileSystemFor(source)
                fs.openWrite(source).use { out -> copy.inputStream().use { it.copyTo(out, 1 shl 16) } }
                fs.stat(source)?.lastModified?.takeIf { it > 0 }?.let { copy.setLastModified(it) }
            }
            _uploads.tryEmit(UploadEvent.Uploaded(source.name))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _uploads.tryEmit(UploadEvent.Failed(source.name, e.message ?: e.javaClass.simpleName))
        } finally {
            uploadLock.unlock()
        }
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    private companion object {
        const val PROGRESS_STEP = 256 * 1024L
        const val UPLOAD_DELAY_MILLIS = 1_000L
    }
}
