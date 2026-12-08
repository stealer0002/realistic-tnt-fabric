# TNT tier labels: one 3x5 pixel font, number only, centred on the band of the original side texture in src/.
# Run from the repo root: python3 pixel-art/tnt-labels/build.py
from PIL import Image
import sys
SRC='pixel-art/tnt-labels/src/'
A='src/main/resources/assets/realistic_tnt/textures/block/'
F={'0':["111","101","101","101","111"],'1':["01","11","01","01","01"],'2':["111","001","111","100","111"],
'K':["101","101","110","101","101"],'M':["10001","11011","10101","10001","10001"]}
tiers=[('x2','2'),('x10','10'),('x100','100'),('x1000','1K'),('x10000','10K'),('x100000','100K'),('x1000000','1M')]
lum=lambda p:p[0]*.3+p[1]*.59+p[2]*.11
for t,lab in tiers:
    im=Image.open(SRC+f'tnt_{t}_side.png').convert('RGBA');px=im.load()
    from collections import Counter
    mid=[px[x,y] for y in range(6,10) for x in range(16)]
    med=sorted(map(lum,mid))[len(mid)//2]
    ref=Counter(p for p in mid if lum(p)>=med).most_common(1)[0][0]
    # band rows: rows (3..12) where most pixels are close to the band colour or are ink
    rows=[y for y in range(3,13) if sum(1 for x in range(16) if abs(lum(px[x,y])-lum(ref))<25)>=4]
    y0,y1=min(rows),max(rows)
    bandpix=[px[x,y] for y in range(y0,y1+1) for x in range(16) if abs(lum(px[x,y])-lum(ref))<25]
    ink=min((px[x,y] for y in range(y0,y1+1) for x in range(16)),key=lum)
    if lum(ref)<110: ink=(20,18,16,255)
    # clean tile: for each row, the band-coloured pixels in that row, cycled
    for y in range(y0,y1+1):
        rowp=[px[x,y] for x in range(16) if abs(lum(px[x,y])-lum(ref))<25] or [ref]
        for x in range(16): px[x,y]=rowp[(x*7)%len(rowp)]
    w=sum(len(F[g][0]) for g in lab)+len(lab)-1
    x=(16-w+1)//2; y=y0+(y1-y0+1-5+1)//2
    for g in lab:
        for r,row in enumerate(F[g]):
            for c,ch in enumerate(row):
                if ch=='1': px[x+c,y+r]=ink
        x+=len(F[g][0])+1
    im.save(A+f'tnt_{t}_side.png')
    print(t,y0,y1,ink)
