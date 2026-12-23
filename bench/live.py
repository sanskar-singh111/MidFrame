"""Works out the live test: matches the overlay's log with the test game's by frame number.

    python3 bench/live.py live_testgame_123.csv frames.csv    C and D, and the marker for A
    python3 bench/live.py live_deadtrigger2_123.csv           C only, other games have no frame numbers

GPU times are read from the file next to the first one that ends in _gpu.csv.
Both apps use the same clock, so subtracting their times is fair.
"""
import csv
import statistics
import sys
from pathlib import Path

SETTLE = 3.0    # seconds left out at the start
LENGTH = 60.0   # seconds measured


def pct(v, p):
    v = sorted(v)
    return v[round((len(v) - 1) * p)] if v else float("nan")


def spread(name, v, unit="ms"):
    if not v:
        return print(f"{name}: no values")
    print(f"{name}: median {pct(v, .5):.2f}, 5th {pct(v, .05):.2f}, 95th {pct(v, .95):.2f}, "
          f"99th {pct(v, .99):.2f}, max {max(v):.2f} {unit}, {len(v)} values")


def main():
    path = Path(sys.argv[1])
    rows = [{k: int(v) for k, v in r.items()} for r in csv.DictReader(open(path))]
    first = next((r["drawn_ns"] for r in rows if r["drawn_ns"] > 0), rows[0]["arrived_ns"])
    start = first + int(SETTLE * 1e9)
    rows = [r for r in rows if start <= r["arrived_ns"] < start + int(LENGTH * 1e9)]
    seconds = (rows[-1]["arrived_ns"] - rows[0]["arrived_ns"]) / 1e9
    print(f"{path.name}: {len(rows)} captured frames in {seconds:.2f} s" + ("" if seconds > LENGTH - 0.5 else "  SHORT RUN"))

    print(f"A  marker blocks found in the capture, of 16: most in any frame {max(r['marker'] for r in rows)}")
    print(f"C  captured {(len(rows) - 1) / seconds:.2f} frames per second")
    spread("C  gap between captured frames", [(b["arrived_ns"] - a["arrived_ns"]) / 1e6 for a, b in zip(rows, rows[1:])])
    shown = [r for r in rows if r["shown_ns"] > 0]
    print(f"   overlay: {sum(r['drawn_ns'] > 0 for r in rows)} drawn, {len(shown)} with a screen time")
    spread("   from arrival to our screen", [(r["shown_ns"] - r["arrived_ns"]) / 1e6 for r in shown])

    if len(sys.argv) > 2:
        game = {}
        for line in open(sys.argv[2]):
            v = line.strip().split(",")
            if len(v) == 6:
                game[int(v[0])] = [int(x) for x in v[1:]]  # queued, gpu done, latched, composed, on screen
        numbers = [r["number"] for r in rows]
        read = [n for n in numbers if n >= 0]
        span = range(min(read), max(read) + 1) if read else []
        print(f"   frame numbers: {len(read)} read, {len(numbers) - len(read)} unreadable, "
              f"{len(span) - len(set(read))} of the game's {len(span)} never captured, {len(read) - len(set(read))} captured twice")
        both = [(r, game[r["number"]]) for r in shown if r["number"] in game]
        timed = [(r, g) for r, g in both if g[4] > 0]
        print(f"   game frames with a real screen time: {len(timed)} of {len(both)}")
        spread("D  added delay", [(r["shown_ns"] - g[4]) / 1e6 for r, g in timed])
        spread("   capture arrives after the game frame's screen time by", [(r["arrived_ns"] - g[4]) / 1e6 for r, g in timed])
        spread("   game frame queued to our screen", [(r["shown_ns"] - g[0]) / 1e6 for r, g in both if g[0] > 0])
        spread("   game frame queued to its own screen time", [(g[4] - g[0]) / 1e6 for r, g in timed if g[0] > 0])
        order = sorted(g[4] for _, g in timed)
        spread("   gap between the game's screen times", [(b - a) / 1e6 for a, b in zip(order, order[1:])])
    order = [r["shown_ns"] for r in shown]
    spread("   gap between our screen times", [(b - a) / 1e6 for a, b in zip(order, order[1:])])

    gpu = path.with_name(path.stem + "_gpu.csv")
    if gpu.exists():
        passes = {}
        for r in csv.DictReader(open(gpu)):
            passes.setdefault(r["pass"], []).append(float(r["ms"]))
        for name, v in passes.items():
            print(f"F  GPU {name}: median {statistics.median(v):.3f}, 95th {pct(v, .95):.3f} ms, {len(v)} values")


main()
