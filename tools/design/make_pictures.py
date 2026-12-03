"""The design's weather and mosque pictures, cut out of the viewer's two sheets: each picture's inside only (no frame,
no black around it), its dark background made clear so it sits on the card's glass, its edges faded."""
import sys
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

grid, pair, out = sys.argv[1], sys.argv[2], sys.argv[3]

def cut(src, box, name, width, lo=40, hi=95):
    im = Image.open(src).convert("RGB").crop(box)
    a = np.asarray(im).astype(np.float32)
    lum = a.max(axis=2)
    alpha = np.clip((lum - lo) / (hi - lo), 0, 1)           # black → clear, the picture stays
    w, h = im.size
    feather = Image.new("L", (w, h), 0)
    m = int(min(w, h) * 0.07)
    ImageDraw.Draw(feather).rounded_rectangle([m, m, w - 1 - m, h - 1 - m], radius=m * 2, fill=255)
    feather = np.asarray(feather.filter(ImageFilter.GaussianBlur(m * 0.8))).astype(np.float32) / 255
    rgba = np.dstack([a, alpha * feather * 255]).astype(np.uint8)
    pic = Image.fromarray(rgba, "RGBA")
    pic = pic.resize((width, int(h * width / w)), Image.LANCZOS)
    pic.save(f"{out}/{name}.png", optimize=True)
    print(name, pic.size)

# the six weather states (the sheet of six), inside each frame
cols = [(210, 712), (1044, 1546), (1877, 2379)]
rows = [(153, 660), (780, 1286)]
names = [["wx_clear", "wx_cloudy", "wx_rain"], ["wx_dust", "wx_night_clear", "wx_night_cloudy"]]
for r, (y0, y1) in enumerate(rows):
    for c, (x0, x1) in enumerate(cols):
        cut(grid, (x0, y0, x1, y1), names[r][c], 320)
# partly cloudy, and the mosque (its building and crescent, the empty dark under it left out)
cut(pair, (225, 190, 1110, 1140), "wx_partly", 320)
cut(pair, (1470, 170, 2385, 1120), "prayer_mosque", 360, lo=30, hi=80)
