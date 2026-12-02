"""Looks for the focus frame on a screenshot: the share of points along a rectangle's edges with a near-white pixel
within a few pixels of the edge (the frame is a 3 dp white ring; the item may be scaled up a little around it).

  ring.py <screen.png> <l> <t> <r> <b>  -> prints the share, 0.00 to 1.00
"""
import sys
from PIL import Image

img = Image.open(sys.argv[1]).convert('RGB')
W, H = img.size
px = img.load()
l, t, r, b = map(int, sys.argv[2:6])
w, h = r - l, b - t
BAND = range(-18, 10)  # outward to inward: the lift moves the ring out by up to 8% of the size


def white(x, y):
    if 0 <= x < W and 0 <= y < H:
        p = px[x, y]
        return min(p) >= 225
    return False


hits = total = 0
for x in range(l + w // 5, r - w // 5, 3):
    total += 2
    hits += any(white(x, t + d) for d in BAND)
    hits += any(white(x, b - d) for d in BAND)
for y in range(t + h // 4, b - h // 4 + 1, 3):
    total += 2
    hits += any(white(l + d, y) for d in BAND)
    hits += any(white(r - d, y) for d in BAND)
print('%.2f' % (hits / total if total else 0))
