#!/usr/bin/env python3
"""Builds Google Play compliant listing images from docs/images.

Output layout (scripts/play-store/listing/images):
  icon.png                  512x512
  featureGraphic.png        1024x500
  tvBanner.png              1280x720
  phoneScreenshots/NN_*.png 16:9..2:1 (landscape or portrait), RGB
  tvScreenshots/NN_*.png    1920x1080, RGB

Usage: python prepare_assets.py [--check]
"""
import argparse
import math
import sys
from pathlib import Path

from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent.parent
SRC = ROOT / "docs" / "images"
OUT = HERE / "listing" / "images"

MAX_SCREENSHOT_BYTES = 8 * 1024 * 1024
MAX_FEATURE_BYTES = 15 * 1024 * 1024
MAX_ICON_BYTES = 1024 * 1024

ICON_BG = (255, 244, 244)  # @color/ic_launcher_background
ICON_FG = (155, 53, 207)   # #9B35CF from ic_launcher_foreground.xml

# The *_player.png captures are deliberately excluded: they show a camera-rip
# of a copyrighted film (".rip" watermark), which would imply pirated playback.
# Re-shoot player screens with a legitimately licensed/public-domain title
# (e.g. a Blender Foundation film) before adding them back.
PHONE_SOURCES = ["mobile_home.png", "mobile_details.png"]
TV_SOURCES = ["tv_home.png", "tv_details.png"]


def crop_to_max_ratio(img: Image.Image, max_ratio: float = 2.0) -> Image.Image:
    """Center-crops the longer side so that long/short <= max_ratio."""
    w, h = img.size
    if w >= h:
        target_w = min(w, int(h * max_ratio))
        left = (w - target_w) // 2
        return img.crop((left, 0, left + target_w, h))
    target_h = min(h, int(w * max_ratio))
    top = (h - target_h) // 2
    return img.crop((0, top, w, top + target_h))


def cover(img: Image.Image, size: tuple[int, int]) -> Image.Image:
    """Scales and center-crops to exactly `size`."""
    tw, th = size
    scale = max(tw / img.width, th / img.height)
    resized = img.resize((math.ceil(img.width * scale), math.ceil(img.height * scale)), Image.LANCZOS)
    left = (resized.width - tw) // 2
    top = (resized.height - th) // 2
    return resized.crop((left, top, left + tw, top + th))


def to_rgb(img: Image.Image) -> Image.Image:
    if img.mode == "RGB":
        return img
    base = Image.new("RGB", img.size, (0, 0, 0))
    rgba = img.convert("RGBA")
    base.paste(rgba, mask=rgba.split()[3])
    return base


def render_icon(size: int = 512) -> Image.Image:
    """Redraws ic_launcher_foreground.xml (viewport 512, group scale .6 + 102.4)."""
    ss = 4
    px = size * ss
    k = px / 512.0

    def t(v: float) -> float:  # vector coordinate -> group-transformed pixel
        return (v * 0.6 + 102.4) * k

    img = Image.new("RGB", (px, px), ICON_BG)
    d = ImageDraw.Draw(img)
    d.rounded_rectangle((t(108), t(131), t(404), t(324)), radius=30 * 0.6 * k, fill=ICON_FG)
    # Sparkle cut-out (evenOdd): astroid approximation of the 4-point star.
    cx, cy, a, b = 255.5, 227.5, 47.5, 47.5
    pts = []
    for i in range(0, 361, 3):
        r = math.radians(i)
        pts.append((t(cx + a * math.cos(r) ** 3), t(cy + b * math.sin(r) ** 3)))
    d.polygon(pts, fill=ICON_BG)
    d.rounded_rectangle((t(156), t(357), t(356), t(381)), radius=12 * 0.6 * k, fill=ICON_FG)
    return img.resize((size, size), Image.LANCZOS).convert("RGBA")


def save_png(img: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path, "PNG", optimize=True)


