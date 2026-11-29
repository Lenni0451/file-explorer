package net.lenni0451.fileexplorer.ops

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import net.lenni0451.fileexplorer.vfs.Capability
import net.lenni0451.fileexplorer.vfs.DiscardableStream
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileReplacement
import net.lenni0451.fileexplorer.vfs.FileSystem
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** A scanned item: a file, or a folder with its scanned children. */
internal class Node(val entry: FileEntry, val children: List<Node>?) {
    /** Number of items (files and folders) including this one. */
    val count: Int = 1 + (children?.sumOf { it.count } ?: 0)
    val bytes: Long = if (entry.isDirectory) children?.sumOf { it.bytes } ?: 0 else entry.size.coerceAtLeast(0)

    /** All files in this tree. */
    fun files(): List<FileEntry> = if (entry.isDirectory) children.orEmpty().flatMap { it.files() } else listOf(entry)
}

internal object Operations {
    const val BUFFER_SIZE = 1 shl 20
    const val TEMP_SUFFIX = ".fe-part"

    suspend fun execute(ctx: JobContext, request: OperationRequest) {
        when (request) {
            is OperationRequest.Copy -> transfer(ctx, request.sources, request.destination, move = false)
            is OperationRequest.Move -> transfer(ctx, request.sources, request.destination, move = true)
            is OperationRequest.Delete -> delete(ctx, request.targets)
            is OperationRequest.Trash -> trash(ctx, request.targets)
            is OperationRequest.Restore -> restore(ctx, request.records)
            is OperationRequest.PurgeTrash -> purge(ctx, request.records)
            is OperationRequest.Extract -> extract(ctx, request.archive, request.destination, request.intoFolder)
            is OperationRequest.Compress -> compress(ctx, request)
            is OperationRequest.Import -> import(ctx, request.items, request.destination)
        }
        ctx.finishProgress()
    }

    // --- Copy / move ---

    private suspend fun transfer(ctx: JobContext, sources: List<VfsPath>, destination: VfsPath, move: Boolean) {
        val dstFs = ctx.registry.fileSystemFor(destination)
        if (dstFs.stat(destination)?.isDirectory != true) throw VfsException.NotFound(destination)

        // Validate sources and decide per item whether an instant move is possible.
        class Item(val fs: FileSystem, val entry: FileEntry, var node: Node? = null)
        val items = mutableListOf<Item>()
        for (source in sources) {
            ctx.checkpoint()
            val fs = ctx.registry.fileSystemFor(source)
            val entry = try {
                fs.stat(source)
            } catch (e: VfsException) {
                ctx.error(source, e.message ?: "stat failed"); null
            }
            if (entry == null) {
                ctx.error(source, "Not found")
                continue
            }
            if (entry.isDirectory && source.isAncestorOrSelf(destination)) {
                ctx.error(source, "A folder can't be copied into itself")
                continue
            }
            if (move && source.parent == destination) continue // moving into the same folder is a no-op
            items += Item(fs, entry)
        }

        // Instant moves inside one file system first; whatever can't be moved that way is copied.
        val instant = move && items.isNotEmpty()
        val toCopy = mutableListOf<Item>()
        val confirmedOverwrites = mutableSetOf<VfsPath>()
        if (instant) {
            ctx.setTotals(items.size, 0)
            for (item in items) {
                val sameFs = item.fs === dstFs && Capability.MOVE_WITHIN in dstFs.capabilities
                if (!sameFs || moveWithin(ctx, dstFs, item.entry, destination, confirmedOverwrites) == MoveResult.NEEDS_COPY) toCopy += item
            }
            if (toCopy.isEmpty()) return
        } else {
            toCopy += items
        }

        for (item in toCopy) {
            ctx.current(item.entry.name)
            item.node = scan(ctx, item.fs, item.entry)
        }
        val alreadyDone = items.size - toCopy.size
        ctx.setTotals(alreadyDone + toCopy.sumOf { it.node!!.count }, toCopy.sumOf { it.node!!.bytes })
        ensureSpace(dstFs, destination, toCopy.sumOf { it.node!!.bytes })
        ensureFileSizes(dstFs, destination, toCopy.flatMap { it.node!!.files() })
        for (item in toCopy) {
            // Where a folder goes in one step (inside a zip, each single delete rewrites it), the source of a move
            // is deleted as a whole once all of it was copied.
            val wholeTree = move && Capability.DELETE_TREE in item.fs.capabilities
            val complete = copyNode(ctx, item.fs, dstFs, item.node!!, destination, deleteSources = move && !wholeTree, confirmedOverwrites = confirmedOverwrites)
            if (wholeTree && complete) deleteSource(ctx, item.fs, item.entry.path)
            ctx.changed(destination, if (move) item.entry.path.parent else null)
        }
    }

