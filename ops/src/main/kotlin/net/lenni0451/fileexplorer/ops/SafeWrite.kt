package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.vfs.FileReplacement
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File

/** Replaces an editor's whole file through the common staged/atomic write policy. */
object SafeWrite {
    const val TEMP_SUFFIX = ".fe-save"

    /** Content URIs write directly; [localFile] enables a synced atomic local replacement. */
    suspend fun replace(fs: FileSystem, path: VfsPath, data: ByteArray, localFile: File? = null) =
        FileReplacement.write(fs, path, overwrite = true, expectedSize = data.size.toLong(), tempSuffix = TEMP_SUFFIX, localFile = localFile) {
            it.write(data)
        }
}
