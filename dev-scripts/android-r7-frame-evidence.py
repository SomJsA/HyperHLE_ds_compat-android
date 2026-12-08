"""R7 Android device evidence helper.

Two jobs:

1. ``--shrink PATH OUT``: downscale a capture so it can be inspected without
   blowing the image budget (AGENTS.md asks for <=1568 px, >400 KB).
2. ``--edges FRAME...``: report persistent black strips at the drawable edges
   for captures of one drawable, plus a single-frame column/row profile so a
   letterbox band is visible even when the scene is dark.

The edge rule matches ``D:/DeadSpaceR6/report/r7-display-20261208/verify-frame-edges.py``
(a row/column counts as dark when at least 99.5% of its pixels are <= 4), but this
copy also accepts a single frame: on Android the interesting case is "the settled
frame after rotation", not a statistical run of gameplay captures.
"""

import argparse
import json

import numpy as np
from PIL import Image


def load(path):
    with Image.open(path) as image:
        return np.array(image.convert("RGB")), image.size


def strip_width(lines):
    lit = np.flatnonzero(~lines)
    return int(lit[0]) if lit.size else int(lines.size)


def edges(paths):
    frames = [load(path)[0] for path in paths]
    shapes = {frame.shape for frame in frames}
    if len(shapes) != 1:
        raise SystemExit(f"captures differ in size: {sorted(shapes)}")
    height, width = frames[0].shape[:2]
    lum = [frame.max(axis=2) for frame in frames]
    interior = np.s_[height // 4 : height * 3 // 4, width // 4 : width * 3 // 4]
    lit_fraction = [round(float((frame[interior] >= 20).mean()), 4) for frame in frames]
    rows = np.logical_and.reduce([(frame <= 4).mean(axis=1) >= 0.995 for frame in frames])
    cols = np.logical_and.reduce([(frame <= 4).mean(axis=0) >= 0.995 for frame in frames])
    strips = {
        "top": strip_width(rows),
        "bottom": strip_width(rows[::-1]),
        "left": strip_width(cols),
        "right": strip_width(cols[::-1]),
    }
    # Per-edge mean luminance: an application letterbox is near-zero, a real
    # dark scene still has some variance, and a uniform bar has none.
    first = lum[0]
    profile = {
        "left_col_mean": round(float(first[:, 0].mean()), 1),
        "right_col_mean": round(float(first[:, -1].mean()), 1),
        "top_row_mean": round(float(first[0, :].mean()), 1),
        "bottom_row_mean": round(float(first[-1, :].mean()), 1),
        "left_col_std": round(float(first[:, 0].std()), 2),
        "right_col_std": round(float(first[:, -1].std()), 2),
    }
    return {
        "drawable_size": [width, height],
        "frames": [str(path) for path in paths],
        "persistent_strip_px": strips,
        "interior_lit_fraction": lit_fraction,
        "edge_profile": profile,
        "verdict": "no_persistent_black_strip" if max(strips.values()) == 0
        else "inspect_persistent_dark_strip",
    }


def shrink(path, out, longest):
    with Image.open(path) as image:
        scale = min(1.0, longest / max(image.size))
        size = (max(1, int(image.width * scale)), max(1, int(image.height * scale)))
        image.convert("RGB").resize(size, Image.LANCZOS).save(out, optimise=True)
        print(json.dumps({"source": str(path), "out": str(out), "size": list(size)}))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--shrink", nargs=2, metavar=("PATH", "OUT"))
    parser.add_argument("--longest", type=int, default=1400)
    parser.add_argument("--edges", nargs="+", metavar="FRAME")
    args = parser.parse_args()
    if args.shrink:
        shrink(args.shrink[0], args.shrink[1], args.longest)
    if args.edges:
        print(json.dumps(edges(args.edges), indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
