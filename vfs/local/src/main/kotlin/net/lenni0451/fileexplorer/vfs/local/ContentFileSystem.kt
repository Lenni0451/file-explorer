package net.lenni0451.fileexplorer.vfs.local

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Read access to single `content://` URIs that other apps shared with us, so they can be copied like any
 * other file. The URI is the VfsPath (`content://authority/segments`).
 */
@Singleton
class ContentFileSystem @Inject constructor(@ApplicationContext private val context: Context) : FileSystem, FileSystemProvider {
    override val scheme: String = ContentResolver.SCHEME_CONTENT
    override val capabilities: Set<Capability> = emptySet()

    override fun fileSystemFor(path: VfsPath): FileSystem = this

    /** Display name and size as reported by the providing app. */
    fun describe(uri: Uri): Pair<String?, Long> {
        var name: String? = null
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    if (!c.isNull(0)) name = c.getString(0)
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        return name to size
    }

    override suspend fun stat(path: VfsPath): FileEntry {
        val (_, size) = describe(path.toString().toUri())
        return FileEntry(path, isDirectory = false, size = size, canWrite = false)
    }

    override suspend fun openRead(path: VfsPath, offset: Long): InputStream {
        val input = try {
            context.contentResolver.openInputStream(path.toString().toUri())
        } catch (_: FileNotFoundException) {
            null
        } catch (_: SecurityException) {
            throw VfsException.AccessDenied(path)
        } ?: throw VfsException.NotFound(path)
        if (offset > 0) input.skip(offset)
        return input
    }

    override suspend fun list(dir: VfsPath): List<FileEntry> = throw VfsException.Unsupported("listing content URIs")
    override suspend fun createDirectory(path: VfsPath) = readOnly()
    override suspend fun createFile(path: VfsPath) = readOnly()
    override suspend fun rename(path: VfsPath, newName: String): VfsPath = readOnly()
    override suspend fun delete(path: VfsPath) = readOnly()
    override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = readOnly()

    private fun readOnly(): Nothing = throw VfsException.Unsupported("shared files are read-only")
}
