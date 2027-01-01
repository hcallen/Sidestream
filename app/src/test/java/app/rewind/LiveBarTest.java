package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** The bar over a live stream says how long the streamer has been live, and stays right while you watch. */
public class LiveBarTest {
    private static Channel live(long startedAgoMs) {
        Channel c = new Channel();
        c.live = true;
        c.name = "Explore";
        c.liveTitle = "Wildlife live cam";
        c.liveCategory = "Chess";
        c.viewers = 1200;
        c.liveStartedAt = startedAgoMs > 0 ? System.currentTimeMillis() - startedAgoMs : 0;
        return c;
    }

    /** In a small multi-view window the offline buttons are drawn smaller like the rest of the bar, at every change of its size. */
    @Test
    public void theButtonsFitASmallWindow() throws Exception {
        String bar = Sources.main("LiveBar");
        assertTrue(Sources.method(bar, "    void sized() {").contains("fitButtons();"));
        ScreensTest.inOrder(Sources.method(bar, "    void show(Channel c) {"), "buttons = c.live ? null : buttons(c);", "fitButtons();", "card.addView(buttons,");
        String fit = Sources.method(bar, "    private void fitButtons() {");
        assertTrue(fit.contains("b.setTextSize(sp(Sp.TEXT));") && fit.contains("b.setPadding(px(14), px(8), px(18), px(8));") && fit.contains("leftMargin = px(12)"));
        ScreensTest.inOrder(fit, "int side = Math.round(b.getTextSize() * 1.2f);", "icon.setBounds(0, 0, side, side);", "b.setCompoundDrawablesRelative(icon, null, null, null);");
        assertTrue("Follow changes its star", Sources.method(bar, "    private LinearLayout buttons(Channel c) {").contains("fitButtons();"));
    }

    /** A pop-up's picture doesn't wait for the arrows to rest: by then it was given up when the pop-up wasn't on screen yet. */
    @Test
    public void aPopUpsPictureIsLoadedAtOnce() throws Exception {
        assertTrue(Sources.main("Alerts").contains("images.atOnce = true;"));
        assertTrue(Sources.main("ImageLoader").contains("if (now < movingUntil && !atOnce) {"));
    }

    @Test
    public void saysHowLongTheyveBeenLive() {
        long min = 60_000L;
        assertEquals("Explore · Chess", LiveBar.status(live(133 * min + 20_000)));
        assertEquals(java.util.Arrays.asList("👁  1.2K", "🕒  2:13:20"), LiveBar.counts(live(133 * min + 20_000)));
        assertEquals(java.util.Arrays.asList("👁  1.2K", "🕒  0:45:05"), LiveBar.counts(live(45 * min + 5_000)));
        // A tile stands still: hours and minutes (owner, 2026-12-31).
        assertEquals(java.util.Arrays.asList("👁  1.2K", "🕒  2:13"), LiveBar.counts(live(133 * min + 20_000), false));
        assertEquals(java.util.Arrays.asList("👁  1.2K", "🕒  0:05"), LiveBar.counts(live(5 * min + 5_000), false));
        assertEquals("👁  1.2K   🕒  2:13", Ui.liveDetails(live(133 * min + 20_000)));
        // Lists keep minutes: they don't tick.
        assertEquals("LIVE · Chess · 1.2K watching · Live for 2 h 13 min", Ui.liveLine(live(133 * min + 20_000)));
        assertEquals("Explore · LIVE · Chess", LiveBar.status(live(8 * 24 * 60 * min)));
        assertEquals(java.util.Arrays.asList("👁  1.2K"), LiveBar.counts(live(8 * 24 * 60 * min))); // a 24/7 channel's old start says nothing
        assertEquals("Explore · LIVE · Chess", LiveBar.status(live(0))); // start not known: nothing made up
        Channel off = live(0);
        off.live = false;
        assertEquals("Explore · Offline · Chess", LiveBar.status(off));
        assertEquals("nobody watches and nothing runs", java.util.Collections.emptyList(), LiveBar.counts(off));
        Channel untitled = live(133 * min + 20_000);
        untitled.liveTitle = "";
        assertEquals("the name is the big line then", "Chess", LiveBar.status(untitled));
        untitled.liveCategory = "";
        assertEquals("never an empty line", "LIVE", LiveBar.status(untitled));
    }

