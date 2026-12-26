"""Step 5c of the game window: what MidFrame wrote down itself while somebody played, without a computer.

    python3 android/testgame/played.py                        fetch the last run and work it out
    python3 android/testgame/played.py --run 20261226-170000  another one. --list shows them
    python3 android/testgame/played.py --name played --report [--from 60] [--seconds 600]     again, from the files on this computer

Passes with 57 generated frames per second, a screen that stays at 120 Hz, no stop of a second or more, and no GPU error, crash or hanging app in the system's log.
Measured from the first race that SuperTuxKart loads, or from --from seconds after the game was started. The rest is as in window.py. Times without a
picture of MidFrame because the player was away are listed. The start screen's steps are printed with the seconds since the phone was started.
"""
import argparse
import sys
import time

from behind import OUT, pct, shell
from window import FILES, MIN_FPS, report, watched

HANG_MS = 1000  # no picture for so long


def fetch(run, name):
    run = run or shell(f"ls {FILES}/runs | tail -1").strip()
    folder = f"{FILES}/runs/{run}"
    print("fetching", run)
    records(name, run)
    for ours, theirs in (("window", "window.csv"), ("gpu", "window_gpu.csv"), ("refresh", "refresh.csv"), ("host", "host.csv")):
        (OUT / f"{name}_{ours}.csv").write_text(shell(f"cat {folder}/{theirs} 2>/dev/null", check=False))
    (OUT / f"{name}_touches.csv").write_text("")
    (OUT / f"{name}_helper.log").write_text(shell(f"cat {folder}/helper.log 2>/dev/null", check=False))
    (OUT / f"{name}_steps.csv").write_text(shell(f"cat {FILES}/steps.csv 2>/dev/null", check=False))


def records(name, run):
    """Crashes and hangs that the phone itself has written down since the game was started: seconds after it, kind, app, why. Nothing else of them is kept."""
    begin = time.mktime(time.strptime(run, "%Y%m%d-%H%M%S"))
    found = []
    for tag in ("data_app_crash", "data_app_anr", "data_app_native_crash", "system_server_crash", "system_server_anr", "system_server_native_crash", "SYSTEM_TOMBSTONE"):
        for block in shell(f"dumpsys dropbox --print {tag} 2>/dev/null", check=False).split("=" * 40)[1:]:
            lines = block.strip().splitlines()
            try:
                at = time.mktime(time.strptime(lines[0][:19], "%Y-%m-%d %H:%M:%S")) - begin
            except (IndexError, ValueError):
                continue
            head = lines[1:60]
            app = next((l.split(": ", 1)[1] for l in head if l.startswith("Process: ")), "?")
            if any("com.midframe." in l for l in head if l.startswith("\tat ")):
                app += " (MidFrame's helper)"
            why = next((l for l in head if l.startswith("Subject: ")), None) or next((l for l in head if "Exception" in l or "Error" in l), "")
            if at >= 0:
                found.append(f"{at:.0f}|{tag}|{app}|{why[:160]}")
    (OUT / f"{name}_records.txt").write_text("\n".join(sorted(found, key=lambda l: float(l.split("|")[0]))) + "\n")


def split(name, start):
    """The helper's log as the files that window.py knows. "play" marks where the measured time begins."""
    parts = {"game": [], "own": [], "rest": [], "system": []}
    for line in (OUT / f"{name}_helper.log").read_text().splitlines():
        kind, _, text = line.partition(" ")
        if kind == "system" and not text.strip()[:1].isdigit():
            continue  # not from the log itself
        if kind == "heat":
            parts["game"].append(text)
        elif kind in ("game", "own") and "," not in line:
            parts[kind].append(text)
        else:
            parts["system" if kind == "system" else "rest"].append(text if kind == "system" else line)
    (OUT / f"{name}_layer.txt").write_text("\n".join(parts["game"]) + "\n")
    (OUT / f"{name}_own.txt").write_text("\n".join(parts["own"]) + "\n")
    (OUT / f"{name}.csv").write_text("\n".join(parts["rest"] + [f"play,{start}"]) + "\n")
    return parts


