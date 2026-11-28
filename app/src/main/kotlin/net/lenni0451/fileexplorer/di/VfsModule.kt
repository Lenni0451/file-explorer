package net.lenni0451.fileexplorer.di

import net.lenni0451.fileexplorer.vfs.webdav.WebDavFileSystemProvider
import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import net.lenni0451.fileexplorer.data.ConnectionRepository
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.data.RemoteProviders
import net.lenni0451.fileexplorer.vfs.ftp.FtpFileSystemProvider
import net.lenni0451.fileexplorer.vfs.remote.ConnectionSource
import net.lenni0451.fileexplorer.vfs.sftp.SftpFileSystemProvider
import net.lenni0451.fileexplorer.vfs.smb.SmbFileSystemProvider
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.archive.ArchiveFileSystem
import net.lenni0451.fileexplorer.vfs.local.ContentFileSystem
import net.lenni0451.fileexplorer.vfs.local.LocalFileSystem
import net.lenni0451.fileexplorer.vfs.media.LibraryFileSystem
import java.io.File
import net.lenni0451.fileexplorer.elevated.ElevatedAccessManager
import net.lenni0451.fileexplorer.vfs.local.ElevatedAccess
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
        remote: RemoteProviders,
    ): VfsRegistry = VfsRegistry(listOf(local, library, archives, content) + remote.all)

    /** Shizuku or root, for the folders Android keeps apps out of. */
    @Provides
    fun provideElevatedAccess(manager: ElevatedAccessManager): ElevatedAccess = manager

    @Provides
    @Singleton
    fun provideRemoteProviders(connections: Provider<ConnectionRepository>): RemoteProviders {
        // Resolved lazily: the repository itself needs the providers to reset sessions.
        val source = ConnectionSource { id -> connections.get().connection(id) }
        return RemoteProviders(listOf(SmbFileSystemProvider(source), FtpFileSystemProvider(source), SftpFileSystemProvider(source), WebDavFileSystemProvider(source)))
    }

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
