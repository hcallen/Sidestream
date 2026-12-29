package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

/** Sync with another TV: TVs found on any of the page's ports, and transfers that don't hold up Settings. */
public class StorageTvSyncTest {
    /** A pretend home network: what each address answers on each port, and every knock made. */
    private static final class Home implements TvSync.Prober {
        final Map<String, TvSync.Knock> ports = new HashMap<>();
        final Map<String, Boolean> sidestream = new HashMap<>();
        final List<String> knocks = Collections.synchronizedList(new ArrayList<>());

        Home device(String ip, int port, TvSync.Knock k, boolean isSidestream) {
            ports.put(ip + ":" + port, k);
            sidestream.put(ip + ":" + port, isSidestream);
            return this;
        }

        @Override
        public TvSync.Knock knock(String ip, int port) {
            knocks.add(ip + ":" + port);
            TvSync.Knock k = ports.get(ip + ":" + port);
            if (k != null) return k;
            // A device that's there refuses ports nothing listens on; an address without one never answers.
            for (String at : ports.keySet()) if (at.startsWith(ip + ":")) return TvSync.Knock.CLOSED;
            return TvSync.Knock.NOBODY;
        }

        @Override
        public TvSync.Peer hello(String ip, int port) {
            if (!Boolean.TRUE.equals(sidestream.get(ip + ":" + port))) return null;
            TvSync.Peer p = new TvSync.Peer();
            p.ip = ip;
            p.port = port;
            p.device = "TV at " + ip;
            return p;
        }

        int knocksOn(String ip) {
            int n = 0;
            synchronized (knocks) {
                for (String k : knocks) if (k.startsWith(ip + ":")) n++;
            }
            return n;
        }
    }

    /**
     * The page takes the next port when 13390 is busy (another app holds it), and such a TV was never found: only
     * 13390 was tried. Now the next ports are tried too, but only on a device that's there.
     */
    @Test
    public void aTvOnTheNextPortsIsFound() {
        Home home = new Home()
                .device("192.168.1.10", 13390, TvSync.Knock.OPEN, true) // the usual
                .device("192.168.1.11", 13390, TvSync.Knock.OPEN, false) // another app holds 13390…
                .device("192.168.1.11", 13391, TvSync.Knock.OPEN, true) // …so Sidestream took 13391
                .device("192.168.1.12", 13393, TvSync.Knock.OPEN, true) // 13390 to 13392 were busy when it started
                .device("192.168.1.13", 13390, TvSync.Knock.CLOSED, false); // a phone: nothing listening anywhere

        TvSync.Peer usual = TvSync.find("192.168.1.10", home);
        assertNotNull(usual);
        assertEquals(13390, usual.port);
        assertEquals(1, home.knocksOn("192.168.1.10"));

        TvSync.Peer next = TvSync.find("192.168.1.11", home);
        assertNotNull("Sidestream on 13391, with something else on 13390", next);
        assertEquals(13391, next.port);

        TvSync.Peer later = TvSync.find("192.168.1.12", home);
        assertNotNull(later);
        assertEquals(13393, later.port);
        assertEquals(4, home.knocksOn("192.168.1.12"));

        assertNull(TvSync.find("192.168.1.13", home));
        assertEquals("every port of a device that's there, each refused at once", 10, home.knocksOn("192.168.1.13"));
    }

    /** An address where nobody answers costs one knock, as before: the scan of 254 addresses isn't made ten times longer. */
    @Test
    public void anEmptyAddressIsKnockedOnOnce() {
        Home home = new Home().device("192.168.1.10", 13390, TvSync.Knock.OPEN, true);
        for (int i = 1; i <= 254; i++) TvSync.find("192.168.1." + i, home);
        assertEquals(254, home.knocks.size());
        assertNull(TvSync.find("192.168.1.99", home));
    }

