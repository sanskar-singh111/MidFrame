**There is a newer version: [v1.2.1](https://github.com/sanskar-singh111/MidFrame/releases/tag/v1.2.1).** It runs at 120 Hz on a OnePlus Nord CE4, where this one stays at 60 Hz.

The game window: a 60 fps game that knows nothing about MidFrame, shown with about 120 fps. MidFrame is in front, and the game runs on a second, invisible screen behind it. The game draws straight into MidFrame, which adds a generated frame between every two, and touches go on to the game. The game is not changed, and nothing is captured or recorded.

It works without a computer, with the help of the free app [Shizuku](https://github.com/RikkaApps/Shizuku). It is for light and medium offline games. Two can be started: **SuperTuxKart** and the MidFrame test game.

**The MidFrame app and the town game have not changed and are not in this release.** The app, `midframe-1.0.apk`, is in [v1.0](https://github.com/sanskar-singh111/MidFrame/releases/tag/v1.0). The town game with the MidFrame test game, `midframe-town-1.1.apk`, is in [v1.1](https://github.com/sanskar-singh111/MidFrame/releases/tag/v1.1).

> **Two known problems, found after the release** on a OnePlus Nord CE4 (Adreno 720, Android 16). Neither showed up on the iQOO Neo 7, where the game is set to OpenGL.
> - **The screen stays at 60 Hz** and only 29 generated frames per second are shown instead of about 60. Fixed in v1.2.1.
> - **The picture of SuperTuxKart is mostly black** when the game is set to its Vulkan driver, without MidFrame too. The game chose that driver by itself there, also with fresh settings. Other phones with a Snapdragon chip may get the same, they were not tested. Change it in the game's main menu: **Options > Graphics > Custom settings... > Render Driver > OpenGL > Apply**.
>
> [What is known](https://github.com/sanskar-singh111/MidFrame/blob/main/docs/GAME_WINDOW.md#a-second-phone-black-areas-and-not-from-midframe)

## Install
`midframe-game-window-1.2.apk`, for Android 14 or newer, 64-bit ARM, OpenGL ES 3.1 and a 120 Hz screen. It is an app of its own, next to the normal one.

1. Install it, and SuperTuxKart and Shizuku from the Play Store.
2. Open "MidFrame game window" and follow its steps for the first start of Shizuku. They need Wi-Fi and the developer options.
3. Tap "Allow MidFrame", then "Play SuperTuxKart".

On a OnePlus phone, first switch on "Disable permission monitoring" in the developer options.

After every restart of the phone Shizuku has to be started again. If you built the game window yourself before, uninstall that build first. The SHA-256 is in the `.sha256` file next to it.

## Measured
On one phone, an iQOO Neo 7 (Mali-G610 MC6, Android 16), with SuperTuxKart 1.5 offline at 1600x720 and its own default settings.

| | 60 seconds with this APK | 10 minutes by hand on battery, an earlier build |
|---|---|---|
| Generated frames on the screen, goal 57 | **58.92 per second**, slowest second 57 | **59.28 per second** |
| Seconds under 57 | 0 of 60 | 10 of 600 |
| Phone's screen | 120 Hz all the time | 120 Hz all the time |
| Added delay against the game alone, goal 25 ms | **26.0 ms, missed by 1.0** | 24.7 ms |
| Skin sensor, at most | 33.9 °C | 42.1 °C |

- The 60 seconds were a race with swipes sent over USB instead of real fingers, on the cable. The delay compares with 60 seconds of the game alone on the same day.
- With its default settings the game has no 60 fps limit. With one, an earlier build added 23.7 ms.
- The battery went from 82 to 77% in the 10 minutes. No GPU hang and no GPU error in either run.
- From the start of the phone to a race, without a computer: 4 minutes and 5 seconds, with Shizuku paired before.
- After the home button or the lock the same race goes on.

## Known limits
- **Light and medium games only.** A heavy 3D shooter demo got 52.79 generated frames per second played by hand.
- **Offline games only**, from a fixed list in the app. Never for online competitive games: many ban such tools, and the added delay makes aiming worse.
- **Shizuku has to be started again after every restart of the phone.** Google has discussed blocking debugging from a phone to itself, which would end the start without a computer.
- **Shizuku changes the phone.** It gives itself the permission to change protected settings, and may switch off the time after which Android forgets computers that were allowed to debug. The app says how to undo both. Allow only apps that you trust in it.
- The HUD is part of the picture here. In generated frames the last digits of the game's clock are smeared, and the edge of a button can tear when something rushes past behind it.
- Jumps of the camera are not always seen. Then one torn frame shows for 8 ms.
- An unexplained GPU hang of earlier test builds has not come back, but that does not prove that it is fixed.
- The steps for the first start of Shizuku were written for Android and Shizuku 13.6 in English. Names differ between phones.
- Two phones were tested, and this version works well on only one of them, see the known problems above.

## Permissions
The game window asks for one, to talk to Shizuku, and you still have to allow it there. It has no screen capture, no overlay and no accessibility service. The normal app and the town game still ask for none.

All numbers and what did not work: [docs/GAME_WINDOW.md](https://github.com/sanskar-singh111/MidFrame/blob/main/docs/GAME_WINDOW.md).

Code: MIT. The game window contains the [Shizuku API](https://github.com/RikkaApps/Shizuku-API), copyright (c) 2021 RikkaW, MIT License. The SuperTuxKart clip in the README is CC BY-SA 4.0, the shooter demo clip CC BY 3.0, see [Credits](https://github.com/sanskar-singh111/MidFrame#credits).
