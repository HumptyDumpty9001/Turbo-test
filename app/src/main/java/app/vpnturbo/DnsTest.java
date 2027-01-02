package app.vpnturbo;
import java.io.*;
import java.net.*;
import java.util.*;
/** Vergleicht DNS-Server durch die bestehende Verbindung. Ohne Android-Abhaengigkeit. */
final class DnsTest {
    static final int TIMEOUT = 1200, ROUNDS = 4, DEAD = 4;
    /** Ein Wechsel lohnt sich erst ab diesem Vorsprung in ms, darunter ist es Messrauschen. */
    static final double WORTH = 15;
    static final String[] NAMES = {"www.netflix.com", "assets.nflxext.com", "www.youtube.com", "i.ytimg.com", "www.primevideo.com", "www.disneyplus.com", "www.twitch.tv", "www.dazn.com"};
    interface Progress { void at(int step, int of, String text); }
    static final class Server {
        final String name, ip; final int port; final List<Double> times = new ArrayList<>(); final Map<String, InetAddress> found = new HashMap<>(); int sent, failed;
        /** median = Antwortzeit, reach = mittlerer Weg zu den Servern, die dieser DNS nennt. Beides ms, -1 = unbekannt. */
        double median = -1, reach = -1;
        Server(String n, String i, int p) { name = n; ip = i; port = p; }
        boolean ok() { return !times.isEmpty(); }
        double loss() { return sent == 0 ? 0 : 100.0 * failed / sent; }
        double score() { return ok() ? median + Math.max(0, reach) + loss() * 5 : 1e9; }
    }
    static final class Result { List<Server> ranked; Server standard, best, reserve; boolean redirected; boolean worth() { return best != null && best != standard && !redirected; } }

