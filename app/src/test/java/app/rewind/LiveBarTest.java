package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The bar over a live stream says how long the streamer has been live, and stays right while you watch. */
public class LiveBarTest {
    private static Channel live(long startedAgoMs) {
        Channel c = new Channel();
        c.live = true;
        c.liveCategory = "Chess";
        c.viewers = 1200;
        c.liveStartedAt = startedAgoMs > 0 ? System.currentTimeMillis() - startedAgoMs : 0;
        return c;
    }

    @Test
    public void saysHowLongTheyveBeenLive() {
        long min = 60_000L;
        assertEquals("LIVE · Chess · 1.2K watching · Live for 2:13:20", LiveBar.status(live(133 * min + 20_000)));
        assertEquals("LIVE · Chess · 1.2K watching · Live for 0:45:05", LiveBar.status(live(45 * min + 5_000)));
        // Lists keep minutes: they don't tick.
        assertEquals("LIVE · Chess · 1.2K watching · Live for 2 h 13 min", Ui.liveLine(live(133 * min + 20_000)));
        assertEquals("LIVE · Chess · 1.2K watching", LiveBar.status(live(8 * 24 * 60 * min))); // a 24/7 channel's old start says nothing
        assertEquals("LIVE · Chess · 1.2K watching", LiveBar.status(live(0))); // start not known: nothing made up
        Channel off = live(0);
        off.live = false;
        assertEquals("Offline · Chess", LiveBar.status(off));
    }

    @Test
    public void ticksOnlyWhileItsOnScreen() throws Exception {
        String bar = Sources.main("LiveBar");
        assertTrue(bar.contains("status = Ui.rawText(a, status(c)"));
        // Built once when the stream opens: shown again later, it says the time then and ticks; hidden, it stops.
        String set = Sources.method(bar, "    public void setVisibility(int visibility) {");
        ScreensTest.inOrder(set, "removeCallbacks(tick);", "if (visibility == VISIBLE) tick.run();");
        assertTrue(Sources.method(bar, "    protected void onDetachedFromWindow() {").contains("removeCallbacks(tick);"));
        // Filled in again while it's up (the start may be known only then): it ticks on (review, 2026-12-21).
        String show = Sources.method(bar, "    void show(Channel c) {");
        ScreensTest.inOrder(show, "addView(top);", "removeCallbacks(tick);", "if (getVisibility() == VISIBLE) tick.run();");
        String tick = bar.substring(bar.indexOf("private final Runnable tick"));
        assertTrue(tick.contains("if (!now.contentEquals(status.getText())) status.setText(now);")); // redrawn only when it changed
        assertTrue(tick.contains("if (ms >= 0 && getVisibility() == VISIBLE) postDelayed(this, 1000 - ms % 1000);"));
    }

    @Test
    public void aReplayCountsDownWhatsLeft() {
        long h = 3_600_000L, min = 60_000L;
        assertEquals(" · 5:12:03 left", SeekBar.countdown(55 * min + 12_000, 6 * h + 7 * min + 15_000, false));
        assertEquals(" · 0:00:59 left", SeekBar.countdown(6 * h, 6 * h + 59_000, false)); // hours always shown (owner)
        assertEquals(" · 0:00:00 left", SeekBar.countdown(7 * h, 6 * h, false)); // at the end, never below nothing
        assertEquals("", SeekBar.countdown(10 * min, 90 * min, true)); // still live: it keeps growing, nothing to count down
        assertEquals("", SeekBar.countdown(0, 0, false)); // length not known yet
        // The seek bar's own times stay as they were.
        assertEquals("43:05", Ui.clock(43 * min + 5_000));
        assertEquals("0:43:05", Ui.clock(43 * min + 5_000, true));
    }

    @Test
    public void theCountdownFollowsWhereItIsOrWhereASeekGoes() throws Exception {
        String update = Sources.method(Sources.main("SeekBar"), "    void update(long pos, long pending, long total, String stateText, String rightText) {");
        assertTrue(update.contains("String togo = countdown(pending >= 0 ? pending : pos, total, video.live);"));
        // Asked every second: set only when it changed, shown or hidden only when that changes.
        assertTrue(update.contains("Ui.setText(countdown, togo);"));
        assertTrue(update.contains("if (togo.isEmpty() != (countdown.getVisibility() == GONE))"));
    }
}
