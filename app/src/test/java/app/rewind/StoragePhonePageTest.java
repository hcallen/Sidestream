package app.rewind;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

/**
 * The phone page's server underneath: big bodies held once, not several times; its threads and sockets let go;
 * a failing accept that doesn't spin; and links from other sites that can't make the TV do work.
 */
public class StoragePhonePageTest {
    private static final String TV = "192.168.1.20", HOST = "192.168.1.20:13390";

    // ---------------- big bodies ----------------

    /** Counts the bytes handed out and how big the array each read was asked to fill is. */
    private static final class Counted extends InputStream {
        private final byte[] data;
        private int at;
        int biggestArray;

        Counted(byte[] data) {
            this.data = data;
        }

        @Override
        public int read() {
            return at < data.length ? data[at++] & 0xff : -1;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            biggestArray = Math.max(biggestArray, b.length);
            if (at >= data.length) return -1;
            int n = Math.min(len, data.length - at);
            System.arraycopy(data, at, b, off, n);
            at += n;
            return n;
        }
    }

    /**
     * A body is read straight into one array of its length, which is what's returned: before, it went into a 16 KB
     * chunk, then a buffer that grew by copying itself, then a copy of that, so a large backup was held several times.
     */
    @Test
    public void aBodyIsReadIntoOneArrayOfItsLength() throws Exception {
        byte[] sent = new byte[100_000];
        for (int i = 0; i < sent.length; i++) sent[i] = (byte) ('a' + i % 26);
        Counted in = new Counted(sent);
        byte[] got = PhoneGuard.readBody(in, sent.length, 10, () -> 0);
        assertArrayEquals(sent, got);
        assertEquals("the reads filled the array that came back, not a chunk to copy from", sent.length, in.biggestArray);
        // As text, decoded once; a body cut short is still never used.
        assertEquals("héllo", PhoneGuard.readText(new ByteArrayInputStream("héllo!".getBytes(StandardCharsets.UTF_8)), 6, 10, () -> 0));
        assertNull(PhoneGuard.readText(new ByteArrayInputStream("hé".getBytes(StandardCharsets.UTF_8)), 50, 10, () -> 0));
    }

    /** An answer from another TV: a length over the limit is refused before anything is read, a length given sizes the buffer. */
    @Test
    public void anAnswerIsReadToItsEndWithinTheLimit() throws Exception {
        String text = "{\"app\":\"Rewind\",\"name\":\"Küche\"}";
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        assertEquals(text, PhoneGuard.readAll(new ByteArrayInputStream(b), b.length, 1000));
        assertEquals(text, PhoneGuard.readAll(new ByteArrayInputStream(b), -1, 1000)); // no length given
        Counted untouched = new Counted(b);
        IOException said = assertThrows(IOException.class, () -> PhoneGuard.readAll(untouched, 5000, 1000));
        assertEquals("Response too large", said.getMessage());
        assertEquals("refused before reading", 0, untouched.biggestArray);
        // A sender that gives no length (or a wrong one) is still cut off at the limit.
        assertThrows(IOException.class, () -> PhoneGuard.readAll(new ByteArrayInputStream(new byte[1001]), -1, 1000));
        assertThrows(IOException.class, () -> PhoneGuard.readAll(new ByteArrayInputStream(new byte[1001]), 10, 1000));
    }

    /** Review, 2026-12-21: the read with a size cap and a size hint is written once (Http's); the TVs' answers go through it. */
    @Test
    public void oneCappedReadForEveryAnswer() throws Exception {
        assertEquals("one capped read loop in the app", 1, Sources.count(Sources.allMain(), "if (total > maxBytes) throw new TooLarge();"));
        assertEquals(0, Sources.count(Sources.allMain(), "if (total > max) throw"));
        assertTrue(Sources.main("PhoneGuard").contains("return Http.readAll(src, max, expected).toString(\"UTF-8\");"));
        assertTrue(Sources.main("TvSync").contains("return PhoneGuard.readAll(c.getInputStream(), c.getContentLengthLong(), maxBytes);"));
    }

