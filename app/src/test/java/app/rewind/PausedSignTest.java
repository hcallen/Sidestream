package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/** The big sign over a paused stream, and pausing while a stream or replay still loads. */
public class PausedSignTest {
    private static String body(String src, String head) {
        int at = src.indexOf(head);
        assertTrue(head, at >= 0);
        return src.substring(at, src.indexOf("\n    }\n", at));
    }

    // ---------------- its size ----------------

    @Test public void theSignGrowsWithThePictureWithinItsBounds() {
        // a 1080p screen at 2 px per dp: a quarter of the height, 1080 × 0.26 = 280.8 px (under the 360 px top)
        assertEquals(280.8f, PausedSign.diameter(1920, 1080, 2f), 0.01f);
        // one of four panes is half as tall: half the size
        assertEquals(140.4f, PausedSign.diameter(960, 540, 2f), 0.01f);
        // a tiny pane: never smaller than 44 dp (88 px here)
        assertEquals(88f, PausedSign.diameter(200, 100, 2f), 0.01f);
        // a huge picture: never larger than 180 dp
        assertEquals(180f, PausedSign.diameter(4000, 4000, 1f), 0.01f);
        // the smaller side counts: a tall narrow picture goes by its width
        assertEquals(PausedSign.diameter(540, 2000, 2f), PausedSign.diameter(2000, 540, 2f), 0.01f);
    }

    @Test public void theSignIsTheSymbolOnlyWithNoWords() throws Exception {
        // the owner's choice (2026-12-16): the pause symbol alone
        String sign = Sources.main("PausedSign");
        assertFalse(sign.contains("drawText("));
        assertFalse(sign.contains("I18n."));
    }

    @Test public void theBarsHaveNoPausedWordBesideTheService() throws Exception {
        // the owner's choice (2026-12-16): the big symbol alone says it's paused
        assertFalse(Sources.main("LiveBar").contains("\"Paused\""));
        assertFalse(Sources.main("NativeStream").contains("\"PAUSED\""));
        assertFalse(Sources.main("WebStream").contains("\"PAUSED\""));
        // the old ones did: this checks the right files
        assertTrue(Sources.main("StreamHealth").contains("PAUSED(\"Paused\""));
    }

    // ---------------- when it shows ----------------

    @Test public void appPlayerShowsTheSignOnlyWhilePausedAndNotEndedOrFailed() {
        // live, playWhenReady, livePaused, ended, failed
        assertTrue("paused past stream", NativeStream.signShown(false, false, false, false, false));
        assertFalse("playing past stream", NativeStream.signShown(false, true, false, false, false));
        assertTrue("paused live stream", NativeStream.signShown(true, false, true, false, false));
        assertTrue("live pause still on while it carries on from the pause", NativeStream.signShown(true, true, true, false, false));
        assertFalse("live, play pressed: its player stays stopped while it loads again, but it isn't paused",
                NativeStream.signShown(true, false, false, false, false));
        assertFalse("playing live", NativeStream.signShown(true, true, false, false, false));
        assertFalse("ended: the end has its own screen", NativeStream.signShown(false, false, false, true, false));
        assertFalse("failed: the message must be read", NativeStream.signShown(false, false, false, false, true));
    }

    @Test public void appPlayerKeepsAPauseThroughLoadsAndErrors() throws Exception {
        String nat = Sources.main("NativeStream");
        // a paused live stream's player error waits for play (onPlayerError returns early): it's still paused, not failed
        assertTrue(body(nat, "    private void syncPaused() {").contains("(player.getPlayerError() != null && !livePaused)"));
        // loading a past stream (after an address lookup, or a retry) doesn't press play over your pause...
        String start = body(nat, "    private void start(String url) {");
        assertFalse(start.contains("player.play();"));
        // ...but OK on a "can't be played" message does play
        int ok = nat.indexOf("recovery.reset();\n                            tryStalledAgain();\n                            player.play();");
        assertTrue(ok > 0 && nat.indexOf("playVideo();", ok) - ok < 170);
    }

