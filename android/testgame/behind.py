"""Checks if a 60 fps game can run on a virtual display while the app's player is in front at 120 fps.

    python3 android/testgame/behind.py quiet                 60 s without touches
    python3 android/testgame/behind.py swipe                 60 s with a swipe about every second, on the phone's
                                                             screen and the same one passed on to the game
    python3 android/testgame/behind.py swipe --only screen   the swipes on the phone's screen only, or --only game

Turn off Wi-Fi and mobile data and leave the phone alone: a message or the volume button in the middle of a
run drops the screen to 60 Hz with scrcpy's display. focus.py has the fix, see docs/GAME_WINDOW.md.

scrcpy makes the virtual display and records it. The test game draws its frame number as blocks, so
every different picture that arrived there can be counted. Needs scrcpy, ffmpeg, the app and the
test game on the phone, and a 60 fps video where the app may read it:

    adb shell cp <video on the phone> /sdcard/Android/data/com.midframe.app/files/gate.mp4

The logs are kept in build/behind.
"""
import argparse
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "build/behind"
APP, GAME = "com.midframe.app", "com.midframe.testgame"
APP_FILES, GAME_FILES = (f"/sdcard/Android/data/{a}/files" for a in (APP, GAME))
WIDTH, HEIGHT = 1600, 720
SETTLE = 5          # seconds left out at the start
MIN_FPS = 57        # different game pictures per second
MIN_HZ = 115        # of the phone's screen, in every look and every second


def adb_path():
    home = os.environ.get("ANDROID_HOME") or re.search(r"sdk\.dir=(.*)", (ROOT / "android/local.properties").read_text())[1]
    return f"{home}/platform-tools/adb"


ADB = adb_path()


def shell(cmd, check=True):
    return subprocess.run([ADB, "shell", cmd], capture_output=True, text=True, errors="replace", check=check).stdout


def screen_mode():
    """The mode the phone's own screen is really in, from the system."""
    text = shell("dumpsys display | grep -m1 'DisplayDeviceInfo.*Built-in'")
    modes = dict(re.findall(r"\{id=(\d+), width=\d+, height=\d+, fps=([\d.]+)", text))
    return float(modes[re.search(r" modeId (\d+)", text)[1]])


def now_ns():
    """In the clock of the game's log, which stands still while the phone sleeps."""
    return int(re.search(r"Uptime: (\d+)", shell("dumpsys gfxinfo com.android.systemui | grep -m1 Uptime"))[1]) * 10**6


class VirtualDisplay:
    """scrcpy without a window on the computer. The display goes away with it."""

    def __init__(self, video, log):
        self.log = log
        self.process = subprocess.Popen(
            ["scrcpy", f"--new-display={WIDTH}x{HEIGHT}/320", "--no-playback", "--no-window", "--no-audio", "--no-control",
             "--no-power-on", "--no-vd-system-decorations", f"--record={video}"],
            stdout=open(log, "w"), stderr=subprocess.STDOUT, env={**os.environ, "ADB": ADB})
        end = time.time() + 15
        while time.time() < end and self.process.poll() is None:
            found = re.search(r"New display: .*\(id=(\d+)\)", Path(log).read_text())
            if found:
                self.id = int(found[1])
                return
            time.sleep(0.2)
        self.close()
        sys.exit("scrcpy made no virtual display:\n" + Path(log).read_text())

    def close(self):
        if self.process.poll() is None:
            self.process.terminate()
            self.process.wait(20)


def numbers(video):
    """The game's frame number in every recorded picture, -1 if it cannot be read. See frame_code.h."""
    crop = f"crop={WIDTH * 8 // 10}:8:{WIDTH // 10}:{HEIGHT * 955 // 1000 - 4}"
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(video), "-vf", f"{crop},scale=32:1:flags=area,format=gray",
                          "-fps_mode", "passthrough", "-f", "rawvideo", "-"], capture_output=True, check=True).stdout
    out = []
    for i in range(0, len(raw), 32):  # one byte per block
        bits = int("".join("1" if b > 127 else "0" for b in raw[i:i + 32]), 2)
        frame = bits >> 8 & 0xFFFFF
        out.append(frame if bits == 0xA0000000 | frame << 8 | (frame * 0x9E3779B1 & 0xFFFFFFFF) >> 24 else -1)
    return out


