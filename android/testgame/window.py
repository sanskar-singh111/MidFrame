"""Step 2 of the game window: a game draws straight into MidFrame, which shows it with generated frames.

    python3 android/testgame/window.py alone             games without MidFrame, for comparison
    python3 android/testgame/window.py on                behind MidFrame, 60 seconds
    python3 android/testgame/window.py on --events       with 5 volume presses and 5 messages as well

Passes with 57 generated frames per second on the screen, a screen that stays at 120 Hz, and less than 50 ms of
added delay. The delay is from the moment the game hands over a picture until it is on the screen, and
"added" is how much more that is than with the game alone.

    python3 android/testgame/window.py alone --game tps  a heavy game, first without MidFrame
    python3 android/testgame/window.py on --game tps [--size 1280x576]

Games without a frame number: the system says when each picture was handed over, when the GPU was done with it and,
for "alone", when it was on the screen. Which of them arrived in MidFrame is worked out from the times. With the test game,
which has numbers, the report says how often that is right.

Needs the "gamewindow" build of the app and the test game on the phone, and what focus.py needs. Turn off Wi-Fi and
mobile data and leave the phone alone. The logs are kept in build/behind.
"""
import argparse
import bisect
import re
import subprocess
import sys
import time

from behind import ADB, GAME, GAME_FILES, OUT, pct, shell
from focus import GATE, JAR, Helper, build

WINDOW = "com.midframe.app.gamewindow"
FILES = f"/sdcard/Android/data/{WINDOW}/files"
SETTLE = 5
MIN_FPS, MAX_DELAY = 57, 50
# Package/activity, seconds until it can be played, touches: [every ms, paths of shell/Behind.java]
GAMES = {
    "test": (f"{GAME}/.GameActivity", SETTLE, "1000 0"),
    # Looks to the right, then to the left, while the demo walks its own route through the level. The same way every time,
    # which matters: a view of the whole hall costs twice the GPU time of a wall.
    "tps": ("com.midframe.tpsdemo/com.godot.game.GodotAppLauncher", 20, "1000 0 0.5,0.4,0.62,0.41,0 0.62,0.4,0.5,0.41,0"),
}


def spread(v):
    return f"median {pct(v, .5):.1f}, 5th {pct(v, .05):.1f}, 95th {pct(v, .95):.1f}, max {max(v):.1f} ms, {len(v)} values" if v else "no values"


def game_log(name):
    """Frame number: when it was handed over and when it was on the game's own display, ns."""
    out = {}
    for line in open(OUT / f"{name}_game.csv"):
        v = line.strip().split(",")
        if len(v) == 6 and "" not in v:
            out[int(v[0])] = int(v[1]), int(v[5])
    return out
# The demo reads this file when it starts. Normal is 0.6 of the resolution for the 3D part, glow, and lamps up to 22 m away.
TPS_FOLDER = "/sdcard/Android/data/com.midframe.tpsdemo/files/Download"
TPS_FILE = f"{TPS_FOLDER}/phone.cfg"
TPS_ROUTE = "auto=true\\nseconds=2000.0\\nname=\"window\"\\n"
# Without the route: walks with the stick at the lower left, looks right, walks, looks left.
TPS_FREE = "1000 0 0.1375,0.75,0.1375,0.63,500 0.5,0.4,0.62,0.41,0 0.1375,0.75,0.1375,0.63,500 0.62,0.4,0.5,0.41,0"
TPS_LOW = "scale=0.5\\nglow=false\\nlight_distance=12.0\\n"


class Watch:
    """What the system knows about the game's own pictures, and the temperatures, every second into a file."""
    def __init__(self, package, log):
        names = re.findall(r"RequestedLayerState\{(.*?) parentId=", shell("dumpsys SurfaceFlinger --list"))
        best = max((n for n in names if package in n and not re.match(r"ActivityRecord|Window:|Task", n)),
                   key=lambda n: self.newest(shell(f"dumpsys SurfaceFlinger --latency '{n}'")), default=None)
        if best is None:
            sys.exit(f"{package} shows nothing")
        self.layer = best
        self.process = subprocess.Popen([ADB, "shell", f"""i=0; while true; do dumpsys SurfaceFlinger --latency '{best}'; if [ $((i % 10)) = 0 ]; then
            dumpsys thermalservice | sed -n '/from HAL/,/cooling/p' | grep -E 'mValue=.*mName=(GPU|SKIN|BATTERY)'; fi; i=$((i+1)); sleep 1; done"""],
                                        stdout=open(log, "w"), stderr=subprocess.DEVNULL)

    @staticmethod
    def newest(text):
        return max((int(v[0]) for v in map(str.split, text.splitlines()) if len(v) == 3), default=0)

    def close(self):
        time.sleep(1.2)
        self.process.terminate()
        self.process.wait(5)


