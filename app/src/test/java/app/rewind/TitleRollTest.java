package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * A stream bar's title that is too long goes by once, and its bar stays up until it has (owner, 2026-12-28: "if the
 * title is too long scroll the title and don't close the overlay until the scrolling completes once or the user
 * presses the return key. make sure it works in multistream view").
 */
public class TitleRollTest {
    /**
     * One pass, as Android's marquee makes it: 1.2 s still, then the line and the gap after it (a third of the room)
     * at 30 dp a second, and half a second at rest. Worked out by hand here, not with the code's formula.
     */
    @Test
    public void aPassLastsAsLongAsTheMarqueeTakes() {
        // 1200 px of title in 900 px of room at density 2: 1200 + 300 = 1500 px at 60 px a second = 25 s
        assertEquals(1200 + 25_000 + 500, TitleRoll.passMs(1200, 900, 2f));
        // the same on a screen of density 1: 30 px a second, twice as long on the way
        assertEquals(1200 + 50_000 + 500, TitleRoll.passMs(1200, 900, 1f));
        // a narrow multi-view pane: 600 px of title in 300 px at density 2: 700 px at 60 px a second = 11.667 s
        assertEquals(1200 + 11_667 + 500, TitleRoll.passMs(600, 300, 2f));
        assertTrue("a longer title takes longer", TitleRoll.passMs(2000, 900, 2f) > TitleRoll.passMs(1200, 900, 2f));
    }

    /** Only a title that is cut short moves: its last line ends in "…", or it has more lines than it may show. */
    @Test
    public void onlyATitleCutShortMoves() {
        assertFalse("one line that fits", TitleRoll.cut(1, 0, 1));
        assertTrue("one line cut short", TitleRoll.cut(1, 12, 1));
        assertFalse("two lines where two may show", TitleRoll.cut(2, 0, 2));
        assertTrue("the second of two cut short", TitleRoll.cut(2, 5, 2));
        assertTrue("three lines where two may show", TitleRoll.cut(3, 0, 2));
        assertFalse("no limit on its lines", TitleRoll.cut(3, 0, -1));
        assertFalse("no text", TitleRoll.cut(0, 0, 1));
    }

    /** What the bar still waits for: the rest of the pass, nothing once it is over or when nothing moves. */
    @Test
    public void theBarWaitsForTheRestOfThePass() {
        assertEquals("nothing moves", 0, TitleRoll.left(0, 0, 50_000));
        assertEquals(7_000, TitleRoll.left(0, 60_000, 53_000));
        assertEquals("over", 0, TitleRoll.left(0, 60_000, 60_000));
        assertEquals("long over", 0, TitleRoll.left(0, 60_000, 99_000));
        // a pass about to start (the bar was drawn again a moment ago): the bar waits to see whether the title moves
        assertEquals(201, TitleRoll.left(50_200, 0, 50_000));
        assertTrue("due this instant: still asked once more, never 0", TitleRoll.left(50_000, 0, 50_000) > 0);
        assertTrue(TitleRoll.left(50_000, 0, 50_400) > 0);
    }

    /** The bar's own time running out doesn't hide it while its title is on its way: it asks again when the pass is over. */
    @Test
    public void theBarStaysUntilTheTitleHasGoneByOnce() throws Exception {
        String stream = Sources.main("StreamView");
        assertTrue(stream.contains("final Runnable hideOverlay = this::overlayTimeUp;"));
        ScreensTest.inOrder(Sources.method(stream, "    private void overlayTimeUp() {"), "long left = titleRollLeft();", "if (left > 0) main.postDelayed(hideOverlay, left);", "else overlayTimedOut();");
        // a live stream's bar and a past stream's, in every player (in multi-view each stream has its own)
        assertTrue(Sources.method(stream, "    private long titleRollLeft() {").contains("return Math.max(liveBar == null ? 0 : liveBar.roll.leftMs(), bar == null ? 0 : bar.roll.leftMs());"));
        // nothing else hides a bar on a timer of its own: every timed hide goes through hideOverlay
        for (String player : new String[]{"NativeStream", "WebStream", "StreamView", "MultiView"})
            assertEquals(player, 0, Sources.count(Sources.main(player), "postDelayed(this::overlayTimedOut") + Sources.count(Sources.main(player), "postDelayed(() -> overlayTimedOut()"));
        // Back still hides a live stream's bar at once, as on every player
        ScreensTest.inOrder(Sources.method(stream, "    final boolean liveKey(KeyEvent e) {"), "if (k == KeyEvent.KEYCODE_BACK && visible) {", "main.removeCallbacks(hideOverlay);", "liveBar.setVisibility(View.GONE);");
    }

