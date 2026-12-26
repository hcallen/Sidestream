package app.rewind;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** The web page players: the place kept through a reload, an ended stream played again, and pages that are slow to come. */
public class WebPlayerFixesTest {
    // ---------------- the place in the stream ----------------

    /** A page still starting says 0:00: loading it again then goes to the start spot, not to the beginning. */
    @Test
    public void aReloadBeforeTheStartSpotLandedKeepsThatSpot() throws Exception {
        assertEquals(4_800_000, WebStream.resumeSpot(false, 0, 4_800_000));
        assertEquals("once it plays there, where it is", 4_830_000, WebStream.resumeSpot(true, 4_830_000, 4_800_000));
        String src = Sources.main("WebStream");
        assertTrue("after a stall or a lost page", Sources.method(src, "    void recover() {").contains("reloadAt(resumeSpot());"));
        ScreensTest.inOrder(Sources.method(src, "    private void openVodPage() {"), "startMs = resumeSpot();", "positionTrusted = false;", "load(startMs);");
        assertTrue("on YouTube's own page", src.contains("load(video != null ? resumeSpot() : 0);"));
        assertTrue("a seek step", Sources.method(src, "    private void nudge(long deltaMs) {").contains("stepFrom(pendingSeekMs, jumpTo, resumeSpot())"));
    }

    // ---------------- played again after its end ----------------

    /** Played again, the page goes on saying it ended until the jump has loaded: that isn't another ending. */
    @Test
    public void anEndedStreamPlayedAgainHasNotEndedOnceMore() throws Exception {
        long end = 3_600_000;
        assertTrue(WebStream.endCounts(true, -1, end));
        assertFalse(WebStream.endCounts(false, -1, end));
        assertFalse("still at the end while it goes to the start", WebStream.endCounts(true, 0, end));
        assertTrue("a jump to just before the end, and it ended", WebStream.endCounts(true, end - 1000, end));
        String src = Sources.main("WebStream");
        assertTrue(src.contains("ended = isStream && endCounts(o.optBoolean(\"e\"), jumpTo, Math.round(t * 1000));"));
        ScreensTest.inOrder(Sources.method(src, "    private void togglePlay() {"), "if (ended && video != null) {", "seekTo(0);", "posMs = 0;", "ended = false;");
    }

    // ---------------- a YouTube channel with several streams on ----------------

    private static String live(String id, String title) {
        return "{\"videoWithContextRenderer\":{\"videoId\":\"" + id + "\",\"headline\":{\"simpleText\":\"" + title + "\"},"
                + "\"thumbnailOverlays\":[{\"thumbnailOverlayTimeStatusRenderer\":{\"style\":\"LIVE\"}}]}}";
    }

    /** A channel page with "talk" listed first and "music" after it, and what asks about single videos. */
    private static YouTubeProvider twoStreams(List<String> asked, String... stillOn) {
        YouTubeProvider yt = new YouTubeProvider();
        yt.web = new YouTubeProvider.Web() {
            @Override
            public boolean hasStream(String id) {
                throw new AssertionError();
            }

            @Override
            public boolean stillLive(String id) {
                asked.add(id);
                return java.util.Arrays.asList(stillOn).contains(id);
            }

            @Override
            public YouTubeWeb.Page channel(String id, String tab) throws IOException {
                return YouTubeWeb.channelPage(id, "var ytInitialData = {\"contents\":[" + live("talk", "Demo talk") + "," + live("music", "Demo music") + "]};");
            }
        };
        return yt;
    }

    private static Channel opened(String id) {
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.id = "demo";
        c.live = true;
        c.liveVideoId = id;
        c.liveTitle = "Opened";
        return c;
    }

