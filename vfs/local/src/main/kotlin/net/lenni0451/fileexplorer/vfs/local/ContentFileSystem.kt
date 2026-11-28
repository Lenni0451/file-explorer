package net.lenni0451.fileexplorer.vfs.local

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import net.lenni0451.fileexplorer.vfs.cancellableIo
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
 * Single `content://` URIs that other apps shared with us (to copy them, or to show them in a built-in viewer).
 * The URI is the VfsPath (`content://authority/segments`). Writing works if the other app allowed it.
 */
@Singleton
class ContentFileSystem @Inject constructor(@ApplicationContext private val context: Context) : FileSystem, FileSystemProvider {
    override val scheme: String = ContentResolver.SCHEME_CONTENT
    override val capabilities: Set<Capability> = setOf(Capability.WRITE, Capability.SEEKABLE_READ, Capability.NO_SYMLINKS)

    override fun fileSystemFor(path: VfsPath): FileSystem = this

    /** Display name and size as reported by the providing app. */
    suspend fun describe(uri: Uri): Pair<String?, Long> = cancellableIo { describeBlocking(uri) }

    private fun describeBlocking(uri: Uri): Pair<String?, Long> {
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

    override suspend fun stat(path: VfsPath): FileEntry = cancellableIo {
        val uri = path.toString().toUri()
        val (_, size) = describeBlocking(uri)
        val writable = context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        FileEntry(path, isDirectory = false, size = size, canWrite = writable)
    }

    override suspend fun openRead(path: VfsPath, offset: Long): InputStream = cancellableIo {
        // A real file behind the URI can jump to the offset; other providers (pipes) have to read their way there.
        if (offset > 0) {
            val descriptor = runCatching { context.contentResolver.openFileDescriptor(path.toString().toUri(), "r") }.getOrNull()
            if (descriptor != null) {
                val stream = ParcelFileDescriptor.AutoCloseInputStream(descriptor)
                if (runCatching { stream.channel.position(offset) }.isSuccess) return@cancellableIo stream
                stream.close()
            }
        }
        val input = try {
            context.contentResolver.openInputStream(path.toString().toUri())
        } catch (_: FileNotFoundException) {
            null
        } catch (_: SecurityException) {
            throw VfsException.AccessDenied(path)
        } ?: throw VfsException.NotFound(path)
        try {
            var remaining = offset
            while (remaining > 0) {
                currentCoroutineContext().ensureActive()
                val skipped = input.skip(remaining)
                if (skipped <= 0) {
                    if (input.read() < 0) break
                    remaining--
                } else {
                    remaining -= skipped
                }
            }
            input
        } catch (e: Throwable) {
            runCatching { input.close() }
            throw e
        }
    }

    override suspend fun list(dir: VfsPath): List<FileEntry> = throw VfsException.Unsupported("listing content URIs")

    override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = cancellableIo {
        val uri = path.toString().toUri()
        val modes = if (append) listOf("wa") else listOf("wt", "w")
        for (mode in modes) {
            try {
                context.contentResolver.openOutputStream(uri, mode)?.let { return@cancellableIo it }
            } catch (_: SecurityException) {
                throw VfsException.AccessDenied(path)
            } catch (_: FileNotFoundException) {
                // Mode not supported by this provider: try the next one.
            } catch (_: IllegalArgumentException) {
            }
        }
        throw VfsException.AccessDenied(path)
    }
    override suspend fun createDirectory(path: VfsPath) = readOnly()
    override suspend fun createFile(path: VfsPath) = readOnly()
    override suspend fun rename(path: VfsPath, newName: String): VfsPath = readOnly()
    override suspend fun delete(path: VfsPath) = readOnly()

    private fun readOnly(): Nothing = throw VfsException.Unsupported("shared files are read-only")
}