def pct(v, p):
    v = sorted(v)
    return v[round((len(v) - 1) * p)] if v else float("nan")


def run(name, seconds, swipes):
    OUT.mkdir(parents=True, exist_ok=True)
    video = OUT / f"{name}.mkv"
    shell(f"am force-stop {GAME}; am force-stop {APP}")
    seen = int(shell(f"stat -c %s {APP_FILES}/report.txt 2>/dev/null || echo 0"))
    display = VirtualDisplay(video, OUT / f"{name}_scrcpy.txt")
    fingers = None
    try:
        shell(f"am start -W --display {display.id} -n {GAME}/.GameActivity")
        shell(f"am start -W --display 0 -n {APP}/.PlayerActivity -d file://{APP_FILES}/gate.mp4")
        time.sleep(SETTLE)
        if swipes:
            each = "input -d 0 swipe 900 540 1500 540 200; " if "screen" in swipes else ""
            if "game" in swipes:
                each += f"input -d {display.id} swipe 600 360 1000 360 200; "
            loop = f"for i in $(seq {seconds + 4}); do {each}sleep {0.5 if len(swipes) == 2 else 0.75}; echo $i; done"
            fingers = subprocess.Popen([ADB, "shell", loop], stdout=open(OUT / f"{name}_swipes.txt", "w"))
        shell("dumpsys SurfaceFlinger --timestats -enable -clear")
        begin, modes, end = now_ns(), [], time.time() + seconds
        while time.time() < end:
            modes.append(screen_mode())
            time.sleep(max(0, min(3, end - time.time())))
        finish = now_ns()
        stats = shell("dumpsys SurfaceFlinger --timestats -dump")
        shell("dumpsys SurfaceFlinger --timestats -disable -clear")
        tasks = shell("dumpsys activity activities | grep -E '^Display #|topResumedActivity|ResumedActivity:'")
        time.sleep(2)  # both write their logs once per second
    finally:
        if fingers:
            fingers.terminate()
        display.close()
        shell(f"am force-stop {GAME}; am force-stop {APP}")
    (OUT / f"{name}_system.txt").write_text(stats)
    (OUT / f"{name}_tasks.txt").write_text(tasks)
    for f in ("frames", "touches"):
        (OUT / f"{name}_{f}.csv").write_text(shell(f"cat {GAME_FILES}/{f}.csv 2>/dev/null", check=False))
    (OUT / f"{name}_player.txt").write_text(shell(f"tail -c +{seen + 1} {APP_FILES}/report.txt"))
    (OUT / f"{name}_window.txt").write_text(f"{begin} {finish} {display.id} {' '.join(map(str, modes))}\n")
    return report(name, bool(swipes))


