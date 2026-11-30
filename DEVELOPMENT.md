# Development

How to build File Explorer, run its tests, find your way around the code and publish a release. For what the app does,
see the [README](README.md); for how the code is organized and the conventions it follows, see [AGENTS.md](AGENTS.md).

The package is `net.lenni0451.fileexplorer`. The app runs on Android 8.0 (API 26) and newer and is built and tested for
Android 16/17. It is written in Kotlin with Jetpack Compose and Material 3.

## Building

Requirements:
- JDK 17 or newer to run Gradle (the code targets Java 17)
- Android SDK with platform 37 — either the usual SDK set in `local.properties` (`sdk.dir=...`) or one in
  `./.android-sdk` (git-ignored)

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # minified (R8); signed with the debug key unless a keystore is given
./gradlew installDebug         # onto a connected device
```

Release builds are what to judge speed and animations by: debug builds are much slower in Compose. After
installing a release build, `adb shell cmd package compile -m speed -f net.lenni0451.fileexplorer` gets it to
full speed right away instead of after the next idle maintenance.

## Releases

Pushing a tag like `v1.2.3` builds, tests and publishes a GitHub release with the APK. Tags with `-alpha1`, `-beta1`
or `-rc1` (numbers 1 to 29) are published as pre-releases. The tag is the app's version, and the version code
grows with it, pre-releases included: `1.2.0-alpha1 < 1.2.0-beta1 < 1.2.0-rc1 < 1.2.0 < 1.2.1-beta1`
(`build-logic/convention/src/main/kotlin/AppVersion.kt`). Other suffixes are refused.

Releases must be signed with a key of your own: Android installs an update only with the same key, so the workflow
refuses to publish without one. [RELEASING.md](RELEASING.md) explains how to set the key up, how to publish, and what
a fork needs to change to release its own version.

## Testing

```sh
./gradlew test                 # JVM unit tests of all modules
./gradlew lintRelease          # lint; warnings are treated seriously, errors fail the build
```

Most tests run in-process (local files, an embedded FTP server, an embedded SSH server, the HTTP server).
Tests against real servers are skipped unless their environment variable is set; the servers are in
[`tools/test-servers`](tools/test-servers/README.md):

```sh
FE_SMB_HOST=127.0.0.1 ./gradlew :vfs:smb:test
FE_FTP_HOST=127.0.0.1 ./gradlew :vfs:ftp:test
FE_WEBDAV_URL=http://127.0.0.1:8090/dav ./gradlew :vfs:webdav:test
```

## Project layout

| Module | What it holds |
| --- | --- |
| `app` | Activities, Compose screens, navigation, dependency injection, services (operations, player, servers) |
| `core:model` | Plain data: settings, view options, connections |
| `core:data` | DataStore settings, Room database (bookmarks, connections, recycle bin, folder view options, ...), credential vault |
| `core:ui` | Theme and shared Compose components |
| `vfs:api` | The virtual file system: `VfsPath`, `FileEntry`, `FileSystem`, capabilities, MIME types |
| `vfs:local`, `vfs:local-io` | Device storage, volumes, content URIs |
| `vfs:media` | Library categories (MediaStore) |
| `vfs:archive` | Archives as file systems (zip4j, Commons Compress, junrar) |
| `vfs:remote` | Shared parts of the network file systems |
| `vfs:smb`, `vfs:ftp`, `vfs:sftp`, `vfs:webdav` | The network file systems (smbj, Commons Net, sshj, OkHttp) |
| `ops` | Operation engine (copy, move, delete, compress, ...), text/hex file handling, storage scans |
| `server:common`, `server:ftp`, `server:http` | PC access (Apache FtpServer, Ktor) |
| `build-logic` | Gradle convention plugins |

See [AGENTS.md](AGENTS.md) for how the code is organized and the conventions it follows.

## License

File Explorer is licensed under the [Apache License 2.0](LICENSE).

The libraries it uses keep their own licenses. Most are Apache 2.0 as well; the others are MIT (Shizuku API,
mbassador, SLF4J, Checker Framework annotations), BSD 3-Clause (dcerpc, the protobuf runtime of DataStore), 0BSD (XZ for
Java), the Bouncy Castle License and the [UnRar License](https://github.com/junrar/junrar/blob/master/LICENSE)
(junrar, which reads RAR archives). The UnRar License is not an open source license in the strict sense: its code
must not be used to recreate the RAR compression algorithm.
