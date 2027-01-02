package app.rewind;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/** Fixes from the December 2026 playback audit. */
public class PlaybackFixesTest {
    private static String body(String src, String head) {
        int at = src.indexOf(head);
        assertTrue(head, at >= 0);
        return src.substring(at, src.indexOf("\n    }\n", at));
    }

    // ---------------- a menu that outlives its stream ----------------

    @Test public void menuRowsDoNothingOnceTheirStreamHasClosed() {
        int[] runs = {0, 0};
        boolean[] closed = {false};
        Sheet.Row r = new Sheet.Row("⏩  Speed", "Normal", () -> runs[0]++, true).hold(() -> runs[1]++).off("why");
        Sheet.Row g = StreamView.whileOpen(r, () -> closed[0]);
        g.action.run();
        g.hold.run();
        assertArrayEquals(new int[]{1, 1}, runs);
        closed[0] = true;
        g.action.run();
        g.hold.run();
        assertArrayEquals("a closed stream's rows act on nothing", new int[]{1, 1}, runs);
        // the same row otherwise
        assertEquals("⏩  Speed", g.title);
        assertEquals("Normal", g.value);
        assertTrue(g.keepOpen);
        assertEquals("why", g.off);
        Sheet.Row badged = StreamView.whileOpen(new Sheet.Row("X", null, () -> {}, false).badge(Service.YOUTUBE, true), () -> false);
        assertEquals(Service.YOUTUBE, badged.service);
        assertTrue(badged.live);
        assertTrue("its icon stays before its name", StreamView.whileOpen(new Sheet.Row("X", null, () -> {}, false).iconFirst(Service.KICK), () -> false).iconFirst);
        assertEquals("a choice's picture is copied too", Icons.chatWidth(0.25f),
                StreamView.whileOpen(new Sheet.Row("X", null, () -> {}, false).iconFirst(Icons.chatWidth(0.25f)), () -> false).icon);
        Sheet.Row h = Sheet.Row.heading("Streams");
        assertSame(h, StreamView.whileOpen(h, () -> true));
        // whileOpen copies a row field by field: a field added to Row must be copied there too
        int fields = 0;
        for (java.lang.reflect.Field f : Sheet.Row.class.getDeclaredFields()) if (!f.isSynthetic() && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) fields++;
        assertEquals("Sheet.Row has a new field: copy it in StreamView.whileOpen", 27, fields);
        assertTrue("a sentence still wraps", StreamView.whileOpen(new Sheet.Row("X", null, () -> {}, false).wraps(), () -> false).wraps);
        String[][] faces = {{"Ann", "a.jpg"}};
        assertTrue("a past stream's picture is wide", StreamView.whileOpen(Sheet.Row.video(null, new Video(), "Title", "Today", () -> {}, false), () -> false).wide);
        assertSame("a group's pictures", faces, StreamView.whileOpen(Sheet.Row.group(null, "Relax", "1 live", faces, () -> {}), () -> false).faces);
        Channel c = new Channel();
        c.service = Service.KICK;
        c.viewers = 12;
        Sheet.Row stream = Sheet.Row.stream(null, c, "a.jpg", null, false), same = StreamView.whileOpen(stream, () -> false);
        assertEquals("a stream's picture and viewers", "a.jpg 12", same.picture + " " + same.viewers);
        assertTrue(same.sameView(stream));
        assertEquals("a color's swatch keeps its color", 0xFF5EA8E3,
                StreamView.whileOpen(new Sheet.Row("X", null, () -> {}, false).iconFirst(Icons.DOT).tint(0xFF5EA8E3), () -> false).tint);
        assertEquals("the swatch in front of its value too", 0xFF5EA8E3, StreamView.whileOpen(new Sheet.Row("X", "Shown", () -> {}, false).swatch(0xFF5EA8E3), () -> false).swatch);
        assertEquals("what it stands for is copied too", "kick:a", StreamView.whileOpen(new Sheet.Row("X", null, () -> {}, false).key("kick:a"), () -> false).key);
        assertTrue("a ticked choice that still does something stays one", StreamView.whileOpen(new Sheet.Row("X", null, () -> {}, false).again(), () -> false).again);
        Sheet.Row told = new Sheet.Row("X", null, () -> {}, false);
        told.about = "what it is";
        told.raw = true;
        assertTrue("one held in place stays so", StreamView.whileOpen(new Sheet.Row("X", null, () -> {}, false).hold(() -> {}).holdStays(), () -> false).holdStays);
        assertTrue("a name stays one", StreamView.whileOpen(told, () -> false).raw);
        assertTrue("and so does a value that is one", StreamView.whileOpen(new Sheet.Row("X", "Music", () -> {}, false).namedValue(), () -> false).rawValue);
        assertEquals("the line under a row's name is copied too", "what it is", StreamView.whileOpen(told, () -> false).about);
    }

