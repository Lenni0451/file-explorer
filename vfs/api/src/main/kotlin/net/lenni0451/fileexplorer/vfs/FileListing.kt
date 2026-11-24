package net.lenni0451.fileexplorer.vfs

import net.lenni0451.fileexplorer.core.model.SortBy
import net.lenni0451.fileexplorer.core.model.ViewOptions

/** Applies [ViewOptions] (hidden filter + sorting) to a raw directory listing. */
object FileListing {
    fun apply(entries: List<FileEntry>, options: ViewOptions): List<FileEntry> {
        val visible = if (options.showHidden) entries else entries.filterNot { it.isHidden }
        return visible.sortedWith(comparator(options))
    }

    fun comparator(options: ViewOptions): Comparator<FileEntry> {
        val byName = Comparator<FileEntry> { a, b -> NaturalOrder.compare(a.name, b.name) }
        val primary: Comparator<FileEntry> = when (options.sortBy) {
            SortBy.NAME -> byName
            SortBy.DATE -> compareBy<FileEntry> { it.lastModified }.then(byName)
            // Folders have no size; sort them by item count instead so the order stays meaningful.
            SortBy.SIZE -> compareBy<FileEntry> { if (it.isDirectory) (it.childCount ?: 0).toLong() else it.size }.then(byName)
            SortBy.TYPE -> compareBy<FileEntry> { it.extension }.then(byName)
        }
        val directional = if (options.ascending) primary else primary.reversed()
        return if (options.foldersFirst) compareBy<FileEntry> { !it.isDirectory }.then(directional) else directional
    }
}

/** Case-insensitive comparison that orders embedded numbers numerically ("file2" < "file10"). */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val startA = i
                val startB = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val numA = a.substring(startA, i).trimStart('0')
                val numB = b.substring(startB, j).trimStart('0')
                if (numA.length != numB.length) return numA.length - numB.length
                val cmp = numA.compareTo(numB)
                if (cmp != 0) return cmp
            } else {
                val cmp = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (cmp != 0) return cmp
                i++
                j++
            }
        }
        val remaining = (a.length - i) - (b.length - j)
        // Fall back to a case-sensitive comparison so distinct names never compare equal.
        return if (remaining != 0) remaining else a.compareTo(b)
    }
}
