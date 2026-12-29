"""تجربة على هاتف افتراضي ببيانات وهمية: SMS، إشعارات، محادثة، انقطاع، ومنع التكرار."""
import base64, json, os, subprocess, sys, time

PKG = "io.github.husseinali202022.msgbridge"
OUT = "e2e-out"
REQ = OUT + "/requests.jsonl"
os.makedirs(OUT, exist_ok=True)
results = []
server = None


def adb(*a, check=False):
    r = subprocess.run(["adb", *a], capture_output=True, text=True, timeout=180)
    print("$ adb", " ".join(a)[:200], "->", r.returncode, (r.stdout + r.stderr).strip()[:300], flush=True)
    if check and r.returncode:
        raise SystemExit("adb failed")
    return r.stdout


def start_server():
    global server
    server = subprocess.Popen([sys.executable, "ci/mock_server.py", REQ])
    time.sleep(1)


def events():
    if not os.path.exists(REQ):
        return []
    out = []
    for line in open(REQ, encoding="utf-8"):
        j = json.loads(line)
        b = json.loads(j["body"])
        if b["message_type"] != "test":
            out.append(b)
    return out


def wait(pred, seconds=60):
    end = time.time() + seconds
    while time.time() < end:
        if pred():
            return True
        time.sleep(2)
    return False


def check(name, ok, detail=""):
    results.append(("PASS" if ok else "FAIL") + "  " + name + ("  " + str(detail) if detail and not ok else ""))
    print(results[-1], flush=True)
    open(OUT + "/summary.txt", "w").write("\n".join(results) + "\n")


def has(text):
    return [e for e in events() if text in e["text"]]


def configure(sources, token="test-token-0123456789abcdef"):
    cfg = {"url": "http://10.0.2.2:8080", "token": token, "sources": sources}
    b = base64.b64encode(json.dumps(cfg).encode()).decode()
    adb("shell", "am", "broadcast", "-n", PKG + "/.DebugReceiver", "--es", "cfg", b)
    time.sleep(2)


def shot(name, screen=0):
    adb("shell", "am", "start", "--activity-clear-task", "-n", PKG + "/.MainActivity", "--ei", "screen", str(screen))
    time.sleep(5)
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout)


start_server()
adb("wait-for-device", check=True)
adb("install", "-g", "-r", "app/build/outputs/apk/debug/app-debug.apk", check=True)
adb("shell", "cmd", "notification", "allow_listener", f"{PKG}/{PKG}.NotifListener")
shot("0-wizard")

sms = {"id": "s1", "kind": "SMS", "match": "5551234", "label": "test-bank"}
chat = {"id": "w1", "kind": "WHATSAPP", "pkg": "com.android.shell", "match": "مجموعة التجربة", "sender": "مرسل وهمي", "name": "wa-test", "label": "test-chat"}
configure([sms, chat])

adb("emu", "sms", "send", "5551234", "deposit 500 balance 900")
check("SMS from a registered sender arrives", wait(lambda: has("deposit 500")))
if has("deposit 500"):
    e = has("deposit 500")[0]
    check("SMS fields", e["message_type"] == "sms" and e["source"] == "android" and e["sender"] == "5551234", e)

long = "LONGSTART " + "abcdefghij " * 30 + "LONGEND"
adb("emu", "sms", "send", "5551234", long)
check("long multipart SMS arrives whole", wait(lambda: [e for e in has("LONGSTART") if e["text"].endswith("LONGEND")]))

adb("emu", "sms", "send", "7770000", "PRIVATE unregistered")
adb("emu", "sms", "send", "5551234", "Your OTP is 123456")
time.sleep(12)
check("unregistered sender is not sent", not has("PRIVATE"))
check("verification code is not sent", not has("123456"))

adb("shell", "cmd notification post -S messaging --conversation 'مجموعة التجربة' --message 'مرسل وهمي:سند رقم واحد' --message 'شخص آخر:لا يرسل' t1 'x'")
check("chat message from the chosen sender arrives", wait(lambda: has("سند رقم واحد")))
time.sleep(5)
check("other sender in the same chat is not sent", not has("لا يرسل"))
if has("سند رقم واحد"):
    e = has("سند رقم واحد")[0]
    check("chat fields", e["source"] == "wa-test" and e["title"] == "مجموعة التجربة : مرسل وهمي", e)
adb("shell", "cmd notification post -S messaging --conversation 'محادثة خاصة' --message 'مرسل وهمي:خاص جدا' t2 'x'")
time.sleep(10)
check("another chat is not sent", not has("خاص جدا"))

configure([sms, {"id": "a1", "kind": "APP", "match": "com.android.shell", "label": "test-wallet"}])
adb("shell", "cmd notification post -t 'Wallet' t3 'received 77 units'")
check("app notification arrives", wait(lambda: has("received 77")))

# الفحص الدوري يقرأ صندوق الرسائل: يجب ألا يكرر ما أُرسل فوراً (رقم الحدث متطابق)
before = len(events())
adb("shell", "cmd", "jobscheduler", "run", "-f", PKG, "1")
time.sleep(20)
ids = [e["event_id"] for e in events()]
check("sweep does not resend or duplicate", len(ids) == len(set(ids)) and len(has("deposit 500")) == 1 and len(has("LONGSTART")) == 1,
      [e["text"][:30] for e in events()[before:]])

server.terminate(); server.wait()
adb("emu", "sms", "send", "5551234", "sent while offline")
time.sleep(12)
start_server()
adb("shell", "cmd", "jobscheduler", "run", "-f", PKG, "2")
adb("shell", "cmd", "jobscheduler", "run", "-f", PKG, "1")
check("queued message is delivered after the server returns", wait(lambda: has("sent while offline"), 120))

shot("1-status", 0)
shot("2-sources", 1)
shot("3-log", 2)
shot("4-settings", 3)

crash = adb("logcat", "-d", "-b", "crash")
open(OUT + "/crash.txt", "w").write(crash[-20000:])
check("no crash", PKG not in crash, crash[-1500:])
server.terminate()
sys.exit(1 if any(r.startswith("FAIL") for r in results) else 0)
