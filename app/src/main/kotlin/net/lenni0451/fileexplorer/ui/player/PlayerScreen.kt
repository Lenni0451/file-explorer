package net.lenni0451.fileexplorer.ui.player

import android.graphics.BitmapFactory
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.annotation.StringRes
import android.graphics.Rect
import android.media.AudioManager
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.Replay5
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LooksOne
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import kotlinx.coroutines.delay
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.model.PlayMode
import net.lenni0451.fileexplorer.core.model.PlayerSettings
import net.lenni0451.fileexplorer.player.SleepTimerState
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class PlayerSheet { QUEUE, TRACKS, SPEED, SLEEP, INFO }

@Composable
fun PlayerScreen(
    player: Player,
    settings: PlayerSettings,
    sleepState: SleepTimerState?,
    inPip: Boolean,
    onBack: () -> Unit,
    onEnterPip: () -> Boolean,
    onCyclePlayMode: () -> Unit,
    onSetPlayMode: (PlayMode) -> Unit,
    onToggleShuffle: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSleepTimer: (Int) -> Unit,
    onSleepEndOfItem: () -> Unit,
    onCancelSleep: () -> Unit,
    onOpenWith: () -> Unit,
    onVideoBounds: (Rect) -> Unit,
    onStateChanged: () -> Unit,
    onQueueEmpty: () -> Unit,
) {
    val state = rememberPlayerUiState(player)
    val isVideo = state.isVideo
    // Audio always shows its controls; videos start without them unless chosen, so short clips aren't covered.
    var controlsVisible by remember { mutableStateOf(settings.controlsOnOpen) }
    var interaction by remember { mutableIntStateOf(0) } // bumps postpone auto-hiding
    var hint by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var menuOpen by remember { mutableStateOf(false) } // controls stay while a menu is open

    BackHandler(enabled = !inPip, onBack = onBack)
    LaunchedEffect(state.count) { if (state.count == 0) onQueueEmpty() }
    LaunchedEffect(
        state.isPlaying, state.videoSize, isVideo, state.hasNext, state.hasPrevious, settings.autoPip, settings.pipSoundOnly,
    ) { onStateChanged() }
    LaunchedEffect(controlsVisible, state.isPlaying, interaction, isVideo, sheet, menuOpen) {
        if (isVideo && controlsVisible && state.isPlaying && sheet == null && !menuOpen) {
            delay(CONTROLS_TIMEOUT_MS)
            controlsVisible = false
        }
    }
    LaunchedEffect(hint) {
        if (hint != null) {
            delay(HINT_MS)
            hint = null
        }
    }
    ImmersiveVideo(enabled = isVideo && (!controlsVisible || inPip))
    KeepScreenOn(enabled = isVideo && state.isPlaying)

    fun seekBy(deltaMs: Long) {
        val target = (player.currentPosition + deltaMs).coerceIn(0, state.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        player.seekTo(target)
    }

    val step = settings.seekStepSeconds * 1000L
    val modeLabels = playModeLabels()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (isVideo) {
            VideoLayer(
                player = player,
                state = state,
                gestures = settings.gestures && !inPip,
                controlsVisible = controlsVisible && !inPip,
                stepMs = step,
                onTap = { controlsVisible = !controlsVisible; interaction++ },
                onSeekBy = ::seekBy,
                onHint = { hint = it },
                onBounds = onVideoBounds,
            )
        }
        if (inPip) return@Box

        if (!isVideo) {
            AudioLayout(
                state = state,
                player = player,
                settings = settings,
                sleepActive = sleepState != null,
                stepMs = step,
                onBack = onBack,
                onSheet = { sheet = it },
                onCyclePlayMode = { onCyclePlayMode(); hint = modeLabels.getValue(settings.playMode.next()) },
                onSetPlayMode = onSetPlayMode,
                onToggleShuffle = onToggleShuffle,
                onOpenWith = onOpenWith,
                onSeekBy = ::seekBy,
            )
        } else {
            AnimatedVisibility(visible = controlsVisible, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
                VideoControls(
                    state = state,
                    player = player,
                    settings = settings,
                    sleepActive = sleepState != null,
                    stepMs = step,
                    onBack = onBack,
                    onSheet = { sheet = it },
                    onEnterPip = { onEnterPip() },
                    onCyclePlayMode = { onCyclePlayMode(); hint = modeLabels.getValue(settings.playMode.next()); interaction++ },
                    onSetPlayMode = { onSetPlayMode(it); interaction++ },
                    onToggleShuffle = { onToggleShuffle(); interaction++ },
                    onOpenWith = onOpenWith,
                    onSeekBy = { seekBy(it); interaction++ },
                    onInteraction = { interaction++ },
                    onMenuOpen = { menuOpen = it; interaction++ },
                )
            }
        }

        state.error?.let { error ->
            ErrorOverlay(
                message = stringResource(playbackErrorText(error)),
                canSkip = state.hasNext,
                onSkip = { player.seekToNextMediaItem(); player.prepare(); player.play() },
            )
        }

        hint?.let { text ->
            Surface(
                color = Color.Black.copy(alpha = 0.7f),
                contentColor = Color.White,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
    }

    when (sheet) {
        null -> Unit
        PlayerSheet.QUEUE -> QueueSheet(player, state, onDismiss = { sheet = null })
        PlayerSheet.TRACKS -> TracksSheet(player, state, onDismiss = { sheet = null })
        PlayerSheet.INFO -> MediaInfoSheet(state, onDismiss = { sheet = null })
        PlayerSheet.SPEED -> SpeedSheet(settings.speed, onSpeed, onDismiss = { sheet = null })
        PlayerSheet.SLEEP -> SleepSheet(
            state = sleepState,
            lastMinutes = settings.sleepTimerMinutes,
            onStart = { onSleepTimer(it); sheet = null },
            onEndOfItem = { onSleepEndOfItem(); sheet = null },
            onCancel = { onCancelSleep(); sheet = null },
            onDismiss = { sheet = null },
        )
    }
}

// --- Video ---

private enum class DragMode { SEEK, BRIGHTNESS, VOLUME }

@OptIn(UnstableApi::class) // ContentFrame
@Composable
private fun VideoLayer(
    player: Player,
    state: PlayerUiState,
    gestures: Boolean,
    controlsVisible: Boolean,
    stepMs: Long,
    onTap: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onHint: (String) -> Unit,
    onBounds: (Rect) -> Unit,
) {
    val activity = LocalActivity.current
    val audio = remember(activity) { activity?.getSystemService<AudioManager>() }
    val brightnessLabel = stringResource(R.string.player_brightness)
    val volumeLabel = stringResource(R.string.player_volume)
    val video = state.videoSize

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(stepMs) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { offset ->
                        when {
                            offset.x < size.width / 3f -> onSeekBy(-stepMs).also { onHint("−${stepMs / 1000}s") }
                            offset.x > size.width * 2f / 3f -> onSeekBy(stepMs).also { onHint("+${stepMs / 1000}s") }
                            else -> if (player.isPlaying) player.pause() else player.play()
                        }
                    },
                )
            }
            .pointerInput(gestures) {
                if (!gestures) return@pointerInput
                var mode: DragMode? = null
                var startValue = 0f
                var accumulated = 0f
                var seekStart = 0L
                detectDragGestures(
                    onDragStart = { mode = null; accumulated = 0f },
                    onDragEnd = {
                        if (mode == DragMode.SEEK) {
                            val target = seekTarget(seekStart, accumulated, size.width, state.duration)
                            player.seekTo(target)
                        }
                        mode = null
                    },
                    onDragCancel = { mode = null },
                ) { change, drag ->
                    change.consume()
                    if (mode == null) {
                        mode = when {
                            abs(drag.x) > abs(drag.y) -> DragMode.SEEK.also { seekStart = player.currentPosition }
                            change.position.x < size.width / 2f -> DragMode.BRIGHTNESS.also {
                                startValue = activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0 } ?: 0.5f
                            }
                            else -> DragMode.VOLUME.also {
                                val max = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 1
                                startValue = (audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toFloat() / max
                            }
                        }
                    }
                    when (mode) {
                        DragMode.SEEK -> {
                            accumulated += drag.x
                            val target = seekTarget(seekStart, accumulated, size.width, state.duration)
                            val delta = (target - seekStart) / 1000
                            onHint("${if (delta >= 0) "+" else "−"}${abs(delta)}s · ${formatTime(target)}")
                        }
                        DragMode.BRIGHTNESS -> {
                            accumulated -= drag.y
                            val value = (startValue + accumulated / (size.height * 0.8f)).coerceIn(0.01f, 1f)
                            activity?.window?.let { window ->
                                window.attributes = window.attributes.apply { screenBrightness = value }
                            }
                            onHint("$brightnessLabel ${(value * 100).roundToInt()}%")
                        }
                        DragMode.VOLUME -> {
                            accumulated -= drag.y
                            val am = audio ?: return@detectDragGestures
                            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            val value = (startValue + accumulated / (size.height * 0.8f)).coerceIn(0f, 1f)
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, (value * max).roundToInt(), 0)
                            onHint("$volumeLabel ${(value * 100).roundToInt()}%")
                        }
                        null -> Unit
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        ContentFrame(
            player = player,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coordinates ->
                    // PiP animates from the visible picture, i.e. the letterboxed video inside this frame.
                    val bounds = coordinates.boundsInWindow()
                    if (video.width <= 0 || video.height <= 0 || bounds.width <= 0f) return@onGloballyPositioned
                    val ratio = video.width * video.pixelWidthHeightRatio / video.height
                    val (w, h) = if (bounds.width / bounds.height > ratio) bounds.height * ratio to bounds.height
                    else bounds.width to bounds.width / ratio
                    val left = bounds.left + (bounds.width - w) / 2
                    val top = bounds.top + (bounds.height - h) / 2
                    onBounds(Rect(left.toInt(), top.toInt(), (left + w).toInt(), (top + h).toInt()))
                },
        )
        // Above the seek bar and buttons while they are shown.
        val lift by animateDpAsState(if (controlsVisible) SUBTITLE_LIFT_CONTROLS else SUBTITLE_LIFT, label = "subtitleLift")
        Subtitles(state.cues, Modifier.align(Alignment.BottomCenter).padding(bottom = lift))
    }
}

