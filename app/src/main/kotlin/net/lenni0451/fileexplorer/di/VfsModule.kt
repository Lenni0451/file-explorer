package net.lenni0451.fileexplorer.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.archive.ArchiveFileSystem
import net.lenni0451.fileexplorer.vfs.local.ContentFileSystem
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import net.lenni0451.fileexplorer.vfs.media.LibraryFileSystem
import java.io.File
import javax.inject.Provider
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object VfsModule {
    @Provides
    @Singleton
    fun provideVfsRegistry(
        local: LocalFileSystem,
        library: LibraryFileSystem,
        archives: ArchiveFileSystem,
        content: ContentFileSystem,
    ): VfsRegistry = VfsRegistry(listOf(local, library, archives, content))

    /** Archives that aren't local files (e.g. inside other archives) are read from a cached copy. */
    @Provides
    @Singleton
    fun provideArchiveFileSystem(@ApplicationContext context: Context, copies: Provider<LocalCopies>): ArchiveFileSystem {
        val temp = File(context.cacheDir, "archive-entries")
        // Spooled entries are deleted when closed; whatever survived a crash is stale.
        temp.deleteRecursively()
        return ArchiveFileSystem(localFile = { copies.get().fileFor(it) }, tempDir = temp)
    }
}
