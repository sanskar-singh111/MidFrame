"""Makes a silent slow motion clip from a 60 fps recording: 60 fps against the engine's 120.

    python3 bench/clip.py recording.mp4 out.mp4 --start 12 --seconds 12
    python3 bench/clip.py recording.mp4 out.mp4 ... --crop 0.1,0.1,0.8,0.8 --hide 0.7,0,0.3,0.1

--crop keeps one part of the picture, --hide paints over parts of it (names, chat). Both
take left,top,width,height as shares of the recorded picture. The engine sees the whole
picture, they are applied after it. Next to out.mp4 it writes a contact sheet to look through.

    python3 bench/clip.py on.mp4 out.mp4 --off off.mp4 --shift 0.373 --start 17

With --off nothing is built here. Both files are 120 Hz recordings of a phone's screen, of the same drive with MidFrame on
and off, for example a replay of the game. --shift is how much later the same moment comes in the one without MidFrame, in seconds.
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
ap.add_argument("--off", help="the same drive recorded with MidFrame off")
ap.add_argument("--shift", type=float, default=0)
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
    if args.off:
        for x, text in ((0, "MidFrame off, 60 fps"), (W, "MidFrame on, 120 fps")):
            d.text((x + 16, 24), text, font=big, fill=INK, anchor="lm")
            d.text((x + W - 16, 24), f"{args.slow}x slow motion", font=small, fill=GREY, anchor="rm")
        return np.asarray(im)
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


def refreshes(stamps, hz, wanted):
    """For every refresh in [wanted] the picture that was on the screen. A recorder's time stamps are up to half a refresh off, the
    screen is not, so the pictures are put on an even grid first. A picture that the recorder missed leaves the one before it."""
    place = np.arange(len(stamps))
    for _ in range(5):  # the grid that fits the stamps, and the place of every picture on it
        step, begin = np.polyfit(place, stamps, 1)
        place = np.maximum.accumulate(np.round((stamps - begin) / step).astype(int) - np.arange(len(stamps))) + np.arange(len(stamps))
    if abs(1 / step - hz) > 2:
        raise SystemExit(f"the recording has {1 / step:.1f} pictures per second, not {hz}")
    return np.maximum(np.searchsorted(place, np.round((wanted - begin) / step + (0 if hz == 120 else -0.25)), side="right") - 1, 0)


def recorded():
    """Pairs of pictures from the two recordings, one for every refresh of the screen."""
    late = times(args.off)
    late -= late[0]
    wanted = args.start + np.arange(round(args.seconds * 120)) / 120
    sides = []
    for video, stamps, picks in ((args.off, late, refreshes(late, 60, wanted + args.shift)), (args.video, t, refreshes(t, 120, wanted))):
        def pictures(video=video, stamps=stamps, picks=picks):
            for at in range(picks[0], picks[-1] + 1, 60):
                n = min(60, picks[-1] + 1 - at)
                for i, f in enumerate(frames(video, stamps, at, n, w, h)):
                    for _ in range(int((picks == at + i).sum())):
                        yield tidy(f)
        sides.append(pictures())
        print(f"{Path(video).name}: {len(set(picks))} different pictures for {len(picks)} refreshes")
    return zip(*sides)


rate = 120 // args.slow
if args.off:
    count = round(args.seconds * 60)
length = 2 * count / rate + (3 if args.note else 0)
kbit = int(args.megabytes * 8000 / length)
raw = Path(args.out).with_suffix(".lossless.mkv")
enc = subprocess.Popen(["ffmpeg", "-y", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{2 * W}x{H + BAR}",
                        "-r", str(rate), "-i", "-", "-c:v", "libx264", "-preset", "ultrafast", "-qp", "0", str(raw)], stdin=subprocess.PIPE)
if args.note:
    enc.stdin.write(card(args.note).tobytes() * (3 * rate))
sheet, step = [], max(1, count // 24)


def write(left, right, generated=False):
    pair = np.hstack([left, right])
    pair[:, W - 1:W + 1] = BACK
    enc.stdin.write(np.vstack([bar(generated), pair]).tobytes())


if args.off:
    for i, (left, right) in enumerate(recorded()):
        if i % (2 * step) == 0:
            sheet.append(right)
        write(left, right)
WARM, CHUNK = 8, 120  # the HUD score needs some frames before the first one shown
for at in range(first, first + (0 if args.off else count), CHUNK):
    warm, n = min(WARM, at), min(CHUNK, first + count - at)
    clip = frames(args.video, t, at - warm, warm + n + 1, w, h)
    made, _ = interpolate(clip)
    for i in range(warm, min(warm + n, len(made))):
        real = tidy(clip[i])
        if (at + i - warm - first) % step == 0:
            sheet.append(real)
        for generated, right in ((False, real), (True, tidy(made[i]))):
            write(real, right, generated)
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
