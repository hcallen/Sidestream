package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

/** The phone page answers the home network only, and one bad request can't stop or stall Sidestream. */
public class PhoneGuardTest {
    private static final String TV = "192.168.1.20";

    private static InetAddress ip(String literal) throws Exception {
        return InetAddress.getByName(literal); // literals only: no name is looked up
    }

    private static InputStream bytes(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void onlyCallersFromTheHomeNetwork() throws Exception {
        assertTrue(PhoneGuard.fromHome(ip("192.168.1.7"), TV));
        assertTrue(PhoneGuard.fromHome(ip("10.0.0.4"), TV));
        assertTrue(PhoneGuard.fromHome(ip("172.20.3.3"), TV));
        assertTrue(PhoneGuard.fromHome(ip("127.0.0.1"), TV));
        assertTrue(PhoneGuard.fromHome(ip("100.64.0.9"), TV)); // a mesh router's own range
        assertTrue(PhoneGuard.fromHome(ip("fe80::1"), TV)); // IPv6 that never leaves the home
        assertTrue(PhoneGuard.fromHome(ip("fd12:3456:789a::1"), TV));
        // IPv4 seen through the IPv6 socket, kept as an IPv6 address (the JVM's own lookup would turn it into IPv4 first)
        assertTrue(PhoneGuard.fromHome(mapped(192, 168, 1, 7), TV));
        // From the internet side: a public IPv4 address, and the TV's own public IPv6 address reached from outside.
        assertFalse(PhoneGuard.fromHome(ip("8.8.8.8"), TV));
        assertFalse(PhoneGuard.fromHome(ip("172.32.0.1"), TV));
        assertFalse(PhoneGuard.fromHome(ip("100.128.0.1"), TV));
        assertFalse(PhoneGuard.fromHome(ip("2001:db8::5"), TV));
        assertFalse(PhoneGuard.fromHome(mapped(8, 8, 8, 8), TV));
        assertFalse(PhoneGuard.fromHome(null, TV));
    }

    /** A home network set up on public-looking numbers: neighbours of the TV still count, others don't. */
    @Test
    public void neighboursOfTheTvCount() throws Exception {
        assertTrue(PhoneGuard.fromHome(ip("25.4.4.9"), "25.4.4.2"));
        assertFalse(PhoneGuard.fromHome(ip("25.4.5.9"), "25.4.4.2"));
        assertFalse(PhoneGuard.fromHome(ip("25.4.4.9"), null));
    }

    @Test
    public void aRequestMustNameTheTv() {
        assertTrue(PhoneGuard.allowed("192.168.1.20:13390", null, TV));
        assertTrue(PhoneGuard.allowed("192.168.1.20:13390", "http://192.168.1.20:13390", TV));
        assertTrue(PhoneGuard.allowed("localhost:13391", "", TV));
        // No Host at all (a bare HTTP/1.0 request from a script): refused, where it used to pass every check.
        assertFalse(PhoneGuard.allowed(null, null, TV));
        assertFalse(PhoneGuard.allowed("", null, TV));
        // A site whose name was pointed at the TV's address (DNS rebinding).
        assertFalse(PhoneGuard.allowed("evil.example:13390", null, TV));
        assertFalse(PhoneGuard.allowed("192.168.1.20.evil.example", null, TV));
    }

    @Test
    public void onlyThePageItselfMayPost() {
        String host = "192.168.1.20:13390";
        assertFalse(PhoneGuard.allowed(host, "https://evil.example", TV)); // another site
        assertFalse(PhoneGuard.allowed(host, "null", TV)); // a sandboxed frame or a file
        assertFalse(PhoneGuard.allowed(host, "http://192.168.1.20:8080", TV)); // another server on the TV
        assertFalse(PhoneGuard.allowed(host, "http://192.168.1.50:13390", TV)); // another device at home
        assertFalse(PhoneGuard.allowed(host, "https://192.168.1.20:13390", TV));
        assertTrue(PhoneGuard.allowed(host, "http://192.168.1.20:13390/", TV));
    }

    @Test
    public void deepJsonIsRefusedBeforeParsing() throws Exception {
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 100_000; i++) deep.append('[');
        assertTrue(PhoneGuard.tooDeep(deep.toString()));
        assertThrows(JSONException.class, () -> PhoneGuard.json("{\"a\":" + deep + "}"));

        StringBuilder ok = new StringBuilder("{\"a\":");
        for (int i = 0; i < 63; i++) ok.append('[');
        for (int i = 0; i < 63; i++) ok.append(']');
        ok.append('}'); // 64 levels with the outer object: the most allowed
        assertFalse(PhoneGuard.tooDeep(ok.toString()));
        assertEquals(1, PhoneGuard.json(ok.toString()).length());
        assertTrue(PhoneGuard.tooDeep("[" + ok + "]")); // 65
    }

