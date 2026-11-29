package net.lenni0451.fileexplorer.ui.player

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.BitmapFactory
import android.text.format.Formatter
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.MdtaMetadataEntry
import androidx.media3.container.Mp4LocationData
import androidx.media3.container.Mp4TimestampData
import androidx.media3.extractor.metadata.flac.PictureFrame
import androidx.media3.extractor.metadata.id3.ApicFrame
import androidx.media3.extractor.metadata.id3.CommentFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.player.MediaItems
import net.lenni0451.fileexplorer.ui.common.formatDate
import net.lenni0451.fileexplorer.ui.common.formatSize
import net.lenni0451.fileexplorer.ui.properties.PropRow
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import java.text.NumberFormat
import java.util.Locale

private data class InfoRow(val label: String, val value: String, val geo: Pair<Double, Double>? = null)

private data class InfoSection(val title: String, val rows: List<InfoRow>)

/** Everything about the current item's file: container, tracks and their codecs, tags. */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaInfoSheet(state: PlayerUiState, onDismiss: () -> Unit, viewModel: MediaInfoViewModel = hiltViewModel()) {
    val path = MediaItems.pathOf(state.item) ?: return
    // Follows the queue: the next item's details replace these.
    LaunchedEffect(path) { viewModel.load(path) }
    val entry = viewModel.entry.collectAsStateWithLifecycle().value?.takeIf { it.path == path }
    val itemTracks by viewModel.details.tracks.collectAsStateWithLifecycle()
    val tracks = itemTracks?.takeIf { it.mediaId == state.item?.mediaId }?.tracks
    val videoDecoder by viewModel.details.videoDecoder.collectAsStateWithLifecycle()
    val audioDecoder by viewModel.details.audioDecoder.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val duration = state.duration.takeIf { it > 0 }
    val sections = remember(path, entry, tracks, duration, videoDecoder, audioDecoder, resources) {
        sections(context, resources, path, entry, duration, tracks, videoDecoder, audioDecoder)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            Text(stringResource(R.string.player_info), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = 4.dp))
            sections.forEach { section ->
                Text(
                    section.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                )
                section.rows.forEach { row ->
                    val geo = row.geo
                    PropRow(
                        row.label,
                        row.value,
                        // The place opens in a maps app.
                        onClick = geo?.let { (lat, lon) ->
                            { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "geo:$lat,$lon?q=$lat,$lon".toUri())) } }
                        },
                    )
                }
            }
            when {
                tracks != null -> Unit
                state.error != null -> Text(
                    stringResource(R.string.media_info_unreadable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 16.dp),
                )
                else -> CircularProgressIndicator(Modifier.padding(top = 16.dp))
            }
        }
    }
}

@OptIn(UnstableApi::class)
private fun sections(
    context: Context,
    resources: Resources,
    path: VfsPath,
    entry: FileEntry?,
    durationMs: Long?,
    tracks: Tracks?,
    videoDecoder: String?,
    audioDecoder: String?,
): List<InfoSection> {
    val groups = tracks?.groups.orEmpty()
    val formats = groups.flatMap { group -> (0 until group.length).map(group::getTrackFormat) }
    val result = mutableListOf(general(context, resources, path, entry, durationMs, formats))

    fun trackSections(type: Int, title: Int, decoder: String?) {
        val ofType = groups.filter { it.type == type }.flatMap { group ->
            (0 until group.length).map { group.getTrackFormat(it) to group.isTrackSelected(it) }
        }
        ofType.forEachIndexed { i, (format, selected) ->
            val name = resources.getString(title)
            var heading = if (ofType.size > 1) resources.getString(R.string.media_info_track_title, name, i + 1) else name
            if (selected && ofType.size > 1) heading = resources.getString(R.string.media_info_playing, heading)
            val rows = trackRows(resources, format).toMutableList()
            if (selected && decoder != null) rows += InfoRow(resources.getString(R.string.media_info_decoder), decoder)
            result += InfoSection(heading, rows)
        }
    }
    trackSections(C.TRACK_TYPE_VIDEO, R.string.media_info_video, videoDecoder)
    trackSections(C.TRACK_TYPE_AUDIO, R.string.media_info_audio, audioDecoder)
    trackSections(C.TRACK_TYPE_TEXT, R.string.media_info_subtitles, null)

    val tags = tagRows(context, resources, formats)
    if (tags.isNotEmpty()) result += InfoSection(resources.getString(R.string.media_info_tags), tags)
    return result
}