    /** Every way a stream leaves its pane first closes the menu and ends Rewind & fast-forward through it. */
    @Test public void aLeavingStreamTakesItsMenuAndSeekBannerWithIt() throws Exception {
        String mv = DriftTest.src("MultiView.java");
        for (String head : new String[]{"    private void replace(Pane p,", "    public void closeStream(StreamView s) {", "    private void openAll(", "    private void keepOnly("}) {
            String b = body(mv, head);
            int leave = b.indexOf("leaving("), release = b.indexOf(".release();");
            assertTrue(head, leave > 0 && release > leave);
        }
        String leaving = body(mv, "    private void leaving(Pane p) {");
        assertTrue(leaving.contains("Sheet.close(this);"));
        assertTrue(leaving.contains("if (seekEndsWith(seekPane != null, p == null || p == seekPane)) endSeek();"));
        assertTrue(MultiView.seekEndsWith(true, true));
        assertFalse("another stream leaving leaves the banner", MultiView.seekEndsWith(true, false));
        assertFalse(MultiView.seekEndsWith(false, true));
    }

    // ---------------- the recording goes where its stream is ----------------

    @Test public void aStreamsRecordingReplacesThatStreamNotTheHighlightedOne() throws Exception {
        Object a = new Object(), b = new Object(), c = new Object();
        List<Object> panes = Arrays.asList(a, b, c);
        assertEquals(0, StreamView.ownPane(panes, a, false)); // wherever the highlight is: it isn't asked
        assertEquals(2, StreamView.ownPane(panes, c, false));
        assertEquals("closed meanwhile: nothing opens", -1, StreamView.ownPane(panes, a, true));
        assertEquals("replaced meanwhile", -1, StreamView.ownPane(panes, new Object(), false));
        // the three ways a live stream hands over to its recording all go through it
        String sv = DriftTest.src("StreamView.java");
        assertTrue(body(sv, "    final void playInPlace(Video v, long startMs) {").contains("host.replaceWith(this, v, startMs);"));
        assertTrue(body(sv, "    void carryOnFromPause(").contains("playInPlace(v, at);"));
        assertTrue(body(sv, "    final void watchFromStart() {").contains("this::playInPlace"));
        assertFalse(DriftTest.src("LiveScrub.java").contains("Ui.startVideo"));
        assertTrue(body(DriftTest.src("MultiView.java"), "    public void replaceWith(").contains("StreamView.ownPane(on, s, s.released)"));
    }

    // ---------------- polling ----------------

    @Test public void aPageFinishingWhileTheScreenIsAwayStartsNoPoll() throws Exception {
        assertTrue(WebStream.polls(true, false, true));
        assertFalse("paused: resume() starts it", WebStream.polls(true, false, false));
        assertFalse(WebStream.polls(false, false, true));
        assertFalse(WebStream.polls(true, true, true));
        String w = DriftTest.src("WebStream.java");
        assertTrue(body(w, "            public void onPageFinished(WebView view, String url) {").contains("if (!polls(web != null, liveGone, resumed)) return;"));
    }

    @Test public void theRecordingLoadedAheadIsLookedAtLessOnceHeldAndLetGoInTime() throws Exception {
        assertTrue(TwitchReady.Hold.againIn(false) <= 500); // quick to catch it starting
        long held = TwitchReady.Hold.againIn(true);
        assertTrue("a few seconds once held: " + held, held >= 2000 && held <= 5000);
        assertTrue("let go after minutes, not never", TwitchReady.Hold.SPARE_MS >= 2 * 60_000L && TwitchReady.Hold.SPARE_MS <= 20 * 60_000L);
        EmbedTest.runScript("/twitch-hold.js", TwitchReady.Hold.JS);
        String s = DriftTest.src("TwitchReady.java");
        assertTrue(body(s, "    static void prepare(").contains("main.postDelayed(expire, Hold.SPARE_MS);"));
    }

