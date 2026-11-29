package net.lenni0451.fileexplorer.ui.player

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaNamesTest {
    @Test
    fun `reads profiles from codec strings`() {
        assertThat(MediaNames.profile("avc1.64001F")).isEqualTo("High, level 3.1")
        assertThat(MediaNames.profile("avc1.42E028")).isEqualTo("Baseline, level 4")
        assertThat(MediaNames.profile("hvc1.2.4.L153.B0")).isEqualTo("Main 10, level 5.1")
        assertThat(MediaNames.profile("hev1.1.6.H120.90")).isEqualTo("Main, level 4 (high tier)")
        assertThat(MediaNames.profile("mp4a.40.2")).isEqualTo("LC")
        assertThat(MediaNames.profile("av01.0.04M.10")).isEqualTo("Main")
        assertThat(MediaNames.profile("vp09.02.10.10")).isEqualTo("Profile 2")
    }

    @Test
    fun `gives no profile for unknown or broken codec strings`() {
        assertThat(MediaNames.profile(null)).isNull()
        assertThat(MediaNames.profile("opus")).isNull()
        assertThat(MediaNames.profile("avc1")).isNull()
        assertThat(MediaNames.profile("avc1.zzzzzz")).isNull()
        assertThat(MediaNames.profile("mp4a.6B")).isNull()
    }

    @Test
    fun `knows tags under the names of the different formats`() {
        assertThat(MediaNames.tag("TIT2")).isEqualTo(MediaNames.Tag.TITLE)
        assertThat(MediaNames.tag("title")).isEqualTo(MediaNames.Tag.TITLE)
        assertThat(MediaNames.tag("AlbumArtist")).isEqualTo(MediaNames.Tag.ALBUM_ARTIST)
        assertThat(MediaNames.tag("REPLAYGAIN_TRACK_GAIN")).isNull()
    }
}
