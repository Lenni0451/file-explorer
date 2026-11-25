package net.lenni0451.fileexplorer.ui.player

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.delay
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.player.NowPlaying

/** Bar at the bottom of the app while something plays; tapping it returns to the full player. */
@Composable
fun MiniPlayer(
    nowPlaying: NowPlaying?,
    progress: () -> Float?,
    onOpen: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    AnimatedVisibility(visible = nowPlaying != null, enter = expandVertically(), exit = shrinkVertically()) {
        val current = nowPlaying ?: return@AnimatedVisibility
        Surface(tonalElevation = 3.dp, shadowElevation = 3.dp) {
            Box {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpen)
                        .navigationBarsPadding()
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Thumb(current)
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(current.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        current.subtitle?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    IconButton(onClick = onPlayPause) {
                        Icon(
                            if (current.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(if (current.isPlaying) R.string.player_pause else R.string.player_play),
                        )
                    }
                    if (current.hasNext) {
                        IconButton(onClick = onNext) {
                            Icon(Icons.Filled.SkipNext, contentDescription = stringResource(R.string.player_next))
                        }
                    }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.player_close))
                    }
                }
                ProgressLine(isPlaying = current.isPlaying, progress = progress, modifier = Modifier.align(Alignment.TopStart))
            }
        }
    }
}

/** Thin line along the top edge showing how far the current item has played. */
@Composable
private fun ProgressLine(isPlaying: Boolean, progress: () -> Float?, modifier: Modifier) {
    var fraction by remember { mutableStateOf(progress()) }
    LaunchedEffect(isPlaying) {
        while (true) {
            fraction = progress()
            // Every frame while playing so it moves smoothly; frames stop while the app isn't visible.
            if (isPlaying) withFrameMillis {} else delay(1_000)
        }
    }
    if (fraction == null) return
    val track = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
    val bar = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().height(2.dp)) {
        drawRect(track)
        drawRect(bar, size = Size(size.width * (fraction ?: 0f), size.height))
    }
}

@Composable
private fun Thumb(current: NowPlaying) {
    val bitmap = remember(current.artwork) {
        current.artwork?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
    }
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(44.dp))
        } else {
            Icon(
                if (current.isVideo) Icons.Outlined.Movie else Icons.Outlined.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}
