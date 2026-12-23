# Live mode: no-go on the test phone

Live mode would capture a running game and show it, with generated frames, in an overlay
on top. Before building it, a small test on the iQOO Neo 7 (Android 16) checked if the
phone allows it. The test captures one app and shows it in an opaque overlay, without
generated frames. `android/testgame` is a 60 fps scene that draws its frame number as
blocks, so every captured frame can be recognised.

**It stops at the screen.** While a 60 fps game runs, this phone keeps its screen at
60 Hz. Generated frames need 120 Hz, at 60 Hz there is no refresh left to show them.

| Tried | Screen |
|---|---|
| Overlay asks for 120 Hz, five ways of drawing it, up to about 105 pictures per second | 60 Hz after at most 5 seconds |
| Game panel: Monster mode and refresh rate 120 Hz | 60 Hz for all 60 seconds |
| `min_refresh_rate` 120, set over USB | 60 Hz for all 60 seconds |
| Developer options "Force peak refresh rate" and "Disable default frame rate for games" | this phone does not have them |

The last three were checked with the test game alone, without the overlay.

The planned official runs (three times 60 seconds for each point) were not done, because
no result could change this. What the trial runs showed:

| | Limit | Trial runs, not official |
|---|---|---|
| A. Overlay missing from the capture | must pass | A coloured marker in the overlay was found in 0 of 12,169 captured frames, in five runs |
| B. Touches reach the game | must pass | Taps did. Swipes and two fingers not tested |
| C. Captured frames per second | at least 57 | 58.6 to 59.6 |
| D. Added delay, median | under 40 ms | 16.8 and 33.6 ms in two runs of 13 seconds, 95th percentile 17.1 and 33.9. In three 60 second runs that tried ways of drawing: 33.6, 50.4 and 67.2 |
| E. With generated frames at 120 Hz | 50 ms | Not possible, the screen stays at 60 Hz |
| F. GPU time per frame | none | Copy 0.4 ms, drawing 1.1 to 1.2 ms. Test game only, without generation |

- The delay comes in steps of one 60 Hz refresh, 16.8 ms. The higher values are pictures
  that waited in a queue. A fix that skips a picture then is in the code, not measured.
- Not tested: whole screen capture as a control for A, a control for the game's own screen
  times under the overlay (D relies on them), Dead Trigger 2 in the overlay, PPSSPP and
  SuperTuxKart, blocking an app that is not on the list, the stop button, the end after
  500 ms without a frame, other phones.
- Tested: the overlay removes itself after 90 seconds, also when the app hangs.

## Checking another phone

The live test is a separate app, the `livetest` build type. Its screen, services, overlay,
capture, list of allowed apps and permissions are in `android/app/src/livetest`. The normal
app has none of them, and `android/check_apk.py` proves that from the built APK.

```
cd android
./gradlew :app:assembleLivetest :testgame:assembleRelease
adb install -r app/build/outputs/apk/livetest/app-livetest.apk
adb install -r testgame/build/outputs/apk/release/testgame-release.apk
```

It installs next to the normal app as "MidFrame live test". It needs an accessibility
service that sees which app is in front but not what is in it, your consent to screen
capture for every run, and a notification with a stop button. The service turns itself off
after every run. It only runs over the offline games and emulators listed in `AllowList.kt`.

Logs are saved in `Android/data/com.midframe.app.livetest/files`. `bench/live.py` turns them
into the numbers above. After the live test became its own app it was built and checked, but
not run on a phone again. All numbers here are from before that.