    @Test public void polledPageFunctionsAreSentOncePerPage() throws Exception {
        String fn = "(function(a,b){return 'sum '+(a+b);})";
        String call = Embed.installedCall("__rwTest", "2,3");
        assertFalse(call.contains("return"));
        assertTrue(Embed.notInstalled("\"" + Embed.NOT_INSTALLED + "\"")); // as evaluateJavascript hands it back
        assertFalse(Embed.notInstalled("\"{\\\"f\\\":true}\""));
        assertFalse(Embed.notInstalled(null));
        EmbedTest.runScript("/page-function.js", call, Embed.install("__rwTest", fn) + call, Embed.NOT_INSTALLED);
        // what goes to the page each second no longer carries the functions themselves
        String vodCall = Embed.installedCall(WebStream.VOD_FN, "true,false");
        assertTrue(WebStream.TWITCH_VOD_POLL_JS.length() > 4000 && vodCall.length() < 100);
        String w = DriftTest.src("WebStream.java");
        assertFalse(w.contains("evaluateJavascript(TWITCH_VOD_POLL_JS") || w.contains("TWITCH_VOD_POLL_JS + \"(\""));
        assertFalse(w.contains("String.format(java.util.Locale.ROOT, SITE_POLL"));
    }

    @Test public void evenVolumeTellsFramesOnlyOnChange() throws Exception {
        EmbedTest.runScript("/even-volume-sync.js", EvenVolume.script(true));
    }

    // ---------------- the stall watchdog ----------------

    @Test public void aFirstLoadOrAFinalErrorIsNotAStall() {
        assertTrue(StreamView.stallCounts(true, true, false, false));
        assertFalse("still its first load", StreamView.stallCounts(false, true, false, false));
        assertFalse("paused by you", StreamView.stallCounts(true, false, false, false));
        assertFalse(StreamView.stallCounts(true, true, true, false));
        assertFalse("it says it can't be played: OK tries again, not the watchdog", StreamView.stallCounts(true, true, false, true));
    }

    // ---------------- taps ----------------

    @Test public void onlyEmbeddedPlayersAreTappedAwake() {
        List<Integer> twitch = new ArrayList<>(), youTube = new ArrayList<>(), notFound = new ArrayList<>();
        for (int poll = 1; poll <= 35; poll++) {
            if (WebStream.nudgeTap(false, false, true, true, poll)) twitch.add(poll);
            if (WebStream.nudgeTap(false, true, true, true, poll)) youTube.add(poll);
            if (WebStream.nudgeTap(false, false, false, false, poll)) notFound.add(poll);
            for (boolean yt : new boolean[]{false, true}) for (boolean found : new boolean[]{false, true})
                assertFalse("a site's own page is never tapped", WebStream.nudgeTap(true, yt, found, found, poll));
            assertFalse("playing: no tap", WebStream.nudgeTap(false, false, true, false, poll));
            assertFalse(WebStream.nudgeTap(false, true, false, false, poll));
        }
        assertEquals(Arrays.asList(2, 4, 7, 11, 16), twitch);
        assertEquals(Arrays.asList(8, 15), youTube);
        assertEquals(Arrays.asList(5, 9, 14), notFound);
    }

    // ---------------- web pages ----------------

    @Test public void everyPageIsSetUpInOnePlaceWithoutFileOrContentAccess() throws Exception {
        String ctx = DriftTest.src("WebContext.java");
        String page = body(ctx, "    static android.webkit.WebView page(");
        assertTrue(page.contains("s.setAllowFileAccess(false);"));
        assertTrue(page.contains("s.setAllowContentAccess(false);"));
        int pages = 0;
        for (java.io.File f : Sources.mainFiles()) {
            String s = Sources.text(f);
            if (!f.getName().equals("WebContext.java")) {
                assertFalse(f.getName() + " sets a page up by hand", s.contains("setJavaScriptEnabled("));
                assertFalse(f.getName() + " frees a page by hand", s.contains("loadUrl(\"about:blank\");\n") && s.contains(".destroy();") && !f.getName().equals("WebStream.java") && !f.getName().equals("CacheLimit.java"));
            }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\S*)new WebView\\(").matcher(s);
            while (m.find()) {
                pages++;
                assertEquals(f.getName(), "WebContext.page(", m.group(1));
            }
        }
        assertTrue("pages found: " + pages, pages >= 5);
    }

