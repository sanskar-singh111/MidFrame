"""Step 5b of the game window: what happens to the game when the player leaves MidFrame, and when it comes back.

    python3 android/testgame/leave.py home               the home button, 10 seconds away, back through the list of recent apps
    python3 android/testgame/leave.py lock               the same with the power button. Unlock the phone when it says so
    python3 android/testgame/leave.py kill               MidFrame is stopped by force in the middle of the game
    python3 android/testgame/leave.py kill --by crash    it crashes
    python3 android/testgame/leave.py kill --by system   the player has left it with the home button, and Android kills it to get memory back
    python3 android/testgame/leave.py icon               the home button, then the game is opened with its own icon. MidFrame has to come back by itself
    python3 android/testgame/leave.py back               the back key, which goes to the game. The test game closes, and MidFrame with it
    python3 android/testgame/leave.py quit               the game is gone, as after a crash
    ... [--game stk]

"home", "lock" and "icon" pass if the same game goes on by itself: the same process, 57 generated frames per second, the screen at 120 Hz, the
focus with MidFrame, and every swipe on the phone's screen reaches the game. "kill", "back" and "quit" pass if nothing is left within 5 seconds: no display,
no helper, no game and none of its sound, and the focus is with the app on the phone's own screen.

Needs the same as window.py --shizuku. The logs are kept in build/behind.
"""
import argparse
import re
import sys
import time

from behind import GAME, GAME_FILES, OUT, pct, shell
from focus import JAR, Helper, build
from window import FILES, GAMES, MIN_FPS, WINDOW, into_the_game, picture, started

SECONDS = 12  # measured before and after
AWAY = 10


def pids(package):
    return {k: shell(f"pidof {v}", check=False).strip() for k, v in (("game", package), ("MidFrame", WINDOW), ("helper", f"{WINDOW}:game"))}


def displays():
    return len(set(re.findall(r'"(midframe-test)": uniqueId="([^"]+)"', shell("dumpsys display", check=False))))


def sound(package):
    """Is one of the game's sounds being played?"""
    uid = re.search(r"uid:(\d+)", shell(f"pm list packages -U {package}", check=False))
    return bool(uid and re.search(rf"u/pid:{uid[1]}/\d+ .*state:started", shell("dumpsys audio", check=False)))


def look(package):
    """What is there right now."""
    tasks = shell("dumpsys activity activities", check=False)
    own = re.search(r"topResumedActivity=ActivityRecord\{\w+ u0 (\S+)", tasks)  # the first one is that of the phone's own screen
    return {**pids(package), "displays": displays(), "game's screens": len(set(re.findall(rf"\* Hist +#\d+: (ActivityRecord\{{\w+ u0 {re.escape(package)}/[^}}]*)", tasks))),
            "sound": sound(package), "focus": own[1] if own else "none"}


def in_front():
    """MidFrame can be seen: the phone is awake and unlocked, and MidFrame is the app on its own screen."""
    state = shell("dumpsys power | grep mWakefulness=; dumpsys window | grep isKeyguardShowing=", check=False)
    return "=Awake" in state and "isKeyguardShowing=false" in state and WINDOW in (re.search(r"topResumedActivity=(.*)", shell("dumpsys activity activities", check=False)) or [""])[0]


def window_log(first=0):
    out = []
    for line in shell(f"cat {FILES}/window.csv 2>/dev/null", check=False).splitlines():
        v = line.split(",")
        if len(v) == 5 and v[4].lstrip("-").isdigit() and int(v[1]) > first:
            out.append(list(map(int, v)))
    return out


def seen_swipes():
    return [int(v[0]) for v in (l.split(",") for l in shell(f"cat {GAME_FILES}/touches.csv 2>/dev/null", check=False).splitlines()) if len(v) == 4 and v[1] == "swipe"]


def measure(helper, log, what, package):
    """SECONDS of swipes on the phone's own screen, which MidFrame has to pass on."""
    helper.say("swipes 1000 0")
    time.sleep(SECONDS + 1)
    helper.say("stop")
    time.sleep(2)  # the logs are written once per second
    lines = [l.strip().split(",") for l in open(log)]
    swipes = [int(v[1]) for v in lines if v[0] == "swipe"][-SECONDS - 2:]
    swipes = [t for t in swipes if t >= swipes[-1] - (SECONDS + 1) * 10**9]
    begin, end = swipes[0], swipes[0] + (SECONDS - 1) * 10**9
    rows = [r for r in window_log(begin - 10**9)]
    made = len({r[3] for r in rows if begin <= r[3] < end}) / (SECONDS - 1)
    modes = [(int(v[1]), v[2]) for v in lines if v[0] == "screen"]
    slow = [m for t, m in modes if begin <= t < end and m != "120"] or [m for m in [next((m for t, m in reversed(modes) if t <= begin), "?")] if m != "120"]
    focus = next((v[-1] for v in reversed(lines) if v[0] == "focus"), "?")
    felt = [t for t in seen_swipes() if swipes[0] - 5 * 10**8 <= t <= swipes[-1] + 5 * 10**8] if package == GAME else None
    late = ""
    if package == GAME:  # from handing a picture over until it is on the screen
        game = {int(v[0]): int(v[1]) for v in (l.split(",") for l in shell(f"cat {GAME_FILES}/frames.csv", check=False).splitlines()) if len(v) == 6 and v[0].isdigit() and v[1].isdigit()}
        late = f"{pct([(r[4] - game[r[0]]) / 1e6 for r in rows if begin <= r[4] < end and r[0] in game], .5):.1f} ms from the game to the screen, "
    ok = made >= MIN_FPS and not slow and focus.startswith(WINDOW) and (felt is None or len(felt) == len(swipes))
    print(f"  {what}: {made:.2f} generated frames per second, {late}screen {'always 120 Hz' if not slow else 'at ' + slow[0] + ' Hz'}, focus {focus.split('/')[0]}, "
          f"swipes on the phone's screen {len(swipes)}" + (f", seen by the game {len(felt)}" if felt is not None else ""))
    return ok


