package net.lenni0451.fileexplorer.ui.open

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Notes
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.data.LocalCopies
import net.lenni0451.fileexplorer.di.ApplicationScope
import net.lenni0451.fileexplorer.player.PlayerController
import net.lenni0451.fileexplorer.ui.archive.ArchivePasswords
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.FileKind
import net.lenni0451.fileexplorer.vfs.VfsException
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.VfsRegistry
import net.lenni0451.fileexplorer.vfs.archive.ArchiveFileSystem
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import javax.inject.Inject
import javax.inject.Singleton

/** Something the UI has to do to show an opened file. */
sealed interface OpenAction {
    /** Show [file] in the image viewer, paging through the images of [container]. */
    data class ShowImage(val container: VfsPath, val file: VfsPath) : OpenAction

    /** Show the content of an archive like a folder. */
    data class Browse(val path: VfsPath) : OpenAction

    /** Open [file] in the text editor; at [line] (1-based) with [find] selected there, if given. */
    data class EditText(val file: VfsPath, val line: Int = 0, val find: String? = null) : OpenAction

    data class EditHex(val file: VfsPath) : OpenAction

    data class ShowPdf(val file: VfsPath) : OpenAction

    /** Show what the APK [file] is, with Install. */
    data class ShowApk(val file: VfsPath) : OpenAction
}

/**
 * The viewers built into the app, offered in "Open with" next to other apps. [component] is how a choice of
 * one is stored (usage, "always use"), in place of an app's component name.
 */
enum class InternalViewer(@StringRes val label: Int, val icon: ImageVector) {
    TEXT_EDITOR(R.string.viewer_text_editor, Icons.Outlined.Notes),
    IMAGE_VIEWER(R.string.viewer_image_viewer, Icons.Outlined.Image),
    PLAYER(R.string.viewer_player, Icons.Outlined.PlayCircle),
    HEX_EDITOR(R.string.viewer_hex_editor, Icons.Outlined.Tag),
    PDF_VIEWER(R.string.viewer_pdf, Icons.Outlined.PictureAsPdf),
    ;

    val component: String get() = PREFIX + name

    /** Whether this viewer makes sense for a file of type [mime] (as opened or as chosen with "Open as"). */
    fun accepts(mime: String, kind: FileKind): Boolean = when (this) {
        // Anything can be looked at as text or bytes; "Open as" makes the type explicit.
        TEXT_EDITOR -> mime.startsWith("text/") || kind == FileKind.TEXT || kind == FileKind.CODE ||
            mime in TEXT_MIMES || mime == "*/*" || kind == FileKind.OTHER
        HEX_EDITOR -> true
        IMAGE_VIEWER -> mime.startsWith("image/")
        PLAYER -> mime.startsWith("audio/") || mime.startsWith("video/")
        PDF_VIEWER -> mime == PDF_MIME
    }

    companion object {
        private const val PREFIX = "internal:"
        const val PDF_MIME = "application/pdf"
        private val TEXT_MIMES = setOf("application/json", "application/xml", "application/javascript", "application/x-subrip", "application/x-sh")

        fun of(component: String): InternalViewer? =
            if (component.startsWith(PREFIX)) entries.firstOrNull { it.name == component.removePrefix(PREFIX) } else null
    }
}

/** Where screens receive [OpenAction]s that need navigation. */
@Singleton
class OpenActions @Inject constructor() {
    private val _actions = MutableSharedFlow<OpenAction>(extraBufferCapacity = 4)
    val actions: SharedFlow<OpenAction> = _actions.asSharedFlow()

    suspend fun emit(action: OpenAction) = _actions.emit(action)
}

/** Opens files in the built-in viewers. */
@Singleton
class InternalViewers @Inject constructor(
    private val actions: OpenActions,
    private val player: PlayerController,
    private val contents: FolderContents,
    private val copies: LocalCopies,
    private val passwords: ArchivePasswords,
    private val registry: VfsRegistry,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /**
     * Opens [entry] in [viewer]. [container] is where it is shown (a folder or a library category; its parent if
     * null) and [visible] its content as displayed, for the image viewer's and player's neighbours.
     */
    suspend fun open(
        viewer: InternalViewer,
        entry: FileEntry,
        container: VfsPath? = null,
        visible: List<FileEntry>? = null,
        mime: String? = null,
    ) {
        val parent = container ?: entry.path.parent ?: entry.path
        // The editors read the file straight from the archive: a locked one needs its password first (the player
        // and the image viewer ask on their own when they fail).
        if ((viewer == InternalViewer.TEXT_EDITOR || viewer == InternalViewer.HEX_EDITOR) && entry.path.scheme == ArchivePaths.SCHEME) {
            val archive = ArchivePaths.archiveOf(entry.path)
            val archives = registry.fileSystemFor(entry.path) as? ArchiveFileSystem
            if (archives?.needsPassword(archive) == true) {
                passwords.ask(archive) { scope.launch { open(viewer, entry, container, visible, mime) } }
                return
            }
        }
        when (viewer) {
            InternalViewer.TEXT_EDITOR -> actions.emit(OpenAction.EditText(entry.path))
            InternalViewer.HEX_EDITOR -> actions.emit(OpenAction.EditHex(entry.path))
            InternalViewer.PDF_VIEWER -> actions.emit(OpenAction.ShowPdf(entry.path))
            InternalViewer.IMAGE_VIEWER -> actions.emit(OpenAction.ShowImage(parent, entry.path))
            InternalViewer.PLAYER -> {
                val isMedia = entry.kind == FileKind.AUDIO || entry.kind == FileKind.VIDEO
                if (streamable(entry.path)) {
                    // A file opened "as" media plays on its own: its neighbours aren't media.
                    if (isMedia) {
                        player.playFrom(entry, visible ?: contents.list(parent))
                    } else {
                        player.playFrom(entry, listOf(entry), video = mime?.startsWith("video/") ?: false)
                        player.openPlayer()
                    }
                } else {
                    // Formats that unpack a whole entry per read (7z, rar, tar.gz): play a local copy on its own.
                    val local = localCopy(entry) { open(viewer, entry, container, visible, mime) } ?: return
                    player.playFrom(local, listOf(local), video = if (isMedia) null else mime?.startsWith("video/") ?: false)
                }
            }
        }
    }

    /** Local files and everything with offset reads (network shares, zip/tar content) play straight from the source. */
    private suspend fun streamable(path: VfsPath): Boolean =
        path.scheme != ArchivePaths.SCHEME || (registry.fileSystemFor(path) as? ArchiveFileSystem)?.canStream(path) == true

    private suspend fun localCopy(entry: FileEntry, retry: suspend () -> Unit): FileEntry? = try {
        copies.localEntry(entry)
    } catch (e: VfsException.PasswordRequired) {
        passwords.ask(e.path, e.wrong) { scope.launch { retry() } }
        null
    } catch (_: Exception) {
        null
    }
}