    /**
     * A backup sent is encoded as it's written, so its length must be counted the same way, or the other TV waits for
     * bytes that never come (or stops early). Checked against Java's own encoding, broken surrogates included.
     */
    @Test
    public void theLengthSentMatchesWhatIsWritten() throws Exception {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 20_000; i++) big.append("Chess Hall ♞ 😀 ").append(i);
        String[] texts = {"", "plain", "héllo wörld", "日本語のチャンネル", "emoji 😀 and 🎮", "lone \uD83D surrogate", "end \uDE00", big.toString()};
        for (String t : texts) {
            byte[] expected = t.getBytes(StandardCharsets.UTF_8);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PhoneGuard.writeUtf8(t, out);
            assertArrayEquals(t.length() > 40 ? "the long text" : t, expected, out.toByteArray());
            assertEquals(expected.length, PhoneGuard.utf8Length(t));
        }
    }

    // ---------------- the server underneath ----------------

    /** A socket that can't have its port (here: every port) and says whether it was closed. */
    private static final class Busy extends ServerSocket {
        boolean closed;

        Busy() throws IOException {
        }

        @Override
        public void bind(SocketAddress at) throws IOException {
            throw new java.net.BindException("Address already in use");
        }

        @Override
        public void close() throws IOException {
            closed = true;
            super.close();
        }
    }

    /** Ten busy ports used to leave ten open sockets behind, one per try. */
    @Test
    public void aSocketThatCantHaveItsPortIsClosed() throws Exception {
        List<Busy> made = new ArrayList<>();
        ServerSocket got = PhoneGuard.firstFree(13390, 13399, () -> {
            Busy b = new Busy();
            made.add(b);
            return b;
        });
        assertNull(got);
        assertEquals(10, made.size());
        for (Busy b : made) assertTrue("every socket that failed to bind is closed", b.closed);

        // A free port is taken, bound and left open; a busy one is passed over.
        try (ServerSocket taken = new ServerSocket(0)) {
            int busy = taken.getLocalPort();
            ServerSocket free = PhoneGuard.firstFree(busy, Math.min(65535, busy + 5), ServerSocket::new);
            assertNotNull("one of the five ports after " + busy + " should be free", free);
            try {
                assertTrue(free.isBound());
                assertFalse(free.isClosed());
                assertTrue(free.getLocalPort() > busy);
            } finally {
                free.close();
            }
        }
    }

    /** A server socket whose accept fails a set number of times in a row, works once, then fails until closed. */
    private static final class Failing extends ServerSocket {
        final List<Long> tries = new ArrayList<>();
        private final int failFirst, total;
        private volatile boolean shut;

        Failing(int failFirst, int total) throws IOException {
            this.failFirst = failFirst;
            this.total = total;
        }

        @Override
        public Socket accept() throws IOException {
            tries.add(System.nanoTime());
            if (tries.size() >= total) shut = true; // ends the loop
            if (tries.size() == failFirst + 1) return new Socket();
            throw new IOException("Too many open files");
        }

        @Override
        public boolean isClosed() {
            return shut;
        }
    }

    /** "Too many open files" used to be retried at full speed, thousands of times a second, until the page was closed. */
    @Test
    public void aFailingAcceptWaitsLongerEachTime() throws Exception {
        Failing s = new Failing(Integer.MAX_VALUE, Integer.MAX_VALUE);
        Thread t = new Thread(() -> PhoneGuard.accept(s, () -> true, c -> {
        }, new Workers.Backoff(20, 200)));
        t.start();
        Thread.sleep(700);
        t.interrupt(); // the wait ends when interrupted, and the loop with it
        t.join(2000);
        assertFalse(t.isAlive());
        int tries = s.tries.size();
        // 20 + 40 + 80 + 160 + 200 + 200 ms…: about 6 tries in 0.7 s, where spinning makes thousands.
        assertTrue("tried " + tries + " times in 0.7 s", tries >= 2 && tries <= 12);
    }

    /** A caller taken after failures brings the wait back to the short one. */
    @Test
    public void aWorkingAcceptMakesTheWaitShortAgain() throws Exception {
        Failing s = new Failing(5, 8); // waits 20, 40, 80, 160, 320 ms; then one works; then a failure and its wait
        List<Socket> taken = new ArrayList<>();
        PhoneGuard.accept(s, () -> true, taken::add, new Workers.Backoff(20, 2000));
        assertEquals(1, taken.size());
        taken.get(0).close();
        assertEquals(8, s.tries.size());
        long afterWorking = TimeUnit.NANOSECONDS.toMillis(s.tries.get(7) - s.tries.get(6));
        // Without going back to the short wait it would have been 640 ms.
        assertTrue("waited " + afterWorking + " ms after a caller was taken", afterWorking < 300);
    }

    /** What's done with a caller can fail: that caller is closed and the next one still taken. */
    @Test
    public void aCallerThatFailsIsClosed() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress())) {
            AtomicInteger seen = new AtomicInteger();
            List<Socket> handed = new ArrayList<>();
            Thread t = new Thread(() -> PhoneGuard.accept(server, () -> seen.get() < 2, c -> {
                handed.add(c);
                if (seen.incrementAndGet() == 1) throw new IOException("bad caller");
                c.close();
            }, new Workers.Backoff(20, 200)));
            t.start();
            for (int i = 0; i < 2; i++) new Socket(server.getInetAddress(), server.getLocalPort()).close();
            t.join(3000);
            assertFalse(t.isAlive());
            assertEquals(2, handed.size());
            assertTrue(handed.get(0).isClosed());
        }
    }

    /**
     * The page's request threads end when idle (they used to stay for good after the first requests), and twelve
     * requests still run at once: with a bounded line, threads past the core ones would only start once it was full.
     */
    @Test
    public void requestThreadsRunTogetherAndEndWhenIdle() throws Exception {
        ThreadPoolExecutor pool = PhoneGuard.pool(12, 24, 1, "test-page");
        try {
            assertTrue(pool.allowsCoreThreadTimeOut());
            CountDownLatch all = new CountDownLatch(12), go = new CountDownLatch(1);
            for (int i = 0; i < 12; i++) pool.execute(() -> {
                all.countDown();
                try {
                    go.await();
                } catch (InterruptedException ignored) {
                }
            });
            assertTrue("twelve requests at once", all.await(2, TimeUnit.SECONDS));
            go.countDown();
            long until = System.currentTimeMillis() + 5000;
            while (pool.getPoolSize() > 0 && System.currentTimeMillis() < until) Thread.sleep(50);
            assertEquals("no thread left once idle", 0, pool.getPoolSize());
            // Still twelve at once and 24 waiting; more are turned away rather than piling up.
            CountDownLatch hold = new CountDownLatch(1);
            int turnedAway = 0;
            for (int i = 0; i < 40; i++) {
                try {
                    pool.execute(() -> {
                        try {
                            hold.await();
                        } catch (InterruptedException ignored) {
                        }
                    });
                } catch (java.util.concurrent.RejectedExecutionException busy) {
                    turnedAway++;
                }
            }
            hold.countDown();
            assertEquals(4, turnedAway);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---------------- other sites ----------------

    /** A picture or link on another site may open the page, but not scan the network, make a backup or list follows. */
    @Test
    public void anotherSiteCantMakeTheTvDoWork() {
        assertTrue(PhoneGuard.fromAnotherSite("cross-site", null, HOST, TV));
        assertTrue(PhoneGuard.fromAnotherSite("Cross-Site", null, HOST, TV));
        assertTrue("another server on the TV's address", PhoneGuard.fromAnotherSite("same-site", null, HOST, TV));
        // Older browsers send only a Referer: one from a page elsewhere is turned away.
        assertTrue(PhoneGuard.fromAnotherSite(null, "https://evil.example/page", HOST, TV));
        assertTrue(PhoneGuard.fromAnotherSite(null, "http://192.168.1.20:8080/", HOST, TV)); // another port
        assertTrue(PhoneGuard.fromAnotherSite(null, "http://192.168.1.50:13390/sidestream", HOST, TV)); // another device
        assertTrue(PhoneGuard.fromAnotherSite("", "https://evil.example/", HOST, TV));
    }

    /** The page's own requests, an address typed or scanned, another TV and tools: all still answered. */
    @Test
    public void thePageTvsAndToolsAreStillAnswered() {
        assertFalse("the page's own fetches", PhoneGuard.fromAnotherSite("same-origin", null, HOST, TV));
        assertFalse("its own links, should a Referer come", PhoneGuard.fromAnotherSite(null, "http://192.168.1.20:13390/sidestream#backup", HOST, TV));
        assertFalse("typed, a bookmark or the QR code", PhoneGuard.fromAnotherSite("none", null, HOST, TV));
        // Opened from an app (the camera that read the QR code): Chrome says "none" and may name the app.
        assertFalse(PhoneGuard.fromAnotherSite("none", "android-app://com.example.scanner/", HOST, TV));
        assertFalse(PhoneGuard.fromAnotherSite(null, "android-app://com.example.scanner/", HOST, TV));
        assertFalse("another TV and curl send neither", PhoneGuard.fromAnotherSite(null, null, HOST, TV));
        assertFalse(PhoneGuard.fromAnotherSite(null, "", HOST, TV));
        // Sec-Fetch-Site decides when it's there: a browser that says "same-origin" isn't second-guessed by a Referer.
        assertFalse(PhoneGuard.fromAnotherSite("same-origin", "https://evil.example/", HOST, TV));
    }

    /** Only the page itself and its pictures are open to links from elsewhere; what does work or tells what's here isn't. */
    @Test
    public void onlyThePageAndItsPicturesAreOpenToLinks() {
        for (String open : new String[]{"", "/", "/icon.png", "/favicon/TWITCH"}) assertTrue(open, PhoneGuard.openToLinks(open));
        assertTrue("not the page: answered 404 or sent to it", PhoneGuard.openToLinks(null));
        for (String closed : new String[]{"/peers", "/follows", "/backup", "/keys", "/now", "/history", "/settings", "/stats",
                "/chatstats.json", "/crashes", "/diagnostics", "/twitch/state", "/hello", "/status"})
            assertFalse(closed, PhoneGuard.openToLinks(closed));
    }

    /** What the server answers to one request, and what it handed on to be answered (null: turned away before that). */
    private static String[] ask(String request, String... headers) throws Exception {
        StringBuilder b = new StringBuilder(request).append(" HTTP/1.1\r\nHost: ").append(HOST).append("\r\n");
        for (String h : headers) b.append(h).append("\r\n");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String[] asked = {null, null, null};
        PhoneGuard.serve(new ByteArrayInputStream(b.append("\r\n").toString().getBytes(StandardCharsets.UTF_8)), out, () -> 0, () -> TV, WebAccessTest.open(), WebPage::closed,
                (method, path, query, body, o) -> {
                    asked[1] = path + "?" + query;
                    PhoneGuard.send(o, "200 OK", "text/plain", "yes");
                });
        String all = out.toString("UTF-8");
        asked[0] = all.split("\r\n")[0];
        asked[2] = all.substring(all.indexOf("\r\n\r\n") + 4);
        return asked;
    }

    private static final String BROWSER = "User-Agent: Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36";
    private static final String REFUSED = "HTTP/1.1 403 Forbidden", ANSWERED = "HTTP/1.1 200 OK";

    /**
     * Browsers send Sec-Fetch-Site only to https and localhost, not to a home address, and a page can keep its Referer
     * to itself: a picture there could still have the TV make a backup's worth of work. Now a browser that says nothing
     * about where it asks from is answered only when the page's own mark comes with it.
     */
    @Test
    public void aBrowserThatDoesntSayWhereFromNeedsThePagesMark() throws Exception {
        for (String path : new String[]{"/peers", "/follows", "/follows/inactive", "/hello", "/keys", "/stats", "/history", "/settings", "/crashes"}) {
            String[] picture = ask("GET /rewind" + path, BROWSER);
            assertEquals(path, REFUSED, picture[0]);
            assertNull(path, picture[1]);
            assertEquals("the page itself: " + path, ANSWERED, ask("GET /sidestream" + path, BROWSER, "X-Sidestream: 1")[0]);
            // Another TV (any version: Android's own name for itself, or none) and curl send no mark.
            assertEquals(ANSWERED, ask("GET /rewind" + path, "User-Agent: Dalvik/2.1.0 (Linux; U; Android 12; AFTMM Build/X)")[0]);
            assertEquals(ANSWERED, ask("GET /rewind" + path, "User-Agent: curl/8.5.0")[0]);
            assertEquals(ANSWERED, ask("GET /rewind" + path)[0]);
        }
        // The page, its pictures and its downloads are links; an open page of the version before must hear the TV is there.
        for (String path : new String[]{"", "/icon.png", "/favicon/KICK", "/backup?keys=1", "/chatstats.json", "/now", "/status"})
            assertEquals(path, ANSWERED, ask("GET /sidestream" + path, BROWSER)[0]);
        // Where a browser does say, that decides, mark or not; and a POST from elsewhere says so in its Origin.
        assertEquals(REFUSED, ask("GET /sidestream/backup", BROWSER, "Sec-Fetch-Site: cross-site")[0]);
        assertEquals(REFUSED, ask("GET /sidestream/backup", BROWSER, "Referer: https://evil.example/")[0]);
        assertEquals(ANSWERED, ask("GET /sidestream/stats", BROWSER, "Sec-Fetch-Site: none")[0]);
        assertEquals(REFUSED, ask("POST /sidestream/peers", BROWSER, "Origin: https://evil.example")[0]);
        assertEquals("a page open since before the update", ANSWERED, ask("POST /sidestream/key", BROWSER, "Origin: http://" + HOST)[0]);
        // A page left open through the update shows what it's told where a list goes: it says what to do, not "Forbidden".
        assertEquals("Sidestream was updated. Reload this page.", ask("GET /sidestream/stats", BROWSER)[2]);
        assertEquals("Forbidden", ask("GET /sidestream/stats", BROWSER, "Referer: https://evil.example/")[2]);
        assertEquals("Forbidden", ask("POST /sidestream/peers", BROWSER, "Origin: https://evil.example")[2]);
        assertEquals("the mark the page sends is the one looked for", 1, Sources.count(Sources.page().toLowerCase(java.util.Locale.ROOT), "'" + PhoneGuard.MARK + "':"));
    }

    /** What makes the TV ask the services or knock on every address at home is only done for a POST. */
    @Test
    public void scansAndChecksAreStartedByPostOnly() throws Exception {
        String respond = Sources.method(Sources.main("PhoneLink"), "    private static void respond(");
        ScreensTest.inOrder(respond, "case \"/peers\":", "if (!post) break;", "TvSync.discoverJson(");
        ScreensTest.inOrder(respond, "case \"/follows/inactive\":", "if (!post) break;", "WebFollows.inactive()");
        assertTrue(Sources.page().contains("fetch(K+'/follows/inactive',{method:'POST'})"));
        assertTrue(Sources.page().contains("fetch(K+'/peers'+(force?'?force=1':''),{method:'POST'})"));
    }

    // ---------------- requests over a real connection ----------------

    /** The server on a free port of this computer, for one caller; {@code then} answers it. */
    private static ServerSocket serveOne(PhoneGuard.Answerer then) throws Exception {
        ServerSocket server = new ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress());
        Thread t = new Thread(() -> {
            try (Socket c = server.accept()) {
                c.setSoTimeout(5000);
                PhoneGuard.serve(c.getInputStream(), c.getOutputStream(), () -> System.nanoTime() / 1_000_000, () -> "127.0.0.1", WebAccessTest.open(), WebPage::closed, then);
            } catch (Exception ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
        return server;
    }

    /** Sends a whole body, as a browser does, and only then reads the answer. */
    private static String post(ServerSocket server, String path, int bytes) throws Exception {
        try (Socket c = new Socket(server.getInetAddress(), server.getLocalPort())) {
            c.setSoTimeout(5000);
            java.io.OutputStream out = c.getOutputStream();
            out.write(("POST " + path + " HTTP/1.1\r\nHost: localhost\r\nContent-Length: " + bytes + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            byte[] piece = new byte[65536];
            for (int left = bytes; left > 0; left -= piece.length) out.write(piece, 0, Math.min(left, piece.length));
            ByteArrayOutputStream got = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            for (int n; (n = c.getInputStream().read(b)) > 0; ) got.write(b, 0, n);
            return got.toString("UTF-8");
        }
    }

    /**
     * A file too big, or a second one at once, was answered and the connection closed with the file still coming: the
     * browser saw it cut off, and the page said the TV wasn't answering instead of why.
     */
    @Test
    public void aBodyTurnedAwayIsStillToldWhy() throws Exception {
        PhoneGuard.Answerer never = (method, path, query, body, out) -> PhoneGuard.send(out, "200 OK", "text/plain", "taken");
        try (ServerSocket server = serveOne(never)) {
            String said = post(server, "/sidestream/restore", 12 << 20);
            assertTrue(said, said.startsWith("HTTP/1.1 413 ") && said.endsWith("That's too large (8 MB at most)"));
        }
        try (ServerSocket server = serveOne(never)) {
            String said = post(server, "/sidestream/follows/edit", 6 << 20);
            assertTrue(said, said.startsWith("HTTP/1.1 413 ") && said.endsWith("Too large"));
        }
        CountDownLatch working = new CountDownLatch(1), finish = new CountDownLatch(1);
        try (ServerSocket first = serveOne((method, path, query, body, out) -> {
            working.countDown();
            finish.await(10, TimeUnit.SECONDS);
            PhoneGuard.send(out, "200 OK", "text/plain", body.length() + " taken");
        }); ServerSocket second = serveOne(never)) {
            String[] firstSaid = {""};
            Thread t = new Thread(() -> {
                try {
                    firstSaid[0] = post(first, "/sidestream/import", 1 << 20);
                } catch (Exception e) {
                    firstSaid[0] = e.toString();
                }
            });
            t.start();
            assertTrue(working.await(5, TimeUnit.SECONDS));
            String said = post(second, "/sidestream/import", 7 << 20);
            finish.countDown();
            t.join(5000);
            assertTrue(said, said.startsWith("HTTP/1.1 503 ") && said.contains("Busy with another file."));
            assertTrue("the first one is taken whole", firstSaid[0].endsWith((1 << 20) + " taken"));
        }
    }

    /** The headers were read from the connection a byte at a time, a call into the system for each, at every 5 s poll too. */
    @Test
    public void theHeadersAreReadInOneGo() throws Exception {
        int[] calls = {0};
        String[] body = {null};
        InputStream in = new java.io.FilterInputStream(new ByteArrayInputStream(("POST /sidestream/key HTTP/1.1\r\nHost: " + HOST
                + "\r\nAccept: */*\r\nContent-Length: 5\r\n\r\nright").getBytes(StandardCharsets.UTF_8))) {
            @Override
            public int read() throws IOException {
                calls[0]++;
                return super.read();
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                calls[0]++;
                return super.read(b, off, len);
            }
        };
        PhoneGuard.serve(in, new ByteArrayOutputStream(), () -> 0, () -> TV, WebAccessTest.open(), WebPage::closed, (method, path, query, text, out) -> body[0] = text);
        assertEquals("the body that came along with them isn't lost", "right", body[0]);
        assertEquals(1, calls[0]);
    }

    /** A phone that takes nothing of its answer (gone part-way through a download) kept its thread for good; twelve were all of them. */
    @Test
    public void aCallerThatTakesNothingIsLetGo() throws Exception {
        java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1000);
        PhoneGuard.Callers callers = new PhoneGuard.Callers(now::get);
        try (ServerSocket server = new ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress());
             Socket phone = new Socket(server.getInetAddress(), server.getLocalPort()); Socket c = server.accept();
             Socket other = new Socket(server.getInetAddress(), server.getLocalPort()); Socket working = server.accept()) {
            callers.add(c);
            callers.add(working); // still being worked on, nothing written yet: never closed for that
            CountDownLatch ended = new CountDownLatch(1);
            AtomicInteger wrote = new AtomicInteger();
            Thread t = new Thread(() -> {
                try {
                    java.io.OutputStream out = callers.out(c);
                    while (true) {
                        out.write(new byte[200_000]);
                        wrote.incrementAndGet();
                    }
                } catch (IOException closed) {
                    ended.countDown();
                }
            });
            t.setDaemon(true);
            t.start();
            int before;
            do { // until the connection holds all it can and the write waits
                before = wrote.get();
                Thread.sleep(300);
            } while (wrote.get() != before);
            now.set(1000 + 60_000);
            callers.closeStuck(60_000);
            assertFalse("not yet: it has had just the time allowed", c.isClosed());
            now.set(1000 + 60_001);
            callers.closeStuck(60_000);
            assertTrue(c.isClosed());
            assertTrue("the thread writing to it is free", ended.await(5, TimeUnit.SECONDS));
            assertFalse(working.isClosed());
            callers.done(c);
            callers.closeAll();
            assertTrue("the page stopped: everyone is let go", working.isClosed());
        }
        String src = Sources.main("PhoneLink");
        assertTrue(Sources.method(src, "    static synchronized void stopGlobal() {").contains("CALLERS.closeAll();"));
        ScreensTest.inOrder(Sources.method(src, "    static synchronized void startGlobal() {"), "CALLERS.closeStuck(WRITE_TIMEOUT_MS);", "if (up()) return;");
        ScreensTest.inOrder(Sources.method(src, "    private static void serve() {"), "CALLERS.add(c);", "CALLERS.out(cc)", "CALLERS.done(c);", "CALLERS.done(c);");
    }

    /** What's in a slow phone's answer arrives whole and in order, however it's cut into pieces. */
    @Test
    public void aLongAnswerArrivesWhole() throws Exception {
        PhoneGuard.Callers callers = new PhoneGuard.Callers(() -> 1);
        byte[] sent = new byte[200_001];
        new java.util.Random(7).nextBytes(sent);
        try (ServerSocket server = new ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress());
             Socket phone = new Socket(server.getInetAddress(), server.getLocalPort()); Socket c = server.accept()) {
            callers.add(c);
            Thread t = new Thread(() -> {
                try {
                    callers.out(c).write(sent, 1, sent.length - 1);
                    c.close();
                } catch (IOException ignored) {
                }
            });
            t.start();
            assertArrayEquals(java.util.Arrays.copyOfRange(sent, 1, sent.length), PhoneGuard.readBody(phone.getInputStream(), sent.length - 1, 10, () -> 0));
            t.join(5000);
        }
    }

    /** The page turns away a file the TV wouldn't take by the TV's own limit. */
    @Test
    public void thePageKnowsTheTvsLimit() {
        assertTrue(Sources.page().contains("new Blob([d]).size<=" + PhoneLink.MAX_BODY_BYTES + ")"));
    }

    /**
     * The check every 10 s on the main thread looked through the TV's network addresses before seeing the page was
     * already up. Now it looks only when starting; the screens that show the address get it fresh when they ask.
     */
    @Test
    public void aRunningPageIsntLookedUpAgain() throws Exception {
        String src = Sources.main("PhoneLink");
        String start = Sources.method(src, "    static synchronized void startGlobal() {");
        ScreensTest.inOrder(start, "if (up()) return;", "stopGlobal();", "String ip = localIp();");
        assertEquals("the address looked up once, when starting", 1, start.split("localIp\\(\\)", -1).length - 1);
        assertTrue(Sources.method(src, "    static synchronized String url() {").contains("else readdress();"));
        assertTrue(Sources.method(src, "    static synchronized String address() {").contains("if (up()) readdress();"));
    }

    /** The server is built from the pieces tested above: ports closed when busy, a paced accept, threads that end. */
    @Test
    public void theServerUsesThesePieces() throws Exception {
        String src = Sources.main("PhoneLink");
        assertTrue(Sources.method(src, "    static synchronized void startGlobal() {").contains("PhoneGuard.firstFree(FIRST_PORT, LAST_PORT, ServerSocket::new)"));
        assertTrue(Sources.method(src, "    private static void serve() {").contains("PhoneGuard.accept(s, () -> running, c -> {"));
        assertTrue(src.contains("POOL = PhoneGuard.pool(12, 24, 30, \"phone-page\");"));
        assertFalse(src.contains("new java.util.concurrent.ThreadPoolExecutor("));
        // Backups sent (to a phone, to another TV) are encoded as written, never copied whole as bytes first.
        String backup = Sources.method(src, "    private static void sendBackup(");
        assertTrue(backup.contains("PhoneGuard.writeUtf8(b, out);"));
        assertFalse(backup.contains("b.getBytes"));
        assertEquals("a phone's and another TV's go the same way", 2, Sources.count(Sources.method(src, "    private static void respond("), "sendBackup(out, "));
        String push = Sources.method(Sources.main("TvSync"), "    static String pushTo(");
        assertTrue(push.contains("PhoneGuard.writeUtf8(payload, out);"));
        assertFalse(push.contains(".getBytes("));
    }

    /**
     * Every Diagnostics entry says under its name what it measures, on the TV and on the page (owner, 2026-12-22). The
     * box was "Startup diagnostics", but Twitch playback and each service's part of the latest live check aren't about the start.
     */
    @Test public void everyDiagnosticsEntrySaysWhatItMeasures() throws Exception {
        java.util.Map<String, String> about = new java.util.HashMap<>();
        Diagnostics.begin().initialized();
        Diagnostics.serviceChecked(Service.KICK, 250);
        java.util.Map<String, String> rows = Diagnostics.rows(about);
        assertEquals("one line for every entry", rows.keySet(), about.keySet());
        assertEquals("From opening Sidestream until its own setup was done", about.get("App setup"));
        assertEquals("From opening Sidestream until the home screen was first drawn", about.get("First layout"));
        assertEquals("How long the first check of who's live took", about.get("Live check"));
        assertEquals("From opening Sidestream until the home screen answered the remote", about.get("Remote ready"));
        assertEquals("How long Kick took in the latest check of who's live", about.get("Kick check"));
        assertEquals("250 ms", rows.get("Kick check"));
        assertTrue(Sources.method(Sources.main("Diagnostics"), "static Map<String, String> rows(Map<String, String> about)")
                .contains("about.put(I18n.t(\"Twitch playback\"), I18n.t(\"How long the latest Twitch stream took to start playing\"));"));

        java.util.Map<String, String> one = new java.util.LinkedHashMap<>();
        one.put("App setup", "120 ms");
        assertEquals("<details class=card><summary>Diagnostics</summary><div class=hrow><div><b>App setup</b>"
                        + "<p class=sub>From opening Sidestream until its own setup was done</p></div><span>120 ms</span></div></details>",
                WebPage.diagnostics("Diagnostics", one, about));
        assertEquals("a box whose rows need no explaining stays as it was", "<details class=card><summary>Storage dashboard</summary>"
                + "<div class=hrow><b>App setup</b><span>120 ms</span></div></details>", WebPage.diagnostics("Storage dashboard", one, java.util.Collections.emptyMap()));
        assertEquals("the old name is gone from the TV and the page, and so is the long line under the title", 0,
                Sources.count(Sources.main("SettingsActivity") + Sources.main("PhoneLink") + Sources.main("Diagnostics") + Sources.page(), "Startup diagnostics")
                        + Sources.count(Sources.main("Diagnostics"), "Timings on this TV") + Sources.count(Sources.page(), "summary .sub"));
        assertTrue(Sources.main("PhoneLink").contains("WebPage.diagnostics(\"Diagnostics\", Diagnostics.rows(about), about)"));
        String settings = Sources.main("SettingsActivity");
        assertTrue(settings.contains("diagnostics(\"Diagnostics\", Diagnostics.rows(about), about);"));
        assertTrue(Sources.method(settings, "private void diagnostics(String title, java.util.Map<String, String> data, java.util.Map<String, String> about)")
                .contains("r.about = about.get(e.getKey());"));
        String option = Sources.method(Sources.main("Sheet"), "private static LinearLayout option(Activity a, Row r)");
        ScreensTest.inOrder(option, "row.addView(t);", "if (r.about != null && !r.about.isEmpty()) row.addView(Ui.text(a, r.about, 12, Ui.MUTED, false));",
                "TextView v = Ui.text(a, r.value, 12, Ui.ACCENT, true);");
    }

    /** On the TV the switch comes first, as on the page, and the rows for typing names have their own title (owner, 2026-12-22). */
    @Test public void theSwitchComesBeforeTheTitledNameRowsOnTheTv() throws Exception {
        String channels = Sources.method(Sources.main("SettingsActivity"), "private void channels()");
        ScreensTest.inOrder(channels, "title(\"Add channels\",", "if (streamers) toggle(label(\"streamersOnly\"),", "group(\"Add by name\");",
                "namesRow(s);", "group(\"More ways\");");
        assertFalse("the clean-up is on the Following screen now", channels.contains("inactiveDays"));
        assertTrue("the page's order and title are the same", Sources.page().indexOf("<div id=sChan class=card hidden></div>") < Sources.page().indexOf("<div class=grp>Add by name</div>"));
    }
}
