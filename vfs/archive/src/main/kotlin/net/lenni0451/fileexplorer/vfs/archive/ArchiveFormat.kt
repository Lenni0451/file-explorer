package net.lenni0451.fileexplorer.vfs.archive

import net.lenni0451.fileexplorer.vfs.VfsPath
import java.net.URLDecoder
import java.net.URLEncoder

enum class ArchiveFormat {
    ZIP, SEVEN_Z, RAR, TAR, TAR_GZ, TAR_BZ2, TAR_XZ,

    /** A single compressed file (not a tar), shown as an archive with one entry. */
    GZ, BZ2, XZ,
    ;

    companion object {
        private val zipExtensions = setOf("zip", "jar", "apk", "apks", "xapk", "apkm", "aar", "cbz")

        fun of(fileName: String): ArchiveFormat? {
            val name = fileName.lowercase()
            return when {
                name.endsWith(".tar.gz") || name.endsWith(".tgz") -> TAR_GZ
                name.endsWith(".tar.bz2") || name.endsWith(".tbz2") || name.endsWith(".tbz") -> TAR_BZ2
                name.endsWith(".tar.xz") || name.endsWith(".txz") -> TAR_XZ
                name.endsWith(".tar") -> TAR
                name.endsWith(".7z") -> SEVEN_Z
                name.endsWith(".rar") || name.endsWith(".cbr") -> RAR
                name.endsWith(".gz") -> GZ
                name.endsWith(".bz2") -> BZ2
                name.endsWith(".xz") -> XZ
                name.substringAfterLast('.', "") in zipExtensions -> ZIP
                else -> null
            }
        }
    }
}

/**
 * Archive content is addressed as `archive://<encoded archive path>/inner/path`. The authority is the
 * URL-encoded VfsPath of the archive file, so archives anywhere (also inside other archives) work.
 */
object ArchivePaths {
    const val SCHEME = "archive"

    fun isArchive(fileName: String): Boolean = ArchiveFormat.of(fileName) != null

    /** "photos.tar.gz" -> "photos": the folder name an archive extracts into. */
    fun baseName(fileName: String): String {
        val lower = fileName.lowercase()
        val compound = listOf(".tar.gz", ".tar.bz2", ".tar.xz").firstOrNull { lower.endsWith(it) }
        val base = if (compound != null) fileName.dropLast(compound.length) else fileName.substringBeforeLast('.', fileName)
        return base.ifEmpty { fileName }
    }

    // The Charset overloads of URLEncoder/URLDecoder need Android 13.
    fun root(archive: VfsPath): VfsPath = VfsPath.of(SCHEME, URLEncoder.encode(archive.toString(), "UTF-8"), "")

    /** The archive file that [path] (any path inside an archive) belongs to. */
    fun archiveOf(path: VfsPath): VfsPath {
        require(path.scheme == SCHEME) { "Not an archive path: $path" }
        return VfsPath.parse(URLDecoder.decode(path.authority, "UTF-8"))
    }
}
