# Mk 16 (EC-16), weaponised Ivy Mike: anti-flash white casing, red nose = nuclear, box-fin tail.
# Item drawn pixel by pixel; cradle blocks and notebook thumb remap the RDS-37 / SC500 / Ivy Mike sources
# onto the Castle Bravo ramps by luminance. Run from the repo root: python3 pixel-art/mk16/build.py [outdir]
from PIL import Image
import colorsys, sys
SRC = 'pixel-art/bombs/src/'
OUT = sys.argv[1] if len(sys.argv) > 1 else 'src/main/resources/assets/realistic_tnt/textures/'

# Ramps, dark to light: shadows lean purple, highlights lean warm.
BODY = [(118, 116, 124), (156, 156, 160), (192, 190, 186), (218, 214, 204), (236, 232, 218)]  # anti-flash white: cool shadow, warm light
METAL = [(44, 44, 50), (66, 66, 72), (92, 92, 98), (122, 122, 128)]
RED = [(92, 20, 26), (146, 32, 34), (186, 46, 42), (214, 80, 62)]
OUTLINE = (40, 40, 48, 255)

def lum(p): return p[0] * .3 + p[1] * .59 + p[2] * .11

def ramp_at(ramp, t):
    """Continuous colour along a ramp, so small source noise stays small (no speckle)."""
    t = max(0.0, min(1.0, t)) * (len(ramp) - 1)
    i = min(len(ramp) - 2, int(t)); f = t - i
    return tuple(round(ramp[i][k] + (ramp[i + 1][k] - ramp[i][k]) * f) for k in range(3))

def remap(im, ramp):
    px = im.load(); W, H = im.size
    ls = [lum(px[x, y]) for y in range(H) for x in range(W) if px[x, y][3]]
    lo, hi = min(ls), max(ls)
    for y in range(H):
        for x in range(W):
            p = px[x, y]
            if not p[3]: continue
            px[x, y] = ramp_at(ramp, (lum(p) - lo) / max(1, hi - lo)) + (p[3],)
    return im

# ---- item 32x32 ----
def item():
    im = Image.new('RGBA', (32, 32)); px = im.load()
    x0, x1, y0, y1 = 3, 24, 9, 22   # fat capsule body, nose at the left
    rows = y1 - y0 + 1
    def shade(y, ramp):  # light from the top
        t = (y - y0) / (rows - 1)
        return ramp[[3, 3, 2, 2, 2, 1, 1, 1, 1, 0, 0][min(10, int(t * 10.99))] if len(ramp) > 3 else min(len(ramp)-1, int((1 - t) * len(ramp)))]
    for y in range(y0, y1 + 1):
        # rounded left cap: rows near top/bottom start further right
        inset = {0: 3, 1: 2, 2: 1, rows - 3: 1, rows - 2: 2, rows - 1: 3}.get(y - y0, 0)
        for x in range(x0 + inset, x1 + 1):
            if x <= x0 + 3:
                c = RED[[3, 2, 2, 1, 1, 1, 1, 0, 0, 0, 0][min(10, int((y - y0) / (rows - 1) * 10.99))]]
            elif x in (11, 18):
                c = METAL[[3, 3, 2, 2, 2, 1, 1, 1, 1, 0, 0][min(10, int((y - y0) / (rows - 1) * 10.99))]]
            else:
                c = BODY[[4, 3, 3, 2, 2, 2, 2, 1, 1, 0, 0][min(10, int((y - y0) / (rows - 1) * 10.99))]]
            px[x, y] = c + (255,)
    # box-fin tail: a square shroud behind a short cone
    for x in (x1 + 1, x1 + 2):
        for y in range(y0 + 3, y1 - 2): px[x, y] = METAL[2 if y < 16 else 1] + (255,)
    for x in range(x1 + 3, x1 + 7):
        for y in range(y0 + 1, y1):
            if x in (x1 + 3, x1 + 6) or y in (y0 + 1, y1 - 1) or y == (y0 + y1) // 2:
                px[x, y] = METAL[3 if y < 16 else 1] + (255,)
    for x in (11, 18):
        px[x, y0 + 2] = METAL[3] + (255,); px[x, y1 - 2] = METAL[0] + (255,)
    # 1px outline in the object's own dark hue
    src = im.copy(); sp = src.load()
    for y in range(32):
        for x in range(32):
            if sp[x, y][3]: continue
            if any(0 <= x + dx < 32 and 0 <= y + dy < 32 and sp[x + dx, y + dy][3] for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                px[x, y] = OUTLINE
    return im

def thumb():
    im = Image.open(SRC + 'gui/moab_thumb.png').convert('RGBA'); px = im.load(); W, H = im.size
    for y in range(H):
        for x in range(W):
            r, g, b, a = px[x, y]
            h, s, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
            if s < 0.18 and v > 0.28:  # the silver casing (background navy and cyan grid are saturated)
                t = (v - 0.28) / 0.72
                px[x, y] = BODY[min(4, int(t * 5))] + (a,)
    # red nose on the left end of the casing
    cols = [x for x in range(W) if any(px[x, y][:3] in BODY for y in range(H))]
    if cols:
        for x in range(cols[0], cols[0] + 10):
            for y in range(H):
                if px[x, y][:3] in BODY:
                    px[x, y] = RED[min(3, BODY.index(px[x, y][:3]))] + (255,)
    return im

import os
for d in ('item', 'block', 'gui'): os.makedirs(OUT + d, exist_ok=True)
item().save(OUT + 'item/mk16.png')
remap(Image.open(SRC + 'block/rds37_body.png').convert('RGBA'), BODY).save(OUT + 'block/mk16_body.png')
remap(Image.open(SRC + 'block/rds37_metal.png').convert('RGBA'), METAL).save(OUT + 'block/mk16_metal.png')
remap(Image.open(SRC + 'block/sc500_band.png').convert('RGBA'), RED[:3]).save(OUT + 'block/mk16_band.png')
thumb().save(OUT + 'gui/mk16_thumb.png')
