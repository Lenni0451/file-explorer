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

    /** Shizuku calls this transaction to stop the service. */
    void destroy() = 16777114;
}
