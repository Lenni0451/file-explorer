package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.vfs.FileReplacement
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File

/** Replaces an editor's whole file through the common staged/atomic write policy. */
object SafeWrite {
    const val TEMP_SUFFIX = ".fe-save"

    /**
     * Content URIs write directly; [localFile] enables a synced atomic local replacement. A symbolic link is saved
     * through, to the file it points to.
     */
    suspend fun replace(fs: FileSystem, path: VfsPath, data: ByteArray, localFile: File? = null) {
        val target = FileReplacement.followLinks(fs, path)
        val file = if (target == path) localFile else localFile?.let { File(target.path) }
        FileReplacement.write(fs, target, overwrite = true, expectedSize = data.size.toLong(), tempSuffix = TEMP_SUFFIX, localFile = file) {
            it.write(data)
        }
    }
}
