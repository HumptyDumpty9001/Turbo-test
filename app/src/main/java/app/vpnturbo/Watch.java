package app.vpnturbo;
import android.app.*;
import android.content.*;
import android.net.TrafficStats;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** Schreibt waehrend des Streamens im Hintergrund mit. Braucht kaum Daten und endet spaetestens nach 4 Stunden. */
public class Watch extends Service {
    static volatile boolean running; static volatile long since;
    private volatile Thread thread;
    static File file(Context c) { return new File(c.getFilesDir(), "mitschrift.csv"); }
    static List<Diagnose.Sample> read(Context c) {
        List<Diagnose.Sample> l = new ArrayList<>();
        try { for (String s : Files.readAllLines(file(c).toPath())) { Diagnose.Sample x = Diagnose.Sample.of(s); if (x != null) l.add(x); } } catch (IOException ignored) { }
        return l;
    }
    static void start(Context c) { file(c).delete(); running = true; since = System.currentTimeMillis(); c.startForegroundService(new Intent(c, Watch.class)); }
    static void stop(Context c) { running = false; c.stopService(new Intent(c, Watch.class)); }
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i, int f, int id) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("watch", "Mitschreiben", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "watch").setSmallIcon(R.drawable.icon).setContentTitle("VPN Turbo schreibt mit").setContentText("Öffne VPN Turbo für die Auswertung.").setOngoing(true).build());
        if (thread == null) { running = true; if (since == 0) since = System.currentTimeMillis(); thread = new Thread(this::loop); thread.start(); }
        return START_NOT_STICKY;
    }
    private void loop() {
        long rx = TrafficStats.getTotalRxBytes(), t = SystemClock.elapsedRealtime(), end = t + 4 * 3600_000L;
        try (FileWriter w = new FileWriter(file(this), true)) {
            while (mine() && SystemClock.elapsedRealtime() < end) {
                Diagnose.Sample s = new Diagnose.Sample();
                s.time = System.currentTimeMillis(); s.wifi = Analyzer.wifi(this); s.rssi = s.wifi ? Analyzer.signal(this)[0] : 0; s.thermal = Analyzer.thermal(this); s.memFree = Analyzer.memFree(this); s.vpn = MullvadRemote.vpnActive(this);
                Diagnose.Ping m = s.vpn ? Analyzer.ping(Hosts.MULLVAD_GATEWAY, 4, 0.3) : new Diagnose.Ping(), n = Analyzer.ping(Hosts.PUBLIC_IP, 4, 0.3);
                s.mLoss = m.loss; s.mRtt = m.avg; s.nLoss = n.loss; s.nRtt = n.avg;
                long r2 = TrafficStats.getTotalRxBytes(), t2 = SystemClock.elapsedRealtime(); s.mbit = Math.round((r2 - rx) * 8e-3 / Math.max(1, t2 - t) * 10) / 10.0; rx = r2; t = t2;
                if (!mine()) break;
                w.write(s.line() + "\n"); w.flush();
                Thread.sleep(2500);
            }
        } catch (InterruptedException ignored) { } catch (IOException e) { Log.w(Engine.TAG, "watch", e); }
        // Ein abgeloester Lauf darf einen inzwischen neu gestarteten nicht beenden
        if (thread == Thread.currentThread()) { running = false; stopSelf(); }
    }
    private boolean mine() { return running && thread == Thread.currentThread(); }
    @Override public void onDestroy() { running = false; if (thread != null) thread.interrupt(); thread = null; super.onDestroy(); }
}
