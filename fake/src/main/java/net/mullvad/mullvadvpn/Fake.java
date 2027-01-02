package net.mullvad.mullvadvpn;
import android.app.Activity;
import android.os.*;
import android.text.*;
import android.widget.*;
import com.wireguard.android.backend.*;
import com.wireguard.config.*;
import com.wireguard.crypto.KeyPair;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
/** Test-Doppel der Mullvad-App in der TV-Ansicht: Suchknopf ohne Kennung, nur mit Beschriftung. */
public class Fake extends Activity {
    static GoBackend backend; static KeyPair key; static String v4, host = "Schweden"; static JSONArray relays;
    static final ExecutorService ex = Executors.newSingleThreadExecutor();
    static final Tunnel t = new Tunnel() { public String getName() { return "fake"; } public void onStateChange(State s) { } };
    int page; static int slow; static Fake now; final Handler h = new Handler(Looper.getMainLooper());
    /** Langsamer Stick: jede Seite erscheint erst spaeter. */
    void later(Runnable r) { if (slow == 0) r.run(); else h.postDelayed(r, slow); }
    @Override protected void onNewIntent(android.content.Intent i) { super.onNewIntent(i); if (i.hasExtra("traege")) slow = i.getIntExtra("traege", 0); }
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (backend == null) backend = new GoBackend(getApplicationContext());
        now = this; if (getIntent().hasExtra("traege")) slow = getIntent().getIntExtra("traege", 0);
        later(this::main);
        ex.submit(() -> { for (int n = 0; n < 40 && key == null; n++) try {
            KeyPair k = new KeyPair();
            relays = new JSONArray(http("/www/relays/wireguard/", null));
            v4 = new JSONObject(http("/accounts/v1/devices", new JSONObject().put("pubkey", k.getPublicKey().toBase64()).put("hijack_dns", false).toString())).getString("ipv4_address");
            key = k; android.util.Log.i("FakeMullvad", "BEREIT");
        } catch (Exception e) { android.util.Log.e("FakeMullvad", "init", e); SystemClock.sleep(1500); } });
    }
    LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(80, 80, 80, 80); return l; }
    void main() {
        page = 0; LinearLayout l = col();
        Button loc = new Button(this); loc.setId(R.id.select_location_button_test_tag); loc.setText(host); loc.setOnClickListener(v -> later(this::select)); l.addView(loc);
        Button c = new Button(this); c.setId(R.id.connect_button_test_tag); boolean up = backend.getState(t) == Tunnel.State.UP; c.setText(up ? "Trennen" : "Verbinden");
        c.setOnClickListener(v -> { if (up) run(null); else run(host); }); l.addView(c); setContentView(l);
    }
    void select() {
        page = 1; LinearLayout l = col(); l.setId(R.id.select_location_screen_test_tag);
        ImageButton back = new ImageButton(this); back.setContentDescription("Zurueck"); back.setOnClickListener(v -> main()); l.addView(back);
        ImageButton s = new ImageButton(this); s.setContentDescription(getString(R.string.search)); s.setOnClickListener(v -> later(this::search)); l.addView(s); setContentView(l);
    }
    void search() {
        page = 2; LinearLayout l = col(), list = col();
        EditText e = new EditText(this); e.setId(R.id.search_location_input_test_tag); l.addView(e); l.addView(list); setContentView(l); e.requestFocus();
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { } public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable s) { list.removeAllViews(); new Handler().postDelayed(() -> { list.removeAllViews(); for (int i = 0; i < relays.length(); i++) {
                String h = relays.optJSONObject(i).optString("hostname"); if (s.length() < 2 || !h.contains(s.toString())) continue;
                LinearLayout row = new LinearLayout(Fake.this); row.setClickable(true); row.setFocusable(true); TextView n = new TextView(Fake.this); n.setText(h); n.setTextSize(24); row.addView(n); row.setOnClickListener(v -> { host = h; run(h); }); list.addView(row);
            } }, 300 + slow); }
        });
    }
    void run(String h) {
        ex.submit(() -> { try {
            if (backend.getState(t) == Tunnel.State.UP) { backend.setState(t, Tunnel.State.DOWN, null); Thread.sleep(500); }
            if (h != null) for (int i = 0; i < relays.length(); i++) { JSONObject r = relays.getJSONObject(i); if (!r.getString("hostname").equals(h)) continue;
                Interface in = new Interface.Builder().setKeyPair(key).parseAddresses(v4).parseMtu("1280").build();
                Peer p = new Peer.Builder().parsePublicKey(r.getString("pubkey")).parseEndpoint(r.getString("ipv4_addr_in") + ":" + r.getInt("test_port")).parseAllowedIPs("0.0.0.0/0").parsePersistentKeepalive("25").build();
                backend.setState(t, Tunnel.State.UP, new Config.Builder().setInterface(in).addPeer(p).build()); }
        } catch (Exception e) { android.util.Log.e("FakeMullvad", "run", e); } runOnUiThread(() -> now.main()); });
    }
    @Override public void onBackPressed() { if (page == 0) moveTaskToBack(true); else if (page == 1) main(); else select(); }
    static String http(String p, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL("http://10.0.2.2:8080" + p).openConnection(); c.setRequestProperty("Authorization", "Bearer tok");
        if (body != null) { c.setDoOutput(true); c.getOutputStream().write(body.getBytes()); }
        try (Scanner s = new Scanner(c.getInputStream()).useDelimiter("\\A")) { return s.next(); }
    }
}
