# MidFrame inside a game

The test game in `android/testgame` draws 60 frames per second into its own textures. MidFrame
reads them, builds the frames in between, and the game shows both in turn. Nothing is captured,
there is no overlay and no accessibility service, and the app asks for no permission.

The icon "MidFrame in a game" shows a small town in first person: ground, buildings, moving targets, and
a HUD with crosshair, ammo, map, move stick and drag to look. All of it is drawn by the code in
`android/testgame/src/main/cpp`, there are no picture files. While nobody touches it, the camera follows
a fixed route of exactly 60 seconds, so every measured minute shows the same things. The number on the
screen counts the different pictures that Android reported as shown in the last second.

All numbers are from one phone, the iQOO Neo 7 (Mali-G610 MC6, Android 16). The game draws
1600x720 and the picture is enlarged to the 2400x1080 screen. "On the screen" means that Android
reported a display time for the frame, not that it was only drawn.

## First question: does the screen stay at 120 Hz?

Yes. The game alone, without MidFrame, drew a different frame for every refresh, 60 seconds each:

| | Without touches | A swipe about every second |
|---|---|---|
| Different frames on the screen | 119.0 per second | 119.1 per second |
| Slowest second | 118 | 119 |
| Frames never shown | 0 | 0 |
| Screen mode, 20 looks | always 120 Hz | always 120 Hz |

The phone's own frame counter agrees, with no change of the refresh rate. The swipes were sent over
USB, not made by a finger. The game draws into the activity's own window and asks for 120 Hz, like
the app's player.

## MidFrame gets the picture before the HUD

The game gives MidFrame only the 3D scene with the gun. It draws the HUD afterwards, on top of every
picture, real or generated, and in the same way with MidFrame off.

At first the HUD was part of the picture that MidFrame read. It stands still while the scene moves behind
it, and that went wrong in generated frames. This is the same generated frame, 26.7 seconds into the
route, three times enlarged. Top: HUD in the picture. Bottom: HUD drawn afterwards.

![Aim button, FPS box and map in a generated frame, before and after](in_game_hud.png)

35 generated frames from the whole route, compared with the picture the game itself draws for that moment:

| | Clearly wrong pixels, before | After | PSNR, before | After |
|---|---|---|---|---|
| Aim button | 0.97% | **0.03%** | 29.6 dB | 40.3 dB |
| FPS box | 0.52% | **0.15%** | 31.8 dB | 34.9 dB |
| Map | 0.64% | **0.04%** | 32.2 dB | 43.8 dB |
| Outside the HUD | 0.39% | **0.32%** | 33.8 dB | 34.5 dB |

- Clearly wrong means more than 40 of 255 steps off in one colour. 33 of the 35 frames came closer to the
  real picture, the other two are 0.2 dB further away.
- What is left behind the panels comes from the scene: thin things like lamp posts and distant road lines
  can get speckled edges in generated frames.
- For this comparison a copy of the game ran with fixed time steps and saved its pictures. That code is
  not in the repo and was not in the version measured below.
- **This only works when MidFrame is built into the game.** Only the game has its picture without the HUD.
  An app that works on another game's screen, or a recording, gets the finished picture with the HUD in it
  and has to guess what belongs to it. That is what `hud.comp` in the engine does, and it cannot get
  everything right.

## 60 seconds with MidFrame on and off

| | On | Off |
|---|---|---|
| Generated frames on the screen, goal 57 | **59.5 per second**, slowest second 57 | 0 |
| Game frames on the screen | 59.5 per second | 59.6 per second |
| GPU time of MidFrame per generated frame | 10.4 ms median, 11.5 ms 95th percentile | none |
| Start of a game frame to the screen, median | 40.6 ms | 23.9 ms |
| Screen mode, 20 looks | always 120 Hz | always 120 Hz |
| Stalls longer than 500 ms | none | none |

- **Added delay: 16.8 ms**, two refreshes. One refresh, 8.3 ms, is the least it can be, because a real
  frame has to wait while the generated one is shown. This is the difference between display times and
  does not contain the delay of the touch screen. The delay was not checked on film.
- This run had one gap of 42 ms between two pictures. A second run with MidFrame on had none, with
  59.5 generated frames per second again.
- The GPU was most likely not at full speed. The benchmark took 4.0 ms at this size, see the README.
- The timers also gave about 1.3 ms for the game's own 3D scene and 1.4 ms for putting two pictures with
  their HUD on the screen. These two jump around too much to rely on. The town is a light scene, a heavy
  game leaves the GPU less time.
- No frame was taken for a scene cut.

## Ten minutes on battery

MidFrame on the whole time, cable out, ten rounds of the route (`in_game_town_10min.csv`, one row per second):

| | First minute | Last minute |
|---|---|---|
| Generated frames on the screen | 59.6 per second | 59.6 per second |
| GPU time of MidFrame, median | 10.4 ms | 10.4 ms |
| Start of a game frame to the screen, median | 40.6 ms | 40.6 ms |

- The slowest of the 600 seconds showed 57 generated frames. The longest gap between two pictures was 25 ms.
- **Stalls:** none. The game writes every stall of more than 500 ms to `stalls.csv` with its time and shows
  it on the screen. That was tested with stalls made on purpose (`--ei hang 1500`).
