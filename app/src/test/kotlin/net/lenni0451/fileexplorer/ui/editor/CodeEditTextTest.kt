package net.lenni0451.fileexplorer.ui.editor

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CodeEditTextTest {
    @Test
    fun wordWrapAlwaysScrollsVertically() {
        assertThat(chooseScrollAxis(dx = 100f, dy = 10f, horizontallyScrolls = false, lockScrollAxis = false))
            .isEqualTo(ScrollAxis.VERTICAL)
        assertThat(chooseScrollAxis(dx = 100f, dy = 10f, horizontallyScrolls = false, lockScrollAxis = true))
            .isEqualTo(ScrollAxis.VERTICAL)
    }

    @Test
    fun unlockedHorizontalScrollsBothAxes() {
        assertThat(chooseScrollAxis(dx = 100f, dy = 10f, horizontallyScrolls = true, lockScrollAxis = false))
            .isEqualTo(ScrollAxis.BOTH)
        assertThat(chooseScrollAxis(dx = 10f, dy = 100f, horizontallyScrolls = true, lockScrollAxis = false))
            .isEqualTo(ScrollAxis.BOTH)
    }

    @Test
    fun lockedScrollPicksDominantAxis() {
        assertThat(chooseScrollAxis(dx = -80f, dy = 20f, horizontallyScrolls = true, lockScrollAxis = true))
            .isEqualTo(ScrollAxis.HORIZONTAL)
        assertThat(chooseScrollAxis(dx = 20f, dy = -80f, horizontallyScrolls = true, lockScrollAxis = true))
            .isEqualTo(ScrollAxis.VERTICAL)
        // Exact diagonal favors horizontal so panning a long line stays easy.
        assertThat(chooseScrollAxis(dx = 30f, dy = 30f, horizontallyScrolls = true, lockScrollAxis = true))
            .isEqualTo(ScrollAxis.HORIZONTAL)
    }
}
