"""Makes a slow-motion side-by-side video: 60 fps input vs the engine's 120 fps.

    python3 bench/demo.py out.mp4
"""
import subprocess
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

from evaluate import SCENES, interpolate, load_scene

W, H, BAR = 960, 540, 64
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
big, small = ImageFont.truetype(FONT, 24), ImageFont.truetype(FONT, 18)


def bar(scene, generated):
    im = Image.new("RGB", (2 * W, BAR), (20, 22, 26))
    d = ImageDraw.Draw(im)
    d.text((20, 32), "Input: 60 fps", font=big, fill=(240, 240, 240), anchor="lm")
    d.text((W + 20, 32), "MidFrame: 120 fps", font=big, fill=(240, 240, 240), anchor="lm")
    d.text((W - 20, 32), f"scene: {scene}, 4x slow motion", font=small, fill=(170, 175, 182), anchor="rm")
    d.text((2 * W - 20, 32), "generated frame" if generated else "real frame", font=small,
           fill=(245, 190, 90) if generated else (170, 175, 182), anchor="rm")
    d.line((W, 0, W, BAR), fill=(70, 74, 80), width=2)
    return np.asarray(im)


enc = subprocess.Popen(["ffmpeg", "-y", "-v", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{2 * W}x{H + BAR}",
                        "-r", "30", "-i", "-", "-c:v", "libx264", "-crf", "20", "-pix_fmt", "yuv420p",
                        "-movflags", "+faststart", sys.argv[1]], stdin=subprocess.PIPE)
for scene in ("run", "flick", "fight"):
    real = load_scene(SCENES.index(scene), 1280, 720, 97)[0::2]
    made, _ = interpolate(real)
    shrink = lambda f: cv2.resize(f[..., :3], (W, H), interpolation=cv2.INTER_AREA)
    for i in range(4, len(made)):  # skip the first frames while the HUD detector warms up
        left = shrink(real[i])
        for generated, right in ((False, left), (True, shrink(made[i]))):
            pair = np.hstack([left, right])
            pair[:, W - 1:W + 1] = (20, 22, 26)
            enc.stdin.write(np.vstack([bar(scene, generated), pair]).tobytes())
enc.stdin.close()
sys.exit(enc.wait())
