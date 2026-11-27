package net.lenni0451.fileexplorer.ui.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SizeLimitTest {
    private val mib = 1024L * 1024
    private val gib = 1024 * mib

    @Test
    fun parsesWholeAndDecimalSizes() {
        assertThat(parseSize("500", SizeUnit.MIB)).isEqualTo(500 * mib)
        assertThat(parseSize("1.5", SizeUnit.GIB)).isEqualTo(gib + gib / 2)
        assertThat(parseSize("1,5", SizeUnit.GIB)).isEqualTo(gib + gib / 2)
        assertThat(parseSize(" 2 ", SizeUnit.GIB)).isEqualTo(2 * gib)
    }

    @Test
    fun rejectsNothingAndZero() {
        assertThat(parseSize("", SizeUnit.GIB)).isNull()
        assertThat(parseSize("0", SizeUnit.MIB)).isNull()
        assertThat(parseSize("1.2.3", SizeUnit.MIB)).isNull()
        assertThat(parseSize("99999999999999", SizeUnit.GIB)).isNull()
    }

    @Test
    fun showsSizesInTheBiggestFittingUnit() {
        assertThat(sizeForEditing(500 * mib)).isEqualTo("500" to SizeUnit.MIB)
        assertThat(sizeForEditing(2 * gib)).isEqualTo("2" to SizeUnit.GIB)
        assertThat(sizeForEditing(gib + gib / 2)).isEqualTo("1.5" to SizeUnit.GIB)
    }
}
