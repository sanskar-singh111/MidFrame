"""Does the phone's screen run at 120 Hz when MidFrame shows a game, and does MidFrame get it back when it does not?

    python3 android/testgame/starts.py force [--off]     60 Hz on purpose: the display may take the focus, one touch, one volume press
    python3 android/testgame/starts.py starts 100        short starts, SuperTuxKart and the shooter demo in turns

A start is bad if the screen is not at 120 Hz for more than 2 seconds in a row in its first 5 seconds, or at the end of them.
--off switches MidFrame's guard off. Needs the same as window.py.
"""
import argparse
import sys
import time

from behind import OUT, shell
from focus import JAR, Helper, build
from window import FILES, GAMES, WINDOW

LIMIT = 2.0


def start(name, game, flags, guard):
    activity = GAMES[game][0]
    shell(f"am force-stop {activity.split('/')[0]}; am force-stop {WINDOW}; "
          f"am start -W --display 0 -n {WINDOW}/com.midframe.app.GameWindowActivity --ez guard {str(guard).lower()}")
    helper = Helper(flags, OUT / f"{name}.csv", f"{WINDOW}.bridge 0 60")
    shell(f"am start -W --display {helper.id} {helper.area} -n {activity}")
    return helper


def stop(name, game, helper):
    (OUT / f"{name}_refresh.csv").write_text(shell(f"cat {FILES}/refresh.csv 2>/dev/null", check=False))
    helper.close()
    shell(f"am force-stop {GAMES[game][0].split('/')[0]}; am force-stop {WINDOW}")


def slow_times(name, seconds):
    """Stretches below 120 Hz after MidFrame came to the front: (seconds after that, length), the last can be cut off."""
    lines = [l.strip().split(",") for l in open(OUT / f"{name}.csv")]
    begin = next((int(v[1]) for v in lines if v[0] == "focus" and WINDOW in v[-1]), None)
    if begin is None:
        return None
    end = begin + int(seconds * 1e9)
    modes = [(int(v[1]), v[2]) for v in lines if v[0] == "screen"]
    out = []
    for (t, hz), (u, _) in zip(modes, modes[1:] + [(end, "")]):
        t, u = max(t, begin), min(u, end)
        if hz != "120" and u > t:
            out.append(((t - begin) / 1e9, (u - t) / 1e9))
    return out


def force(guard):
    name = "force_on" if guard else "force_off"
    helper = start(name, "test", "plain", guard)
    time.sleep(5)
    helper.say("tap 0.5 0.3")
    time.sleep(1)
    helper.say("volume")
    time.sleep(6)
    stop(name, "test", helper)
    lines = [l.strip().split(",") for l in open(OUT / f"{name}.csv")]
    press = next(int(v[1]) for v in lines if v[0] == "volume")
    events = [(int(v[1]), "screen " + v[2] + " Hz" if v[0] == "screen" else v[0] + " " + v[-1].split("/")[0] if v[0] == "focus" else v[0]) for v in lines
              if v[0] in ("screen", "focus", "refocus", "tap", "volume")]
    events += [(int(v[0]), f"guard: {v[1]}, {v[2]} Hz") for v in (l.strip().split(",") for l in open(OUT / f"{name}_refresh.csv")) if len(v) == 3]
    print(f"{name}, seconds after the volume press")
    for t, what in sorted(events):
        if t > press - 2 * 10**9:
            print(f"  {(t - press) / 1e9:6.2f}  {what}")


def starts(count, guard):
    bad, helped, later, dips = [], 0, 0, []
    for i in range(count):
        game = "stk" if i % 2 == 0 else "tps"
        name = "start"
        helper = start(name, game, "keepfocus", guard)
        time.sleep(4.2)
        stop(name, game, helper)
        slow = slow_times(name, 5)
        guard_log = (OUT / "start_refresh.csv").read_text()
        worst = max((d for _, d in slow), default=0) if slow is not None else 99
        still = bool(slow) and slow[-1][0] + slow[-1][1] > 4.99
        helped += ",asked," in guard_log
        dips.append(worst)
        later += any(t > 0.4 for t, _ in slow or [])
        if worst > LIMIT or still:
            bad.append((i, game, slow))
        with open(OUT / f"starts_{'on' if guard else 'off'}.csv", "a" if i else "w") as f:
            f.write(f"{i},{game},{worst:.2f},{int(still)},{guard_log.count(',asked,')},{' '.join(f'{t:.2f}+{d:.2f}' for t, d in slow or [])}\n")
        if i % 10 == 9:
            print(f"{i + 1} starts, {len(bad)} bad, guard acted in {helped}, a drop later than 0.4 s after the start in {later}, longest time below 120 Hz so far {max(dips):.2f} s", flush=True)
    for b in bad:
        print("  bad:", b)
    shell(f"rm -f {JAR}")
    return not bad


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("what", choices=["force", "starts"])
    ap.add_argument("count", type=int, nargs="?", default=100)
    ap.add_argument("--off", action="store_true")
    args = ap.parse_args()
    build()
    if args.what == "force":
        force(not args.off)
    else:
        sys.exit(not starts(args.count, not args.off))
