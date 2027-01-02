package app.vpnturbo;
import android.accessibilityservice.*;
import android.content.*;
import android.net.*;
import android.os.*;
import android.util.Log;
import android.view.*;
import android.view.accessibility.*;
import android.widget.*;
import java.util.*;
import java.util.function.Predicate;

/** Bedient die installierte Mullvad-App: Server suchen, auswaehlen, trennen. Alle Aufrufe ausserhalb des Hauptthreads. */
public class MullvadRemote extends AccessibilityService {
    static final String PKG = "net.mullvad.mullvadvpn";
    static final String LOCATION = "select_location_button_test_tag", CONNECT = "connect_button_test_tag", SEARCH = "select_location_search_button_test_tag",
        SCREEN = "select_location_screen_test_tag", INPUT = "search_location_input_test_tag", LOGIN = "login_input_test_tag";
    static class RemoteException extends java.io.IOException { RemoteException(String m) { super(m); } }
    /** Bringt nichts, es noch einmal zu versuchen: nicht installiert oder nicht angemeldet. */
    static final class FinalException extends RemoteException { FinalException(String m) { super(m); } }
    static volatile MullvadRemote instance;

    @Override protected void onServiceConnected() { instance = this; getSoftKeyboardController().setShowMode(SHOW_MODE_AUTO); Log.i(Engine.TAG, "BEDIENUNGSHILFE an"); Engine.get(this).notifyUi(); }
    @Override public boolean onUnbind(Intent i) { instance = null; return super.onUnbind(i); }
    @Override public void onDestroy() { instance = null; watching = false; super.onDestroy(); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    // ---------- Sitzung: solange wir Mullvad bedienen ----------
    private volatile boolean session, watching; private volatile Runnable stop; private volatile long acted;
    /** Der Nutzer ist selbst woanders hingegangen (Startbildschirm oder andere App). */
    volatile boolean left;
    /** Merkt sich einen Abbruch auch dann, wenn eine Netzabfrage die Unterbrechung verschluckt. */
    volatile boolean aborted;
    void go() throws InterruptedException { if (aborted) throw new InterruptedException("abgebrochen"); }
    private LinearLayout bar; private TextView barTitle, barText;
    private final Handler ui = new Handler(Looper.getMainLooper());

    /** Tastatur aus, Fernbedienung sperren, Fortschrittsbalken zeigen. "Zurueck" bricht ab. */
    void begin(Runnable onStop) {
        stop = onStop; left = aborted = false; acted = SystemClock.elapsedRealtime(); shown = 0;
        if (session) return;
        session = watching = true;
        ui.post(() -> {
            getSoftKeyboardController().setShowMode(SHOW_MODE_HIDDEN);
            filterKeys(true);
            if (bar != null) return;
            float dp = getResources().getDisplayMetrics().density;
            bar = new LinearLayout(this); bar.setOrientation(LinearLayout.VERTICAL); bar.setBackgroundColor(0xF20F2236); bar.setPadding((int) (48 * dp), (int) (14 * dp), (int) (48 * dp), (int) (22 * dp));
            barTitle = new TextView(this); barTitle.setTextSize(24); barTitle.setTextColor(0xFFFFCD2E); barTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); bar.addView(barTitle);
            barText = new TextView(this); barText.setTextSize(16); barText.setTextColor(0xFFF2F6FA); bar.addView(barText);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON, android.graphics.PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.BOTTOM;
            try { getSystemService(WindowManager.class).addView(bar, p); } catch (RuntimeException e) { Log.w(Engine.TAG, "Balken", e); bar = null; }
        });
        Thread t = new Thread(this::watch, "waechter"); t.setDaemon(true); t.start();
    }
    void end() {
        session = watching = false; stop = null;
        ui.post(() -> {
            getSoftKeyboardController().setShowMode(SHOW_MODE_AUTO);
            filterKeys(false);
            if (bar != null) { try { getSystemService(WindowManager.class).removeView(bar); } catch (RuntimeException ignored) { } bar = null; }
        });
    }
    void say(String title, String text) { ui.post(() -> { if (bar != null) { barTitle.setText(title); barText.setText(text); } }); }
    /** Beim Aufraeumen nach einem Abbruch nicht noch einmal abbrechen. */
    void quiet() { watching = aborted = false; stop = null; acted = SystemClock.elapsedRealtime(); }
    private void filterKeys(boolean on) {
        AccessibilityServiceInfo i = getServiceInfo(); if (i == null) return;
        i.flags = on ? i.flags | AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS : i.flags & ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        setServiceInfo(i);
    }
    @Override protected boolean onKeyEvent(KeyEvent e) {
        if (!session) return false;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_HOME:
                Runnable h = stop;
                if (e.getAction() == KeyEvent.ACTION_DOWN && h != null) userLeft("Home-Taste");
                return false;
            case KeyEvent.KEYCODE_BACK:
                Runnable r = stop;
                if (e.getAction() == KeyEvent.ACTION_UP && r != null) { Log.i(Engine.TAG, "Zurueck-Taste: Abbruch"); r.run(); }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_MENU:
                return true;
            default: return false;
        }
    }
    private volatile long shown; private String home;
    /** Startbildschirm oder fremde App im Vordergrund? Dann deren Name, sonst null. */
    private String away() {
        if (home == null) { android.content.pm.ResolveInfo ri = getPackageManager().resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0); home = ri == null || ri.activityInfo == null ? "" : ri.activityInfo.packageName; }
        String p = "";
        try { for (AccessibilityWindowInfo w : getWindows()) if (w.isActive() && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) { AccessibilityNodeInfo r = w.getRoot(); if (r != null && r.getPackageName() != null) p = r.getPackageName().toString(); } } catch (RuntimeException ignored) { }
        if (p.equals(PKG)) shown = SystemClock.elapsedRealtime();
        if (p.isEmpty() || p.equals(PKG) || p.equals(getPackageName())) return null;
        if (p.equals(home) || p.contains("launcher")) return p;
        return p.equals("android") || p.startsWith("com.amazon.") || p.startsWith("com.android.") || p.contains("inputmethod") || p.contains("ime") ? null : p;
    }
    private void userLeft(String p) { Runnable r = stop; if (r == null || left) return; left = true; Log.i(Engine.TAG, "verlassen: " + p); r.run(); }
    /** Merkt, wenn der Nutzer Mullvad verlaesst. Kurz nach eigenen Aktionen wird nicht geurteilt. */
    private void watch() {
        int seen = 0;
        while (watching && instance == this) {
            SystemClock.sleep(300);
            String p = away(); long since = SystemClock.elapsedRealtime() - acted;
            seen = p != null && since > 2500 && (shown > acted || since > 15000) ? seen + 1 : 0;
            if (seen >= 3 && watching) { userLeft(p); return; }
        }
    }
    /** Bevor Mullvad nach vorn geholt wird: Ist der Nutzer inzwischen woanders, lassen wir ihn dort. */
    private void checkAway() throws InterruptedException {
        if (!watching || shown <= acted) return;
        for (int i = 0; i < 3; i++) { if (away() == null) return; Thread.sleep(200); }
        userLeft("vor dem naechsten Server"); go();
    }

    /** Schaltet die eigene Bedienungshilfe wieder ein, z. B. nachdem die App zwangsweise beendet wurde. */
    static void enable(Context c) {
        if (instance != null || c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        ContentResolver r = c.getContentResolver(); String key = android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, me = c.getPackageName() + "/" + MullvadRemote.class.getName();
        String now = android.provider.Settings.Secure.getString(r, key); StringBuilder others = new StringBuilder();
        if (now != null) for (String s : now.split(":")) if (!s.isEmpty() && !s.startsWith(c.getPackageName() + "/")) others.append(s).append(':');
        // Nach einem Zwangsende gilt der Dienst als abgestuerzt. Erst echtes Ein- und Austragen loescht diesen Vermerk
        android.provider.Settings.Secure.putString(r, key, others + me);
        android.provider.Settings.Secure.putInt(r, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        for (int i = 0; i < 10 && instance == null; i++) SystemClock.sleep(100);
        if (instance != null) return;
        android.provider.Settings.Secure.putString(r, key, others.length() == 0 ? "" : others.substring(0, others.length() - 1));
        SystemClock.sleep(400);
        android.provider.Settings.Secure.putString(r, key, others + me);
        android.provider.Settings.Secure.putInt(r, android.provider.Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        Log.i(Engine.TAG, "BEDIENUNGSHILFE selbst eingeschaltet");
    }
    /** Genaue Ursache, wenn die Bedienungshilfe nicht laeuft. */
    static String whyOff(Context c) {
        if (c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            return "Die Bedienungshilfe ist aus, weil die Freigabe fehlt. Das passiert nach einer Neuinstallation. Gib sie einmal am Mac: Installationsskript starten oder im Terminal  adb shell pm grant " + c.getPackageName() + " android.permission.WRITE_SECURE_SETTINGS";
        return "Die Bedienungshilfe ist aus und startet nicht, obwohl die Freigabe da ist. Starte den Fire TV neu und versuche es noch einmal.";
    }
    static boolean installed(Context c) { return launch(c) != null; }
    private static Intent launch(Context c) {
        Intent i = c.getPackageManager().getLeanbackLaunchIntentForPackage(PKG);
        return i != null ? i : c.getPackageManager().getLaunchIntentForPackage(PKG);
    }
    static boolean vpnActive(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        for (Network n : cm.getAllNetworks()) { NetworkCapabilities k = cm.getNetworkCapabilities(n); if (k != null && k.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true; }
        return false;
    }

    /** Stellt den Server ein. Danach verbindet sich die Mullvad-App von selbst. */
    boolean select(String host) throws Exception {
        // Drueckt jemand mitten im Ablauf auf die Fernbedienung, landet das in der Mullvad-App: dann von vorn
        for (int i = 1; ; i++) try { return selectOnce(host); }
        catch (FinalException e) { throw e; }
        catch (RemoteException e) { if (i == 3) throw e; Log.i(Engine.TAG, "neuer Anlauf: " + e.getMessage()); Thread.sleep(500); }
    }
    private boolean selectOnce(String host) throws Exception {
        toMain();
        Predicate<AccessibilityNodeInfo> field = n -> n.isEditable() || tag(n, INPUT);
        if (!pressUntil(byTag(LOCATION), true, searchButton())) throw new RemoteException("Die Suche in der Mullvad-App wurde nicht gefunden. Vielleicht ist die Version zu alt.");
        if (!pressUntil(searchButton(), false, field)) throw new RemoteException("Das Suchfeld in der Mullvad-App wurde nicht gefunden.");
        Predicate<AccessibilityNodeInfo> row = n -> !n.isEditable() && n.getText() != null && n.getText().toString().trim().equalsIgnoreCase(host);
        for (int round = 0; round < 3; round++) {
            if (round > 0) type("");
            if (!type(host)) { Log.i(Engine.TAG, "Eingabe nicht angekommen, neuer Versuch"); continue; }
            if (await(row, 5000) == null) continue;
            Thread.sleep(200);
            return pressUntil(row, false, byTag(LOCATION));
        }
        if (find(n -> n.isEditable() && host.contentEquals(n.getText() == null ? "" : n.getText())) == null) throw new RemoteException("Die Eingabe in der Mullvad-App hat nicht geklappt.");
        Log.i(Engine.TAG, "nicht in der Liste: " + host);
        return false;
    }
    /** Schreibt ins Suchfeld und prueft, ob es dort auch steht. */
    private boolean type(String text) throws Exception {
        AccessibilityNodeInfo in = await(n -> can(n, AccessibilityNodeInfo.ACTION_SET_TEXT), 4000);
        if (in == null) return false;
        Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        in.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
        return text.isEmpty() || await(n -> n.isEditable() && n.getText() != null && n.getText().toString().trim().equalsIgnoreCase(text), 2500) != null;
    }
    /** Drueckt und wartet auf die naechste Seite. Kommt sie nicht, wird noch einmal gedrueckt. */
    private boolean pressUntil(Predicate<AccessibilityNodeInfo> button, boolean inside, Predicate<AccessibilityNodeInfo> next) throws Exception {
        for (int i = 0; i < 3; i++) {
            if (i > 0 && find(button) == null) return await(next, 6000) != null;
            press(button, inside);
            if (await(next, 3000) != null) return true;
            // Verdeckt trotzdem eine Tastatur die Seite, schliesst "Zurueck" nur sie
            if (!inside && keyboardOpen()) { Log.i(Engine.TAG, "Tastatur im Weg"); performGlobalAction(GLOBAL_ACTION_BACK); }
            if (await(next, 4000) != null) return true;
        }
        return false;
    }
    void disconnect() throws Exception {
        if (!vpnActive(this)) return;
        toMain(); press(byTag(CONNECT), true);
        for (int i = 0; i < 60 && vpnActive(this); i++) Thread.sleep(100);
        Thread.sleep(500);
    }
    void connect() throws Exception { if (!vpnActive(this)) { toMain(); press(byTag(CONNECT), true); } }
    /** Text auf dem Ortsknopf der Mullvad-App. */
    String shownServer() throws Exception {
        AccessibilityNodeInfo n = await(byTag(LOCATION), 3000); StringBuilder b = new StringBuilder(); texts(n, b); return b.toString().trim();
    }

    /** Zur Startseite der Mullvad-App. Nie ueber "Zurueck": das kann auf dem Startbildschirm des Fire TV enden. */
    private void toMain() throws Exception {
        Intent i = launch(this);
        if (i == null) throw new FinalException("Die Mullvad-App ist auf diesem Fire TV nicht installiert.");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        go();
        if (find(byTag(LOCATION)) != null) return;
        checkAway();
        open(i);
        long start = SystemClock.elapsedRealtime(), last = start; int fresh = 0;
        while (SystemClock.elapsedRealtime() - start < 45000) {
            go();
            if (find(byTag(LOCATION)) != null) return;
            if (find(byTag(LOGIN)) != null) throw new FinalException("Du bist in der Mullvad-App nicht angemeldet.");
            long since = SystemClock.elapsedRealtime() - last;
            boolean inside = find(n -> tag(n, SCREEN) || tag(n, INPUT) || n.isEditable()) != null, visible = inside || !roots().isEmpty();
            if (visible && since > (inside ? 1500 : 9000) && fresh < 4) {
                // Eine andere Seite ist offen: Mullvad frisch auf der Startseite oeffnen. Das VPN laeuft dabei weiter
                Log.i(Engine.TAG, "Mullvad frisch oeffnen"); fresh++;
                open(new Intent(i).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)); last = SystemClock.elapsedRealtime();
            } else if (!visible && since > 7000) { open(i); last = SystemClock.elapsedRealtime(); }
            Thread.sleep(150);
        }
        throw new RemoteException("Die Startseite der Mullvad-App wurde nicht gefunden. Öffne sie einmal selbst und schließe offene Hinweise.");
    }
    private void open(Intent i) { acted = SystemClock.elapsedRealtime(); startActivity(i); }
    /** In der TV-Ansicht hat der Suchknopf keine Kennung, dort hilft seine Beschriftung in der Sprache der App. */
    private Predicate<AccessibilityNodeInfo> searchButton() {
        Set<String> names = new HashSet<>(Arrays.asList("search", "suche", "suchen"));
        try {
            Resources r = new Resources(getPackageManager().getResourcesForApplication(PKG));
            if (r.text("search") != null) names.add(r.text("search").toLowerCase(Locale.ROOT));
        } catch (Exception ignored) { }
        return n -> tag(n, SEARCH) || (n.getContentDescription() != null && !n.isEditable() && names.contains(n.getContentDescription().toString().trim().toLowerCase(Locale.ROOT)));
    }
    private static final class Resources {
        final android.content.res.Resources r; Resources(android.content.res.Resources r) { this.r = r; }
        String text(String name) { int id = r.getIdentifier(name, "string", PKG); return id == 0 ? null : r.getString(id); }
    }
    /** Zum Startbildschirm. Gleich nach einem App-Wechsel geht das manchmal unter, darum wird nachgesehen. */
    void goHome() throws InterruptedException {
        for (int i = 0; i < 4; i++) {
            performGlobalAction(GLOBAL_ACTION_HOME); Thread.sleep(900);
            if (roots().isEmpty()) { Thread.sleep(700); if (roots().isEmpty()) return; }
            Log.i(Engine.TAG, "Mullvad noch vorn, noch einmal Home");
        }
    }
    private boolean keyboardOpen() { for (AccessibilityWindowInfo w : getWindows()) if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return true; return false; }

    // ---- Knoten finden und druecken ----
    private List<AccessibilityNodeInfo> roots() {
        List<AccessibilityNodeInfo> l = new ArrayList<>();
        AccessibilityNodeInfo a = getRootInActiveWindow();
        if (ours(a)) l.add(a);
        for (AccessibilityWindowInfo w : getWindows()) { AccessibilityNodeInfo r = w.getRoot(); if (ours(r) && !r.equals(a)) l.add(r); }
        return l;
    }
    private static boolean ours(AccessibilityNodeInfo n) { return n != null && PKG.contentEquals(n.getPackageName() == null ? "" : n.getPackageName()); }
    static boolean tag(AccessibilityNodeInfo n, String t) { String v = n.getViewIdResourceName(); return v != null && (v.equals(t) || v.endsWith("/" + t)); }
    private static Predicate<AccessibilityNodeInfo> byTag(String t) { return n -> tag(n, t); }
    static boolean can(AccessibilityNodeInfo n, int action) { for (AccessibilityNodeInfo.AccessibilityAction a : n.getActionList()) if (a.getId() == action) return true; return false; }
    AccessibilityNodeInfo find(Predicate<AccessibilityNodeInfo> p) { for (AccessibilityNodeInfo r : roots()) { AccessibilityNodeInfo n = dfs(r, p); if (n != null) return n; } return null; }
    private static AccessibilityNodeInfo dfs(AccessibilityNodeInfo n, Predicate<AccessibilityNodeInfo> p) {
        if (n == null) return null;
        if (p.test(n)) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo r = dfs(n.getChild(i), p); if (r != null) return r; }
        return null;
    }
    AccessibilityNodeInfo await(Predicate<AccessibilityNodeInfo> p, long ms) throws InterruptedException {
        long end = SystemClock.elapsedRealtime() + ms;
        do { AccessibilityNodeInfo n = find(p); if (n != null) return n; go(); Thread.sleep(100); } while (SystemClock.elapsedRealtime() < end);
        return null;
    }
    /** Drueckt einen Knopf. Baut sich die Seite gerade um, wird er neu gesucht und noch einmal gedrueckt. */
    private void press(Predicate<AccessibilityNodeInfo> p, boolean inside) throws Exception {
        RemoteException last = null;
        for (int i = 0; i < 5; i++) {
            AccessibilityNodeInfo n = await(p, 1200);
            if (n != null) try { if (inside) clickInside(n); else clickOutside(n); return; } catch (RemoteException e) { last = e; }
            Thread.sleep(250);
        }
        throw last != null ? last : new RemoteException("Ein Knopf in der Mullvad-App wurde nicht gefunden.");
    }
    static void clickInside(AccessibilityNodeInfo n) throws RemoteException {
        AccessibilityNodeInfo c = dfs(n, x -> x.isClickable() && x.isEnabled());
        if (c == null) { clickOutside(n); return; }
        if (!c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) throw new RemoteException("Ein Knopf in der Mullvad-App reagiert nicht.");
    }
    static void clickOutside(AccessibilityNodeInfo n) throws RemoteException {
        for (AccessibilityNodeInfo x = n; x != null; x = x.getParent()) if (x.isClickable() && x.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
        throw new RemoteException("Ein Knopf in der Mullvad-App reagiert nicht.");
    }
    private static void texts(AccessibilityNodeInfo n, StringBuilder b) { if (n == null) return; if (n.getText() != null) b.append(n.getText()).append(' '); for (int i = 0; i < n.getChildCount(); i++) texts(n.getChild(i), b); }
}
