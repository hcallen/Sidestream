package app.rewind;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A stream that keeps stalling through all three reloads says so (owner, 2026-12-23: "yes, add it"; until then a
 * Twitch or YouTube player stayed on the site's own spinner with no word from Sidestream, and the built-in player only
 * said "Playback stopped" after player errors, not after stalls).
 */
public class StoppedTest {
    private static final long STALL = 20_000, RETRY = 30_000;

    /** Played for 5 s, stood still, and was reloaded three times without ever playing on; the time of the third reload. */
    private static long threeReloads(StreamView.Stall s) {
        for (int i = 0; i <= 5; i++) s.at(90_000 + i * 1_000L, i * 1_000L);
        long now = 26_000;
        for (int i = 0; i < 3; i++) {
            assertTrue("reload " + (i + 1), s.due(now, STALL, RETRY));
            assertFalse("not said while a reload is still to come", s.spent(now, STALL, RETRY));
            s.reloaded(now);
            now += 31_000;
        }
        return now - 31_000;
    }

    @Test public void itSaysSoOnceTheThirdReloadHadItsTimeToo() {
        StreamView.Stall s = new StreamView.Stall(0);
        long third = threeReloads(s);
        assertFalse(s.stopped());
        assertFalse("the third reload still has its time", s.spent(third + RETRY, STALL, RETRY));
        assertFalse(s.due(third + RETRY + 1, STALL, RETRY));
        assertTrue(s.spent(third + RETRY + 1, STALL, RETRY));
        assertTrue(s.stopped());
        assertFalse("said once, not at every look", s.spent(third + RETRY + 5_001, STALL, RETRY));
        assertTrue(s.stopped());
        assertFalse("and it isn't reloaded again by itself", s.due(third + 3_600_000, STALL, RETRY));
    }

    @Test public void aStreamThatPlaysNeverSaysIt() {
        StreamView.Stall s = new StreamView.Stall(0);
        for (int i = 0; i <= 120; i++) {
            s.at(i * 1_000L, i * 1_000L);
            assertFalse(s.spent(i * 1_000L, STALL, RETRY));
        }
        // One reload that worked: nothing to say either.
        StreamView.Stall once = new StreamView.Stall(0);
        for (int i = 0; i <= 5; i++) once.at(i * 1_000L, i * 1_000L);
        once.reloaded(26_000);
        for (int i = 0; i <= 90; i++) {
            once.at(5_000 + i * 1_000L, 27_000 + i * 1_000L);
            assertFalse(once.spent(27_000 + i * 1_000L, STALL, RETRY));
        }
        assertFalse(once.stopped());
    }

    @Test public void theWordsGoWhenItPlaysOnByItself() {
        StreamView.Stall s = new StreamView.Stall(0);
        long now = threeReloads(s) + RETRY + 1;
        assertTrue(s.spent(now, STALL, RETRY));
        // A frozen page that only jumps to where live is now isn't playing: the words stay.
        s.at(0, now + 1_000);
        s.at(4_314_665_000L, now + 2_000);
        assertTrue(s.stopped());
        // Three readings that play on, about as fast as the clock: it is back.
        s.at(4_314_666_000L, now + 3_000);
        s.at(4_314_667_000L, now + 4_000);
        assertTrue("two readings aren't enough", s.stopped());
        s.at(4_314_668_000L, now + 5_000);
        assertFalse(s.stopped());
        // ...and a later stall gets its three reloads again, and says so again after them.
        assertTrue(s.due(now + 5_000 + STALL + 1, STALL, RETRY));
    }

    @Test public void okTriesAgainWithThreeNewReloads() {
        StreamView.Stall s = new StreamView.Stall(0);
        long now = threeReloads(s) + RETRY + 1;
        assertTrue(s.spent(now, STALL, RETRY));
        s.again(now + 10_000);
        assertFalse(s.stopped());
        assertFalse("the load OK started has its time first", s.due(now + 10_000 + STALL, STALL, RETRY));
        long at = now + 10_000 + STALL + 1;
        int reloads = 0;
        for (int i = 0; i < 6 && s.due(at, STALL, RETRY); i++) {
            s.reloaded(at);
            reloads++;
            at += RETRY + 1;
        }
        assertEquals(3, reloads);
        assertTrue("still nothing: it says so again", s.spent(at, STALL, RETRY));
    }

    @Test public void theWordsAreTheBuiltInPlayersWithTheSitesReasonInFront() {
        I18n.use(Collections.emptyMap(), "en");
        assertEquals("Playback stopped\nPress OK to try again.", StreamView.stoppedSays(""));
        assertEquals("Playback stopped\nPress OK to try again.", StreamView.stoppedSays(null));
        assertEquals("Twitch: This video is only available to subscribers.\nPress OK to try again.",
                StreamView.stoppedSays("Twitch: This video is only available to subscribers."));
    }

