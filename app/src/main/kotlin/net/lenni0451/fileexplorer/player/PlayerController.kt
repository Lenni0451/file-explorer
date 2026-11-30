package net.lenni0451.fileexplorer.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.QueueScope
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.ui.player.PlayerActivity
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import javax.inject.Inject
import javax.inject.Singleton

/** What the mini player shows. */
data class NowPlaying(
    val title: String,
    val subtitle: String?,
    val isPlaying: Boolean,
    val isVideo: Boolean,
    val artwork: ByteArray?,
    val hasNext: Boolean,
) {
    override fun equals(other: Any?): Boolean = other is NowPlaying && title == other.title && subtitle == other.subtitle &&
        isPlaying == other.isPlaying && isVideo == other.isVideo && hasNext == other.hasNext && artwork.contentEquals(other.artwork)

    override fun hashCode(): Int = title.hashCode() * 31 + isPlaying.hashCode()
}

/** App-side entry point to playback: builds queues, connects to [PlaybackService] and mirrors its state. */
@Singleton
class PlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private var future: ListenableFuture<MediaController>? = null

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    /** How far the current item has played (0..1), or null while unknown. Main thread only; cheap enough per frame. */
    fun progress(): Float? {
        val player = future?.takeIf { it.isDone && !it.isCancelled }?.let { runCatching { it.get() }.getOrNull() } ?: return null
        val duration = player.duration
        if (duration == C.TIME_UNSET || duration <= 0) return null
        return (player.currentPosition.toFloat() / duration).coerceIn(0f, 1f)
    }

    /** The connected controller; connects (and with that starts the service) on first use. Main thread only. */
    suspend fun controller(): MediaController = withContext(Dispatchers.Main.immediate) {
        val existing = future
        val f = if (existing == null || existing.isCancelled || (existing.isDone && runCatching { existing.get() }.isFailure)) {
            MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java)))
                .buildAsync()
                .also { future = it }
        } else {
            existing
        }
        val controller = f.await()
        if (existing !== f) {
            controller.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish(player)
            })
            publish(controller)
        }
        controller
    }

    /** Connects early so the mini player shows ongoing playback (e.g. after the UI was recreated). */
    fun connect() {
        scope.launch(Dispatchers.Main) { runCatching { controller() } }
    }

    /**
     * Plays [entry] with its folder as the queue: [visible] is the folder content in display order. Which
     * files join the queue depends on the queue setting.
     *
     * [video] overrides whether [entry] is a video (opened "as" one, or a shared file without a usable name);
     * [name] replaces its file name in the player (files shared by other apps).
     */
    suspend fun playFrom(entry: FileEntry, visible: List<FileEntry>, video: Boolean? = null, name: String? = null) {
        val prefs = settings.player.first()
        val queue = visible.filter {
            !it.isDirectory && when (prefs.queueScope) {
                QueueScope.SAME_TYPE -> it.kind == entry.kind
                QueueScope.ALL_MEDIA -> it.kind == FileKind.AUDIO || it.kind == FileKind.VIDEO
                QueueScope.NONE -> it.path == entry.path
            }
        }.ifEmpty { listOf(entry) }
        val start = queue.indexOfFirst { it.path == entry.path }
        val items = (if (start >= 0) queue else listOf(entry)).map { MediaItems.from(it, visible, if (it == entry) video else null, if (it == entry) name else null) }
        onMain { controller ->
            controller.setMediaItems(items, start.coerceAtLeast(0), C.TIME_UNSET)
            controller.prepare()
            controller.play()
        }
        if ((video ?: (entry.kind == FileKind.VIDEO)) || prefs.openPlayerForAudio) openPlayer()
    }

    /**
     * Plays exactly [entries] as the new queue, audio and video mixed. [siblings] is their folder's content, for
     * sidecar subtitles.
     */
    suspend fun playAll(entries: List<FileEntry>, siblings: List<FileEntry>) {
        if (entries.isEmpty()) return
        val prefs = settings.player.first()
        val items = entries.map { MediaItems.from(it, siblings) }
        onMain { controller ->
            controller.setMediaItems(items, 0, C.TIME_UNSET)
            controller.prepare()
            controller.play()
        }
        if (entries.first().kind == FileKind.VIDEO || prefs.openPlayerForAudio) openPlayer()
    }

    /**
     * Adds [entries] after the current item ([next]) or at the end of the queue. Starts playback if nothing
     * is queued. [siblings] is their folder's content, for sidecar subtitles.
     */
    suspend fun enqueue(entries: List<FileEntry>, siblings: List<FileEntry>, next: Boolean) {
        val items = entries.map { MediaItems.from(it, siblings) }
        if (items.isEmpty()) return
        onMain { controller ->
            if (controller.mediaItemCount == 0) {
                controller.setMediaItems(items)
                controller.prepare()
                controller.play()
            } else {
                controller.addMediaItems(if (next) controller.currentMediaItemIndex + 1 else controller.mediaItemCount, items)
            }
        }
    }

    /**
     * Runs [block] with the controller on the main thread, which MediaController insists on: callers may come from
     * any thread (the "Open with" chooser calls in from a background one).
     */
    private suspend fun <T> onMain(block: (MediaController) -> T): T = withContext(Dispatchers.Main.immediate) { block(controller()) }

    fun openPlayer() {
        context.startActivity(Intent(context, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun togglePlayPause() = withController { if (it.isPlaying) it.pause() else it.play() }
    fun next() = withController { it.seekToNextMediaItem() }

    /** Ends playback completely: the notification and the mini player disappear. */
    fun close() = withController {
        it.stop()
        it.clearMediaItems()
    }

    private fun withController(block: (MediaController) -> Unit) {
        scope.launch(Dispatchers.Main) { block(controller()) }
    }

    private fun publish(player: Player) {
        val item = player.currentMediaItem
        _nowPlaying.value = if (item == null || player.playbackState == Player.STATE_IDLE && !player.playWhenReady) {
            null
        } else {
            val meta = player.mediaMetadata
            NowPlaying(
                title = (meta.title ?: meta.displayTitle ?: item.mediaId).toString(),
                subtitle = (meta.artist ?: meta.albumTitle)?.toString(),
                isPlaying = player.isPlaying,
                isVideo = meta.mediaType == MediaMetadata.MEDIA_TYPE_VIDEO || MediaItems.isVideo(item),
                artwork = meta.artworkData,
                hasNext = player.hasNextMediaItem(),
            )
        }
    }
}
