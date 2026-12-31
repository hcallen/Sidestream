package app.rewind;

import android.view.KeyEvent;

import org.junit.Test;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The players' audit before the release of 2026-12-31: what each of its findings must not do again. */
public class AuditPlayerTest {
    /** "X is offline." counted as a message OK tries again on, so OK on Add stream, Past streams or Follow only loaded the channel again. */
    @Test public void okPressesAnOfflineChannelsButtons() throws Exception {
        // message up, says offline, buttons up
        assertFalse("its buttons are up", NativeStream.okRetries(true, true, true));
        assertTrue("Back put the bar away, or the channel is live without an address: a bar without buttons", NativeStream.okRetries(true, true, false));
        assertTrue("one that failed says OK tries again, bar or not", NativeStream.okRetries(true, false, true));
        assertTrue(NativeStream.okRetries(true, false, false));
        assertFalse("it plays", NativeStream.okRetries(false, false, true));
        String s = Sources.main("NativeStream");
        assertTrue(Sources.method(s, "    boolean retryOnOk() {").contains(
                "if (!okRetries(message.getVisibility() == View.VISIBLE, saysOffline, liveBar.buttonsUp())) return false;"));
        // Only that message: any later one takes it back.
        ScreensTest.inOrder(Sources.method(s, "    private void loadLive(int load, int attempt) {"), "showMessage(I18n.f(\"%s is offline.\", ch.name));", "saysOffline = true;", "showOverlay();");
        assertEquals(1, Sources.count(s, "saysOffline = true;"));
        assertTrue("a live channel's bar has none", Sources.method(Sources.main("LiveBar"), "    boolean buttonsUp() {").contains("return hasButtons() && getVisibility() == VISIBLE;"));
        assertTrue(Sources.method(s, "    private void showMessage(String s) {").contains("saysOffline = false;"));
        // Then the release goes on to the button: the channel isn't live, and the bar is up.
        ScreensTest.inOrder(Sources.method(Sources.main("StreamView"), "    final boolean liveKey(KeyEvent e) {"), "if (retried()) return true;",
                "if (channel != null && channel.live) {", "if (!visible) {", "return false;");
    }

    /** The bar's buttons drawn again while it is up took the highlight with them. */
    @Test public void theHighlightStaysOnItsButton() throws Exception {
        ScreensTest.inOrder(Sources.method(Sources.main("LiveBar"), "    void show(Channel c) {"), "LinearLayout was = buttons;", "buttons = c.live ? null : buttons(c);",
                "card.addView(buttons,", "was.indexOfChild(was.getFocusedChild());", "if (takesFocus() && !Sheet.isOpen(a))",
                "buttons.getChildAt(Math.max(0, on)).requestFocus();", "if (was != null) card.removeView(was);", "if (buttons != null && takesFocus()) Sheet.returnTo(a, buttons, buttons.getChildAt(0));");
        String made = Sources.method(Sources.main("LiveBar"), "    private LinearLayout buttons(Channel c) {");
        for (String tag : new String[]{"add", "past", "follow"}) assertTrue("a menu opened from it finds it again: " + tag, made.contains(".setTag(\"" + tag + "\");"));
        assertFalse("and nothing moves it to the first after that", Sources.method(Sources.main("WebStream"), "    private void refreshChannel(int attempt) {").contains("focusFirst()"));
    }