    // ---------------- moving the highlight ----------------

    @Test public void movingTheHighlightTouchesOnlyTheTwoStreamsInvolved() throws Exception {
        assertArrayEquals(new int[]{0, 2}, MultiView.followHighlight(0, 2, 4));
        assertArrayEquals(new int[]{3, 1}, MultiView.followHighlight(3, 1, 4));
        assertArrayEquals("the same stream: once", new int[]{1}, MultiView.followHighlight(1, 1, 3));
        assertArrayEquals("the old one is gone", new int[]{0}, MultiView.followHighlight(5, 0, 2));
        assertArrayEquals(new int[0], MultiView.followHighlight(0, 0, 0));
        String set = body(DriftTest.src("MultiView.java"), "    private void setActive(int i) {");
        assertTrue(set.contains("highlightMoved(was);"));
        assertFalse("not the whole settle()", set.contains("settle()"));
    }

    // ---------------- waits that end ----------------

    @Test public void theLiveEndOfferStopsTryingAfterAWhile() {
        assertEquals(1000, LiveEnd.retryIn(0));
        long total = 0;
        int tries = 0;
        for (long w; (w = LiveEnd.retryIn(tries)) >= 0; tries++) {
            assertTrue(w >= 1000);
            total += w;
            assertTrue("it never ends", tries < 10_000);
        }
        assertTrue("minutes, not for good: " + total, total >= 60_000 && total <= 10 * 60_000);
    }

    @Test public void theTvMaySleepOnceNothingHasPlayedForAWhile() {
        long t = 1_000_000;
        assertTrue(MultiView.keepAwake(true, t, 0)); // playing (Audio only too)
        assertTrue("just paused", MultiView.keepAwake(false, t, t - 60_000));
        assertFalse("paused for 10 minutes", MultiView.keepAwake(false, t, t - 10 * 60_000));
        assertFalse(MultiView.keepAwake(false, t, t - 6 * 3600_000L));
        assertTrue("a pause to fetch something isn't cut short", MultiView.AWAKE_IDLE_MS >= 2 * 60_000);
    }

    /**
     * A site's player you paused isn't playing, even while its page still says it is: YouTube's live player, paused,
     * reported "buffering", so the TV was kept awake for good (seen on the emulator with Lofi Girl's live stream).
     */
    @Test public void aPausedPagePlayerLetsTheTvSleep() {
        assertTrue(WebStream.playing(true, false, false, false));
        assertFalse("you paused it; the page says buffering", WebStream.playing(true, false, true, false));
        assertFalse(WebStream.playing(true, true, false, false));
        assertFalse("nothing found on the page yet", WebStream.playing(false, false, false, false));
        assertFalse("ended", WebStream.playing(true, false, false, true));
    }

    // ---------------- privacy and memory ----------------

    @Test public void noChannelNamesInTheLog() throws Exception {
        java.util.regex.Pattern named = java.util.regex.Pattern.compile("Log\\.[a-z]\\([^;]*(name\\(\\)|\\.name\\b|channelName|\\.title\\b|\\.login\\b)[^;]*;");
        for (String f : new String[]{"NativeStream.java", "WebStream.java", "StreamView.java", "MultiView.java", "LiveScrub.java", "LiveEnd.java"}) {
            java.util.regex.Matcher m = named.matcher(DriftTest.src(f));
            assertFalse(f + ": " + (m.find() ? m.group() : ""), m.find(0));
        }
    }

    @Test public void movingPicturesNoLongerShownAreDropped() {
        Map<String, String> kept = new HashMap<>();
        kept.put("a", "A");
        kept.put("b", "B");
        kept.put("c", "C");
        List<String> gone = InfoPanel.dropUnused(kept, new HashSet<>(Arrays.asList("b", "x")));
        java.util.Collections.sort(gone);
        assertEquals(Arrays.asList("A", "C"), gone);
        assertEquals(java.util.Collections.singletonMap("b", "B"), kept);
        assertTrue(InfoPanel.dropUnused(kept, new HashSet<>(Arrays.asList("b"))).isEmpty());
    }

    // ---------------- shared pieces of the two players ----------------

