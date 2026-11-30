package net.lenni0451.fileexplorer.ui.settings

import android.content.pm.PackageManager
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.core.data.db.MediaPositionDao
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.PlayMode
import net.lenni0451.fileexplorer.core.model.PlayerSettings
import net.lenni0451.fileexplorer.core.model.QueueScope
import net.lenni0451.fileexplorer.core.model.ResumeMode
import net.lenni0451.fileexplorer.core.model.VideoBackAction
import net.lenni0451.fileexplorer.core.ui.components.SettingsClickItem
import net.lenni0451.fileexplorer.core.ui.components.SettingsRadioItem
import net.lenni0451.fileexplorer.core.ui.components.SettingsSectionHeader
import net.lenni0451.fileexplorer.core.ui.components.SettingsSwitchItem
import net.lenni0451.fileexplorer.ui.player.playModeLabels
import javax.inject.Inject
import androidx.compose.foundation.lazy.rememberLazyListState
import net.lenni0451.fileexplorer.core.ui.components.SettingsHighlightScroller

@HiltViewModel
class PlayerSettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val positions: MediaPositionDao,
) : ViewModel() {
    val player: StateFlow<PlayerSettings?> = settings.player.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun update(block: suspend SettingsRepository.() -> Unit) {
        viewModelScope.launch { settings.block() }
    }

    fun clearPositions() {
        viewModelScope.launch { positions.clear() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSettingsScreen(onBack: () -> Unit, viewModel: PlayerSettingsViewModel = hiltViewModel()) {
    val loaded by viewModel.player.collectAsStateWithLifecycle()
    val settings = loaded ?: return
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val hasPip = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    val close = stringResource(R.string.action_close)
    val clearedMessage = stringResource(R.string.settings_player_positions_cleared)

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_player)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val listState = rememberLazyListState()
        SettingsHighlightScroller(listState) { listState.layoutInfo.viewportSize.height }
        LazyColumn(state = listState, contentPadding = padding) {
            item { SettingsSectionHeader(stringResource(R.string.settings_player_section_playback)) }
            item {
                val labels = playModeLabels()
                SettingsRadioItem(
                    title = stringResource(R.string.settings_player_mode),
                    options = PlayMode.entries.map { it to labels.getValue(it) },
                    selected = settings.playMode,
                    onSelect = { viewModel.update { setPlayMode(it) } },
                    dismissLabel = close,
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_player_close_finished),
                    summary = stringResource(R.string.settings_player_close_finished_summary),
                    checked = settings.closeWhenFinished,
                    onCheckedChange = { viewModel.update { setCloseWhenFinished(it) } },
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_player_shuffle),
                    checked = settings.shuffle,
                    onCheckedChange = { viewModel.update { setShuffle(it) } },
                )
            }
            item {
                SettingsRadioItem(
                    title = stringResource(R.string.settings_player_queue),
                    options = listOf(
                        QueueScope.SAME_TYPE to stringResource(R.string.settings_player_queue_same),
                        QueueScope.ALL_MEDIA to stringResource(R.string.settings_player_queue_all),
                        QueueScope.NONE to stringResource(R.string.settings_player_queue_none),
                    ),
                    selected = settings.queueScope,
                    onSelect = { viewModel.update { setQueueScope(it) } },
                    dismissLabel = close,
                )
            }
            item {
                SettingsRadioItem(
                    title = stringResource(R.string.settings_player_resume),
                    options = listOf(
                        ResumeMode.OFF to stringResource(R.string.settings_player_resume_off),
                        ResumeMode.VIDEOS to stringResource(R.string.settings_player_resume_videos),
                        ResumeMode.ALL to stringResource(R.string.settings_player_resume_all),
                    ),
                    selected = settings.resume,
                    onSelect = { viewModel.update { setResumeMode(it) } },
                    dismissLabel = close,
                )
            }
            item {
                SettingsRadioItem(
                    title = stringResource(R.string.settings_player_seek_step),
                    options = listOf(5, 10, 15, 30).map { it to pluralStringResource(R.plurals.settings_player_seconds, it, it) },
                    selected = settings.seekStepSeconds,
                    onSelect = { viewModel.update { setSeekStep(it) } },
                    dismissLabel = close,
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_player_open_for_audio),
                    summary = stringResource(R.string.settings_player_open_for_audio_summary),
                    checked = settings.openPlayerForAudio,
                    onCheckedChange = { viewModel.update { setOpenPlayerForAudio(it) } },
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_player_pause_disconnect),
                    summary = stringResource(R.string.settings_player_pause_disconnect_summary),
                    checked = settings.pauseOnDisconnect,
                    onCheckedChange = { viewModel.update { setPauseOnDisconnect(it) } },
                )
            }

            item { SettingsSectionHeader(stringResource(R.string.settings_player_section_video)) }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_player_background_video),
                    summary = stringResource(R.string.settings_player_background_video_summary),
                    checked = settings.backgroundVideo,
                    onCheckedChange = { viewModel.update { setBackgroundVideo(it) } },
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_player_keep_video_decoding),
                    summary = stringResource(R.string.settings_player_keep_video_decoding_summary),
                    checked = settings.keepVideoDecoding,
                    onCheckedChange = { viewModel.update { setKeepVideoDecoding(it) } },
                )
            }
            if (hasPip) {
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_player_auto_pip),
                        summary = stringResource(R.string.settings_player_auto_pip_summary),
                        checked = settings.autoPip,
                        onCheckedChange = { viewModel.update { setAutoPip(it) } },
                    )
                }
                item {
                    SettingsSwitchItem(
                        title = stringResource(R.string.settings_player_pip_sound_only),
                        summary = stringResource(R.string.settings_player_pip_sound_only_summary),
                        checked = settings.pipSoundOnly,
                        onCheckedChange = { viewModel.update { setPipSoundOnly(it) } },
                    )
                }
            }
            item {
                SettingsRadioItem(
                    title = stringResource(R.string.settings_player_back_action),
                    options = listOfNotNull(
                        VideoBackAction.STOP to stringResource(R.string.settings_player_back_stop),
                        if (hasPip) VideoBackAction.POPUP to stringResource(R.string.settings_player_back_popup) else null,
                        VideoBackAction.AUDIO to stringResource(R.string.settings_player_back_audio),
                    ),
                    selected = settings.videoBackAction,
                    onSelect = { viewModel.update { setVideoBackAction(it) } },
                    dismissLabel = close,
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_player_gestures),
                    summary = stringResource(R.string.settings_player_gestures_summary),
                    checked = settings.gestures,
                    onCheckedChange = { viewModel.update { setGestures(it) } },
                )
            }
            item {
                SettingsSwitchItem(
                    title = stringResource(R.string.settings_player_controls_on_open),
                    summary = stringResource(R.string.settings_player_controls_on_open_summary),
                    checked = settings.controlsOnOpen,
                    onCheckedChange = { viewModel.update { setControlsOnOpen(it) } },
                )
            }

            item { SettingsSectionHeader(stringResource(R.string.settings_player_section_data)) }
            item {
                SettingsClickItem(
                    title = stringResource(R.string.settings_player_clear_positions),
                    summary = stringResource(R.string.settings_player_clear_positions_summary),
                    onClick = {
                        viewModel.clearPositions()
                        scope.launch { snackbar.showSnackbar(clearedMessage) }
                    },
                )
            }
        }
    }
}