    @Test
    public void theStreamYouOpenedStaysTheOnePlaying() throws Exception {
        List<String> asked = new ArrayList<>();
        YouTubeProvider yt = twoStreams(asked, "unlisted");
        Channel c = yt.playbackChannel(opened("music"));
        assertEquals("music", c.liveVideoId);
        assertEquals("with its own title", "Demo music", c.liveTitle);
        assertEquals("talk", yt.playbackChannel(opened("talk")).liveVideoId);
        assertEquals("none opened: the first", "talk", yt.playbackChannel(opened("")).liveVideoId);
        assertTrue("the channel's page said it all", asked.isEmpty());
        c = yt.playbackChannel(opened("unlisted")); // on, but not on the channel's page
        assertEquals("unlisted", c.liveVideoId);
        assertEquals("Opened", c.liveTitle);
        assertEquals("ended: the one that is on now", "talk", yt.playbackChannel(opened("over")).liveVideoId);
        assertEquals(java.util.Arrays.asList("unlisted", "over"), asked);
        assertTrue("the players ask this", Sources.method(Sources.main("Replays"), "    static Channel channelForStart(Channel c)")
                .contains("return ((YouTubeProvider) p).playbackChannel(c);"));
    }

    // ---------------- pages that are slow to come ----------------

    /** YouTube's chat replay page was given up for good after 20 s: it's looked at on for a few minutes, less often, and loaded again a few times. */
    @Test
    public void aSlowChatReplayPageIsNotGivenUp() throws Exception {
        assertEquals(1000, WebStream.ytLookDelay(0));
        assertEquals(1000, WebStream.ytLookDelay(19));
        assertEquals(10_000, WebStream.ytLookDelay(20));
        assertEquals(10_000, WebStream.ytLookDelay(37));
        assertEquals("a video that was never live has none: the looking ends", 0, WebStream.ytLookDelay(38));
        assertEquals(0, WebStream.ytLookDelay(5000));
        List<Integer> loads = new ArrayList<>();
        for (int i = 1; i < 1000; i++) if (WebStream.ytLoadsAgain(i)) loads.add(i);
        assertEquals("a minute apart, then no more", java.util.Arrays.asList(20, 26, 32), loads);
        String src = Sources.main("WebStream");
        ScreensTest.inOrder(Sources.method(src, "    private void lookForYtChat() {"), "if (ytChat == null || ytChatOk || !resumed) return;",
                "if (ytLoadsAgain(++ytLooks)) page.loadUrl(ytChatUrl);", "main.removeCallbacks(ytLook);", "long wait = ytLookDelay(ytLooks);", "if (wait > 0) main.postDelayed(ytLook, wait);");
        ScreensTest.inOrder(Sources.method(src, "    void resume() {"), "ytChat.onResume();", "ytLooks = 0;", "lookForYtChat();");
        assertTrue("not while the screen is away", Sources.method(src, "    void pause() {").contains("main.removeCallbacks(ytLook);"));
        assertTrue("nor for a page that went", Sources.method(src, "    private void forgetYtChat() {").contains("main.removeCallbacks(ytLook);"));
    }

    /** Vaughn's page before its browser check is through has no channels: the wait goes on until it has, or time is up. */
    @Test
    public void vaughnsPageIsWaitedForWhileItsCheckRuns() throws Exception {
        assertTrue(VaughnWeb.read("\"[]\"").isEmpty());
        assertTrue("only links to the site's own pages", VaughnWeb.read("\"[\\\"login\\\",\\\"browse\\\"]\"").isEmpty());
        assertEquals(java.util.Collections.singletonList("demo_one"), VaughnWeb.read("\"[\\\"login\\\",\\\"Demo_One\\\"]\""));
        String src = Sources.main("VaughnWeb");
        String look = src.substring(src.indexOf("private void look(WebView view) {"), src.indexOf("public void onReceivedError("));
        ScreensTest.inOrder(look, "if (holder.get() != view) return;", "if (r != null && !read(r).isEmpty()) {", "done.countDown();",
                "} else App.MAIN.postDelayed(() -> look(view), 3000);");
        assertEquals("an empty look doesn't end the wait", 1, Sources.count(look, "done.countDown();"));
    }

    // ---------------- Twitch's sign-in page ----------------

    /** Held OK pressed Log in again with every key repeat; held arrows still step on. */
    @Test
    public void heldOkPressesTheSignInButtonOnce() throws Exception {
        assertTrue(TwitchPlayerLogin.acts(0, 0));
        assertFalse(TwitchPlayerLogin.acts(0, 1));
        assertTrue(TwitchPlayerLogin.acts(1, 3) && TwitchPlayerLogin.acts(-1, 3));
        assertTrue(Sources.main("TwitchPlayerLogin").contains("e.getAction() == KeyEvent.ACTION_DOWN && acts(dir, e.getRepeatCount())"));
    }
}
