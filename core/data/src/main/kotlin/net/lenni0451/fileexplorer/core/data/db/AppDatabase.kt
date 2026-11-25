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
    ],
    version = 3,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun folderViewOverrides(): FolderViewOverrideDao
    abstract fun trash(): TrashDao
    abstract fun bookmarks(): BookmarkDao
    abstract fun openWith(): OpenWithDao
    abstract fun mediaPositions(): MediaPositionDao
}
