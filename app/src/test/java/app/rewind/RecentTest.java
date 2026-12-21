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
        assertTrue(s.contains("LiveList seen = liveSeen.get(seenKey"));
        assertTrue(s.contains("new Recent<>(6, 5 * 60_000)")); // five minutes: the list Clear goes back to was usually loaded a few minutes before
        assertTrue(s.contains("liveSeen.clear();\n            refreshAll();"));
        assertTrue(s.contains("if (whole) liveSeen.put(seenKey"));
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

    /** Review, 2026-12-21: hand-written size-limited caches with times were copies of this; these use it now. */
    @Test
    public void timedCachesUseRecent() throws Exception {
        for (String f : new String[]{"Replays.java", "Clips.java", "YouTubeWeb.java"}) {
            String s = DriftTest.src(f);
            assertTrue(f, s.contains("new Recent<>("));
        }
        assertFalse(DriftTest.src("Replays.java").contains("removeEldestEntry"));
        assertFalse(DriftTest.src("Clips.java").contains("removeEldestEntry"));
        assertFalse(DriftTest.src("YouTubeWeb.java").contains("PAGES = pageCache("));
    }
}
