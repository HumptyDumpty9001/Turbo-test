package app.vpnturbo;
import java.util.*;
/** Vorauswahl nach Ping und Rangliste nach Tempo. Ohne Android-Abhaengigkeit. */
final class Ranker {
    static final String[] FALLBACK = {"de", "nl", "ch", "fr", "gb", "se", "dk", "pl", "it", "es"};

    /** Je Schluessel ein zufaelliger Vertreter, damit nicht immer derselbe Server belastet wird. */
    static List<Relay> onePer(List<Relay> all, boolean byCity, Random rnd) {
        Map<String, List<Relay>> m = new LinkedHashMap<>();
        for (Relay r : all) m.computeIfAbsent(byCity ? r.cityKey() : r.groupKey(), k -> new ArrayList<>()).add(r);
        List<Relay> out = new ArrayList<>();
        for (List<Relay> l : m.values()) out.add(l.get(rnd.nextInt(l.size())));
        return out;
    }
    static List<Relay> byRtt(List<Relay> in) {
        List<Relay> l = new ArrayList<>();
        for (Relay r : in) if (r.rtt >= 0) l.add(r);
        l.sort(Comparator.comparingDouble((Relay r) -> r.rtt));
        return l;
    }
    /** Bis zu max Kandidaten, hoechstens zwei je Stadt. */
    static List<Relay> candidates(List<Relay> pinged, int max) {
        List<Relay> out = new ArrayList<>();
        Map<String, Integer> n = new HashMap<>();
        for (Relay r : byRtt(pinged)) {
            int c = n.getOrDefault(r.cityKey(), 0);
            if (c >= 2) continue;
            n.put(r.cityKey(), c + 1);
            out.add(r);
            if (out.size() == max) break;
        }
        return out;
    }
    /** Falls Ping im Netz gesperrt ist: eigenes Land zuerst, dann Nachbarn. */
    static List<Relay> withoutPing(List<Relay> all, String country, int max, Random rnd) {
        List<Relay> groups = onePer(all, false, rnd), out = new ArrayList<>();
        Map<String, Integer> n = new HashMap<>();
        for (int pass = -1; pass < FALLBACK.length; pass++)
            for (Relay r : groups) {
                boolean hit = pass < 0 ? r.country.equalsIgnoreCase(country) : r.countryCode.equals(FALLBACK[pass]);
                if (!hit || out.contains(r) || out.size() >= max) continue;
                int c = n.getOrDefault(r.countryCode, 0);
                if (c >= 2) continue;
                n.put(r.countryCode, c + 1);
                out.add(r);
            }
        for (Relay r : groups) if (out.size() < max && !out.contains(r)) out.add(r);
        return out;
    }
    /** Bester zuerst: Download zaehlt 70 %, Upload 30 %, jeweils relativ zum besten Wert. Aussetzer und Schwankungen geben Abzug. */
    static List<Relay> rank(List<Relay> tested) {
        List<Relay> ok = new ArrayList<>();
        double d = 0, u = 0;
        for (Relay r : tested) if (r.ok()) { ok.add(r); d = Math.max(d, r.down); u = Math.max(u, r.up); }
        final double md = d, mu = u;
        ok.sort((a, b) -> Double.compare(score(b, md, mu), score(a, md, mu)));
        return ok;
    }
    /** Kurztest: die n Server mit dem hoechsten Download. */
    static List<Relay> fastest(List<Relay> quick, int n) {
        List<Relay> l = new ArrayList<>();
        for (Relay r : quick) if (r.down > 0) l.add(r);
        l.sort((a, b) -> Double.compare(b.down, a.down));
        return new ArrayList<>(l.subList(0, Math.min(n, l.size())));
    }
    /** Fuer die Anzeige: genau gemessene zuerst, dahinter die besten aus dem Kurztest. */
    static List<Relay> top(List<Relay> exact, List<Relay> quick, int n) {
        List<Relay> l = rank(exact);
        for (Relay r : fastest(quick, quick.size())) if (!exact.contains(r)) l.add(r);
        return new ArrayList<>(l.subList(0, Math.min(n, l.size())));
    }
    static double score(Relay r, double md, double mu) { return (0.7 * r.down / md + 0.3 * r.up / mu) * stability(r); }
    /** 1 = stabil oder unbekannt, 0.5 = sehr unruhig. */
    static double stability(Relay r) {
        if (r.loss < 0) return 1;
        return Math.max(0.5, 1 - Math.min(0.5, r.loss * 0.02) - Math.min(0.3, Math.max(0, r.jitter - 5) * 0.01));
    }
    static String stabilityText(Relay r) { double s = stability(r); return r.loss < 0 ? "–" : s >= 0.95 ? "gut" : s >= 0.8 ? "mittel" : "schlecht"; }
    /** Nur gewaehlte Laender (leer = alle) und keine gesperrten Server. */
    static List<Relay> allowed(List<Relay> all, Set<String> countries, Set<String> blocked) {
        List<Relay> l = new ArrayList<>();
        for (Relay r : all) if ((countries.isEmpty() || countries.contains(r.countryCode)) && !blocked.contains(r.host)) l.add(r);
        return l;
    }
    /** Beste zuletzt messen: Dann ist der Sieger am Ende meist schon eingestellt. Der gerade verbundene kommt zuerst dran. l ist bester zuerst. */
    static List<Relay> lastBest(List<Relay> l, String connected) {
        List<Relay> o = new ArrayList<>(l); Collections.reverse(o);
        for (int i = 1; i < o.size() - 1; i++) if (o.get(i).host.equals(connected)) { o.add(0, o.remove(i)); break; }
        return o;
    }
    /** Was angezeigt wird: nur Server mit Messwert, keine gesperrten. */
    static List<Relay> shown(List<Relay> saved, Set<String> blocked) {
        List<Relay> l = new ArrayList<>(); for (Relay r : saved) if (r.ok() && !blocked.contains(r.host)) l.add(r); return l;
    }
    /** Was gemerkt wird: Ein Server, der diesmal ausfiel, bleibt fuer die naechste Schnellpruefung in der Liste. */
    static List<Relay> keep(List<Relay> ranked, List<Relay> tried) {
        List<Relay> l = new ArrayList<>(ranked); for (Relay r : tried) if (!r.ok()) l.add(r); return l;
    }
    /** Fuer die Schnellpruefung: die gemerkten Server, soweit es sie noch gibt, samt altem Ping. */
    static List<Relay> again(List<Relay> all, List<Relay> saved) {
        List<Relay> l = new ArrayList<>();
        for (Relay s : saved) for (Relay r : all) if (r.host.equals(s.host)) { r.rtt = s.rtt; l.add(r); break; }
        return l;
    }
}