def minutes(name, start, seconds):
    rows = [list(map(int, l.split(","))) for l in open(OUT / f"{name}_window.csv") if l.count(",") == 4 and l.endswith("\n")]
    made = {r[3] for r in rows if r[3] > 0}
    skin = [(t, d) for t, w, d in watched(name)[1] if w == "SKIN"]
    print("  minute: generated frames per second, slowest second, skin sensor")
    for m in range(seconds // 60):
        begin = start + m * 60 * 10**9
        each = [0] * 60
        for t in made:
            if begin <= t < begin + 60 * 10**9:
                each[(t - begin) // 10**9] += 1
        warm = [d for t, d in skin if begin <= t < begin + 60 * 10**9]
        print(f"  {m + 1:4}: {sum(each) / 60:.2f}, {min(each)}, {max(warm, default=float('nan')):.1f}")
    shown = sorted(t for r in rows for t in r[3:5] if start <= t < start + seconds * 10**9)
    long = sorted(((b - a) / 1e6, (a - start) / 1e9) for a, b in zip(shown, shown[1:]))[-5:]
    print("  longest gaps between two pictures: " + ", ".join(f"{g:.0f} ms at {t:.0f} s" for g, t in reversed(long)))
    return sum(start <= t < start + seconds * 10**9 for t in made) / seconds, long[-1][0]


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("--run")
    ap.add_argument("--list", action="store_true")
    ap.add_argument("--name", default="played")
    ap.add_argument("--report", action="store_true", help="do not fetch")
    ap.add_argument("--from", dest="begin", type=float, help="seconds after the start of the game")
    ap.add_argument("--seconds", type=int, default=600)
    ap.add_argument("--base", help="name of the run with the game alone to compare with")
    args = ap.parse_args()
    if args.list:
        sys.exit(shell(f"ls {FILES}/runs"))
    if not args.report:
        fetch(args.run, args.name)
    host = [l.strip().split(",", 1) for l in open(OUT / f"{args.name}_host.csv")]
    begun = next(int(t) for t, what in host if what.startswith("started "))
    races = [int(l.split(",")[1]) for l in open(OUT / f"{args.name}_helper.log") if l.startswith("race,")]
    race = races[0] if races else None
    start = begun + int((args.begin or 0) * 1e9) if args.begin is not None or not race else race
    parts = split(args.name, start)
    print("steps, seconds since the phone was started:")
    for l in open(OUT / f"{args.name}_steps.csv"):
        wall, up, what = l.strip().split(",", 2)
        print(f"  {int(up) / 1000:10.1f}  {time.strftime('%H:%M:%S', time.localtime(int(wall) / 1000))}  {what}")
    for t, what in host:
        print(f"  {(int(t) - begun) / 1e9:+10.1f} s from the start of the game: {what}")
    for t in races:
        print(f"  {(t - begun) / 1e9:+10.1f} s: a race has loaded")
    last = max(int(l.split(",")[1]) for l in open(OUT / f"{args.name}_window.csv") if l.count(",") == 4)
    seconds = min(args.seconds, (last - start) // 10**9)
    report(args.name, seconds, False, base=args.base)
    fps, gap = minutes(args.name, start, seconds)
    end = start + seconds * 10**9
    rest = [l.split(",") for l in parts["rest"]]
    power = [v[2:] for v in rest if v[0] == "battery" and start - 10**10 <= int(v[1]) < end]
    if power:
        print(f"  battery {power[0][0]}% to {power[-1][0]}%, " + ("always without the cable" if all(p[1] == "battery" for p in power) else f"THE CABLE WAS IN for {sum(p[1] == 'cable' for p in power)} of {len(power)} looks"))
    print(f"  finger events {sum(int(v[2]) for v in rest if v[0] == 'fingers' and start <= int(v[1]) < end)}")
    print(f"  lines about the GPU, crashes or hanging apps in the system's log: {len(parts['system'])}")
    for l in parts["system"][:15]:
        print("   ", l[:170])
    first = int(host[0][0])  # the folder got its name at the same moment
    lasted = (int(host[-1][0]) - first) / 1e9 + 5
    wrong = [l.split("|") for l in (OUT / f"{args.name}_records.txt").read_text().splitlines() if l]
    wrong = [r for r in wrong if float(r[0]) <= lasted]
    ours = [r for r in wrong if "midframe" in r[2].lower() or "supertuxkart" in r[2] or r[1].startswith(("system", "SYSTEM"))]
    print(f"  crashes and hangs that the phone wrote down: {len(wrong)}, of MidFrame, the game or the system: {len(ours)}")
    for at, tag, app, why in wrong:
        inside = start <= first + float(at) * 1e9 < end
        print(f"    {float(at) - (begun - first) / 1e9:+.0f} s from the start of the game, {'inside' if inside else 'outside'} the measured time: {tag}, {app}, {why}")
    ours = [r for r in ours if start <= first + float(r[0]) * 1e9 < end]
    modes = [(int(v[1]), v[2]) for v in rest if v[0] == "screen"]
    slow = [m for t, m in modes if start <= t < end and m != "120"] or [m for m in [next((m for t, m in reversed(modes) if t <= start), "?")] if m != "120"]
    verdict = {f"{MIN_FPS} generated frames per second": fps >= MIN_FPS, "120 Hz all the time": not slow, "no hang": gap < HANG_MS and not parts["system"] and not ours}
    print("  " + ", ".join(f"{what}: {'yes' if ok else 'NO'}" for what, ok in verdict.items()))
    print("  PASSED" if all(verdict.values()) else "  FAILED")
