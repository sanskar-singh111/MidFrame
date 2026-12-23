# MidFrame

An open frame generation engine for Android GPUs. It looks at two real frames,
works out how everything moved, and builds the frame that belongs in between.
60 fps in, 120 fps out.

Written from scratch in OpenGL ES 3.1 compute shaders and C++17. No vendor
extensions, no pretrained model, no code or shaders from other tools.

![Comparison](docs/compare.png)

## Status

| Part | State |
|---|---|
| Engine (shaders + C++) | Working |
| Test bench on Linux | Working |
| Android app | Working: self-test, benchmark, player, endurance run |
| Speed on a real phone | 2.9 to 3.4 ms per frame at 720p at full GPU speed, the goal is under 4 ms. The test phone often ran slower than that, see below |
| Live mode over a running game | **No-go on the test phone**: its screen stays at 60 Hz, see below |

## Results

120 fps clips, every second frame hidden and rebuilt, 40 rebuilt frames per
scene at 1280x720. Average PSNR in dB, higher is better.

| Scene | Repeat frame | Blend | OpenCV DIS flow | MidFrame |
|---|---|---|---|---|
| run: sprint with head bob | 29.9 | 33.5 | 34.1 | **43.9** |
| flick: fast aiming | 24.0 | 26.4 | 29.1 | **36.1** |
| fight: strafe, recoil, moving targets | 32.2 | 35.8 | 40.6 | **43.3** |
| start: still, then a sudden turn | 31.4 | 34.4 | 39.0 | **43.2** |

These are synthetic scenes drawn by `bench/shaders/scene.comp`, because only a
rendered scene gives a true in-between frame to compare with. DIS flow is a
general method that knows nothing about game HUDs, so part of the gap comes from
MidFrame's HUD handling. On real gameplay that lead is gone, see the next section.

## Real gameplay

29 seconds of Dead Trigger 2 recorded on the phone, 1600x720 at 60 fps. Every second
frame was hidden and rebuilt, so this is 30 to 60 fps, which is harder than the normal
60 to 120. Average PSNR over the 817 pairs where the picture moves:

| Repeat frame | Blend | MidFrame |
|---|---|---|
| 21.7 dB | 23.7 dB | **28.0 dB** |

OpenCV DIS flow was run on every fifth pair only: 28.2 dB, against 28.1 dB for MidFrame
on the same pairs. **So on real footage MidFrame is about level with DIS flow, not better.**

- This recording showed a bug: the scene cut check fired on 169 of 874 pairs, but only 3
  were real cuts. In fast turns a frame was repeated instead of built. The check now
  looks at how much neighbouring blocks disagree, not at how badly they match.
- Known weak spot: in the fastest turns, HUD parts over a moving background can tear.
- One recording of one game. The recording is not in this repo, its art belongs to the
  studio.

In the app's player the same recording, engine at 1600x720, showed 58.0 and 58.5
generated frames per second in two 60 second runs. GPU median 10.4 ms per frame, at the
phone's low playback clock. The first try gave only 54.6: screen recordings have uneven
gaps between frames, and the player skipped every pair less than 15.1 ms apart, 7% of
this file. The limit is now 12.6 ms.

## Speed on a phone

iQOO Neo 7 (Dimensity 8200, Mali-G610 MC6, Android 16), release build, measured
with GPU timers. The old and the new engine were run in turn in one session with
the same benchmark.

The phone changes its GPU clock on its own, also in the middle of a benchmark, and
apps cannot read it. So the app times a small fixed piece of arithmetic next to
every frame. Frames where it ran as fast as it ever did count as "full GPU speed".

GPU time per generated frame at full GPU speed, range of the run medians:

| Height | Before | Now |
|---|---|---|
| 540 | 6.4 to 6.5 ms | 1.8 ms |
| 720 | 11.3 to 11.5 ms | **2.9 to 3.4 ms** |
| 1080 | 21.2 to 21.4 ms | 6.4 ms (one run) |

Per pass at 720p, from the run that stayed at full speed the longest:

| Pass | Median | 95th percentile |
|---|---|---|
| HUD score | 0.46 ms | 0.54 ms |
| Pyramid | 0.41 ms | 0.46 ms |
| Search, coarse levels | 0.45 ms | 0.49 ms |
| Search, finest level | 0.59 ms | 0.64 ms |
| Median, coarse levels | 0.19 ms | 0.22 ms |
| Median, finest level | 0.24 ms | 0.28 ms |
| Warp | 1.06 ms | 1.21 ms |
| Whole frame | 3.38 ms | 3.75 ms |

**The phone often does not run at full speed.** The new engine is so light that the
phone lowers the clock even when frames are made back to back. Over all frames the
720p median was 3.4 ms in the best run and 5.2 to 7.6 ms in the other six. The old
engine kept the clock up by being heavy. In a later session of six runs the phone kept
the clock higher, and the median over all frames was 2.9 to 3.2 ms.

### Playback

Engine at 720p, 60 seconds per clip. The player now asks the video decoder for twice
the video's own frame rate (`KEY_OPERATING_RATE`). "Before" is without that, two runs
per clip:

