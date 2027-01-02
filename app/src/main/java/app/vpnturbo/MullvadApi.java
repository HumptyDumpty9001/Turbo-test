package app.vpnturbo;
import java.io.*;
import java.util.*;
import org.json.*;
/** Oeffentliche Listen: Mullvad-Server und Speedtest-Gegenstellen. */
final class MullvadApi {
    static class ApiException extends IOException { ApiException(String m) { super(m); } }
    static List<Relay> relays(String base) throws IOException, JSONException {
        JSONArray a = new JSONArray(http(base + "/www/relays/wireguard/"));
        List<Relay> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            if (!o.optBoolean("active") || !"wireguard".equals(o.optString("type"))) continue;
            Relay r = new Relay();
            r.host = o.getString("hostname"); r.country = o.optString("country_name"); r.countryCode = o.optString("country_code");
            r.city = o.optString("city_name"); r.provider = o.optString("provider"); r.gbps = o.optInt("network_port_speed");
            r.ip = o.getString("ipv4_addr_in"); r.pubkey = o.getString("pubkey");
            out.add(r);
        }
        if (out.isEmpty()) throw new ApiException("Mullvad meldet keine aktiven Server.");
        return out;
    }
    static List<SpeedTest.Target> targets(String listUrl) throws IOException, JSONException {
        JSONArray a = new JSONArray(http(listUrl));
        List<SpeedTest.Target> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            String s = o.getString("server");
            if (s.startsWith("//")) s = "https:" + s;
            if (!s.endsWith("/")) s += "/";
            out.add(target(o.optString("name"), s + o.getString("dlURL"), s + o.getString("ulURL"), s + o.getString("pingURL")));
        }
        return out;
    }
    static List<SpeedTest.Target> defaultTargets() {
        String f = "https://fra.speedtest.clouvider.net/backend/", p = "https://speedtest.cesnet.cz/backend/", a = "https://ams.speedtest.clouvider.net/backend/";
        List<SpeedTest.Target> l = new ArrayList<>();
        for (String[] x : new String[][]{{"Frankfurt", f}, {"Prag", p}, {"Amsterdam", a}})
            l.add(target(x[0], x[1] + "garbage.php", x[1] + "empty.php", x[1] + "empty.php"));
        return l;
    }
    private static SpeedTest.Target target(String n, String d, String u, String p) {
        SpeedTest.Target t = new SpeedTest.Target(); t.name = n; t.dl = d; t.ul = u; t.ping = p; return t;
    }
    static String http(String url) throws IOException { return http(url, 12000); }
    static String http(String url, int timeout) throws IOException { return Net.text(url, timeout); }
}
