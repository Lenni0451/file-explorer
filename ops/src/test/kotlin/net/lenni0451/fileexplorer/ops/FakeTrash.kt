package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.vfs.VfsPath

/** In-memory recycle bin records; everything goes into one [dir]. */
internal class FakeTrash(private val dir: VfsPath) : TrashStore {
    val records = mutableListOf<TrashRecord>()
    override suspend fun trashDirFor(path: VfsPath) = dir
    override suspend fun add(record: TrashRecord) { synchronized(records) { records += record } }
    override suspend fun remove(ids: Collection<String>) { synchronized(records) { records.removeAll { it.id in ids } } }
}
