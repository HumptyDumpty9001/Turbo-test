package app.vpnturbo;
import java.util.*;
/** Prueft die echten Adressen der ausgelieferten App (ohne Konto). */
public class LiveTest {
    public static void main(String[] a) throws Exception {
        List<Relay> r = MullvadApi.relays(Hosts.API); System.out.println("Mullvad-Server online: " + r.size());
        if (r.size() < 300) throw new AssertionError();
        if (!MullvadApi.http(Hosts.CHECK).contains("mullvad_exit_ip")) throw new AssertionError();
        List<SpeedTest.Target> t = MullvadApi.targets(Hosts.SPEED_LIST); int up = 0; SpeedTest.Target best = null; double b = 1e9;
        for (SpeedTest.Target x : t) { double l = SpeedTest.latency(x, 2500); if (l >= 0) { up++; if (l < b) { b = l; best = x; } } }
        System.out.println("LibreSpeed erreichbar: " + up + "/" + t.size() + ", naechster: " + best.name);
        List<SpeedTest.Target> l = MullvadApi.defaultTargets(); l.add(best); int good = 0;
        for (SpeedTest.Target x : l) {
            double d = SpeedTest.run(x, true, 3500), u = SpeedTest.run(x, false, 2800);
            System.out.printf("%s: down %.0f up %.0f%n", x.name, d, u); if (d > 0 && u > 0) good++;
        }
        if (good < 3) throw new AssertionError("HTTPS-Messung: nur " + good + " von " + l.size());
        DnsTest.Result d = DnsTest.run(Hosts.DNS, Hosts.DNS_PROBE, Hosts.DNS_TCP, (s, of, x) -> { }); int ok = 0;
        for (DnsTest.Server s : d.ranked) { System.out.printf("DNS %s: %.1f ms, Weg %.1f ms, %.0f %% Ausfall%n", s.name, s.median, s.reach, s.loss()); if (s.ok() && s.reach > 0 && s.found.size() >= 6) ok++; }
        System.out.println("umgeleitet=" + d.redirected); if (ok < 2) throw new AssertionError("DNS: nur " + ok + " brauchbar");
        System.exit(0);
    }
}
