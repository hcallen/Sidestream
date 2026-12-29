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

    /** The bar drawn again with the title it had (Follow pressed) doesn't send it by once more; another title does go by. */
    @Test
    public void theSameTitleDrawnAgainDoesNotStartOver() throws Exception {
        assertTrue(TitleRoll.same("A long title", "A long title"));
        assertTrue("its line break is a space once it has gone by", TitleRoll.same("A long title", "A long\ntitle"));
        assertFalse(TitleRoll.same("A long title", "Another title"));
        assertFalse("no title before", TitleRoll.same(null, "A long title"));
        assertFalse(TitleRoll.same("A long title", null));
        ScreensTest.inOrder(Sources.method(Sources.main("TitleRoll"), "    void of(TextView t) {"), "boolean same = same(title == null", "if (!same) passed = sat = false;", "again();");
    }

    /** Under Audio only's black screen no bar comes up: a stream that finished loading there would send its title by unseen. */
    @Test
    public void noBarComesUpUnderAudioOnly() throws Exception {
        for (String player : new String[]{"WebStream", "NativeStream"}) {
            String all = Sources.main(player);
            assertTrue(player, Sources.method(all, "    void showOverlay() {").replaceAll("\\s+", " ").contains("void showOverlay() { if (audioOnlyShows()) return;"));
            // Every other way a bar comes up (a rebuffer, a pause from the phone page, coming back paused) goes through the same check.
            assertFalse(player, java.util.regex.Pattern.compile("(overlay|seekBar|liveBar)\\.setVisibility\\(View\\.VISIBLE\\)").matcher(all).find());
            assertTrue(player, Sources.count(all, "raise(") >= 3);
        }
        String stream = Sources.main("StreamView");
        assertTrue(Sources.method(stream, "    final void raise(View bar) {").contains("if (!audioOnlyShows()) bar.setVisibility(View.VISIBLE);"));
        // The key that ends Audio only brings back the bar a paused or ended stream keeps.
        ScreensTest.inOrder(Sources.method(stream, "    final boolean dimKey(KeyEvent e) {"), "dimOverlay.setVisibility(View.GONE);", "if (!playingNow()) showOverlay();");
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
        ScreensTest.inOrder(Sources.method(stream, "    private void overlayTimeUp() {"), "long left = titleRollLeft();", "if (left > 0) main.postDelayed(hideOverlay, Math.min(left, TITLE_LOOK_MS));", "else overlayTimedOut();");
        // a live stream's bar and a past stream's, in every player (in multi-view each stream has its own)
        assertTrue(Sources.method(stream, "    final long titleRollLeft() {").contains("return Math.max(liveBar == null ? 0 : liveBar.roll.leftMs(), bar == null ? 0 : bar.roll.leftMs());"));
        // the players' own "time is up" is reached only from there: nothing posts it past the wait
        for (String player : new String[]{"NativeStream", "WebStream", "StreamView", "MultiView"})
            assertEquals(player, 0, Sources.count(Sources.main(player), "postDelayed(this::overlayTimedOut") + Sources.count(Sources.main(player), "postDelayed(() -> overlayTimedOut()"));
        assertEquals("called from overlayTimeUp alone (and declared)", 2, Sources.count(stream, "overlayTimedOut();"));
        for (String player : new String[]{"NativeStream", "WebStream", "MultiView"}) assertEquals(player, 0, Sources.count(Sources.main(player), "overlayTimedOut();"));
        // Back still hides a live stream's bar at once
        ScreensTest.inOrder(Sources.method(stream, "    final boolean liveKey(KeyEvent e) {"), "if (k == KeyEvent.KEYCODE_BACK && visible) {", "main.removeCallbacks(hideOverlay);", "liveBar.setVisibility(View.GONE);");
        // and a past stream's, in both players
        ScreensTest.inOrder(Sources.main("NativeStream"), "case KeyEvent.KEYCODE_BACK:", "} else if (seekBar.getVisibility() == View.VISIBLE && player.getPlayWhenReady()) {", "seekBar.setVisibility(View.GONE);", "} else host.back(this);");
        ScreensTest.inOrder(Sources.main("WebStream"), "case KeyEvent.KEYCODE_BACK:", "} else if (overlay.getVisibility() == View.VISIBLE && !paused) {", "overlay.setVisibility(View.GONE);", "host.back(this);");
    }

    /**
     * Multi-view's Rewind & fast-forward, left alone for a while, ends and puts the bar away by itself: not while its
     * title is still going by (review, 2026-12-28: it went mid-title after 15 s). OK, Back and any other key end it
     * at once, bar and all, and a paused stream's bar goes with it as before (second review, the same day).
     */
    @Test
    public void seekingLeftAloneWaitsForTheTitleAndAKeyEndsItAtOnce() throws Exception {
        String player = Sources.main("MultiView");
        ScreensTest.inOrder(Sources.method(player, "    private void seekLeftAlone() {"), "long left = p == null || !panes.contains(p) ? 0 : p.s.titleRollLeft();", "if (left > 0) main.postDelayed(seekIdle, Math.min(left, StreamView.TITLE_LOOK_MS));", "else endSeek();");
        assertTrue(player.contains("private final Runnable seekIdle = this::seekLeftAlone;"));
        // only the time running out waits: every other end goes straight to endSeek, which hides the bar whatever it shows
        assertEquals(2, Sources.count(player, "main.postDelayed(seekIdle, SEEK_IDLE_MS);"));
        assertEquals("the wait is never what a key runs", 0, Sources.count(player, "postDelayed(endSeek") + Sources.count(player, "seekLeftAlone();"));
        String end = Sources.method(player, "    private void endSeek() {");
        ScreensTest.inOrder(end, "main.removeCallbacks(seekIdle);", "seekPane = null;", "p.s.hideOverlays();");
        assertFalse(end.contains("titleRollLeft"));
        ScreensTest.inOrder(Sources.method(player, "    private boolean seekKey(KeyEvent e) {"), "else if (seekOkDown) endSeek();", "endSeek();");
    }

    /**
     * Once for each time the bar comes into view: a pass that ran its course isn't begun again by a seek's preview, a
     * new size or width, or the window's focus coming back (review, 2026-12-28: each seek with a preview sent the
     * title round again and kept the bar up); one cut short is. A bar that came up by itself, for a stream loading
     * on, doesn't send its title round at all.
     */
    @Test
    public void theTitleGoesByOnceForEachTimeItsBarComesIntoView() throws Exception {
        assertTrue(TitleRoll.due(true, false, false));
        assertFalse("it has gone by", TitleRoll.due(true, true, false));
        assertFalse("out of view", TitleRoll.due(false, false, false));
        assertFalse("its bar came up by itself", TitleRoll.due(true, false, true));
        String roll = Sources.main("TitleRoll");
        // only a pass that ran to its end counts; stop() (cut short) leaves it to be begun again
        ScreensTest.inOrder(roll, "end = () -> {", "passed = true;", "end();", "};");
        assertEquals("set by the pass ending alone", 1, Sources.count(roll, "passed = true;"));
        assertFalse(Sources.method(roll, "    void stop() {").contains("passed"));
        // coming into view, and another title, start the count afresh
        ScreensTest.inOrder(Sources.method(roll, "    void shown(boolean on) {"), "if (on == shown) return;", "shown = on;", "passed = sat = false;", "again();");
        ScreensTest.inOrder(Sources.method(roll, "    void of(TextView t) {"), "title = t;", "passed = sat = false;", "again();");
        assertEquals(2, Sources.count(roll, "passed = sat = false;"));
        ScreensTest.inOrder(Sources.method(roll, "    void again() {"), "stop();", "if (!due(shown, passed, sat) || title == null) return;", "main.postDelayed(start, LAID_OUT_MS);");
        ScreensTest.inOrder(Sources.method(roll, "    void sit() {"), "stop();", "sat = true;");
        // a key then asks for that bar: the title goes by after all (and a bar that was asked for all along isn't begun again)
        ScreensTest.inOrder(Sources.method(roll, "    void asked() {"), "if (!sat) return;", "sat = false;", "again();");
        ScreensTest.inOrder(Sources.method(Sources.main("NativeStream"), "    void showOverlay() {"), "raise(seekBar);", "seekBar.roll.asked();", "scheduleHide();");
        // any key on a past stream is one: seeking brings the bar up without showOverlay (second review, 2026-12-28)
        ScreensTest.inOrder(Sources.method(Sources.main("NativeStream"), "    private boolean videoKey(KeyEvent e) {"), "boolean down = e.getAction() == KeyEvent.ACTION_DOWN;", "if (down && e.getRepeatCount() == 0) seekBar.roll.asked();", "switch (k) {");
        // the window's focus: Android stops the marquee and starts it over, and so does the count
        ScreensTest.inOrder(Sources.method(roll, "    void focus(boolean has) {"), "if (has) again();", "else stop();");
        for (String bar : new String[]{"LiveBar", "SeekBar"})
            ScreensTest.inOrder(Sources.method(Sources.main(bar), "    public void onWindowFocusChanged(boolean has) {"), "super.onWindowFocusChanged(has);", "roll.focus(has);");
        // a past stream that stops to load brings its bar up by itself (in windows that aren't picked too): no pass for that
        ScreensTest.inOrder(Sources.method(Sources.main("NativeStream"), "            public void onIsPlayingChanged(boolean playing) {"), "boolean wasUp = seekBar.getVisibility() == View.VISIBLE;", "raise(seekBar);",
                "if (!wasUp && player != null && player.getPlayWhenReady()) seekBar.roll.sit();");
    }

    /** A title written on several lines is measured as the single line it moves as. */
    @Test
    public void aTitleOfSeveralParagraphsIsTimedAsOneLine() throws Exception {
        assertEquals("Day 3 of the marathon | giveaways all night", TitleRoll.oneLine("Day 3 of the marathon |\ngiveaways all night").toString());
        CharSequence plain = "Day 3 of the marathon";
        assertSame("nothing to change: the title itself, with whatever it carries", plain, TitleRoll.oneLine(plain));
        assertTrue(Sources.method(Sources.main("TitleRoll"), "    private void start() {").contains("passMs(Layout.getDesiredWidth(oneLine(t.getText()), t.getPaint()), room,"));
    }

    /**
     * A bar nobody can see is put away (review, 2026-12-28). Under Audio only's black screen it went on drawing its
     * clock, and now its title; and a live stream's bar that was up when the options opened stayed until the next
     * key, its clock drawn every second: it goes after its usual time, as a past stream's does.
     */
    @Test
    public void aBarNobodyLooksAtIsPutAway() throws Exception {
        String stream = Sources.main("StreamView");
        ScreensTest.inOrder(Sources.method(stream, "    final void audioOnlyOn() {"), "hideOverlays();", "dimOverlay.setVisibility(View.VISIBLE);", "setAudioOnly(true);");
        assertTrue(Sources.method(stream, "    final void liveOptions() {").contains("})).options(this::reopenMenu).onClose(this::liveMenuClosed);"));
        // only a live stream's: an offline channel's bar has the buttons and stays
        assertTrue(Sources.method(stream, "    private void liveMenuClosed() {").contains("if (!released && c != null && c.live) scheduleHide(LIVE_OVERLAY_MS);"));
        // a live stream's bar has its own time, longer than a past stream's
        assertEquals(6000, StreamView.LIVE_OVERLAY_MS);
        assertEquals(4000, StreamView.OVERLAY_MS);
        ScreensTest.inOrder(stream, "final void scheduleHide() {", "scheduleHide(OVERLAY_MS);", "final void scheduleHide(long ms) {", "main.removeCallbacks(hideOverlay);", "main.postDelayed(hideOverlay, ms);");
    }

    /** Another width: a pass under way starts over with its count, and a title that fitted is looked at again; its first layout isn't a change. */
    @Test
    public void aTitleGivenAnotherWidthIsLookedAtAgain() throws Exception {
        assertTrue(TitleRoll.changed(600, 900));
        assertTrue(TitleRoll.changed(900, 600));
        assertFalse("the same width", TitleRoll.changed(900, 900));
        assertFalse("laid out for the first time", TitleRoll.changed(900, 0));
        assertTrue(Sources.main("TitleRoll").contains("if (changed(r - l, or - ol)) again();"));
    }

    /**
     * When the pass is over the title is as it was: cut short with "…" on the lines it had. A one-line title too
     * (review, 2026-12-28: left a single line, it stayed one when its window grew and its bar gave it two).
     */
    @Test
    public void afterItsPassTheTitleHasItsLinesAgain() throws Exception {
        String end = Sources.method(Sources.main("TitleRoll"), "    private void end() {");
        ScreensTest.inOrder(end, "Ui.marquee(t, false);", "t.setSingleLine(false);", "if (lines > 0) t.setMaxLines(lines);", "if (lines > 1) t.setMinHeight(0);");
        assertFalse("not only for a title of two lines", end.contains("if (lines > 1) {"));
    }

    /** Each bar hands its title over, and the title moves only while its bar, and the title itself, is in view. */
    @Test
    public void theTitleMovesOnlyWhileItsBarIsInView() throws Exception {
        String live = Sources.main("LiveBar"), past = Sources.main("SeekBar"), roll = Sources.main("TitleRoll");
        // drawn again mid-pass: the old title lets go before it is taken away, and nothing of it can reach the new one
        ScreensTest.inOrder(Sources.method(live, "    void show(Channel c) {"), "TextView title = null;", "roll.stop();", "removeAllViews();", "title = t;", "roll.of(title);");
        assertEquals("posted on its own handler, never on a title that may leave the screen", 0, Sources.count(roll, "title.post") + Sources.count(roll, "t.post"));
        ScreensTest.inOrder(Sources.method(roll, "    private void end() {"), "endsAt = 0;", "if (t == null) return;", "Ui.marquee(t, false);");
        ScreensTest.inOrder(Sources.method(roll, "    private void start() {"), "startsAt = 0;", "if (t == null || !t.isShown()) return;");
        // hidden behind a past stream's seek preview: nothing moves; back in view: from the start, unless it had gone by
        ScreensTest.inOrder(past, "if ((title.getVisibility() != VISIBLE) != on) {", "title.setVisibility(on ? INVISIBLE : VISIBLE);", "roll.again();");
        ScreensTest.inOrder(Sources.method(roll, "    void of(TextView t) {"), "stop();", "if (title != null) title.removeOnLayoutChangeListener(resized);", "title = t;", "if (t != null) t.addOnLayoutChangeListener(resized);", "again();");
        assertTrue(Sources.method(live, "    public void onVisibilityAggregated(boolean isVisible) {").contains("roll.shown(isVisible);"));
        assertTrue(past.contains("addView(title);\n        roll.of(title);"));
        assertTrue(Sources.method(past, "    public void onVisibilityAggregated(boolean isVisible) {").contains("roll.shown(isVisible);"));
        // sized anew (a multi-view window): from the start, with the lines it has now
        ScreensTest.inOrder(Sources.method(past, "    void size(float k) {"), "roll.stop();", "title.setMaxLines(BarSize.titleLines(k));", "roll.again();");
        // out of view: nothing waits, nothing moves; the same view told twice doesn't start over
        ScreensTest.inOrder(Sources.method(roll, "    void shown(boolean on) {"), "if (on == shown) return;", "shown = on;", "again();");
        ScreensTest.inOrder(Sources.method(roll, "    void stop() {"), "main.removeCallbacks(start);", "main.removeCallbacks(end);", "startsAt = 0;", "if (endsAt != 0) end();");
        assertTrue(Sources.method(roll, "    void of(TextView t) {").contains("if (t == title) return;"));
        // once: a marquee that goes round a single time, and a title that fits is left alone
        ScreensTest.inOrder(Sources.method(roll, "    private void start() {"), "if (!cut(n,", "return;", "t.setMarqueeRepeatLimit(1);", "Ui.marquee(t, true);", "main.postDelayed(end, ms);");
    }
}
