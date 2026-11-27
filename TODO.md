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

## File operations
- [x] Pause and resume copy/move, also from the notification when the app is closed
- [x] Multi-file rename with regex
- [x] Compress settings (minimum level and format)

## Recycle bin
- [x] Better recycle bin location
- [x] Auto-delete from the recycle bin (by size/age)

## Viewers & opening files
- [ ] Text editor
- [ ] Hex editor with ASCII column
- [ ] Internal viewers in "Open with" / "Open as"
- [ ] Register the internal viewers as apps system-wide (option if possible)
- [ ] Support the file types Android's built-in codecs can play (e.g. HEVC)
- [ ] Stream audio and video from network shares and other external devices (if possible even zip files)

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

## PC access (FTP + web)
- [x] Configurable or random password, shared between FTP and web
- [x] Upload over HTTP
- [x] Choose the shared folder
- [x] Option: don't download files instantly in the browser (e.g. show images at their raw path; download only on Ctrl+S)
- [x] Deleting from a PC should use the recycle bin
- [x] Make the web page translatable, preferably in the phone's app language
