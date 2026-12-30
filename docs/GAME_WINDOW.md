# A game behind MidFrame

Live mode failed because the iQOO Neo 7 keeps its screen at 60 Hz while a 60 fps game is in front, see
[LIVE_MODE.md](LIVE_MODE.md). The phone does hold 120 Hz when the app in front shows 120 fps itself. So the
idea is to turn it around: MidFrame is in front, and the game runs on a virtual display behind it.

**From v1.2 on it is an app of its own**, "MidFrame game window", for light and medium offline games. How to install it: [README](../README.md#game-window).
A helper with the rights of the USB shell makes the virtual display. Shizuku starts it, or a computer for the tests. The table was measured on an iQOO Neo 7. On a second phone, a OnePlus,
[SuperTuxKart's picture is broken](#a-second-phone-black-areas-and-not-from-midframe) as long as the game is set to Vulkan, and v1.2 is
[stuck at 60 Hz](#the-same-phone-holds-the-window-at-60-hz-fixed-in-v121). Where it stands:

| Step | Result |
|---|---|
| First question: 120 Hz on the screen and 60 fps in the game? | **Yes** |
| 1. The volume button or a message drops the screen to 60 Hz | **Solved**, 0 s below 120 Hz in 60 seconds |
| 2. The game draws straight into MidFrame, with generated frames | **59.2 generated frames per second**, 39.9 ms of added delay |
| 3. Pass touches on to the game, also two fingers | **Works, also with real fingers**, 0.4 ms later than without MidFrame |
| 4. A heavy game | **Not in real play**: 59.05 generated frames per second on a fixed route with lower graphics, 58.12 over 10 minutes, but 52.79 played by hand. Good for games that need up to 10 ms of GPU time per frame |
| A game from the Play Store | **SuperTuxKart: 59.25 generated frames per second**, 23.7 ms later than the game alone. 59.41 over 10 minutes, no GPU hang |
| The delay in the game's own queue | **Goal of 25 ms met with a frame limiter**, 23.7 ms. **Missed without one**: 25.7 ms, it was 51.1 |
| The screen gets stuck at 60 Hz | **MidFrame gets it back**, 0.24 s after a forced drop. 0 bad starts of 100 |
| 5. Without a computer | **MidFrame starts the game itself, with Shizuku, as fast as over USB**: 59.00 to 59.47 generated frames per second. It survives the home button and the lock. [From a restart of the phone to a race without a computer](#5c-without-the-cable-passed) in 4 minutes and 5 seconds, then 59.28 over 10 minutes by hand on battery |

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

- **That torn frame is a missed scene cut.** 25.1% of the blocks of that pair were lost, and the engine shows a real frame only over 29.5%. Of the
  four jumps in that recording one was caught. The engine now finds this one, and 35 of 55 such jumps instead of 14, see
  [ROADMAP.md](ROADMAP.md). The frame rates and delays on this page were measured before that change.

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
longer. With the short time all the time the test game made 57.50 generated frames per second, and only 56.32 on a warm phone with volume presses and messages. So for a while MidFrame
counted the lost frames and switched between the short time and one refresh more. The switching version, 60 seconds each, with swipes, the phone at 39 to 40 °C on the skin sensor:

| | SuperTuxKart, no limiter | SuperTuxKart, limit 60, with events | Test game, with events |
|---|---|---|---|
| **Added delay**, goal under 25 ms | **24.7 ms** | **17.4 ms** | **6.6 ms** |
| **Generated frames per second**, goal 57 | **58.00** | **58.32** | **58.88** |
| Slowest second, seconds under 57 | 50, 6 | 52, 7 | 50, 5 |
| From the game to the screen | 64.6 ms | 40.6 ms | 46.7 ms |
| Gaps longer than one refresh | 63 | 54 | 61 |
| Phone's screen | 120 Hz all the time | 120 Hz all the time | 120 Hz all the time |

- On a cooler phone, at 36 °C and with the short time throughout, the first one was 19.1 ms with 58.05 generated frames per second.
- Before, with 20 ms and the old queue, SuperTuxKart without a limiter had 3 gaps in 60 seconds. The short time was paid for with about one gap a second.
- The test game alone is slow because its pictures wait in a queue at 60 Hz. That is why MidFrame adds so little there.
- The generated frames were also counted in the system's own list of what was on the screen, not only in the app. Both agree, apart from one frame.
- The shooter demo was not measured again.

**The longer time is the default now.** Played by hand, the short time put 23 of 40 seconds under 57, the longer one 1 of 120. So the switching is gone, and every
picture gets 21 ms from its arrival to its generated frame. The same three cases again, at 35 to 37 °C:

| | SuperTuxKart, no limiter | SuperTuxKart, limit 60, with events | Test game, with events |
|---|---|---|---|
| **Added delay**, goal under 25 ms | **25.7 ms, missed** | **23.7 ms** | **6.9 ms** |
| **Generated frames per second**, goal 57 | **59.02** | **59.25** | **59.48** |
| Slowest second, seconds under 57 | 58, 0 | 56, 1 | 58, 0 |
| GPU time of the engine / the game | 5.5 / 6.7 ms | 5.5 / 6.2 ms | 7.3 / 8.8 ms |
| From the game to the screen | 65.6 ms | 46.8 ms | 46.9 ms |
| Gaps longer than one refresh | 1 | 3 | 3 |
| Phone's screen | 120 Hz all the time | 120 Hz all the time | 120 Hz all the time |

- **A game without a frame limiter misses the goal**, by 0.7 ms. With a limiter it is met, with 1.3 ms to spare.
- In return the picture is smoother: 1 to 3 gaps a minute instead of 54 to 63.

**10 minutes of SuperTuxKart**, limit 60, with swipes, the phone charging over the cable. The high priority of MidFrame's GPU work was new, and the GPU hang of
[an earlier version](ROADMAP.md) was never explained, so the phone's log was watched for it:

| Minute | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 | 9 | 10 |
|---|---|---|---|---|---|---|---|---|---|---|
| Generated frames per second | 59.47 | 59.43 | 59.43 | 59.38 | 59.40 | 59.40 | 59.42 | 59.37 | 59.43 | 59.38 |
| Skin sensor, °C | 38.2 | 38.7 | 39.2 | 39.6 | 40.0 | 40.4 | 40.7 | 40.8 | 41.0 | 41.3 |

- **No GPU hang**, no GPU error and no crash in the log. The kernel's own log can't be read without root. Ten minutes do not prove that the hang is gone.
- 59.41 generated frames per second over all, the slowest second had 55, and 5 of 600 seconds were under 57. 22.6 ms of added delay, 120 Hz all the time.
- 30 gaps, the longest 59 ms. The engine took 5.5 ms per frame, the GPU reached 62 °C, the battery 37 °C.
- The temperature was still rising slowly at the end.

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

## A second phone: black areas, and not from MidFrame

A OnePlus Nord CE4 (Snapdragon 7 Gen 3, Adreno 720, Android 16). v1.2, Shizuku, the display and SuperTuxKart all start. But most pictures show only a square
of about 500x500 pixels at the bottom left, and the rest is black. MidFrame's own log can't see that, it counts pictures that are handed over, not what is in them.
So [black.py](../android/testgame/black.py) records the phone's screen and counts the pictures of which at least 5% are black.

**The cause is the graphics driver inside SuperTuxKart.** SuperTuxKart 1.5 draws with Vulkan and brings a driver of its own for Adreno, Turnip from Mesa 26.3.1. It does not use the
driver of the phone. An Adreno GPU draws a picture in squares, and with this driver they all land on top of each other in the place of the first one: the small square
shows the wheel, the kart and the button from the other corner at once. The game does the same alone, without MidFrame. MidFrame only shows the picture that it gets.

Offline, over USB, 15 to 20 seconds each, recorded:

| | Pictures with black areas |
|---|---|
| SuperTuxKart **alone, MidFrame not running** | **111 of 290, 38.3%** |
| SuperTuxKart behind v1.2 | 287 of 297, 96.6% |
| The same, once more at the end | 157 of 157 |
| Test build, nothing changed | 206 of 206 |
| Test build, normal instead of high GPU priority | 246 of 340, 72.4% |
| Test build, `glFinish` before `eglSwapBuffers` | 169 of 169, and only 2.73 generated frames per second |
| Test build, no GPU timer queries | 191 of 191 |
| **SuperTuxKart set to OpenGL, alone** | **0 of 739** |
| **SuperTuxKart set to OpenGL, behind v1.2** | **0 of 708** |
| MidFrame test game behind v1.2 | 0 of 712 |
| Town game v1.1, MidFrame on | 0 of 744 |
| App v1.0, a 60 fps video | 0 of 1202 |

- **What failed:** the first guess was that MidFrame shows its picture before all squares are done. Normal priority, `glFinish` and no timer queries were tried one at a time, and
  none of them is a fix. So nothing of it went into MidFrame.
- Behind MidFrame it is worse than alone. Why was not looked into.
- **The fix is one setting of the game**, in its own menu: **Options > Graphics > Custom settings... > Render Driver > OpenGL > Apply**. It can only be changed from
  the main menu, not in a race. "Render Driver" is the last row but one, "Texture compression" is below it. With OpenGL the game uses the driver of the phone.
- An earlier version of this page said that the setting is not in the menu. That was wrong, "Custom settings..." had not been opened. The runs in the table were made with the same setting,
  `render_driver="opengl"`, written into the game's `config.xml` over USB.
- **Set through the menu:** the game changed the driver at once after "Apply". Then 0 of 735 recorded pictures had black areas with the game alone, and 0 of 709 behind v1.2, 15 seconds each.
- With Vulkan the Options page itself is mostly black too. The main menu and the window "Graphics Settings" were drawn completely, so the setting can still be reached.
- **Why this phone had Vulkan:** the game chose it by itself. With its settings folder moved away it started with Vulkan and wrote `render_driver="vulkan"`, in 2 of 2 starts. The old settings were put back
  afterwards. So a new install on this phone most likely has the problem from the start. The iQOO Neo 7 has a Mali GPU and its game was set to OpenGL, a start with fresh settings was not tried there.
  Other phones with a Snapdragon chip were not tested. The published source of 1.5 has OpenGL as its default for every phone. But the game from the Play Store is not built from exactly that
  source, its menu has rows that the source does not have.
- The first version of the counter left out every area that was black in all pictures, and so said 0% for two broken runs. Now it leaves out only bars at the edges, and all runs were
  counted again. In a made-up clip with every third picture broken it finds all of them.
- The first run of the v1.0 app was not valid. The app had crashed because it could not read the test video, and the recording showed the phone's settings.

The first setup of v1.2 on this phone took 10 minutes, and nothing got stuck.

### The same phone holds the window at 60 Hz: fixed in v1.2.1

With the right picture there was a second fault. OxygenOS put MidFrame's window at 60 Hz, also without a game behind it and without a recording. So v1.2 shows only half of what it should.
`Surface.setFrameRate`, with which v1.2 asks for 120 Hz, made no difference, and the guard asked every 0.4 seconds in vain. The system's log says that it overrides the rate of this window.
Four ways, each started twice:

| | Phone's screen |
|---|---|
| As in v1.2 | 60 Hz |
| Without `Surface.setFrameRate` | 60 Hz |
| A second, empty window on top, as in the v1.0 player, which does get 120 Hz | 120 Hz |
| **A preferred display mode for the window**, `preferredDisplayModeId` | **120 Hz** |

The last one is a few lines and Android's own way, so it stays. SuperTuxKart set to OpenGL, 60 seconds each, not recorded, offline, over USB, with swipes. The game alone was measured with
the same setting on the same day:

| | v1.2 | With the fix |
|---|---|---|
| Phone's screen | 60 Hz | **120 Hz** |
| **Generated frames per second**, goal 57 | **29.17, missed** | **60.40** |
| Slowest second, seconds under 57 | 28, 60 | 60, 0 |
| From the game to the screen, alone 31.6 ms | 98.5 ms | 62.7 ms |
| **Added delay**, goal under 25 ms | **66.9 ms, missed** | **31.1 ms, missed by 6.1** |
| Gaps longer than one refresh at 120 Hz | all | 0 |
| Pictures with black areas, in a second run, recorded | 0 of 3424 | 0 of 6257 |
| Skin sensor, at most | 35.4 °C | 36.7 °C |

- Five more starts of 5 seconds: 120 Hz every time, 60.20 to 60.40 generated frames per second.
- While the screen was recorded, the fixed version made 59.13 generated frames per second, and 8 of 60 seconds were under 57.
- The GPU timer of this phone says 0.00 ms for the engine. That is not a real value, so how much GPU time the engine needs there is not known.
- The delay goal is still missed there. The game's finished pictures wait 29.8 ms for the virtual display.
- With SuperTuxKart set to Vulkan the picture stays broken, also with this fix. The game takes no options from the app that starts it, and MidFrame does not change the files of another app. So its start screen has the steps.

**The iQOO Neo 7 stays as it was.** The same 60 seconds on the same day. SuperTuxKart was already set to OpenGL there:

| iQOO Neo 7 | v1.2 | With the fix | With the fix, 5 volume presses and 5 messages |
|---|---|---|---|
| Phone's screen at the start | 120 Hz | 120 Hz | 120 Hz |
| **Generated frames per second**, goal 57 | **58.87** | **58.90** | **58.80** |
| Slowest second, seconds under 57 | 58, 0 | 57, 0 | 55, 1 |
| From the game to the screen, alone 39.0 ms | 66.2 ms | 66.1 ms | 66.2 ms |
| **Added delay**, goal under 25 ms | **26.3 ms, missed by 1.3** | **26.3 ms, missed by 1.3** | **26.3 ms, missed by 1.3** |
| Gaps longer than one refresh | 4 | 2 | 2 |
| Skin sensor, at most | 34.7 °C | 31.4 °C | 34.0 °C |

- Pictures with black areas, in one more run with the fix, recorded: **0 of 6505**.
- The first run of v1.2 was thrown away and repeated: the screenshot showed the story scene of the game and not the race. Somebody had touched the phone while it started.

**The signed v1.2.1**, 60 seconds on each phone, the same way. The delay on the OnePlus is worse than in the table above:

| | OnePlus Nord CE4 | iQOO Neo 7 |
|---|---|---|
| **Generated frames per second**, goal 57 | **58.08** | **58.92** |
| Slowest second, seconds under 57 | 57, 0 | 54, 1 |
| The game draws, per second | 117.25 | 60.08 |
| From arrival in MidFrame to the screen | 58.8 ms | 35.3 ms |
| **Added delay**, goal under 25 ms | **41.9 ms, missed by 16.9** | **29.2 ms, missed by 4.2** |
| Pictures with black areas, in a second run, recorded | 0 of 5656 | 0 of 6416 |

- **It is not the APK.** The earlier test build showed the same on that evening, 118.60 and 118.73 pictures per second from the game and 42.2 and 41.7 ms. Before, the game drew 60. The phone had been restarted in between, but it is not proven
  that this is the reason. Android's own limit of 60 for the game made no difference.
- 62.73 pictures arrive per second then, and only 60 pairs fit on a screen of 120 Hz. The rest waits in MidFrame.
- **A virtual display of 60 Hz fixes it on the OnePlus and breaks the iQOO**, so it is not in the app. 60 seconds each, started over USB:

| Virtual display at 60 Hz | OnePlus | iQOO |
|---|---|---|
| With the place held at 60 Hz | 60.43 per second, 18.7 ms | 44.82 per second, 29.3 ms |
| Without it | 60.43 per second, 19.0 ms | 59.10 per second, 45.5 ms |

- While the screen was recorded, the OnePlus made 51.27 generated frames per second, and 54 of 60 seconds were under 57.

**Played by hand on the OnePlus**, with the signed v1.2.1, on battery, offline and started with Shizuku. 512 seconds in all, counted from the first race on, with menus and loading:

| | 471 seconds |
|---|---|
| **Generated frames per second**, goal 57 | **56.99, missed by 0.01** |
| Slowest second, seconds under 57 | 40, 83 |
| Gaps longer than one refresh, the longest | 98, 439 ms |
| Phone's screen | 120 Hz all the time |
| Battery | 64 to 61% |
| Crashes, GPU errors, hanging apps in the log | 0 |

- The player noticed no black areas, no stutter and no late steering.
- 135 seconds from the first race on had 57.17 generated frames per second, 235 seconds from the second race on 58.28, and the last 80 seconds 53.25. The more pictures of the game arrive, the fewer generated frames fit: 66.90 per second arrived at the end.
- The added delay can't be read from such a run, there was no run of the game alone to compare with. The app can't read the skin sensor on this phone.
- **The game's vsync is not the reason for the 117 pictures.** It was on in every saved copy of the game's settings, before, during and after the slow runs.

**"The helper did not start"** came up on the OnePlus the day after a restart, although Shizuku was running and MidFrame was allowed. The helper asked the Shizuku app for its connection and got none within 5 seconds.
Shizuku showed the wrong version, 13.0, and no authorized application. The app had been swiped away and opened again before, and OxygenOS had frozen it in the background, but which of them did it is not known. Stopping Shizuku in its own
menu and starting it again helped.

**What a OnePlus phone needs besides.** In the developer options "Disable permission monitoring" has to be **on**, so the monitoring is off. The phone was
set like that in all runs, what happens without it was not tried. OxygenOS also shows a warning of its own before it installs an APK, "Risk detection failed" when the phone is offline.

## Step 5: without a computer

Today a computer has to start the helper over USB. [Shizuku](https://github.com/RikkaApps/Shizuku) is a free app that can give
another app the rights of the USB shell, if the owner of the phone agrees. MidFrame could then start its helper by itself.

What is known from Shizuku's own pages:

- It can be started with one command over USB, or without a computer through Android's wireless debugging. After every restart of the phone
  it has to be started again. On Android 13 and newer it can do that by itself in a trusted Wi-Fi.
- An app can run its own class in a separate process with the rights of the shell ("UserService"). That is what the helper is today.
- **A risk nobody here can remove:** in July 2026 Google was [discussing](https://www.androidauthority.com/google-android-on-device-adb-changes-discussion-3691371/)
  to block debugging connections from a phone to itself. That would end the start without a computer. Nothing was decided then.

### 5a. The gate: passed

A test app with one button and no engine, `android/gate`. It asks Shizuku for permission, starts a class in Shizuku's process and prints one line for each
question. The class uses the same code as the USB helper. Shizuku 13.6.0.r1086 from the Play Store, security patch of July 2026. Only the test app was allowed in it.

| Question | Started by USB command | **Started by wireless debugging, without a computer** |
|---|---|---|
| Does Shizuku start, and is our class user 2000, the shell? | **Yes** | **Yes** |
| Does it keep running without the cable, with Wi-Fi off and the phone locked? | **Yes**, locked for 7.5 minutes | **Yes**, locked for 11.5 minutes |
| Can it make the same display? | **Yes**, the system lists `0x1fdcb` | **Yes**, the same |
| Can it hold the game at 60 Hz and start the test game there? Goal: 57 different pictures per second for 60 s | **Yes**, 59.58, slowest second 58 | **Yes**, 59.58, slowest second 57 |
| Does a swipe arrive, and is the focus the test app's again? | **Yes** | **Yes** |

The last three lines are from the run after the lock, on battery and with Wi-Fi still off. With the cable in it was 59.59 and 59.61.

- "Keeps running" means that both processes, Shizuku's and ours, were the same ones before and after. Our class wrote down every 10 seconds if the cable was in, if Wi-Fi was
  on and if the phone was awake.
- **One run said no, and it was not Shizuku.** In the first run after the wireless start the phone was locked after about 10 seconds. Android then sends the app and the game to sleep,
  7.6 pictures per second were left, and no swipe arrived. Undisturbed, the same run was all yes. Locked on purpose, it stopped at the same point.
- **Wi-Fi is needed only for the start.** Switching it off also switches wireless debugging off, and Shizuku stayed.
- Pairing is needed once: a code of six digits, typed into a notification of Shizuku, which needs the permission for notifications.
- **Shizuku changes the phone without asking.** When it starts it gives itself the permission to change secure settings, and it switches off the time after which Android forgets
  computers that were allowed to debug (`adb_allowed_connection_time`, from 7 days to never). Stopping it does not undo either. Both were put back by hand.
- Not tested: a start after the phone was restarted, switching off USB debugging while Shizuku runs, and more than 11.5 minutes.

### 5b. The helper moves into the app: passed

`GameService.kt` runs in Shizuku's process. It makes the display and the place at 60 Hz, starts the game, passes on the touches and gives the focus back. MidFrame hands
its surface over directly. The parts that need the rights of the shell are in `android/shell/Host.java`, which the USB helper uses too. The way over USB stays in the test app,
to compare the two. In these runs the computer only touched the game, pressed the volume button, sent the messages and watched.

The same three cases, 60 seconds each, offline, one after the other on the same day, at 33 to 38 °C on the skin sensor:

| | SuperTuxKart, no limiter | SuperTuxKart, limit 60, with events | Test game, with events |
|---|---|---|---|
| **Generated frames per second**, goal 57: over USB | 58.83 | 59.22, 59.20 | 59.48 |
| **With Shizuku** | **59.00** | **59.22** | **59.47** |
| Slowest second, USB / Shizuku | 57 / 58 | 56, 56 / 58 | 57 / 57 |
| **Added delay**: over USB | 26.4 ms | 21.7, 23.4 ms | 6.7 ms |
| **With Shizuku**, goal within 2 ms | **26.3 ms** | **23.4 ms** | **6.7 ms** |
| Gaps longer than one refresh, USB / Shizuku | 3 / 2 | 5, 4 / 3 | 4 / 3 |
| Phone's screen, both | 120 Hz all the time | 120 Hz all the time | 120 Hz all the time |

- Events are 5 presses of the volume button by command, each a real step, and 5 messages that popped up over the game.
- The second case ran twice over USB, because it differs by 1.7 ms from run to run. An earlier version with Shizuku had 22.1 ms there, and 26.3 and 6.7 ms in the other two.
- The 25 ms goal for a game without a frame limiter is missed as before, over USB and with Shizuku.
- **A first set of SuperTuxKart runs was thrown away.** The game asked if it may go online, that question swallowed the taps, and its menu was measured instead of a race.
  `window.py` now stops if no race is running, and keeps a picture of the end of every run.
- Do Not Disturb hides messages. It was on during one evening of the earlier tests, and the phone's log shows that at least 4 messages just before midnight on 25 December never popped up. For the
  runs above it was off.

**What a player does.** `leave.py` measures 11 seconds of swipes on the phone's screen before and after:

| | Test game | SuperTuxKart, in a race |
|---|---|---|
| **Home button**, 10 s away, back through the recent apps | **goes on**, 59.55 generated frames per second before and after | **goes on**, 59.55 and 59.55 |
| **Locked**, unlocked by hand after 18 to 21 s | **goes on**, 59.45 and 59.45 | **goes on**, 59.45 and 59.45 |
| MidFrame stopped by force | nothing left after 2.7 s | 2.9 s |
| MidFrame crashes | 2.5 s | not tried |
| MidFrame killed by Android after the home button | 2.7 s | 2.8 s |
| MidFrame closed with the back button | 4.1 s | 4.0 s |

- "Goes on" means the same game in the same process, the screen at 120 Hz, the focus with MidFrame, and in the test game 13 of 13 swipes and the same delay, 46.6 to 46.8 ms. While MidFrame is
  away the game is paused, the clock of the race stands still.
- "Nothing left" means no display, no helper, no process of the game, none of its sound, and the home screen has the focus.
- Home was also pressed at five moments while the test game was still starting, 0.4 to 1.3 s after the start. It came back every time.
- These five, and SuperTuxKart's home button and endings, were measured before the last fix, the one for the lock. The rest of the table is from the final version.

Four faults were found and fixed on the way:

- **The screen stayed black after unlocking.** The game's display sleeps and wakes apart from the phone's screen: the power button puts both to sleep, unlocking wakes only one. The helper now
  wakes the game's display when MidFrame is back, and keeps it awake while MidFrame is seen. That a game nobody touches would otherwise fall asleep was not tried.
- **The game had its own entry in the recent apps.** Opened there, it moved to the phone's own screen, without MidFrame. Now only MidFrame is listed.
- **SuperTuxKart's process stayed** after MidFrame was gone, without a screen or sound. The phone protects apps that just played sound. The helper now stops the game, 2 seconds after its display is gone.
- **Closing MidFrame and starting it again at once** gave the new start the old helper. Every start has its own now.

Still open after 5b, solved in 5c: a game that is opened with its own icon while MidFrame is away.

Shizuku was started with its USB command here. It gave itself the permission to change secure settings, as in 5a. The time after which Android forgets computers stayed at 7 days this time.
Afterwards the permission was taken back, Shizuku stopped and the test app removed.

### 5c. Without the cable: passed

The smallest part of 5d came first, because the test app had no icon. `StartActivity.kt` is a plain start screen, only in this build. It says in words if Shizuku is not installed,
not running, not allowed or ready, has a button for every game on the list that is installed, and tells what Shizuku changes on the phone. All four states were seen on the phone, "not
installed" with a build that looked for a wrong name.

**A game opened with its own icon while MidFrame is away.** Started like the launcher does it, the test game moved to the phone's own screen, and SuperTuxKart closed its screen, so
the race was lost. While MidFrame is away, the helper now stops such a start and brings MidFrame to the front instead (`Host.guard`). `leave.py icon`:

| | Test game | SuperTuxKart, in a race |
|---|---|---|
| MidFrame is back after | 0.3 s | 0.3 s |
| Generated frames per second before and after, 11 s each | 59.36 and 59.64 | 59.18 and 58.91 |
| The same game, helper and MidFrame | yes | yes, the race went on |

- The start was sent by command, with the values a launcher uses. A tap on the icon itself was not tried.
- The back key now goes to the game. A swipe from the edge does not end a race. When the game ends, MidFrame goes back to its start screen.

**From a restart to a race, by hand, without a computer:**

| Step | Clock | Seconds since the phone started |
|---|---|---|
| Restart pressed | 17:06, noted by hand | |
| The phone starts | 17:06:44 | 0 |
| Unlocked, wireless debugging switched on, notifications allowed for Shizuku, Start pressed there: Shizuku runs | 17:09:26 | 162 |
| Wi-Fi off, MidFrame opened, it says "Ready" | 17:09:59 | 194 |
| "Play SuperTuxKart" pressed | 17:10:09 | 205 |
| The game's own questions and menus, the first race has loaded | 17:10:49 | 245 |

- **4 minutes and 5 seconds** from the start of the phone to the race, less than 5 minutes from the press on Restart. 40 seconds of it from the button in MidFrame to the race.
- The phone was paired with Shizuku before, in 5a, and MidFrame was allowed to use it before the restart. Both survived it. A first time takes longer, that was not measured.

**10 minutes played by hand**, on battery, Wi-Fi off, with SuperTuxKart's own default settings (vsync, limit 120). MidFrame and its helper wrote the log themselves (`GameLog.kt`), `played.py` read
it afterwards. Measured from the first loaded race on, with the menus and loading in between:

| | 10 minutes |
|---|---|
| **Generated frames per second**, goal 57 | **59.28** |
| Worst and best minute | 58.83 and 59.50 |
| Seconds under 57 | 10 of 600 |
| **Phone's screen** | **120 Hz all the time** |
| **GPU hangs, GPU errors** | **0** |
| Added delay against the game alone | 24.7 ms |
| From the game to the screen | median 64.0, 95 % under 67.7 ms |
| Skin sensor | 39.1 °C at the start, 42.1 °C at most |
| GPU sensor / battery sensor, at most | 64.8 °C / 39.1 °C |
| Battery | 82 to 77 % |

- The two longest stops, 378 and 361 ms, are at 255 and 520 s, where the second and the third race loaded. The next longest is 67 ms, one second after the first race loaded. Then 42 ms.
- It was played for 888 s in all, 59.15 generated frames per second including the end of the game.
- The added delay compares with one minute of the game alone, on the cable, another track and a cooler phone. It is less exact than the rest.
- The log was checked first: in one race of 60 s, the computer and the log gave the same 59.00 generated frames per second and the same 26.3 ms.
- The report first missed two entries in the phone's own list of crashes and hangs. `played.py` reads that list now:
  - **The helper crashed when the game ended**, after the measured time. Its log reader did not expect to be stopped. The player saw nothing of it. Fixed, three ends with the log on
    left no crash.
  - Shizuku's pairing service ran for too long and Android noted it as a hang, 145 s after the game was started. MidFrame showed 58 to 60 generated frames per second in the seconds around it.
- The time after which Android forgets computers stayed at 7 days. Shizuku gave itself the permission to change secure settings again. That was taken back, and the test app was removed.

### 5d. Something to use: the smallest version, in v1.2

- A release build, signed like the other apps. `check_apk.py --gamewindow` checks that it asks only for the permission to talk to Shizuku.
- The start screen has the steps for the first start of Shizuku, as long as it is not installed or not running. The steps after a restart were gone through by hand in 5c. The
  first pairing was done in 5a, before this text was written, so nobody has followed the text from the beginning yet.
- The shooter demo is off the list, because nobody can download it. The runs with it on this page were started over USB.
- Not built: a design and settings.

Fixed limits, from the start:

- A separate app. The normal app keeps asking for no permissions and gets none of this code. `check_apk.py` checks that.
- A fixed list of offline games, written into the app. Nothing else can be started, no online games.
- The class accepts calls only from MidFrame itself, and can do only what the table above lists.
- Shizuku gives every app that the owner allows the rights of the shell. So after each test it is stopped, the test app is removed, the two changes above are undone, and
  wireless debugging is off again. MidFrame has to tell its users about those two changes.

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

From step 2 on it needs its own app, which installs next to the normal one. Its icon opens the start screen for games with Shizuku. The way over USB is started from the computer:

```
cd android && ./gradlew :app:assembleGamewindow && cd ..
adb install -r android/app/build/outputs/apk/gamewindow/app-gamewindow.apk
python3 android/testgame/window.py alone
python3 android/testgame/window.py on --events
```

The same with Shizuku instead of the computer. Shizuku has to run, and it asks once if MidFrame may use it:

```
python3 android/testgame/window.py on --events --shizuku
python3 android/testgame/window.py on --game stk --shizuku
python3 android/testgame/leave.py home [--game stk]
python3 android/testgame/leave.py lock [--game stk]        unlock the phone when it says so
python3 android/testgame/leave.py kill [--by crash | --by system]
python3 android/testgame/leave.py icon [--game stk]
python3 android/testgame/leave.py quit [--game stk]
python3 android/testgame/leave.py back
```

A game that was started with a button of the start screen writes its own log, the last 10 are kept. Read it when the cable is back in:

```
python3 android/testgame/played.py [--list | --run <name>]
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

SuperTuxKart from the Play Store, with touch controls switched on in its settings, and its question about the internet answered with no:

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

The gate of step 5 needs Shizuku on the phone, started, and the test game. Then press its one button and do not lock the phone for 70 seconds:

```
cd android && ./gradlew :gate:assembleRelease && cd ..
adb install -r android/gate/build/outputs/apk/release/gate-release.apk
adb shell cat /sdcard/Android/data/com.midframe.gate/files/gate.txt      the answers
adb shell cat /sdcard/Android/data/com.midframe.gate/files/beat.csv      what the phone was like in between
```
