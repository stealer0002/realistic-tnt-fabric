"""Charred wood textures (16x16). Run: python3 pixel-art/fire/build.py"""
import os, random
from PIL import Image

OUT = os.path.join(os.path.dirname(__file__), '..', '..', 'src/main/resources/assets/realistic_tnt/textures/block')
# Charcoal ramp, dark to light, slightly warm; ember glints for the cracks.
C = [(18, 15, 14), (29, 24, 22), (42, 35, 31), (58, 49, 43), (77, 66, 57)]
EMBER = [(120, 38, 14), (196, 78, 22)]

def save(img, name):
    os.makedirs(OUT, exist_ok=True)
    img.save(os.path.join(OUT, name + '.png'))

def bark():
    rnd = random.Random(7)
    img = Image.new('RGB', (16, 16))
    # Alligatored char: vertical grain broken by horizontal checks every few pixels.
    rows = [rnd.choice([3, 4, 5]) for _ in range(16)]
    for x in range(16):
        col = x % 4
        for y in range(16):
            v = 2 + (1 if col == 1 else 0) - (1 if col == 3 else 0)
            v += rnd.choice([0, 0, 0, -1, 1])
            img.putpixel((x, y), C[max(0, min(4, v))])
    for x in range(16):
        y0 = (x * 7 + rows[x]) % 4
        for y in range(y0, 16, 4):
            img.putpixel((x, y), C[0])
            if y + 1 < 16 and rnd.random() < 0.5:
                img.putpixel((x, y + 1), C[3])
    for _ in range(4):
        x, y = rnd.randrange(16), rnd.randrange(16)
        if img.getpixel((x, y)) == C[0]:
            img.putpixel((x, y), EMBER[rnd.randrange(2)])
    return img

def top():
    rnd = random.Random(11)
    img = Image.new('RGB', (16, 16), C[0])
    for x in range(16):
        for y in range(16):
            d = max(abs(x - 7.5), abs(y - 7.5))
            if d > 6.5:
                v = 1
            else:
                v = 3 if int(d) % 3 == 0 else 2
            v += rnd.choice([0, 0, -1])
            img.putpixel((x, y), C[max(0, v)])
    for i in range(5):  # radial cracks from the heart
        x = 8 + rnd.randint(-1, 1)
        y = 8 + rnd.randint(-1, 1)
        dx, dy = rnd.choice([(1, 0), (-1, 0), (0, 1), (0, -1)])
        for _ in range(rnd.randint(3, 6)):
            img.putpixel((x, y), C[0])
            x, y = x + dx, y + dy
            if not (0 <= x < 16 and 0 <= y < 16):
                break
    img.putpixel((8, 8), EMBER[0])
    return img

def planks():
    rnd = random.Random(3)
    img = Image.new('RGB', (16, 16))
    for y in range(16):
        board = y // 4
        for x in range(16):
            v = 2 + rnd.choice([0, 0, 0, -1, 1])
            if y % 4 == 3:
                v = 0
            elif y % 4 == 0:
                v = min(4, v + 1)
            img.putpixel((x, y), C[v])
        seam = (board * 5 + 3) % 16
        if y % 4 != 3:
            img.putpixel((seam, y), C[0])
    for _ in range(6):  # charring blisters
        x, y = rnd.randrange(16), rnd.randrange(16)
        if y % 4 != 3:
            img.putpixel((x, y), C[1])
    for _ in range(2):
        x, y = rnd.randrange(16), rnd.randrange(16)
        if img.getpixel((x, y)) == C[0]:
            img.putpixel((x, y), EMBER[0])
    return img

save(bark(), 'charred_log')
save(top(), 'charred_log_top')
save(planks(), 'charred_planks')
