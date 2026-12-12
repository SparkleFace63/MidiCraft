package com.midicraft.util;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;

/**
 * Opens player-supplied download links safely.
 *
 * Players can give any URL to {@code /midi suggest}, and the server downloads it.
 * Without checks, a player could point it at addresses only the server can reach
 * (its own machine, the hosting network, the database server). This only allows
 * public http/https addresses and re-checks every redirect.
 */
public final class SafeDownload {

    private static final int MAX_REDIRECTS = 5;

    private SafeDownload() {}

    public static HttpURLConnection open(String url) throws IOException {
        String current = url;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            URL u = URI.create(current).toURL();
            String protocol = u.getProtocol().toLowerCase();
            if (!protocol.equals("http") && !protocol.equals("https"))
                throw new IOException("only http:// and https:// links are allowed");
            checkPublicHost(u.getHost());

            HttpURLConnection conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(30_000);
            conn.setInstanceFollowRedirects(false); // we follow them ourselves, checking each one
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            conn.connect();

            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String next = conn.getHeaderField("Location");
                conn.disconnect();
                if (next == null) throw new IOException("redirect without a target");
                current = URI.create(current).resolve(next).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("too many redirects");
    }

    private static void checkPublicHost(String host) throws IOException {
        if (host == null || host.isBlank()) throw new IOException("the link has no host");
        for (InetAddress a : InetAddress.getAllByName(host)) {
            if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isSiteLocalAddress()
                    || a.isLinkLocalAddress() || a.isMulticastAddress() || isUniqueLocalV6(a)
                    || isCarrierNat(a))
                throw new IOException("that address isn't allowed");
        }
    }

    private static boolean isUniqueLocalV6(InetAddress a) {
        byte[] b = a.getAddress();
        return b.length == 16 && (b[0] & 0xFE) == 0xFC; // fc00::/7
    }

    private static boolean isCarrierNat(InetAddress a) {
        byte[] b = a.getAddress();
        return b.length == 4 && (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64; // 100.64.0.0/10
    }
}
