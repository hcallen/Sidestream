package app.rewind;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The end of a recording of a stream that is still going (owner, 2026-12-22: "when seeking back in a stream, then
 * seeking all the way forward of a live stream, it will say 'finished'. also, is there any way to speed up the
 * transition to live?").
 */
public class LiveEndTest {
    @Test public void itNeverSaysFinishedWhileTheStreamIsStillGoing() throws Exception {
        assertTrue("a past stream at its end", StreamView.saysFinished(true, false));
        assertFalse("a recording of a stream still going, at its end: it carries on", StreamView.saysFinished(true, true));
        assertFalse(StreamView.saysFinished(false, false));
        assertFalse(StreamView.saysFinished(false, true));
        // Both players ask it, and say how far behind live they are instead (or that live is taking over).
        String kick = Sources.method(Sources.main("NativeStream"), "    private void updateSeekBar() {");
        ScreensTest.inOrder(kick, ": atLiveEdge() ? I18n.t(\"LIVE\") : goingLive ? I18n.upper(\"Caught up with live\")",
                ": saysBehind(video.live, playing, ended, !player.getPlayWhenReady()) ? SeekBar.behind(liveEdgeMs() - pos)", ": saysFinished(ended, video.live) ? I18n.upper(\"Finished\") : \"\";");
        String web = Sources.method(Sources.main("WebStream"), "    private void updateOverlay() {");
        ScreensTest.inOrder(web, "caughtUp() || (switchingToLive && video.live) ? I18n.upper(\"Caught up with live\")",
                ": pendingSeekMs < 0 && saysBehind(video.live, !paused, ended, userPaused) ? SeekBar.behind(liveEdgeMs() - posMs)", ": saysFinished(ended, video.live) ? I18n.upper(\"Finished\")");
        for (String player : new String[]{"NativeStream", "WebStream"})
            assertEquals(player + ": \"Finished\" only where it is asked", 1, Sources.count(Sources.main(player), "I18n.upper(\"Finished\")"));
    }

    @Test public void allTheWayForwardGoesToTheLiveStreamItself() throws Exception {
        long max = 3_600_000;
        assertTrue(StreamView.seekGoesLive(max, max, true));
        assertTrue("past it (a recording shorter than the bar's first spot)", StreamView.seekGoesLive(max + 5000, max, true));
        assertFalse("one step short of the end is a spot in the recording", StreamView.seekGoesLive(max - 1, max, true));
        assertFalse("a past stream's end is its end", StreamView.seekGoesLive(max, max, false));
        assertFalse("no spot chosen", StreamView.seekGoesLive(-1, -5000, true));
        // Kick: asked before the seek, with the cap the bar itself uses; Kick's word is then asked for once.
        String kick = Sources.main("NativeStream");
        ScreensTest.inOrder(Sources.method(kick, "    private final Runnable applySeek = () -> {"), "if (pendingSeekMs < 0) return;",
                "if (seekGoesLive(pendingSeekMs, seekMax(), snapshot && video.live)) {", "pendingSeekMs = -1;", "goingLive = true;", "caughtUpOrEnded();", "return;",
                "seekStream(pendingSeekMs, pendingSeekMs > streamPos());");
        ScreensTest.inOrder(Sources.method(kick, "    private void nudge(long delta) {"), "goingLive = false;", "pendingSeekMs = Math.max(windowOffset(), Math.min(seekMax(), base + delta));");
        // Twitch and YouTube: the live stream at once, not a newer copy to play out first.
        String web = Sources.main("WebStream");
        ScreensTest.inOrder(Sources.method(web, "    private final Runnable applySeek = () -> {"), "if (pendingSeekMs < 0) return;",
                "if (video != null && seekGoesLive(pendingSeekMs, seekMax(), video.live)) {", "pendingSeekMs = -1;", "switchingToLive = true;", "jumpToLive();", "return;", "if (beyondLoaded()) {");
        ScreensTest.inOrder(Sources.method(web, "    private void nudge(long deltaMs) {"), "long max = seekMax();", "pendingSeekMs = Math.max(0, Math.min(max, base + deltaMs));");
        // A copy that has ended goes live at once; only one paused or waiting at its end is given a moment.
        ScreensTest.inOrder(web, "long wait = ended ? 0 : 2500;", "copyEndGoesLive(liveEdgeMs() - posMs, durMs, reloadedFromMs)) jumpToLive();", "}, wait);");
    }

    @Test public void kickIsAskedOnceAndAFailedCallIsNotTheEnd() throws Exception {
        // Kick says it is still live: the live stream, whoever asked.
        assertEquals(NativeStream.AtEnd.GO_LIVE, NativeStream.atEnd(Boolean.TRUE, false));
        assertEquals(NativeStream.AtEnd.GO_LIVE, NativeStream.atEnd(Boolean.TRUE, true));
        // Kick says it is over: a recording that ran out has finished; one whose bar was put at the end plays its end.
        assertEquals(NativeStream.AtEnd.FINISH, NativeStream.atEnd(Boolean.FALSE, false));
        assertEquals(NativeStream.AtEnd.SEEK_TO_END, NativeStream.atEnd(Boolean.FALSE, true));
        // Kick couldn't be asked: never "finished" (that marked it watched, offered the next video and ran the sleep timer).
        assertEquals(NativeStream.AtEnd.ASK_AGAIN, NativeStream.atEnd(null, false));
        assertEquals(NativeStream.AtEnd.SEEK_TO_END, NativeStream.atEnd(null, true));
        String ask = Sources.method(Sources.main("NativeStream"), "    private void caughtUpOrEnded() {");
        ScreensTest.inOrder(ask, "Channel c = Replays.channelForStart(liveOf(v));", "live = c != null && c.live;", "} catch (Exception e) {", "live = null;",
                "if (!started || pendingSeekMs >= 0 || player == null || !(asked || ranOut(snapshot, v.live, player.getPlaybackState()))) return;",
                "switch (atEnd(stillLive, asked)) {", "jumpToLive();", "case FINISH:", "video.live = false;", "finished();",
                "if (stillLive != null) video.live = false;", "seekStream(seekMax(), true);", "main.postDelayed(this::caughtUpOrEnded, LIVE_ASK_AGAIN_MS);");
        assertEquals("the channel is asked for through the live stream's own kept answer, never beside it", 0, Sources.count(ask, "Provider.of(Service.KICK).channel("));
        // Its answer is dropped while the screen is away: asked again on coming back, or the bar went on saying it's live.
        ScreensTest.inOrder(Sources.method(Sources.main("NativeStream"), "    void resume() {"), "if (goingLive) caughtUpOrEnded();", "if (player != null && video != null && resumesPlaying()) {");
        assertEquals("finished() only on Kick's own word", 1, Sources.count(ask, "finished();"));
    }
}
