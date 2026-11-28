package net.lenni0451.fileexplorer.core.model

enum class HomeSection { STORAGE, FOLDERS, LIBRARY, NETWORK, BOOKMARKS }

/**
 * Order and visibility of the home screen's sections and of the entries in them. Entries are identified by
 * stable keys (see [HomeKeys]); entries without a stored position (a new bookmark, a USB drive plugged in for
 * the first time) keep their natural place after the ordered ones.
 */
data class HomeLayout(
    val sections: List<HomeSection> = HomeSection.entries,
    val hiddenSections: Set<HomeSection> = emptySet(),
    val entryOrder: Map<HomeSection, List<String>> = emptyMap(),
    /** The system root is something most people never need, so it starts hidden. */
    val hiddenEntries: Set<String> = setOf(HomeKeys.ROOT),
) {
    /** All sections in the user's order; ones missing from the stored order (added in an update) come last. */
    val orderedSections: List<HomeSection> get() = (sections + HomeSection.entries).distinct()

    fun isVisible(section: HomeSection) = section !in hiddenSections
    fun isVisible(key: String) = key !in hiddenEntries

    /** [items] in the user's order for [section]. */
    fun <T> order(section: HomeSection, items: List<T>, key: (T) -> String): List<T> {
        val position = entryOrder[section].orEmpty().withIndex().associate { (i, k) -> k to i }
        // Stable sort: unknown entries keep their natural order behind the known ones.
        return items.sortedBy { position[key(it)] ?: Int.MAX_VALUE }
    }
}

object HomeKeys {
    const val ROOT = "root"
    const val TRASH = "trash"
    const val STORAGE_TOOLS = "storage_tools"
    const val APPS = "apps"
    const val SERVER = "server"
    const val ADD_CONNECTION = "conn:add"
    fun volume(rootPath: String) = "vol:$rootPath"
    fun folder(dirName: String) = "folder:$dirName"
    fun library(id: String) = "lib:$id"
    fun connection(id: Long) = "conn:$id"
    fun bookmark(path: String) = "bm:$path"
}
