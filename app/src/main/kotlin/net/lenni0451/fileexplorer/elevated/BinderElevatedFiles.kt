package net.lenni0451.fileexplorer.elevated

import android.os.ParcelFileDescriptor
import android.os.RemoteException
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.ElevatedEntry
import net.lenni0451.fileexplorer.vfs.local.ElevatedFiles
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

/** [ElevatedFiles] backed by an [ElevatedFileService] in another process. */
internal class BinderElevatedFiles(private val service: IElevatedFileService) : ElevatedFiles {
    override fun list(path: String): List<ElevatedEntry> = call(path) {
        DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(service.list(path)).buffered()).use { input ->
            try {
                generateSequence { ElevatedProtocol.readEntry(input) }.toList()
            } catch (e: EOFException) {
                throw VfsException.Io("Listing $path broke off", e)
            }
        }
    }

    override fun stat(path: String): ElevatedEntry? = call(path) {
        service.stat(path)?.let { ElevatedProtocol.readEntry(DataInputStream(ByteArrayInputStream(it))) }
    }

    override fun readLink(path: String): String? = call(path) { service.readLink(path) }

    override fun openRead(path: String, offset: Long): InputStream = call(path) {
        ParcelFileDescriptor.AutoCloseInputStream(service.openRead(path)).also {
            if (offset > 0) (it as FileInputStream).channel.position(offset)
        }
    }

    override fun openWrite(path: String, append: Boolean): OutputStream = call(path) {
        ParcelFileDescriptor.AutoCloseOutputStream(service.openWrite(path, append)) as FileOutputStream
    }

    override fun createDirectory(path: String) = call(path) { service.createDirectory(path) }
    override fun createFile(path: String) = call(path) { service.createFile(path) }
    override fun delete(path: String) = call(path) { service.delete(path) }
    override fun rename(from: String, to: String) = call(from) { service.rename(from, to) }
    override fun usableSpace(path: String): Long = call(path) { service.usableSpace(path) }
    override fun copyPermissions(from: String, to: String) = call(to) { service.copyPermissions(from, to) }

    /** Turns the service's failures into the VFS's. */
    private inline fun <T> call(path: String, block: () -> T): T {
        val vfsPath = VfsPath.local(path)
        return try {
            block()
        } catch (e: IllegalStateException) {
            val message = e.message.orEmpty()
            throw when (message.substringBefore(':')) {
                "notfound" -> VfsException.NotFound(vfsPath)
                "denied" -> VfsException.AccessDenied(vfsPath)
                "exists" -> VfsException.AlreadyExists(vfsPath)
                else -> VfsException.Io(message.substringAfter(':'), e)
            }
        } catch (e: RemoteException) {
            throw VfsException.Io("Extended access was lost", e)
        }
    }
}