    /**
     * A transfer can wait over a minute for the other TV. It used to run on Settings' own single thread, so History &
     * storage and the other sections stayed on "Loading…" until it ended. It now runs on a shared thread, the caller
     * isn't held up, and transfers still go one after another.
     */
    @Test
    public void transfersRunElsewhereOneAtATime() throws Exception {
        AtomicInteger running = new AtomicInteger(), most = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1), done = new CountDownLatch(2);
        List<Thread> on = Collections.synchronizedList(new ArrayList<>());
        Runnable transfer = () -> {
            on.add(Thread.currentThread());
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            try {
                release.await(5, TimeUnit.SECONDS);
                Thread.sleep(50); // long enough for a second one to start beside it, were it let
            } catch (InterruptedException ignored) {
            }
            running.decrementAndGet();
            done.countDown();
        };
        long before = System.nanoTime();
        TvSync.oneAtATime(transfer);
        TvSync.oneAtATime(transfer);
        assertTrue("the caller isn't kept waiting", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - before) < 500);
        Thread.sleep(100);
        release.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals("one transfer at a time", 1, most.get());
        assertEquals(2, on.size());
        for (Thread t : on) assertNotEquals(Thread.currentThread(), t);
    }

    /**
     * Copying from another TV took its whole setup, API keys too, without a word there (it read the open /backup).
     * Now it asks that TV, which sends nothing until it's allowed on its screen.
     */
    @Test
    public void copyingAsksTheOtherTvFirst() throws Exception {
        String src = Sources.main("TvSync");
        String pull = Sources.method(src, "    static Outcome pullFrom(");
        assertTrue(pull.contains("return copy(ip, port, about(withKeys));"));
        assertTrue(Sources.method(src, "    static Outcome copy(").contains("post(ip, port, \"/sync-request\","));
        assertFalse(src.contains("/backup"));
        String respond = Sources.method(Sources.main("PhoneLink"), "    private static void respond(");
        ScreensTest.inOrder(respond, "route.equals(\"/sync-request\")", "Outcome asked = TvSync.handleRequest(text);", "if (asked.ok) sendBackup(out, asked.text);", "else send(out, \"403 Forbidden\"");
        String request = Sources.method(src, "    static Outcome handleRequest(");
        assertEquals("the setup is made only by the answer Allow", 1, Sources.count(request, "Backup.export("));
        assertTrue(request.contains("() -> Backup.export(withKeys).toString());"));
        // Only that row runs it, and only its result is a success; every other end of the question is a failure.
        String asked = Sources.method(src, "    private static Outcome asked(");
        assertEquals(1, Sources.count(asked, "then.call()"));
        assertEquals(1, Sources.count(asked, "Outcome.done("));
        ScreensTest.inOrder(asked, "new Sheet.Row(yes, what, () -> {", "Outcome.done(then.call())", "\"✕  Decline\", otherwise, declined", ".focusRow(\"✕\")");
    }

    /** What the other TV answers, over a real connection, when there's no setup in it: its reason, an older version, a failure, and something that's no backup. */
    @Test
    public void theOtherTvsAnswerIsUnderstood() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = new FakePrefs.App();
        try {
            assertEquals("Transfer declined on Den.", copyFrom("403 Forbidden", "text/plain; charset=utf-8", "Transfer declined on Den."));
            assertEquals("Update Sidestream on the other TV, then try again.", copyFrom("200 OK", "text/plain; charset=utf-8", "Not found"));
            assertEquals("Couldn't reach the other TV (HTTP 413).", copyFrom("413 Payload Too Large", "text/plain", "Backup exceeds 8 MiB"));
            assertEquals("Couldn't copy from 127.0.0.1: not a Sidestream backup", copyFrom("200 OK", "application/json", "{\"app\":\"Other\"}"));
        } finally {
            Provider.app = before;
        }
    }

    private static String copyFrom(String status, String type, String body) throws Exception {
        try (java.net.ServerSocket tv = new java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress())) {
            String[] asked = {null, null};
            Thread t = new Thread(() -> {
                try (java.net.Socket c = tv.accept()) {
                    PhoneGuard.serve(c.getInputStream(), c.getOutputStream(), () -> 0, () -> "127.0.0.1", new WebAccess(new FakePrefs(), () -> 0), WebPage::closed,
                            (method, path, query, text, out) -> {
                                asked[0] = method + " " + path;
                                asked[1] = text;
                                PhoneGuard.send(out, status, type, body);
                            });
                } catch (Exception ignored) {
                }
            });
            t.start();
            Outcome got = TvSync.copy("127.0.0.1", tv.getLocalPort(), new org.json.JSONObject().put("from", "Kitchen").put("withKeys", true));
            t.join(5000);
            assertFalse(got.ok);
            assertEquals("POST /rewind/sync-request", asked[0]);
            assertEquals("Kitchen", new org.json.JSONObject(asked[1]).getString("from"));
            return got.text;
        }
    }

    /** The sheet's scan and transfers go on the shared threads; nothing in it runs on the screen's own any more. */
    @Test
    public void theSheetUsesNoScreensThread() throws Exception {
        String src = Sources.main("TvSync");
        String sheet = src.substring(src.indexOf("    static void openSheet(Activity a, Handler main) {"));
        assertFalse(sheet.contains("io.execute"));
        assertTrue(Sources.method(src, "    static void openSheet(Activity a, Handler main) {").contains("Workers.run(() -> {\n                List<Peer> peers = discover(force);"));
        assertTrue(Sources.method(src, "    private static void runTransfer(").contains("oneAtATime(() -> {"));
    }
}
