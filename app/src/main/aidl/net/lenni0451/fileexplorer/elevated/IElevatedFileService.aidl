package net.lenni0451.fileexplorer.elevated;

/**
 * File operations run by a process with more rights than the app (Shizuku's shell user or root).
 * Failures are IllegalStateExceptions whose message starts with a code: "notfound", "denied", "exists" or "io".
 */
interface IElevatedFileService {
    /** A pipe with the entries of a folder (see ElevatedProtocol); big folders don't fit into one Binder call. */
    ParcelFileDescriptor list(String path) = 1;

    /** One entry (see ElevatedProtocol), or null if [path] doesn't exist. */
    byte[] stat(String path) = 2;

    ParcelFileDescriptor openRead(String path) = 3;
    ParcelFileDescriptor openWrite(String path, boolean append) = 4;
    void createDirectory(String path) = 5;
    void createFile(String path) = 6;
    void delete(String path) = 7;
    void rename(String from, String to) = 8;
    long usableSpace(String path) = 9;

    /** The target of a symbolic link, or null. */
    String readLink(String path) = 10;

    /**
     * Installs the APKs (one app: base and splits) as one session of "pm". [flags] are options of
     * "pm install-create". Returns an empty string, or why it failed.
     */
    String installApks(in ParcelFileDescriptor[] apks, in long[] sizes, in String[] flags) = 11;

    /** Removes a package for one user, keeping its data. Empty string, or why it failed. */
    String uninstallForUser(String packageName, int user) = 12;

    /** Brings back a system package removed for a user. */
    String restoreForUser(String packageName, int user) = 13;

    /** Adds an app to the system through a Magisk module (root only), effective after a restart. */
    String installSystemApp(String packageName, String label, in ParcelFileDescriptor[] apks) = 14;

    /** Hides a system app through a Magisk module (root only), effective after a restart. */
    String removeFromSystem(String packageName, String label, String apkPath) = 15;

    /** The apps removed that way: "package\nlabel" each. */
    String[] removedFromSystem() = 16;

    String restoreToSystem(String packageName) = 17;

    /** Gives [to] the mode of [from], and its owner if these rights allow that. */
    void copyPermissions(String from, String to) = 18;

    /** Shizuku calls this transaction to stop the service. */
    void destroy() = 16777114;
}
