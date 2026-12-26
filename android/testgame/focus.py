"""Step 1 of the game window: what drops the phone's screen to 60 Hz, and two ways to stop it.

    python3 android/testgame/focus.py plain --at 12:volume --seconds 24    the drop: a swipe about every second in
                                                                           the game, one volume press after 12 s
    python3 android/testgame/focus.py keepfocus --gate      the virtual display may not take the focus
    python3 android/testgame/focus.py refocus --gate        MidFrame's display gets the focus back after each swipe

--gate is 60 seconds of swipes with 5 volume presses and 5 notifications. It passes if the screen stays at
120 Hz or is back within 2 seconds each time, and the game keeps 57 different frames per second.

Like behind.py, but with its own virtual display, made by shell/Behind.java with the rights of the USB
shell. The app's player stands in for MidFrame. Turn off Wi-Fi and mobile data and leave the phone alone.
Needs JDK 17 (JAVA_HOME) and the Android SDK. The logs are kept in build/behind.
"""
import argparse
import os
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

from behind import ADB, APP, APP_FILES, GAME, GAME_FILES, HEIGHT, MIN_FPS, OUT, ROOT, WIDTH, pct, shell

SDK = Path(ADB).parents[1]
JAR = "/data/local/tmp/midframe_behind.jar"
BACK = 2.0      # seconds after which the screen has to be at 120 Hz again
GATE = [(3 + 6 * i, "volume" if i % 2 == 0 else "notify") for i in range(10)]


def build():
    out = OUT / "shell"
    out.mkdir(parents=True, exist_ok=True)
    sources, jar = [ROOT / "android/testgame/shell/Behind.java", ROOT / "android/shell/Host.java"], out / "behind.jar"
    if not jar.exists() or jar.stat().st_mtime < max(s.stat().st_mtime for s in sources):
        for old in out.rglob("*.class"):
            old.unlink()
        bin_ = f"{os.environ['JAVA_HOME']}/bin"
        subprocess.run([f"{bin_}/javac", "-nowarn", "-source", "17", "-target", "17", "-cp", f"{SDK}/platforms/android-36/android.jar",
                        "-d", str(out), *map(str, sources)], check=True, stderr=subprocess.DEVNULL)
        subprocess.run([f"{SDK}/build-tools/36.0.0/d8", "--min-api", "34", "--output", str(jar), *map(str, out.rglob("*.class"))],
                       check=True, env={**os.environ, "PATH": f"{bin_}:{os.environ['PATH']}"})
    subprocess.run([ADB, "push", str(jar), JAR], check=True, capture_output=True)


class Helper:
    def __init__(self, flags, log, bridge="", size=(WIDTH, HEIGHT)):
        self.process = subprocess.Popen([ADB, "shell", f"CLASSPATH={JAR} app_process / com.midframe.shell.Behind {size[0]} {size[1]} {320 * size[1] // HEIGHT} {flags} {bridge}"],
                                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, bufsize=1)
        self.id, self.area, self.ready = None, "", threading.Event()  # area: for am start, where on the display the game belongs
        self.reader = threading.Thread(target=self.read, args=(log,), daemon=True)
        self.reader.start()
        self.ready.wait(10)
        if self.id is None:
            self.close()
            sys.exit("the helper made no virtual display:\n" + Path(log).read_text()[:2000])

    def read(self, log):
        with open(log, "w", buffering=1) as f:
            for line in self.process.stdout:
                f.write(line)
                if line.startswith("area,"):
                    self.area = f"--task-display-area-feature-id {line.split(',')[2]}"
                if line.startswith("display,"):
                    self.id = int(line.split(",")[2])
                    self.ready.set()
        self.ready.set()

    def say(self, text):
        self.process.stdin.write(text + "\n")

    def close(self):
        if self.process.poll() is None:
            self.process.stdin.close()  # the helper ends with its input, and the display with the helper
            self.process.wait(10)
        self.reader.join(5)


def run(name, how, events, seconds, game, settle=6):
    build()
    log = OUT / f"{name}.csv"
    shell(f"am force-stop {game.split('/')[0]}; am force-stop {APP}")
    seen = int(shell(f"stat -c %s {APP_FILES}/report.txt 2>/dev/null || echo 0"))
    helper = Helper("keepfocus" if how == "keepfocus" else "plain", log)
    try:
        shell(f"am start -W --display {helper.id} -n {game}")
        shell(f"am start -W --display 0 -n {APP}/.PlayerActivity -d file://{APP_FILES}/gate.mp4")
        time.sleep(settle)
        helper.say(f"swipes 1000 {int(how == 'refocus')}")
        begin = time.time()
        for at, what in events:
            time.sleep(max(0, begin + at - time.time()))
            helper.say(what)
        time.sleep(max(0, begin + seconds - time.time()))
        helper.say("stop")
        time.sleep(1.5)
        helper.say("clear")
        time.sleep(0.5)
    finally:
        helper.close()
        shell(f"am force-stop {game.split('/')[0]}; am force-stop {APP}; rm -f {JAR}")
    touches = shell(f"cat {GAME_FILES}/touches.csv 2>/dev/null", check=False) if game.startswith(GAME) else ""
    (OUT / f"{name}_touches.csv").write_text(touches)
    (OUT / f"{name}_player.txt").write_text(shell(f"tail -c +{seen + 1} {APP_FILES}/report.txt"))