def build(src: Path = SRC, out: Path = OUT) -> list[Path]:
    written: list[Path] = []
    banner = to_rgb(Image.open(src / "banner.png"))

    p = out / "icon.png"
    save_png(render_icon(), p)
    written.append(p)

    p = out / "featureGraphic.png"
    save_png(cover(banner, (1024, 500)), p)
    written.append(p)

    p = out / "tvBanner.png"
    save_png(cover(banner, (1280, 720)), p)
    written.append(p)

    for i, name in enumerate(PHONE_SOURCES, 1):
        img = crop_to_max_ratio(to_rgb(Image.open(src / name)), 2.0)
        p = out / "phoneScreenshots" / f"{i:02d}_{Path(name).stem}.png"
        save_png(img, p)
        written.append(p)

    for i, name in enumerate(TV_SOURCES, 1):
        img = to_rgb(Image.open(src / name))
        if img.size != (1920, 1080):
            img = cover(img, (1920, 1080))
        p = out / "tvScreenshots" / f"{i:02d}_{Path(name).stem}.png"
        save_png(img, p)
        written.append(p)
    return written


def check_image(path: Path, kind: str) -> list[str]:
    """Returns a list of policy violations for one image."""
    errs: list[str] = []
    img = Image.open(path)
    w, h = img.size
    size = path.stat().st_size
    if img.format not in ("PNG", "JPEG"):
        errs.append(f"{path.name}: format {img.format}")
    if kind == "icon":
        if (w, h) != (512, 512):
            errs.append(f"{path.name}: icon must be 512x512, got {w}x{h}")
        if size > MAX_ICON_BYTES:
            errs.append(f"{path.name}: icon over 1MB")
    elif kind == "featureGraphic":
        if (w, h) != (1024, 500):
            errs.append(f"{path.name}: feature graphic must be 1024x500, got {w}x{h}")
        if size > MAX_FEATURE_BYTES:
            errs.append(f"{path.name}: over 15MB")
        if "A" in img.getbands():
            errs.append(f"{path.name}: has alpha")
    elif kind == "tvBanner":
        if (w, h) != (1280, 720):
            errs.append(f"{path.name}: TV banner must be 1280x720, got {w}x{h}")
        if "A" in img.getbands():
            errs.append(f"{path.name}: has alpha")
    else:  # screenshots
        if min(w, h) < 320 or max(w, h) > 3840:
            errs.append(f"{path.name}: side out of 320..3840 ({w}x{h})")
        if max(w, h) > 2 * min(w, h):
            errs.append(f"{path.name}: aspect ratio over 2:1 ({w}x{h})")
        if size > MAX_SCREENSHOT_BYTES:
            errs.append(f"{path.name}: over 8MB")
        if "A" in img.getbands():
            errs.append(f"{path.name}: has alpha")
    return errs


def check_all(out: Path = OUT) -> list[str]:
    errs: list[str] = []
    for fname, kind in (("icon.png", "icon"), ("featureGraphic.png", "featureGraphic"), ("tvBanner.png", "tvBanner")):
        f = out / fname
        if not f.is_file():
            errs.append(f"missing {fname}")
        else:
            errs += check_image(f, kind)
    phones = sorted((out / "phoneScreenshots").glob("*.png"))
    tvs = sorted((out / "tvScreenshots").glob("*.png"))
    if not 2 <= len(phones) <= 8:
        errs.append(f"phoneScreenshots count {len(phones)} not in 2..8")
    if not 1 <= len(tvs) <= 8:
        errs.append(f"tvScreenshots count {len(tvs)} not in 1..8")
    for f in phones + tvs:
        errs += check_image(f, "screenshot")
    return errs


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="only validate existing assets")
    args = ap.parse_args()
    if not args.check:
        for p in build():
            im = Image.open(p)
            print(f"wrote {p.relative_to(HERE)}  {im.size[0]}x{im.size[1]}  {p.stat().st_size // 1024} KB")
    errs = check_all()
    if errs:
        print("\n".join(f"ERROR: {e}" for e in errs), file=sys.stderr)
        return 1
    print("All assets compliant.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
