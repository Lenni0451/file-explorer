package net.lenni0451.fileexplorer.core.model

/** Options of the storage tools (analysis, largest files, ...). */
data class StorageToolSettings(
    /** The analysis shows its ring chart above the list. */
    val showChart: Boolean = true,
    /** How many files "Largest files" lists. */
    val largeFilesCount: Int = 100,
    /** Smaller files are left out of the duplicate search (lots of tiny equal files are rarely worth a look). */
    val duplicatesMinSize: Long = 100 * 1024,
) {
    companion object {
        val LARGE_FILES_COUNTS = listOf(50, 100, 250, 500)
        val DUPLICATES_MIN_SIZES = listOf(0L, 4L * 1024, 100L * 1024, 1024L * 1024, 10L * 1024 * 1024)
    }
}
