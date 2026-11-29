import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class AppVersionTest {
    @Test
    fun releasesAndPreReleasesGoUpInOrder() {
        val versions = listOf(
            "0.9.9", "1.0.0-alpha1", "1.0.0-alpha2", "1.0.0-beta1", "1.0.0-beta29", "1.0.0-rc1", "1.0.0-rc29",
            "1.0.0", "1.0.1-beta1", "1.0.1", "1.0.99", "1.1.0-alpha1", "1.99.99", "2.0.0-rc1", "2.0.0",
        )
        val codes = versions.map(AppVersion::code)
        assertThat(codes).isInStrictOrder()
    }

    @Test
    fun codesAreReadable() {
        assertThat(AppVersion.code("1.2.3")).isEqualTo(1_020_399)
        assertThat(AppVersion.code("1.2.3-beta4")).isEqualTo(1_020_334)
        // Without a number it's the first one.
        assertThat(AppVersion.code("1.0.0-beta")).isEqualTo(AppVersion.code("1.0.0-beta1"))
    }

    @Test
    fun otherVersionsAreRefused() {
        for (version in listOf("1.0", "1.0.0-preview1", "1.0.0-beta30", "1.0.0-beta0", "1.100.0", "1.0.0-Beta1", "v1.0.0", "2100.0.0")) {
            assertThrows(version, IllegalArgumentException::class.java) { AppVersion.code(version) }
        }
    }
}
