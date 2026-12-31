package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * A stream bar's title that is too long goes by once while its bar is up, with several streams too. The bar doesn't
 * wait for it: it goes when its time is up (owner, 2026-12-31: "just have a flat rule to dismiss always").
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
        ScreensTest.inOrder(Sources.method(Sources.main("TitleRoll"), "    void text(CharSequence t) {"), "if (same(title.getText(), t)) return;", "stop();", "title.setText(t);", "passed = sat = false;", "again();");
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

    /**
     * The bar goes when its time is up, always: a long title still going by doesn't keep it (owner, 2026-12-31: "just
     * have a flat rule to dismiss always"; it had stayed for the title since 2026-12-28, and a title that changed or
     * was given another width began again, so the bar could stay for good).
     */
    @Test
    public void theBarGoesWhenItsTimeIsUpWhateverItsTitleDoes() throws Exception {
        String stream = Sources.main("StreamView");
        assertTrue(stream.contains("final Runnable hideOverlay = this::overlayTimedOut;"));
        ScreensTest.inOrder(Sources.method(Sources.main("NativeStream"), "    void overlayTimedOut() {"), "if (liveBar != null && !livePaused) liveBar.setVisibility(View.GONE);");
        ScreensTest.inOrder(Sources.method(Sources.main("WebStream"), "    void overlayTimedOut() {"), "if (!paused) liveBar.setVisibility(View.GONE);");
        // and only its timer hides it so: each player has the method itself, and StreamView declares it and gives it to the timer
        String[] files = {"StreamView", "NativeStream", "WebStream", "MultiView", "TitleRoll", "LiveBar", "StreamBar", "LiveScrub"};
        int[] times = {2, 1, 1, 0, 0, 0, 0, 0}, posts = {1, 1, 1, 0, 0, 0, 0, 0}; // each where the bar's time starts
        for (int i = 0; i < files.length; i++) {
            assertEquals(files[i], times[i], Sources.count(Sources.main(files[i]), "overlayTimedOut"));
            assertEquals(files[i], posts[i], Sources.count(Sources.main(files[i]), "(hideOverlay") - Sources.count(Sources.main(files[i]), "removeCallbacks(hideOverlay"));
            assertFalse(files[i], Sources.main(files[i]).contains("hideOverlay.run"));
        }
        // Back still hides a live stream's bar at once
        ScreensTest.inOrder(Sources.method(stream, "    final boolean liveKey(KeyEvent e) {"), "if (k == KeyEvent.KEYCODE_BACK && visible) {", "main.removeCallbacks(hideOverlay);", "liveBar.setVisibility(View.GONE);");
        // and a past stream's, in both players
        ScreensTest.inOrder(Sources.main("NativeStream"), "case KeyEvent.KEYCODE_BACK:", "} else if (seekBar.getVisibility() == View.VISIBLE && player.getPlayWhenReady()) {", "seekBar.setVisibility(View.GONE);", "} else host.back(this);");
        ScreensTest.inOrder(Sources.main("WebStream"), "case KeyEvent.KEYCODE_BACK:", "} else if (overlay.getVisibility() == View.VISIBLE && !paused) {", "overlay.setVisibility(View.GONE);", "host.back(this);");
    }

    /** The site's player as the other one: an offline channel's bar stays (it has the buttons), and one still up when you come back to a stream that plays on gets its time again (review, 2026-12-31). */
    @Test
    public void aSitesBarIsTimedLikeTheOther() throws Exception {
        String web = Sources.main("WebStream");
        ScreensTest.inOrder(Sources.method(web, "    private void timeLiveBar() {"), "main.removeCallbacks(hideOverlay);", "if (barTimed(channel)) main.postDelayed(hideOverlay, LIVE_OVERLAY_MS);");
        ScreensTest.inOrder(Sources.method(web, "    private void refreshChannel(int attempt) {"), "channel = fresh;", "liveBar.show(fresh);", "timeLiveBar();");
        assertTrue("one that comes up", Sources.method(web, "    void showOverlay() {").contains("timeLiveBar();"));
        assertTrue("one that starts playing late", web.contains("if (wasPaused && !paused && liveBar != null && liveBar.getVisibility() == View.VISIBLE) timeLiveBar();"));
        assertEquals("the live bar's time is set there alone", 1, Sources.count(web, "LIVE_OVERLAY_MS"));
        ScreensTest.inOrder(Sources.method(web, "    private void playsOnAfterAway() {"), "paused = false;", "scheduleHide();", "timeLiveBar();");
        String resume = Sources.method(web, "    void resume() {");
        assertEquals("live, and a past stream", 2, Sources.count(resume, "playsOnAfterAway();"));
        assertFalse("never without the bar's time", resume.contains("paused = false;"));
    }

    /** Multi-view's Rewind & fast-forward, left alone for a while, ends and puts the bar away, as OK, Back and any other key do at once. */
    @Test
    public void seekingLeftAloneEndsAndSoDoesAKey() throws Exception {
        String player = Sources.main("MultiView");
        assertTrue(player.contains("private final Runnable seekIdle = this::endSeek;"));
        assertEquals(2, Sources.count(player, "main.postDelayed(seekIdle, SEEK_IDLE_MS);"));
        String end = Sources.method(player, "    private void endSeek() {");
        ScreensTest.inOrder(end, "main.removeCallbacks(seekIdle);", "seekPane = null;", "p.s.hideOverlays();");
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
        ScreensTest.inOrder(Sources.method(roll, "    void text(CharSequence t) {"), "title.setText(t);", "passed = sat = false;", "again();");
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
        ScreensTest.inOrder(Sources.method(Sources.main("StreamBar"), "    public void onWindowFocusChanged(boolean has) {"), "super.onWindowFocusChanged(has);", "roll.focus(has);");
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
        assertTrue(Sources.method(stream, "    final void liveOptions() {").contains("}, this::liveMenuClosed);"));
        // only a live stream's: an offline channel's bar has the buttons and stays. One that plays is live, whatever its lookup said
        assertTrue(Sources.method(stream, "    final boolean barTimed(Channel c) {").contains("return c != null && barTimed(c.live, playingNow());"));
        assertTrue("known to be live", StreamView.barTimed(true, false));
        assertTrue("its lookup failed, and it plays", StreamView.barTimed(false, true));
        assertFalse("offline", StreamView.barTimed(false, false));
        assertTrue(Sources.method(Sources.main("NativeStream"), "    void showOverlay() {").contains("if (barTimed(channel) && !livePaused) main.postDelayed(hideOverlay, LIVE_OVERLAY_MS);"));
        assertTrue(Sources.method(stream, "    private void liveMenuClosed() {").contains("if (!released && barTimed(c)) scheduleHide(LIVE_OVERLAY_MS);"));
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
        ScreensTest.inOrder(end, "Ui.marquee(t, false);", "t.setSingleLine(false);", "if (lines > 0) t.setMaxLines(lines);");
        assertFalse("not only for a title of two lines", end.contains("if (lines > 1) {"));
    }

    /** Each bar hands its title over, and the title moves only while its bar, and the title itself, is in view. */
    @Test
    public void theTitleMovesOnlyWhileItsBarIsInView() throws Exception {
        String card = Sources.main("StreamBar"), roll = Sources.main("TitleRoll");
        // another title mid-pass: the one on its way is stopped first, and nothing of it can reach the new one
        ScreensTest.inOrder(Sources.method(roll, "    void text(CharSequence t) {"), "stop();", "title.setText(t);");
        assertTrue(Sources.method(card, "    final void title(String t) {").contains("roll.text(t);"));
        for (String bar : new String[]{"StreamBar", "LiveBar", "SeekBar"}) assertEquals("never past its roll", 0, Sources.count(Sources.main(bar), "title.setText("));
        assertEquals("posted on its own handler, never on a title that may leave the screen", 0, Sources.count(roll, "title.post") + Sources.count(roll, "t.post"));
        ScreensTest.inOrder(Sources.method(roll, "    private void end() {"), "moving = false;", "if (t == null) return;", "Ui.marquee(t, false);");
        ScreensTest.inOrder(Sources.method(roll, "    private void start() {"), "if (t == null || !t.isShown()) return;");
        ScreensTest.inOrder(Sources.method(roll, "    void of(TextView t) {"), "title = t;", "t.addOnLayoutChangeListener(resized);");
        assertTrue(Sources.method(card, "    StreamBar(Activity a, ImageLoader images, Service service) {").contains("roll.of(title);"));
        assertTrue(Sources.method(card, "    public void onVisibilityAggregated(boolean isVisible) {").contains("roll.shown(isVisible);"));
        for (String bar : new String[]{"LiveBar", "SeekBar"}) assertTrue(bar, Sources.method(Sources.main(bar), "    public void onVisibilityAggregated(boolean isVisible) {").contains("super.onVisibilityAggregated(isVisible);"));
        // sized anew (a multi-view window): from the start
        ScreensTest.inOrder(Sources.method(card, "    final void size(float k) {"), "roll.stop();", "title.setTextSize(", "roll.again();");
        // out of view: nothing waits, nothing moves; the same view told twice doesn't start over
        ScreensTest.inOrder(Sources.method(roll, "    void shown(boolean on) {"), "if (on == shown) return;", "shown = on;", "again();");
        ScreensTest.inOrder(Sources.method(roll, "    void stop() {"), "main.removeCallbacks(start);", "main.removeCallbacks(end);", "if (moving) end();");
        // once: a marquee that goes round a single time, and a title that fits is left alone
        ScreensTest.inOrder(Sources.method(roll, "    private void start() {"), "if (!cut(n,", "return;", "t.setMarqueeRepeatLimit(1);", "Ui.marquee(t, true);", "main.postDelayed(end, ms);");
    }
}