    /**
     * Fails before anything is written if [needed] bytes can't fit into [dir], instead of filling the drive and
     * failing halfway. File systems that can't tell their free space are trusted.
     */
    private suspend fun ensureSpace(fs: FileSystem, dir: VfsPath, needed: Long) {
        if (needed <= 0) return
        val free = fs.freeSpace(dir) ?: return
        if (needed > free) throw VfsException.NotEnoughSpace(dir, needed, free)
    }

    /** Fails before anything is written if one of [files] is bigger than [dir] can store per file (FAT32). */
    private suspend fun ensureFileSizes(fs: FileSystem, dir: VfsPath, files: List<FileEntry>) {
        val limit = fs.maxFileSize(dir) ?: return
        val tooLarge = files.maxByOrNull { it.size }?.takeIf { it.size > limit } ?: return
        throw VfsException.FileTooLarge(tooLarge.path, tooLarge.size, limit)
    }

    private enum class MoveResult { DONE, SKIPPED, NEEDS_COPY }

    /** Renames [entry] into [destDir]; merges folders that already exist. */
    private suspend fun moveWithin(
        ctx: JobContext,
        fs: FileSystem,
        entry: FileEntry,
        destDir: VfsPath,
        confirmedOverwrites: MutableSet<VfsPath>,
    ): MoveResult {
        ctx.checkpoint()
        ctx.current(entry.name)
        var target = destDir.child(entry.name)
        val existing = fs.stat(target)
        if (existing != null) {
            if (entry.isDirectory && !entry.isSymlink && existing.isDirectory) {
                for (child in fs.list(entry.path)) {
                    if (moveWithin(ctx, fs, child, target, confirmedOverwrites) == MoveResult.NEEDS_COPY) return MoveResult.NEEDS_COPY
                }
                if (fs.list(entry.path).isEmpty()) fs.delete(entry.path)
                ctx.changed(entry.path.parent, destDir)
                ctx.fileDone()
                return MoveResult.DONE
            }
            when (ctx.resolve(Conflict(entry.path, target, existing.isDirectory))) {
                ConflictAction.SKIP -> {
                    ctx.skip(1, 0)
                    return MoveResult.SKIPPED
                }
                ConflictAction.OVERWRITE -> {
                    val staged = FileReplacement.temporarySibling(target, TEMP_SUFFIX)
                    val moved = withContext(NonCancellable) {
                        try {
                            // Stage the source before touching the previous destination. This also preserves
                            // symlinks and the fast same-volume rename for large files and whole trees.
                            fs.move(entry.path, staged)
                        } catch (e: VfsException) {
                            if (fs.stat(staged) != null) {
                                throw VfsException.Io("Move failed. Recovery paths: ${entry.path}, $staged, $target", e)
                            }
                            return@withContext false
                        }
                        commitMove(fs, entry, staged, target)
                        ctx.changed(entry.path.parent, destDir)
                        ctx.fileDone()
                        true
                    }
                    if (!moved) {
                        confirmedOverwrites += entry.path
                        return MoveResult.NEEDS_COPY
                    }
                    return MoveResult.DONE
                }
                ConflictAction.KEEP_BOTH -> target = uniqueTarget(fs, destDir, entry.name)
            }
        }
        try {
            fs.move(entry.path, target)
        } catch (_: VfsException) {
            // e.g. different storage volumes: fall back to copy + delete.
            return MoveResult.NEEDS_COPY
        }
        ctx.changed(entry.path.parent, destDir)
        ctx.fileDone()
        return MoveResult.DONE
    }

