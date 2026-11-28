package net.lenni0451.fileexplorer.data

import android.util.Log
import kotlinx.coroutines.flow.Flow
import net.lenni0451.fileexplorer.ops.RecycleBin
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.BuildConfig
import kotlinx.coroutines.flow.map
import net.lenni0451.fileexplorer.core.data.db.TrashDao
import net.lenni0451.fileexplorer.core.data.db.TrashItemEntity
import net.lenni0451.fileexplorer.ops.TrashRecord
import net.lenni0451.fileexplorer.ops.TrashStore
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.StorageVolumes
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Recycle bin: each storage volume gets its own folder at `Android/.Trash/<package>` (the same place Samsung's
 * file manager uses), so trashing is an instant rename on the same volume and nothing clutters the top-level
 * folder. Not inside `Android/data`: that is a separate mount, so every delete would become a full copy.
 * Metadata (original location, date) lives in Room.
 */
@Singleton
class TrashRepository @Inject constructor(
    private val dao: TrashDao,
    private val volumes: StorageVolumes,
) : TrashStore {
    val items: Flow<List<TrashRecord>> = dao.observeAll().map { list -> list.filterNot { it.pending }.mapNotNull { it.toRecord() } }

    /** Whether items at [path] can go to the recycle bin (local storage only). */
    fun supports(path: VfsPath): Boolean = path.scheme == VfsPath.SCHEME_FILE

    override suspend fun trashDirFor(path: VfsPath): VfsPath? {
        if (!supports(path)) return null
        val volume = volumes.volumeOf(path, volumes.mounted()) ?: return null
        return trashDirOf(volume.root)
    }

    /** The recycle bin folder of internal storage, e.g. for a bookmark that stands for the recycle bin. */
    suspend fun primaryTrashDir(): VfsPath? = volumes.mounted().firstOrNull { it.isPrimary }?.let { trashDirOf(it.root) }

    companion object {
        private fun trashDirOf(volumeRoot: VfsPath) = volumeRoot.child("Android").child(".Trash").child(BuildConfig.APPLICATION_ID)

        /** Whether [path] is the recycle bin folder of some volume (bookmarks of it open the recycle bin). */
        fun isTrashDir(path: VfsPath): Boolean =
            path.scheme == VfsPath.SCHEME_FILE && path.segments.takeLast(3) == listOf("Android", ".Trash", BuildConfig.APPLICATION_ID)
    }

    override suspend fun add(record: TrashRecord) = dao.upsert(
        TrashItemEntity(
            id = record.id,
            originalPath = record.originalPath.toString(),
            trashPath = record.trashPath.toString(),
            isDirectory = record.isDirectory,
            size = record.size,
            deletedAt = record.deletedAt,
            pending = record.pending,
        ),
    )

    override suspend fun remove(ids: Collection<String>) = dao.delete(ids)

    override suspend fun pending(): List<TrashRecord> = dao.pending().mapNotNull { it.toRecord() }

    override suspend fun updateSize(id: String, size: Long) = dao.updateSize(id, size)

    /** Reconciles durable move intents only on volumes that are currently available. */
    suspend fun recoverPending(registry: VfsRegistry) {
        val mounted = volumes.mounted()
        RecycleBin.recoverPending(
            registry, this,
            available = { volumes.volumeOf(it, mounted) != null },
            onError = { record, error -> Log.w("TrashRepository", "Could not recover ${record.id}", error) },
        )
    }

    private fun TrashItemEntity.toRecord(): TrashRecord? = runCatching {
        TrashRecord(id, VfsPath.parse(originalPath), VfsPath.parse(trashPath), isDirectory, size, deletedAt, pending)
    }.getOrNull()
}
