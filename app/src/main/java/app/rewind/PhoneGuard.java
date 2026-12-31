package app.rewind;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * The phone page's checks on who is asking and what they send: only the TV's own network, only once
 * it's turned on (and unlocked: {@link WebAccess}), only this page's own origin, whole requests within a time limit, and no JSON nested deep enough to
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

    /**
     * Whether a connection comes from the network this TV itself is on (or from this TV), never over a VPN, be it on
     * this TV or on the router (owner, 2026-12-29). A router that gives its VPN's devices addresses of the home
     * network itself can't be told from having them at home.
     *
     * @param own this TV's address the connection came in on
     */
    static boolean fromHome(InetAddress from, InetAddress own) {
        if (from == null || own == null) return false;
        InetAddress a = unmapped(from), at = unmapped(own);
        if (a.isLoopbackAddress()) return true;
        try {
            NetworkInterface network = NetworkInterface.getByInetAddress(at);
            if (network == null) return false;
            for (InterfaceAddress mine : network.getInterfaceAddresses())
                if (at.equals(mine.getAddress()) && fromHome(a, at, network.getName(), mine.getNetworkPrefixLength())) return true;
        } catch (IOException notTold) {
            // can't be told: not answered
        }
        return false;
    }

    /** The same, with the name of the network interface that has {@code own}, and the size of its network. */
    static boolean fromHome(InetAddress from, InetAddress own, String at, int prefix) {
        return !vpn(at) && inNetwork(from.getAddress(), own.getAddress(), prefix);
    }

    /**
     * Whether {@code ip} is another device on a network this TV itself is on (cable or Wi-Fi), for what this TV sends or
     * asks by itself: the same rule as for callers ({@link #fromHome}), so no address of a VPN or of another network.
     */
    static boolean homeIp(String ip) {
        if (!lanIp(ip, ip)) return false; // an IPv4 address in numbers: no name is looked up below
        try {
            List<Network> mine = new ArrayList<>();
            for (NetworkInterface at : java.util.Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!at.isUp() || at.isLoopback()) continue;
                for (InterfaceAddress own : at.getInterfaceAddresses()) mine.add(new Network(at.getName(), own.getAddress(), own.getNetworkPrefixLength()));
            }
            return homeIp(InetAddress.getByName(ip), mine);
        } catch (Exception notTold) { // no network, or it can't be told
            return false;
        }
    }

    /** The same, among the networks this TV is on. */
    static boolean homeIp(InetAddress to, List<Network> mine) {
        boolean home = false;
        for (Network n : mine) {
            if (to.equals(n.own)) return false; // this TV itself
            home |= fromHome(to, n.own, n.name, n.prefix);
        }
        return home;
    }

    /** One network this TV is on: the name of its interface, this TV's address there, and the network's size. */
    static final class Network {
        final String name;
        final InetAddress own;
        final int prefix;

        Network(String name, InetAddress own, int prefix) {
            this.name = name;
            this.own = own;
            this.prefix = prefix;
        }
    }

    /** Whether two addresses share their first {@code prefix} bits; never for a "network" of everything, or of one address. */
    private static boolean inNetwork(byte[] a, byte[] b, int prefix) {
        if (a.length != b.length || prefix <= 0 || prefix >= a.length * 8) return false;
        for (int i = 0; i < prefix; i++) {
            int bit = 0x80 >> (i & 7);
            if ((a[i >> 3] & bit) != (b[i >> 3] & bit)) return false;
        }
        return true;
    }

    /** Whether a network interface is a VPN's, by its name. */
    static boolean vpn(String name) {
        for (String vpn : new String[]{"tun", "tap", "ppp", "wg", "ipsec"}) if (name.startsWith(vpn)) return true;
        return false;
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
     * like curl send neither: they're let in, as before ({@link #unsaid} is for a browser that sends neither).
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
        return route == null || route.isEmpty() || route.equals("/") || route.equals("/icon.png") || route.equals("/logo.png") || route.startsWith("/favicon/");
    }

    /** What another TV asks for ({@link TvSync}): answered with the website off or locked too, as this TV itself asks before anything is sent or replaced. */
    static boolean forTvs(String route) {
        return route.equals("/hello") || route.equals("/sync-offer") || route.equals("/sync-request");
    }

    /** The website's files: links a browser follows by itself, so what stands in the way is said as a page. */
    static boolean download(String route) {
        return route != null && (route.equals("/backup") || route.equals("/chatstats.json") || route.equals("/diagnostics.txt") || route.equals("/licenses.txt"));
    }

    /** Sent by the page with everything it asks for ({@link WebPage}); a link or a picture can't send one. In lower case. */
    static final String MARK = "x-sidestream";

    /** What a browser asking without the page's mark is told. */
    static final String OLD_PAGE = "Sidestream was updated. Reload this page.";

    /**
     * Whether a browser asks for something and doesn't say where from. Browsers send Sec-Fetch-Site only to https (and
     * localhost), not to a home address, and a page elsewhere can keep its Referer to itself, so a picture there looked
     * like nobody's. The page's own requests carry {@link #MARK}. A TV (older versions too) and tools like curl aren't
     * browsers, all of which call themselves Mozilla; they're let in, as before.
     */
    static boolean unsaid(String route, String fetchSite, String userAgent, boolean marked) {
        if (marked || (fetchSite != null && !fetchSite.trim().isEmpty()) || userAgent == null || !userAgent.trim().startsWith("Mozilla/")) return false;
        // The files are links to follow, which can't carry the mark. An open page of the version before an update still
        // learns the TV is there (it then loads itself again).
        return !download(route) && !route.equals("/now") && !route.equals("/status");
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

    // ---------------- one request ----------------

    private static final int MAX_LINE_BYTES = 8 * 1024;
    private static final int MAX_HEADERS = 64;
    private static final int MAX_SMALL_BODY = 256 << 10;
    /** A whole request gets HEAD_MS for its headers plus BODY_MS for its body. */
    private static final int HEAD_MS = 20_000, BODY_MS = 120_000;
    /** How much of a body that's turned away is still taken in, and for how long. */
    private static final int DRAIN_BYTES = 32 << 20, DRAIN_MS = 20_000;
    /** One big body (a restore, an import, a transfer) at a time: each is held in memory as text, then as what it says. */
    private static final Semaphore BIG = new Semaphore(1);

    /** What answers a request that may be answered. */
    interface Answerer {
        void answer(String method, String path, String query, String body, OutputStream out) throws Exception;
    }

    /** The page that says the website is off, or asks for its code. */
    interface DoorPage {
        String html(WebAccess.Door door);
    }

    /** Reads one request, turns away what isn't allowed, too big or too much at once, and has {@code then} answer the rest. */
    static void serve(InputStream from, OutputStream out, LongSupplier clock, Supplier<String> address, WebAccess access, DoorPage closed, Answerer then) throws Exception {
        InputStream in = new BufferedInputStream(from); // the headers are read a byte at a time: not each from the network
        long headBy = clock.getAsLong() + HEAD_MS;
        String line = readLine(in, MAX_LINE_BYTES, headBy, clock);
        if (line == null) return;
        String[] req = line.split(" ");
        String method = req[0], full = req.length > 1 ? req[1] : "/";
        String path = J.before(full, "?"), query = full.contains("?") ? full.substring(full.indexOf('?') + 1) : "";
        long len = 0;
        String hostHeader = null, originHeader = null, fetchSite = null, referer = null, userAgent = null, cookies = null;
        boolean marked = false;
        String h;
        int hCount = 0;
        while ((h = readLine(in, MAX_LINE_BYTES, headBy, clock)) != null && !h.isEmpty()) {
            if (++hCount > MAX_HEADERS) {
                send(out, "431 Request Header Fields Too Large", "text/plain", "Too many headers");
                return;
            }
            String low = h.toLowerCase(Locale.ROOT);
            if (low.startsWith("content-length:")) {
                try {
                    len = bodyLength(h.substring(15));
                } catch (NumberFormatException e) {
                    send(out, "400 Bad Request", "text/plain", "Bad Content-Length");
                    return;
                }
            } else if (low.startsWith("host:")) {
                hostHeader = h.substring(5).trim();
            } else if (low.startsWith("origin:")) {
                originHeader = h.substring(7).trim();
            } else if (low.startsWith("sec-fetch-site:")) {
                fetchSite = h.substring(15).trim();
            } else if (low.startsWith("referer:")) {
                referer = h.substring(8).trim();
            } else if (low.startsWith("user-agent:")) {
                userAgent = h.substring(11).trim();
            } else if (low.startsWith("cookie:")) {
                cookies = h.substring(7).trim();
            } else if (low.startsWith(MARK + ":")) {
                marked = true;
            }
        }
        String self = address.get(), route = route(path);
        // A link or picture on another site may open the page, but not start a scan, make a backup or list what's here.
        // (A POST from another site says so in its Origin.)
        boolean elsewhere = !allowed(hostHeader, originHeader, self) || (!openToLinks(route) && fromAnotherSite(fetchSite, referer, hostHeader, self));
        if (elsewhere || (!openToLinks(route) && !method.equals("POST") && unsaid(route, fetchSite, userAgent, marked))) {
            // Without the mark it's mostly a page left open through an update, which shows what it's told where its lists go.
            send(out, "403 Forbidden", "text/plain", elsewhere ? "Forbidden" : OLD_PAGE);
            return;
        }
        // Nothing of this website's: said before anything of it is read, and whether or not the website is on.
        if (route == null && !path.equals("/")) {
            refuse(in, out, len, clock, "404 Not Found", "text/plain", "Not found. Open /" + PhoneLink.KEY);
            return;
        }
        boolean page = route != null && (route.isEmpty() || route.equals("/"));
        if (page || (!openToLinks(route) && !forTvs(route))) {
            WebAccess.Door door = access.door(cookies);
            if (door != WebAccess.Door.OPEN && !(door == WebAccess.Door.LOCKED && route.equals("/unlock"))) {
                // The page's own requests go by the number: it loads itself again, and finds the page that says why.
                String code = door == WebAccess.Door.OFF ? "410 Gone" : "401 Unauthorized";
                boolean html = page || (download(route) && !method.equals("POST"));
                refuse(in, out, len, clock, page ? "200 OK" : code, html ? "text/html; charset=utf-8" : "text/plain", html ? closed.html(door) : code.substring(4));
                return;
            }
        }
        // A TV on a version before 2026.12.23 copies this one by the website's download, without a word here: it's to ask.
        if (download(route) && userAgent != null && userAgent.startsWith("Dalvik/")) {
            send(out, "403 Forbidden", "text/plain", "Forbidden");
            return;
        }
        // Only imports, restores and TV-to-TV transfers carry big bodies; everything else is a line of text.
        boolean big = method.equals("POST") && ("/import".equals(route) || "/restore".equals(route) || "/sync-offer".equals(route));
        if (len > (big ? PhoneLink.MAX_BODY_BYTES : MAX_SMALL_BODY)) {
            refuse(in, out, len, clock, "413 Payload Too Large", "text/plain", big ? WebWords.t("That's too large (8 MB at most)") : "Too large");
            return;
        }
        boolean held = len > MAX_SMALL_BODY;
        if (held && !BIG.tryAcquire()) {
            refuse(in, out, len, clock, "503 Service Unavailable", "text/plain", WebWords.t("Busy with another file. Try again in a moment."));
            return;
        }
        try {
            String body = readText(in, (int) len, clock.getAsLong() + BODY_MS, clock);
            if (body == null) { // the connection dropped part-way: never act on half a list or half a backup
                send(out, "400 Bad Request", "text/plain", "Incomplete request");
                return;
            }
            then.answer(method, path, query, body, out);
        } finally {
            if (held) BIG.release();
        }
    }

    /**
     * Says why a body is turned away, then takes in what was sent of it and lets it go: closing with some unread cuts
     * the connection off, and the browser shows that instead of the answer (the page said the TV was gone).
     */
    private static void refuse(InputStream in, OutputStream out, long len, LongSupplier clock, String code, String type, String why) throws IOException {
        send(out, code, type, why);
        long left = Math.min(len, DRAIN_BYTES), by = clock.getAsLong() + DRAIN_MS;
        byte[] b = new byte[16384];
        while (left > 0 && clock.getAsLong() <= by) {
            int n = in.read(b, 0, (int) Math.min(b.length, left));
            if (n < 0) return;
            left -= n;
        }
    }

    static void send(OutputStream out, String code, String type, String body) throws IOException {
        send(out, code, type, null, body);
    }

    /** @param cookie one for the browser to keep, or null */
    static void send(OutputStream out, String code, String type, String cookie, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + code + "\r\nContent-Type: " + type + "\r\nContent-Length: " + b.length
                + "\r\nCache-Control: no-store\r\n" + (cookie == null ? "" : "Set-Cookie: " + cookie + "\r\n") + HEADERS + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(b);
        out.flush();
    }

    // ---------------- the server underneath ----------------

    /**
     * The callers let in and not done with yet. A read gives up by itself (the socket's timeout), but a write waits for
     * as long as the other side takes nothing: a phone gone part-way through a download kept its thread for good, and
     * twelve of those were all the threads there are.
     */
    static final class Callers {
        /** When the write under way to each began, on {@code clock}; 0 while none is. */
        private final Map<Socket, Long> writing = new ConcurrentHashMap<>();
        private final LongSupplier clock;

        Callers(LongSupplier clock) {
            this.clock = clock;
        }

        void add(Socket c) {
            writing.put(c, 0L);
        }

        void done(Socket c) {
            writing.remove(c);
        }

        /** Where to write its answer: a piece at a time, so a slow phone that does take it isn't one that stopped. */
        OutputStream out(Socket c) throws IOException {
            return new FilterOutputStream(c.getOutputStream()) {
                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    for (int end = off + len; off < end; off += 65536) {
                        writing.replace(c, clock.getAsLong());
                        out.write(b, off, Math.min(65536, end - off));
                        writing.replace(c, 0L);
                    }
                }
            };
        }

        /** Closes those that have taken nothing for longer than {@code ms}; the write waiting on them fails, and its thread is free. */
        void closeStuck(long ms) {
            long now = clock.getAsLong();
            for (Map.Entry<Socket, Long> e : writing.entrySet()) if (e.getValue() != 0 && now - e.getValue() > ms) close(e.getKey());
        }

        void closeAll() {
            for (Socket c : writing.keySet()) close(c);
        }

        private static void close(Socket c) {
            try {
                c.close();
            } catch (IOException ignored) {
            }
        }
    }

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

    /** How long a request says its body is. Throws NumberFormatException when it's no length. */
    static long bodyLength(String said) {
        long n = Long.parseLong(said.trim());
        if (n < 0) throw new NumberFormatException("under 0");
        return n;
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