    @Test public void sitePlayerShowsTheSignOnlyWhileYouPausedItAndNotOverTheStuckHelp() {
        // userPaused, ended, ad, stuck
        assertTrue(WebStream.signShown(true, false, false, false));
        assertFalse("playing", WebStream.signShown(false, false, false, false));
        assertFalse("ended", WebStream.signShown(true, true, false, false));
        assertFalse("an ad plays: no Paused over it", WebStream.signShown(true, false, true, false));
        assertFalse("the loading screen says it isn't starting: that stays readable", WebStream.signShown(true, false, false, true));
    }

    @Test public void sitePlayerStuckHelpAndLivePauseAfterAReload() throws Exception {
        String web = Sources.main("WebStream");
        // the sign gives way only to the help actually shown, and every "Loading…" clears it
        ScreensTest.inOrder(body(web, "    private void syncPaused() {"), "boolean stuck = loading() && helpShown;", "signShown(userPaused, ended, ad, stuck)");
        assertEquals("every \"Loading…\" goes through coverSays, which clears it", 0, Sources.count(web, "coverText.setText(I18n.t(\"Loading…\"));"));
        assertTrue(body(web, "    private void coverSays(String text) {").contains("helpShown = false;"));
        // a live pause keeps its spot also while it loads or reloads (worked out from the clock): play carries on from there
        assertTrue(body(web, "    private void pauseLive() {").contains("livePausedAt = began > 0 ? "));
        // a warm switch whose deadline passed while paused gets another on play
        assertTrue(body(web, "    private void endPause() {").contains("main.postDelayed(switchDeadline, 10_000);"));
    }

    // ---------------- pausing while it loads ----------------

    @Test public void aPagePlayingThoughYouPausedWhileItLoadedIsPausedAgain() {
        // userPaused, found, pagePaused, readyState, ad, ended
        assertTrue("the site's player started itself after a pause pressed while loading",
                WebStream.holdPause(true, true, false, 4, false, false));
        assertFalse("not paused by you: it plays", WebStream.holdPause(false, true, false, 4, false, false));
        assertFalse("already paused", WebStream.holdPause(true, true, true, 4, false, false));
        assertFalse("no video on the page yet", WebStream.holdPause(true, false, false, 4, false, false));
        assertFalse("YouTube's paused live player says it isn't paused while it keeps loading", WebStream.holdPause(true, true, false, 2, false, false));
        assertFalse("an ad isn't paused over", WebStream.holdPause(true, true, false, 4, true, false));
        assertFalse("ended", WebStream.holdPause(true, true, false, 4, false, true));
    }

    @Test public void aStreamPausedWhileLoadingIsNotCalledStuck() throws Exception {
        // waitingForSwitch, playing, loading, userPaused
        assertTrue("loading and meant to play: helped along", WebStream.gateDue(false, false, true, false));
        assertFalse("paused by you while loading: no taps on the player, no \"isn't starting\"", WebStream.gateDue(false, false, true, true));
        assertFalse("loaded", WebStream.gateDue(false, false, false, false));
        assertFalse("playing", WebStream.gateDue(false, true, true, false));
        assertFalse("switching to live", WebStream.gateDue(true, false, true, false));
        String web = Sources.main("WebStream");
        assertTrue(web.contains("if (!saysStopped() && gateDue(waitingForSwitch, playing, loading(), userPaused && !holdingFirst)) passGate();"));
        // played again: the wait counts from then
        assertTrue(body(web, "    private void endPause() {").contains("loadWaitFromNow();"));
        assertTrue(body(web, "    private void togglePlay() {").contains("loadWaitFromNow();"));
    }

