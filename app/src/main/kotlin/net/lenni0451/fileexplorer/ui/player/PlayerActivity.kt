package net.lenni0451.fileexplorer.ui.player

import android.app.ActivityManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import dagger.hilt.android.AndroidEntryPoint
import net.lenni0451.fileexplorer.core.data.settings.ThemeMode
import net.lenni0451.fileexplorer.core.model.Timing
import net.lenni0451.fileexplorer.core.model.VideoBackAction
import net.lenni0451.fileexplorer.MainActivity
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.ui.theme.FileExplorerTheme
import net.lenni0451.fileexplorer.player.MediaItems
import net.lenni0451.fileexplorer.ui.openwith.OpenWithHost

/**
 * The full player for audio and video. Runs in its own task, so a video in Picture-in-Picture floats over
 * the file browser instead of taking it along.
 */
@AndroidEntryPoint
class PlayerActivity : ComponentActivity() {
    private val viewModel: PlayerViewModel by viewModels()

    private var inPip by mutableStateOf(false)
    private var videoBounds: Rect? = null

    /** Set when leaving the player on purpose with "continue as audio", so onStop doesn't pause. */
    private var leavingAsAudio = false

    /**
     * Whether the player was in Picture-in-Picture. Expanding it from the home screen leaves the launcher behind
     * the player, so leaving the player then returns to the file browser instead.
     */
    private var wasInPip = false

    /** The buttons of the Picture-in-Picture window. */
    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val player = viewModel.controller.value ?: return
            when (intent.getStringExtra(EXTRA_PIP_ACTION)) {
                PIP_PLAY -> player.play()
                PIP_PAUSE -> player.pause()
                PIP_NEXT -> player.seekToNextMediaItem()
                PIP_PREVIOUS -> player.seekToPreviousMediaItem()
                PIP_SOUND_ONLY -> {
                    // Closing the window would otherwise count as stopping the player.
                    leavingAsAudio = true
                    setVideoDisabled(true)
                    finish()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ContextCompat.registerReceiver(
            this, pipActionReceiver, IntentFilter(ACTION_PIP), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val appearance by viewModel.appearance.collectAsStateWithLifecycle()
            val controller by viewModel.controller.collectAsStateWithLifecycle()
            val settings by viewModel.playerSettings.collectAsStateWithLifecycle()
            val sleep by viewModel.sleepState.collectAsStateWithLifecycle()
            val timings by viewModel.timings.collectAsStateWithLifecycle()
            val player = controller ?: return@setContent
            val prefs = settings ?: return@setContent
            // A previous player instance may have left the video track off ("continue as audio").
            LaunchedEffect(player) { if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) setVideoDisabled(false) }
            // The player is always dark, but keeps the user's accent colours.
            FileExplorerTheme(appearance = (appearance ?: return@setContent).copy(themeMode = ThemeMode.DARK)) {
                PlayerScreen(
                    player = player,
                    settings = prefs,
                    sleepState = sleep,
                    inPip = inPip,
                    onBack = ::onPlayerBack,
                    onEnterPip = ::enterPip,
                    onCyclePlayMode = viewModel::cyclePlayMode,
                    onSetPlayMode = viewModel::setPlayMode,
                    onToggleShuffle = viewModel::toggleShuffle,
                    onSpeed = viewModel::setSpeed,
                    onSleepTimer = viewModel::startSleepTimer,
                    onSleepEndOfItem = viewModel::sleepAtEndOfItem,
                    onCancelSleep = viewModel::cancelSleepTimer,
                    onOpenWith = viewModel::openWithOtherApp,
                    onVideoBounds = { videoBounds = it; updatePipParams() },
                    onStateChanged = ::updatePipParams,
                    onQueueEmpty = ::leave,
                    controlsHideMillis = timings[Timing.PLAYER_CONTROLS_HIDE],
                )
                OpenWithHost()
            }
        }
    }

    private fun currentIsVideo(): Boolean = MediaItems.isVideo(viewModel.controller.value?.currentMediaItem)

    private fun onPlayerBack() {
        val player = viewModel.controller.value
        if (player == null || !currentIsVideo()) {
            leave()
            return
        }
        when (viewModel.playerSettings.value?.videoBackAction ?: VideoBackAction.STOP) {
            VideoBackAction.STOP -> {
                player.pause()
                leave()
            }
            VideoBackAction.POPUP -> if (!enterPip()) leave()
            VideoBackAction.AUDIO -> {
                leavingAsAudio = true
                leave()
            }
        }
    }

    private fun leave() {
        if (wasInPip) {
            getSystemService(ActivityManager::class.java).appTasks
                .firstOrNull { it.taskInfo?.baseActivity?.className == MainActivity::class.java.name }
                ?.moveToFront()
        }
        finish()
    }

