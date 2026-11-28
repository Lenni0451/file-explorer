package net.lenni0451.fileexplorer.core.model

enum class RemoteProtocol(val scheme: String, val defaultPort: Int) {
    SMB("smb", 445),
    FTP("ftp", 21),
    SFTP("sftp", 22),

    /** Port 443 with HTTPS, 80 without (see [RemoteConnection.webdavHttps]). */
    WEBDAV("webdav", 443);

    companion object {
        fun forScheme(scheme: String): RemoteProtocol? = entries.firstOrNull { it.scheme == scheme }
    }
}

enum class FtpSecurity {
    /** Plain FTP. */
    NONE,

    /** FTPS via AUTH TLS on the normal port. */
    EXPLICIT,

    /** FTPS with TLS from the first byte (usually port 990). */
    IMPLICIT,
}

enum class SmbDialect { AUTO, SMB2, SMB3 }

/**
 * A saved remote location. Secrets ([password], [privateKey], [keyPassphrase]) are plain text here; they are
 * only encrypted at rest.
 */
data class RemoteConnection(
    val id: Long = 0,
    val protocol: RemoteProtocol,
    /** Name shown in the app; empty means the host is shown. */
    val label: String = "",
    val host: String,
    /** 0 means the protocol's default port. */
    val port: Int = 0,
    /** Folder to open first, relative to the server root (for SMB starting with the share). */
    val path: String = "",
    val anonymous: Boolean = false,
    val username: String = "",
    val password: String = "",
    // SMB
    val domain: String = "",
    val smbDialect: SmbDialect = SmbDialect.AUTO,
    // FTP
    val ftpSecurity: FtpSecurity = FtpSecurity.NONE,
    val ftpPassive: Boolean = true,
    /** Charset of file names; empty means automatic (UTF-8 when the server supports it). */
    val ftpEncoding: String = "",
    // SFTP
    val privateKey: String = "",
    val keyPassphrase: String = "",
    /** Fingerprint of the trusted host key (SFTP) or certificate (FTPS); empty until first trusted. */
    val trustedFingerprint: String = "",
    val createdAt: Long = 0,
    // WebDAV
    val webdavHttps: Boolean = true,
) {
    val effectivePort: Int get() = if (port in 1..65535) port else defaultPort
    val defaultPort: Int
        get() = when {
            protocol == RemoteProtocol.FTP && ftpSecurity == FtpSecurity.IMPLICIT -> 990
            protocol == RemoteProtocol.WEBDAV && !webdavHttps -> 80
            else -> protocol.defaultPort
        }
    val displayName: String get() = label.ifBlank { host }

    /** Segments of [path], cleaned of empty parts and `.`/`..`. */
    val pathSegments: List<String>
        get() = path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." && it != ".." }

    override fun toString(): String =
        "RemoteConnection(id=$id, protocol=$protocol, label=$label, host=$host, port=$port, path=$path, user=$username)"
}
