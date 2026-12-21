package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * YouTube past streams: the chat replay page (a second web page, fed the video's place every second) is made only while
 * its chat is wanted or Chat stats counts the stream, as Twitch's chat page is; the Chat row still shows for videos with
 * a chat replay, known from the video's page without loading the chat's.
 */
public class PlaybackYtChatLazyTest {
    private static final String URL = "https://www.youtube.com/live_chat_replay?continuation=x";

    @Test
    public void thePageIsMadeOnlyWhenItsChatIsWantedOrCounted() {
        assertFalse("chat off, not counted", WebStream.ytChatPage(URL, false, false));
        assertTrue("chat on", WebStream.ytChatPage(URL, true, false));
        assertTrue("counted for Chat stats", WebStream.ytChatPage(URL, false, true));
        assertFalse("no chat replay", WebStream.ytChatPage("", true, true));
        assertFalse("not known yet", WebStream.ytChatPage(null, true, true));
    }

    @Test
    public void openingAStreamOnlyLooksUpWhetherItHasAChatReplay() throws Exception {
        String src = Sources.main("WebStream");
        ScreensTest.inOrder(src, "} else if (video.service == Service.YOUTUBE && !video.live) {", "findYtChat();", "} else if (video.service == Service.TWITCH) {");
        assertEquals("the page is made in one place", 1, Sources.count(src, "setupYtChat(ytChatUrl)"));
        assertEquals(0, Sources.count(src, "setupYtChat();"));
        String find = Sources.method(src, "    private void findYtChat() {");
        ScreensTest.inOrder(find, "url = YouTubeWeb.chatReplay(id);", "ytChatUrl = u;", "if (!u.isEmpty()) relayout();");
        assertFalse("no page made there", find.contains("new WebView"));
        // Made and freed as the chat and Chat stats need it, whenever the chat is laid out again (chat or stats switched).
        String sync = Sources.method(src, "    private void syncYtChat() {");
        ScreensTest.inOrder(sync, "ytChatPage(ytChatUrl, chatWanted(false), statsCount())", "if (need && ytChat == null) setupYtChat(ytChatUrl);",
                "else if (!need && ytChat != null) {", "forgetYtChat();", "WebContext.destroy(page);");
        ScreensTest.inOrder(Sources.method(src, "    private void applyChatLayout() {"), "if (ytChatUrl != null) syncYtChat();", "if (ytChat != null) feedYtChat();");
        ScreensTest.inOrder(src, "chatStats.onSwitched = () -> {", "relayout();");
        ScreensTest.inOrder(Sources.method(src, "    void relayout() {"), "applyChatLayout();");
        ScreensTest.inOrder(Sources.method(Sources.main("StreamView"), "    void toggleChat(boolean live) {"), "relayout();");
    }

    /** The Chat row comes from what's known (the video has a chat replay), not from the chat's page having loaded. */
    @Test
    public void theChatRowFollowsWhatTheVideoHas() throws Exception {
        String there = Sources.method(Sources.main("WebStream"), "    private boolean replayChatThere() {");
        assertTrue(there.contains("(ytChatUrl != null && !ytChatUrl.isEmpty() && !ytChatLost)"));
        assertFalse("not only once its page is loaded", there.contains("ytChatOk"));
        ScreensTest.inOrder(Sources.main("WebStream"), "if (replayChatThere()) rows.add(chatMenu.row(false));");
    }

    /** Fed the video's place only while its chat runs, is counted, or is read; read only while something takes its lines. */
    @Test
    public void thePageIsFedAndReadOnlyWhileUsed() throws Exception {
        String src = Sources.main("WebStream");
        ScreensTest.inOrder(src, "if (ytChat != null && positionTrusted && (replayRuns() || statsCount() || ytRead())) ytChat.evaluateJavascript(",
                "'yt-player-video-progress'");
        assertEquals(1, Sources.count(src, "'yt-player-video-progress'"));
        String count = src.substring(src.indexOf("    private final Runnable ytCount = new Runnable() {"));
        count = count.substring(0, count.indexOf("\n    };\n"));
        ScreensTest.inOrder(count, "if (!feeding && cs == null) return;", "main.postDelayed(this, feeding ? YT_FEED_MS : 2000);");
        assertEquals("it no longer looks again every 2 s with nothing to read", 1, Sources.count(count, "main.postDelayed(this"));
        // …and starts again when something takes the lines (Chat stats switched on lays the chat out again).
        ScreensTest.inOrder(Sources.method(src, "    private void applyChatLayout() {"), "if (ytChat != null && ytChatOk && ytRead() && !ytCounting) readYtChat();");
    }

    /** Laying the chat out again (a highlight moved, a resize) doesn't read the page at once each time: only when the merged chat starts. */
    @Test
    public void aLayoutDoesNotReadThePageAgain() throws Exception {
        String feed = Sources.method(Sources.main("WebStream"), "    private void feedYtChat() {");
        assertEquals(1, Sources.count(feed, "readYtChat();"));
        int made = feed.indexOf("ytFeed = new ChatPanel("), read = feed.indexOf("readYtChat();"), madeEnds = feed.indexOf("\n        }", made);
        assertTrue("inside what runs once, when the feed is made", made > 0 && read > made && read < madeEnds);
    }

    /** A page made again later counts on where Chat stats was, and one whose renderer went isn't made again. */
    @Test
    public void aPageMadeAgainCarriesOn() throws Exception {
        String src = Sources.main("WebStream");
        String look = Sources.method(src, "    private void lookForYtChat(int tries) {");
        ScreensTest.inOrder(look, "if (!ytStatsBegun) chatStats.reset(Service.YOUTUBE, true);", "chatStats.active(true);",
                "if (!ytStatsBegun) chatStats.past(video, null);", "ytStatsBegun = true;");
        ScreensTest.inOrder(Sources.method(src, "    private void ytChatGone(WebView dead) {"), "ytChatLost = true;", "forgetYtChat();");
        assertTrue(Sources.method(src, "    private void syncYtChat() {").contains("!ytChatLost"));
    }
}