    @Test public void pausedWhileLoadingItStillShowsItsFirstPicture() throws Exception {
        // found, readyState, played (Twitch's embed says when it has played; others: true), ad
        assertTrue("a frame is in", WebStream.firstFrameIn(true, 2, true, false));
        assertFalse("no frame yet (HAVE_METADATA)", WebStream.firstFrameIn(true, 1, true, false));
        assertFalse("Twitch's embed is ready (it always says 4) but hasn't played: no picture yet", WebStream.firstFrameIn(true, 4, false, false));
        assertFalse("no video on the page", WebStream.firstFrameIn(false, 4, true, false));
        assertFalse("an ad's picture isn't the stream's", WebStream.firstFrameIn(true, 4, true, true));
        String web = Sources.main("WebStream");
        // paused while loading: the page isn't paused then (it'd stay black), it loads on silent to its first picture
        String toggle = body(web, "    private void togglePlay() {");
        String loadingPart = toggle.substring(toggle.indexOf("if (loading()) {"), toggle.indexOf("if (ended && video != null) {"));
        assertTrue(loadingPart.contains("holdFirstFrame(userPaused);"));
        assertFalse(loadingPart.contains("pauseVideo();"));
        assertTrue(body(web, "    private void pauseLive() {").contains("if (loading()) holdFirstFrame(true);"));
        String hold = body(web, "    private void holdFirstFrame(boolean on) {");
        assertTrue(hold.contains("applyMute(true);") && hold.contains("setMuted(muted);"));
        assertTrue("a sound change meanwhile (another pane highlighted) waits for the first picture",
                body(web, "    void setMuted(boolean m) {").contains("applyMute(m || holdingFirst);"));
        assertTrue(body(web, "    private void applyMute(boolean silent)").contains("r.mute&&r.mute("));
        assertTrue(web.contains("if (firstFrameIn(found, readyState, o.optBoolean(\"played\", true), ad)) {"));
        // the Twitch past-stream page plays (silent) to its first picture too, and the gate is helped while it loads to it
        assertTrue(body(web, "    private String twitchVodArgs(boolean pictureOnly)").contains("String.valueOf(muted || holdingFirst)"));
        assertTrue(web.contains("TWITCH_PLAY_JS + \"(m,\" + (!userPaused || holdingFirst) + \");\""));
        assertTrue(web.contains("gateDue(waitingForSwitch, playing, loading(), userPaused && !holdingFirst)"));
        // playing again, or loading again, ends it
        assertTrue(body(web, "    private void endPause() {").contains("holdFirstFrame(false);"));
        assertTrue(body(web, "    private void reloadAt(long ms) {").contains("holdFirstFrame(false);"));
    }

    @Test public void playPauseKeysGoByYourChoiceWhileItLoads() {
        // While loading the page's own "paused" is only a placeholder (true): Pause pressed then used to be ignored.
        assertFalse("loading, not paused by you: Pause pauses", WebStream.pausedForKeys(true, false, true));
        assertTrue("loading, paused by you: Play plays", WebStream.pausedForKeys(true, true, false));
        assertTrue("loaded: what the page says", WebStream.pausedForKeys(false, false, true));
        assertFalse(WebStream.pausedForKeys(false, true, false));
    }

    @Test public void aPausedReplaysBarSaysOkPlays() throws Exception {
        String sv = Sources.main("StreamView");
        assertTrue(body(sv, "    String seekHint() {").contains("pausedSign != null && pausedSign.shown()"));
        assertTrue("the bar's words change with the sign", body(sv, "    final void showPaused(boolean on, boolean played) {").contains("rehint();"));
    }

    @Test public void bothPlayersPutTheSignOverThePictureAndPauseWhileLoading() throws Exception {
        String nat = Sources.main("NativeStream"), web = Sources.main("WebStream");
        for (String src : new String[]{nat, web}) {
            assertTrue(src.contains("addPausedSign(root, "));
        }
        // the app's player: a live stream loading doesn't play over a pause pressed meanwhile, and its retries keep it
        assertTrue(nat.contains("if (started && !livePaused) player.play();"));
        String pause = body(nat, "    private void pauseLive() {");
        assertFalse("a live pause needn't wait for the first picture", pause.contains("livePlayStartMs == 0"));
        assertTrue("its spot is kept then too, to carry on from", pause.contains("livePausedAt = began > 0 ? "));
        assertTrue(body(nat, "    private void loadLive(int load, int attempt) {").contains("if (attempt == 0) {"));
        // the site player: OK isn't swallowed while it loads; live pauses while loading; its play/pause reach the sign
        String keys = body(web, "    boolean key(KeyEvent e) {");
        assertFalse(keys.contains("if (cover.getVisibility() == View.VISIBLE) return true;"));
        assertTrue(keys.contains("pausedForKeys(loading(), userPaused, paused)"));
        assertFalse(body(web, "    private void pauseLive() {").contains("!everPlayed"));
        assertTrue(web.contains("if (holdPause(userPaused, found, paused, readyState, ad, ended)) {"));
        // every way the site player plays on from its menu clears your pause, else holdPause would pause it again
        String start = web.substring(web.indexOf("\"⏮  Start from the beginning\""));
        start = start.substring(0, start.indexOf("}, false));"));
        assertTrue(start.indexOf("userPaused = false;") >= 0 && start.indexOf("userPaused = false;") < start.indexOf("play();"));
    }

