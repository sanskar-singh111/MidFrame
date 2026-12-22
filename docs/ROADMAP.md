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
  - After 10 minutes: **not tested** at full speed, because playback did not run at
    full speed in any test. The old +4% was measured in the slow state.
- What made it faster: 4 brightness samples per texture read, 8 vectors per block
  instead of 20 on the finest level, one vector per 2x2 pixels in the warp, no
  separate stats pass, one pyramid per frame, no copy of the input.
- Tried before: fewer warp candidates, 16 search samples, mediump (kept, at most
  0.24 dB lost in the check). Half-size HUD pass: saved 0.4 ms, lost 1.5 dB on
  `run`, dropped.
- Known: 3 coarse neighbours instead of 5 cost about 0.04 dB. 4 pyramid levels cost
  over 1 dB on fast turns.
- Performance hints: not supported by this phone, no session is given.
- Open: get the phone to keep the GPU clock up during playback, ask the decoder for
  a higher speed so that 720p video loses no frames, then the 10 minute run.

## Phase 3: live mode for offline games and emulators
- Screen capture in, overlay out, touch passes through to the game.
- Online competitive games are blocked in code: BGMI, PUBG Mobile, Free Fire, COD Mobile.
- On-screen meter that shows real fps, shown fps and added delay.
- Gate: measured tap-to-screen delay added is under 50 ms, filmed at 240 fps.

## Phase 4: small neural network (the AI/ML part)
- A tiny model that fixes only what the classic method gets wrong: covered areas,
  see-through buttons, thin objects.
- Trained on the bench scenes plus own recordings, run on the phone in 8-bit.
- Gate: at least 1 dB better on `flick` for at most 2 ms extra.

## Phase 5: ship
- Public repo, APK on GitHub Releases, 60 second demo, one-page write-up with
  phone measurements, including what failed.

## Extras, in order of value
1. Godot or Unity plugin. Inside an engine the exact motion is known, so there is
   no capture delay. This is how chip makers do it.
2. Auto quality: lower resolution when the phone heats up.
3. Auto pause: stop generating when the match quality drops.
4. 30 to 60 fps mode for heavy games, saving battery.
5. Compare page: same clip, engine on and off, with numbers.
