package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** Files with the same content. [files] are sorted oldest first. */
data class DuplicateGroup(val size: Long, val files: List<SizeNode>) {
    /** What deleting all but one copy would free. */
    val wasted: Long get() = size * (files.size - 1)
}

/** Live counters of a running [DuplicateFinder], safe to read from any thread. */
class DuplicateProgress {
    /** False while the cheap first pass (start and end of each file) runs, true while whole files are compared. */
    @Volatile
    var fullPass = false
    val files = AtomicInteger()
    val filesDone = AtomicInteger()
    val bytes = AtomicLong()
    val bytesDone = AtomicLong()

    @Volatile
    var current: String? = null
}

/**
 * Finds files with identical content among the files of a [SizeTree]: only files of the same size can be equal,
 * of those only the ones whose start and end match are read completely, and those are compared by SHA-256.
 * Files that can't be read are left out.
 */
class DuplicateFinder(private val registry: VfsRegistry, private val parallelism: Int = 2) {
    suspend fun find(root: SizeNode, minSize: Long, progress: DuplicateProgress = DuplicateProgress()): List<DuplicateGroup> {
        val bySize = HashMap<Long, MutableList<SizeNode>>()
        val stack = ArrayDeque<SizeNode>().apply { add(root) }
        val smallest = minSize.coerceAtLeast(1) // Empty files are all "equal", and pointless to list.
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            if (node.isDirectory) stack.addAll(node.children) else if (node.size >= smallest) bySize.getOrPut(node.size) { ArrayList(2) } += node
        }
        var candidates: List<List<SizeNode>> = bySize.values.filter { it.size > 1 }
        val permits = Semaphore(parallelism.coerceAtLeast(1))

        // First pass: start and end of files big enough for that to save work.
        val partial = candidates.filter { it.first().size > PARTIAL_LIMIT }
        progress.files.set(partial.sumOf { it.size })
        progress.bytes.set(partial.sumOf { it.size * 2L * EDGE })
        candidates = candidates.filter { it.first().size <= PARTIAL_LIMIT } +
            partial.flatMap { group -> splitByHash(group, permits, progress) { hashEdges(it, progress) } }

        // Second pass: whole files.
        progress.fullPass = true
        progress.filesDone.set(0)
        progress.bytesDone.set(0)
        progress.files.set(candidates.sumOf { it.size })
        progress.bytes.set(candidates.sumOf { it.size * it.first().size })
        return candidates.flatMap { group -> splitByHash(group, permits, progress) { hashAll(it, progress) } }
            .map { group -> DuplicateGroup(group.first().size, group.sortedBy { it.lastModified }) }
            .sortedWith(compareByDescending<DuplicateGroup> { it.wasted }.thenBy { it.files.first().name })
    }

    /** [group] split into the subgroups (of at least 2) that [hash] can't tell apart. */
    private suspend fun splitByHash(
        group: List<SizeNode>,
        permits: Semaphore,
        progress: DuplicateProgress,
        hash: suspend (SizeNode) -> ByteBuffer?,
    ): List<List<SizeNode>> = coroutineScope {
        val hashes = group.map { node ->
            async {
                permits.withPermit {
                    progress.current = node.name
                    hash(node).also { progress.filesDone.incrementAndGet() }
                }
            }
        }.awaitAll()
        group.indices.filter { hashes[it] != null }.groupBy({ hashes[it]!! }, { group[it] }).values.filter { it.size > 1 }
    }

    private suspend fun hashEdges(node: SizeNode, progress: DuplicateProgress): ByteBuffer? = read(node) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(EDGE)
        open(node, 0).use { digest.update(buffer, 0, it.readFully(buffer)) }
        open(node, node.size - EDGE).use { digest.update(buffer, 0, it.readFully(buffer)) }
        progress.bytesDone.addAndGet(2L * EDGE)
        ByteBuffer.wrap(digest.digest())
    }

    private suspend fun hashAll(node: SizeNode, progress: DuplicateProgress): ByteBuffer? = read(node) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER)
        var total = 0L
        open(node, 0).use { input ->
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
                total += n
                progress.bytesDone.addAndGet(n.toLong())
            }
        }
        // Changed since the scan: whatever it was the same as, it isn't any more.
        if (total != node.size) null else ByteBuffer.wrap(digest.digest())
    }

    private suspend fun open(node: SizeNode, offset: Long): InputStream {
        val path = node.path
        return registry.fileSystemFor(path).openRead(path, offset)
    }

    private inline fun <T> read(node: SizeNode, block: () -> T): T? = try {
        block()
    } catch (_: VfsException) {
        null
    } catch (_: IOException) {
        null
    }

    private fun InputStream.readFully(buffer: ByteArray): Int {
        var read = 0
        while (read < buffer.size) {
            val n = read(buffer, read, buffer.size - read)
            if (n < 0) break
            read += n
        }
        return read
    }

    private companion object {
        const val EDGE = 64 * 1024
        const val PARTIAL_LIMIT = 4L * EDGE
        const val BUFFER = 1024 * 1024
    }
}
