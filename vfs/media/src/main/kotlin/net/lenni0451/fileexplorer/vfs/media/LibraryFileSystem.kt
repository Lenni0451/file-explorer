package net.lenni0451.fileexplorer.vfs.media

import android.content.Context
import android.database.Cursor
import android.media.MediaScannerConnection
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.FileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** The Library categories. [id] is the path segment: `library:///images`. */
enum class LibraryCategory(val id: String) {
    IMAGES("images"),
    AUDIO("audio"),
    VIDEOS("videos"),
    DOCUMENTS("documents"),
    APKS("apks"),
    ARCHIVES("archives"),
    RECENT("recent"),
    ;

    val path: VfsPath get() = VfsPath.of(LibraryFileSystem.SCHEME, "", id)

    companion object {
        fun of(path: VfsPath): LibraryCategory? =
            if (path.scheme == LibraryFileSystem.SCHEME) entries.firstOrNull { it.id == path.segments.singleOrNull() } else null
    }
}

/**
 * Read-only virtual folders backed by MediaStore: each category lists matching files from all of storage.
 * The listed entries carry their real `file://` paths, so every file operation works on them as usual.
 */
@Singleton
class LibraryFileSystem @Inject constructor(
    @ApplicationContext private val context: Context,
) : FileSystem, FileSystemProvider {
    override val scheme: String = SCHEME
    override val capabilities = setOf(Capability.NO_SYMLINKS)

    override fun fileSystemFor(path: VfsPath): FileSystem = this

    override suspend fun list(dir: VfsPath): List<FileEntry> {
        if (dir.isRoot) return LibraryCategory.entries.map { FileEntry(it.path, isDirectory = true) }
        val category = LibraryCategory.of(dir) ?: throw VfsException.NotFound(dir)
        return withContext(Dispatchers.IO) { query(category) }
    }

    override suspend fun stat(path: VfsPath): FileEntry? = when {
        path.isRoot -> FileEntry(path, isDirectory = true)
        LibraryCategory.of(path) != null -> FileEntry(path, isDirectory = true)
        else -> null
    }

    override suspend fun createDirectory(path: VfsPath) = readOnly()
    override suspend fun createFile(path: VfsPath) = readOnly()
    override suspend fun rename(path: VfsPath, newName: String): VfsPath = readOnly()
    override suspend fun delete(path: VfsPath) = readOnly()
    override suspend fun openRead(path: VfsPath, offset: Long): InputStream = throw VfsException.NotFound(path)
    override suspend fun openWrite(path: VfsPath, append: Boolean): OutputStream = readOnly()

    private fun readOnly(): Nothing = throw VfsException.Unsupported("library is read-only")

    private fun query(category: LibraryCategory): List<FileEntry> {
        // "external" covers all mounted volumes (MediaStore.VOLUME_EXTERNAL, which needs API 29 as a constant).
        val files = MediaStore.Files.getContentUri("external")
        val (where, args) = selection(category)
        // Files inside hidden folders (thumbnail caches, the recycle bin, app data) are never part of the library.
        val selection = "($where) AND ${MediaStore.MediaColumns.DATA} NOT LIKE '%/.%'"
        val order = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
        val projection = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED)
        val result = ArrayList<FileEntry>()
        context.contentResolver.query(files, projection, selection, args, order)?.use { cursor ->
            while (cursor.moveToNext()) {
                val entry = cursor.toEntry() ?: continue
                result += entry
                if (category == LibraryCategory.RECENT && result.size >= RECENT_LIMIT) break
            }
        }
        return result
    }

    /** The index can lag behind; only list what still exists, with its current size and date. */
    private fun Cursor.toEntry(): FileEntry? {
        val data = getString(0) ?: return null
        val file = File(data)
        if (!file.isFile) return null
        return FileEntry(VfsPath.local(data), isDirectory = false, size = file.length(), lastModified = file.lastModified())
    }

    private fun selection(category: LibraryCategory): Pair<String, Array<String>?> {
        val mediaType = MediaStore.Files.FileColumns.MEDIA_TYPE
        return when (category) {
            LibraryCategory.IMAGES -> "$mediaType = ${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}" to null
            LibraryCategory.AUDIO -> "$mediaType = ${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO}" to null
            LibraryCategory.VIDEOS -> "$mediaType = ${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}" to null
            LibraryCategory.DOCUMENTS -> extensions(DOCUMENT_EXTENSIONS)
            LibraryCategory.APKS -> extensions(listOf("apk", "apks", "xapk", "apkm"))
            LibraryCategory.ARCHIVES -> extensions(listOf("zip", "7z", "rar", "tar", "gz", "tgz", "bz2", "xz"))
            LibraryCategory.RECENT -> {
                val since = System.currentTimeMillis() / 1000 - RECENT_DAYS * 24 * 60 * 60
                // Directories have no MIME type.
                "${MediaStore.MediaColumns.DATE_MODIFIED} > $since AND ${MediaStore.MediaColumns.MIME_TYPE} IS NOT NULL" to null
            }
        }
    }

    private fun extensions(list: List<String>): Pair<String, Array<String>> =
        list.joinToString(" OR ") { "${MediaStore.MediaColumns.DATA} LIKE ?" } to list.map { "%.$it" }.toTypedArray()

    companion object {
        const val SCHEME = "library"
        private const val RECENT_DAYS = 30L
        private const val RECENT_LIMIT = 500
        private val DOCUMENT_EXTENSIONS = listOf(
            "pdf", "doc", "docx", "odt", "rtf", "txt", "md", "epub",
            "xls", "xlsx", "ods", "csv", "ppt", "pptx", "odp",
        )
    }
}

/** Tells MediaStore about changes made by this app, so the library stays current. */
@Singleton
class MediaIndex @Inject constructor(@ApplicationContext private val context: Context) {
    private val _updates = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Emits after a [scan] finished, i.e. when library listings may have changed. */
    val updates: SharedFlow<Unit> = _updates.asSharedFlow()

    /**
     * Rescans [paths] (files or folders; folders including their content). Files that no longer exist
     * are dropped from the index when their folder is scanned.
     */
    fun scan(paths: Collection<VfsPath>) {
        val local = paths.filter { it.scheme == VfsPath.SCHEME_FILE }.map { it.path }.distinct()
        if (local.isEmpty()) return
        val remaining = AtomicInteger(local.size)
        MediaScannerConnection.scanFile(context, local.toTypedArray(), null) { _, _ ->
            if (remaining.decrementAndGet() == 0) _updates.tryEmit(Unit)
        }
    }
}
