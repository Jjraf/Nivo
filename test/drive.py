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
def matches(pattern, skip_fields=False):
    """Places of every text or icon label matching the pattern. A label without a size counts as its nearest sized parent."""
    out = []
    def walk(node, box):
        b = [int(v) for v in re.findall(r"-?\d+", node.get("bounds", ""))]
        if len(b) == 4 and b[2] > b[0] and b[3] > b[1]: box = b
        hit = re.fullmatch(pattern, node.get("text", "")) or re.fullmatch(pattern, node.get("content-desc", ""))
        if box and hit and not (skip_fields and "EditText" in node.get("class", "")): out.append(box)
        for c in node: walk(c, box)
    x = ui()
    if x: walk(ET.fromstring(x[x.index("<?xml") if "<?xml" in x else x.index("<hier"):x.rindex(">") + 1].encode()), None)
    return out
def texts(): return re.findall(r'text="([^"]+)"', ui())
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
adb("shell", "am", "start", "-n", PKG + "/.MainActivity"); time.sleep(10); alive(); shot("1-logbook")
tap("Record"); time.sleep(6); alive()
shot("2-before")
tap("Map options"); time.sleep(2); shot("2a-options"); tap("Topo"); time.sleep(8); shot("2b-topo")
tap("Map options"); tap("Satellite"); time.sleep(8); shot("2c-satellite"); tap("Map options"); tap("Basic"); time.sleep(4)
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
tap("Finish"); tap_box(matches("Finish")[-1]); time.sleep(5); alive(); shot("6-logbook")
print("LOGBOOK", texts())
if not find("Skis · 2 runs"): fail("expected a day with 2 runs")
tap("Skis · 2 runs"); time.sleep(12); alive(); shot("7-day")
# Share: the mountain picture
def scroll_to(text):
    for _ in range(6):
        b = find(text)
        if b and b[3] - b[1] < 400 and b[3] < 2000: return
        adb("shell", "input", "swipe", "540", "1900", "540", "1350", "400"); time.sleep(1.5)
scroll_to("Share")
tap("Share"); t0 = time.time()
while time.time() - t0 < 150 and not find("Preview") and not find("needs an internet connection"): time.sleep(5)
alive(); print("MOUNTAIN", round(time.time() - t0), "s", texts()); shot("7a-mountain")
if not find("Preview"): fail("the mountain picture wasn't made")
tap("Black"); time.sleep(4); shot("7b-black")
adb("shell", "input", "keyevent", "BACK"); time.sleep(3)
# Replay, then export the flyover video
scroll_to("Replay")
tap("Replay"); time.sleep(6); shot("7c-replay")
tap("Export video"); t0 = time.time()
def has(t): return bool(matches(".*" + re.escape(t) + ".*"))
while time.time() - t0 < 480 and not has("Saved to your gallery") and not has("Couldn't make the video"):
    time.sleep(10); print("VIDEO", round(time.time() - t0), "s", [x for x in texts() if "%" in x][:1])
    if any(x.startswith("nivo-") and x.endswith(".mp4") for x in texts()): shot("7d-chooser"); adb("shell", "input", "keyevent", "BACK"); time.sleep(3)
alive()
print("VIDEO DONE", round(time.time() - t0), "s", texts()); shot("7d-video")
print("VIDEO FILES", adb("shell", "ls", "-la", "/sdcard/Movies/Nivo"))
import glob, subprocess
adb("pull", "/sdcard/Movies/Nivo", "/tmp/vid")
for f in glob.glob("/tmp/vid/**/*.mp4", recursive=True) + glob.glob("/tmp/vid/*.mp4"):
    for sec in (2, 8, 14):
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-ss", str(sec), "-i", f, "-frames:v", "1", "-q:v", "4", f"/tmp/frame{sec}.jpg"])
        try:
            im = Image.open(f"/tmp/frame{sec}.jpg").convert("RGB"); im.thumbnail((420, 900)); bb = BytesIO(); im.save(bb, "JPEG", quality=70)
            d = base64.b64encode(bb.getvalue()).decode()
            print(f"SHOT 7e-frame{sec} BEGIN"); [print("S:" + d[i:i+4000]) for i in range(0, len(d), 4000)]; print(f"SHOT 7e-frame{sec} END", flush=True)
        except Exception as e: print("FRAME", sec, e)
    print("PROBE", subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration:stream=width,height,r_frame_rate", "-of", "compact", f], capture_output=True, text=True).stdout)
    break
if not has("Saved to your gallery"): fail("the video wasn't made")
adb("shell", "input", "keyevent", "BACK"); time.sleep(2)
adb("shell", "input", "keyevent", "BACK"); time.sleep(2)
tap("Guide"); time.sleep(2); shot("8-guide")
tap("Find a Resort"); time.sleep(2); tap("Search resorts"); time.sleep(2)
for w in ("Mont", "%s", "Trem", "blant"): adb("shell", "input", "text", w); time.sleep(2)
adb("shell", "input", "keyevent", "ENTER"); time.sleep(15); alive(); shot("9-search")
print("RESULTS", texts())
hits = matches(".*Tremblant.*", skip_fields=True)
if not hits: fail("resort not found")
tap_box(hits[0]); time.sleep(25); alive(); shot("10-resort")
t = texts(); print("RESORT", t)
n = next((t[i + 1] for i, v in enumerate(t[:-1]) if v == "Trails"), "0")
if not n.isdigit() or int(n) == 0: fail("no trails")
adb("shell", "input", "swipe", "540", "1500", "540", "500", "400"); time.sleep(3); shot("10a-conditions")
adb("shell", "input", "swipe", "540", "1700", "540", "500", "400"); time.sleep(3); shot("10c-outlook")
adb("shell", "input", "keyevent", "BACK"); time.sleep(3)
tap("Map options"); tap("Satellite"); time.sleep(12); shot("10b-satellite")
tap("3D"); time.sleep(10); alive(); shot("11-satellite-3d")
for _ in range(8):
    if find("Save resort"): break
    if find("Show Mont Tremblant Resort"): tap("Show Mont Tremblant Resort"); time.sleep(2); continue
    adb("shell", "input", "swipe", "540", "1250", "540", "2050", "350"); time.sleep(1.5); print("SCROLLUP", texts()[:4])
tap("Save resort"); tap("Paper Map"); time.sleep(5); shot("11a-papermap-loading")
t0 = time.time()
while time.time() - t0 < 150 and not find("Trail map") and not find("Couldn't get this trail map"): time.sleep(5)
alive(); print("PAPERMAP", round(time.time() - t0), "s", texts()); shot("11a-papermap")
if not find("Trail map"): fail("the trail map wasn't drawn")
adb("shell", "input", "keyevent", "BACK"); time.sleep(2)
tap("Explore"); time.sleep(6); shot("11b-explore")
if not find("Show Mont Tremblant Resort"): fail("full-screen map mode didn't show the mini bar")
tap("Show Mont Tremblant Resort"); time.sleep(3); shot("11c-back")
adb("shell", "input", "keyevent", "BACK"); time.sleep(5); shot("12-saved")
print("GUIDE", texts())
tap("Account"); time.sleep(2); shot("13-account"); tap("Acknowledgements"); time.sleep(2); shot("14-thanks")
adb("shell", "input", "keyevent", "BACK"); adb("shell", "input", "keyevent", "BACK"); time.sleep(2)
tap("Friends"); time.sleep(3); shot("15-friends")
logs(); print("TEST PASSED")