    /** A start learned while the stream plays (YouTube's page says it late): "LIVE" makes way for the clock at once, also on a bar that stays up while paused. */
    @Test
    public void aStartLearnedLateTakesLiveOffTheLine() throws Exception {
        Channel c = live(0);
        assertEquals("Explore · LIVE · Chess", LiveBar.status(c));
        c.liveStartedAt = System.currentTimeMillis() - 65_000;
        assertEquals("Explore · Chess", LiveBar.status(c));
        ScreensTest.inOrder(Sources.method(Sources.main("LiveBar"), "    void show(Channel c) {"), "clock.bind(c, now -> {", "Ui.setText(line, status(c));", "counts(now);", "});");
        Bar bar = new Bar();
        LiveBar.Clock clock = new LiveBar.Clock(bar);
        java.util.List<java.util.List<String>> told = new java.util.ArrayList<>();
        Channel late = live(0);
        clock.bind(late, told::add);
        clock.visible(true);
        assertNull("nothing to count yet", bar.next);
        late.liveStartedAt = System.currentTimeMillis() - 65_000;
        clock.now();
        assertEquals("told on showing and when it was learned", 2, told.size());
        assertEquals("the clock came in", 2, told.get(1).size());
        assertEquals("and runs from now on", 1, bar.posts);
        clock.visible(false);
        clock.now();
        assertEquals("nothing while the bar is out of sight", 2, told.size());
        assertNull(bar.next);
        // Both places that learn it late say so.
        assertTrue(Sources.main("WebStream").contains("(long) (t * 1000);\n            if (scrub != null) scrub.startFromPage = false;\n            factsChanged();"));
        ScreensTest.inOrder(Sources.method(Sources.main("ChatStats"), "    private void refreshViewers() {"), "c.liveStartedAt = fresh.liveStartedAt;", "factsChanged.run();");
    }

    /** A count stays in its place while only its digits change, and gets a new one when it may be wider. */
    @Test
    public void aCountGetsANewPlaceWhenItMayBeWider() {
        java.util.List<String> was = java.util.Arrays.asList("👁  3.1K", "🕒  2:13:59");
        assertTrue(StreamBar.asWide(java.util.Arrays.asList("👁  4.8K", "🕒  2:14:00"), was));
        assertFalse("as many characters, but a digit is wider than the point", StreamBar.asWide(java.util.Arrays.asList("👁  310K", "🕒  2:14:00"), was));
        assertFalse("ten hours", StreamBar.asWide(java.util.Arrays.asList("👁  3.1K", "🕒  10:00:00"), was));
        assertFalse("the viewers aren't known any more", StreamBar.asWide(java.util.Arrays.asList("🕒  2:14:00"), was));
    }

    /**
     * What keeps the clock's tick from laying the card out again, which sent a long title back to its start every second
     * (owner, 2026-12-31: "the scrolling title twitches"): its place has a set width, and no row on the card measures by
     * baselines. That the title then glides by is seen on a device (recorded that day), not here.
     */
    @Test
    public void theClockHasASetPlaceAndNoRowMeasuresByBaselines() throws Exception {
        String card = Sources.main("StreamBar");
        assertEquals("🕒  0:00:00", StreamBar.widest("🕒  2:13:59"));
        assertTrue(Sources.method(card, "    private void fill(LinearLayout into, List<String> texts, boolean chip, int room) {").contains("new LayoutParams(t.getMeasuredWidth(), ViewGroup.LayoutParams.WRAP_CONTENT)"));
        ScreensTest.inOrder(Sources.method(card, "    final void counts(List<String> now) {"), "if (now.equals(counted)) return;", "if (!fits) drawCounts();", ".setText(Ui.iconed(now.get(i)))");
        assertTrue(Sources.method(card, "    private LinearLayout line() {").contains("l.setBaselineAligned(false);"));
        for (String row : new String[]{"head", "top", "who", "counts", "chips"}) assertTrue(row, card.contains("        " + row + " = line();"));
    }