private fun general(
    context: Context,
    resources: Resources,
    path: VfsPath,
    entry: FileEntry?,
    durationMs: Long?,
    formats: List<Format>,
): InfoSection {
    val rows = mutableListOf<InfoRow>()
    fun add(label: Int, value: String?) {
        if (!value.isNullOrEmpty()) rows += InfoRow(resources.getString(label), value)
    }
    add(R.string.media_info_name, entry?.name ?: path.name)
    add(R.string.props_location, path.parent?.path)
    add(R.string.media_info_container, containerOf(formats) ?: entry?.mimeType)
    add(R.string.media_info_duration, durationMs?.let(::formatTime))
    val size = entry?.size?.takeIf { it >= 0 }
    add(R.string.props_size, size?.let { formatSize(context, it) })
    if (size != null && durationMs != null) add(R.string.media_info_overall_bitrate, bitrate(context, size * 8_000 / durationMs))
    add(R.string.props_modified, entry?.let { formatDate(context, it.lastModified) })
    return InfoSection(resources.getString(R.string.media_info_general), rows)
}

@OptIn(UnstableApi::class)
private fun containerOf(tracks: List<Format>): String? =
    tracks.firstNotNullOfOrNull { it.containerMimeType }?.let(MediaNames::container)

/** "128 kbit/s" or "4.5 Mbit/s". */
private fun bitrate(context: Context, bitsPerSecond: Long): String {
    val number = NumberFormat.getNumberInstance(context.resources.configuration.locales[0]).apply { maximumFractionDigits = 1 }
    return if (bitsPerSecond >= 1_000_000) "${number.format(bitsPerSecond / 1_000_000.0)} Mbit/s"
    else "${number.format(bitsPerSecond / 1_000)} kbit/s"
}

@OptIn(UnstableApi::class)
private fun trackRows(resources: Resources, format: Format): List<InfoRow> {
    val rows = mutableListOf<InfoRow>()
    fun add(label: Int, value: String?) {
        if (!value.isNullOrEmpty()) rows += InfoRow(resources.getString(label), value)
    }
    val locale = resources.configuration.locales[0]
    val number = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 3 }

    // Converted subtitles keep the original type in the codec string.
    val converted = format.sampleMimeType == MimeTypes.APPLICATION_MEDIA3_CUES
    val mime = if (converted) format.codecs else format.sampleMimeType
    add(R.string.media_info_codec, mime?.let(MediaNames::codec))
    if (!converted) add(R.string.media_info_profile, MediaNames.profile(format.codecs))

    if (format.width > 0 && format.height > 0) add(R.string.media_info_resolution, "${format.width} × ${format.height}")
    if (format.frameRate > 0) {
        add(R.string.media_info_frame_rate, resources.getString(R.string.media_info_frame_rate_value, number.format(format.frameRate)))
    }
    val color = format.colorInfo
    val dynamicRange = when {
        format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION -> "Dolby Vision"
        color?.colorTransfer == C.COLOR_TRANSFER_ST2084 -> "HDR (PQ)"
        color?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HDR (HLG)"
        color?.colorTransfer == C.COLOR_TRANSFER_SDR -> "SDR"
        else -> null
    }
    add(R.string.media_info_dynamic_range, dynamicRange)
    val colorParts = listOfNotNull(
        when (color?.colorSpace) {
            C.COLOR_SPACE_BT601 -> "BT.601"
            C.COLOR_SPACE_BT709 -> "BT.709"
            C.COLOR_SPACE_BT2020 -> "BT.2020"
            else -> null
        },
        color?.lumaBitdepth?.takeIf { it > 0 }?.let { resources.getString(R.string.media_info_bit_depth_value, it) },
    )
    add(R.string.media_info_color, colorParts.joinToString(" · "))
    if (format.rotationDegrees != 0) add(R.string.media_info_rotation, "${format.rotationDegrees}°")

    val channels = when (format.channelCount) {
        Format.NO_VALUE, 0 -> null
        1 -> resources.getString(R.string.player_track_mono)
        2 -> resources.getString(R.string.player_track_stereo)
        6 -> "5.1"
        8 -> "7.1"
        else -> format.channelCount.toString()
    }
    add(R.string.media_info_channels, channels)
    if (format.sampleRate > 0) add(R.string.media_info_sample_rate, "${number.format(format.sampleRate / 1000.0)} kHz")
    val bits = when (format.pcmEncoding) {
        C.ENCODING_PCM_8BIT -> 8
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
        else -> null
    }
    add(R.string.media_info_bit_depth, bits?.let { resources.getString(R.string.media_info_bit_depth_value, it) })

    val rate = format.averageBitrate.takeIf { it > 0 } ?: format.bitrate.takeIf { it > 0 }
    add(R.string.media_info_bitrate, rate?.let {
        if (it >= 1_000_000) "${NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(it / 1_000_000.0)} Mbit/s"
        else "${it / 1000} kbit/s"
    })
    val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
    add(R.string.media_info_language, language?.let { Locale.forLanguageTag(it).getDisplayName(locale) })
    add(R.string.media_info_label, format.label)
    return rows
}

