"""خادم تجربة يقلّد رد نظام الاستقبال. لا يُستعمل إلا في التجربة الآلية."""
import json, sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

TOKEN = "test-token-0123456789abcdef"
OUT = sys.argv[1]


class H(BaseHTTPRequestHandler):
    def do_POST(self):
        raw = self.rfile.read(int(self.headers.get("Content-Length") or 0)).decode("utf-8")
        ok = self.headers.get("Authorization") == "Bearer " + TOKEN and self.path == "/hook/notif"
        with open(OUT, "a", encoding="utf-8") as f:
            f.write(json.dumps({"auth_ok": ok, "body": raw}, ensure_ascii=False) + "\n")
        body = {"status": "accepted", "event_id": json.loads(raw).get("event_id")} if ok else {"ok": False}
        data = json.dumps(body).encode()
        self.send_response(200 if ok else 401)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


ThreadingHTTPServer(("0.0.0.0", 8080), H).serve_forever()
