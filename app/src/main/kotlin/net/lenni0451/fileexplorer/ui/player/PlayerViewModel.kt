package net.lenni0451.fileexplorer.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.session.MediaController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.core.data.settings.AppearanceSettings
import net.lenni0451.fileexplorer.core.data.settings.SettingsRepository
import net.lenni0451.fileexplorer.core.model.PlayMode
import net.lenni0451.fileexplorer.core.model.PlayerSettings
import net.lenni0451.fileexplorer.core.model.TimingSettings
import net.lenni0451.fileexplorer.player.MediaItems
import net.lenni0451.fileexplorer.player.PlayerController
import net.lenni0451.fileexplorer.player.SleepTimer
import net.lenni0451.fileexplorer.player.SleepTimerState
import net.lenni0451.fileexplorer.ui.openwith.OpenWithController
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val playerController: PlayerController,
    private val settings: SettingsRepository,
    private val sleepTimer: SleepTimer,
    private val openWith: OpenWithController,
    private val registry: VfsRegistry,
) : ViewModel() {
    private val _controller = MutableStateFlow<MediaController?>(null)
    val controller: StateFlow<MediaController?> = _controller.asStateFlow()

    val playerSettings: StateFlow<PlayerSettings?> = settings.player.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val timings: StateFlow<TimingSettings> = settings.timings.stateIn(viewModelScope, SharingStarted.Eagerly, TimingSettings())
    val appearance: StateFlow<AppearanceSettings?> = settings.appearance.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val sleepState: StateFlow<SleepTimerState?> = sleepTimer.state

    init {
        viewModelScope.launch { _controller.value = playerController.controller() }
    }

    fun cyclePlayMode() = edit { settings.setPlayMode(it.playMode.next()) }
    fun setPlayMode(mode: PlayMode) = edit { settings.setPlayMode(mode) }
    fun toggleShuffle() = edit { settings.setShuffle(!it.shuffle) }
    fun setSpeed(speed: Float) = edit { settings.setSpeed(speed) }

    fun startSleepTimer(minutes: Int) {
        sleepTimer.start(minutes)
        edit { settings.setSleepTimerMinutes(minutes) }
    }

    fun sleepAtEndOfItem() = sleepTimer.startEndOfItem()
    fun cancelSleepTimer() = sleepTimer.cancel()

    /** Hands the current file to another app (and pauses here). */
    fun openWithOtherApp() {
        val controller = _controller.value ?: return
        val path = MediaItems.pathOf(controller.currentMediaItem) ?: return
        controller.pause()
        viewModelScope.launch {
            val entry = runCatching { registry.fileSystemFor(path).stat(path) }.getOrNull() ?: return@launch
            openWith.open(entry, forceChooser = true)
        }
    }

    private fun edit(block: suspend (PlayerSettings) -> Unit) {
        val current = playerSettings.value ?: return
        viewModelScope.launch { block(current) }
    }
}
