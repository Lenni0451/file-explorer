# AGENTS.md

Guidance for coding agents (and people) working on this repository. The [README](README.md) describes the app for
its users; [DEVELOPMENT.md](DEVELOPMENT.md) has the build commands, tests and module overview; this file is about how
to work on the code.

## Principles

- **When behaviour is a matter of taste, make it a setting** with a sensible default instead of deciding for the user.
- **Everything the user chooses persists** (DataStore for preferences, Room for structured data). Nothing chosen
  by the user lives only in memory.
- **Finish what you start:** build, run the tests, check lint, try it on a device, then commit. A feature isn't
  done when it compiles.
- **Judge speed and animations on a release build** (`assembleRelease`, then `cmd package compile -m speed -f`).
  Debug builds are many times slower in Compose and mislead.
- **Some things only break in release builds:** R8 renames and removes classes. Libraries that look things up by
  name or reflection need keep rules in `app/proguard-rules.pro` (MINA, BouncyCastle's JCE provider and mbassador
  already have some). Resources must be loaded by absolute name (`/net/.../file`), never relative to a class.

## Commands

```sh
./gradlew assembleDebug | assembleRelease
./gradlew test                       # all JVM unit tests
./gradlew :ops:test --tests '*ArchiveOperationsTest*'
./gradlew lintRelease                # must stay free of errors and of new warnings
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell cmd package compile -m speed -f net.lenni0451.fileexplorer
```

Live tests against the docker servers in `tools/test-servers` run only with `FE_SMB_HOST`, `FE_FTP_HOST` or
`FE_WEBDAV_URL` set (see the README there).

## Architecture

**Virtual file system (`vfs:*`).** Every location is a `VfsPath` (`scheme://authority/path`):
`file:///storage/emulated/0/...`, `smb://<connection id>/share/...`, `ftp://`, `sftp://`, `webdav://`,
`library:///<category>`, `archive://<url-encoded archive path>/<path inside>`, and content URIs as themselves.
`VfsRegistry.fileSystemFor(path)` gives the `FileSystem` for a path; every function may block and throws
`VfsException`s (`NotFound`, `AccessDenied`, `AuthFailed`, `Untrusted`, `PasswordRequired`, ...).

What a file system can do is declared by `Capability` flags, and callers check them instead of the type:
`WRITE`, `SEEKABLE_READ` (offset reads, needed for streaming), `MOVE_WITHIN`, `LOCAL_THUMBNAILS`,
`WRITE_ON_CLOSE` (a written file appears only once its stream is closed; copies skip the temporary name) and
`DELETE_TREE` (a folder is deleted in one step). Editable zips are a separate `FileSystem` per archive from
`ArchiveFileSystem.fileSystemFor`; such views are cached because callers compare file systems by identity.

**Operations (`ops`).** `OperationEngine` runs copy, move, delete, trash, extract, compress, ... as background jobs
with progress, pause, cancel and conflict questions. Jobs on the same file systems run one after another. Copies
write to a hidden temporary sibling and rename it after checking the size; `SafeWrite` does the same for editors.
`OperationService` (app) is only the foreground service that keeps the process alive.

**App (`app`).** Single-activity Compose app with type-safe Navigation routes (`navigation/AppNavHost.kt`) and Hilt.
Other entry points: `PickerActivity`/`SaveActivity` (other apps pick or save files), `ViewerActivity` (the built-in
viewers offered to other apps through disabled-by-default activity aliases), `PlayerActivity` (video, PiP).
`FileOpener` decides how a tapped file opens; `OpenWithController` is the own "Open with" chooser.
`BrowserPanes` shows one `BrowserScreen` or, on windows at least 640 dp wide, two (the second with its own
`BrowserViewModel`, created with the `secondPane` argument). Installed apps come from `InstalledApps`; the PDF viewer
renders with the platform's `PdfRenderer` on a thread of its own (`PdfDocument`); the outline and link annotations,
which the renderer doesn't give (or not on every version), come from a small parser of our own (`PdfStructure`).

**Media.** Media3 ExoPlayer in `PlaybackService`. Network and archive files stream through `VfsDataSource`
(`fevfs://` URIs); `M2tsDataSource` turns 192-byte BDAV packets (`.m2ts`) into plain transport streams.

