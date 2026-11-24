package net.lenni0451.fileexplorer.ui.common

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import net.lenni0451.fileexplorer.vfs.FileEntry
import net.lenni0451.fileexplorer.vfs.VfsPath
import net.lenni0451.fileexplorer.vfs.local.toFile

/** Hands local files to other apps through our FileProvider. */
object FileShare {
    fun contentUri(context: Context, path: VfsPath): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", path.toFile())

    /** Opens the system share sheet for [entries] (files only). Returns false if nothing could be shared. */
    fun share(context: Context, entries: List<FileEntry>): Boolean {
        val files = entries.filter { !it.isDirectory && it.path.scheme == VfsPath.SCHEME_FILE }
        if (files.isEmpty()) return false
        val uris = files.map { contentUri(context, it.path) }
        val mime = commonMime(files.map { it.mimeType })
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.type = mime
        // ClipData makes the URI grants reach the chosen target, not just the chooser.
        intent.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /** "image/png" + "image/jpeg" -> "image/*"; mixed types -> "*/*". */
    private fun commonMime(mimes: List<String>): String {
        val distinct = mimes.distinct()
        if (distinct.size == 1) return distinct.single()
        val types = distinct.map { it.substringBefore('/') }.distinct()
        return if (types.size == 1) "${types.single()}/*" else "*/*"
    }
}
