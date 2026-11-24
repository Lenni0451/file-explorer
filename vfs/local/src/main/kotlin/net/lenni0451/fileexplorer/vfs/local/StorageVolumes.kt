package net.lenni0451.fileexplorer.vfs.local

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class VolumeInfo(
    val root: VfsPath,
    /** System-provided description, e.g. "Internal storage", "SD card" or the USB stick's label. */
    val label: String,
    val isPrimary: Boolean,
    val isRemovable: Boolean,
    val totalBytes: Long,
    val freeBytes: Long,
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    val usedFraction: Float get() = if (totalBytes <= 0) 0f else usedBytes.toFloat() / totalBytes
}

@Singleton
class StorageVolumes @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /** Currently mounted, readable volumes: internal storage first, then SD cards and USB drives. */
    suspend fun mounted(): List<VolumeInfo> = withContext(Dispatchers.IO) {
        val storageManager = context.getSystemService<StorageManager>() ?: return@withContext emptyList()
        storageManager.storageVolumes
            .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
            .mapNotNull { volume -> volume.directoryCompat()?.let { dir -> volume.toInfo(dir) } }
            .sortedByDescending { it.isPrimary }
    }

    /** The volume containing [path], if any. */
    fun volumeOf(path: VfsPath, volumes: List<VolumeInfo>): VolumeInfo? =
        volumes.filter { it.root.isAncestorOrSelf(path) }.maxByOrNull { it.root.segments.size }

    private fun StorageVolume.toInfo(dir: File): VolumeInfo {
        val stat = runCatching { StatFs(dir.path) }.getOrNull()
        return VolumeInfo(
            root = VfsPath.local(dir.absolutePath),
            label = getDescription(context),
            isPrimary = isPrimary,
            isRemovable = isRemovable,
            totalBytes = stat?.totalBytes ?: 0,
            freeBytes = stat?.availableBytes ?: 0,
        )
    }

    private fun StorageVolume.directoryCompat(): File? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return directory
        if (isPrimary) return Environment.getExternalStorageDirectory()
        // Before API 30 the path is only reachable through the hidden getPath() method.
        return runCatching { StorageVolume::class.java.getMethod("getPath").invoke(this) as? String }
            .getOrNull()?.let(::File)
    }
}
