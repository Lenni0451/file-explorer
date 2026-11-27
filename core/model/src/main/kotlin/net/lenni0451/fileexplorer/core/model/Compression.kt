package net.lenni0451.fileexplorer.core.model

/** Archive types the app can create. */
enum class CompressFormat(val extension: String) {
    ZIP(".zip"),
    SEVEN_Z(".7z"),
    TAR(".tar"),
    TAR_GZ(".tar.gz"),
    TAR_BZ2(".tar.bz2"),
    TAR_XZ(".tar.xz"),
    ;

    /** Only zip archives can be written with a password. */
    val supportsPassword: Boolean get() = this == ZIP

    /** The levels this format offers: a plain tar has nothing to tune, bzip2 and xz always compress. */
    val levels: List<CompressLevel>
        get() = when (this) {
            TAR -> emptyList()
            TAR_BZ2, TAR_XZ -> CompressLevel.entries - CompressLevel.STORE
            else -> CompressLevel.entries
        }

    /** [level] if this format offers it, otherwise the closest one it does. */
    fun levelFor(level: CompressLevel): CompressLevel =
        if (levels.isEmpty() || level in levels) level else levels.minBy { kotlin.math.abs(it.ordinal - level.ordinal) }
}

/** How hard to compress; each format maps it to its own levels. */
enum class CompressLevel { STORE, FASTEST, FAST, NORMAL, MAXIMUM }
