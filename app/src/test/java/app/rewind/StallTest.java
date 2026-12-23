package app.rewind;

import org.junit.Test;

import static org.junit.Assert.*;

/** The stall watchdog's count for one stream ({@link StreamView.Stall}): times are uptime ms, positions ms. */
public class StallTest {
    private static final long STALL = 20_000, RETRY = 30_000;

    /** Plays on for {@code seconds}, one reading a second, from position {@code pos} at time {@code now}; the time after. */
    private static long play(StreamView.Stall s, long pos, long now, int seconds) {
        for (int i = 0; i <= seconds; i++) s.at(pos + i * 1_000L, now + i * 1_000L);
        return now + seconds * 1_000L;
    }

    /** A stream that played for 5 s, to 5 s on the clock, and then stood still. */
    private static StreamView.Stall stuckAfterPlaying() {
        StreamView.Stall s = new StreamView.Stall(0);
        play(s, 90_000, 0, 5);
        return s;
    }

    @Test public void aStreamThatStandsStillIsReloadedOnlyAfterTheWait() {
        StreamView.Stall s = stuckAfterPlaying();
        assertFalse(s.due(25_000, STALL, RETRY));
        assertTrue(s.due(25_001, STALL, RETRY));
        s.at(95_000, 24_000); // the same position again isn't playing
        assertTrue(s.due(25_001, STALL, RETRY));
        s.waiting(24_000); // paused or loading: the clock restarts
        assertFalse(s.due(44_000, STALL, RETRY));
        assertTrue(s.due(44_001, STALL, RETRY));
    }

    @Test public void aStreamThatKeepsPlayingIsNeverReloaded() {
        StreamView.Stall s = new StreamView.Stall(0);
        long now = play(s, 0, 0, 600); // ten minutes
        assertFalse(s.due(now + 19_000, STALL, RETRY));
        StreamView.Stall fast = new StreamView.Stall(0); // at 2× speed, with every third reading late
        long t = 0, pos = 0;
        for (int i = 0; i < 300; i++) {
            long step = i % 3 == 0 ? 2_600 : 1_000;
            t += step;
            pos += step * 2;
            fast.at(pos, t);
            if (i > 0) assertFalse("reading " + i, fast.due(t + 19_000, STALL, RETRY)); // the first one only says where it starts
        }
    }

    /**
     * Seen on a Fire TV whose sound output was stuck (2026-12-23): after every reload the frozen page read 0, then
     * jumped to where the live stream was (4,314,665,000 ms), and 22 s later 25 s on, without playing. Read as
     * movement, the jumps cleared the count and the page was reloaded every 25 seconds for good.
     */
    @Test public void aReloadedStreamThatOnlyJumpsToLiveIsLeftAloneAfterThreeTries() {
        StreamView.Stall s = stuckAfterPlaying();
        long now = 26_000, live = 4_314_665_000L;
        int reloads = 0;
        for (int i = 0; i < 10; i++) {
            if (!s.due(now, STALL, RETRY)) break;
            s.reloaded(now);
            reloads++;
            s.at(0, now + 2_000);
            s.at(live, now + 4_000);
            for (int k = 5; k < 26; k++) s.at(live, now + k * 1_000L);
            s.at(live + 25_008, now + 26_000);
            live += 43_000;
            now += 60_000;
        }
        assertEquals(3, reloads);
        assertFalse(s.due(now + 600_000, STALL, RETRY));
    }

    /** A jump doesn't put off the reload either: the wait runs from when it last played. */
    @Test public void aJumpIsNotPlaying() {
        StreamView.Stall s = stuckAfterPlaying();
        s.at(95_000, 15_000);
        s.at(125_000, 16_000); // 30 s on within one second
        assertTrue(s.due(25_001, STALL, RETRY));
        s.at(60_000, 17_000); // and back
        assertTrue(s.due(25_001, STALL, RETRY));
    }

    @Test public void aReloadGetsItsTimeBeforeTheNextOne() {
        StreamView.Stall s = stuckAfterPlaying();
        s.reloaded(26_000);
        assertFalse(s.due(26_000 + 30_000, STALL, RETRY)); // stalled long enough, but the reload is still under way
        assertTrue(s.due(26_000 + 30_001, STALL, RETRY));
    }

    @Test public void oneThatPlaysOnAfterAReloadGetsThreeNewTries() {
        StreamView.Stall s = stuckAfterPlaying();
        s.reloaded(26_000);
        s.reloaded(60_000);
        s.reloaded(100_000);
        assertFalse(s.due(500_000, STALL, RETRY));
        s.at(0, 500_000);
        s.at(7_000_000, 501_000); // the jump to where the stream is
        s.at(7_001_000, 502_000); // one step on isn't playing yet
        assertFalse(s.due(600_000, STALL, RETRY));
        long now = play(s, 7_002_000, 600_000, 4); // now it plays
        assertFalse(s.due(now + 20_000, STALL, RETRY));
        assertTrue(s.due(now + 20_001, STALL, RETRY));
    }

    /**
     * A live stream in the built-in player reads its position within a window that moves on with the stream: one second
     * forward, then back by a part's length, over and over. That is playing: it's never reloaded, and after a reload
     * that worked it has its three tries again.
     */
    @Test public void aLivePositionThatStepsBackAsItsWindowMovesIsPlaying() {
        StreamView.Stall s = stuckAfterPlaying();
        s.reloaded(26_000);
        long now = 60_000, pos = 30_000;
        s.waiting(now); // it was loading until here
        for (int i = 0; i < 120; i++) {
            pos += i % 2 == 0 ? 1_000 : -1_000;
            now += 1_000;
            s.at(pos, now);
            assertFalse("reading " + i, s.due(now + 18_000, STALL, RETRY)); // never 20 s without a step forward
        }
        int reloads = 0;
        for (now += 21_000; s.due(now, STALL, RETRY) && reloads < 10; now += 40_000) {
            s.reloaded(now);
            reloads++;
        }
        assertEquals(3, reloads);
    }

    /** The watchdog asks the count, and tells it about each reload. */
    @Test public void theWatchdogUsesTheCount() throws Exception {
        String dog = Sources.main("MultiView");
        assertTrue(dog.contains("if (s.stall.due(now, STALL_MS, STALL_MS + WATCH_EVERY_MS * 2)) {"));
        assertTrue(dog.contains("s.stall.reloaded(now);"));
        String view = Sources.main("StreamView");
        assertTrue(view.contains("stall.at(posMs, android.os.SystemClock.uptimeMillis());"));
        assertTrue(view.contains("stall.waiting(android.os.SystemClock.uptimeMillis());"));
    }
}
