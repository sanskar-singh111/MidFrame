# Roadmap

Each phase ends with a gate. If a gate fails, fix it or stop there. Do not start
the next phase on a failed gate.

## Phase 1: engine (done)
- Motion search, warp, HUD lock, scene cut check, test bench.
- Gate: beats blending and OpenCV optical flow on every moving scene. **Passed.**

## Phase 2: phone benchmark and smooth video player (built, half the gate passed)
- Android app that opens a video, runs the engine and plays it at 120 Hz.
- Shows GPU time per frame, temperature state and dropped frames.
- No screen capture, no overlay, no special permissions.
- Gate: under 4 ms GPU time per generated frame at 720p, still true after 10 minutes.
  At 120 Hz a frame slot is 8.3 ms and a game needs the rest of it.
  - Speed: **passed** at full GPU speed, 2.9 to 3.4 ms on a Mali-G610 MC6, down from
    11.3 to 11.5. But the phone often lowers the GPU clock because the engine is
    light. In 6 of 7 benchmark runs the median over all frames was 5.2 to 7.6 ms,
    and in playback it was 9.8 ms.
  - After 10 minutes: heat at full GPU speed is still **not tested**, because the
    phone did not run playback at full speed in any test.
- Playback for 10 minutes on battery at the phone's own low GPU clock: **passed**.
  59.0 of 60 generated frames per second in the last minute, 9.9 ms GPU median,
  battery 78% to 75% and 29.4 to 30.6 C.
- The player asks the decoder for twice the video's frame rate. This took 720p video
  from 39 to 43 generated frames per second to 58 to 59.
- What made it faster: 4 brightness samples per texture read, 8 vectors per block
  instead of 20 on the finest level, one vector per 2x2 pixels in the warp, no
  separate stats pass, one pyramid per frame, no copy of the input.
- Tried before: fewer warp candidates, 16 search samples, mediump (kept, at most
  0.24 dB lost in the check). Half-size HUD pass: saved 0.4 ms, lost 1.5 dB on
  `run`, dropped.
- Known: 3 coarse neighbours instead of 5 cost about 0.04 dB. 4 pyramid levels cost
  over 1 dB on fast turns.
- Performance hints: not supported by this phone, no session is given.
- Decided: the low GPU clock in playback stays. About 9.8 ms per frame is enough for
  60 to 120 fps video and it saves battery.
- Real gameplay (29 s of Dead Trigger 2, 30 to 60 fps): 28.0 dB, blend 23.7. About
  level with OpenCV DIS flow, not better. It exposed two bugs, both fixed: fast turns
  were taken for scene cuts, and the player skipped frame pairs with short gaps. The
  recording now plays at 58 generated frames per second.
- Second game (32 s of the Godot Third Person Shooter Demo, 30 to 60 fps): 28.1 dB, blend 24.1,
  again about level with DIS flow. The scene cut check fired on 6 of 960 pairs, all in very
  fast turns and all wrong.
- Third game (42 s of a BGMI recording, 30 to 60 fps, scored on a computer): 27.1 dB, blend 25.7,
  DIS flow about level. All 7 scene cuts it found are real, an eighth was missed until the check got
  the two extra signs below.
- Answered: why blending wins on 26% of the BGMI pairs, against 10 to 13% in the other two games.
  Mostly uneven frame spacing. MidFrame builds the exact middle, and where the hidden frame is within
  0.05 of it, MidFrame leads by 2.7 dB. More than 0.20 away blending leads by 0.4 dB.
- Open: playback dips when the video loops. In the 60 second test of v1.0 one second showed 38
  generated frames and the next 48, at the point where the 49 second recording starts over.
- Missed scene cuts: found in SuperTuxKart behind MidFrame, where one jump of the camera gave a torn
  frame. 25.1% of its blocks were lost, the limit is 29.5%. A lower limit alone would take fast turns
  for cuts, they reach the same share. Two more signs lower it only where they apply: the brightness
  of the whole picture changes, or the pair before had under 0.8% lost blocks. No GPU time that could
  be measured.
- Corrected: the first limit after a calm pair, 20%, did add a false cut. One BGMI pair, picture 2498,
  has 18.7 to 19.1% on an ARM computer but 19.7 to 20.3% on an x86 one, depending on where the run
  starts. Over 20% it counted as a cut, and that frame fell from 20.68 to 17.61 dB. Now the limit is 23%.
  All recordings were run again on ARM and on an emulated x86 computer, which has 19.6 to 20.2% for that
  pair. The most that one pair moved between the two and with the start was 2.2 points, so the limit
  has to be further than that from the highest normal pair. The price is found jumps in SuperTuxKart:

  | Limit after a calm pair | Found on ARM | Found on emulated x86 |
  |---|---|---|
  | none of this, v1.1 | 14 of 55 | 13 of 55 |
  | 20% | 42 | 43 |
  | 22% | 36 | 36 |
  | **23%** | **35** | **32** |

  With 23% no normal pair of the recordings turned into a cut on either computer: Dead Trigger 2, the
  shooter demo and BGMI at 30 to 60 fps and at 60 to 120, and SuperTuxKart. PSNR is the same, on BGMI
  0.01 dB better. The 7 false cuts that v1.1 has in the fastest turns are still there.
