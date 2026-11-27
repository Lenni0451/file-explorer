package net.lenni0451.fileexplorer.vfs

enum class FileKind {
    FOLDER, IMAGE, VIDEO, AUDIO, ARCHIVE, APK, PDF, TEXT, DOCUMENT, SPREADSHEET, PRESENTATION, CODE, OTHER;

    companion object {
        fun forExtension(extension: String): FileKind = forMimeType(MimeTypes.forExtension(extension), extension)

        fun forMimeType(mime: String, extension: String = ""): FileKind = when {
            extension in MimeTypes.codeExtensions -> CODE
            mime.startsWith("image/") -> IMAGE
            mime.startsWith("video/") -> VIDEO
            mime.startsWith("audio/") -> AUDIO
            mime == "application/vnd.android.package-archive" -> APK
            mime == "application/pdf" -> PDF
            mime in MimeTypes.archiveMimes -> ARCHIVE
            mime in MimeTypes.spreadsheetMimes -> SPREADSHEET
            mime in MimeTypes.presentationMimes -> PRESENTATION
            mime in MimeTypes.documentMimes -> DOCUMENT
            mime.startsWith("text/") -> TEXT
            else -> OTHER
        }
    }
}

/** Platform-independent MIME lookup so file classification works (and is testable) without Android. */
object MimeTypes {
    const val FALLBACK = "application/octet-stream"

    private val byExtension: Map<String, String> = mapOf(
        // images
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif",
        "webp" to "image/webp", "bmp" to "image/bmp", "heic" to "image/heic", "heif" to "image/heif",
        "avif" to "image/avif", "svg" to "image/svg+xml", "ico" to "image/x-icon", "tif" to "image/tiff",
        "tiff" to "image/tiff", "dng" to "image/x-adobe-dng", "raw" to "image/x-raw",
        // video
        "mp4" to "video/mp4", "m4v" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm",
        "avi" to "video/x-msvideo", "mov" to "video/quicktime", "3gp" to "video/3gpp", "wmv" to "video/x-ms-wmv",
        "flv" to "video/x-flv", "ts" to "video/mp2t", "mpg" to "video/mpeg", "mpeg" to "video/mpeg",
        "m2ts" to "video/mp2t", "mts" to "video/mp2t", "m2t" to "video/mp2t", "tp" to "video/mp2t",
        "vob" to "video/mpeg", "ogv" to "video/ogg", "3g2" to "video/3gpp2", "f4v" to "video/mp4", "divx" to "video/x-msvideo",
        "asf" to "video/x-ms-asf",
        // audio
        "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "flac" to "audio/flac",
        "ogg" to "audio/ogg", "oga" to "audio/ogg", "opus" to "audio/opus", "wav" to "audio/x-wav",
        "wma" to "audio/x-ms-wma", "mid" to "audio/midi", "midi" to "audio/midi", "amr" to "audio/amr",
        "mka" to "audio/x-matroska", "weba" to "audio/webm", "m4b" to "audio/mp4", "ac3" to "audio/ac3",
        "eac3" to "audio/eac3", "ec3" to "audio/eac3", "dts" to "audio/vnd.dts", "aif" to "audio/x-aiff",
        "aiff" to "audio/x-aiff", "mp2" to "audio/mpeg", "spx" to "audio/ogg", "awb" to "audio/amr-wb",
        // archives
        "zip" to "application/zip", "7z" to "application/x-7z-compressed", "rar" to "application/vnd.rar",
        "tar" to "application/x-tar", "gz" to "application/gzip", "tgz" to "application/gzip",
        "bz2" to "application/x-bzip2", "xz" to "application/x-xz", "zst" to "application/zstd",
        "apk" to "application/vnd.android.package-archive", "apks" to "application/zip",
        "xapk" to "application/zip", "apkm" to "application/zip",
        // documents
        "pdf" to "application/pdf", "doc" to "application/msword",
        "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "odt" to "application/vnd.oasis.opendocument.text", "rtf" to "application/rtf",
        "epub" to "application/epub+zip",
        "xls" to "application/vnd.ms-excel",
        "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ods" to "application/vnd.oasis.opendocument.spreadsheet", "csv" to "text/csv",
        "ppt" to "application/vnd.ms-powerpoint",
        "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odp" to "application/vnd.oasis.opendocument.presentation",
        // text & code
        "txt" to "text/plain", "log" to "text/plain", "md" to "text/markdown", "ini" to "text/plain",
        "cfg" to "text/plain", "conf" to "text/plain", "properties" to "text/plain", "srt" to "application/x-subrip",
        "html" to "text/html", "htm" to "text/html", "css" to "text/css", "xml" to "text/xml",
        "json" to "application/json", "yaml" to "text/plain", "yml" to "text/plain", "toml" to "text/plain",
        "js" to "text/javascript", "kt" to "text/plain", "kts" to "text/plain",
        "java" to "text/plain", "c" to "text/plain", "h" to "text/plain", "cpp" to "text/plain", "py" to "text/plain",
        "sh" to "text/plain", "bat" to "text/plain", "rs" to "text/plain", "go" to "text/plain",
        "gradle" to "text/plain", "sql" to "text/plain", "vcf" to "text/x-vcard", "ics" to "text/calendar",
    )

    internal val codeExtensions = setOf(
        "kt", "kts", "java", "c", "h", "cpp", "py", "sh", "bat", "rs", "go", "js", "css", "html", "htm",
        "xml", "json", "yaml", "yml", "toml", "gradle", "sql",
    )
    internal val archiveMimes = setOf(
        "application/zip", "application/x-7z-compressed", "application/vnd.rar", "application/x-tar",
        "application/gzip", "application/x-bzip2", "application/x-xz", "application/zstd",
    )
    internal val documentMimes = setOf(
        "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.oasis.opendocument.text", "application/rtf", "application/epub+zip",
    )
    internal val spreadsheetMimes = setOf(
        "application/vnd.ms-excel", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.oasis.opendocument.spreadsheet", "text/csv",
    )
    internal val presentationMimes = setOf(
        "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.presentation",
    )

    fun forExtension(extension: String): String = byExtension[extension.lowercase()] ?: FALLBACK
}
