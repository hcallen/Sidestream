package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.*;

/** The player screen's small rules: the go-live card's keys, zapping, the seek bar, and what happens on leaving and coming back. */
public class PlayerAuditTest {
    private static final boolean DOWN = true, UP = false, OK = false, BACK = true, CARD = true, NO_CARD = false, ROOM = true;

    /** A repeat here is one of a press held well past a hold's length (700 ms). */
    private static int press(MultiView.CardKeys k, boolean card, boolean back, boolean canAdd, boolean down, int repeat) {
        return k.key(card, back, canAdd, down, repeat, repeat > 0 ? 700 : 0, false);
    }

    /** OK let go before 400 ms (the hold time, Android's own) watches; kept down that long it adds. */
    @Test public void aPressOnTheCardWatchesAndAHoldAdds() {
        MultiView.CardKeys k = new MultiView.CardKeys();
        long t = 3_600_000;
        assertEquals(MultiView.CardKeys.EAT, k.key(CARD, OK, ROOM, DOWN, 0, t, false));
        assertEquals(MultiView.CardKeys.EAT, k.key(CARD, OK, ROOM, DOWN, 1, t + 300, false));
        assertEquals(MultiView.CardKeys.WATCH, k.key(CARD, OK, ROOM, UP, 0, t + 350, false));
        assertEquals(MultiView.CardKeys.EAT, k.key(CARD, OK, ROOM, DOWN, 0, t + 5000, false));
        assertEquals(MultiView.CardKeys.EAT, k.key(CARD, OK, ROOM, DOWN, 1, t + 5350, false));
        assertEquals("held 400 ms: added beside", MultiView.CardKeys.ADD, k.key(CARD, OK, ROOM, DOWN, 2, t + 5400, false));
    }

    // ---------------- the go-live card ----------------

    /** Held, OK adds the stream once; the repeats and release that follow, the card gone, never reach the new stream. */
    @Test public void holdingOkOnTheCardAddsOnceAndKeepsTheRestOfThePress() {
        MultiView.CardKeys k = new MultiView.CardKeys();
        assertEquals(MultiView.CardKeys.EAT, press(k, CARD, OK, ROOM, DOWN, 0));
        assertEquals(MultiView.CardKeys.ADD, press(k, CARD, OK, ROOM, DOWN, 1));
        assertEquals("a repeat would open the new stream's options", MultiView.CardKeys.EAT, press(k, NO_CARD, OK, ROOM, DOWN, 2));
        assertEquals(MultiView.CardKeys.EAT, press(k, NO_CARD, OK, ROOM, DOWN, 3));
        assertEquals(MultiView.CardKeys.EAT, press(k, NO_CARD, OK, ROOM, UP, 0));
        assertEquals("the next OK is the stream's", MultiView.CardKeys.PASS, press(k, NO_CARD, OK, ROOM, DOWN, 0));
        assertEquals(MultiView.CardKeys.PASS, press(k, NO_CARD, OK, ROOM, UP, 0));
    }

    /** A menu took the held press's release: the next OK still isn't swallowed. */
    @Test public void aReleaseThatNeverCameDoesNotEatTheNextPress() {
        MultiView.CardKeys k = new MultiView.CardKeys();
        press(k, CARD, OK, ROOM, DOWN, 0);
        press(k, CARD, OK, ROOM, DOWN, 1);
        assertEquals(MultiView.CardKeys.PASS, press(k, NO_CARD, OK, ROOM, DOWN, 0));
        assertEquals(MultiView.CardKeys.PASS, press(k, NO_CARD, OK, ROOM, UP, 0));
    }

    @Test public void aShortOkWatchesAndWithNoRoomALongOneToo() {
        MultiView.CardKeys k = new MultiView.CardKeys();
        press(k, CARD, OK, ROOM, DOWN, 0);
        assertEquals(MultiView.CardKeys.WATCH, press(k, CARD, OK, ROOM, UP, 0));
        press(k, CARD, OK, !ROOM, DOWN, 0);
        assertEquals(MultiView.CardKeys.EAT, press(k, CARD, OK, !ROOM, DOWN, 1));
        assertEquals(MultiView.CardKeys.WATCH, press(k, CARD, OK, !ROOM, UP, 0));
    }

    /** OK was already down (to pause) when the card came up: letting go pauses, it doesn't change the stream. */
    @Test public void aPressFromBeforeTheCardStaysTheStreams() {
        MultiView.CardKeys k = new MultiView.CardKeys();
        assertEquals(MultiView.CardKeys.PASS, press(k, NO_CARD, OK, ROOM, DOWN, 0));
        assertEquals(MultiView.CardKeys.PASS, press(k, CARD, OK, ROOM, UP, 0));
    }