def run(args):
    build()
    activity = GAMES[args.game][0]
    package = activity.split("/")[0]
    log = OUT / f"leave_{args.how}_{args.game}.csv"
    shell(f"am force-stop {package}; am force-stop {WINDOW}; logcat -c")
    time.sleep(3)
    shell(f"am start -W --display 0 -n {WINDOW}/com.midframe.app.GameWindowActivity --es game {args.game}")
    helper = Helper("of", log)
    try:
        started(args.game)
        into_the_game(helper, args.game)
        helper.say("front 2400 1080")
        ok = measure(helper, log, "before", package)
        before = look(package)
        picture(f"leave_{args.how}_{args.game}_before")
        if args.how in ("home", "lock", "icon"):
            shell(f"input keyevent {'POWER' if args.how == 'lock' else 'HOME'}")
            time.sleep(2)
            print("  away:", look(package))
            time.sleep(AWAY - 2)
            if args.how == "home":
                shell("input keyevent APP_SWITCH")
                time.sleep(1.5)
                shell("input keyevent APP_SWITCH")  # twice: the last app
                time.sleep(1)
                if not in_front():
                    print("BACK TO MIDFRAME PLEASE, through the list of recent apps", flush=True)
            elif args.how == "icon":  # as the launcher does it. Not with "monkey", which hooks into the same place as the helper
                shell(f"am start --display 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n {activity}")
                tapped = time.time()
            else:
                print("UNLOCK THE PHONE NOW", flush=True)
            end = time.time() + 240
            while time.time() < end and not in_front():
                time.sleep(0.3)
            if args.how == "icon":
                print(f"  MidFrame is back {time.time() - tapped:.1f} s after the icon")
            time.sleep(4)
            ok &= measure(helper, log, "after", package)
            after = look(package)
            print("  after:", after)
            picture(f"leave_{args.how}_{args.game}_after")
            same = all(before[k] and before[k] == after[k] for k in ("game", "MidFrame", "helper"))
            print(f"  the same game, helper and MidFrame: {'yes' if same else 'NO'}")
            ok &= same and after["displays"] == 1
        else:
            if args.how == "kill":
                if args.by == "system":
                    shell("input keyevent HOME")
                    time.sleep(3)
                shell({"stop": f"am force-stop {WINDOW}", "crash": f"am crash {WINDOW}", "system": f"am kill {WINDOW}"}[args.by])
            elif args.how == "quit":
                shell(f"am force-stop {package}")
            else:
                shell("input keyevent BACK")
            begin, gone = time.time(), None
            while time.time() < begin + 8:
                now = look(package)
                if gone is None and not (now["displays"] or now["helper"] or now["game"] or now["MidFrame"] and args.how == "kill" or now["game's screens"] or now["sound"]):
                    gone = time.time() - begin
                    break
            print("  at the end:", now)
            print("  nothing left after", f"{gone:.1f} s" if gone else "NO: something is left")
            ok &= gone is not None and gone <= 5 and WINDOW not in now["focus"] and package not in now["focus"]
    finally:
        (OUT / f"leave_{args.how}_{args.game}_host.csv").write_text(shell(f"cat {FILES}/host.csv 2>/dev/null", check=False))
        (OUT / f"leave_{args.how}_{args.game}_log.txt").write_text(shell("logcat -d", check=False))
        shell(f"am force-stop {package}; am force-stop {WINDOW}")
        helper.close()
        shell(f"rm -f {JAR}")
    return ok


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("how", choices=["home", "lock", "icon", "kill", "back", "quit"])
    ap.add_argument("--game", choices=["test", "stk"], default="test")
    ap.add_argument("--by", choices=["stop", "crash", "system"], default="stop", help="only for kill")
    args = ap.parse_args()
    print(f"{args.how}{f' by {args.by}' if args.how == 'kill' else ''}, {args.game}")
    passed = run(args)
    print("  PASSED" if passed else "  FAILED")
    sys.exit(not passed)
