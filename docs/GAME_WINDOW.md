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
| 3. Pass real touches on to the game, also two fingers | not started |
| 4. A heavy game | not started |
| 5. Without a computer | not started |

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
  second instead of 59. The demo has no limit of 60 fps, so it takes what it can get. The virtual display of step 2 runs
  at 60 Hz, which should limit it. That was not tried yet.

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

Turn off Wi-Fi and mobile data first, and leave the phone alone.
