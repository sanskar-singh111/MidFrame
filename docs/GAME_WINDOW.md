# A game behind MidFrame: the first test

Live mode failed because the iQOO Neo 7 keeps its screen at 60 Hz while a 60 fps game is in front, see
[LIVE_MODE.md](LIVE_MODE.md). The phone does hold 120 Hz when the app in front shows 120 fps itself. So the
idea is to turn it around: MidFrame is in front, and the game runs on a virtual display behind it.

This page is only the test of that idea. **Nothing is built.** The app's player stood in for MidFrame and
played an ordinary video at 120 fps. It did not show the game, and no frames were generated for the game.

**Result: the phone allows it.** The screen stayed at 120 Hz and the game kept its 60 fps, without touches and
with them. At first a press of the volume button or a message dropped the screen to 60 Hz for good. That is
solved: the game's display must not take the focus.

## 60 seconds each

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

## What drops the screen to 60 Hz, and what stops it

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

## Real games, offline

Same setup, Wi-Fi and mobile data off. "Pictures" is what the system counted for the game, not checked for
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
  second instead of 59. The demo has no limit of 60 fps, so it takes what it can get. A limit was not tried.

## Try it

```
brew install scrcpy
adb shell cp <a 60 fps video on the phone> /sdcard/Android/data/com.midframe.app/files/gate.mp4
python3 android/testgame/behind.py quiet
python3 android/testgame/behind.py swipe
python3 android/testgame/focus.py plain --at 8:volume --seconds 18     the drop
python3 android/testgame/focus.py keepfocus --gate                     the fix, 5 volume presses, 5 messages
```

Turn off Wi-Fi and mobile data first, and leave the phone alone.
