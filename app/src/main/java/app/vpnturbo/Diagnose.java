package app.vpnturbo;
import java.util.*;
/** Leitet aus Messwerten die wahrscheinliche Ursache fuers Ruckeln ab. Ohne Android-Abhaengigkeit. */
final class Diagnose {
    static final double NEED = 25; // Mbit/s fuer einen 4K-Stream
    /** Ergebnis einer Pingreihe. loss in Prozent, -1 = nicht gemessen. */
    static final class Ping {
        double avg = -1, max = -1, jitter = -1, loss = -1;
        static Ping parse(String out, int sent) {
            Ping p = new Ping(); List<Double> t = new ArrayList<>();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("time=([\\d.]+)").matcher(out);
            while (m.find()) t.add(Double.parseDouble(m.group(1)));
            p.loss = 100.0 * Math.max(0, sent - t.size()) / sent;
            if (t.isEmpty()) return p;
            double s = 0, j = 0; p.max = 0;
            for (int i = 0; i < t.size(); i++) { s += t.get(i); p.max = Math.max(p.max, t.get(i)); if (i > 0) j += Math.abs(t.get(i) - t.get(i - 1)); }
            p.avg = s / t.size(); p.jitter = t.size() > 1 ? j / (t.size() - 1) : 0;
            return p;
        }
        boolean ok() { return loss >= 0 && loss < 3 && avg >= 0; }
        boolean dead() { return loss >= 99; }
    }
    static final class Input {
        boolean wifi, vpn; int rssi = 0, mhz = 0;
        Ping router, plain, plainLoad, mullvad, viaVpn, vpnLoad;
        double plainDown = -1, vpnDown = -1, dnsMs = -1, memFree = 100, diskFreeMb = 9999; int thermal = 0; String server = "";
    }
    static final class Finding {
        final int level; final String title, text; // 2 = Ursache, 1 = Hinweis, 0 = in Ordnung
        Finding(int l, String t, String x) { level = l; title = t; text = x; }
    }
    private static String n(double v) { return v < 0 ? "–" : v >= 10 ? "" + Math.round(v) : String.format(Locale.GERMAN, "%.1f", v); }

