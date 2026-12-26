"""Trail-map library: lists ski areas in a region, draws them in shards, merges the index.
  python maps/library.py list <region>          -> areas.json
  python maps/library.py draw <shard> <count>   -> out/*.jpg, out/index-<shard>.json
  python maps/library.py merge                  -> out/index.json"""
import json, os, re, sys, time, glob, traceback
sys.path.insert(0, os.path.dirname(__file__))

REGIONS = {  # south, west, north, east
    "east": (42.0, -81.0, 48.6, -69.0),      # Ontario, Quebec, New England, New York
    "west": (36.0, -125.0, 52.5, -104.0),    # BC, Alberta, the Rockies, Sierra
    "alps": (43.6, 5.0, 48.2, 16.8),
    "test": (46.10, -74.80, 46.40, -74.40),  # Tremblant and neighbours
}
XC = re.compile(r"ski de fond|nordic|cross.?country|langlauf|loipe|fondo", re.I)

def cmd_list(region):
    import render
    s, w, n, e = REGIONS[region]
    d = render.overpass(f'[out:json][timeout:180];(way["landuse"="winter_sports"]["name"]({s},{w},{n},{e});'
                        f'relation["landuse"="winter_sports"]["name"]({s},{w},{n},{e}););out bb tags;')
    areas = []
    for x in d["elements"]:
        b = x.get("bounds"); name = x["tags"]["name"]
        if not b or XC.search(name): continue
        if (b["maxlat"] - b["minlat"]) < 0.002 and (b["maxlon"] - b["minlon"]) < 0.003: continue
        areas.append({"id": x["type"][0] + str(x["id"]), "name": name,
                      "lat": (b["minlat"] + b["maxlat"]) / 2, "lon": (b["minlon"] + b["maxlon"]) / 2,
                      "bounds": [b["minlat"], b["minlon"], b["maxlat"], b["maxlon"]]})
    json.dump(areas, open("areas.json", "w"))
    print(len(areas), "areas in", region)

def cmd_draw(shard, count):
    import render
    areas = json.load(open("areas.json"))[shard::count]
    os.makedirs("out", exist_ok=True)
    index = []
    for a in areas:
        t = time.time()
        try:
            data = render.fetch(a["bounds"])
            if len(data[0]) < 6 or not data[1]:
                print("skip", a["name"], len(data[0]), "trails"); continue
            outs = [f"out/{a['id']}.jpg", f"out/{a['id']}-back.jpg"]
            views = render.render(data, outs)
            index.append({**{k: a[k] for k in ("id", "name", "lat", "lon")}, "views": views, "trails": len(data[0])})
            print(f"ok {a['name']} {views} {time.time() - t:.0f}s", flush=True)
        except Exception:
            print("fail", a["name"]); traceback.print_exc()
        time.sleep(2)
    json.dump(index, open(f"out/index-{shard}.json", "w"))

def cmd_merge():
    old = {}
    if os.path.exists("old-index.json"):
        old = {x["id"]: x for x in json.load(open("old-index.json")).get("maps", [])}
    for f in sorted(glob.glob("out/index-*.json")):
        for x in json.load(open(f)): old[x["id"]] = x
    json.dump({"version": 1, "updated": int(time.time()), "maps": sorted(old.values(), key=lambda x: x["name"])},
              open("out/index.json", "w"))
    print(len(old), "maps in the library")

if __name__ == "__main__":
    c = sys.argv[1]
    if c == "list": cmd_list(sys.argv[2])
    elif c == "draw": cmd_draw(int(sys.argv[2]), int(sys.argv[3]))
    else: cmd_merge()
