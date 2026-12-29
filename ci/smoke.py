#!/usr/bin/env python3
"""Uses the app on an emulated phone: CPU and GPU tests, short heat tests, stop, leaving the app, too hot, share and clear."""
import json, os, re, subprocess, sys, time

PKG = "com.vst.bench.debug" # test builds are a separate app
PARTS = (os.environ.get("PARTS") or "all").split() # new, update, tests, saved. A small change only needs its own part


def wanted(name): return "all" in PARTS or name in PARTS


os.makedirs("out", exist_ok=True)


def adb(*args, check=True, binary=False):
    r = subprocess.run(["adb", *args], capture_output=True, timeout=300)
    if check and r.returncode:
        sys.exit(f"adb {args} failed: {r.stdout[-500:]} {r.stderr[-500:]}")
    return r.stdout if binary else r.stdout.decode(errors="replace")


def sh(command, check=True):
    return adb("shell", command, check=check)


def rows():
    data = adb("exec-out", f"run-as {PKG} cat files/results.jsonl", check=False)
    open("out/results.jsonl", "w").write(data)
    return [json.loads(l) for l in data.splitlines() if l.startswith("{")]


def fail(why):
    open("out/logcat.txt", "w").write(adb("logcat", "-d", check=False))
    picture("failed")
    # What Android did with the app, in the log itself.
    for l in adb("logcat", "-d", "-b", "events,system", check=False).splitlines():
        if PKG in l and re.search("wm_|am_proc|am_kill|am_crash|relaunch|onfig", l): print("LOG", l[:300])
    print("\n".join(open("out/results.jsonl").read().splitlines()[-60:]) if os.path.exists("out/results.jsonl") else "no log")
    print(sh(f"dumpsys activity services {PKG}", False)[:3000])
    sys.exit("FAILED: " + why)


def wait(what, test, seconds=200):
    end = time.time() + seconds
    while time.time() < end:
        found = test()
        if found:
            print("ok:", what)
            return found
        time.sleep(2)
    fail(what)


def picture(name):
    open(f"out/{name}.png", "wb").write(adb("exec-out", "screencap -p", binary=True, check=False))


def screen():
    sh("uiautomator dump /sdcard/ui.xml", False)
    return sh("cat /sdcard/ui.xml", False)


