package net.lenni0451.fileexplorer.core.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import net.lenni0451.fileexplorer.core.model.SortBy
import net.lenni0451.fileexplorer.core.model.ViewMode
import net.lenni0451.fileexplorer.core.model.ViewOptions

@Entity(tableName = "folder_view_override")
data class FolderViewOverrideEntity(
    /** The folder's VfsPath string. */
    @PrimaryKey val path: String,
    val viewMode: ViewMode,
    val sortBy: SortBy,
    val ascending: Boolean,
    val foldersFirst: Boolean,
    val showHidden: Boolean,
    val showThumbnails: Boolean,
    val updatedAt: Long,
) {
    fun toOptions() = ViewOptions(viewMode, sortBy, ascending, foldersFirst, showHidden, showThumbnails)

    companion object {
        fun from(path: String, options: ViewOptions, now: Long) = FolderViewOverrideEntity(
            path = path,
            viewMode = options.viewMode,
            sortBy = options.sortBy,
            ascending = options.ascending,
            foldersFirst = options.foldersFirst,
            showHidden = options.showHidden,
            showThumbnails = options.showThumbnails,
            updatedAt = now,
        )
    }
}

@Dao
interface FolderViewOverrideDao {
    @Query("SELECT * FROM folder_view_override WHERE path = :path")
    fun observe(path: String): Flow<FolderViewOverrideEntity?>

    @Query("SELECT * FROM folder_view_override ORDER BY path COLLATE NOCASE")
    fun observeAll(): Flow<List<FolderViewOverrideEntity>>

    @Upsert
    suspend fun upsert(entity: FolderViewOverrideEntity)

    @Query("DELETE FROM folder_view_override WHERE path = :path")
    suspend fun delete(path: String)

    @Query("DELETE FROM folder_view_override")
    suspend fun deleteAll()
}
