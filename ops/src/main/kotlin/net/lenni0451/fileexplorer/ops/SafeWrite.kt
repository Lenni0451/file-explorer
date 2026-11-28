package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileReplacement
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Replaces a file's whole content without a moment in which a failed write (a share that drops, a full disk)
 * leaves it cut off: the new content goes into a temporary sibling first, which then takes the file's place.
 */
object SafeWrite {
    const val TEMP_SUFFIX = ".fe-save"

    /**
     * Writes [data] to [path]. [localFile] is the same file on this device, if it is one (replaced atomically);
     * content URIs, which can't be renamed, are written directly.
     */
    suspend fun replace(fs: FileSystem, path: VfsPath, data: ByteArray, localFile: File? = null) = withContext(Dispatchers.IO) {
        when {
            // Content URIs can't be renamed; in a zip a written file only replaces the old one once complete.
            path.scheme == "content" || Capability.WRITE_ON_CLOSE in fs.capabilities -> fs.openWrite(path).use { it.write(data) }
            localFile != null && localFile.parentFile?.canWrite() == true -> replaceLocal(fs, path, localFile, data)
            else -> replaceRemote(fs, path, data)
        }
    }

    private suspend fun replaceLocal(fs: FileSystem, path: VfsPath, file: File, data: ByteArray) {
        val temp = File.createTempFile(".fe-", TEMP_SUFFIX, file.parentFile)
        var complete = false
        try {
            FileOutputStream(temp).use { out ->
                out.write(data)
                out.fd.sync()
            }
            complete = true
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                FileReplacement.commit(fs, VfsPath.local(temp.absolutePath), path, overwrite = true)
            }
            // Android's shared storage carries the replaced file's modification time over to the new one.
            file.setLastModified(System.currentTimeMillis())
        } catch (e: Exception) {
            if (!complete) temp.delete()
            if (e is CancellationException) throw e
            throw VfsException.Io("Could not save ${file.name}. Recovery paths: $file, $temp. ${e.message.orEmpty()}", e)
        }
    }

    private suspend fun replaceRemote(fs: FileSystem, path: VfsPath, data: ByteArray) {
        val temp = FileReplacement.temporarySibling(path, TEMP_SUFFIX)
        try {
            fs.openWrite(temp).use { it.write(data) }
            val written = fs.stat(temp)?.size ?: -1
            if (written >= 0 && written != data.size.toLong()) throw VfsException.Io("Size mismatch after writing ${path.name}")
        } catch (e: Exception) {
            runCatching { fs.delete(temp) }
            throw e
        }
        FileReplacement.commit(fs, temp, path, overwrite = true)
    }
}
