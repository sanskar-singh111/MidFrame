# MidFrame

An open frame generation engine for Android GPUs. It looks at two real frames,
works out how everything moved, and builds the frame that belongs in between.
60 fps in, 120 fps out. New in v1.2: [the game window](#game-window), which does that for a game that
knows nothing about MidFrame.

Written from scratch in OpenGL ES 3.1 compute shaders and C++17. No vendor
extensions, no pretrained model, no code or shaders from other tools.

[![A phone filmed in slow motion: the MidFrame button is pressed, and the counter goes from 60 to 120 frames per second](docs/midframe_phone_preview.webp)](docs/midframe_phone_60_vs_120.mp4?raw=true)

**A real phone, filmed at 240 fps and played 4 times slower.** The game draws 60 frames per second. After the
button is pressed, MidFrame builds the frames in between, live on the phone. The counter shows the pictures
of the last second, so in the film it needs a few seconds to reach 120.
**[Download the whole clip](docs/midframe_phone_60_vs_120.mp4?raw=true)** (28 seconds, 8 MB, no sound). Best on a
screen with 60 Hz or more.

How it was made: an iQOO Neo 7 running the [test game](#inside-a-game), filmed with a second phone. Afterwards the
film was straightened, cropped to the screen, slowed down and labelled. The preview above skips a part of the
clip after the button is pressed, the whole clip has no cut there.

![Comparison](docs/compare.png)

## At a glance

| | Measured |
|---|---|
| **[Game window](#game-window), SuperTuxKart behind MidFrame** | **59.28 generated frames per second** over 10 minutes played by hand on battery. Adds 24.7 ms of delay |
| **[Built into a 60 fps game](#inside-a-game)** | **59.5 generated frames per second on the screen** in 60 seconds, 59.6 over 10 minutes on battery and over 2 hours. Adds 16.8 ms of delay |
| Quality, 60 to 120 fps, built-in scenes | 36.1 to 43.9 dB, 2.7 to 9.8 dB above OpenCV DIS flow |
| Quality, 30 to 60 fps, three real games | 27.1 to 28.1 dB, about level with DIS flow, 1.4 to 4.3 dB above blending |
| Speed at full GPU speed, Mali-G610 MC6 | 2.9 to 3.4 ms per frame at 1280x720, the goal is under 4 ms. 4.0 ms at 1600x720 (one run) |
| Video playback, 60 to 120 fps | 58 to 59 of 60 generated frames shown per second |
| Live mode over a running game | **No-go on the test phone**, its screen stays at 60 Hz |

The phone often ran its GPU slower than full speed, see [Speed on a phone](#speed-on-a-phone).

## Game window

[![Slow motion, SuperTuxKart in the game window, MidFrame off on the left, on on the right](docs/stk_preview.webp)](docs/stk_60_vs_120.mp4?raw=true)

Half speed, MidFrame off on the left, on on the right. **[Download the whole clip](docs/stk_60_vs_120.mp4?raw=true)**
(24 seconds, 7 MB, no sound). Best on a screen with 60 Hz or more. Clip: [SuperTuxKart](https://supertuxkart.net), track by
Jean-Manuel Clémençon, [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), **not MIT**, see [Credits](#credits).

**What it does.** MidFrame is in front and the game runs on a second, invisible screen behind it. The game draws its 60 fps
straight into MidFrame, which shows them with a generated frame in between, about 120 fps. Touches go on to the game. The game
is not changed, and nothing is captured or recorded.

**10 minutes of SuperTuxKart**, played by hand on battery, on an iQOO Neo 7 with Android 16:

| | Measured |
|---|---|
| Generated frames on the screen, of 60 | **59.28 per second**, 10 of 600 seconds under 57 |
| Phone's screen | 120 Hz all the time |
| Added delay against the game alone | 24.7 ms |
| Skin sensor, battery | 42.1 °C at most, 82 to 77% |

**Install.** It is an app of its own, next to the normal one:

1. Install `midframe-game-window-1.2.1.apk` from the [Releases page](https://github.com/sanskar-singh111/MidFrame/releases). It needs
   Android 14 or newer, a 64-bit ARM chip and a 120 Hz screen.
2. Install SuperTuxKart and [Shizuku](https://github.com/RikkaApps/Shizuku), both free in the Play Store. Shizuku lets MidFrame
   make the second screen, with the same rights as a computer with USB debugging.
3. Open "MidFrame game window". It shows the steps for the first start of Shizuku, without a computer.
4. Tap "Allow MidFrame", then "Play SuperTuxKart".

On a OnePlus phone, first switch on "Disable permission monitoring" in the developer options.

> **If the picture of SuperTuxKart is mostly black,** the game is set to its Vulkan driver. That happened on a OnePlus Nord CE4 (Adreno 720), without MidFrame too. The game chose that driver by itself there, also with fresh settings. Other phones with a Snapdragon chip may get the same, they were not tested.
> Change it in the game's main menu: **Options > Graphics > Custom settings... > Render Driver > OpenGL > Apply**. [What is known](docs/GAME_WINDOW.md#a-second-phone-black-areas-and-not-from-midframe)

**Limits**

- Only light and medium games that run at 60 fps. A heavy one, a 3D shooter demo, got 52.79 generated frames per second played by hand.
- Offline games only, from a fixed list in the app: SuperTuxKart and the MidFrame test game, which comes with the town game.
- Shizuku has to be started again after every restart of the phone. It also changes two things on the phone, the app tells which.
- Android 14 or newer. Tested on two phones, an iQOO Neo 7 and a OnePlus Nord CE4. The goal of 25 ms of added delay was missed on both in the last test of 60 seconds.
- The HUD is part of the picture here, so in generated frames the last digits of the game's clock are smeared.

All numbers and what did not work: [docs/GAME_WINDOW.md](docs/GAME_WINDOW.md).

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

[![Slow motion, 60 fps recording on the left, 120 fps with MidFrame on the right](docs/tps_demo_preview.webp)](docs/tps_demo_60_vs_120.mp4?raw=true)

Half speed, 60 fps recording on the left, 120 fps with MidFrame on the right.
**[Download the whole clip](docs/tps_demo_60_vs_120.mp4?raw=true)** (24 seconds, 7 MB, no sound). Best on a screen
with 60 Hz or more. The frames in between were built from the recording afterwards, not live on the phone.

Clip: [Third Person Shooter Demo](https://github.com/godotengine/tps-demo), assets by Juan Linietsky and
Fernando Miguel Calabró, [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/), **not MIT**.
What we changed is listed under [Credits](#credits).

Games recorded on the phone with its own recorder, 1600x720 at 60 fps. Every second frame was
hidden and rebuilt, so this is 30 to 60 fps, which is harder than the normal 60 to 120. Average
PSNR over the pairs where the picture moves, which means that the two frames around the hidden
one differ by more than 1.0 of 255 on average:

| Recording | Moving pairs | Repeat frame | Blend | MidFrame |
|---|---|---|---|---|
| Dead Trigger 2, 29 s | 817 of 874 | 21.7 dB | 23.7 dB | **28.0 dB** |
| Third Person Shooter Demo, 32 s | 960 of 960 | 21.8 dB | 24.1 dB | **28.1 dB** |
| BGMI, training ground, 42 s | 1258 of 1258 | 23.8 dB | 25.7 dB | **27.1 dB** |

OpenCV DIS flow was run on every fifth pair only. On the same pairs:

| Recording | DIS flow | MidFrame |
|---|---|---|
| Dead Trigger 2 | 28.2 dB | 28.1 dB |
| Third Person Shooter Demo | 27.8 dB | 28.1 dB |
| BGMI | 27.3 dB | 27.1 dB |

**So on real footage MidFrame is about level with DIS flow, not better.**

- Dead Trigger 2 showed a bug: the scene cut check fired on 169 of 874 pairs, but only 3
  were real cuts. In fast turns a frame was repeated instead of built. The check now
  looks at how much neighbouring blocks disagree, not at how badly they match.
- The new check still fires too often in very fast turns: on 6 of 960 pairs of the Third Person
  Shooter Demo, which has no cuts at all.
- BGMI gains the least over blending, 1.4 dB, and on 331 of its 1258 pairs blending is better. Mostly
  where the frames are unevenly spaced: MidFrame always builds the exact middle, but the hidden frame
  is often not there. `bench/middle.py` estimates its place with DIS flow. Within 0.05 of the middle
  MidFrame leads blending by 2.7 dB on BGMI and by 5.4 dB on each of the other two. More than 0.20
  away the lead is gone: -0.4 dB on BGMI, -0.1 on the Third Person Shooter Demo, +0.1 on Dead Trigger 2.
- The scene cut check fired 8 times on BGMI, all of them real cuts, when the scope closes. Up to
  v1.1 it missed one of them.
- It also missed cuts between two similar places: the same wall, sky or sand in both pictures matches
  by chance. It now accepts fewer lost blocks if the brightness of the picture changes as well, or if
  the pair before was calm. In screen recordings of SuperTuxKart, where a bird puts the kart back on
  the road and the camera jumps, that finds 35 of 55 jumps instead of 14. On two tracks that were not
  used to set the limits it is 5 of 15 instead of 3. A missed jump shows one torn frame for 8 ms.
  Counted on an ARM computer. The same pictures give slightly different counts on another one: on
  an emulated x86 computer it is 32 of 55 instead of 13.
- Known weak spot: in the fastest turns, HUD parts over a moving background can tear. In the
  clip above, the thin rings of the touch controls break up in some generated frames.
- The 12 seconds in that clip score 29.5 dB, so they are easier than the whole recording.
- One recording per game. The full recordings are not in this repo, and the art of Dead Trigger 2
  and BGMI belongs to their studios.
- MidFrame never opened, captured or ran over BGMI. Only a recording made with the phone's own
  recorder was scored, on a computer. This project is not affiliated with its publisher.
- Measured with `bench/gameplay.py recording.mp4`, with `--start 10.077` for Dead Trigger 2 and
  `--start 6 --end 38.5` for the Third Person Shooter Demo and `--start 6 --end 48.5` for BGMI. The
  rest of those two files shows the recorder's timer and the phone's own menus.

How the Third Person Shooter Demo ran on the phone: 3D at 60% of the screen resolution, glow on,
shadows and baked lighting off. The scored part has 59.1 new pictures per second, and no second
has fewer than 55.

In the app's player the Dead Trigger 2 recording, engine at 1600x720, showed 58.0 and 58.5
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

These are 16:9 sizes, so 720 means 1280x720. A 1600x720 video has 25% more pixels and took 4.0 ms
(one run).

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

## Inside a game

The test game in `android/testgame` is a small 3D town in first person that draws 60 fps and has MidFrame
built in, with a button to switch it on and off. It gives MidFrame its own textures, so there is no capture
and no overlay. Here the iQOO Neo 7 does keep its screen at 120 Hz. The game draws 1600x720, 60 seconds each:

| | MidFrame on | Off |
|---|---|---|
| Generated frames on the screen | **59.5 per second** | 0 |
| Game frames on the screen | 59.5 per second | 59.6 per second |
| GPU time of MidFrame per generated frame, median | 10.4 ms | none |
| Start of a game frame to the screen, median | 40.6 ms | 23.9 ms |

In 10 minutes on battery no second had fewer than 57 generated frames, nothing stalled, and the battery
stayed at 29 C.

MidFrame gets the scene without the HUD, and the game draws the HUD over every picture afterwards. The same
generated frame with the HUD in the picture (top) and drawn afterwards (bottom), enlarged:

![Aim button, FPS box and map in a generated frame, before and after](docs/in_game_hud.png)

The clean HUD only works when MidFrame is built into the game: only the game has its picture without the HUD.

The earlier flat test scene froze for 7.6 seconds in a 10 minute run, and the cause is not known. It did not happen
again in a 2 hour run, but that does not prove that it is fixed. The town is a light scene. A heavy game
leaves the GPU less time. All numbers and what did not work:
[docs/IN_GAME.md](docs/IN_GAME.md).

## Live mode: no-go on the test phone

Live mode would show generated frames on top of a running game. A test without generated
frames stopped it: while a 60 fps game runs, the iQOO Neo 7 keeps its screen at 60 Hz, and
nothing tried changed that. So there is no refresh left to show a generated frame, and live
mode was not built. The [game window](#game-window) gets around that by turning it around. All numbers, and how to check another phone: [docs/LIVE_MODE.md](docs/LIVE_MODE.md).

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
   scene cut and a real frame is shown instead of a guess. Fewer are enough if the
   brightness of the whole picture changes too, down to 15%, or if the pair before was calm, 23%.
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
python3 bench/compare.py compare.png       # docs/compare.png
python3 bench/gameplay.py recording.mp4    # score a 60 fps game recording, 30 to 60 fps
python3 bench/middle.py recording.mp4 pairs.csv    # where the hidden frames sit, needs gameplay.py --csv pairs.csv
python3 bench/clip.py recording.mp4 out.mp4 --start 5    # slow motion, 60 against 120 fps
python3 bench/clip.py on.mp4 out.mp4 --off off.mp4 --shift 0.373 --start 17    # the same from two 120 Hz recordings of a phone
```

### Android app

Needs JDK 17 and the Android SDK (platform 35, NDK 28.2, CMake 3.22.1). Phones need
Android 10, a 64-bit ARM chip and OpenGL ES 3.1.

```
cd android
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The game window is a separate build, `./gradlew assembleGamewindow`, for Android 14 or newer.

The app and the town game ask for no permissions. They have no accessibility service, no screen capture
and no foreground service, and `python3 android/check_apk.py <apk>` checks that in the built file. The game window
asks for one, to talk to Shizuku, and `--gamewindow` checks that there is no other.
The app uses the shaders in `engine/shaders` directly.
Reports are also saved to `Android/data/com.midframe.app/files/report.txt`, because
some phones hide app logs. The test screens can be started from a computer:

```
adb shell am start -n com.midframe.app/.SelfTestActivity
adb shell am start -n com.midframe.app/.BenchmarkActivity -d file:///path/on/phone.mp4
```

The video has to be in `Android/data/com.midframe.app/files`, where the app may read it.

Without a release key the build is signed with your own debug key, which is fine for your own
phone. Such a build cannot update the APK from the Releases page, uninstall that one first.
`android/release.sh <key file>` makes the signed ones, the app, the town game and the game window. It asks for the password
and saves it nowhere.

## Fair play

Not for online competitive games. Many ban third-party tools, and the added delay
makes aiming worse, not better. Meant for offline games, emulators and video.

## Credits

### SuperTuxKart

The clip `docs/stk_60_vs_120.mp4` and its preview `docs/stk_preview.webp` show [SuperTuxKart](https://supertuxkart.net) 1.5.
In the picture, by the licence files that come with the game:

- Track "Gran Paradiso Island": copyright 2015 Jean-Manuel Clémençon, [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/)
- Kart "Pepper": copyright 2020 ZAQraven, [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). The character is by
  David Revoy, [Pepper&Carrot](https://www.peppercarrot.com)
- Steering wheel and touch buttons: copyright 2017 Néd J. Édoire, CC BY-SA 4.0
- Flag next to the lap: Alina Oleynik, [CC BY 3.0](https://creativecommons.org/licenses/by/3.0/)
- Some plants and rocks come from the game's shared library without a licence file of their own. The game
  [accepts only art under free licences](https://supertuxkart.net/Licensing).

The clip and the preview are under CC BY-SA 4.0 too, not under the MIT license. The authors have nothing to do with this
project and do not endorse it.

How it was made: a replay that comes with the game was shown twice in the game window, with MidFrame off and with MidFrame on, offline and
started over USB. The phone's own recorder saved the screen both times, up to 120 pictures per second. While it recorded, MidFrame showed 59.5
generated frames per second. 12 seconds were cut out, put side by side at the same moment of the race, made smaller, slowed to half speed and
labelled. There was no sound. The recorder missed 11 of the 1440 pictures on the right and 6 of the 720 on the left, the picture before stays there.

### Third Person Shooter Demo

The clip `docs/tps_demo_60_vs_120.mp4` and its preview `docs/tps_demo_preview.webp` show the
[Third Person Shooter Demo](https://github.com/godotengine/tps-demo) for the Godot Engine.
Assets copyright (c) 2018 Juan Linietsky, Fernando Miguel Calabró, licensed under
[CC BY 3.0](https://creativecommons.org/licenses/by/3.0/). Many of its original materials were provided
by GameTextures.com. The clip and the preview are under CC BY 3.0 too, not under the MIT license.
The authors have nothing to do with this project and do not endorse it.

What we changed:

- In the game: built for Android in landscape, starts in the level without the menu, visible touch
  controls added (move stick, drag to look, aim, shoot, jump).
- In the graphics: 3D at 60% of the screen resolution, shadows, baked lighting, reflection probes
  and volumetric fog off, ambient light three times as strong to make up for it, simpler models in the
  distance, lights fade out after 22 m, nothing drawn beyond 120 m. Glow is still on.
- In the clip: 12 seconds cut out of a phone recording, sound removed, slowed to half speed, shown
  twice side by side, with frames generated by MidFrame on the right and labels on top.

## License

MIT, see [LICENSE](LICENSE), for everything except the clips of SuperTuxKart and of the shooter demo and their previews, see [Credits](#credits).
The game window contains the [Shizuku API](https://github.com/RikkaApps/Shizuku-API), copyright (c) 2021 RikkaW, MIT License too. Its notice is in
[licences.txt](android/app/src/gamewindow/res/raw/licences.txt) and on the app's start screen.
