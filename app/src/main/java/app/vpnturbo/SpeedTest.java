package app.vpnturbo;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.*;
/** Misst Download/Upload in Mbit/s gegen einen LibreSpeed-Server. Ohne Android-Abhaengigkeit. */
final class SpeedTest {
    static final int THREADS = 4;
    static final long WARMUP = 1000, CAP = 60_000_000L;
    static final class Target { String name, dl, ul, ping; }

    static double latency(Target t, int timeout) {
        double best = -1;
        for (int i = 0; i < 2; i++) {
            long s = System.nanoTime();
            try (Net.Answer a = Net.get(t.ping, timeout, null)) {
                if (a.code != 200) return -1;
                double ms = (System.nanoTime() - s) / 1e6;
                if (best < 0 || ms < best) best = ms;
            } catch (IOException e) { return -1; }
        }
        return best;
    }

    /** @return Mbit/s oder -1, wenn nichts Brauchbares gemessen wurde. */
    static double run(Target t, boolean download, long ms) throws InterruptedException {
        final AtomicLong bytes = new AtomicLong();
        final AtomicBoolean stop = new AtomicBoolean();
        final List<Closeable> open = Collections.synchronizedList(new ArrayList<>());
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            Thread th = new Thread(null, () -> { while (!stop.get()) if (!once(t, download, bytes, stop, open)) return; }, "messung");
            th.setDaemon(true); th.start(); ts.add(th);
        }
        try {
            // Uhr startet erst, wenn Daten fliessen (Verbindungsaufbau zaehlt nicht mit)
            long t0 = System.nanoTime();
            while (bytes.get() == 0) {
                if (since(t0) > 7000 || !alive(ts)) return -1;
                Thread.sleep(20);
            }
            t0 = System.nanoTime();
            while (since(t0) < WARMUP) Thread.sleep(20);
            long b0 = bytes.get(), w = System.nanoTime();
            while (since(t0) < ms && alive(ts) && !(bytes.get() - b0 > CAP && since(w) > 800)) Thread.sleep(20);
            double sec = (System.nanoTime() - w) / 1e9;
            long n = bytes.get() - b0;
            return n <= 0 || sec < 0.3 ? -1 : n * 8 / sec / 1e6;
        } finally {
            stop.set(true);
            List<Closeable> l;
            synchronized (open) { l = new ArrayList<>(open); }
            for (Closeable c : l) { Thread k = new Thread(() -> { try { c.close(); } catch (IOException ignored) { } }); k.setDaemon(true); k.start(); }
            for (Thread th : ts) th.join(1500);
        }
    }
    private static long since(long t) { return (System.nanoTime() - t) / 1_000_000; }
    private static boolean alive(List<Thread> l) { for (Thread t : l) if (t.isAlive()) return true; return false; }

    private static boolean once(Target t, boolean download, AtomicLong bytes, AtomicBoolean stop, List<Closeable> open) {
        try { return download ? down(t, bytes, stop, open) : up(t, bytes, stop, open); } catch (Exception e) { return false; }
    }
    private static boolean down(Target t, AtomicLong bytes, AtomicBoolean stop, List<Closeable> open) throws IOException {
        Net.Answer a = Net.get(t.dl + "?cors=true&r=" + Math.random() + "&ckSize=25", 6000, open);
        try {
            if (a.code != 200) return false;
            byte[] buf = new byte[32768];
            for (int n; !stop.get() && (n = a.body.read(buf)) > 0; ) bytes.addAndGet(n);
            return true;
        } finally { a.close(); }
    }
    /** Eigene Verbindung mit kleinem Sendepuffer: sonst zaehlen Bytes mit, die noch gar nicht verschickt sind. */
    private static boolean up(Target t, AtomicLong bytes, AtomicBoolean stop, List<Closeable> open) throws IOException {
        URL u = new URL(t.ul);
        int port = u.getPort();
        Socket s = Net.connect(u, 6000, 262144, open);
        try {
            byte[] buf = new byte[16384];
            new Random().nextBytes(buf);
            // 4-MB-Pakete ueber dieselbe Verbindung: groessere lehnen manche Server ab
            int size = 4 * 1024 * 1024;
            OutputStream out = s.getOutputStream();
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "US-ASCII"));
            while (true) {
                out.write(("POST " + u.getPath() + "?cors=true&r=" + Math.random() + " HTTP/1.1\r\nHost: " + u.getHost() + (u.getPort() > 0 ? ":" + port : "")
                    + "\r\nUser-Agent: VpnTurbo\r\nContent-Type: application/octet-stream\r\nContent-Length: " + size + "\r\nConnection: keep-alive\r\n\r\n").getBytes("US-ASCII"));
                for (int left = size; left > 0; left -= buf.length) {
                    if (stop.get()) return false;
                    out.write(buf); bytes.addAndGet(buf.length);
                }
                out.flush();
                String line = in.readLine();
                if (line == null || !line.contains(" 200")) return false;
                boolean again = line.startsWith("HTTP/1.1"), empty = false, chunked = false;
                while ((line = in.readLine()) != null && !line.isEmpty()) {
                    String h = line.toLowerCase(Locale.ROOT).replace(" ", "");
                    if (h.equals("connection:close")) again = false;
                    if (h.equals("content-length:0")) empty = true;
                    if (h.equals("transfer-encoding:chunked")) chunked = true;
                }
                if (chunked && "0".equals(in.readLine())) { in.readLine(); empty = true; }
                if (!again || !empty) return true;
            }
        } finally { s.close(); }
    }
}
