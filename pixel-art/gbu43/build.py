# GBU-43/B MOAB: USAF olive drab, yellow HE band, black nose = conventional, lattice (grid) fins.
# Item drawn pixel by pixel; cradle blocks and notebook thumb remap the RDS-37 / SC500 / Trocano sources.
# Run from the repo root: python3 pixel-art/gbu43/build.py [outdir]
from PIL import Image
import colorsys, os, sys
SRC = 'pixel-art/bombs/src/'
OUT = sys.argv[1] if len(sys.argv) > 1 else 'src/main/resources/assets/realistic_tnt/textures/'

OD = [(40, 42, 28), (56, 60, 38), (72, 76, 48), (90, 94, 62), (114, 116, 82)]      # olive drab, darker/browner than RDS-37
METAL = [(30, 32, 26), (46, 50, 40), (64, 68, 56), (84, 88, 74)]
YELLOW = [(150, 112, 20), (204, 164, 40), (232, 196, 70)]
NOSE = [(24, 26, 28), (38, 40, 44), (54, 56, 60)]
OUTLINE = (24, 26, 16, 255)

def lum(p): return p[0] * .3 + p[1] * .59 + p[2] * .11

def ramp_at(ramp, t):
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
            if p[3]: px[x, y] = ramp_at(ramp, (lum(p) - lo) / max(1, hi - lo)) + (p[3],)
    return im

def row_shade(ramp, y, y0, y1):  # light from the top
    t = 1 - (y - y0) / max(1, y1 - y0)
    return ramp_at(ramp, 0.15 + 0.8 * t)

def item():
    im = Image.new('RGBA', (32, 32)); px = im.load()
    y0, y1 = 13, 19
    for x in range(3, 25):
        # rounded ogive nose: rows trimmed near the tip
        trim = {3: 2, 4: 1, 5: 1}.get(x, 0)
        for y in range(y0 + trim, y1 - trim + 1):
            if x <= 5: c = row_shade(NOSE, y, y0, y1)
            elif 8 <= x <= 9: c = row_shade(YELLOW, y, y0, y1)
            else: c = row_shade(OD, y, y0, y1)
            px[x, y] = c + (255,)
    # tail cone narrowing to the fin hub
    for x, (a, b) in zip(range(25, 28), ((14, 18), (14, 18), (15, 17))):
        for y in range(a, b + 1): px[x, y] = row_shade(METAL, y, y0, y1) + (255,)
    # lattice fins above and below: 4x4 boxes with a cross
    for top in (8, 20):
        for x in range(24, 30):
            for y in range(top, top + 5):
                edge = x in (24, 26, 29) or y in (top, top + 2, top + 4)
                if edge: px[x, y] = METAL[3 if y < 16 else 1] + (255,)
    # seam lines along the body
    for x in (14, 20):
        for y in range(y0, y1 + 1): px[x, y] = row_shade(OD[:3], y, y0, y1) + (255,)
    src = im.copy(); sp = src.load()
    for y in range(32):
        for x in range(32):
            if not sp[x, y][3] and any(0 <= x + dx < 32 and 0 <= y + dy < 32 and sp[x + dx, y + dy][3]
                                       for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                px[x, y] = OUTLINE
    return im

def is_bg(p):  # night-blue panel and its cyan grid
    r, g, b = p[:3]
    return b > r + 8 and b >= g

def thumb():
    im = Image.open(SRC + 'gui/trocano_thumb.png').convert('RGBA'); px = im.load(); W, H = im.size
    bomb = [(x, y) for y in range(H) for x in range(W) if not is_bg(px[x, y]) and lum(px[x, y]) > 30]
    xs = [x for x, _ in bomb]
    band_x = min((x for x, y in bomb if colorsys.rgb_to_hsv(*[c / 255 for c in px[x, y][:3]])[1] > 0.6
                  and 0.1 < colorsys.rgb_to_hsv(*[c / 255 for c in px[x, y][:3]])[0] < 0.2), default=0)
    x0, x1 = min(xs), max(xs)
    for x, y in bomb:
        r, g, b, a = px[x, y]
        h, s_, v = colorsys.rgb_to_hsv(r / 255, g / 255, b / 255)
        if x < band_x - 1 and x < x0 + 40:
            px[x, y] = ramp_at(NOSE, v) + (a,)                                  # black nose
        elif 0.1 < h < 0.2 and s_ > 0.6 and x <= band_x + 8:
            px[x, y] = ramp_at(YELLOW, v) + (a,)                                # USAF yellow band
        else:
            px[x, y] = ramp_at(OD, (v - 0.1) / 0.6) + (a,)                      # olive drab, emblem painted over
            if x > x1 - 44 and (x - x1) % 5 == 0 and y % 2 == 0:
                px[x, y] = METAL[0] + (a,)                                      # lattice hint on the fins
    return im

for d in ('item', 'block', 'gui'): os.makedirs(OUT + d, exist_ok=True)
item().save(OUT + 'item/gbu43.png')
remap(Image.open(SRC + 'block/rds37_body.png').convert('RGBA'), OD).save(OUT + 'block/gbu43_body.png')
remap(Image.open(SRC + 'block/rds37_metal.png').convert('RGBA'), METAL).save(OUT + 'block/gbu43_metal.png')
remap(Image.open(SRC + 'block/sc500_band.png').convert('RGBA'), YELLOW).save(OUT + 'block/gbu43_band.png')
thumb().save(OUT + 'gui/gbu43_thumb.png')
