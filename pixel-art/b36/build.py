# Convair B-36 "Peacemaker" (B-36J Featherweight III): parts list, UV packing, generated Kotlin
# boxes and the 1024x1024 entity texture. Natural-metal top, anti-flash white underside.
# Run from the repo root: python3 pixel-art/b36/build.py
# Writes textures/entity/b36.png and prints the Kotlin part(...) lines for B36Model.kt.
# 1 model unit = 0.25 m (the renderer scales by UNITS_PER_METRE = 4, like the Tu-16).
from PIL import Image
import random, sys

TEX = 1024
OUT = 'src/main/resources/assets/realistic_tnt/textures/entity/b36.png'

parts = []  # (name, x, y, z, w, h, d, kind)
def P(name, x, y, z, w, h, d, kind='metal'):
    parts.append((name, x, y, z, w, h, d, kind))

# Fuselage (nose +Z), ~49.4 m long, ~3.3 m wide
P('f_mid', -6.5, -6.5, -60, 13, 13, 120)
P('f_top', -4.5, -8.5, -58, 9, 2, 116)
P('f_bot', -4.5, 6.5, -58, 9, 2, 116)
P('n1', -6, -6, 60, 12, 12, 20)
P('n2', -5, -5, 80, 10, 10, 12)
P('n_glass', -3, -3.5, 92, 6, 6, 5, 'glass')
P('cock', -4, -10.5, 66, 8, 4, 16, 'glass')
P('a1', -6, -6, -80, 12, 12, 20)
P('a2', -5, -5, -96, 10, 10, 16)
P('tail_gun', -3, -3.5, -104, 6, 6, 8, 'glass')
P('blister_l', 6, -5, 40, 2, 4, 6, 'glass')
P('blister_r', -8, -5, 40, 2, 4, 6, 'glass')
# Wing: 70.1 m span, 7 segments a side, ~15 deg leading-edge sweep, mid-set
for i in range(7):
    x0 = 6.5 + 20 * i
    le = 22 - 5.4 * i
    chord = 46 - 4.4 * i
    th = 3 if i < 4 else 2
    P(f'w{i+1}_l', round(x0, 2), -1.5, round(le - chord, 2), 20, th, round(chord))
    P(f'w{i+1}_r', round(-x0 - 20, 2), -1.5, round(le - chord, 2), 20, th, round(chord))
