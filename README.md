<div align="center">

# File Explorer

**A file manager for Android that does it all: your phone's storage, SD cards and USB drives, network shares,
archives, and built-in viewers for photos, videos, music, PDFs and text.**

No ads. No tracking. No account. Free and open source.

[![Latest release](https://img.shields.io/github/v/release/Lenni0451/file-explorer?include_prereleases&label=download)](https://github.com/Lenni0451/file-explorer/releases)
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](#download)
[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)

</div>

<!-- Light or dark screenshots, following the viewer's theme. How they are taken: docs/screenshots/README.md -->
<div align="center">
  <a href="docs/screenshots/light/home.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/dark/home.webp"><img src="docs/screenshots/light/home.webp" width="200" alt="Home screen"></picture></a>
  <a href="docs/screenshots/light/browser.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/dark/browser.webp"><img src="docs/screenshots/light/browser.webp" width="200" alt="Photos in the grid view"></picture></a>
  <a href="docs/screenshots/light/files.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/dark/files.webp"><img src="docs/screenshots/light/files.webp" width="200" alt="Previews of documents, videos and apps"></picture></a>
  <a href="docs/screenshots/light/player.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/dark/player.webp"><img src="docs/screenshots/light/player.webp" width="200" alt="Video player"></picture></a>
</div>

<details>
<summary>More screenshots</summary>
<br>
<div align="center">
  <a href="docs/screenshots/light/network.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/dark/network.webp"><img src="docs/screenshots/light/network.webp" width="200" alt="A folder on a network share"></picture></a>
  <a href="docs/screenshots/light/music.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/dark/music.webp"><img src="docs/screenshots/light/music.webp" width="200" alt="Music player"></picture></a>
  <a href="docs/screenshots/light/settings.webp"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/dark/settings.webp"><img src="docs/screenshots/light/settings.webp" width="200" alt="Settings"></picture></a>
</div>
</details>

## Download

1. Download the latest `.apk` from the [**Releases**](https://github.com/Lenni0451/file-explorer/releases) page.
2. Open it on your phone. If Android asks, allow your browser or file app to install apps.
3. On first start, allow File Explorer to manage all files, so it can show everything on your storage.

Updates install the same way, right over the old version; your settings stay.

Needs Android 8.0 or newer.

<details>
<summary>Checking that a download is genuine</summary>

Every release is signed with the same key. Its SHA-256 certificate fingerprint is:

```
2C:08:26:A6:37:33:00:82:D1:E2:4E:69:03:08:91:68:9F:2A:35:80:8B:27:F4:FB:60:6A:8F:05:0E:AE:26:56
```

Apps like [Obtainium](https://github.com/ImranR98/Obtainium) or [AppVerifier](https://github.com/soupslurpr/AppVerifier)
can check it for you, and keep File Explorer up to date straight from this page.

</details>

## What it can do

### 📁 Find your way around
- Browse your phone, SD cards and USB drives, in a list or a grid, sorted the way you like (also per folder)
- A home screen you arrange yourself: favourite folders, photos, music, videos, downloads, documents, apps and more
- Previews of photos, videos, album covers, PDFs, e-books and office documents
- Search by file name or for text inside files
- Two folders side by side on tablets, foldables and phones turned sideways
- Bookmarks, and a recycle bin, so a deleted file isn't gone right away

### 📋 Copy, move, tidy up
- Copy, move, rename (also many files at once), delete, share
- Big copies keep running in the background, with progress in the notification; pause or cancel any time
- Nothing gets half-copied: files are checked before they replace anything
- Zip, 7z, rar and tar archives open like folders; create your own, with a password if you like

### 🌐 Your files on other devices
- Connect to your PC, NAS or server over **SMB** (Windows shares), **FTP**, **SFTP** and **WebDAV**
- Finds servers in your home network for you
- Watch videos and listen to music straight from the share, without downloading first
- Previews and item counts for folders on shares, if you like
- **PC access:** open your phone's files in a web browser on your computer, or with any FTP program

### 🖼️ Open everything right in the app
- **Photos:** zoom, rotate, set as wallpaper, see where and with which camera a photo was taken
- **Videos and music:** a full player with playlists, subtitles, speed control, sleep timer, a floating video window,
  and playback in the background
- **PDFs:** smooth zooming, table of contents, remembering where you were, and search on Android 15 and newer
- **Text files:** a full editor with search and replace; a hex editor for everything else
- **Apps (APK files):** see what an app is and which permissions it wants before installing it

### 📱 Manage your apps
- See all installed apps with their sizes, save their APKs, share or uninstall them
- With [Shizuku](https://shizuku.rikka.app) or root: install apps without asking each time, and remove preinstalled
  apps you don't want

### ⚙️ Make it yours
- Light, dark or pure black theme, and your wallpaper's colours on Android 12 and newer
- Lots of settings, with a search to find the one you need, and a backup of settings, connections and bookmarks
  to take to a new phone

## Permissions

File Explorer only asks for what it needs, and most of it only when you use the feature:

| Permission | What for |
| --- | --- |
| All files access | Showing and changing the files on your storage; that is what a file manager does |
| Network | Connections you set up yourself, finding servers in your network, and PC access |
| Notifications | Progress of copies running in the background, and the media player |
| Install and remove apps | Installing APK files you open, and uninstalling apps from the app list |
| Usage access (optional) | Showing how much space each app takes up |

### Privacy

File Explorer has no ads, no analytics and no account. It never contacts anything on its own: the network is only used
for servers you add, for finding servers in your network when you ask it to, and for PC access while you have it
switched on. Passwords you save are encrypted on your phone and never leave it, except in a backup you protect with a
password of your own.

## Questions and ideas

Found a bug or missing something? [Open an issue](https://github.com/Lenni0451/file-explorer/issues).

## For developers

Building, testing, the project's structure and how releases are made: see [DEVELOPMENT.md](DEVELOPMENT.md).

## License

File Explorer is open source under the [Apache License 2.0](LICENSE). The licenses of the libraries it uses are
listed in [DEVELOPMENT.md](DEVELOPMENT.md#license).