    /** The card's time ran out, or another card took its place, with OK down: that press does nothing. */
    @Test public void aPressWhoseCardWentDoesNothing() {
        MultiView.CardKeys k = new MultiView.CardKeys();
        press(k, CARD, OK, ROOM, DOWN, 0);
        assertEquals(MultiView.CardKeys.EAT, press(k, NO_CARD, OK, ROOM, UP, 0));
        press(k, CARD, OK, ROOM, DOWN, 0);
        k.newCard();
        assertEquals(MultiView.CardKeys.EAT, press(k, CARD, OK, ROOM, UP, 0));
    }

    @Test public void backDismissesTheCardAndNothingElse() {
        MultiView.CardKeys k = new MultiView.CardKeys();
        assertEquals(MultiView.CardKeys.DISMISS, press(k, CARD, BACK, ROOM, DOWN, 0));
        assertEquals(MultiView.CardKeys.EAT, press(k, NO_CARD, BACK, ROOM, DOWN, 1));
        assertEquals(MultiView.CardKeys.EAT, press(k, NO_CARD, BACK, ROOM, UP, 0));
        assertEquals("the next one leaves", MultiView.CardKeys.PASS, press(k, NO_CARD, BACK, ROOM, DOWN, 0));
    }

    // ---------------- the sleep timer on a live stream ----------------

    @Test public void aTimerSetToTheEndStopsALiveStreamInsteadOfGoingOn() throws Exception {
        for (String mode : LiveEnd.MODES) assertEquals(mode, LiveEnd.Then.SLEEP, LiveEnd.then(true, true, mode));
        assertEquals("a stream beside the highlighted one", LiveEnd.Then.NOTHING, LiveEnd.then(false, true, LiveEnd.NEXT));
        assertEquals(LiveEnd.Then.OFFER, LiveEnd.then(true, false, LiveEnd.NEXT));
        assertEquals(LiveEnd.Then.NOTHING, LiveEnd.then(true, false, LiveEnd.OFF));
        assertTrue(Sources.method(Sources.main("LiveEnd"), "    static void offer(").contains("if (then == Then.SLEEP) SleepTimer.onVideoEnded(s.a);"));
    }

    /** With nothing done when a live stream ends, nobody looked for the end either: a timer set to it never went off. */
    @Test public void aTimerSetToTheEndHasALiveStreamsEndLookedFor() throws Exception {
        assertTrue(LiveEnd.looked(LiveEnd.OFF, true));
        assertFalse(LiveEnd.looked(LiveEnd.OFF, false));
        assertTrue(LiveEnd.looked(LiveEnd.ASK, false));
        StreamView.EndChecks checks = new StreamView.EndChecks();
        assertFalse(checks.change(true, LiveEnd.OFF, false));
        assertTrue("the timer was set", checks.change(true, LiveEnd.OFF, true));
        assertTrue("and turned off again", checks.change(true, LiveEnd.OFF, false));
        assertTrue(Sources.method(Sources.main("SleepTimer"), "    static void set(int i)").contains("((MultiView) on).sleepChanged();"));
        assertTrue(Sources.method(Sources.main("MultiView"), "    void sleepChanged() {").contains("updateEndChecks();"));
        assertEquals(LiveEnd.Then.SLEEP, LiveEnd.then(true, true, LiveEnd.OFF));
    }

    // ---------------- the seek bar ----------------

    /** The ticks follow the bar's width (chat beside the video, a stream added), not only the length. */
    @Test public void bookmarkTicksFollowTheBarsWidth() {
        List<Long> marks = Arrays.asList(0L, 1_800_000L, 3_600_000L);
        assertArrayEquals(new int[]{0, 496, 992}, SeekBar.tickLefts(marks, 3_600_000, 1000, 8));
        assertArrayEquals(new int[]{0, 246, 492}, SeekBar.tickLefts(marks, 3_600_000, 500, 8));
        assertArrayEquals("twice as long", new int[]{0, 246, 496}, SeekBar.tickLefts(marks, 7_200_000, 1000, 8));
        assertEquals("not laid out yet", 0, SeekBar.tickLefts(marks, 3_600_000, 0, 8).length);
        assertEquals("length not known yet", 0, SeekBar.tickLefts(marks, 0, 1000, 8).length);
    }

