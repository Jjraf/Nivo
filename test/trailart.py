import math, io, json, sys, time, urllib.request, urllib.parse
import numpy as np
from PIL import Image
import cairocffi as cairo
UA={"User-Agent":"Nivo/1.0 (personal ski tracker)"}
def get(u,data=None):
    for i in range(4):
        try:
            rq=urllib.request.Request(u,data=data,headers=UA); return urllib.request.urlopen(rq,timeout=120).read()
        except Exception as e: print("retry",u[:60],e); time.sleep(5)
    raise SystemExit("fail "+u)
def op(q):
    for ep in ["https://overpass-api.de/api/interpreter","https://overpass.private.coffee/api/interpreter"]:
        try: return json.loads(get(ep,urllib.parse.urlencode({"data":q}).encode()))
        except SystemExit: pass
    raise SystemExit("overpass")
NAME=sys.argv[1] if len(sys.argv)>1 else "Tremblant"
a=op(f'[out:json][timeout:60];way["landuse"="winter_sports"]["name"~"{NAME}"](45.9,-75,46.5,-74.2);out bb;')
b=max(a["elements"],key=lambda e:(e["bounds"]["maxlat"]-e["bounds"]["minlat"])*(e["bounds"]["maxlon"]-e["bounds"]["minlon"]))["bounds"]
print("area",b)
dl=(b["maxlat"]-b["minlat"])*0.12; dn=(b["maxlon"]-b["minlon"])*0.12
S,Wb,N_,E_=b["minlat"]-dl*1.5,b["minlon"]-dn,b["maxlat"]+dl*2.5,b["maxlon"]+dn
d=op(f'[out:json][timeout:90];(way["piste:type"="downhill"]({S},{Wb},{N_},{E_});way["aerialway"]({S},{Wb},{N_},{E_});way["natural"="water"]({S},{Wb},{N_},{E_});node["natural"="peak"]({S},{Wb},{N_},{E_}););out geom;')
els=d["elements"]; print("elements",len(els))
_pl=[p for e in els if e["type"]=="way" and ("piste:type" in e.get("tags",{}) or "aerialway" in e.get("tags",{})) for p in e.get("geometry",[])]
_la=[p["lat"] for p in _pl]; _lo=[p["lon"] for p in _pl]
dl=(max(_la)-min(_la))*0.10; dn=(max(_lo)-min(_lo))*0.08
S,Wb,N_,E_=min(_la)-dl*1.2,min(_lo)-dn,max(_la)+dl*0.9,max(_lo)+dn
Z=14; WS=256*2**Z
def merc(lat,lon):
    x=(lon+180)/360*WS; s=math.sin(math.radians(lat)); y=(0.5-math.log((1+s)/(1-s))/(4*math.pi))*WS; return x,y
