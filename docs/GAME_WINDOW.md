# A game behind MidFrame: the first test

Live mode failed because the iQOO Neo 7 keeps its screen at 60 Hz while a 60 fps game is in front, see
[LIVE_MODE.md](LIVE_MODE.md). The phone does hold 120 Hz when the app in front shows 120 fps itself. So the
idea is to turn it around: MidFrame is in front, and the game runs on a virtual display behind it.

This page is only the test of that idea. **Nothing is built.** The app's player stood in for MidFrame and
played an ordinary video at 120 fps. It did not show the game, and no frames were generated for the game.

**Result: the phone allows it.** The screen stayed at 120 Hz and the game kept its 60 fps, without touches and
with them. **One problem is open:** pressing the volume button, or probably a message, can drop the
screen to 60 Hz, and it stays there.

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

## What drops the screen to 60 Hz

Two earlier runs with swipes in the game went down to 60 Hz. At first that looked like the fault of the touches. But
the phone was not left alone: messages came in during one, and somebody held the volume button in the
other, in the same second as the drop. These two runs do not count. So one more run each, on purpose:

| One press of the volume button | Screen |
|---|---|
| Player alone | stays at 120 Hz |
| Game behind it, not touched | stays at 120 Hz |
| Game behind it, swipes in the game | **60 Hz one second later, until the end of the run, 23 seconds** |

- One try each, so this is a first hint: it seems to take both. The game was the last app touched, and something of the system shows up on the screen.
- In the run with the messages the swipes also touched the player all the time. The screen came back to 120 Hz twice for a
  few seconds, and then stayed at 60 Hz for the last 34 seconds.
- That messages do it is likely but was not tested on purpose. Why the phone does this is not known.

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
python3 android/testgame/behind.py swipe --only game     and press the volume button while it runs
```

Turn off Wi-Fi and mobile data first, and leave the phone alone.