# Six pusher engines: nacelle along the chord, propeller disc behind the trailing edge
for k, xc in enumerate((24, 50, 76)):
    seg = int((xc - 6.5) // 20)
    le = 22 - 5.4 * seg - 5.4 * (((xc - 6.5) % 20) / 20)
    chord = 46 - 4.4 * seg
    te = le - chord
    for side, sx in (('l', 1), ('r', -1)):
        cx = sx * xc
        P(f'nac{k}_{side}', cx - 3.5, -3.5, round(te - 2), 7, 7, round(chord - 4))
        P(f'spin{k}_{side}', cx - 1.5, -1.5, round(te - 6), 3, 3, 4, 'dark')
        P(f'pa{k}_{side}', cx - 1, -11.5, round(te - 5), 2, 23, 1, 'prop')
        P(f'pb{k}_{side}', cx - 11.5, -1, round(te - 5), 23, 2, 1, 'prop')
# Two pairs of J47 jets in pods under the outer wing
for side, sx in (('l', 1), ('r', -1)):
    xc = sx * 108
    P(f'jet_{side}', xc - 6, 1.5, -18, 12, 6, 30)
    P(f'jet_strut_{side}', xc - 1, 0, -10, 2, 2, 14)
    P(f'jet_ex_{side}', xc - 5, 2, -21, 10, 5, 3, 'dark')
# Tail: ~14 m high, 4 tapering fin pieces; horizontal stabilisers ~21 m span
P('fin1', -1, -18, -100, 2, 10, 34)
P('fin2', -1, -28, -102, 2, 10, 28)
P('fin3', -1, -38, -103, 2, 10, 22)
P('fin4', -1, -46, -103, 2, 8, 16)
for j, (span_x, z0, ch) in enumerate(((6, -100, 24), (20, -101, 20), (34, -102, 15))):
    P(f'stab{j+1}_l', span_x, -2, z0, 14, 2, ch)
    P(f'stab{j+1}_r', -span_x - 14, -2, z0, 14, 2, ch)

def sz(w, h, d):
    import math
    w, h, d = math.ceil(w), math.ceil(h), math.ceil(d)
    return w, h, d, 2 * (d + w), d + h

# Shelf packing, tallest first
order = sorted(range(len(parts)), key=lambda i: -sz(*parts[i][4:7])[4])
uv = {}
x = y = shelf = 0
for i in order:
    w, h, d, fw, fh = sz(*parts[i][4:7])
    if x + fw > TEX:
        x = 0; y += shelf + 1; shelf = 0
    uv[i] = (x, y)
    x += fw + 1
    shelf = max(shelf, fh)
assert y + shelf <= TEX, 'texture too small'

METAL_TOP = [(150, 156, 164), (170, 176, 184), (186, 192, 198), (204, 208, 214)]
WHITE = [(206, 208, 210), (220, 222, 224), (232, 233, 234), (242, 242, 242)]
GLASS = [(28, 40, 58), (40, 58, 82), (64, 90, 120), (110, 140, 170)]
DARK = [(30, 30, 34), (44, 44, 50), (58, 58, 64), (70, 70, 78)]
PROP = [(24, 24, 28), (36, 36, 40), (48, 48, 54), (200, 170, 40)]
RAMPS = {'metal': (METAL_TOP, WHITE), 'glass': (GLASS, GLASS), 'dark': (DARK, DARK), 'prop': (PROP, PROP)}

img = Image.new('RGBA', (TEX, TEX), (0, 0, 0, 0))
px = img.load()

def fill(x0, y0, w, h, ramp, panel=True, shade=1):
    """Flat panels with recessed seams: each 12x10 panel gets one shade (clusters, no per-pixel speckle),
    seams one step darker, and a lit top-left edge on every panel."""
    for yy in range(h):
        for xx in range(w):
            idx = shade
            if panel:
                cell = ((x0 + xx) // 12 * 7 + (y0 + yy) // 10 * 3) % 5
                if cell == 0: idx += 1          # the odd lighter skin panel
                if xx % 12 == 0 or yy % 10 == 0: idx -= 1
                elif xx % 12 == 1 or yy % 10 == 1: idx += 1
            px[x0 + xx, y0 + yy] = ramp[max(0, min(3, idx))] + (255,)

for i, (name, *_r, kind) in enumerate(parts):
    w, h, d, fw, fh = sz(*parts[i][4:7])
    u, v = uv[i]
    top, bot = RAMPS[kind]
    panel = kind == 'metal'
    if kind == 'prop':
        fill(u, v, fw, fh, top, panel=False, shade=1)
        continue
    fill(u + d, v, w, d, top, panel, shade=2)          # top (sky side)
    fill(u + d + w, v, w, d, bot, panel, shade=1)      # underside
    hu = max(1, h // 2)
    for (fx, fwid) in ((u, d), (u + d, w), (u + d + w, d), (u + 2 * d + w, w)):
        fill(fx, v + d, fwid, hu, top, panel, shade=1)
        fill(fx, v + d + hu, fwid, h - hu, bot, panel, shade=1)

# Markings: a black "U.S. AIR FORCE"-style stripe stand-in and a red tail band on the fin sides
def mark(name, color, frac0, frac1):
    i = [p[0] for p in parts].index(name)
    w, h, d, fw, fh = sz(*parts[i][4:7])
    u, v = uv[i]
    for side_u in (u, u + d + w):
        for yy in range(int(h * frac0), int(h * frac1)):
            for xx in range(d):
                px[side_u + xx, v + d + yy] = color + (255,)
mark('fin3', (178, 34, 34), 0.3, 0.6)
mark('fin2', (178, 34, 34), 0.3, 0.6)

# USAF star-and-bar: blue disc, white star, white bars with a red stripe (1947+ pattern).
BLUE, WHITE_I, RED_I = (20, 40, 110), (236, 236, 236), (178, 34, 34)
import math
def insignia(cx, cy, r):
    bar_w, bar_h = r, max(3, r * 2 // 3)
    for yy in range(-bar_h // 2, bar_h - bar_h // 2):
        for xx in range(-r - bar_w, r + bar_w + 1):
            if abs(xx) > r - 1:
                red = abs(yy) <= max(0, bar_h // 6)
                c = (BLUE if abs(yy) == bar_h // 2 else (RED_I if red else WHITE_I))
                px[cx + xx, cy + yy] = c + (255,)
    star = [(math.cos(math.radians(-90 + k * 36)) * (r - 1 if k % 2 == 0 else (r - 1) * 0.4),
             math.sin(math.radians(-90 + k * 36)) * (r - 1 if k % 2 == 0 else (r - 1) * 0.4)) for k in range(10)]
    def inside_star(x, y):
        c = False
        for k in range(10):
            (x1, y1), (x2, y2) = star[k], star[(k + 1) % 10]
            if (y1 > y) != (y2 > y) and x < (x2 - x1) * (y - y1) / (y2 - y1) + x1: c = not c
        return c
    for yy in range(-r, r + 1):
        for xx in range(-r, r + 1):
            if xx * xx + yy * yy <= r * r:
                px[cx + xx, cy + yy] = (WHITE_I if inside_star(xx + .5, yy + .5) else BLUE) + (255,)

def face(name, which):
    i = [p[0] for p in parts].index(name)
    w, h, d, fw, fh = sz(*parts[i][4:7])
    u, v = uv[i]
    return {'top': (u + d, v, w, d), 'bottom': (u + d + w, v, w, d),
            'side_a': (u, v + d, d, h), 'side_b': (u + d + w, v + d, d, h)}[which]

# wings: top of the left outer wing, underside of the right outer wing (USAF convention)
for name, which in (('w6_l', 'top'), ('w6_r', 'bottom')):
    fx, fy, fw_, fh_ = face(name, which)
    r = max(3, min(fw_, fh_) // 5)
    insignia(fx + fw_ // 2, fy + fh_ // 2, r)
# fuselage sides, aft of the wing
for which in ('side_a', 'side_b'):
    fx, fy, fw_, fh_ = face('f_mid', which)
    r = max(3, fh_ // 2 - 1)
    insignia(fx + fw_ // 4 if which == 'side_a' else fx + fw_ * 3 // 4, fy + fh_ // 2, r)

img.save(sys.argv[1] if len(sys.argv) > 1 else OUT)
for i, (name, x0, y0, z0, w, h, d, kind) in enumerate(parts):
    u, v = uv[i]
    print(f'\t\t\tpart(root, "{name}", {u}, {v}, {x0:.2f}f, {y0:.2f}f, {z0:.2f}f, {int(-(-w//1))}, {int(-(-h//1))}, {int(-(-d//1))})')
