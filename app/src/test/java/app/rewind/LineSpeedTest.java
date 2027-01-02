package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The connection's speed is kept between runs, so the first stream after a start isn't at 480p for its first 12 seconds (owner, 2026-12-31). */
public class LineSpeedTest {
    @Test
    public void whatWasMeasuredIsThereNextTime() {
        FakePrefs.App app = new FakePrefs.App();
        assertEquals("nothing measured yet", 0, LineSpeed.last(app));
        LineSpeed.keep(app, 24_000_000);
        assertEquals(24_000_000, LineSpeed.last(app));
        LineSpeed.keep(app, 0);
        LineSpeed.keep(app, -1);
        assertEquals("unknown is nothing to keep", 24_000_000, LineSpeed.last(app));
        LineSpeed.keep(app, 900_000_000);
        assertEquals("one odd measure can't ask for everything", 50_000_000, LineSpeed.last(app));
        LineSpeed.keep(app, 20_000);
        assertEquals("nor rule out every picture", 1_000_000, LineSpeed.last(app));
    }

    @Test
    public void littleChangesAreNotSavedAgain() {
        assertTrue(LineSpeed.worthKeeping(0, 5_000_000));
        assertFalse(LineSpeed.worthKeeping(20_000_000, 20_000_000));
        assertFalse(LineSpeed.worthKeeping(20_000_000, 21_500_000));
        assertTrue(LineSpeed.worthKeeping(20_000_000, 22_000_000));
        assertTrue(LineSpeed.worthKeeping(20_000_000, 9_000_000));
    }

    /** Every player measures with it and keeps the result, beside others too: one measure adds up what they all load. And it stays on this TV. */
    @Test
    public void playersStartFromItAndKeepIt() throws Exception {
        String s = Sources.main("NativeStream");
        ScreensTest.inOrder(s, "pb.setBandwidthMeter(LineSpeed.meter(a));", "player = pb.build();");
        assertEquals("when the quality changes, and when the stream closes", 2,
                Sources.count(s, "if (everPlayed) LineSpeed.keep(a, LineSpeed.meter(a).getBitrateEstimate());"));
        assertTrue(Sources.main("LineSpeed").contains("if (last > 0) b.setInitialBitrateEstimate(last);"));
        assertTrue("not in backups or sync", Sources.main("Backup").contains("FILES = {\"settings\", \"follows\", \"progress\", \"stats\", \"reminders\"};"));
    }

    /** The network gone and back, the measure says what it started from: kept, it replaced a much better one. */
    @Test public void whatItStartedFromIsNoMeasure() {
        FakePrefs.App app = new FakePrefs.App();
        long was = LineSpeed.from;
        try {
            LineSpeed.from = 1_000_000;
            LineSpeed.keep(app, 30_000_000);
            LineSpeed.keep(app, 1_000_000);
            assertEquals(30_000_000, LineSpeed.last(app));
        } finally {
            LineSpeed.from = was;
        }
    }
}
