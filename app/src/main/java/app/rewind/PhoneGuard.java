package app.rewind;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * The phone page's checks on who is asking and what they send: only the home network, only this
 * page's own origin, whole requests within a time limit, and no JSON nested deep enough to
 * overflow the stack. Nothing from Android in here, so the tests run it as it is.
 */
final class PhoneGuard {
    /** Deeper JSON than this is refused: the parser goes one call deeper per level. */
    static final int MAX_DEPTH = 64;
    /** Sent with every answer: no guessing of types, no showing the page inside another site, no address passed on. */
    static final String HEADERS = "X-Content-Type-Options: nosniff\r\nContent-Security-Policy: frame-ancestors 'none'\r\n"
            + "X-Frame-Options: DENY\r\nReferrer-Policy: no-referrer\r\n";

    private PhoneGuard() {
    }

    /** An IPv4 address in the private home ranges (RFC 1918), a mesh router's 100.64.0.0/10, or beside `self` in its /24. */
    static boolean lanIp(String ip, String self) {
        if (ip == null || !ip.matches("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}")) return false;
        String[] parts = ip.split("\\.");
        int[] oct = new int[4];
        for (int i = 0; i < 4; i++) {
            oct[i] = Integer.parseInt(parts[i]);
            if (oct[i] > 255) return false;
        }
        if (oct[0] == 10
                || (oct[0] == 172 && oct[1] >= 16 && oct[1] <= 31)
                || (oct[0] == 192 && oct[1] == 168)
                || (oct[0] == 100 && oct[1] >= 64 && oct[1] <= 127)) return true;
        return self != null && self.matches("\\d+\\.\\d+\\.\\d+\\.\\d+") && ip.startsWith(self.substring(0, self.lastIndexOf('.') + 1));
    }

    /** Whether a connection comes from the home network (or this TV itself), not from the internet side. */
    static boolean fromHome(InetAddress a, String self) {
        if (a == null) return false;
        a = unmapped(a);
        if (a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress()) return true;
        if (a instanceof Inet4Address) return lanIp(a.getHostAddress(), self);
        return (a.getAddress()[0] & 0xfe) == 0xfc; // IPv6 addresses kept inside a home (fc00::/7)
    }

    /** An IPv4 address that came in through the IPv6 socket (::ffff:a.b.c.d) as the IPv4 address it is. */
    static InetAddress unmapped(InetAddress a) {
        byte[] b = a.getAddress();
        if (b.length != 16) return a;
        for (int i = 0; i < 10; i++) if (b[i] != 0) return a;
        if (b[10] != (byte) 0xff || b[11] != (byte) 0xff) return a;
        try {
            return InetAddress.getByAddress(java.util.Arrays.copyOfRange(b, 12, 16));
        } catch (java.net.UnknownHostException never) {
            return a;
        }
    }

    /** A Host header (or an Origin's host) that names this TV on the home network: stops DNS rebinding. */
    static boolean allowedHost(String hostPort, String self) {
        if (hostPort == null || hostPort.trim().isEmpty()) return false;
        String host = hostPort.trim().toLowerCase(Locale.ROOT);
        int colon = host.lastIndexOf(':');
        if (colon > 0 && !host.endsWith("]")) host = host.substring(0, colon);
        if (host.equals("localhost") || host.equals("127.0.0.1")) return true;
        return lanIp(host, self) || (self != null && self.equalsIgnoreCase(host));
    }

    /** No Origin (curl, another TV) or this page's own: scheme, host and port all the same as Host. */
    static boolean sameOrigin(String origin, String hostHeader, String self) {
        if (origin == null || origin.isEmpty()) return true;
        if ("null".equalsIgnoreCase(origin.trim())) return false;
        try {
            String oh = new java.net.URI(origin.trim()).getHost();
            if (oh == null || !allowedHost(oh, self)) return false;
            // Another server on the TV's address (a different port) is another site.
            return origin.trim().replaceFirst("/+$", "").equalsIgnoreCase("http://" + hostHeader.trim());
        } catch (Exception e) {
            return false;
        }
    }

    /** Whether a request may be answered at all. Every browser and tool sends Host; one without it is refused. */
    static boolean allowed(String hostHeader, String origin, String self) {
        return allowedHost(hostHeader, self) && sameOrigin(origin, hostHeader, self);
    }

    /** Whether JSON text nests objects and lists deeper than {@link #MAX_DEPTH} (brackets inside strings don't count). */
    static boolean tooDeep(String json) {
        int depth = 0;
        boolean quoted = false;
        for (int i = 0, n = json.length(); i < n; i++) {
            char ch = json.charAt(i);
            if (quoted) {
                if (ch == '\\') i++;
                else if (ch == '"') quoted = false;
            } else if (ch == '"') quoted = true;
            else if (ch == '{' || ch == '[') {
                if (++depth > MAX_DEPTH) return true;
            } else if (ch == '}' || ch == ']') depth--;
        }
        return false;
    }

    /** A request's JSON body as an object; text nested too deep is refused before the parser sees it. */
    static JSONObject json(String text) throws JSONException {
        if (tooDeep(text)) throw new JSONException("Nested too deep");
        return new JSONObject(text);
    }

    private static void inTime(long deadline, LongSupplier clock) throws IOException {
        if (clock.getAsLong() > deadline) throw new IOException("Request took too long");
    }

    /** One header line, at most `max` bytes, null at the end of the stream. `deadline` is on `clock` (milliseconds). */
    static String readLine(InputStream in, int max, long deadline, LongSupplier clock) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int ch;
        while ((ch = in.read()) >= 0 && ch != '\n') {
            inTime(deadline, clock);
            if (ch != '\r') {
                if (b.size() >= max) throw new IOException("Header line too long");
                b.write(ch);
            }
        }
        return ch < 0 && b.size() == 0 ? null : b.toString("UTF-8");
    }

    /** Exactly `len` bytes of body, or null when the connection ended before they all came. */
    static byte[] readBody(InputStream in, int len, long deadline, LongSupplier clock) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream(Math.min(len, 16384));
        byte[] chunk = new byte[16384];
        int rem = len;
        while (rem > 0) {
            int n = in.read(chunk, 0, Math.min(chunk.length, rem));
            if (n < 0) return null;
            inTime(deadline, clock);
            body.write(chunk, 0, n);
            rem -= n;
        }
        return body.toByteArray();
    }

    static final int TOO_LARGE = -1;

    /** How long a request says its body is: {@link #TOO_LARGE} over {@code max}. Throws NumberFormatException when it's no length. */
    static int bodyLength(String said, int max) {
        long n = Long.parseLong(said.trim());
        if (n < 0) throw new NumberFormatException("under 0");
        return n > max ? TOO_LARGE : (int) n;
    }

    /** Whether a request failed because of what it sent (broken JSON, a bad % code): it's told so, not just cut off. */
    static boolean badRequest(Exception e) {
        return e instanceof IllegalArgumentException || e instanceof org.json.JSONException;
    }

    /** What's asked of the page ("", "/now"…), under either of its path names; null for anything else. */
    static String route(String path) {
        for (String key : new String[]{PhoneLink.KEY, PhoneLink.FIRST_KEY}) {
            String base = "/" + key;
            if (path.equals(base) || path.startsWith(base + "/")) return path.substring(base.length());
        }
        return null;
    }
}