    /** Brackets typed into a title or a name are text, not nesting; nor do many small lists side by side add up. */
    @Test
    public void bracketsInTextDontCount() throws Exception {
        StringBuilder title = new StringBuilder();
        for (int i = 0; i < 500; i++) title.append("[{");
        String body = new JSONObject().put("title", title + " \"quoted\" \\ end").toString();
        assertFalse(PhoneGuard.tooDeep(body));
        assertEquals(title + " \"quoted\" \\ end", PhoneGuard.json(body).getString("title"));

        StringBuilder wide = new StringBuilder("[");
        for (int i = 0; i < 1000; i++) wide.append(i == 0 ? "" : ",").append("[{}]");
        assertFalse(PhoneGuard.tooDeep(wide.append(']').toString()));
    }

    @Test
    public void aHeaderLineIsReadWhole() throws Exception {
        InputStream in = bytes("GET /rewind HTTP/1.1\r\nHost: 192.168.1.20\r\n\r\n");
        assertEquals("GET /rewind HTTP/1.1", PhoneGuard.readLine(in, 100, 10, () -> 0));
        assertEquals("Host: 192.168.1.20", PhoneGuard.readLine(in, 100, 10, () -> 0));
        assertEquals("", PhoneGuard.readLine(in, 100, 10, () -> 0));
        assertNull(PhoneGuard.readLine(in, 100, 10, () -> 0));
        assertThrows(IOException.class, () -> PhoneGuard.readLine(bytes("0123456789ABC\n"), 10, 10, () -> 0));
    }

    /** A sender dripping one byte at a time is cut off once the whole request's time is up, however quick each byte was. */
    @Test
    public void aSlowRequestRunsOutOfTime() throws Exception {
        long[] now = {0};
        InputStream drip = new InputStream() {
            int sent;

            @Override
            public int read() {
                now[0] += 1000; // each byte arrives a second after the last: never a single read that waits long
                return sent++ < 1000 ? 'a' : -1;
            }
        };
        IOException late = assertThrows(IOException.class, () -> PhoneGuard.readLine(drip, 8192, 20_000, () -> now[0]));
        assertEquals("Request took too long", late.getMessage());
        assertEquals(21_000, now[0]); // stopped at the first byte past 20 s, not after all 1,000

        now[0] = 0;
        InputStream slowBody = new InputStream() {
            @Override
            public int read() {
                return 'b';
            }

            @Override
            public int read(byte[] b, int off, int len) {
                now[0] += 50_000;
                b[off] = 'b';
                return 1;
            }
        };
        assertThrows(IOException.class, () -> PhoneGuard.readBody(slowBody, 10, 120_000, () -> now[0]));
    }

