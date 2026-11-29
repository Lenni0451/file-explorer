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
            fadeForSleepTimer(100, 1000, now = { 50 }) { volume = it }
        }
        assertThat(volume).isLessThan(1f)
        job.cancelAndJoin()
        assertThat(volume).isEqualTo(1f)
    }

    @Test fun cancellingBeforeFadeRestoresVolume(): Unit = runBlocking {
        var volume = 1f
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            fadeForSleepTimer(10_000, 1000, now = { 0 }) { volume = it }
        }
        job.cancelAndJoin()
        assertThat(volume).isEqualTo(1f)
    }

    @Test fun normalCompletionRestoresVolume(): Unit = runBlocking {
        var clock = 50L
        var volume = 1f
        fadeForSleepTimer(100, 1000, now = { clock }) {
            volume = it
            clock = 100
        }
        assertThat(volume).isEqualTo(1f)
    }
}
