package net.lenni0451.fileexplorer.vfs.local

import java.io.File

/** Which file system (FAT32, exFAT, ext4, ...) a local path lives on, read from the mount table. */
object FileSystemTypes {
    data class Mount(val point: String, val type: String)

    /** Display name of the file system [path] lives on, e.g. "FAT32" or "exFAT"; null if it can't be told. */
    fun displayName(path: String): String? = type(path)?.let(::displayNameOf)

    /** The kernel's name for the file system [path] lives on ("vfat", "exfat", "f2fs", ...). */
    fun type(path: String, mounts: List<Mount> = readMounts()): String? {
        // Apps see shared storage through FUSE; the real file systems are mounted for vold at
        // /mnt/media_rw/<id> (USB drives, SD cards) and /data/media (internal storage), and show in the app's
        // mount table too.
        val candidates = buildList {
            val segments = path.trimStart('/').split('/')
            if (segments.size >= 2 && segments[0] == "storage") {
                when (segments[1]) {
                    "self" -> {}
                    "emulated" -> if (segments.size >= 3) add((listOf("/data/media") + segments.drop(2)).joinToString("/"))
                    else -> add((listOf("/mnt/media_rw", segments[1]) + segments.drop(2)).joinToString("/"))
                }
            }
            add(path)
        }
        // The deepest mount point containing the path decides; the real mount wins over FUSE.
        return candidates.firstNotNullOfOrNull { candidate ->
            mounts.filter { candidate == it.point || candidate.startsWith(it.point.trimEnd('/') + "/") }
                .maxByOrNull { it.point.length }
                ?.takeIf { it.point != "/" || candidate == path }
                ?.type
                ?.takeIf { it != "fuse" && it != "sdcardfs" && it != "tmpfs" }
        }
    }

    fun displayNameOf(type: String): String = when (type) {
        "vfat" -> "FAT32"
        "msdos", "fat" -> "FAT"
        "exfat", "texfat", "sdfat" -> "exFAT"
        "ntfs", "ntfs3", "tntfs", "ufsd" -> "NTFS"
        "f2fs" -> "F2FS"
        "ext2", "ext3", "ext4", "btrfs", "xfs" -> type
        "fuseblk" -> "FUSE"
        else -> type
    }

    internal fun readMounts(): List<Mount> = runCatching {
        File("/proc/self/mounts").readLines().mapNotNull { line ->
            val parts = line.split(' ')
            if (parts.size < 3) null else Mount(unescape(parts[1]), parts[2])
        }
    }.getOrDefault(emptyList())

    /** Spaces and the like are octal escapes in the mount table ("\040"). */
    private fun unescape(field: String): String =
        Regex("\\\\([0-7]{3})").replace(field) { it.groupValues[1].toInt(8).toChar().toString() }
}
