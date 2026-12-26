"""Scores the engine against real in-between frames.

Every second frame of a 120 fps clip is hidden, the engine rebuilds it from its
two neighbours, and the result is compared with the frame that was hidden.

    python3 bench/evaluate.py                  built-in game-like scenes
    python3 bench/evaluate.py my_recording.mp4 any clip (needs ffmpeg)
    python3 bench/evaluate.py --check          pass/fail, for automated tests
"""
import argparse
import re
import subprocess
import sys
from pathlib import Path

import cv2
import numpy as np

ROOT = Path(__file__).resolve().parent.parent
EXE = ROOT / "build" / "midframe"
SCENES = ["run", "flick", "fight", "cut", "start"]


# Lowest average PSNR accepted by --check, about 1 dB under the current results
# on the first 41 frames of each scene.
FLOOR = {"run": 41.0, "flick": 35.5, "fight": 42.0, "start": 47.0, "cut": 48.5}


def psnr(a, b):
    mse = np.mean((a.astype(np.float32) - b.astype(np.float32)) ** 2)
    return 99.0 if mse < 1e-6 else float(10 * np.log10(255.0 ** 2 / mse))


def ssim(a, b):
    a = cv2.cvtColor(a, cv2.COLOR_RGB2GRAY).astype(np.float32)
    b = cv2.cvtColor(b, cv2.COLOR_RGB2GRAY).astype(np.float32)
    blur = lambda x: cv2.GaussianBlur(x, (11, 11), 1.5)
    ma, mb = blur(a), blur(b)
    va, vb, cov = blur(a * a) - ma * ma, blur(b * b) - mb * mb, blur(a * b) - ma * mb
    c1, c2 = 6.5025, 58.5225
    s = ((2 * ma * mb + c1) * (2 * cov + c2)) / ((ma * ma + mb * mb + c1) * (va + vb + c2))
    return float(s.mean())


def optical_flow(a, b):
    """Reference method: OpenCV's DIS optical flow on the CPU, both directions."""
    ga, gb = cv2.cvtColor(a, cv2.COLOR_RGB2GRAY), cv2.cvtColor(b, cv2.COLOR_RGB2GRAY)
    dis = cv2.DISOpticalFlow_create(cv2.DISOPTICAL_FLOW_PRESET_MEDIUM)
    fab, fba = dis.calc(ga, gb, None), dis.calc(gb, ga, None)
    h, w = ga.shape
    gx, gy = np.meshgrid(np.arange(w, dtype=np.float32), np.arange(h, dtype=np.float32))
    wa = cv2.remap(a, gx - 0.5 * fab[..., 0], gy - 0.5 * fab[..., 1], cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)
    wb = cv2.remap(b, gx - 0.5 * fba[..., 0], gy - 0.5 * fba[..., 1], cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)
    return cv2.addWeighted(wa, 0.5, wb, 0.5, 0)


def interpolate(frames, env=None):
    n, h, w, _ = frames.shape
    r = subprocess.run([str(EXE), "interp", str(w), str(h)], input=frames.tobytes(), capture_output=True, env=env)
    if r.returncode:
        sys.exit(r.stderr.decode())
    log = [re.match(r"pair (\d+) bad (\d+)/(\d+) cut (\d) ms ([\d.]+)", l) for l in r.stderr.decode().splitlines()]
    return np.frombuffer(r.stdout, np.uint8).reshape(-1, h, w, 4), [m.groups() for m in log if m]


def load_scene(i, w, h, n, hud=1):
    raw = subprocess.run([str(EXE), "scene", str(i), str(w), str(h), "120", str(n), str(hud)],
                         capture_output=True, check=True).stdout
    return np.frombuffer(raw, np.uint8).reshape(-1, h, w, 4)


def load_video(path, n, height):
    probe = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                            "stream=width,height:stream_side_data=rotation", "-of", "csv=p=0", path],
                           capture_output=True, text=True, check=True).stdout
    nums = [int(x) for x in re.findall(r"-?\d+", probe)]
    vw, vh = nums[0], nums[1]
    if len(nums) > 2 and abs(nums[2]) in (90, 270):
        vw, vh = vh, vw
    h = min(height, vh) // 2 * 2
    w = round(vw * h / vh / 2) * 2
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", path, "-frames:v", str(n), "-vf", f"scale={w}:{h}",
                          "-f", "rawvideo", "-pix_fmt", "rgba", "-"], capture_output=True, check=True).stdout
    return np.frombuffer(raw, np.uint8).reshape(-1, h, w, 4)


