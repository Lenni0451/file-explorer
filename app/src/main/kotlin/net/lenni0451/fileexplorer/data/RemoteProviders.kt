package net.lenni0451.fileexplorer.data

import net.lenni0451.fileexplorer.core.model.RemoteConnection
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.remote.RemoteFileSystemProvider

/** The remote protocol providers, for things beyond file access: start folder, connection test, session reset. */
class RemoteProviders(val all: List<RemoteFileSystemProvider>) {
    private val byProtocol = all.associateBy { it.protocol }

    fun of(protocol: RemoteProtocol): RemoteFileSystemProvider = byProtocol.getValue(protocol)

    suspend fun startPath(connection: RemoteConnection): VfsPath = of(connection.protocol).startPath(connection)

    suspend fun test(connection: RemoteConnection) = of(connection.protocol).test(connection)

    fun invalidate(id: Long) = byProtocol.values.forEach { it.invalidate(id) }
}