- **Heat:** the battery went from 29.1 to 29.2 C, and the phone never reported a raised thermal status.
- **Battery:** 100% to 99%. The phone's charge counter fell by 27 mAh. In the same run with the first scene
  it fell by 63 mAh, so just after charging it is not a number to rely on.
- How much of that is MidFrame is not known. That needs the same run with MidFrame off, from a lower charge.

The first scene, flat with moving squares, gave nearly the same: 59.5 generated frames per second in 60
seconds and over 10 minutes (`in_game_10min.csv`), 11.1 ms GPU median and 16.8 ms of added delay.

## Two hours over USB

This run looked for the GPU hang that is described below. MidFrame on the whole time, screen at 14%
brightness, nobody touched the phone (`in_game_town_2h.csv`, one row per second):

| | First 10 minutes | Last 10 minutes |
|---|---|---|
| Generated frames on the screen | 59.57 per second | 59.53 per second |
| Game frames on the screen | 59.58 per second | 59.55 per second |
| GPU time of MidFrame, median | 10.4 ms | 10.4 ms |
| Start of a game frame to the screen, median | 40.7 ms | 40.6 ms |

- **Hangs: none.** The game logged no stall of more than 500 ms, the longest gap between two pictures was
  34 ms, and the game never had to be started again. The phone's log has no GPU fault in these two hours.
- **This does not prove that the hang is fixed.** Its cause is still unknown, so there is no known
  fix. If it came at random, once every 40 minutes on average, a run of two hours would still miss it
  about one time in 20. A rarer hang would be missed more often.
- 6 of the 7200 seconds showed fewer than 57 generated frames, the slowest 55. They all came within 9
  seconds, after 28 minutes, while the phone was starting and closing other apps in the background.
- **Heat:** the battery went from 33.1 to 34.8 C, 35.1 C at most, while it was charging. The phone never
  reported a raised thermal status.
- The cable was in and the battery charged from 19% to 78%, so this says nothing about battery use.

## Real fingers

For the film at the top of the README, the MidFrame button was pressed with a real finger, on and off. The
clip shows it being switched on. All other touches so far were sent over USB, and the numbers on this page
come from the fixed route. **Play with real fingers is still not measured.**

The film also checks the result from outside the phone. It was made at 240 fps with a second phone. With
MidFrame off the picture changes 60 times per second, about every 4th filmed frame. With MidFrame on it
changes 120 times per second, about every 2nd filmed frame.

## What did not work

- **The HUD in the picture that MidFrame reads.** See above.
- **Fine, even ribs on the containers.** They all look alike from one frame to the next, and in generated
  frames they wobbled. The containers now have fewer and wider ribs. A real game cannot always do that.
- **A second thread for the screen.** Swapping waits, so a thread with its own OpenGL context did only
  that. It showed 59.4 generated frames per second in 60 seconds. But in a 10 minute run on battery the
  GPU hung after 225 seconds, for 7.6 seconds, and until the end only about 52 generated frames per
  second were shown. The battery stayed at 32 C, so it was not heat. The hang did not come back in 5
  minutes over USB, nor in 4.8 minutes with the battery reported as unplugged. Now there is one thread
  and one context, and in 10 minutes over USB and 10 on battery there was no hang. But a similar hang
  later happened once in a test build of the app's player, which has no second thread. So the second
  thread is no longer the likely cause. It did not come back in two hours over USB, which does not prove
  that it is fixed. **The cause is unknown**, see the roadmap.
- **Swapping the game's frame at the end of the same game frame.** That adds only 8.5 ms of delay, but
  the swap waits for the GPU, and then the next frame starts late. 57.4 and 57.8 generated frames per
  second in 60 seconds, and down to 54 for minutes at a time, when the phone ran its GPU a step slower.
  Now the swap comes after the next frame's work was given to the GPU.
- **Asking the GPU timers after every frame if the clock changed** (`GL_GPU_DISJOINT_EXT`). That
  question waits until the GPU is idle. It held up the game for 5 to 10 ms per frame. Reading the times
  themselves takes 0.03 ms. The test game now asks only when it is closed.
- **Short trials.** The first 25 seconds after the start can be faster than what follows. One change
  gave 59.2 generated frames per second in 25 seconds, but only 57.4 in the full 60.

## Try it

```
cd android
./gradlew :testgame:assembleRelease
adb install -r testgame/build/outputs/apk/release/testgame-release.apk
```

It installs two icons. "MidFrame in a game" is the town, with a button that switches MidFrame on and off.
Touch it to play, 5 seconds after the last touch the route goes on. "MidFrame test game" is the flat 60 fps
scene for the live test. The numbers above come from:

```
python3 android/testgame/measure.py gate            120 different frames per second
python3 android/testgame/measure.py gate --swipe
python3 android/testgame/measure.py on
python3 android/testgame/measure.py off
python3 android/testgame/measure.py long            10 minutes, starts when the cable is pulled
python3 android/testgame/measure.py long --fetch    its numbers, once the cable is back in
python3 android/testgame/measure.py long --minutes 120      two hours over USB, with the phone's log
```
