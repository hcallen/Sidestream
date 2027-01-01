package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Recent results (Search's live lists): shown again for a while without loading, the oldest dropped past the limit. */
public class RecentTest {
    @Test
    public void keptForAWhileThenGone() {
        Recent<String> r = new Recent<>(3, 120_000);
        r.put("popular", "list A", 1_000);
        assertEquals("list A", r.get("popular", 1_000 + 119_999));
        assertNull(r.get("popular", 1_000 + 120_000)); // two minutes on: loaded again
        assertNull(r.get("popular", 1_000)); // and it's gone, not kept
        assertNull(r.get("never", 5_000));
    }

    /** The least recently used goes first, so the list Clear returns to (just looked at) stays. */
    @Test
    public void leastRecentlyUsedDroppedPastTheLimit() {
        Recent<String> r = new Recent<>(2, 120_000);
        r.put("popular", "A", 0);
        r.put("kick", "B", 0);
        assertEquals("A", r.get("popular", 10)); // used again: now the newest
        r.put("twitch", "C", 20);
        assertEquals(2, r.size());
        assertNull(r.get("kick", 30));
        assertEquals("A", r.get("popular", 30));
        assertEquals("C", r.get("twitch", 30));
        r.clear(); // Refresh
        assertNull(r.get("popular", 40));
    }

    /** Search's Clear and filters go through the kept lists; Refresh empties them; a list missing a service isn't kept. */
    @Test
    public void searchUsesKeptLiveLists() throws Exception {
        String s = DriftTest.src("SearchActivity.java");
        assertTrue(s.contains("List<Channel> seen = liveSeen.get(seenKey"));
        // Five minutes: the list Clear goes back to was usually loaded a few minutes before. The screen's own: a new one loads its lists anew.
        assertTrue(s.contains("private final Recent<List<Channel>> liveSeen = new Recent<>(6, 5 * 60_000);"));
        assertTrue(s.contains("liveSeen.clear();\n            refreshAll();"));
        ScreensTest.inOrder(s, "whole = last && failures == 0;", "if (whole) liveSeen.put(seenKey");
    }

    /** keep: what's there is handed back without making another; a new one once it's too old. */
    @Test
    public void keepMakesOneUntilItsTooOld() {
        Recent<Object> r = new Recent<>(4, 10_000);
        int[] made = {0};
        java.util.function.Supplier<Object> make = () -> { made[0]++; return new Object(); };
        Object first = r.keep("kick:stream", 0, make);
        assertSame(first, r.keep("kick:stream", 9_999, make));
        assertEquals(1, made[0]);
        Object later = r.keep("kick:stream", 20_000, make);
        assertNotSame(first, later);
        assertEquals(2, made[0]);
    }

    /** Nothing made (null) isn't kept: it doesn't push out one that was, and it's made again next time. */
    @Test
    public void keepDoesNotKeepNothing() {
        Recent<String> r = new Recent<>(1, 10_000);
        r.keep("a", 0, () -> "A");
        int[] tries = {0};
        assertNull(r.keep("b", 0, () -> { tries[0]++; return null; }));
        assertEquals("A", r.get("a", 1));
        assertNull(r.keep("b", 1, () -> { tries[0]++; return null; }));
        assertEquals(2, tries[0]);
    }

    /** fetch: kept for its time, by the clock when the fetch ended; a failure or nothing keeps nothing. */
    @Test
    public void fetchKeepsAnswersForTheirTime() throws Exception {
        Recent<String> r = new Recent<>(2, 60_000);
        long[] now = {1_000};
        int[] fetched = {0};
        Cached.Fetch<String> slow = () -> {
            fetched[0]++;
            now[0] += 5_000; // the fetch took five seconds: kept from when it came
            return "page";
        };
        assertEquals("page", r.fetch("a", () -> now[0], slow));
        now[0] = 6_000 + 59_999;
        assertEquals("page", r.fetch("a", () -> now[0], slow));
        assertEquals(1, fetched[0]);
        now[0] = 6_000 + 60_000;
        r.fetch("a", () -> now[0], slow);
        assertEquals("a minute on: fetched again", 2, fetched[0]);
        java.io.IOException down = new java.io.IOException("down");
        try {
            r.fetch("b", () -> now[0], () -> { throw down; });
            org.junit.Assert.fail();
        } catch (java.io.IOException e) {
            assertSame(down, e);
        }
        assertNull(r.fetch("b", () -> now[0], () -> null));
        assertEquals("b", r.fetch("b", () -> now[0], () -> "b"));
    }

    /** Asked for the same key at once: fetched once, and the one that waited takes that answer. Other keys go meanwhile. */
    @Test(timeout = 20_000)
    public void fetchIsSharedByThoseAskingAtOnce() throws Exception {
        Recent<String> r = new Recent<>(4, 60_000);
        java.util.concurrent.atomic.AtomicInteger fetched = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.CountDownLatch inside = new java.util.concurrent.CountDownLatch(1), go = new java.util.concurrent.CountDownLatch(1);
        Cached.Fetch<String> slow = () -> {
            fetched.incrementAndGet();
            inside.countDown();
            try {
                go.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new java.io.IOException(e);
            }
            return "page";
        };
        String[] got = new String[2];
        Thread first = new Thread(() -> {
            try {
                got[0] = r.fetch("a", () -> 0, slow);
            } catch (java.io.IOException ignored) {
            }
        });
        first.start();
        assertTrue(inside.await(5, java.util.concurrent.TimeUnit.SECONDS));
        Thread second = new Thread(() -> {
            try {
                got[1] = r.fetch("a", () -> 0, slow);
            } catch (java.io.IOException ignored) {
            }
        });
        second.start();
        assertEquals("another key isn't held up", "b", r.fetch("b", () -> 0, () -> "b"));
        Thread.sleep(100); // the second is waiting now
        go.countDown();
        first.join(5000);
        second.join(5000);
        assertEquals(1, fetched.get());
        assertEquals("page", got[0]);
        assertEquals("page", got[1]);
    }

    /** Review, 2026-12-21: hand-written size-limited caches with times were copies of this; these use it now. */
    @Test
    public void timedCachesUseRecent() throws Exception {
        for (String f : new String[]{"Replays.java", "Clips.java", "YouTubeWeb.java"}) {
            String s = DriftTest.src(f);
            assertTrue(f, s.contains("new Recent<>("));
        }
        assertFalse(DriftTest.src("Replays.java").contains("removeEldestEntry"));
        assertFalse(DriftTest.src("Clips.java").contains("removeEldestEntry"));
        assertFalse(DriftTest.src("YouTubeWeb.java").contains("pageCache("));
        // And those that shared one fetch per key and kept its answer: YouTube's channel pages, each channel's past streams.
        String yt = DriftTest.src("YouTubeProvider.java");
        assertTrue(yt.contains("private final Recent<YouTubeWeb.Page> pages = new Recent<>(80, PAGE_KEPT_MS);"));
        assertTrue(yt.contains("return pages.fetch(id, clock, () -> readPage(id));"));
        assertFalse(yt.contains("pageCache"));
        assertFalse(yt.contains("Workers.PerKey"));
        String past = DriftTest.src("PastStreams.java");
        assertTrue(past.contains("new Recent<>(MAX_CHANNELS, KEEP_MS);"));
        assertTrue(past.contains("new Recent<>(MAX_CHANNELS, RETRY_MS);"));
        assertTrue(past.contains("KEPT.fetch(key, clock, () -> {"));
        assertFalse(past.contains("LinkedHashMap"));
        assertFalse(past.contains("FutureTask"));
    }
}