- Open: heat at full GPU speed, HUD parts that tear over a moving background and false scene
  cuts in the fastest turns, jumps between places that look alike (10 of 15 on two new SuperTuxKart
  tracks are still missed), more games, other phones.

## Phase 3: live mode for offline games and emulators (no-go on the test phone)
- Checked before building it: **no-go** on the iQOO Neo 7 with Android 16. The phone keeps
  its screen at 60 Hz while a 60 fps game runs, so generated frames cannot be shown.
  Asking from the overlay, the phone's game panel at 120 Hz and `min_refresh_rate` over
  USB did not change that. Numbers are in LIVE_MODE.md.
- Trial runs without generated frames: capture 58.6 to 59.6 fps, overlay never in the
  capture, median added delay 16.8 to 33.6 ms in the plain runs. These were not the
  planned official runs, which were dropped once the screen result was clear.
- Not built. It needs a phone that holds 120 Hz over a 60 fps game. The live test, a
  separate build, can check that.

The plan was:
- Screen capture in, overlay out, touch passes through to the game.
- Online competitive games are blocked in code: BGMI, PUBG Mobile, Free Fire, COD Mobile.
- On-screen meter that shows real fps, shown fps and added delay.
- Gate: measured tap-to-screen delay added is under 50 ms, filmed at 240 fps.

## Phase 4: first public release, v1.0 (in progress)
- APK on GitHub Releases, signed with a release key. No permissions, no services.
- The live test is a separate build type, and a check of the built APK proves it.
- README with demo and results first, phone measurements, and what failed.
- Gate: self-test, benchmark and 60 seconds of playback pass with the release APK on the phone.

## Phase 5: MidFrame inside a game (built, gate passed)
- The test game draws 60 fps, MidFrame builds the frames in between, and the game itself
  shows 120 fps. A button switches it on and off.
- No capture, no overlay, no accessibility service. The game owns its picture and its
  screen, so nothing has to be copied from another app.
- First question: does the phone hold 120 Hz when the game itself shows 120 fps? **Yes**,
  119 different frames per second for 60 seconds, without touches and with swipes.
- Goal: 57 generated frames per second. **Passed**, 59.5 in 60 seconds and 59.6 over 10 minutes
  on battery, 10.4 ms GPU median, 16.8 ms added delay, no heat, no stall. The scene is a small
  3D town with a fixed 60 second route. Numbers are in IN_GAME.md.
- MidFrame gets the scene without the HUD, and the game draws the HUD over every picture
  afterwards. That removed doubled and torn things behind the HUD. It only works when MidFrame
  is built into the game.
- Open: a version with a second OpenGL thread hung the GPU once, cause not known. It was
  replaced.
- Open: only 8.5 ms of added delay is possible, but then the phone shows 54 to 58 generated
  frames per second.
- Answered: the app's player asks after every frame if the GPU clock changed. In the test game that
  question alone cost 5 to 10 ms per frame. In the player it costs time but no frames, so it stays.
  Every run, 60 seconds each, `flick` as 720p video, over USB:

  | Engine | Asks | Blocked by it, per second | Generated frames per second | From the 4th second on | Missed, dropped | GPU median |
  |---|---|---|---|---|---|---|
  | 720p | every frame | 63 to 64 ms | 58.38, 59.18, 59.07 | 59.19, 59.18, 59.19 | 68, 30 / 0, 0 / 0, 0 | 9.8 ms |
  | 720p | once per second | 2 ms | 59.18, 59.17 | 59.23, 59.16 | 3, 0 / 0, 0 | 9.7 to 9.8 ms |
  | 720p | only at the end | 0 | 59.22, **52.10 with a GPU hang** | 59.19, 53.24 | 1, 0 / 364, 647 | 9.8 ms |
  | 1080p | every frame | 44 to 45 ms | 57.85, 59.12 | 59.18, 59.14 | 126, 68 / 7, 2 | 11.3 to 11.4 ms |
  | 1080p | once per second | 1 ms | 59.15, 59.07 | 59.16, 59.11 | 4, 1 / 4, 2 | 11.4 ms |

  - One question took 0.6 to 1.0 ms in the median and 16 ms at worst.
  - The first run of each batch started slowly, also when it asked only at the end. That explains
    58.38 and 57.85. From the fourth second on no run missed more than one frame, except the one
    with the hang.
  - The benchmark is another reason to ask per frame. The driver marked 493 to 731 timings per
    size, so asking less often would mark nearly all of them.
- Open: the GPU hung for 7.8 seconds in the player, in one of the two runs that asked only at the
  end. The driver reported a lost device and started again by itself. It resembles the hang of the
  test game: two OpenGL contexts in one app, here the player's and Android's own for the text. But
  the test game did ask after every frame when it hung, in both of its threads, so asking less often
  is not what the two have in common. One hang each does not prove a cause.
