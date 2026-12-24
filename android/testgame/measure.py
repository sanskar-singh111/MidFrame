"""Runs the test game on a phone over USB and works out the numbers from its logs.

    python3 android/testgame/measure.py gate            120 different frames per second, 60 s without touches
    python3 android/testgame/measure.py gate --swipe    the same with a swipe about every second
    python3 android/testgame/measure.py on              60 fps game with MidFrame built in, 60 s
    python3 android/testgame/measure.py off             the same game with MidFrame switched off
    python3 android/testgame/measure.py long            10 minutes on battery: starts when the cable is pulled
    python3 android/testgame/measure.py long --fetch    its numbers, once the cable is back in
    python3 android/testgame/measure.py long --minutes 120             as long as you like, over USB
    python3 android/testgame/measure.py long --minutes 120 --fetch     its numbers, if the Mac was stopped

The long run over USB keeps the Mac awake (on a Mac), saves the phone's whole log, never lets the screen
be brighter than 30% and stops at 43 C. A hang does not end it. If the game itself has ended or has not
drawn for two minutes, its logs are saved and it is started again.

Install the test game first. The logs are kept in build/ingame. Needs the Android SDK
(ANDROID_HOME, or sdk.dir in android/local.properties).
"""
import argparse
import itertools
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import threading
import time
from datetime import datetime, timedelta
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
        if begin is None:
            begin = min(int(l[4]) for l in itertools.islice(self.lines(path), 500) if l[0] != "gpu" and int(l[4]) > 0) + SETTLE * 10**9
        self.begin, self.end, self.length = begin, begin + length * 10**9, length
        inside = False
        for l in self.lines(path):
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

    @staticmethod
    def lines(path):
        """Whole lines only: the last one is cut off if the game was stopped from outside."""
        with open(path) as f:
            for line in f:
                l = line.strip().split(",")
                if (len(l) == 6 or len(l) == 3 and l[0] == "gpu") and "" not in l:
                    yield l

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


def read_state(path):
    """state.csv of the game, one row per second."""
    names = ("t", "on", "left", "percent", "c", "mv", "uah", "plugged", "thermal")
    rows = [l.strip().split(",") for l in open(path)]
    return [dict(zip(names, map(float, l))) for l in rows if len(l) == len(names) and "" not in l]


