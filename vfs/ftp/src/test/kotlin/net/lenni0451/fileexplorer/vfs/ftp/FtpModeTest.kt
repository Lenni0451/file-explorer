package net.lenni0451.fileexplorer.vfs.ftp

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FtpModeTest {
    private fun mode(listing: String) = FtpFileSystemProvider.unixMode(listing)?.toString(8)

    @Test
    fun readsModesFromBothListingForms() {
        assertThat(mode("type=file;size=3;UNIX.mode=0755;UNIX.uid=1000; run.sh")).isEqualTo("755")
        assertThat(mode("-rw-r-----    1 1000     1000            3 Nov 29 16:00 a")).isEqualTo("640")
        assertThat(mode("-rwsr-sr-t    1 0        0               3 Nov 29 16:00 b")).isEqualTo("7755")
        assertThat(mode("-rwSr--r-T    1 0        0               3 Nov 29 16:00 c")).isEqualTo("5644")
    }

    @Test
    fun guessesNothingWhenTheListingStatesNoMode() {
        assertThat(mode("type=file;size=3;perm=adfrw; a.txt")).isNull()
        assertThat(mode("11-29-26  04:00PM                    3 a.txt")).isNull()
        assertThat(mode("drwxr-xr-x    2 1000     1000         4096 Nov 29 16:00 folder")).isNull()
    }
}
