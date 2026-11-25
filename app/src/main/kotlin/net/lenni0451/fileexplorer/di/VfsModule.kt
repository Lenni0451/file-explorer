package net.lenni0451.fileexplorer.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import net.lenni0451.fileexplorer.vfs.media.LibraryFileSystem
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object VfsModule {
    @Provides
    @Singleton
    fun provideVfsRegistry(local: LocalFileSystem, library: LibraryFileSystem): VfsRegistry = VfsRegistry(listOf(local, library))
}
