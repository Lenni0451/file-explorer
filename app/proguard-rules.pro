# Project-specific R8 rules. Library rules ship with their artifacts.

# Extended access: Shizuku and libsu create the file service by class name in their own processes.
-keep class net.lenni0451.fileexplorer.elevated.ElevatedFileService { <init>(...); }
-keep class net.lenni0451.fileexplorer.elevated.ElevatedRootService { <init>(...); }

# Desktop-Java APIs that libraries reference on paths Android never takes: Ktor's debugger detection
# (java.lang.management), smbj's Kerberos login and DCE/RPC (org.ietf.jgss, java.rmi), and expression
# language support (javax.el).
-dontwarn java.lang.management.**
-dontwarn java.rmi.**
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
