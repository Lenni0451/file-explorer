package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.vfs.VfsPath

/** In-memory recycle bin records; everything goes into one [dir]. */
internal class FakeTrash(private val dir: VfsPath) : TrashStore {
    val records = mutableListOf<TrashRecord>()
    override suspend fun trashDirFor(path: VfsPath) = dir
    override suspend fun add(record: TrashRecord) { synchronized(records) { records.removeAll { it.id == record.id }; records += record } }
    override suspend fun remove(ids: Collection<String>) { synchronized(records) { records.removeAll { it.id in ids } } }
    override suspend fun pending(): List<TrashRecord> = synchronized(records) { records.filter { it.pending } }
    override suspend fun updateSize(id: String, size: Long) {
        synchronized(records) {
            val index = records.indexOfFirst { it.id == id && !it.pending }
            if (index >= 0) records[index] = records[index].copy(size = size)
        }
    }
}
