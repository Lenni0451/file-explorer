package net.lenni0451.fileexplorer.ui.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TimeLimitTest {
    private val range = 100L..600_000L

    @Test
    fun parsesMillisWithinTheRange() {
        assertThat(parseMillis("1500", range)).isEqualTo(1500L)
        assertThat(parseMillis(" 250 ", range)).isEqualTo(250L)
        assertThat(parseMillis("100", range)).isEqualTo(100L)
        assertThat(parseMillis("600000", range)).isEqualTo(600_000L)
    }

    @Test
    fun rejectsNothingAndValuesOutsideTheRange() {
        assertThat(parseMillis("", range)).isNull()
        assertThat(parseMillis("99", range)).isNull()
        assertThat(parseMillis("600001", range)).isNull()
        assertThat(parseMillis("1.5", range)).isNull()
    }

    @Test
    fun showsSecondsWithoutTrailingZeros() {
        assertThat(secondsText(1000)).isEqualTo("1")
        assertThat(secondsText(1500)).isEqualTo("1.5")
        assertThat(secondsText(1250)).isEqualTo("1.25")
        assertThat(secondsText(60_000)).isEqualTo("60")
    }
}
