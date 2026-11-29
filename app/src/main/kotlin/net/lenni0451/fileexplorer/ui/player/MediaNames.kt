package net.lenni0451.fileexplorer.ui.player

import androidx.annotation.StringRes
import net.lenni0451.fileexplorer.R
import java.util.Locale

/** Readable names for what media files declare as MIME types, codec strings and tag keys. */
internal object MediaNames {
    private val codecs = mapOf(
        "video/avc" to "H.264 (AVC)",
        "video/hevc" to "H.265 (HEVC)",
        "video/av01" to "AV1",
        "video/x-vnd.on2.vp8" to "VP8",
        "video/x-vnd.on2.vp9" to "VP9",
        "video/mp4v-es" to "MPEG-4 Visual",
        "video/mpeg2" to "MPEG-2",
        "video/mpeg" to "MPEG-1",
        "video/3gpp" to "H.263",
        "video/dolby-vision" to "Dolby Vision",
        "video/wvc1" to "VC-1",
        "video/mjpeg" to "Motion JPEG",
        "audio/mpeg" to "MP3",
        "audio/mpeg-l1" to "MPEG Layer I",
        "audio/mpeg-l2" to "MP2",
        "audio/mp4a-latm" to "AAC",
        "audio/opus" to "Opus",
        "audio/vorbis" to "Vorbis",
        "audio/flac" to "FLAC",
        "audio/alac" to "ALAC",
        "audio/raw" to "PCM",
        "audio/ac3" to "Dolby Digital (AC-3)",
        "audio/eac3" to "Dolby Digital Plus (E-AC-3)",
        "audio/eac3-joc" to "Dolby Atmos (E-AC-3 JOC)",
        "audio/ac4" to "Dolby AC-4",
        "audio/true-hd" to "Dolby TrueHD",
        "audio/vnd.dts" to "DTS",
        "audio/vnd.dts.hd" to "DTS-HD",
        "audio/vnd.dts.uhd;profile=p2" to "DTS:X",
        "audio/3gpp" to "AMR narrowband",
        "audio/amr-wb" to "AMR wideband",
        "audio/g711-alaw" to "G.711 A-law",
        "audio/g711-mlaw" to "G.711 µ-law",
        "application/x-subrip" to "SubRip (SRT)",
        "text/vtt" to "WebVTT",
        "text/x-ssa" to "SubStation Alpha",
        "application/ttml+xml" to "TTML",
        "application/x-mp4-vtt" to "WebVTT (MP4)",
        "application/x-quicktime-tx3g" to "Timed text (TX3G)",
        "application/pgs" to "PGS (bitmap)",
        "application/vobsub" to "VobSub (bitmap)",
        "application/dvbsubs" to "DVB subtitles",
        "application/cea-608" to "CEA-608 captions",
        "application/cea-708" to "CEA-708 captions",
    )

    private val containers = mapOf(
        "video/mp4" to "MP4",
        "audio/mp4" to "MP4 audio",
        "video/x-matroska" to "Matroska (MKV)",
        "audio/x-matroska" to "Matroska audio",
        "video/webm" to "WebM",
        "audio/webm" to "WebM audio",
        "video/mp2t" to "MPEG transport stream",
        "video/mp2p" to "MPEG program stream",
        "video/x-msvideo" to "AVI",
        "video/x-flv" to "FLV",
        "audio/mpeg" to "MP3",
        "audio/flac" to "FLAC",
        "audio/ogg" to "Ogg",
        "audio/wav" to "WAV",
        "audio/amr" to "AMR",
        "audio/mp4a-latm" to "AAC (ADTS)",
        "audio/ac3" to "AC-3",
        "audio/ac4" to "AC-4",
        "audio/midi" to "MIDI",
    )

    fun codec(mimeType: String): String = codecs[mimeType] ?: mimeType.substringAfter('/')

    fun container(mimeType: String): String = containers[mimeType] ?: mimeType

    /**
     * Profile (and level) out of an RFC 6381 codec string like `avc1.64001F`, for the codecs where it says
     * something to people; null for the others and for strings that don't parse.
     */
    fun profile(codecString: String?): String? {
        val parts = codecString?.split('.') ?: return null
        return when (parts[0].lowercase(Locale.ROOT)) {
            "avc1", "avc3" -> avcProfile(parts.getOrNull(1))
            "hvc1", "hev1" -> hevcProfile(parts)
            "mp4a" -> if (parts.getOrNull(1) == "40") aacProfile(parts.getOrNull(2)) else null
            "av01" -> av1Profile(parts)
            "vp09" -> parts.getOrNull(1)?.toIntOrNull()?.let { "Profile $it" }
            else -> null
        }
    }

