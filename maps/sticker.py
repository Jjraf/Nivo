"""Prototype of the 3D mountain share sticker: a floating cut-out of the real terrain with the route on it."""
import math, sys, io, json
import numpy as np
from PIL import Image, ImageFilter
import cairocffi as cairo
sys.path.insert(0, __import__('os').path.dirname(__file__))
import render

def merc(lat, lon, z):
    ws = 256 * 2 ** z
    x = (lon + 180) / 360 * ws; s = math.sin(math.radians(lat))
    return x, (0.5 - math.log((1 + s) / (1 - s)) / (4 * math.pi)) * ws

def fake_day():
    """A pretend day at Tremblant: a few lifts up and the longest trails down."""
    a = render.overpass('[out:json];way["landuse"="winter_sports"]["name"~"Tremblant"](46,-75,46.5,-74.3);out bb;')
    b = max(a["elements"], key=lambda e: (e["bounds"]["maxlat"]-e["bounds"]["minlat"]))["bounds"]
    pistes, lifts, _, _ = render.fetch((b["minlat"], b["minlon"], b["maxlat"], b["maxlon"]))
    lifts_all = lifts
    lifts = sorted(lifts, key=lambda e: -render.plen(e))[:4]
    runs = sorted([p for p in pistes if p["tags"].get("area") != "yes"], key=lambda e: -render.plen(e))[:7]
    segs = []
    rnd = np.random.default_rng(3)
    plan = [0, 0, 0, 1, 2, 2, 3, 0, 4]  # three laps of the first trail, two of the third...
    for n, i in enumerate(plan):
        segs.append(("lift", [(q["lat"], q["lon"]) for q in lifts[i % len(lifts)]["geometry"]]))
        g = [(q["lat"], q["lon"]) for q in runs[i]["geometry"]]
        # Dense points with a slow random drift, like real GPS on a different line down the same trail.
        dense = []
        for a, b in zip(g, g[1:]):
            for t in np.linspace(0, 1, 8, endpoint=False): dense.append((a[0] + (b[0]-a[0])*t, a[1] + (b[1]-a[1])*t))
        dense.append(g[-1])
        drift = np.cumsum(rnd.normal(0, 1, (len(dense), 2)), axis=0)
        drift -= np.linspace(drift[0], drift[-1], len(dense))
        drift = drift / (np.abs(drift).max() + 1e-9) * 0.00022
        segs.append(("run", [(p[0] + d[0], p[1] + d[1]*1.4) for p, d in zip(dense, drift)]))
    return segs, pistes, lifts_all

