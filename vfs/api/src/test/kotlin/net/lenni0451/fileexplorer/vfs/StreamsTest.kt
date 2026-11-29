package net.lenni0451.fileexplorer.vfs

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.FilterInputStream

class StreamsTest {
    private val data = ByteArray(100) { it.toByte() }

    @Test
    fun skipsAllOfItEvenIfSkipDoesLess() {
        val stubborn = object : FilterInputStream(ByteArrayInputStream(data)) {
            private var calls = 0
            override fun skip(n: Long): Long = if (calls++ % 2 == 0) 0 else super.skip(minOf(n, 7))
        }
        stubborn.skipFully(40)
        assertThat(stubborn.read()).isEqualTo(40)
    }

    @Test
    fun stopsAtTheEnd() {
        val input = ByteArrayInputStream(data)
        input.skipFully(1_000)
        assertThat(input.read()).isEqualTo(-1)
    }
}
