"""Scores the engine on a real gameplay recording.

A 60 fps recording has no true 120 fps frames to compare with. So every second frame is
hidden and rebuilt: 30 to 60 fps, which is harder than the normal 60 to 120.

    python3 bench/gameplay.py recording.mp4 --rate     does it really hold 60 fps?
    python3 bench/gameplay.py recording.mp4            the scores (needs the built engine)

A pair counts as moving if the two frames around the hidden one differ: the mean absolute
difference over all pixels and R, G, B (0 to 255) is above 1.0. The hidden frame has no say
in it. Still pairs are easy for every method and would only lift all the numbers.
"""
import argparse
import re
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor

import cv2
import numpy as np

from evaluate import interpolate, optical_flow, psnr

MOVING = 1.0       # mean absolute difference of the two outer frames, above this the pair moves
REPEAT = 0.35      # mean difference of small grey pictures, below this a frame repeats the last one
CHUNK = 40         # pairs per engine run. Each run starts 4 pairs early, the HUD score needs them.
WARM = 4


def times(path):
    out = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "packet=pts_time",
                          "-of", "csv=p=0", path], capture_output=True, text=True, check=True).stdout
    return np.array(sorted(float(x) for x in re.findall(r"[\d.]+", out)))


def size(path, height):
    out = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                          "stream=width,height:stream_side_data=rotation", "-of", "csv=p=0", path],
                         capture_output=True, text=True, check=True).stdout
    n = [int(x) for x in re.findall(r"-?\d+", out)]
    w, h = (n[1], n[0]) if len(n) > 2 and abs(n[2]) in (90, 270) else (n[0], n[1])
    small = min(height, h) // 2 * 2
    return round(w * small / h / 2) * 2, small


def frames(path, t, first, count, w, h, pix="rgba"):
    """Frames [first, first + count) exactly as recorded, none added or left out."""
    start = max(0.0, t[first] - 0.002)
    raw = subprocess.run(["ffmpeg", "-v", "error", "-ss", f"{start:.6f}", "-i", path, "-an", "-frames:v", str(count),
                          "-vf", f"scale={w}:{h}", "-fps_mode", "passthrough", "-f", "rawvideo", "-pix_fmt", pix, "-"],
                         capture_output=True, check=True).stdout
    return np.frombuffer(raw, np.uint8).reshape((-1, h, w) + ((4,) if pix == "rgba" else ()))


def rate(path, t, first, last):
    """A recorder can write 60 frames per second while the game draws fewer: then pictures repeat."""
    gaps = np.diff(t[first:last]) * 1000
    seconds = t[last - 1] - t[first]
    print(f"{last - first} frames in {seconds:.1f} s: {len(gaps) / seconds:.1f} recorded frames per second")
    print(f"  gap between frames: median {np.median(gaps):.1f} ms, 5th {np.percentile(gaps, 5):.1f}, "
          f"95th {np.percentile(gaps, 95):.1f}, longest {gaps.max():.1f}, over 25 ms: {np.sum(gaps > 25)}")
    grey = frames(path, t, first, last - first, 480, 216, "gray").astype(np.int16)
    diff = np.array([np.abs(b - a).mean() for a, b in zip(grey, grey[1:])])
    new = diff >= REPEAT
    fps = [new[(t[first + 1:first + 1 + len(new)] - t[first]) // 1 == s].sum() for s in range(int(seconds))]
    print(f"  new pictures: {new.sum() / seconds:.1f} per second, {np.sum(~new)} frames repeat the one before")
    print(f"  per second: median {np.median(fps):.0f}, slowest {min(fps)}, seconds under 55: {sum(f < 55 for f in fps)} of {len(fps)}")
    print("  frame difference, percentiles 1/5/25/50:", " ".join(f"{np.percentile(diff, p):.2f}" for p in (1, 5, 25, 50)))


def score(path, t, first, pairs, w, h, flow_every):
    """One row per pair: pair, outer difference, repeat, blend, engine, flow or nan, cut."""
    warm = min(WARM, first // 2)
    clip = frames(path, t, first - 2 * warm, 2 * (pairs + warm) + 1, w, h)
    made, log = interpolate(clip[0::2])
    rows = []
    for i in range(warm, (len(clip) - 1) // 2):
        a, truth, b = (clip[2 * i + k][..., :3] for k in range(3))
        n = first // 2 + i - warm
        flow = psnr(optical_flow(a, b), truth) if n % flow_every == 0 else np.nan
        rows.append((n, cv2.absdiff(a, b).mean(), psnr(a, truth), psnr(cv2.addWeighted(a, 0.5, b, 0.5, 0), truth),
                     psnr(made[i][..., :3], truth), flow, int(log[i][3])))
    return rows


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("video")
    ap.add_argument("--rate", action="store_true", help="only check the frame rate, needs no engine")
    ap.add_argument("--start", type=float, default=0, help="seconds left out at the start")
    ap.add_argument("--end", type=float, help="second to stop at")
    ap.add_argument("--height", type=int, default=720)
    ap.add_argument("--flow-every", type=int, default=5, help="run OpenCV DIS flow on every n-th pair")
    ap.add_argument("--jobs", type=int, default=3)
    ap.add_argument("--csv", help="also save one line per pair")
    args = ap.parse_args()

    t = times(args.video)
    t -= t[0]
    first, last = int(np.searchsorted(t, args.start)), int(np.searchsorted(t, args.end or t[-1] + 1))
    rate(args.video, t, first, last)
    if args.rate:
        sys.exit()
    w, h = size(args.video, args.height)
    total = (last - first - 1) // 2
    with ThreadPoolExecutor(args.jobs) as pool:
        parts = pool.map(lambda k: score(args.video, t, first + 2 * k, min(CHUNK, total - k), w, h, args.flow_every),
                         range(0, total, CHUNK))
        rows = np.array([r for part in parts for r in part])
    if args.csv:
        np.savetxt(args.csv, rows, "%.3f", ",", header="pair,outer,repeat,blend,midframe,flow,cut", comments="")
    moving = rows[rows[:, 1] > MOVING]
    both = moving[~np.isnan(moving[:, 5])]
    print(f"{w}x{h}, {len(rows)} pairs, {len(moving)} moving, {int(rows[:, 6].sum())} taken for scene cuts")
    print("  average PSNR of the moving pairs")
    for name, k in (("repeat", 2), ("blend", 3), ("midframe", 4)):
        print(f"  {name:<9} {moving[:, k].mean():6.2f}  worst {moving[:, k].min():6.2f}")
    print(f"  on the {len(both)} moving pairs with flow: flow {both[:, 5].mean():.2f}, midframe {both[:, 4].mean():.2f}")
