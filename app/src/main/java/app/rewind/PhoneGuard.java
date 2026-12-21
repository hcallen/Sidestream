package app.rewind;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.LongSupplier;

/**
 * The phone page's checks on who is asking and what they send: only the home network, only this
 * page's own origin, whole requests within a time limit, and no JSON nested deep enough to
 * overflow the stack. Also the plumbing under them (the port, the waiting for callers, the request
 * threads, big texts read and sent). Nothing from Android in here, so the tests run it as it is.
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

    /**
     * Whether a browser says the request comes from another site: a link, picture or form on a page from somewhere
     * else. Sec-Fetch-Site says so in today's browsers: the page's own requests are "same-origin"; an address typed,
     * a bookmark, the QR code or a link opened from an app are "none"; "same-site" is another server on the TV's own
     * address (another port), which {@link #sameOrigin} counts as another site too. Older browsers send only a
     * Referer, and only when the page that linked here allows it (this page asks for none). Another TV and tools
     * like curl send neither: they're let in, as before.
     */
    static boolean fromAnotherSite(String fetchSite, String referer, String hostHeader, String self) {
        if (fetchSite != null && !fetchSite.trim().isEmpty()) {
            String site = fetchSite.trim().toLowerCase(Locale.ROOT);
            return site.equals("cross-site") || site.equals("same-site");
        }
        if (referer == null || referer.trim().isEmpty()) return false;
        try {
            java.net.URI from = new java.net.URI(referer.trim());
            String scheme = from.getScheme() == null ? "" : from.getScheme().toLowerCase(Locale.ROOT);
            // Only a web page is another site; an app that opened the link (android-app://…) isn't one.
            if ((!scheme.equals("http") && !scheme.equals("https")) || from.getRawAuthority() == null) return false;
            return !sameOrigin(scheme + "://" + from.getRawAuthority(), hostHeader, self);
        } catch (java.net.URISyntaxException e) {
            return false; // no address a browser would send
        }
    }

    /**
     * What anyone may link to or show from another site: the page itself (a link to it just opens it) and its
     * pictures. Everything else either does something (a network scan, a backup made) or tells what's on this TV.
     */
    static boolean openToLinks(String route) {
        return route == null || route.isEmpty() || route.equals("/") || route.equals("/icon.png") || route.startsWith("/favicon/");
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

    /**
     * Exactly `len` bytes of body, or null when the connection ended before they all came. Read straight into one
     * array of that size: a buffer that grows and is copied out would hold a big backup two or three times over.
     */
    static byte[] readBody(InputStream in, int len, long deadline, LongSupplier clock) throws IOException {
        byte[] body = new byte[len];
        int got = 0;
        while (got < len) {
            int n = in.read(body, got, Math.min(16384, len - got));
            if (n < 0) return null;
            inTime(deadline, clock);
            got += n;
        }
        return body;
    }

    /** The same as text (UTF-8), decoded once; the bytes are let go as soon as it's made. Null when cut short. */
    static String readText(InputStream in, int len, long deadline, LongSupplier clock) throws IOException {
        byte[] body = readBody(in, len, deadline, clock);
        return body == null ? null : new String(body, StandardCharsets.UTF_8);
    }

    /**
     * Everything up to the end of `in` as UTF-8 text, refused past `max` bytes. `expected` is the length the sender
     * gave (-1 when it gave none): the buffer starts at that size, so it isn't copied as it grows, and the text is
     * decoded straight from it.
     */
    static String readAll(InputStream in, long expected, int max) throws IOException {
        if (expected > max) throw new Http.TooLarge();
        try (InputStream src = in) {
            return Http.readAll(src, max, expected).toString("UTF-8");
        }
    }

    /** How many bytes {@code text} takes as UTF-8, counted the way {@link #writeUtf8} writes it (no copy made). */
    static long utf8Length(String text) throws IOException {
        return utf8(text, null);
    }

    /** Writes {@code text} as UTF-8 a piece at a time, without a copy of it all as bytes first. */
    static void writeUtf8(String text, OutputStream out) throws IOException {
        utf8(text, out);
    }

    /** Both of the above with one encoder, so the length sent always matches what follows (a lone surrogate is a "?"). */
    private static long utf8(String text, OutputStream out) throws IOException {
        java.nio.charset.CharsetEncoder enc = StandardCharsets.UTF_8.newEncoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPLACE)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPLACE);
        java.nio.CharBuffer chars = java.nio.CharBuffer.wrap(text);
        java.nio.ByteBuffer bytes = java.nio.ByteBuffer.allocate(16384);
        long total = 0;
        boolean ending = false;
        while (true) {
            java.nio.charset.CoderResult r = ending ? enc.flush(bytes) : enc.encode(chars, bytes, true);
            total += bytes.position();
            if (out != null) out.write(bytes.array(), 0, bytes.position());
            bytes.clear();
            if (r.isOverflow()) continue;
            if (ending) return total;
            ending = true;
        }
    }

    static final int TOO_LARGE = -1;

    // ---------------- the server underneath ----------------

    /**
     * The first of the ports `first` to `last` that's free, bound; null when none is. A socket that couldn't have its
     * port is closed before the next is tried, so ten busy ports don't leave ten open sockets behind.
     */
    static ServerSocket firstFree(int first, int last, java.util.concurrent.Callable<ServerSocket> make) {
        for (int p = first; p <= last; p++) {
            ServerSocket ss = null;
            try {
                ss = make.call();
                ss.setReuseAddress(true);
                ss.bind(new InetSocketAddress(p));
                return ss;
            } catch (Exception busy) {
                if (ss != null) try {
                    ss.close();
                } catch (IOException ignored) {
                }
            }
        }
        return null;
    }

    /** What's done with each caller let in. */
    interface Caller {
        void take(Socket c) throws IOException;
    }

    /**
     * Takes callers until {@code running} says stop or the socket is closed. A failure that keeps coming back (no file
     * handles left, say) waits a little longer each time, up to {@code wait}'s cap, instead of spinning a core at full
     * speed; the first caller taken after it brings the wait back to the short one.
     */
    static void accept(ServerSocket s, java.util.function.BooleanSupplier running, Caller each, Workers.Backoff wait) {
        while (running.getAsBoolean() && !s.isClosed()) {
            Socket c;
            try {
                c = s.accept();
            } catch (Exception e) {
                if (s.isClosed() || !wait.pause()) break;
                continue;
            }
            wait.worked();
            try {
                each.take(c);
            } catch (Exception e) {
                try {
                    c.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * Threads for requests: {@code threads} at once, {@code waiting} more in line, the rest turned away rather than
     * piling up. They end after {@code idleSeconds} with nothing to do, so a page opened once doesn't keep them for
     * good (the app's shared kind of pool: {@link Workers#make}).
     */
    static ThreadPoolExecutor pool(int threads, int waiting, int idleSeconds, String name) {
        return Workers.make(threads, name, waiting, idleSeconds);
    }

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
