package net.lenni0451.fileexplorer.ui.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.ops.SafeWrite
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.local.toFile
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Turns pictures by 90°. JPEGs only get their EXIF orientation changed (lossless, instant, the pixels stay as
 * they are); PNGs are turned and saved again (PNG is lossless too). Other formats would lose quality or
 * animation, so they aren't offered.
 */
internal object ImageRotation {
    private val supported = setOf("image/jpeg", "image/png")

    fun canRotate(registry: VfsRegistry, entry: FileEntry): Boolean =
        entry.mimeType in supported && entry.path.scheme != "content" &&
            runCatching { Capability.WRITE in registry.fileSystemFor(entry.path).capabilities }.getOrDefault(false)

    /** Rotates [entry] by [degrees] (90 or -90); [scratch] is a folder for the temporary copy. */
    suspend fun rotate(registry: VfsRegistry, entry: FileEntry, degrees: Int, scratch: File) = withContext(Dispatchers.IO) {
        val fs = registry.fileSystemFor(entry.path)
        val original = fs.openRead(entry.path).use { it.readBytes() }
        val rotated = when (entry.mimeType) {
            "image/jpeg" -> rotateJpeg(original, degrees, scratch)
            "image/png" -> rotatePng(original, degrees)
            else -> throw VfsException.Unsupported("rotating ${entry.mimeType}")
        }
        SafeWrite.replace(fs, entry.path, rotated, if (entry.path.scheme == VfsPath.SCHEME_FILE) entry.path.toFile() else null)
    }

    private fun rotateJpeg(bytes: ByteArray, degrees: Int, scratch: File): ByteArray {
        val temp = File.createTempFile("rotate", ".jpg", scratch)
        try {
            temp.writeBytes(bytes)
            ExifInterface(temp).apply {
                rotate(degrees)
                saveAttributes()
            }
            return temp.readBytes()
        } finally {
            temp.delete()
        }
    }

    private fun rotatePng(bytes: ByteArray, degrees: Int): ByteArray {
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw VfsException.Io("Not a readable picture")
        val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
        bitmap.recycle()
        return ByteArrayOutputStream().use { out ->
            turned.compress(Bitmap.CompressFormat.PNG, 100, out)
            turned.recycle()
            out.toByteArray()
        }
    }
}
