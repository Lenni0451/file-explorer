package net.lenni0451.fileexplorer.core.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Transaction
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

// --- Recycle bin ---

@Entity(tableName = "trash_item", indices = [Index("deletedAt")])
data class TrashItemEntity(
    @PrimaryKey val id: String,
    val originalPath: String,
    val trashPath: String,
    val isDirectory: Boolean,
    val size: Long,
    val deletedAt: Long,
    @ColumnInfo(defaultValue = "0") val pending: Boolean = false,
)

@Dao
interface TrashDao {
    @Query("SELECT * FROM trash_item ORDER BY deletedAt DESC")
    fun observeAll(): Flow<List<TrashItemEntity>>

    @Upsert
    suspend fun upsert(item: TrashItemEntity)

    @Query("DELETE FROM trash_item WHERE id IN (:ids)")
    suspend fun delete(ids: Collection<String>)

    @Query("SELECT * FROM trash_item WHERE pending = 1")
    suspend fun pending(): List<TrashItemEntity>

    @Query("UPDATE trash_item SET size = :size WHERE id = :id AND pending = 0")
    suspend fun updateSize(id: String, size: Long)
}

// --- Bookmarks ---

@Entity(tableName = "bookmark")
data class BookmarkEntity(
    @PrimaryKey val path: String,
    val label: String,
    val createdAt: Long,
)

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmark ORDER BY createdAt")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Upsert
    suspend fun upsert(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmark WHERE path = :path")
    suspend fun delete(path: String)
}

// --- Open with ---

/** How often/recently an app was used to open files with one key (extension, or MIME type without one). */
@Entity(tableName = "open_with_usage", primaryKeys = ["key", "component"])
data class OpenWithUsageEntity(
    val key: String,
    /** Flattened ComponentName of the activity. */
    val component: String,
    val count: Int,
    val lastUsed: Long,
)

/** "Always use this app for .ext". */
@Entity(tableName = "open_with_default")
data class OpenWithDefaultEntity(
    @PrimaryKey val key: String,
    val component: String,
    val label: String,
)

@Dao
interface OpenWithDao {
    @Query("SELECT * FROM open_with_usage WHERE `key` = :key")
    suspend fun usage(key: String): List<OpenWithUsageEntity>

    // Two statements instead of an UPSERT: SQLite's ON CONFLICT DO UPDATE needs API 30+.
    @Query("UPDATE open_with_usage SET count = count + 1, lastUsed = :now WHERE `key` = :key AND component = :component")
    suspend fun incrementUse(key: String, component: String, now: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertUse(entity: OpenWithUsageEntity)

    @Transaction
    suspend fun recordUse(key: String, component: String, now: Long) {
        if (incrementUse(key, component, now) == 0) insertUse(OpenWithUsageEntity(key, component, 1, now))
    }

    @Query("SELECT * FROM open_with_default WHERE `key` = :key")
    suspend fun getDefault(key: String): OpenWithDefaultEntity?

    @Query("SELECT * FROM open_with_default ORDER BY `key`")
    fun observeDefaults(): Flow<List<OpenWithDefaultEntity>>

    @Upsert
    suspend fun setDefault(entity: OpenWithDefaultEntity)

    @Query("DELETE FROM open_with_default WHERE `key` = :key")
    suspend fun clearDefault(key: String)

    @Query("SELECT * FROM open_with_usage")
    suspend fun allUsage(): List<OpenWithUsageEntity>

    @Upsert
    suspend fun upsertUsage(entity: OpenWithUsageEntity)
}

// --- Media resume positions ---

@Entity(tableName = "media_position", indices = [Index("updatedAt")])
data class MediaPositionEntity(
    /** VfsPath string of the media file. */
    @PrimaryKey val path: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
)

@Dao
interface MediaPositionDao {
    @Query("SELECT * FROM media_position WHERE path = :path")
    suspend fun get(path: String): MediaPositionEntity?

    @Upsert
    suspend fun upsert(position: MediaPositionEntity)

    @Query("DELETE FROM media_position WHERE path = :path")
    suspend fun delete(path: String)

    /** Keeps the table small: only the most recent [keep] positions survive. */
    @Query("DELETE FROM media_position WHERE path NOT IN (SELECT path FROM media_position ORDER BY updatedAt DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("DELETE FROM media_position")
    suspend fun clear()
}

// --- Document reading positions ---

/** Where a document was left: the page, how far into it, the zoom and the sideways position (as fractions). */
@Entity(tableName = "document_position", indices = [Index("updatedAt")])
data class DocumentPositionEntity(
    /** VfsPath string of the document. */
    @PrimaryKey val path: String,
    val page: Int,
    /** How far the top of the screen is into [page], as a fraction of its height. */
    val pageOffset: Float,
    val zoom: Float,
    /** The left edge of the screen in the zoomed page, as a fraction of its width. */
    val offsetX: Float,
    val updatedAt: Long,
)

@Dao
interface DocumentPositionDao {
    @Query("SELECT * FROM document_position WHERE path = :path")
    suspend fun get(path: String): DocumentPositionEntity?

    @Upsert
    suspend fun upsert(position: DocumentPositionEntity)

    /** Keeps the table small: only the most recent [keep] positions survive. */
    @Query("DELETE FROM document_position WHERE path NOT IN (SELECT path FROM document_position ORDER BY updatedAt DESC LIMIT :keep)")
    suspend fun trim(keep: Int)

    @Query("DELETE FROM document_position")
    suspend fun clear()
}

// --- Remote connections ---

@Entity(tableName = "remote_connection")
data class RemoteConnectionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val protocol: String,
    val label: String,
    val host: String,
    val port: Int,
    val path: String,
    val anonymous: Boolean,
    val username: String,
    /** Password, private key and passphrase, encrypted with a key from the Android Keystore. */
    val secrets: String,
    val domain: String,
    val smbDialect: String,
    val ftpSecurity: String,
    val ftpPassive: Boolean,
    val ftpEncoding: String,
    val trustedFingerprint: String,
    val createdAt: Long,
    @androidx.room.ColumnInfo(defaultValue = "1") val webdavHttps: Boolean = true,
)

@Dao
interface RemoteConnectionDao {
    @Query("SELECT * FROM remote_connection ORDER BY createdAt")
    fun observeAll(): Flow<List<RemoteConnectionEntity>>

    @Query("SELECT * FROM remote_connection WHERE id = :id")
    suspend fun get(id: Long): RemoteConnectionEntity?

    @Insert
    suspend fun insert(entity: RemoteConnectionEntity): Long

    @androidx.room.Update
    suspend fun update(entity: RemoteConnectionEntity)

    @Query("UPDATE remote_connection SET trustedFingerprint = :fingerprint WHERE id = :id")
    suspend fun setTrustedFingerprint(id: Long, fingerprint: String)

    @Query("DELETE FROM remote_connection WHERE id = :id")
    suspend fun delete(id: Long)
}
