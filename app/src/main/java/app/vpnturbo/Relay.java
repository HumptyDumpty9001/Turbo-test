package app.vpnturbo;
/** Ein Mullvad-WireGuard-Server samt Messwerten. */
final class Relay {
    String host, country, countryCode, city, provider, ip, pubkey;
    int gbps;
    double rtt = -1, down = -1, up = -1;
    /** Pingreihe durch den Tunnel: Verlust in Prozent und Schwankung in ms, -1 = nicht messbar. */
    double loss = -1, jitter = -1;
    String cityKey() { return countryCode + "|" + city; }
    String groupKey() { return cityKey() + "|" + provider + "|" + gbps; }
    boolean ok() { return down > 0 && up > 0; }
}
