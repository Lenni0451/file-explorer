package net.lenni0451.fileexplorer.vfs

/**
 * A location in any file system, written as `scheme://authority/segment/segment`.
 *
 * - Local files use scheme [SCHEME_FILE] with an empty authority: `file:///storage/emulated/0/Download`.
 * - Remote file systems use their connection id as authority: `smb://42/share/folder`.
 *
 * Segments never contain `/`, and `.`/`..` are not allowed, so the string form is unambiguous
 * and can be used as a stable database key.
 */
class VfsPath private constructor(
    val scheme: String,
    val authority: String,
    val segments: List<String>,
) {
    val path: String get() = "/" + segments.joinToString("/")
    val name: String get() = segments.lastOrNull() ?: ""
    val isRoot: Boolean get() = segments.isEmpty()
    val parent: VfsPath? get() = if (segments.isEmpty()) null else VfsPath(scheme, authority, segments.dropLast(1))

    /** File extension in lower case without the dot, or an empty string. Hidden files like `.bashrc` have no extension. */
    val extension: String
        get() {
            val dot = name.lastIndexOf('.')
            return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase()
        }

    fun child(name: String): VfsPath {
        requireValidName(name)
        return VfsPath(scheme, authority, segments + name)
    }

    fun sibling(name: String): VfsPath = requireNotNull(parent) { "Root has no siblings" }.child(name)

    /** True if [other] is this path or lies somewhere below it. */
    fun isAncestorOrSelf(other: VfsPath): Boolean =
        scheme == other.scheme && authority == other.authority &&
            other.segments.size >= segments.size && other.segments.subList(0, segments.size) == segments

    /** All paths from the root down to this one (inclusive). */
    fun lineage(): List<VfsPath> = (0..segments.size).map { VfsPath(scheme, authority, segments.subList(0, it)) }

    override fun toString(): String = "$scheme://$authority$path"
    override fun equals(other: Any?): Boolean =
        other is VfsPath && scheme == other.scheme && authority == other.authority && segments == other.segments
    override fun hashCode(): Int = (scheme.hashCode() * 31 + authority.hashCode()) * 31 + segments.hashCode()

    companion object {
        const val SCHEME_FILE = "file"

        fun of(scheme: String, authority: String, path: String): VfsPath {
            require(scheme.isNotEmpty() && scheme.all { it.isLetterOrDigit() || it in "+-." }) { "Invalid scheme '$scheme'" }
            require('/' !in authority) { "Invalid authority '$authority'" }
            val segments = path.split('/').filter { it.isNotEmpty() }
            segments.forEach(::requireValidName)
            return VfsPath(scheme, authority, segments)
        }

        /** A local file from an absolute file system path. */
        fun local(absolutePath: String): VfsPath = of(SCHEME_FILE, "", absolutePath)

        fun parse(value: String): VfsPath {
            val schemeEnd = value.indexOf("://")
            require(schemeEnd > 0) { "Not a VFS path: '$value'" }
            val rest = value.substring(schemeEnd + 3)
            val slash = rest.indexOf('/')
            val authority = if (slash < 0) rest else rest.substring(0, slash)
            val path = if (slash < 0) "" else rest.substring(slash)
            return of(value.substring(0, schemeEnd), authority, path)
        }

        fun isValidName(name: String): Boolean =
            name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\u0000' !in name

        private fun requireValidName(name: String) = require(isValidName(name)) { "Invalid file name '$name'" }
    }
}
