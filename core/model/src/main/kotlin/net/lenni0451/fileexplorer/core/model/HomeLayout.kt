package net.lenni0451.fileexplorer.core.model

/** Where an entry belongs naturally; new entries of a kind show up in the category made from it. */
enum class HomeSection { STORAGE, FOLDERS, LIBRARY, NETWORK, BOOKMARKS }

/**
 * A category of the home screen. [section] is set for the built-in ones (their default title, and where new entries
 * of that kind go); [title] is the user's name for it, null for the built-in default. [items] are entry keys
 * (see [HomeKeys]) in the user's order; it may hold entries that aren't there right now (a USB drive unplugged).
 */
data class HomeCategory(
    val id: String,
    val title: String? = null,
    val section: HomeSection? = null,
    val items: List<String> = emptyList(),
)

/** A category with the entries it shows right now. */
data class ResolvedCategory(val category: HomeCategory, val items: List<String>)

/**
 * The user's home screen: categories in order, and the entries taken off it ([removed], which can be added back).
 * Entries that are in no category and weren't removed (everything, until the user edits the screen; later a new
 * bookmark or connection, a drive plugged in for the first time) go to the category of their [HomeSection], or the
 * last category if the user deleted that one.
 */
data class HomeLayout(
    val categories: List<HomeCategory> = HomeSection.entries.map { HomeCategory(id = it.name.lowercase(), section = it) },
    /** The system root is something most people never need, so it starts off the screen. */
    val removed: Set<String> = setOf(HomeKeys.ROOT),
) {
    /**
     * The categories with the entries they show, given what is [available] (by natural section, in natural order).
     * Entries [placedLast] (action buttons like "Add connection") stay behind entries added automatically.
     */
    fun resolve(available: Map<HomeSection, List<String>>, placedLast: Set<String> = setOf(HomeKeys.ADD_CONNECTION)): List<ResolvedCategory> {
        val all = available.values.flatten().toSet()
        val seen = HashSet<String>()
        val shown = categories.map { category ->
            category.items.filter { it in all && it !in removed && seen.add(it) }.toMutableList()
        }
        if (categories.isEmpty()) return emptyList()
        for (section in HomeSection.entries) {
            val target = categories.indexOfFirst { it.section == section }.takeIf { it >= 0 } ?: categories.lastIndex
            for (key in available[section].orEmpty()) {
                if (key in removed || !seen.add(key)) continue
                val list = shown[target]
                val at = list.indexOfFirst { it in placedLast }.takeIf { it >= 0 && key !in placedLast } ?: list.size
                list.add(at, key)
            }
        }
        return categories.mapIndexed { i, category -> ResolvedCategory(category, shown[i]) }
    }

    /**
     * This layout with every category's items spelled out as [resolve] shows them (entries not there right now kept
     * at the end), so that editing works on what the user sees. Keys of [gone] entries (deleted bookmarks and
     * connections) are dropped.
     */
    fun materialize(available: Map<HomeSection, List<String>>, gone: (String) -> Boolean = { false }): HomeLayout {
        val all = available.values.flatten().toSet()
        val resolved = resolve(available)
        return copy(
            categories = resolved.map { (category, items) ->
                category.copy(items = items + category.items.filter { it !in all && !gone(it) && it !in items })
            },
            removed = removed.filterTo(mutableSetOf()) { it in all || !gone(it) },
        )
    }

    /** Takes [key] off the screen. */
    fun remove(key: String): HomeLayout =
        copy(categories = categories.map { it.copy(items = it.items - key) }, removed = removed + key)

    /** Puts [key] at the end of category [categoryId]. */
    fun add(key: String, categoryId: String): HomeLayout = copy(
        categories = categories.map { c ->
            val without = c.items - key
            if (c.id == categoryId) c.copy(items = without + key) else c.copy(items = without)
        },
        removed = removed - key,
    )

    /** Each category's shown entries in the new [order] (category id to keys); entries not shown right now stay. */
    fun arrange(order: List<Pair<String, List<String>>>): HomeLayout {
        val moved = order.flatMap { it.second }.toSet()
        val byId = categories.associateBy { it.id }
        return copy(
            categories = order.mapNotNull { (id, keys) ->
                val c = byId[id] ?: return@mapNotNull null
                c.copy(items = keys + c.items.filter { it !in moved })
            } + categories.filter { c -> order.none { it.first == c.id } }.map { c -> c.copy(items = c.items.filter { it !in moved }) },
        )
    }

    fun moveCategory(id: String, toIndex: Int): HomeLayout {
        val from = categories.indexOfFirst { it.id == id }
        if (from < 0) return this
        return copy(categories = categories.toMutableList().apply { add(toIndex.coerceIn(0, lastIndex), removeAt(from)) })
    }

    fun addCategory(id: String, title: String): HomeLayout = copy(categories = categories + HomeCategory(id = id, title = title))

    fun renameCategory(id: String, title: String?): HomeLayout =
        copy(categories = categories.map { if (it.id == id) it.copy(title = title) else it })

    /** Deletes category [id]; its entries go off the screen (they can be added back). */
    fun deleteCategory(id: String): HomeLayout {
        val category = categories.firstOrNull { it.id == id } ?: return this
        return copy(categories = categories - category, removed = removed + category.items)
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

    /** Entries that are gone for good when they aren't there (unlike drives, which come back). */
    fun isDeletable(key: String) = key.startsWith("bm:") || (key.startsWith("conn:") && key != ADD_CONNECTION)
}
