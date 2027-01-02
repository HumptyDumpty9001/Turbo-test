package app.vpnturbo;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import net.mullvad.mullvadvpn.lib.endpoint.ApiEndpointOverride;
/** Nur Testversion: startet die echte Mullvad-Testversion gegen die nachgebaute API oder waehlt dort einen Server. */
public class TestStart extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String host = getIntent().getStringExtra("host");
        if (getIntent().hasExtra("live")) { new Thread(() -> {
            try {
                boolean a = MullvadApi.relays("https://api.mullvad.net").size() > 300, c = MullvadApi.http("https://am.i.mullvad.net/json").contains("mullvad_exit_ip"); int g = 0; StringBuilder txt = new StringBuilder();
                for (SpeedTest.Target t : MullvadApi.defaultTargets()) { double d = SpeedTest.run(t, true, 3000), u = SpeedTest.run(t, false, 3000); if (d > 0 && u > 0) g++; txt.append(t.name).append(' ').append(Math.round(d)).append('/').append(Math.round(u)).append("  "); }
                Log.i(Engine.TAG, "LIVE liste=" + a + " pruefung=" + c + " gut=" + g + "  " + txt);
            } catch (Exception e) { Log.i(Engine.TAG, "LIVE FEHLER " + e); }
        }).start(); finish(); return; }
        if (getIntent().hasExtra("ausfall")) { Hosts.fail = getIntent().getStringExtra("ausfall"); Log.i(Engine.TAG, "AUSFALL " + Hosts.fail); finish(); return; }
        if (getIntent().hasExtra("threads")) {
            java.util.Map<String, Integer> m = new java.util.TreeMap<>();
            for (java.util.Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) { StackTraceElement[] x = e.getValue(); m.merge(e.getKey().getName().replaceAll("[0-9]+", "#") + " @ " + (x.length > 0 ? x[0] : "-") + " < " + (x.length > 6 ? x[6] : ""), 1, Integer::sum); }
            m.forEach((k, v) -> Log.i(Engine.TAG, "THREADS " + v + "x " + k)); finish(); return;
        }
        if (getIntent().hasExtra("login")) { new Thread(() -> login(getIntent().getStringExtra("login"))).start(); finish(); return; }
        if (host == null) {
            Intent i = getPackageManager().getLaunchIntentForPackage("net.mullvad.mullvadvpn");
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK); i.putExtra("override_api", new ApiEndpointOverride()); startActivity(i);
        } else new Thread(() -> {
            long t = System.currentTimeMillis();
            try { MullvadRemote r = MullvadRemote.instance; r.begin(null); r.say("Test", host); boolean ok; try { ok = r.select(host); } finally { r.end(); } boolean seen = r.await(n -> n.getText() != null && n.getText().toString().contains(host) && !n.isEditable(), 8000) != null; Log.i(Engine.TAG, "ECHT " + host + " ok=" + ok + " anzeige=" + (seen ? host : r.shownServer()) + " ms=" + (System.currentTimeMillis() - t)); }
            catch (Exception e) { Log.i(Engine.TAG, "ECHT FEHLER " + e); }
        }).start();
        finish();
    }
    /** Klickt sich durch die Einrichtung der echten Mullvad-Testversion. */
    private static void login(String number) {
        try {
            MullvadRemote r = MullvadRemote.instance; long end = System.currentTimeMillis() + 90000; boolean typed = false;
            while (System.currentTimeMillis() < end) {
                if (r.find(n -> MullvadRemote.tag(n, MullvadRemote.LOCATION)) != null) { Log.i(Engine.TAG, "ECHT ANGEMELDET"); return; }
                AccessibilityNodeInfo in = r.find(n -> MullvadRemote.can(n, AccessibilityNodeInfo.ACTION_SET_TEXT));
                AccessibilityNodeInfo go = r.find(n -> MullvadRemote.tag(n, "login_button_test_tag") && n.isEnabled());
                AccessibilityNodeInfo next = r.find(n -> n.getText() != null && n.getText().toString().matches("(?i)agree and continue|later|skip|no thanks|next|got it.*|dismiss|continue")
                    || MullvadRemote.tag(n, "onboarding_skip_button_test_tag") || MullvadRemote.tag(n, "onboarding_later_button_test_tag") || MullvadRemote.tag(n, "onboarding_no_thanks_button_test_tag"));
                if (in != null && !typed) { Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, number); in.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b); typed = true; }
                else if (typed && go != null) { MullvadRemote.clickInside(go); Thread.sleep(3000); }
                else if (next != null) { Log.i(Engine.TAG, "ECHT weiter: " + next.getText()); MullvadRemote.clickOutside(next); }
                Thread.sleep(700);
            }
            Log.i(Engine.TAG, "ECHT ANMELDUNG fehlgeschlagen");
        } catch (Exception e) { Log.i(Engine.TAG, "ECHT ANMELDUNG Fehler " + e); }
    }
}
