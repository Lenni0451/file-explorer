package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * One file or folder of a [SizeTree]. Folders know the totals of everything below them; their [children] are
 * sorted by size, largest first. Paths aren't stored (they would take most of the memory of a big scan) but
 * built from the names up to the root.
 */
class SizeNode internal constructor(
    val name: String,
    val isDirectory: Boolean,
    val parent: SizeNode?,
    private val rootPath: VfsPath? = null,
) {
    /** Bytes of this file, or of everything below this folder. */
    var size: Long = 0
        internal set

    /** Files below this folder (1 for a file). */
    var files: Int = 0
        internal set

    /** Folders below this folder, not counting itself. */
    var folders: Int = 0
        internal set

    var lastModified: Long = 0
        internal set

    /** Folders below (or this one) that couldn't be read, so the totals miss what they hold. */
    var unreadable: Int = 0
        internal set

    internal val childList = ArrayList<SizeNode>(0)
    val children: List<SizeNode> get() = childList

    val path: VfsPath get() = parent?.path?.child(name) ?: rootPath!!
    val kind: FileKind get() = if (isDirectory) FileKind.FOLDER else FileKind.forExtension(name.substringAfterLast('.', ""))

    /** How many levels below [ancestor] this node is (0 for itself), or -1 if it isn't below it. */
    fun depthBelow(ancestor: SizeNode): Int {
        var node: SizeNode? = this
        var depth = 0
        while (node != null) {
            if (node === ancestor) return depth
            node = node.parent
            depth++
        }
        return -1
    }

    override fun toString() = "SizeNode($name, $size)"
}

/** Bytes and number of the files of one [FileKind]. */
data class KindTotal(val kind: FileKind, val bytes: Long, val count: Int)

/** The result of a [StorageScan]: sizes of everything below [root]. */
class SizeTree(val root: SizeNode, val scannedAt: Long) {
    /** The node at [path], if it is part of the tree. */
    fun find(path: VfsPath): SizeNode? {
        val rootPath = root.path
        if (path == rootPath) return root
        val prefix = rootPath.path.trimEnd('/') + "/"
        if (path.scheme != rootPath.scheme || path.authority != rootPath.authority || !path.path.startsWith(prefix)) return null
        var node = root
        for (name in path.path.removePrefix(prefix).split('/').filter { it.isNotEmpty() }) {
            node = node.childList.firstOrNull { it.name == name } ?: return null
        }
        return node
    }

    /** Takes [node] (deleted) out of the tree and its sizes out of the totals above it. */
    fun remove(node: SizeNode) {
        val parent = node.parent ?: return
        if (!parent.childList.remove(node)) return
        var above: SizeNode? = parent
        while (above != null) {
            above.size -= node.size
            above.files -= node.files
            above.folders -= node.folders + if (node.isDirectory) 1 else 0
            above.unreadable -= node.unreadable
            above.childList.sortWith(BY_SIZE)
            above = above.parent
        }
    }

    companion object {
        internal val BY_SIZE = compareByDescending<SizeNode> { it.size }.thenBy { it.name }

        /** The [limit] largest files below [node] that pass [accept], largest first. */
        fun largestFiles(node: SizeNode, limit: Int, accept: (SizeNode) -> Boolean = { true }): List<SizeNode> {
            val heap = PriorityQueue<SizeNode>(limit + 1, compareBy { it.size })
            walkFiles(node) { file ->
                if (!accept(file)) {
                    // Not wanted.
                } else if (heap.size < limit) {
                    heap += file
                } else if (file.size > heap.peek().size) {
                    heap.poll()
                    heap += file
                }
            }
            return heap.sortedWith(BY_SIZE)
        }

        /** Totals per [FileKind] of the files below [node], largest first. */
        fun byKind(node: SizeNode): List<KindTotal> {
            val bytes = LongArray(FileKind.entries.size)
            val counts = IntArray(FileKind.entries.size)
            walkFiles(node) { file ->
                val kind = file.kind.ordinal
                bytes[kind] += file.size
                counts[kind]++
            }
            return FileKind.entries.filter { counts[it.ordinal] > 0 }
                .map { KindTotal(it, bytes[it.ordinal], counts[it.ordinal]) }
                .sortedByDescending { it.bytes }
        }

        private inline fun walkFiles(node: SizeNode, action: (SizeNode) -> Unit) {
            val stack = ArrayDeque<SizeNode>().apply { add(node) }
            while (stack.isNotEmpty()) {
                val next = stack.removeLast()
                if (next.isDirectory) stack.addAll(next.childList) else action(next)
            }
        }
    }
}

/** Live counters of a running [StorageScan], safe to read from any thread. */
class ScanProgress {
    val bytes = AtomicLong()
    val files = AtomicInteger()
    val folders = AtomicInteger()

    @Volatile
    var current: VfsPath? = null
}

/**
 * Walks everything below a folder and adds up the sizes, TreeSize-style. Symbolic links count as themselves and
 * aren't followed (a link to a parent would never end, and a link's target is counted where it really lives).
 * Folders that can't be read are counted as [SizeNode.unreadable] and the scan goes on.
 */
class StorageScan(private val registry: VfsRegistry, private val parallelism: Int = 4) {
    suspend fun scan(root: VfsPath, progress: ScanProgress = ScanProgress()): SizeTree {
        val rootEntry = registry.fileSystemFor(root).stat(root)
        val node = SizeNode(root.name, isDirectory = true, parent = null, rootPath = root)
        node.lastModified = rootEntry?.lastModified ?: 0
        val permits = Semaphore(parallelism.coerceAtLeast(1))
        coroutineScope { scanFolder(node, root, permits, progress) }
        return SizeTree(node, System.currentTimeMillis())
    }

    private suspend fun scanFolder(node: SizeNode, path: VfsPath, permits: Semaphore, progress: ScanProgress) {
        coroutineContext.ensureActive()
        val entries = try {
            permits.withPermit {
                progress.current = path
                registry.fileSystemFor(path).scan(path)
            }
        } catch (e: VfsException) {
            node.unreadable = 1
            return
        }
        val folders = ArrayList<SizeNode>()
        node.childList.ensureCapacity(entries.size)
        for (entry in entries) {
            val directory = entry.isDirectory && !entry.isSymlink
            val child = SizeNode(entry.name, directory, node)
            child.lastModified = entry.lastModified
            if (directory) {
                folders += child
            } else {
                child.size = entry.size.coerceAtLeast(0)
                child.files = 1
                progress.bytes.addAndGet(child.size)
                progress.files.incrementAndGet()
            }
            node.childList += child
        }
        progress.folders.addAndGet(folders.size)
        if (folders.isNotEmpty()) {
            coroutineScope {
                for (folder in folders) launch { scanFolder(folder, path.child(folder.name), permits, progress) }
            }
        }
        // Everything below is complete now: add it up.
        var size = 0L
        var files = 0
        var subfolders = 0
        var unreadable = node.unreadable
        for (child in node.childList) {
            size += child.size
            files += child.files
            unreadable += child.unreadable
            if (child.isDirectory) subfolders += 1 + child.folders
        }
        node.size = size
        node.files = files
        node.folders = subfolders
        node.unreadable = unreadable
        node.childList.sortWith(SizeTree.BY_SIZE)
        node.childList.trimToSize()
    }
}
