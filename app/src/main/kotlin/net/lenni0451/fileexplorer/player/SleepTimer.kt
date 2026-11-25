package net.lenni0451.fileexplorer.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SleepTimerState {
    /** Pause at [endsAt] (epoch millis). */
    data class At(val endsAt: Long) : SleepTimerState

    /** Pause when the current item ends. */
    data object EndOfItem : SleepTimerState
}

/** Shared between the player UI (sets it) and the playback service (enforces it). */
@Singleton
class SleepTimer @Inject constructor() {
    private val _state = MutableStateFlow<SleepTimerState?>(null)
    val state: StateFlow<SleepTimerState?> = _state.asStateFlow()

    fun start(minutes: Int) {
        _state.value = SleepTimerState.At(System.currentTimeMillis() + minutes * 60_000L)
    }

    fun startEndOfItem() {
        _state.value = SleepTimerState.EndOfItem
    }

    fun cancel() {
        _state.value = null
    }
}