    static List<Finding> check(Input i) {
        List<Finding> f = new ArrayList<>();
        boolean routerBad = i.router != null && !i.router.dead() && (i.router.loss >= 3 || i.router.avg > 25 || i.router.jitter > 20);
        boolean weak = i.wifi && i.rssi < 0 && i.rssi <= -75;
        boolean wlan = i.wifi && (weak || routerBad);
        if (wlan) f.add(new Finding(2, "Das WLAN ist zu schwach", "Zwischen Fire TV und Router " + (i.router != null && i.router.loss >= 3 ? "gehen " + n(i.router.loss) + " % der Daten verloren" : "ist die Verbindung unruhig") + (i.rssi < 0 ? " (Signal " + i.rssi + " dBm)" : "") + ". Stell den Router näher, nutze das 5-GHz-WLAN oder einen Ethernet-Adapter."));
        else if (!i.wifi && routerBad) f.add(new Finding(2, "Die Verbindung zum Router ist gestört", "Prüfe das Netzwerkkabel und starte den Router neu."));
        else if (i.wifi && i.rssi < 0 && i.rssi <= -67) f.add(new Finding(1, "Das WLAN-Signal ist nur mittelmäßig", "Signal " + i.rssi + " dBm. Für 4K ist besser als -65 dBm gut."));
        if (i.wifi && i.mhz > 0 && i.mhz < 3000) f.add(new Finding(1, "Der Fire TV nutzt das 2,4-GHz-WLAN", "Das ist langsamer und störanfälliger. Verbinde ihn mit dem 5-GHz-WLAN deines Routers."));

        boolean lineSlow = i.plainDown >= 0 && i.plainDown < NEED, lineLoss = i.plain != null && i.plain.loss >= 3;
        if (!wlan && !routerBad && (lineSlow || lineLoss)) f.add(new Finding(2, lineSlow ? "Dein Internet ist gerade zu langsam" : "Deine Internetleitung verliert Daten",
            (lineSlow ? "Auch ohne VPN kommen nur " + n(i.plainDown) + " Mbit/s an, 4K braucht etwa 25." : "Auch ohne VPN gehen " + n(i.plain.loss) + " % der Daten verloren.") + " Pausiere andere Downloads und starte den Router neu. Bleibt es so, hilft dein Internetanbieter."));
        Ping idle = i.vpn ? i.viaVpn : i.plain, load = i.vpn ? i.vpnLoad : i.plainLoad;
        if (idle != null && load != null && idle.avg >= 0 && load.avg - idle.avg > 150) f.add(new Finding(1, "Die Leitung staut sich unter Last", "Die Antwortzeit steigt von " + n(idle.avg) + " auf " + n(load.avg) + " ms, sobald viel geladen wird. Dann stören Downloads anderer Geräte deinen Stream."));

        boolean baseFine = !lineSlow && !lineLoss && !wlan && !routerBad;
        if (i.vpn && baseFine) {
            boolean mBad = i.mullvad != null && i.mullvad.loss >= 3 && !i.mullvad.dead(), slow = i.vpnDown >= 0 && i.vpnDown < NEED, out = i.viaVpn != null && i.viaVpn.loss >= 3;
            if (slow || mBad) f.add(new Finding(2, i.plainDown < 0 ? "Der Mullvad-Server oder deine Leitung bremst" : "Der Mullvad-Server bremst", i.plainDown < 0 ? (slow ? "Mit VPN kommen nur " + n(i.vpnDown) + " Mbit/s an, 4K braucht etwa 25." : "Auf dem Weg zum Mullvad-Server gehen " + n(i.mullvad.loss) + " % der Daten verloren.") + " Wähle zuerst „Schnellsten Server suchen“. Sind danach alle Server langsam, liegt es an deiner Internetleitung oder an anderen Downloads im Haus." : (slow ? "Mit VPN kommen nur " + n(i.vpnDown) + " Mbit/s an, ohne VPN " + n(i.plainDown) + "." : "Zum Mullvad-Server gehen " + n(i.mullvad.loss) + " % der Daten verloren.") + " Wähle „Schnellsten Server suchen“."));
            else if (out) f.add(new Finding(2, "Die Strecke hinter Mullvad verliert Daten", "Der Weg bis zum Mullvad-Server ist in Ordnung, dahinter gehen " + n(i.viaVpn.loss) + " % verloren. Ein anderer Server hilft meist."));
            else if (i.plainDown > 0 && i.vpnDown > 0 && i.vpnDown < i.plainDown * 0.4) f.add(new Finding(1, "Das VPN kostet viel Tempo", "Mit VPN " + n(i.vpnDown) + ", ohne " + n(i.plainDown) + " Mbit/s. Zum Streamen reicht es, ein anderer Server kann aber schneller sein."));
        }
        if (i.dnsMs > 400) f.add(new Finding(1, "Adressen werden langsam gefunden", "Die Namensauflösung braucht " + n(i.dnsMs) + " ms. Das verzögert vor allem den Start von Streams."));
        if (i.thermal >= 2) f.add(new Finding(2, "Der Fire TV ist zu heiß", "Er drosselt sich selbst. Lass ihn abkühlen und nutze die HDMI-Verlängerung, damit er nicht hinter dem Fernseher klemmt."));
        if (i.memFree < 12) f.add(new Finding(2, "Der Arbeitsspeicher ist fast voll", "Nur noch " + n(i.memFree) + " % frei. Starte den Fire TV neu und beende Apps, die du nicht brauchst."));
        if (i.diskFreeMb < 500) f.add(new Finding(i.diskFreeMb < 200 ? 2 : 1, "Der Speicherplatz ist knapp", "Nur noch " + n(i.diskFreeMb) + " MB frei. Lösche Apps, die du nicht nutzt."));
        f.sort((a, b) -> b.level - a.level);
        if (f.isEmpty() || f.get(0).level < 2) {
            // Ohne Tempowert laesst sich nichts ausschliessen, also auch nicht auf den Dienst schliessen
            if ((i.vpn ? i.vpnDown : i.plainDown) < 0) f.add(0, new Finding(1, "Die Prüfung ist unvollständig", "Das Tempo ließ sich gerade nicht messen. Versuche es noch einmal."));
            else f.add(0, new Finding(0, "Deine Verbindung ist in Ordnung", (f.isEmpty() ? "Ruckelt es trotzdem gerade, liegt es sehr wahrscheinlich am Streaming-Dienst oder an dessen App." : "Ruckelt es trotzdem gerade, beachte zuerst die Hinweise unten. Hilft das nicht, liegt es wahrscheinlich am Streaming-Dienst.")
                + " " + SERVICE + " Ruckelt es nur manchmal, nutze „Beim Streamen mitschreiben“."));
        }
        return f;
    }

