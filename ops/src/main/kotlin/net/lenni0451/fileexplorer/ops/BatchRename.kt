package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.CancellationException
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry

/**
 * What a batch rename does to each name: every match of [find] becomes [replace]. An empty [find] replaces the
 * whole name. In both, `{n}` is the item's number (1, 2, ... padded to the same width); with [regex], `$1` and
 * `${name}` insert groups. The extension stays unless [includeExtension].
 */
data class RenameRule(
    val find: String,
    val replace: String,
    val regex: Boolean = false,
    val matchCase: Boolean = false,
    val includeExtension: Boolean = false,
) {
    companion object {
        /** Gives every item the [name] and a number, which goes to the end unless [name] places `{n}` itself. */
        fun numbered(name: String) = RenameRule(find = "", replace = if ("{n}" in name) name else "${name.trim()} {n}")
    }
}

enum class RenameProblem {
    /** The new name is empty or contains characters file names can't have. */
    INVALID,

    /** Another renamed item gets the same name. */
    DUPLICATE,

    /** A file that isn't renamed already has the name. */
    EXISTS,
}

data class RenamePreview(val path: VfsPath, val newName: String, val problem: RenameProblem? = null) {
    val changed: Boolean get() = newName != path.name
}

object BatchRename {
    /** The compiled pattern, or the reason it doesn't compile. */
    fun compile(rule: RenameRule): Result<Regex?> = runCatching {
        if (rule.find.isEmpty()) return@runCatching null
        val options = if (rule.matchCase) emptySet() else setOf(RegexOption.IGNORE_CASE)
        Regex(if (rule.regex) rule.find else Regex.escape(rule.find), options)
    }

    /**
     * The new name of each of [paths] in that order. [existing] are the names already in each item's folder
     * (null if unknown); clashes are compared ignoring case because Android's shared storage and memory cards
     * don't tell names apart by case.
     */
    fun preview(paths: List<VfsPath>, rule: RenameRule, existing: (VfsPath) -> Set<String>?): Result<List<RenamePreview>> {
        val pattern = compile(rule).getOrElse { return Result.failure(it) }
        val width = paths.size.toString().length
        val newNames = try {
            paths.mapIndexed { index, path -> newName(path.name, rule, pattern, (index + 1).toString().padStart(width, '0')) }
        } catch (e: Exception) {
            // e.g. "$3" with only two groups
            return Result.failure(e)
        }

        fun key(name: String, path: VfsPath) = name.lowercase() to path.parent
        val problems = arrayOfNulls<RenameProblem>(paths.size)
        paths.indices.forEach { if (newNames[it] != paths[it].name && !VfsPath.isValidName(newNames[it])) problems[it] = RenameProblem.INVALID }
        // Names in the folders that aren't part of the rename.
        val selectedOld = paths.map { key(it.name, it) }.toSet()
        paths.indices.forEach { i ->
            val k = key(newNames[i], paths[i])
            if (problems[i] == null && newNames[i] != paths[i].name && k !in selectedOld &&
                existing(paths[i])?.any { it.lowercase() == k.first } == true
            ) problems[i] = RenameProblem.EXISTS
        }
        // Items that can't be renamed keep their old name, which may in turn block others: repeat until stable.
        while (true) {
            val finals = paths.indices.map { i -> if (problems[i] == null) key(newNames[i], paths[i]) else key(paths[i].name, paths[i]) }
            val counts = finals.groupingBy { it }.eachCount()
            val clashing = paths.indices.filter { i -> problems[i] == null && newNames[i] != paths[i].name && counts.getValue(finals[i]) > 1 }
            if (clashing.isEmpty()) break
            clashing.forEach { problems[it] = RenameProblem.DUPLICATE }
        }
        return Result.success(paths.mapIndexed { i, path -> RenamePreview(path, newNames[i], problems[i]) })
    }

    private fun newName(name: String, rule: RenameRule, pattern: Regex?, number: String): String {
        val dot = name.lastIndexOf('.')
        val (base, ext) = if (!rule.includeExtension && dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
        val replacement = rule.replace.replace("{n}", number)
        val result = when {
            pattern == null -> replacement
            rule.regex -> pattern.replace(base, replacement)
            else -> pattern.replace(base, Regex.escapeReplacement(replacement))
        }
        return result.trim() + ext
    }

    /**
     * Renames everything in [previews] that changes and has no problem. Names that another item (or the same
     * one, in a different case) still has are freed first by renaming through a temporary name, so swaps and case
     * changes work too. Returns the failed items with their reason.
     */
    suspend fun apply(registry: VfsRegistry, previews: List<RenamePreview>): List<Pair<VfsPath, String>> {
        val todo = previews.filter { it.changed && it.problem == null }
        val oldNames = todo.map { it.path.name.lowercase() to it.path.parent }.toSet()
        val (viaTemp, direct) = todo.partition { (it.newName.lowercase() to it.path.parent) in oldNames }
        val failed = mutableListOf<Pair<VfsPath, String>>()

        suspend fun rename(path: VfsPath, name: String): VfsPath? = try {
            registry.fileSystemFor(path).rename(path, name)
        } catch (e: CancellationException) {
            throw e
        } catch (e: VfsException) {
            failed += path to (e.message ?: e.javaClass.simpleName)
            null
        }

        for (item in direct) rename(item.path, item.newName)
        val temps = viaTemp.mapIndexedNotNull { index, item ->
            rename(item.path, ".fe-rename-$index-${System.nanoTime()}")?.let { it to item }
        }
        for ((temp, item) in temps) {
            if (rename(temp, item.newName) == null) {
                // Put it back under its old name rather than leaving the temporary one.
                runCatching { registry.fileSystemFor(temp).rename(temp, item.path.name) }
            }
        }
        return failed
    }
}
