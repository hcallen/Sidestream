package app.rewind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Chat stats in multi-view: every stream's chat is counted, highlighted or not, so each one's stats are ready when it's picked. */
public class MultiStatsTest {
    /** runs(lines, here, counts, several, collecting, panelShown): whether a live chat is read. */
    @Test
    public void everyStreamCountsWithSeveral() {
        // one stream: read for its lines, or for Chat stats while the panel shows
        assertTrue(LiveChat.runs(true, true, true, false, true, false));
        assertTrue(LiveChat.runs(false, true, true, false, true, true));
        assertFalse(LiveChat.runs(false, true, true, false, true, false)); // collecting, panel hidden: not read for it alone
        // several: a stream that isn't highlighted still counts while Chat stats collects, panel shown or not
        assertTrue(LiveChat.runs(false, false, true, true, true, false));
        assertTrue(LiveChat.runs(false, false, true, true, true, true));
        assertTrue(LiveChat.runs(false, true, true, true, true, false)); // the highlighted one too
        assertFalse(LiveChat.runs(false, false, true, true, false, true)); // collecting off: nothing counted
        assertFalse(LiveChat.runs(false, false, false, true, true, true)); // no counter (a stream without Chat stats)
    }

    /** Both players tell their live chat when there are several streams, and count a past stream's replay by the same rule. */
    @Test
    public void wiredInEveryPlayer() throws Exception {
        for (String player : new String[]{"NativeStream.java", "WebStream.java"})
            assertTrue(player, DriftTest.src(player).contains("liveChat = newLiveChat(this::syncLiveBarMargin);"));
        assertTrue(Sources.method(DriftTest.src("StreamView.java"), "    final LiveChat newLiveChat(Runnable onVisibilityChanged) {").contains("chat.several = this::several;"));
        assertTrue(DriftTest.src("LiveChat.java").contains(
                "boolean on = runs(lines, here, stats != null, several != null && several.getAsBoolean(), store.chatStats(), store.chatStatsPanel());"));
        assertTrue(DriftTest.src("NativeStream.java").contains("|| (chatWanted(false) && chatHere()) || statsCount())) chat.update("));
        assertTrue(DriftTest.src("WebStream.java").contains("(replayRuns() || statsCount())) chat.update("));
        // back from the background: every stream's chat starts again by the same rule, not only the highlighted one's
        assertTrue(DriftTest.src("LiveChat.java").contains("else if (currentChannel != null && currentChannel.live) show(currentChannel, here);"));
        assertTrue(DriftTest.src("StreamView.java").contains(
                "return LiveChat.runs(false, chatHere(), true, several(), store.chatStats(), store.chatStatsPanel());"));
    }

    /** Watch time with several streams showing goes under Stats → How you watch → Multi-view; one stream alone is live or past. */
    @Test
    public void severalStreamsCountAsMultiView() {
        Channel c = new Channel();
        c.service = Service.YOUTUBE;
        c.id = "UCaaaaaaaaaaaaaaaaaaaaaa";
        c.name = "Some channel";
        Video v = new Video();
        v.service = Service.YOUTUBE;
        v.id = "abcdefghijk";
        v.channelId = c.id;
        v.channelName = c.name;
        assertEquals("live", Stats.Item.of(null, c, 1).kind);
        assertEquals("past", Stats.Item.of(v, c, 1).kind);
        assertEquals("multi", Stats.Item.of(null, c, 2).kind);
        assertEquals("multi", Stats.Item.of(v, null, 4).kind);
        assertEquals("Some channel", Stats.Item.of(null, c, 3).channelName); // still credited to its channel
        assertNull(Stats.Item.of(null, null, 2));
    }

    /** Both players say what they show through that one rule, with how many streams are on screen. */
    @Test
    public void everyPlayerTellsStatsHowManyStreams() throws Exception {
        for (String player : new String[]{"NativeStream.java", "WebStream.java"})
            assertTrue(player, DriftTest.src(player).contains("return Stats.Item.of(video, channel, host.count());"));
    }
}
