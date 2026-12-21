package app.rewind;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Timeline;
import androidx.media3.exoplayer.LoadControl;
import androidx.media3.exoplayer.analytics.PlayerId;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.SinglePeriodTimeline;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Kick and Rumble's player keeps the small buffer exactly while it's beside other streams (or on a TV low on memory),
 * following streams as they come and go: the first stream used to keep Media3's 50 s after others joined, and the one
 * kept by "Watch this one full screen" the small one.
 */
public class PlaybackPaneBufferTest {
    private static final long S = 1_000_000L; // a second, in µs

    /** A stream from the network (a media item without a local address), an hour long. */
    private static final Timeline STREAM = new SinglePeriodTimeline(3600 * S, true, false, false, null, new MediaItem.Builder().setMediaId("stream").build());

    private static LoadControl.Parameters at(PlayerId id, long bufferedUs, boolean rebuffering) {
        return new LoadControl.Parameters(id, STREAM, new MediaSource.MediaPeriodId(STREAM.getUidOfPeriod(0)), 0, bufferedUs, 1f, true, rebuffering,
                C.TIME_UNSET, C.TIME_UNSET);
    }

    /** The real load control, switched between sizes while it plays (no new player). */
    @Test
    public void theBufferFollowsTheStreamsOnScreen() {
        boolean[] small = {false};
        NativeStream.PaneLoadControl lc = new NativeStream.PaneLoadControl(() -> small[0]);
        PlayerId id = new PlayerId("test");
        lc.onPrepared(id);
        // On its own: loads on past 15 s, as Media3 does (up to its 50 s).
        assertTrue(lc.shouldContinueLoading(at(id, 20 * S, false)));
        assertTrue(lc.shouldContinueLoading(at(id, 40 * S, false)));
        // Others joined: no more than 15 s ahead from now on.
        small[0] = true;
        assertFalse(lc.shouldContinueLoading(at(id, 20 * S, false)));
        assertFalse(lc.shouldContinueLoading(at(id, 15 * S, false)));
        assertTrue("kept topped up below it", lc.shouldContinueLoading(at(id, 14 * S, false)));
        // Starts playing as Media3 does, whichever the size: with 1 s, or 2 s after running out.
        assertTrue(lc.shouldStartPlayback(at(id, S, false)));
        assertFalse(lc.shouldStartPlayback(at(id, S, true)));
        assertTrue(lc.shouldStartPlayback(at(id, 2 * S, true)));
        // Alone again ("Watch this one full screen"): the big buffer back.
        small[0] = false;
        assertTrue(lc.shouldContinueLoading(at(id, 20 * S, false)));
        assertTrue(lc.shouldContinueLoading(at(id, 49 * S, false)));
        assertFalse("Media3's own limit", lc.shouldContinueLoading(at(id, 50 * S, false)));
        lc.onReleased(id);
    }

    @Test
    public void smallWhileBesideOthersOrLowOnMemory() {
        assertFalse(NativeStream.smallBuffer(1, false));
        assertTrue(NativeStream.smallBuffer(2, false));
        assertTrue(NativeStream.smallBuffer(4, false));
        assertTrue(NativeStream.smallBuffer(1, true));
        assertFalse(NativeStream.keepsLoading(true, 15 * S, true));
        assertTrue(NativeStream.keepsLoading(true, 15 * S - 1, true));
        assertTrue(NativeStream.keepsLoading(false, 49 * S, true));
        assertFalse("never loads when Media3 wouldn't (its byte limit)", NativeStream.keepsLoading(true, 1 * S, false));
    }

    /** Asked again whenever streams come or go (MultiView.settle runs applyQuality on each), and set before the player is built. */
    @Test
    public void theSizeIsAskedAgainWhenStreamsComeOrGo() throws Exception {
        String src = Sources.main("NativeStream");
        String quality = Sources.method(src, "    void applyQuality() {");
        ScreensTest.inOrder(quality, "smallBuffer = smallBuffer(host.count(), store.lowMemory());", "if (player == null) return;");
        ScreensTest.inOrder(src, "smallBuffer = smallBuffer(host.count(), store.lowMemory());", "pb.setLoadControl(new PaneLoadControl(() -> smallBuffer));", "player = pb.build();");
        assertFalse("the size isn't fixed when the player is built", src.contains("if (host.count() > 1 || store.lowMemory()) pb.setLoadControl("));
        ScreensTest.inOrder(Sources.method(Sources.main("MultiView"), "    private void settle() {"), "p.s.applyQuality();");
    }
}
