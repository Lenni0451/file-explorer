package net.lenni0451.fileexplorer.ui.player

import android.app.ActivityManager
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import dagger.hilt.android.AndroidEntryPoint
import net.lenni0451.fileexplorer.core.data.settings.ThemeMode
import net.lenni0451.fileexplorer.core.model.VideoBackAction
import net.lenni0451.fileexplorer.MainActivity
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val appearance by viewModel.appearance.collectAsStateWithLifecycle()
            val controller by viewModel.controller.collectAsStateWithLifecycle()
            val settings by viewModel.playerSettings.collectAsStateWithLifecycle()
            val sleep by viewModel.sleepState.collectAsStateWithLifecycle()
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val auto = viewModel.playerSettings.value?.autoPip == true && currentIsVideo() && player?.isPlaying == true
            builder.setAutoEnterEnabled(auto)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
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
        if (!isInPictureInPictureMode && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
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

    private fun setVideoDisabled(disabled: Boolean) {
        val player = viewModel.controller.value ?: return
        if (!player.isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return
        val params = player.trackSelectionParameters
        if (params.disabledTrackTypes.contains(C.TRACK_TYPE_VIDEO) == disabled) return
        player.trackSelectionParameters = params.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, disabled).build()
    }
}
