package net.lenni0451.fileexplorer.data

import android.content.Context
import androidx.annotation.StringRes
import dagger.hilt.android.qualifiers.ApplicationContext
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.archive.ArchivePaths
import net.lenni0451.fileexplorer.vfs.media.LibraryCategory
import net.lenni0451.fileexplorer.vfs.media.LibraryFileSystem
import javax.inject.Inject
import javax.inject.Singleton

/** Display names for virtual locations whose path segments aren't meant to be shown. */
@Singleton
class LocationLabels @Inject constructor(
    @ApplicationContext private val context: Context,
    private val connections: ConnectionRepository,
) {
    /** Name for [path], or null if its own name is fine. */
    fun labelFor(path: VfsPath): String? = when (path.scheme) {
        LibraryFileSystem.SCHEME -> LibraryCategory.of(path)?.let { context.getString(it.label) }
            ?: context.getString(R.string.home_section_library)
        ArchivePaths.SCHEME -> if (path.isRoot) ArchivePaths.archiveOf(path).name else null
        else -> if (path.isRoot) connections.cached(path)?.displayName else null
    }

    /** Name for a bookmark of [path]: the recycle bin's folder is bookmarked as the recycle bin. */
    fun bookmarkLabelFor(path: VfsPath): String? =
        if (TrashRepository.isTrashDir(path)) context.getString(R.string.trash_title) else labelFor(path)
}

@get:StringRes
val LibraryCategory.label: Int
    get() = when (this) {
        LibraryCategory.IMAGES -> R.string.library_images
        LibraryCategory.AUDIO -> R.string.library_audio
        LibraryCategory.VIDEOS -> R.string.library_videos
        LibraryCategory.DOCUMENTS -> R.string.library_documents
        LibraryCategory.APKS -> R.string.library_apks
        LibraryCategory.ARCHIVES -> R.string.library_archives
        LibraryCategory.RECENT -> R.string.library_recent
    }
