package app.vpnturbo;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.lang.Process;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import org.json.JSONObject;

/** Ablauf: nahe Server per Ping suchen, in der Mullvad-App nacheinander einstellen, messen, den schnellsten eingestellt lassen. */
final class Engine {
    enum Phase { IDLE, RUNNING, CONNECTED, ERROR }
    enum Check { NONE, RUNNING, DONE, ERROR }
    interface Listener { void changed(); }
    static final String TAG = "VpnTurbo";
    static final int CANDIDATES = 10, FINAL = 5;

    private static Engine instance;
    static synchronized Engine get(Context c) { if (instance == null) instance = new Engine(c.getApplicationContext()); return instance; }

    private final Context ctx;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Future<?> job;
    Listener listener;

    volatile Phase phase = Phase.IDLE;
    volatile String status = "", warning = "";
    volatile Relay current, connected;
    volatile int step, steps;
    volatile double baseDown = -1, baseUp = -1;
    volatile List<Relay> results = Collections.emptyList();
    /** Wahr, solange wir selbst zwischen Mullvad und dieser App wechseln. */
    volatile boolean switching;

    // Ruckel-Analyse
    volatile Check check = Check.NONE; volatile String checkText = ""; volatile int checkStep, checkSteps;
    volatile List<Diagnose.Finding> findings = Collections.emptyList(); volatile Diagnose.Input measured;

    /** Prueft einmal alles durch, ohne die Mullvad-App anzufassen. Eine laufende Suche wird dafuer beendet. */
    void analyse() {
        cancel(); check = Check.RUNNING; checkText = "Bereite vor …"; checkStep = 0; checkSteps = 2; notifyUi();
        job = worker.submit(() -> {
            try {
                check = Check.RUNNING;
                Diagnose.Input in = Analyzer.measure(ctx, targets(), (s, of, t) -> { checkStep = s; checkSteps = of; checkText = t; Log.i(TAG, "PRUEFE " + t); notifyUi(); });
                measured = in; findings = Diagnose.check(in); check = Check.DONE;
                for (Diagnose.Finding f : findings) Log.i(TAG, "BEFUND " + f.level + " " + f.title);
            } catch (InterruptedException e) { check = Check.NONE; Log.i(TAG, "PRUEFUNG abgebrochen"); }
            catch (Exception e) { Log.w(TAG, "analyse", e); check = Check.ERROR; checkText = e instanceof MullvadRemote.RemoteException ? e.getMessage() : "Die Prüfung hat nicht geklappt. Prüfe das WLAN und versuche es noch einmal."; }
            finally { notifyUi(); }
        });
    }

    volatile Check dns = Check.NONE; volatile DnsTest.Result dnsResult;
    /** Vergleicht DNS-Server. Aendert nichts an Mullvad und trennt nichts. */
    void dnsTest() {
        cancel(); dns = Check.RUNNING; checkText = "Bereite vor …"; checkStep = 0; checkSteps = DnsTest.ROUNDS + 1; notifyUi();
        job = worker.submit(() -> {
            try {
                dns = Check.RUNNING;
                if (!MullvadRemote.vpnActive(ctx)) throw new MullvadRemote.RemoteException("Mullvad ist gerade nicht verbunden. Verbinde es zuerst, sonst sagt der Vergleich nichts über deine Streams aus.");
                DnsTest.Result r = DnsTest.run(Hosts.DNS, Hosts.DNS_PROBE, Hosts.DNS_TCP, (s, of, t) -> { checkStep = s; checkSteps = of; checkText = t; notifyUi(); });
                if (!MullvadRemote.vpnActive(ctx)) throw new MullvadRemote.RemoteException("Mullvad hat die Verbindung während des Tests verloren. Versuche es noch einmal.");
                for (DnsTest.Server s : r.ranked) Log.i(TAG, "DNS " + s.name + " ms=" + s.median + " weg=" + s.reach + " ausfall=" + s.loss());
                Log.i(TAG, "DNS-BESTER " + (r.best == null ? "keiner" : r.best.name) + " umgeleitet=" + r.redirected);
                dnsResult = r; dns = Check.DONE;
            } catch (InterruptedException e) { dns = Check.NONE; Log.i(TAG, "DNS-TEST abgebrochen"); }
            catch (Exception e) { Log.w(TAG, "DNS-TEST Fehler", e); dns = Check.ERROR; checkText = e instanceof MullvadRemote.RemoteException ? e.getMessage() : "Der Vergleich hat nicht geklappt. Versuche es noch einmal."; }
            finally { notifyUi(); }
        });
    }

