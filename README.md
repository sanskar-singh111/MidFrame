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
| Speed on a real phone | **Too slow: 11.7 ms per frame at 720p, the goal is under 4 ms** |

## Results

120 fps clips, every second frame hidden and rebuilt, 40 rebuilt frames per
scene at 1280x720. Average PSNR in dB, higher is better.

| Scene | Repeat frame | Blend | OpenCV DIS flow | MidFrame |
|---|---|---|---|---|
| run: sprint with head bob | 29.9 | 33.5 | 34.1 | **42.6** |
| flick: fast aiming | 24.0 | 26.4 | 29.1 | **36.1** |
| fight: strafe, recoil, moving targets | 32.2 | 35.8 | 40.6 | **43.3** |
| start: still, then a sudden turn | 31.4 | 34.4 | 39.0 | **43.7** |

These are synthetic scenes drawn by `bench/shaders/scene.comp`, because only a
rendered scene gives a true in-between frame to compare with. DIS flow is a
general method that knows nothing about game HUDs, so part of the gap comes from
MidFrame's HUD handling. Real game footage has not been tested yet.

## Speed on a phone

iQOO Neo 7 (Dimensity 8200, Mali-G610 MC6, Android 16), release build, measured
with GPU timers. Median GPU time per generated frame, running flat out:

| Height | Before tuning | Now | Now, 95th percentile |
|---|---|---|---|
| 540 | 9.1 ms | 7.6 ms | 8.2 ms |
| 720 | 15.5 ms | 11.7 ms | 12.6 ms |
| 1080 | 30.3 ms | 21.3 ms | 22.3 ms |

At 720p the motion search takes 7.1 ms of that, the warp 2.0, everything else 1.8.

Playback with the engine at 720p depends on the clip, and the reason is not known.
The phone does not let apps read the GPU clock, but a lowered clock would fit.

| Bench clip | GPU median | Generated frames shown, of 60 |
|---|---|---|
| run, 1080p video | 12 to 14 ms | 33 to 50 per second |
| flick, 720p video | up to 38 ms | 0 to 23 per second |

With generation off, 60 fps video plays with no missed frames. A 10 minute run
with the flick clip, on battery, went from 32.5 ms in the first minute to 33.8 ms
in the last (+4%), with no thermal warning (`docs/endurance_720p.csv`). Real game
footage and other phones have not been tested.

## How it works

1. **HUD score** (`hud.comp`): a detailed pixel that never changes while the game
   runs is HUD. It is kept still and hidden from the motion search.
2. **Pyramid** (`down.comp`): both frames are shrunk 5 times. Big movements become
   small ones on the small copies.
3. **Motion search** (`search.comp`): for each block of the *new* frame, find the
   vector `v` where `A(x - t*v)` matches `B(x + (1-t)*v)`. Start on the smallest
   copy, refine on each larger one, finish at quarter-pixel steps.
4. **Vector median** (`median.comp`): drops lone wrong vectors.
5. **Scene cut check** (`stats.comp`): if over 15% of blocks match nothing, show a
   real frame instead of a guess.
6. **Warp** (`warp.comp`): each pixel picks the best nearby vector and mixes both
   frames, trusting a side less if it is covered, off screen or under the HUD.

## Known limits

- Adds delay by design. A real frame must wait while the in-between one is shown:
  at least 8.3 ms for 60 to 120 fps, plus processing and screen capture.
- Generated frames carry no new input. The game still reacts at its own rate.
- See-through buttons and gaps between HUD text can ghost during fast turns.
- Sudden reversals (recoil peaks) cannot be guessed from two frames.
- The HUD score needs about 7 frames to settle.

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
```

### Android app

Needs JDK 17 and the Android SDK (platform 35, NDK 28.2, CMake 3.22.1). Phones need
Android 10, a 64-bit ARM chip and OpenGL ES 3.1.

```
cd android
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The app asks for no permissions. It uses the shaders in `engine/shaders` directly.
The release build is signed with the debug key, which is fine for testing only.

## Fair play

Not for online competitive games. Many ban third-party tools, and the added delay
makes aiming worse, not better. Meant for offline games, emulators and video.