    private static final class Bar extends android.view.View {
        Runnable next;
        int posts;
        long delay;

        Bar() {
            super(null);
        }

        @Override public boolean postDelayed(Runnable task, long delay) {
            assertNull("only one clock callback", next);
            assertTrue(delay > 0);
            this.delay = delay;
            next = task;
            posts++;
            return true;
        }

        @Override public boolean removeCallbacks(Runnable task) {
            if (next != task) return false;
            next = null;
            return true;
        }
    }

    @Test
    public void ticksOnlyWhileItsOnScreen() throws Exception {
        Bar bar = new Bar();
        LiveBar.Clock clock = new LiveBar.Clock(bar);
        java.util.List<java.util.List<String>> updates = new java.util.ArrayList<>();
        clock.bind(live(60_000), updates::add);
        assertNull("created off screen", bar.next);
        clock.visible(true);
        clock.visible(true);
        assertEquals(1, bar.posts);
        assertEquals(1, updates.size());
        Runnable queued = bar.next;
        clock.visible(false); // Home or another activity covers the window while the bar itself stays visible
        assertNull(bar.next);
        queued.run();
        assertEquals("no hidden text updates", 1, updates.size());
        assertNull("a late callback must not restart it", bar.next);
        clock.visible(true);
        assertEquals(2, bar.posts);
        clock.bind(live(0), updates::add);
        assertNull("unknown start", bar.next);
        clock.bind(live(5_000), updates::add);
        assertEquals("start learned while shown", 3, bar.posts);
        assertTrue("every second", bar.delay <= 1000);
        clock.visible(false);
        assertNull(bar.next);
        String source = Sources.main("LiveBar");
        assertTrue(Sources.method(source, "public void onVisibilityAggregated(").contains("clock.visible(isVisible)"));
        assertTrue(Sources.method(source, "protected void onDetachedFromWindow(").contains("clock.visible(false)"));
    }

    @Test
    public void aReplayCountsDownWhatsLeft() {
        long h = 3_600_000L, min = 60_000L;
        assertEquals("5:12:03 left", SeekBar.countdown(55 * min + 12_000, 6 * h + 7 * min + 15_000, false));
        assertEquals("0:00:59 left", SeekBar.countdown(6 * h, 6 * h + 59_000, false)); // hours always shown (owner)
        assertEquals("0:00:00 left", SeekBar.countdown(7 * h, 6 * h, false)); // at the end, never below nothing
        assertEquals("", SeekBar.countdown(10 * min, 90 * min, true)); // still live: it keeps growing, nothing to count down
        assertEquals("", SeekBar.countdown(0, 0, false)); // length not known yet
        // The seek bar's own times stay as they were.
        assertEquals("43:05", Ui.clock(43 * min + 5_000));
        assertEquals("0:43:05", Ui.clock(43 * min + 5_000, true));
    }

    @Test
    public void theCountdownFollowsWhereItIsOrWhereASeekGoes() throws Exception {
        String update = Sources.method(Sources.main("SeekBar"), "    void update(long pos, long pending, long total, String stateText, boolean live, String length) {");
        // Asked every second: set only when it changed. How it stands takes its place when there is something to say.
        ScreensTest.inOrder(update, "long at = pending >= 0 ? pending : pos;", "Ui.setText(countdown, stateText.isEmpty() ? countdown(at, total, video.live) : \"\");");
    }

    /** The chips say only what isn't the usual, and the quality once it is known. */
    @Test
    public void theChipsSayWhatIsSet() {
        assertEquals(java.util.Collections.emptyList(), StreamView.facts(1f, null, 0));
        assertEquals(java.util.Arrays.asList("1080p"), StreamView.facts(1f, null, 1080));
        assertEquals(java.util.Arrays.asList("1.5×", "🌙  25 min left", "720p"), StreamView.facts(1.5f, "25 min left", 720));
        assertEquals("said in the app's language", java.util.Arrays.asList("🌙  End of video"), StreamView.facts(1f, "End of video", 0));
    }