    private Engine(Context c) { ctx = c; load(); }

    // ---------- letztes Ergebnis merken ----------
    volatile long savedAt;
    /** Zuletzt gespeicherte Rangliste, Grundlage der Schnellpruefung. */
    volatile List<Relay> saved = Collections.emptyList();
    // ---------- Laender und gesperrte Server ----------
    private SharedPreferences choice() { return ctx.getSharedPreferences("auswahl", Context.MODE_PRIVATE); }
    Set<String> countries() { return new TreeSet<>(choice().getStringSet("laender", Collections.emptySet())); }
    /** Eigenes Land, nur auf dem Geraet gemerkt. Steht nie im Code und nie im Protokoll. */
    String home() { return choice().getString("heimat", ""); }
    private void home(String s) { if (!s.isEmpty()) choice().edit().putString("heimat", s).apply(); }
    Set<String> blocked() { return new TreeSet<>(choice().getStringSet("gesperrt", Collections.emptySet())); }
    void countries(Set<String> s) { choice().edit().putStringSet("laender", new HashSet<>(s)).apply(); Log.i(TAG, "LAENDER " + s); }
    void block(String host, boolean on) {
        Set<String> s = blocked(); if (on) s.add(host); else s.remove(host);
        choice().edit().putStringSet("gesperrt", new HashSet<>(s)).apply(); Log.i(TAG, (on ? "GESPERRT " : "ENTSPERRT ") + host);
        if (on && !busy()) { List<Relay> l = new ArrayList<>(results); l.removeIf(r -> r.host.equals(host)); results = l; }
    }
    static String land(String code) { String n = new Locale("", code).getDisplayCountry(Locale.GERMAN); return n.isEmpty() ? code.toUpperCase(Locale.ROOT) : n; }
    // ---------- Verlauf ----------
    private File log() { return new File(ctx.getFilesDir(), "verlauf.csv"); }
    synchronized List<History.Entry> history() {
        try { return History.parse(java.nio.file.Files.readAllLines(log().toPath())); } catch (IOException | java.io.UncheckedIOException e) { return new ArrayList<>(); }
    }
    private synchronized void remember(Relay r) {
        long now = System.currentTimeMillis(); List<History.Entry> l = history(); l.add(History.Entry.of(r, now)); l = History.trim(l, now);
        StringBuilder b = new StringBuilder(); for (History.Entry e : l) b.append(e.line()).append('\n');
        // Erst daneben schreiben, dann tauschen: ein Stromausfall zerstoert den Verlauf nicht
        File f = new File(ctx.getFilesDir(), "verlauf.neu");
        try { java.nio.file.Files.write(f.toPath(), b.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); if (!f.renameTo(log())) Log.w(TAG, "Verlauf nicht gespeichert"); } catch (IOException e) { Log.w(TAG, "Verlauf", e); }
    }
    private SharedPreferences prefs() { return ctx.getSharedPreferences("ergebnis", Context.MODE_PRIVATE); }
    private void save(List<Relay> l) {
        StringBuilder b = new StringBuilder(); for (Relay r : l) b.append(r.host).append('\t').append(r.city).append('\t').append(r.down).append('\t').append(r.up).append('\t').append(r.rtt).append('\t').append(r.loss).append('\t').append(r.jitter).append('\n');
        saved = l;
        savedAt = System.currentTimeMillis(); prefs().edit().putString("top", b.toString()).putLong("zeit", savedAt).apply();
    }
    private void load() {
        try {
            List<Relay> l = new ArrayList<>();
            for (String s : prefs().getString("top", "").split("\n")) { String[] t = s.split("\t"); if (t.length < 5) continue; Relay r = new Relay(); r.host = t[0]; r.city = t[1]; r.down = Double.parseDouble(t[2]); r.up = Double.parseDouble(t[3]); r.rtt = Double.parseDouble(t[4]); if (t.length > 6) { r.loss = Double.parseDouble(t[5]); r.jitter = Double.parseDouble(t[6]); } l.add(r); }
            saved = l; old();
        } catch (RuntimeException e) { Log.w(TAG, "altes Ergebnis", e); }
    }

    /** Die gemerkte Rangliste wieder anzeigen, z. B. nach einem Abbruch. */
    private void old() { if (saved.isEmpty()) return; results = Ranker.shown(saved, blocked()); savedAt = prefs().getLong("zeit", 0); }

