package net.lenni0451.fileexplorer.elevated

import net.lenni0451.fileexplorer.vfs.local.ElevatedEntry
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files

/** How [ElevatedFileService] sends file entries: each one after a `true`, the end of a list as `false`. */
internal object ElevatedProtocol {
    fun writeEntry(out: DataOutputStream, file: File) {
        val dir = file.isDirectory
        out.writeBoolean(true)
        out.writeUTF(file.name)
        out.writeBoolean(dir)
        out.writeLong(if (dir) -1 else file.length())
        out.writeLong(file.lastModified())
        out.writeBoolean(Files.isSymbolicLink(file.toPath()))
        out.writeBoolean(file.canWrite())
        out.writeInt(if (dir) file.list()?.size ?: -1 else -1)
    }

    fun writeEnd(out: DataOutputStream) = out.writeBoolean(false)

    /** The next entry, or null at the end of a list. */
    fun readEntry(input: DataInputStream): ElevatedEntry? {
        if (!input.readBoolean()) return null
        return ElevatedEntry(
            name = input.readUTF(),
            isDirectory = input.readBoolean(),
            size = input.readLong(),
            lastModified = input.readLong(),
            isSymlink = input.readBoolean(),
            canWrite = input.readBoolean(),
            childCount = input.readInt().takeIf { it >= 0 },
        )
    }
}
