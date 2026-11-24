package net.lenni0451.fileexplorer.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import net.lenni0451.fileexplorer.core.data.db.BookmarkDao
import net.lenni0451.fileexplorer.core.data.db.BookmarkEntity
import net.lenni0451.fileexplorer.vfs.VfsPath
import javax.inject.Inject
import javax.inject.Singleton

data class Bookmark(val path: VfsPath, val label: String)

@Singleton
class BookmarkRepository @Inject constructor(
    private val dao: BookmarkDao,
) {
    val bookmarks: Flow<List<Bookmark>> = dao.observeAll().map { list ->
        list.mapNotNull { e -> runCatching { Bookmark(VfsPath.parse(e.path), e.label) }.getOrNull() }
    }

    suspend fun add(path: VfsPath, label: String = path.name.ifEmpty { path.toString() }) =
        dao.upsert(BookmarkEntity(path.toString(), label, System.currentTimeMillis()))

    suspend fun remove(path: VfsPath) = dao.delete(path.toString())
}
