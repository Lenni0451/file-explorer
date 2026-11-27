package net.lenni0451.fileexplorer.data

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.core.model.CacheSettings
import org.junit.Test
import java.io.File

class CachePolicyTest {
    private val hour = 60 * 60 * 1000L
    private val mib = 1024L * 1024
    private val now = 1_000 * hour

    private fun copy(name: String, hoursAgo: Double, sizeMib: Long, downloading: Boolean = false) =
        CachedCopy(File(name), now - (hoursAgo * hour).toLong(), sizeMib * mib, downloading)

    private fun toDelete(copies: List<CachedCopy>, hours: Int, maxMib: Long) =
        CachePolicy.toDelete(copies, CacheSettings(maxAgeHours = hours, maxSizeBytes = maxMib * mib), now).map { it.folder.name }

    @Test
    fun keepsEverythingWithoutLimits() {
        assertThat(toDelete(listOf(copy("a", 5000.0, 900)), 0, 0)).isEmpty()
    }

    @Test
    fun deletesUnusedCopies() {
        assertThat(toDelete(listOf(copy("old", 25.0, 1), copy("new", 23.0, 1)), 24, 0)).containsExactly("old")
    }

    @Test
    fun deletesLeastRecentlyUsedUntilItFits() {
        val copies = listOf(copy("a", 3.0, 100), copy("b", 2.0, 100), copy("c", 1.0, 100))
        assertThat(toDelete(copies, 0, 250)).containsExactly("a")
        assertThat(toDelete(copies, 0, 100)).containsExactly("a", "b")
    }

    @Test
    fun keepsCopiesInUse() {
        val copies = listOf(copy("busy", 30.0, 100, downloading = true), copy("fresh", 0.05, 500), copy("idle", 2.0, 100))
        // The fresh copy alone is over the limit, but it was just handed to another app.
        assertThat(toDelete(copies, 24, 100)).containsExactly("idle")
    }
}
