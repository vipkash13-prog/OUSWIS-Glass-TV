"""The design's glass frame (a 2800x2000 picture) as nine-patches: the corners and the gold edge keep their size, the
middle stretches. card: 11 dp corners at xhdpi; small: 10 dp; *_ring: the same with a clear middle (over pictures)."""
import sys
from PIL import Image, ImageDraw
src, out = sys.argv[1], sys.argv[2]
im = Image.open(src).convert("RGBA")
M = 24                      # a little of the glow kept outside the gold edge
L, T, R, B = 194, 194, 2606, 1806   # the gold edge's outer box
RADIUS = 130                # its corners, in the picture's pixels
crop = im.crop((L - M, T - M, R + M, B + M))

def ring(img, f):
    """The middle made clear: everything inside the gold edge's inner side (its 12 px width, scaled)."""
    a = img.getchannel("A")
    mask = Image.new("L", img.size, 0)
    d = ImageDraw.Draw(mask)
    inset = (M + 16) * f
    r = max(1, (RADIUS - 16) * f)
    d.rounded_rectangle([inset, inset, img.width - 1 - inset, img.height - 1 - inset], radius=r, fill=255)
    a = Image.composite(Image.new("L", img.size, 0), a, mask)
    img = img.copy(); img.putalpha(a)
    return img

def ninepatch(img, f, name):
    w, h = img.size
    fixed = int(round((M + RADIUS + 20) * f))
    out_img = Image.new("RGBA", (w + 2, h + 2), (0, 0, 0, 0))
    out_img.paste(img, (1, 1))
    p = out_img.load()
    black = (0, 0, 0, 255)
    for x in range(1 + fixed, 1 + w - fixed): p[x, 0] = black          # stretch across
    for y in range(1 + fixed, 1 + h - fixed): p[0, y] = black          # stretch down
    for x in range(1, 1 + w): p[x, h + 1] = black                      # no padding: content as laid out
    for y in range(1, 1 + h): p[w + 1, y] = black
    out_img.save(f"{out}/{name}.9.png", optimize=True)
    print(name, out_img.size, "fixed", fixed)

for name, corner_px in (("frame_card", 22), ("frame_small", 20)):  # 11 dp and 10 dp corners
    f = corner_px / RADIUS
    sized = crop.resize((int(crop.width * f), int(crop.height * f)), Image.LANCZOS)
    ninepatch(sized, f, name)
    ninepatch(ring(sized, f), f, name + "_ring")