    /** Returns false if Picture-in-Picture is unavailable. */
    private fun enterPip(): Boolean {
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        return runCatching { enterPictureInPictureMode(pipParams()) }.getOrDefault(false)
    }

    private fun pipParams(): PictureInPictureParams {
        val player = viewModel.controller.value
        val size = player?.videoSize
        val builder = PictureInPictureParams.Builder()
        if (size != null && size.width > 0 && size.height > 0) {
            // The system rejects ratios beyond ~2.39:1.
            val ratio = (size.width.toFloat() * size.pixelWidthHeightRatio / size.height).coerceIn(0.42f, 2.39f)
            builder.setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
        }
        videoBounds?.let(builder::setSourceRectHint)
        builder.setActions(pipActions())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val auto = viewModel.playerSettings.value?.autoPip == true && currentIsVideo() && player?.isPlaying == true
            builder.setAutoEnterEnabled(auto)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    /**
     * Empty unless the sound-only button is on: custom buttons replace the ones the system derives from the media
     * session, so play/pause and, as far as there is room, next and previous come along.
     */
    private fun pipActions(): List<RemoteAction> {
        val player = viewModel.controller.value ?: return emptyList()
        if (viewModel.playerSettings.value?.pipSoundOnly != true || !currentIsVideo()) return emptyList()
        val playing = player.isPlaying
        val playPause = if (playing) {
            pipAction(PIP_PAUSE, R.drawable.ic_pip_pause, R.string.player_pause)
        } else {
            pipAction(PIP_PLAY, R.drawable.ic_pip_play, R.string.player_play)
        }
        val soundOnly = pipAction(PIP_SOUND_ONLY, R.drawable.ic_pip_sound_only, R.string.player_sound_only)
        var room = maxNumPictureInPictureActions - 2
        val next = if (room > 0 && player.hasNextMediaItem()) {
            room--
            pipAction(PIP_NEXT, R.drawable.ic_pip_next, R.string.player_next)
        } else {
            null
        }
        val previous = if (room > 0 && player.hasPreviousMediaItem()) {
            pipAction(PIP_PREVIOUS, R.drawable.ic_pip_previous, R.string.player_previous)
        } else {
            null
        }
        return listOfNotNull(previous, playPause, next, soundOnly)
    }

    private fun pipAction(action: String, icon: Int, title: Int): RemoteAction {
        val intent = Intent(ACTION_PIP).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, action)
        // One request code per action, or the system would treat the intents as one and keep the first extra.
        val pending = PendingIntent.getBroadcast(
            this, action.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val label = getString(title)
        return RemoteAction(Icon.createWithResource(this, icon), label, label, pending)
    }

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceiver(pipActionReceiver)
    }

    private fun updatePipParams() {
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    /** Before Android 12 there is no auto-enter; Home triggers this instead. */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            viewModel.playerSettings.value?.autoPip == true && currentIsVideo() &&
            viewModel.controller.value?.isPlaying == true
        ) {
            enterPip()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (isInPictureInPictureMode) wasInPip = true
        // Leaving PiP without coming back to full screen means the window was closed: stop like a closed player.
        if (!isInPictureInPictureMode && !leavingAsAudio && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            viewModel.controller.value?.pause()
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Opened from somewhere (mini player, notification): leaving returns there as usual.
        wasInPip = false
    }

    override fun onStart() {
        super.onStart()
        setVideoDisabled(false)
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations || isInPictureInPictureMode || !currentIsVideo()) return
        val player = viewModel.controller.value ?: return
        if (leavingAsAudio || viewModel.playerSettings.value?.backgroundVideo == true) {
            // Nobody sees the picture: decode the sound only until the player is visible again.
            setVideoDisabled(true)
        } else {
            player.pause()
        }
    }

    /**
     * Turning the video track back on makes the player reload from the current position, which makes the sound
     * stutter; with "keep decoding the picture" the track stays on and only the decoding costs battery.
     */
    private fun setVideoDisabled(disabled: Boolean) {
        if (disabled && viewModel.playerSettings.value?.keepVideoDecoding == true) return
        val player = viewModel.controller.value ?: return
        if (!player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return
        val params = player.trackSelectionParameters
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) == disabled) return
        player.trackSelectionParameters = params.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled).build()
    }
}

private const val ACTION_PIP = "net.lenni0451.fileexplorer.action.PIP"
private const val EXTRA_PIP_ACTION = "pip_action"
private const val PIP_PLAY = "play"
private const val PIP_PAUSE = "pause"
private const val PIP_NEXT = "next"
private const val PIP_PREVIOUS = "previous"
private const val PIP_SOUND_ONLY = "sound_only"
