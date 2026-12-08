"""Charred wood textures (16x16): log side, log top, planks. Run from the repo root: python3 pixel-art/fire/build.py

Style notes: light from the top-left, shading in 2-4 px clumps (no single-pixel speckle), every
texture tiles seamlessly, the log side has one dim 2 px ember in a crack so the 3x3 tile shows no grid.
"""
import os, random
from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), '..', '..', 'src/main/resources/assets/realistic_tnt/textures/block')
# Charcoal ramp, dark to light, cool shadows and warm highlights.
C = [(17, 15, 18), (28, 24, 24), (41, 35, 32), (57, 48, 42), (76, 64, 54)]
EMBER = [(112, 36, 16), (184, 72, 24)]

def save(img, name):
    os.makedirs(OUT, exist_ok=True)
    img.save(os.path.join(OUT, name + '.png'))

def bark():
    """Alligatored char: vertical strips of blocky scales split by dark cracks."""
    rnd = random.Random(7)
    img = Image.new('RGB', (16, 16))
    # vertical strips of uneven width, cut into scales 3-6 px tall with a staggered start (wraps for tiling)
    x0 = 0
    for w in (5, 3, 4, 4):
        y = rnd.randrange(5)
        heights = []
        while sum(heights) < 16:
            heights.append(rnd.choice([3, 4, 5, 6]))
        heights[-1] -= sum(heights) - 16
        for h in heights:
            if h <= 0: continue
            for dy in range(h):
                yy = (y + dy) % 16
                for dx in range(w):
                    if dy == h - 1:
                        v = 0                       # deep crack under each scale
                    elif dx == w - 1:
                        v = 1                       # shallow seam between strips
                    elif dy == 0:
                        v = 3                       # lit top edge
                    else:
                        v = 2
                    img.putpixel((x0 + dx, yy), C[v])
            if h >= 5 and w >= 4:                   # big scales get a highlight clump
                img.putpixel((x0 + 1, (y + 1) % 16), C[4]); img.putpixel((x0 + 2, (y + 1) % 16), C[4])
            y = (y + h) % 16
        x0 += w
    # one dim ember
    # one dim ember, 2 px, low in a crack
    for x in range(16):
        if img.getpixel((x, 11)) == C[0] and 4 <= x <= 10:
            img.putpixel((x, 11), EMBER[0]); img.putpixel((x + 1, 11), EMBER[0]); break
    return img

def top():
    """Cross-cut: charred bark ring outside, growth rings inside, two short radial cracks."""
    img = Image.new('RGB', (16, 16))
    for x in range(16):
        for y in range(16):
            d = max(abs(x - 7.5), abs(y - 7.5))
            if d > 6.5:
                v = 1 if (x + y) % 5 else 0           # bark rim
            elif d > 5.5:
                v = 3                                  # cambium edge, lit
            else:
                v = 2 if int(d) % 2 else 1            # growth rings
            if d <= 1: v = 3                           # heart
            img.putpixel((x, y), C[v])
    # light from the top-left: brighten the rim on the top and left sides
    for i in range(1, 15):
        img.putpixel((i, 1), C[4]); img.putpixel((1, i), C[4])
    for (x0, y0, dx, dy, n) in ((8, 8, 1, 1, 4), (7, 8, -1, 0, 4)):
        x, y = x0, y0
        for _ in range(n):
            x, y = x + dx, y + dy
            img.putpixel((x, y), C[0])
    img.putpixel((7, 7), EMBER[0])
    return img

def planks():
    """Four boards, horizontal grain streaks, staggered butt joints, charred edges."""
    rnd = random.Random(3)
    img = Image.new('RGB', (16, 16))
    for board in range(4):
        y0 = board * 4
        for dy in range(4):
            for x in range(16):
                v = 1 if dy == 3 else (3 if dy == 0 else 2)
                img.putpixel((x, y0 + dy), C[v])
        # grain streaks: 3-5 px runs, one shade darker, on the two middle rows
        for dy in (1, 2):
            x = rnd.randrange(16)
            for _ in range(2):
                n = rnd.choice([3, 4, 5])
                for k in range(n):
                    img.putpixel(((x + k) % 16, y0 + dy), C[1])
                x = (x + n + rnd.choice([3, 4])) % 16
        seam = (board * 6 + 3) % 16
        for dy in range(3):
            img.putpixel((seam, y0 + dy), C[0])
        img.putpixel(((seam + 1) % 16, y0), C[4])
    return img

save(bark(), 'charred_log')
save(top(), 'charred_log_top')
save(planks(), 'charred_planks')
