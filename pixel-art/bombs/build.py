# Per-country bomb colours with a class-coded nose (red nuclear, black conventional, orange thermobaric).
# Recolours the original sprites in src/. Run from the repo root: python3 pixel-art/bombs/build.py
from PIL import Image
import colorsys, sys
SRC='pixel-art/bombs/src/'
A='src/main/resources/assets/realistic_tnt/textures/'
def recolor_img(im,target,keep_band=False,trocano=False,nose=None):
    px=im.load();W,H=im.size
    th,ts,_=colorsys.rgb_to_hsv(*[c/255 for c in target])
    band=[]
    for y in range(H):
        for x in range(W):
            r,g,b,a=px[x,y]
            if a==0: continue
            h,s,v=colorsys.rgb_to_hsv(r/255,g/255,b/255)
            if 0.12<h<0.4 and 0.06<s<0.6 and v>0.12:
                nr,ng,nb=colorsys.hsv_to_rgb(th,ts,min(1,v))
                px[x,y]=(round(nr*255),round(ng*255),round(nb*255),a)
            elif 0.1<h<0.18 and s>0.6: band.append((x,y))
    if trocano:
        for x,y in band:
            # left half green, right half yellow (Brazilian colours)
            pass
        xs=sorted({x for x,_ in band})
        if xs:
            mid=(xs[0]+xs[-1])/2
            for x,y in band:
                px[x,y]=(0,156,59,255) if (x<mid or len(xs)==1) else (255,223,0,255)
            if len(xs)==1:
                for x,y in band:
                    if x+1<W: px[x+1,y]=(255,223,0,255)
    if nose:
        cols=[x for x in range(W) if any(px[x,y][3] for y in range(H))]
        for x in range(cols[0],cols[0]+nose[1]):
            for y in range(H):
                if px[x,y][3] and sum(px[x,y][:3])>60: px[x,y]=nose[0]
    return im
SOV=(96,118,70); RLM=(84,90,98); SAND=(164,150,108)
RED=(200,40,40,255); BLK=(40,44,48,255); ORG=(240,140,30,255)
jobs=[('item/rds37',SOV,{'nose':(RED,3)}),('item/sc500',RLM,{'nose':(BLK,3)}),('item/trocano',SAND,{'trocano':True,'nose':(ORG,3)}),
('block/rds37_body',SOV,{}),('block/rds37_emblem',SOV,{}),('block/rds37_metal',SOV,{}),
('block/sc500_body',RLM,{}),('block/sc500_metal',RLM,{}),
('block/trocano_body',SAND,{}),('block/trocano_metal',SAND,{}),
]
for p,t,kw in jobs:
    im=Image.open(SRC+p+'.png').convert('RGBA'); recolor_img(im,t,**kw); im.save(A+p+'.png')
# thumbs
for p,t,kw in [('gui/rds37_thumb',SOV,{}),('gui/sc500_thumb',RLM,{}),('gui/trocano_thumb',SAND,{'trocano':False})]:
    im=Image.open(SRC+p+'.png').convert('RGBA'); recolor_img(im,t); im.save(A+p+'.png')
