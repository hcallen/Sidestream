package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/** Twitch's past-stream page: its chat gone over once rather than every second, and a still-live recording's reloads. */
public class PlaybackTwitchPageTest {
    /**
     * The real scripts, run (node): the emote words are taken without a chat list yet (they used to be rebuilt and resent
     * every second until one came), lines are gone over once per list, and times beside them looked for once per chat.
     */
    @Test
    public void theChatIsGoneOverOnceNotEverySecond() throws Exception {
        twitchPage();
    }

    /**
     * A live stream watched from earlier on is its recording, which keeps growing: the real poll script, run (node),
     * keeps the page's chat where it was put (sides and all four corners) while it asks for the messages that came since.
     */
    @Test
    public void aStillRecordingStreamKeepsItsChatWhereItWasPut() throws Exception {
        twitchPage("recording");
    }

    /** The places of the video and the chat were written on the page's root every second, changed or not (the real script, run). */
    @Test
    public void thePagesPlacesAreSetOnlyWhenTheyChange() throws Exception {
        twitchPage("places");
    }

    /**
     * Each poll has the page's filter look for a list built anew (its hidden chatters' lines would show): in the poll's
     * own script, with a chat found or not, where it took a second call into the page every second (the real script, run).
     */
    @Test
    public void thePollRunsTheFilterItself() throws Exception {
        twitchPage("filter");
        assertFalse("no call of its own", Sources.method(Sources.main("WebStream"), "    private void onPoll(String result) {").contains("__rwFix"));
        ScreensTest.inOrder(WebStream.TWITCH_VOD_POLL_JS, "ms.push({u:", "w.__rwFix();}catch(e){}", "return JSON.stringify("); // the lines are read first, as Twitch wrote them
    }

    /** With its chat hidden (or drawn by Sidestream, in multi-view) the page's own is no longer kept scrolled and searched. */
    @Test
    public void aHiddenChatIsNoLongerWatched() throws Exception {
        twitchPage("hidden");
    }

    /**
     * The quality is picked from the page's menu, which can come late: it's looked for again a few times, where a menu
     * that wasn't there yet used to count as set. Once picked, the menu is left alone (the real script, run).
     */
    @Test
    public void theQualityIsAskedForAgainUntilItsMenuCame() throws Exception {
        twitchPage("quality", WebStream.TWITCH_QUALITY_JS);
        assertEquals("the height is all that's filled in", 1, Sources.count(WebStream.TWITCH_QUALITY_JS, "%"));
    }

    /** The page test (node) with the real scripts and what they're sent; {@code part}: which part of it, none for the passes. */
    private static void twitchPage(String... part) throws Exception {
        java.util.List<String> args = new java.util.ArrayList<>(java.util.Arrays.asList(WebStream.TWITCH_VOD_POLL_JS,
                org.json.JSONObject.quote(Support.PAGE_SUB), new org.json.JSONObject(Support.pageSubLabels()).toString(),
                org.json.JSONObject.quote(Support.PAGE_NOTICE)));
        args.addAll(java.util.Arrays.asList(part));
        EmbedTest.runScript("/playback-twitch-page-passes.js", WebStream.TWITCH_EMOTES_JS, args.toArray(new String[0]));
    }

    /** An answer from the page before a reload doesn't count for the new page, which then gets its emote words too. */
    @Test
    public void anOldPagesAnswerDoesNotCountForTheNewOne() throws Exception {
        assertTrue(WebStream.emotesTaken("true", 3, 3));
        assertFalse("the page was replaced since", WebStream.emotesTaken("true", 3, 4));
        assertFalse(WebStream.emotesTaken("false", 3, 3));
        assertFalse("the script failed", WebStream.emotesTaken(null, 3, 3));
        String send = Sources.method(Sources.main("WebStream"), "    private void sendTwitchEmotes() {");
        ScreensTest.inOrder(send, "final int generation = loadGeneration;", "web.evaluateJavascript(js, r -> {",
                "if (!emotesTaken(r, generation, loadGeneration)) return;", "sentEmoteWords = sent;", "takenTwitchJs = js;");
        // The very script the page took isn't sent again (it would go over every line): another setting changed. A fresh page has none.
        ScreensTest.inOrder(send, "if (js.equals(takenTwitchJs)) return;", "takenTwitchJs = null;", "web.evaluateJavascript(js,");
        ScreensTest.inOrder(Sources.method(Sources.main("WebStream"), "    private void load(long ms) {"), "sentEmoteWords = null;", "takenTwitchJs = null;");
    }

    /**
     * At the end of what's loaded of a stream still going: a newer copy, unless within a minute of live (as before), or
     * the last newer copy came hardly any longer (the recording keeps that far behind live): then the live stream, not
     * the same last seconds loaded again and again.
     */
    @Test
    public void aRecordingThatKeepsBehindLiveDoesNotReloadForever() {
        long min = 60_000;
        // The first time at the end, 90 s behind: a newer copy.
        assertFalse(WebStream.copyEndGoesLive(90_000, 3_600_000, -1));
        // It came 5 minutes longer (the copy was old): another may come longer still.
        assertFalse(WebStream.copyEndGoesLive(90_000, 3_900_000, 3_600_000));
        // It came only 12 s longer, still 90 s behind: the recording keeps 90 s behind, so on to live.
        assertTrue(WebStream.copyEndGoesLive(90_000, 3_612_000, 3_600_000));
        assertTrue("exactly the least gain", WebStream.copyEndGoesLive(90_000, 3_620_000, 3_600_000));
        assertFalse("just past it", WebStream.copyEndGoesLive(90_000, 3_620_001, 3_600_000));
        // Within a minute of live: live, as ever.
        assertTrue(WebStream.copyEndGoesLive(min, 3_600_000, -1));
        assertFalse(WebStream.copyEndGoesLive(min + 1, 3_600_000, -1));
    }

    /** Both the reload and the delayed switch to live ask it; every reload notes how long the copy was. */
    @Test
    public void theRuleIsWhatThePollAndTheSwitchAsk() throws Exception {
        String src = Sources.main("WebStream");
        ScreensTest.inOrder(src, "&& posMs >= durMs - 3000 && (ended || paused || readyState < 3)) {",
                "if (!copyEndGoesLive(liveEdgeMs() - posMs, durMs, reloadedFromMs)) reloadAt(posMs);",
                "else if (!switchingToLive) {",
                "&& posMs >= durMs - 3000 && copyEndGoesLive(liveEdgeMs() - posMs, durMs, reloadedFromMs)) jumpToLive();");
        ScreensTest.inOrder(Sources.method(src, "    private void reloadAt(long ms) {"), "reloadedFromMs = durMs;", "load(ms);");
        assertFalse("no other caught-up rule at the copy's end", src.contains("if (liveEdgeMs() - posMs > CAUGHT_UP_MS) reloadAt(posMs);"));
    }
}