def report(name, swiped):
    begin, finish, vd, *modes = (OUT / f"{name}_window.txt").read_text().split()
    begin, finish, modes = int(begin), int(finish), list(map(float, modes))
    seconds = int((finish - begin) // 10**9)
    finish = begin + seconds * 10**9
    drawn, told = {}, []
    for line in open(OUT / f"{name}_frames.csv"):
        v = line.strip().split(",")
        if v[0] == "refresh":
            if begin + 10**9 <= int(v[1]) <= finish:
                told.append(float(v[2]))
        elif len(v) == 6:
            drawn[int(v[0])] = int(v[1])
    read = numbers(OUT / f"{name}.mkv")
    window = {n for n, t in drawn.items() if begin <= t < finish}
    arrived = window & set(read)
    per_second = [0] * seconds
    for n in arrived:
        per_second[(drawn[n] - begin) // 10**9] += 1
    times = sorted(drawn[n] for n in arrived)
    gaps = [(b - a) / 1e6 for a, b in zip(times, times[1:])]
    fps = len(arrived) / seconds
    print(f"{name}: {seconds} s, the first {SETTLE} s left out, virtual display {WIDTH}x{HEIGHT}")
    print(f"  game drew {len(window) / seconds:.2f} different frames per second")
    print(f"  different game frames on the virtual display: {fps:.2f} per second, slowest second {min(per_second)}, "
          f"{sum(s < MIN_FPS for s in per_second)} seconds under {MIN_FPS}")
    print(f"  recorded pictures {len(read)}, number not readable {read.count(-1)}")
    if gaps:
        print(f"  gap between them, when drawn: median {pct(gaps, .5):.2f} ms, 99th {pct(gaps, .99):.2f}, max {max(gaps):.2f}")
    if told:
        print(f"  refreshes the game was told about: {min(told):.1f} to {max(told):.1f} Hz over {len(told)} seconds")
    counts = {round(m): sum(round(x) == round(m) for x in modes) for m in modes}
    print(f"  phone's screen, from the system: {counts} (Hz: looks)")
    slow = [i for i, h in enumerate(told, 1) if h < MIN_HZ]
    if slow:
        print(f"  UNDER {MIN_HZ} Hz in {len(slow)} seconds, first in second {slow[0]}. Did something pop up on the phone?")

    # The player writes one line per second, without a time. The last ones belong to the 2 s after the window.
    lines = re.findall(r"screen ([\d.]+) Hz.*?shown (\d+) fps \((\d+) generated\)", (OUT / f"{name}_player.txt").read_text())
    lines = [(float(a), int(b), int(c)) for a, b, c in lines][-seconds - 2:-2] if len(lines) > 4 else []
    if lines:
        hz, shown, made = zip(*lines)
        print(f"  phone's screen, from the player: {min(hz):.1f} to {max(hz):.1f} Hz over {len(hz)} seconds")
        print(f"  player on the screen: {sum(shown) / len(shown):.2f} different pictures per second, slowest second {min(shown)}; "
              f"{sum(made) / len(made):.2f} generated, slowest second {min(made)}")
    stats = (OUT / f"{name}_system.txt").read_text()
    for what in ("totalFrames", "refreshRateSwitches", "missedFrames", "clientCompositionFrames"):
        found = re.search(rf"^{what} = (\d+)", stats, re.M)
        print(f"  system's count, {what}: {found[1] if found else '?'}")
    touches = [l.split(",") for l in open(OUT / f"{name}_touches.csv") if l.count(",") == 3]
    kinds = [t[1] for t in touches if begin <= int(t[0]) < finish]
    sent = len((OUT / f"{name}_swipes.txt").read_text().split()) if swiped else 0
    print(f"  swipes sent {sent}, seen by the game {kinds.count('swipe')}, other touches {len(kinds) - kinds.count('swipe')}")
    ok = bool(lines) and fps >= MIN_FPS and min(modes) >= MIN_HZ and min(hz) >= MIN_HZ
    print("  PASSED" if ok else "  FAILED")
    return ok


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("what", choices=["quiet", "swipe"])
    ap.add_argument("--only", choices=["screen", "game"], help="swipes in one of the two places only")
    ap.add_argument("--seconds", type=int, default=60, help="shorter, to try something out")
    ap.add_argument("--report", action="store_true", help="work out the last run again")
    args = ap.parse_args()
    label = args.what + (f"_{args.only}" if args.only else "") + ("" if args.seconds == 60 else "_short")
    places = (args.only,) if args.only else ("screen", "game")
    sys.exit(not (report(label, args.what == "swipe") if args.report else run(label, args.seconds, places if args.what == "swipe" else ())))
