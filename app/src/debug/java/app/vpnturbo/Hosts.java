package app.vpnturbo;
/** Testaufbau: alles auf dem Rechner, auf dem der Emulator laeuft. */
final class Hosts {
    /** Vom Test vorgetaeuschter Ausfall, z. B. "verbinden:mock-b". */
    static volatile String fail = "";
    static boolean broken(String what) { return what.equals(fail); }
    /** Der erste ist der Standard von Mullvad. */
    static final String[][] DNS = {{"Mullvad (Standard)", "10.0.2.2", "5300"}, {"Cloudflare", "10.0.2.2", "5301"}, {"Google", "10.0.2.2", "5302"}, {"Quad9", "10.0.2.2", "5303"}, {"AdGuard", "10.0.2.2", "5304"}};
    static final String[] DNS_PROBE = {"10.0.2.2", "5399"}; static final int DNS_TCP = 8080;
    static final String API = "http://10.0.2.2:8080";
    static final String CHECK = "http://10.0.2.2:8080/json";
    static final String SPEED_LIST = "http://10.0.2.2:8080/servers.php";
    static final String MULLVAD_GATEWAY = "10.64.0.1", PUBLIC_IP = "10.0.2.2", DNS_NAME = "localhost";
    static final String UPDATE = "http://10.0.2.2:8080/version.json";
}