    /** Puts the [staged] source in place of [target]; if that fails, it goes back to where it was. */
    private suspend fun commitMove(fs: FileSystem, entry: FileEntry, staged: VfsPath, target: VfsPath) {
        try {
            FileReplacement.commit(fs, staged, target, overwrite = true, replaceDirectory = true)
        } catch (e: VfsException) {
            // Left alone, the source would only exist as a hidden file in the destination.
            val restored = runCatching {
                (fs.stat(staged) != null && fs.stat(entry.path) == null).also { if (it) fs.move(staged, entry.path) }
            }.getOrDefault(false)
            if (!restored) throw e
            // With the previous destination back in place, nothing changed. Otherwise the error says where it is.
            val reason = if (fs.stat(target) != null) "Could not replace ${target.name}: ${e.cause?.message.orEmpty()}" else e.message.orEmpty()
            throw VfsException.Io("$reason. ${entry.name} is still at ${entry.path}", e)
        }
    }

    /** Returns true if the node was transferred completely. */
    private suspend fun copyNode(
        ctx: JobContext,
        srcFs: FileSystem,
        dstFs: FileSystem,
        node: Node,
        destDir: VfsPath,
        deleteSources: Boolean,
        targetOverride: VfsPath? = null,
        confirmedOverwrites: Set<VfsPath> = emptySet(),
    ): Boolean {
        ctx.checkpoint()
        val entry = node.entry
        ctx.current(entry.name)
        var target = targetOverride ?: destDir.child(entry.name)
        val existing = dstFs.stat(target)

        if (entry.isDirectory) {
            try {
                if (existing == null) {
                    dstFs.createDirectory(target)
                } else if (!existing.isDirectory) {
                    val action = if (entry.path in confirmedOverwrites) ConflictAction.OVERWRITE
                    else ctx.resolve(Conflict(entry.path, target, targetIsDirectory = false))
                    when (action) {
                        ConflictAction.SKIP -> {
                            ctx.skip(node.count, node.bytes)
                            return false
                        }
                        ConflictAction.OVERWRITE -> {
                            return replaceType(ctx, srcFs, dstFs, node, target, deleteSources)
                        }
                        ConflictAction.KEEP_BOTH -> {
                            target = uniqueTarget(dstFs, destDir, entry.name)
                            dstFs.createDirectory(target)
                        }
                    }
                } // existing folder: merge
            } catch (e: VfsException) {
                ctx.error(entry.path, e.message ?: "Could not create folder")
                ctx.skip(node.count, node.bytes)
                return false
            }
            ctx.fileDone()
            var complete = true
            for (child in node.children.orEmpty()) {
                complete = copyNode(ctx, srcFs, dstFs, child, target, deleteSources, confirmedOverwrites = confirmedOverwrites) && complete
            }
            if (deleteSources && complete) complete = deleteSource(ctx, srcFs, entry.path)
            return complete
        }

        var overwrite = false
        if (existing != null) {
            val action = if (entry.path == target) ConflictAction.KEEP_BOTH // duplicate in place
            else if (entry.path in confirmedOverwrites) ConflictAction.OVERWRITE
            else ctx.resolve(Conflict(entry.path, target, existing.isDirectory))
            when (action) {
                ConflictAction.SKIP -> {
                    ctx.skip(1, node.bytes)
                    return false
                }
                ConflictAction.OVERWRITE -> if (existing.isDirectory) {
                    return replaceType(ctx, srcFs, dstFs, node, target, deleteSources)
                } else {
                    overwrite = true
                }
                ConflictAction.KEEP_BOTH -> target = uniqueTarget(dstFs, destDir, entry.name)
            }
        }
        try {
            copyFile(ctx, srcFs, dstFs, entry, target, overwrite)
        } catch (e: VfsException) {
            ctx.error(entry.path, e.message ?: "Copy failed")
            ctx.fileDone(node.bytes)
            return false
        } catch (e: IOException) {
            ctx.error(entry.path, e.message ?: "Copy failed")
            ctx.fileDone(node.bytes)
            return false
        }
        ctx.fileDone()
        return if (deleteSources) deleteSource(ctx, srcFs, entry.path) else true
    }