/** A full horizontal swipe across the screen seeks by 90 seconds. */
private fun seekTarget(start: Long, dragPx: Float, widthPx: Int, duration: Long): Long {
    val target = start + (dragPx / widthPx * 90_000).toLong()
    return target.coerceIn(0, if (duration > 0) duration else Long.MAX_VALUE)
}

@Composable
private fun Subtitles(cues: List<Cue>, modifier: Modifier) {
    if (cues.isEmpty()) return
    Column(
        modifier.navigationBarsPadding().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (cue in cues) {
            val bitmap = cue.bitmap
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.widthIn(max = 600.dp))
            } else {
                val text = cue.text?.toString()?.takeIf { it.isNotBlank() } ?: continue
                Text(
                    text,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun VideoControls(
    state: PlayerUiState,
    player: Player,
    settings: PlayerSettings,
    sleepActive: Boolean,
    stepMs: Long,
    onBack: () -> Unit,
    onSheet: (PlayerSheet) -> Unit,
    onEnterPip: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onSetPlayMode: (PlayMode) -> Unit,
    onToggleShuffle: () -> Unit,
    onOpenWith: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onInteraction: () -> Unit,
    onMenuOpen: (Boolean) -> Unit,
) {
    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                TopRow(
                    state = state,
                    onBack = onBack,
                    onSheet = onSheet,
                    onOpenWith = onOpenWith,
                    pip = onEnterPip,
                    onMenuOpen = onMenuOpen,
                )
                Spacer(Modifier.weight(1f))
                Transport(state, player, stepMs, onSeekBy, Modifier.fillMaxWidth())
                Spacer(Modifier.weight(1f))
                SeekBar(state, player, onInteraction, Modifier.padding(horizontal = 16.dp))
                SecondaryRow(
                    state, settings, sleepActive, onSheet, onCyclePlayMode, onSetPlayMode, onToggleShuffle,
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp), onMenuOpen,
                )
            }
        }
    }
}

