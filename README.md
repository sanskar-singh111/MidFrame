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
| Speed on a real phone | **Not measured yet** |
| Android app | Not started, see `docs/ROADMAP.md` |

## Results

120 fps clips, every second frame hidden and rebuilt, 40 rebuilt frames per
scene at 1280x720. Average PSNR in dB, higher is better.

| Scene | Repeat frame | Blend | OpenCV DIS flow | MidFrame |
|---|---|---|---|---|
| run: sprint with head bob | 29.9 | 33.5 | 34.1 | **43.0** |
| flick: fast aiming | 24.0 | 26.4 | 29.1 | **36.1** |
| fight: strafe, recoil, moving targets | 32.2 | 35.8 | 40.6 | **43.5** |
| start: still, then a sudden turn | 31.4 | 34.4 | 39.0 | **43.8** |

These are synthetic scenes drawn by `bench/shaders/scene.comp`, because only a
rendered scene gives a true in-between frame to compare with. DIS flow is a
general method that knows nothing about game HUDs, so part of the gap comes from
MidFrame's HUD handling. Real game footage has not been tested yet.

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

## Fair play

Not for online competitive games. Many ban third-party tools, and the added delay
makes aiming worse, not better. Meant for offline games, emulators and video.
