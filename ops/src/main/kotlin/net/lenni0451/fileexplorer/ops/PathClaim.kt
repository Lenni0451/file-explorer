package net.lenni0451.fileexplorer.ops

import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths

/**
 * The paths a job works on. Compared by identity, so two jobs with the same paths hold two claims.
 *
 * @property touched what the job reads, writes or removes: in a destination folder only the names it creates there
 * @property containers the archive files behind any archive path of the job, including those of nested archives
 */
internal class PathClaim(private val touched: List<VfsPath>, private val containers: List<VfsPath>) {
    /** True if one job works inside an archive whose file (or a folder holding it) the other one touches. */
    fun conflictsWith(other: PathClaim): Boolean = needs(other) || other.needs(this)

    private fun needs(other: PathClaim): Boolean = containers.any { container ->
        (other.touched + other.containers).any { it.isAncestorOrSelf(container) }
    }

    companion object {
        fun of(request: OperationRequest): PathClaim {
            fun into(destination: VfsPath, sources: List<VfsPath>) =
                sources.map { if (it.name.isEmpty()) destination else destination.child(it.name) }

            val touched = when (request) {
                is OperationRequest.Copy -> request.sources + into(request.destination, request.sources)
                is OperationRequest.Move -> request.sources + into(request.destination, request.sources)
                is OperationRequest.Delete -> request.targets
                is OperationRequest.Trash -> request.targets
                is OperationRequest.Restore -> request.records.flatMap { listOf(it.trashPath, it.originalPath) }
                is OperationRequest.PurgeTrash -> request.records.map { it.trashPath }
                // Which names an extraction or import creates isn't known before it runs: the whole folder.
                is OperationRequest.Extract -> listOf(
                    request.archive,
                    if (request.intoFolder) request.destination.child(ArchivePaths.baseName(request.archive.name)) else request.destination,
                )
                is OperationRequest.Compress -> request.sources + request.target
                is OperationRequest.Import -> request.items.map { it.source } + request.destination
            }
            // The destination folder itself may lie inside an archive, even if no name in it is touched yet.
            val inside = when (request) {
                is OperationRequest.Copy -> touched + request.destination
                is OperationRequest.Move -> touched + request.destination
                else -> touched
            }
            val containers = inside.flatMap { path ->
                generateSequence(path) { if (it.scheme == ArchivePaths.SCHEME) ArchivePaths.archiveOf(it) else null }.drop(1).toList()
            }
            return PathClaim(touched, containers.distinct())
        }
    }
}