// --- Audio ---

@Composable
private fun AudioLayout(
    state: PlayerUiState,
    player: Player,
    settings: PlayerSettings,
    sleepActive: Boolean,
    stepMs: Long,
    onBack: () -> Unit,
    onSheet: (PlayerSheet) -> Unit,
    onCyclePlayMode: () -> Unit,
    onSetPlayMode: (PlayMode) -> Unit,
    onToggleShuffle: () -> Unit,
    onOpenWith: () -> Unit,
    onSeekBy: (Long) -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val landscape = maxWidth > maxHeight
            Column(Modifier.fillMaxSize()) {
                TopRow(state = state, onBack = onBack, onSheet = onSheet, onOpenWith = onOpenWith, pip = null, showTitle = false)
                val details: @Composable (Modifier) -> Unit = { modifier ->
                    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            state.title,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp),
                        )
                        state.subtitle?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                            )
                        }
                        Spacer(Modifier.height(16.dp))
                        SeekBar(state, player, onInteraction = {}, Modifier.padding(horizontal = 24.dp))
                        Transport(state, player, stepMs, onSeekBy, Modifier.fillMaxWidth())
                        SecondaryRow(
                            state, settings, sleepActive, onSheet, onCyclePlayMode, onSetPlayMode, onToggleShuffle,
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                if (landscape) {
                    Row(Modifier.fillMaxSize().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(state.metadata.artworkData, Modifier.weight(0.4f))
                        details(Modifier.weight(0.6f))
                    }
                } else {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Artwork(state.metadata.artworkData, Modifier.widthIn(max = 360.dp))
                    }
                    details(Modifier.fillMaxWidth().padding(bottom = 16.dp))
                }
            }
        }
    }
}

