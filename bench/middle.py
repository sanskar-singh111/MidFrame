"""Finds where the hidden frame of each pair really sits between its two neighbours.

A game does not draw its frames at perfectly even steps. The engine always builds the exact
middle (0.5). If the hidden frame shows the moment 0.3 instead, a correct middle frame still
gets a low score, while a blurry blend loses less. This script measures that position with
OpenCV DIS flow, not with MidFrame, and splits the scores by it.

    python3 bench/gameplay.py recording.mp4 --start 6 --end 48.5 --csv pairs.csv
    python3 bench/middle.py recording.mp4 pairs.csv --start 6 --end 48.5

Use the same --start and --end for both. The position is an estimate: it is least certain
where the motion is small or very fast. Pairs taken for scene cuts are left out.
"""
import argparse
import subprocess

import cv2
import numpy as np

from gameplay import size, times

ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
ap.add_argument("video")
ap.add_argument("csv", help="written by gameplay.py --csv")
ap.add_argument("--start", type=float, default=0)
ap.add_argument("--end", type=float)
args = ap.parse_args()

t = times(args.video)
t -= t[0]
first, last = int(np.searchsorted(t, args.start)), int(np.searchsorted(t, args.end or t[-1] + 1))
w, h = size(args.video, 360)
video = subprocess.Popen(["ffmpeg", "-v", "fatal", "-i", args.video, "-fps_mode", "passthrough", "-vf", f"scale={w}:{h}",
                          "-f", "rawvideo", "-pix_fmt", "gray", "-"], stdout=subprocess.PIPE)
dis = cv2.DISOpticalFlow_create(cv2.DISOPTICAL_FLOW_PRESET_FAST)
place, a, hidden = [], None, None
for i in range(last):
    raw = video.stdout.read(w * h)
    if len(raw) < w * h:
        break
    if i < first:
        continue
    frame = np.frombuffer(raw, np.uint8).reshape(h, w)
    if (i - first) % 2:
        hidden = frame
        continue
    if a is not None:
        part, whole = dis.calc(a, hidden, None), dis.calc(a, frame, None)
        length = np.hypot(whole[..., 0], whole[..., 1])
        use = length > max(2, np.percentile(length, 40))  # still parts, such as the HUD, say nothing
        place.append((part[use] * whole[use]).sum() / (whole[use] ** 2).sum() if use.sum() > 500 else np.nan)
    a = frame
video.kill()

rows = np.genfromtxt(args.csv, delimiter=",", names=True)
n = min(len(rows), len(place))
rows, off = rows[:n], np.abs(np.array(place[:n]) - 0.5)
use = ~np.isnan(off) & (rows["cut"] == 0)
wins = rows["blend"] > rows["midframe"]
print(f"{n} pairs, {use.sum()} usable. Distance from the middle: median {np.median(off[use]):.3f}, "
      f"blend wins {np.median(off[use & wins]):.3f}, midframe wins {np.median(off[use & ~wins]):.3f}")
print("  distance      pairs  blend wins   blend  midframe   gain")
for lo, hi in ((0, 0.05), (0.05, 0.1), (0.1, 0.2), (0.2, 9)):
    m = use & (off >= lo) & (off < hi)
    if m.any():
        b, f = rows["blend"][m].mean(), rows["midframe"][m].mean()
        name = f"{lo:.2f} to {hi:.2f}" if hi < 1 else f"over {lo:.2f}"
        print(f"  {name:<12} {m.sum():6d}  {100 * wins[m].mean():8.0f} %  {b:6.1f}  {f:8.1f}  {f - b:+5.1f}")
