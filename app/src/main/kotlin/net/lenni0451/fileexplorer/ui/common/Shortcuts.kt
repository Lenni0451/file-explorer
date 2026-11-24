package net.lenni0451.fileexplorer.ui.common

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import net.lenni0451.fileexplorer.MainActivity
import net.lenni0451.fileexplorer.R
import net.lenni0451.fileexplorer.vfs.VfsPath

object Shortcuts {
    const val EXTRA_OPEN_PATH = "open_path"

    /** Asks the launcher to pin a shortcut that opens [folder]. Returns false if the launcher can't. */
    fun pinFolder(context: Context, folder: VfsPath, label: String): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .putExtra(EXTRA_OPEN_PATH, folder.toString())
        val shortcut = ShortcutInfoCompat.Builder(context, "folder:$folder")
            .setShortLabel(label.ifEmpty { folder.path })
            .setLongLabel(folder.path)
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_folder))
            .setIntent(intent)
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }
}