/** The tags of all tracks (containers hang the file's tags onto them), each once. */
@OptIn(UnstableApi::class)
private fun tagRows(context: Context, resources: Resources, tracks: List<Format>): List<InfoRow> {
    val entries: List<Metadata.Entry> = tracks.flatMap { format ->
        format.metadata?.let { metadata -> (0 until metadata.length()).map(metadata::get) }.orEmpty()
    }
    val rows = mutableListOf<InfoRow>()
    fun add(key: String, value: String) {
        val text = value.trim()
        if (text.isEmpty()) return
        val label = MediaNames.tag(key)?.let { resources.getString(it.label) } ?: key
        rows += InfoRow(label, text)
    }
    fun cover(mimeType: String, data: ByteArray) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        val parts = listOfNotNull(
            mimeType.substringAfter('/').uppercase(Locale.ROOT).takeIf { it.isNotEmpty() },
            if (bounds.outWidth > 0) "${bounds.outWidth} × ${bounds.outHeight}" else null,
            Formatter.formatShortFileSize(context, data.size.toLong()),
        )
        rows += InfoRow(resources.getString(R.string.media_info_cover), parts.joinToString(" · "))
    }
    for (entry in entries) {
        when (entry) {
            // "TXXX" frames are free-form: their description is the name.
            is TextInformationFrame -> add(
                entry.description?.takeIf { entry.id == "TXXX" || entry.id == "TXX" || entry.id == "----" } ?: entry.id,
                entry.values.joinToString(", "),
            )
            is CommentFrame -> add(entry.description.ifEmpty { "COMM" }, entry.text)
            is VorbisComment -> add(entry.key, entry.value)
            is MdtaMetadataEntry -> if (entry.typeIndicator == MdtaMetadataEntry.TYPE_INDICATOR_STRING) {
                add(entry.key.substringAfterLast('.'), entry.value.decodeToString())
            }
            is ApicFrame -> cover(entry.mimeType, entry.pictureData)
            is PictureFrame -> cover(entry.mimeType, entry.pictureData)
            is Mp4TimestampData -> {
                // MP4 counts seconds from 1904; zero means the writer didn't say.
                val unixSeconds = entry.creationTimestampSeconds - MP4_EPOCH_OFFSET_SECONDS
                if (unixSeconds > 0) {
                    rows += InfoRow(resources.getString(R.string.media_info_recorded), formatDate(context, unixSeconds * 1000))
                }
            }
            is Mp4LocationData -> rows += InfoRow(
                resources.getString(R.string.photo_location),
                "%.5f, %.5f".format(Locale.ROOT, entry.latitude, entry.longitude),
                geo = entry.latitude.toDouble() to entry.longitude.toDouble(),
            )
        }
    }
    // The well-known tags first and in a fixed order, the rest as the file has them.
    val order = MediaNames.Tag.entries.map { resources.getString(it.label) }
    return rows.distinct().sortedBy { row -> order.indexOf(row.label).takeIf { it >= 0 } ?: order.size }
}

private const val MP4_EPOCH_OFFSET_SECONDS = 2_082_844_800L