    @Test
    public void aBodyCutShortIsNotUsed() throws Exception {
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), PhoneGuard.readBody(bytes("hello world"), 5, 10, () -> 0));
        assertEquals(0, PhoneGuard.readBody(bytes(""), 0, 10, () -> 0).length);
        // Content-Length promised 50 bytes and the connection ended after 11: half a list must not be imported.
        assertNull(PhoneGuard.readBody(bytes("hello world"), 50, 10, () -> 0));
    }

    @Test
    public void answersForbidFramingAndTypeGuessing() {
        assertTrue(PhoneGuard.HEADERS.contains("X-Content-Type-Options: nosniff\r\n"));
        assertTrue(PhoneGuard.HEADERS.contains("Content-Security-Policy: frame-ancestors 'none'\r\n"));
        assertTrue(PhoneGuard.HEADERS.contains("Referrer-Policy: no-referrer\r\n"));
        assertTrue(PhoneGuard.HEADERS.endsWith("\r\n"));
        assertFalse(PhoneGuard.HEADERS.contains("\r\n\r\n")); // would end the headers early
    }

    @Test
    public void protectedPagesDontRedirectToOpenOnes() throws Exception {
        URL from = new URL("https://example.com/a/b");
        assertEquals("https://example.com/a/c", Http.redirect(from, "c"));
        assertEquals("https://other.example/x", Http.redirect(from, "https://other.example/x"));
        assertEquals("http://example.com/z", Http.redirect(new URL("http://example.com/y"), "/z"));
        assertThrows(IOException.class, () -> Http.redirect(from, "http://example.com/a/b"));
        assertEquals("https://example.com/a/b", Http.redirect(from, "//example.com/a/b")); // keeps the protected scheme
        assertThrows(IOException.class, () -> Http.redirect(from, "http://192.168.1.9/"));
    }

    @Test
    public void pastedListsHaveAnEnd() {
        assertArrayEquals(new String[]{"one", "two", "three", "four"}, Importer.names("one\ntwo,three;four"));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 20_000; i++) many.append("name").append(i).append('\n');
        String[] cut = Importer.names(many.toString());
        assertEquals(500, cut.length);
        assertEquals("name0", cut[0]);
        assertEquals("name499", cut[499]); // whole names, the first 500 in order
    }

    @Test
    public void senderNameIsOneShortLine() {
        assertEquals("Living room TV", TvSync.senderName("Living room TV", "192.168.1.30"));
        assertEquals("192.168.1.30", TvSync.senderName("", "192.168.1.30"));
        assertEquals("another TV", TvSync.senderName("", ""));
        assertEquals("Kitchen TV", TvSync.senderName("Kitchen\n\n  TV", ""));
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 100_000; i++) huge.append('x');
        String shown = TvSync.senderName(huge.toString(), "");
        assertEquals(41, shown.length()); // 40 letters and the "…"
        assertTrue(shown.endsWith("…"));
    }

    @Test
    public void scriptTextIsEscapedOnce() {
        assertEquals("it\\'s \\x3cb> \\x22q\\x22 a\\\\b\\nc", J.escJs("it's <b> \"q\" a\\b\nc"));
        assertEquals("a\\u2028b", J.escJs("a b")); // a line end to JavaScript, which would cut the string
        assertEquals("", J.escJs(null));
    }

    @Test
    public void theClientSecretStaysOnTheTv() throws Exception {
        JSONObject saved = new JSONObject()
                .put("TWITCH_CLIENT_ID", new JSONObject().put("t", "s").put("v", "abc123"))
                .put("TWITCH_CLIENT_SECRET", new JSONObject().put("t", "s").put("v", "hidden"))
                .put("OTHER", new JSONObject().put("t", "s").put("v", "  "));
        JSONObject sent = Backup.keysToSend(saved);
        assertEquals(1, sent.length());
        assertEquals("abc123", sent.getJSONObject("TWITCH_CLIENT_ID").getString("v"));
        assertFalse(sent.toString().contains("hidden"));
    }

    /** "Profile pictures" is an on/off setting: a backup carrying it as text is refused rather than saved and crashing chat later. */
    @Test
    public void profilePicturesSettingKeepsItsType() {
        assertTrue(Backup.valid("settings", "chatAvatars", "b", false));
        assertFalse(Backup.valid("settings", "chatAvatars", "s", "false"));
        assertFalse(Backup.valid("settings", "chatAvatars", "i", 1));
    }

    /** ::ffff:a.b.c.d as a real IPv6 address object. */
    private static java.net.InetAddress mapped(int a, int b, int c, int d) throws Exception {
        byte[] x = new byte[16];
        x[10] = (byte) 0xff;
        x[11] = (byte) 0xff;
        x[12] = (byte) a;
        x[13] = (byte) b;
        x[14] = (byte) c;
        x[15] = (byte) d;
        java.net.InetAddress six = java.net.Inet6Address.getByAddress(null, x, -1);
        assertTrue(six instanceof java.net.Inet6Address);
        return six;
    }

    /** A backup over the limit was refused with "Invalid Content-Length", which says nothing to the one restoring it. */
    @Test
    public void aBodyOverTheLimitIsToldFromABadLength() throws Exception {
        assertEquals(12, PhoneGuard.bodyLength(" 12 ", 100));
        assertEquals(100, PhoneGuard.bodyLength("100", 100));
        assertEquals(PhoneGuard.TOO_LARGE, PhoneGuard.bodyLength("101", 100));
        assertEquals("more than an int holds", PhoneGuard.TOO_LARGE, PhoneGuard.bodyLength("9000000000", 100));
        assertThrows(NumberFormatException.class, () -> PhoneGuard.bodyLength("-1", 100));
        assertThrows(NumberFormatException.class, () -> PhoneGuard.bodyLength("many", 100));
        assertTrue(Sources.main("PhoneLink").contains("\"That's too large (8 MB at most)\""));
    }
}
