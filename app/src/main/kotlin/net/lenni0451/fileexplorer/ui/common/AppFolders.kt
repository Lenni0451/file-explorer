package net.lenni0451.fileexplorer.ui.common

import net.lenni0451.fileexplorer.vfs.VfsPath

/** Folders whose children are named after the app they belong to. */
private val APP_FOLDER_PARENTS = setOf("data", "obb", "media")
private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

/**
 * The package [path] belongs to if it is an app's own folder: `<volume>/Android/{data,obb,media}/<package>`,
 * `/data/data/<package>` or `/data/user[_de]/<user>/<package>`. Null otherwise, also when the name isn't a package
 * name. Whether the app is installed is up to whoever shows its icon.
 */
fun appFolderPackage(path: VfsPath): String? {
    if (path.scheme != VfsPath.SCHEME_FILE) return null
    val s = path.segments
    val name = path.name.takeIf { PACKAGE_NAME.matches(it) } ?: return null
    val inAndroidFolder = s.size >= 3 && s[s.size - 3] == "Android" && s[s.size - 2] in APP_FOLDER_PARENTS
    val inDataData = s.size == 3 && s[0] == "data" && s[1] == "data"
    val inUserData = s.size == 4 && s[0] == "data" && (s[1] == "user" || s[1] == "user_de") && s[2].all(Char::isDigit)
    return name.takeIf { inAndroidFolder || inDataData || inUserData }
}
