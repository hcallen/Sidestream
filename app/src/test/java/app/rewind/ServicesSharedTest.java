package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

/** Review, 2026-12-21: the pieces the services share (kept lists, dates, the live pop-ups' timer). */
public class ServicesSharedTest {

    // ---------------- a kept list whose fetch fails ----------------

    /**
     * Three screens ask for a list together and the fetch times out: the two that waited for it get its failure at once,
     * instead of each fetching (and waiting out the timeout) in turn. One asking afterwards fetches again.
     */
    @Test(timeout = 20_000)
    public void thoseWaitingForAFailedFetchShareItsFailure() throws Exception {
        Cached<String> cache = new Cached<>(60_000);
        AtomicInteger fetches = new AtomicInteger();
        java.net.SocketTimeoutException timeout = new java.net.SocketTimeoutException("timed out");
        CountDownLatch go = new CountDownLatch(1);
        List<Throwable> said = Collections.synchronizedList(new ArrayList<>());
        List<Thread> askers = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Thread t = new Thread(() -> {
                try {
                    go.await();
                    cache.get(() -> {
                        fetches.incrementAndGet();
                        try {
                            Thread.sleep(400); // the others arrive meanwhile
                        } catch (InterruptedException e) {
                            throw new IOException(e);
                        }
                        throw timeout;
                    });
                } catch (Throwable e) {
                    said.add(e);
                }
            });
            t.start();
            askers.add(t);
        }
        long t0 = System.nanoTime();
        go.countDown();
        for (Thread t : askers) t.join(10_000);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertEquals("fetched once", 1, fetches.get());
        assertEquals(3, said.size());
        for (Throwable e : said) assertSame(timeout, e);
        assertTrue("one wait, not three: " + ms + " ms", ms < 1000);
        assertEquals("one asking afterwards fetches again", "list", cache.get(() -> {
            fetches.incrementAndGet();
            return "list";
        }));
        assertEquals(2, fetches.get());
    }

    /** One fetch cancelled (its screen closed) says nothing about the service: the one waiting fetches for itself. */
    @Test(timeout = 20_000)
    public void aCancelledFetchIsNotPassedOn() throws Exception {
        Cached<String> cache = new Cached<>(60_000);
        CountDownLatch fetching = new CountDownLatch(1);
        Thread first = new Thread(() -> {
            try {
                cache.get(() -> {
                    fetching.countDown();
                    try {
                        Thread.sleep(10_000);
                    } catch (InterruptedException e) {
                        throw Workers.cancelled();
                    }
                    return "never";
                });
            } catch (IOException ignored) {
            }
        });
        first.start();
        assertTrue(fetching.await(5, java.util.concurrent.TimeUnit.SECONDS));
        String[] got = new String[1];
        Thread second = new Thread(() -> {
            try {
                got[0] = cache.get(() -> "list");
            } catch (IOException e) {
                got[0] = "failed: " + e;
            }
        });
        second.start();
        Thread.sleep(200); // waiting for the first
        first.interrupt();
        second.join(5000);
        first.join(5000);
        assertEquals("list", got[0]);
    }

    // ---------------- dates ----------------

    /** Dates as the services write them, against the epoch times they stand for. */
    @Test
    public void datesAreReadAsTheyWere() {
        assertEquals(0L, J.utc("1970-01-01T00:00:00Z"));
        assertEquals(1_704_067_200_000L, J.utc("2024-01-01T00:00:00Z"));
        assertEquals(1_704_067_200_000L, J.utc("2024-01-01 00:00:00")); // Kick's chat
        assertEquals(1_709_251_199_000L, J.utc("2024-02-29T23:59:59.999999Z")); // a fraction is left out
        assertEquals(1_704_067_200_000L, J.utc("2024-01-01T05:30:00+05:30"));
        assertEquals(1_704_067_200_000L, J.utc("2024-01-01T05:30:00.25+0530"));
        assertEquals(1_704_067_200_000L, J.utc("2023-12-31T16:00:00-08:00"));
        assertEquals(1_797_699_600_000L, J.utc("2026-12-19T17:00:00Z"));
        assertEquals("anything else after the time is UTC", 1_704_067_200_000L, J.utc("2024-01-01T00:00:00 UTC"));
        assertEquals("rolls over as a calendar does", J.utc("2023-03-03T00:00:00Z"), J.utc("2023-02-31T00:00:00Z"));
        for (String bad : new String[]{null, "", "2024-01-01", "2024-01-01T00:00:0", "2024/01/01T00:00:00Z", "2024-01-01X00:00:00Z",
                "abcd-ef-ghTij:kl:mn", "2024-01-01T0a:00:00Z"}) {
            assertEquals(String.valueOf(bad), 0L, J.utc(bad));
        }
        // Many more, against Java's own reading of the same text.
        Random r = new Random(2026);
        String[] fractions = {"", ".5", ".123", ".123456789"};
        for (int i = 0; i < 20_000; i++) {
            OffsetDateTime t = OffsetDateTime.ofInstant(Instant.ofEpochSecond(r.nextInt(Integer.MAX_VALUE) * 2L), ZoneOffset.UTC);
            int offMin = (r.nextInt(57) - 28) * 30;
            ZoneOffset off = ZoneOffset.ofTotalSeconds(offMin * 60);
            OffsetDateTime there = t.withOffsetSameInstant(off);
            String base = String.format("%04d-%02d-%02d%s%02d:%02d:%02d", there.getYear(), there.getMonthValue(), there.getDayOfMonth(),
                    r.nextBoolean() ? "T" : " ", there.getHour(), there.getMinute(), there.getSecond()) + fractions[r.nextInt(fractions.length)];
            String zone = offMin == 0 && r.nextBoolean() ? "Z" : String.format("%s%02d%s%02d", offMin < 0 ? "-" : "+", Math.abs(offMin) / 60,
                    r.nextBoolean() ? ":" : "", Math.abs(offMin) % 60);
            assertEquals(base + zone, t.toInstant().toEpochMilli(), J.utc(base + zone));
        }
    }

    // ---------------- the live pop-ups' timer ----------------

    /**
     * A check that breaks (here: no app to read settings from) is noted and doesn't escape the timer's task, which would
     * stop the timer for the rest of the session; the timer runs that task.
     */
    @Test
    public void aBrokenPopUpCheckDoesNotEndThePopUps() throws Exception {
        android.content.Context before = Provider.app;
        Provider.app = null;
        try {
            Alerts.checkKeepingOn();
        } finally {
            Provider.app = before;
        }
        java.lang.reflect.Field f = Crashes.class.getDeclaredField("TRAIL");
        f.setAccessible(true);
        Object trail = f.get(null);
        java.lang.reflect.Method lines = trail.getClass().getDeclaredMethod("lines");
        lines.setAccessible(true);
        @SuppressWarnings("unchecked") List<String> said = (List<String>) lines.invoke(trail);
        String all = String.join("\n", said);
        assertTrue(all, all.contains("Live pop-ups: A check failed · Error: NullPointerException"));
        String alerts = Sources.main("Alerts");
        assertTrue(Sources.method(alerts, "    static synchronized void start()").contains("mine.schedule(() -> tick(mine), 20, TimeUnit.SECONDS);"));
        ScreensTest.inOrder(Sources.method(alerts, "    private static void tick("), "checkKeepingOn();", "try {", "wait = nextMs();", "catch (RuntimeException", "if (timer == mine) mine.schedule(() -> tick(mine), wait,");
    }
}