def watched(name):
    """Pictures as (handed over, GPU done, on the display or 0), ns, and temperatures as (ns, what, degrees)."""
    pictures, heat, now = {}, [], 0
    for line in open(OUT / f"{name}_layer.txt"):
        v = line.split()
        if len(v) == 3 and v[0].isdigit() and int(v[0]) and int(v[2]) < 2**62:
            now = max(now, int(v[0]))
            pictures[int(v[0])] = int(v[2]), int(v[1]) if int(v[1]) < 2**62 else 0
        elif "mValue=" in line:
            m = re.search(r"mValue=([\d.]+).*mName=(\w+)", line)
            heat.append((now, m[2], float(m[1])))
    return [(q, *pictures[q]) for q in sorted(pictures)], heat


def alone(seconds):
    """Twice in front without MidFrame. The plain test game leaves the screen at 60 Hz and its pictures wait in a
    queue. The town game with MidFrame switched off asks for 120 Hz, which is the shortest way to the screen."""
    for name, extra in (("alone60", ""), ("alone120", "--ez midframe false")):
        shell(f"am force-stop {GAME}; am start -W -n {GAME}/.GameActivity {extra}")
        time.sleep(SETTLE + seconds + 1)
        (OUT / f"{name}_game.csv").write_text(shell(f"cat {GAME_FILES}/frames.csv"))
    shell(f"am force-stop {GAME}")


def alone_delays(name, seconds=20):
    """From handing a picture over until it is on the screen, ms."""
    out = []
    for line in open(OUT / f"{name}_game.csv"):
        v = line.strip().split(",")
        if len(v) == 6 and "" not in v:
            out.append((int(v[2]), int(v[4])) if v[0] == "game" else (int(v[1]), int(v[5])))
    begin = min(q for q, _ in out) + SETTLE * 10**9
    return [(s - q) / 1e6 for q, s in out if s > 0 and begin <= q < begin + seconds * 10**9]


def alone_game(name, args):
    """Another game in front without MidFrame, as somebody would play it. Not touched."""
    activity, settle, _ = GAMES[args.game]
    package = activity.split("/")[0]
    if args.game == "tps":
        shell(f"printf '[phone]\\n{TPS_ROUTE}' > {TPS_FILE}; chmod 666 {TPS_FILE}")
    shell(f"am force-stop {package}; am start -W -n {activity}")
    time.sleep(settle)
    watch = Watch(package, OUT / f"{name}_layer.txt")
    time.sleep(args.seconds)
    watch.close()
    shell(f"am force-stop {package}; rm -f {TPS_FILE}")


