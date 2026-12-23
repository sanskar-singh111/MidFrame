"""Draws docs/compare.png: one hidden frame, rebuilt by blending, optical flow and the engine.

    python3 bench/compare.py out.png [scene] [frame]
"""
import sys

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFont

from evaluate import SCENES, interpolate, load_scene, optical_flow, psnr

W, H, BAR, GAP = 960, 540, 44, 10
FONT = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 22)

path = sys.argv[1]
scene = sys.argv[2] if len(sys.argv) > 2 else "flick"
i = int(sys.argv[3]) if len(sys.argv) > 3 else 8  # about average for flick

clip = load_scene(SCENES.index(scene), 1280, 720, 2 * i + 3)
made, _ = interpolate(clip[0::2])
a, truth, b = (clip[2 * i + k][..., :3] for k in range(3))
panels = [("Simple blend", cv2.addWeighted(a, 0.5, b, 0.5, 0)), ("OpenCV optical flow", optical_flow(a, b)),
          ("MidFrame", made[i][..., :3]), ("Real frame (hidden from all three)", truth)]

out = Image.new("RGB", (2 * W + GAP, 2 * (H + BAR) + GAP), (20, 22, 26))
draw = ImageDraw.Draw(out)
for k, (name, img) in enumerate(panels):
    x, y = k % 2 * (W + GAP), k // 2 * (H + BAR + GAP)
    title = name if img is truth else f"{name}   {psnr(img, truth):.1f} dB"
    draw.text((x + 14, y + BAR // 2), title, font=FONT, fill=(240, 240, 240), anchor="lm")
    out.paste(Image.fromarray(cv2.resize(img, (W, H), interpolation=cv2.INTER_AREA)), (x, y + BAR))
    print(title)
out.save(path, optimize=True)
