package app.vpnturbo;
import java.util.*;
/** Verlauf aller genauen Messungen. Ohne Android-Abhaengigkeit. */
final class History {
    static final long DAY = 86_400_000L, KEEP = 60 * DAY, SHOW = 30 * DAY; static final int MAX = 800;
    static final class Entry {
        long time; String host, city; double down, up, rtt, loss = -1, jitter = -1;
        String line() { return time + "\t" + host + "\t" + city.replace('\t', ' ').replace('\n', ' ') + "\t" + down + "\t" + up + "\t" + rtt + "\t" + loss + "\t" + jitter; }
        static Entry of(String s) {
            try {
                String[] t = s.split("\t"); if (t.length < 8) return null;
                Entry e = new Entry(); e.time = Long.parseLong(t[0]); e.host = t[1]; e.city = t[2]; e.down = Double.parseDouble(t[3]); e.up = Double.parseDouble(t[4]); e.rtt = Double.parseDouble(t[5]); e.loss = Double.parseDouble(t[6]); e.jitter = Double.parseDouble(t[7]);
                return e;
            } catch (NumberFormatException x) { return null; }
        }
        static Entry of(Relay r, long now) { Entry e = new Entry(); e.time = now; e.host = r.host; e.city = r.city; e.down = r.down; e.up = r.up; e.rtt = r.rtt; e.loss = r.loss; e.jitter = r.jitter; return e; }
    }
    /** Mittelwerte eines Servers. relay traegt die Durchschnitte, evening ist der Download von 18 bis 24 Uhr oder -1. */
    static final class Sum { Relay relay; int count; double evening = -1; long last; }

    static List<Entry> parse(List<String> lines) { List<Entry> l = new ArrayList<>(); for (String s : lines) { Entry e = Entry.of(s); if (e != null) l.add(e); } return l; }
    /** Alte Eintraege entfernen, hoechstens MAX behalten. */
    static List<Entry> trim(List<Entry> in, long now) {
        List<Entry> l = new ArrayList<>(); for (Entry e : in) if (now - e.time < KEEP) l.add(e);
        return new ArrayList<>(l.subList(Math.max(0, l.size() - MAX), l.size()));
    }
    /** Je Server die Mittelwerte der letzten 30 Tage, bester zuerst. */
    static List<Sum> sums(List<Entry> in, long now, TimeZone zone) {
        Map<String, List<Entry>> m = new LinkedHashMap<>();
        for (Entry e : in) if (now - e.time < SHOW) m.computeIfAbsent(e.host, k -> new ArrayList<>()).add(e);
        Map<Relay, Sum> by = new IdentityHashMap<>(); List<Relay> relays = new ArrayList<>(); Calendar c = Calendar.getInstance(zone);
        for (List<Entry> l : m.values()) {
            Sum s = new Sum(); Relay r = s.relay = new Relay(); Entry z = l.get(l.size() - 1); r.host = z.host; r.city = z.city; r.down = r.up = 0;
            double ping = 0, loss = 0, jit = 0, eve = 0; int np = 0, nl = 0, ne = 0;
            for (Entry e : l) {
                r.down += e.down; r.up += e.up; s.count++; s.last = Math.max(s.last, e.time);
                if (e.rtt >= 0) { ping += e.rtt; np++; }
                if (e.loss >= 0) { loss += e.loss; jit += Math.max(0, e.jitter); nl++; }
                c.setTimeInMillis(e.time); if (c.get(Calendar.HOUR_OF_DAY) >= 18) { eve += e.down; ne++; }
            }
            r.down /= s.count; r.up /= s.count; if (np > 0) r.rtt = ping / np; if (nl > 0) { r.loss = loss / nl; r.jitter = jit / nl; } if (ne > 0) s.evening = eve / ne;
            by.put(r, s); relays.add(r);
        }
        List<Sum> out = new ArrayList<>(); for (Relay r : Ranker.rank(relays)) out.add(by.get(r)); return out;
    }
}