    /** They're looked at every second and drawn again only when they'd say something else; so is the streamer's picture. */
    @Test
    public void theCardIsDrawnAgainOnlyWhenItChanged() throws Exception {
        String card = Sources.main("StreamBar");
        ScreensTest.inOrder(Sources.method(card, "    final void chips() {"), "if (now.equals(said)) return;", "said = now;", "drawChips();");
        ScreensTest.inOrder(Sources.method(card, "    final void face(String name, String url, boolean live) {"), "if (face != null && live == faceLive && pic.equals(faceUrl) && name.equals(faceName)) return;", "drawFace();");
        // A channel on around the clock has no clock running: its bar is told once the quality is known.
        assertTrue(Sources.method(Sources.main("StreamView"), "    final void factsChanged() {").contains("if (liveBar != null) liveBar.factsChanged();"));
        ScreensTest.inOrder(Sources.main("WebStream"), "if (tall > 0 && tall != pictureHeight) {", "pictureHeight = tall;", "pictureChanged();");
        ScreensTest.inOrder(Sources.main("NativeStream"), "lastSize = size;", "pictureChanged();");
        assertTrue("another stream's facts don't make the live bar anew", !Sources.method(Sources.main("LiveBar"), "    void show(Channel c) {").contains("removeAllViews"));
    }

    /** The sleep timer's chip follows it, also over a stream whose bar has no time of its own to count (one on around the clock). */
    @Test
    public void theSleepTimersChipFollowsIt() throws Exception {
        String bar = Sources.main("LiveBar"), set = Sources.method(Sources.main("SleepTimer"), "    static void set(int i) {");
        ScreensTest.inOrder(set, "endsAt = ms == 0 ? 0 : System.currentTimeMillis() + ms;", "((MultiView) on).sleepChanged();");
        assertFalse("told whatever was chosen", set.contains("return"));
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    void sleepChanged() {"), "updateEndChecks();", "p.s.factsChanged();");
        ScreensTest.inOrder(Sources.method(bar, "    void factsChanged() {"), "chips();", "clock.now();");
        assertEquals("a stream's own time: on each second", 250, LiveBar.Clock.wait(5_750, true));
        assertEquals("no time of its own: the minutes left", 10_000, LiveBar.Clock.wait(-1, true));
        assertEquals("nothing on it changes by itself", 0, LiveBar.Clock.wait(-1, false));
        assertTrue("End of video never says anything else", Sources.method(Sources.main("SleepTimer"), "    static boolean counting() {").contains("return !atEnd && endsAt != 0;"));
    }

    /** Chips never push the title out of a narrow bar, and a picture is drawn only once it is known whose. */
    @Test
    public void theTitleKeepsHalfTheBar() throws Exception {
        String card = Sources.main("StreamBar");
        ScreensTest.inOrder(Sources.method(card, "    private void fill(LinearLayout into, List<String> texts, boolean chip, int room) {"), "t.measure(free, free);", "room -= lp.width + lp.leftMargin;", "if (room < 0) break;", "into.addView(t, lp);", "t.setText(Ui.iconed(s));");
        assertTrue(Sources.method(card, "    protected void onSizeChanged(int w, int h, int oldW, int oldH) {").contains("if (card.getWidth() != chipsFor) drawChips();"));
        assertTrue("the counts keep their own", Sources.method(card, "    protected void onSizeChanged(int w, int h, int oldW, int oldH) {").contains("if (card.getWidth() != countsFor) drawCounts();"));
        assertTrue(card.contains("said, true, top.getWidth() / 2);") && card.contains("fill(counts, counted, false, who.getWidth() * 3 / 5);"));
        assertTrue(Sources.method(card, "    private void drawFace() {").contains("if (scale == 0 || faceName == null) return;"));
    }

    /** The knob is in the middle of where it plays, and never past either end of the track. */
    @Test
    public void theKnobStaysOnTheTrack() {
        assertEquals(487, SeekBar.knobLeft(1000, 26, 30, 60));
        assertEquals(0, SeekBar.knobLeft(1000, 26, 0, 60));
        assertEquals(974, SeekBar.knobLeft(1000, 26, 60, 60));
        assertEquals("past the end of what is known", 974, SeekBar.knobLeft(1000, 26, 90, 60));
    }
}