    /** Two offline channels of a line-up: the bar of the one that isn't picked took the highlight, and OK followed the wrong channel. */
    @Test public void onlyThePickedStreamsBarTakesTheHighlight() throws Exception {
        String bar = Sources.main("LiveBar"), player = Sources.main("MultiView");
        assertTrue(Sources.method(bar, "    private boolean takesFocus() {").contains("return getVisibility() == VISIBLE && leads.getAsBoolean();"));
        ScreensTest.inOrder(Sources.method(bar, "    void focusFirst() {"), "if (buttons == null || !takesFocus() || buttons.hasFocus()) return;",
                "if (Sheet.isOpen(a)) Sheet.returnTo(a, first);", "else first.requestFocus();");
        assertEquals("nowhere else", 2, Sources.count(bar, "requestFocus();"));
        for (String s : new String[]{"NativeStream", "WebStream"}) assertTrue(s, Sources.main(s).contains("new LiveBar(a, images, store, channel.service, this::leads,"));
        ScreensTest.inOrder(Sources.method(player, "    private void highlightMoved(int was) {"), "activePane().s.takeHighlight(true);");
        // An arrow past its buttons picks another stream: Android would go on to a button of that one's bar by itself.
        for (int at = 0; at < 3; at++) {
            assertEquals("right from " + at, at < 2, LiveBar.hasNext(at, 1, 3));
            assertEquals("left from " + at, at > 0, LiveBar.hasNext(at, -1, 3));
        }
        assertFalse("on none of them", LiveBar.hasNext(-1, 1, 3));
        assertTrue(Sources.method(bar, "    boolean usesArrow(int keyCode) {").contains("if (!buttonsUp() || !StreamView.sideways(keyCode)) return false;"));
        assertTrue(Sources.method(Sources.main("NativeStream"), "    boolean usesArrow(int keyCode) {").contains("return (liveBar != null && liveBar.usesArrow(keyCode))"));
        assertTrue(Sources.method(Sources.main("WebStream"), "    boolean usesArrow(int keyCode) {").contains("return liveBar.usesArrow(keyCode)"));
        ScreensTest.inOrder(Sources.method(Sources.main("StreamView"), "    final void takeHighlight(boolean picked) {"), "!liveBar.hasButtons()) return;", "if (picked) showOverlay();", "else liveBar.focusFirst();");
        ScreensTest.inOrder(Sources.method(Sources.main("LiveBar"), "    boolean usesArrow(int keyCode) {"), "if (!buttonsUp() || !StreamView.sideways(keyCode)) return false;", "        return hasNext(buttons.indexOfChild(buttons.getFocusedChild()),");
        for (String s : new String[]{"NativeStream", "WebStream"}) ScreensTest.inOrder(Sources.method(Sources.main(s), "    void showOverlay() {"), "raise(liveBar);", "liveBar.focusFirst();");
        ScreensTest.inOrder(Sources.method(player, "    private void settle() {"), "active = Math.max(0, panes.size() - 1);", "a.s.takeHighlight(false);");
    }

    /** A channel called "Music" was shown translated in these menus. */
    @Test public void channelsInTheMenusKeepTheirNames() throws Exception {
        assertTrue(Sources.main("LiveEnd").contains("new Sheet.Row(\"▶  \" + c.name, note, () -> go.accept(c), true).named()"));
        String player = Sources.main("MultiView");
        for (String row : new String[]{"\"⭐  Put in main view\", s.name(),", "\"⛶  Watch this one full screen\", s.name(),"}) {
            int at = player.indexOf(row), end = player.indexOf("}, false)", at);
            assertTrue(row, at > 0 && end > at && player.startsWith("}, false).namedValue()", end));
        }
    }

    /** One failed look at the channel left a line-up's YouTube stream black for good: it is asked again, and once more with OK. */
    @Test public void aFailedLookAtTheChannelIsTriedAgain() throws Exception {
        String s = Sources.main("WebStream"), look = Sources.method(s, "    private void refreshChannel(int attempt) {");
        ScreensTest.inOrder(look, "lookupFailed = false;", "io.execute(", "} catch (Exception e) {", "main.post(() -> {", "if (isFinishing() || channel != c) return;",
                "long wait = NativeStream.loadRetryDelay(attempt);", "lookupFailed = wait < 0;", "if (lookupFailed) return;",
                "if (!isFinishing() && channel == c) refreshChannel(attempt + 1);", "}, wait);");
        assertFalse("the stream's thread mustn't sleep", look.contains("Thread.sleep"));
        assertTrue(Sources.method(s, "    void begin() {").contains("refreshChannel(0);"));
        // failed, a page loaded, the screen says it isn't starting, bar up
        assertTrue(WebStream.okLooksAgain(true, false, true, false));
        assertFalse("still being asked", WebStream.okLooksAgain(false, false, true, false));
        assertFalse("Twitch plays by its name alone", WebStream.okLooksAgain(true, true, true, false));
        assertFalse("still says it's loading", WebStream.okLooksAgain(true, false, false, false));
        assertFalse("the bar's buttons are up", WebStream.okLooksAgain(true, false, true, true));
        ScreensTest.inOrder(Sources.method(s, "    boolean retryOnOk() {"), "okLooksAgain(lookupFailed, webLoaded, loading() && helpShown,",
                "coverSays(I18n.t(\"Loading…\"));", "openedAt = SystemClock.uptimeMillis();", "refreshChannel(0);", "return true;", "if (!saysStopped()) return false;");
    }