def sticker(segs, pistes, lifts_all, out, W=1400):
    pts = [p for _, s in segs for p in s]
    la = [p[0] for p in pts]; lo = [p[1] for p in pts]
    clat, clon = (min(la)+max(la))/2, (min(lo)+max(lo))/2
    z = 14
    # Disc radius in metres: covers the route with a margin.
    xs = [merc(*p, z) for p in pts]
    cx, cy = merc(clat, clon, z)
    rpx = max(math.hypot(x-cx, y-cy) for x, y in xs) * 1.09 + 14
    x0, y0, x1, y1 = cx-rpx, cy-rpx, cx+rpx, cy+rpx
    tx0, ty0, tx1, ty1 = int(x0//256), int(y0//256), int(x1//256), int(y1//256)
    big = np.zeros(((ty1-ty0+1)*256, (tx1-tx0+1)*256), np.float32)
    for ty in range(ty0, ty1+1):
        for tx in range(tx0, tx1+1):
            im = np.asarray(Image.open(io.BytesIO(render.get(f"https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{tx}/{ty}.png"))).convert("RGB")).astype(np.float32)
            big[(ty-ty0)*256:(ty-ty0+1)*256, (tx-tx0)*256:(tx-tx0+1)*256] = im[...,0]*256+im[...,1]+im[...,2]/256-32768
    hz = big[int(y0-ty0*256):int(y1-ty0*256), int(x0-tx0*256):int(x1-tx0*256)]
    sat = np.zeros(((ty1-ty0+1)*256, (tx1-tx0+1)*256, 3), np.uint8)
    for ty in range(ty0, ty1+1):
        for tx in range(tx0, tx1+1):
            im = np.asarray(Image.open(io.BytesIO(render.get(f"https://tiles.maps.eox.at/wmts/1.0.0/s2cloudless-2024_3857/default/g/{z}/{ty}/{tx}.jpg"))).convert("RGB"))
            sat[(ty-ty0)*256:(ty-ty0+1)*256, (tx-tx0)*256:(tx-tx0+1)*256] = im
    sat = sat[int(y0-ty0*256):int(y1-ty0*256), int(x0-tx0*256):int(x1-tx0*256)]
    # For checking: the photo, north up, with the route on it.
    chk = Image.fromarray(sat).convert("RGB"); from PIL import ImageDraw; dd = ImageDraw.Draw(chk)
    for kind, sg in segs:
        dd.line([(merc(*q, z)[0]-x0, merc(*q, z)[1]-y0) for q in sg], fill=(60, 140, 255) if kind == "run" else (255, 170, 40), width=2)
    chk.resize((chk.width*2, chk.height*2)).save("satellite.png")
    # Forest: dark, green pixels in the photo.
    sf = sat.astype(np.float32)
    forest0 = ((sf[..., 1] - (sf[..., 0] + sf[..., 2])/2 > 4) & (sf.mean(axis=2) < 90)).astype(np.float32)
    n0 = hz.shape[0]
    # Viewer stands on the side the runs face.
    def hat(lat, lon):
        x, y = merc(lat, lon, z); return hz[min(max(int(y-y0),0),n0-1), min(max(int(x-x0),0),hz.shape[1]-1)]
    face = [0.0]*4
    for kind, s in segs:
        if kind != "run": continue
        a, b = s[0], s[-1]
        if hat(*a) < hat(*b): a, b = b, a
        (ax, ay), (bx, by) = merc(*a, z), merc(*b, z)
        ang = math.degrees(math.atan2(bx-ax, by-ay))
        k = 0 if -45 <= ang < 45 else 3 if 45 <= ang < 135 else 1 if -135 <= ang < -45 else 2
        face[k] += math.hypot(bx-ax, by-ay)
    k = int(np.argmax(face))
    hz = np.rot90(hz, k)
    forest0 = np.rot90(forest0, k)
    N = W
    SC = W / hz.shape[1]
    h = np.asarray(Image.fromarray(np.ascontiguousarray(hz), "F").resize((W, N), Image.BICUBIC)).astype(np.float32)
    k1 = np.array([1, 4, 6, 4, 1], np.float32); k1 /= k1.sum()
    h = np.apply_along_axis(lambda r: np.convolve(r, k1, mode="same"), 1, h)
    h = np.apply_along_axis(lambda r: np.convolve(r, k1, mode="same"), 0, h).astype(np.float32)
    w0 = big.shape  # unused
    def tex(lat, lon):
        x, y = merc(lat, lon, z); bx, by = x-x0, y-y0; L = 2*rpx-1
        rx, ry = [(bx, by), (by, L-bx), (L-bx, L-by), (L-by, bx)][k]
        return rx*SC, ry*SC
    pxm = 156543.03*math.cos(math.radians(clat))/2**z/SC
    gy, gx = np.gradient(h, pxm)
    slope = np.arctan(np.hypot(gx, gy)); asp = np.arctan2(-gx, gy)
    az, alt = math.radians(305), math.radians(36)
    sh = np.clip(np.sin(alt)*np.cos(slope)+np.cos(alt)*np.sin(slope)*np.cos(az-asp), 0, 1)
    # Snow: warm-white light, cool blue shadow, a touch of ambient occlusion from slope.
    lit = np.array([255, 253, 250], np.float32); shd = np.array([128, 154, 198], np.float32)
    t = (sh**0.85)[..., None]
    col = shd + (lit - shd)*t
    col *= (1 - 0.10*np.clip(slope/0.9, 0, 1))[..., None]
    # The disc.
    yy, xx = np.mgrid[0:N, 0:W]
    R = W/2 - 4
    dist = np.hypot(xx - W/2, yy - N/2)
    inside = dist < R
    # Trees: cleared where the route goes.
    surf = cairo.ImageSurface(cairo.FORMAT_ARGB32, W, N); c = cairo.Context(surf)
    c.set_line_cap(cairo.LINE_CAP_ROUND); c.set_line_join(cairo.LINE_JOIN_ROUND); c.set_source_rgba(1, 0, 0, 1)
    for e in pistes:
        p = [tex(q["lat"], q["lon"]) for q in e["geometry"]]; c.move_to(*p[0]); [c.line_to(*q) for q in p[1:]]
        if e["tags"].get("area") == "yes" or e["geometry"][0] == e["geometry"][-1]: c.close_path(); c.fill_preserve()
        c.set_line_width(48/pxm); c.stroke()
    for e in lifts_all:
        p = [tex(q["lat"], q["lon"]) for q in e["geometry"]]; c.move_to(*p[0]); [c.line_to(*q) for q in p[1:]]
        c.set_line_width(16/pxm); c.stroke()
    surf.flush()
    cleared = np.frombuffer(surf.get_data(), np.uint8).reshape(N, W, 4)[..., 2] > 100
    groomed = np.asarray(Image.fromarray((cleared*255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(3))).astype(np.float32)/255
    col = col*(1-0.5*groomed[..., None]) + np.minimum(col*1.08, 255)*0.5*groomed[..., None]
    hr = h - h[inside].min()
    K = 0.5; s_ = 1.8/pxm
    depth_px = 70
    off = hr.max()*s_ + 40
    H = int(N*K + off + depth_px + 40)
    outp = np.zeros((H, W, 4), np.uint8)
    depth = np.full((H, W), -1e9, np.float32)
    ymin = np.full(W, H, np.int32)
    base = (-hr[inside].min() + 0) # 0
    cols_all = np.arange(W)
    # Rock sides first: for each column, from the front edge of the disc down.
    front = np.full(W, -1, np.int32)
    for x in range(W):
        dx = x - W/2
        if abs(dx) >= R: continue
        front[x] = int(N/2 + math.sqrt(R*R - dx*dx)) - 1
    for x in range(W):
        r = front[x]
        if r < 0: continue
        ytop = int(r*K - hr[r, x]*s_ + off)
        ybot = int(r*K - (0 - 0)*s_ + off + depth_px)
        ybot = max(ybot, ytop + 30)
        n = ybot - ytop
        f = np.linspace(0, 1, n)[:, None]
        # Strata: dark slate with faint bands, lit a little on the left.
        side = 0.78 + 0.32*(1 - x/W)  # lit from the left
        rock = (np.array([92, 108, 130])*(1-f)**1.4 + np.array([34, 42, 56])*(1-(1-f)**1.4))*side
        # A snowy lip where the snow meets the rock.
        lip = np.clip(1 - f*n/9, 0, 1)
        rock = rock*(1-lip) + np.array([232, 238, 246])*lip
        outp[ytop:ybot, x, :3] = np.clip(rock, 0, 255).astype(np.uint8)
        outp[ytop:ybot, x, 3] = 255
        ymin[x] = ytop
    # Snow lip along the top of the rock.
    texc = np.clip(col, 0, 255).astype(np.uint8)
    for r in range(N-1, -1, -1):
        nr = min(r+1, N-1)
        for f in (0.75, 0.5, 0.25, 0.0):
            hrow = hr[r]*(1-f) + hr[nr]*f
            y = np.clip(((r+f)*K - hrow*s_ + off).astype(int), 0, H-1)
            m = (y < ymin) & inside[r]
            if not m.any(): continue
            cc = cols_all[m]; yy_ = y[m]; gap = ymin[m] - yy_
            cr = texc[r, cc]
            for j in range(int(min(gap.max(), 60))):
                sel = gap > j
                outp[yy_[sel]+j, cc[sel], :3] = cr[sel]; outp[yy_[sel]+j, cc[sel], 3] = 255
                depth[yy_[sel]+j, cc[sel]] = r
            ymin[m] = yy_
    def proj(tx, ty, lift=0):
        tx = min(max(tx, 0), W-1); ty = min(max(ty, 0), N-1)
        return tx, ty*K - hr[int(ty), int(tx)]*s_ + off - lift
    def hidden(x, y, ty):
        yi = min(max(int(y), 0), H-1); return depth[yi, min(max(int(x), 0), W-1)] - ty > 6
    buf = bytearray(np.ascontiguousarray(outp[..., [2, 1, 0, 3]]).tobytes())
    # cairo wants premultiplied; our alpha is 0 or 255, fine.
    fs = cairo.ImageSurface.create_for_data(buf, cairo.FORMAT_ARGB32, W, H, W*4); c = cairo.Context(fs)
    # Trees.
    rng = np.random.default_rng(7); sp = max(6, int(20/pxm)); th = max(9, 13/pxm)
    gyy, gxx = np.mgrid[2:N-2:sp, 2:W-2:sp]
    gxx = (gxx + rng.uniform(-sp/2, sp/2, gxx.shape)).astype(int).clip(0, W-1)
    gyy = (gyy + rng.uniform(-sp/2, sp/2, gyy.shape)).astype(int).clip(0, N-1)
    # Clumps: a smooth noise field decides where forest is thick and where it opens into glades.
    # Trees only where the satellite photo shows forest.
    forest = np.asarray(Image.fromarray((np.ascontiguousarray(forest0)*255).astype(np.uint8)).resize((W, N), Image.BILINEAR).filter(ImageFilter.GaussianBlur(2))).astype(np.float32)/255
    keep = rng.random(gxx.shape) < np.clip(forest[gyy, gxx]*1.15, 0, 0.97)
    # A tree just below a trail would stand up over it; keep those out too.
    reach = int(th * 2.0 / K)
    blocked = cleared.copy()
    for d in range(1, reach):
        blocked[d:] |= cleared[:-d]
    ok = keep & inside[gyy, gxx] & ~blocked[gyy, gxx] & (hr[gyy, gxx] < hr.max()*0.92) & (dist[gyy, gxx] < R-8)
    greens = np.array([[30, 74, 64], [38, 88, 72], [24, 62, 58], [46, 96, 76]], np.float32)
    for ty, tx in sorted(zip(gyy[ok], gxx[ok])):
        X, Y = proj(tx, ty)
        if hidden(X, Y, ty): continue
        shade = sh[ty, tx]; sz = th*rng.uniform(0.7, 1.25)
        bc = greens[rng.integers(4)]*(0.62+0.5*shade)
        c.move_to(X, Y-sz*2.0); c.line_to(X+sz*0.55, Y); c.line_to(X-sz*0.55, Y); c.close_path()
        c.set_source_rgb(*(np.clip(bc, 0, 255)/255)); c.fill()
        c.move_to(X, Y-sz*2.0); c.line_to(X-sz*0.55, Y); c.line_to(X-sz*0.12, Y); c.close_path()
        c.set_source_rgba(1, 1, 1, 0.20*shade); c.fill()
        # Snow on the branches.
        c.move_to(X, Y-sz*2.0); c.line_to(X+sz*0.2, Y-sz*1.35); c.line_to(X-sz*0.2, Y-sz*1.35); c.close_path()
        c.set_source_rgba(1, 1, 1, 0.75); c.fill()
    # Route: lifts as fine amber dashes, runs as Nivo blue with a white halo.
    c.set_line_cap(cairo.LINE_CAP_ROUND); c.set_line_join(cairo.LINE_JOIN_ROUND)
    for kind, s in segs:
        if kind != "lift": continue
        p = [proj(*tex(*q), lift=12) for q in s]
        c.move_to(*p[0]); [c.line_to(*q) for q in p[1:]]
        c.set_dash([10, 8]); c.set_line_width(4.5); c.set_source_rgba(0.85, 0.55, 0.12, 0.95); c.stroke()
    c.set_dash([])
    # Each run is its own see-through strand: repeated trails show as several lines, deeper where they overlap.
    runs = [[proj(*tex(*q), lift=2) for q in s] for kind, s in segs if kind == "run"]
    # Laps of the same trail (same start and finish) side by side, so each one shows.
    raw = [s for kind, s in segs if kind == "run"]
    def near(a, b): return math.hypot((a[0]-b[0])*111000, (a[1]-b[1])*111000*math.cos(math.radians(a[0]))) < 120
    lane = [0]*len(raw); groups = []
    for i, r in enumerate(raw):
        for g in groups:
            if near(r[0], raw[g[0]][0]) and near(r[-1], raw[g[0]][-1]): g.append(i); break
        else: groups.append([i])
    for g in groups:
        for n, i in enumerate(g): lane[i] = (n + 1)//2 * (1 if n % 2 else -1) if len(g) > 1 else 0
        if len(g) % 2 == 0:
            for i in g: lane[i] += 0.5
    def shift(p, by):
        if by == 0: return p
        out = []
        for j in range(len(p)):
            a = p[max(j-3, 0)]; b = p[min(j+3, len(p)-1)]
            dx, dy = b[0]-a[0], b[1]-a[1]; L = math.hypot(dx, dy) or 1
            out.append((p[j][0] - dy/L*by, p[j][1] + dx/L*by))
        return out
    runs = [shift(p, lane[i]*6.5) for i, p in enumerate(runs)]
    for p in runs:
        c.move_to(*p[0]); [c.line_to(*q) for q in p[1:]]
        c.set_line_width(8.5); c.set_source_rgba(1, 1, 1, 0.65); c.stroke()
    for p in runs:
        c.move_to(*p[0]); [c.line_to(*q) for q in p[1:]]
        c.set_line_width(4.5); c.set_source_rgba(0.10, 0.38, 0.80, 0.85); c.stroke()
    # North arrow on the rock, bottom left.
    ang = {0: -math.pi/2, 1: math.pi, 2: math.pi/2, 3: 0.0}[k]  # screen direction of north
    nx = W*0.2; ny = max(y for y in range(H) if outp[y, int(W*0.2), 3] > 0) - depth_px*0.55
    c.arc(nx, ny, 22, 0, 2*math.pi); c.set_source_rgba(1, 1, 1, 0.92); c.fill()
    dx, dy = math.cos(ang), math.sin(ang)*0.6
    c.move_to(nx + dx*15, ny + dy*15); c.line_to(nx - dy*8 - dx*8, ny + dx*8 - dy*8); c.line_to(nx + dy*8 - dx*8, ny - dx*8 - dy*8); c.close_path()
    c.set_source_rgb(0.149, 0.443, 0.796); c.fill()
    c.select_font_face("DejaVu Sans", 0, 1); c.set_font_size(18); c.set_source_rgba(1, 1, 1, 0.95)
    c.move_to(nx + 28, ny + 7); c.show_text("N")
    fs.flush()
    img = np.frombuffer(bytes(buf), np.uint8).reshape(H, W, 4)[..., [2, 1, 0, 3]]
    ys = np.where(img[..., 3].max(axis=1) > 0)[0]
    img = img[max(0, ys.min()-20): ys.max()+20]
    # Soft shadow under the island, so it sits on any photo.
    im = Image.fromarray(np.ascontiguousarray(img), "RGBA")
    a = np.asarray(im)[..., 3]
    shadow = Image.fromarray((a > 0).astype(np.uint8)*110, "L").filter(ImageFilter.GaussianBlur(22))
    canvas = Image.new("RGBA", (im.width, im.height + 40), (0, 0, 0, 0))
    canvas.paste(Image.new("RGBA", im.size, (0, 0, 0, 255)), (0, 30), shadow)
    canvas.alpha_composite(im, (0, 0))
    canvas.save(out)
    return canvas

def compose(island, out):
    """The full sticker: stats on top, the mountain, NIVO underneath. Clear background."""
    from PIL import ImageDraw, ImageFont
    W, H = 1080, 1600
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    bold = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 104)
    reg = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf", 42)
    brand = ImageFont.truetype("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf", 112)
    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0)); sd = ImageDraw.Draw(shadow)
    d = ImageDraw.Draw(img)
    y = 70
    for label, value in [("Distance", "42.6 km"), ("Vertical", "5,120 m"), ("Time", "5h 42m")]:
        for dd, col in ((sd, (0, 0, 0, 150)), (d, None)):
            dd.text((W/2, y), label, font=reg, anchor="mt", fill=col or (255, 255, 255, 220))
            dd.text((W/2, y + 54), value, font=bold, anchor="mt", fill=col or (255, 255, 255, 255))
        y += 200
    isl = island.copy(); isl.thumbnail((980, 760))
    ix = (W - isl.width)//2; iy = y + 20
    for dd, col in ((sd, (0, 0, 0, 150)), (d, None)):
        tw = d.textlength("N I V O", font=brand)
        dd.text((W/2, H - 70), "N I V O", font=brand, anchor="mb", fill=col or (160, 200, 254, 255))
    shadow = shadow.filter(ImageFilter.GaussianBlur(10))
    out_img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    out_img.alpha_composite(shadow, (0, 4)); out_img.alpha_composite(img)
    out_img.alpha_composite(isl, (ix, iy))
    out_img.save(out)
    print("saved", out)

if __name__ == "__main__":
    isl = sticker(*fake_day(), "island.png")
    compose(isl, "sticker.png")