x0,y0=merc(N_,Wb); x1,y1=merc(S,E_)
tx0,ty0,tx1,ty1=int(x0//256),int(y0//256),int(x1//256),int(y1//256)
big=np.zeros(((ty1-ty0+1)*256,(tx1-tx0+1)*256),np.float32)
for ty in range(ty0,ty1+1):
    for tx in range(tx0,tx1+1):
        im=np.asarray(Image.open(io.BytesIO(get(f"https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{Z}/{tx}/{ty}.png"))).convert("RGB")).astype(np.float32)
        big[(ty-ty0)*256:(ty-ty0+1)*256,(tx-tx0)*256:(tx-tx0+1)*256]=im[...,0]*256+im[...,1]+im[...,2]/256-32768
ox,oy=tx0*256,ty0*256
cx0,cy0,cx1,cy1=int(x0-ox),int(y0-oy),int(x1-ox),int(y1-oy)
hz=big[cy0:cy1,cx0:cx1]
SC=2048/hz.shape[1]
W=2048; N=int(hz.shape[0]*SC)
h=np.asarray(Image.fromarray(hz,"F").resize((W,N),Image.BICUBIC)).astype(np.float32)
pxm=156543.03*math.cos(math.radians((S+N_)/2))/2**Z/SC
def tex(lat,lon):
    x,y=merc(lat,lon); return (x-ox-cx0)*SC,(y-oy-cy0)*SC
# hillshade
gy,gx=np.gradient(h,pxm)
slope=np.arctan(np.hypot(gx,gy)); asp=np.arctan2(-gx,gy)
az,alt=math.radians(300),math.radians(38)
sh=np.clip(np.sin(alt)*np.cos(slope)+np.cos(alt)*np.sin(slope)*np.cos(az-asp),0,1)
lit=np.array([252,252,255],np.float32); shd=np.array([140,166,210],np.float32)
t=sh[...,None]**0.9
col=(shd+(lit-shd)*t)
# paint ground features with cairo
surf=cairo.ImageSurface(cairo.FORMAT_ARGB32,W,N); c=cairo.Context(surf)
c.set_line_cap(cairo.LINE_CAP_ROUND); c.set_line_join(cairo.LINE_JOIN_ROUND)
def path(e,close=False):
    pts=[tex(p["lat"],p["lon"]) for p in e["geometry"]]
    c.move_to(*pts[0]); [c.line_to(*p) for p in pts[1:]]
    if close: c.close_path()
    return pts
pistes=[e for e in els if e["type"]=="way" and e.get("tags",{}).get("piste:type")=="downhill" and "geometry" in e]
lifts=[e for e in els if e["type"]=="way" and "aerialway" in e.get("tags",{}) and e["tags"]["aerialway"] not in ("station","pylon","goods") and "geometry" in e]
water=[e for e in els if e["type"]=="way" and e.get("tags",{}).get("natural")=="water" and "geometry" in e]
peaks=[e for e in els if e["type"]=="node" and "name" in e.get("tags",{})]
print(len(pistes),"pistes",len(lifts),"lifts")
corr=42/pxm
# mask surface: R = cleared, G = water
for e in water: path(e,True); c.set_source_rgba(0,1,0,1); c.fill()
c.set_source_rgba(1,0,0,1)
for e in pistes:
    area=e["tags"].get("area")=="yes" or e["geometry"][0]==e["geometry"][-1]
    path(e,area)
    if area: c.fill_preserve()
    c.set_line_width(corr); c.stroke()
for e in lifts: path(e); c.set_line_width(14/pxm); c.stroke()
m=np.frombuffer(surf.get_data(),np.uint8).reshape(N,W,4)
cleared=m[...,2]>128; wat=(m[...,1]>128)&~cleared
col[wat]=np.array([150,178,206])*(0.85+0.15*sh[wat,None])
# difficulty lines on texture
DIF={"novice":(46,158,79),"easy":(46,158,79),"intermediate":(31,95,191),"advanced":(20,20,24),"expert":(20,20,24),"freeride":(230,120,20),"extreme":(20,20,24)}
surf2=cairo.ImageSurface(cairo.FORMAT_ARGB32,W,N); c=cairo.Context(surf2)
c.set_line_cap(cairo.LINE_CAP_ROUND); c.set_line_join(cairo.LINE_JOIN_ROUND)
for e in pistes:
    r,g,bb=DIF.get(e["tags"].get("piste:difficulty"),(31,95,191))
    path(e); c.set_source_rgba(r/255,g/255,bb/255,0.9); c.set_line_width(max(2.5,4.5/pxm)); c.stroke()
m2=np.frombuffer(surf2.get_data(),np.uint8).reshape(N,W,4).astype(np.float32)
al=m2[...,3:4]/255
col=col*(1-al)+m2[...,[2,1,0]]*1.0
# haze toward back
sky=np.array([176,200,232],np.float32)
hz_=(1-np.arange(N)/N)[:,None,None]**2*0.45
col=col*(1-hz_)+sky*hz_
texc=np.clip(col,0,255).astype(np.uint8)
# project
K=0.42; s=2.3/pxm
hr=h-h.min(); off=hr.max()*s+120
H=int(N*K+off+10)
out=np.zeros((H,W,3),np.uint8)
ys=np.linspace(0,1,H)[:,None]
out[:]=(np.array([62,112,190])*(1-ys)+np.array([200,220,242])*ys).astype(np.uint8)[:,None,:] if False else (np.array([70,118,196])*(1-ys)+np.array([206,224,244])*ys).astype(np.uint8)[:,None,:].repeat(W,1)
depth=np.full((H,W),-1e9,np.float32)
yfront=(( (N-1)*K - hr[N-1]*s + off)).astype(int)
ymin=np.minimum(yfront+1,H-1)
cols_all=np.arange(W)
for r in range(N-1,-1,-1):
    nr=min(r+1,N-1)
    for f in (0.75,0.5,0.25,0.0):
        hrow=hr[r]*(1-f)+hr[nr]*f
        y=np.clip((( (r+f)*K - hrow*s + off)).astype(int),0,H-1)
        msk=y<ymin
        if not msk.any(): continue
        cc=cols_all[msk]; yy=y[msk]; gap=ymin[msk]-yy
        colr=texc[r,cc]
        for j in range(int(gap.max())):
            sel=gap>j
            out[yy[sel]+j,cc[sel]]=colr[sel]; depth[yy[sel]+j,cc[sel]]=r
        ymin[msk]=yy
def proj(tx,ty,lift=0):
    tx=min(max(tx,0),W-1); ty=min(max(ty,0),N-1)
    return tx,ty*K-(hr[int(ty),int(tx)])*s+off-lift
# back onto cairo
rgba=np.dstack([out[...,2],out[...,1],out[...,0],np.full((H,W),255,np.uint8)]).copy()
buf=bytearray(rgba.tobytes()); fs=cairo.ImageSurface.create_for_data(buf,cairo.FORMAT_ARGB32,W,H,W*4); c=cairo.Context(fs)
# trees
rng=np.random.default_rng(3); sp=max(5,int(13/pxm))
gyy,gxx=np.mgrid[2:N-2:sp,2:W-2:sp]
gxx=(gxx+rng.uniform(-sp/2,sp/2,gxx.shape)).astype(int).clip(0,W-1); gyy=(gyy+rng.uniform(-sp/2,sp/2,gyy.shape)).astype(int).clip(0,N-1)
ok=~cleared[gyy,gxx]&~wat[gyy,gxx]&(hr[gyy,gxx]<hr.max()*0.985)
tr=sorted(zip(gyy[ok],gxx[ok]))
th=max(6,9/pxm)
cnt=0
for ty,tx in tr:
    X,Y=proj(tx,ty)
    yi=int(Y)
    if yi<0 or yi>=H or depth[yi,tx]-ty>6: continue
    shade=sh[ty,tx]; fog=(1-ty/N)**2*0.45
    sz=th*rng.uniform(0.75,1.25)
    base=np.array(rng.choice([[24,74,54],[30,86,60],[40,92,58],[20,60,50]]))*(0.6+0.55*shade); base=base*(1-fog)+sky*fog
    c.move_to(X,Y-sz*1.9); c.line_to(X+sz*0.55,Y); c.line_to(X-sz*0.55,Y); c.close_path()
    c.set_source_rgb(*(np.clip(base,0,255)/255)); c.fill()
    c.move_to(X,Y-sz*1.9); c.line_to(X-sz*0.55,Y); c.line_to(X-sz*0.1,Y); c.close_path()
    c.set_source_rgba(1,1,1,0.18*shade); c.fill(); cnt+=1
print("trees",cnt)
# lifts
c.set_line_cap(cairo.LINE_CAP_ROUND)
labels=[]
def free(x,y,w,hh):
    for a in labels:
        if x<a[2] and x+w>a[0] and y<a[3] and y+hh>a[1]: return False
    return True
def text(x,y,t,size,rgb=(0.1,0.1,0.12),bold=True,center=False):
    c.select_font_face("DejaVu Sans",0,1 if bold else 0); c.set_font_size(size)
    _,_,ew,eh,_,_=c.text_extents(t); 
    if center: x-=ew/2
    if not free(x-4,y-eh-4,ew+8,eh+8): return False
    labels.append((x-4,y-eh-4,x+ew+4,y+4))
    c.move_to(x,y); c.text_path(t); c.set_source_rgba(1,1,1,0.92); c.set_line_width(size*0.28); c.stroke_preserve(); c.set_source_rgb(*rgb); c.fill()
    return True
for e in lifts:
    pts=[proj(*tex(p["lat"],p["lon"]),lift=10) for p in e["geometry"]]
    c.move_to(*pts[0]); [c.line_to(*p) for p in pts[1:]]
    c.set_source_rgba(0.08,0.08,0.1,0.95); c.set_line_width(3.4); c.stroke()
    for p in (pts[0],pts[-1]):
        c.rectangle(p[0]-4,p[1]-4,8,8); c.set_source_rgb(0.75,0.12,0.12); c.fill()
for e in sorted(lifts,key=lambda e:-len(e["geometry"])):
    n=e["tags"].get("name")
    if n:
        top=min([proj(*tex(p["lat"],p["lon"]),lift=10) for p in (e["geometry"][0],e["geometry"][-1])],key=lambda p:p[1])
        text(top[0]+8,top[1]-6,n,20,(0.62,0.08,0.08))
# run labels
def sym(x,y,d):
    c.save(); r=9
    if d in ("novice","easy"): c.arc(x,y,r,0,7); c.set_source_rgb(0.18,0.62,0.31); c.fill()
    elif d=="intermediate": c.rectangle(x-r,y-r,2*r,2*r); c.set_source_rgb(0.12,0.37,0.75); c.fill()
    else:
        for dx in ((0,) if d=="advanced" else (-9,9)):
            c.move_to(x+dx,y-r-1); c.line_to(x+dx+r,y); c.line_to(x+dx,y+r+1); c.line_to(x+dx-r,y); c.close_path(); c.set_source_rgb(0.05,0.05,0.07); c.fill()
    c.restore()
def plen(e):
    g=e["geometry"]; return sum(math.dist((g[i]["lat"],g[i]["lon"]),(g[i+1]["lat"],g[i+1]["lon"])) for i in range(len(g)-1))
_pp=sorted(pistes,key=lambda e:-plen(e))
for e in _pp[:45]:
    n=e["tags"].get("name"); 
    if not n: continue
    g=e["geometry"]; p=g[len(g)//3]
    tx_,ty_=tex(p["lat"],p["lon"])
    if not(0<tx_<W and 0<ty_<N): continue
    X,Y=proj(tx_,ty_)
    if depth[min(max(int(Y),0),H-1),int(tx_)]-ty_>6: continue
    d=e["tags"].get("piste:difficulty","intermediate")
    if text(X+12,Y+6,n,19,bold=True): sym(X,Y,d)
for e in peaks[:3]:
    X,Y=proj(*tex(e["lat"],e["lon"]))
    text(X,Y-40,e["tags"]["name"].upper(),30,(0.06,0.16,0.33),center=True)
fs.flush()
img=Image.fromarray(np.frombuffer(fs.get_data(),np.uint8).reshape(H,W,4)[...,[2,1,0]].copy())
img.save("trailart.jpg",quality=90); print("size",img.size)
