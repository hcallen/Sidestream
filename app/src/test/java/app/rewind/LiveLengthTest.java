package app.rewind;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The bar of a recording whose stream is still going (owner, 2026-12-23: "is it possible to have the length behind and
 * the 'so far' length update accurately when you are watching the past of a stream that's currently live. currently
 * they don't update"). Seen on a Fire TV with a Kick stream: "1:56:39 so far" stood for a minute and a half, the length
 * of the copy that was loaded, while the stream was at 1:58:07 and going on.
 */
public class LiveLengthTest {
    private static final long COPY = (1 * 3600 + 56 * 60 + 39) * 1000L, CLOCK = (1 * 3600 + 58 * 60 + 7) * 1000L;

    /** YouTube said 1:43:54 of a stream 43:53 long: the bar was 40% full at 42:05, close to live (owner's report, 2026-12-31). */
    @Test
    public void youTubesPaddedLengthIsNotTheStreams() throws Exception {
        long said = 6_234_000, edge = 2_633_000, at = 2_525_000;
        assertEquals(edge, WebStream.lengthSoFar(said, edge, at, true));
        assertEquals("a TV clock that runs behind", at, WebStream.lengthSoFar(said, at - 60_000, at, true));
        assertEquals("a copy shorter than the stream (24/7)", 43_200_000, WebStream.lengthSoFar(43_200_000, 900_000_000, at, true));
        assertEquals("a past stream, or another service", said, WebStream.lengthSoFar(said, edge, at, false));
        String web = DriftTest.src("WebStream.java");
        assertTrue(web.contains("return lengthSoFar(durMs, liveEdgeMs(), posMs, video.live && video.service == Service.YOUTUBE && video.startedAt > 0);"));
        assertTrue("as far as ▶ goes", web.contains("Math.max(lengthMs() - 1000, liveEdgeMs() - 30_000)"));
        assertTrue("past it is live", web.contains("pendingSeekMs > lengthMs() - 5000"));
        ScreensTest.inOrder(Sources.method(web, "    long[] playerLiveSpot(boolean startKnown) {"), "lengthSoFar(durMs, liveEdge(liveRec.startedAt, System.currentTimeMillis(), durMs), posMs, startKnown);");
        assertTrue("Continue watching keeps it", web.contains("video.durationMs = lengthMs();"));
    }

    @Test public void aStreamStillGoingIsAsLongAsTheClockSaysNotAsTheCopyThatLoaded() {
        assertEquals(CLOCK, SeekBar.total(COPY, CLOCK, true));
        assertEquals("a second later, a second longer", CLOCK + 1000, SeekBar.total(COPY, CLOCK + 1000, true));
        // A copy that reaches further than the clock says (a start time a little off) isn't cut short.
        assertEquals(COPY, SeekBar.total(COPY, COPY - 20_000, true));
        // A past stream is as long as it is, whatever the clock says since it started.
        assertEquals(COPY, SeekBar.total(COPY, CLOCK + 86_400_000L, false));
    }

    @Test public void howFarAStreamHasGotIsTheClockSinceItsStart() throws Exception {
        long began = 1_800_000_000_000L;
        assertEquals(CLOCK, StreamView.liveEdge(began, began + CLOCK, COPY));
        assertEquals("a second later", CLOCK + 1000, StreamView.liveEdge(began, began + CLOCK + 1000, COPY));
        // Its start isn't known: as long as what the player holds.
        assertEquals(COPY, StreamView.liveEdge(0, began + CLOCK, COPY));
        assertEquals(0, StreamView.liveEdge(0, began, -1));
        // A TV clock behind the stream's start: at its start, not before it.
        assertEquals(0, StreamView.liveEdge(began, began - 30_000, COPY));
        // Both players and the bar that goes back from live ask the one rule.
        assertTrue(Sources.method(Sources.main("NativeStream"), "    long liveEdgeMs() {")
                .contains("return liveEdge(video.startedAt, System.currentTimeMillis(), d == C.TIME_UNSET ? video.durationMs : d);"));
        assertTrue(Sources.method(Sources.main("WebStream"), "    long liveEdgeMs() {")
                .contains("return liveEdge(video.startedAt, System.currentTimeMillis(), durMs);"));
        assertTrue(Sources.method(Sources.main("LiveScrub"), "    private long liveEdge() {")
                .contains("return StreamView.liveEdge(channel.liveStartedAt, System.currentTimeMillis(), 0);"));
    }

    /** Owner, 2026-12-23: "can you remove the 'so far' text". The time stays, and keeps counting; the words went. */
    @Test public void theRightEndIsTheTimeAloneWithNoWordsAfterIt() throws Exception {
        for (String f : new String[]{"SeekBar", "NativeStream", "WebStream", "LiveScrub", "StreamView", "MultiView"})
            assertEquals(f, 0, Sources.count(Sources.main(f), "so far\""));
        assertFalse(Sources.main("SeekBar").contains("static String length("));
        assertFalse("its translations went with it", ("\n" + Sources.i18n()).contains("\n%s so far\t"));
        // What stands there is the clock's time for a stream still going, the length for a past one.
        I18n.use(Collections.emptyMap(), "en");
        assertEquals("1:58:07", Ui.clock(SeekBar.total(COPY, CLOCK, true)));
        assertEquals("1:56:39", Ui.clock(SeekBar.total(COPY, CLOCK, false)));
    }

    @Test public void theBuiltInPlayersBarCountsByTheClock() throws Exception {
        String bar = Sources.method(Sources.main("NativeStream"), "    private void updateSeekBar() {");
        ScreensTest.inOrder(bar, "dur = SeekBar.total(streamDur(), liveEdgeMs(), video.live);",
                "seekBar.update(pos, pendingSeekMs, dur, state, atLive, Ui.clock(dur));");
        // Asked every second while the bar shows, as the position is: no timer of its own.
        assertTrue(Sources.main("NativeStream").contains("if (seekBar.getVisibility() == View.VISIBLE) updateSeekBar();"));
        String web = Sources.method(Sources.main("WebStream"), "    private void updateOverlay() {");
        ScreensTest.inOrder(web, "overlay.update(posMs, pendingSeekMs, SeekBar.total(lengthMs(), liveEdgeMs(), video.live), state, behind,",
                "video.live ? Ui.clock(liveEdgeMs()) : durMs > 0 ? Ui.clock(durMs) : \"\");");
        assertTrue(Sources.main("LiveScrub").contains("I18n.f(\"%s behind live\", Ui.clock(edge - pending)), true, Ui.clock(edge));"));
    }

    @Test public void behindLiveShowsWhileItPlaysAtTheEndOfTheCopyAndWhileYouHoldItPaused() throws Exception {
        assertTrue("playing", StreamView.saysBehind(true, true, false, false));
        assertTrue("its copy ran out: a newer one is on its way", StreamView.saysBehind(true, false, true, false));
        assertTrue("paused by you: the gap grows by the second", StreamView.saysBehind(true, false, false, true));
        assertFalse("loading: neither playing nor held", StreamView.saysBehind(true, false, false, false));
        assertFalse("a past stream has no live to be behind", StreamView.saysBehind(false, true, false, false));
        assertFalse(StreamView.saysBehind(false, false, true, true));
        // The gap is the clock's live edge less where you are: a second of pause is a second further behind.
        I18n.use(Collections.emptyMap(), "en");
        long at = COPY - 60_000;
        assertEquals("LIVE · 2:28 behind", SeekBar.behind(SeekBar.total(COPY, CLOCK, true) - at));
        assertEquals("LIVE · 2:29 behind", SeekBar.behind(SeekBar.total(COPY, CLOCK + 1000, true) - at));
        // Both players ask the same rule, with their own word for "you paused it".
        assertTrue(Sources.method(Sources.main("NativeStream"), "    private void updateSeekBar() {")
                .contains(": behind ? SeekBar.behind(liveEdgeMs() - pos)"));
        assertTrue(Sources.method(Sources.main("WebStream"), "    private void updateOverlay() {")
                .contains(": behind ? SeekBar.behind(liveEdgeMs() - posMs)"));
    }
}
