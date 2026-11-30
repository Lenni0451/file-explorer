package net.lenni0451.fileexplorer.player

import android.app.PendingIntent
import androidx.annotation.OptIn
import android.content.Context
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import net.lenni0451.fileexplorer.core.model.TimingSettings
import net.lenni0451.fileexplorer.core.model.Timing
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.db.MediaPositionDao
import net.lenni0451.fileexplorer.core.data.db.MediaPositionEntity
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.PlayMode
import net.lenni0451.fileexplorer.core.model.PlayerSettings
import net.lenni0451.fileexplorer.core.model.ResumeMode
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.ui.player.PlayerActivity
import javax.inject.Inject

/**
 * Owns the one player used for audio and video. Settings are the single source of truth for play mode,
 * shuffle and speed: the UI writes them, this service applies them (and writes back changes that come
 * from outside, e.g. a Bluetooth remote or the system media controls).
 */
@OptIn(UnstableApi::class) // notification provider, pause at end of items, in-place item updates
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var positions: MediaPositionDao
    @Inject lateinit var sleepTimer: SleepTimer
    @Inject lateinit var registry: VfsRegistry
    @Inject lateinit var details: PlaybackDetails
    @Inject @ApplicationScope lateinit var applicationScope: CoroutineScope

    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private var settings = PlayerSettings()
    private var timings = TimingSettings()

    // Last known state of the current item, kept so it can be saved after the player moved on.
    private var trackedItem: MediaItem? = null
    private var trackedPosition = 0L
    private var trackedDuration = C.TIME_UNSET

    override fun onCreate() {
        super.onCreate()
        // Decoder fallback: if the preferred (hardware) decoder can't be set up for a stream, the next one
        // the device has is tried (e.g. a software HEVC decoder for a profile the hardware one rejects).
        val renderers = DefaultRenderersFactory(this).setEnableDecoderFallback(true)
        player = ExoPlayer.Builder(this, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_UNKNOWN).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            // Local files and content URIs as usual; files on network shares stream through the VFS.
            .setMediaSourceFactory(DefaultMediaSourceFactory(M2tsDataSource.Factory(DefaultDataSource.Factory(this, VfsDataSource.Factory(registry)))))
            // Keeps CPU and Wi-Fi (network shares) awake with the screen off.
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(listener)
        player.addAnalyticsListener(decoderListener)
        session = MediaSession.Builder(this, player)
            .setSessionActivity(playerActivityIntent(this))
            .build()
        setMediaNotificationProvider(
            NotificationProvider(this).apply { setSmallIcon(R.drawable.ic_stat_media) },
        )

        lifecycleScope.launch { settingsRepository.player.collect(::apply) }
        lifecycleScope.launch { settingsRepository.timings.collect { timings = it } }
        lifecycleScope.launch { sleepTimer.state.collectLatest(::runSleepTimer) }
        lifecycleScope.launch {
            var ticks = 0
            while (isActive) {
                delay(TICK_MS)
                if (player.isPlaying) {
                    track()
                    if (++ticks % SAVE_EVERY_TICKS == 0) persist(trackedItem, trackedPosition, trackedDuration)
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        track()
        persist(trackedItem, trackedPosition, trackedDuration)
        session?.release()
        session = null
        player.release()
        details.tracks.value = null
        super.onDestroy()
    }

    private fun apply(new: PlayerSettings) {
        settings = new
        player.repeatMode = when (new.playMode) {
            PlayMode.PLAY_ONE, PlayMode.PLAY_QUEUE -> Player.REPEAT_MODE_OFF
            PlayMode.REPEAT_ONE -> Player.REPEAT_MODE_ONE
            PlayMode.REPEAT_QUEUE -> Player.REPEAT_MODE_ALL
        }
        player.shuffleModeEnabled = new.shuffle
        player.setPlaybackSpeed(new.speed)
        player.setHandleAudioBecomingNoisy(new.pauseOnDisconnect)
        updatePauseAtEnd()
    }

    private fun updatePauseAtEnd() {
        player.pauseAtEndOfMediaItems = settings.playMode == PlayMode.PLAY_ONE || sleepTimer.state.value == SleepTimerState.EndOfItem
    }

    private suspend fun runSleepTimer(state: SleepTimerState?) {
        updatePauseAtEnd()
        if (state !is SleepTimerState.At) return
        fadeForSleepTimer(state.endsAt, timings[Timing.SLEEP_FADE], setVolume = { player.volume = it }, onElapsed = { player.pause() })
        sleepTimer.cancel()
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val finished = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) {
                persist(trackedItem, if (finished) trackedDuration else trackedPosition, trackedDuration)
                if (mediaItem != null) restorePosition(mediaItem)
            }
            trackedItem = mediaItem
            trackedPosition = 0
            trackedDuration = C.TIME_UNSET
        }

        override fun onEvents(player: Player, events: Player.Events) {
            // Also on transitions: two items with identical tracks don't count as a track change.
            if (!events.containsAny(Player.EVENT_TRACKS_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) return
            val item = player.currentMediaItem
            val tracks = player.currentTracks
            details.tracks.value = if (item == null || tracks == Tracks.EMPTY) null else ItemTracks(item.mediaId, tracks)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                // "Play one & stop" or the sleep timer: stopped at the end. Rewind, so play starts this item over.
                persist(player.currentMediaItem, player.duration, player.duration)
                val sleeping = sleepTimer.state.value == SleepTimerState.EndOfItem
                if (sleeping) sleepTimer.cancel()
                if (!sleeping && settings.closeWhenFinished) finishPlayback() else player.seekTo(player.currentMediaItemIndex, 0)
            }
        }

        /**
         * Items start with the file name as display title. System media controls prefer the display title,
         * so once the file's own title tag is known, it becomes the display title (an in-place update).
         */
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
            val tagTitle = mediaMetadata.title ?: return
            val item = player.currentMediaItem ?: return
            if (item.mediaMetadata.displayTitle == tagTitle) return
            val updated = item.buildUpon()
                .setMediaMetadata(item.mediaMetadata.buildUpon().setDisplayTitle(tagTitle).build())
                .build()
            player.replaceMediaItem(player.currentMediaItemIndex, updated)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) {
                track()
                persist(trackedItem, trackedPosition, trackedDuration)
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                persist(player.currentMediaItem, player.duration, player.duration)
                if (settings.closeWhenFinished) finishPlayback()
            }
        }

        /** Ends playback like the mini player's close button: the notification, mini player and player go away. */
        private fun finishPlayback() {
            player.stop()
            player.clearMediaItems()
        }

        // Changes from outside the app (system media controls, headsets) become the new saved settings.
        override fun onRepeatModeChanged(repeatMode: Int) {
            val mode = when (repeatMode) {
                Player.REPEAT_MODE_ONE -> PlayMode.REPEAT_ONE
                Player.REPEAT_MODE_ALL -> PlayMode.REPEAT_QUEUE
                else -> if (settings.playMode == PlayMode.PLAY_ONE) PlayMode.PLAY_ONE else PlayMode.PLAY_QUEUE
            }
            if (mode != settings.playMode) lifecycleScope.launch { settingsRepository.setPlayMode(mode) }
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (shuffleModeEnabled != settings.shuffle) lifecycleScope.launch { settingsRepository.setShuffle(shuffleModeEnabled) }
        }
    }

    private val decoderListener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            details.videoDecoder.value = decoderName
        }

        override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
            details.audioDecoder.value = decoderName
        }

        override fun onVideoDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            if (details.videoDecoder.value == decoderName) details.videoDecoder.value = null
        }

        override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            if (details.audioDecoder.value == decoderName) details.audioDecoder.value = null
        }
    }

    private fun track() {
        val item = player.currentMediaItem ?: return
        trackedItem = item
        trackedPosition = player.currentPosition
        trackedDuration = player.duration
    }

    private fun remembers(item: MediaItem): Boolean = when (settings.resume) {
        ResumeMode.OFF -> false
        ResumeMode.VIDEOS -> item.mediaMetadata.mediaType == MediaMetadata.MEDIA_TYPE_VIDEO
        ResumeMode.ALL -> true
    }

    /** Saves where [item] was left; positions near the start or end are dropped (nothing to resume). */
    private fun persist(item: MediaItem?, position: Long, duration: Long) {
        item ?: return
        val path = item.mediaId
        if (path.isEmpty() || !remembers(item)) return
        val worthKeeping = duration != C.TIME_UNSET && position > timings[Timing.RESUME_MIN] && position < duration - timings[Timing.RESUME_END_MARGIN]
        // Not the service's scope: the last position is saved while the service is being destroyed. Started on
        // the main thread right away, so that saves keep their order.
        applicationScope.launch(Dispatchers.Main.immediate) {
            if (worthKeeping) {
                positions.upsert(MediaPositionEntity(path, position, duration, System.currentTimeMillis()))
                positions.trim(MAX_POSITIONS)
            } else {
                positions.delete(path)
            }
        }
    }

    private fun restorePosition(item: MediaItem) {
        if (!remembers(item)) return
        lifecycleScope.launch {
            val saved = positions.get(item.mediaId) ?: return@launch
            // Still on that item (the user may have skipped on in the meantime)?
            if (player.currentMediaItem?.mediaId == item.mediaId && player.currentPosition < STILL_AT_START_MS) {
                player.seekTo(saved.positionMs)
            }
        }
    }

    /** Falls back to the file name when a file has no title tag. */
    private class NotificationProvider(context: Context) : DefaultMediaNotificationProvider(context) {
        override fun getNotificationContentTitle(metadata: MediaMetadata): CharSequence? =
            metadata.title ?: metadata.displayTitle

        override fun getNotificationContentText(metadata: MediaMetadata): CharSequence? =
            metadata.artist ?: metadata.albumTitle
    }

    companion object {
        private const val TICK_MS = 1_000L
        private const val SAVE_EVERY_TICKS = 5

        /** Restoring a saved position only makes sense while the item hasn't really started playing yet. */
        private const val STILL_AT_START_MS = 5_000L
        private const val MAX_POSITIONS = 500

        fun playerActivityIntent(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