- Looked for the hang in the test game for two hours over USB: it did not come back, 59.6 generated
  frames per second on average. That does not prove that it is fixed, the cause is still open.
- Open: battery use of MidFrame itself, real fingers instead of swipes over USB, a game that
  is heavy for the GPU, other phones.

## Game window: a game on a virtual display behind MidFrame (steps 1 to 3 of 5 passed, step 4 not in real play, 5a to 5c of step 5 passed, an app of its own in v1.2)
- Turns the failed live mode around: MidFrame is in front and shows 120 fps, the game runs behind it.
- First question: does the phone hold 120 Hz then, and does the game keep its 60 fps? **Yes**, 60 seconds each
  without touches and with swipes, 59.5 to 59.6 different game frames per second. The player stood in for
  MidFrame. Numbers are in GAME_WINDOW.md.
- Step 1, solved: a press of the volume button or a message dropped the screen to 60 Hz, because a touch had given
  the focus to the game's display. A display that may not take the focus stayed at 120 Hz through 5 presses and
  5 messages in 60 seconds.
- Step 2, passed: the game draws straight into MidFrame, which showed 59.2 generated frames per second for 60 seconds, with
  touches, volume presses and messages. Goal 57. Added delay 39.9 ms, goal under 50. The test game is light.
- Step 3, passed: every finger reaches the game in order, also two and three at once and with real hands, 0.4 ms later than
  without MidFrame.
- Step 4, not in real play: a heavy 3D game with lower graphics got 59.05 generated frames per second on a fixed route and 58.12
  over 10 minutes, but 52.79 played by hand, and 54 at 44 °C. No GPU hang. It works for games that need up to 10 ms of
  GPU time per frame on this phone.
- **For light and medium games only**, decided after step 4.
- A game from the Play Store, passed: SuperTuxKart offline with its limit of 60 fps, 59.25 generated frames per second, 23.7 ms more delay than
  the game alone. 59.41 over 10 minutes, up to 41 °C, no GPU hang. Two minutes by hand with the version before: 58.57 and 20.0 ms. The real volume button, pressed five times, left the screen at 120 Hz.
- The delay: pictures waited in the game's own queue. The helper now holds the game at exactly 60 Hz, so Android keeps
  that queue short. Goal: under 25 ms more than the game alone. Met with a frame limiter in the game, 23.7 ms. **Missed without one**, 25.7 ms
  instead of 51.1 before.
- Decided: every picture gets 21 ms until its generated frame. The shorter 13 ms saved up to 6 ms of delay but lost too many frames in real play.
- Stuck at 60 Hz, solved: MidFrame notices it and takes the focus back, 0.24 s after a forced drop. 0 of 100 starts were bad. Why it
  happens is still not known.
- Open: the shooter demo with the shorter queue, the HUD in generated frames, jumps of the camera that are still not seen as a cut, 20 of 55.
- Step 5, without a computer. The gate passed: Shizuku 13.6 starts on the phone alone through wireless debugging, survives 11.5 minutes locked with Wi-Fi off, and its
  process makes the same display, holds the game at 60 Hz (59.58 pictures per second) and passes on a swipe. A separate
  build, only for a fixed list of offline games. A risk stays: Google may block debugging from a phone to itself.
- Step 5b, passed: MidFrame makes the display and starts the game itself, with the help of Shizuku. The three cases measured over USB and with Shizuku on the same day: 59.00, 59.22 and 59.47 generated
  frames per second, the added delay at most 1.7 ms from USB, 120 Hz through 5 volume presses and 5 messages. After the home button and after a lock the same game goes on. When MidFrame is
  killed, the game and its display are gone within 3 seconds. Locking first left a black screen, which is fixed.
- Step 5c, passed: 4 minutes and 5 seconds from the start of the phone to a race, without a computer, with Shizuku already paired. Then SuperTuxKart by hand for 10 minutes on battery with its default
  settings: 59.28 generated frames per second, 120 Hz all the time, no GPU hang, 24.7 ms more delay than the game alone, up to 42 °C on the skin sensor. The test app has a plain start screen with an
  icon now, and a game opened with its own icon brings MidFrame back.
- Step 5d, the smallest version, for v1.2: a signed build of its own, the steps for the first start of Shizuku on the start screen, only games on the list that everyone can install.
  Open: somebody who follows these steps from the beginning, a design, settings, other phones.

## Phase 6: small neural network (the AI/ML part)
- A tiny model that fixes only what the classic method gets wrong: covered areas,
  see-through buttons, thin objects.
- Trained on the bench scenes plus own recordings, run on the phone in 8-bit.
- Gate: at least 1 dB better on `flick` for at most 2 ms extra.

## Extras, in order of value
1. Godot or Unity plugin, the next step after phase 5. Inside an engine the exact motion
   is known, so there is no capture delay. This is how chip makers do it.
2. Auto quality: lower resolution when the phone heats up.
3. Auto pause: stop generating when the match quality drops.
4. 30 to 60 fps mode for heavy games, saving battery.
5. Compare page: same clip, engine on and off, with numbers.
