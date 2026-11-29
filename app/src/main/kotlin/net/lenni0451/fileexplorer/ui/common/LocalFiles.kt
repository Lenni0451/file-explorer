package net.lenni0451.fileexplorer.ui.common

import kotlinx.coroutines.CancellationException
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsException

/**
 * [entries] as local files to hand to other apps (copies for ones on shares or in archives), all of them or
 * none: leaving some out would go unnoticed. Null if that didn't work: then a password was asked for, after
 * which [retry] runs, or [failed] got the reason. Cancelling a download cancels the caller.
 */
suspend fun LocalCopies.localEntries(
    entries: List<FileEntry>,
    passwords: ArchivePasswords,
    retry: () -> Unit,
    failed: suspend (String) -> Unit,
): List<FileEntry>? = try {
    entries.map { localEntry(it) }
} catch (e: CancellationException) {
    throw e
} catch (e: VfsException.PasswordRequired) {
    passwords.ask(e.path, e.wrong) { retry() }
    null
} catch (e: Exception) {
    failed(e.message ?: e.javaClass.simpleName)
    null
}