    /** Holding ◀ or ▶ moves by the chosen step, then faster (never slower than the step), then two minutes at a time. */
    @Test
    public void holdingASeekKeySpeedsUp() {
        assertEquals(10_000, StreamView.seekStep(0, 10_000));
        assertEquals(10_000, StreamView.seekStep(5, 10_000));
        assertEquals(30_000, StreamView.seekStep(6, 10_000));
        assertEquals(60_000, StreamView.seekStep(6, 30_000)); // a long step doubles
        assertEquals(30_000, StreamView.seekStep(19, 5_000));
        assertEquals(120_000, StreamView.seekStep(20, 5_000));
    }

    /** A past stream that was playing carries on when its screen comes back within half an hour, and not one that was paused. */
    @Test
    public void aStreamCarriesOnOnlyIfItWasPlayingAndNotLongAgo() {
        long paused = 1_000_000;
        assertTrue(StreamView.resumeDue(true, paused + 29 * 60_000L, paused));
        assertFalse(StreamView.resumeDue(true, paused + 31 * 60_000L, paused));
        assertFalse(StreamView.resumeDue(false, paused + 1000, paused));
    }

    /** The quality menus list Auto, then the heights from Source down, and a choice comes back as the height it names. */
    @Test
    public void theQualityMenuIsAutoThenTheLadder() {
        assertEquals(0, Options.autoIndex(-1));
        assertEquals(-1, Options.withAuto(0));
        assertEquals(0, Options.withAuto(1)); // Source
        assertEquals(1080, Options.withAuto(2));
        assertEquals(360, Options.withAuto(Options.QUALITIES.length));
        for (int i = 0; i <= Options.QUALITIES.length; i++) assertEquals(i, Options.autoIndex(Options.withAuto(i)));
        // dropped frames step down one rung at a time, to the bottom and no further
        assertEquals(720, StreamView.lower(1080));
        assertEquals(360, StreamView.lower(480));
        assertEquals(0, StreamView.lower(360));
    }

    /** One copy of each shared piece: neither player keeps its own. */
    @Test
    public void thePlayersShareOneCopy() throws Exception {
        String shared = DriftTest.src("StreamView.java");
        for (String once : new String[]{"final void liveOptions()", "final boolean liveKey(KeyEvent e)", "final void saveLive()", "final Runnable backTo(",
                "static Sheet.Row sleepRow(", "final boolean dimKey(KeyEvent e)", "static long seekStep(", "final Runnable liveJump()", "final boolean canSeek()"})
            assertTrue(once, shared.contains(once));
        for (String player : new String[]{"NativeStream.java", "WebStream.java", "MultiView.java", "LiveScrub.java"}) {
            String s = DriftTest.src(player);
            for (String gone : new String[]{"\"🌙  Sleep timer\"", "boolean liveKey(", "void saveLive()", "Runnable backTo(", "eatDimUp", "OVERLAY_MS =", "SEEK_APPLY_MS =",
                    "SAVE_EVERY_MS =", "RESUME_WITHIN_MS", "? 30_000 : 120_000", "12 * 3600_000L", "w.destroy()", "web.destroy()"})
                assertFalse(player + ": " + gone, s.contains(gone));
        }
    }

    /**
     * A chat layout change asks the Twitch past-stream page for its state like a poll does. The page hands over the chat
     * lines it hasn't given yet and marks them as given, so that answer must be read too, or those lines never show.
     */
    @Test
    public void aLayoutChangeKeepsTheChatLinesThePageHandsOver() throws Exception {
        String layout = Sources.method(Sources.main("WebStream"), "    private void applyChatLayout() {");
        int vod = layout.indexOf("VOD_FN");
        assertTrue("asks the page", vod > 0);
        String call = layout.substring(vod, layout.indexOf(';', vod));
        assertTrue(call, call.endsWith("pollAnswer())"));
    }

    @Test public void backInMultiViewLeavesThePlayerInsteadOfKeepingOneStream() throws Exception {
        String src = Sources.main("MultiView");
        String back = Sources.method(src, "    public void back(StreamView s) {");
        assertTrue(back.contains("finish();"));
        assertFalse("no stream is kept alone or closed by Back", back.contains("keepOnly") || back.contains("closeStream"));
        assertFalse(src.contains("keep this one"));
    }
}
