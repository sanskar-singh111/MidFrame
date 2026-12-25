"""Step 3 of the game window: fingers on the phone's screen reach the game behind MidFrame.

    python3 android/testgame/touch.py alone      the test game in front without MidFrame, for comparison
    python3 android/testgame/touch.py on         the test game behind MidFrame
    python3 android/testgame/touch.py hand       the same, but with real fingers: play when it says so
    python3 android/testgame/touch.py hand --game tps     the shooter demo, lower graphics, with real fingers

"alone" and "on" put one finger and two fingers in turns on the phone's own screen, with a command, for 60 seconds. They pass if
the game sees every finger go down and up, in the same order and at the same place. The delay is from the
finger's own time until the game has it.

Needs the same as window.py, and the "fingers" build of the test game, which installs next to the normal one:
    cd android && ./gradlew :testgame:assembleFingers
"""
import argparse
import sys
import time

from behind import GAME, OUT, pct, shell
from focus import JAR, Helper, build
from window import GAMES, TPS_FILE, TPS_LOW, WINDOW, spread

NAMES = {0: "down", 1: "up", 3: "cancelled", 5: "second finger down", 6: "second finger up"}
SCREEN = (2400, 1080)
FINGERS = f"{GAME}.fingers"
LOG = f"/sdcard/Android/data/{FINGERS}/files/fingers.csv"


def run(name, args):
    build()
    activity, settle, _ = GAMES[args.game]
    if args.game == "test":
        activity = f"{FINGERS}/{GAME}.GameActivity"
    package = activity.split("/")[0]
    shell(f"am force-stop {package}; am force-stop {WINDOW}; rm -f {LOG} {TPS_FILE}")
    if args.game == "tps":  # the setting that kept up best
        shell(f"printf '[phone]\\n{TPS_LOW}' > {TPS_FILE}; chmod 666 {TPS_FILE}")
    alone = args.what == "alone"
    if not alone:
        shell(f"am start -W --display 0 -n {WINDOW}/com.midframe.app.GameWindowActivity")
    helper = Helper("keepfocus", OUT / f"{name}.csv", "" if alone else f"{WINDOW}.bridge 0 60")
    try:
        shell(f"am start -W --display {0 if alone else helper.id} {helper.area} -n {activity} {'--ez fingers true' if args.game == 'test' else ''}")
        time.sleep(settle)
        if args.what == "hand":
            print(f"PLAY NOW, {args.seconds} seconds", flush=True)
        else:
            helper.say(f"fingers {SCREEN[0]} {SCREEN[1]} {args.seconds}")
        time.sleep(args.seconds + 1.5)
        print("still running at the end:", ", ".join(p for p in (package, WINDOW) if shell(f"pidof {p}", check=False).strip()) or "nothing")
        (OUT / f"{name}_fingers.csv").write_text(shell(f"cat {LOG} 2>/dev/null", check=False) if args.game == "test" else "")
    finally:
        shell(f"am force-stop {package}; am force-stop {WINDOW}")
        helper.close()
        shell(f"rm -f {JAR} {TPS_FILE}")


def report(name, args):
    lines = [l.strip().split(",") for l in open(OUT / f"{name}.csv")]
    for v in lines:
        if v[0] == "error":
            print("  helper error:", v[2:])
    game = [l.strip().split(",") for l in open(OUT / f"{name}_fingers.csv") if l.strip()]
    game = [(int(v[0]), int(v[1]), int(v[2]), int(v[3]), list(map(float, v[4:]))) for v in game]
    seen = [g for g in game if g[2] != 2]  # moves can be put together on the way, downs and ups cannot
    ok = not any(v[0] == "error" for v in lines)
    if args.what == "hand":
        # Everything the app got from the screen went to the helper.
        came = [(int(v[2]), int(v[3]), int(v[4])) for v in lines if v[0] == "finger"]
        print(f"{name}: {len(came)} finger events from the phone's screen, at most {max((n for _, n, _ in came), default=0)} fingers at once")
        print("  " + ", ".join(f"{sum(a == k for a, _, _ in came)} {text}" for k, text in NAMES.items()))
        print(f"  from the finger's own time until it is passed on: {spread([d for *_, d in came])}")
        if args.game == "test":
            sent = [(int(v[1]), int(v[2]), int(v[3])) for v in lines if v[0] == "finger" and v[2] != "2"]
            late = sent[len(seen):]  # the hand still plays while the game's log is read
            same = [s[1:] for s in sent[:len(seen)]] == [g[2:4] for g in seen] and (not late or sent[-1][0] - late[0][0] < 2 * 10**9)
            print(f"  the game saw {len(seen)} downs and ups, {'the same ones in the same order' if same else 'NOT the same ones'}; "
                  f"{len(late)} came after its log was read")
            ok &= same
    else:
        sent = [(int(v[2]), int(v[3]), int(v[4]), list(map(float, v[5:9]))) for v in lines if v[0] == "sent"]
        sent = [s for s in sent if s[1] != 2]
        print(f"{name}: {len(sent)} downs and ups sent, {len(seen)} seen by the game, " + ", ".join(f"{sum(g[2] == k for g in seen)} {t}" for k, t in NAMES.items()))
        same = [(s[1], s[2]) for s in sent] == [(g[2], g[3]) for g in seen]
        off = []
        for s, g in zip(sent, seen):
            for i in range(min(s[2], g[3])):
                off.append(max(abs(g[4][3 * i + 1] - s[3][2 * i]) * SCREEN[0], abs(g[4][3 * i + 2] - s[3][2 * i + 1]) * SCREEN[1]))
        print(f"  {'all in the same order' if same else 'NOT the same ones'}, at most {max(off, default=0):.1f} pixels of the screen away")
        ok &= same and max(off, default=99) < 2
    if seen:
        print(f"  from the finger's own time until the game has it: {spread([g[0] / 1e6 - g[1] for g in seen])}")
    return ok


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("what", choices=["alone", "on", "hand"])
    ap.add_argument("--game", choices=["test", "tps"], default="test")
    ap.add_argument("--seconds", type=int, default=60)
    ap.add_argument("--name")
    ap.add_argument("--report", action="store_true", help="work out the last run again")
    args = ap.parse_args()
    label = args.name or f"touch_{args.what}_{args.game}"
    if not args.report:
        run(label, args)
    passed = report(label, args)
    print("  PASSED" if passed else "  FAILED")
    sys.exit(not passed)
