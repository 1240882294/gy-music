#!/usr/bin/env python3
"""SQMusic 协议模拟端，仅用于本地联调，验证插件对接链路。
不实现真实音源，只回放符合其接口形状的假数据。
"""
import json
from http.server import BaseHTTPRequestHandler, HTTPServer

VERSION = "3.0.15-mock"
SONGS = [
    {"id": "1001", "name": "稻香", "artistName": "周杰伦", "albumName": "魔杰座", "duration": 223, "plugName": "kw"},
    {"id": "1002", "name": "晴天", "artistName": "周杰伦", "albumName": "叶惠美", "duration": 269, "plugName": "kw"},
]


class H(BaseHTTPRequestHandler):
    def _send(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/api/config/version"):
            return self._send({"code": 200, "data": VERSION})
        if self.path.startswith("/api/music/searchSong"):
            return self._send({"code": 200, "data": {"list": SONGS, "total": len(SONGS)}})
        if self.path.startswith("/api/config/isLogin"):
            return self._send({"code": 200, "data": True})
        return self._send({"code": 404, "msg": "not found"}, 404)

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(n) if n else b"{}"
        if self.path.startswith("/api/config/login"):
            req = json.loads(raw or b"{}")
            if req.get("username") and req.get("password"):
                return self._send({"code": 200, "data": {"tokenName": "sqmusic", "tokenValue": "mock-jwt-token"}})
            return self._send({"code": 401, "msg": "bad credentials"}, 401)
        if self.path.startswith("/api/task/list"):
            return self._send({"code": 200, "data": {"list": [], "total": 0}})
        return self._send({"code": 200, "data": {"accepted": True}})

    def log_message(self, fmt, *args):
        print("[mock]", fmt % args, flush=True)


if __name__ == "__main__":
    print("mock sqmusic on :8096", flush=True)
    HTTPServer(("0.0.0.0", 8096), H).serve_forever()