@Composable
private fun Artwork(data: ByteArray?, modifier: Modifier) {
    val bitmap = remember(data) { data?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() } }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(
                Icons.Outlined.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize(0.4f),
            )
        }
    }
}

// --- Shared controls ---

@Composable
private fun TopRow(
    state: PlayerUiState,
    onBack: () -> Unit,
    onSheet: (PlayerSheet) -> Unit,
    onOpenWith: () -> Unit,
    pip: (() -> Unit)?,
    showTitle: Boolean = true,
    onMenuOpen: (Boolean) -> Unit = {},
) {
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(menu) { onMenuOpen(menu) }
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
        }
        Column(Modifier.weight(1f)) {
            if (showTitle) {
                Text(state.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
        val hasTrackChoice = state.tracks.groups.any { it.type == C.TRACK_TYPE_TEXT } ||
            state.tracks.groups.count { it.type == C.TRACK_TYPE_AUDIO } > 1
        if (hasTrackChoice) {
            IconButton(onClick = { onSheet(PlayerSheet.TRACKS) }) {
                Icon(Icons.Outlined.Subtitles, contentDescription = stringResource(R.string.player_tracks))
            }
        }
        if (pip != null) {
            IconButton(onClick = pip) {
                Icon(Icons.Outlined.PictureInPictureAlt, contentDescription = stringResource(R.string.player_popup))
            }
        }
        IconButton(onClick = { onSheet(PlayerSheet.QUEUE) }) {
            Icon(Icons.AutoMirrored.Outlined.QueueMusic, contentDescription = stringResource(R.string.player_queue))
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.player_info)) },
                    leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                    onClick = { menu = false; onSheet(PlayerSheet.INFO) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_open_with)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                    onClick = { menu = false; onOpenWith() },
                )
            }
        }
    }
}

