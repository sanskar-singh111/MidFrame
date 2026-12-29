"""Records the phone's screen and counts the pictures with black areas.

    python3 android/testgame/black.py record <name> [--seconds 60]     over USB, into build/behind/<name>.mkv
    python3 android/testgame/black.py count <name or file> [--from 5] [--seconds 60]

MidFrame's own log cannot see a picture that is handed over in time but only partly drawn. This looks at what the system puts
on the screen. Every picture is made 48x22 blocks small. A block is black if its average is, so a dark but drawn part of a
game hardly counts. Black bars at the edges that every picture has are left out, up to 2 blocks wide. A picture is broken if at least --share of the
other blocks are black. A dark scene can be counted too, so look at the pictures that are saved next to the recording,
and compare with a recording of the game alone.

Needs scrcpy and ffmpeg. Recording is work for the phone too, so measure speed and delay without it.
"""
import argparse
import subprocess
import sys
import time
from pathlib import Path

from behind import ADB, OUT

COLUMNS, ROWS = 48, 22
BLACK = 3        # of 255, the average of a block
MOST_BAR = 2     # blocks at each edge that can be a black bar
SAVED = 6        # broken pictures to look at


def record(name, seconds):
    """Returns the process. It ends by itself after [seconds]."""
    import os
    OUT.mkdir(parents=True, exist_ok=True)
    return subprocess.Popen(["scrcpy", "--display-id=0", "--no-playback", "--no-window", "--no-audio", "--no-control", "--no-power-on",
                             "--max-size=1600", "--max-fps=120", "--video-bit-rate=24M", f"--time-limit={seconds}", f"--record={OUT / name}.mkv"],
                            stdout=open(OUT / f"{name}_scrcpy.txt", "w"), stderr=subprocess.STDOUT, env={**os.environ, "ADB": ADB})


def blocks(video):
    """(seconds, bytes of COLUMNS x ROWS) for every recorded picture."""
    stamps = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time", "-of", "csv=p=0", str(video)],
                            capture_output=True, text=True, check=True).stdout.split()
    stamps = sorted(float(s.strip(",")) for s in stamps)
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(video), "-vf", f"scale={COLUMNS}:{ROWS}:flags=area:out_range=full,format=gray",
                          "-fps_mode", "passthrough", "-f", "rawvideo", "-"], capture_output=True, check=True).stdout
    size = COLUMNS * ROWS
    pictures = [raw[i:i + size] for i in range(0, len(raw), size)]
    if len(pictures) != len(stamps):
        print(f"  {len(stamps)} time stamps for {len(pictures)} pictures")
    return [(t - stamps[0], p) for t, p in zip(stamps, pictures)]


def count(video, begin, seconds, share):
    video = Path(video) if Path(video).exists() else OUT / f"{video}.mkv"
    pictures = [(t, p) for t, p in blocks(video) if begin <= t < begin + seconds]
    if not pictures:
        sys.exit("no pictures in that time")
    # Only whole rows and columns at the edges are bars. An area inside that stays black is a fault, not a bar.
    dead = [all(p[i] <= BLACK for _, p in pictures) for i in range(COLUMNS * ROWS)]
    columns = [all(dead[x::COLUMNS]) for x in range(COLUMNS)]
    rows = [all(dead[y * COLUMNS:(y + 1) * COLUMNS]) for y in range(ROWS)]
    bars = lambda line: next((k for k, d in enumerate(line) if not d), len(line))
    x0, x1, y0, y1 = (min(MOST_BAR, bars(v)) for v in (columns, columns[::-1], rows, rows[::-1]))
    always = {i for i in range(COLUMNS * ROWS) if not (x0 <= i % COLUMNS < COLUMNS - x1 and y0 <= i // COLUMNS < ROWS - y1)}
    left = [i for i in range(COLUMNS * ROWS) if i not in always]
    if not left:
        sys.exit("all of it is black, all the time")
    dark = [(t, sum(p[i] <= BLACK for i in left) / len(left)) for t, p in pictures]
    broken = [(t, d) for t, d in dark if d >= share]
    length = pictures[-1][0] - pictures[0][0]
    print(f"{video.stem}: {len(pictures)} pictures in {length:.1f} s, {len(pictures) / max(length, .001):.1f} per second")
    print(f"  with black areas: {len(broken)}, {100 * len(broken) / len(pictures):.2f}%")
    for low, high in ((share, .25), (.25, .5), (.5, .75), (.75, .999), (.999, 2)):
        n = sum(low <= d < high for _, d in broken)
        if n:
            print(f"    {n} with {'everything' if low == .999 else f'{low:.0%} to {min(high, 1):.0%}'} black")
    print(f"  blocks at the edges that are always black and left out: {len(always)} of {COLUMNS * ROWS}")
    run = longest = 0
    for _, d in dark:
        run = run + 1 if d >= share else 0
        longest = max(longest, run)
    print(f"  longest row of broken pictures: {longest}")
    for k, (t, d) in enumerate(broken[::max(1, len(broken) // SAVED)][:SAVED]):
        subprocess.run(["ffmpeg", "-y", "-v", "error", "-ss", f"{max(0, t - .001):.4f}", "-i", str(video), "-frames:v", "1",
                        str(OUT / f"{video.stem}_black{k}.png")], check=True)
        print(f"  {video.stem}_black{k}.png: at {t:.3f} s, {d:.0%} black")
    return len(broken), len(pictures)


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("what", choices=["record", "count"])
    ap.add_argument("name")
    ap.add_argument("--from", type=float, default=0, dest="begin", help="seconds of the recording that are left out")
    ap.add_argument("--seconds", type=float, default=60)
    ap.add_argument("--share", type=float, default=.05, help="of the picture that has to be black")
    args = ap.parse_args()
    if args.what == "record":
        process = record(args.name, int(args.seconds) + 1)
        time.sleep(.1)
        sys.exit(process.wait())
    count(args.name, args.begin, args.seconds, args.share)
