package app.vpnturbo;
/** Echte Adressen (ausgelieferte App). */
final class Hosts {
    /** Nur in der Testversion belegt. */
    static boolean broken(String what) { return false; }
    /** Der erste ist der Standard von Mullvad. */
    static final String[][] DNS = {{"Mullvad (Standard)", "10.64.0.1", "53"}, {"Cloudflare", "1.1.1.1", "53"}, {"Google", "8.8.8.8", "53"}, {"Quad9", "9.9.9.9", "53"}, {"AdGuard", "94.140.14.14", "53"}};
    static final String[] DNS_PROBE = {"192.0.2.53", "53"}; static final int DNS_TCP = 443;
    static final String API = "https://api.mullvad.net";
    static final String CHECK = "https://am.i.mullvad.net/json";
    static final String SPEED_LIST = "https://librespeed.org/backend-servers/servers.php";
    static final String MULLVAD_GATEWAY = "10.64.0.1", PUBLIC_IP = "1.1.1.1", DNS_NAME = "*.librespeed.org";
    static final String UPDATE = "https://github.com/HumptyDumpty9001/Turbo-test/releases/download/latest/version.json";
}
