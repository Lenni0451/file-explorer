package net.lenni0451.fileexplorer.player

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test

class SleepTimerTest {
    @Test fun cancellingDuringFadeRestoresVolume(): Unit = runBlocking {
        var volume = 1f
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            fadeForSleepTimer(100, 1000, now = { 50 }, setVolume = { volume = it }) {}
        }
        assertThat(volume).isLessThan(1f)
        job.cancelAndJoin()
        assertThat(volume).isEqualTo(1f)
    }

    @Test fun cancellingBeforeFadeRestoresVolume(): Unit = runBlocking {
        var volume = 1f
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            fadeForSleepTimer(10_000, 1000, now = { 0 }, setVolume = { volume = it }) {}
        }
        job.cancelAndJoin()
        assertThat(volume).isEqualTo(1f)
    }

    @Test fun normalCompletionPausesBeforeRestoringVolume(): Unit = runBlocking {
        var clock = 50L
        val events = mutableListOf<String>()
        fadeForSleepTimer(
            100, 1000, now = { clock },
            setVolume = {
                events += if (it < 1f) "fade" else "full"
                clock = 100
            },
            onElapsed = { events += "pause" },
        )
        assertThat(events).containsExactly("fade", "pause", "full").inOrder()
    }
}
