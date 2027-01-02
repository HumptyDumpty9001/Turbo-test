package app.vpnturbo;
import java.util.*;
public class LogicTest {
    static void ok(boolean b, String m) { if (!b) throw new AssertionError(m); System.out.println("ok  " + m); }
    static Relay r(String cc, String city, String prov, int g, double rtt) { Relay r = new Relay(); r.countryCode = cc; r.country = cc.equals("nl") ? "Netherlands" : cc; r.city = city; r.provider = prov; r.gbps = g; r.rtt = rtt; r.host = cc + "-" + city + "-" + prov; return r; }
    static Diagnose.Ping pg(double loss, double avg, double j) { Diagnose.Ping p = new Diagnose.Ping(); p.loss = loss; p.avg = avg; p.jitter = j; p.max = avg * 2; return p; }
    static Diagnose.Input base() { Diagnose.Input i = new Diagnose.Input(); i.wifi = i.vpn = true; i.rssi = -50; i.mhz = 5180; i.router = pg(0, 4, 2); i.plain = pg(0, 12, 2); i.plainLoad = pg(0, 30, 5); i.mullvad = pg(0, 9, 2); i.viaVpn = pg(0, 14, 2); i.vpnLoad = pg(0, 40, 5); i.plainDown = 250; i.vpnDown = 200; i.dnsMs = 30; i.memFree = 35; i.diskFreeMb = 3000; return i; }
    static void erst(Diagnose.Input i, int level, String teil) { Diagnose.Finding f = Diagnose.check(i).get(0); ok(f.level == level && f.title.contains(teil), "Analyse: " + f.title); }
    static Diagnose.Sample sm(int k) { Diagnose.Sample s = new Diagnose.Sample(); s.time = k * 5000L; s.rssi = -50; s.vpn = s.wifi = true; s.mRtt = 10; s.nRtt = 15; s.memFree = 30; return s; }
    static void analyse() {
        // Ruckel-Analyse: jede Ursache muss erkannt werden
        erst(base(), 0, "in Ordnung");
        Diagnose.Input i = base(); i.rssi = -80; i.plainDown = 9; i.vpnDown = 8; erst(i, 2, "WLAN"); ok(Diagnose.check(i).stream().filter(f -> f.level == 2).count() == 1, "schwaches WLAN wird nicht zugleich dem Internet angelastet");
        i = base(); i.router = pg(8, 5, 6); erst(i, 2, "WLAN");
        i = base(); i.plainDown = 12; i.vpnDown = 11; erst(i, 2, "Internet ist gerade zu langsam");
        i = base(); i.plain = pg(6, 12, 2); i.viaVpn = pg(6, 14, 2); erst(i, 2, "Internetleitung verliert");
        i = base(); i.vpnDown = 10; erst(i, 2, "Mullvad-Server bremst");
        i = base(); i.mullvad = pg(12, 9, 3); erst(i, 2, "Mullvad-Server bremst");
        i = base(); i.viaVpn = pg(8, 20, 3); erst(i, 2, "hinter Mullvad");
        // So misst die App bei aktivem VPN: ohne jeden Wert am VPN vorbei
        i = base(); i.plain = i.plainLoad = null; i.plainDown = -1; erst(i, 0, "in Ordnung"); ok(Diagnose.check(i).size() == 1, "nur mit VPN gemessen: keine falschen Hinweise");
        i.vpnDown = 10; erst(i, 2, "Mullvad-Server oder deine Leitung"); ok(!Diagnose.check(i).get(0).text.contains("ohne VPN"), "behauptet nichts, was nicht gemessen wurde");
        i.router = pg(100, -1, -1); erst(i, 2, "Mullvad-Server oder deine Leitung"); i.rssi = -80; erst(i, 2, "WLAN"); ok(Diagnose.check(i).stream().filter(f -> f.level == 2).count() == 1, "schwaches WLAN wird nicht Mullvad angelastet");
        i = base(); i.plain = i.plainLoad = null; i.plainDown = -1; i.mullvad = pg(12, 9, 3); erst(i, 2, "Mullvad-Server oder deine Leitung"); i.mullvad = pg(0, 9, 2); i.viaVpn = pg(8, 20, 3); erst(i, 2, "hinter Mullvad");
        i = base(); i.thermal = 3; erst(i, 2, "zu heiß");
        i = base(); i.memFree = 5; erst(i, 2, "Arbeitsspeicher");
        i = base(); i.router = pg(100, -1, -1); i.router.avg = -1; erst(i, 0, "in Ordnung");
        i = base(); i.mhz = 2437; i.vpnLoad = pg(0, 400, 9); List<Diagnose.Finding> fs = Diagnose.check(i); ok(fs.size() == 3 && fs.get(0).level == 0, "Hinweise machen kein Problem daraus");
        Diagnose.Ping pp = Diagnose.Ping.parse("64 bytes from 1.1.1.1: icmp_seq=1 ttl=57 time=10.0 ms\n64 bytes: icmp_seq=2 ttl=57 time=14.0 ms\n4 packets transmitted", 4); ok(pp.loss == 50 && pp.avg == 12 && pp.jitter == 4, "Ping lesen");
        java.util.function.LongFunction<String> clk = z -> "" + z / 60000;
        List<Diagnose.Sample> w = new ArrayList<>(); for (int k = 0; k < 100; k++) w.add(sm(k)); ok(Diagnose.watch(w, clk).get(0).title.equals("Keine Störung in 8 Minuten"), "Mitschrift ohne Stoerung");
        for (int k : new int[]{20, 21, 50}) { w.get(k).rssi = -79; w.get(k).nLoss = 100; w.get(k).mLoss = 75; } w.get(70).vpn = false; w.get(70).nLoss = 0;
        fs = Diagnose.watch(w, clk); ok(fs.get(0).title.contains("WLAN") && fs.get(0).text.startsWith("3 Störungen"), "Mitschrift: " + fs.get(0).title + " / " + fs.get(1).text);
        moment();
        w.clear(); for (int k = 0; k < 40; k++) { w.add(sm(k)); if (k > 9 && k < 14) w.get(k).nLoss = 75; } ok(Diagnose.watch(w, clk).get(0).title.contains("hinter"), "Mitschrift: hinter Mullvad");
        ok(Diagnose.Sample.of(w.get(12).line()).nLoss == 75 && Diagnose.Sample.of("kaputt;1") == null, "Mitschrift lesen und schreiben");
    }
    static void mo(List<Diagnose.Sample> w, long now, String title, String was) { List<Diagnose.Finding> f = Diagnose.moment(w, now, t -> "" + t / 1000); ok(f.get(0).title.contains(title), "Moment: " + was + " -> " + f.get(0).title); }
    static void moment() {
        List<Diagnose.Sample> w = new ArrayList<>(); for (int k = 0; k < 200; k++) w.add(sm(k)); long now = 199 * 5000L + 1000;
        mo(w, now, "Streaming-Dienst", "alles in Ordnung");
        for (int k = 20; k < 30; k++) { w.get(k).nLoss = 75; w.get(k).rssi = -80; } mo(w, now, "Streaming-Dienst", "WLAN-Stoerung vor ueber 5 Minuten zaehlt nicht"); mo(w, 31 * 5000L, "WLAN", "dieselbe Stoerung direkt danach");
        w.get(190).mLoss = 75; mo(w, now, "Mullvad-Server oder Leitung", "Aussetzer im Fenster");
        for (int k = 100; k < 200; k++) w.get(k).memFree = 5; mo(w, now, "Mullvad-Server oder Leitung", "wenig Speicher verdeckt die Netzstoerung nicht"); ok(Diagnose.moment(w, now, t -> "").size() == 2, "Moment: Speicher bleibt als Hinweis");
        w.get(190).mLoss = 0; mo(w, now, "Fire TV", "nur Speicher"); for (int k = 100; k < 200; k++) w.get(k).memFree = 30;
        w.get(195).nLoss = 100; mo(w, now, "hinter Mullvad", "Strecke dahinter"); w.get(195).nLoss = 0; w.get(150).vpn = false; mo(w, now, "getrennt", "VPN weg"); w.get(150).vpn = true;
        mo(w, now + 3600_000L, "zu wenig", "alte Aufzeichnung"); mo(new ArrayList<>(), now, "zu wenig", "leer"); mo(w.subList(0, 2), 9000, "zu wenig", "gerade gestartet");
        Diagnose.Input i = base(); i.plain = i.plainLoad = null; i.plainDown = -1; ok(Diagnose.check(i).get(0).text.contains("sehr wahrscheinlich am Streaming-Dienst"), "Jetzt pruefen nennt den Dienst");
        i.rssi = -70; ok(Diagnose.check(i).get(0).text.contains("Hinweise unten"), "mit Hinweis vorsichtiger"); i.vpnDown = -1; ok(Diagnose.check(i).get(0).title.contains("unvollständig"), "ohne Tempowert kein Schluss auf den Dienst");
    }
    static DnsTest.Server ds(String n, double ms, double weg, int aus) { DnsTest.Server s = new DnsTest.Server(n, "x", 1); s.median = ms; s.reach = weg; s.sent = 100; s.failed = aus; if (ms >= 0) s.times.add(ms); return s; }
    static String best(DnsTest.Server... s) { DnsTest.Result r = DnsTest.choose(Arrays.asList(s), new DnsTest.Result()); return r.best == null ? "keiner" : r.best.name + (r.worth() ? "!" : ""); }
    static void dns() throws Exception {
        ok(best(ds("M", 20, 30, 0), ds("C", 12, 28, 0)).equals("M"), "DNS: kleiner Vorsprung reicht nicht"); ok(best(ds("M", 60, 30, 0), ds("C", 12, 30, 0)).equals("C!"), "DNS: klarer Vorsprung");
        ok(best(ds("M", 20, 20, 0), ds("C", 5, 90, 0)).equals("M"), "DNS: schneller, aber weit entfernte Streaming-Server"); ok(best(ds("M", -1, -1, 100), ds("C", 5, 9, 0)).equals("C!"), "DNS: Standard tot"); ok(best(ds("M", -1, -1, 100), ds("C", -1, -1, 100)).equals("keiner"), "DNS: alle tot");
        DnsTest.Result q = DnsTest.choose(Arrays.asList(ds("M", 60, 30, 0), ds("C", 12, 30, 0), ds("A", 13, 30, 31), ds("G", 30, 30, 0)), new DnsTest.Result()); ok(q.reserve.name.equals("G"), "DNS: Reserve ohne Ausfaelle");
        ok(DnsTest.choose(Arrays.asList(ds("M", 60, 30, 0), ds("C", 12, 30, 0)), new DnsTest.Result()).reserve == null && DnsTest.choose(Arrays.asList(ds("M", 9, 9, 0), ds("C", 12, 30, 0)), new DnsTest.Result()).reserve == null, "DNS: keine Reserve, wenn keine noetig oder da ist");
        String[][] h = {{"Mullvad", "127.0.0.1", "5300"}, {"Cloudflare", "127.0.0.1", "5301"}, {"Google", "127.0.0.1", "5302"}, {"Quad9", "127.0.0.1", "5303"}, {"AdGuard", "127.0.0.1", "5304"}}; String[] frei = {"127.0.0.1", "5399"}; long t = System.nanoTime();
        DnsTest.Result r = DnsTest.run(h, frei, 8080, (s, of, x) -> { }); double sek = (System.nanoTime() - t) / 1e9;
        long t3 = System.nanoTime(); DnsTest.run(Arrays.copyOf(h, 3), frei, 8080, (s, of, x) -> { }); double kurz = (System.nanoTime() - t3) / 1e9; ok(kurz < 5, "DNS: ohne Ausfaelle zuegig: " + Math.round(kurz * 10) / 10.0 + " s"); ok(r.best.name.equals("Cloudflare") && r.worth() && !r.redirected && r.best.reach >= 0, "DNS: echter Durchlauf in " + Math.round(sek) + " s"); ok(Math.abs(r.standard.median - 60) < 12 && r.standard.loss() == 0, "DNS: Antwortzeit stimmt: " + r.standard.median);
        for (DnsTest.Server s : r.ranked) if (s.name.equals("Quad9")) ok(!s.ok() && s.sent == DnsTest.DEAD, "DNS: toter Server haelt nicht auf"); else if (s.name.equals("AdGuard")) ok(s.loss() > 20 && s.loss() < 50, "DNS: Ausfaelle gezaehlt: " + Math.round(s.loss()) + " %");
        ok(DnsTest.run(new String[][]{h[0]}, new String[]{"127.0.0.1", "5301"}, 8080, (s, of, x) -> { }).redirected, "DNS: Umleitung erkannt");
        Random z = new Random(5); int hang = 0; for (int i = 0; i < 20000; i++) { byte[] b = new byte[12 + z.nextInt(80)]; z.nextBytes(b); b[3] = 0; b[4] = 0; b[6] = 0; try { DnsTest.parse(b, b.length); } catch (java.io.IOException e) { hang++; } } ok(hang > 0, "DNS: kaputte Antworten stuerzen nicht ab");
        Thread th = new Thread(() -> { try { DnsTest.run(h, frei, 8080, (s, of, x) -> { }); } catch (InterruptedException e) { ab = true; } }); th.start(); Thread.sleep(300); th.interrupt(); th.join(4000); ok(ab, "DNS: Abbruch");
    }
    static volatile boolean ab;
    static void neu(List<Relay> echt) {
        Relay s = r("a","s","p",1,1), t = r("b","t","p",1,1); s.down = 100; s.up = 50; s.loss = 20; s.jitter = 40; t.down = 85; t.up = 45; t.loss = 0; t.jitter = 1;
        ok(Ranker.rank(Arrays.asList(s, t)).get(0) == t && Ranker.stabilityText(s).equals("schlecht") && Ranker.stabilityText(t).equals("gut"), "stabiler Server schlaegt schnelleren mit Aussetzern");
        s.loss = 100; s.jitter = 900; ok(Ranker.stability(s) == 0.5, "Abzug ist begrenzt"); s.loss = -1; ok(Ranker.stability(s) == 1 && Ranker.stabilityText(s).equals("–"), "Ping gesperrt gibt keinen Abzug");
        Set<String> nl = new HashSet<>(Arrays.asList("nl")), none = new HashSet<>();
        ok(Ranker.allowed(echt, nl, none).size() == 2 && Ranker.allowed(echt, none, none).size() == echt.size(), "Laenderauswahl");
        ok(Ranker.allowed(echt, nl, new HashSet<>(Arrays.asList("nl-ams-wg-001"))).get(0).host.equals("nl-ams-wg-101"), "gesperrter Server fehlt");
        Relay g = new Relay(), w = new Relay(); g.host = "sk-bts-wg-001"; g.rtt = 7; w.host = "gibt-es-nicht"; List<Relay> z = Ranker.again(echt, Arrays.asList(w, g)); ok(z.size() == 1 && z.get(0).rtt == 7 && z.get(0).countryCode.equals("sk"), "Schnellpruefung nimmt nur noch vorhandene Server");
        List<Relay> five = new ArrayList<>(); for (String n : "a b c d".split(" ")) { Relay q = new Relay(); q.host = n; five.add(q); }
        java.util.function.Function<List<Relay>, String> hs = q -> { StringBuilder b = new StringBuilder(); for (Relay e : q) b.append(e.host); return b.toString(); };
        ok(hs.apply(Ranker.lastBest(five, null)).equals("dcba") && hs.apply(Ranker.lastBest(five, "b")).equals("bdca") && hs.apply(Ranker.lastBest(five, "a")).equals("dcba") && hs.apply(Ranker.lastBest(five.subList(0, 1), "a")).equals("a"), "Reihenfolge: bester zuletzt, verbundener zuerst");
        Relay gut = new Relay(), aus = new Relay(); gut.host = "gut"; gut.down = gut.up = 5; aus.host = "aus"; List<Relay> merk = Ranker.keep(Arrays.asList(gut), Arrays.asList(aus, gut));
        ok(hs.apply(merk).equals("gutaus") && hs.apply(Ranker.shown(merk, none)).equals("gut") && Ranker.shown(merk, new HashSet<>(Arrays.asList("gut"))).isEmpty(), "ausgefallener Server bleibt gemerkt, wird aber nicht angezeigt");
        TimeZone utc = TimeZone.getTimeZone("UTC"); long now = 100 * History.DAY + 23 * 3600_000L; List<String> zeilen = new ArrayList<>(Arrays.asList("kaputt", "", "x\ty\tz"));
        for (int d = 0; d < 80; d++) { Relay q = r("nl","Amsterdam","p",1,5); q.down = d % 2 == 0 ? 100 : 60; q.up = 20; q.loss = 0; q.jitter = 1; zeilen.add(History.Entry.of(q, now - (79 - d) * History.DAY - (d % 2 == 0 ? 11 : 1) * 3600_000L).line()); }
        List<History.Entry> h = History.trim(History.parse(zeilen), now); ok(h.size() == 60, "Verlauf: kaputte und alte Zeilen fallen weg");
        List<History.Sum> u = History.sums(h, now, utc); ok(u.size() == 1 && u.get(0).count == 30 && Math.abs(u.get(0).relay.down - 80) < 0.01 && Math.abs(u.get(0).evening - 60) < 0.01, "Verlauf: Mittelwert und Abendwert");
        List<History.Entry> viele = new ArrayList<>(); for (int d = 0; d < 2000; d++) viele.add(h.get(59)); ok(History.trim(viele, now).size() == History.MAX && History.sums(new ArrayList<>(), now, utc).isEmpty(), "Verlauf waechst nicht unbegrenzt");
    }
    public static void main(String[] a) throws Exception {
        String B = a[0];
        List<Relay> l = MullvadApi.relays(B);
        ok(l.size() == 7, "nur aktive Server aus echter Liste: " + l.size());
        ok(l.stream().noneMatch(x -> x.host.equals("se-mma-wg-101")), "Offline-Server fehlt");
        List<Relay> p = Arrays.asList(r("nl","W","m",20,3), r("nl","W","d",10,2), r("nl","W","x",10,4), r("sk","B","d",10,5), r("us","N","d",10,-1));
        List<Relay> c = Ranker.candidates(p, 6);
        ok(c.size() == 3 && c.get(0).rtt == 2 && c.get(2).city.equals("B"), "hoechstens zwei je Stadt, ohne Unerreichbare");
        ok(Ranker.withoutPing(p, "Netherlands", 3, new Random(1)).get(0).countryCode.equals("nl"), "ohne Ping: eigenes Land zuerst");
        ok(Ranker.withoutPing(l, "", 3, new Random(1)).size() == 3, "ohne Ping und ohne bekanntes Land: trotzdem Server");
        Relay x = r("a","a","a",1,1), y = r("b","b","b",1,1), z = r("c","c","c",1,1); x.down = 100; x.up = 50; y.down = 150; y.up = 40; z.down = 10; 
        List<Relay> k = Ranker.rank(Arrays.asList(x, y, z)); ok(k.size() == 2 && k.get(0) == y, "Rangliste");
        List<Relay> q = new ArrayList<>(); for (int i = 1; i <= 8; i++) { Relay e = r("q","q" + i,"q",1,i); e.down = i == 3 ? -1 : i * 10; q.add(e); }
        ok(Ranker.fastest(q, 5).size() == 5 && Ranker.fastest(q, 5).get(0).down == 80, "Kurztest: 5 schnellste");
        ok(Ranker.top(Arrays.asList(x), q, 5).size() == 5 && Ranker.top(Arrays.asList(x), q, 5).get(0) == x, "Anzeige: Top 5, genaue Werte zuerst");
        neu(l); dns();
        analyse();
        SpeedTest.Target t = new SpeedTest.Target(); t.dl = a[1] + "/garbage.php"; t.ul = a[1] + "/empty.php"; t.ping = a[1] + "/empty.php";
        ok(SpeedTest.latency(t, 1000) >= 0, "Latenz");
        for (String art : new String[]{"laenge", "stueck", "ende", "weiter"}) ok(Net.text(B + "/art/" + art, 2000).equals("Grüße".repeat(3000)), "HTTP-Antwort: " + art);
        try { Net.text(B + "/gibtsnicht", 2000); ok(false, "404"); } catch (MullvadApi.ApiException e) { ok(true, "404 wird gemeldet"); }
        double lim = Double.parseDouble(a[2]), dn = SpeedTest.run(t, true, 3500), up = SpeedTest.run(t, false, 2800);
        System.out.printf("    gedrosselt auf %.0f: down %.1f up %.1f%n", lim, dn, up);
        ok(Math.abs(dn - lim) / lim < 0.15 && Math.abs(up - lim) / lim < 0.2, "Messung stimmt mit bekannter Leitung");
        SpeedTest.Target bad = new SpeedTest.Target(); bad.dl = bad.ul = bad.ping = "http://127.0.0.1:9/x";
        ok(SpeedTest.run(bad, true, 3500) < 0 && SpeedTest.latency(bad, 500) < 0, "tote Gegenstelle");
        System.exit(0);
    }
}
