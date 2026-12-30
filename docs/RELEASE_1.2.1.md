A small update of the game window, after tests on a second phone, a OnePlus Nord CE4.

- **120 Hz on OnePlus phones.** OxygenOS held the window of v1.2 at 60 Hz, so only half of the generated frames were shown. This version asks for 120 Hz in a second way that OxygenOS follows. Tested on one OnePlus. On the iQOO Neo 7 nothing changes.
- **The start screen says what to do when the picture of SuperTuxKart is mostly black,** and which developer option a OnePlus phone needs.

What the game window is and what it can't do: [v1.2](https://github.com/sanskar-singh111/MidFrame/releases/tag/v1.2). The MidFrame app and the town game have not changed and are in [v1.0](https://github.com/sanskar-singh111/MidFrame/releases/tag/v1.0) and [v1.1](https://github.com/sanskar-singh111/MidFrame/releases/tag/v1.1).

## Install
`midframe-game-window-1.2.1.apk`, for Android 14 or newer, 64-bit ARM, OpenGL ES 3.1 and a 120 Hz screen. It installs over v1.2. The first start of Shizuku is explained in the app. The SHA-256 is in the `.sha256` file next to it.

**If the picture of SuperTuxKart is mostly black,** the game is set to its Vulkan driver. That happened on the OnePlus Nord CE4, without MidFrame too. The game chose that driver by itself there, also with fresh settings. Other phones with a Snapdragon chip may get the same, they were not tested. Change it in the game's main menu: **Options > Graphics > Custom settings... > Render Driver > OpenGL > Apply**.

## Measured
SuperTuxKart 1.5 offline, set to OpenGL, 1600x720, 60 seconds with this APK on each phone. Swipes sent over USB instead of real fingers, on the cable. The delay compares with 60 seconds of the game alone.

| | OnePlus Nord CE4 (Adreno 720, Android 16) | iQOO Neo 7 (Mali-G610 MC6, Android 16) |
|---|---|---|
| Phone's screen | 120 Hz | 120 Hz |
| Generated frames on the screen, goal 57 | **58.08 per second**, slowest second 57 | **58.92 per second**, slowest second 54 |
| Seconds under 57 | 0 of 60 | 1 of 60 |
| Added delay against the game alone, goal 25 ms | **41.9 ms, missed by 16.9** | **29.2 ms, missed by 4.2** |
| Pictures with black areas, in a second run, recorded | 0 of 5656 | 0 of 6416 |

- **The goal for the delay is missed on both phones,** on the OnePlus by a lot. For comparison, v1.2 added 66.9 ms there and made 29.17 generated frames per second.
- On the OnePlus the delay was 31.1 ms in an earlier test the same day. After that something on the phone changed, and the game draws about 117 instead of 60 pictures per second. The cause is not known.
- While the screen was recorded, the OnePlus made only 51.27 generated frames per second.
- **8.5 minutes by hand on the OnePlus,** on battery, offline and started with Shizuku: 56.99 generated frames per second from the first race on, just under the goal of 57. 83 of 471 seconds were under 57, the slowest had 40. That includes menus and loading. The screen stayed at 120 Hz, with no crash and no GPU error in the log. The player noticed no black areas, no stutter and no late steering.

## Known limits
- Only light and medium offline games from a fixed list: SuperTuxKart and the MidFrame test game.
- Shizuku has to be started again after every restart of the phone, and it changes two things on the phone. The app says which.
- If MidFrame says "the helper did not start" although Shizuku is running, stop Shizuku in its own menu and start it again. That happened on the OnePlus and helped there.
- Two phones were tested. Others may behave differently.
- All other limits of v1.2 still hold.

It still asks for one permission, to talk to Shizuku. All numbers and what did not work: [docs/GAME_WINDOW.md](https://github.com/sanskar-singh111/MidFrame/blob/main/docs/GAME_WINDOW.md).

Code: MIT. The game window contains the [Shizuku API](https://github.com/RikkaApps/Shizuku-API), copyright (c) 2021 RikkaW, MIT License.