def match(rows, pictures):
    """For every arrival the index of the game's picture in it, or -1. The system notes when each picture was shown on the
    virtual display. That is a steady time after its arrival in MidFrame, which is worked out from the run itself."""
    shown = [(s, i) for i, (_, _, s) in enumerate(pictures) if s]
    if not shown:
        return [-1] * len(rows)
    times = [s for s, _ in shown]

    def nearest(t):
        k = bisect.bisect(times, t)
        return min((c for c in (k - 1, k) if 0 <= c < len(times)), key=lambda c: abs(times[c] - t))

    # The shift with the smallest spread is the right one, in steps of 0.5 ms over one picture of a 60 fps game.
    def miss(shift):
        d = sorted(abs(times[nearest(r[1] + shift)] - r[1] - shift) for r in rows[::7])
        return sum(d[:len(d) * 9 // 10])
    shift = min(range(0, 16_500_000, 500_000), key=miss)
    out = []
    for r in rows:
        k = nearest(r[1] + shift)
        out.append(shown[k][1] if abs(times[k] - r[1] - shift) < 8 * 10**6 else -1)
    return out


def on(name, args, events):
    build()
    activity, settle, touches = GAMES[args.game]
    if args.game == "tps":
        shell(f"printf '[phone]\\n{'' if args.free else TPS_ROUTE}{TPS_LOW if args.low else ''}' > {TPS_FILE}; chmod 666 {TPS_FILE}")
        touches = TPS_FREE if args.free else GAMES["tps"][2]
    package = activity.split("/")[0]
    size = tuple(map(int, args.size.split("x")))
    shell(f"am force-stop {package}; am force-stop {WINDOW}; logcat -c")
    shell(f"am start -W --display 0 -n {WINDOW}/com.midframe.app.GameWindowActivity --ei budget {args.budget} --ez generate {str(not args.off).lower()} "
          f"--ei w {size[0]} --ei h {size[1]}")
    helper = Helper("keepfocus", OUT / f"{name}.csv", f"{WINDOW}.bridge {args.hz or ''}", size)
    try:
        shell(f"am start -W --display {helper.id} -n {activity}")
        time.sleep(settle)
        watch = Watch(package, OUT / f"{name}_layer.txt")
        if args.shot:  # before the first touch, so that every setting shows the same view
            (OUT / f"{name}.png").write_bytes(subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True).stdout)
            time.sleep(1)
        if args.front:
            helper.say("front 2400 1080")
        if args.two:
            helper.say(f"fingers 2400 1080 {args.seconds + 1}" if args.front else f"fingers {size[0]} {size[1]} {args.seconds + 1} direct")
        elif not args.quiet:
            helper.say(f"swipes {touches}")
        begin = time.time()
        for at, what in events:
            time.sleep(max(0, begin + at - time.time()))
            helper.say(what)
        time.sleep(max(0, begin + args.seconds - time.time()))
        helper.say("stop")
        watch.close()
        helper.say("clear")
        time.sleep(0.5)
        (OUT / f"{name}_tps.csv").write_text(shell(f"cat {TPS_FOLDER}/run_window.csv 2>/dev/null; rm -f {TPS_FOLDER}/run_window.csv", check=False))
        (OUT / f"{name}_log.txt").write_text(shell("logcat -d", check=False))
        print("still running at the end:", ", ".join(p for p in (package, WINDOW) if shell(f"pidof {p}", check=False).strip()) or "nothing")
        for what, path in (("window", f"{FILES}/window.csv"), ("gpu", f"{FILES}/window_gpu.csv"), ("game", f"{GAME_FILES}/frames.csv"), ("touches", f"{GAME_FILES}/touches.csv")):
            (OUT / f"{name}_{what}.csv").write_text(shell(f"cat {path} 2>/dev/null", check=False))
    finally:
        shell(f"am force-stop {package}; am force-stop {WINDOW}")
        helper.close()
        shell(f"rm -f {JAR} {TPS_FILE}")


def report(name, seconds, known, settle=SETTLE):
    rows = [list(map(int, l.split(","))) for l in open(OUT / f"{name}_window.csv") if l.count(",") == 4 and l.endswith("\n")]
    if not rows:
        sys.exit("The app logged no picture:\n" + shell(f"tail -3 {FILES}/report.txt; logcat -d -t 200 | grep -E 'AndroidRuntime|MidFrame' | tail -12", check=False))
    first = min(r[1] for r in rows)
    helper = [l.strip().split(",") for l in open(OUT / f"{name}.csv")]
    helper = [(v[0], int(v[1]), v[2:]) for v in helper if len(v) > 1 and v[1].isdigit()]
    swipes = [t for w, t, v in helper if w == "swipe" or w == "sent" and v[1] == "0"]
    begin = swipes[0] - 250 * 10**6 if swipes else first + settle * 10**9
    end = begin + seconds * 10**9
    inside = lambda t: begin <= t < end

    def per_second(times):
        out = [0] * seconds
        for t in times:
            if inside(t):
                out[(t - begin) // 10**9] += 1
        return out

    pictures, heat = watched(name) if (OUT / f"{name}_layer.txt").exists() else ([], [])
    found = match(rows, pictures) if pictures else []
    if known and pictures:  # does the way without numbers find the same delays?
        numbers = game_log(name)
        check = [abs(pictures[k][0] - numbers[r[0]][0]) < 3e6 for r, k in zip(rows, found) if inside(r[1]) and r[0] in numbers and k >= 0]
        print(f"  check of the way without numbers: the right picture for {sum(check)} of {len(check)} arrivals")
    if not known and pictures:
        for r, k in zip(rows, found):
            r[0] = k
    made = per_second({r[3] for r in rows})
    real = {}  # each game picture once, at its first time on the screen
    for i, r in enumerate(rows):
        if r[4] > 0:
            real.setdefault(r[0] if known or pictures else i, r[4])
    real_fps = per_second(real.values())
    now = [r for r in rows if inside(r[1])]
    print(f"{name}: {seconds} s, {sum(map(inside, swipes))} swipes sent to the game")
    print(f"  generated frames on the screen {sum(made) / seconds:.2f} per second, slowest second {min(made)}, {sum(m < MIN_FPS for m in made)} seconds under {MIN_FPS}")
    lost = sum(r[0] < 0 for r in now)
    print(f"  {'at least, ' if lost and not known else ''}{'different ' if known or pictures else ''}game frames on the screen {sum(real_fps) / seconds:.2f} per second, slowest second {min(real_fps)}")
    print(f"  pictures that arrived {len(now) / seconds:.2f} per second, without a generated frame {sum(r[3] == 0 for r in now)}, "
          f"never shown: generated {sum(r[3] == -1 for r in now)}, real {sum(r[4] == -1 for r in now)}, {'number not readable' if known else 'not matched to a picture of the game'} {sum(r[0] < 0 for r in now)}")
    times = sorted(t for r in rows for t in r[3:5] if inside(t))
    gaps = [(b - a) / 1e6 for a, b in zip(times, times[1:])]
    print(f"  display time unknown: generated {sum(r[3] == -3 for r in now)}, real {sum(r[4] == -3 for r in now)}; "
          f"generated frames that share a refresh with a neighbour {sum(r[3] > 0 and (abs(r[4] - r[3]) < 2e6 or abs(r[3] - a[4]) < 2e6) for a, r in zip(rows, rows[1:]) if inside(r[1]))}")
    print(f"  gap between pictures on the screen: {spread(gaps)}; {sum(g > 12.5 for g in gaps)} longer than one refresh")
    print(f"  from arrival in MidFrame to the screen: {spread([(r[4] - r[1]) / 1e6 for r in now if r[4] > 0])}")
    delay = None
    if known:
        game = game_log(name)
        ours = [(r[4] - game[r[0]][0]) / 1e6 for r in now if r[4] > 0 and r[0] in game]
        print(f"  from the game to the screen: {spread(ours)}")
        for base, what in (("alone60", "60"), ("alone120", "120")):
            if (OUT / f"{base}_game.csv").exists():
                delay = pct(ours, .5) - pct(alone_delays(base), .5)  # the last one counts, it is the stricter one
                print(f"  ADDED DELAY against a game alone at {what} Hz: {delay:.1f} ms, difference of the medians")
    if not known and pictures:
        drawn = per_second([p[0] for p in pictures])
        print(f"  the game drew {sum(drawn) / seconds:.2f} per second, slowest second {min(drawn)}")
        ours = [(r[4] - pictures[r[0]][0]) / 1e6 for r in now if r[4] > 0 and r[0] >= 0]
        print(f"  from the game to the screen{f', without the {lost} pictures that could not be matched' if lost else ''}: {spread(ours)}")
        game = name.split("_")[0]
        if (OUT / f"{game}_alone_layer.txt").exists():
            own = [(s - q) / 1e6 for q, _, s in watched(f"{game}_alone")[0] if s]
            print(f"  ADDED DELAY against the same game alone: {pct(ours, .5) - pct(own, .5):.1f} ms, difference of the medians")
        if (OUT / "alone120_game.csv").exists():
            delay = pct(ours, .5) - pct(alone_delays("alone120"), .5)
            print(f"  ADDED DELAY against the light town game alone at 120 Hz: {delay:.1f} ms, difference of the medians")
    if pictures:
        print(f"  the game's GPU work, from handing over until it is done: {spread([(d - q) / 1e6 for q, d, _ in pictures if inside(q)])}")
    own = [l.split(",") for l in open(OUT / f"{name}_tps.csv") if l[0].isdigit()] if (OUT / f"{name}_tps.csv").exists() else []
    if own:  # one line per second, from about 3 s after the level is ready
        own = [float(v[4]) for v in own][-seconds - 3:-3]
        print(f"  the demo's own GPU time, medians of its seconds: median {pct(own, .5):.1f}, 95th {pct(own, .95):.1f}, max {max(own):.1f} ms, the last {len(own)} s")
    good = [m for m in made if m >= MIN_FPS]
    print(f"  seconds with at least {MIN_FPS} generated frames: {len(good)} of {seconds}")
    gpu = {}
    for line in open(OUT / f"{name}_gpu.csv"):
        v = line.strip().split(",")
        if len(v) == 3 and v[2] and inside(int(v[0])):
            gpu.setdefault(v[1], []).append(float(v[2]))
    for part, v in gpu.items():
        print(f"  GPU {part}: median {pct(v, .5):.2f}, 95th {pct(v, .95):.2f} ms")
    modes = [(t, v[0]) for w, t, v in helper if w == "screen"]
    start = next((m for t, m in reversed(modes) if t <= begin), "?")
    changes = [f"{m} Hz at {(t - begin) / 1e9:.1f} s" for t, m in modes if inside(t)]
    print(f"  screen: {start} Hz at the start" + "".join(f", {c}" for c in changes[:6]) + (f" and {len(changes) - 6} more changes" if len(changes) > 6 else "") + f"; focus changes {sum(w == 'focus' and inside(t) for w, t, _ in helper)}, "
          f"events {sum(w in ('volume', 'notify') and inside(t) for w, t, _ in helper)}")
    for what in ("GPU", "SKIN", "BATTERY"):
        v = [d for t, w, d in heat if w == what and t >= begin - 10**10]
        if v:
            print(f"  {what.lower()} temperature: {v[0]:.1f} at the start, {max(v):.1f} at most, {v[-1]:.1f} at the end")
    felt = [l.split(",") for l in open(OUT / f"{name}_touches.csv") if known and l.count(",") == 3]
    if felt:
        print(f"  swipes the game saw: {sum(v[1] == 'swipe' and inside(int(v[0])) for v in felt)}")
    for w, _, v in helper:
        if w == "error":
            print("  helper error:", v)
    return sum(made) / seconds >= MIN_FPS and start == "120" and not changes and (delay is None or delay < MAX_DELAY)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("what", choices=["alone", "on"])
    ap.add_argument("--seconds", type=int, default=60)
    ap.add_argument("--budget", type=int, default=20, help="ms from the arrival of a picture to its generated frame")
    ap.add_argument("--hz", type=int, default=60, help="rate of the virtual display, 0 for the screen's")
    ap.add_argument("--off", action="store_true", help="without generated frames")
    ap.add_argument("--quiet", action="store_true", help="without swipes")
    ap.add_argument("--front", action="store_true", help="touch the phone's own screen, and MidFrame passes it on (step 3)")
    ap.add_argument("--two", action="store_true", help="one finger and two fingers in turns, about 115 a minute, instead of the swipes")
    ap.add_argument("--events", action="store_true")
    ap.add_argument("--game", choices=GAMES, default="test")
    ap.add_argument("--size", default="1600x720", help="of the game's display and the engine")
    ap.add_argument("--free", action="store_true", help="only for tps: walk with the stick and not along the route")
    ap.add_argument("--low", action="store_true", help="lower graphics, only for tps")
    ap.add_argument("--shot", action="store_true", help="a screenshot before the first touch, among the logs")
    ap.add_argument("--name", default="window")
    ap.add_argument("--report", action="store_true", help="work out the last run again")
    args = ap.parse_args()
    if args.what == "alone" and args.game != "test":
        if not args.report:
            alone_game(f"{args.game}_alone", args)
        pictures = [p for p in watched(f"{args.game}_alone")[0]]
        length = (pictures[-1][0] - pictures[0][0]) / 1e9
        print(f"{args.game} alone in front: {(len(pictures) - 1) / length:.2f} pictures per second in {length:.0f} s")
        print(f"  from the game to the screen: {spread([(s - q) / 1e6 for q, _, s in pictures if s])}")
        print(f"  its GPU work, from handing over until it is done: {spread([(d - q) / 1e6 for q, d, _ in pictures])}")
        sys.exit()
    if args.what == "alone":
        if not args.report:
            alone(20)
        for base in ("alone60", "alone120"):
            print(f"{base}, from the game to the screen: {spread(alone_delays(base))}")
        sys.exit()
    if not args.report:
        on(args.name, args, GATE if args.events else [])
    passed = report(args.name, args.seconds, args.game == "test", GAMES[args.game][1])
    print("  PASSED" if passed else "  FAILED")
    sys.exit(not passed)