    boolean busy() { Future<?> j = job; return j != null && !j.isDone(); }
    void notifyUi() { banner(); main.post(() -> { if (listener != null) listener.changed(); }); }
    /** Fortschritt im Balken ueber der Mullvad-App. */
    private void banner() {
        MullvadRemote m = MullvadRemote.instance; if (m == null) return;
        if (check == Check.RUNNING || dns == Check.RUNNING) return; // die Pruefung laeuft ganz in dieser App
        List<Relay> l = results;
        m.say(status, (steps > 0 ? "Schritt " + step + " von " + steps + "   ·   " : "") + (l.isEmpty() ? "" : "bisher am schnellsten: " + l.get(0).city + " mit " + Math.round(l.get(0).down) + " Mbit/s   ·   ") + "Zurück-Taste bricht ab");
    }
    private void set(Phase p, String s) { phase = p; status = s; Log.i(TAG, p + ": " + s); notifyUi(); }
    /** Waehrend das VPN wiederhergestellt wird, darf nichts dazwischenfunken. */
    private volatile boolean restoring;
    /** Der gerade eingestellte Server funktioniert. */
    private volatile boolean healthy;
    void cancel() { Future<?> j = job; MullvadRemote m = MullvadRemote.instance; if (j != null && !restoring) { if (m != null && !j.isDone()) m.aborted = true; j.cancel(true); }
        // Ein Auftrag, der nie anlief, kann seinen Zustand nicht selbst zuruecksetzen
        if (check == Check.RUNNING) check = Check.NONE; if (dns == Check.RUNNING) dns = Check.NONE; }
    void start() { start(false); }
    /** quick: nur die gemerkten Top 5 neu messen. */
    void start(boolean quick) { cancel(); job = worker.submit(() -> run(quick)); }
    void connectTo(Relay r) { cancel(); job = worker.submit(() -> { try { set(Phase.RUNNING, "Stelle " + r.city + " ein …"); steps = 0; on = null; switching = true; remote().begin(this::cancel); banner(); finish(r); } catch (InterruptedException e) { set(Phase.IDLE, "Abgebrochen"); } catch (Exception e) { fail(e); } finally { MullvadRemote m = MullvadRemote.instance; boolean gone = m != null && m.left; if (m != null) m.end(); if (!gone) back(); switching = false; } }); }

    private MullvadRemote remote() throws Exception {
        if (!MullvadRemote.installed(ctx)) throw new MullvadRemote.RemoteException("Die Mullvad-App ist auf diesem Fire TV nicht installiert.");
        for (int i = 0; i < 20 && MullvadRemote.instance == null; i++) Thread.sleep(100);
        if (MullvadRemote.instance == null) { MullvadRemote.enable(ctx); for (int i = 0; i < 60 && MullvadRemote.instance == null; i++) Thread.sleep(100); }
        if (MullvadRemote.instance == null) throw new MullvadRemote.RemoteException(MullvadRemote.whyOff(ctx));
        return MullvadRemote.instance;
    }

