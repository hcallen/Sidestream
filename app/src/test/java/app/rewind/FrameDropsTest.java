package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Auto quality steps down when a stream keeps dropping frames (seen on the Fire TV: four Twitch streams at 480p
 * dropped 9 to 25 frames a second). Looks come every 5 s; 4 or more dropped a second over 15 s of playing means a
 * step down; then 20 s to settle before the next.
 */
public class FrameDropsTest {
    /** Looks at 0, 5, 10 … s with these totals, while playing; the look (by second) that said "lower it", or -1. */
    private static int firstLower(FrameDrops d, long... totals) {
        for (int i = 0; i < totals.length; i++) if (d.sample(totals[i], true, i * 5000L)) return i * 5;
        return -1;
    }

    @Test
    public void tenASecondLowersAfterFifteenSeconds() {
        assertEquals(15, firstLower(new FrameDrops(), 0, 50, 100, 150)); // 150 in 15 s = 10/s
    }

    @Test
    public void fourASecondIsTooMany() {
        assertEquals(15, firstLower(new FrameDrops(), 0, 20, 40, 60)); // 60 in 15 s = 4.0/s
        assertEquals(-1, firstLower(new FrameDrops(), 0, 20, 40, 59)); // 59 in 15 s = 3.9/s: fine
    }

    @Test
    public void aFewDropsAreFine() {
        assertEquals(-1, firstLower(new FrameDrops(), 0, 5, 10, 15, 20, 25, 30, 35)); // 1/s for 35 s
    }

    /** After a step down, the new quality gets 20 s, then a fresh 15 s, before the next. */
    @Test
    public void settlesBeforeTheNextStep() {
        FrameDrops d = new FrameDrops();
        long[] t = new long[13];
        for (int i = 0; i < t.length; i++) t[i] = i * 50L; // still 10/s throughout
        int[] lowered = new int[t.length];
        int n = 0;
        for (int i = 0; i < t.length; i++) if (d.sample(t[i], true, i * 5000L)) lowered[n++] = i * 5;
        assertEquals(2, n);
        assertEquals(15, lowered[0]);
        assertEquals(50, lowered[1]); // quiet until 35 s, counting from 35 s, 15 s more
    }

    @Test
    public void pausedLooksStartTheCountAgain() {
        FrameDrops d = new FrameDrops();
        assertFalse(d.sample(0, true, 0));
        assertFalse(d.sample(50, false, 5000)); // paused
        assertFalse(d.sample(100, true, 10_000)); // counting from here
        assertFalse(d.sample(150, true, 15_000));
        assertFalse(d.sample(200, true, 20_000));
        assertTrue(d.sample(250, true, 25_000));
    }

    @Test
    public void aLongGapStartsTheCountAgain() {
        FrameDrops d = new FrameDrops();
        assertFalse(d.sample(0, true, 0));
        assertFalse(d.sample(400, true, 20_000)); // 20 s since the last look (asleep): counting from here
        assertFalse(d.sample(450, true, 25_000));
        assertFalse(d.sample(500, true, 30_000));
        assertTrue(d.sample(550, true, 35_000));
    }

    @Test
    public void aCountThatStartsOverIsntDrops() {
        FrameDrops d = new FrameDrops();
        assertFalse(d.sample(900, true, 0));
        assertFalse(d.sample(10, true, 5000)); // a new player: its count started again
        assertFalse(d.sample(20, true, 10_000));
        assertFalse(d.sample(30, true, 15_000));
        assertFalse(d.sample(40, true, 20_000)); // 30 in 15 s = 2/s
    }

    @Test
    public void unknownCountsNeverLower() {
        assertEquals(-1, firstLower(new FrameDrops(), -1, -1, -1, -1, -1));
    }

    @Test
    public void looksComeEveryFiveSeconds() {
        FrameDrops d = new FrameDrops();
        assertTrue(d.due(1000));
        assertFalse(d.due(5999));
        assertTrue(d.due(6000));
    }

    /** One step at a time: from the best (or what plays) to 1080, 720, 480, 360, and no lower. */
    @Test
    public void qualitySteps() {
        assertEquals(1080, StreamView.lower(0));
        assertEquals(720, StreamView.lower(1080));
        assertEquals(480, StreamView.lower(720));
        assertEquals(480, StreamView.lower(540)); // a 540p picture
        assertEquals(360, StreamView.lower(480));
        assertEquals(0, StreamView.lower(360));
        assertEquals(720, StreamView.capped(0, 720)); // best, lowered to 720
        assertEquals(480, StreamView.capped(720, 480));
        assertEquals(360, StreamView.capped(360, 480)); // already below the cap
        assertEquals(720, StreamView.capped(720, 0)); // not lowered
    }

    /** The step down is only for Auto (and Best available on its own), and is forgotten at another number of streams. */
    @Test
    public void onlyForAutoQuality() throws Exception {
        String s = DriftTest.src("StreamView.java");
        assertTrue(s.contains("if (audioOnly || qualityOverride >= 0 || !qualityAdjustable()) return false;"));
        assertTrue(s.contains("return host.count() <= 1 ? store.maxQuality() <= 0 : store.multiQuality() < 0;"));
        assertTrue(s.contains("if (dropCapFor != host.count()) dropCap = 0;"));
        assertTrue(s.contains("if (now <= 0 && height <= 0) return;")); // no step it can't be sure lowers anything
        assertTrue(s.contains("if (qualityOverride < 0) clearDropCap();")); // Auto chosen again on this stream
        assertTrue(DriftTest.src("MultiView.java").contains("if (i == 0) p.s.clearDropCap();")); // or for all streams
    }

    /** Frames dropped while sped up (catching up, 1.5x) aren't the TV falling behind; Twitch's past-stream page isn't watched. */
    @Test
    public void onlyAtNormalSpeed() throws Exception {
        assertTrue(DriftTest.src("NativeStream.java").contains("noteDrops(dc == null ? -1 : dc.droppedBufferCount, player.isPlaying() && speed == 1f,"));
        String w = DriftTest.src("WebStream.java");
        assertTrue(w.contains("noteDrops(numbers.optLong(\"skippedFrames\", -1), !paused && readyState >= 2 && speed == 1f,"));
        assertTrue(w.contains("if (numbers != null && numbers.has(\"skippedFrames\") && !twitchVodPage)"));
    }

    /** "540p" was once offered: a TV that still has it uses Auto (all streams) or the best (one), as their menus say. */
    @Test
    public void qualitiesNoLongerOfferedAreAuto() throws Exception {
        assertEquals(-1, Options.qualityIndex(540));
        assertEquals(3, Options.qualityIndex(480));
        assertEquals(0, Options.qualityIndex(0));
        String s = DriftTest.src("Store.java");
        assertTrue(s.contains("return Options.qualityIndex(h) >= 0 ? h : -1;"));
        assertTrue(s.contains("return Options.qualityIndex(h) >= 0 ? h : 0;"));
    }

    @Test
    public void heightOfAResolution() {
        assertEquals(480, StreamHealth.height("852x480"));
        assertEquals("a phone's upright picture, as its quality is named", 1080, StreamHealth.height("1080x1920"));
        assertEquals(0, StreamHealth.height(""));
        assertEquals(0, StreamHealth.height("auto"));
    }
}
