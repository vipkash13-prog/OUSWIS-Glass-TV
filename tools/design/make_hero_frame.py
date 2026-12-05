"""The featured spot's frame (the viewer's wide glass frame, a JPEG on black) as nine-patches: the black made clear
(the gold edge's glow fading into what's behind), 12 dp corners at xhdpi. hero_frame: its dark glass filled;
hero_frame_ring: the middle clear, over the title's picture."""
import sys
import numpy as np
from PIL import Image, ImageDraw

src, out = sys.argv[1], sys.argv[2]
L, T, R, B, RAD, M = 277, 336, 2300, 1097, 92, 44
im = Image.open(src).convert("RGB").crop((L - M, T - M, R + M + 1, B + M + 1))
a = np.asarray(im).astype(np.float32)
w, h = im.size
inner = Image.new("L", (w, h), 0)
ImageDraw.Draw(inner).rounded_rectangle([M + 9, M + 9, w - 1 - M - 9, h - 1 - M - 9], radius=RAD - 9, fill=255)
inner = np.asarray(inner).astype(np.float32) / 255
lum = a.max(axis=2)
outer_alpha = np.clip(lum * 1.5, 0, 255) / 255            # the edge and its glow; black → clear
rgb_outer = np.where(outer_alpha[..., None] > 0, a / np.maximum(outer_alpha[..., None], 1e-3), 0).clip(0, 255)

def make(name, filled):
    alpha = inner * (1.0 if filled else 0.0) + (1 - inner) * outer_alpha
    rgb = inner[..., None] * a + (1 - inner[..., None]) * rgb_outer
    img = Image.fromarray(np.dstack([rgb, alpha * 255]).astype(np.uint8), "RGBA")
    f = 24 / RAD
    img = img.resize((int(w * f), int(h * f)), Image.LANCZOS)
    iw, ih = img.size
    fixed = int(round((M + RAD + 12) * f))
    canvas = Image.new("RGBA", (iw + 2, ih + 2), (0, 0, 0, 0))
    canvas.paste(img, (1, 1))
    p = canvas.load()
    for x in range(1 + fixed, 1 + iw - fixed): p[x, 0] = (0, 0, 0, 255)
    for y in range(1 + fixed, 1 + ih - fixed): p[0, y] = (0, 0, 0, 255)
    for x in range(1, 1 + iw): p[x, ih + 1] = (0, 0, 0, 255)
    for y in range(1, 1 + ih): p[iw + 1, y] = (0, 0, 0, 255)
    canvas.save(f"{out}/{name}.9.png", optimize=True)
    print(name, canvas.size, "fixed", fixed, "edge inset px", round(M * f, 1))

make("hero_frame", True)
make("hero_frame_ring", False)
