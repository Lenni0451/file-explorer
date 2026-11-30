# Screenshots

The screenshots shown in the [README](../../README.md). They are taken on a real phone, so they show the app as people
will see it.

| File | What it shows |
| --- | --- |
| `home.png` | The home screen with storage, a few folders, library categories and a network connection |
| `browser.png` | A folder with photos in the grid view, thumbnails visible |
| `network.png` | A network share being browsed (SMB or similar), or the list of found servers |
| `player.png` | The video player with its controls showing |

## Taking them

- Light or dark theme, but the same for all of them; a clean status bar (full battery, no notifications) looks best.
  On a phone with developer options, the demo mode does that:
  ```sh
  adb shell settings put global sysui_demo_allowed 1
  adb shell am broadcast -a com.android.systemui.demo -e command enter
  adb shell am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false
  adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false
  adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1000
  ```
- Use example files and a test server (see [`tools/test-servers`](../../tools/test-servers/README.md)), not private ones.
- `adb exec-out screencap -p > docs/screenshots/home.png`
- Portrait, at the phone's full resolution; the README shows them 200 px wide.

Then replace the placeholder comment near the top of the README with the image row it contains.
