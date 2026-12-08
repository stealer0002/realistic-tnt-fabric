# Mod icon: 64x64 pixel art, exported upscaled x8 (NEAREST) to 512x512.
# Run from the repo root: python3 pixel-art/icon/build.py
from PIL import Image
import math, random, sys
random.seed(3)
N=64
im=Image.new('RGBA',(N,N));px=im.load()
def lerp(a,b,t): t=max(0,min(1,t)); return tuple(int(a[i]+(b[i]-a[i])*t) for i in range(3))+(255,)
# sky: stepped bands with checker dithering between bands
stops=[(0,(12,13,22)),(20,(26,16,26)),(34,(58,24,26)),(44,(110,40,28)),(52,(190,86,36)),(56,(230,130,50))]
def sky(y):
    for (y0,c0),(y1,c1) in zip(stops,stops[1:]):
        if y0<=y<=y1: return c0,c1,(y-y0)/(y1-y0)
    return stops[-1][1],stops[-1][1],0
# Sky: flat bands (clusters, no checkerboard), one transition row of 2px clumps between bands.
for y in range(N):
    c0,c1,t=sky(y)
    for x in range(N):
        if t < 0.5: c = c0
        else: c = c1
        # transition row: alternate 2px clumps of the two neighbouring bands
        if abs(t-0.5) < 0.5/ max(1,(stops[1][0]-stops[0][0])) + 0.04 and (x//2 + y) % 2 == 0:
            c = c1 if c == c0 else c0
        px[x,y]=c+(255,)
# stars
for (x,y) in [(5,4),(13,9),(52,6),(58,13),(44,3),(8,15),(60,24),(3,26)]:
    px[x,y]=(200,190,180,255)
cx=32
cols=[(52,22,22),(104,40,28),(170,70,34),(226,124,48),(250,184,86),(255,232,160)]
puffs=[(cx+math.cos(math.radians(a))*13, 18+math.sin(math.radians(a))*5, 7.2) for a in range(0,360,30)]
puffs+=[(cx,14,9),(cx-8,16,7.5),(cx+8,16,7.5),(cx,21,7)]
stem=[(cx+math.sin(y*0.5)*0.6,y,4.0+max(0,(y-44))*0.25) for y in range(24,52)]
base=[(cx-9,51,5),(cx+9,51,5),(cx,50,6),(cx-16,53,4),(cx+16,53,4)]
L=(-0.45,-0.89)
def shade(x,y,shapes,amb,heat):
    best=None
    for sx,sy,r in shapes:
        dx,dy=x-sx,y-sy;d=math.hypot(dx,dy)
        if d<r:
            nx,ny=dx/r,dy/r
            l=max(0,-(nx*L[0]+ny*L[1]))*0.65+amb
            l+=heat*max(0,1-math.hypot(x-cx,y-25)/13)  # glow under the cap / in stem
            best=l if best is None else max(best,l)
    return best
cloud=set();ringset=set()
def ring(front):
    for i in range(720):
        a=math.radians(i/2)
        if (math.sin(a)>0)!=front: continue
        x=cx+math.cos(a)*22; y=33+math.sin(a)*3.8
        xi,yi=int(round(x)),int(round(y))
        if 0<=xi<N and 0<=yi<N and (xi,yi) not in ringset and (front or (xi,yi) not in cloud):
            px[xi,yi]=lerp(px[xi,yi][:3],(236,228,218),0.42 if front else 0.25)
            if yi+1<N and (front or (xi,yi+1) not in cloud) and (xi,yi+1) not in ringset:
                px[xi,yi+1]=lerp(px[xi,yi+1][:3],(236,228,218),0.15); ringset.add((xi,yi+1))
            ringset.add((xi,yi))
for y in range(N):
    for x in range(N):
        v=shade(x+.5,y+.5,puffs,0.12,0.6)
        if v is None: v=shade(x+.5,y+.5,stem,0.08,0.5)
        if v is None: v=shade(x+.5,y+.5,base,0.0,0.0)
        if v is not None:
            px[x,y]=cols[max(0,min(5,int(v*5.2)))]+(255,);cloud.add((x,y))
# dark outline around cloud (above ground only)
src=im.copy();sp=src.load()
for y in range(1,N-1):
    for x in range(1,N-1):
        if (x,y) not in cloud and y<55 and any((x+dx,y+dy) in cloud for dx,dy in((1,0),(-1,0),(0,1),(0,-1))):
            px[x,y]=(22,10,14,255)
ring(False);ring(True)
# blocky ground silhouette
for x in range(N):
    h=55+((x//4)*7%3==0)-((x//4)%5==2)
    for y in range(h,N):
        c=(96,46,28) if y==h else ((30,20,20) if x%4 else (22,15,16))
        px[x,y]=c+(255,)
# TNT block, 13px, bottom-right, vanilla-like (red sticks, white band, dark outline)
bx,by,s=45,46,13
for y in range(by,by+s):
    for x in range(bx,bx+s):
        e=x in(bx,bx+s-1) or y in(by,by+s-1)
        if e: c=(18,14,16)
        elif by+5<=y<=by+7: c=(236,232,220) if not (y==by+6 and x in (bx+3,bx+4,bx+5,bx+7,bx+9)) else (40,34,34)
        else: c=(214,44,38) if (x-bx)%3 else (150,26,26)
        if y==by+1 and not e: c=(240,90,70) if (x-bx)%3 else (176,40,36)
        px[x,y]=c+(255,)
# fuse + spark
px[bx+6,by-1]=(70,60,50,255);px[bx+6,by-2]=(255,240,170,255)
for p in[(bx+5,by-3),(bx+7,by-3),(bx+6,by-4),(bx+4,by-2),(bx+8,by-2)]: px[p]=(255,170,60,255)
out=sys.argv[1] if len(sys.argv)>1 else 'src/main/resources/assets/realistic_tnt/icon.png'
im.resize((512,512),Image.NEAREST).save(out)
