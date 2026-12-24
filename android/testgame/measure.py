"""Runs the test game on a phone over USB and works out the numbers from its logs.

    python3 android/testgame/measure.py gate            120 different frames per second, 60 s without touches
    python3 android/testgame/measure.py gate --swipe    the same with a swipe about every second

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
SETTLE = 3      # seconds left out at the start
LENGTH = 60     # seconds measured
MIN_FPS = 117   # 60 real frames and 57 generated ones
MIN_HZ = 115    # in every single second


def adb(*cmd, check=True):
    home = os.environ.get("ANDROID_HOME") or re.search(r"sdk\.dir=(.*)", (ROOT / "android/local.properties").read_text())[1]
    return subprocess.run([f"{home}/platform-tools/adb", *cmd], capture_output=True, text=True, check=check).stdout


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


def record(name, extras, swipe):
    """Runs the game for long enough and fetches its logs."""
    out = ROOT / "build/ingame"
    out.mkdir(parents=True, exist_ok=True)
    shell(f"am force-stop {APP}")
    shell(f"am start -W -n {APP}/.GameActivity {extras}")
    fingers = None
    if swipe:
        loop = f"for i in $(seq {SETTLE + LENGTH + 4}); do input swipe 900 540 1500 540 200; sleep 0.75; done"
        home = os.environ.get("ANDROID_HOME") or re.search(r"sdk\.dir=(.*)", (ROOT / "android/local.properties").read_text())[1]
        fingers = subprocess.Popen([f"{home}/platform-tools/adb", "shell", loop])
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
    for f in ("frames", "touches"):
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


ap = argparse.ArgumentParser()
ap.add_argument("what", choices=["gate"])
ap.add_argument("--swipe", action="store_true")
args = ap.parse_args()
sys.exit(not gate(args.swipe))
