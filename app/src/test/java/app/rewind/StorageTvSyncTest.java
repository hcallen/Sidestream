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
