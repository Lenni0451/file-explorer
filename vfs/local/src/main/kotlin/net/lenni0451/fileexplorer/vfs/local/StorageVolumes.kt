package net.lenni0451.fileexplorer.vfs.local

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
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
    /** "FAT32", "exFAT", ... if it can be told. */
    val fileSystem: String? = null,
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    val usedFraction: Float get() = if (totalBytes <= 0) 0f else usedBytes.toFloat() / totalBytes
}

@Singleton
class StorageVolumes @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    /**
     * What [mounted] found last (empty before its first call), for screens that want to draw their first frame
     * without waiting. May be a moment out of date; [observe] has the current state.
     */
    @Volatile
    var lastKnown: List<VolumeInfo> = emptyList()
        private set

    /** Currently mounted, readable volumes: internal storage first, then SD cards and USB drives. */
    suspend fun mounted(): List<VolumeInfo> = withContext(Dispatchers.IO) {
        val storageManager = context.getSystemService<StorageManager>() ?: return@withContext emptyList()
        storageManager.storageVolumes
            .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
            .mapNotNull { volume -> volume.directoryCompat()?.let { dir -> volume.toInfo(dir) } }
            .sortedByDescending { it.isPrimary }
            .also { lastKnown = it }
    }

    /**
     * The mounted volumes, updated whenever one is mounted, ejected or removed (USB drives, SD cards).
     * Cold: each collector gets the current list first.
     */
    fun observe(): Flow<List<VolumeInfo>> = changes().onStart { emit(Unit) }.conflate().map { mounted() }.distinctUntilChanged()

    private fun changes(): Flow<Unit> = callbackFlow {
        val storageManager = context.getSystemService<StorageManager>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && storageManager != null) {
            val callback = object : StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: StorageVolume) {
                    trySend(Unit)
                }
            }
            storageManager.registerStorageVolumeCallback(context.mainExecutor, callback)
            awaitClose { storageManager.unregisterStorageVolumeCallback(callback) }
        } else {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    trySend(Unit)
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_MEDIA_MOUNTED)
                addAction(Intent.ACTION_MEDIA_UNMOUNTED)
                addAction(Intent.ACTION_MEDIA_EJECT)
                addAction(Intent.ACTION_MEDIA_REMOVED)
                addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
                addDataScheme("file")
            }
            // System broadcasts: exported is right, and required for them to arrive.
            ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
            awaitClose { context.unregisterReceiver(receiver) }
        }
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
            fileSystem = FileSystemTypes.displayName(dir.absolutePath),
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
