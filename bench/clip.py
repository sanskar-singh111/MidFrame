"""Makes a silent slow motion clip from a 60 fps recording: 60 fps against the engine's 120.

    python3 bench/clip.py recording.mp4 out.mp4 --start 12 --seconds 12
    python3 bench/clip.py recording.mp4 out.mp4 ... --crop 0.1,0.1,0.8,0.8 --hide 0.7,0,0.3,0.1

--crop keeps one part of the picture, --hide paints over parts of it (names, chat). Both
take left,top,width,height as shares of the recorded picture. The engine sees the whole
picture, they are applied after it. Next to out.mp4 it writes a contact sheet to look through.
"""
import argparse
import subprocess
from pathlib import Path

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

from evaluate import interpolate
from gameplay import frames, size, times

BAR = 48
INK, GREY, AMBER, BACK = (240, 240, 240), (170, 175, 182), (245, 190, 90), (20, 22, 26)
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
big, small = ImageFont.truetype(FONT, 21), ImageFont.truetype(FONT, 16)

ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
ap.add_argument("video")
ap.add_argument("out")
ap.add_argument("--start", type=float, required=True)
ap.add_argument("--seconds", type=float, default=12, help="seconds of the recording")
ap.add_argument("--slow", type=int, default=2, help="how many times slower")
ap.add_argument("--width", type=int, default=800, help="width of each side")
ap.add_argument("--crop", default="0,0,1,1")
ap.add_argument("--hide", action="append", default=[])
ap.add_argument("--note", help="text for a first card, shown for 3 seconds")
ap.add_argument("--megabytes", type=float, default=7)
args = ap.parse_args()

t = times(args.video)
t -= t[0]
first = int(np.searchsorted(t, args.start))
count = int(np.searchsorted(t, args.start + args.seconds)) - first
w, h = size(args.video, 720)
part = lambda box: [int(round(v * s)) for v, s in zip(map(float, box.split(",")), (w, h, w, h))]
cx, cy, cw, ch = part(args.crop)
W, H = args.width // 2 * 2, round(args.width * ch / cw / 2) * 2


def tidy(f):
    f = f[..., :3].copy()
    for box in args.hide:
        x, y, bw, bh = part(box)
        f[y:y + bh, x:x + bw] = BACK
    return cv2.resize(f[cy:cy + ch, cx:cx + cw], (W, H), interpolation=cv2.INTER_AREA)


def bar(generated):
    im = Image.new("RGB", (2 * W, BAR), BACK)
    d = ImageDraw.Draw(im)
    d.text((16, 24), "60 fps recording", font=big, fill=INK, anchor="lm")
    d.text((W - 16, 24), f"{args.slow}x slow motion", font=small, fill=GREY, anchor="rm")
    d.text((W + 16, 24), "MidFrame, 120 fps", font=big, fill=INK, anchor="lm")
    d.text((2 * W - 16, 24), "generated frame" if generated else "real frame", font=small,
           fill=AMBER if generated else GREY, anchor="rm")
    return np.asarray(im)


def card(text):
    im = Image.new("RGB", (2 * W, H + BAR), BACK)
    d = ImageDraw.Draw(im)
    lines, line = [], ""
    for word in text.split():
        if d.textlength(line + " " + word, font=big) > 1.5 * W:
            lines.append(line)
            line = word
        else:
            line = (line + " " + word).strip()
    d.multiline_text((W, (H + BAR) // 2), "\n".join(lines + [line]), font=big, fill=INK, anchor="mm", align="center", spacing=10)
    return np.asarray(im)


rate = 120 // args.slow
length = 2 * count / rate + (3 if args.note else 0)
kbit = int(args.megabytes * 8000 / length)
raw = Path(args.out).with_suffix(".lossless.mkv")
enc = subprocess.Popen(["ffmpeg", "-y", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{2 * W}x{H + BAR}",
                        "-r", str(rate), "-i", "-", "-c:v", "libx264", "-preset", "ultrafast", "-qp", "0", str(raw)], stdin=subprocess.PIPE)
if args.note:
    enc.stdin.write(card(args.note).tobytes() * (3 * rate))
sheet, step = [], max(1, count // 24)
WARM, CHUNK = 8, 120  # the HUD score needs some frames before the first one shown
for at in range(first, first + count, CHUNK):
    warm, n = min(WARM, at), min(CHUNK, first + count - at)
    clip = frames(args.video, t, at - warm, warm + n + 1, w, h)
    made, _ = interpolate(clip)
    for i in range(warm, min(warm + n, len(made))):
        real = tidy(clip[i])
        if (at + i - warm - first) % step == 0:
            sheet.append(real)
        for generated, right in ((False, real), (True, tidy(made[i]))):
            pair = np.hstack([real, right])
            pair[:, W - 1:W + 1] = BACK
            enc.stdin.write(np.vstack([bar(generated), pair]).tobytes())
enc.stdin.close()
if enc.wait():
    raise SystemExit("encoding failed")
passes = ["ffmpeg", "-y", "-v", "error", "-i", str(raw), "-an", "-map_metadata", "-1", "-c:v", "libx264", "-preset", "slow",
          "-b:v", f"{kbit}k", "-pix_fmt", "yuv420p", "-passlogfile", str(raw) + ".log"]
subprocess.run(passes + ["-pass", "1", "-f", "null", "/dev/null"], check=True)
subprocess.run(passes + ["-pass", "2", "-movflags", "+faststart", args.out], check=True)
for f in raw.parent.glob(raw.name + "*"):
    f.unlink()
rows = [np.hstack(sheet[i:i + 4]) for i in range(0, len(sheet) // 4 * 4, 4)]
Image.fromarray(np.vstack(rows)).save(Path(args.out).with_suffix(".sheet.jpg"), quality=85)
print(f"{count} recorded frames, {length:.1f} s clip at {rate} fps, {2 * W}x{H + BAR}, {Path(args.out).stat().st_size / 1e6:.2f} MB")
