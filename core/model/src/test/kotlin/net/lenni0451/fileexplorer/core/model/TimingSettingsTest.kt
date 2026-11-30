package net.lenni0451.fileexplorer.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TimingSettingsTest {
    @Test
    fun defaultsAndPresetsAreWithinTheirRange() {
        for (timing in Timing.entries) {
            assertThat(timing.defaultMillis).isIn(timing.range.first..timing.range.last)
            assertThat(timing.presets).isInOrder()
            timing.presets.forEach { assertThat(it).isIn(timing.range.first..timing.range.last) }
            // The default is one click away.
            assertThat(timing.presets).contains(timing.defaultMillis)
        }
    }

    @Test
    fun unsetValuesAreTheDefaultAndStoredOnesAreClamped() {
        val settings = TimingSettings(mapOf(Timing.SCAN_PROBE to 1L, Timing.PLAYER_CONTROLS_HIDE to 4_000L))
        assertThat(settings[Timing.NETWORK_CONNECT]).isEqualTo(Timing.NETWORK_CONNECT.defaultMillis)
        assertThat(settings[Timing.SCAN_PROBE]).isEqualTo(Timing.SCAN_PROBE.range.first)
        assertThat(settings[Timing.PLAYER_CONTROLS_HIDE]).isEqualTo(4_000L)
    }
}
