package app.rewind;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StreamHealthTest {
    @Test public void smoothPlaybackWithEarlierDrops() {
        assertEquals("83 (0.0/s)", StreamHealth.droppedFrames(83, 83, 1000));
        assertEquals("86 (2.0/s)", StreamHealth.droppedFrames(86, 83, 1500));
    }

    @Test public void noRateAcrossMissingSamplesResetsOrGaps() {
        assertEquals("83", StreamHealth.droppedFrames(83, -1, 1000));
        assertEquals("1", StreamHealth.droppedFrames(1, 83, 1000));
        assertEquals("90", StreamHealth.droppedFrames(90, 83, 4000));
        assertEquals("90", StreamHealth.droppedFrames(90, 83, 0));
    }

    /**
     * One stream with chat beside the video: Stream health and Device status sit in the corners of the room beside the
     * chat, outside the video frame (owner, 2026-12-28), not pushed in to the picture's edges, which are 135 px inside
     * that room on a 1080p screen with a chat a quarter of it wide. Over the video they stay on the picture's corners.
     */
    @Test public void besideTheChatThePanelsSitInTheCornersOutsideTheVideoFrame() throws Exception {
        assertEquals("beside: the room's own corner", 0, StreamHealth.inside(true, 135));
        assertEquals("over the video: inside the picture's black bar", 135, StreamHealth.inside(false, 135));
        assertEquals(0, StreamHealth.inside(false, 0));
        String margins = Sources.method(Sources.main("StreamHealth"), "    private void margins() {");
        String health = Sources.main("StreamHealth");
        assertTrue("beside: one stream's own chat, at a side, not over the video",
                Sources.method(health, "    private boolean chatBeside() {").contains("return (screen == null || pane == null) && chatInView() && !ChatLayout.placedOver(store);"));
        ScreensTest.inOrder(margins, "boolean beside = chatBeside();", "int vl = onScreen ? 0 : inside(beside, left), vt = onScreen ? 0 : inside(beside, top),");
        // …and they are as wide there as anywhere: the room they may take counts the same corners
        assertTrue(Sources.method(health, "    int roomPx(String corner) {").contains(": room(in.getWidth(), inside(chatBeside(), left), pad(c), chatW, Ui.dp(c, 160));"));
    }

    /**
     * A corner at the chat's side keeps clear of a chat beside the video once, not twice (seen on a TV, 2026-12-28: on
     * the app's own player the panels sat a chat's width inside the corner). That player's view already ends at the
     * chat (it leaves the chat's 480 px there); a page's player keeps its whole view, so its panels move over by the chat.
     */
    @Test public void aCornerMovesOffAChatBesideTheVideoOnlyOnce() throws Exception {
        assertEquals("the view already ends at the chat", 0, StreamHealth.offChat(480, 480));
        assertEquals("the view runs under the chat", 480, StreamHealth.offChat(480, 0));
        String margins = Sources.method(Sources.main("StreamHealth"), "    private void margins() {");
        assertTrue(margins.contains("if (chatSide) away = offChat(chatW, onScreen ? 0 : given(right));"));
        // …and the width a panel may take gives the chat up once too
        assertTrue(Sources.method(Sources.main("StreamHealth"), "    int roomPx(String corner) {")
                .contains("if (ChatLayout.isSide(pos)) chatW = offChat(chatW, given(pos.endsWith(\"right\")));"));
        assertFalse("not the chat's width whatever the view", margins.contains("if (chatSide) away = chatW;"));
    }

    /**
     * A page's player (Twitch, YouTube) places its panels again when its page moves or changes size: a chat beside the
     * video changes the page's size but not the size of the view around it, which was all it listened to before. A
     * Twitch page kept for the next player doesn't keep this one's listener.
     */
    @Test public void aPagesPanelsFollowThePageNotTheViewAroundIt() throws Exception {
        String web = Sources.main("WebStream");
        assertTrue(web.contains("if (view == web && (l != ol || t != ot || r != or || b != ob)) main.post(this::placePanels);"));
        ScreensTest.inOrder(Sources.method(web, "    private void show(WebView w, ViewGroup.LayoutParams lp) {"), "w.addOnLayoutChangeListener(pageLaid);", "root.addView(w, 0,");
        // …and still when the view around it gets its size: a page taken over from another player (Twitch) is laid
        // out at the bounds it had there, which is no change to the page (review, 2026-12-28)
        assertEquals(1, Sources.count(web, "root.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {\n            if (r - l != or - ol || b - t != ob - ot) main.post(this::placePanels);"));
        ScreensTest.inOrder(web, "web.removeOnLayoutChangeListener(pageLaid);", "TwitchWarm.keep(web, store.shortOfMemory());");
        ScreensTest.inOrder(Sources.method(web, "    private void playerGone(WebView dead) {"), "dead.removeOnLayoutChangeListener(pageLaid);", "web = TwitchWarm.make(a);");
    }
}