    /** Stages a complete tree before replacing a destination of a different type. */
    private suspend fun replaceType(
        ctx: JobContext,
        srcFs: FileSystem,
        dstFs: FileSystem,
        node: Node,
        target: VfsPath,
        deleteSources: Boolean,
    ): Boolean {
        val staged = FileReplacement.temporarySibling(target, TEMP_SUFFIX)
        var complete = false
        try {
            complete = copyNode(ctx, srcFs, dstFs, node, target.parent!!, deleteSources = false, targetOverride = staged)
            if (!complete) return false
            // After staging, commit owns recovery files; failed commits must not discard the only complete tree.
            FileReplacement.commit(dstFs, staged, target, overwrite = true, replaceDirectory = true)
            return if (deleteSources) deleteSource(ctx, srcFs, node.entry.path) else true
        } catch (e: VfsException) {
            // The staged copy already accounted for its progress; don't skip/count the entire tree again.
            ctx.error(target, e.message ?: "Could not replace ${target.name}")
            return false
        } finally {
            if (!complete) withContext(NonCancellable) { runCatching { dstFs.delete(staged) } }
        }
    }

    /**
     * Streams into a temporary sibling and renames it into place only after the size was verified,
     * so cancelled or failed copies never leave a partial file under the real name.
     */
    private suspend fun copyFile(
        ctx: JobContext,
        srcFs: FileSystem,
        dstFs: FileSystem,
        entry: FileEntry,
        target: VfsPath,
        overwrite: Boolean,
    ) {
        if (Capability.WRITE_ON_CLOSE in dstFs.capabilities) return copyDirect(ctx, srcFs, dstFs, entry, target)
        val temp = FileReplacement.temporarySibling(target, TEMP_SUFFIX)
        var written = 0L
        var complete = false
        try {
            srcFs.openRead(entry.path).use { input ->
                dstFs.openWrite(temp).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        ctx.checkpoint()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        ctx.addBytes(read.toLong())
                    }
                }
            }
            if (entry.size >= 0 && written != entry.size) {
                throw VfsException.Io("Size mismatch for ${entry.name}: expected ${entry.size}, wrote $written")
            }
            val tempSize = dstFs.stat(temp)?.size ?: -1
            if (tempSize >= 0 && tempSize != written) throw VfsException.Io("Size mismatch after writing ${entry.name}")
            complete = true
            FileReplacement.commit(dstFs, temp, target, overwrite, discardIfNew = true)
        } catch (e: Throwable) {
            withContext(NonCancellable) {
                if (!complete) runCatching { dstFs.delete(temp) }
                ctx.addBytes(-written)
            }
            throw e
        }
    }

    /**
     * Copies straight to [target] on a file system where a written file only appears once complete (a zip):
     * a failed copy is discarded instead of committed, so there is nothing to clean up.
     */
    private suspend fun copyDirect(ctx: JobContext, srcFs: FileSystem, dstFs: FileSystem, entry: FileEntry, target: VfsPath) {
        var written = 0L
        try {
            srcFs.openRead(entry.path).use { input ->
                dstFs.openWrite(target).use { output ->
                    try {
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            ctx.checkpoint()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            written += read
                            ctx.addBytes(read.toLong())
                        }
                        if (entry.size >= 0 && written != entry.size) {
                            throw VfsException.Io("Size mismatch for ${entry.name}: expected ${entry.size}, wrote $written")
                        }
                    } catch (e: Throwable) {
                        (output as? DiscardableStream)?.discard()
                        throw e
                    }
                }
            }
        } catch (e: Throwable) {
            withContext(NonCancellable) { ctx.addBytes(-written) }
            throw e
        }
    }

    private suspend fun deleteSource(ctx: JobContext, fs: FileSystem, path: VfsPath): Boolean = try {
        fs.delete(path)
        true
    } catch (e: VfsException) {
        ctx.error(path, e.message ?: "Could not delete the original")
        false
    }

    // --- Delete ---

    private suspend fun delete(ctx: JobContext, targets: List<VfsPath>) {
        val nodes = mutableListOf<Pair<FileSystem, Node>>()
        for (target in targets) {
            val fs = ctx.registry.fileSystemFor(target)
            val entry = fs.stat(target)
            if (entry == null) {
                ctx.error(target, "Not found")
                continue
            }
            ctx.current(entry.name)
            nodes += fs to scan(ctx, fs, entry, forDeletion = true)
        }
        ctx.setTotals(nodes.sumOf { it.second.count }, 0)
        for ((fs, node) in nodes) {
            deleteNode(ctx, fs, node)
            ctx.changed(node.entry.path.parent)
        }
    }

    /** Children first, so progress moves and cancellation can stop between files. */
    private suspend fun deleteNode(ctx: JobContext, fs: FileSystem, node: Node): Boolean {
        ctx.checkpoint()
        if (node.entry.isDirectory && Capability.DELETE_TREE in fs.capabilities) {
            // The whole folder in one step (inside a zip, each single delete would rewrite it).
            ctx.current(node.entry.name)
            return try {
                fs.delete(node.entry.path)
                ctx.filesDone(node.count)
                true
            } catch (e: VfsException) {
                ctx.error(node.entry.path, e.message ?: "Could not delete")
                false
            }
        }
        var complete = true
        for (child in node.children.orEmpty()) complete = deleteNode(ctx, fs, child) && complete
        if (!complete) return false
        ctx.current(node.entry.name)
        return try {
            fs.delete(node.entry.path)
            ctx.fileDone()
            true
        } catch (e: VfsException.NotFound) {
            ctx.fileDone()
            true
        } catch (e: VfsException) {
            ctx.error(node.entry.path, e.message ?: "Could not delete")
            ctx.fileDone()
            false
        }
    }

    // --- Recycle bin ---

    private suspend fun trash(ctx: JobContext, targets: List<VfsPath>) {
        ctx.setTotals(targets.size, 0)
        for (target in targets) {
            ctx.checkpoint()
            ctx.current(target.name)
            try {
                RecycleBin.moveToTrash(ctx.registry, ctx.trash, target)
                ctx.changed(target.parent)
            } catch (e: VfsException) {
                ctx.error(target, e.message ?: "Could not move to the recycle bin")
            }
            ctx.fileDone()
        }
    }

    private suspend fun restore(ctx: JobContext, records: List<TrashRecord>) {
        ctx.setTotals(records.size, 0)
        for (record in records) {
            ctx.checkpoint()
            ctx.current(record.name)
            try {
                val fs = ctx.registry.fileSystemFor(record.trashPath)
                if (fs.stat(record.trashPath) == null) {
                    ctx.trash.remove(listOf(record.id))
                    throw VfsException.NotFound(record.trashPath)
                }
                val parent = requireNotNull(record.originalPath.parent)
                createDirectories(fs, parent)
                var target = record.originalPath
                if (fs.stat(target) != null) target = uniqueTarget(fs, parent, target.name)
                fs.move(record.trashPath, target)
                ctx.trash.remove(listOf(record.id))
                ctx.changed(parent)
            } catch (e: VfsException) {
                ctx.error(record.originalPath, e.message ?: "Could not restore")
            }
            ctx.fileDone()
        }
    }

    private suspend fun purge(ctx: JobContext, records: List<TrashRecord>) {
        ctx.setTotals(records.size, 0)
        for (record in records) {
            ctx.checkpoint()
            ctx.current(record.name)
            try {
                ctx.registry.fileSystemFor(record.trashPath).delete(record.trashPath)
            } catch (_: VfsException.NotFound) {
                // Already gone; just drop the record.
            } catch (e: VfsException) {
                ctx.error(record.originalPath, e.message ?: "Could not delete")
                ctx.fileDone()
                continue
            }
            ctx.trash.remove(listOf(record.id))
            ctx.fileDone()
        }
    }

    // --- Import ---

    private suspend fun import(ctx: JobContext, items: List<ImportItem>, destination: VfsPath) {
        val dstFs = ctx.registry.fileSystemFor(destination)
        if (dstFs.stat(destination)?.isDirectory != true) throw VfsException.NotFound(destination)
        class Source(val fs: FileSystem, val entry: FileEntry, val name: String)
        val sources = items.mapNotNull { item ->
            ctx.checkpoint()
            val fs = ctx.registry.fileSystemFor(item.source)
            val entry = try {
                fs.stat(item.source)
            } catch (e: VfsException) {
                ctx.error(item.source, e.message ?: "Not readable"); null
            }
            if (entry == null || entry.isDirectory) {
                if (entry != null) ctx.error(item.source, "Not a file")
                null
            } else {
                Source(fs, entry, safeName(item.name))
            }
        }
        ctx.setTotals(sources.size, sources.sumOf { it.entry.size.coerceAtLeast(0) })
        ctx.registry.fileSystemFor(destination).let { fs ->
            ensureSpace(fs, destination, sources.sumOf { it.entry.size.coerceAtLeast(0) })
            ensureFileSizes(fs, destination, sources.map { it.entry })
        }
        for (source in sources) {
            ctx.checkpoint()
            ctx.current(source.name)
            var target = destination.child(source.name)
            var overwrite = false
            val existing = dstFs.stat(target)
            if (existing != null) {
                when (ctx.resolve(Conflict(source.entry.path, target, existing.isDirectory))) {
                    ConflictAction.SKIP -> {
                        ctx.skip(1, source.entry.size.coerceAtLeast(0))
                        continue
                    }
                    ConflictAction.OVERWRITE -> if (existing.isDirectory) {
                        target = uniqueTarget(dstFs, destination, source.name)
                    } else {
                        overwrite = true
                    }
                    ConflictAction.KEEP_BOTH -> target = uniqueTarget(dstFs, destination, source.name)
                }
            }
            try {
                copyFile(ctx, source.fs, dstFs, source.entry, target, overwrite)
            } catch (e: VfsException) {
                ctx.error(source.entry.path, e.message ?: "Copy failed")
            } catch (e: IOException) {
                ctx.error(source.entry.path, e.message ?: "Copy failed")
            }
            ctx.fileDone()
            ctx.changed(destination)
        }
    }

    /** Names from other apps can contain anything; make them valid file names. */
    fun safeName(name: String): String {
        val cleaned = name.replace('/', '_').replace('\u0000', '_').trim()
        return if (VfsPath.isValidName(cleaned)) cleaned else "file"
    }

    // --- Archives ---

    /** Extracting is copying out of the read-only archive file system, with all the usual progress and conflicts. */
    private suspend fun extract(ctx: JobContext, archive: VfsPath, destination: VfsPath, intoFolder: Boolean) {
        val root = ArchivePaths.root(archive)
        ctx.current(archive.name)
        val entries = try {
            ctx.registry.fileSystemFor(root).list(root)
        } catch (e: VfsException) {
            ctx.error(archive, e.message ?: "Could not open the archive")
            return
        }
        var target = destination
        var sources = entries.map { it.path }
        if (intoFolder) {
            val dstFs = ctx.registry.fileSystemFor(destination)
            val name = ArchivePaths.baseName(archive.name)
            target = destination.child(name).let { if (dstFs.stat(it) == null) it else uniqueTarget(dstFs, destination, name) }
            dstFs.createDirectory(target)
            ctx.changed(destination)
            // An archive that holds just one folder (e.g. a zipped folder): its content goes into the new folder,
            // instead of nesting a second folder of (usually) the same name inside it.
            val single = entries.singleOrNull()?.takeIf { it.isDirectory }
            if (single != null) {
                sources = try {
                    ctx.registry.fileSystemFor(single.path).list(single.path).map { it.path }
                } catch (e: VfsException) {
                    ctx.error(single.path, e.message ?: "Could not open the archive")
                    return
                }
            }
        }
        if (sources.isEmpty()) return
        transfer(ctx, sources, target, move = false)
    }

    private suspend fun compress(ctx: JobContext, request: OperationRequest.Compress) {
        val sources = request.sources
        val requestedTarget = request.target
        val nodes = mutableListOf<Pair<FileSystem, Node>>()
        for (source in sources) {
            val fs = ctx.registry.fileSystemFor(source)
            val entry = fs.stat(source)
            if (entry == null) {
                ctx.error(source, "Not found")
                continue
            }
            ctx.current(entry.name)
            nodes += fs to scan(ctx, fs, entry)
        }
        if (nodes.isEmpty()) return
        ctx.setTotals(nodes.sumOf { it.second.count }, nodes.sumOf { it.second.bytes })

        val dir = requireNotNull(requestedTarget.parent)
        val dstFs = ctx.registry.fileSystemFor(requestedTarget)
        var target = requestedTarget
        var overwrite = false
        if (dstFs.stat(target) != null) {
            when (ctx.resolve(Conflict(sources.first(), target, targetIsDirectory = false))) {
                ConflictAction.SKIP -> {
                    ctx.skip(nodes.sumOf { it.second.count }, nodes.sumOf { it.second.bytes })
                    return
                }
                ConflictAction.OVERWRITE -> overwrite = true
                ConflictAction.KEEP_BOTH -> target = uniqueTarget(dstFs, dir, target.name)
            }
        }

        val temp = FileReplacement.temporarySibling(target, TEMP_SUFFIX)
        var scratch: File? = null
        var complete = false
        try {
            dstFs.openWrite(temp).use { out ->
                val writer = ArchiveWriter.create(request.format, request.level, request.password, out) {
                    File.createTempFile("compress", request.format.extension).also { scratch = it }
                }
                writer.use {
                    for ((fs, node) in nodes) addToArchive(ctx, fs, writer, node, prefix = "")
                    writer.finish()
                }
                writer.spooled?.let { file -> copyWithCheckpoints(ctx, file, out) }
            }
            complete = true
            FileReplacement.commit(dstFs, temp, target, overwrite, discardIfNew = true)
        } catch (e: Throwable) {
            if (!complete) withContext(NonCancellable) { runCatching { dstFs.delete(temp) } }
            if (e is IOException) {
                ctx.error(target, e.message ?: "Could not write the archive")
                return
            }
            throw e
        } finally {
            scratch?.delete()
            ctx.changed(dir)
        }
    }

    /** Copies a 7z archive that was built in a scratch file to its destination. */
    private suspend fun copyWithCheckpoints(ctx: JobContext, file: File, out: OutputStream) {
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                ctx.checkpoint()
                val read = input.read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
            }
        }
    }

    private suspend fun addToArchive(ctx: JobContext, fs: FileSystem, writer: ArchiveWriter, node: Node, prefix: String) {
        ctx.checkpoint()
        val entry = node.entry
        ctx.current(entry.name)
        val name = prefix + entry.name + if (entry.isDirectory) "/" else ""
        if (entry.isDirectory) {
            writer.putEntry(name, isDirectory = true, size = 0, lastModified = entry.lastModified)
            writer.closeEntry()
        } else {
            if (writer.needsExactSizes && entry.size < 0) throw IOException("The size of ${entry.name} is unknown")
            fs.openRead(entry.path).use { input ->
                // Tar headers carry the size up front, so a file that changes while it is packed would break the
                // archive; it gets exactly the size that was announced.
                var left = entry.size.coerceAtLeast(0)
                writer.putEntry(name, isDirectory = false, size = left, lastModified = entry.lastModified)
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    ctx.checkpoint()
                    val read = input.read(buffer)
                    if (read < 0) break
                    val usable = if (writer.needsExactSizes) minOf(read.toLong(), left).toInt() else read
                    if (usable > 0) writer.write(buffer, 0, usable)
                    left -= usable
                    ctx.addBytes(read.toLong())
                }
                if (writer.needsExactSizes && left > 0) {
                    throw IOException("${entry.name} got smaller while it was packed")
                }
            }
            writer.closeEntry()
        }
        ctx.fileDone()
        for (child in node.children.orEmpty()) addToArchive(ctx, fs, writer, child, name)
    }

    // --- Helpers ---

    private suspend fun scan(ctx: JobContext, fs: FileSystem, entry: FileEntry, forDeletion: Boolean = false): Node {
        ctx.checkpoint()
        // Deletion must remove the link itself, never the children of its target. Other recursive operations
        // cannot preserve directory links through the VFS yet; fail before writing instead of following cycles.
        if (entry.isSymlink) {
            if (forDeletion) return Node(entry, null)
            if (entry.isDirectory) throw VfsException.Unsupported("copying or packing directory symbolic links: ${entry.path}")
        }
        if (!entry.isDirectory) return Node(entry, null)
        return Node(entry, fs.list(entry.path).map { scan(ctx, fs, it, forDeletion) })
    }

    private suspend fun createDirectories(fs: FileSystem, dir: VfsPath) {
        if (fs.stat(dir) != null) return
        dir.parent?.let { createDirectories(fs, it) }
        fs.createDirectory(dir)
    }

    /** "name (1).ext", "name (2).ext", ... (folders and dot-files keep the whole name as base). */
    suspend fun uniqueTarget(fs: FileSystem, dir: VfsPath, name: String): VfsPath {
        val dot = name.lastIndexOf('.')
        val (base, ext) = if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
        var n = 1
        while (true) {
            val candidate = dir.child("$base ($n)$ext")
            if (fs.stat(candidate) == null) return candidate
            n++
        }
    }
}
