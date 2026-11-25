package net.lenni0451.fileexplorer.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.toFile
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Local files for things that only exist inside other file systems (archive entries now, remote files
 * later): other apps and some viewers can only open real files.
 */
@Singleton
class LocalCopies @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registry: Provider<VfsRegistry>,
) {
    private val dir = File(context.cacheDir, "copies")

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
                fs.openRead(path).use { input -> temp.outputStream().use { input.copyTo(it, 1 shl 16) } }
                if (!temp.renameTo(target)) {
                    temp.delete()
                    throw java.io.IOException("Could not cache ${path.name}")
                }
            }
            target
        }
    }

    /** [entry], or an entry for its local copy. */
    suspend fun localEntry(entry: FileEntry): FileEntry {
        if (entry.path.scheme == VfsPath.SCHEME_FILE) return entry
        val file = fileFor(entry.path)
        return entry.copy(path = VfsPath.local(file.absolutePath), size = file.length(), lastModified = file.lastModified())
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}
