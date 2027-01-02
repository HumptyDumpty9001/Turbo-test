package app.vpnturbo;
import android.app.ActivityManager;
import android.content.*;
import android.net.*;
import android.net.wifi.*;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.lang.Process;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
/** Misst alles, was einen Stream zum Ruckeln bringen kann. */
final class Analyzer {
    static Diagnose.Ping ping(String ip, int n, double gap) throws InterruptedException {
        Process p = null;
        try {
            p = new ProcessBuilder("/system/bin/ping", "-c", "" + n, "-i", String.format(Locale.US, "%.1f", gap), "-W", "1", "-w", "" + (int) Math.ceil(n * gap + 2), ip).redirectErrorStream(true).start();
            StringBuilder b = new StringBuilder(); BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            for (String s; (s = r.readLine()) != null; ) b.append(s).append('\n');
            return Diagnose.Ping.parse(b.toString(), n);
        } catch (IOException e) { return Diagnose.Ping.parse("", n); } finally { if (p != null) p.destroy(); if (Thread.interrupted()) throw new InterruptedException(); }
    }
    static String router(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities k = cm.getNetworkCapabilities(n); LinkProperties l = cm.getLinkProperties(n);
            if (k == null || l == null || k.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            for (RouteInfo r : l.getRoutes()) if (r.isDefaultRoute() && r.getGateway() instanceof Inet4Address && !r.getGateway().isAnyLocalAddress()) return r.getGateway().getHostAddress();
        }
        return null;
    }
    static boolean wifi(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) { NetworkCapabilities k = cm.getNetworkCapabilities(n); if (k != null && !k.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true; }
        return false;
    }
    static int[] signal(Context c) {
        WifiInfo w = c.getApplicationContext().getSystemService(WifiManager.class).getConnectionInfo();
        return w == null || w.getRssi() <= -127 || w.getRssi() >= 0 ? new int[]{0, 0} : new int[]{w.getRssi(), w.getFrequency()};
    }
    static double memFree(Context c) { ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo(); c.getSystemService(ActivityManager.class).getMemoryInfo(m); return m.lowMemory ? 1 : 100.0 * m.availMem / m.totalMem; }
    static int thermal(Context c) { return Build.VERSION.SDK_INT >= 29 ? c.getSystemService(PowerManager.class).getCurrentThermalStatus() : 0; }

    interface Progress { void at(int step, int of, String text); }

    /** Misst nur ueber die bestehende Verbindung. Das VPN wird dabei nie getrennt oder umgangen. */
    static Diagnose.Input measure(Context c, List<SpeedTest.Target> targets, Progress p) throws Exception {
        Diagnose.Input i = new Diagnose.Input();
        i.wifi = wifi(c); int[] s = signal(c); if (i.wifi) { i.rssi = s[0]; i.mhz = s[1]; }
        i.memFree = memFree(c); i.thermal = thermal(c); i.diskFreeMb = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes() / 1e6;
        i.vpn = MullvadRemote.vpnActive(c);
        // Sperrt Mullvad das Heimnetz, antwortet der Router nicht. Das zaehlt dann nicht als Fehler
        // Die Pingreihen laufen gleichzeitig: gleich viele Messungen, und alle sehen denselben Moment
        p.at(1, 2, i.vpn ? "Prüfe WLAN und Mullvad …" : "Prüfe WLAN und Leitung …"); String r = router(c);
        ExecutorService ex = Executors.newFixedThreadPool(3);
        try {
            Future<Diagnose.Ping> a = r == null ? null : ex.submit(() -> ping(r, 25, 0.2)), b = i.vpn ? ex.submit(() -> ping(Hosts.MULLVAD_GATEWAY, 25, 0.2)) : null, d = ex.submit(() -> ping(Hosts.PUBLIC_IP, 25, 0.2));
            if (a != null) i.router = a.get(); if (b != null) i.mullvad = b.get(); if (i.vpn) i.viaVpn = d.get(); else i.plain = d.get();
        } finally { ex.shutdownNow(); }
        i.dnsMs = dns();
        p.at(2, 2, i.vpn ? "Messe das Tempo mit VPN …" : "Messe das Tempo …"); double[] d = new double[1]; Diagnose.Ping load = loaded(targets, d);
        if (i.vpn) { i.vpnLoad = load; i.vpnDown = d[0]; } else { i.plainLoad = load; i.plainDown = d[0]; }
        if (i.vpn && !MullvadRemote.vpnActive(c)) throw new MullvadRemote.RemoteException("Mullvad hat die Verbindung während der Prüfung verloren. Öffne die Mullvad-App und prüfe, ob dort ein Hinweis steht.");
        Log.i(Engine.TAG, "ANALYSE wifi=" + i.wifi + " rssi=" + i.rssi + " mhz=" + i.mhz + " vpn=" + i.vpn + " vpnDown=" + i.vpnDown + " plainDown=" + i.plainDown + " router=" + str(i.router) + " leitung=" + str(i.plain) + " mullvad=" + str(i.mullvad) + " dahinter=" + str(i.viaVpn) + " dns=" + i.dnsMs + " ram=" + i.memFree + " platz=" + i.diskFreeMb + " hitze=" + i.thermal);
        return i;
    }
    static String str(Diagnose.Ping p) { return p == null ? "-" : Math.round(p.avg) + "ms/" + Math.round(p.loss) + "%"; }
    private static double dns() {
        long t = System.nanoTime();
        try { InetAddress.getByName(Hosts.DNS_NAME.replace("*", Long.toHexString(System.nanoTime()))); } catch (UnknownHostException e) { /* auch "gibt es nicht" ist eine Antwort */ }
        return (System.nanoTime() - t) / 1e6;
    }
    private static Diagnose.Ping loaded(List<SpeedTest.Target> targets, double[] down) throws Exception {
        ExecutorService ex = Executors.newSingleThreadExecutor();
        try {
            Future<Diagnose.Ping> f = ex.submit(() -> { Thread.sleep(1200); return ping(Hosts.PUBLIC_IP, 15, 0.2); });
            down[0] = -1;
            for (SpeedTest.Target t : targets) if ((down[0] = SpeedTest.run(t, true, 5000)) > 0) break;
            if (down[0] < 0) down[0] = 0;
            return f.get(12, TimeUnit.SECONDS);
        } catch (TimeoutException | ExecutionException e) { return null; } finally { ex.shutdownNow(); }
    }
}
