package net.lenni0451.fileexplorer.core.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        FolderViewOverrideEntity::class,
        TrashItemEntity::class,
        BookmarkEntity::class,
        OpenWithUsageEntity::class,
        OpenWithDefaultEntity::class,
        MediaPositionEntity::class,
        RemoteConnectionEntity::class,
        DocumentPositionEntity::class,
    ],
    version = 7,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7)],
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun folderViewOverrides(): FolderViewOverrideDao
    abstract fun trash(): TrashDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun openWith(): OpenWithDao
    abstract fun mediaPositions(): MediaPositionDao
    abstract fun remoteConnections(): RemoteConnectionDao
    abstract fun documentPositions(): DocumentPositionDao
}