    @Test public void theWatchdogTellsTheStreamAndBothPlayersSayIt() throws Exception {
        String dog = Sources.method(Sources.main("MultiView"), "    private final Runnable watchdog = new Runnable() {");
        ScreensTest.inOrder(dog, "if (s.stall.due(now, STALL_MS, STALL_MS + WATCH_EVERY_MS * 2)) {", "s.recover();",
                "if (s.stall.spent(now, STALL_MS, STALL_MS + WATCH_EVERY_MS * 2)) s.stopped();");
        // The built-in player: its message, and OK (which already tried again) starts the count over.
        String nat = Sources.main("NativeStream");
        String said = Sources.method(nat, "    void stopped() {");
        assertTrue(said.contains("showMessage(stoppedSays(null));"));
        assertTrue(Sources.method(nat, "    void recover() {").contains("stopped();"));
        assertEquals("live and past streams", 2, Sources.count(nat, "tryStalledAgain();"));
        assertEquals("the words are written once", 0, Sources.count(nat, "I18n.t(\"Playback stopped\")"));
        // Its words stand over the picture that froze: on the paused sign's dark backing, set once as the player is built.
        assertEquals(1, Sources.count(nat, "message.setBackground(Ui.rounded(PausedSign.BACKING, Ui.dp(a, 12)));"));
        assertEquals("dark enough to read white words on a white picture, see-through enough to show it is one", 0xB3000000, PausedSign.BACKING);
        // The web player: the loading screen comes back over the page with the words, without its turning circle.
        String web = Sources.main("WebStream");
        ScreensTest.inOrder(Sources.method(web, "    void stopped() {"), "cover.setVisibility(View.VISIBLE);", "coverSpinner.setVisibility(View.GONE);",
                "coverText.setText(stoppedSays(siteReason()));", "stoppedShown = true;", "helpShown = true;", "syncPaused();");
        // They stay over a frozen page that still holds a picture, and nothing taps at the page meanwhile.
        assertTrue(web.contains("if (found && readyState >= 2 && cover.getVisibility() == View.VISIBLE && !saysStopped()) {"));
        assertTrue(web.contains("if (!saysStopped() && gateDue("));
        assertTrue(Sources.method(web, "    private boolean saysStopped() {").contains("return stoppedShown && stall.stopped();"));
        // Loading again (OK, a seek, a reload) brings the circle back and takes the words away.
        ScreensTest.inOrder(Sources.method(web, "    private void coverSays(String text) {"), "coverText.setText(text);",
                "coverSpinner.setVisibility(View.VISIBLE);", "stoppedShown = false;");
        // OK tries again, for a past stream and (through the shared live keys) a live one.
        ScreensTest.inOrder(Sources.method(web, "    boolean retryOnOk() {"), "if (!saysStopped()) return false;", "tryStalledAgain();", "userPaused = false;", "recover();", "return true;");
        // ...and so does a play or pause key: a pause under the words would hold the page it loads next on its first picture.
        ScreensTest.inOrder(Sources.method(web, "    private void togglePlay() {"), "if (retried()) return;", "if (video == null) {", "if (loading()) {");
        ScreensTest.inOrder(Sources.method(web, "    void toggleLive() {"), "if (retried()) return;", "if (livePaused) playLive();", "else pauseLive();");
        // Loaded again some other way (a seek, another quality): that load gets its reloads back as well.
        ScreensTest.inOrder(Sources.method(web, "    private void coverSays(String text) {"), "if (stoppedShown) {", "stoppedShown = false;", "if (stall.stopped()) tryStalledAgain();");
        // A frozen page that still calls itself playing doesn't keep the TV awake under the words.
        assertTrue(Sources.method(web, "    boolean playingNow() {").contains("return !saysStopped() && playing(found, paused, userPaused, ended);"));
        assertTrue(Sources.method(Sources.main("StreamView"), "    final boolean liveKey(KeyEvent e) {").contains("if (retried()) return true;"));
        // (retried: the try itself, then a look at whether a stream that had ended is back; EndChecksTest)
        ScreensTest.inOrder(Sources.method(Sources.main("StreamView"), "    final boolean retried() {"), "if (!retryOnOk()) return false;", "triedAgain();", "return true;");
        assertTrue(Sources.method(Sources.main("StreamView"), "    final void tryStalledAgain() {").contains("stall.again(android.os.SystemClock.uptimeMillis());"));
    }

    /**
     * Found while testing the above: a reload is asked of a player that still holds the stalled page, and that page
     * went on answering "there is a picture" until the new one arrived, so the loading screen came down at once.
     */
    @Test public void aPageBeingReplacedDoesntAnswerForTheNewOne() throws Exception {
        // now, until (uptime ms)
        assertTrue(WebStream.oldPageAnswers(1_000, 16_000));
        assertTrue(WebStream.oldPageAnswers(15_999, 16_000));
        assertFalse("a new page that never arrives doesn't silence the player for good", WebStream.oldPageAnswers(16_000, 16_000));
        assertFalse("the new page took over", WebStream.oldPageAnswers(1_000, 0));
        assertTrue("longer than a page takes to arrive, shorter than the wait before a stream is called stuck",
                WebStream.NEW_PAGE_MS >= 5_000 && WebStream.NEW_PAGE_MS <= 20_000);
        String web = Sources.main("WebStream");
        assertTrue(Sources.method(web, "    private android.webkit.ValueCallback<String> pollAnswer() {")
                .contains("if (generation == loadGeneration && resumed && !oldPageAnswers(SystemClock.uptimeMillis(), oldPageUntil)) onPoll(result);"));
        // Every page a stream is loaded from goes through the one place that notes it (the other loadUrl empties a closed player).
        ScreensTest.inOrder(Sources.method(web, "    private void open(String url) {"), "oldPageUntil = SystemClock.uptimeMillis() + NEW_PAGE_MS;", "web.loadUrl(url);");
        assertEquals(2, Sources.count(web, "web.loadUrl("));
        assertEquals(1, Sources.count(web, "web.loadUrl(\"about:blank\");"));
        ScreensTest.inOrder(Sources.method(web, "    private void load(long ms) {"), "oldPageUntil = SystemClock.uptimeMillis() + NEW_PAGE_MS;", "web.loadDataWithBaseURL(");
        // The new page says when it is the one on screen.
        assertTrue(web.contains("if (view == web) oldPageUntil = 0; // the new page is the one answering now"));
        ScreensTest.inOrder(web, "public void onPageFinished(WebView view, String url) {", "if (view != web) return;", "oldPageUntil = 0;", "volumePage.reset();");
    }
}
