package app.vpnturbo;
import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.util.Log;
import java.io.*;
import java.security.*;
import org.json.JSONObject;
/** Sucht auf GitHub nach einer neueren Version. Android fragt vor dem Installieren selbst nach und prueft die Signatur. */
final class Updater {
    static volatile int code; static volatile String url, sha, state = "";
    static int mine(Context c) { try { return (int) c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode(); } catch (Exception e) { return 0; } }
    /** Vom Knopf aus: immer mit klarer Antwort. */
    static void ask(Context c) {
        state = "Suche nach Updates …"; Engine.get(c).notifyUi();
        Boolean ok = check(c);
        state = ok == null ? "Updates sind gerade nicht abrufbar. Prüfe das Internet. Das GitHub-Projekt muss außerdem öffentlich sein." : ok ? "Version " + code + " ist verfügbar (du hast " + mine(c) + ")." : "Du hast die neueste Version (" + mine(c) + ").";
        Log.i(Engine.TAG, "UPDATE Antwort: " + state); Engine.get(c).notifyUi();
    }
    /** Wahr: neue Version da. Null: nicht abrufbar. */
    static Boolean check(Context c) {
        try {
            JSONObject o = new JSONObject(MullvadApi.http(Hosts.UPDATE));
            if (o.getInt("code") > mine(c)) { url = o.getString("apk"); sha = o.getString("sha256"); code = o.getInt("code"); Log.i(Engine.TAG, "UPDATE verfuegbar " + code); return true; }
            return false;
        } catch (Exception e) { Log.i(Engine.TAG, "UPDATE nicht abrufbar: " + e.getMessage()); return null; }
    }
    static void install(Context c) throws Exception {
        File f = new File(c.getCacheDir(), "update.apk");
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        try (Net.Answer a = Net.get(url, 20000, null); InputStream in = a.body; OutputStream out = new FileOutputStream(f)) { byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) { out.write(b, 0, n); d.update(b, 0, n); } }
        StringBuilder x = new StringBuilder(); for (byte v : d.digest()) x.append(String.format("%02x", v));
        if (!x.toString().equalsIgnoreCase(sha)) { f.delete(); throw new IOException("Die heruntergeladene Datei ist beschädigt."); }
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        int id = pi.createSession(new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL));
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("app", 0, f.length())) { byte[] b = new byte[65536]; for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n); s.fsync(out); }
            s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Result.class), PendingIntent.FLAG_UPDATE_CURRENT).getIntentSender());
        }
    }
    public static class Result extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
            Log.i(Engine.TAG, "UPDATE Status " + s);
            if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) c.startActivity(((Intent) i.getParcelableExtra(Intent.EXTRA_INTENT)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            else if (s != PackageInstaller.STATUS_SUCCESS) { state = s == PackageInstaller.STATUS_FAILURE_ABORTED ? "Update abgebrochen. Deine Version bleibt installiert." : s == PackageInstaller.STATUS_FAILURE_CONFLICT || s == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ? "Das Update passt nicht zu deiner installierten Version (andere Signatur). Installiere VPN Turbo einmal neu." : "Update nicht installiert. Erlaube VPN Turbo in den Fire-TV-Einstellungen unbekannte Apps oder nutze das Mac-Skript."; Engine.get(c).notifyUi(); }
        }
    }
}
