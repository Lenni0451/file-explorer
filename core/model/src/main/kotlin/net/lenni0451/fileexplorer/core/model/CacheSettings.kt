package net.lenni0451.fileexplorer.core.model

/** Limits for the cached copies of files opened from network shares and archives. */
data class CacheSettings(
    /** Copies not used for this many hours are deleted; 0 keeps them until the size limit (or the system) removes them. */
    val maxAgeHours: Int = 24,
    /** The least recently used copies are deleted while the cache holds more than this many bytes; 0 means no limit. */
    val maxSizeBytes: Long = 0,
)
