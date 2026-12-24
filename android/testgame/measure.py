"""Runs the test game on a phone over USB and works out the numbers from its logs.

    python3 android/testgame/measure.py gate            120 different frames per second, 60 s without touches
    python3 android/testgame/measure.py gate --swipe    the same with a swipe about every second
    python3 android/testgame/measure.py on              60 fps game with MidFrame built in, 60 s
    python3 android/testgame/measure.py off             the same game with MidFrame switched off
    python3 android/testgame/measure.py long            10 minutes on battery: starts when the cable is pulled
    python3 android/testgame/measure.py long --fetch    its numbers, once the cable is back in

Install the test game first. The logs are kept in build/ingame. Needs the Android SDK
(ANDROID_HOME, or sdk.dir in android/local.properties).
"""
import argparse
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = "com.midframe.testgame"
FILES = f"/sdcard/Android/data/{APP}/files"
LOGS = ("frames", "touches", "state", "stalls")
SETTLE = 3      # seconds left out at the start
LENGTH = 60     # seconds measured
MIN_FPS = 117   # 60 real frames and 57 generated ones
MIN_HZ = 115    # in every single second


def adb_path():
    home = os.environ.get("ANDROID_HOME") or re.search(r"sdk\.dir=(.*)", (ROOT / "android/local.properties").read_text())[1]
    return f"{home}/platform-tools/adb"


def adb(*cmd, check=True):
    return subprocess.run([adb_path(), *cmd], capture_output=True, text=True, check=check).stdout


def shell(cmd, check=True):
    return adb("shell", cmd, check=check)


def pct(v, p):
    v = sorted(v)
    return v[round((len(v) - 1) * p)] if v else float("nan")


def screen_mode():
    """The mode the display is really in, from the system and not from the game."""
    text = shell("dumpsys display | grep -m1 'DisplayDeviceInfo.*Built-in'")
    modes = dict(re.findall(r"\{id=(\d+), width=\d+, height=\d+, fps=([\d.]+)", text))
    return float(modes[re.search(r" modeId (\d+)", text)[1]])


def record(name, extras, swipe=False):
    """Runs the game for long enough and fetches its logs."""
    out = ROOT / "build/ingame"
    out.mkdir(parents=True, exist_ok=True)
    shell(f"am force-stop {APP}")
    shell(f"am start -W -n {APP}/.GameActivity {extras}")
    fingers = None
    if swipe:
        loop = f"for i in $(seq {SETTLE + LENGTH + 4}); do input swipe 900 540 1500 540 200; sleep 0.75; done"
        fingers = subprocess.Popen([adb_path(), "shell", loop])
    time.sleep(SETTLE)
    shell("dumpsys SurfaceFlinger --timestats -enable -clear")
    modes, end = [], time.time() + LENGTH
    while time.time() < end:
        modes.append(screen_mode())
        time.sleep(max(0, min(3, end - time.time())))
    stats = shell("dumpsys SurfaceFlinger --timestats -dump")
    shell("dumpsys SurfaceFlinger --timestats -disable -clear")
    time.sleep(3)  # the game writes its log once per second
    if fingers:
        fingers.terminate()
    front = APP in shell("dumpsys activity activities | grep -m1 topResumedActivity")
    shell(f"am force-stop {APP}")
    for f in LOGS:
        (out / f"{name}_{f}.csv").write_text(shell(f"cat {FILES}/{f}.csv 2>/dev/null", check=False))
    (out / f"{name}_system.txt").write_text(stats)
    if not front:
        sys.exit("The game was not in front at the end. The run does not count.")
    return out, modes, stats


