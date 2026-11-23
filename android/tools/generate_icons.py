"""Regenerate every APEX icon/logo asset from the master logo.

Usage (from the repo root):  python3 android/tools/generate_icons.py
Master: android/apex-logo.png (square, >= 1024 px). Needs Pillow.

Outputs
- res/drawable-nodpi/apex_mark.png              in-app logo (home, typing, voice)
- res/drawable-nodpi/apex_icon_foreground.png   adaptive icon foreground (inside the 66/108 safe zone)
- res/mipmap-*/ic_launcher(.png|_round.png)     legacy launcher icons
- store/play-icon-512.png                       Google Play listing icon (512x512, no alpha)
"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.join(os.path.dirname(__file__), "..")
RES = os.path.join(ROOT, "app", "src", "main", "res")
logo = Image.open(os.path.join(ROOT, "apex-logo.png")).convert("RGBA")

os.makedirs(os.path.join(RES, "drawable-nodpi"), exist_ok=True)
logo.resize((512, 512), Image.LANCZOS).convert("RGB").save(os.path.join(RES, "drawable-nodpi", "apex_mark.png"), optimize=True)

fg = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
side = int(432 * 0.62)
fg.paste(logo.resize((side, side), Image.LANCZOS), ((432 - side) // 2, (432 - side) // 2))
fg.save(os.path.join(RES, "drawable-nodpi", "apex_icon_foreground.png"), optimize=True)

for density, px in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]:
    out = os.path.join(RES, f"mipmap-{density}")
    os.makedirs(out, exist_ok=True)
    logo.resize((px, px), Image.LANCZOS).convert("RGB").save(os.path.join(out, "ic_launcher.png"), optimize=True)
    big = logo.resize((px * 4, px * 4), Image.LANCZOS)
    mask = Image.new("L", big.size, 0)
    ImageDraw.Draw(mask).ellipse((0, 0, big.width - 1, big.height - 1), fill=255)
    rnd = Image.new("RGBA", big.size, (0, 0, 0, 0))
    rnd.paste(big, (0, 0), mask)
    rnd.resize((px, px), Image.LANCZOS).save(os.path.join(out, "ic_launcher_round.png"), optimize=True)
os.makedirs(os.path.join(ROOT, "store"), exist_ok=True)
logo.resize((512, 512), Image.LANCZOS).convert("RGB").save(os.path.join(ROOT, "store", "play-icon-512.png"), optimize=True)
print("icons regenerated")