    private static final String SERVICE = "Starte die Streaming-App neu, probiere einen anderen Mullvad-Server oder zum Vergleich einen anderen Dienst.";

    /** Eine Messung waehrend des Streamens. */
    static final class Sample {
        long time; int rssi, thermal; boolean vpn, wifi; double mLoss, mRtt, nLoss, nRtt, mbit, memFree;
        String line() { return time + ";" + rssi + ";" + thermal + ";" + (vpn ? 1 : 0) + ";" + (wifi ? 1 : 0) + ";" + mLoss + ";" + mRtt + ";" + nLoss + ";" + nRtt + ";" + mbit + ";" + memFree; }
        static Sample of(String l) {
            String[] x = l.split(";"); if (x.length != 11) return null;
            try { Sample s = new Sample(); s.time = Long.parseLong(x[0]); s.rssi = Integer.parseInt(x[1]); s.thermal = Integer.parseInt(x[2]); s.vpn = x[3].equals("1"); s.wifi = x[4].equals("1"); s.mLoss = Double.parseDouble(x[5]); s.mRtt = Double.parseDouble(x[6]); s.nLoss = Double.parseDouble(x[7]); s.nRtt = Double.parseDouble(x[8]); s.mbit = Double.parseDouble(x[9]); s.memFree = Double.parseDouble(x[10]); return s; } catch (NumberFormatException e) { return null; }
        }
    }
    static final int WLAN = 0, WAY = 1, BEHIND = 2, OFF = 3, DEVICE = 4;
    private static final String[] TITLE = {"Meistens war das WLAN schuld", "Meistens hakte es zwischen dir und Mullvad", "Meistens hakte es hinter dem Mullvad-Server", "Mullvad war zwischendurch getrennt", "Meistens war der Fire TV überlastet"};
    private static final String[] SHORT = {"WLAN schwach", "Leitung oder Mullvad-Server", "Strecke hinter Mullvad", "Mullvad getrennt", "Fire TV überlastet"};
    private static final String[] TIP = {"Stell den Router näher, nutze das 5-GHz-WLAN oder einen Ethernet-Adapter.", "Wähle „Schnellsten Server suchen“. Hilft das nicht, liegt es an deiner Leitung oder an anderen Downloads im Haus.", "Wähle „Schnellsten Server suchen“, ein anderer Server nimmt einen anderen Weg.", "Öffne die Mullvad-App und prüfe, ob dort ein Hinweis steht.", "Lass ihn abkühlen, starte ihn neu und beende Apps, die du nicht brauchst."};
    /** -1 = keine Stoerung */
    static int cause(Sample s, boolean hadVpn) {
        if (hadVpn && !s.vpn) return OFF;
        boolean m = s.vpn && s.mLoss < 100 && (s.mLoss >= 50 || s.mRtt > 300), n = s.nLoss >= 50 || s.nRtt > 300;
        if (m || n) {
            if (s.wifi && s.rssi < 0 && s.rssi <= -72) return WLAN;
            return s.vpn && !m && s.mLoss < 50 ? BEHIND : WAY;
        }
        return s.thermal >= 2 || s.memFree < 8 ? DEVICE : -1;
    }
    static final long MOMENT = 5 * 60_000L;
    private static final String[] MAYBE = {"Wahrscheinlich war es das WLAN", "Wahrscheinlich Mullvad-Server oder Leitung", "Wahrscheinlich die Strecke hinter Mullvad", "Mullvad war kurz getrennt", "Wahrscheinlich war der Fire TV überlastet"};
    /** "Gerade hat es geruckelt": wertet nur die letzten 5 Minuten vor now aus. */
    static List<Finding> moment(List<Sample> all, long now, java.util.function.LongFunction<String> clock) {
        List<Finding> f = new ArrayList<>(); List<Sample> l = new ArrayList<>(); boolean had = false;
        for (Sample s : all) { had |= s.vpn; if (s.time <= now && now - s.time <= MOMENT) l.add(s); }
        if (l.size() < 3) { f.add(new Finding(1, "Noch zu wenig aufgezeichnet", "Für die letzten Minuten gibt es kaum Messungen. Lass das Mitschreiben beim Streamen laufen und drück den Knopf beim nächsten Ruckeln noch einmal.")); return f; }
        int[] count = new int[5]; String[] last = new String[5];
        for (Sample s : l) { int c = cause(s, had); if (c >= 0) { count[c]++; last[c] = clock.apply(s.time); } }
        // Netzstoerungen gehen vor: Wenig Speicher ist oft den ganzen Abend so und wuerde sie sonst verdecken
        int best = -1; for (int c = 0; c < DEVICE; c++) if (count[c] > 0 && (best < 0 || count[c] > count[best])) best = c;
        if (best < 0 && count[DEVICE] > 0) best = DEVICE;
        long min = Math.max(1, Math.min(5, Math.round((now - l.get(0).time) / 60000.0))); String span = min == 1 ? "in der letzten Minute" : "in den letzten " + min + " Minuten";
        if (best < 0) f.add(new Finding(1, "Sehr wahrscheinlich der Streaming-Dienst", "WLAN, " + (had ? "VPN" : "Leitung") + " und Fire TV liefen " + span + " ohne messbare Störung. " + SERVICE));
        else {
            f.add(new Finding(2, MAYBE[best], "Zuletzt gemessen um " + last[best] + " Uhr. " + TIP[best]));
            for (int c = 0; c < 5; c++) if (c != best && count[c] > 0) f.add(new Finding(1, "Außerdem: " + SHORT[c], "Zuletzt um " + last[c] + " Uhr. " + TIP[c]));
        }
        return f;
    }
    static List<Finding> watch(List<Sample> l, java.util.function.LongFunction<String> clock) {
        List<Finding> f = new ArrayList<>();
        if (l.size() < 3) { f.add(new Finding(1, "Noch zu wenig aufgezeichnet", "Lass das Mitschreiben laufen, während du streamst, und komm nach dem Ruckeln zurück.")); return f; }
        boolean had = false; for (Sample s : l) had |= s.vpn;
        int[] count = new int[5]; List<String> events = new ArrayList<>(); int last = -1;
        for (Sample s : l) { int c = cause(s, had); if (c >= 0 && c != last) { count[c]++; events.add(clock.apply(s.time) + " Uhr: " + SHORT[c]); } last = c; }
        long min = Math.max(1, Math.round((l.get(l.size() - 1).time - l.get(0).time) / 60000.0));
        int best = 0, sum = 0; for (int c = 0; c < 5; c++) { sum += count[c]; if (count[c] > count[best]) best = c; }
        if (sum == 0) f.add(new Finding(0, "Keine Störung in " + min + (min == 1 ? " Minute" : " Minuten") + "", "Netz, VPN und Gerät liefen durch. Hat es trotzdem geruckelt, liegt es sehr wahrscheinlich am Streaming-Dienst oder an dessen App."));
        else {
            f.add(new Finding(2, TITLE[best], sum + (sum == 1 ? " Störung" : " Störungen") + " in " + min + (min == 1 ? " Minute" : " Minuten") + ". " + TIP[best]));
            Collections.reverse(events);
            f.add(new Finding(1, "Wann es gehakt hat", String.join("   ·   ", events.subList(0, Math.min(6, events.size())))));
        }
        return f;
    }
}