def report(name, seconds):
    rows = []
    for line in open(OUT / f"{name}.csv"):
        v = line.strip().split(",")
        if len(v) > 1 and v[1].isdigit():
            rows.append((v[0], int(v[1]), v[2:]))
        elif line.strip():
            print("  helper says:", line.strip()[:200])
    swipes = [t for w, t, _ in rows if w == "swipe"]
    begin, end = swipes[0] - 250 * 10**6, swipes[0] - 250 * 10**6 + seconds * 10**9
    s = lambda t: (t - begin) / 1e9
    before = lambda what, t: next((v for w, at, v in reversed(rows) if w == what and at <= t), ["?"])

    pictures = [(t, int(v[0]), v[1]) for w, t, v in rows if w == "picture" and begin <= t < end]
    numbered = [(t, n) for t, n, _ in pictures if n >= 0]
    per_second, seen = [0] * seconds, set()
    last = None
    for t, n, total in pictures:
        new = n not in seen if n >= 0 else total != last  # without a number: different from the one before
        seen.add(n)
        last = total
        per_second[int(s(t))] += new
    fps = sum(per_second) / seconds
    felt = [l.split(",") for l in open(OUT / f"{name}_touches.csv") if l.count(",") == 3]
    felt = sum(begin <= int(t) < end and kind == "swipe" for t, kind, *_ in felt)
    print(f"{name}: {seconds} s, {sum(begin <= t < end for t in swipes)} swipes sent to the game" + (f", {felt} seen by it" if numbered else ""))
    print(f"  different game frames {fps:.2f} per second, slowest second {min(per_second)}" + ("" if numbered else " (told apart by their picture, no frame number)"))

    modes = [(t, v[0]) for w, t, v in rows if w == "screen"]
    print("  screen:", ", ".join([f"{before('screen', begin)[0]} Hz at the start"] + [f"{m} Hz at {s(t):.2f} s" for t, m in modes if begin < t < end]))
    slow = 0
    for (t, m), (u, _) in zip(modes, modes[1:] + [(end, "")]):
        if m != "120":
            slow += max(0, min(u, end) - max(t, begin))
    print(f"  not at 120 Hz: {slow / 1e9:.2f} s in all")
    focus = [(t, v) for w, t, v in rows if w == "focus" and begin < t < end]
    print(f"  focus changes: {len(focus)}" + "".join(f"\n    {s(t):6.2f} s  display {v[0]} {v[-1]}" for t, v in focus[:6]) + ("\n    ..." if len(focus) > 6 else ""))
    ok = fps >= MIN_FPS and before("screen", begin)[0] == "120"
    for w, t, _ in rows:
        if w not in ("volume", "notify") or not begin <= t < end:
            continue
        f, g = before("focus", t), before("focus", t + 2 * 10**9)
        dropped = next((u for u, m in modes if t <= u < t + 5 * 10**9 and m != "120"), None)
        already = before("screen", t)[0] != "120"
        start = t if already else dropped
        back = next((u for u, m in modes if start and u > start and m == "120"), None)
        text = "stays at 120 Hz"
        if start:
            took = f"back after {(back - start) / 1e9:.2f} s" if back and back < end else "not back until the end"
            text = ("was not at 120 Hz already, " if already else f"drops after {(dropped - t) / 1e9:.2f} s, ") + took
            ok &= bool(back) and back < end and back - start <= BACK * 1e9
        print(f"  {s(t):6.2f} s {w}: focus on display {f[0]} {f[-1].split('/')[0]}, 2 s later {g[0]} {g[-1].split('/')[0]}; screen {text}")
    lines = re.findall(r"screen ([\d.]+) Hz.*?shown (\d+) fps \((\d+) generated\)", (OUT / f"{name}_player.txt").read_text())
    made = [int(c) for _, _, c in lines][-seconds - 2:-2]
    if made:
        print(f"  player: {sum(made) / len(made):.2f} generated frames per second, slowest second {min(made)}")
    print("  errors: " + "; ".join(str(v) for w, _, v in rows if w == "error") if any(w == "error" for w, _, _ in rows) else "  no errors in the helper")
    return ok


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("how", choices=["plain", "keepfocus", "refocus"])
    ap.add_argument("--gate", action="store_true", help="60 s with 5 volume presses and 5 notifications")
    ap.add_argument("--at", nargs="*", default=[], help="seconds:volume or seconds:notify")
    ap.add_argument("--seconds", type=int, default=24)
    ap.add_argument("--game", default=f"{GAME}/.GameActivity", help="package/activity")
    ap.add_argument("--name", help="of the logs")
    ap.add_argument("--report", action="store_true", help="work out the last run again")
    args = ap.parse_args()
    length = 60 if args.gate else args.seconds
    when = GATE if args.gate else [(float(a.split(":")[0]), a.split(":")[1]) for a in args.at]
    label = args.name or f"focus_{args.how}" + ("_gate" if args.gate else "")
    if not args.report:
        run(label, args.how, when, length, args.game)
    passed = report(label, length)
    print("  PASSED" if passed else "  FAILED")
    sys.exit(not passed)