@Composable
private fun SeekBar(state: PlayerUiState, player: Player, onInteraction: () -> Unit, modifier: Modifier) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val duration = state.duration.takeIf { it > 0 }
    val fraction = if (dragging) dragValue else duration?.let { (state.position.toFloat() / it).coerceIn(0f, 1f) } ?: 0f
    Column(modifier) {
        Slider(
            value = fraction,
            enabled = duration != null,
            onValueChange = { dragging = true; dragValue = it; onInteraction() },
            onValueChangeFinished = {
                duration?.let { player.seekTo((dragValue * it).toLong()) }
                dragging = false
            },
        )
        Row(Modifier.fillMaxWidth()) {
            val shown = if (dragging && duration != null) (dragValue * duration).toLong() else state.position.coerceAtMost(duration ?: Long.MAX_VALUE)
            Text(formatTime(shown), style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.weight(1f))
            Text(duration?.let(::formatTime) ?: "--:--", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun Transport(state: PlayerUiState, player: Player, stepMs: Long, onSeekBy: (Long) -> Unit, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onSeekBy(-stepMs) }) {
            val seconds = (stepMs / 1000).toInt()
            Icon(rewindIcon(seconds), contentDescription = pluralStringResource(R.plurals.player_rewind, seconds, seconds))
        }
        IconButton(onClick = { player.seekToPrevious() }, modifier = Modifier.size(56.dp)) {
            Icon(Icons.Filled.SkipPrevious, contentDescription = stringResource(R.string.player_previous), modifier = Modifier.size(36.dp))
        }
        FilledIconButton(
            onClick = {
                when {
                    state.playbackState == Player.STATE_ENDED -> { player.seekToDefaultPosition(); player.play() }
                    state.playbackState == Player.STATE_IDLE -> { player.prepare(); player.play() }
                    player.isPlaying -> player.pause()
                    else -> player.play()
                }
            },
            modifier = Modifier.size(72.dp),
            colors = IconButtonDefaults.filledIconButtonColors(),
        ) {
            val playing = state.isPlaying
            Icon(
                if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                contentDescription = stringResource(if (playing) R.string.player_pause else R.string.player_play),
                modifier = Modifier.size(40.dp),
            )
        }
        IconButton(onClick = { player.seekToNextMediaItem() }, enabled = state.hasNext, modifier = Modifier.size(56.dp)) {
            Icon(Icons.Filled.SkipNext, contentDescription = stringResource(R.string.player_next), modifier = Modifier.size(36.dp))
        }
        IconButton(onClick = { onSeekBy(stepMs) }) {
            val seconds = (stepMs / 1000).toInt()
            Icon(forwardIcon(seconds), contentDescription = pluralStringResource(R.plurals.player_forward, seconds, seconds))
        }
    }
}

@Composable
private fun SecondaryRow(
    state: PlayerUiState,
    settings: PlayerSettings,
    sleepActive: Boolean,
    onSheet: (PlayerSheet) -> Unit,
    onCyclePlayMode: () -> Unit,
    onSetPlayMode: (PlayMode) -> Unit,
    onToggleShuffle: () -> Unit,
    modifier: Modifier,
    onMenuOpen: (Boolean) -> Unit = {},
) {
    val active = MaterialTheme.colorScheme.primary
    val inactive = LocalContentColor.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        PlayModeButton(
            mode = settings.playMode,
            tint = if (settings.playMode == PlayMode.PLAY_QUEUE) inactive else active,
            onCycle = onCyclePlayMode,
            onSelect = onSetPlayMode,
            onMenuOpen = onMenuOpen,
        )
        IconButton(onClick = onToggleShuffle) {
            Icon(
                Icons.Outlined.Shuffle,
                contentDescription = stringResource(if (settings.shuffle) R.string.player_shuffle_on else R.string.player_shuffle_off),
                tint = if (settings.shuffle) active else inactive,
            )
        }
        TextButton(onClick = { onSheet(PlayerSheet.SPEED) }) {
            Text(
                stringResource(R.string.player_speed_value, formatSpeed(settings.speed)),
                color = if (settings.speed != 1f) active else inactive,
            )
        }
        IconButton(onClick = { onSheet(PlayerSheet.SLEEP) }) {
            Icon(
                Icons.Outlined.Bedtime,
                contentDescription = stringResource(R.string.player_sleep_timer),
                tint = if (sleepActive) active else inactive,
            )
        }
    }
}

