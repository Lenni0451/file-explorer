package net.lenni0451.fileexplorer.core.model

/** "Access from network": the FTP and web server that share a folder with other devices. */
data class ServerSettings(
    val ftpEnabled: Boolean = true,
    val httpEnabled: Boolean = true,
    val ftpPort: Int = 2121,
    val httpPort: Int = 8080,
    /** Anyone in the network may connect, without a password. */
    val anonymous: Boolean = false,
    val username: String = "android",
    /** Random, generated the first time the network access screen opens. */
    val password: String = "",
    val readOnly: Boolean = false,
    val showHidden: Boolean = false,
    /** Follow symbolic links that lead out of the shared folder. */
    val followLinks: Boolean = false,
    /** The shared folder as a VFS path string; empty for the main storage. */
    val root: String = "",
    /** Wake and Wi-Fi locks, so the servers keep answering with the screen off. */
    val stayAwake: Boolean = true,
    /** Files deleted from a computer go to the recycle bin (where the shared folder has one). */
    val recycleBin: Boolean = true,
    /**
     * The web page opens files in the browser at a readable address instead of downloading them; files the
     * browser can't show get a Download button instead.
     */
    val viewInBrowser: Boolean = false,
) {
    val anyEnabled: Boolean get() = ftpEnabled || httpEnabled

    override fun toString(): String = "ServerSettings(ftp=$ftpEnabled:$ftpPort, http=$httpEnabled:$httpPort, " +
        "anonymous=$anonymous, readOnly=$readOnly, showHidden=$showHidden, root=$root, recycleBin=$recycleBin, viewInBrowser=$viewInBrowser)"
}
