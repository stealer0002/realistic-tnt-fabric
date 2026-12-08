# Fallout particle variants: 4 ash flakes and 2 black rain streaks, 8x8.
# Run from the repo root: python3 pixel-art/fallout/build.py
from PIL import Image
T='src/main/resources/assets/realistic_tnt/textures/particle/'
shapes=[
 ["........","........","...##...","..####..","...###..","....#...","........","........"],
 ["........","........","..#.....","..###...","...###..",".....#..","........","........"],
 ["........","...#....","..###...",".#####..","..###...","...#....","........","........"],
 ["........","........","........","...##...","...##...","........","........","........"],
]
greys=[(150,146,138),(122,118,112),(176,172,164),(98,94,90)]
for i,sh in enumerate(shapes):
    im=Image.new('RGBA',(8,8));px=im.load();g=greys[i]
    for y,row in enumerate(sh):
        for x,c in enumerate(row):
            if c=='#':
                # light from the top-left: lit edge, shaded bottom-right, no random speckle
                lit=(y==0 or row[x-1]!='#' if x>0 else True) and (y==0 or sh[y-1][x]!='#')
                dark=(y==7 or sh[y+1][x]!='#') and (x==7 or row[x+1]!='#')
                d=14 if lit else (-14 if dark else 0)
                px[x,y]=(g[0]+d,g[1]+d,g[2]+d,235)
    im.save(T+f'fallout_ash_{i}.png')
def streak(x0,length,y0,name,shade):
    im=Image.new('RGBA',(8,8));px=im.load()
    for k in range(length):
        t=k/(length-1); a=int(99+118*(1-abs(t-0.5)*2))
        px[x0,y0+k]=(shade,shade-2,shade-4,a)
        if 0.2<t<0.8: px[x0+1,y0+k]=(shade+12,shade+10,shade+6,a//2)
    im.save(T+name)
streak(2,6,1,'black_rain_1.png',20)
streak(4,5,2,'black_rain_2.png',26)
