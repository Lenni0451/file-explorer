# File Explorer

A file manager for Android in the spirit of Cx File Explorer: local storage, network shares, archives and
built-in viewers, with file operations that run in the background. Written in Kotlin with Jetpack Compose and
Material 3 (light, dark, pure black and dynamic colors).

Package: `net.lenni0451.fileexplorer` · Android 8.0 (API 26) and newer, built and tested for Android 16/17.

## Features

**Browsing**
- Internal storage, SD cards and USB drives (also ones Android doesn't mark as visible), optionally the system root `/`
- Extended access to `Android/data` and `Android/obb` through Shizuku or root
- List, grid and detailed views; sorting, hidden files, thumbnails — globally and per folder
- Breadcrumbs, back by history or to the parent folder, predictive back with the destination folder drawn underneath
- Search by name or inside files (opens the editor at the match), filters by type
- Library categories (images, audio, videos, documents, APKs, archives, recent) and bookmarks, also of the recycle bin
- Customizable home screen, edited like a launcher: long-press to drag entries anywhere, own categories, remove and add back entries, reset
- Two folders side by side on wide screens (tablets, foldables, phones in landscape), with copy and move between them

**File operations**
- Copy, move, rename (also many at once, with regular expressions), delete, compress, extract, properties with checksums
- Background jobs with progress, pause/resume and cancel, also from the notification; conflicts are asked about
  (skip, overwrite, keep both)
- Copies go through temporary files and are checked, so nothing is left half-written; free space and the FAT32
  file size limit are checked first
- Recycle bin per storage volume with automatic cleanup by age and size

**Network**
- SMB (2/3), FTP and FTPS, SFTP (password or key) and WebDAV (HTTP/HTTPS) connections
- Finding SMB, FTP, SFTP and WebDAV servers in the local network
- Streaming audio and video from shares with seeking; other files are opened through a local copy that is
  uploaded again when an app changes it
- Self-signed certificates and SSH host keys are confirmed once and pinned
- PC access: an FTP server and a web interface (browse, upload, download folders as zip) for a chosen folder,
  with a quick settings tile

**Archives**
- Browse zip, 7z, rar and (compressed) tar archives like folders, including encrypted ones
- Edit zip archives in place: add, rename, move, delete and edit files
- Compress to zip, 7z or tar.* with a choice of compression level and an optional password

**Viewers and editors**
- Image viewer with zoom, rotation (lossless for JPEG and PNG), "Set as" and photo details (EXIF)
- Media player for audio and video (Media3): queue from the folder, play modes, speed, subtitles, sleep timer,
  picture-in-picture, background playback, mini player, an info panel (codecs, tracks, tags); HEVC, AV1, AC3 and Blu-ray/camcorder `.m2ts` included
- Text editor with encodings, line endings, find and replace, undo; files over 1 MiB open read-only line by line
- Hex editor for files of any size
- PDF viewer with zoom (sharp at any zoom level), table of contents, page overview, scroll handle, links, reopening
  where you left off, password-protected documents, search and text selection (the last three on Android 15+)
- APK files show their details first: name, version compared with the installed one, permissions, Install
- Split APK bundles (`.apks`) install too; with Shizuku or root, optionally without asking and with options such as
  downgrading or granting permissions, as defaults or per installation
- With Shizuku or root, system apps can be uninstalled for your user and restored; with root and Magisk, also removed
  from the system, and APKs installed as system apps (both through modules, effective after a restart)
- The built-in viewers appear in "Open with" and can optionally be offered to other apps
- Own "Open with" chooser that learns which apps you use; file picker and "Save to" share target for other apps

**Apps**
- Installed apps with search, filters (installed/system), sorting by name, size or date, and sizes including data
  and cache (with usage access)
- App details, saving APKs (apps installed in splits as `.apks`), sharing, uninstalling, browsing an APK's content

**Settings**
- Every setting persists; backup and restore of settings, connections and bookmarks (passwords only with a
  backup password, encrypted)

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
refuses to publish without one. Create it once, keep a backup (without it, no update can ever be published again),
and add these repository secrets (Settings → Secrets and variables → Actions):

```sh
keytool -genkeypair -keystore release.jks -alias fileexplorer -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 release.jks         # RELEASE_KEYSTORE_BASE64
```

`RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS` and `RELEASE_KEY_PASSWORD` are what you entered in `keytool`.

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
