# MidFrame inside a game

The test game in `android/testgame` draws 60 frames per second into its own textures. MidFrame
reads them, builds the frames in between, and the game shows both in turn. Nothing is captured,
there is no overlay and no accessibility service, and the app asks for no permission.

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

## 60 seconds with MidFrame on and off

| | On | Off |
|---|---|---|
| Generated frames on the screen, goal 57 | **59.5 per second**, slowest second 57 | 0 |
| Game frames on the screen | 59.5 per second | 59.5 per second |
| GPU time of MidFrame per generated frame | 11.1 ms median, 12.1 ms 95th percentile | none |
| Start of a game frame to the screen, median | 40.6 ms | 23.9 ms |
| Screen mode, 20 looks | always 120 Hz | always 120 Hz |

- **Added delay: 16.8 ms**, two refreshes. One refresh, 8.3 ms, is the least it can be, because a real
  frame has to wait while the generated one is shown. This is the difference between display times and
  does not contain the delay of the touch screen. Nothing was filmed.
- The GPU was most likely not at full speed. The benchmark took 4.0 ms at this size, see the README.
- The timers also gave about 0.7 ms for the game's own drawing and 1.0 ms for putting pictures on the
  screen, but these two jump around too much to rely on.
- The edges of the small moving squares are a little ragged in generated frames.
- No frame was taken for a scene cut.

## Ten minutes on battery

MidFrame on the whole time, cable out, one run (`in_game_10min.csv`, one row per second):

| | First minute | Last minute |
|---|---|---|
| Generated frames on the screen | 59.6 per second | 59.5 per second |
| GPU time of MidFrame, median | 11.1 ms | 11.0 ms |
| Start of a game frame to the screen, median | 40.6 ms | 40.7 ms |

- The slowest of the 600 seconds showed 58 generated frames.
- **Heat:** the battery went from 33.0 to 32.4 C, and the phone never reported a raised thermal status.
  It had just been charged, which may be why it started warmer.
- **Battery:** 100% to 99%. The phone's charge counter fell by 63 mAh, from 1712 to 1649, which is 3.7%.
  Phones often stay at 100% for a while, so the counter is the better hint.
- How much of that is MidFrame is not known. That needs the same run with MidFrame off.

## What did not work

- **A second thread for the screen.** Swapping waits, so a thread with its own OpenGL context did only
  that. It showed 59.4 generated frames per second in 60 seconds. But in a 10 minute run on battery the
  GPU hung after 225 seconds, for 7.6 seconds, and until the end only about 52 generated frames per
  second were shown. The battery stayed at 32 C, so it was not heat. The hang did not come back in 5
  minutes over USB, nor in 4.8 minutes with the battery reported as unplugged. Now there is one thread
  and one context, and in 10 minutes over USB and 10 on battery there was no hang. But a similar hang
  later happened once in a test build of the app's player, which has no second thread. So the second
  thread is no longer the likely cause. **The cause is unknown**, see the roadmap.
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

It installs two icons. "MidFrame in a game" has a button that switches MidFrame on and off. "MidFrame
test game" is the plain 60 fps scene for the live test. The numbers above come from:

```
python3 android/testgame/measure.py gate            120 different frames per second
python3 android/testgame/measure.py gate --swipe
python3 android/testgame/measure.py on
python3 android/testgame/measure.py off
python3 android/testgame/measure.py long            10 minutes, starts when the cable is pulled
python3 android/testgame/measure.py long --fetch    its numbers, once the cable is back in
```
