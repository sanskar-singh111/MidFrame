# A game behind MidFrame

Live mode failed because the iQOO Neo 7 keeps its screen at 60 Hz while a 60 fps game is in front, see
[LIVE_MODE.md](LIVE_MODE.md). The phone does hold 120 Hz when the app in front shows 120 fps itself. So the
idea is to turn it around: MidFrame is in front, and the game runs on a virtual display behind it.

**This is a test over USB, not a feature.** A helper started from a computer makes the virtual display. Where it stands:

| Step | Result |
|---|---|
| First question: 120 Hz on the screen and 60 fps in the game? | **Yes** |
| 1. The volume button or a message drops the screen to 60 Hz | **Solved**, 0 s below 120 Hz in 60 seconds |
| 2. The game draws straight into MidFrame, with generated frames | **59.2 generated frames per second**, 39.9 ms of added delay |
| 3. Pass touches on to the game, also two fingers | **Works, also with real fingers**, 0.4 ms later than without MidFrame |
| 4. A heavy game | **Not in real play**: 59.05 generated frames per second on a fixed route with lower graphics, 58.12 over 10 minutes, but 52.79 played by hand. Good for games that need up to 10 ms of GPU time per frame |
| A game from the Play Store | **SuperTuxKart: 58.32 generated frames per second**, 17.4 ms later than the game alone |
| The delay in the game's own queue | **Solved**, 24.7 instead of 51.1 ms added in a game without a frame limiter |
| The screen gets stuck at 60 Hz | **MidFrame gets it back**, 0.24 s after a forced drop. 0 bad starts of 100 |
| 5. Without a computer | not started |

