package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileSystem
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
            localFile != null && localFile.parentFile?.canWrite() == true -> replaceLocal(localFile, data)
            else -> replaceRemote(fs, path, data)
        }
    }

    private fun replaceLocal(file: File, data: ByteArray) {
        val temp = File(file.parentFile, "." + file.name + TEMP_SUFFIX)
        try {
            FileOutputStream(temp).use { out ->
                out.write(data)
                out.fd.sync()
            }
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            // Android's shared storage carries the replaced file's modification time over to the new one.
            file.setLastModified(System.currentTimeMillis())
        } catch (e: Exception) {
            temp.delete()
            throw VfsException.Io(e.message ?: "Could not save ${file.name}", e)
        }
    }

    private suspend fun replaceRemote(fs: FileSystem, path: VfsPath, data: ByteArray) {
        val temp = path.sibling("." + path.name + TEMP_SUFFIX)
        try {
            if (fs.stat(temp) != null) fs.delete(temp)
            fs.openWrite(temp).use { it.write(data) }
            val written = fs.stat(temp)?.size ?: -1
            if (written >= 0 && written != data.size.toLong()) throw VfsException.Io("Size mismatch after writing ${path.name}")
        } catch (e: Exception) {
            runCatching { fs.delete(temp) }
            throw e
        }
        // From here the new content is complete in the temporary file: if taking the file's place fails, it
        // stays there (named in the error) instead of being lost.
        try {
            if (fs.stat(path) != null) fs.delete(path)
            fs.rename(temp, path.name)
        } catch (e: VfsException) {
            throw VfsException.Io("Saved as ${temp.name}, but couldn't replace ${path.name}: ${e.message}", e)
        }
    }
}
