package net.lenni0451.fileexplorer.core.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/**
 * A local copy of a remote file that another app may save into: where it belongs and what it held when the two
 * last matched. [size] and [modified] spare hashing a copy that hasn't been touched since.
 */
@Entity(tableName = "external_edit")
data class ExternalEditEntity(
    @PrimaryKey val localPath: String,
    val source: String,
    val fingerprint: String,
    val size: Long,
    val modified: Long,
)

@Dao
interface ExternalEditDao {
    @Query("SELECT * FROM external_edit")
    suspend fun all(): List<ExternalEditEntity>

    @Upsert
    suspend fun upsert(edit: ExternalEditEntity)

    @Query("DELETE FROM external_edit WHERE localPath = :localPath")
    suspend fun delete(localPath: String)
}