    /** Server 0 ist der Standard von Mullvad. probe ist eine Adresse, an der sicher kein DNS-Server laeuft. */
    static Result run(String[][] list, String[] probe, int tcpPort, Progress p) throws InterruptedException {
        List<Server> all = new ArrayList<>(); for (String[] s : list) all.add(new Server(s[0], s[1], Integer.parseInt(s[2])));
        Result r = new Result(); r.standard = all.get(0);
        // Antwortet dort trotzdem jemand, leitet das VPN alle Anfragen um und jeder Vergleich waere sinnlos
        for (int i = 0; i < 2 && !r.redirected; i++) try { query(probe[0], Integer.parseInt(probe[1]), NAMES[0], 700); r.redirected = true; } catch (IOException e) { stop(); }
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(all.size());
        try {
        for (int round = 0; round < ROUNDS; round++) {
            p.at(round + 1, ROUNDS + 1, "Frage " + all.size() + " DNS-Server ab …");
            for (String n : NAMES) {
                // Alle Server gleichzeitig nach demselben Namen: gleiche Bedingungen fuer jeden
                List<java.util.concurrent.Callable<Void>> jobs = new ArrayList<>();
                for (Server s : all) if (s.ok() || s.failed < DEAD) jobs.add(() -> {
                    s.sent++; long t = System.nanoTime();
                    try { InetAddress a = query(s.ip, s.port, n, TIMEOUT); s.times.add((System.nanoTime() - t) / 1e6); if (a != null) s.found.putIfAbsent(n, a); } catch (IOException e) { s.failed++; }
                    return null;
                });
                ex.invokeAll(jobs);
            }
        }
        p.at(ROUNDS + 1, ROUNDS + 1, "Prüfe den Weg zu den Streaming-Servern …");
        List<Server> live = new ArrayList<>(); for (Server s : all) if (s.ok()) live.add(s);
        Map<InetAddress, Double> known = new java.util.concurrent.ConcurrentHashMap<>(); Set<InetAddress> places = new HashSet<>(); for (Server s : live) places.addAll(s.found.values());
        List<java.util.concurrent.Callable<Void>> ways = new ArrayList<>(); for (InetAddress a : places) ways.add(() -> { known.put(a, connect(a, tcpPort)); return null; }); ex.invokeAll(ways);
        Map<Server, double[]> sum = new HashMap<>(); for (Server s : live) sum.put(s, new double[2]);
        for (String n : NAMES) {
            boolean fair = true; Map<Server, Double> ms = new HashMap<>();
            for (Server s : live) { InetAddress a = s.found.get(n); if (a == null) { fair = false; break; } Double d = known.get(a); if (d == null || d < 0) { fair = false; break; } ms.put(s, d); }
            if (fair) for (Server s : live) { sum.get(s)[0] += ms.get(s); sum.get(s)[1]++; } // nur Namen, die bei allen klappen
        }
        for (Server s : live) { s.median = median(s.times); double[] x = sum.get(s); if (x[1] > 0) s.reach = x[0] / x[1]; }
        return choose(all, r);
        } finally { ex.shutdownNow(); }
    }
    static Result choose(List<Server> all, Result r) {
        r.standard = all.get(0); r.ranked = new ArrayList<>(all); r.ranked.sort((a, b) -> Double.compare(a.score(), b.score()));
        Server first = r.ranked.get(0); r.best = !first.ok() ? null : r.standard.ok() && r.standard.score() - first.score() < WORTH ? r.standard : first;
        // Zum Eintragen als zweiter DNS, falls der beste einmal ausfaellt
        if (r.best != null && r.best != r.standard) for (Server s : r.ranked) if (s != r.best && s != r.standard && s.ok() && s.loss() < 10) { r.reserve = s; break; }
        return r;
    }
    static double median(List<Double> l) { List<Double> s = new ArrayList<>(l); Collections.sort(s); int n = s.size(); return n == 0 ? -1 : n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2; }
    private static void stop() throws InterruptedException { if (Thread.interrupted()) throw new InterruptedException(); }
    private static double connect(InetAddress a, int port) {
        double best = -1;
        for (int i = 0; i < 2; i++) { long t = System.nanoTime(); try (Socket s = new Socket()) { s.connect(new InetSocketAddress(a, port), 1500); double d = (System.nanoTime() - t) / 1e6; if (best < 0 || d < best) best = d; } catch (IOException e) { return best; } }
        return best;
    }
    private static final Random RND = new java.security.SecureRandom();
    /** @return erste IPv4-Adresse, null wenn der Name keine hat. IOException, wenn der Server nicht brauchbar antwortet. */
    static InetAddress query(String ip, int port, String name, int timeout) throws IOException {
        int id = RND.nextInt(65536); ByteArrayOutputStream b = new ByteArrayOutputStream(); DataOutputStream o = new DataOutputStream(b);
        o.writeShort(id); o.writeShort(0x0100); o.writeShort(1); o.writeShort(0); o.writeShort(0); o.writeShort(0);
        for (String x : name.split("\\.")) { o.writeByte(x.length()); o.writeBytes(x); } o.writeByte(0); o.writeShort(1); o.writeShort(1);
        byte[] q = b.toByteArray(), a = new byte[1500];
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(new InetSocketAddress(InetAddress.getByName(ip), port)); s.send(new DatagramPacket(q, q.length));
            long end = System.nanoTime() + timeout * 1_000_000L;
            while (true) {
                int left = (int) ((end - System.nanoTime()) / 1_000_000); if (left <= 0) throw new SocketTimeoutException();
                s.setSoTimeout(left); DatagramPacket d = new DatagramPacket(a, a.length); s.receive(d);
                if (d.getLength() >= 12 && u16(a, 0) == id && (a[2] & 0x80) != 0) return parse(a, d.getLength());
            }
        }
    }
    static InetAddress parse(byte[] a, int len) throws IOException {
        int code = a[3] & 15; if (code != 0 && code != 3) throw new IOException("DNS-Fehler " + code);
        try {
            int p = 12; for (int i = u16(a, 4); i > 0; i--) p = skip(a, p, len) + 4;
            for (int i = u16(a, 6); i > 0; i--) {
                p = skip(a, p, len); int type = u16(a, p), n = u16(a, p + 8); p += 10; if (p + n > len) throw new IOException("abgeschnitten");
                if (type == 1 && n == 4) return InetAddress.getByAddress(Arrays.copyOfRange(a, p, p + 4)); p += n;
            }
            return null;
        } catch (IndexOutOfBoundsException e) { throw new IOException("kaputte Antwort"); }
    }
    private static int skip(byte[] a, int p, int len) throws IOException { while (p < len) { int n = a[p] & 255; if (n == 0) return p + 1; if (n >= 192) return p + 2; p += n + 1; } throw new IOException("kaputte Antwort"); }
    private static int u16(byte[] a, int p) { return (a[p] & 255) << 8 | a[p + 1] & 255; }
}
