"""Draws a painted, 3D trail map for one ski area from OpenStreetMap lifts and trails
and the free AWS terrain tiles. Used by the library job (.github/workflows/maps.yml)."""
import math, io, json, time, urllib.request, urllib.parse
import numpy as np
from PIL import Image
import cairocffi as cairo

UA = {"User-Agent": "Nivo/1.0 (personal ski tracker trail-map library)"}

def get(u, data=None, tries=4):
    for i in range(tries):
        try:
            return urllib.request.urlopen(urllib.request.Request(u, data=data, headers=UA), timeout=180).read()
        except Exception as e:
            print("  retry", u[:70], e); time.sleep(8 * (i + 1))
    raise RuntimeError("failed " + u[:80])

def overpass(q):
    last = None
    for ep in ["https://overpass-api.de/api/interpreter", "https://overpass.private.coffee/api/interpreter"]:
        try:
            return json.loads(get(ep, urllib.parse.urlencode({"data": q}).encode(), tries=3))
        except Exception as e:
            last = e
    raise last

LIFT_SKIP = {"station", "pylon", "goods", "zip_line", "yes"}
DIF = {"novice": (46, 158, 79), "easy": (46, 158, 79), "intermediate": (31, 95, 191), "advanced": (20, 20, 24),
       "expert": (20, 20, 24), "freeride": (230, 120, 20), "extreme": (20, 20, 24)}
SKY = np.array([176, 200, 232], np.float32)

def fetch(bounds):
    """Lifts, trails, lakes and peaks in and around the area."""
    s, w, n, e = bounds
    dl, dn = (n - s) * 0.3 + 0.004, (e - w) * 0.3 + 0.006
    s, w, n, e = s - dl, w - dn, n + dl, e + dn
    d = overpass(f'[out:json][timeout:120];(way["piste:type"="downhill"]({s},{w},{n},{e});way["aerialway"]({s},{w},{n},{e});'
                 f'way["natural"="water"]({s},{w},{n},{e});node["natural"="peak"]["name"]({s},{w},{n},{e}););out geom;')
    els = d["elements"]
    ways = [x for x in els if x["type"] == "way" and len(x.get("geometry", [])) > 1]
    pistes = [x for x in ways if x.get("tags", {}).get("piste:type") == "downhill"]
    lifts = [x for x in ways if x.get("tags", {}).get("aerialway", "station") not in LIFT_SKIP]
    water = [x for x in ways if x.get("tags", {}).get("natural") == "water"]
    peaks = [x for x in els if x["type"] == "node"]
    return pistes, lifts, water, peaks

def plen(e):
    g = e["geometry"]
    return sum(math.dist((g[i]["lat"], g[i]["lon"] * 0.7), (g[i + 1]["lat"], g[i + 1]["lon"] * 0.7)) for i in range(len(g) - 1))

