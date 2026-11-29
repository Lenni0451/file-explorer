package net.lenni0451.fileexplorer.player

import androidx.media3.common.Tracks
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** The tracks of the item with [mediaId] as the player itself sees them, i.e. with their tags. */
data class ItemTracks(val mediaId: String, val tracks: Tracks)

/**
 * What the playback service knows and a media controller isn't told (tags, decoders), for the info panel.
 * Service and UI share the process.
 */
@Singleton
class PlaybackDetails @Inject constructor() {
    val tracks = MutableStateFlow<ItemTracks?>(null)
    val videoDecoder = MutableStateFlow<String?>(null)
    val audioDecoder = MutableStateFlow<String?>(null)
}