/** What went wrong, in words a listener understands (the error codes are for developers). */
@StringRes
private fun playbackErrorText(error: PlaybackException): Int = when (error.errorCode) {
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    -> R.string.player_error_unsupported
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    -> R.string.player_error_damaged
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> R.string.player_error_not_found
    PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> R.string.player_error_no_permission
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    -> R.string.player_error_network
    else -> R.string.player_error_other
}

/**
 * Tapping steps to the next play mode; long-pressing lists all of them with their names, since the icons alone
 * are hard to tell apart. (IconButton has no long press, hence the hand-made button.)
 */
@Composable
private fun PlayModeButton(
    mode: PlayMode,
    tint: Color,
    onCycle: () -> Unit,
    onSelect: (PlayMode) -> Unit,
    onMenuOpen: (Boolean) -> Unit,
) {
    val labels = playModeLabels()
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(menu) { onMenuOpen(menu) }
    Box {
        Box(
            Modifier
                .minimumInteractiveComponentSize()
                .size(40.dp)
                .clip(CircleShape)
                .combinedClickable(
                    role = Role.Button,
                    onLongClickLabel = stringResource(R.string.player_mode_choose),
                    onLongClick = { menu = true },
                    onClick = onCycle,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(mode.icon(), contentDescription = stringResource(R.string.player_mode, labels.getValue(mode)), tint = tint)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            PlayMode.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(labels.getValue(option)) },
                    leadingIcon = { Icon(option.icon(), contentDescription = null) },
                    trailingIcon = if (option == mode) {
                        { Icon(Icons.Outlined.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    onClick = { menu = false; onSelect(option) },
                )
            }
        }
    }
}

@Composable
private fun ErrorOverlay(message: String, canSkip: Boolean, onSkip: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(color = Color.Black.copy(alpha = 0.8f), contentColor = Color.White, shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.player_error), style = MaterialTheme.typography.titleMedium)
                Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                if (canSkip) {
                    TextButton(onClick = onSkip) { Text(stringResource(R.string.player_skip)) }
                }
            }
        }
    }
}

private fun rewindIcon(seconds: Int) = when (seconds) {
    5 -> Icons.Filled.Replay5
    10 -> Icons.Filled.Replay10
    30 -> Icons.Filled.Replay30
    else -> Icons.Filled.Replay
}

private fun forwardIcon(seconds: Int) = when (seconds) {
    5 -> Icons.Filled.Forward5
    10 -> Icons.Filled.Forward10
    30 -> Icons.Filled.Forward30
    else -> Icons.Filled.FastForward
}

fun PlayMode.icon() = when (this) {
    PlayMode.PLAY_ONE -> Icons.Outlined.LooksOne
    PlayMode.PLAY_QUEUE -> Icons.AutoMirrored.Outlined.PlaylistPlay
    PlayMode.REPEAT_ONE -> Icons.Outlined.RepeatOne
    PlayMode.REPEAT_QUEUE -> Icons.Outlined.Repeat
}

@Composable
fun playModeLabels(): Map<PlayMode, String> = mapOf(
    PlayMode.PLAY_ONE to stringResource(R.string.play_mode_one),
    PlayMode.PLAY_QUEUE to stringResource(R.string.play_mode_queue),
    PlayMode.REPEAT_ONE to stringResource(R.string.play_mode_repeat_one),
    PlayMode.REPEAT_QUEUE to stringResource(R.string.play_mode_repeat_queue),
)

/** Hides the system bars while a video plays without controls. */
@Composable
private fun ImmersiveVideo(enabled: Boolean) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(enabled) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (enabled) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        onDispose {}
    }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

fun formatTime(ms: Long): String = DateUtils.formatElapsedTime(ms.coerceAtLeast(0) / 1000)

fun formatSpeed(speed: Float): String =
    if (speed == speed.roundToInt().toFloat()) "${speed.roundToInt()}.0" else "%.2f".format(speed).trimEnd('0')

private val SUBTITLE_LIFT = 32.dp
private val SUBTITLE_LIFT_CONTROLS = 150.dp
private const val CONTROLS_TIMEOUT_MS = 3_000L
private const val HINT_MS = 1_200L
