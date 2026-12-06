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


def gold(x, y):
    """The gold frame alone (the OUSWIS tile has no white line): bright gold, counted only on and outside the item's
    edge, where a focused item's lifted frame lies and a banner's own gold border never does."""
    if 0 <= x < W and 0 <= y < H:
        r, g, b = px[x, y]
        return r >= 200 and g >= 150 and b <= 150 and r - b >= 70
    return False


OUT = range(-10, 1)
import os
if os.environ.get('RING_WIDE'):
    OUT = range(-28, 8)  # a round icon grown to 85/70 and lifted: its ring stands up to ~25 px out of its 70 px box


hits = total = 0
for x in range(l + w // 5, r - w // 5, 3):
    total += 2
    hits += any(white(x, t + d) for d in BAND) or any(gold(x, t + d) for d in OUT)
    hits += any(white(x, b - d) for d in BAND) or any(gold(x, b - d) for d in OUT)
for y in range(t + h // 4, b - h // 4 + 1, 3):
    total += 2
    hits += any(white(l + d, y) for d in BAND) or any(gold(l + d, y) for d in OUT)
    hits += any(white(r - d, y) for d in BAND) or any(gold(r - d, y) for d in OUT)
print('%.2f' % (hits / total if total else 0))
