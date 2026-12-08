# Nuclear winter "sooty snow" flakes, 8x8, 4 variants: off-white snow greyed by soot, light from the top-left.
# Run from the repo root: python3 pixel-art/winter/build.py
from PIL import Image
import json, os
T = 'src/main/resources/assets/realistic_tnt/textures/particle/'
P = 'src/main/resources/assets/realistic_tnt/particles/'
SNOW = [(132, 128, 124), (168, 163, 156), (196, 190, 180), (214, 208, 196)]   # dirty white, warm-grey ramp
SOOT = (70, 64, 60)
shapes = [
    ["........", "...#....", "..###...", ".#####..", "..###...", "...#....", "........", "........"],
    ["........", "........", "..##....", "..###...", "...##...", "........", "........", "........"],
    ["........", "..#.#...", "...#....", ".#####..", "...#....", "..#.#...", "........", "........"],
    ["........", "........", "...##...", "...##...", "........", "........", "........", "........"],
]
os.makedirs(T, exist_ok=True)
for i, sh in enumerate(shapes):
    im = Image.new('RGBA', (8, 8)); px = im.load()
    for y, row in enumerate(sh):
        for x, c in enumerate(row):
            if c != '#': continue
            up = y == 0 or sh[y - 1][x] != '#'
            left = x == 0 or row[x - 1] != '#'
            down = y == 7 or sh[y + 1][x] != '#'
            right = x == 7 or row[x + 1] != '#'
            col = SNOW[3] if (up and left) else SNOW[2] if (up or left) else SNOW[0] if (down and right) else SNOW[1]
            px[x, y] = col + (230,)
    # one soot speck on the bigger flakes
    if i in (0, 2): px[4, 3] = SOOT + (230,)
    im.save(T + f'sooty_snow_{i}.png')
json.dump({"textures": [f"realistic_tnt:sooty_snow_{i}" for i in range(4)]}, open(P + 'sooty_snow.json', 'w'), indent=2)
