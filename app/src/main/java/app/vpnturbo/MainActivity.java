package app.vpnturbo;
import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.util.*;

/** Oberflaeche fuer den Fernseher, komplett mit dem Steuerkreuz bedienbar. */
public class MainActivity extends Activity implements Engine.Listener {
    static final int YELLOW = 0xFFFFCD2E, TEXT = 0xFFF2F6FA, SOFT = 0xFFB4C5D6, CARD = 0xFF1B3853, GREEN = 0xFF5FD08A, RED = 0xFFFF9C8F, DARK = 0xFF0F2236;
    private Engine engine;
    private LinearLayout root, list;
    private TextView title, sub, base, warn;
    private ProgressBar bar;
    private Button again, quick, more, update;
    private int screen; // 0 = Server, 1 = Analyse-Menue, 2 = Pruefung, 3 = Mitschrift, 4 = Mehr, 5 = Verlauf, 6 = ein Server, 7 = Laender, 8 = gesperrte Server, 9 = DNS-Vergleich

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        engine = Engine.get(this);
        own = b == null && getIntent().getBooleanExtra("eigen", false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new LinearLayout(this);
        root.setPadding(dp(48), dp(27), dp(48), dp(27));
        root.setBackgroundColor(DARK);
        setContentView(root);
        if (Watch.running) showWatch(); else showMain();
        new Thread(() -> { Updater.check(this); engine.notifyUi(); }).start();
    }
    private boolean own, opened = true;
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); own = i.getBooleanExtra("eigen", false); }
    @Override protected void onStart() { super.onStart(); engine.listener = this; }
    @Override protected void onResume() {
        super.onResume();
        boolean user = opened && !own;
        opened = own = false; if (!engine.busy()) engine.switching = false;
        // Gesucht wird nur auf Knopfdruck
        if (user && !engine.busy() && Watch.running) showWatch();
        changed();
    }
    @Override protected void onStop() {
        super.onStop();
        opened = true;
        if (engine.listener == this) engine.listener = null;
        if (engine.busy() && !engine.switching) engine.cancel(); // Nutzer hat die App verlassen
    }

    // ---------- Messung und Ergebnis ----------
    /** Schnellpruefung gedrueckt, bevor es ein Ergebnis gibt: erklaeren statt den Knopf verstecken. */
    private boolean needFull;
    private void showMain() {
        needFull = false;
        screen = 0; root.removeAllViews(); root.setOrientation(LinearLayout.VERTICAL); root.setGravity(Gravity.TOP);
        title = text("", 32, TEXT, true); root.addView(title);
        sub = text("", 18, SOFT, false); root.addView(gap(sub, 2));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(YELLOW));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(8)); bp.topMargin = dp(8); root.addView(bar, bp);
        list = col(); LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1); lp.topMargin = dp(10); root.addView(list, lp);
        warn = text("", 15, RED, false); root.addView(warn);
        LinearLayout foot = new LinearLayout(this); foot.setGravity(Gravity.CENTER_VERTICAL);
        again = button(""); again.setOnClickListener(v -> { if (engine.busy()) engine.cancel(); else engine.start(); });
        quick = button("Schnellprüfung"); quick.setOnClickListener(v -> {
            again.requestFocus();
            if (!engine.saved.isEmpty()) { engine.start(true); return; }
            needFull = true; android.util.Log.i(Engine.TAG, "SCHNELLPRUEFUNG ohne Messwerte"); changed();
        });
        more = button("Mehr"); more.setOnClickListener(v -> showMore());
        update = button("Nach Update suchen"); update.setOnClickListener(v -> {
            if (Updater.code == 0) { new Thread(() -> Updater.ask(this)).start(); return; }
            if (Updater.state.startsWith("Lade")) return; // laeuft schon
            Updater.state = "Lade Update …"; changed();
            new Thread(() -> { try { Updater.install(this); Updater.state = ""; } catch (Exception e) { android.util.Log.w(Engine.TAG, "update", e); Updater.state = "Das Update konnte nicht geladen werden."; } engine.notifyUi(); }).start();
        });
        for (Button b : new Button[]{again, quick, more, update}) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48)); p.rightMargin = dp(12); foot.addView(b, p); }
        base = text("", 16, SOFT, false); base.setGravity(Gravity.END); foot.addView(base, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2); fp.topMargin = dp(8); root.addView(foot, fp);
        again.post(again::requestFocus);
        changed();
    }
    // ---------- Mehr: Verlauf, Laender, gesperrte Server ----------
    private void showMore() {
        if (engine.busy()) engine.cancel();
        frame(4, "Mehr", "");
        int c = engine.countries().size(), b = engine.blocked().size();
        Button a = choice("Warum ruckelt es?", "", v -> showMenu());
        choice("Verlauf", "", v -> showHistory());
        choice("Länder wählen" + (c > 0 ? "  (" + c + ")" : ""), "", v -> showCountries());
        choice("Gesperrte Server" + (b > 0 ? "  (" + b + ")" : ""), "", v -> showBlocked());
        choice("DNS vergleichen", "", v -> { screen = 9; engine.dnsTest(); });
        choice("Zurück", "", v -> showMain());
        a.post(a::requestFocus);
    }
    private void drawDns() {
        Engine.Check c = engine.dns;
        if (c == Engine.Check.NONE && !engine.busy()) { showMore(); return; }
        if (c == Engine.Check.RUNNING || c == Engine.Check.NONE) {
            frame(9, "Vergleiche DNS-Server …", engine.checkText);
            ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); p.setProgressTintList(android.content.res.ColorStateList.valueOf(YELLOW)); p.setMax(Math.max(1, engine.checkSteps)); p.setProgress(engine.checkStep);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(8)); bp.topMargin = dp(20); root.addView(p, bp);
            root.addView(gap(text("Mullvad bleibt verbunden. Die Zurück-Taste bricht ab.", 16, SOFT, false), 20)); return;
        }
        if (c == Engine.Check.ERROR) { frame(9, "Das hat nicht geklappt", engine.checkText); dnsButtons(); return; }
        DnsTest.Result r = engine.dnsResult; int live = 0; for (DnsTest.Server s : r.ranked) if (s.ok()) live++;
        boolean only = r.standard.ok() && live == 1;
        String head = r.best == null ? "Kein DNS-Server hat geantwortet" : r.redirected || only ? "Kein Vergleich möglich" : r.worth() ? r.best.name + " ist gerade am besten" : "Bleib beim Standard-DNS von Mullvad";
        String say = r.best == null ? "Prüfe die Verbindung und versuche es noch einmal."
            : r.redirected ? "Dein VPN leitet alle DNS-Anfragen zum selben Server um. Bleib beim Standard."
            : only ? "Nur der DNS von Mullvad ist erreichbar, die anderen sind im VPN gesperrt. Bleib beim Standard."
            : r.worth() ? "So stellst du ihn ein: Mullvad-App, Einstellungen, VPN-Einstellungen, eigener DNS-Server: " + r.best.ip + (r.reserve != null ? ", als Reserve dazu " + r.reserve.ip : "") + ". Dieser Anbieter sieht dann, welche Seiten abgefragt werden."
            : "Kein anderer ist spürbar besser.";
        frame(9, head, say); ((TextView) root.getChildAt(0)).setTextColor(r.best == null ? RED : r.redirected || only ? TEXT : GREEN);
        String[] t = {"DNS-Server", "Antwortzeit", "Weg zum Stream", "Ausfälle"}; float[] w = {4, 1.6f, 1.8f, 1.3f};
        LinearLayout h = line(CARD, false); h.setBackground(null); for (int i = 0; i < t.length; i++) add(h, text(t[i], 14, SOFT, false), w[i]); root.addView(h); ((LinearLayout.LayoutParams) h.getLayoutParams()).topMargin = dp(8);
        for (DnsTest.Server s : r.ranked) {
            LinearLayout z = line(CARD, false); z.setBackground(shape(s == r.best && !r.redirected ? 0xFF1F5340 : CARD, 0)); int f = s.ok() ? TEXT : SOFT;
            add(z, text(s.name + "  (" + s.ip + ")", 18, f, true), w[0]); add(z, text(s.ok() ? num(s.median) + " ms" : "keine Antwort", s.ok() ? 18 : 15, f, true), w[1]); add(z, text(s.reach >= 0 ? num(s.reach) + " ms" : "–", 18, f, true), w[2]); add(z, text(s.ok() ? Math.round(s.loss()) + " %" : "–", 17, SOFT, false), w[3]); root.addView(z);
        }
        root.addView(gap(text("Der DNS beeinflusst vor allem, wie schnell Streams starten. Gegen Ruckeln mitten im Film hilft ein Wechsel selten.", 15, SOFT, false), 8));
        dnsButtons();
    }
    private void dnsButtons() {
        root.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1)); LinearLayout f = new LinearLayout(this); Button a = button("Noch einmal vergleichen"), z = button("Zurück");
        a.setOnClickListener(v -> engine.dnsTest()); z.setOnClickListener(v -> showMore());
        for (Button b : new Button[]{a, z}) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48)); p.rightMargin = dp(12); f.addView(b, p); } root.addView(f); a.post(a::requestFocus);
    }
    private LinearLayout scroll() {
        ScrollView s = new ScrollView(this); LinearLayout l = col(); s.addView(l); s.setFocusable(false);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, 1); p.topMargin = dp(14); root.addView(s, p); return l;
    }
    private Button back(View.OnClickListener l) {
        Button z = button("Zurück"); z.setOnClickListener(l); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48)); p.topMargin = dp(8); root.addView(z, p); return z;
    }
    private void showHistory() {
        List<History.Sum> l = History.sums(engine.history(), System.currentTimeMillis(), TimeZone.getDefault());
        frame(5, "Verlauf", l.isEmpty() ? "Noch keine Messungen. Nach der ersten Suche siehst du hier, welche Server auf Dauer gut sind." : "Durchschnitt der letzten 30 Tage in Mbit/s. OK auf einen Server: einstellen oder sperren.");
        String[] t = {"Server", "Download", "ab 18 Uhr", "Upload", "Stabilität", "Messungen"}; float[] w = {4.2f, 1.4f, 1.4f, 1.3f, 1.4f, 1.4f};
        LinearLayout rows = scroll(); if (!l.isEmpty()) { LinearLayout h = line(CARD, false); h.setBackground(null); for (int i = 0; i < t.length; i++) add(h, text(t[i], 14, SOFT, false), w[i]); rows.addView(h); }
        Set<String> no = engine.blocked(); View first = null;
        for (History.Sum s : l) {
            Relay r = s.relay; LinearLayout z = line(CARD, true); int c = no.contains(r.host) ? SOFT : TEXT;
            add(z, text(r.city + "  (" + r.host + ")" + (no.contains(r.host) ? "  gesperrt" : ""), 17, c, true), w[0]); add(z, text(num(r.down), 18, c, true), w[1]); add(z, text(s.evening >= 0 ? num(s.evening) : "–", 18, c, true), w[2]);
            add(z, text(num(r.up), 18, c, true), w[3]); add(z, text(Ranker.stabilityText(r), 17, SOFT, false), w[4]); add(z, text("" + s.count, 17, SOFT, false), w[5]);
            z.setOnClickListener(v -> showServer(r, true)); rows.addView(z); if (first == null) first = z;
        }
        Button b = back(v -> showMore()); View f = first == null ? b : first; f.post(f::requestFocus);
        android.util.Log.i(Engine.TAG, "VERLAUF server=" + l.size() + (l.isEmpty() ? "" : " bester=" + l.get(0).relay.host + " messungen=" + l.get(0).count));
    }
    private boolean fromHistory;
    private void showServer(Relay r, boolean history) {
        if (engine.busy()) return;
        fromHistory = history; boolean no = engine.blocked().contains(r.host);
        frame(6, r.city, r.host + (r.loss >= 0 ? "   ·   Paketverlust " + num(r.loss) + " %   ·   Schwankung " + num(r.jitter) + " ms" : ""));
        Button a = choice("In Mullvad einstellen", "", v -> { showMain(); engine.connectTo(r); });
        choice(no ? "Wieder freigeben" : "Sperren", no ? "Der Server wird bei der Suche wieder getestet." : "Der Server wird bei der Suche nicht mehr getestet.", v -> { engine.block(r.host, !no); leaveServer(); });
        choice("Zurück", "", v -> leaveServer());
        a.post(a::requestFocus);
    }
    private void leaveServer() { if (fromHistory) showHistory(); else showMain(); }
    private void showBlocked() {
        Set<String> no = engine.blocked();
        frame(8, "Gesperrte Server", no.isEmpty() ? "Kein Server ist gesperrt. Zum Sperren halte in der Rangliste OK gedrückt oder öffne den Verlauf." : "Diese Server werden nicht getestet. OK gibt einen Server wieder frei.");
        LinearLayout rows = scroll(); View first = null;
        for (String h : no) { LinearLayout z = line(CARD, true); add(z, text(h, 18, TEXT, true), 1); z.setOnClickListener(v -> { engine.block(h, false); showBlocked(); }); rows.addView(z); if (first == null) first = z; }
        Button b = back(v -> showMore()); View f = first == null ? b : first; f.post(f::requestFocus);
    }
    private void showCountries() {
        frame(7, "Länder wählen", "Lade Liste …"); Button b = back(v -> showMore()); b.post(b::requestFocus);
        new Thread(() -> {
            Map<String, Integer> n = new TreeMap<>(); try { for (Relay r : MullvadApi.relays(Hosts.API)) n.merge(r.countryCode, 1, Integer::sum); } catch (Exception e) { android.util.Log.w(Engine.TAG, "Laender", e); }
            runOnUiThread(() -> { if (screen == 7 && !isDestroyed()) drawCountries(n); });
        }).start();
    }
    private void drawCountries(Map<String, Integer> n) {
        if (n.isEmpty()) { frame(7, "Länder wählen", "Die Liste ist gerade nicht abrufbar. Prüfe das Internet."); Button b = back(v -> showMore()); b.post(b::requestFocus); return; }
        Set<String> on = engine.countries(); List<String> near = Arrays.asList(Ranker.FALLBACK), codes = new ArrayList<>(n.keySet());
        for (String c : on) if (!n.containsKey(c)) codes.add(c);
        java.text.Collator de = java.text.Collator.getInstance(Locale.GERMAN);
        codes.sort((a, b) -> { int x = rang(near, a), y = rang(near, b); return x != y ? x - y : de.compare(Engine.land(a), Engine.land(b)); });
        frame(7, "Länder wählen", ""); TextView info = text("", 18, SOFT, false); root.addView(gap(info, 4));
        Runnable say = () -> info.setText(on.isEmpty() ? "Alle Länder: Die Suche nimmt die nächstgelegenen Server." : "Nur diese Länder werden getestet: " + names(on)); say.run();
        LinearLayout rows = scroll(), line = null; Button first = null; int i = 0;
        for (String c : codes) {
            if (i++ % 4 == 0) { line = new LinearLayout(this); rows.addView(line, new LinearLayout.LayoutParams(-1, dp(52))); }
            Button b = button(""); b.setTextSize(16); b.setSingleLine(true); Runnable mark = () -> b.setText((on.contains(c) ? "✓ " : "") + Engine.land(c)); mark.run();
            b.setOnClickListener(v -> { if (!on.remove(c)) on.add(c); engine.countries(on); mark.run(); say.run(); });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1); p.rightMargin = dp(8); line.addView(b, p); if (first == null) first = b;
        }
        for (; i % 4 != 0; i++) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, 1, 1); p.rightMargin = dp(8); line.addView(new View(this), p); }
        back(v -> showMore()); final Button f = first; f.post(f::requestFocus);
        android.util.Log.i(Engine.TAG, "LAENDERLISTE " + codes.size());
    }
    private int rang(List<String> near, String code) { if (new Locale("", code).getDisplayCountry(Locale.ENGLISH).equalsIgnoreCase(engine.home())) return -1; int i = near.indexOf(code); return i < 0 ? 99 : i; }
    private static String names(Set<String> s) { StringBuilder b = new StringBuilder(); int i = 0; for (String c : s) { if (i++ == 4) return b + " und " + (s.size() - 4) + " weitere"; b.append(b.length() > 0 ? ", " : "").append(Engine.land(c)); } return b.toString(); }
    private LinearLayout line(int color, boolean focus) {
        LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); l.setPadding(dp(14), dp(5), dp(14), dp(5));
        if (focus) { l.setFocusable(true); l.setClickable(true); l.setBackground(focusBg(color)); }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, focus ? dp(40) : -2); p.bottomMargin = dp(5); l.setLayoutParams(p); return l;
    }
    // ---------- Ruckel-Analyse ----------
    private void frame(int s, String head, String text) {
        screen = s; root.removeAllViews(); root.setOrientation(LinearLayout.VERTICAL); root.setGravity(Gravity.TOP);
        root.addView(text(head, 32, TEXT, true)); if (!text.isEmpty()) root.addView(gap(text(text, 18, SOFT, false), 4));
    }
    private void showMenu() {
        if (engine.busy()) engine.cancel();
        frame(1, "Warum ruckelt es?", "Die App prüft WLAN, Leitung, Mullvad und den Fire TV und sagt dir, woran es liegt.");
        Button a = choice("Jetzt prüfen", "Dauert etwa 15 Sekunden. Mullvad bleibt die ganze Zeit verbunden.", v -> { showCheck(); engine.analyse(); });
        choice("Beim Streamen mitschreiben", "Für Ruckler, die nur manchmal auftreten: starten, normal streamen und danach VPN Turbo wieder öffnen.", v -> { if (!Watch.running) Watch.start(this); showWatch(); });
        choice("Zurück", "", v -> showMain());
        a.post(a::requestFocus);
    }
    private Button choice(String t, String d, View.OnClickListener l) {
        Button b = button(t); b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START); b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(420), dp(52)); p.topMargin = dp(screen == 4 ? 12 : 20); root.addView(b, p);
        if (!d.isEmpty()) root.addView(gap(text(d, 16, SOFT, false), 6));
        return b;
    }
    private void showCheck() { screen = 2; changed(); }
    private Engine.Check drawn;
    private void drawCheck() {
        Engine.Check c = engine.check;
        if (c == Engine.Check.RUNNING || c == Engine.Check.NONE) {
            frame(2, "Prüfe …", engine.checkText);
            ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); p.setProgressTintList(android.content.res.ColorStateList.valueOf(YELLOW)); p.setMax(Math.max(1, engine.checkSteps)); p.setProgress(engine.checkStep);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, dp(8)); bp.topMargin = dp(20); root.addView(p, bp);
            root.addView(gap(text("Mullvad bleibt verbunden. Die Zurück-Taste bricht ab.", 16, SOFT, false), 20));
        } else if (c == Engine.Check.ERROR) { frame(2, "Das hat nicht geklappt", engine.checkText); buttons("Noch einmal prüfen", v -> engine.analyse()); }
        else if (drawn != c || root.getChildCount() < 4) {
            findings(2, engine.findings);
            Diagnose.Input i = engine.measured;
            if (i != null) root.addView(gap(text("Messwerte:  " + (i.wifi ? "WLAN" + (i.rssi < 0 ? " " + i.rssi + " dBm" : "") : "Kabel") + (i.vpn ? "   ·   mit VPN " + num(i.vpnDown) : "   ·   ohne VPN " + num(i.plainDown)) + " Mbit/s" + "   ·   Speicher frei " + Math.round(i.memFree) + " %", 15, SOFT, false), 10));
            buttons("Noch einmal prüfen", v -> engine.analyse());
        }
        drawn = c;
    }
    private void findings(int s, List<Diagnose.Finding> l) {
        Diagnose.Finding f = l.get(0);
        frame(s, f.title, f.text);
        ((TextView) root.getChildAt(0)).setTextColor(f.level == 0 ? GREEN : f.level == 2 ? RED : TEXT);
        for (Diagnose.Finding x : l.subList(1, Math.min(4, l.size()))) {
            LinearLayout c = col(); c.setPadding(dp(16), dp(10), dp(16), dp(10)); c.setBackground(shape(CARD, 0));
            c.addView(text(x.title, 18, x.level == 2 ? RED : TEXT, true)); c.addView(text(x.text, 16, SOFT, false)); root.addView(gap(c, 12));
        }
    }
    private void buttons(String first, View.OnClickListener l) { buttons(first, l, null, null); }
    private void buttons(String first, View.OnClickListener l, String second, View.OnClickListener l2) {
        root.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        LinearLayout f = new LinearLayout(this); Button a = button(first), s = button("Schnellsten Server suchen"), z = button("Zurück");
        a.setOnClickListener(l); s.setOnClickListener(v -> { showMain(); engine.start(); }); z.setOnClickListener(v -> showMenu());
        Button x = second == null ? null : button(second); if (x != null) x.setOnClickListener(l2);
        for (Button b : x == null ? new Button[]{a, s, z} : new Button[]{a, x, s, z}) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48)); p.rightMargin = dp(12); f.addView(b, p); }
        root.addView(f); a.post(a::requestFocus);
    }
    private void showWatch() {
        if (engine.busy()) engine.cancel();
        java.text.SimpleDateFormat clock = new java.text.SimpleDateFormat("HH:mm", Locale.GERMAN);
        if (Watch.running) {
            List<Diagnose.Sample> l = Watch.read(this);
            if (l.size() < 3) frame(3, "Mitschreiben läuft", "Drück jetzt die Home-Taste und streame wie gewohnt. Sobald es ruckelt, öffne VPN Turbo und drück „Gerade hat es geruckelt“.");
            else { findings(3, Diagnose.watch(l, t -> clock.format(new Date(t)))); root.addView(gap(text("Mitschreiben läuft seit " + clock.format(new Date(Watch.since)) + " Uhr weiter.", 15, SOFT, false), 10)); }
            buttons("Gerade hat es geruckelt", v -> showMoment(), "Beenden", v -> { Watch.stop(this); showWatch(); });
        } else { findings(3, Diagnose.watch(Watch.read(this), t -> clock.format(new Date(t)))); buttons("Neu mitschreiben", v -> { Watch.start(this); showWatch(); }); }
        android.util.Log.i(Engine.TAG, "MITSCHRIFT laeuft=" + Watch.running + " " + ((TextView) root.getChildAt(0)).getText());
    }
    /** Nur die Minuten vor dem Knopfdruck, das Mitschreiben laeuft weiter. */
    private void showMoment() {
        java.text.SimpleDateFormat clock = new java.text.SimpleDateFormat("HH:mm", Locale.GERMAN); long now = System.currentTimeMillis();
        findings(3, Diagnose.moment(Watch.read(this), now, t -> clock.format(new Date(t))));
        root.addView(gap(text("Ausgewertet um " + clock.format(new Date(now)) + " Uhr. Das Mitschreiben läuft weiter: Home drücken und weiter streamen.", 15, SOFT, false), 10));
        buttons("Ganzer Zeitraum", v -> showWatch());
        android.util.Log.i(Engine.TAG, "MOMENT " + ((TextView) root.getChildAt(0)).getText());
    }
    @Override public void onBackPressed() {
        if (screen == 0) { moveTaskToBack(true); return; }
        if ((screen == 2 || screen == 9) && engine.busy()) engine.cancel();
        if (screen == 1 || screen == 4) showMain(); else if (screen == 6) leaveServer(); else if (screen > 4) showMore(); else showMenu();
    }
    @Override public void changed() {
        if (screen == 2) { drawCheck(); return; }
        if (screen == 9) { drawDns(); return; }
        if (screen != 0) return;
                boolean run = engine.phase == Engine.Phase.RUNNING, con = engine.phase == Engine.Phase.CONNECTED;
        Relay c = engine.connected;
        title.setText(con || run ? engine.status : engine.phase == Engine.Phase.ERROR ? "Das hat nicht geklappt" : engine.status.isEmpty() ? "VPN Turbo" : engine.status);
        title.setTextColor(con ? GREEN : TEXT);
        if (con && c != null) sub.setText(c.host + " · " + num(c.down) + " Mbit/s Download · " + num(c.up) + " Mbit/s Upload");
        else if (run) sub.setText(engine.steps > 0 ? "Schritt " + engine.step + " von " + engine.steps + (engine.current != null ? " · " + engine.current.host : "") : "Gleich öffnet sich die Mullvad-App und wird von selbst bedient.");
        else sub.setText(engine.phase == Engine.Phase.ERROR ? engine.status : engine.savedAt <= 0 && !engine.status.isEmpty() ? "Die Mullvad-App bleibt auf dem zuletzt eingestellten Server."
            : engine.savedAt > 0 ? "Letzte Messung vom " + new java.text.SimpleDateFormat("d.M., HH:mm", Locale.GERMAN).format(new java.util.Date(engine.savedAt)) + " Uhr. OK stellt einen Server ein, OK gedrückt halten öffnet mehr."
            : "Findet den schnellsten Mullvad-Server und stellt ihn ein. Dauert etwa drei Minuten.");
        if (!run && !con && engine.phase != Engine.Phase.ERROR) { Set<String> cs = engine.countries(); if (!cs.isEmpty()) sub.append("  Nur: " + names(cs) + "."); }
        if (run || !engine.saved.isEmpty()) needFull = false;
        if (needFull) sub.setText("Die Schnellprüfung misst deine letzten Top 5 neu. Starte dafür zuerst einmal „Schnellsten Server suchen“.");
        bar.setVisibility(run ? View.VISIBLE : View.INVISIBLE);
        bar.setIndeterminate(engine.steps == 0); bar.setMax(Math.max(1, engine.steps)); bar.setProgress(engine.step);
        warn.setText(engine.warning); warn.setVisibility(engine.warning.isEmpty() ? View.GONE : View.VISIBLE);
        base.setText(engine.baseDown > 0 ? "Ohne VPN:\n" + num(engine.baseDown) + " Mbit/s" : "");
        again.setText(run ? "Abbrechen" : "Schnellsten Server suchen");
        quick.setVisibility(run ? View.GONE : View.VISIBLE); more.setVisibility(run ? View.GONE : View.VISIBLE);
        update.setVisibility(run ? View.GONE : View.VISIBLE); update.setText(Updater.code > 0 ? "Update installieren" : "Nach Update suchen"); warn.setTextColor(!Updater.state.isEmpty() ? SOFT : RED);
        if (!Updater.state.isEmpty()) { warn.setText(Updater.state); warn.setVisibility(View.VISIBLE); }
        int focus = list.indexOfChild(list.getFocusedChild());
        list.removeAllViews();
        int n = 0;
        if (!engine.results.isEmpty()) list.addView(header());
        for (Relay r : engine.results) list.addView(row(++n, r, con && r == c));
        if (focus >= 0 && focus < list.getChildCount()) list.getChildAt(focus).requestFocus();
        else if (getCurrentFocus() == null) again.requestFocus();
    }
    private View header() {
        LinearLayout l = new LinearLayout(this); l.setPadding(dp(14), 0, dp(14), dp(4)); String[] t = {"", "Server", "Download", "Upload", "Stabilität", "Ping"}; float[] w = {0.5f, 4.6f, 1.4f, 1.2f, 1.4f, 1};
        for (int i = 0; i < t.length; i++) add(l, text(t[i], 14, SOFT, false), w[i]);
        return l;
    }
    private View row(int n, Relay r, boolean active) {
        LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); l.setPadding(dp(14), dp(5), dp(14), dp(5));
        l.setFocusable(true); l.setClickable(true); l.setBackground(focusBg(active ? 0xFF1F5340 : CARD));
        int col = r.ok() ? TEXT : SOFT;
        add(l, text(n + ".", 19, r.ok() ? YELLOW : SOFT, true), 0.5f);
        add(l, text(r.city + "  (" + r.host + ")", 18, col, true), 4.6f);
        add(l, text(num(r.down), 19, col, true), 1.4f);
        add(l, text(r.up > 0 ? num(r.up) : "–", 19, col, true), 1.2f);
        add(l, text(Ranker.stabilityText(r), 17, SOFT, false), 1.4f);
        add(l, text(r.rtt >= 0 ? Math.round(r.rtt) + " ms" : "–", 17, SOFT, false), 1);
        l.setOnClickListener(v -> { if (engine.phase != Engine.Phase.RUNNING) engine.connectTo(r); });
        l.setOnLongClickListener(v -> { showServer(r, false); return true; });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(38)); p.bottomMargin = dp(5); l.setLayoutParams(p);
        return l;
    }

    // ---------- Bausteine ----------
    private static void add(LinearLayout l, TextView t, float w) { t.setSingleLine(true); l.addView(t, new LinearLayout.LayoutParams(0, -2, w)); }
    private static String num(double v) { return v >= 10 ? "" + Math.round(v) : String.format(Locale.GERMAN, "%.1f", v); }
    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }
    private LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); if (bold) t.setTypeface(Typeface.DEFAULT_BOLD); return t;
    }
    private View gap(View v, int top) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.topMargin = dp(top); v.setLayoutParams(p); return v; }
    private Button button(String s) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(18); b.setStateListAnimator(null); b.setPadding(dp(18), 0, dp(18), 0); b.setMinimumWidth(0);
        b.setTextColor(new android.content.res.ColorStateList(new int[][]{{android.R.attr.state_focused}, {}}, new int[]{DARK, TEXT}));
        StateListDrawable d = new StateListDrawable(); d.addState(new int[]{android.R.attr.state_focused}, shape(YELLOW, 0)); d.addState(new int[]{}, shape(CARD, 0)); b.setBackground(d);
        return b;
    }
    private Drawable focusBg(int c) { StateListDrawable d = new StateListDrawable(); d.addState(new int[]{android.R.attr.state_focused}, shape(c, YELLOW)); d.addState(new int[]{}, shape(c, 0)); return d; }
    private GradientDrawable shape(int c, int stroke) { GradientDrawable g = new GradientDrawable(); g.setColor(c); g.setCornerRadius(dp(8)); if (stroke != 0) g.setStroke(dp(3), stroke); return g; }
}