| Clip | GPU median | Generated frames shown before, of 60 | Now, one run |
|---|---|---|---|
| flick, 1080p video | 9.7 ms | 59 per second | 59 per second |
| run, 1080p video | 9.8 ms | 58 to 59 per second | 59 per second |
| flick, 720p video | 9.8 ms | 39 to 43 per second | 58 per second |
| run, 720p video | 9.9 ms | 39 to 40 per second | 59 per second |

720p video lost frames because the decoder delivered them only about 11 ms before the
generated frame was due, against about 34 ms for 1080p video. If a decoder refuses the
higher speed, the player starts it again without. With the refusal forced by a test
build, playback went on as before.

Playback is slower than the benchmark because the phone runs the GPU at about a
quarter of its speed. The scene makes no difference. The size of the video did with
the old engine: 720p video got about 25% GPU speed (31 to 38 ms per frame) and 1080p
video about 66% (13 to 14 ms), in one 20 second run per clip. Now every clip gets
22 to 26%. That is enough for 60 to 120 fps and saves battery, so it is left alone.

Performance hints (`PerformanceHintManager`) cannot help here: this phone does not
support them and gives the app no session.

### Ten minutes of playback

flick, 720p video, engine at 720p, on battery (`docs/endurance_720p_search_v2.csv`):

| | First minute | Last minute |
|---|---|---|
| Generated frames shown, of 60 | 58.7 per second | 59.0 per second |
| GPU median | 9.81 ms | 9.87 ms |

Over the 600 seconds 9 frames were dropped and the slowest second showed 38 generated
frames, the very first one. The battery went from 78% to 75% and from 29.4 to 30.6 C.
The phone never reported a raised thermal status.

**Heat at full GPU speed is still not tested.** This run was at the low GPU clock that
the phone picks for playback, so it says nothing about ten minutes at full speed. The
older run (`docs/endurance_720p.csv`) was at a low clock too. Other phones
have not been tested either.

## Live mode: no-go on the test phone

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

The "Live test" screen stays in the app so that other phones can be checked.
`bench/live.py` turns its logs into these numbers.

## How it works

1. **HUD score** (`hud.comp`): a detailed pixel that never changes while the game
   moves is HUD. It is kept still and hidden from the motion search. While nothing
   moves, pixels only get close to counting as HUD.
2. **Pyramid** (`down.comp`): each new frame is shrunk 5 times. Big movements become
   small ones on the small copies. Every texel holds the brightness of 4 points, so
   one read gives the search 4 samples. Points under the HUD are stored as -1.
3. **Motion search** (`search.comp`): for each block of the *new* frame, find the
   vector `v` where `A(x - t*v)` matches `B(x + (1-t)*v)`. Start on the smallest
   copy and refine on each larger one. The finest level tries 8 vectors per block.
4. **Vector median** (`median.comp`): drops lone wrong vectors. It also counts blocks
   that point somewhere else than their neighbours: if they are over 29.5%, it is a
   scene cut and a real frame is shown instead of a guess.
5. **Warp** (`warp.comp`): each group of 2x2 pixels picks the best nearby vector, then
   every pixel mixes both frames, trusting a side less if it is covered, off screen
   or under the HUD.

The engine normally copies every frame it is given. With `Config::copyInput` off it
reads them directly, and two textures used in turn are enough.

## Known limits

- Adds delay by design. A real frame must wait while the in-between one is shown:
  at least 8.3 ms for 60 to 120 fps, plus processing and screen capture.
- Generated frames carry no new input. The game still reacts at its own rate.
- See-through buttons and gaps between HUD text can ghost during fast turns.
- Sudden reversals (recoil peaks) cannot be guessed from two frames.
- The HUD score needs about 3 moving frames to settle.

## Run it

Needs Linux with Mesa (Ubuntu 24.04 tested; on Mac or Windows use Docker or WSL2).
No GPU required, Mesa runs the shaders on the CPU, slowly.

```
sudo apt install cmake g++ libegl-dev libgles-dev libegl-mesa0 libgl1-mesa-dri ffmpeg
pip install -r requirements.txt
cmake -S . -B build && cmake --build build
python3 bench/evaluate.py --check          # pass/fail tests
python3 bench/evaluate.py                  # full table
python3 bench/evaluate.py recording.mp4    # your own clip
python3 bench/demo.py demo.mp4             # side-by-side video
python3 bench/compare.py compare.png       # the picture at the top
```

### Android app

Needs JDK 17 and the Android SDK (platform 35, NDK 28.2, CMake 3.22.1). Phones need
Android 10, a 64-bit ARM chip and OpenGL ES 3.1.

```
cd android
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The self-test, benchmark and player need no permissions. Only the "Live test" screen does:
an accessibility service that sees which app is in front but not what is in it, your
consent to screen capture for every run, and a notification with a stop button. The
service turns itself off after every run. The app uses the shaders in `engine/shaders`
directly.
Reports are also saved to `Android/data/com.midframe.app/files/report.txt`, because
some phones hide app logs. The test screens can be started from a computer:

```
adb shell am start -n com.midframe.app/.SelfTestActivity
adb shell am start -n com.midframe.app/.BenchmarkActivity -d file:///path/on/phone.mp4
```

The video has to be in `Android/data/com.midframe.app/files`, where the app may read it.
The release build is signed with the debug key, which is fine for testing only.

## Fair play

Not for online competitive games. Many ban third-party tools, and the added delay
makes aiming worse, not better. Meant for offline games, emulators and video.

MIT license, see [LICENSE](LICENSE).
