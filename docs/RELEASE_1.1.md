MidFrame inside a game. New in this release is a small 3D town in first person that draws 60 fps and has MidFrame built in. MidFrame builds the frames in between, and the game shows both in turn: about 120 fps on the screen. One button switches it on and off, and the game counts the pictures that really reached the screen.

**The town demo** is drawn by its own code, without any picture files. It asks for no permissions and has no screen capture, no overlay and no accessibility service. If nobody touches it, the camera follows a fixed route of 60 seconds. Touch it to play: move stick on the left, drag on the right to look, tap or hold the round button to shoot. 5 seconds after the last touch the route goes on.

**The MidFrame app has not changed.** `midframe-1.0.apk` is the same file as in v1.0.

**Install:** `midframe-town-1.1.apk`, for Android 10 or newer, 64-bit ARM, OpenGL ES 3.1. The extra frames need a 120 Hz screen. Open "MidFrame in a game". The second icon, "MidFrame test game", is a flat 60 fps test scene without MidFrame. If you built the test game yourself before, uninstall that build first. The SHA-256 is in the `.sha256` file next to it.

## Measured
On one phone, an iQOO Neo 7 (Mali-G610 MC6, Android 16). The game draws 1600x720. The column "MidFrame on" was measured with exactly this APK. The other numbers come from earlier builds of the same game code.

| 60 seconds each | MidFrame on | Off |
|---|---|---|
| Generated frames on the screen, goal 57 | **59.5 per second**, slowest second 58 | 0 |
| Game frames on the screen | 59.5 per second | 59.6 per second |
| GPU time of MidFrame per generated frame, median | 10.5 ms | none |
| Start of a game frame to the screen, median | 40.7 ms | 23.9 ms |

- 10 minutes on battery: 59.6 generated frames per second, slowest second 57, no stall. The battery stayed at 29 C.
- 2 hours over USB: 59.6 generated frames per second, no stall over 500 ms, 35.1 C at most while charging. 6 of the 7200 seconds showed fewer than 57, the slowest 55.
- The HUD stays clean in generated frames, because the game draws it after MidFrame. Clearly wrong pixels at the shoot button went from 0.97% to 0.03%.

## Known limits
- **It adds 16.8 ms of delay**, two refreshes at 120 Hz. Not for online competitive games.
- **It works only in games that build MidFrame in.** It does not run on top of other games. Live mode was not built, because the test phone keeps its screen at 60 Hz during a 60 fps game.
- **A rare GPU hang is not explained.** The earlier flat test game, before the town, froze once for 7.6 seconds, and a test build of the app's player once for 7.8 seconds. It did not come back in the 2 hour run, but that does not prove that it is fixed.
- The town is a light scene. A heavy game leaves the GPU less time.
- Thin things like lamp posts and distant road lines can get speckled edges in generated frames.
- How much battery MidFrame itself uses has not been measured, and neither has play with real fingers. The numbers above are from the fixed route.
- Only one phone was tested.

All numbers and what did not work: [docs/IN_GAME.md](https://github.com/sanskar-singh111/MidFrame/blob/main/docs/IN_GAME.md).

Code: MIT. The shooter demo clip in the README is CC BY 3.0, see [Credits](https://github.com/sanskar-singh111/MidFrame#credits).
