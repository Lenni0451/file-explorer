package net.lenni0451.fileexplorer.player

import kotlinx.coroutines.delay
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

/**
 * Fades out until [endsAt], then calls [onElapsed]. Full volume comes back afterwards, also when the timer is
 * cancelled or replaced; restoring it before [onElapsed] paused playback would be audible.
 */
internal suspend fun fadeForSleepTimer(
    endsAt: Long,
    fadeMillis: Long,
    now: () -> Long = System::currentTimeMillis,
    setVolume: (Float) -> Unit,
    onElapsed: () -> Unit,
) {
    try {
        delay((endsAt - fadeMillis - now()).coerceAtLeast(0))
        while (now() < endsAt) {
            setVolume(((endsAt - now()).toFloat() / fadeMillis).coerceIn(0f, 1f))
            delay(100)
        }
        onElapsed()
    } finally {
        setVolume(1f)
    }
}
