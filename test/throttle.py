"""TCP-Proxy mit gemeinsamer Bandbreitengrenze je Richtung: throttle.py PORT ZIELPORT MBIT"""
import sys, socket, threading, time
port, dst, rate = int(sys.argv[1]), int(sys.argv[2]), float(sys.argv[3]) * 1e6 / 8
class Lim:
    def __init__(s): s.t = 0; s.l = threading.Lock()
    def take(s, n):
        with s.l: now = time.time(); s.t = max(s.t, now) + n / rate; w = s.t - now
        if w > 0: time.sleep(w)
D, U = Lim(), Lim()
def pump(a, b, l):
    try:
        while (d := a.recv(16384)): l.take(len(d)); b.sendall(d)
    except OSError: pass
    for x in (a, b):
        try: x.shutdown(2)
        except OSError: pass
s = socket.socket(); s.setsockopt(1, 2, 1); s.setsockopt(1, 8, 65536); s.bind(("127.0.0.1", port)); s.listen(64)
while True:
    c, _ = s.accept(); t = socket.create_connection(("127.0.0.1", dst))
    threading.Thread(target=pump, args=(t, c, D), daemon=True).start(); threading.Thread(target=pump, args=(c, t, U), daemon=True).start()