def tap(label, exact=False, kind="(?:text|content-desc)"):
    """Taps the last text or icon whose words start with this: the bottom bar and the warning come after the page. Scrolls if it isn't there."""
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    tries = [0]

    def go():
        found = re.findall(r'<node[^>]* %s="%s%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % (kind, re.escape(label), "" if exact else '[^"]*'), screen())
        if not found:
            down = tries[0] % 6 < 3
            tries[0] += 1
            sh(f"input swipe {w // 2} {h * 3 // 5 if down else h * 3 // 10} {w // 2} {h * 3 // 10 if down else h * 3 // 5} 400")
            return False
        a, b, c, d = map(int, found[-1])
        sh(f"input tap {(a + c) // 2} {(b + d) // 2}")
        return True
    wait(f"tap {label}", go, 70)


def on_result():
    """The screen of one result is open."""
    return 'content-desc="Share this result"' in screen()


def on_list():
    """The bottom bar shows, so no result or other screen covers the list. Works wherever the list is scrolled to."""
    page = screen()
    return "Phone info" in page and 'content-desc="Share this result"' not in page


def to_top():
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    for _ in range(5): sh(f"input swipe {w // 2} {h // 4} {w // 2} {h * 3 // 4} 150")
    time.sleep(1)


def tab(label):
    if on_result():
        sh("input keyevent 4")
        time.sleep(1)
    tap(label, exact=True)
    time.sleep(1)


def start(label):
    """The emulated phone always gives a heat reading of 0.90, so the app warns before every test."""
    tab("Tests")
    tap(label)
    wait("warns about the heat reading", lambda: "Heat reading 0.90" in screen(), 20)
    tap("Start anyway")


def open_app():
    sh(f"am start -W -n {PKG}/com.vst.bench.MainActivity --ei job_ms 500 --ei heat_seconds 40 --ei sample_ms 2000 --ei gpu_seconds 30 --ei gpu_width 320")


def to_bottom():
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    for _ in range(5): sh(f"input swipe {w // 2} {h * 3 // 4} {w // 2} {h // 4} 200")
    time.sleep(1)


def everything(name=None, swipes=5):
    """The text of the whole page: the emulated screen is small. Goes back to the top."""
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    text = screen()
    for i in range(swipes):
        sh(f"input swipe {w // 2} {h * 3 // 4} {w // 2} {h * 2 // 5} 400")
        time.sleep(1)
        text += screen()
        if name and i == 1: picture(name + "-below")
        if name and i == 4 and swipes > 5: picture(name + "-end")
    for _ in range(swipes): sh(f"input swipe {w // 2} {h // 4} {w // 2} {h * 4 // 5} 100")
    time.sleep(1)
    return text


def finish(what, n, seconds=120):
    wait(what, lambda: len(rows()) > n, seconds)
    time.sleep(3)
    r = rows()[-1]
    if r["ended"] == "complete": answer("Normal")
    return rows()[-1]


def answer(mode, picture_name=None):
    """The question after every full test, or after a tap on the power mode of a result."""
    wait("asks for the power mode", lambda: "Which power mode was on?" in screen(), 20)
    if picture_name: picture(picture_name)
    tap(mode, exact=True)
    wait("the question closes", lambda: "Which power mode was on?" not in screen(), 20)


APK = "apk/normal.apk" # what the owner tests
IN_APP = "inAppUpdate=true" in open("gradle.properties").read().splitlines() # the app installs its own update, or the browser gets it
UPDATER = "apk/updater.apk" # the same app with a pretend update and an example phone inside
sh("wm dismiss-keyguard", False)
VERSION = os.environ["VERSION"]

# The Redmi's real GPU heat run, as version 0.5 saved it, is judged in the new way. A 0.3 result still shows too.
test = open("app/src/test/java/com/vst/bench/ScoreTest.kt").read()
fps = [float(x) for x in re.findall(r"\d+\.\d+", test.split("private val redmi = listOf(")[1].split(").map")[0])]
redmi = {"test": "gpu_heat", "app": "0.5", "power_mode": "normal", "reference": "Redmi K100 Pro Max", "time": 1766700000000, "seconds_planned": 1200, "sample_ms": 10000, "seconds": 1200,
         "samples": [{"t": 10 * i + 10, "score": round(1000 * x / 35.24), "rates": [x]} for i, x in enumerate(fps)], "peak": 991, "after": 758, "keeps": 77, "ended": "complete"}
old = {"test": "heat", "app": "0.3", "power_mode": "normal", "reference": "Redmi K100 Pro Max", "time": 1766600000000, "seconds_planned": 1200, "sample_ms": 10000, "seconds": 1200,
       "samples": [{"score": 1000, "rates": [5506.8, 2005.9, 8306.1, 16357.1]}] * 20 + [{"score": 540, "rates": [2973.7, 1083.2, 4485.3, 8832.8]}] * 100, "peak": 1000, "after": 540, "keeps": 54, "ended": "complete"}
cpu = {"test": "cpu", "app": "0.5", "power_mode": "normal", "reference": "Redmi K100 Pro Max", "time": 1766500000000, "one_core": 1000, "all_cores": 1000,
       "one_core_rates": [825.9, 378.7, 1586.0, 3130.8], "all_cores_rates": [5506.8, 2005.9, 8306.1, 16357.1], "ended": "complete",
       # Made up, to see the longest texts: a core that was held back, charging and warm.
       "phone": {"brand": "OPPO", "model": "X", "cores": 8, "max_mhz": [3628] * 6 + [4608] * 2}, "one_core_ran": [{"job": "Math", "cores": [{"core": 7, "seen": 100, "mhz": 2880}]}],
       "before": {"level": 100, "battery_c": 28.3, "chip_c": 33.7, "gpu_c": 31.0, "charging": True}, "after_test": {"battery_c": 31.5, "chip_c": 76.8, "gpu_c": 44.0}}
gpu = {"test": "gpu", "app": "0.7.1", "power_mode": "normal", "reference": "S25 Ultra", "time": 1766510000000, "gpu": 1531, "fps": 53.5, "ended": "complete", "samples": [], "before": {"level": 38, "battery_c": 24.0, "charging": False}, "after_test": {"battery_c": 27.1, "gpu_c": 81.5}}
MARK = [1214.1979766604916, 478.3596235776123, 7591.9422723893495, 4082.522815823644]
ALL_MARK = [6027.539917282143, 1988.3832606322617, 41282.65411933936, 15698.645790429227]
# A CPU heat run of 0.9.7: fast for 40 seconds, back at full speed at 10:00 for a moment, with a heat warning at 6:10.
def sample(i):
    share = 1 if i < 4 or i == 60 else 0.62
    return {"t": 10 * i + 10, "score": round(1000 * share), "rates": [x * share for x in ALL_MARK], "thermal_status": 0 if i < 36 else 1 if i < 90 else 2, "battery_c": 30, "mhz": [600] * 8,
            "work_mhz": [round(x * share) for x in [2600] * 4 + [3400] * 3 + [4200]]}
heatnew = {"test": "heat", "app": "0.9.7", "jobs": 2, "power_mode": "normal", "reference": "S25 Ultra, version 2", "time": 1766505000000, "seconds_planned": 1200, "sample_ms": 10000, "seconds": 1200,
           "phone": {"brand": "X", "cores": 8, "max_mhz": [2700] * 4 + [3500] * 3 + [4210]}, "samples": [sample(i) for i in range(120)], "ended": "complete"}
# The same phone in both modes with the new CPU test, but as an unknown brand, like the emulated phone.
new = {**cpu, "app": "0.9.6", "jobs": 2, "reference": "older", "time": 1766520000000, "phone": {**cpu["phone"], "brand": "X"}, "one_core_rates": [x * 0.6 for x in MARK]}
newhigh = {**new, "time": 1766530000000, "power_mode": "high", "one_core_rates": [x / 0.6 for x in new["one_core_rates"]]}
stopped = {**redmi, "time": 1766650000000, "samples": redmi["samples"][:102], "seconds": 1020, "ended": "the app was closed during the test, last battery temperature 48.8 °C"}
for x in ("peak", "after", "keeps"): stopped.pop(x)
# Two newer GPU tests, one without a power mode, to put side by side.
gpu2 = {**gpu, "time": 1766610000000, "gpu": 1393, "fps": 48.7, "power_mode": "light", "phone": {"android": "16", "build": "A.1"}}
gpu3 = {**gpu, "time": 1766620000000, "gpu": 1400, "fps": 48.9, "phone": {"android": "16", "build": "A.2"}}
for x in (gpu3, old, stopped): x.pop("power_mode")
RESULTS = (cpu, heatnew, gpu, old, gpu2, gpu3, stopped, redmi, new, newhigh)


def has(what, page, *parts):
    for part in parts:
        if part not in page: fail(f"{what} without {part}")
    print("ok:", what)


def numbers(what, page, *parts):
    """The tested phones, as the screen really shows them. Also in the log, to compare by eye."""
    seen = list(dict.fromkeys(x for x in re.findall(r'text="([^"]*)"', page) if re.search(r"\d|Not tested|Samsung|Redmi|OPPO|Pixel", x)))
    print("SEEN", what + ":", " | ".join(seen))
    has(what, page, *parts)


def look(name, label, *parts):
    """Opens a result from the list, checks it and goes back."""
    tap(label)
    wait(f"{label} opens its result", on_result, 20)
    picture(name)
    page = everything(name, 7)
    for x in parts:
        if x not in page: fail(f"{label} without {x}")
    sh("input keyevent 4")
    wait("back to the list", on_list, 20)


def fresh(apk=APK):
    """The app as on a new phone. Every part starts here, so each can run alone."""
    sh(f"am force-stop {PKG}")
    adb("install", "-r", "-d", apk)
    sh(f"pm clear {PKG}")
    sh("dumpsys battery unplug; dumpsys battery set level 80; dumpsys battery set temp 250")


def put(results):
    subprocess.run(["adb", "shell", f"run-as {PKG} sh -c 'mkdir -p files; cat > files/results.jsonl'"], input="".join(json.dumps(x) + "\n" for x in results).encode(), check=True, timeout=60)
    sh(f"am force-stop {PKG}")
    open_app()


def real_size(): sh("wm size 720x1600; wm density 320")


def browser(): return PKG not in (sh("dumpsys activity activities | grep -i resumed", False) or PKG)


def share_picture(name, tap_first):
    """Shares the open result as a picture, and keeps the picture itself for the log."""
    sh(f"run-as {PKG} rm -rf cache/export", False)
    for x in tap_first: tap(x, exact=True)
    wait(f"the picture is made: {name}", lambda: ".png" in sh(f"run-as {PKG} ls cache/export", False)
         and re.search("chooser|resolver|sharesheet", sh("dumpsys activity activities | grep -i resumed", False), re.I), 60)
    time.sleep(2)
    data = adb("exec-out", f"run-as {PKG} sh -c 'cat cache/export/*.png'", binary=True)
    size = (int.from_bytes(data[16:20], "big"), int.from_bytes(data[20:24], "big"))
    if data[:4] != b"\x89PNG" or size != (1080, 1350): fail(f"not the right picture: {size}")
    open(f"out/{name}.png", "wb").write(data)
    sh("input keyevent 4")
    wait("back from sharing", lambda: PKG in sh("dumpsys activity activities | grep -i resumed", False), 20)
    time.sleep(1)


# ---- New in 0.9.9: the length next to every test, why a short heat test can't be sent, and the first public About page ----
if wanted("new"):
    fresh()
    real_size()
    open_app()
    wait("the home screen", lambda: "How much speed does your phone keep" in screen(), 60)
    tap("About", exact=True)
    wait("the About page", lambda: "by VelianSpeaksTech" in screen(), 30)
    page = everything("m1-about", 12)
    has("the first public About page", page, "Version " + VERSION, "The first public beta", "Speed and heat", "Source code on GitHub")
    if "Earlier versions" in page: fail("a new user reads about versions from before the beta")
    sh("input keyevent 4")
    short = {**heatnew, "time": 1766515000000, "seconds_planned": 300, "seconds": 300, "samples": [sample(i) for i in range(30)]}
    put(RESULTS + (short,))
    tab("Results")
    picture("m2-list")
    page = everything("m2-list", 8)
    has("every test shows its length", page, 'text="CPU test 1 min"', 'text="GPU test 1 min"', 'text="CPU heat test 5 min"', 'text="CPU heat test 20 min"', 'text="GPU heat test 20 min"')
    if "5 minutes" in page: fail("the date line still has the length")
    print("SEEN the list:", " | ".join(dict.fromkeys(re.findall(r'text="([^"]+)"', page))))
    tap("CPU heat test 5 min")
    wait("a short heat test", on_result, 20)
    picture("m3-short")
    page = everything("m3-short", 7)
    has("why it can't be sent", page, 'text="CPU heat test 5 min"', "kept after 5 minutes", "Only 20-minute heat tests can be sent. After 5 minutes the phone", "The 1-minute tests measure speed, not heat")
    if 'text="Send my result"' in page: fail("a short heat test can be sent")
    to_bottom()
    share_picture("m4-picture-short", ["Share a picture"])
    sh("input keyevent 4")
    wait("back on the list", on_list, 20)
    to_top()
    tap("Compare runs")
    wait("select runs", lambda: "Select at least 2 runs" in screen(), 20)
    has("the length when choosing runs", screen(), " min")
    for x in ("53.5 frames", "48.7 frames"): tap(x)
    tap("Compare 2 runs")
    wait("side by side", lambda: "GPU test 1 min, " in screen(), 20)
    picture("m5-runs")
    print("ok: the new parts of 0.9.9")

# ---- The About page, sharing a picture, and sending a result ----
if wanted("saved"):
    fresh()
    real_size()
    open_app()
    wait("no update inside a normal test APK", lambda: "How much speed does your phone keep" in screen(), 60)
    time.sleep(5)
    if "is here" in screen(): fail("a normal test APK offers an update")
    picture("n1-tests")
    tap("About", exact=True)
    wait("the About page", lambda: "by VelianSpeaksTech" in screen(), 30)
    picture("n2-about")
    if "Phone info" in screen(): fail("the bottom bar shows on the About page")
    page = everything("n2-about", 12)
    has("the About page", page, "Version " + VERSION, "Check for updates", "Check automatically", "Also gets new phones for Compare", " new in " + VERSION, "Send my result", "How it works",
        "1,000 points = Samsung S25 Ultra", "use ray tracing", "Send your result", "free GitHub account", "From the community", "Privacy", "VelianSpeaksTech on YouTube", "VST chat on Telegram", "Report a problem on GitHub", "Licences")
    # Android builds the screen again: the page must stay.
    created = lambda: len(re.findall("wm_on_create_called", adb("logcat", "-d", "-b", "events", check=False)))
    for language in ("de", "''"):
        times = created()
        sh(f"cmd locale set-app-locales {PKG} --locales {language}")
        wait("the screen was built again", lambda: created() > times, 30)
        time.sleep(8)
        if "by VelianSpeaksTech" not in screen(): fail("the About page closed when the screen was built again")
    tap("Check for updates")
    wait("nothing newer", lambda: "up to date" in screen(), 30)
    to_bottom()
    tap("Licences", exact=True)
    time.sleep(2)
    has("the licences", everything(swipes=4).upper(), "SIL OPEN FONT LICENSE", "GNU GENERAL PUBLIC LICENSE 3.0")
    sh("input keyevent 4")
    wait("back from About", lambda: "Phone info" in screen() and "How much speed" in screen(), 20)

    put(RESULTS)
    wait("results at home", lambda: "76%" in screen(), 30)
    tab("Results")
    tap("1,000 peak, 620 after")
    wait("a heat result", on_result, 20)
    tap("Share this result")
    wait("asks how", lambda: 'text="As a picture"' in screen() and 'text="As a file"' in screen(), 20)
    picture("n3-share")
    share_picture("n4-picture-heat", ["As a picture"])
    wait("still on the result", on_result, 20)
    to_bottom()
    picture("n5-buttons")
    has("the buttons of a result", screen(), "Send my result", "Share a picture", "Compare with other phones", "Delete this result")
    tap("Send my result", exact=True)
    wait("before it is sent", lambda: "Before you send" in screen(), 20)
    picture("n6-send")
    if on_result(): fail("the result behind the page can still be reached")
    page = everything("n6-send", 6)
    has("everything that is sent", page, "You need a free GitHub account", "It will be public", "VST decides what gets into the app", "Everything that is sent", "CPU heat test, 20 minutes", '"1,000"', "620, keeps 62%",
        "4.2 → 2.6 GHz", "3.4 → 2.1 GHz", "2.6 → 1.6 GHz", "Power mode", "VST Bench 0.9.7, CPU test version 2", "Check code", "nothing else that identifies your phone", "Open the GitHub form", "Nothing is public until you submit the form", "No GitHub account?")
    for x in (sh("getprop ro.serialno").strip(), sh("settings get secure android_id").strip()):
        if x and x in page: fail("something that identifies the phone is sent")
    if "No activ" in sh("cmd package query-activities --brief -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d https://github.com", False): fail("the emulated phone has no browser")
    tap("Open the GitHub form", exact=True)
    wait("the form opens in a browser", browser, 40)
    time.sleep(5)
    picture("n7-browser")
    print("SEEN browser:", sh("dumpsys activity activities | grep -i -m1 resumed", False).strip()[:200])
    open_app()
    wait("the page is still there", lambda: "Open the GitHub form" in screen(), 20)
    sh("input keyevent 4")
    wait("back on the result, still at its end", lambda: "Delete this result" in screen(), 20)
    sh("input keyevent 4")
    wait("back on the list", on_list, 20)
    # What can't be sent says why.
    to_top()
    tap("48.9 frames")
    wait("a result without a mode", on_result, 20)
    page = everything()
    if "set its power mode first" not in page or 'text="Send my result"' in page: fail("a result without a power mode can be sent")
    to_bottom()
    share_picture("n8-picture-gpu", ["Share a picture"])
    sh("input keyevent 4")
    wait("back on the list", on_list, 20)
    to_top()
    tap("All cores")
    wait("a CPU result", on_result, 20)
    to_bottom()
    share_picture("n9-picture-cpu", ["Share a picture"])
    sh("input keyevent 4")
    wait("back on the list", on_list, 20)
    to_top()
    tap("Stopped after")
    wait("a stopped run", on_result, 20)
    page = everything()
    if "Send my result" in page or "Share a picture" in page: fail("a stopped run can be sent or shared as a picture")
    print("ok: About, pictures and sending")

# ---- Updating inside the app, with the APK that has a pretend update and an example phone inside ----
if wanted("update"):
    fresh(UPDATER)
    real_size()
    if IN_APP:
        # First the whole way of updating, with the pretend update in a test APK. All results stay.
        saved_file = lambda: adb("exec-out", f"run-as {PKG} cat files/results.jsonl")
        version = lambda: int(re.search(r"versionCode=(\d+)", sh(f"dumpsys package {PKG}")).group(1))


        def updated():
            if version() == old_version + 1: return True
            page = screen()
            found = re.search(r'text="Update"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', page)
            if found and f'package="{PKG}"' not in page:
                print("Android asks too")
                a, b, c, d = map(int, found.groups())
                sh(f"input tap {(a + c) // 2} {(b + d) // 2}")


        sh(f"appops set {PKG} REQUEST_INSTALL_PACKAGES allow")
        one = json.dumps({"test": "gpu", "app": "0.9.6", "power_mode": "normal", "reference": "S25 Ultra", "time": 1766510000000, "gpu": 1531, "fps": 53.5, "ended": "complete", "samples": []})
        put([json.loads(one)])
        old_version, old_file = version(), saved_file()
        wait("the update shows by itself", lambda: 'text="Later"' in screen(), 60)
        time.sleep(5)
        tap("Later", exact=True)
        wait("the update panel closes", lambda: 'text="Later"' not in screen(), 20)
        if "-updated is here. Update" not in screen(): fail("no line about the update on the home screen")
        tap("About", exact=True)
        tap("Check for updates")
        wait("the button opens the update", lambda: 'text="Later"' in screen(), 30)
        time.sleep(3)
        tap("Update", exact=True)
        wait("the app updated itself", updated, 120)
        time.sleep(5)
        open_app()
        wait("the new version opens", lambda: "How much speed does your phone keep" in screen() or "by VelianSpeaksTech" in screen(), 60)
        if "by VelianSpeaksTech" in screen(): sh("input keyevent 4") # Android brings back the About page, where the update started
        wait("the home screen", lambda: "How much speed does your phone keep" in screen(), 30)
        time.sleep(3)
        if "is here" in screen(): fail("the updated app still offers the update")
        if saved_file() != old_file or "1531" not in old_file: fail("the update changed the results")
        tap("About", exact=True)
        tap("Check for updates")
        wait("nothing newer", lambda: "up to date" in screen(), 30)
        if "-updated" not in everything(): fail("not the new version")
        picture("0-updated")
        # Back to the version to test, as a new phone.
        sh(f"am force-stop {PKG}")
        adb("install", "-r", "-d", UPDATER)
        sh(f"pm clear {PKG}")
        if version() != old_version: fail("the first version isn't back")

    open_app()
    # A test APK has a pretend update inside. Its panel opens by itself, once.
    wait("the update shows by itself", lambda: re.search(r"Version [\d.]+-updated is here", screen()), 60)
    picture("0-update")
    if "Send my result" not in screen() or "Your results stay" not in screen(): fail("the update doesn't say what is new")
    # Android builds the screen again, here for another language. The panel must stay.
    created = lambda: len(re.findall("wm_on_create_called", adb("logcat", "-d", "-b", "events", check=False)))
    for language in ("de", "''"):
        times = created()
        sh(f"cmd locale set-app-locales {PKG} --locales {language}")
        wait("the screen was built again", lambda: created() > times, 30)
        time.sleep(8) # the emulated phone is slow to draw it, and a tap before that is lost
        if "Later" not in screen(): fail("the update panel closed when the screen was built again")
    tap("Later", exact=True)
    wait("the update panel closes", lambda: 'text="Later"' not in screen(), 20)
    if not IN_APP:
        tap("Version ")
        wait("the line at home opens the update", lambda: 'text="Later"' in screen(), 30)
        has("what happens after Update", screen(), "Your browser downloads the new version", "Your results stay")
        tap("Update", exact=True)
        wait("the browser gets the new APK", browser, 40)
        time.sleep(4)
        picture("0-browser")
        open_app()
        wait("back in the app, without the panel", lambda: "is here. Update" in screen() and 'text="Later"' not in screen(), 30)
    # The example phone came with the same check.
    tab("Compare")
    tap("One core", exact=True)
    wait("the example phone from the community", lambda: "Example phone" in everything(swipes=8), 60)
    has("community phones stay apart", everything(swipes=8), "Tested by VST", "From the community", "Sent by at least two people and checked by VST.", '"815"', "2 people, 800 to 815")
    to_bottom()
    picture("0-community")

# ---- Real tests on the emulated phone ----
if wanted("tests"):
    fresh()
    sh("wm size reset; wm density reset")
    open_app()
    wait("first screen", lambda: "How much speed does your phone keep" in screen())
    picture("1-first")
    page = everything("1-first", 8)
    if "20 minutes" not in page: fail("20 minutes isn't the standard")
    for part in ("Want the highest score? Turn on the highest performance mode first, if your phone has one.", "Open Battery settings", "keeps the two scores apart", "on a bare table", "20 minutes at full load. Shows how much the phone throttles."):
        if part not in page: fail(f"no tip: {part}")
    to_bottom()
    picture("1-tip")
    tap("Open Battery settings")
    wait("the settings open", lambda: "com.android.settings" in sh("dumpsys activity activities | grep -i resumed", False), 20)
    open_app()
    everything() # back to the top of the page
    tab("Phone info")
    wait("phone info", lambda: "Chip and memory" in screen(), 40)
    picture("1b-info")
    info = everything("1b-info", 12)
    for part in ("Chip", "CPU cores", "GPU", "Memory", "Storage", "Version", "Security patch", "Build number", "Size", "Refresh rates", "HDR", "Level", "Temperature", "Voltage", "Health", "Charge cycles",
                 "Temperature sensors", "Sensors", "Accelerometer", "Gyroscope", "Compass", "Barometer", "Light and proximity", "How VST Bench was last closed"):
        if f'text="{part}"' not in info: fail(f"phone info without {part}")
    to_bottom()
    tap("Show all sensors")
    wait("the long list opens", lambda: "Hide all sensors" in screen(), 20)
    info += everything(swipes=12)
    serial = sh("getprop ro.serialno").strip()
    android_id = sh("settings get secure android_id").strip()
    if any(x and x in info for x in (serial, android_id)): fail("phone info shows something that identifies the phone")
    sh("input keyevent 4")
    wait("back from phone info", lambda: "How much speed" in screen(), 20)
    tab("Results")
    wait("no results yet", lambda: "No results yet" in screen(), 20)
    tab("Compare")
    wait("compare without own results", lambda: "No result yet" in screen(), 20)
    if "Tested by VST" not in everything(): fail("no tested phones")
    tab("Tests")
    tap("5", exact=True)
    wait("5 minutes can be chosen", lambda: 'text="5 minutes"' in everything(), 60)

    start("CPU test")
    time.sleep(1)
    picture("2-cpu-running") # too short here to read the text too
    r = finish("CPU test", 0)
    if r["ended"] != "complete" or len(r["one_core_rates"]) != 4 or min(r["one_core_rates"] + r["all_cores_rates"]) <= 0: fail(f"bad CPU result {r}")
    print("one core", r["one_core"], "all cores", r["all_cores"], r["phone"])
    print("ran on", r["one_core_ran"])
    if r["power_mode"] != "normal": fail("the power mode wasn't saved")
    if len(r["one_core_ran"]) != 4 or not all(x["cores"] for x in r["one_core_ran"]): fail("not known which core did the one-core test")
    picture("2-cpu")
    page = everything("2-cpu")
    for part in ("One core", f'"{r["one_core"]:,}"', "One job at a time. ", "Ran on: ", f'"{r["all_cores"]:,}"', f"All {r['phone']['cores']} cores together. ", "80%, 25.0 °C", "1,000 = Samsung S25 Ultra", "Power mode", "Under the hood", "Battery used", "Heat limit", "Score per job", "Compress", 'content-desc="Back"'):
        if part not in page: fail(f"CPU result without {part}")

    start("CPU heat test")
    time.sleep(15)
    live = screen()
    if "points now" not in live or not re.search(r'text="[\d,]+"', live) or not re.search(r'text="\d+%"', live): fail("no live score with its share")
    if "25.0 °C" not in live: fail("no live temperature")
    if "Heat warning from phone: none given" not in live: fail("no live heat warning")
    if "Phone info" in live: fail("the bottom bar shows during a test")
    picture("3-heat-running")
    r = finish("heat test", 1)
    if r["ended"] != "complete" or not 38 <= r["seconds"] <= 60 or len(r["samples"]) < 10: fail(f"bad heat result {r}")
    if not 0 < r["after"] <= r["peak"] or not 0 < r["keeps"] <= 100: fail(f"bad heat score {r}")
    if not all("chip_c" in x for x in r["samples"]): fail("no chip temperature field")
    if not all(len(x["work_mhz"]) == r["phone"]["cores"] for x in r["samples"]): fail("the speed of every core wasn't read during the test")
    if r["app"] != os.environ.get("VERSION", r["app"]): fail(f"wrong version in the result: {r['app']}")
    print("core speeds", r["samples"][0]["work_mhz"], "→", r["samples"][-1]["work_mhz"])
    print("sensors", r["phone"]["chip_sensors"], "chip", r["samples"][-1]["chip_c"])
    print("peak", r["peak"], "after", r["after"], "keeps", r["keeps"])
    page = everything("4-heat")
    for part in (f'"{r["keeps"]}%"', "of its speed kept after 40 seconds", f'"{r["peak"]:,}"', f'"{r["after"]:,}"', "Average", "25.0 → 25.0", "Lowest 30 seconds", "Throttles after", "Short run", "eat warning", "Under the hood", "Score per job"):
        if part not in page: fail(f"heat result without {part}")
    if "Phone info" in page: fail("the bottom bar shows on a result")
    picture("4-heat")
    tab("Tests")
    if "speed kept" not in screen() or f"{r['keeps']}%" not in screen(): fail("the home screen doesn't show the heat result")
    picture("4b-home")
    tap(f"{r['keeps']}%")
    wait("the percentage opens its heat run", lambda: on_result() and "Throttles after" in everything(), 60)
    sh("input keyevent 4")
    wait("back from there goes home", lambda: "speed kept" in screen() and not on_result(), 20)

    start("CPU heat test")
    time.sleep(8)
    tap("Stop")
    if finish("stop", 2, 20)["ended"] != "stopped by you": fail("wrong reason after Stop")

    start("CPU heat test")
    time.sleep(5)
    sh("input keyevent 3")
    if "left the screen" not in finish("leaving the app stops the test", 3, 20)["ended"]: fail("wrong reason after leaving")
    open_app()

    start("CPU heat test")
    time.sleep(5)
    sh("dumpsys battery set temp 510")
    if "too hot" not in finish("stops when too hot", 4, 20)["ended"]: fail("wrong reason when too hot")
    if "Stopped after" not in screen() or "speed kept" in screen() or "No result" not in everything(): fail("a stopped run got a score")
    tab("Tests")
    tap("CPU heat test")
    wait("warns about a warm phone", lambda: "Battery 51.0 °C." in screen(), 20)
    picture("5-warning")
    tap("Cancel")
    if len(rows()) != 5: fail("Cancel started a test")
    sh("dumpsys battery set temp 250")
    sh("cmd thermalservice override-status 5")
    tab("Tests")
    tap("CPU heat test")
    wait("warns about a heat warning", lambda: "The phone is still warm" in screen(), 20)
    picture("5b-heat-warning")
    tap("Start anyway")
    r = finish("stops at an emergency warning", 5, 20)
    if "emergency warning" not in r["ended"]: fail(f"wrong reason at an emergency warning: {r['ended']}")
    sh("cmd thermalservice reset")
    start("CPU heat test")
    time.sleep(9)
    sh(f"am force-stop {PKG}")
    if len(rows()) != 6: fail("a cut-off test was already saved")
    open_app()
    r = finish("a test that was cut off is saved", 6, 20)
    time.sleep(2)
    if "app was closed" not in r["ended"] or not r["samples"] or "exit" not in r: fail(f"bad cut-off result {r}")
    print("cut off:", r["ended"], r["seconds"], len(r["samples"]), r["exit"])
    if "Stopped after" not in screen(): fail("cut-off test not on screen")

    start("GPU heat test")
    time.sleep(8)
    sh("input keyevent 3")
    if "left the screen" not in finish("leaving the app stops the GPU test", 7, 60)["ended"]: fail("wrong reason after leaving the GPU test")
    open_app()
    # From here on the size of a real phone (360 x 800, like the OPPO), before that a very small one.
    sh(f"am force-stop {PKG}")
    sh("wm size 720x1600; wm density 320")
    open_app()
    start("GPU test")
    live = wait("live GPU score", lambda: (lambda s: s if re.search(r"\d+ of 30 seconds", s) else None)(screen()), 60)
    if "%" in live or "frames per second" not in live: fail("a 1-minute test shows a share, or no frames")
    picture("6-gpu-running")
    r = finish("GPU test", 8)
    if r["ended"] != "complete" or r["gpu"] <= 0 or r["fps"] <= 0 or not r["samples"]: fail(f"bad GPU result {r}")
    print(r["gpu_name"], "score", r["gpu"], "fps", r["fps"], "picture off", r["picture_off"], r["picture_off_end"], "GPU sensors", r["phone"]["gpu_sensors"])
    if "frames per second" not in screen(): fail("no GPU result on screen")
    picture("6-gpu")
    start("GPU heat test")
    time.sleep(25)
    if "of its peak" not in screen(): fail("no live GPU score")
    picture("7-gpu-heat-running")
    r = finish("GPU heat test", 9)
    if r["ended"] != "complete" or not 0 < r["after"] <= r["peak"] or not all("gpu_c" in x for x in r["samples"]): fail(f"bad GPU heat result {r}")
    print("peak", r["peak"], "after", r["after"], "keeps", r["keeps"])
    if "lowest" in r or "Too short or uneven" not in everything("8-gpu-heat"): fail("a very short GPU run got invented numbers")
    picture("8-gpu-heat")

    tap("Share this result")
    tap("As a file", exact=True)
    wait("share menu for one result", lambda: "vst-bench-result_" in sh(f"run-as {PKG} ls cache/export", False), 40)
    one = [json.loads(l) for l in sh(f"run-as {PKG} sh -c 'cat cache/export/*'").splitlines()]
    if [x["time"] for x in one] != [r["time"]]: fail("not only this result was shared")
    time.sleep(3)
    sh("input keyevent 4")
    open_app()
    tab("Results")
    picture("8b-list")
    tap("Share all results")
    wait("share menu", lambda: "vst-bench-results_" in sh(f"run-as {PKG} ls cache/export", False)
         and re.search("chooser|resolver|sharesheet", sh("dumpsys activity activities | grep -i resumed", False), re.I), 40)
    shared = [json.loads(l) for l in sh(f"run-as {PKG} sh -c 'cat cache/export/*'").splitlines()]
    saved = rows()
    if len(shared) != len(saved): fail("the shared file misses results")
    for a, b in zip(shared, saved):
        for x, y in zip(a.get("samples", []), b.get("samples", [])):
            if "chips" in x or "gpus" in x or "chips" not in y or "gpus" not in y: fail("sensor lists: must be in the saved file only")
            if any(x[k] != y[k] for k in ("rates", "chip_c", "gpu_c")): fail("the shared file changed a number")
    print("ok: the shared file is smaller and right")
    sh("input keyevent 4")
    open_app()
    tab("Results")
    tap("Clear all results")
    wait("asks before it deletes", lambda: "Delete all results?" in screen(), 20)
    picture("8c-clear")
    tap("Cancel", exact=True)
    if len(rows()) != len(saved): fail("Cancel deleted the results")
    tap("Clear all results")
    tap("Delete", exact=True)
    wait("cleared", lambda: not rows() and "No results yet" in screen())
    real_size()
    # A new user never reads about the old CPU test.
    tab("Compare")
    tap("One core", exact=True)
    if "CPU test is new" in everything(swipes=8): fail("a new user reads about the old CPU test")

# ---- Every screen with ready-made results ----
if wanted("saved"):
    fresh()
    real_size()
    put(RESULTS)
    wait("old results show at home", lambda: "76%" in screen() and "of its GPU speed kept" in screen(), 30)
    picture("9-home")
    tap("76%")
    wait("the percentage opens the 20-minute run", on_result, 20)
    picture("9-heat")
    page = everything("9-heat")
    for part in ('"76%"', "of its speed kept after 20 minutes", "Throttles after", "8:00 minutes", "GPU heat test"):
        if part not in page: fail(f"old GPU heat result without {part}")
    tab("Results")
    picture("9-list")
    page = everything("9-list")
    for part in ("54%", "908 peak, ", "76%", "Stopped after 17 min", "1,531", '"908"'):
        if part not in page: fail(f"the list misses {part}")


    look("9-core-speeds", "1,000 peak, 620 after", '"62%"', "Moderate at 15:10", "Heat warning from phone", "First heat warning: Light, 6:10", "0:40 minutes",
         "Big cores", "4.2 → 2.6 GHz", "Middle cores", "3.4 → 2.1 GHz", "Small cores", "2.6 → 1.6 GHz", "Delete this result")
    to_top()
    look("9-stopped", "Stopped after", "Stopped after 17 min", "The app was closed", "No result", "Not a full result")
    look("9-gpu", "53.5 frames", "1,531", "= Samsung S25 Ultra", "38%, 24.0 °C")
    to_bottom() # the old CPU test is the last one
    look("9-cpu", "All cores", '"707"', '"908"', "Made with the old CPU test", "held its core back", "may cause this", "High performance mode in Battery", "Open Battery settings", "2.9 of 4.6 GHz (63%)", "28.3 → 31.5")


    # Own runs side by side, names, and a power mode for an old result.
    to_top()
    tap("Compare runs")
    wait("select runs", lambda: "Select at least 2 runs" in screen(), 20)
    for x in ("53.5 frames", "48.7 frames"): tap(x)
    wait("two are chosen", lambda: "Compare 2 runs" in screen(), 20)
    picture("e1-select")
    tap("Compare 2 runs")
    wait("side by side", lambda: "Your runs" in screen(), 20)
    picture("e2-runs")
    has("own runs side by side", everything("e2-runs"), '"1,531"', '"1,393"', "First run", "9% slower", "48.7", "different power modes", "Add another run")
    tap("Add a name")
    wait("asks for a name", lambda: "Name this run" in screen(), 20)
    time.sleep(2)
    picture("e3-name")
    if "Save" not in screen(): fail("the keyboard covers Save")
    tap("After update", exact=True)
    tap("Save", exact=True)
    wait("the name shows", lambda: 'text="After update"' in screen() and "Name this run" not in screen(), 20)
    if sum(x.get("run_name") == "After update" for x in rows()) != 1: fail("the name wasn't saved once")
    to_bottom()
    tap("Add another run")
    wait("back to select, with the same runs", lambda: "Compare 2 runs" in screen(), 20)
    sh("input keyevent 4")
    wait("back to results", on_list, 20)
    if "After update" not in everything(): fail("the list doesn't show the name")
    tab("Compare")
    tap("GPU", exact=True, kind="content-desc") # two tabs have the text GPU
    time.sleep(1)
    picture("e4-compare-modes")
    has("modes apart", screen(), '"1,531"', "Light mode: 1,393", "1 run isn")
    tab("Results")
    tap("48.9 frames")
    wait("a result without a mode", on_result, 20)
    tap("Power mode: Not sure")
    answer("High performance", "e5-mode")
    if [x.get("power_mode") for x in rows() if x["time"] == gpu3["time"]] != ["high"] or len(rows()) != 10: fail("the mode of an old result wasn't changed")
    wait("the result shows it", lambda: "Power mode: High performance" in everything(), 60)
    sh("input keyevent 4")
    time.sleep(1)
    tab("Compare")
    has("the changed mode counts", screen(), '"1,531"', "Light mode: 1,393", "High performance mode: 1,400")
    tab("Results")
    to_top()
    picture("e6-unmarked")
    before = {x["time"]: x.get("power_mode") for x in rows()}
    tap("2 results have no power mode")
    wait("asks for one mode", lambda: "One mode for 2 results" in screen(), 20)
    picture("e7-all-modes")
    tap("Cancel", exact=True)
    if {x["time"]: x.get("power_mode") for x in rows()} != before: fail("Cancel changed a mode")
    tap("2 results have no power mode")
    tap("Normal", exact=True)
    wait("the line goes away", lambda: on_list() and "have no power mode" not in screen(), 20)
    if {x["time"]: x.get("power_mode") for x in rows()} != {t: m or "normal" for t, m in before.items()}: fail("not exactly the results without a mode changed")

    MODES = "All phones in their normal power mode."
    tab("Compare")
    tap("GPU heat", exact=True)
    time.sleep(1)
    picture("d1-compare-gpu-heat")
    has("GPU heat side by side", everything("d1-compare-gpu-heat", 8), '"76%"', '"81%"', '"64%"', '"58%"', "594 peak, 481 after", "Stopped", "1,564 peak, closed by the phone after 17 min", "Developer preview", "Your phone", "Tested by VST", MODES)
    tap("CPU heat", exact=True)
    time.sleep(1)
    picture("d1-compare-cpu-heat")
    page = everything(swipes=8)
    has("CPU heat without the old test", page, '"62%"', "1,000 peak, 620 after", "The CPU test is new", MODES)
    if "908 peak" in page: fail("the old CPU heat run is compared")
    numbers("CPU heat, normal", page, "1,084 peak, 559 after", "1,034 peak, 546 after", "949 peak, 513 after", "886 peak, 612 after", "806 peak, 501 after", '"52%"', '"53%"', '"54%"', '"69%"', '"62%"')
    tap("All cores", exact=True)
    time.sleep(1)
    numbers("all cores, normal", everything(swipes=8), '"1,065"', '"1,006"', "3 runs, 995 to 1,006", '"950"', '"890"', '"812"', "2 runs, 805 to 812")
    tap("One core", exact=True)
    time.sleep(1)
    picture("d1-compare-one")
    page = everything("d1-compare-one", 8)
    has("one core, normal", page, '"600"', "1 run", "High performance mode: 1,000", "1,000 points = Samsung S25 Ultra.", MODES)
    numbers("one core, normal", page, '"1,122"', '"1,004"', "3 runs, 997 to 1,004", '"714"', '"731"', '"945"', "2 runs, both 945")
    if "not final" in page: fail("the mark still says not final")
    if '"707"' in page: fail("the old CPU test is compared")
    tap("Fastest power mode")
    time.sleep(1)
    picture("d1-compare-one-fastest")
    page = everything(swipes=8)
    has("one core, fastest", page, '"1,000"', "High performance mode", "Ultimate mode", "Every phone in its fastest power mode")
    numbers("one core, fastest", page, '"1,241"', '"1,076"', '"1,122"', '"1,004"', '"945"')
    if any(x in page for x in ('"600"', '"731"', '"714"')): fail("a normal score shows under Fastest")
    tap("All cores", exact=True)
    time.sleep(1)
    numbers("all cores, fastest", everything(swipes=8), '"1,127"', '"1,011"', '"1,065"', '"1,006"', '"812"')
    tap("CPU heat", exact=True)
    time.sleep(1)
    page = everything(swipes=8)
    numbers("CPU heat, fastest", page, "1,108 peak, 578 after", "1,012 peak, 538 after", "1,084 peak, 559 after", "1,034 peak, 546 after", "806 peak, 501 after")
    if "886 peak" in page or "949 peak" in page: fail("a normal heat run shows under Fastest")
    tap("GPU", exact=True, kind="content-desc")
    time.sleep(1)
    picture("d1-compare-gpu-fastest")
    page = everything("d1-compare-gpu-fastest", 8)
    has("GPU, fastest", page, '"1,112"', '"599"', "Standard mode, its fastest", "Its only mode", "Not tested in this mode")
    if any(x in page for x in ('"1,531"', '"1,009"')): fail("a normal GPU score shows under Fastest")
    tap("Two phones")
    wait("two phones", lambda: "Tap a name" in screen(), 20)
    picture("d2-two-fastest")
    has("two phones, fastest", everything(), '"1,000"', "fastest power mode of each phone", "Not tested in this mode", "1,130 peak")
    tap("Normal power mode")
    time.sleep(1)
    picture("d2-two")
    has("two phones", everything("d2-two"), '"600"', "1,130 peak", "718 after", "all from normal power mode", "For a fair comparison")
    tap("Samsung S26 Ultra")
    wait("asks for a phone", lambda: "Choose a phone" in screen(), 20)
    picture("d2-choose")
    if 'text="Samsung S26 Ultra"' in re.sub(r'.*Choose a phone', "", screen(), flags=re.S) and "OPPO" not in screen(): fail("no phones to choose")
    tap("OPPO Find X10 Pro Max")
    wait("the other phone shows", lambda: "OPPO Find X10 Pro Max" in screen() and "Choose a phone" not in screen(), 20)
    has("the OPPO's stopped run", everything("d2-two-oppo"), "Stopped", "closed by the phone after 17 min", "886 peak", "612 after")
    sh("input keyevent 4")
    wait("back to compare", lambda: "Tap a name" not in screen() and 'text="Compare"' in screen(), 20)
    tap("Normal power mode")
    tab("Results")
    tap("53.5 frames")
    wait("a GPU result", on_result, 20)
    to_bottom()
    picture("d2-button")
    tap("Compare with other phones")
    wait("this result is compared", lambda: "Your run of" in screen() and '"1,531"' in screen(), 20)
    picture("d2-compare-run")
    sh("input keyevent 4")
    wait("back to that result", on_result, 20)
    sh("input keyevent 4")
    wait("and to the list", on_list, 20)
    tap("Stopped after")
    wait("a stopped run", on_result, 20)
    if "Compare with other phones" in everything(): fail("a stopped run can be compared")
    sh("input keyevent 4")
    time.sleep(1)
    tab("Phone info")
    picture("d2-info")
    everything("d2-info")
    tab("Results")
    # Deleting one result, and only that one.
    to_top()
    tap("48.7 frames")
    wait("a result to delete", on_result, 20)
    to_bottom()
    tap("Delete this result")
    wait("asks before it deletes one", lambda: "Delete this result?" in screen() and "All other results stay" in screen(), 20)
    picture("d6-delete")
    lines = adb("exec-out", f"run-as {PKG} cat files/results.jsonl").splitlines()
    tap("Cancel", exact=True)
    if len(rows()) != 10: fail("Cancel deleted a result")
    tap("Delete this result")
    tap("Delete", exact=True)
    wait("back to the list after deleting", on_list, 20)
    if adb("exec-out", f"run-as {PKG} cat files/results.jsonl").splitlines() != [x for x in lines if json.loads(x)["time"] != gpu2["time"]]: fail("not exactly one result was deleted")
    if "48.7 frames" in everything(): fail("the deleted result still shows")
    # The size of a bigger phone, and large text on the narrow one.
    sh("wm size 1080x2400; wm density 420")
    time.sleep(4)
    to_bottom() # the old CPU test is the last one
    look("9b-cpu", "All cores", '"707"')
    look("9b-gpu", "53.5 frames", "1,531")
    look("9b-stopped", "Stopped after", "No result")
    tab("Tests")
    tap("76%")
    wait("the run opens on a bigger phone", on_result, 20)
    picture("9b-heat")
    sh("wm size 720x1600; wm density 320; settings put system font_scale 1.3")
    time.sleep(4)
    sh(f"am force-stop {PKG}")
    open_app()
    tab("Results")
    picture("9c-list")
    to_bottom() # the old CPU test is the last one
    look("9c-cpu", "All cores", '"707"')
    tab("Compare")
    picture("d3-compare-large-text")
    everything("d3-compare-large-text")
    tap("Two phones")
    wait("two phones with large text", lambda: "Tap a name" in screen(), 20)
    picture("d4-two-large-text")
    everything("d4-two-large-text")
    sh("input keyevent 4")
    time.sleep(1)
    tab("Phone info")
    picture("d5-info-large-text")
    everything("d5-info-large-text")
    tab("Tests")
    sh("settings put system font_scale 1.0")
    time.sleep(4)
    sh(f"am force-stop {PKG}")
    open_app()
    sh("dumpsys battery set ac 1; dumpsys battery set level 40; dumpsys battery set temp 340")
    tab("Tests")
    tap("CPU heat test")
    wait("all warnings", lambda: "The phone is charging" in screen() and "under 50%" in screen() and "still warm" in screen(), 20)
    picture("9-warning")
    tap("Cancel")
    print("ok: old 0.5 and 0.3 results are judged again")

crash = adb("logcat", "-d", "-b", "crash", check=False)
if PKG in crash: fail("crash: " + crash[-1500:])
print("ALL OK")
