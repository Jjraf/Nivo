"""Drives Nivo on an emulator: records two fake runs, finishes, looks at the Guide. Screenshots go to the log as base64."""
import base64, re, subprocess, sys, time
import xml.etree.ElementTree as ET
from io import BytesIO
from PIL import Image

PKG = "com.jjraf.nivo"
def adb(*a, raw=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=90)
    return r.stdout if raw else r.stdout.decode(errors="replace")
def ui():
    for _ in range(4):
        adb("shell", "uiautomator", "dump", "/sdcard/u.xml")
        x = adb("shell", "cat", "/sdcard/u.xml")
        if "<node" in x: return x
        time.sleep(1)
    return ""
def matches(pattern):
    """Places of every text matching the pattern. A label without a size counts as its nearest sized parent."""
    out = []
    def walk(node, box):
        b = [int(v) for v in re.findall(r"-?\d+", node.get("bounds", ""))]
        if len(b) == 4 and b[2] > b[0] and b[3] > b[1]: box = b
        if box and re.fullmatch(pattern, node.get("text", "")): out.append(box)
        for c in node: walk(c, box)
    x = ui()
    if x: walk(ET.fromstring(x[x.index("<?xml") if "<?xml" in x else x.index("<hier"):x.rindex(">") + 1].encode()), None)
    return out
def find(text):
    m = matches(re.escape(text))
    return m[0] if m else None
def tap_box(b): adb("shell", "input", "tap", str((b[0]+b[2])//2), str((b[1]+b[3])//2))
def tap(text, tries=8):
    for _ in range(tries):
        b = find(text)
        if not b and find("Wait"): b = find("Wait"); adb("shell", "input", "tap", str((b[0]+b[2])//2), str((b[1]+b[3])//2)); continue
        if b:
            x, y = str((b[0]+b[2])//2), str((b[1]+b[3])//2)
            print("TAP", text, b, adb("shell", "input", "swipe", x, y, x, y, "90"), flush=True); time.sleep(2); return
        time.sleep(1.5)
    shot("missing-" + text.replace(" ", "_")); print("TEXTS", re.findall(r'text="([^"]+)"', ui())); fail(f"no '{text}' on screen")
def shot(name):
    im = Image.open(BytesIO(adb("exec-out", "screencap", "-p", raw=True))).convert("RGB")
    im.thumbnail((420, 900)); b = BytesIO(); im.save(b, "JPEG", quality=60)
    d = base64.b64encode(b.getvalue()).decode()
    print(f"SHOT {name} BEGIN"); [print("S:" + d[i:i+4000]) for i in range(0, len(d), 4000)]; print(f"SHOT {name} END", flush=True)
def logs():
    print("CRASHES", adb("logcat", "-b", "crash", "-d")[-5000:])
    keep = [l for l in adb("logcat", "-d").splitlines() if re.search(r" [EW] .*(Mapbox|nivo)|ANR in", l)]
    print("\n".join(keep[-40:]))
def fail(why):
    logs(); print("TEST FAILED:", why); sys.exit(1)
def alive():
    if "FATAL" in adb("logcat", "-b", "crash", "-d"): fail("app crashed")
    if not adb("shell", "pidof", PKG).strip(): fail("app crashed")
def fix(lat, lon, alt): adb("emu", "geo", "fix", f"{lon:.6f}", f"{lat:.6f}", f"{alt:.1f}")

adb("logcat", "-c")
for p in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS"):
    adb("shell", "pm", "grant", PKG, "android.permission." + p)
adb("shell", "settings", "put", "secure", "location_mode", "3")
lat, lon, alt = 46.2100, -74.5850, 300.0
fix(lat, lon, alt)
adb("shell", "am", "start", "-n", PKG + "/.MainActivity"); time.sleep(8); alive(); shot("1-logbook")
tap("Record"); time.sleep(6); alive()
shot("2-before")
tap("Topo"); time.sleep(8); shot("2b-topo"); tap("Satellite"); time.sleep(8); shot("2c-satellite"); tap("Dark"); time.sleep(5)
tap("Start"); time.sleep(3)
def leg(secs, dlat, dalt):
    global lat, alt
    for _ in range(secs):
        lat += dlat; alt += dalt; fix(lat, lon, alt); time.sleep(0.9)
leg(10, 0, 0); leg(45, 0.00006, 2.5); leg(12, 0, 0); leg(25, -0.00011, -4.5); leg(12, 0, 0)
shot("3-recording"); alive()
# Kill the app mid-recording: opening it must carry on.
adb("shell", "input", "keyevent", "HOME"); adb("shell", "am", "force-stop", PKG); time.sleep(2)
adb("shell", "am", "start", "-n", PKG + "/.MainActivity"); time.sleep(8); alive(); shot("4-continued")
if not find("Finish"): fail("recording did not continue after a kill")
leg(10, 0, 0); leg(45, 0.00006, 2.5); leg(12, 0, 0)
adb("shell", "input", "keyevent", "SLEEP"); leg(25, -0.00011, -4.5); leg(12, 0, 0)   # screen off
adb("shell", "input", "keyevent", "WAKEUP"); adb("shell", "wm", "dismiss-keyguard"); time.sleep(3); shot("5-second-run")
tap("Finish"); tap_box(matches("Finish")[-1]); time.sleep(4); alive(); shot("6-logbook")
x = ui(); print("LOGBOOK", re.findall(r'text="([^"]+)"', x))
row = re.search(r'text="(\d+ runs? · [^"]+)"', x)
if not row or not row.group(1).startswith("2 "): fail("expected 2 runs")
tap(row.group(1)); time.sleep(15); alive(); shot("7-day")
adb("shell", "input", "keyevent", "BACK"); time.sleep(1); tap("Guide"); shot("8-guide")
tap("Find a resort"); time.sleep(3)
for w in ("Mont", "%s", "Trem", "blant"): adb("shell", "input", "text", w); time.sleep(2)
adb("shell", "input", "keyevent", "ENTER"); time.sleep(15); alive(); shot("9-search")
t = [s for s in re.findall(r'text="([^"]+)"', ui())]; print("RESULTS", t)
hits = matches(".*Tremblant.*")
hits = [h for h in hits if h[1] > 600]
if not hits: fail("resort not found")
if hits:
    tap_box(hits[0]); time.sleep(25); alive(); shot("10-resort")
    print("RESORT", re.findall(r'text="([^"]+)"', ui()))
    if not re.search(r"[1-9]\d* lifts · [1-9]\d* trails", ui()): fail("no lifts and trails")
    tap("Satellite"); time.sleep(15); shot("10b-satellite"); tap("3D"); time.sleep(12); alive(); shot("11-satellite-3d"); tap("Save resort"); adb("shell", "input", "keyevent", "BACK"); time.sleep(5); shot("12-saved")
logs(); print("TEST PASSED")