    /** Asked every second, also while paused: what already shows isn't set again, and the ticks are always looked at. */
    @Test public void aBarThatDidNotChangeIsNotLaidOutAgain() throws Exception {
        assertEquals(250, SeekBar.fillWidth(1000, 900_000, 3_600_000));
        assertEquals("a second of a long stream is no new width", 250, SeekBar.fillWidth(1000, 901_000, 3_600_000));
        assertEquals(1000, SeekBar.fillWidth(1000, 4_000_000, 3_600_000));
        String bar = Sources.main("SeekBar"), update = Sources.method(bar, "    void update(long pos, long pending");
        assertFalse("texts only through Ui.setText, which leaves the same words alone", update.matches("(?s).*\\b(left|whole|state|countdown)\\.setText\\(.*"));
        assertEquals("the times, the state and the countdown", 4, Sources.count(update, "Ui.setText("));
        assertTrue(update.contains("if (lp.width != filled) {"));
        assertTrue("whatever changed, not only the length", update.contains("\n        drawMarks(total);"));
        assertTrue(Sources.method(bar, "    private void drawMarks(").contains("if (lp.leftMargin == at[i]) continue;"));
    }

    // ---------------- pictures in the panels ----------------

    @Test public void aPictureThatLeftMemoryIsAskedForAgain() {
        Asks<String> p = new Asks<>();
        assertTrue(p.ask("a", 1_000_000));
        assertFalse("on its way", p.ask("a", 1_001_000));
        assertTrue("another one", p.ask("b", 1_001_000));
        p.done("a", true, 1_002_000);
        assertTrue("loaded, then pushed out by chat's", p.ask("a", 1_003_000));
        p.done("a", false, 1_004_000);
        assertFalse("just failed: not every second", p.ask("a", 1_005_000));
        assertTrue("a while later", p.ask("a", 1_004_000 + 120_000));
    }

    // ---------------- moving the highlight ----------------

    @Test public void aNewOutlineStopsTheFadeOfTheLast() throws Exception {
        String mv = Sources.main("MultiView");
        assertTrue(Sources.method(mv, "    private void stopFade() {").contains("fading.cancel();"));
        assertTrue("the running one is the one kept", Sources.method(mv, "    private android.animation.Animator fading;").contains("fading = android.animation.ObjectAnimator"));
        String flash = Sources.method(mv, "    private void flashOutline() {");
        int stop = flash.indexOf("stopFade();");
        assertTrue(stop >= 0 && stop < flash.indexOf("outline.setAlpha(255);"));
        assertTrue(Sources.method(mv, "    private void dropOutline() {").contains("stopFade();"));
    }

    /** With four web players each change of sound is a page script: an arrow press runs two, not four. */
    @Test public void movingTheHighlightChangesTheSoundOfTwoStreams() throws Exception {
        String moved = Sources.method(Sources.main("MultiView"), "    private void highlightMoved(int was) {");
        assertTrue(moved.contains("int[] moved = followHighlight(was, active, panes.size());"));
        assertTrue(moved.contains("for (int i : moved) applySound(i);"));
        assertFalse("not every stream's", moved.contains("applySound();"));
    }

    /** Adding a stream leaves the highlight, and so the sound, keys and chat, on the one you're watching: only you move it (owner, 2026-12-31). */
    @Test public void addingAStreamLeavesTheHighlightWhereItIs() throws Exception {
        String mv = Sources.main("MultiView");
        String add = Sources.method(mv, "    private void addPane(");
        ScreensTest.inOrder(add, "newPane(c, v, startMs, false);", "settle();", "beginPane(p.s);");
        assertFalse(add.contains("active ="));
        assertFalse(add.contains("setActive("));
        assertFalse("nor as the pane is made", Sources.method(mv, "    private Pane newPane(").contains("active ="));
        // settle() only brings a highlight back inside the list; the sound goes by it.
        String settle = Sources.method(mv, "    private void settle() {");
        assertEquals(1, Sources.count(settle, "active = "));
        assertTrue(settle.contains("if (active >= panes.size()) active = Math.max(0, panes.size() - 1);"));
        assertTrue(Sources.method(mv, "    private void applySound(int i) {").contains("setMuted(allMuted || i != active);"));
    }

    // ---------------- zapping ----------------

    private static Channel live(String id) {
        Channel c = new Channel();
        c.id = id;
        return c;
    }

    @Test public void zappingSkipsStreamsAlreadyOnScreen() {
        Channel a = live("Aspen"), b = live("Birch"), c = live("Cedar"), d = live("Dogwood");
        List<Channel> all = Arrays.asList(a, b, c, d);
        HashSet<String> on = new HashSet<>(Arrays.asList("kick:aspen", "kick:birch"));
        assertSame("past the one beside it", c, MultiView.zapTarget(all, a, on, 1));
        assertSame(d, MultiView.zapTarget(all, a, on, -1));
        assertSame("round the end", a, MultiView.zapTarget(all, d, new HashSet<>(Collections.singletonList("kick:dogwood")), 1));
        assertNull("nowhere else to go: the picker", MultiView.zapTarget(Arrays.asList(a, b), a, on, 1));
        assertNull(MultiView.zapTarget(new ArrayList<>(), a, on, 1));
        assertSame("one that isn't followed starts at the top", c, MultiView.zapTarget(all, live("Elm"), on, 1));
    }

