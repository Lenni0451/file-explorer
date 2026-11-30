# Screenshots

The screenshots shown in the [README](../../README.md), each in the light (`light/`) and the dark theme (`dark/`);
the README shows the ones matching the viewer's GitHub theme. They are taken on a real phone, so they show the app as
people will see it.

| File | What it shows |
| --- | --- |
| `home.webp` | The home screen: storage, storage tools, apps, folders |
| `browser.webp` | A folder of photos in the grid view |
| `files.webp` | A folder in the list view with previews of a PDF, an e-book, an office document, a video and an app |
| `player.webp` | The video player with its controls showing |
| `network.webp` | A folder of photos on a network share (SFTP), with previews |
| `music.webp` | The music player with an album cover |
| `settings.webp` | The settings overview |

The video and music player are always dark, so their two versions are the same.

## Taking them

- **Example files only.** The current set uses photos from [picsum.photos](https://picsum.photos) (Unsplash photos,
  free under the [Unsplash license](https://unsplash.com/license)); the songs, videos and documents were made from
  them, with invented names. The network share is a [test server](../../tools/test-servers/README.md) with a display
  name, so no address shows.
- **A stock-looking phone:** English as the phone's language, nothing on the status bar but time, Wi-Fi and battery,
  no edge panels or other overlays, no root apps. The demo mode cleans up the status bar:
  ```sh
  adb shell settings put global sysui_demo_allowed 1
  adb shell am broadcast -a com.android.systemui.demo -e command enter
  adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
  adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false
  adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1000
  # afterwards
  adb shell am broadcast -a com.android.systemui.demo -e command exit
  ```
- Portrait, at the phone's full resolution, with the app's theme set to Light or Dark (not System):
  ```sh
  adb exec-out screencap -p > shot.png
  magick shot.png -background black -flatten -alpha off -strip -quality 90 docs/screenshots/light/home.webp
  ```
  The flattening matters for the video player: on some Android versions `screencap` leaves the area around a playing
  video transparent, although the screen shows black there. WebP at quality 90 keeps text sharp at a third of the
  PNG's size.