def score(name, clip, save=None, baselines=True):
    clip = clip[: (len(clip) - 1) // 2 * 2 + 1]
    real, hidden = clip[0::2], clip[1::2, ..., :3]
    made, log = interpolate(real)
    rows = {"repeat": [], "blend": [], "flow": [], "midframe": []} if baselines else {"midframe": []}
    for i, truth in enumerate(hidden):
        a, b = real[i][..., :3], real[i + 1][..., :3]
        made_by = {"midframe": lambda: made[i][..., :3], "repeat": lambda: a, "flow": lambda: optical_flow(a, b),
                   "blend": lambda: cv2.addWeighted(a, 0.5, b, 0.5, 0)}
        for key in rows:
            img = made_by[key]()
            rows[key].append((psnr(img, truth), ssim(img, truth)))
    cuts = sum(int(l[3]) for l in log)
    out = {k: np.array(v) for k, v in rows.items()}
    print(f"{name:<8} {len(hidden):>3} frames, {cuts} scene cuts")
    for k, v in out.items():
        print(f"  {k:<9} PSNR {v[:, 0].mean():6.2f}  worst {v[:, 0].min():6.2f}   SSIM {v[:, 1].mean():.4f}  worst {v[:, 1].min():.4f}")
    if save:
        worst = int(np.argmin(out["midframe"][:, 0]))
        for tag, i in (("mid", len(hidden) // 2), ("worst", worst)):
            a, b = real[i][..., :3], real[i + 1][..., :3]
            top = np.hstack([cv2.addWeighted(a, 0.5, b, 0.5, 0), optical_flow(a, b)])
            bottom = np.hstack([made[i][..., :3], hidden[i]])
            cv2.imwrite(str(Path(save) / f"{name}_{tag}.png"), cv2.cvtColor(np.vstack([top, bottom]), cv2.COLOR_RGB2BGR))
    return out, log


def check():
    failed = []

    def expect(ok, what):
        print("ok  " if ok else "FAIL", what)
        if not ok:
            failed.append(what)

    still = np.repeat(load_scene(0, 640, 360, 1), 4, axis=0)
    made, _ = interpolate(still)
    expect(np.array_equal(made[-1], still[0]), "a still picture comes back unchanged")

    for w, h in ((64, 64), (607, 1080), (1080, 485), (333, 211)):
        clip = load_scene(1, w, h, 5)
        made, _ = interpolate(clip[0::2])
        # Tiny clips have little detail to match, so only ask for "better than repeating".
        gain = psnr(made[-1][..., :3], clip[3][..., :3]) - psnr(clip[2][..., :3], clip[3][..., :3])
        expect(gain > 0, f"size {w}x{h} works ({gain:+.1f} dB over repeating a frame)")

    _, log = interpolate(load_scene(3, 960, 540, 61)[0::2])
    cuts = [int(l[0]) for l in log if l[3] == "1"]
    expect(cuts == [15, 30], f"scene cuts found at pairs {cuts} at 960x540, expected [15, 30]")

    clip = load_scene(3, 1280, 720, 61)
    made, log = interpolate(clip[0::2])
    cuts = [int(l[0]) for l in log if l[3] == "1"]
    expect(cuts == [15, 30], f"scene cuts found at pairs {cuts}, expected [15, 30]")
    for c in cuts:
        real = clip[0::2]
        expect(any(np.array_equal(made[c - 1], real[k]) for k in (c - 1, c)), f"cut {c} shows a real frame")

    # A part of the picture is the same plain wall before and after the cut, so it matches by chance. A mirrored
    # place even has the same brightness.
    place = clip[2:12:2]
    for what, part, seq in (("another place", 4, clip[20:42:2].copy()), ("a mirrored place", 6, np.concatenate([place, np.flip(place, 2)]))):
        seq[:, :, : seq.shape[2] // part, :3] = (110, 90, 130)
        _, log = interpolate(seq)
        cuts = [int(l[0]) for l in log if l[3] == "1"]
        expect(cuts == [5], f"cut to {what} with the same wall found at pairs {cuts}, expected [5]")

    for s, floor in FLOOR.items():
        out, _ = score(s, load_scene(SCENES.index(s), 1280, 720, 41), baselines=False)
        got = out["midframe"][:, 0].mean()
        expect(got >= floor, f"{s}: {got:.2f} dB, needs {floor}")
    print("all passed" if not failed else f"{len(failed)} failed")
    return 1 if failed else 0


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("video", nargs="?")
    ap.add_argument("--frames", type=int, default=81)
    ap.add_argument("--height", type=int, default=720)
    ap.add_argument("--scenes", default="run,flick,fight,start,cut")
    ap.add_argument("--save", help="folder for comparison pictures (blend, flow / midframe, truth)")
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args()
    if args.check:
        sys.exit(check())
    if args.save:
        Path(args.save).mkdir(parents=True, exist_ok=True)
    if args.video:
        score(Path(args.video).stem, load_video(args.video, args.frames, args.height), args.save)
    else:
        w = args.height * 16 // 9
        for s in args.scenes.split(","):
            score(s, load_scene(SCENES.index(s), w, args.height, args.frames), args.save)
