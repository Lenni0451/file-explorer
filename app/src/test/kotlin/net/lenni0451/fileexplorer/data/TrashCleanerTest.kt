package net.lenni0451.fileexplorer.data

import com.google.common.truth.Truth.assertThat
import net.lenni0451.fileexplorer.core.model.OperationSettings
import net.lenni0451.fileexplorer.ops.TrashRecord
import net.lenni0451.fileexplorer.vfs.VfsPath
import org.junit.Test

class TrashCleanerTest {
    private val day = 24 * 60 * 60 * 1000L
    private val gib = 1024L * 1024 * 1024
    private val now = 1_000 * day

    private fun item(id: String, daysAgo: Int, size: Long) = TrashRecord(
        id = id,
        originalPath = VfsPath.local("/storage/emulated/0/$id"),
        trashPath = VfsPath.local("/storage/emulated/0/Android/.Trash/x/$id"),
        isDirectory = false,
        size = size,
        deletedAt = now - daysAgo * day,
    )

    private fun expired(items: List<TrashRecord>, days: Int, sizeGib: Int) =
        TrashCleaner.expired(items, OperationSettings(trashMaxAgeDays = days, trashMaxSizeBytes = sizeGib * gib), now).map { it.id }

    @Test
    fun noLimitsKeepEverything() {
        assertThat(expired(listOf(item("a", 400, gib), item("b", 1, 100 * gib)), 0, 0)).isEmpty()
    }

    @Test
    fun oldItemsGo() {
        assertThat(expired(listOf(item("old", 31, 1), item("new", 29, 1)), 30, 0)).containsExactly("old")
    }

    @Test
    fun oldestGoUntilTheBinFits() {
        val items = listOf(item("newest", 1, gib), item("middle", 2, gib), item("oldest", 3, gib))
        assertThat(expired(items, 0, 2)).containsExactly("oldest")
        assertThat(expired(items, 0, 1)).containsExactly("middle", "oldest")
    }

    @Test
    fun aSingleHugeItemStillGoes() {
        assertThat(expired(listOf(item("huge", 0, 3 * gib)), 0, 1)).containsExactly("huge")
    }

    @Test
    fun unknownSizesCountAsEmpty() {
        assertThat(expired(listOf(item("folder", 5, -1), item("file", 1, gib)), 0, 1)).isEmpty()
    }

    @Test
    fun bothLimitsTogether() {
        val items = listOf(item("ancient", 100, 1), item("big", 2, 2 * gib), item("small", 1, gib / 2))
        assertThat(expired(items, 30, 1)).containsExactly("ancient", "big")
    }
}
