package net.lenni0451.fileexplorer.core.data.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.lenni0451.fileexplorer.core.data.db.ExternalEditDao
import net.lenni0451.fileexplorer.core.data.db.AppDatabase
import net.lenni0451.fileexplorer.core.data.db.BookmarkDao
import net.lenni0451.fileexplorer.core.data.db.DocumentPositionDao
import net.lenni0451.fileexplorer.core.data.db.FolderViewOverrideDao
import net.lenni0451.fileexplorer.core.data.db.MediaPositionDao
import net.lenni0451.fileexplorer.core.data.db.OpenWithDao
import net.lenni0451.fileexplorer.core.data.db.RemoteConnectionDao
import net.lenni0451.fileexplorer.core.data.db.TrashDao
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides
    @Singleton
    fun provideSettingsDataStore(@ApplicationContext context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile("settings") })

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "file_explorer.db").build()

    @Provides
    fun provideFolderViewOverrideDao(db: AppDatabase): FolderViewOverrideDao = db.folderViewOverrides()

    @Provides
    fun provideTrashDao(db: AppDatabase): TrashDao = db.trash()

    @Provides
    fun provideBookmarkDao(db: AppDatabase): BookmarkDao = db.bookmarks()

    @Provides
    fun provideOpenWithDao(db: AppDatabase): OpenWithDao = db.openWith()

    @Provides
    fun provideMediaPositionDao(db: AppDatabase): MediaPositionDao = db.mediaPositions()

    @Provides
    fun provideRemoteConnectionDao(db: AppDatabase): RemoteConnectionDao = db.remoteConnections()

    @Provides
    fun provideExternalEditDao(db: AppDatabase): ExternalEditDao = db.externalEdits()

    @Provides
    fun provideDocumentPositionDao(db: AppDatabase): DocumentPositionDao = db.documentPositions()
}