def gate(swipe):
    name = "gate_swipe" if swipe else "gate_quiet"
    out, modes, stats = record(name, "--ez gate true", swipe)
    frames, refresh = [], []
    for line in open(out / f"{name}_frames.csv"):
        v = line.strip().split(",")
        if v[0] == "refresh":
            refresh.append((int(v[1]), float(v[2])))
        elif len(v) == 6:
            frames.append((int(v[0]), int(v[5])))
    begin = min(t for _, t in frames if t > 0) + SETTLE * 10**9
    end = begin + LENGTH * 10**9
    seen = [(n, t) for n, t in frames if begin <= t < end]
    inside = [t for _, t in frames if seen[0][0] <= _ <= seen[-1][0]]
    times = sorted(t for _, t in seen)
    seconds = [0] * LENGTH
    for t in times:
        seconds[(t - begin) // 10**9] += 1
    gaps = [(b - a) / 1e6 for a, b in zip(times, times[1:])]
    hz = [h for t, h in refresh if begin + 10**9 <= t <= end]
    touches = [l.split(",") for l in open(out / f"{name}_touches.csv") if l.strip()]
    kinds = [t[1] for t in touches if begin <= int(t[0]) < end]

    fps = len({n for n, _ in seen}) / LENGTH
    print(f"{name}: {LENGTH} s, the first {SETTLE} s left out")
    print(f"  different frames on the screen: {fps:.2f} per second, slowest second {min(seconds)}, "
          f"{sum(s < MIN_FPS for s in seconds)} seconds under {MIN_FPS}")
    print(f"  never shown {sum(t == -1 for t in inside)}, screen time unknown {sum(t < -1 for t in inside)}, "
          f"two at the same time {len(times) - len(set(times))}")
    print(f"  gap between screen times: median {pct(gaps, .5):.2f} ms, 1st {pct(gaps, .01):.2f}, 99th {pct(gaps, .99):.2f}, "
          f"max {max(gaps):.2f}; {sum(g > 12.5 for g in gaps)} longer than one refresh")
    print(f"  refreshes the game was told about: {min(hz):.1f} to {max(hz):.1f} Hz over {len(hz)} seconds")
    print(f"  screen mode, from the system: {sorted(set(round(m) for m in modes))} Hz in {len(modes)} looks")
    print(f"  touches: {len(kinds)} " + ", ".join(f"{kinds.count(k)} {k}" for k in sorted(set(kinds))))
    histogram = re.search(r"presentToPresent histogram is as below:\n(.*)", stats)[1]
    steps = {int(a): int(b) for a, b in re.findall(r"(\d+)ms=(\d+)", histogram) if int(b)}
    print(f"  system's own count, about the same {LENGTH} s: {re.search(r'totalFrames = ([0-9]+)', stats)[1]} pictures, "
          f"{re.search(r'refreshRateSwitches = ([0-9]+)', stats)[1]} refresh rate switches, gaps in ms {steps}")
    ok = (fps >= MIN_FPS and min(hz) >= MIN_HZ and len(hz) >= LENGTH - 2 and min(modes) >= MIN_HZ
          and (kinds.count("swipe") >= LENGTH * 0.75 if swipe else not kinds))
    print("  PASSED" if ok else "  FAILED")
    return ok


class Pictures:
    """A log of the game with MidFrame in it, from its first picture on the screen plus some seconds to settle."""

    def __init__(self, path, begin=None, length=None):
        length = length or LENGTH
        rows, self.gpu, self.gpu_rows, tick = [], {}, [], 0
        lines = [l.strip().split(",") for l in open(path)]
        lines = [l for l in lines if len(l) == 6 or len(l) == 3 and l[0] == "gpu"]
        if begin is None:
            begin = min(int(l[4]) for l in lines if l[0] != "gpu" and int(l[4]) > 0) + SETTLE * 10**9
        self.begin, self.end, self.length = begin, begin + length * 10**9, length
        inside = False
        for l in lines:
            if l[0] == "gpu":  # belongs to a picture a few lines up
                if inside:
                    self.gpu.setdefault(l[1], []).append(float(l[2]))
                    self.gpu_rows.append((tick, l[1], float(l[2])))
                continue
            tick = int(l[1])
            inside = begin <= tick < self.end
            if inside:
                rows.append((l[0], *map(int, l[1:])))
        self.game = [r for r in rows if r[0] == "game"]
        self.made = [r for r in rows if r[0] == "generated"]
        self.times = sorted(r[4] for r in rows if begin <= r[4] < self.end)
        self.unknown = sum(r[4] < -1 for r in rows)
        self.lost = sum(r[4] == -1 for r in rows)
        self.cuts = sum(r[5] for r in self.made)

    def per_second(self, rows):
        out = [0] * self.length
        for r in rows:
            if self.begin <= r[4] < self.end and not r[5]:
                out[(r[4] - self.begin) // 10**9] += 1
        return out

    def delays(self):
        """From the refresh signal at which the game began a frame to that frame on the screen, ms."""
        return [(r[4] - r[1]) / 1e6 for r in self.game if r[4] > 0]


def spread(v):
    return f"median {pct(v, .5):.2f}, 5th {pct(v, .05):.2f}, 95th {pct(v, .95):.2f}, max {max(v):.2f} ms"


def stalls(path):
    """What the game wrote down when it or the screen stood still for more than 500 ms."""
    lines = [l.strip().split(",") for l in open(path) if l.strip()]
    print(f"  stalls longer than 500 ms:{'' if lines else ' none'}")
    for day, _, second, what, ms, doing in lines:
        print(f"    {day}, {float(second):.1f} s after the start: {what} {ms} ms {doing}")


def play(on):
    name = "midframe_on" if on else "midframe_off"
    out, modes, _ = record(name, f"--ez midframe {'true' if on else 'false'}")
    p = Pictures(out / f"{name}_frames.csv")
    made, game = p.per_second(p.made), p.per_second(p.game)
    gaps = [(b - a) / 1e6 for a, b in zip(p.times, p.times[1:])]
    print(f"{name}: {p.length} s, the first {SETTLE} s left out")
    print(f"  generated frames on the screen: {sum(made) / p.length:.2f} per second, slowest second {min(made)}")
    print(f"  game frames on the screen: {sum(game) / p.length:.2f} per second, slowest second {min(game)}")
    print(f"  taken for a scene cut {p.cuts}, never shown {p.lost}, screen time unknown {p.unknown}")
    print(f"  gap between pictures: {spread(gaps)}")
    print(f"  start of a game frame to the screen: {spread(p.delays())}")
    for part, v in p.gpu.items():
        print(f"  GPU {part}: {spread(v)}, {len(v)} values")
    print(f"  screen mode, from the system: {sorted(set(round(m) for m in modes))} Hz in {len(modes)} looks")
    stalls(out / f"{name}_stalls.csv")
    touches = (out / f"{name}_touches.csv").read_text().strip()
    if touches:
        print(f"  TOUCHED during the run: {touches.count(chr(10)) + 1} times")


def long_start():
    shell(f"am force-stop {APP}")
    shell(f"am start -W -n {APP}/.GameActivity --ez midframe true --ez long true")
    print("The game waits. Pull the cable and leave the phone alone. The run starts 5 seconds later,\n"
          "counts down from 600 on the screen and ends with DONE. Then plug it in and use --fetch.")


def long_fetch():
    out = ROOT / "build/ingame"
    out.mkdir(parents=True, exist_ok=True)
    for f in LOGS:
        (out / f"long_{f}.csv").write_text(shell(f"cat {FILES}/{f}.csv 2>/dev/null", check=False))
    names = ("t", "on", "left", "percent", "c", "mv", "uah", "plugged", "thermal")
    state = [dict(zip(names, map(float, l.split(",")))) for l in open(out / "long_state.csv")]
    state = [r for r in state if r["left"] >= 0]
    if not state or state[-1]["left"] > 0:
        sys.exit(f"The run is not complete: {state[-1]['left']:.0f} s were left" if state else "The run has not started.")
    length = 600
    p = Pictures(out / "long_frames.csv", int(state[0]["t"]), length)
    made, game = p.per_second(p.made), p.per_second(p.game)
    delays, gpu = [[] for _ in made], [{} for _ in made]
    for r in p.game:
        if r[4] > 0:
            delays[(r[1] - p.begin) // 10**9].append((r[4] - r[1]) / 1e6)
    for t, part, ms in p.gpu_rows:
        gpu[(t - p.begin) // 10**9].setdefault(part, []).append(ms)
    with open(out / "long.csv", "w") as f:
        f.write("second,generated_shown,game_shown,gpu_midframe_median_ms,gpu_game_median_ms,delay_median_ms,battery_percent,battery_c,thermal_status\n")
        for i in range(length):
            s = min(state, key=lambda r: abs(r["t"] - p.begin - (i + 0.5) * 1e9))
            f.write(f"{i + 1},{made[i]},{game[i]},{pct(gpu[i].get('midframe', []), .5):.2f},{pct(gpu[i].get('game', []), .5):.2f},"
                    f"{pct(delays[i], .5):.1f},{s['percent']:.0f},{s['c']:.1f},{s['thermal']:.0f}\n")
    print(f"long: {length} s, MidFrame on the whole time: {all(r['on'] for r in state)}, cable out the whole time: {not any(r['plugged'] for r in state)}")
    for what, a in (("first", 0), ("last", length - 60)):
        g = [ms for t, part, ms in p.gpu_rows if part == "midframe" and a <= (t - p.begin) // 10**9 < a + 60]
        print(f"  {what} minute: {sum(made[a:a + 60]) / 60:.2f} generated and {sum(game[a:a + 60]) / 60:.2f} game frames per second, "
              f"GPU midframe median {pct(g, .5):.2f}, 95th {pct(g, .95):.2f} ms, delay median {pct(sum(delays[a:a + 60], []), .5):.1f} ms")
    print(f"  all: {sum(made) / length:.2f} generated per second, slowest second {min(made)}, {sum(m < 57 for m in made)} seconds under 57; "
          f"cuts {p.cuts}, never shown {p.lost}, unknown {p.unknown}")
    stalls(out / "long_stalls.csv")
    first, last = state[0], state[-1]
    print(f"  battery {first['percent']:.0f}% to {last['percent']:.0f}%, {(first['uah'] - last['uah']) / 1000:.0f} mAh by the phone's own counter, "
          f"{first['c']:.1f} to {last['c']:.1f} C, highest {max(r['c'] for r in state):.1f} C, highest thermal status {max(r['thermal'] for r in state):.0f}")


ap = argparse.ArgumentParser()
ap.add_argument("what", choices=["gate", "on", "off", "long"])
ap.add_argument("--swipe", action="store_true")
ap.add_argument("--fetch", action="store_true")
ap.add_argument("--seconds", type=int, default=LENGTH, help="shorter, to try something out")
args = ap.parse_args()
LENGTH = args.seconds
if args.what == "gate":
    sys.exit(not gate(args.swipe))
elif args.what == "long":
    long_fetch() if args.fetch else long_start()
else:
    play(args.what == "on")