    // ---- played again: a play symbol the same size, fading away (owner, 2026-12-23) ----

    @Test public void theSignComesDownWithAPlaySymbolOnlyWhenTheStreamPlaysAgain() {
        // pausedByYou, ended, failed
        assertTrue("you pressed play", StreamView.playsAgain(false, false, false));
        assertFalse("still paused", StreamView.playsAgain(true, false, false));
        assertFalse("it ended while paused", StreamView.playsAgain(false, true, false));
        assertFalse("it failed while paused", StreamView.playsAgain(false, false, true));
        assertFalse(StreamView.playsAgain(true, true, true));
    }

    @Test public void thePlaySymbolSitsOnTheSameDiskBalancedOnItsCentre() {
        float[] p = PausedSign.playArrow(500, 300, 100); // a sign 100 px wide centred on 500, 300
        assertEquals(6, p.length);
        assertEquals("top of the back", 488f, p[0], 0.01f);
        assertEquals(280f, p[1], 0.01f);
        assertEquals("bottom of the back, straight below", 488f, p[2], 0.01f);
        assertEquals(320f, p[3], 0.01f);
        assertEquals("the point, to the right, level with the centre", 524f, p[4], 0.01f);
        assertEquals(300f, p[5], 0.01f);
        // Its weight is on the centre, so it doesn't look pushed to one side.
        assertEquals(500f, (p[0] + p[2] + p[4]) / 3, 0.01f);
        assertEquals(300f, (p[1] + p[3] + p[5]) / 3, 0.01f);
        // Every corner is well inside the disk (radius 50), at any size.
        for (float d : new float[]{44, 100, 281, 720}) {
            float[] q = PausedSign.playArrow(0, 0, d);
            for (int i = 0; i < 6; i += 2) assertTrue(d + " px", Math.hypot(q[i], q[i + 1]) < d / 2 * 0.6);
        }
    }

    @Test public void thePlaySymbolFadesAwayAndLeavesNothingRunning() throws Exception {
        String sign = Sources.main("PausedSign");
        String show = body(sign, "    void show(boolean on, boolean played) {");
        // Only a sign that was up can come down with it; a pause during the fade stops the fade.
        ScreensTest.inOrder(show, "if (on == shown) return;", "animate().cancel();", "playing = !on && played;", "setAlpha(1f);",
                "setVisibility(on || playing ? VISIBLE : GONE);",
                "animate().alpha(0f).setStartDelay(0).setDuration(PLAY_FADE_MS).withEndAction(() -> {", "playing = false;", "setVisibility(GONE);", "setAlpha(1f);");
        assertEquals("about half a second, from the moment it shows (owner, 2026-12-23)", 500, PausedSign.PLAY_FADE_MS);
        // The same disk, then the arrow in place of the bars.
        ScreensTest.inOrder(body(sign, "    protected void onDraw(Canvas c) {"), "c.drawCircle(cx, cy, d / 2, disk);", "if (playing) {", "playArrow(cx, cy, d)", "c.drawPath(arrow, tip);", "return;", "c.drawRoundRect(r, round, round, bar);");
        // The same style as the paused sign (owner, 2026-12-23): its disk, its white, its soft corners; only the symbol differs.
        assertEquals("one disk, drawn before either symbol", 1, Sources.count(sign, "c.drawCircle("));
        assertTrue(sign.contains("bar.setColor(Ui.TEXT);") && sign.contains("tip.setColor(Ui.TEXT);"));
        assertTrue(sign.contains("tip.setStrokeJoin(Paint.Join.ROUND);"));
        // The fade is the view's alpha, without a screen-sized layer; closing the player mid-fade stops it.
        assertTrue(body(sign, "    public boolean hasOverlappingRendering() {").contains("return false;"));
        ScreensTest.inOrder(body(sign, "    protected void onDetachedFromWindow() {"), "if (playing) {", "animate().cancel();", "setVisibility(GONE);");
        // Both players say why the sign comes down, by the one shared rule.
        assertTrue(body(Sources.main("NativeStream"), "    private void syncPaused() {").contains("playsAgain(video == null ? livePaused : !player.getPlayWhenReady(), ended, failed));"));
        assertTrue(body(Sources.main("WebStream"), "    private void syncPaused() {").contains("showPaused(signShown(userPaused, ended, ad, stuck), playsAgain(userPaused, ended, ad || stuck));"));
        assertTrue(body(Sources.main("StreamView"), "    final void showPaused(boolean on, boolean played) {").contains("pausedSign.show(on && !released, played && !released);"));
    }