def long_table(p, state, path):
    """One row per second. Returns generated frames, game frames and delays of each second."""
    made, game = p.per_second(p.made), p.per_second(p.game)
    delays, gpu = [[] for _ in made], [{} for _ in made]
    for r in p.game:
        if r[4] > 0:
            delays[(r[1] - p.begin) // 10**9].append((r[4] - r[1]) / 1e6)
    for t, part, ms in p.gpu_rows:
        gpu[(t - p.begin) // 10**9].setdefault(part, []).append(ms)
    k = 0
    with open(path, "w") as f:
        f.write("second,generated_shown,game_shown,gpu_midframe_median_ms,gpu_game_median_ms,delay_median_ms,battery_percent,battery_c,thermal_status\n")
        for i in range(p.length):
            middle = p.begin + (i + 0.5) * 1e9
            while k + 1 < len(state) and abs(state[k + 1]["t"] - middle) <= abs(state[k]["t"] - middle):
                k += 1
            s = state[k]
            f.write(f"{i + 1},{made[i]},{game[i]},{pct(gpu[i].get('midframe', []), .5):.2f},{pct(gpu[i].get('game', []), .5):.2f},"
                    f"{pct(delays[i], .5):.1f},{s['percent']:.0f},{s['c']:.1f},{s['thermal']:.0f}\n")
    return made, game, delays


def long_part(p, made, game, delays, what, a, seconds):
    g = [ms for t, part, ms in p.gpu_rows if part == "midframe" and a <= (t - p.begin) // 10**9 < a + seconds]
    print(f"  {what}: {sum(made[a:a + seconds]) / seconds:.2f} generated and {sum(game[a:a + seconds]) / seconds:.2f} game frames per second, "
          f"GPU midframe median {pct(g, .5):.2f}, 95th {pct(g, .95):.2f} ms, delay median {pct(sum(delays[a:a + seconds], []), .5):.1f} ms")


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
    state = read_state(out / "long_state.csv")
    state = [r for r in state if r["left"] >= 0]
    if not state or state[-1]["left"] > 0:
        sys.exit(f"The run is not complete: {state[-1]['left']:.0f} s were left" if state else "The run has not started.")
    length = 600
    p = Pictures(out / "long_frames.csv", int(state[0]["t"]), length)
    made, game, delays = long_table(p, state, out / "long.csv")
    print(f"long: {length} s, MidFrame on the whole time: {all(r['on'] for r in state)}, cable out the whole time: {not any(r['plugged'] for r in state)}")
    for what, a in (("first", 0), ("last", length - 60)):
        long_part(p, made, game, delays, f"{what} minute", a, 60)
    print(f"  all: {sum(made) / length:.2f} generated per second, slowest second {min(made)}, {sum(m < 57 for m in made)} seconds under 57; "
          f"cuts {p.cuts}, never shown {p.lost}, unknown {p.unknown}")
    stalls(out / "long_stalls.csv")
    first, last = state[0], state[-1]
    print(f"  battery {first['percent']:.0f}% to {last['percent']:.0f}%, {(first['uah'] - last['uah']) / 1000:.0f} mAh by the phone's own counter, "
          f"{first['c']:.1f} to {last['c']:.1f} C, highest {max(r['c'] for r in state):.1f} C, highest thermal status {max(r['thermal'] for r in state):.0f}")


# The long run over USB. The game knows nothing about it, everything is done from here.
USB = ROOT / "build/ingame/long_usb"
BRIGHTEST = 77       # of 255, about 30%
GIVE_UP = 120        # seconds without a new frame until the game is started again
GUARD = "/data/local/tmp/midframe_guard"
# Runs on the phone, in case the Mac or the cable drops out: stops the game when it gets too hot
# or the time is over, and puts the brightness back.
GUARD_SCRIPT = """echo $$ > %s.pid
while [ $(cut -d. -f1 /proc/uptime) -lt $1 ]; do
  t=$(dumpsys battery | sed -n 's/^  temperature: //p')
  [ ${t:-0} -ge $2 ] && break
  sleep 10
done
am force-stop %s
settings put system screen_brightness $3
settings put system screen_brightness_mode $4
rm -f %s.pid
""" % (GUARD, APP, GUARD)


def ask(cmd, seconds=20):
    """Like shell(), but None if the phone does not answer."""
    try:
        r = subprocess.run([adb_path(), "shell", cmd], capture_output=True, text=True, errors="replace", timeout=seconds)
    except subprocess.TimeoutExpired:
        return None
    return r.stdout if r.returncode == 0 else None


class PhoneLog(threading.Thread):
    """Writes the phone's log into a file, and goes on where it was if the cable drops out."""

    def __init__(self, path):
        super().__init__(daemon=True)
        self.path, self.done, self.process = path, False, None

    def run(self):
        since = "1"
        while not self.done:
            with open(self.path, "ab") as f:
                self.process = subprocess.Popen([adb_path(), "logcat", "-b", "main,system,crash,events", "-v", "threadtime", "-T", since],
                                                stdout=f, stderr=subprocess.DEVNULL)
                self.process.wait()
            with open(self.path, "rb") as f:
                f.seek(max(0, f.seek(0, 2) - 20000))
                times = re.findall(rb"^(\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}) ", f.read(), re.M)
            since = times[-1].decode() if times else "1"
            if not self.done:
                time.sleep(2)

    def stop(self):
        self.done = True
        if self.process:
            self.process.terminate()
        self.join(5)


class LongRun:
    def __init__(self, minutes, hottest):
        self.minutes, self.hottest = minutes, hottest
        self.part, self.told = 0, 0
        self.brightness, self.mode = 0, 0

    def note(self, text):
        line = f"{datetime.now():%Y-%m-%d %H:%M:%S} {text}"
        print(line, flush=True)
        with open(USB / "notes.txt", "a") as f:
            f.write(line + "\n")

    def save(self):
        keep = ("minutes", "hottest", "part", "brightness", "mode")
        (USB / "run.json").write_text(json.dumps({k: getattr(self, k) for k in keep}))

    def play(self):
        ask(f"am force-stop {APP}; am start -W -n {APP}/.MidFrameGame --ez midframe true")

    def pull(self):
        """The game's logs since its last start. Starting it again deletes them on the phone."""
        done = True
        for f in LOGS:
            if "yes" in (ask(f"[ -f {FILES}/{f}.csv ] && echo yes || echo no") or "yes"):
                done &= subprocess.run([adb_path(), "pull", f"{FILES}/{f}.csv", str(USB / f"{f}_{self.part}.csv")], capture_output=True).returncode == 0
        return done

    def go(self):
        if not re.search(r"^  temperature", ask("dumpsys battery") or "", re.M):
            sys.exit("No phone.")
        if USB.exists():
            shutil.rmtree(USB)
        USB.mkdir(parents=True)
        if sys.platform == "darwin":
            subprocess.Popen(["caffeinate", "-ims", "-w", str(os.getpid())])
        signal.signal(signal.SIGTERM, lambda *_: sys.exit(1))
        self.brightness, self.mode = (int(ask(f"settings get system screen_brightness{x}")) for x in ("", "_mode"))
        self.save()
        log = PhoneLog(USB / "phone.log")
        log.start()
        try:
            dimmed = min(self.brightness, BRIGHTEST)
            uptime = int(float(ask("cut -d' ' -f1 /proc/uptime")))
            subprocess.run([adb_path(), "shell", f"cat > {GUARD}.sh"], input=GUARD_SCRIPT, text=True, check=True)
            ask(f"setsid nohup sh {GUARD}.sh {uptime + int(self.minutes * 60) + 180} {int(self.hottest * 10)} {self.brightness} {self.mode} >/dev/null 2>&1 &")
            ask(f"settings put system screen_brightness_mode 0; settings put system screen_brightness {dimmed}")
            self.note(f"start: {self.minutes:g} minutes, brightness {self.brightness} -> {dimmed} of 255")
            self.play()
            self.watch(time.time() + self.minutes * 60 + SETTLE + 4)
        finally:
            self.finish()
            log.stop()
        self.report()

    def watch(self, end):
        size, grew, away, lost, turn = -1, time.time(), False, False, 0
        while time.time() < end:
            time.sleep(min(10, max(0, end - time.time())))
            turn += 1
            text = ask(f"dumpsys battery; echo pid $(pidof {APP}); echo size $(stat -c %s {FILES}/frames.csv 2>/dev/null); cat {FILES}/stalls.csv 2>/dev/null; [ -f {GUARD}.pid ] || echo guard ended")
            if text is None or "temperature" not in text:
                if not lost:
                    self.note("the phone does not answer")
                lost = True
                continue
            if lost:
                self.note("the phone is back")
                lost, grew = False, time.time()
            celsius = int(re.search(r"^  temperature: (\d+)", text, re.M)[1]) / 10
            if celsius >= self.hottest or "guard ended" in text:
                self.note(f"stopped: the battery has {celsius} C" + ("" if celsius >= self.hottest else ", the guard on the phone ended the run"))
                return
            stalls = [l for l in text.splitlines() if re.match(r"\d{4}-\d\d-\d\d ", l)]
            for l in stalls[self.told:]:
                self.note("stall: " + l)
            self.told = len(stalls)
            if turn % 6 == 0:  # once per minute
                front = APP in (ask("dumpsys activity activities | grep -m1 topResumedActivity") or APP)
                if front == away:
                    self.note("the game is in front again" if front else "something else is in front of the game")
                away = not front
            if turn % 60 == 0:
                self.note(f"{(end - time.time()) / 60:.0f} minutes left, battery {celsius} C, stalls in the log: {len(stalls)} lines")
            now = int(re.search(r"^size (\d*)", text, re.M)[1] or 0)
            alive = re.search(r"^pid \d", text, re.M)
            if now != size:
                size, grew = now, time.time()
            if alive and time.time() - grew < GIVE_UP:
                continue
            self.note("the game has ended, starting it again" if not alive else f"no new frame for {GIVE_UP} s, starting the game again")
            if self.pull():
                self.part, self.told, size, grew = self.part + 1, 0, -1, time.time()
                self.save()
                self.play()

    def finish(self):
        """Stops the game, fetches its logs and puts the brightness back. Can be repeated."""
        try:
            subprocess.run([adb_path(), "wait-for-device"], timeout=600)
        except subprocess.TimeoutExpired:
            self.note("no phone for 10 minutes. It stops by itself. Plug it in and use --fetch")
            sys.exit(1)
        time.sleep(1.5)  # the game writes its log once per second
        ask(f"am force-stop {APP}")
        if not self.pull():
            self.note("the game's logs could not be fetched, use --fetch")
        ask(f"[ -f {GUARD}.pid ] && kill $(cat {GUARD}.pid); rm -f {GUARD}.pid {GUARD}.sh; "
            f"settings put system screen_brightness {self.brightness}; settings put system screen_brightness_mode {self.mode}")
        self.note(f"end: brightness is {(ask('settings get system screen_brightness') or '?').strip()} of 255 again")

    def report(self):
        for f in LOGS:
            with open(USB / f"{f}.csv", "w") as whole:
                for i in range(self.part + 1):
                    if (USB / f"{f}_{i}.csv").exists():
                        text = open(USB / f"{f}_{i}.csv")
                        shutil.copyfileobj(text, whole)
                        whole.write("\n")  # the last line can be cut off
        state = read_state(USB / "state.csv")
        begin = Pictures(USB / "frames.csv", length=1).begin
        length = min(int(self.minutes * 60), int((state[-1]["t"] - begin) // 10**9))
        p = Pictures(USB / "frames.csv", begin, length)
        made, game, delays = long_table(p, state, USB / "seconds.csv")
        state = [r for r in state if begin <= r["t"] < p.end]
        ends = min(600, length // 2)
        print(f"long over USB: {length / 60:.1f} of {self.minutes:g} minutes, MidFrame on the whole time: {all(r['on'] for r in state)}, "
              f"the game had to be started again {self.part} times")
        long_part(p, made, game, delays, f"first {ends / 60:g} minutes", 0, ends)
        long_part(p, made, game, delays, f"last {ends / 60:g} minutes", length - ends, ends)
        gaps = [(b - a) / 1e6 for a, b in zip(p.times, p.times[1:])]
        print(f"  all: {sum(made) / length:.2f} generated per second, slowest second {min(made)}, {sum(m < 57 for m in made)} seconds under 57; "
              f"cuts {p.cuts}, never shown {p.lost}, longest gap between pictures {max(gaps):.0f} ms")
        self.hangs()
        print(f"  battery {state[0]['percent']:.0f}% to {state[-1]['percent']:.0f}%, {state[0]['c']:.1f} to {state[-1]['c']:.1f} C, "
              f"highest {max(r['c'] for r in state):.1f} C, highest thermal status {max(r['thermal'] for r in state):.0f}")

    def hangs(self):
        """Counts the stalls and cuts what the phone logged around each one out of its log."""
        found, open_ = [], None
        for l in open(USB / "stalls.csv"):
            l = l.strip().split(",")
            if len(l) != 6:
                continue
            at = datetime.strptime(l[0], "%Y-%m-%d %H:%M:%S")
            if l[3] == "began":
                open_ = [at, at, None, l[5]]
                found.append(open_)
            elif l[3] == "over" and open_:
                open_[1:] = [at, int(l[4]), open_[3]]
                open_ = None
            elif l[3] == "over":
                found.append([at - timedelta(milliseconds=int(l[4])), at, int(l[4]), l[5]])
            elif not any(b - timedelta(seconds=3) <= at <= e + timedelta(seconds=3) for b, e, _, _ in found):
                found.append([at - timedelta(milliseconds=int(l[4])), at, int(l[4]), "only the screen"])
        print(f"  hangs, more than 500 ms: {len(found)}")
        for begin, end, ms, doing in found:
            print(f"    {begin:%Y-%m-%d %H:%M:%S}: {'never ended' if ms is None else f'{ms} ms'}, {doing}")
        if not found:
            return
        driver = re.compile(r"mali|kbase|gpu|gles|egl|fence|TestGame|SurfaceFlinger|composer|BufferQueue|DEBUG|thermal|lowmemory", re.I)
        with open(USB / "phone.log", errors="replace") as log, open(USB / "hangs.txt", "w") as out:
            for l in log:
                if not re.match(r"\d\d-\d\d \d\d:\d\d:\d\d", l):
                    continue
                at = datetime.strptime(f"{found[0][0].year}-{l[:14]}", "%Y-%m-%d %H:%M:%S")
                if driver.search(l) and not re.search(r" adbd |avc: ", l) and any(b - timedelta(seconds=3) <= at <= e + timedelta(seconds=5) for b, e, _, _ in found):
                    out.write(l)
        print(f"    what the phone logged around them: {(USB / 'hangs.txt').relative_to(ROOT)}")


def long_usb_fetch():
    kept = json.loads((USB / "run.json").read_text())
    run = LongRun(kept["minutes"], kept["hottest"])
    run.part, run.brightness, run.mode = kept["part"], kept["brightness"], kept["mode"]
    run.finish()
    run.report()


ap = argparse.ArgumentParser()
ap.add_argument("what", choices=["gate", "on", "off", "long"])
ap.add_argument("--swipe", action="store_true")
ap.add_argument("--fetch", action="store_true")
ap.add_argument("--seconds", type=int, default=LENGTH, help="shorter, to try something out")
ap.add_argument("--minutes", type=float, help="long run over USB, for this long")
ap.add_argument("--hottest", type=float, default=43, help="the long run over USB stops at this battery temperature, C")
args = ap.parse_args()
LENGTH = args.seconds
if args.what == "gate":
    sys.exit(not gate(args.swipe))
elif args.what == "long" and args.minutes:
    long_usb_fetch() if args.fetch else LongRun(args.minutes, args.hottest).go()
elif args.what == "long":
    long_fetch() if args.fetch else long_start()
else:
    play(args.what == "on")
