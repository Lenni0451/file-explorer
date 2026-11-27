package net.lenni0451.fileexplorer.core.model

/** Options of the storage tools (analysis, largest files, ...). */
data class StorageToolSettings(
    /** The analysis shows its ring chart above the list. */
    val showChart: Boolean = true,
    /** How many files "Largest files" lists. */
    val largeFilesCount: Int = 100,
) {
    companion object {
        val LARGE_FILES_COUNTS = listOf(50, 100, 250, 500)
    }
}