    // ---- a chat over the picture: the sign in the middle of what it leaves free (owner, 2026-12-23) ----

    @Test public void theSignSitsInTheMiddleOfWhatAChatOverThePictureLeavesFree() {
        // left edge, width, covered at the left, covered at the right -> {centre x, free width}
        assertArrayEquals("no chat over it: the middle of the picture", new float[]{960, 1920}, PausedSign.place(0, 1920, 0, 0), 0.01f);
        assertArrayEquals("chat over the right 480 px", new float[]{720, 1440}, PausedSign.place(0, 1920, 0, 480), 0.01f);
        assertArrayEquals("chat over the left 480 px", new float[]{1200, 1440}, PausedSign.place(0, 1920, 480, 0), 0.01f);
        assertArrayEquals("a pane that starts 960 px in, 384 px of it under a chat at the right", new float[]{1248, 576}, PausedSign.place(960, 960, 0, 384), 0.01f);
        assertArrayEquals("a chat as wide as the picture is ignored", new float[]{200, 400}, PausedSign.place(0, 400, 0, 400), 0.01f);
    }

    @Test public void onlyAChatAtASideMovesTheSignAndBothPlayersSayWhenItIsOverThePicture() throws Exception {
        // position, chat width (0: none showing), along the bottom (the bars' rule) -> {left, right}
        assertArrayEquals(new int[]{0, 480}, ChatLayout.room("right", 480, false));
        assertArrayEquals(new int[]{480, 0}, ChatLayout.room("left", 480, false));
        for (String corner : new String[]{"top-right", "bottom-right", "top-left", "bottom-left"})
            assertArrayEquals(corner + " leaves the middle free", new int[]{0, 0}, ChatLayout.room(corner, 480, false));
        assertArrayEquals("no chat showing", new int[]{0, 0}, ChatLayout.room("right", 0, false));
        // The bars' rule, built on the same sum, is as it was: a bottom corner counts for them, a top corner doesn't.
        assertArrayEquals(new int[]{480, 0}, ChatLayout.room("bottom-left", 480, true));
        assertArrayEquals(new int[]{0, 480}, ChatLayout.room("bottom-right", 480, true));
        assertArrayEquals(new int[]{0, 0}, ChatLayout.room("top-right", 480, true));
        assertArrayEquals(new int[]{0, 480}, ChatLayout.room("right", 480, true));
        String lay = Sources.main("ChatLayout");
        assertTrue(body(lay, "    static int[] sideRoom(View within, Store store, boolean on) {").contains("return room(store.chatPosition(), on && !columnOn() ? widthIn(within, store) : 0, false);"));
        assertTrue(body(lay, "    private static int[] barMargins(View within, Store store, boolean on) {").contains("return room(store.chatPosition(), on && !columnOn() ? widthIn(within, store) : 0, true);"));
        String sign = Sources.main("PausedSign");
        ScreensTest.inOrder(body(sign, "    static float[] sign(float left, float top, int w, int h, float shape, int coverL, int coverR, float density) {"),
                "float[] at = place(left, w, coverL, coverR);", "return new float[]{at[0], top + h / 2f, diameter((int) at[1], h, density)};");
        ScreensTest.inOrder(body(sign, "    protected void onDraw(Canvas c) {"), "float[] at = sign(left, top, t.getWidth(), t.getHeight(), shape, coverL, coverR,", "float cx = at[0], cy = at[1], d = at[2];", "c.drawCircle(cx, cy, d / 2, disk);");
        // A chat over the right 480 px of a 1920 × 1080 picture: the sign is in the middle of the 1440 left, as big as that allows.
        assertArrayEquals(new float[]{720, 540, 280.8f}, PausedSign.sign(0, 0, 1920, 1080, 0, 0, 480, 2f), 0.01f);
        // Told again with the same sides, nothing is redrawn; a new place redraws only a sign that is up.
        ScreensTest.inOrder(body(sign, "    void covered(int[] sides) {"), "if (sides[0] == coverL && sides[1] == coverR) return;", "if (shown || playing) invalidate();");
        assertTrue(body(Sources.main("StreamView"), "    final void signClearOfChat(boolean chatOver) {").contains("pausedSign.covered(ChatLayout.sideRoom(box, store, chatOver));"));
        // Beside the picture a chat makes the picture itself narrower, so only one over it counts...
        String nat = Sources.main("NativeStream"), web = Sources.main("WebStream");
        assertTrue(body(nat, "    void relayout() {").contains("signClearOfChat(on && over);"));
        ScreensTest.inOrder(body(nat, "    private void syncLiveBarMargin() {"), "boolean over = liveChat != null && liveChat.visible() && ChatLayout.overVideo(store);", "signClearOfChat(over);");
        assertTrue(body(web, "    private void syncLiveBarMargin() {").contains("signClearOfChat(on && ChatLayout.overVideo(store));"));
        // ...except in Twitch's own page, which fills the player and keeps its chat inside it either way.
        assertTrue(body(web, "    private void barClearOfChat(boolean on) {").contains("signClearOfChat(on && (pageChat() || ChatLayout.overVideo(store)));"));
        assertTrue(body(web, "    private boolean pageChat() {").contains("return twitchVodPage && !feedMode();"));
    }