    private fun avcProfile(hex: String?): String? {
        if (hex == null || hex.length != 6) return null
        val profile = hex.substring(0, 2).toIntOrNull(16) ?: return null
        val level = hex.substring(4, 6).toIntOrNull(16) ?: return null
        val name = when (profile) {
            66 -> "Baseline"
            77 -> "Main"
            88 -> "Extended"
            100 -> "High"
            110 -> "High 10"
            122 -> "High 4:2:2"
            244 -> "High 4:4:4"
            else -> "Profile $profile"
        }
        return "$name, level ${levelText(level)}"
    }

    private fun hevcProfile(parts: List<String>): String? {
        val profile = parts.getOrNull(1)?.trimStart('A', 'B', 'C')?.toIntOrNull() ?: return null
        val name = when (profile) {
            1 -> "Main"
            2 -> "Main 10"
            3 -> "Main Still Picture"
            else -> "Profile $profile"
        }
        // "L93" (main tier) or "H120" (high tier); the number is the level times 30.
        val level = parts.getOrNull(3)?.drop(1)?.toIntOrNull() ?: return name
        val tier = if (parts[3].startsWith("H")) " (high tier)" else ""
        return "$name, level ${levelText(level / 3)}$tier"
    }

    private fun aacProfile(objectType: String?): String? = when (objectType?.toIntOrNull()) {
        1 -> "Main"
        2 -> "LC"
        5 -> "HE (SBR)"
        29 -> "HE v2 (SBR + PS)"
        42 -> "xHE (USAC)"
        else -> null
    }

    private fun av1Profile(parts: List<String>): String? = when (parts.getOrNull(1)?.toIntOrNull()) {
        0 -> "Main"
        1 -> "High"
        2 -> "Professional"
        else -> null
    }

    /** Levels are given as ten times their number: 31 is "3.1", 40 is "4". */
    private fun levelText(tenfold: Int) = if (tenfold % 10 == 0) "${tenfold / 10}" else "${tenfold / 10}.${tenfold % 10}"

    /** The tags people know, under the names ID3, Vorbis comments and MP4 give them. */
    enum class Tag(@StringRes val label: Int, vararg val keys: String) {
        TITLE(R.string.tag_title, "TIT2", "TT2", "TITLE"),
        ARTIST(R.string.tag_artist, "TPE1", "TP1", "ARTIST"),
        ALBUM(R.string.tag_album, "TALB", "TAL", "ALBUM"),
        ALBUM_ARTIST(R.string.tag_album_artist, "TPE2", "TP2", "ALBUMARTIST", "ALBUM_ARTIST", "ALBUM ARTIST"),
        COMPOSER(R.string.tag_composer, "TCOM", "TCM", "COMPOSER"),
        GENRE(R.string.tag_genre, "TCON", "TCO", "GENRE"),
        DATE(R.string.tag_date, "TDRC", "TYER", "TYE", "TDRL", "DATE", "YEAR"),
        TRACK(R.string.tag_track, "TRCK", "TRK", "TRACKNUMBER", "TRACK"),
        DISC(R.string.tag_disc, "TPOS", "TPA", "DISCNUMBER", "DISC"),
        COMMENT(R.string.tag_comment, "COMM", "COM", "COMMENT", "DESCRIPTION"),
        ENCODER(R.string.tag_encoder, "TSSE", "TSS", "TENC", "ENCODER"),
        COPYRIGHT(R.string.tag_copyright, "TCOP", "TCR", "COPYRIGHT"),
        PUBLISHER(R.string.tag_publisher, "TPUB", "TPB", "PUBLISHER", "ORGANIZATION"),
        BPM(R.string.tag_bpm, "TBPM", "TBP", "BPM"),
        LYRICS(R.string.tag_lyrics, "USLT", "ULT", "LYRICS", "UNSYNCEDLYRICS"),
    }

    fun tag(key: String): Tag? {
        val upper = key.uppercase(Locale.ROOT)
        return Tag.entries.firstOrNull { upper in it.keys }
    }
}
