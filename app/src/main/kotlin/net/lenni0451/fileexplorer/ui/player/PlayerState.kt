package net.lenni0451.fileexplorer.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import kotlinx.coroutines.delay
import net.lenni0451.fileexplorer.player.MediaItems

/** Compose-observable mirror of a [Player]. */
@Stable
class PlayerUiState(private val player: Player) {
    var isPlaying by mutableStateOf(false)
        private set
    var playbackState by mutableIntStateOf(Player.STATE_IDLE)
        private set
    var item by mutableStateOf<MediaItem?>(null)
        private set
    var metadata by mutableStateOf(MediaMetadata.EMPTY)
        private set
    var duration by mutableLongStateOf(C.TIME_UNSET)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var videoSize by mutableStateOf(VideoSize.UNKNOWN)
        private set
    var tracks by mutableStateOf(Tracks.EMPTY)
        private set
    var cues by mutableStateOf<List<Cue>>(emptyList())
        private set
    var hasPrevious by mutableStateOf(false)
        private set
    var hasNext by mutableStateOf(false)
        private set
    var index by mutableIntStateOf(0)
        private set
    var count by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<PlaybackException?>(null)
        private set

    /** Changes whenever the queue changes (items added, removed or moved). */
    var timeline by mutableIntStateOf(0)
        private set

    fun timelineChanged() {
        timeline++
    }

    val isVideo: Boolean get() = MediaItems.isVideo(item)
    val title: String get() = (metadata.title ?: metadata.displayTitle ?: item?.mediaId.orEmpty()).toString()
    val subtitle: String? get() = listOfNotNull(metadata.artist, metadata.albumTitle).joinToString(" · ").ifEmpty { null }

    fun update() {
        isPlaying = player.isPlaying
        playbackState = player.playbackState
        item = player.currentMediaItem
        metadata = player.mediaMetadata
        duration = player.duration
        position = player.currentPosition
        videoSize = player.videoSize
        tracks = player.currentTracks
        cues = player.currentCues.cues
        hasPrevious = player.hasPreviousMediaItem()
        hasNext = player.hasNextMediaItem()
        index = player.currentMediaItemIndex
        count = player.mediaItemCount
        error = player.playerError
    }

    fun updatePosition() {
        position = player.currentPosition
        duration = player.duration
    }
}

@Composable
fun rememberPlayerUiState(player: Player): PlayerUiState {
    val state = remember(player) { PlayerUiState(player).apply { update() } }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                state.update()
                if (events.contains(Player.EVENT_TIMELINE_CHANGED)) state.timelineChanged()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    LaunchedEffect(player, state.isPlaying) {
        while (true) {
            state.updatePosition()
            // Every frame while playing, so the seek bar glides instead of stepping (frames pause while hidden).
            if (state.isPlaying) withFrameMillis {} else delay(1_000)
        }
    }
    return state
}
