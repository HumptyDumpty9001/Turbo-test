"""Nachgebaute Mullvad-API und LibreSpeed-Gegenstelle fuer den Emulator-Test. Aufruf: mock.py NAME [relays.json]"""
import sys, os, json, re, subprocess
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
NAME = sys.argv[1]; RELAYS = open(sys.argv[2]).read() if len(sys.argv) > 2 else "[]"
DEV = []
BLOB = os.urandom(1 << 20)
B = "http://10.0.2.2:8080/"
class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    def out(s, code, body, t="application/json"):
        b = body.encode(); s.send_response(code); s.send_header("Content-Type", t); s.send_header("Content-Length", str(len(b))); s.end_headers(); s.wfile.write(b)
    def do_GET(s):
        p = s.path.split("?")[0]
        if p == "/www/relays/wireguard/": s.out(200, open("/tmp/relays.json").read() if RELAYS == "[]" else RELAYS)
        elif p == "/json": s.out(200, json.dumps({"country": "Netherlands", "mullvad_exit_ip": NAME.startswith("mock-"), "mullvad_exit_ip_hostname": NAME if NAME.startswith("mock-") else None}))
        elif p == "/servers.php": s.out(200, json.dumps([{"name": "T", "server": B, "dlURL": "garbage.php", "ulURL": "empty.php", "pingURL": "empty.php"}]))
        elif p == "/accounts/v1/devices" and s.headers.get("Authorization") == "Bearer tok": s.out(200, json.dumps(DEV))
        elif p == "/stoer":
            on = "an=1" in s.path
            for x in "abc": subprocess.call(["ip", "netns", "exec", "mock-" + x, "tc", "qdisc", "replace", "dev", "wg-" + x, "root"] + (["netem", "loss", "85%"] if on else ["tbf", "rate", "60mbit", "burst", "32kb", "latency", "250ms"]))
            s.out(200, "")
        elif p == "/trl/v1/timestamps/latest" and os.path.exists("/tmp/trl_timestamps"): s.out(200, open("/tmp/trl_timestamps").read())
        elif p.startswith("/trl/v1/data/") and os.path.exists("/tmp/relay_list.json"): s.out(200, open("/tmp/relay_list.json").read())
        elif p == "/version.json" and os.path.exists("/tmp/up/version.json"): s.out(200, open("/tmp/up/version.json").read())
        elif p == "/up.apk":
            b = open("/tmp/up/up.apk", "rb").read(); s.send_response(200); s.send_header("Content-Length", str(len(b))); s.end_headers(); s.wfile.write(b)
        elif p == "/accounts/v1/accounts/me": s.out(200, json.dumps({"id": "a" * 8 + "-aaaa-aaaa-aaaa-" + "a" * 12, "expiry": "2030-01-01T00:00:00+00:00", "max_devices": 5, "can_add_devices": True}))
        elif p.startswith("/accounts/v1/devices/") and DEV: s.out(200, json.dumps(DEV[-1]))
        elif p == "/devnames": s.out(200, ",".join(d["name"] for d in DEV))
        elif p.startswith("/art/"):
            b = ("Grüße" * 3000).encode(); s.send_response(302 if p.endswith("weiter") else 200)
            if p.endswith("weiter"): s.send_header("Location", "/art/stueck"); s.send_header("Content-Length", "0"); s.end_headers()
            elif p.endswith("laenge"): s.send_header("Content-Length", str(len(b))); s.end_headers(); s.wfile.write(b)
            elif p.endswith("ende"): s.send_header("Connection", "close"); s.end_headers(); s.wfile.write(b); s.close_connection = True
            else:
                s.send_header("Transfer-Encoding", "chunked"); s.end_headers()
                for i in range(0, len(b), 777): c = b[i:i + 777]; s.wfile.write(b"%x\r\n" % len(c) + c + b"\r\n")
                s.wfile.write(b"0\r\n\r\n")
        elif p == "/whoami": s.out(200, NAME)
        elif p == "/empty.php": s.out(200, "")
        elif p == "/garbage.php":
            s.send_response(200); s.send_header("Content-Length", str(25 << 20)); s.end_headers()
            try:
                for _ in range(25): s.wfile.write(BLOB)
            except OSError: pass
        else: s.out(404, "{}")
    def do_DELETE(s):
        i = s.path.split("/")[-1]; hit = [d for d in DEV if d["id"] == i]
        if s.headers.get("Authorization") != "Bearer tok" or not hit: return s.out(404, "{}")
        DEV.remove(hit[0]); s.send_response(204); s.end_headers()
    def do_POST(s):
        n = int(s.headers.get("Content-Length", 0)); p = s.path.split("?")[0]
        if p == "/empty.php":
            try:
                while n > 0:
                    d = s.rfile.read(min(n, 65536))
                    if not d: return
                    n -= len(d)
                s.out(200, "")
            except OSError: pass
            return
        j = json.loads(s.rfile.read(n))
        if p == "/auth/v1/token":
            if j["account_number"] == "1234567890123456": s.out(200, json.dumps({"access_token": "tok", "expiry": "2030-01-01T00:00:00Z"}))
            else: s.out(400, json.dumps({"code": "INVALID_ACCOUNT"}))
        elif p == "/accounts/v1/devices":
            if s.headers.get("Authorization") != "Bearer tok": return s.out(401, "{}")
            assert re.fullmatch(r"[A-Za-z0-9+/]{43}=", j["pubkey"]) and j["hijack_dns"] is False
            for x in "abc":
                if os.environ.get("WG"): subprocess.check_call(["ip", "netns", "exec", "mock-" + x, "wg", "set", "wg-" + x, "peer", j["pubkey"], "allowed-ips", "10.64.0.5/32"])
            n = {"id": "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb", "name": "test cat", "pubkey": j["pubkey"], "ipv4_address": "10.64.0.5/32", "ipv6_address": "fc00::5/128", "hijack_dns": False, "created": "2026-12-25T00:00:00+00:00"}
            DEV.append(n); s.out(201, json.dumps(n))
        else: s.out(404, "{}")
    def log_message(s, *a):
        if NAME == "direkt" and "accounts" in s.path or "auth" in s.path or "trl" in s.path: print(*a, flush=True)
import socket, struct, threading, time
def dns(port, ms, drop=0):
    """Kleiner DNS-Server: jeder Name zeigt auf 10.0.2.2, Antwort nach ms, jede drop-te Anfrage geht verloren."""
    u = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); u.bind(("10.0.2.2" if NAME.startswith("mock-") else "0.0.0.0", port)); n = 0
    def send(q, a): time.sleep(ms / 1000); u.sendto(q[:2] + b"\x81\x80" + q[4:6] + b"\0\2\0\0\0\0" + q[12:] + b"\xc0\x0c\0\5\0\1\0\0\0\x3c\0\2\xc0\x0c" + b"\xc0\x0c\0\1\0\1\0\0\0\x3c\0\4" + socket.inet_aton(os.environ.get("DNS_IP", "10.0.2.2")), a)
    while True:
        q, a = u.recvfrom(1500); n += 1
        if not (drop and n % drop == 0): threading.Thread(target=send, args=(q, a), daemon=True).start()
# Mullvad, Cloudflare, Google. Quad9 (5303) antwortet nie, AdGuard ist am schnellsten, verliert aber jede dritte Anfrage
for x in ((5300, 60), (5301, 12), (5302, 90), (5304, 3, 3)): threading.Thread(target=dns, args=x, daemon=True).start()
ThreadingHTTPServer(("0.0.0.0", 8080), H).serve_forever()