    private void run(boolean again) {
        long begun = SystemClock.elapsedRealtime(); ExecutorService side = Executors.newSingleThreadExecutor();
        boolean finished = false, touched = false; String before = null;
        try {
            warning = ""; results = Collections.emptyList(); savedAt = 0; on = null; spent = 0; moves = 0; baseDown = baseUp = -1; current = connected = null; step = 0; steps = 0;
            set(Phase.RUNNING, "Lade Serverliste …");
            MullvadRemote m = remote();
            List<Relay> all = Ranker.allowed(MullvadApi.relays(Hosts.API), countries(), blocked());
            if (all.isEmpty()) throw new MullvadApi.ApiException("Mit deiner Auswahl bleibt kein Server übrig. Ändere unter Mehr die Länder oder gib gesperrte Server frei.");
            List<Relay> fast = again ? Ranker.again(all, saved) : null;
            if (again && fast.isEmpty()) throw new MullvadApi.ApiException("Von den letzten Servern ist keiner mehr verfügbar. Starte bitte die normale Suche.");

            if (MullvadRemote.vpnActive(ctx)) try { before = check(4000).optString("mullvad_exit_ip_hostname", null); } catch (IOException ignored) { }
            switching = true; touched = true;
            m.begin(this::cancel); healthy = false; banner();
            List<Relay> cand; List<SpeedTest.Target> targets; boolean cached = false;
            List<Relay> quick = new ArrayList<>(), exact = new ArrayList<>();
            if (!again) {
            m.disconnect();
            set(Phase.RUNNING, "Suche nahe Server (" + all.size() + " online) …");
            try {
                JSONObject me = check(4000);
                if (!me.optBoolean("mullvad_exit_ip")) home(me.optString("country"));
                if (me.optBoolean("mullvad_exit_ip")) warning = "Dein Router läuft schon über Mullvad (" + me.optString("mullvad_exit_ip_hostname") + "). Die Werte sind dadurch zu niedrig.";
            } catch (IOException ignored) { }
            Future<List<SpeedTest.Target>> later = side.submit(this::targets); // laeuft neben der Serversuche her
            Random rnd = new Random();
            List<Relay> cities = Ranker.onePer(all, true, rnd);
            ping(cities, 2);
            List<Relay> near = Ranker.byRtt(cities);
            if (near.isEmpty()) cand = Ranker.withoutPing(all, home(), CANDIDATES, rnd);
            else {
                Set<String> keys = new HashSet<>();
                for (Relay r : near.subList(0, Math.min(CANDIDATES, near.size()))) keys.add(r.cityKey());
                List<Relay> sub = new ArrayList<>();
                for (Relay r : all) if (keys.contains(r.cityKey())) sub.add(r);
                sub = Ranker.onePer(sub, false, rnd);
                ping(sub, 3);
                cand = Ranker.candidates(sub, CANDIDATES);
            }
            for (Relay r : cand) Log.i(TAG, "CANDIDATE " + r.host + " rtt=" + r.rtt);
            try { targets = later.get(); } catch (ExecutionException e) { targets = MullvadApi.defaultTargets(); }
            keep(targets);

            steps = cand.size() + Math.min(FINAL, cand.size()) + 1; step = 1;
            set(Phase.RUNNING, "Messe ohne VPN …");
            baseDown = SpeedTest.run(targets.get(0), true, 3500);
            baseUp = SpeedTest.run(targets.get(0), false, 2800);
            Log.i(TAG, "BASE down=" + baseDown + " up=" + baseUp);

            // Runde 1: bei allen kurz den Download
            for (Relay r : cand) {
                step++; current = r;
                set(Phase.RUNNING, "Kurztest: " + r.city);
                if (use(r)) for (SpeedTest.Target t : targets) if ((r.down = SpeedTest.run(t, true, 2200)) > 0) break;
                m.go();
                Log.i(TAG, "QUICK " + r.host + " down=" + r.down);
                quick.add(r);
                results = Ranker.top(exact, quick, FINAL);
                notifyUi();
            }
            } else { cand = Collections.emptyList(); targets = kept(); cached = targets != null; if (!cached) keep(targets = targets()); Log.i(TAG, "SCHNELLPRUEFUNG " + fast.size()); }
            // Runde 2: die schnellsten genau, mit Upload und Stabilitaet
            List<Relay> fin = Ranker.lastBest(again ? fast : Ranker.fastest(quick, FINAL), on);
            steps = again ? fin.size() : cand.size() + fin.size() + 1;
            for (Relay r : fin) {
                step++; current = r;
                set(Phase.RUNNING, "Messe genau: " + r.city);
                double d = -1, u = -1; boolean ready = !Hosts.broken("messen:" + r.host) && use(r);
                for (int go = 0; ready && go < 2; go++) {
                    for (SpeedTest.Target t : targets) {
                        if (d <= 0) d = SpeedTest.run(t, true, 4000);
                        if (d > 0 && (u = SpeedTest.run(t, false, 3500)) > 0) break;
                    }
                    if (d > 0 && u > 0 || !cached) break;
                    cached = false; keep(targets = targets()); // gemerkte Messstellen gehen nicht mehr
                }
                if (d > 0 && u > 0) {
                    Thread.sleep(400); Diagnose.Ping p = Analyzer.ping(Hosts.PUBLIC_IP, 20, 0.2);
                    // Gar keine Antwort trotz Internet heisst: Ping ist gesperrt, nicht instabil
                    if (p.avg >= 0) { r.loss = p.loss; r.jitter = Math.max(0, p.jitter); }
                }
                m.go();
                quick.remove(r);
                r.down = d; r.up = u;
                if (r.ok()) remember(r);
                Log.i(TAG, "RESULT " + r.host + " down=" + r.down + " up=" + r.up + " loss=" + r.loss + " jitter=" + r.jitter);
                exact.add(r);
                results = Ranker.top(exact, quick, FINAL);
                notifyUi();
            }
            results = Ranker.rank(exact);
            current = null;
            if (results.isEmpty()) throw new MullvadApi.ApiException("Kein Server hat geantwortet. Funktioniert Mullvad, wenn du dich selbst verbindest?");
            save(again ? Ranker.keep(results, fin) : results); // vor dem Verbinden: Die Messung darf nicht mehr verloren gehen
            List<Relay> order = results;
            for (int i = 0; ; i++) try { finish(order.get(i)); break; }
            catch (MullvadApi.ApiException e) { if (i == 2 || i == order.size() - 1) throw e; Log.i(TAG, "AUSWEICHEN nach " + order.get(i).host); }
            Log.i(TAG, "DAUER gesamt=" + (SystemClock.elapsedRealtime() - begun) + " wechsel=" + spent + " anzahl=" + moves);
            finished = true;
        } catch (InterruptedException e) { old(); set(Phase.IDLE, "Suche abgebrochen"); }
        catch (Exception e) { old(); fail(e); }
        finally {
            side.shutdownNow(); on = null;
            current = null; MullvadRemote m = MullvadRemote.instance; boolean gone = m != null && m.left; Thread.interrupted();
            // Nach Abbruch oder Fehler nicht ohne VPN zuruecklassen
            if (!finished && touched && !(gone && healthy)) try {
                restoring = true; if (m != null) { m.quiet(); m.say("Stelle deinen Server wieder ein …", ""); }
                String good = before != null && !before.isEmpty() && !before.equals("null") ? before : results.isEmpty() ? null : results.get(0).host;
                if (m != null) {
                    if (good == null || !m.select(good)) m.connect();
                    Log.i(TAG, "ZURUECK auf " + good);
                    if (gone) m.goHome();
                }
            } catch (Exception e) { Log.w(TAG, "connect", e); }
            if (m != null) m.end();
            if (touched && !gone) back();
            restoring = false; switching = false;
        }
    }

