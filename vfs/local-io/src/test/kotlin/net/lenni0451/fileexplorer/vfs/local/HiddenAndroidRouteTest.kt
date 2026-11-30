package net.lenni0451.fileexplorer.vfs.local

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HiddenAndroidRouteTest {
    private val m = '⁦'

    @Test
    fun theMarkerGoesInFrontOfTheAndroidFolder() {
        assertThat(HiddenAndroidRoute.withMarker("/storage/emulated/0/Android/data", m))
            .isEqualTo("/storage/emulated/0/${m}Android/data")
        assertThat(HiddenAndroidRoute.withMarker("/storage/emulated/0/Android/obb/com.example/main.obb", m))
            .isEqualTo("/storage/emulated/0/${m}Android/obb/com.example/main.obb")
        assertThat(HiddenAndroidRoute.withMarker("/storage/1234-ABCD/Android/data/com.example", m))
            .isEqualTo("/storage/1234-ABCD/${m}Android/data/com.example")
        assertThat(HiddenAndroidRoute.withMarker("/mnt/media_rw/1234-ABCD/Android/data", m))
            .isEqualTo("/mnt/media_rw/1234-ABCD/${m}Android/data")
    }

    @Test
    fun otherPathsAreLeftAlone() {
        assertThat(HiddenAndroidRoute.withMarker("/storage/emulated/0/Android/media/com.example", m)).isNull()
        assertThat(HiddenAndroidRoute.withMarker("/storage/emulated/0/Download/Android/data", m)).isNull()
        assertThat(HiddenAndroidRoute.withMarker("/storage/emulated/0/Android", m)).isNull()
        assertThat(HiddenAndroidRoute.withMarker("/data/data/com.example", m)).isNull()
    }

    @Test
    fun withoutAWorkingRouteNothingIsRewritten() {
        // No /storage on the build machine: the probe fails, so paths stay as they are.
        assertThat(HiddenAndroidRoute.rewrite("/storage/emulated/0/Android/data/com.example")).isNull()
        assertThat(HiddenAndroidRoute.recheck("/storage/emulated/0/Android/data/com.example")).isFalse()
    }
}