def render(data, outs, width=2048):
    """Writes one picture per view (front, and back when enough trails face the other way).
    Returns the list of views drawn."""
    pistes, lifts, water, peaks = data
    pts = [p for e in pistes + lifts for p in e["geometry"]]
    la = sorted(p["lat"] for p in pts); lo = sorted(p["lon"] for p in pts)
    q = lambda l, f: l[int(f * (len(l) - 1))]
    S, N_, W_, E_ = q(la, .01), q(la, .99), q(lo, .01), q(lo, .99)
    dl, dn = (N_ - S) * 0.14 + 0.002, (E_ - W_) * 0.14 + 0.003
    S, N_, W_, E_ = S - dl, N_ + dl, W_ - dn, E_ + dn
    Z = 14 if (E_ - W_) < 0.3 else 13
    WS = 256 * 2 ** Z
    def merc(lat, lon):
        x = (lon + 180) / 360 * WS; s_ = math.sin(math.radians(lat))
        return x, (0.5 - math.log((1 + s_) / (1 - s_)) / (4 * math.pi)) * WS
    x0, y0 = merc(N_, W_); x1, y1 = merc(S, E_)
    tx0, ty0, tx1, ty1 = int(x0 // 256), int(y0 // 256), int(x1 // 256), int(y1 // 256)
    big = np.zeros(((ty1 - ty0 + 1) * 256, (tx1 - tx0 + 1) * 256), np.float32)
    for ty in range(ty0, ty1 + 1):
        for tx in range(tx0, tx1 + 1):
            im = np.asarray(Image.open(io.BytesIO(get(f"https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{Z}/{tx}/{ty}.png"))).convert("RGB")).astype(np.float32)
            big[(ty - ty0) * 256:(ty - ty0 + 1) * 256, (tx - tx0) * 256:(tx - tx0 + 1) * 256] = im[..., 0] * 256 + im[..., 1] + im[..., 2] / 256 - 32768
    ox, oy = tx0 * 256, ty0 * 256
    cx0, cy0 = int(x0 - ox), int(y0 - oy)
    hz0 = big[cy0:int(y1 - oy), cx0:int(x1 - ox)]
    h0, w0 = hz0.shape
    def base(lat, lon):
        x, y = merc(lat, lon); return x - ox - cx0, y - oy - cy0
    def hat(bx, by):
        return hz0[min(max(int(by), 0), h0 - 1), min(max(int(bx), 0), w0 - 1)]
    # Which way do the trails face? Downhill vectors, weighted by length, sorted into S/E/N/W.
    face = {0: 0.0, 1: 0.0, 2: 0.0, 3: 0.0}  # k for np.rot90: 0 viewer south, 3 east, 2 north, 1 west
    for e in pistes:
        a, b = base(e["geometry"][0]["lat"], e["geometry"][0]["lon"]), base(e["geometry"][-1]["lat"], e["geometry"][-1]["lon"])
        if hat(*a) < hat(*b): a, b = b, a
        dx, dy = b[0] - a[0], b[1] - a[1]
        if dx == dy == 0: continue
        ang = math.degrees(math.atan2(dx, dy))  # 0 = south
        k = 0 if -45 <= ang < 45 else 3 if 45 <= ang < 135 else 1 if -135 <= ang < -45 else 2
        face[k] += math.hypot(dx, dy)
    main = max(face, key=face.get)
    views = [("front", main)]
    back = (main + 2) % 4
    if face[back] > 0.28 * sum(face.values()):
        views.append(("back", back))
    drawn = []
    for (vname, k), out in zip(views, outs):
        draw_view(k, hz0, base, pistes, lifts, water, peaks, Z, (S + N_) / 2, width, out)
        drawn.append(vname)
    return drawn

def draw_view(k, hz0, base, pistes, lifts, water, peaks, Z, latc, W, out):
    h0, w0 = hz0.shape
    hz = np.rot90(hz0, k).astype(np.float32)
    SC = W / hz.shape[1]
    N = int(hz.shape[0] * SC)
    def rot(bx, by):
        return [(bx, by), (by, w0 - 1 - bx), (w0 - 1 - bx, h0 - 1 - by), (h0 - 1 - by, bx)][k]
    def tex(lat, lon):
        x, y = rot(*base(lat, lon)); return x * SC, y * SC
    h = np.asarray(Image.fromarray(np.ascontiguousarray(hz), "F").resize((W, N), Image.BICUBIC)).astype(np.float32)
    pxm = 156543.03 * math.cos(math.radians(latc)) / 2 ** Z / SC
    gy, gx = np.gradient(h, pxm)
    slope = np.arctan(np.hypot(gx, gy)); asp = np.arctan2(-gx, gy)
    az, alt = math.radians(300), math.radians(38)
    sh = np.clip(np.sin(alt) * np.cos(slope) + np.cos(alt) * np.sin(slope) * np.cos(az - asp), 0, 1)
    lit = np.array([252, 252, 255], np.float32); shd = np.array([140, 166, 210], np.float32)
    col = shd + (lit - shd) * sh[..., None] ** 0.9

    def path(c, e, close=False):
        p = [tex(q["lat"], q["lon"]) for q in e["geometry"]]
        c.move_to(*p[0]); [c.line_to(*x) for x in p[1:]]
        if close: c.close_path()
    def is_area(e):
        return e["tags"].get("area") == "yes" or e["geometry"][0] == e["geometry"][-1]
    surf = cairo.ImageSurface(cairo.FORMAT_ARGB32, W, N); c = cairo.Context(surf)
    c.set_line_cap(cairo.LINE_CAP_ROUND); c.set_line_join(cairo.LINE_JOIN_ROUND)
    for e in water: path(c, e, True); c.set_source_rgba(0, 1, 0, 1); c.fill()
    c.set_source_rgba(1, 0, 0, 1)
    for e in pistes:
        a = is_area(e); path(c, e, a)
        if a: c.fill_preserve()
        c.set_line_width(42 / pxm); c.stroke()
    for e in lifts: path(c, e); c.set_line_width(14 / pxm); c.stroke()
    surf.flush()
    m = np.frombuffer(surf.get_data(), np.uint8).reshape(N, W, 4)
    cleared = m[..., 2] > 128; wat = (m[..., 1] > 128) & ~cleared
    col[wat] = np.array([150, 178, 206]) * (0.85 + 0.15 * sh[wat, None])
    s2 = cairo.ImageSurface(cairo.FORMAT_ARGB32, W, N); c = cairo.Context(s2)
    c.set_line_cap(cairo.LINE_CAP_ROUND); c.set_line_join(cairo.LINE_JOIN_ROUND)
    for e in pistes:
        r, g, b = DIF.get(e["tags"].get("piste:difficulty"), (31, 95, 191))
        path(c, e); c.set_source_rgba(r / 255, g / 255, b / 255, 0.9); c.set_line_width(max(2.5, 4.5 / pxm)); c.stroke()
    s2.flush()
    m2 = np.frombuffer(s2.get_data(), np.uint8).reshape(N, W, 4).astype(np.float32)
    al = m2[..., 3:4] / 255
    col = col * (1 - al) + m2[..., [2, 1, 0]]
    hzf = (1 - np.arange(N) / N)[:, None, None] ** 2 * 0.45
    col = col * (1 - hzf) + SKY * hzf
    texc = np.clip(col, 0, 255).astype(np.uint8)

    # Tilt the ground and lift it by height, front rows first; later rows only show above them.
    K = 0.42; s = 2.3 / pxm
    hr = h - h.min(); off = hr.max() * s + 130
    H = int(N * K + off + 10)
    ys = np.linspace(0, 1, H)[:, None]
    outp = (np.array([70, 118, 196]) * (1 - ys) + np.array([206, 224, 244]) * ys).astype(np.uint8)[:, None, :].repeat(W, 1)
    depth = np.full((H, W), -1e9, np.float32)
    yfront = np.clip(((N - 1) * K - hr[N - 1] * s + off).astype(int), 0, H - 1)
    ymin = np.minimum(yfront + 1, H - 1)
    cols_all = np.arange(W)
    for r in range(N - 1, -1, -1):
        nr = min(r + 1, N - 1)
        for f in (0.75, 0.5, 0.25, 0.0):
            y = np.clip(((r + f) * K - (hr[r] * (1 - f) + hr[nr] * f) * s + off).astype(int), 0, H - 1)
            msk = y < ymin
            if not msk.any(): continue
            cc = cols_all[msk]; yy = y[msk]; gap = ymin[msk] - yy; cr = texc[r, cc]
            for j in range(int(gap.max())):
                sel = gap > j
                outp[yy[sel] + j, cc[sel]] = cr[sel]; depth[yy[sel] + j, cc[sel]] = r
            ymin[msk] = yy
    def proj(tx, ty, lift=0):
        tx = min(max(tx, 0), W - 1); ty = min(max(ty, 0), N - 1)
        return tx, ty * K - hr[int(ty), int(tx)] * s + off - lift
    def hidden(x, y, ty):
        yi = min(max(int(y), 0), H - 1); return depth[yi, min(max(int(x), 0), W - 1)] - ty > 6
    rgba = np.dstack([outp[..., 2], outp[..., 1], outp[..., 0], np.full((H, W), 255, np.uint8)])
    buf = bytearray(rgba.tobytes())
    fs = cairo.ImageSurface.create_for_data(buf, cairo.FORMAT_ARGB32, W, H, W * 4); c = cairo.Context(fs)

    rng = np.random.default_rng(3); sp = max(5, int(13 / pxm))
    gyy, gxx = np.mgrid[2:N - 2:sp, 2:W - 2:sp]
    gxx = (gxx + rng.uniform(-sp / 2, sp / 2, gxx.shape)).astype(int).clip(0, W - 1)
    gyy = (gyy + rng.uniform(-sp / 2, sp / 2, gyy.shape)).astype(int).clip(0, N - 1)
    ok = ~cleared[gyy, gxx] & ~wat[gyy, gxx] & (hr[gyy, gxx] < hr.max() * 0.985)
    greens = np.array([[24, 74, 54], [30, 86, 60], [40, 92, 58], [20, 60, 50]], np.float32)
    th = max(6, 9 / pxm)
    for ty, tx in sorted(zip(gyy[ok], gxx[ok])):
        X, Y = proj(tx, ty)
        if hidden(X, Y, ty): continue
        shade = sh[ty, tx]; fog = (1 - ty / N) ** 2 * 0.45
        sz = th * rng.uniform(0.75, 1.25)
        bc = greens[rng.integers(4)] * (0.6 + 0.55 * shade); bc = bc * (1 - fog) + SKY * fog
        c.move_to(X, Y - sz * 1.9); c.line_to(X + sz * 0.55, Y); c.line_to(X - sz * 0.55, Y); c.close_path()
        c.set_source_rgb(*(np.clip(bc, 0, 255) / 255)); c.fill()
        c.move_to(X, Y - sz * 1.9); c.line_to(X - sz * 0.55, Y); c.line_to(X - sz * 0.1, Y); c.close_path()
        c.set_source_rgba(1, 1, 1, 0.18 * shade); c.fill()

    labels = []
    def free(x, y, w, hh):
        return all(not (x < a[2] and x + w > a[0] and y < a[3] and y + hh > a[1]) for a in labels)
    def text(x, y, t, size, rgb=(0.1, 0.1, 0.12), center=False):
        c.select_font_face("DejaVu Sans", 0, 1); c.set_font_size(size)
        _, _, ew, eh, _, _ = c.text_extents(t)
        if center: x -= ew / 2
        x = min(max(x, 6), W - ew - 6)
        if not free(x - 4, y - eh - 4, ew + 8, eh + 8): return False
        labels.append((x - 4, y - eh - 4, x + ew + 4, y + 4))
        c.move_to(x, y); c.text_path(t); c.set_source_rgba(1, 1, 1, 0.92); c.set_line_width(size * 0.28)
        c.stroke_preserve(); c.set_source_rgb(*rgb); c.fill()
        return True
    c.set_line_cap(cairo.LINE_CAP_ROUND)
    for e in lifts:
        p = [proj(*tex(q["lat"], q["lon"]), lift=10) for q in e["geometry"]]
        c.move_to(*p[0]); [c.line_to(*x) for x in p[1:]]
        c.set_source_rgba(0.08, 0.08, 0.1, 0.95); c.set_line_width(3.4); c.stroke()
        for x in (p[0], p[-1]):
            c.rectangle(x[0] - 4, x[1] - 4, 8, 8); c.set_source_rgb(0.75, 0.12, 0.12); c.fill()
    for e in sorted(lifts, key=lambda e: -plen(e)):
        n = e["tags"].get("name")
        if not n: continue
        ends = [(tex(q["lat"], q["lon"])) for q in (e["geometry"][0], e["geometry"][-1])]
        top = min(ends, key=lambda t: proj(*t)[1])
        X, Y = proj(*top, lift=10)
        if not hidden(X, Y + 10, top[1]): text(X + 8, Y - 6, n, 20, (0.62, 0.08, 0.08))
    def sym(x, y, d):
        r = 9
        if d in ("novice", "easy"): c.arc(x, y, r, 0, 7); c.set_source_rgb(0.18, 0.62, 0.31); c.fill()
        elif d == "intermediate": c.rectangle(x - r, y - r, 2 * r, 2 * r); c.set_source_rgb(0.12, 0.37, 0.75); c.fill()
        else:
            for dx in ((0,) if d == "advanced" else (-9, 9)):
                c.move_to(x + dx, y - r - 1); c.line_to(x + dx + r, y); c.line_to(x + dx, y + r + 1); c.line_to(x + dx - r, y); c.close_path()
                c.set_source_rgb(0.05, 0.05, 0.07); c.fill()
    seen = set()
    for e in sorted(pistes, key=lambda e: -plen(e)):
        n = e["tags"].get("piste:name") or e["tags"].get("name")
        if not n or n in seen: continue
        g = e["geometry"]; p = g[len(g) // 3]
        tx_, ty_ = tex(p["lat"], p["lon"])
        if not (0 < tx_ < W and 0 < ty_ < N): continue
        X, Y = proj(tx_, ty_)
        if hidden(X, Y, ty_): continue
        if text(X + 13, Y + 6, n, 19): sym(X, Y, e["tags"].get("piste:difficulty", "intermediate")); seen.add(n)
        if len(seen) >= 50: break
    for e in peaks:
        tx_, ty_ = tex(e["lat"], e["lon"])
        if 0 < tx_ < W and 0 < ty_ < N:
            X, Y = proj(tx_, ty_)
            if not hidden(X, Y, ty_): text(X, Y - 40, e["tags"]["name"].upper(), 30, (0.06, 0.16, 0.33), center=True)
    fs.flush()
    img = np.frombuffer(bytes(buf), np.uint8).reshape(H, W, 4)[..., [2, 1, 0]]
    bottom = int(yfront.min())  # the highest point of the front edge, so no gap shows below
    top = max(0, int(ymin.min()) - 110)  # a strip of sky above the highest peak
    Image.fromarray(np.ascontiguousarray(img[top:bottom])).save(out, quality=86)
