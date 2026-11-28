package net.lenni0451.fileexplorer.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import net.lenni0451.fileexplorer.core.model.RemoteProtocol
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths

/** A connection ID is local to one database; a backup maps it to the ID actually saved during restore. */
internal data class RestoredConnection(val scheme: String, val id: Long)

/** Remaps only references from the backup. Missing mappings are skipped rather than binding to another server. */
internal class BackupReferences(private val connections: Map<Long, RestoredConnection>) {
    fun path(value: String): String? = runCatching { remapPath(VfsPath.parse(value), 0)?.toString() }.getOrNull()

    private fun remapPath(path: VfsPath, depth: Int): VfsPath? {
        if (depth > 16) return null
        if (path.scheme == ArchivePaths.SCHEME) {
            val archive = remapPath(ArchivePaths.archiveOf(path), depth + 1) ?: return null
            return path.segments.fold(ArchivePaths.root(archive)) { parent, name -> parent.child(name) }
        }
        if (RemoteProtocol.forScheme(path.scheme) == null) return path
        val mapped = connections[path.authority.toLongOrNull()]?.takeIf { it.scheme == path.scheme } ?: return null
        return VfsPath.of(path.scheme, mapped.id.toString(), path.path)
    }

    private fun homeKey(key: String): String? = when {
        key == "conn:add" -> key
        key.startsWith("conn:") -> connections[key.removePrefix("conn:").toLongOrNull()]?.let { "conn:${it.id}" }
        key.startsWith("bm:") -> path(key.removePrefix("bm:"))?.let { "bm:$it" }
        else -> key
    }

    fun settings(values: Map<String, Any>): Map<String, Any> = buildMap {
        for ((key, value) in values) {
            val mapped = when {
                value !is String -> value
                key == "home.layout" -> homeLayout(value)
                key == "browser.second_pane_path" || key == "server.root" -> if (value.isEmpty()) value else path(value)
                else -> value
            }
            if (mapped != null) put(key, mapped)
        }
    }

    private fun homeLayout(text: String): String? = runCatching {
        val layout = Json.parseToJsonElement(text).jsonObject
        fun keys(value: kotlinx.serialization.json.JsonElement?): JsonArray = JsonArray(
            (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::homeKey)?.let(::JsonPrimitive) },
        )
        val categories = (layout["categories"] as? JsonArray).orEmpty().map { category ->
            val fields = category.jsonObject
            JsonObject(fields + ("items" to keys(fields["items"])))
        }
        JsonObject(layout + mapOf("categories" to JsonArray(categories), "removed" to keys(layout["removed"]))).toString()
    }.getOrNull()
}