    /** Server in der Mullvad-App einstellen und warten, bis der Verkehr wirklich dort herauskommt. */
    private boolean use(Relay r) throws Exception {
        MullvadRemote m = remote(); m.go();
        // Steht der Server schon in Mullvad und laeuft der Verkehr darueber, ist nichts umzustellen
        if (r.host.equals(on) && MullvadRemote.vpnActive(ctx) && through(r.host, 2500)) { healthy = true; Log.i(TAG, "SCHON DA " + r.host); return true; }
        healthy = false; on = null; long t0 = SystemClock.elapsedRealtime();
        if (!m.select(r.host)) return false;
        long t1 = SystemClock.elapsedRealtime(), end = t1 + 14000;
        // Alle 300 ms eine neue Anfrage: Eine, die noch im alten Tunnel haengt, haelt die naechste nicht auf
        ExecutorService ex = Executors.newFixedThreadPool(4); CompletionService<Boolean> done = new ExecutorCompletionService<>(ex); int open = 0;
        try {
            while (SystemClock.elapsedRealtime() < end) {
                m.go();
                if (open < 4 && MullvadRemote.vpnActive(ctx)) { open++; done.submit(() -> through(r.host, 2500)); }
                Future<Boolean> f = done.poll(300, TimeUnit.MILLISECONDS);
                if (f == null) continue;
                open--;
                try { if (f.get()) {
                    healthy = true; on = r.host; long t2 = SystemClock.elapsedRealtime(); spent += t2 - t0; moves++;
                    Log.i(TAG, "WECHSEL " + r.host + " app=" + (t1 - t0) + " tunnel=" + (t2 - t1)); return true;
                } } catch (ExecutionException ignored) { }
                Thread.sleep(60);
            }
        } finally { ex.shutdownNow(); }
        Log.i(TAG, "keine Verbindung ueber " + r.host);
        return false;
    }
    /** Zuletzt in dieser Suche eingestellter und gepruefter Server. */
    private volatile String on; private long spent; private int moves;
    private static boolean through(String host, int timeout) {
        try { JSONObject me = check(timeout); return me.optBoolean("mullvad_exit_ip") && host.equals(me.optString("mullvad_exit_ip_hostname")); } catch (IOException e) { return false; }
    }
    /** Naechste Messstellen fuer einen Tag merken, damit die Schnellpruefung sie nicht neu suchen muss. */
    private void keep(List<SpeedTest.Target> l) {
        StringBuilder b = new StringBuilder(); for (SpeedTest.Target t : l) b.append(t.name.replace('\t', ' ').replace('\n', ' ')).append('\t').append(t.dl).append('\t').append(t.ul).append('\t').append(t.ping).append('\n');
        ctx.getSharedPreferences("ziele", Context.MODE_PRIVATE).edit().putString("l", b.toString()).putLong("t", System.currentTimeMillis()).apply();
    }
    private List<SpeedTest.Target> kept() {
        SharedPreferences p = ctx.getSharedPreferences("ziele", Context.MODE_PRIVATE); long age = System.currentTimeMillis() - p.getLong("t", 0); if (age < 0 || age > 86_400_000L) return null;
        List<SpeedTest.Target> l = new ArrayList<>();
        for (String s : p.getString("l", "").split("\n")) { String[] x = s.split("\t"); if (x.length != 4) continue; SpeedTest.Target t = new SpeedTest.Target(); t.name = x[0]; t.dl = x[1]; t.ul = x[2]; t.ping = x[3]; l.add(t); }
        return l.isEmpty() ? null : l;
    }
    private void finish(Relay r) throws Exception {
        if (Hosts.broken("verbinden:" + r.host) || !use(r)) throw new MullvadApi.ApiException("Mullvad hat sich nicht mit " + r.host + " verbunden. Prüfe die Mullvad-App.");
        connected = r;
        Log.i(TAG, "CONNECTED " + r.host);
        set(Phase.CONNECTED, "Verbunden mit " + r.city);
    }
    private void fail(Exception e) {
        Log.w(TAG, "Fehler", e);
        connected = null;
        set(Phase.ERROR, e instanceof MullvadApi.ApiException || e instanceof MullvadRemote.RemoteException ? e.getMessage()
            : e instanceof IOException ? "Keine Internetverbindung. Prüfe das WLAN." : "Unerwarteter Fehler: " + e);
    }
    /** Holt diese App wieder nach vorn. */
    private void back() {
        Context c = MullvadRemote.instance != null ? MullvadRemote.instance : ctx;
        c.startActivity(new Intent(ctx, MainActivity.class).putExtra("eigen", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
    }
    private static JSONObject check(int timeout) throws IOException {
        try { return new JSONObject(MullvadApi.http(Hosts.CHECK, timeout)); } catch (org.json.JSONException e) { throw new IOException(e); }
    }

    private List<SpeedTest.Target> targets() throws InterruptedException {
        List<SpeedTest.Target> l;
        try { l = MullvadApi.targets(Hosts.SPEED_LIST); } catch (Exception e) { return MullvadApi.defaultTargets(); }
        final Map<SpeedTest.Target, Double> ms = new ConcurrentHashMap<>();
        List<Callable<Void>> jobs = new ArrayList<>();
        for (SpeedTest.Target t : l) jobs.add(() -> { double d = SpeedTest.latency(t, 2500); if (d >= 0) ms.put(t, d); return null; });
        parallel(jobs, 8);
        List<SpeedTest.Target> out = new ArrayList<>(ms.keySet());
        out.sort(Comparator.comparingDouble(ms::get));
        return out.isEmpty() ? MullvadApi.defaultTargets() : out.subList(0, Math.min(3, out.size()));
    }
    private void ping(List<Relay> l, int count) throws InterruptedException {
        List<Callable<Void>> jobs = new ArrayList<>();
        for (Relay r : l) jobs.add(() -> { r.rtt = pingOne(r.ip, count); return null; });
        parallel(jobs, 16);
    }
    private static void parallel(List<Callable<Void>> jobs, int n) throws InterruptedException {
        ExecutorService ex = Executors.newFixedThreadPool(n);
        try { ex.invokeAll(jobs, 40, TimeUnit.SECONDS); } finally { ex.shutdownNow(); }
    }
    private static final Pattern RTT = Pattern.compile("= ([\\d.]+)/([\\d.]+)/");
    private static double pingOne(String ip, int count) {
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/ping", "-c", "" + count, "-i", "0.3", "-W", "1", "-w", "3", ip).redirectErrorStream(true).start();
            BufferedReader b = new BufferedReader(new InputStreamReader(p.getInputStream()));
            double v = -1;
            for (String s; (s = b.readLine()) != null; ) { Matcher m = RTT.matcher(s); if (m.find()) v = Double.parseDouble(m.group(1)); }
            return v;
        } catch (IOException e) { return -1; } finally { if (p != null) p.destroy(); }
    }
}