    /**
     * A web player's sign is sized and centred on its 16:9 picture, not on the window the page fills: in a tall
     * multi-view window (538 × 1080 px) the picture is 538 × 303, so the sign is the smallest there is (88 px at
     * density 2), where sizing by the window made it 140 px, over the name in the bar under it.
     */
    @Test
    public void aWebPlayersSignIsSizedByItsPicture() throws Exception {
        assertArrayEquals(new float[]{269, 539.5f, 88}, PausedSign.sign(0, 0, 538, 1080, 16f / 9, 0, 0, 2f), 0.01f); // 303 rows from row 388
        assertArrayEquals("no shape: the view is the picture", new float[]{269, 540, 139.88f}, PausedSign.sign(0, 0, 538, 1080, 0, 0, 0, 2f), 0.01f);
        // The whole screen is 16:9 already: nothing changes for a stream alone.
        assertArrayEquals(PausedSign.sign(0, 0, 1920, 1080, 0, 0, 0, 2f), PausedSign.sign(0, 0, 1920, 1080, 16f / 9, 0, 0, 2f), 0.01f);
        // A wide window (1280 × 360): the picture is 640 wide from 320. A chat over the window's right 400 px covers
        // 80 px of the picture: the sign sits in the middle of the 560 left, and one over only the black moves nothing.
        assertArrayEquals(new float[]{600, 180, 93.6f}, PausedSign.sign(0, 0, 1280, 360, 16f / 9, 0, 400, 2f), 0.01f);
        assertArrayEquals(new float[]{640, 180, 93.6f}, PausedSign.sign(0, 0, 1280, 360, 16f / 9, 0, 300, 2f), 0.01f);
        assertArrayEquals("where the view starts counts too", new float[]{700, 210, 93.6f}, PausedSign.sign(60, 30, 1280, 360, 16f / 9, 0, 300, 2f), 0.01f);
        String web = DriftTest.src("WebStream.java"), sign = DriftTest.src("PausedSign.java");
        assertTrue(web.contains("if (pausedSign != null) pausedSign.shape(chatInPage() ? 0 : WEB_RATIO);"));
        assertTrue(sign.contains("float[] at = sign(left, top, t.getWidth(), t.getHeight(), shape, coverL, coverR, getResources().getDisplayMetrics().density);"));
        assertTrue("drawn again only when the shape changed", Sources.method(sign, "void shape(float ratio)").contains("if (ratio == shape) return;"));
    }
}
