package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.FileReplacement
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** The remote original changed or disappeared since this external edit was downloaded. */
class ExternalEditConflict : Exception()

/** Stages external edits without truncating the original and checks content, including same-size changes. */
object ExternalEdits {
    /**
     * The content a copy and its source last had in common. [size] and [modified] of the copy then spare hashing
     * it while both are unchanged; -1 makes sure it is hashed.
     */
    data class Baseline(val fingerprint: String, val size: Long = -1, val modified: Long = -1)

    suspend fun baseline(copy: File): Baseline = Baseline(fingerprint(copy), copy.length(), copy.lastModified())

    /** Whether [copy] holds something else than at [baseline]. */
    suspend fun isEdited(copy: File, baseline: Baseline): Boolean = when {
        !copy.isFile -> false
        copy.length() == baseline.size && copy.lastModified() == baseline.modified -> false
        else -> fingerprint(copy) != baseline.fingerprint
    }

    suspend fun fingerprint(file: File): String = withContext(Dispatchers.IO) {
        file.inputStream().use { fingerprint(it) }
    }

    private suspend fun fingerprint(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 16)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun matches(fs: FileSystem, source: VfsPath, expected: String): Boolean = try {
        fs.openRead(source).use { fingerprint(it) } == expected
    } catch (_: VfsException.NotFound) {
        false
    }

    /**
     * Replaces [source] with [copy], but only while it still holds [expected]; null replaces whatever is there.
     * Returns the committed content's fingerprint; failures leave the local edit available for recovery.
     */
    suspend fun upload(fs: FileSystem, source: VfsPath, copy: File, expected: String?): String = withContext(Dispatchers.IO) {
        if (expected != null && !matches(fs, source, expected)) {
            // A previous process may have committed successfully before recording its new baseline.
            val localVersion = fingerprint(copy)
            if (matches(fs, source, localVersion)) return@withContext localVersion
            throw ExternalEditConflict()
        }
        send(fs, source, copy, overwrite = true) {
            // Check again after the potentially long upload; a conflict never replaces the newer original.
            if (expected != null && !matches(fs, source, expected)) throw ExternalEditConflict()
        }
    }

    /**
     * Uploads [copy] next to [source], under the first free of the [names] (numbered from 1), leaving [source]
     * as it is. Returns the new file and the fingerprint of its content.
     */
    suspend fun saveBeside(fs: FileSystem, source: VfsPath, copy: File, names: (Int) -> String): Pair<VfsPath, String> =
        withContext(Dispatchers.IO) {
            val target = generateSequence(1) { it + 1 }.map { source.sibling(names(it)) }.first { fs.stat(it) == null }
            target to send(fs, target, copy, overwrite = false) {}
        }

    private suspend fun send(fs: FileSystem, target: VfsPath, copy: File, overwrite: Boolean, beforeCommit: suspend () -> Unit): String {
        // The editor may save again during network IO. Upload one stable snapshot, then handle its next save.
        val snapshot = File.createTempFile(".fe-upload-", ".part", copy.parentFile)
        val temp = FileReplacement.temporarySibling(target, ".fe-upload")
        var completed = false
        try {
            copy.inputStream().use { input -> snapshot.outputStream().use { copyBytes(input, it) } }
            val version = fingerprint(snapshot)
            fs.openWrite(temp).use { output -> snapshot.inputStream().use { copyBytes(it, output) } }
            val size = fs.stat(temp)?.size ?: throw VfsException.NotFound(temp)
            if (size != snapshot.length()) throw VfsException.Io("Incomplete external edit upload: $target")
            beforeCommit()
            currentCoroutineContext().ensureActive()
            completed = true
            FileReplacement.commit(fs, temp, target, overwrite = overwrite)
            return version
        } finally {
            snapshot.delete()
            if (!completed) withContext(NonCancellable + Dispatchers.IO) { runCatching { fs.delete(temp) } }
        }
    }

    private suspend fun copyBytes(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(1 shl 16)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
        }
    }
}
