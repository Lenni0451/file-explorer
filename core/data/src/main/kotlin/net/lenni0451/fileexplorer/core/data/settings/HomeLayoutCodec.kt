package net.lenni0451.fileexplorer.core.data.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.lenni0451.fileexplorer.core.model.HomeCategory
import net.lenni0451.fileexplorer.core.model.HomeLayout
import net.lenni0451.fileexplorer.core.model.HomeSection

/** The home layout as JSON in the settings. */
internal object HomeLayoutCodec {
    @Serializable
    private data class Stored(val categories: List<StoredCategory>, val removed: List<String>)

    @Serializable
    private data class StoredCategory(val id: String, val title: String? = null, val section: String? = null, val items: List<String>)

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(layout: HomeLayout): String = json.encodeToString(
        Stored.serializer(),
        Stored(
            categories = layout.categories.map { StoredCategory(it.id, it.title, it.section?.name, it.items) },
            removed = layout.removed.toList(),
        ),
    )

    /** Null if [text] can't be read (then the default layout applies). */
    fun decode(text: String): HomeLayout? = runCatching {
        val stored = json.decodeFromString(Stored.serializer(), text)
        HomeLayout(
            categories = stored.categories.map { c ->
                HomeCategory(c.id, c.title, HomeSection.entries.firstOrNull { it.name == c.section }, c.items)
            },
            removed = stored.removed.toSet(),
        )
    }.getOrNull()
}
