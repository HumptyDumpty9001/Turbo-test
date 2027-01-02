package app.vpnturbo;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.net.ssl.*;
/** Schlanke HTTP-Abfrage mit eigener Verbindung. Androids eingebaute laesst nach jedem VPN-Wechsel einen Hintergrund-Thread stehen. */
final class Net {
    static final class Answer implements Closeable {
        Socket socket; int code; InputStream body;
        @Override public void close() throws IOException { socket.close(); }
    }
    static Socket connect(URL u, int timeout, int sendBuffer, Collection<Closeable> open) throws IOException {
        int port = u.getPort() > 0 ? u.getPort() : u.getDefaultPort();
        Socket s = new Socket();
        if (open != null) open.add(s);
        try {
            if (sendBuffer > 0) s.setSendBufferSize(sendBuffer);
            s.connect(new InetSocketAddress(u.getHost(), port), timeout);
            s.setSoTimeout(timeout);
            if (!u.getProtocol().equals("https")) return s;
            SSLSocket x = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(s, u.getHost(), port, true);
            SSLParameters p = x.getSSLParameters(); p.setEndpointIdentificationAlgorithm("HTTPS"); x.setSSLParameters(p);
            x.startHandshake();
            return x;
        } catch (IOException | RuntimeException e) { s.close(); throw e instanceof IOException ? (IOException) e : new IOException(e); }
    }
    static Answer get(String url, int timeout, Collection<Closeable> open) throws IOException {
        for (int hop = 0; hop < 6; hop++) {
            URL u = new URL(url);
            Answer a = new Answer(); a.socket = connect(u, timeout, 0, open);
            boolean keep = false;
            try {
                String path = u.getFile().isEmpty() ? "/" : u.getFile();
                a.socket.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: " + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "")
                    + "\r\nUser-Agent: VpnTurbo\r\nAccept: */*\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
                InputStream in = new BufferedInputStream(a.socket.getInputStream(), 65536);
                String[] first = line(in).split(" ");
                if (first.length < 2) throw new IOException("Keine HTTP-Antwort");
                a.code = Integer.parseInt(first[1]);
                String to = null; boolean chunked = false; long len = -1;
                for (String l; !(l = line(in)).isEmpty(); ) {
                    int c = l.indexOf(':'); if (c < 0) continue;
                    String k = l.substring(0, c).trim().toLowerCase(Locale.ROOT), v = l.substring(c + 1).trim();
                    if (k.equals("location")) to = v;
                    if (k.equals("transfer-encoding")) chunked = v.toLowerCase(Locale.ROOT).contains("chunked");
                    if (k.equals("content-length")) len = Long.parseLong(v);
                }
                if (a.code >= 300 && a.code < 400 && to != null) {
                    String next = new URL(u, to).toString();
                    if (u.getProtocol().equals("https") && !next.startsWith("https:")) throw new IOException("Unsichere Weiterleitung");
                    url = next; continue;
                }
                a.body = chunked ? new Chunked(in) : len >= 0 ? new Limited(in, len) : in;
                keep = true; return a;
            } catch (NumberFormatException e) { throw new IOException(e); }
            finally { if (!keep) a.close(); if (!keep && open != null) open.remove(a.socket); }
        }
        throw new IOException("Zu viele Weiterleitungen");
    }
    static String text(String url, int timeout) throws IOException {
        try (Answer a = get(url, timeout, null)) {
            if (a.code >= 400) throw new MullvadApi.ApiException("Der Server antwortet mit Fehler " + a.code + ".");
            ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[16384];
            for (int n; (n = a.body.read(b)) > 0; ) o.write(b, 0, n);
            return o.toString("UTF-8");
        }
    }
    static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) { if (c < 0) throw new EOFException(); if (c != '\r') b.append((char) c); if (b.length() > 16384) throw new IOException("Zeile zu lang"); }
        return b.toString();
    }
    private static final class Limited extends InputStream {
        final InputStream in; long left; Limited(InputStream i, long n) { in = i; left = n; }
        @Override public int read() throws IOException { byte[] b = new byte[1]; return read(b, 0, 1) < 0 ? -1 : b[0] & 255; }
        @Override public int read(byte[] b, int o, int n) throws IOException { if (left <= 0) return -1; int r = in.read(b, o, (int) Math.min(n, left)); if (r < 0) throw new EOFException(); left -= r; return r; }
    }
    private static final class Chunked extends InputStream {
        final InputStream in; long left; boolean first = true, end; Chunked(InputStream i) { in = i; }
        @Override public int read() throws IOException { byte[] b = new byte[1]; return read(b, 0, 1) < 0 ? -1 : b[0] & 255; }
        @Override public int read(byte[] b, int o, int n) throws IOException {
            if (end) return -1;
            if (left == 0) {
                if (!first) line(in);
                first = false; String l = line(in); int c = l.indexOf(';');
                try { left = Long.parseLong((c < 0 ? l : l.substring(0, c)).trim(), 16); } catch (NumberFormatException e) { throw new IOException(e); }
                if (left == 0) { end = true; return -1; }
            }
            int r = in.read(b, o, (int) Math.min(n, left)); if (r < 0) throw new EOFException(); left -= r; return r;
        }
    }
}