    // ---------------- leaving and coming back ----------------

    @Test public void aPlayerThatStoppedOnAnErrorLoadsAgainOnReturn() throws Exception {
        assertTrue(NativeStream.reloadOnResume(true, false));
        assertFalse("playing, or paused as usual", NativeStream.reloadOnResume(false, false));
        assertFalse("it said so: OK tries again", NativeStream.reloadOnResume(true, true));
        String resume = Sources.method(Sources.main("NativeStream"), "    void resume() {");
        int check = resume.indexOf("if (player != null && reloadOnResume("), load = resume.indexOf("retryLoad.run();", check);
        assertTrue("paused live waits for you", check > resume.indexOf("if (livePaused) {"));
        assertTrue("loads before it's told to play", load > check && load < resume.indexOf("player.play();"));
    }

    /** Time away isn't time it took to start: no "This stream isn't starting" the moment you're back. */
    @Test public void theWaitForTheStartBeginsAgainOnReturn() throws Exception {
        String resume = Sources.method(Sources.main("WebStream"), "    void resume() {");
        int wait = resume.indexOf("loadWaitFromNow();");
        assertTrue(wait >= 0 && wait < resume.indexOf("schedulePoll();"));
    }

    /** Left while a spot was being chosen: that spot is saved, once, also past what's loaded of a stream still going. */
    @Test public void leavingWhileSeekingKeepsTheChosenSpot() throws Exception {
        assertEquals(7_200_000, WebStream.stepFrom(7_200_000, -1, 3_600_000));
        assertEquals(3_600_000, WebStream.stepFrom(-1, -1, 3_600_000));
        String web = Sources.main("WebStream"), pause = Sources.method(web, "    void pause() {");
        int at = pause.indexOf("long at = stepFrom(pendingSeekMs, -1, posMs);"), drop = pause.indexOf("pendingSeekMs = -1;");
        assertTrue("read before it's let go", at >= 0 && at < drop);
        assertTrue(pause.indexOf("save(at);") > drop);
        assertFalse("the old spot isn't saved over it", pause.contains("save();"));
        assertTrue(Sources.method(web, "    private void save(long at) {").contains("durMs : at, Math.max(video.durationMs, at));"));
    }

    /** The sleep timer's times go by half hours, up to 3 hours (owner, 2026-12-23: no 15 minutes). */
    @Test public void theSleepTimerGoesByHalfHours() {
        assertEquals(Arrays.asList("Off", "30 min", "1 h", "1 h 30 min", "2 h", "2 h 30 min", "3 h", "End of video"), Arrays.asList(SleepTimer.choices()));
    }

    /** The phone page's button steps through the same choices as the menu. */
    @Test public void thePhonesSleepButtonStepsThroughEveryChoice() {
        List<String> all = Arrays.asList(SleepTimer.choices());
        assertEquals("30 min", all.get(SleepTimer.after(false, -1)));
        assertEquals("1 h", all.get(SleepTimer.after(false, 29)));
        assertEquals("1 h", all.get(SleepTimer.after(false, 14)));
        assertEquals("1 h 30 min", all.get(SleepTimer.after(false, 59)));
        assertEquals("End of video", all.get(SleepTimer.after(false, 179)));
        assertEquals("Off", all.get(SleepTimer.after(true, -1)));
    }

    /** Both bars (past and live) show the service's icon just left of the channel's name, not in a row of its own. */
    @Test
    public void theServiceIconIsLeftOfTheChannelName() throws Exception {
        String card = Sources.main("StreamBar");
        assertInOrder(card, "top.addView(title,", "info.addView(top)", "who.addView(line,", "info.addView(who)");
        // Put first in that row where the bar is sized for its window (BarSizeTest), so it's as tall as the text beside it.
        assertInOrder(Sources.method(card, "final void size(float k)"), "who.removeViewAt(0);", "who.addView(ServiceIcons.badge(a, service,");
        assertTrue("whose it is first", Sources.method(Sources.main("SeekBar"), "    private static String described(Context c, Video v) {").contains("Ui.dots(v.channelName, "));
    }

    private static void assertInOrder(String source, String... parts) {
        int at = -1;
        for (String p : parts) {
            int next = source.indexOf(p, at + 1);
            assertTrue(p, next > at);
            at = next;
        }
    }
}
