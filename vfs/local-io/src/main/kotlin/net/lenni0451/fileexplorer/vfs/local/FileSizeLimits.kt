package net.lenni0451.fileexplorer.vfs.local

import java.io.File

/**
 * Per-file size limits of the file system a path lives on. USB sticks and SD cards are often FAT32, which can't
 * store files of 4 GB or more; writing one fails only once the limit is reached.
 */
internal object FileSizeLimits {
    /** FAT32 stores sizes in 32 bits. */
    const val FAT_MAX_FILE_SIZE = 0xFFFF_FFFFL

    private val fatTypes = setOf("vfat", "msdos", "fat")

    /** The largest file [path] can hold, or null if there is no practical limit (or it can't be told). */
    fun maxFileSize(path: String, mounts: List<Mount> = readMounts()): Long? {
        val type = fileSystemType(path, mounts) ?: return null
        return if (type in fatTypes) FAT_MAX_FILE_SIZE else null
    }

    internal data class Mount(val point: String, val type: String)

    internal fun fileSystemType(path: String, mounts: List<Mount>): String? {
        // Apps see removable volumes at /storage/<id> through FUSE; the real file system is mounted for vold at
        // /mnt/media_rw/<id>, which shows in the app's mount table too.
        val candidates = buildList {
            add(path)
            val segments = path.trimStart('/').split('/')
            if (segments.size >= 2 && segments[0] == "storage" && segments[1] != "emulated" && segments[1] != "self") {
                add((listOf("/mnt/media_rw", segments[1]) + segments.drop(2)).joinToString("/"))
            }
        }
        // The deepest mount point containing the path decides; for /storage/<id> prefer the real mount.
        return candidates.reversed().firstNotNullOfOrNull { candidate ->
            mounts.filter { candidate == it.point || candidate.startsWith(it.point.trimEnd('/') + "/") }
                .maxByOrNull { it.point.length }
                ?.takeIf { it.point != "/" }
                ?.type
        }
    }

    private fun readMounts(): List<Mount> = runCatching {
        File("/proc/self/mounts").readLines().mapNotNull { line ->
            val parts = line.split(' ')
            if (parts.size < 3) null else Mount(unescape(parts[1]), parts[2])
        }
    }.getOrDefault(emptyList())

    /** Spaces and the like are octal escapes in the mount table ("\040"). */
    private fun unescape(field: String): String =
        Regex("\\\\([0-7]{3})").replace(field) { it.groupValues[1].toInt(8).toChar().toString() }
}