    /** Each bar hands its title over, and the title moves only while its bar is in view: once each time it comes into view. */
    @Test
    public void theTitleMovesOnlyWhileItsBarIsInView() throws Exception {
        String live = Sources.main("LiveBar"), past = Sources.main("SeekBar"), roll = Sources.main("TitleRoll");
        // drawn again mid-pass: the old title lets go before it is taken away, and nothing of it can reach the new one
        ScreensTest.inOrder(Sources.method(live, "    void show(Channel c) {"), "TextView title = null;", "roll.stop();", "removeAllViews();", "title = t;", "roll.of(title);");
        assertEquals("posted on its own handler, never on a title that may leave the screen", 0, Sources.count(roll, "title.post") + Sources.count(roll, "t.post"));
        ScreensTest.inOrder(Sources.method(roll, "    private void end() {"), "endsAt = 0;", "if (t == null) return;", "Ui.marquee(t, false);");
        ScreensTest.inOrder(Sources.method(roll, "    private void start() {"), "startsAt = 0;", "if (t == null || !t.isShown()) return;");
        // hidden behind a past stream's seek preview: nothing moves; back in view: once more
        ScreensTest.inOrder(past, "if ((title.getVisibility() != VISIBLE) != on) {", "title.setVisibility(on ? INVISIBLE : VISIBLE);", "roll.again();");
        // made wider or narrower mid-pass: the pass and its count start over together
        assertTrue(roll.contains("if (endsAt != 0 && r - l != or - ol) again();"));
        ScreensTest.inOrder(Sources.method(roll, "    void of(TextView t) {"), "stop();", "if (title != null) title.removeOnLayoutChangeListener(resized);", "title = t;", "if (t != null) t.addOnLayoutChangeListener(resized);", "again();");
        assertTrue(Sources.method(live, "    public void onVisibilityAggregated(boolean isVisible) {").contains("roll.shown(isVisible);"));
        assertTrue(past.contains("addView(title);\n        roll.of(title);"));
        assertTrue(Sources.method(past, "    public void onVisibilityAggregated(boolean isVisible) {").contains("roll.shown(isVisible);"));
        // sized anew (a multi-view window): from the start, with the lines it has now
        ScreensTest.inOrder(Sources.method(past, "    void size(float k) {"), "roll.stop();", "title.setMaxLines(BarSize.titleLines(k));", "roll.again();");
        // out of view: nothing waits, nothing moves; the same view told twice doesn't start over
        ScreensTest.inOrder(Sources.method(roll, "    void shown(boolean on) {"), "if (on == shown) return;", "shown = on;", "again();");
        ScreensTest.inOrder(Sources.method(roll, "    void again() {"), "stop();", "if (!shown || title == null) return;", "main.postDelayed(start, LAID_OUT_MS);");
        ScreensTest.inOrder(Sources.method(roll, "    void stop() {"), "main.removeCallbacks(start);", "main.removeCallbacks(end);", "startsAt = 0;", "if (endsAt != 0) end();");
        assertTrue(Sources.method(roll, "    void of(TextView t) {").contains("if (t == title) return;"));
        // once: a marquee that goes round a single time, and a title that fits is left alone
        ScreensTest.inOrder(Sources.method(roll, "    private void start() {"), "if (!cut(n,", "return;", "t.setMarqueeRepeatLimit(1);", "Ui.marquee(t, true);", "main.postDelayed(end, ms);");
    }
}
