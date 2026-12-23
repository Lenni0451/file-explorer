package net.lenni0451.fileexplorer.ui.image

import android.os.SystemClock
import androidx.core.graphics.createBitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Forward5
import androidx.compose.material.icons.outlined.Replay5
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import net.lenni0451.fileexplorer.R
import java.util.Locale

private const val SKIP_STEP_MS = 5_000L

/** Holds playback and scrubbing state for one animated GIF page in [ImageViewerScreen]. */
@Stable
internal class GifPlaybackController(val gif: SeekableGif) {
    var playing by mutableStateOf(true)
        private set
    var positionMs by mutableLongStateOf(0L)
        internal set
    var scrubbing by mutableStateOf(false)
        private set
    var scrubFraction by mutableFloatStateOf(0f)
        private set
    var bitmap by mutableStateOf<ImageBitmap?>(null)
        private set
    var seekNonce by mutableIntStateOf(0)
        private set

    internal var currentFrame = 0
    internal val pendingSeek = MutableStateFlow<Int?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val decodeDispatcher = Dispatchers.Default.limitedParallelism(1)

    // Double-buffered ARGB bitmaps so we never mutate the bitmap Compose is currently drawing.
    private val buffers = Array(2) { createBitmap(gif.width, gif.height) }
    private var nextBuffer = 0

    val durationMs: Long get() = gif.durationMs

    fun togglePlay() {
        playing = !playing
    }

    fun skipBy(deltaMs: Long) {
        val maxMs = (durationMs - 1L).coerceAtLeast(0L)
        val targetMs = (positionMs + deltaMs).coerceIn(0L, maxMs)
        val frame = gif.frameIndexAt(targetMs)
        currentFrame = frame
        positionMs = gif.frameStartMs(frame)
        pendingSeek.value = frame
        seekNonce++
    }

    fun onScrub(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        scrubbing = true
        scrubFraction = clamped
        val frame = gif.frameIndexAt((clamped * durationMs).toLong())
        currentFrame = frame
        positionMs = gif.frameStartMs(frame)
        pendingSeek.value = frame
    }

    fun onScrubFinished() {
        scrubbing = false
        seekNonce++
    }

    internal suspend fun renderAndSwap(frameIndex: Int) {
        val rendered = withContext(decodeDispatcher) {
            val pixels = gif.renderFrame(frameIndex)
            val target = buffers[nextBuffer]
            nextBuffer = 1 - nextBuffer
            target.setPixels(pixels, 0, gif.width, 0, 0, gif.width, gif.height)
            target.asImageBitmap()
        }
        bitmap = rendered
    }
}

/** Zoomable animated GIF surface driven by [controller], pausing automatically when off-page. */
@Composable
internal fun SeekableGifPage(
    controller: GifPlaybackController,
    isCurrentPage: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Render frame 0 right away so off-page and paused GIFs show their image immediately.
    LaunchedEffect(controller) {
        controller.renderAndSwap(controller.currentFrame)
    }

    // Coalesce rapid slider scrubs / skip taps onto the single-threaded decoder.
    LaunchedEffect(controller) {
        controller.pendingSeek.collectLatest { frame ->
            if (frame != null) {
                controller.renderAndSwap(frame)
                controller.pendingSeek.compareAndSet(frame, null)
            }
        }
    }

    // Main playback loop: active only while visible, playing, and not dragging the scrubber.
    LaunchedEffect(controller, isCurrentPage, controller.playing, controller.scrubbing, controller.seekNonce) {
        if (!isCurrentPage || !controller.playing || controller.scrubbing) return@LaunchedEffect
        while (true) {
            val frame = controller.currentFrame
            val start = SystemClock.uptimeMillis()
            controller.renderAndSwap(frame)
            controller.positionMs = controller.gif.frameStartMs(frame)
            val elapsed = SystemClock.uptimeMillis() - start
            val wait = (controller.gif.frameDelayMs(frame) - elapsed).coerceAtLeast(16L)
            delay(wait)
            controller.currentFrame = (frame + 1) % controller.gif.frameCount
        }
    }

    val zoomableState = rememberZoomableState()

    val frame = controller.bitmap
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (frame != null) {
            Image(
                bitmap = frame,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .zoomable(state = zoomableState, onClick = { onTap() }),
            )
        } else {
            CircularProgressIndicator(color = Color.White)
        }
    }
}

/** Compact scrubber + skip/play controls shown above the image viewer's bottom action bar for animated GIFs. */
@Composable
internal fun GifControls(controller: GifPlaybackController, modifier: Modifier = Modifier) {
    val duration = controller.durationMs.coerceAtLeast(1L)
    val fraction = if (controller.scrubbing) {
        controller.scrubFraction
    } else {
        (controller.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    }
    val shownMs = if (controller.scrubbing) (controller.scrubFraction * duration).toLong() else controller.positionMs

    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Slider(
            value = fraction,
            onValueChange = controller::onScrub,
            onValueChangeFinished = controller::onScrubFinished,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.35f),
            ),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatGifTime(shownMs), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val seconds = (SKIP_STEP_MS / 1000L).toInt()
                IconButton(onClick = { controller.skipBy(-SKIP_STEP_MS) }) {
                    Icon(
                        Icons.Outlined.Replay5,
                        contentDescription = pluralStringResource(R.plurals.player_rewind, seconds, seconds),
                    )
                }
                IconButton(onClick = controller::togglePlay) {
                    Icon(
                        if (controller.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(if (controller.playing) R.string.player_pause else R.string.player_play),
                        modifier = Modifier.size(32.dp),
                    )
                }
                IconButton(onClick = { controller.skipBy(SKIP_STEP_MS) }) {
                    Icon(
                        Icons.Outlined.Forward5,
                        contentDescription = pluralStringResource(R.plurals.player_forward, seconds, seconds),
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(formatGifTime(duration), style = MaterialTheme.typography.labelMedium)
        }
    }
}

private fun formatGifTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
