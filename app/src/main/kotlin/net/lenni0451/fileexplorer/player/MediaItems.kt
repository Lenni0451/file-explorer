package net.lenni0451.fileexplorer.player

import androidx.core.net.toUri
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.toFile
import java.util.UUID

/** Converts files to [MediaItem]s. The media id is always the file's VfsPath string. */
object MediaItems {
    private val subtitleMimes = mapOf(
        "srt" to MimeTypes.APPLICATION_SUBRIP,
        "vtt" to MimeTypes.TEXT_VTT,
        "ass" to MimeTypes.TEXT_SSA,
        "ssa" to MimeTypes.TEXT_SSA,
        "ttml" to MimeTypes.APPLICATION_TTML,
    )

    /**
     * [siblings] is the folder content, used to find sidecar subtitles (`movie.srt`, `movie.en.srt`) for videos.
     */
    fun from(entry: FileEntry, siblings: List<FileEntry>, video: Boolean? = null, name: String? = null): MediaItem {
        val isVideo = video ?: (entry.kind == FileKind.VIDEO)
        val baseName = (name ?: entry.name).substringBeforeLast('.')
        val metadata = MediaMetadata.Builder()
            // Display title only: a title from the file's tags (if any) still wins for "title".
            .setDisplayTitle(baseName)
            .setMediaType(if (isVideo) MediaMetadata.MEDIA_TYPE_VIDEO else MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            // Tells queue entries apart, also when the same file is queued twice.
            .setExtras(Bundle().apply { putString(KEY_UID, UUID.randomUUID().toString()) })
            .build()
        val builder = MediaItem.Builder()
            .setMediaId(entry.path.toString())
            .setUri(uriFor(entry.path))
            .setMediaMetadata(metadata)
        if (isVideo) {
            builder.setSubtitleConfigurations(sidecarSubtitles(baseName, siblings))
        }
        return builder.build()
    }

    fun uriFor(path: VfsPath): Uri = when (path.scheme) {
        VfsPath.SCHEME_FILE -> Uri.fromFile(path.toFile())
        // Shared by another app: the player reads content URIs itself.
        "content" -> path.toString().toUri()
        else -> VfsDataSource.uriFor(path)
    }

    fun pathOf(item: MediaItem?): VfsPath? = item?.mediaId?.let { runCatching { VfsPath.parse(it) }.getOrNull() }

    /** Identity of a queue entry; survives reordering. */
    fun uidOf(item: MediaItem): String? = item.mediaMetadata.extras?.getString(KEY_UID)

    private const val KEY_UID = "fe.uid"

    fun isVideo(item: MediaItem?): Boolean = item?.mediaMetadata?.mediaType == MediaMetadata.MEDIA_TYPE_VIDEO

    private fun sidecarSubtitles(baseName: String, siblings: List<FileEntry>): List<MediaItem.SubtitleConfiguration> =
        siblings.mapNotNull { sibling ->
            val mime = subtitleMimes[sibling.extension] ?: return@mapNotNull null
            val name = sibling.name.substringBeforeLast('.')
            // "movie.srt" or "movie.<language>.srt"
            val language = when {
                name == baseName -> null
                name.startsWith("$baseName.") -> name.removePrefix("$baseName.")
                else -> return@mapNotNull null
            }
            MediaItem.SubtitleConfiguration.Builder(uriFor(sibling.path))
                .setMimeType(mime)
                .setLanguage(language)
                .setLabel(sibling.name)
                .build()
        }
}
