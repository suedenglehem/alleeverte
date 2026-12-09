# One-off: launcher icons from prd/logo.png (user 2026-12-08).
# Square PNG mipmaps + legacy sizes; the logo fills the tile fully.
import io
from PIL import Image

SRC = r"H:\vscode\alleverte\prd\logo.png"
RES = r"H:\vscode\alleverte\app\src\main\res"

im = Image.open(SRC).convert("RGB")
im = im.resize((512, 512), Image.LANCZOS)

SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}

import os
for folder, px in SIZES.items():
    d = os.path.join(RES, folder)
    os.makedirs(d, exist_ok=True)
    ic = im.resize((px, px), Image.LANCZOS)
    ic.save(os.path.join(d, "ic_launcher.png"))
    ic.save(os.path.join(d, "ic_launcher_round.png"))
    print(folder, px)
