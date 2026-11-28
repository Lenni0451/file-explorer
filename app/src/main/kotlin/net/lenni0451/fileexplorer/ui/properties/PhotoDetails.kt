package net.lenni0451.fileexplorer.ui.properties

import android.graphics.BitmapFactory
import androidx.annotation.StringRes
import androidx.exifinterface.media.ExifInterface
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.math.roundToInt

/** One line of photo details: a label, its value, and for the location the coordinates to open in a map. */
data class PhotoDetail(@StringRes val label: Int, val value: String, val geo: Pair<Double, Double>? = null)

/**
 * What a picture's metadata says: size in pixels, when and with what it was taken, exposure, place. Reads only
 * the start of the file (headers), so it is quick on network shares too.
 */
internal object PhotoDetails {
    suspend fun read(registry: VfsRegistry, entry: FileEntry): List<PhotoDetail> {
        if (entry.isDirectory || entry.kind != FileKind.IMAGE) return emptyList()
        val fs = registry.fileSystemFor(entry.path)
        val details = mutableListOf<PhotoDetail>()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { fs.openRead(entry.path).use { BitmapFactory.decodeStream(it, null, bounds) } }
        val exif = runCatching { fs.openRead(entry.path).use { ExifInterface(it) } }.getOrNull()

        // EXIF's own size, turned like the picture is shown; else the decoder's.
        var width = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_WIDTH, 0)?.takeIf { it > 0 } ?: bounds.outWidth
        var height = exif?.getAttributeInt(ExifInterface.TAG_IMAGE_LENGTH, 0)?.takeIf { it > 0 } ?: bounds.outHeight
        if (exif?.rotationDegrees == 90 || exif?.rotationDegrees == 270) width = height.also { height = width }
        if (width > 0 && height > 0) {
            val megapixels = width.toLong() * height / 1_000_000.0
            details += PhotoDetail(R.string.photo_dimensions, "$width × $height" + if (megapixels >= 0.1) " (%.1f MP)".format(megapixels) else "")
        }
        exif ?: return details

        exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let(::parseDate)?.let {
            details += PhotoDetail(R.string.photo_taken, it)
        }
        val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim().orEmpty()
        val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim().orEmpty()
        val camera = if (model.startsWith(make, ignoreCase = true)) model else listOf(make, model).filter { it.isNotEmpty() }.joinToString(" ")
        if (camera.isNotEmpty()) details += PhotoDetail(R.string.photo_camera, camera)
        exif.getAttribute(ExifInterface.TAG_LENS_MODEL)?.trim()?.takeIf { it.isNotEmpty() }?.let { details += PhotoDetail(R.string.photo_lens, it) }

        exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let {
            val text = if (it < 1) "1/${(1 / it).roundToInt()} s" else "%.1f s".format(it)
            details += PhotoDetail(R.string.photo_exposure, text)
        }
        exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0).takeIf { it > 0 }?.let {
            details += PhotoDetail(R.string.photo_aperture, "f/%.1f".format(it))
        }
        exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0).takeIf { it > 0 }?.let {
            details += PhotoDetail(R.string.photo_iso, it.toString())
        }
        exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let {
            details += PhotoDetail(R.string.photo_focal_length, "%.1f mm".format(it).replace(".0 mm", " mm"))
        }
        exif.getAttribute(ExifInterface.TAG_FLASH)?.toIntOrNull()?.let {
            details += PhotoDetail(R.string.photo_flash, if (it and 1 == 1) "✓" else "–")
        }
        exif.latLong?.let { (lat, lon) ->
            details += PhotoDetail(R.string.photo_location, "%.5f, %.5f".format(Locale.ROOT, lat, lon), geo = lat to lon)
        }
        return details
    }

    private fun parseDate(raw: String): String? = runCatching {
        val date = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.ROOT).parse(raw) ?: return null
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(date)
    }.getOrNull()
}
