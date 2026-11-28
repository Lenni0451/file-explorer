# TODO

## Bugs
- [x] Opening a large zip/tar freezes the app
- [x] Plugging in USB while the app is open doesn't refresh the UI
- [x] Copying to a storage device should check the available space first

## Home screen
- [x] Reorder and disable home screen categories and entries
- [x] Show the file system of USB devices (also on the home screen)
- [x] Option (default off): show the system root `/` at the top of the home screen

## Browser
- [x] File sizes in MiB/GiB/… (binary units)
- [x] Show hidden files with reduced alpha
- [x] Access to `~/Android/data` (Shizuku or root)
- [ ] Search inside file contents (option next to the name search)

## File operations
- [x] Pause and resume copy/move, also from the notification when the app is closed
- [x] Multi-file rename with regex
- [x] Compress settings (minimum level and format)
- [ ] Edit archives: add files to a zip or delete from it without extracting everything

## Recycle bin
- [x] Better recycle bin location
- [x] Auto-delete from the recycle bin (by size/age)

## Viewers & opening files
- [x] Text editor
- [x] Hex editor with ASCII column
- [x] Internal viewers in "Open with" / "Open as"
- [x] Register the internal viewers as apps system-wide (option if possible)
- [x] Support the file types Android's built-in codecs can play (e.g. HEVC)
- [x] Stream audio and video from network shares and other external devices (if possible even zip files)
- [ ] Image viewer: photo details (EXIF), rotate, set as wallpaper

## Storage tools
- [x] Storage analysis (TreeSize/Filelight-style)
- [x] Largest files list
- [x] Duplicate file finder
- [x] Show the age of a reused scan, warn when the app changed files since

## Cache
- [x] Clear the preview and temp download cache automatically (by age/size)

## Notifications
- [x] Make the file operation and network access notifications persistent (can't be swiped away while running)

## Settings
- [x] Better categorization of the options
- [ ] Backup and restore: settings, connections (passwords encrypted or left out), bookmarks, folder view options

## PC access (FTP + web)
- [x] Configurable or random password, shared between FTP and web
- [x] Upload over HTTP
- [x] Choose the shared folder
- [x] Option: don't download files instantly in the browser (e.g. show images at their raw path; download only on Ctrl+S)
- [x] Deleting from a PC should use the recycle bin
- [x] Make the web page translatable, preferably in the phone's app language
- [x] Quick settings tile to switch PC access on and off

## Network shares
- [ ] Find SMB servers on the local network (fills in the connection form)
- [ ] WebDAV connections