Steps 1 to 4 below were measured with a virtual display of 60 Hz and 20 ms of time per picture. That has changed since, see
[The delay](#the-delay).

## First question: 120 Hz and 60 fps at the same time

The app's player stood in for MidFrame and played an ordinary video at 120 fps, 60 seconds each.

iQOO Neo 7, Android 16. scrcpy 5.2 made a virtual display of 1600x720 and recorded it. The "MidFrame test
game" drew 60 fps on it. The phone was offline in the last run, online in the other two.

| | No touches | Swipes on the phone's screen | Swipes there and in the game |
|---|---|---|---|
| Phone's screen, 20 looks | always 120 Hz | always 120 Hz | always 120 Hz |
| Refresh rate switches | 0 | 0 | 0 |
| **Different game frames per second**, goal 57 | **59.60** | **59.58** | **59.53** |
| Slowest second | 59 | 59 | 59 |
| Player, different pictures per second | 118.97 | 119.17 | 119.07 |
| Player, slowest second | 111 | 117 | 118 |
| Swipes sent, and seen by the game | none | 63, 0 | 64, 62 |

- The game draws its frame number as blocks. They were read back from the recording of the virtual display, so
  a frame counts only if it really arrived there, and only once.
- The swipes were sent over USB, about one per second. Two of the 64 were outside the measured 60 seconds.
- The added delay was not measured.

## Step 1: what drops the screen to 60 Hz, and what stops it

**The cause.** The first touch in the game moves the phone's focus from the player to the game's display. That
alone changes nothing. But at the next event of the system, a press of the volume button or a message, the phone
goes by the app in focus, which is now a 60 fps game, and sets the screen to 60 Hz. It stays there.

For this a small helper, `android/testgame/shell/Behind.java`, makes the virtual display with the rights of the USB
shell. It logs every change of the focus and of the screen's mode, and sends the swipes. Swipes in the
game all the time, 18 seconds each:

| Without a fix | Focus before and after | Screen |
|---|---|---|
| Volume button, 3 of 3 runs | the game's display | 60 Hz after 0.25 to 0.28 s, until the end |
| A message, 1 of 1 | the game's display | 60 Hz after 0.32 s, until the end |

**Two fixes were tried.** 60 seconds of swipes in the game, 5 presses of the volume button and 5 messages, offline:

| | The display may not take the focus | The player gets the focus back after each swipe |
|---|---|---|
| **Time not at 120 Hz**, goal: back within 2 s | **0.00 s** | 0.21 s, two drops, back after 0.05 and 0.16 s |
| Different game frames per second, slowest second | 59.58, 59 | 59.53, 58 |
| Swipes sent, and seen by the game | 55, 55 | 55, 55 |
| Player, generated frames per second, slowest second | 59.13, 55 | 58.83, 49 |

- Both pass, and the first one is used from here on. It is a flag of the virtual display,
  `STEAL_TOP_FOCUS_DISABLED` together with `OWN_FOCUS`. The focus never left the player, and touches still reach the game.
- The second one leaves a gap: while a finger is down the game has the focus. In a shooter that is nearly always.
- The volume button was pressed with a command, not by hand, and the messages were test notifications.
- **The town game with MidFrame built in is not affected.** It was in front, played with swipes, and the volume button was
  pressed once: 119 Hz in every second before and after.
- Two of the very first runs were spoiled by real messages and by a hand on the volume button. That is how this was found.

## Step 2: the game draws straight into MidFrame

A separate test app, the `gamewindow` build, gives the virtual display a surface of its own. The game draws into it,
MidFrame builds the frame in between and shows both. Nothing is captured, recorded or encoded. The "MidFrame test
game" at 1600x720, 60 seconds each, offline:

| | Swipes, 5 volume presses, 5 messages | No touches |
|---|---|---|
| **Generated frames on the screen**, goal 57 | **59.17 per second**, slowest second 57 | 59.15, slowest second 57 |
| Different game frames on the screen | 59.23 per second, slowest second 56 | 59.33, slowest second 56 |
| Phone's screen | 120 Hz all the time | 120 Hz all the time |
| From the game to the screen, median | 54.9 ms | 54.8 ms |
| **Added delay**, goal under 50 ms | **39.9 ms** | 39.8 ms |
| Added delay against the same game alone | 14.8 ms | 14.7 ms |
| GPU time of the engine per frame, median | 7.4 ms | 7.4 ms |
| Longest gap between two pictures | 34 ms | 42 ms |
| Swipes sent, and seen by the game | 55, 55 | none |

- "From the game to the screen" starts when the game hands its picture over and ends when Android reports it on the screen.
  The delay of the touch screen is not in it. It was not checked on film.
- **Two ways to count the added delay.** The strict one compares with the town game, MidFrame off, at 120 Hz: 15.0 ms from
  the game to the screen. The test game alone needs 40.1 ms, because the phone then runs its screen at 60 Hz and the pictures
  wait in a queue. Somebody who plays that game on this phone would notice the smaller number.
- MidFrame built into the game adds only 16.8 ms, see [IN_GAME.md](IN_GAME.md).
- The test game is light for the GPU. Whether a scene cut was shown as a generated frame was not checked. The HUD is part of the picture
  that MidFrame gets, so it can tear, as described in IN_GAME.md.

What did not work at first:

- **A virtual display at the screen's 120 Hz.** The game's pictures landed on it one refresh early or late, 8 or 26 ms apart
  instead of 17, and some twice. 54.0 to 57.2 generated frames per second in short trials. Now the virtual display asks for 60 Hz.
- **Planning too tight.** With 16 ms from a picture's arrival to its generated frame the delay was 8 to 9 ms shorter, with
  58.8 generated frames per second in 12 seconds. With 20 ms it was 59.3. The longer time is used, a full minute with the shorter
  one was not tried.

## Step 3: passing the touches on

An app may not touch another display, the helper may. So the app hands every finger event of the phone's screen to the helper, which
puts it into the game's display. A separate build of the test game logs every event it gets. One finger and two fingers in turns,
sent by command to the phone's own screen, 60 seconds:

| | Game alone in front | Behind MidFrame |
|---|---|---|
| Fingers down and up, sent and seen by the game | 344, 344 | 350, 350 |
| Of these a second finger | 114 | 116 |
| Order and place | the same | the same |
| From the touch until the game has it, median | 5.7 ms | 6.1 ms |
| 95th percentile, longest | 8.5, 20.0 ms | 10.8, 24.7 ms |

- It takes no frames away: on the same route through the shooter demo 54.37 generated frames per second with
  swipes on the phone's screen, 54.07 with swipes straight into the game. Both on a hot phone, see step 4.
- **Real fingers**, 70 seconds in the test game: 4161 finger events, up to three fingers at once. The game logged 973 downs, ups and cancels, the
  same ones in the same order. Three more came in the last 0.2 seconds, after its log had been read. From the touch until the game
  has it: 8.2 ms median, 13.4 ms at the 95th percentile. There is no run without MidFrame by hand to compare with.
- In the shooter demo by hand 6465 finger events were passed on, 5 ms after the touch in the median.

## Step 4: a heavy game

The Third Person Shooter Demo of the Godot engine, a version with touch controls. It walks its own route through the level, so
that every run shows the same, while swipes turn the camera once a second. Offline, 60 seconds each, in this order:

| | Normal graphics, 1600x720 | Lower graphics, 1600x720 | Normal graphics, 1280x576 |
|---|---|---|---|
| **Generated frames on the screen**, goal 57 | 56.70 per second | **59.05** | **58.90** |
| Slowest second, seconds under 57 | 38, 16 | 55, 1 | 47, 1 |
| Different game frames on the screen, at least | 56.02 | 59.67 | 59.55 |
| GPU time of the game per frame, by its own log | 7.5 ms | 5.0 ms | 6.8 ms |
| GPU time of the engine per frame | 4.4 ms | 4.3 ms | 3.4 ms |
| From the game to the screen | 82.9 ms | 90.5 ms | 89.9 ms |
| **Added delay** against the demo alone, normal graphics | 45.9 ms | 53.5 ms | 53.0 ms |
| Added delay against the light town game at 120 Hz | 67.9 ms | 75.5 ms | 74.9 ms |
| Phone's screen | 120 Hz all the time | 120 Hz all the time | 120 Hz all the time |

GPU times and delays are medians. Lower graphics: 0.5 instead of 0.6 of the resolution for the 3D part, no glow, and
lamps up to 12 m away instead of 22.

**Ten minutes with lower graphics**, the best setting:

| Minute | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| Generated frames per second | 58.80 | 59.12 | 59.05 | 57.95 | 57.77 | 58.45 | 57.37 | 58.18 | 56.92 | 57.65 |
| GPU time of the engine, ms | 4.3 | 4.6 | 4.5 | 5.0 | 5.1 | 5.0 | 5.1 | 5.0 | 5.1 | 5.1 |
| Hottest on the skin sensor, °C | 42.1 | 42.6 | 42.8 | 43.1 | 43.0 | 43.1 | 43.2 | 43.3 | 43.4 | 43.6 |

- 58.12 on average, the slowest second 45, 102 of 600 seconds under 57. No GPU hang, no crash, no GPU error in the phone's log, 120 Hz all the time.
- **Heat is what stops it.** Later, with the skin sensor at 44 °C, the same setting made only 54.07. After cooling
  to 41 °C it made 58.18 again. Over all runs with this setting it held 57 up to about 43 °C. The phone's own limits on
  that sensor are 41, 44 and 46 °C.
- **It depends on what is on the screen.** With one and two fingers in turns that turn the camera hard twice a second and
  walk with the stick, instead of the route: 52.02 with lower graphics. A view of the whole hall costs far more than a wall.
- **Played by hand it misses the goal.** 75 seconds with real fingers and lower graphics: 52.79 generated frames per second, 44 of the 75 seconds at
  57 or more. The first minute made 56.5. In the last 15 seconds the game needed 19 to 20 ms per frame, the phone was at 43 °C, and it fell to 38.
- **Which games it can handle.** All runs at 1600x720 together, second by second, about 1150 seconds. The time is from the moment the game hands a
  picture over until the GPU is done with it, next to the engine:

  | GPU work of the game per frame | Generated frames per second | Seconds with at least 57 |
  |---|---|---|
  | up to 10 ms | 59.0 | 95 to 100% |
  | 10 to 12 ms | 58.3 | 84% |
  | 12 to 14 ms | 55.9 | 55% |
  | 14 to 16 ms | 52.5 | 22% |
  | over 16 ms | 34 to 43 | 0 to 5% |

- **The delay is too long.** The goal of step 2 was under 50 ms. About two finished pictures wait in the demo's own queue
  before MidFrame gets them, median 36 ms, because the demo draws a little more than the 60 per second that its display shows.
- **How it looks.** The demo is blocky already at normal graphics, its 3D part is 960x432 on a screen of 2400x1080. Both changes make it a little
  coarser, and the glow is missing with lower graphics. The clearest fault is the HUD: when the shoot button lights up, the generated
  frame tears it. Judged from single screenshots, not from a film.
- **One start of 29 went wrong.** The screen fell to 60 Hz half a second after the start and stayed there, except for a
  moment after each touch: 42.00 generated frames per second. The phone's log shows no reason. Two more starts of the same kind were fine.
- The phone was charging over USB all the time, which adds heat.
- **Dead Trigger 2** has 216 MB of data on the phone now, but offline it still stops at "Game data download has failed". Not measured.

How the delay is measured without a frame number: the system keeps the time when each picture was handed over and shown on the
virtual display, and that is matched with the arrivals in MidFrame. With the test game, which has numbers, this found the
right picture for 3537 of 3540 arrivals. In the demo 77 of 3445 pictures could not be matched at normal graphics, and 4 with each of the changes.

## A game from the Play Store

SuperTuxKart 1.5, offline, single player, a normal race on the track Hacienda against three others, 1600x720 on the virtual display. The helper
starts the race through the menu, holds the wheel forward with small turns, and presses the rescue button every few seconds. The game
alone got the same touches. It runs on the phone's own screen then, which the phone keeps at 60 Hz. 60 seconds each:

| | Alone, limit 60 | Behind MidFrame, limit 60 | The same, final version, with 5 volume presses and 5 messages |
|---|---|---|---|
| **Generated frames on the screen**, goal 57 | none | **59.02 per second** | **58.32** |
| Slowest second, seconds under 57 | | 52, 3 | 52, 7 |
| Game frames | 59.08 | 58.52 | 58.93 |
| GPU time of the engine per frame | | 5.7 ms | 5.5 ms |
| GPU work of the game per frame | 11.5 ms | 4.2 ms | 7.7 ms |
| From the game to the screen | 22.7 ms | 51.9 ms | 40.6 ms |
| **Added delay**, goal 25 ms | | 28.7 ms | **17.4 ms** |
| Phone's screen | 60 Hz | 120 Hz all the time | 120 Hz all the time |

- It can be played: it starts, races, steers and reacts to every button that was tried.
- **Played by hand**, limit 60, two minutes, 38 to 40 °C on the skin sensor, 5195 finger events: **58.57 generated frames per second**, 59.44 game frames, 120 Hz
  all the time, **20.0 ms of added delay**. The slowest second had 49, and 16 of 120 seconds were under 57. 15 of those 16 fall into the 30 seconds in which MidFrame tried
  its short time per picture, see [The delay](#the-delay). In the other 90 seconds it made 59.45.
- **The real volume button**, in a second round by hand of 40 seconds: five presses, four down and one up. The screen stayed at 120 Hz, the focus stayed with MidFrame, and the
  guard had nothing to do. 57.30 generated frames per second, 19.1 ms of added delay. All 8 seconds under 57 fall into the 10 seconds with the short time, which made 51.50.
  The other 30 seconds made 59.23, also around the presses.
- **So the short time does more harm than good in this game when it is played by hand.** With the longer time it is still under the 25 ms.
- **The frame limit works only with the game's own vsync switched off.** With vsync on it ignores the limit. That was found
  only after the first runs, which are used below as "without a limiter".
- **The HUD.** The phone's screen was recorded for 32 seconds, and all 3800 pictures were searched for damage in the HUD, the worst ones
  looked at by eye. In every generated frame that was looked at, the last digits of the timer are smeared, because they change with every
  picture of the game. Buttons and map stay clean while the kart drives, the edge of the wheel
  gets small tears when a plant rushes past behind it. The worst one is at a jump of the camera, when the rescue bird carries the kart
  away: one generated frame, 8 ms long, is torn all over, with a wrong red ring next to the player icons and a broken map. The next picture is clean.

## The delay

From here on there is one measure: the added delay against the same game alone. Goal: under 25 ms.

**The cause is the game's own queue.** Finished pictures wait there until the virtual display takes them. SuperTuxKart, 60 seconds each,
virtual display at 60 Hz:

| | No limiter | Limit 60 | Limit 59 |
|---|---|---|---|
| Generated frames per second | 59.08 | 59.02 | 58.50 |
| Finished pictures wait, until the virtual display shows them | 53.9 ms | 17.8 ms | 13.2 ms |
| From the game to the screen | 91.0 ms | 51.9 ms | 47.2 ms |
| Added delay | 51.1 ms | 28.7 ms | 24.0 ms |

The delay of "no limiter" is compared with the game alone without a limiter, 39.9 ms, the other two with the game alone at limit 60, 22.7 ms.

**The fix for games without a limiter.** Android lets a game keep more finished pictures in its queue when the screen runs at
120 Hz than at 60, and MidFrame keeps the screen at 120. So the helper makes a place for the game on the virtual display that is held at exactly 60 Hz.
Android then treats only the game as a 60 Hz app. No setting of the phone is changed, and the place goes away with the helper. The virtual display itself now runs at the screen's
rate, because two brakes of 60 Hz that do not line up cost pictures: 43 per second instead of 59 in a short try.

The time from a picture's arrival to its generated frame is now 13 instead of 20 ms, which takes one refresh off, and MidFrame's GPU work goes before the
game's. That lowered the slow cases of the engine (95th percentile) from 8.5 to 6.1 ms.

**The short time costs a few frames.** The system collects a generated frame about 5.5 ms after the game's picture arrives, and sometimes MidFrame needs a little
longer. With the short time all the time the test game made 57.50 generated frames per second, and only 56.32 on a warm phone with volume presses and messages. So MidFrame counts
the lost frames. If more than 4% are lost in ten seconds, every picture gets one refresh more, and later the short time is tried again.

The final version, 60 seconds each, with swipes, the phone at 39 to 40 °C on the skin sensor:

| | SuperTuxKart, no limiter | SuperTuxKart, limit 60, with events | Test game, with events |
|---|---|---|---|
| **Added delay**, goal under 25 ms | **24.7 ms** | **17.4 ms** | **6.6 ms** |
| **Generated frames per second**, goal 57 | **58.00** | **58.32** | **58.88** |
| Slowest second, seconds under 57 | 50, 6 | 52, 7 | 50, 5 |
| From the game to the screen | 64.6 ms | 40.6 ms | 46.7 ms |
| Gaps longer than one refresh | 63 | 54 | 61 |
| Phone's screen | 120 Hz all the time | 120 Hz all the time | 120 Hz all the time |

- **The first one is close to the goal.** On a cooler phone, at 36 °C and with the short time throughout, it was 19.1 ms with 58.05 generated frames per second.
- Before, with 20 ms and the old queue, SuperTuxKart without a limiter had 3 gaps in 60 seconds. The shorter delay is paid for with about one gap a second.
- The test game alone is slow because its pictures wait in a queue at 60 Hz. That is why MidFrame adds so little there.
- The generated frames were also counted in the system's own list of what was on the screen, not only in the app. Both agree, apart from one frame.
- The shooter demo was not measured again.

What did not help, in tries of 15 seconds: Android's frame rate setting for games (`cmd game set --fps 60`), because 60 fits twice into 120 and Android then picks 120. The system's
list of apps that stay at 60 Hz, which is not used on a virtual display. Keeping MidFrame's thread on the fast cores. A processor hint, which this phone does not have.

## Stuck at 60 Hz

In 1 of 29 earlier starts the screen fell to 60 Hz 0.6 s after the start and stayed there. Now MidFrame measures the rate itself. When it is too low for 0.1 to 0.2 seconds, it asks for
120 Hz again, and the helper gives the focus back to it, every 0.4 seconds until the screen is fast.

- **Forced drop.** The display was allowed to take the focus, then came one touch and one volume press, as in step 1. Without the guard the screen went to 60 Hz 0.6 s
  after the start, before the first touch, and stayed there. With it the screen was back **0.24 s** after the drop that followed the volume press.
- Asking for 120 Hz was not enough by itself, giving back the focus was.
- **100 short starts**, SuperTuxKart and the shooter demo in turns, 5 seconds each: **0 bad**. Bad means below 120 Hz for more than 2 seconds in a row, or at the
  end. The longest time below 120 Hz was 0.22 s. In 3 of the 100 the old fault began, a drop 0.60 to 0.63 s after the start, and the guard ended it within 0.10 s.
  This was measured just before the last change to the timing, the guard is the same.
- Nearly every start is below 120 Hz for its first 0.1 to 0.2 seconds, while the phone still switches.
- Why the old start went wrong is still not known. The focus had stayed with MidFrame in that run.

## Real games, offline

These runs are from the first question, with the player in front and scrcpy's display. Same setup, Wi-Fi and mobile data off. "Pictures" is what the system counted for the game, not checked for
being different. SuperTuxKart was not on the phone.

| | Pictures of the game per second | Player, generated frames per second | Phone's screen |
|---|---|---|---|
| Dead Trigger 2, 10 s without touches | 59.0 | 59.1 | 120 Hz |
| Dead Trigger 2, 45 s with swipes | 59.5 | 59.0 | 120 Hz |
| Third Person Shooter Demo, 15 s without touches | 56.9 | **39.0** | 120 Hz |
| Third Person Shooter Demo, 28 s with swipes | 64.3 | **52.8** | 120 Hz |

- **Dead Trigger 2** starts, draws and reacts to a tap. But offline it only gets to its first screen, "Game data
  download has failed", with one button. Its own log shows that both taps pressed that button. Nothing could be seen, because
  the same message comes back at once. Its 3D part was not reached.
- **The Third Person Shooter Demo** draws its 3D scene, and the swipes turn the camera.
- **A heavy game takes the GPU away from the player.** With the demo the player made only 39 to 53 generated frames per
  second instead of 59. The demo has no limit of 60 fps, so it takes what it can get. Step 4 is the same demo
  on a virtual display of 60 Hz.

## Try it

```
brew install scrcpy
adb shell cp <a 60 fps video on the phone> /sdcard/Android/data/com.midframe.app/files/gate.mp4
python3 android/testgame/behind.py quiet
python3 android/testgame/behind.py swipe
python3 android/testgame/focus.py plain --at 8:volume --seconds 18     the drop
python3 android/testgame/focus.py keepfocus --gate                     the fix, 5 volume presses, 5 messages
```

Step 2 needs its own app, which installs next to the normal one. It has no icon and only the USB shell can start it:

```
cd android && ./gradlew :app:assembleGamewindow && cd ..
adb install -r android/app/build/outputs/apk/gamewindow/app-gamewindow.apk
python3 android/testgame/window.py alone
python3 android/testgame/window.py on --events
```

Step 3 needs the build of the test game that logs every finger. It installs next to the normal one:

```
cd android && ./gradlew :testgame:assembleFingers && cd ..
adb install -r android/testgame/build/outputs/apk/fingers/testgame-fingers.apk
python3 android/testgame/touch.py alone
python3 android/testgame/touch.py on
python3 android/testgame/touch.py hand            with real fingers
```

Step 4 needs the shooter demo with touch controls, which is not part of this repository:

```
python3 android/testgame/window.py alone --game tps
python3 android/testgame/window.py on --game tps [--low | --size 1280x576] [--seconds 600]
```

SuperTuxKart from the Play Store, with touch controls switched on in its settings:

```
python3 android/testgame/window.py alone --game stk
python3 android/testgame/window.py on --game stk
python3 android/testgame/window.py on --game stk --hand          with real fingers
```

The screen at 60 Hz, forced, and many short starts, SuperTuxKart and the shooter demo in turns:

```
python3 android/testgame/starts.py force [--off]
python3 android/testgame/starts.py starts 100
```

Turn off Wi-Fi and mobile data first, and leave the phone alone.