**Data.** Settings in one Preferences DataStore (`SettingsRepository`); Room database with exported schemas in
`core/data/schemas` — schema changes need a version bump and an (auto) migration. Secrets (connection passwords,
the PC access password) are encrypted with an Android Keystore key (`CredentialVault`), so they never leave the
device except in a backup protected by a backup password.

## Conventions

- **Kotlin, official style.** Comments explain *why* (constraints, platform quirks, trade-offs), not what the next
  line does. Public and non-obvious functions get a short KDoc.
- **No hard-coded UI text:** all strings in `app/src/main/res/values/strings.xml`; counts as `<plurals>`. In
  composables read resources with `stringResource`/`LocalResources`, not `LocalContext` (lint enforces it).
- **Edge to edge:** screens handle window insets themselves, including the side navigation bar in landscape
  (`WindowInsets.safeDrawing.only(Horizontal)`). Bottom sheets that hold actions open fully
  (`skipPartiallyExpanded = true`), so nothing ends up under the navigation bar.
- **Blocking work off the main thread:** file system calls are suspending and run on IO; long blocking calls that
  can't be cancelled run via `cancellableIo`/`remoteIo`.
- **Tests** next to the module they test (JUnit 4 + Truth). New logic in `ops`/`vfs` gets unit tests; UI is checked
  on a device.
- **Commits:** one feature or fix per commit, the subject says what changed for the user.

## Device testing

- Use a release build for anything about speed, and `adb shell uiautomator dump` plus screenshots to drive and
  check the UI. Open a folder directly with
  `adb shell am start -n net.lenni0451.fileexplorer/.MainActivity --es open_path "file:///storage/emulated/0/..."`.
- Files pushed with `adb push` stay invisible to MediaStore (library categories) until a scan:
  `adb shell content call --uri content://media/none --method scan_volume --arg external_primary`.
- `adb shell` can't toggle the app's components (`pm disable`); use the app's own settings for that.
- Shared storage keeps a replaced file's modification time when a file is renamed over it: code that replaces a
  file sets the time itself (see `SafeWrite`).
- Apps can't list `/` on recent Android; `LocalFileSystem` probes the known top-level folders instead.

## Pitfalls seen so far

- `pkill -f <pattern>` also matches the shell running it when the pattern is in its own command line; kill by PID.
- An `EditText` that gets a long text before it has its width lays out one character per line (minutes, or out of
  memory): `CodeEditText` waits for the first layout.
- smbj logs off on its own reader thread when reading fails, waiting a full timeout for each answer nobody reads, and
  claims to be connected meanwhile. `SmbTransportFactory` disconnects first, and there is no socket timeout because
  smbj would take an unused connection for a broken one.
- `HttpURLConnection` refuses WebDAV methods (PROPFIND, MKCOL, MOVE); the WebDAV module uses OkHttp. Plain HTTP
  needs the network security config (allowed only because the user turns HTTPS off explicitly).
- Every change of a zip rewrites at least its central directory and renames rewrite all of it; the operation
  engine avoids per-file renames and deletes there (`WRITE_ON_CLOSE`, `DELETE_TREE`).
- pure-ftpd (test server) takes about 4 s per login on purpose (slow password hashing); the FTP client keeps
  connections open, also after a read that stopped early, to avoid paying that on every seek.
- Under a folder the app can't enter, `File.exists()` is false for everything; and SELinux can let the app see that
  something exists but not stat it (`/data/adb`). Both mean "access denied", not "not found" or "a file", or
  `LocalFileSystem` never asks Shizuku or root.
- Without Shizuku or root, other apps' `Android/data`/`obb` are reached through `HiddenAndroidRoute`: an invisible
  character in front of `Android` hides the path from Android's check while the file system still finds the folder.
  It's a gap Google can close with any system update, so it's probed per volume and silently unused once it fails
  (the usual "Android restricts access" message shows). Only `LocalFileSystem` uses it; nothing in the UI mentions it.
- libsu calls `onServiceDisconnected` also when the app unbinds on purpose, right inside `RootService.unbind`:
  a handler that reconnects must ignore that (`ElevatedAccessManager` uses one connection object per binding).
- Magisk loads modules only once its app has finished the "additional setup" after rooting (binaries in
  `/data/adb/magisk`); before that it logs "Magisk environment incomplete" and ignores `/data/adb/modules`.
  Magisk 31.1 has no root prompt: apps get root only when ticked in its Superuser tab beforehand.