    /** Menu while going back through a live stream left its timer running: the stream changed under the options. Play and pause got through too. */
    @Test public void otherKeysDontLeaveGoingBackRunning() throws Exception {
        for (int k : new int[]{KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN})
            assertTrue("key " + k, LiveScrub.doesNothing(k));
        for (int k : new int[]{KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_VOLUME_MUTE}) assertFalse("key " + k, LiveScrub.doesNothing(k));
        String key = Sources.method(Sources.main("LiveScrub"), "    boolean key(KeyEvent e, Channel c) {");
        ScreensTest.inOrder(key, "if (k == KeyEvent.KEYCODE_MENU && down) {", "cancel();", "barAgain();", "return false;", "return doesNothing(k);");
    }

    /** A place chosen past what was loaded, just before the screen went away, was forgotten on coming back, and then saved over. */
    @Test public void aPlacePastWhatWasLoadedIsGoneToOnReturn() throws Exception {
        String s = Sources.main("WebStream");
        ScreensTest.inOrder(Sources.method(s, "    void resume() {"), "if (leftBeyond >= 0) {", "posMs = leftBeyond;", "positionTrusted = true;", "recoverOnResume = true;", "leftBeyond = -1;",
                "if (recoverOnResume) {", "carryOnAfterGone(afterGone(livePaused, video != null && !resumesPlaying(), true));", "return;");
        assertTrue("loaded there", Sources.method(s, "    void recover() {").contains("reloadAt(resumeSpot());"));
        assertEquals("the trusted place, not where it once started", 5_400_000, WebStream.resumeSpot(true, 5_400_000, 60_000));
        // It played: it plays on. It was paused: it loads, and stays paused.
        assertEquals(WebStream.GONE_LOADS_NOW, WebStream.afterGone(false, false, true));
        assertEquals(WebStream.GONE_LOADS_PAUSED, WebStream.afterGone(false, true, true));
    }

    /** Coming back to a live stream that had ended played its last seconds again. */
    @Test public void anEndedLiveStreamStaysEndedOnReturn() throws Exception {
        String s = Sources.method(Sources.main("NativeStream"), "    void resume() {");
        ScreensTest.inOrder(s, "boolean ended = player.getPlaybackState() == Player.STATE_ENDED;", "if (!ended) {", "player.seekToDefaultPosition();", "if (back) decode();", "if (!ended) player.play();");
        assertEquals(1, Sources.count(s, "seekToDefaultPosition()"));
        assertEquals("a past stream's, and this one", 2, Sources.count(s, "player.play();"));
    }

    /** Too little memory for a long chat closed the app: it is a replay with nothing to show, and the next one is worked out as usual. */
    @Test public void runningOutOfMemoryIsNoAnswerNotACrash() throws Exception {
        ReplayJobs<Integer> jobs = new ReplayJobs<>();
        LinkedBlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
        Integer[] got = {5};
        jobs.join("replay", main::add, () -> {
            throw new OutOfMemoryError("made up");
        }, v -> got[0] = v);
        Runnable answer = main.poll(3, TimeUnit.SECONDS);
        assertNotNull("whoever waits is told", answer);
        answer.run();
        assertNull(got[0]);
        jobs.join("replay", main::add, () -> 7, v -> got[0] = v);
        main.poll(3, TimeUnit.SECONDS).run();
        assertEquals(Integer.valueOf(7), got[0]);
    }

    /** At the end of a Kick recording's copy the place was saved only after it had been given up for the new copy: not at all. */
    @Test public void thePlaceIsSavedBeforeANewerCopyLoads() throws Exception {
        String s = Sources.main("NativeStream");
        ScreensTest.inOrder(Sources.method(s, "    private boolean refreshSnapshot() {"), "return false;", "save();", "startMs = Math.max(0, d - 2000);", "startApplied = false;", "playVideo();");
        assertTrue("nothing is saved without a place", Sources.method(s, "    void save() {").contains("if (!startApplied) return;"));
        assertTrue("with no newer copy it goes on to live, or ends", s.contains("if (!refreshSnapshot()) caughtUpOrEnded();"));
    }
}
