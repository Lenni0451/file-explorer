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

# Libraries that look classes up by name or annotation at runtime and ship no R8 rules of their own; without
# these, release builds break where debug builds work.
# - Apache MINA (under the FTP server) creates its I/O processors reflectively.
-keep class !org.apache.mina.proxy.**, org.apache.mina.** { *; }
-keep class !org.apache.ftpserver.config.spring.**, !org.apache.ftpserver.main.**, org.apache.ftpserver.** { *; }
# - BouncyCastle's JCE provider (SFTP) maps algorithm names to class names.
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
# (their LDAP certificate store is never used)
-dontwarn javax.naming.**
# - smbj's event bus (mbassador) finds its @Handler methods by annotation.
-keepattributes RuntimeVisibleAnnotations
-keep class net.engio.mbassy.** { *; }
-keepclassmembers class * { @net.engio.mbassy.listener.Handler <methods>; }
-dontwarn net.engio.mbassy.**
